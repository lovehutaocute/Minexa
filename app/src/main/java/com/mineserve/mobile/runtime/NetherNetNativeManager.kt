package com.mineserve.mobile.runtime

import android.util.Log
import com.mineserve.mobile.data.DownloadMirror
import com.mineserve.mobile.data.DownloadPrefs
import com.mineserve.mobile.data.DownloadSource
import com.mineserve.mobile.data.MirrorUrlResolver
import com.mineserve.mobile.data.MultiSourceDownload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * 远端/本地 `libdatachannel-manifest.json` 结构。
 */
@Serializable
data class NetherNetNativeManifest(
    val version: String = "",
    val upstreamCommit: String = "",
    val assetFileName: String = NetherNetNativeManager.REMOTE_ASSET_NAME,
    val soSha256: String = "",
    val soSize: Long = 0L,
    val jniSymbolCount: Int = 0,
    val jniSymbolsSha256: String = "",
    val updatedAt: String = "",
    val checkedAtMs: Long = 0L
)

/**
 * 本地 Android 原生 NetherNet 库状态快照（供 UI 与启动流程读取）。
 */
data class NetherNetNativeStatus(
    val installed: Boolean = false,
    val version: String? = null,
    val sizeBytes: Long = 0L,
    val libPath: String? = null,
    val lastCheckedMs: Long = 0L
)

/**
 * 按需安装/更新结果。
 */
data class NetherNetInstallResult(
    val ok: Boolean,
    val updated: Boolean,
    val version: String? = null,
    val libFile: File? = null,
    val sourceLabel: String? = null,
    val message: String
)

/**
 * Android arm64-v8a 原生 `libdatachannel-java.so` 按需下载与全生命周期管理器。
 *
 * 作用：
 * - 让 Pojav / Termux 原生 Java（Android Bionic）免 PRoot 直接支持 Geyser 2.13+ 的 NetherNet (WebRTC)，
 *   解决 Minecraft 基岩版 1.26.60+ / 1.26.71 连接时报 `Terracotta (InitialConnection-149)` 的问题；
 * - 产物约 3.5–4 MB，不打进 APK，仅在需要时按需在线下载到应用内部 `files/native-libs/` 目录；
 * - 通过 `tel.schich.libdatachannel.Platform` 原生支持的 JVM 属性
 *   `-Dlibdatachannel.native.datachannel-java.path=<absPath>` 注入，零 `-javaagent`、零改 Geyser JAR。
 */
object NetherNetNativeManager {

    private const val TAG = "NetherNetNative"

    const val JVM_PATH_PROPERTY = "libdatachannel.native.datachannel-java.path"
    const val MAIN_RELEASE_REPO = "lovehutaocute/Mineoxa"
    const val RELEASE_TAG = "libdatachannel-android"
    const val REMOTE_ASSET_NAME = "libdatachannel-java-arm64-v8a.so"
    const val REMOTE_MANIFEST_NAME = "libdatachannel-manifest.json"
    const val LOCAL_DIR_NAME = "native-libs"
    const val LOCAL_SO_NAME = "libdatachannel-java.so"
    const val LOCAL_MANIFEST_NAME = "libdatachannel-manifest.json"

    /** 自动检查更新节流间隔：24 小时 */
    const val UPDATE_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L

    /** 最小合理体积（避免误把 404 错误页或空文件当有效原生库） */
    private const val MIN_VALID_SO_BYTES = 256L * 1024L

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun nativeDir(filesDir: File): File = File(filesDir, LOCAL_DIR_NAME)

    fun libFile(filesDir: File): File = File(nativeDir(filesDir), LOCAL_SO_NAME)

    fun manifestFile(filesDir: File): File = File(nativeDir(filesDir), LOCAL_MANIFEST_NAME)

    /**
     * 仅当本地 `.so` 存在、体积合法且通过 ELF AArch64 魔数校验时返回文件，否则返回 null。
     */
    fun readyLibFile(filesDir: File): File? {
        val f = libFile(filesDir)
        if (!f.isFile || !f.canRead() || f.length() < MIN_VALID_SO_BYTES) return null
        if (validateAarch64Elf(f) != null) return null
        return f
    }

    /**
     * 读取本地安装状态（纯磁盘轻读，不发网络请求）。
     */
    fun inspectStatus(filesDir: File): NetherNetNativeStatus {
        val f = readyLibFile(filesDir)
        val localManifest = readLocalManifest(filesDir)
        return if (f != null) {
            NetherNetNativeStatus(
                installed = true,
                version = localManifest?.version?.takeIf { it.isNotBlank() },
                sizeBytes = f.length(),
                libPath = f.absolutePath,
                lastCheckedMs = localManifest?.checkedAtMs ?: 0L
            )
        } else {
            NetherNetNativeStatus(
                installed = false,
                version = null,
                sizeBytes = 0L,
                libPath = null,
                lastCheckedMs = localManifest?.checkedAtMs ?: 0L
            )
        }
    }

    /**
     * 生成应注入到非 PRoot 宿主 JVM（Pojav / Termux）的系统属性参数。
     * 若用户已在自定义启动参数中显式指定同名属性，则返回 null 以尊重用户配置。
     */
    fun jvmPropertyArgFor(filesDir: File, userLaunchArgs: String? = null): String? {
        if (userLaunchArgs?.contains(JVM_PATH_PROPERTY, ignoreCase = true) == true) return null
        val ready = readyLibFile(filesDir) ?: return null
        return "-D$JVM_PATH_PROPERTY=${ready.absolutePath}"
    }

    /**
     * 删除本地已下载的原生 NetherNet 库与清单文件。
     */
    fun deleteInstalled(filesDir: File): Boolean {
        val so = libFile(filesDir)
        val mf = manifestFile(filesDir)
        val bak = File(so.absolutePath + ".bak")
        val ok1 = !so.exists() || so.delete()
        val ok2 = !mf.exists() || mf.delete()
        bak.delete()
        return ok1 && ok2
    }

    /**
     * 按需下载或检查更新 Android 原生 `libdatachannel-java.so`。
     *
     * - 未安装时直接下载（受 [perSourceTimeoutMs] / [overallTimeoutMs] 约束）；
     * - 已安装且 `forceUpdate = false` 时按 24 小时节流检查远端清单，SHA-256 一致则跳过下载；
     * - 校验失败或下载异常时自动保留/回滚旧文件，绝不破坏已有可用环境。
     */
    suspend fun ensureInstalled(
        filesDir: File,
        forceUpdate: Boolean = false,
        mirror: DownloadMirror = DownloadPrefs.downloadMirror(),
        perSourceTimeoutMs: Long = 20_000L,
        overallTimeoutMs: Long = 60_000L,
        onProgress: (Long, Long, Long) -> Unit = { _, _, _ -> },
        onLog: (String) -> Unit = {}
    ): NetherNetInstallResult = withContext(Dispatchers.IO) {
        val dir = nativeDir(filesDir).apply { mkdirs() }
        val target = libFile(filesDir)
        val existingReady = readyLibFile(filesDir)
        val localManifest = readLocalManifest(filesDir)
        val now = System.currentTimeMillis()

        if (existingReady != null && !forceUpdate && !needsUpdateCheck(localManifest, now)) {
            return@withContext NetherNetInstallResult(
                ok = true,
                updated = false,
                version = localManifest?.version?.takeIf { it.isNotBlank() },
                libFile = existingReady,
                message = "Android 原生 NetherNet 库已是最新"
            )
        }

        // 1) 拉取远端清单（用于拿到最新版本号与 SHA-256）
        val manifestSources = buildDownloadSources(REMOTE_MANIFEST_NAME, mirror)
        val remoteManifest = runCatching {
            val (text, _) = MultiSourceDownload.fetchText(
                sources = manifestSources,
                tempDir = dir,
                perSourceTimeoutMs = minOf(perSourceTimeoutMs, 10_000L),
                validate = { raw ->
                    val parsed = parseManifest(raw)
                    if (parsed == null || parsed.version.isBlank()) "清单 JSON 格式无效" else null
                }
            )
            parseManifest(text)
        }.getOrNull()

        if (remoteManifest == null) {
            if (existingReady != null) {
                // 远端暂不可达，继续使用本地可用库
                return@withContext NetherNetInstallResult(
                    ok = true,
                    updated = false,
                    version = localManifest?.version?.takeIf { it.isNotBlank() },
                    libFile = existingReady,
                    message = "远端清单暂不可达，继续使用本地已安装的原生 NetherNet 库"
                )
            }
            // 清单暂未发布时仍可尝试直下资产（兼容手工上传仅 .so 的情况）
            onLog("[Minexa] 未拉取到远端 NetherNet 清单，尝试直接下载原生库…")
        }

        // 2) 若本地已安装且 SHA-256 与远端一致，仅刷新检查时间戳
        if (existingReady != null && remoteManifest != null && remoteManifest.soSha256.isNotBlank()) {
            val localSha = runCatching { sha256Hex(existingReady) }.getOrNull()
            if (localSha != null && localSha.equals(remoteManifest.soSha256, ignoreCase = true)) {
                saveLocalManifest(filesDir, remoteManifest.copy(checkedAtMs = now))
                return@withContext NetherNetInstallResult(
                    ok = true,
                    updated = false,
                    version = remoteManifest.version,
                    libFile = existingReady,
                    message = "Android 原生 NetherNet 库已是最新版 (${remoteManifest.version})"
                )
            }
        }

        // 3) 多源下载 .so 到临时文件并校验 ELF + SHA-256
        val assetName = remoteManifest?.assetFileName?.takeIf { it.isNotBlank() } ?: REMOTE_ASSET_NAME
        val assetSources = buildDownloadSources(assetName, mirror)
        val staging = File(dir, "$LOCAL_SO_NAME.new")
        val backup = File(dir, "$LOCAL_SO_NAME.bak")
        staging.delete()

        val expectedSha = remoteManifest?.soSha256?.takeIf { it.isNotBlank() }
        val expectedSize = remoteManifest?.soSize?.takeIf { it > 0L }

        return@withContext try {
            val (hitSource, _) = MultiSourceDownload.download(
                sources = assetSources,
                target = staging,
                onProgress = onProgress,
                perSourceTimeoutMs = perSourceTimeoutMs,
                overallTimeoutMs = overallTimeoutMs,
                validate = { file ->
                    validateDownloadedSo(
                        file = file,
                        expectedSha256 = expectedSha,
                        expectedSize = expectedSize
                    )
                }
            )

            // 原子替换 + 旧版备份回滚保护
            backup.delete()
            if (target.exists() && !target.renameTo(backup)) {
                target.copyTo(backup, overwrite = true)
                target.delete()
            }
            if (!staging.renameTo(target)) {
                staging.copyTo(target, overwrite = true)
                staging.delete()
            }
            // 确保 Android linker 与 JVM 进程可读/可执行
            target.setReadable(true, false)
            target.setExecutable(true, false)
            backup.delete()

            val finalSha = expectedSha ?: sha256Hex(target)
            val savedManifest = (remoteManifest ?: NetherNetNativeManifest(
                version = "unknown",
                assetFileName = assetName
            )).copy(
                soSha256 = finalSha,
                soSize = target.length(),
                checkedAtMs = now
            )
            saveLocalManifest(filesDir, savedManifest)

            val verLabel = savedManifest.version.takeIf { it.isNotBlank() && it != "unknown" } ?: "latest"
            onLog("[Minexa] Android 原生 NetherNet 库就绪 ($verLabel · ${hitSource.label})")
            NetherNetInstallResult(
                ok = true,
                updated = true,
                version = verLabel,
                libFile = target,
                sourceLabel = hitSource.label,
                message = "已安装 Android 原生 NetherNet 库 ($verLabel)"
            )
        } catch (e: Throwable) {
            staging.delete()
            if (!target.exists() && backup.isFile) {
                backup.renameTo(target)
            }
            Log.w(TAG, "Failed to download libdatachannel-java.so: ${e.message}")
            if (existingReady != null && target.isFile) {
                NetherNetInstallResult(
                    ok = true,
                    updated = false,
                    version = localManifest?.version?.takeIf { it.isNotBlank() },
                    libFile = target,
                    message = "更新失败，已保留本地版本：${e.message ?: "网络异常"}"
                )
            } else {
                NetherNetInstallResult(
                    ok = false,
                    updated = false,
                    message = "下载 Android 原生 NetherNet 库失败：${e.message ?: "请检查网络或确认 CI 已发布 $RELEASE_TAG 产物"}"
                )
            }
        }
    }

    /**
     * 按当前网络镜像偏好（国内优先 Gitee / 国内反代，海外优先 GitHub 直连）生成完整多源下载列表。
     * 主仓 `lovehutaocute/Mineoxa` Release 由 CI 自动发布，同步兼容 `Minexa-Assets/runtime-assets` / Gitee 镜像。
     */
    fun buildDownloadSources(
        fileName: String,
        mirror: DownloadMirror = DownloadPrefs.downloadMirror(),
        isChinese: Boolean = MirrorUrlResolver.isChineseLocale()
    ): List<DownloadSource> {
        val mainGithubDirect = "https://github.com/$MAIN_RELEASE_REPO/releases/download/$RELEASE_TAG/$fileName"
        val mainGithubUrls = MirrorUrlResolver.githubUrls(
            url = mainGithubDirect,
            mirror = mirror,
            includeDirect = true,
            isChinese = isChinese
        )
        val giteeMirror = MirrorUrlResolver.giteeReleaseAssetUrl(RELEASE_TAG, fileName)
        val assetsGithub = MirrorUrlResolver.githubReleaseAssetUrl(RELEASE_TAG, fileName)

        val orderedUrls = MirrorUrlResolver.orderCandidates(
            urls = listOf(giteeMirror) + mainGithubUrls + listOf(assetsGithub),
            mirror = mirror,
            isChinese = isChinese
        )
        return orderedUrls.map { url ->
            DownloadSource(label = labelForUrl(url), url = url)
        }
    }

    fun parseManifest(raw: String): NetherNetNativeManifest? =
        runCatching { json.decodeFromString(NetherNetNativeManifest.serializer(), raw) }.getOrNull()

    fun needsUpdateCheck(localManifest: NetherNetNativeManifest?, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (localManifest == null) return true
        return (nowMs - localManifest.checkedAtMs) >= UPDATE_CHECK_INTERVAL_MS
    }

    /**
     * 校验下载产物：非空体积 + ELF64 AArch64 头 + 可选精确大小与 SHA-256。
     */
    fun validateDownloadedSo(
        file: File,
        expectedSha256: String? = null,
        expectedSize: Long? = null
    ): String? {
        if (!file.isFile) return "文件不存在"
        val len = file.length()
        if (len < MIN_VALID_SO_BYTES) return "文件体积过小（${len} B），疑似错误页或下载中断"
        if (expectedSize != null && expectedSize > 0L && len != expectedSize) {
            return "文件体积不匹配（实际 $len B，预期 $expectedSize B）"
        }
        validateAarch64Elf(file)?.let { return it }
        if (!expectedSha256.isNullOrBlank()) {
            val actual = sha256Hex(file)
            if (!actual.equals(expectedSha256.trim(), ignoreCase = true)) {
                return "SHA-256 校验失败"
            }
        }
        return null
    }

    /**
     * 校验 ELF64 little-endian shared object (`ET_DYN`, `EM_AARCH64 = 183`) 头魔数。
     */
    fun validateAarch64Elf(file: File): String? {
        if (!file.isFile || file.length() < 20L) return "不是有效的 ELF 共享库"
        val header = ByteArray(20)
        FileInputStream(file).use { fis ->
            if (fis.read(header) < 20) return "无法读取 ELF 头"
        }
        // Magic: 0x7F 'E' 'L' 'F'
        if (header[0] != 0x7F.toByte() ||
            header[1] != 'E'.code.toByte() ||
            header[2] != 'L'.code.toByte() ||
            header[3] != 'F'.code.toByte()
        ) {
            return "文件头不是 ELF（可能命中了 HTML 错误页）"
        }
        // EI_CLASS = 2 (ELFCLASS64), EI_DATA = 1 (ELFDATA2LSB)
        if (header[4] != 2.toByte() || header[5] != 1.toByte()) {
            return "不是 64 位小端 ELF 共享库"
        }
        // e_machine at offset 18 (little-endian uint16) == 183 (EM_AARCH64)
        val machine = (header[18].toInt() and 0xFF) or ((header[19].toInt() and 0xFF) shl 8)
        if (machine != 183) {
            return "架构不匹配（期望 AArch64/183，实际 $machine）"
        }
        return null
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32 * 1024)
        FileInputStream(file).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun readLocalManifest(filesDir: File): NetherNetNativeManifest? {
        val f = manifestFile(filesDir)
        if (!f.isFile) return null
        return runCatching { parseManifest(f.readText(Charsets.UTF_8)) }.getOrNull()
    }

    private fun saveLocalManifest(filesDir: File, manifest: NetherNetNativeManifest) {
        runCatching {
            val f = manifestFile(filesDir)
            f.parentFile?.mkdirs()
            f.writeText(json.encodeToString(NetherNetNativeManifest.serializer(), manifest), Charsets.UTF_8)
        }
    }

    private fun labelForUrl(url: String): String = when {
        url.contains("gitee.com") -> "Gitee 国内镜像"
        url.contains("ghfast.top") -> "ghfast.top 加速"
        url.contains("gh-proxy.com") -> "gh-proxy.com 加速"
        url.contains("ghproxy.net") -> "ghproxy.net 加速"
        url.contains("gh.nxnow.top") -> "gh.nxnow.top 加速"
        url.contains("gh-proxy.eu.org") -> "gh-proxy.eu.org 加速"
        url.contains("g.blfrp.cn") -> "g.blfrp.cn 加速"
        url.contains("Minexa-Assets") -> "GitHub Assets 镜像"
        else -> "GitHub Release 直连"
    }
}
