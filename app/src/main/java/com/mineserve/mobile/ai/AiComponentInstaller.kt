package com.mineserve.mobile.ai

import android.content.Context
import com.mineserve.ai.api.AiApiContract
import com.mineserve.ai.api.AiToolPack
import com.mineserve.mobile.BuildConfig
import com.mineserve.mobile.data.DownloadMirror
import com.mineserve.mobile.data.DownloadSource
import com.mineserve.mobile.data.Tls13Compat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * AI Agent 可下载组件状态快照（供 UI 展示安装进度、版本与错误诊断）。
 */
data class AiComponentStatus(
    val installed: Boolean = false,
    val installing: Boolean = false,
    val checkingUpdate: Boolean = false,
    val stage: String = "",
    val progressPercent: Int = 0,
    val runtimeVersionName: String = "",
    val runtimeVersionCode: Int = 0,
    val toolPackVersion: String = "",
    val updateAvailableVersion: String? = null,
    val lastUpdateCheckNote: String? = null,
    val diskSizeBytes: Long = 0L,
    val error: String? = null,
    val attempts: List<String> = emptyList()
)

/**
 * 联网按需下载与校验 AI Agent 组件（`ai-agent-runtime.dex` + `tool-pack.json`）。
 *
 * 性能与安全设计：
 * 1. 多源**并发竞速**拉取 manifest 与组件包，首个通过校验的镜像源立即胜出并主动断开其余慢连接，
 *    彻底避免被墙/死链镜像串行卡死在「正在获取远端清单…」；
 * 2. 所有远端下载必须经过强制 SHA-256 校验（缺哈希直接拒绝）；
 * 3. 先落临时文件再校验并原子重命名，半截/损坏文件绝不会落入最终路径；
 * 4. `ai-agent-runtime.dex` 落盘后立即设为 `0444` 只读（`setReadOnly()`），满足 Android 14–17 DCL 安全要求；
 * 5. 远端默认指向官方仓库 [AiRegistryConfig.DEFAULT_REGISTRY_REPO] 下的 `ai-registry/` 目录。
 */
class AiComponentInstaller(
    private val rootDir: File,
    private val appVersionCode: Int = BuildConfig.VERSION_CODE
) {
    constructor(context: Context) : this(File(context.filesDir, "ai-agent"))

    val runtimeDir: File get() = File(rootDir, "runtime")
    val packsDir: File get() = File(rootDir, "packs")
    private val tempDir: File get() = File(rootDir, "tmp")

    val runtimeDexFile: File
        get() {
            val metaFileName = readMeta()?.runtimeDexFileName?.trim().orEmpty()
            if (metaFileName.isNotEmpty() && !metaFileName.contains('/') && !metaFileName.contains('\\')) {
                val candidate = File(runtimeDir, metaFileName)
                if (candidate.isFile) return candidate
            }
            return File(runtimeDir, LEGACY_RUNTIME_DEX_NAME)
        }
    val toolPackFile: File get() = File(packsDir, "tool-pack.json")
    private val metaFile: File get() = File(rootDir, "installed-meta.json")

    private val activeCalls = CopyOnWriteArrayList<ActiveInstallCall>()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val _status = MutableStateFlow(AiComponentStatus())
    val status: StateFlow<AiComponentStatus> = _status.asStateFlow()

    fun cancelOngoingInstall() {
        activeCalls.forEach { it.cancel() }
        activeCalls.clear()
        if (_status.value.installing) {
            _status.value = _status.value.copy(
                installing = false,
                stage = "",
                progressPercent = 0,
                error = "已取消组件下载"
            )
        }
    }

    fun refreshLocalStatus(): AiComponentStatus {
        val meta = readMeta()
        val dexReady = runtimeDexFile.isFile && runtimeDexFile.length() > 1024L &&
            (meta == null || meta.runtimeAbiVersion == AiApiContract.ABI_VERSION)
        val packReady = toolPackFile.isFile && toolPackFile.length() > 16L
        val installed = dexReady && packReady
        if (dexReady && runtimeDexFile.canWrite()) {
            runtimeDexFile.setReadOnly()
        }
        val size = (if (runtimeDexFile.isFile) runtimeDexFile.length() else 0L) +
            (if (toolPackFile.isFile) toolPackFile.length() else 0L)
        val next = _status.value.copy(
            installed = installed,
            runtimeVersionName = if (installed) meta?.runtimeVersionName.orEmpty().ifBlank { "local" } else "",
            runtimeVersionCode = if (installed) meta?.runtimeVersionCode ?: 0 else 0,
            toolPackVersion = if (installed) meta?.toolPackVersion.orEmpty().ifBlank { "local" } else "",
            diskSizeBytes = size
        )
        _status.value = next
        return next
    }

    fun loadToolPack(): AiToolPack {
        if (!toolPackFile.isFile) return AiToolPack()
        return runCatching {
            json.decodeFromString<AiToolPack>(toolPackFile.readText(Charsets.UTF_8))
        }.getOrDefault(AiToolPack())
    }

    /**
     * 联网并发竞速检查远端分发清单是否有更新（最长 10 秒返回）。
     */
    suspend fun checkForUpdate(
        mirror: DownloadMirror,
        customManifestUrl: String = ""
    ): Result<AiDistManifest> = withContext(Dispatchers.IO) {
        _status.value = _status.value.copy(checkingUpdate = true, error = null, lastUpdateCheckNote = null)
        runCatching {
            val sources = AiRegistryConfig.manifestSources(mirror, customManifestUrl)
            val currentMeta = readMeta()
            val currentCode = currentMeta?.runtimeVersionCode ?: 0
            val (raw, _) = raceFetchBestManifest(
                sources = sources,
                overallTimeoutMs = MANIFEST_OVERALL_TIMEOUT_MS,
                isCustomUrl = customManifestUrl.isNotBlank(),
                currentInstalledCode = currentCode,
                enforceCompat = false
            )
            val manifest = json.decodeFromString<AiDistManifest>(raw)
            val remoteRuntime = manifest.runtime
            val compatOk = remoteRuntime != null &&
                remoteRuntime.abiVersion == AiApiContract.ABI_VERSION &&
                remoteRuntime.minAppVersionCode <= appVersionCode
            val newer = if (remoteRuntime != null && compatOk && remoteRuntime.versionCode > currentCode) {
                remoteRuntime.versionName
            } else null
            val note = when {
                newer != null -> null
                remoteRuntime != null && remoteRuntime.versionCode > currentCode && !compatOk ->
                    "远端已有 v${remoteRuntime.versionName}，需先更新 Mineoxa 主程序（要求 ABI ${remoteRuntime.abiVersion} / versionCode ≥ ${remoteRuntime.minAppVersionCode}）"
                else -> {
                    val ver = currentMeta?.runtimeVersionName?.takeIf { it.isNotBlank() && currentCode >= (remoteRuntime?.versionCode ?: 0) }
                        ?: remoteRuntime?.versionName?.takeIf { it.isNotBlank() }
                        ?: "最新"
                    "当前已是最新版本 v$ver"
                }
            }
            _status.value = _status.value.copy(
                checkingUpdate = false,
                updateAvailableVersion = newer,
                lastUpdateCheckNote = note
            )
            manifest
        }.onFailure { e ->
            if (e is CancellationException) throw e
            _status.value = _status.value.copy(
                checkingUpdate = false,
                lastUpdateCheckNote = null,
                error = "检查更新失败：${e.message ?: e.javaClass.simpleName}"
            )
        }
    }

    /**
     * 从独立远端分发仓库并发竞速下载并安装（或更新）`ai-agent-runtime.dex` 与 `tool-pack.json`。
     */
    suspend fun installOrUpdate(
        mirror: DownloadMirror,
        customManifestUrl: String = ""
    ): Result<AiInstalledMeta> = withContext(Dispatchers.IO) {
        val attemptsLog = CopyOnWriteArrayList<String>()
        val manifestSources = runCatching {
            AiRegistryConfig.manifestSources(mirror, customManifestUrl)
        }.getOrElse { e ->
            val msg = e.message ?: e.javaClass.simpleName
            _status.value = _status.value.copy(installing = false, stage = "", progressPercent = 0, error = msg)
            return@withContext Result.failure(e)
        }
        _status.value = _status.value.copy(
            installing = true,
            lastUpdateCheckNote = null,
            stage = "正在并发测速获取远端清单（${manifestSources.size} 个镜像源）…",
            progressPercent = 10,
            error = null,
            attempts = emptyList()
        )
        try {
            tempDir.mkdirs()
            runtimeDir.mkdirs()
            packsDir.mkdirs()

            // 1. 并发竞速拉取并校验 manifest.json（多源取最高 versionCode，防止个别 CDN 边缘缓存滞后回退）
            val currentCode = readMeta()?.runtimeVersionCode ?: 0
            val (manifestText, manifestSrc) = raceFetchBestManifest(
                sources = manifestSources,
                overallTimeoutMs = MANIFEST_OVERALL_TIMEOUT_MS,
                isCustomUrl = customManifestUrl.isNotBlank(),
                currentInstalledCode = currentCode,
                onAttempt = { label, ok, reason ->
                    attemptsLog += "[清单] $label: ${if (ok) "成功" else reason ?: "失败"}"
                    _status.value = _status.value.copy(attempts = attemptsLog.toList())
                }
            )
            val manifest = json.decodeFromString<AiDistManifest>(manifestText)
            val rt = manifest.runtime ?: error("清单缺少 runtime 定义")
            val tp = manifest.toolPack ?: error("清单缺少 toolPack 定义")

            if (rt.abiVersion != AiApiContract.ABI_VERSION) {
                error("远端运行时 ABI 版本(${rt.abiVersion})与当前应用(${AiApiContract.ABI_VERSION})不兼容，请先更新 Mineoxa 主程序或等待分发仓库同步兼容版本")
            }
            if (rt.minAppVersionCode > appVersionCode) {
                error("该 AI 运行时需要 Mineoxa versionCode >= ${rt.minAppVersionCode}（当前 $appVersionCode）")
            }
            if (currentCode > rt.versionCode && runtimeDexFile.isFile && toolPackFile.isFile) {
                error("检测到 CDN 镜像缓存滞后（远端 v${rt.versionName} 低于本地 v${readMeta()?.runtimeVersionName}），请稍后重试或清空 CDN 缓存")
            }

            // 2. 并发竞速下载并强制校验 ai-agent-runtime.dex
            val dexSources = AiRegistryConfig.artifactSources(rt.urls, mirror)
            _status.value = _status.value.copy(
                stage = "正在下载 AI 运行时 (${rt.versionName}，${dexSources.size} 源竞速)…",
                progressPercent = 30
            )
            val stagingDex = File(tempDir, "runtime-${System.nanoTime()}.dex")
            val dexSrc = raceDownloadFile(
                sources = dexSources,
                target = stagingDex,
                overallTimeoutMs = ARTIFACT_OVERALL_TIMEOUT_MS,
                onAttempt = { label, ok, reason ->
                    attemptsLog += "[运行时] $label: ${if (ok) "成功" else reason ?: "失败"}"
                    _status.value = _status.value.copy(attempts = attemptsLog.toList())
                },
                onProgress = { pct ->
                    _status.value = _status.value.copy(progressPercent = (30 + pct * 40 / 100).coerceIn(30, 70))
                },
                validate = { file -> validateDexFile(file, rt.sha256) }
            )

            // 3. 并发竞速下载并强制校验 tool-pack.json
            val packSources = AiRegistryConfig.artifactSources(tp.urls, mirror)
            _status.value = _status.value.copy(
                stage = "正在下载工具目录与技能包 (${tp.version})…",
                progressPercent = 75
            )
            val stagingPack = File(tempDir, "tool-pack-${System.nanoTime()}.json")
            raceDownloadFile(
                sources = packSources,
                target = stagingPack,
                overallTimeoutMs = ARTIFACT_OVERALL_TIMEOUT_MS,
                onAttempt = { label, ok, reason ->
                    attemptsLog += "[工具包] $label: ${if (ok) "成功" else reason ?: "失败"}"
                    _status.value = _status.value.copy(attempts = attemptsLog.toList())
                },
                validate = { file -> validateToolPackFile(file, tp.sha256) }
            )

            // 4. 原子落盘为内容哈希独立文件名并设 DEX 为 0444 只读（避免覆盖已 mmap 的旧 DEX）
            _status.value = _status.value.copy(stage = "正在校验并应用只读权限…", progressPercent = 92)
            val installedDexFile = installVerifiedDex(stagingDex, rt.sha256)
            installVerifiedPack(stagingPack)

            val meta = AiInstalledMeta(
                runtimeVersionName = rt.versionName,
                runtimeVersionCode = rt.versionCode,
                runtimeAbiVersion = rt.abiVersion,
                runtimeSha256 = rt.sha256.lowercase(),
                runtimeDexFileName = installedDexFile.name,
                toolPackVersion = tp.version,
                toolPackSha256 = tp.sha256.lowercase(),
                installedAtMs = System.currentTimeMillis(),
                sourceLabel = "${manifestSrc.label} / ${dexSrc.label}"
            )
            metaFile.writeText(json.encodeToString(meta), Charsets.UTF_8)
            pruneObsoleteDexFiles(keepFileName = installedDexFile.name)

            _status.value = _status.value.copy(
                installing = false,
                stage = "安装完成",
                progressPercent = 100,
                updateAvailableVersion = null,
                error = null
            )
            refreshLocalStatus()
            Result.success(meta)
        } catch (e: CancellationException) {
            _status.value = _status.value.copy(
                installing = false,
                stage = "",
                progressPercent = 0,
                error = "已取消组件下载"
            )
            throw e
        } catch (e: Throwable) {
            _status.value = _status.value.copy(
                installing = false,
                stage = "",
                progressPercent = 0,
                error = e.message ?: e.javaClass.simpleName,
                attempts = attemptsLog.toList()
            )
            Result.failure(e)
        } finally {
            activeCalls.forEach { it.cancel() }
            activeCalls.clear()
            tempDir.listFiles()?.forEach { it.delete() }
        }
    }

    /**
     * 本地导入离线 `ai-agent-runtime.dex`（用于开发联调或离线环境手动安装）。
     */
    suspend fun importLocalDex(input: InputStream, versionLabel: String = "local"): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                tempDir.mkdirs()
                runtimeDir.mkdirs()
                packsDir.mkdirs()
                val staging = File(tempDir, "local-import-${System.nanoTime()}.dex")
                input.use { src ->
                    staging.outputStream().use { dst -> src.copyTo(dst) }
                }
                val err = validateDexMagic(staging)
                if (err != null) {
                    staging.delete()
                    error(err)
                }
                val sha = computeSha256(staging)
                val installedDexFile = installVerifiedDex(staging, sha)
                if (!toolPackFile.isFile) {
                    toolPackFile.writeText(json.encodeToString(AiToolPack(version = versionLabel)), Charsets.UTF_8)
                }
                val prev = readMeta()
                val meta = AiInstalledMeta(
                    runtimeVersionName = versionLabel,
                    runtimeVersionCode = maxOf(1, prev?.runtimeVersionCode ?: 1),
                    runtimeAbiVersion = AiApiContract.ABI_VERSION,
                    runtimeSha256 = sha,
                    runtimeDexFileName = installedDexFile.name,
                    toolPackVersion = prev?.toolPackVersion?.ifBlank { versionLabel } ?: versionLabel,
                    toolPackSha256 = prev?.toolPackSha256.orEmpty(),
                    installedAtMs = System.currentTimeMillis(),
                    sourceLabel = "本地离线导入"
                )
                metaFile.writeText(json.encodeToString(meta), Charsets.UTF_8)
                pruneObsoleteDexFiles(keepFileName = installedDexFile.name)
                refreshLocalStatus()
                Unit
            }.onFailure { e ->
                _status.value = _status.value.copy(error = "导入运行时失败：${e.message}")
            }
        }

    /**
     * 本地导入离线 `tool-pack.json`。
     */
    suspend fun importLocalToolPack(input: InputStream): Result<AiToolPack> =
        withContext(Dispatchers.IO) {
            runCatching {
                tempDir.mkdirs()
                packsDir.mkdirs()
                val staging = File(tempDir, "local-pack-${System.nanoTime()}.json")
                input.use { src ->
                    staging.outputStream().use { dst -> src.copyTo(dst) }
                }
                val pack = json.decodeFromString<AiToolPack>(staging.readText(Charsets.UTF_8))
                val sha = computeSha256(staging)
                installVerifiedPack(staging)
                val prev = readMeta()
                if (prev != null) {
                    metaFile.writeText(
                        json.encodeToString(prev.copy(toolPackVersion = pack.version, toolPackSha256 = sha)),
                        Charsets.UTF_8
                    )
                }
                refreshLocalStatus()
                pack
            }.onFailure { e ->
                _status.value = _status.value.copy(error = "导入工具包失败：${e.message}")
            }
        }

    /**
     * 卸载已下载的运行时与工具包以释放磁盘空间（不删除用户的会话记录与 API 密钥配置）。
     */
    suspend fun uninstallComponents() = withContext(Dispatchers.IO) {
        if (runtimeDexFile.exists()) {
            runtimeDexFile.setWritable(true)
            runtimeDexFile.delete()
        }
        runtimeDir.listFiles()?.forEach {
            it.setWritable(true)
            it.deleteRecursively()
        }
        packsDir.listFiles()?.forEach { it.deleteRecursively() }
        metaFile.delete()
        tempDir.deleteRecursively()
        _status.value = AiComponentStatus(installed = false)
    }

    // ── 多源并发竞速引擎（毫秒级断连 + 404 快速失败提示） ─────────

    /**
     * 并发竞速获取最优 manifest.json：
     * 命中首个有效清单后短暂等待同批源（已命中更高版本 wait 600ms，否则等待 3000ms）并优先选择 `versionCode` 最高的版本，
     * 防止单个 CDN 节点缓存尚未失效时返回旧版本导致误报“已是最新”或意外降级。
     */
    internal suspend fun raceFetchBestManifestForTest(
        sources: List<DownloadSource>,
        currentInstalledCode: Int
    ): Triple<String, DownloadSource, AiDistManifest> {
        val (raw, src) = raceFetchBestManifest(
            sources = sources,
            overallTimeoutMs = MANIFEST_OVERALL_TIMEOUT_MS,
            isCustomUrl = false,
            currentInstalledCode = currentInstalledCode
        )
        return Triple(raw, src, json.decodeFromString(raw))
    }

    private suspend fun raceFetchBestManifest(
        sources: List<DownloadSource>,
        overallTimeoutMs: Long,
        isCustomUrl: Boolean,
        currentInstalledCode: Int,
        enforceCompat: Boolean = true,
        onAttempt: (label: String, ok: Boolean, reason: String?) -> Unit = { _, _, _ -> }
    ): Pair<String, DownloadSource> {
        if (sources.isEmpty()) error("未配置有效的清单下载地址")
        data class Outcome(
            val source: DownloadSource,
            val text: String? = null,
            val versionCode: Int = -1,
            val httpCode: Int = 0,
            val error: String? = null
        )

        val calls = sources.map { ActiveInstallCall() }
        activeCalls.addAll(calls)
        val channel = Channel<Outcome>(sources.size)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
            calls.forEach { it.cancel() }
        }

        sources.forEachIndexed { idx, src ->
            val call = calls[idx]
            raceExecutor.execute {
                val outcome = try {
                    val (code, text) = httpGetText(src.url, call, connectMs = 4_500, readMs = 7_000, maxBytes = 512 * 1024)
                    if (code !in 200..299) {
                        Outcome(src, httpCode = code, error = "HTTP $code")
                    } else if (text.isBlank()) {
                        Outcome(src, httpCode = code, error = "返回内容为空")
                    } else {
                        val invalid = validateManifestText(text, enforceCompat = enforceCompat)
                        if (invalid != null) {
                            Outcome(src, httpCode = code, error = invalid)
                        } else {
                            val parsedCode = runCatching {
                                json.decodeFromString<AiDistManifest>(text).runtime?.versionCode ?: 0
                            }.getOrDefault(0)
                            Outcome(src, text = text, versionCode = parsedCode, httpCode = code)
                        }
                    }
                } catch (t: Throwable) {
                    Outcome(src, error = t.message ?: t.javaClass.simpleName)
                }
                channel.trySend(outcome)
            }
        }

        val failures = mutableListOf<Outcome>()
        val validHits = mutableListOf<Outcome>()
        return try {
            withTimeoutOrNull(overallTimeoutMs) {
                var completed = 0
                var notFoundCount = 0
                var firstHitAtMs = 0L
                while (completed < sources.size) {
                    val waitMs = if (firstHitAtMs == 0L) {
                        overallTimeoutMs
                    } else {
                        val grace = if (validHits.any { it.versionCode > currentInstalledCode }) {
                            MANIFEST_UPGRADE_GRACE_MS
                        } else {
                            MANIFEST_STALE_WAIT_GRACE_MS
                        }
                        (firstHitAtMs + grace - System.currentTimeMillis()).coerceAtLeast(1L)
                    }
                    val out = if (firstHitAtMs == 0L) {
                        channel.receive()
                    } else {
                        withTimeoutOrNull(waitMs) { channel.receive() } ?: break
                    }
                    completed++
                    if (out.text != null) {
                        if (firstHitAtMs == 0L) firstHitAtMs = System.currentTimeMillis()
                        validHits += out
                        onAttempt(out.source.label, true, "v${out.versionCode}")
                    } else {
                        failures += out
                        onAttempt(out.source.label, false, out.error)
                        if (out.httpCode == 404 && firstHitAtMs == 0L) {
                            notFoundCount++
                            // 若多个可连通源均明确返回 404，说明远端文件确实尚未发布，无需再死等被墙代理超时
                            if (notFoundCount >= 2 || sources.size == 1) {
                                break
                            }
                        }
                    }
                }
            }
            val best = validHits.maxByOrNull { it.versionCode }
            if (best?.text != null) {
                best.text to best.source
            } else {
                val notFoundFailures = failures.filter { it.httpCode == 404 }
                val confirmedMissing = notFoundFailures.size >= 2 ||
                    (failures.isNotEmpty() && notFoundFailures.size == failures.size) ||
                    notFoundFailures.any { it.source.url.contains("raw.githubusercontent.com") }
                if (confirmedMissing && !isCustomUrl) {
                    error(
                        "远端分发清单（${AiRegistryConfig.DEFAULT_REGISTRY_REPO}/${AiRegistryConfig.DEFAULT_REGISTRY_DIR}）尚未发布 manifest.json（HTTP 404）。" +
                            "请确认仓库已推送该目录，或在「AI 配置」中填写自定义清单 URL / 点击「导入 DEX」离线安装。"
                    )
                }
                val summary = if (failures.isEmpty()) {
                    "所有 ${sources.size} 个镜像源在 ${overallTimeoutMs / 1000} 秒内均超时无响应"
                } else {
                    failures.take(4).joinToString("；") { "${it.source.label}: ${it.error}" }
                }
                error("获取远端清单失败：$summary")
            }
        } finally {
            calls.forEach { it.cancel() }
            activeCalls.removeAll(calls.toSet())
            cancelHandle?.dispose()
            channel.close()
        }
    }

    private suspend fun raceDownloadFile(
        sources: List<DownloadSource>,
        target: File,
        overallTimeoutMs: Long,
        onAttempt: (label: String, ok: Boolean, reason: String?) -> Unit = { _, _, _ -> },
        onProgress: (Int) -> Unit = {},
        validate: (File) -> String?
    ): DownloadSource {
        if (sources.isEmpty()) error("未配置有效的组件下载地址")
        data class Outcome(
            val source: DownloadSource,
            val file: File? = null,
            val error: String? = null
        )

        val calls = sources.map { ActiveInstallCall() }
        activeCalls.addAll(calls)
        val channel = Channel<Outcome>(sources.size)
        val partFiles = sources.indices.map { i -> File(target.parentFile, "${target.name}.r$i") }
        val maxProgressPct = AtomicInteger(0)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
            calls.forEach { it.cancel() }
        }

        sources.forEachIndexed { idx, src ->
            val call = calls[idx]
            val part = partFiles[idx]
            raceExecutor.execute {
                val outcome = try {
                    part.delete()
                    val code = httpDownloadFile(
                        url = src.url,
                        dst = part,
                        call = call,
                        connectMs = 4_500,
                        readMs = 12_000,
                        onProgress = { pct ->
                            while (true) {
                                val prev = maxProgressPct.get()
                                if (pct <= prev) break
                                if (maxProgressPct.compareAndSet(prev, pct)) {
                                    onProgress(pct)
                                    break
                                }
                            }
                        }
                    )
                    if (code !in 200..299) {
                        part.delete()
                        Outcome(src, error = "HTTP $code")
                    } else {
                        val invalid = validate(part)
                        if (invalid != null) {
                            part.delete()
                            Outcome(src, error = invalid)
                        } else {
                            Outcome(src, file = part)
                        }
                    }
                } catch (t: Throwable) {
                    part.delete()
                    Outcome(src, error = t.message ?: t.javaClass.simpleName)
                }
                channel.trySend(outcome)
            }
        }

        val failures = mutableListOf<Outcome>()
        return try {
            val winner = withTimeoutOrNull(overallTimeoutMs) {
                var completed = 0
                while (completed < sources.size) {
                    val out = channel.receive()
                    completed++
                    if (out.file != null) {
                        onAttempt(out.source.label, true, null)
                        return@withTimeoutOrNull out
                    }
                    failures += out
                    onAttempt(out.source.label, false, out.error)
                }
                null
            }
            val winnerFile = winner?.file
            if (winner != null && winnerFile != null && winnerFile.isFile) {
                calls.forEach { it.cancel() }
                if (target.exists()) target.delete()
                if (!winnerFile.renameTo(target)) {
                    winnerFile.copyTo(target, overwrite = true)
                    winnerFile.delete()
                }
                winner.source
            } else {
                val summary = if (failures.isEmpty()) {
                    "所有 ${sources.size} 个镜像源下载超时（${overallTimeoutMs / 1000}s）"
                } else {
                    failures.take(4).joinToString("；") { "${it.source.label}: ${it.error}" }
                }
                error("下载组件失败：$summary")
            }
        } finally {
            calls.forEach { it.cancel() }
            activeCalls.removeAll(calls.toSet())
            cancelHandle?.dispose()
            channel.close()
            partFiles.forEach { if (it.exists()) it.delete() }
        }
    }

    private fun httpGetText(
        url: String,
        call: ActiveInstallCall,
        connectMs: Int,
        readMs: Int,
        maxBytes: Int
    ): Pair<Int, String> {
        if (call.isCancelled) error("已取消")
        val conn = openConnection(url, connectMs, readMs)
        call.attach(conn)
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val body = stream?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (total < maxBytes) {
                    if (call.isCancelled) error("已取消")
                    val n = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                out.toString("UTF-8")
            }.orEmpty()
            return code to body
        } finally {
            call.detach(conn)
            conn.disconnect()
        }
    }

    private fun httpDownloadFile(
        url: String,
        dst: File,
        call: ActiveInstallCall,
        connectMs: Int,
        readMs: Int,
        onProgress: (Int) -> Unit
    ): Int {
        if (call.isCancelled) error("已取消")
        val conn = openConnection(url, connectMs, readMs)
        call.attach(conn)
        try {
            val code = conn.responseCode
            if (code !in 200..299) return code
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                dst.outputStream().use { out ->
                    val buf = ByteArray(16 * 1024)
                    var done = 0L
                    while (true) {
                        if (call.isCancelled) error("已取消")
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0L) {
                            onProgress(((done * 100L) / total).toInt().coerceIn(0, 100))
                        }
                    }
                }
            }
            return code
        } finally {
            call.detach(conn)
            conn.disconnect()
        }
    }

    private fun openConnection(url: String, connectMs: Int, readMs: Int): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        runCatching { Tls13Compat.configure(conn) }
        conn.requestMethod = "GET"
        conn.instanceFollowRedirects = true
        conn.connectTimeout = connectMs
        conn.readTimeout = readMs
        conn.setRequestProperty("User-Agent", "Mineoxa-Android/${BuildConfig.VERSION_NAME}")
        conn.setRequestProperty("Accept", "*/*")
        conn.setRequestProperty("Cache-Control", "no-cache")
        conn.setRequestProperty("Pragma", "no-cache")
        conn.useCaches = false
        return conn
    }

    private class ActiveInstallCall {
        private val cancelled = AtomicBoolean(false)
        private val currentConn = AtomicReference<HttpURLConnection?>(null)

        val isCancelled: Boolean get() = cancelled.get()

        fun attach(conn: HttpURLConnection) {
            currentConn.set(conn)
            if (cancelled.get()) disconnectAsync(conn)
        }

        fun detach(conn: HttpURLConnection) {
            currentConn.compareAndSet(conn, null)
        }

        fun cancel() {
            if (cancelled.compareAndSet(false, true)) {
                currentConn.getAndSet(null)?.let { disconnectAsync(it) }
            }
        }

        private fun disconnectAsync(conn: HttpURLConnection) {
            disconnectExecutor.execute { runCatching { conn.disconnect() } }
        }
    }

    private fun installVerifiedDex(stagingDex: File, sha256: String): File {
        runtimeDir.mkdirs()
        val shortHash = sha256.trim().lowercase().take(12).filter { it in '0'..'9' || it in 'a'..'f' }
        val targetName = if (shortHash.length == 12) "ai-agent-runtime-$shortHash.dex" else LEGACY_RUNTIME_DEX_NAME
        val targetFile = File(runtimeDir, targetName)
        if (targetFile.isFile && runCatching { computeSha256(targetFile).equals(sha256.trim(), ignoreCase = true) }.getOrDefault(false)) {
            stagingDex.delete()
        } else {
            if (targetFile.exists()) {
                targetFile.setWritable(true)
                targetFile.delete()
            }
            if (!stagingDex.renameTo(targetFile)) {
                stagingDex.copyTo(targetFile, overwrite = true)
                stagingDex.delete()
            }
        }
        // Android 14+ (targetSdk 34–36) 要求 DexClassLoader 加载的 DEX 必须为只读 (0444)
        targetFile.setWritable(false, false)
        targetFile.setReadOnly()
        return targetFile
    }

    private fun pruneObsoleteDexFiles(keepFileName: String) {
        runtimeDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name != keepFileName && file.name.endsWith(".dex")) {
                runCatching {
                    file.setWritable(true)
                    file.delete()
                }
            }
        }
    }

    private fun installVerifiedPack(stagingPack: File) {
        if (toolPackFile.exists()) toolPackFile.delete()
        if (!stagingPack.renameTo(toolPackFile)) {
            stagingPack.copyTo(toolPackFile, overwrite = true)
            stagingPack.delete()
        }
    }

    private fun readMeta(): AiInstalledMeta? {
        if (!metaFile.isFile) return null
        return runCatching {
            json.decodeFromString<AiInstalledMeta>(metaFile.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    internal fun validateManifestText(text: String, enforceCompat: Boolean = true): String? {
        val m = runCatching { json.decodeFromString<AiDistManifest>(text) }.getOrNull()
            ?: return "manifest.json 解析失败（可能是镜像返回了错误页）"
        val rt = m.runtime ?: return "manifest.json 缺少 runtime 字段"
        val tp = m.toolPack ?: return "manifest.json 缺少 toolPack 字段"
        if (rt.urls.none { AiRegistryConfig.isSecureHttpsUrl(it) } || rt.sha256.length != 64) {
            return "runtime 缺少有效 HTTPS 直链或 SHA-256"
        }
        if (tp.urls.none { AiRegistryConfig.isSecureHttpsUrl(it) } || tp.sha256.length != 64) {
            return "toolPack 缺少有效 HTTPS 直链或 SHA-256"
        }
        if (enforceCompat) {
            if (rt.abiVersion != AiApiContract.ABI_VERSION) {
                return "远端运行时 ABI 版本(${rt.abiVersion})与当前应用(${AiApiContract.ABI_VERSION})不兼容，请先更新 Mineoxa 主程序"
            }
            if (rt.minAppVersionCode > appVersionCode) {
                return "该 AI 运行时需要 Mineoxa versionCode >= ${rt.minAppVersionCode}（当前 $appVersionCode），请先更新主程序"
            }
        }
        return null
    }

    internal fun validateDexFile(file: File, expectedSha256: String): String? {
        validateDexMagic(file)?.let { return it }
        val actual = computeSha256(file)
        if (!actual.equals(expectedSha256.trim(), ignoreCase = true)) {
            return "DEX SHA-256 不匹配（期望 ${expectedSha256.take(12)}…，实际 ${actual.take(12)}…）"
        }
        return null
    }

    internal fun validateDexMagic(file: File): String? {
        if (!file.isFile || file.length() < 112L) return "DEX 文件过小或损坏"
        val header = ByteArray(8)
        file.inputStream().use { if (it.read(header) < 8) return "无法读取 DEX 文件头" }
        val magic = String(header, 0, 4, Charsets.US_ASCII)
        if (magic != "dex\n") return "非法 DEX 魔数（可能下载到了 HTML 错误页）"
        return null
    }

    internal fun validateToolPackFile(file: File, expectedSha256: String): String? {
        if (!file.isFile || file.length() < 10L) return "tool-pack.json 文件为空"
        val actual = computeSha256(file)
        if (!actual.equals(expectedSha256.trim(), ignoreCase = true)) {
            return "tool-pack.json SHA-256 不匹配"
        }
        val parsed = runCatching {
            json.decodeFromString<AiToolPack>(file.readText(Charsets.UTF_8))
        }.getOrNull() ?: return "tool-pack.json JSON 结构解析失败"
        if (parsed.version.isBlank()) return "tool-pack.json 缺少版本号"
        return null
    }

    companion object {
        private const val LEGACY_RUNTIME_DEX_NAME = "ai-agent-runtime.dex"
        private const val MANIFEST_OVERALL_TIMEOUT_MS = 10_000L
        private const val ARTIFACT_OVERALL_TIMEOUT_MS = 20_000L
        private const val MANIFEST_UPGRADE_GRACE_MS = 600L
        private const val MANIFEST_STALE_WAIT_GRACE_MS = 3_000L

        private val raceExecutor = Executors.newCachedThreadPool { r ->
            Thread(r, "ai-comp-race").apply { isDaemon = true }
        }
        private val disconnectExecutor = Executors.newCachedThreadPool { r ->
            Thread(r, "ai-comp-disconnect").apply { isDaemon = true }
        }

        fun computeSha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
