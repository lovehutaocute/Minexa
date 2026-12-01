package com.mineserve.mobile.ui.vm

import android.content.Context
import com.mineserve.mobile.R
import com.mineserve.mobile.runtime.PtyNative
import com.mineserve.mobile.runtime.PtyProcess
import com.mineserve.mobile.runtime.TermuxRuntime
import com.mineserve.mobile.ui.LogBuffer
import com.mineserve.mobile.ui.TerminalLogProcessor
import com.mineserve.mobile.ui.TerminalSession
import com.mineserve.mobile.ui.TerminalSessionType
import com.mineserve.mobile.ui.terminal.TerminalBuffer
import com.mineserve.mobile.ui.terminal.TerminalSnapshot
import java.util.concurrent.ConcurrentHashMap
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class TerminalSessionsDelegate(
    private val app: Context,
    private val scope: CoroutineScope,
    private val termuxRuntime: TermuxRuntime,
    private val isBootstrapped: StateFlow<Boolean>,
    private val isUiVisible: () -> Boolean,
    private val maxLogLines: Int,
    private val logFlushMs: Long,
    private val idleLogFlushMs: Long
) {
    private val terminalMutex = Mutex()
    @Volatile private var interactiveTerminalSessionId: String? = null
    private val ptyShells = ConcurrentHashMap<String, PtyProcess>()
    private val ptyBuffers = ConcurrentHashMap<String, TerminalBuffer>()
    private val ptyDims = ConcurrentHashMap<String, Pair<Int, Int>>()
    private val ptyRenderedVersions = ConcurrentHashMap<String, Long>()
    @Volatile private var lastMcBufferVersion = -1L
    private val nextSessionCounter = java.util.concurrent.atomic.AtomicInteger(2)

    private val _mcTerminalSnapshot = MutableStateFlow(termuxRuntime.mcTerminalBuffer.snapshot())
    val mcTerminalSnapshot: StateFlow<TerminalSnapshot> = _mcTerminalSnapshot.asStateFlow()

    private val _termuxSnapshots = MutableStateFlow<Map<String, TerminalSnapshot>>(emptyMap())
    val termuxSnapshots: StateFlow<Map<String, TerminalSnapshot>> = _termuxSnapshots.asStateFlow()

    private val _terminalSessions = MutableStateFlow(
        listOf(
            TerminalSession("minecraft", str(R.string.mc_console_label), TerminalSessionType.Minecraft),
            TerminalSession("termux-1", "Termux 1", TerminalSessionType.Termux)
        )
    )
    val terminalSessions: StateFlow<List<TerminalSession>> = _terminalSessions.asStateFlow()
    private val _activeTerminalSessionId = MutableStateFlow("minecraft")
    val activeTerminalSessionId: StateFlow<String> = _activeTerminalSessionId.asStateFlow()

    fun createTerminalSession() {
        val next = nextSessionCounter.getAndIncrement()
        val id = "termux-${System.nanoTime()}"
        _terminalSessions.update { it + TerminalSession(id, "Termux $next", TerminalSessionType.Termux) }
        _activeTerminalSessionId.value = id
    }

    fun selectTerminalSession(id: String) { _activeTerminalSessionId.value = id }

    fun closeTerminalSession(id: String) {
        val session = _terminalSessions.value.firstOrNull { it.id == id } ?: return
        if (session.type == TerminalSessionType.Minecraft) return
        // 用 update 原子读改写：终端刷新协程（Dispatchers.Default）会对同一 StateFlow 做 map 写回，
        // 原先「读 remaining → 整条写回」的跨线程读改写会互相覆盖，导致新建会话整条消失或本轮输出被丢。
        var nextActive: String? = null
        _terminalSessions.update { list ->
            val remaining = list.filterNot { it.id == id }
            if (remaining.none { it.type == TerminalSessionType.Termux }) {
                val fallback = TerminalSession("termux-${System.nanoTime()}", "Termux 1", TerminalSessionType.Termux)
                nextActive = fallback.id
                remaining + fallback
            } else {
                if (_activeTerminalSessionId.value == id) nextActive = remaining.first().id
                remaining
            }
        }
        // 回收该会话的输出缓冲：此前只有 clearTerminalSession 会清，反复新建/关闭会让条目永久残留
        synchronized(terminalOutputBuffers) { terminalOutputBuffers.remove(id) }
        ptyShells.remove(id)?.destroyForcibly()
        ptyBuffers.remove(id)
        ptyDims.remove(id)
        ptyRenderedVersions.remove(id)
        _termuxSnapshots.update { it - id }
        nextActive?.let { _activeTerminalSessionId.value = it }
    }

    fun isPtyAvailable(): Boolean = PtyNative.isAvailable()

    fun ensureTermuxInteractiveShell(id: String) {
        if (!PtyNative.isAvailable()) return
        if (!isBootstrapped.value && !termuxRuntime.hasNativeShell()) return
        val session = _terminalSessions.value.firstOrNull { it.id == id } ?: return
        if (session.type != TerminalSessionType.Termux) return
        val existing = ptyShells[id]
        if (existing != null && existing.isAlive) return
        val (cols, rows) = ptyDims[id] ?: (80 to 24)
        val buffer = ptyBuffers.getOrPut(id) { TerminalBuffer(cols, rows) }
        val proc = termuxRuntime.startInteractiveShell(
            cols = cols,
            rows = rows,
            onRawBytes = { bytes, len ->
                buffer.feedBytes(bytes, len)
            },
            onExit = { code ->
                ptyShells.remove(id)
                buffer.feedText("\r\n[bash exited with code $code]\r\n")
                updateTerminalSession(id) { it.copy(busy = false) }
            }
        ) ?: return
        ptyShells[id] = proc
        updateTerminalSession(id) { it.copy(busy = true) }
    }

    fun sendTerminalRawBytes(id: String, bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        if (id == "minecraft") {
            return termuxRuntime.sendMcRawBytes(bytes)
        }
        ensureTermuxInteractiveShell(id)
        val proc = ptyShells[id] ?: return false
        return runCatching {
            proc.writeRaw(bytes)
            true
        }.getOrDefault(false)
    }

    fun resizeTerminalSession(id: String, cols: Int, rows: Int) {
        val c = cols.coerceAtLeast(20)
        val r = rows.coerceAtLeast(6)
        if (id == "minecraft") {
            termuxRuntime.resizeMcTerminal(c, r)
            _mcTerminalSnapshot.value = termuxRuntime.mcTerminalBuffer.snapshot()
            lastMcBufferVersion = termuxRuntime.mcTerminalBuffer.version
            return
        }
        ptyDims[id] = c to r
        val buf = ptyBuffers.getOrPut(id) { TerminalBuffer(c, r) }
        buf.resize(c, r)
        ptyShells[id]?.resize(c, r)
        _termuxSnapshots.update { it + (id to buf.snapshot()) }
        ptyRenderedVersions[id] = buf.version
    }

    fun executeTerminalCommand(id: String, command: String) {
        if (command.isBlank()) return
        val session = _terminalSessions.value.firstOrNull { it.id == id } ?: return
        if (session.type != TerminalSessionType.Termux || !isBootstrapped.value) return
        // 原生 PTY 可用时，持久化交互 Shell 直接吞入整行指令（保留 cd/env 状态与彩色输出）
        val activePty = ptyShells[id]?.takeIf { it.isAlive }
        if (activePty != null) {
            runCatching { activePty.writeRaw((command + "\r").toByteArray(Charsets.UTF_8)) }
            return
        }
        if (PtyNative.isAvailable()) {
            ensureTermuxInteractiveShell(id)
            val spawned = ptyShells[id]?.takeIf { it.isAlive }
            if (spawned != null) {
                runCatching { spawned.writeRaw((command + "\r").toByteArray(Charsets.UTF_8)) }
                return
            }
        }
        scope.launch {
            terminalMutex.withLock {
                updateTerminalSession(id) { it.copy(busy = true) }
                enqueueTerminalLine(id, "$ $command")
                interactiveTerminalSessionId = id
                try {
                    withContext(Dispatchers.IO) { termuxRuntime.refreshTermux() }
                    val exit = withContext(Dispatchers.IO) {
                        termuxRuntime.execTermux(command) { line -> enqueueTerminalLine(id, line) }
                    }
                    if (exit != 0) enqueueTerminalLine(id, str(R.string.term_exit_code, exit))
                } catch (e: Exception) {
                    enqueueTerminalLine(id, str(R.string.term_exec_error, e.message))
                } finally {
                    interactiveTerminalSessionId = null
                    updateTerminalSession(id) { it.copy(busy = false) }
                }
            }
        }
    }

    /** 向当前 Termux 会话中的命令发送一行 stdin。 */
    fun sendTerminalInput(id: String, input: String) {
        if (input.isBlank() || interactiveTerminalSessionId != id) return
        if (termuxRuntime.sendTermuxInput(input)) {
            enqueueTerminalLine(id, "> $input")
        }
    }

    /** 清空指定终端会话的显示行（保留会话本身） */
    fun clearTerminalSession(id: String) {
        synchronized(terminalOutputBuffers) { terminalOutputBuffers.remove(id) }
        ptyBuffers[id]?.let { buf ->
            buf.clear()
            _termuxSnapshots.update { it + (id to buf.snapshot()) }
            ptyRenderedVersions[id] = buf.version
        }
        updateTerminalSession(id) { it.copy(lines = kotlinx.collections.immutable.persistentListOf()) }
    }

    private fun updateTerminalSession(id: String, transform: (TerminalSession) -> TerminalSession) {
        // update 原子读改写：调用方既有 Dispatchers.Default 的行刷新循环，也有主线程的会话增删，
        // 直接 `value = value.map{}` 会跨线程丢更新（新建的会话整条消失 / 本轮终端输出被丢弃）。
        _terminalSessions.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    private val terminalOutputBuffers = mutableMapOf<String, LogBuffer<String>>()

    private fun enqueueTerminalLine(id: String, line: String) {
        synchronized(terminalOutputBuffers) {
            terminalOutputBuffers.getOrPut(id) { LogBuffer(maxLogLines) }.add(line)
        }
    }

    fun startOutputFlush() {
        scope.launch(Dispatchers.Default) {
            while (true) {
                // 终端会话面板不可见时降频；界面不在前台（uiVisible=false）同样降频。
                val terminalVisible = _terminalSessions.subscriptionCount.value > 0 ||
                    _activeTerminalSessionId.subscriptionCount.value > 0
                if (!isUiVisible() || !terminalVisible) {
                    delay(idleLogFlushMs)
                    continue
                }
                delay(logFlushMs)
                val mcVer = termuxRuntime.mcTerminalBuffer.version
                if (mcVer != lastMcBufferVersion) {
                    lastMcBufferVersion = mcVer
                    _mcTerminalSnapshot.value = termuxRuntime.mcTerminalBuffer.snapshot()
                }
                if (ptyBuffers.isNotEmpty()) {
                    var anyChanged = false
                    val nextMap = HashMap(_termuxSnapshots.value)
                    for ((id, buf) in ptyBuffers) {
                        val ver = buf.version
                        if (ptyRenderedVersions[id] != ver) {
                            ptyRenderedVersions[id] = ver
                            nextMap[id] = buf.snapshot()
                            anyChanged = true
                        }
                    }
                    if (anyChanged) {
                        _termuxSnapshots.value = nextMap
                    }
                }
                val batch = synchronized(terminalOutputBuffers) {
                    terminalOutputBuffers.mapValues { (_, buffer) -> buffer.snapshotAndClear() }
                        .filterValues { it.isNotEmpty() }
                }
                batch.forEach { (id, lines) ->
                    updateTerminalSession(id) { session ->
                        val additions = lines.map { TerminalLogProcessor.process(it, false) }
                        session.copy(lines = (session.lines + additions).takeLast(maxLogLines).toImmutableList())
                    }
                }
            }
        }
    }

    private val _termuxLines = MutableStateFlow<ImmutableList<String>>(persistentListOf())
    val termuxLines: StateFlow<ImmutableList<String>> = _termuxLines.asStateFlow()

    private val _termuxBusy = MutableStateFlow(false)
    val termuxBusy: StateFlow<Boolean> = _termuxBusy.asStateFlow()

    /** 执行 Termux shell 命令（IO 线程，输出实时追加到 termuxLines，命令回显 $ cmd） */
    fun execTermuxCommand(command: String) {
        if (command.isBlank() || _termuxBusy.value) return
        // 环境未初始化完成时禁止输入（bootstrap 下载/解压/装依赖中，命令必然失败）
        if (!isBootstrapped.value) {
            appendTermux(str(R.string.termux_not_ready))
            return
        }
        scope.launch {
            _termuxBusy.value = true
            try {
                // 命令执行前快速自愈：apt/pkg 新装包命令立即可用，无需重启
                withContext(Dispatchers.IO) {
                    termuxRuntime.refreshTermux()
                }
                appendTermux("$ " + command)
                val exit = withContext(Dispatchers.IO) {
                    termuxRuntime.execTermux(command) { line ->
                        appendTermux(line)
                    }
                }
                if (exit != 0) {
                    val hint = when (exit) {
                        126 -> str(R.string.termux_hint_126)
                        127 -> str(R.string.termux_hint_127)
                        else -> ""
                    }
                    appendTermux(str(R.string.term_exit_code, exit) + hint)
                    // 失败时输出环境诊断，便于定位根因
                    appendTermux(termuxRuntime.diagnoseCommand(command))
                }
            } catch (e: Exception) {
                appendTermux(str(R.string.term_exec_error, e.message))
            } finally {
                _termuxBusy.value = false
            }
        }
    }

    private val legacyTermuxBuffer = LogBuffer<String>(maxLogLines)

    /** 追加到旧版日志缓冲，由后台批处理协程发布，避免逐行触发重组。 */
    private fun appendTermux(line: String) {
        legacyTermuxBuffer.add(line)
    }

    fun startLegacyOutputFlush() {
        scope.launch(Dispatchers.Default) {
            while (true) {
                // 空闲降频：LogsScreen 不在前台、或 Activity 已停止（collectAsState 不销毁订阅数仍 >0）时，
                // 每 200ms 醒一次纯属浪费（App 退到后台仍每秒唤醒 5~10 次，是待机耗电的主要来源）。
                // 注意这里只延长"发布"的间隔，buffer 仍在持续接收，不会丢日志。
                if (!isUiVisible() || _termuxLines.subscriptionCount.value <= 0) {
                    delay(idleLogFlushMs)
                    continue
                }
                delay(logFlushMs)
                val batch = legacyTermuxBuffer.snapshotAndClear()
                if (batch.isNotEmpty()) {
                    val current = _termuxLines.value
                    _termuxLines.value = (current + batch).takeLast(maxLogLines).toImmutableList()
                }
            }
        }
    }

    private fun str(id: Int, vararg args: Any?): String =
        app.getString(id, *args)
}
