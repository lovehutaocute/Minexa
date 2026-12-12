package com.mineserve.mobile.ui.vm

import android.content.Context
import com.mineserve.mobile.R
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.runtime.PtyNative
import com.mineserve.mobile.runtime.PtyProcess
import com.mineserve.mobile.runtime.TermuxEnvState
import com.mineserve.mobile.runtime.TermuxRuntime
import com.mineserve.mobile.ui.LogBuffer
import com.mineserve.mobile.ui.TerminalContainer
import com.mineserve.mobile.ui.TerminalContainerStatus
import com.mineserve.mobile.ui.TerminalLogProcessor
import com.mineserve.mobile.ui.TerminalSession
import com.mineserve.mobile.ui.TerminalSessionType
import com.mineserve.mobile.ui.terminal.TerminalBuffer
import com.mineserve.mobile.ui.terminal.TerminalSnapshot
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    private val termuxEnvState: StateFlow<TermuxEnvState>,
    private val isUiVisible: () -> Boolean,
    private val maxLogLines: Int,
    private val logFlushMs: Long,
    private val idleLogFlushMs: Long
) {
    private val terminalMutex = Mutex()
    @Volatile private var interactiveTerminalSessionId: String? = null
    private val ptyShells = ConcurrentHashMap<String, PtyProcess>()
    private val spawningShellIds = ConcurrentHashMap.newKeySet<String>()
    private val ptyBuffers = ConcurrentHashMap<String, TerminalBuffer>()
    private val ptyDims = ConcurrentHashMap<String, Pair<Int, Int>>()
    private val ptyRenderedVersions = ConcurrentHashMap<String, Long>()
    @Volatile private var lastMcBufferVersion = -1L

    private val containerCounters = ConcurrentHashMap<String, AtomicInteger>().apply {
        put(TerminalContainer.Native.key, AtomicInteger(2))
    }

    private val _mcTerminalSnapshot = MutableStateFlow(termuxRuntime.mcTerminalBuffer.snapshot())
    val mcTerminalSnapshot: StateFlow<TerminalSnapshot> = _mcTerminalSnapshot.asStateFlow()

    private var containerRefreshJob: Job? = null

    private val _sessionSnapshots = MutableStateFlow<Map<String, TerminalSnapshot>>(emptyMap())
    val sessionSnapshots: StateFlow<Map<String, TerminalSnapshot>> = _sessionSnapshots.asStateFlow()

    // 初始构造不做磁盘 stat（避免 McViewModel.init 在主线程探测 nativeLibraryDir），
    // 原生 Shell 与 PRoot 可用状态由紧随其后的 IO 协程 refreshTerminalContainers() 补齐。
    private val _terminalContainers = MutableStateFlow(
        buildContainerStatuses(syncProotCheck = false, nativeReadyOverride = isBootstrapped.value)
    )
    val terminalContainers: StateFlow<List<TerminalContainerStatus>> = _terminalContainers.asStateFlow()

    private val _terminalSessions = MutableStateFlow(
        listOf(
            TerminalSession("minecraft", str(R.string.mc_console_label), TerminalSessionType.Minecraft),
            TerminalSession(
                id = "native-1",
                name = sessionTitle(TerminalContainer.Native, 1),
                type = TerminalSessionType.Container,
                container = TerminalContainer.Native
            )
        )
    )
    val terminalSessions: StateFlow<List<TerminalSession>> = _terminalSessions.asStateFlow()
    private val _activeTerminalSessionId = MutableStateFlow("minecraft")
    val activeTerminalSessionId: StateFlow<String> = _activeTerminalSessionId.asStateFlow()

    init {
        scope.launch {
            termuxEnvState.collect { state ->
                _terminalContainers.update { list ->
                    list.map { item ->
                        if (item.container == TerminalContainer.Termux) {
                            item.copy(ready = state.installed)
                        } else {
                            item
                        }
                    }
                }
                refreshTerminalContainers()
            }
        }
    }

    fun refreshTerminalContainers() {
        containerRefreshJob?.cancel()
        containerRefreshJob = scope.launch {
            val (nativeReady, prootReady) = withContext(Dispatchers.IO) {
                val native = isBootstrapped.value || termuxRuntime.hasNativeShell()
                val proot = ProotDistro.entries.associateWith { distro ->
                    termuxRuntime.prootContainerState(distro).shellUsable
                }
                native to proot
            }
            // 读取最新 termuxEnvState 后再写回列表，避免慢速 IO 扫描把刚更新的 Termux 状态覆盖回旧值
            _terminalContainers.value = buildContainerStatuses(
                syncProotCheck = false,
                nativeReadyOverride = nativeReady,
                prootReadyOverrides = prootReady
            )
        }
    }

    private fun buildContainerStatuses(
        syncProotCheck: Boolean,
        nativeReadyOverride: Boolean? = null,
        prootReadyOverrides: Map<ProotDistro, Boolean>? = null
    ): List<TerminalContainerStatus> = buildList {
        add(
            TerminalContainerStatus(
                container = TerminalContainer.Native,
                ready = nativeReadyOverride ?: (isBootstrapped.value || termuxRuntime.hasNativeShell())
            )
        )
        add(
            TerminalContainerStatus(
                container = TerminalContainer.Termux,
                ready = termuxEnvState.value.installed
            )
        )
        ProotDistro.entries.forEach { distro ->
            val ready = prootReadyOverrides?.get(distro) ?: if (syncProotCheck) {
                termuxRuntime.prootContainerState(distro).shellUsable
            } else {
                false
            }
            add(TerminalContainerStatus(TerminalContainer.Proot(distro), ready))
        }
    }

    private fun sessionTitle(container: TerminalContainer, index: Int): String = when (container) {
        is TerminalContainer.Native -> str(R.string.term_container_native_session, index)
        is TerminalContainer.Termux -> str(R.string.term_container_termux_session, index)
        is TerminalContainer.Proot -> str(R.string.term_container_proot_session, container.distro.shortName, index)
    }

    fun createTerminalSession(container: TerminalContainer = TerminalContainer.Native) {
        val next = containerCounters
            .getOrPut(container.key) { AtomicInteger(1) }
            .getAndIncrement()
        val id = "${container.key}-${System.nanoTime()}"
        val session = TerminalSession(
            id = id,
            name = sessionTitle(container, next),
            type = TerminalSessionType.Container,
            container = container
        )
        _terminalSessions.update { it + session }
        _activeTerminalSessionId.value = id
    }

    fun selectTerminalSession(id: String) { _activeTerminalSessionId.value = id }

    fun closeTerminalSession(id: String) {
        val session = _terminalSessions.value.firstOrNull { it.id == id } ?: return
        if (session.type == TerminalSessionType.Minecraft) return
        var nextActive: String? = null
        _terminalSessions.update { list ->
            val idx = list.indexOfFirst { it.id == id }
            val remaining = list.filterNot { it.id == id }
            if (_activeTerminalSessionId.value == id) {
                val pick = remaining.getOrNull((idx - 1).coerceAtLeast(0)) ?: remaining.firstOrNull()
                nextActive = pick?.id ?: "minecraft"
            }
            remaining
        }
        synchronized(terminalOutputBuffers) { terminalOutputBuffers.remove(id) }
        spawningShellIds.remove(id)
        ptyShells.remove(id)?.destroyForcibly()
        ptyBuffers.remove(id)
        ptyDims.remove(id)
        ptyRenderedVersions.remove(id)
        _sessionSnapshots.update { it - id }
        nextActive?.let { _activeTerminalSessionId.value = it }
    }

    /** 关闭指定容器关联的所有终端会话（卸载/重装容器前调用，防止句柄占用）。 */
    fun closeSessionsFor(container: TerminalContainer) {
        val ids = _terminalSessions.value
            .filter { it.container == container }
            .map { it.id }
        ids.forEach(::closeTerminalSession)
    }

    fun isPtyAvailable(): Boolean = PtyNative.isAvailable()

    fun ensureContainerInteractiveShell(id: String) {
        if (!PtyNative.isAvailable()) return
        val session = _terminalSessions.value.firstOrNull { it.id == id } ?: return
        val container = session.container ?: return
        if (session.type != TerminalSessionType.Container) return
        val existing = ptyShells[id]
        if (existing != null && existing.isAlive) return
        if (!spawningShellIds.add(id)) return

        scope.launch(Dispatchers.IO) {
            try {
                // 二次检查避免重复启动
                if (ptyShells[id]?.isAlive == true) return@launch
                if (_terminalSessions.value.none { it.id == id }) return@launch
                val (cols, rows) = ptyDims[id] ?: (80 to 24)
                val buffer = ptyBuffers.getOrPut(id) { TerminalBuffer(cols, rows) }

                val ready = when (container) {
                    is TerminalContainer.Native -> isBootstrapped.value || termuxRuntime.hasNativeShell()
                    is TerminalContainer.Termux -> termuxEnvState.value.installed || termuxRuntime.isTermuxEnvReady()
                    is TerminalContainer.Proot -> termuxRuntime.prootContainerState(container.distro).shellUsable
                }
                if (!ready) {
                    val hint = when (container) {
                        is TerminalContainer.Native -> str(R.string.term_container_not_ready_native)
                        is TerminalContainer.Termux -> str(R.string.term_container_not_ready_termux)
                        is TerminalContainer.Proot -> str(R.string.term_container_not_ready_proot, container.distro.displayName)
                    }
                    buffer.feedText("\r\n$hint\r\n")
                    publishBufferSnapshot(id, buffer)
                    return@launch
                }

                val proc = termuxRuntime.startContainerInteractiveShell(
                    container = container,
                    cols = cols,
                    rows = rows,
                    onRawBytes = { bytes, len ->
                        buffer.feedBytes(bytes, len)
                    },
                    onExit = { code ->
                        ptyShells.remove(id)
                        buffer.feedText("\r\n[${session.name} exited with code $code]\r\n")
                        updateTerminalSession(id) { it.copy(busy = false) }
                    }
                )
                if (proc == null) {
                    buffer.feedText("\r\n[${session.name}] ${str(R.string.term_container_spawn_failed)}\r\n")
                    publishBufferSnapshot(id, buffer)
                    return@launch
                }
                if (_terminalSessions.value.none { it.id == id }) {
                    proc.destroyForcibly()
                    return@launch
                }
                ptyShells[id] = proc
                updateTerminalSession(id) { it.copy(busy = true) }
            } finally {
                spawningShellIds.remove(id)
            }
        }
    }

    private fun publishBufferSnapshot(id: String, buf: TerminalBuffer) {
        _sessionSnapshots.update { it + (id to buf.snapshot()) }
        ptyRenderedVersions[id] = buf.version
    }

    fun sendTerminalRawBytes(id: String, bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        if (id == "minecraft") {
            return termuxRuntime.sendMcRawBytes(bytes)
        }
        val proc = ptyShells[id]
        if (proc == null || !proc.isAlive) {
            ensureContainerInteractiveShell(id)
            return false
        }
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
        publishBufferSnapshot(id, buf)
    }

    fun executeTerminalCommand(id: String, command: String) {
        if (command.isBlank()) return
        val session = _terminalSessions.value.firstOrNull { it.id == id } ?: return
        val container = session.container ?: return
        if (session.type != TerminalSessionType.Container) return

        val activePty = ptyShells[id]?.takeIf { it.isAlive }
        if (activePty != null) {
            runCatching { activePty.writeRaw((command + "\r").toByteArray(Charsets.UTF_8)) }
            return
        }
        if (PtyNative.isAvailable()) {
            ensureContainerInteractiveShell(id)
            return
        }

        scope.launch {
            terminalMutex.withLock {
                updateTerminalSession(id) { it.copy(busy = true) }
                enqueueTerminalLine(id, "$ $command")
                interactiveTerminalSessionId = id
                try {
                    if (container == TerminalContainer.Native) {
                        withContext(Dispatchers.IO) { termuxRuntime.refreshTermux() }
                    }
                    val exit = withContext(Dispatchers.IO) {
                        termuxRuntime.execContainerCommand(container, command) { line -> enqueueTerminalLine(id, line) }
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

    /** 向当前容器会话中的命令发送一行 stdin（非 PTY 回退模式）。 */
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
            publishBufferSnapshot(id, buf)
        }
        updateTerminalSession(id) { it.copy(lines = persistentListOf()) }
    }

    private fun updateTerminalSession(id: String, transform: (TerminalSession) -> TerminalSession) {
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
            var lastActiveOutputMs = 0L
            while (true) {
                val terminalVisible = _terminalSessions.subscriptionCount.value > 0 ||
                    _activeTerminalSessionId.subscriptionCount.value > 0
                if (!isUiVisible() || !terminalVisible) {
                    delay(idleLogFlushMs)
                    continue
                }
                val now = android.os.SystemClock.uptimeMillis()
                val stepMs = if (now - lastActiveOutputMs < 500L) minOf(logFlushMs, 33L) else logFlushMs
                delay(stepMs)
                var hadUpdate = false
                val mcVer = termuxRuntime.mcTerminalBuffer.version
                if (mcVer != lastMcBufferVersion) {
                    lastMcBufferVersion = mcVer
                    _mcTerminalSnapshot.value = termuxRuntime.mcTerminalBuffer.snapshot()
                    hadUpdate = true
                }
                if (ptyBuffers.isNotEmpty()) {
                    var anyChanged = false
                    val nextMap = HashMap(_sessionSnapshots.value)
                    for ((id, buf) in ptyBuffers) {
                        val ver = buf.version
                        if (ptyRenderedVersions[id] != ver) {
                            ptyRenderedVersions[id] = ver
                            nextMap[id] = buf.snapshot()
                            anyChanged = true
                        }
                    }
                    if (anyChanged) {
                        _sessionSnapshots.value = nextMap
                        hadUpdate = true
                    }
                }
                val batch = synchronized(terminalOutputBuffers) {
                    terminalOutputBuffers.mapValues { (_, buffer) -> buffer.snapshotAndClear() }
                        .filterValues { it.isNotEmpty() }
                }
                if (batch.isNotEmpty()) {
                    hadUpdate = true
                    batch.forEach { (id, lines) ->
                        updateTerminalSession(id) { session ->
                            val additions = lines.map { TerminalLogProcessor.process(it, false) }
                            session.copy(lines = (session.lines + additions).takeLast(maxLogLines).toImmutableList())
                        }
                    }
                }
                if (hadUpdate) {
                    lastActiveOutputMs = android.os.SystemClock.uptimeMillis()
                }
            }
        }
    }

    private val _termuxLines = MutableStateFlow<ImmutableList<String>>(persistentListOf())
    val termuxLines: StateFlow<ImmutableList<String>> = _termuxLines.asStateFlow()

    private val _termuxBusy = MutableStateFlow(false)
    val termuxBusy: StateFlow<Boolean> = _termuxBusy.asStateFlow()

    /** 执行原生 shell 命令（供旧版日志页使用） */
    fun execTermuxCommand(command: String) {
        if (command.isBlank() || _termuxBusy.value) return
        if (!isBootstrapped.value) {
            appendTermux(str(R.string.termux_not_ready))
            return
        }
        scope.launch {
            _termuxBusy.value = true
            try {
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

    private fun appendTermux(line: String) {
        legacyTermuxBuffer.add(line)
    }

    fun startLegacyOutputFlush() {
        scope.launch(Dispatchers.Default) {
            while (true) {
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
