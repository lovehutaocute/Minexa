package com.mineserve.mobile.runtime

import android.content.Context
import android.util.Log
import com.mineserve.mobile.R
import com.mineserve.mobile.data.DownloadMirror
import com.mineserve.mobile.data.FileOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 原生运行环境初始化器（无 Termux Bootstrap / 无 apt-get / 无 rootfs 下载）。
 *
 * 职责：
 * 1. 就地初始化原生运行时目录骨架（`native-runtime/`、`home/`、`tmp/`、`native/`、`runtime/`）
 *    并生成原生 `fonts.conf`（指向 `/system/fonts` 与应用内置字体目录）。
 * 2. 对旧版本升级而来的用户执行一次无损平滑迁移：将旧 Termux 路径下已下载的
 *    OpenJDK（11/17/21/25）与字体文件迁入 `native-runtime/`，并清理已废弃的 Termux
 *    bootstrap/apt/dpkg 目录释放空间，同时严格保留用户服务端存档、快照、PHP、BDS 与 PRoot 容器。
 * 3. 提供 GitHub 反代镜像延迟探测（供 `MirrorSpeedTest` 与设置页测速复用）。
 */
class BootstrapInstaller(private val context: Context) {

    val rootDir: File get() = File(context.filesDir, "home")
    val nativeDir: File get() = File(context.filesDir, "native")
    val nativeRuntimeDir: File get() = File(context.filesDir, "native-runtime")
    val tmpDir: File get() = File(context.filesDir, "tmp").apply { mkdirs() }
    val runtimeDir: File get() = File(context.filesDir, "runtime").apply { mkdirs() }

    /** MC 服务器日志文件路径 */
    val logFile: File get() = File(rootDir, "home/server/logs/latest.log")

    private val readyFile: File get() = File(context.filesDir, ".bootstrap_ready")
    private val uninstalledFile: File get() = File(context.filesDir, ".native_runtime_uninstalled")
    private val legacyMigratedV1File: File get() = File(context.filesDir, ".native_runtime_migrated_v1")
    private val migratedFile: File get() = File(context.filesDir, ".native_runtime_migrated_v2")

    var onLog: ((String) -> Unit)? = null
    var onSpeed: ((Long, Long) -> Unit)? = null

    private val mirrorEntries: List<DownloadMirror> = DownloadMirror.active
    val mirrorSources: List<String> get() = mirrorEntries.map { it.displayName }

    @Volatile
    var preferredMirror: DownloadMirror = DownloadMirror.Auto

    private val _currentMirrorIndex = MutableStateFlow(-1)
    val currentMirrorIndex: StateFlow<Int> = _currentMirrorIndex.asStateFlow()

    fun requestStopAndSwitch() {
        // 原生环境不再下载 bootstrap 压缩包，仅保留接口兼容。
    }

    /** 探测单个 GitHub 加速镜像是否可用（Range 0-1，毫秒级返回）。 */
    fun probeMirror(index: Int): Boolean {
        val entry = mirrorEntries.getOrNull(index) ?: return false
        val url = probeUrl(entry)
        Log.i(TAG, "[探测] 测试下载源 ${entry.displayName}: $url")
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = PROBE_TIMEOUT_MS
                readTimeout = PROBE_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("Range", "bytes=0-1")
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                conn.responseCode in 200..299
            } finally {
                runCatching { conn.disconnect() }
            }
        } catch (e: Exception) {
            Log.w(TAG, "[探测] ${entry.displayName} 失败: ${e.message ?: e.javaClass.simpleName}")
            false
        }
    }

    suspend fun probeMirrors(onLog: (String) -> Unit = {}): Int = withContext(Dispatchers.IO) {
        val indices = orderedMirrorIndices()
        for (idx in indices) {
            val label = mirrorSources[idx]
            onLog("正在测试 $label ...")
            val ok = probeMirror(idx)
            onLog(if (ok) "✓ $label 可用" else "✗ $label 不可用")
            if (ok) return@withContext idx
        }
        -1
    }

    fun mirrorAt(index: Int): DownloadMirror? = mirrorEntries.getOrNull(index)

    private fun orderedMirrorIndices(): List<Int> {
        val all = mirrorEntries.indices.toList()
        val effective = com.mineserve.mobile.data.MirrorUrlResolver.effectiveMirror(preferredMirror)
        val p = mirrorEntries.indexOfFirst { it == effective }
        return if (p <= 0) all else listOf(p) + all.filter { it != p }
    }

    private fun log(msg: String) {
        Log.i(TAG, msg)
        onLog?.invoke(msg)
    }

    fun isReady(): Boolean =
        readyFile.exists() && nativeRuntimeDir.isDirectory && migratedFile.exists()

    /** 用户是否通过设置/环境管理主动执行过彻底卸载（避免下次启动立刻静默重建）。 */
    fun isExplicitlyUninstalled(): Boolean = uninstalledFile.exists()

    /**
     * 清理原生与历史运行环境，同时严格保留用户服务端存档 (`home/servers`) 与快照 (`home/snapshots`)。
     */
    fun deleteBootstrap(force: Boolean = false) {
        log(if (force) "开始彻底清理运行环境..." else "开始重建运行环境...")

        fun deleteRetry(f: File, retries: Int = 4): Boolean {
            if (!FileOps.existsNoFollow(f)) return true
            repeat(retries) {
                if (FileOps.existsNoFollow(f)) {
                    FileOps.deleteRecursively(f)
                    if (FileOps.existsNoFollow(f)) {
                        runCatching { f.walkBottomUp().forEach { it.delete() } }
                    }
                }
                if (!FileOps.existsNoFollow(f)) return true
                try {
                    Thread.sleep(150)
                } catch (_: Throwable) {
                }
            }
            return !FileOps.existsNoFollow(f)
        }

        readyFile.delete()
        if (force) {
            runCatching { uninstalledFile.writeText(System.currentTimeMillis().toString()) }
        } else {
            uninstalledFile.delete()
        }

        val keepDir = File(context.filesDir, ".keep_data").apply { mkdirs() }
        val serversSrc = File(rootDir, "home/servers")
        val snapshotsSrc = File(rootDir, "home/snapshots")
        val serversKeep = File(keepDir, "servers")
        val snapshotsKeep = File(keepDir, "snapshots")

        fun move(from: File, to: File): Boolean {
            if (!from.exists()) return true
            to.deleteRecursively()
            to.parentFile?.mkdirs()
            val ok = runCatching { from.renameTo(to) }.getOrDefault(false)
            if (!ok) Log.e(TAG, "deleteBootstrap: 搬迁 ${from.name} 失败")
            return ok
        }

        val keptServers = move(serversSrc, serversKeep)
        val keptSnapshots = move(snapshotsSrc, snapshotsKeep)
        if (!keptServers || !keptSnapshots) {
            log("错误：存档搬迁失败，已中止删除以免丢失数据")
            move(serversKeep, serversSrc)
            move(snapshotsKeep, snapshotsSrc)
            runCatching { keepDir.delete() }
            return
        }

        deleteRetry(nativeRuntimeDir)
        deleteRetry(rootDir)

        val restoredServers = move(serversKeep, serversSrc)
        val restoredSnapshots = move(snapshotsKeep, snapshotsSrc)
        if (restoredServers && restoredSnapshots) {
            runCatching { keepDir.delete() }
        } else {
            log("警告：部分数据未能还原到新环境，仍保留在 ${keepDir.absolutePath}")
        }

        if (force) {
            deleteRetry(nativeDir)
            runtimeDir.listFiles()?.forEach { deleteRetry(it) }
            File(context.filesDir, ".dpkg_finalized").delete()
            legacyMigratedV1File.delete()
            migratedFile.delete()
        } else {
            runtimeDir.listFiles()?.forEach { runCatching { FileOps.deleteRecursively(it) } }
        }
        tmpDir.listFiles()?.filter { it.name.startsWith("bootstrap-") }?.forEach { deleteRetry(it) }
        log("运行环境已清理")
    }

    /**
     * 就地初始化原生运行环境（零网络下载、零 Termux bootstrap）：
     * - 创建 `native-runtime/`、`home/`、`tmp/`、`native/`、`runtime/`
     * - 若检测到旧版 Termux 数据目录，自动执行无损迁移
     * - 生成原生 `fonts.conf` 并写入 `.bootstrap_ready`
     */
    suspend fun ensureInstalled(onProgress: (InstallPhase, Int) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            try {
                uninstalledFile.delete()
                if (isReady() && migratedFile.exists()) {
                    TermuxAptClient.writeNativeFontConfig(nativeRuntimeDir)
                    onProgress(InstallPhase.DONE, 100)
                    return@withContext true
                }

                onProgress(InstallPhase.POST_SETUP, 40)
                ensureDirectories()
                migrateLegacyTermuxDataIfNeeded()
                TermuxAptClient.writeNativeFontConfig(nativeRuntimeDir)

                readyFile.writeText(System.currentTimeMillis().toString())
                onProgress(InstallPhase.DONE, 100)
                log("原生运行环境已就绪")
                true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "ensureInstalled failed: ${e.message}", e)
                log("原生运行环境初始化失败: ${e.message}")
                false
            }
        }

    private fun ensureDirectories() {
        listOf(
            nativeRuntimeDir,
            File(nativeRuntimeDir, "lib"),
            File(nativeRuntimeDir, "lib/jvm"),
            File(nativeRuntimeDir, "etc/fonts"),
            File(nativeRuntimeDir, "share/fonts"),
            File(nativeRuntimeDir, "tmp"),
            rootDir,
            File(rootDir, "home"),
            File(rootDir, "tmp"),
            nativeDir,
            tmpDir,
            runtimeDir
        ).forEach { it.mkdirs() }
    }

    /**
     * 旧版本（依赖 Termux Bootstrap）升级到原生运行时后的一次性无损迁移：
     * - 将已下载的 JDK（Java 11/17/21/25）迁入 `native-runtime/lib/jvm/`，避免用户重下；
     * - 同步抢救旧 `lib/` 下的共享动态库（`libc++_shared.so`、`libandroid-spawn.so` 等）
     *   与 TLS CA 证书到 `native-runtime/`，确保迁移后的旧 JDK 能正常动态链接；
     * - 迁移字体文件到 `native-runtime/share/fonts/`；
     * - 清理失效的 Termux rootfs 二进制与 apt/dpkg 缓存，同时严格保留
     *   `home/`（存档/PHP）、`var/lib/mineserve/`（PRoot 容器/BDS/信任库）等用户数据。
     */
    internal fun migrateLegacyTermuxDataIfNeeded() {
        if (migratedFile.exists()) return
        if (!rootDir.isDirectory && !File(nativeRuntimeDir, "usr/lib/jvm").isDirectory) {
            migratedFile.writeText("clean\n")
            return
        }

        var movedJdks = 0
        // 包含 native-runtime/usr/lib/jvm：挽救曾运行过 v1 迁移而被放错目录的旧版 JDK
        val legacyJvmRoots = listOf(
            File(nativeRuntimeDir, "usr/lib/jvm"),
            File(rootDir, "usr/lib/jvm"),
            File(rootDir, "lib/jvm"),
            File(rootDir, "data/data/com.termux/files/usr/lib/jvm")
        )
        val targetJvmRoot = File(nativeRuntimeDir, "lib/jvm").apply { mkdirs() }
        for (srcRoot in legacyJvmRoots) {
            if (!FileOps.existsNoFollow(srcRoot) || !srcRoot.isDirectory) continue
            srcRoot.listFiles().orEmpty().filter { it.isDirectory }.forEach { entry ->
                val dst = File(targetJvmRoot, entry.name)
                if (!dst.exists() && moveDirOrCopy(entry, dst)) {
                    movedJdks++
                }
            }
        }
        val wrongNativeUsrDir = File(nativeRuntimeDir, "usr")
        if (wrongNativeUsrDir.isDirectory && File(wrongNativeUsrDir, "lib/jvm").listFiles().isNullOrEmpty()) {
            runCatching { FileOps.deleteRecursively(wrongNativeUsrDir) }
        }

        // 迁移旧版 JDK 依赖的共享动态库（如 libc++_shared.so / libandroid-spawn.so / libz.so）
        val legacyLibRoots = listOf(
            File(rootDir, "lib"),
            File(rootDir, "usr/lib"),
            File(rootDir, "data/data/com.termux/files/usr/lib")
        )
        val targetLibDir = File(nativeRuntimeDir, "lib").apply { mkdirs() }
        var movedLibs = 0
        for (srcLibDir in legacyLibRoots) {
            if (!FileOps.existsNoFollow(srcLibDir) || !srcLibDir.isDirectory) continue
            srcLibDir.listFiles().orEmpty().forEach { entry ->
                val name = entry.name
                val isSharedLib = name.endsWith(".so") || name.contains(".so.")
                if (!isSharedLib) return@forEach
                val resolved = runCatching { entry.canonicalFile }.getOrNull() ?: return@forEach
                if (!resolved.isFile) return@forEach
                val dst = File(targetLibDir, name)
                if (!FileOps.existsNoFollow(dst)) {
                    val copied = runCatching {
                        resolved.copyTo(dst, overwrite = false)
                        dst.setReadOnly()
                        runCatching { android.system.Os.chmod(dst.absolutePath, 0b100_100_100) }
                        true
                    }.getOrDefault(false)
                    if (copied) movedLibs++
                }
            }
        }

        // 迁移 TLS/SSL 证书目录（避免旧 JDK 访问 HTTPS 时找不到根证书）
        val legacyEtcRoots = listOf(
            File(rootDir, "etc"),
            File(rootDir, "usr/etc"),
            File(rootDir, "data/data/com.termux/files/usr/etc")
        )
        val targetEtcDir = File(nativeRuntimeDir, "etc").apply { mkdirs() }
        for (srcEtc in legacyEtcRoots) {
            if (!FileOps.existsNoFollow(srcEtc) || !srcEtc.isDirectory) continue
            for (sub in listOf("tls", "ssl", "ca-certificates")) {
                val srcSub = File(srcEtc, sub)
                val dstSub = File(targetEtcDir, sub)
                if (FileOps.existsNoFollow(srcSub) && srcSub.isDirectory && !dstSub.exists()) {
                    moveDirOrCopy(srcSub, dstSub)
                }
            }
        }

        // 迁移字体文件，免去二次下载
        val legacyFontRoots = listOf(
            File(rootDir, "usr/share/fonts"),
            File(rootDir, "share/fonts"),
            File(rootDir, "data/data/com.termux/files/usr/share/fonts")
        )
        val targetFontRoot = File(nativeRuntimeDir, "share/fonts").apply { mkdirs() }
        for (srcFonts in legacyFontRoots) {
            if (!FileOps.existsNoFollow(srcFonts) || !srcFonts.isDirectory) continue
            srcFonts.listFiles().orEmpty().forEach { entry ->
                val dst = File(targetFontRoot, entry.name)
                if (!dst.exists()) moveDirOrCopy(entry, dst)
            }
        }

        // 清理已废弃的 Termux rootfs 子目录（绝不动 home/ 与 var/lib/mineserve/ 等容器及 BDS 目录）
        listOf(
            "bin", "lib", "libexec", "share", "usr", "data",
            "include", "opt",
            "var/cache", "var/log", "var/lib/apt", "var/lib/dpkg",
            "etc/apt", "etc/dpkg", "etc/bash.bashrc", "etc/profile"
        ).forEach { rel ->
            val f = File(rootDir, rel)
            if (FileOps.existsNoFollow(f)) {
                runCatching { FileOps.deleteRecursively(f) }
            }
        }
        tmpDir.listFiles()?.filter { it.name.startsWith("bootstrap-") }?.forEach {
            runCatching { it.delete() }
        }
        File(context.filesDir, ".dpkg_finalized").delete()
        legacyMigratedV1File.delete()

        migratedFile.writeText("migrated_jdks=$movedJdks\nmigrated_libs=$movedLibs\n")
        if (movedJdks > 0) {
            log("已从旧版 Termux 环境无损迁移 $movedJdks 套 JDK（及 $movedLibs 个运行库）到原生运行时")
        }
    }

    private fun moveDirOrCopy(src: File, dst: File): Boolean {
        dst.parentFile?.mkdirs()
        if (runCatching { src.renameTo(dst) }.getOrDefault(false)) return true
        return runCatching {
            src.copyRecursively(dst, overwrite = false)
            FileOps.deleteRecursively(src)
            true
        }.getOrDefault(false)
    }

    enum class InstallPhase(val labelRes: Int) {
        DOWNLOAD_ROOTFS(R.string.s70),
        EXTRACT_ROOTFS(R.string.s71),
        POST_SETUP(R.string.s72),
        DONE(R.string.s73)
    }

    companion object {
        private const val TAG = "BootstrapInstaller"
        private const val PROBE_TIMEOUT_MS = 8_000
        private const val USER_AGENT = "Mineoxa/1.0 (Android)"

        /**
         * 探测某个 GitHub 反代镜像延迟时使用的轻量下载 URL（只取 `Range: bytes=0-1`）。
         */
        fun probeUrl(mirror: DownloadMirror): String = when (mirror) {
            DownloadMirror.Gitee ->
                "https://gitee.com/minexa-assets/runtime-assets/releases/download/android-php-pm5-latest/php-android-pm5-latest.tar.gz"
            else ->
                "${mirror.proxyPrefix}https://github.com/Minexa-Assets/runtime-assets/releases/download/android-php-pm5-latest/php-android-pm5-latest.tar.gz"
        }
    }
}
