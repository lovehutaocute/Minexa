package com.mineserve.mobile.runtime

import android.os.Process as AndroidProcess
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.mineserve.mobile.server.BdsSupport
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * 负责运行时诊断与资源采样：页大小探测、命令环境诊断、孤儿服务端进程清理、
 * native 崩溃 logcat 抓取，以及服务端/整机内存与 CPU 使用率采样。
 *
 * 从 [TermuxRuntime] 拆出，隔离所有 `/proc` 与 `/sys/devices/system/cpu` 读取逻辑，
 * 便于独立单测与演进。
 */
internal class RuntimeDiagnosticsSampler(
    private val paths: RuntimePaths,
    private val logger: RuntimeSessionLogger,
    private val isInstallerReady: () -> Boolean,
    private val isCommandInstalled: (String) -> Boolean,
    private val processLock: Any,
    private val mcProcessProvider: () -> Process?,
    private val mcPidProvider: () -> Int?,
    private val setMcPid: (Int?) -> Unit,
    private val mcServerPidProvider: () -> Int?,
    private val setMcServerPid: (Int?) -> Unit
) {
    private data class ProcEntry(val pid: Int, val parentPid: Int, val comm: String, val cmdline: String)

    // 进程级 CPU 采样基线：只在服务器启动/重启后建立，避免把停机时间计入使用率。
    @Volatile private var cpuBaselinePid: Int? = null
    @Volatile private var cpuBaselineStartTime: Long = 0L
    @Volatile private var cpuBaselineJiffies: Long = 0L
    @Volatile private var cpuBaselineAtElapsedMs: Long = 0L
    @Volatile private var lastMcCpuPercent: Int? = null

    // 整机 CPU 采样基线（/proc/stat 首行）。与进程级基线无关。
    @Volatile private var deviceCpuBaseline: DeviceCpuMath.Sample? = null

    // Android 8+ / Android 17 SELinux 禁止普通应用访问 /proc/stat；首次失败后缓存不可用标记，
    // 避免周期性触发无效系统调用与 `avc: denied { getattr } for path="/proc/stat"` 审计刷屏。
    @Volatile internal var procStatUnavailable: Boolean = false
    internal var procStatFile: File = File("/proc/stat")

    // cpufreq 频率比读数的平滑状态与短缓存：同一秒内的重复调用直接复用，跨窗口做 EMA 阻尼。
    @Volatile private var smoothedFreqCpu: Double? = null
    @Volatile private var cachedFreqCpuPercent: Int? = null
    @Volatile private var cachedFreqCpuAtMs: Long = 0L
    private var cachedCoreCount: Int = 0

    /** 设备内存页大小（16KB 页设备无法执行 4KB 页对齐的旧 ELF）。 */
    fun pageSize(): String {
        val sysPage = runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }.getOrNull()
        if (sysPage != null && sysPage > 0L) return sysPage.toString()
        return try {
            val pb = ProcessBuilder("/system/bin/getconf", "PAGE_SIZE").redirectErrorStream(true).start()
            val exited = pb.waitFor(2, TimeUnit.SECONDS)
            if (!exited) {
                pb.destroyForcibly()
                "未知"
            } else {
                pb.inputStream.bufferedReader().use { it.readText() }.trim().ifEmpty { "未知" }
            }
        } catch (_: Exception) { "未知" }
    }

    /** 诊断单个命令的执行环境，返回包含原生组件与已装 JDK 列表的多行文本。 */
    fun diagnoseCommand(cmd: String): String {
        val sb = StringBuilder()
        sb.append("[诊断] 原生运行环境就绪: ${isInstallerReady()}")
        sb.append("\n  内存页大小: " + pageSize())
        sb.append("\n  运行目录: ${paths.nativeRuntimeDir.absolutePath}")
        sb.append("\n  原生 Shell: ${paths.nativeShellBinary()?.let { fileInfo(it) } ?: "缺失"}")
        sb.append("\n  原生 PRoot: ${paths.nativeProotBinary()?.let { fileInfo(it) } ?: "缺失"}")
        sb.append("\n  原生 PRoot Loader: ${paths.nativeProotLoader()?.let { fileInfo(it) } ?: "缺失"}")
        sb.append("\n  原生 PHP Loader: ${paths.nativePhpLoader()?.let { fileInfo(it) } ?: "缺失"}")
        sb.append("\n  原生 JVM 启动器: ${FclLaunchSpecBuilder.findLauncherBinary(paths.bundledLibDir)?.let { fileInfo(it) } ?: "缺失"}")
        val first = cmd.trim().split(Regex("\\s+")).firstOrNull { it.isNotEmpty() }
        if (first != null) {
            sb.append("\n  命令 $first 可用: ${isCommandInstalled(first)}")
            val binInNative = File(paths.nativeRuntimeDir, "bin/$first")
            if (binInNative.exists()) sb.append("\n  native-runtime/bin/$first: ${fileInfo(binInNative)}")
        }
        val jvmDirs = File(paths.nativeRuntimeDir, "lib/jvm").listFiles()?.filter { it.isDirectory }.orEmpty()
        sb.append("\n  已装 Termux JDK: ${if (jvmDirs.isEmpty()) "无" else jvmDirs.joinToString { it.name }}")
        return sb.toString()
    }

    private fun fileInfo(f: File): String {
        if (!f.exists()) return "不存在"
        val isLink = try { Files.isSymbolicLink(f.toPath()) } catch (_: Exception) { false }
        val target = if (isLink) {
            " → " + (try { Files.readSymbolicLink(f.toPath()).toString() } catch (_: Exception) { "?" })
        } else ""
        val exec = if (f.canExecute()) "可执行" else "无exec位"
        var shebang = ""
        if (f.isFile) {
            try {
                val head = f.bufferedReader().use { it.readLine() }?.take(120) ?: ""
                if (head.startsWith("#!")) shebang = " | shebang: $head"
            } catch (_: Exception) {}
        }
        val type = if (isLink) "符号链接" else if (f.isDirectory) "目录" else "文件"
        return "$type$target $exec$shebang"
    }

    /** 清理残留孤儿 MC / BDS 进程，避开当前受托管进程及其后代。 */
    fun killOrphanMcProcess(serverDir: File?) {
        try {
            val target = serverDir?.absolutePath
            val trackedPid = synchronized(processLock) {
                if (mcProcessProvider()?.isAlive == true) mcPidProvider() else null
            }
            val protectedPids: Set<Int> = if (trackedPid != null) {
                descendantPids(trackedPid) + trackedPid
            } else {
                emptySet()
            }
            File("/proc").listFiles()?.forEach { f ->
                val name = f.name
                if (name.isEmpty() || !name.all { it.isDigit() }) return@forEach
                val pid = name.toIntOrNull() ?: return@forEach
                if (pid in protectedPids) return@forEach
                if (pid == AndroidProcess.myPid()) return@forEach
                val cmdline = try {
                    File(f, "cmdline").readText().replace('\u0000', ' ')
                } catch (_: Exception) { return@forEach }
                val isJavaMc = cmdline.contains("java") && if (target != null) {
                    matchesManagedServer(cmdline, target)
                } else {
                    cmdline.contains(".jar") && cmdline.contains("nogui")
                }
                val isBds = target != null &&
                    cmdline.contains(BdsSupport.ENTRY_NAME) &&
                    runCatching { File(f, "cwd").canonicalPath == target }.getOrDefault(false)
                val isMc = isJavaMc || isBds
                val ambiguousWhenRunning = target == null &&
                    synchronized(processLock) { mcProcessProvider()?.isAlive == true }
                if (isMc && !ambiguousWhenRunning) {
                    Log.w(TAG, "killOrphanMcProcess: killing orphan pid=$pid (${cmdline.take(140)})")
                    logger.emitLog("[startMc] 清理残留服务器进程 pid=$pid")
                    runCatching { AndroidProcess.killProcess(pid) }
                    runCatching {
                        val deadline = System.currentTimeMillis() + 3000
                        while (System.currentTimeMillis() < deadline) {
                            if (!File("/proc/$pid").exists()) break
                            Thread.sleep(100)
                        }
                    }
                } else if (isMc) {
                    Log.i(TAG, "killOrphanMcProcess: 服务端运行中且未指定目标目录，跳过 pid=$pid 以免误杀")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "killOrphanMcProcess: ${e.message}")
        }
    }

    private fun descendantPids(rootPid: Int): Set<Int> = runCatching {
        val parents = File("/proc").listFiles().orEmpty().mapNotNull { dir ->
            val pid = dir.name.toIntOrNull() ?: return@mapNotNull null
            val raw = File(dir, "stat").takeIf { it.isFile }?.readText() ?: return@mapNotNull null
            val close = raw.lastIndexOf(')')
            if (close <= 0) return@mapNotNull null
            val parent = raw.substring(close + 1).trim().split(Regex("\\s+")).getOrNull(1)
                ?.toIntOrNull() ?: return@mapNotNull null
            pid to parent
        }.toMap()
        val result = mutableSetOf<Int>()
        var frontier = setOf(rootPid)
        repeat(32) {
            val next = parents.filterValues { it in frontier }.keys - result - rootPid
            if (next.isEmpty()) return@repeat
            result.addAll(next)
            frontier = next
        }
        result
    }.getOrDefault(emptySet())

    /** 进程以 native 信号退出时，从 logcat 里抢下 abort message / backtrace。 */
    fun captureNativeAbortIfNeeded(pid: Int, exitCode: Int) {
        if (exitCode !in NATIVE_ABORT_EXIT_CODES) return
        if (pid <= 0) {
            logger.lastNativeAbortDiagnostics =
                "--- native abort 诊断 (exit=$exitCode, SIG${exitCode - 128}) ---\n" +
                    "(未获取到 java 进程 pid：进程在写出 pid 探针前就已退出，无法按 pid 抓取 logcat)"
            return
        }
        val dump = runCatching { readLogcatForPid(pid) }.getOrDefault("")
        val block = buildString {
            appendLine("--- native abort 诊断 (pid=$pid, exit=$exitCode, SIG${exitCode - 128}) ---")
            if (dump.isBlank()) {
                appendLine("(未采集到 logcat 输出：系统可能禁止本应用读取日志，或该进程尚未产生日志条目)")
            } else {
                append(dump)
            }
        }
        logger.lastNativeAbortDiagnostics = block
        Log.w(TAG, block)
        logger.emitLog("[crash] exit=$exitCode 属 native 信号退出，已抓取 abort 诊断（见崩溃报告）")
    }

    private fun readLogcatForPid(pid: Int): String {
        val proc = try {
            ProcessBuilder(
                "/system/bin/logcat", "-d", "-v", "threadtime", "--pid", pid.toString(), "-t", "600"
            ).redirectErrorStream(true).start()
        } catch (e: Exception) {
            Log.w(TAG, "启动 logcat 失败: ${e.message}")
            return ""
        }
        val raw = runCatching {
            proc.inputStream.bufferedReader().use { it.readText() }
        }.getOrDefault("")
        val finished = runCatching { proc.waitFor(3, TimeUnit.SECONDS) }.getOrDefault(false)
        if (!finished) runCatching { proc.destroyForcibly() }

        val lines = raw.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return ""
        val kept = lines.filter { line -> NATIVE_ABORT_MARKERS.any { line.contains(it, ignoreCase = true) } }
        val chosen = if (kept.isNotEmpty()) kept else lines.takeLast(ABORT_TAIL_FALLBACK_LINES)
        return chosen.take(ABORT_MAX_LINES).joinToString("\n")
    }

    /** 服务端当前实际内存占用（MB）；未运行或读取失败时返回 0。 */
    fun mcProcessMemoryMb(): Long {
        return try {
            val process = mcProcessProvider()
            if (process?.isAlive != true) return 0L
            processStat(process)?.let { stat ->
                val rssKb = procVmRssKb(stat.pid)
                if (rssKb > 0L) return rssKb / 1024
                if (stat.rssPages > 0L) {
                    val pageBytes = systemPageBytes()
                    return stat.rssPages * pageBytes / (1024 * 1024)
                }
            }
            0L
        } catch (_: Exception) {
            0L
        }
    }

    /** 进程 CPU 使用率（%）：按可用核心数归一化到 0..100；无读数返回 null。 */
    fun mcProcessCpuPercent(): Int? {
        val process = mcProcessProvider()
        val running = process?.isAlive == true
        if (!running) {
            cpuBaselinePid = null
            cpuBaselineStartTime = 0L
            cpuBaselineAtElapsedMs = 0L
            cpuBaselineJiffies = 0L
            lastMcCpuPercent = null
            return null
        }
        return try {
            val stat = processStat(process) ?: return null
            val pid = stat.pid
            val startTime = stat.startTime
            val jiffies = stat.totalJiffies
            val now = SystemClock.elapsedRealtime()
            if (cpuBaselinePid != pid || cpuBaselineStartTime != startTime || cpuBaselineAtElapsedMs <= 0L) {
                cpuBaselinePid = pid
                cpuBaselineStartTime = startTime
                cpuBaselineJiffies = jiffies
                cpuBaselineAtElapsedMs = now
                lastMcCpuPercent = null
                return null
            }
            val deltaJiffies = jiffies - cpuBaselineJiffies
            val deltaMs = now - cpuBaselineAtElapsedMs
            if (deltaMs < MIN_CPU_SAMPLE_WINDOW_MS && lastMcCpuPercent != null) {
                return lastMcCpuPercent
            }
            val percent = McProcessCpuMath.percent(
                jiffiesNow = jiffies,
                jiffiesPrev = cpuBaselineJiffies,
                elapsedMs = deltaMs,
                tickHertz = clockTicksPerSecond(),
                cores = availableProcessorCount()
            )
            if (percent == null && deltaJiffies >= 0L && deltaMs > 0L) {
                cpuBaselinePid = pid
                cpuBaselineStartTime = startTime
                cpuBaselineJiffies = jiffies
                cpuBaselineAtElapsedMs = now
            }
            if (percent != null) {
                cpuBaselinePid = pid
                cpuBaselineStartTime = startTime
                cpuBaselineJiffies = jiffies
                cpuBaselineAtElapsedMs = now
                lastMcCpuPercent = percent
            }
            percent
        } catch (_: Exception) {
            null
        }
    }

    /** 整机 CPU 总使用率（%），0..100；主路径读 `/proc/stat`，不可用时回退算力加权 + 平滑 cpufreq。 */
    fun deviceCpuPercent(): Int? {
        runCatching { deviceCpuPercentFromProcStat() }.getOrNull()?.let { return it }
        return runCatching { deviceCpuPercentFromFreqs() }.getOrNull()
    }

    internal fun resolveProcessRootPid(process: Process): Int? =
        processPid(process) ?: findMcChildPid()

    internal fun sampleProcStatLine(firstLine: String): Int? {
        val sample = DeviceCpuMath.parse(firstLine) ?: return null
        val prev = deviceCpuBaseline
        deviceCpuBaseline = sample
        return if (prev == null) null else DeviceCpuMath.percent(sample, prev)
    }

    private fun deviceCpuPercentFromFreqs(): Int? {
        val now = SystemClock.elapsedRealtime()
        val cached = cachedFreqCpuPercent
        if (cached != null && now - cachedFreqCpuAtMs < FREQ_CPU_CACHE_MS) return cached
        val cpuBase = File("/sys/devices/system/cpu")
        val coreDirs = cpuBase.listFiles { f ->
            f.isDirectory && f.name.startsWith("cpu") &&
                f.name.length > 3 && f.name.substring(3).all { it.isDigit() }
        } ?: return null
        if (coreDirs.isEmpty()) return null
        val freqs = coreDirs.mapNotNull { dir ->
            val onlineFile = File(dir, "online")
            val online = if (onlineFile.isFile) {
                readLongFromFile(onlineFile) != 0L
            } else {
                true
            }
            val capacity = readLongFromFile(File(dir, "cpu_capacity")).coerceAtLeast(0L)
            val freqDir = File(dir, "cpufreq")
            val min = readLongFromFile(File(freqDir, "cpuinfo_min_freq"))
            val max = readLongFromFile(File(freqDir, "cpuinfo_max_freq"))
            if (!online) {
                if (max <= 0L && capacity <= 0L) null
                else DeviceCpuMath.CoreFreq(
                    curKhz = 0L,
                    minKhz = min.coerceAtLeast(0L),
                    maxKhz = max.coerceAtLeast(0L),
                    capacityWeight = capacity,
                    online = false
                )
            } else {
                val cur = readLongFromFile(File(freqDir, "scaling_cur_freq"))
                if (cur < 0L || min < 0L || max < 0L) null
                else DeviceCpuMath.CoreFreq(
                    curKhz = cur,
                    minKhz = min,
                    maxKhz = max,
                    capacityWeight = capacity,
                    online = true
                )
            }
        }
        val rawPercent = DeviceCpuMath.percentFromFreqs(freqs) ?: return null
        val smoothed = DeviceCpuMath.smoothFreqPercent(rawPercent, smoothedFreqCpu)
        smoothedFreqCpu = smoothed
        val result = smoothed.roundToInt().coerceIn(0, 100)
        cachedFreqCpuPercent = result
        cachedFreqCpuAtMs = now
        return result
    }

    private fun readLongFromFile(file: File): Long = try {
        if (!file.isFile) -1L
        else file.bufferedReader().use { it.readLine()?.trim()?.toLongOrNull() } ?: -1L
    } catch (_: Exception) {
        -1L
    }

    private fun deviceCpuPercentFromProcStat(): Int? {
        if (procStatUnavailable) return null
        val firstLine: String? = try {
            val statFile = procStatFile
            if (!statFile.isFile) {
                procStatUnavailable = true
                return null
            }
            statFile.bufferedReader().use { it.readLine() }
        } catch (_: Exception) {
            procStatUnavailable = true
            return null
        }
        if (firstLine == null) {
            procStatUnavailable = true
            return null
        }
        return sampleProcStatLine(firstLine)
    }

    private fun availableProcessorCount(): Int {
        if (cachedCoreCount <= 0) {
            val conf = runCatching { Os.sysconf(OsConstants._SC_NPROCESSORS_CONF).toInt() }.getOrDefault(0)
            cachedCoreCount = if (conf > 0) conf else {
                runCatching { Runtime.getRuntime().availableProcessors() }.getOrDefault(1).coerceAtLeast(1)
            }
        }
        return cachedCoreCount
    }

    private fun procVmRssKb(pid: Int): Long = runCatching {
        if (pid <= 0) return@runCatching 0L
        File("/proc/$pid/status").takeIf { it.isFile }?.readText()?.lineSequence()?.firstNotNullOfOrNull { line ->
            line.trim().takeIf { it.startsWith("VmRSS:") }?.substringAfter("VmRSS:")
                ?.substringBefore(" kB")?.trim()?.toLongOrNull()
        } ?: 0L
    }.getOrDefault(0L)

    private fun systemPageBytes(): Long = runCatching {
        Os.sysconf(OsConstants._SC_PAGESIZE)
    }.getOrDefault(4096L)

    private fun clockTicksPerSecond(): Long = runCatching {
        Os.sysconf(OsConstants._SC_CLK_TCK)
    }.getOrDefault(100L)

    private fun processStat(process: Process?): McProcessCpuMath.ProcPidStat? {
        if (process?.isAlive != true) return null
        return try {
            val knownServerPid = mcServerPidProvider()
            if (knownServerPid != null && File("/proc/$knownServerPid/stat").isFile) {
                readProcStat(knownServerPid)
            } else {
                val rootPid = mcPidProvider() ?: processPid(process)?.also { setMcPid(it) }
                    ?: findMcChildPid()?.also { setMcPid(it) }
                if (rootPid == null) {
                    null
                } else {
                    val pid = findServerPid(rootPid)
                    if (pid == null) null else {
                        setMcServerPid(pid)
                        readProcStat(pid)
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readProcStat(pid: Int): McProcessCpuMath.ProcPidStat? {
        val stat = File("/proc/$pid/stat").readText()
        return McProcessCpuMath.parseProcPidStat(stat)
    }

    private fun processPid(process: Process): Int? {
        if (process is PtyProcess) return process.pid
        runCatching {
            (process.javaClass.getMethod("pid").invoke(process) as? Long)?.toInt()
        }.getOrNull()?.let { if (it > 0) return it }
        runCatching {
            val field = process.javaClass.getDeclaredField("pid")
            field.isAccessible = true
            field.getInt(process)
        }.getOrNull()?.let { if (it > 0) return it }
        return Regex("""\bpid=(\d+)""").find(process.toString())?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    private fun findServerPid(rootPid: Int): Int? = runCatching {
        val entries = File("/proc").listFiles().orEmpty().mapNotNull { dir ->
            if (!dir.name.all(Char::isDigit)) return@mapNotNull null
            val raw = try {
                File(dir, "stat").takeIf { it.isFile }?.readText() ?: return@mapNotNull null
            } catch (_: Exception) { return@mapNotNull null }
            val open = raw.indexOf('(')
            val close = raw.lastIndexOf(')')
            if (open < 0 || close <= open) return@mapNotNull null
            val fields = raw.substring(close + 1).trim().split(Regex("\\s+"))
            val pid = dir.name.toIntOrNull() ?: return@mapNotNull null
            val parent = fields.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
            val cmdline = try {
                File(dir, "cmdline").readText()
            } catch (_: Exception) { return@mapNotNull null }
            ProcEntry(pid, parent, raw.substring(open + 1, close), cmdline)
        }
        val byPid = entries.associateBy { it.pid }
        fun isDescendant(pid: Int): Boolean {
            var current = byPid[pid]?.parentPid
            repeat(32) {
                if (current == rootPid) return true
                current = byPid[current]?.parentPid
            }
            return false
        }
        entries.filter { it.pid == rootPid || isDescendant(it.pid) }
            .filter { entry ->
                val base = entry.cmdline.substringBefore('\u0000').substringAfterLast('/')
                entry.comm == "java" || base == "java" ||
                    entry.comm == "liblaunch.so" || base == "liblaunch.so" ||
                    entry.comm == "bedrock_server" || base == "bedrock_server" ||
                    entry.comm == "box64" || base == "box64"
            }
            .maxByOrNull { entry ->
                val base = entry.cmdline.substringBefore('\u0000').substringAfterLast('/')
                when {
                    entry.comm == "bedrock_server" || base == "bedrock_server" -> 5
                    entry.cmdline.contains(".jar") -> 4
                    entry.comm == "box64" || base == "box64" -> 3
                    entry.cmdline.contains(TermuxRuntime.GUEST_SERVER_DIR) -> 2
                    entry.cmdline.contains(paths.installer.rootDir.absolutePath) -> 2
                    else -> 1
                }
            }
            ?.pid
    }.getOrNull()

    private fun findMcChildPid(): Int? = try {
        val parentPid = AndroidProcess.myPid().toString()
        File("/proc").listFiles()?.firstNotNullOfOrNull { dir ->
            if (!dir.name.all(Char::isDigit)) return@firstNotNullOfOrNull null
            val stat = File(dir, "stat").takeIf { it.isFile }?.readText() ?: return@firstNotNullOfOrNull null
            val end = stat.lastIndexOf(')').takeIf { it > 0 } ?: return@firstNotNullOfOrNull null
            val fields = stat.substring(end + 1).trim().split(Regex("\\s+"))
            if (fields.getOrNull(1) != parentPid) return@firstNotNullOfOrNull null
            val cmdline = File(dir, "cmdline").takeIf { it.isFile }?.readText().orEmpty()
            if (cmdline.contains(paths.installer.rootDir.absolutePath) ||
                cmdline.contains(TermuxRuntime.GUEST_SERVER_DIR)
            ) dir.name.toIntOrNull() else null
        }
    } catch (_: Exception) {
        null
    }

    companion object {
        private const val TAG = "RuntimeDiagnostics"
        private const val FREQ_CPU_CACHE_MS = 1_000L
        private const val MIN_CPU_SAMPLE_WINDOW_MS = 200L
        private val NATIVE_ABORT_EXIT_CODES = setOf(134, 135, 136, 139)
        private val NATIVE_ABORT_MARKERS = listOf(
            "Abort message", "Fatal signal", "signal 6", "signal 11", "SIGABRT", "SIGSEGV",
            "backtrace", "Cmdline", "pid:", "Check failed", "JVM abort", "Fatal error",
            "Pointer tag", "art     ", "libc    ", "DEBUG   "
        )
        private const val ABORT_TAIL_FALLBACK_LINES = 40
        private const val ABORT_MAX_LINES = 120
    }
}
