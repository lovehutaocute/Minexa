package com.mineserve.mobile.server

import android.content.Context
import android.net.Uri
import android.util.Log
import com.mineserve.mobile.R
import com.mineserve.mobile.data.MultiThreadDownloader
import com.mineserve.mobile.runtime.TermuxRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.jar.JarFile

/**
 * 插件管理器（重构版）
 *
 * 设计原则：
 *  1. 真实文件系统为唯一真相源 —— 扫描 plugins/ 目录下实际存在的 .jar 文件
 *  2. 三种安装方式：精选推荐库 / 本地 SAF 上传 / 自定义 URL 直装
 *  3. 启用/禁用采用 Bukkit 标准 —— 文件名以 `-` 前缀为禁用状态
 *  4. 多核心隔离 —— 每个核心独立 plugins/ 目录
 *  5. plugin.yml 元信息解析带 lastModified 缓存，文件未变直接复用
 */
class PluginManager(
    private val termux: TermuxRuntime,
    private val context: Context
) {

    companion object {
        private const val TAG = "PluginManager"
        private const val JAR_EXT = ".jar"
        private const val PMOD_EXT = ".pmod"
        private const val DISABLED_PREFIX = "-"
        /** 模组禁用后缀（Fabric/Forge 官方约定：xxx.jar → xxx.jar.disabled） */
        private const val MOD_DISABLED_SUFFIX = ".jar.disabled"
        private const val PMOD_DISABLED_SUFFIX = ".pmod.disabled"
        /** 历史版本遗留的禁用后缀（缺 .jar 的变体） */
        private const val LEGACY_DISABLED_SUFFIX = ".disabled"
        /** 更新前旧文件备份目录名（位于服务器目录下，与 mods/plugins 隔离防止误加载） */
        internal const val ADDON_BACKUPS_DIR = ".addon-backups"
        private const val MAX_ADDON_BACKUP_BATCHES = 5
        private const val MODRINTH_HASH_BATCH_SIZE = 100

        /** 手机优化包规格（仅 Fabric 核心展示） */
        data class OptPackModSpec(
            val slug: String,
            val displayName: String,
            val roleSummary: String
        )

        val MOBILE_OPT_PACK_MODS: List<OptPackModSpec> = listOf(
            OptPackModSpec("fabric-api", "Fabric API", "Fabric 模组运行核心前置 API"),
            OptPackModSpec("lithium", "Lithium", "服务端物理、AI 与区块逻辑深度优化"),
            OptPackModSpec("ferrite-core", "FerriteCore", "显著降低服务端内存占用"),
            OptPackModSpec("krypton", "Krypton", "Netty 网络发包与压缩栈优化"),
            OptPackModSpec("modernfix", "ModernFix", "加快启动速度并压低内存峰值"),
            OptPackModSpec("chunky", "Chunky", "区块预生成，减少跑图卡顿掉 TPS")
        )

        /** 规范化模组/插件标识（去非字母数字、转小写），解决 ferrite-core vs ferritecore-7.0.jar 匹配偏差。 */
        internal fun normalizeAddonKey(raw: String): String =
            raw.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")

        /** 判断文件名是否匹配给定 Modrinth slug（用于离线兜底去重）。 */
        internal fun fileNameMatchesSlug(fileName: String, slug: String): Boolean {
            val (baseName, _) = parseModFileName(fileName)
            val normFile = normalizeAddonKey(baseName)
            val normSlug = normalizeAddonKey(slug)
            if (normSlug.isEmpty() || normFile.isEmpty()) return false
            return normFile == normSlug || normFile.startsWith(normSlug)
        }

        /** 计算文件 SHA-1（40 位小写十六进制）。 */
        internal fun computeSha1Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-1")
            val buf = ByteArray(64 * 1024)
            FileInputStream(file).use { ins ->
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        internal fun hasAddonExtension(name: String): Boolean =
            name.endsWith(JAR_EXT, ignoreCase = true) || name.endsWith(PMOD_EXT, ignoreCase = true)

        /**
         * 单个文件的下载尝试次数。
         *
         * 2 次而不是 3 次：第一次失败通常拿到的是「分片断流」，第二次能续传的就续上了；
         * 两次都失败基本是源不可用，再多试只是让用户多等。
         */
        private const val DOWNLOAD_ATTEMPTS = 2

        /** 忽略大小写地剥离后缀（removeSuffix 区分大小写，会漏掉 .JAR 等变体）。 */
        private fun stripSuffixIgnoreCase(name: String, suffix: String): String {
            if (name.length < suffix.length) return name
            val tail = name.substring(name.length - suffix.length)
            return if (tail.equals(suffix, ignoreCase = true)) {
                name.substring(0, name.length - suffix.length)
            } else name
        }

        /**
         * 解析 mods 目录文件名 → (展示基名, 是否启用)。
         * 兼容：标准 .jar / .pmod / .jar.disabled / .pmod.disabled、遗留 .disabled、遗留 `-` 前缀、
         * 以及历史 bug 留下的无后缀文件（一律按禁用模组处理，可通过开关自愈为标准名）。
         */
        internal fun parseModFileName(name: String): Pair<String, Boolean> = when {
            name.endsWith(MOD_DISABLED_SUFFIX, ignoreCase = true) ->
                stripSuffixIgnoreCase(name, MOD_DISABLED_SUFFIX) to false
            name.endsWith(PMOD_DISABLED_SUFFIX, ignoreCase = true) ->
                stripSuffixIgnoreCase(name, PMOD_DISABLED_SUFFIX) to false
            name.endsWith(LEGACY_DISABLED_SUFFIX, ignoreCase = true) -> {
                val noDis = stripSuffixIgnoreCase(name, LEGACY_DISABLED_SUFFIX)
                val stripped = stripSuffixIgnoreCase(stripSuffixIgnoreCase(noDis, JAR_EXT), PMOD_EXT)
                stripped to false
            }
            name.startsWith(DISABLED_PREFIX) -> {
                val tail = name.substring(1)
                stripSuffixIgnoreCase(stripSuffixIgnoreCase(tail, JAR_EXT), PMOD_EXT) to false
            }
            name.endsWith(JAR_EXT, ignoreCase = true) ->
                stripSuffixIgnoreCase(name, JAR_EXT) to true
            name.endsWith(PMOD_EXT, ignoreCase = true) ->
                stripSuffixIgnoreCase(name, PMOD_EXT) to true
            else -> name to false
        }

        /** 计算切换后的目标文件名：启用恢复标准后缀，禁用追加 .disabled。 */
        internal fun modToggleTarget(fileName: String, enable: Boolean): String {
            val (baseName, _) = parseModFileName(fileName)
            val isPmod = fileName.endsWith(PMOD_EXT, ignoreCase = true) ||
                fileName.endsWith(PMOD_DISABLED_SUFFIX, ignoreCase = true)
            return if (isPmod) {
                if (enable) "$baseName$PMOD_EXT" else "$baseName$PMOD_DISABLED_SUFFIX"
            } else {
                if (enable) "$baseName$JAR_EXT" else "$baseName$MOD_DISABLED_SUFFIX"
            }
        }

        /** 判断 mods 目录里的文件是否按模组条目展示。 */
        private fun isModCandidate(f: File): Boolean {
            val name = f.name
            if (name.endsWith(JAR_EXT, ignoreCase = true) ||
                name.endsWith(PMOD_EXT, ignoreCase = true) ||
                name.endsWith(MOD_DISABLED_SUFFIX, ignoreCase = true) ||
                name.endsWith(PMOD_DISABLED_SUFFIX, ignoreCase = true) ||
                name.endsWith(LEGACY_DISABLED_SUFFIX, ignoreCase = true) ||
                name.startsWith(DISABLED_PREFIX)
            ) return true
            // 历史遗留的无后缀文件：内容为 zip（PK 魔数）才按模组展示
            if (!name.contains('.')) {
                return runCatching {
                    f.inputStream().use { ins ->
                        val head = ByteArray(2)
                        ins.read(head) == 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()
                    }
                }.getOrDefault(false)
            }
            return false
        }
        /**
         * 校验下载后的插件归档是否为有效 JAR/ZIP，并拦截明显是「多文件整合 ZIP 包」而非可直接加载插件 JAR 的归档
         *（例如 GitHub Release 仅发布含多个嵌套 .jar 的压缩包如 CombatLogX-xxx.zip）。
         */
        internal fun validatePluginArchive(file: File, displayName: String = file.name) {
            var entryCount = 0
            var hasPluginDescriptor = false
            var hasClassFiles = false
            val nestedJars = mutableListOf<String>()
            val validArchive = runCatching {
                JarFile(file).use { jar ->
                    val entries = jar.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        entryCount++
                        val lower = entry.name.lowercase(Locale.ROOT)
                        if (lower == "plugin.yml" || lower == "paper-plugin.yml" ||
                            lower == "bungee.yml" || lower == "velocity-plugin.json" ||
                            lower == "plugin.json" || lower == "nukkit.yml"
                        ) {
                            hasPluginDescriptor = true
                        } else if (lower.endsWith(".class")) {
                            hasClassFiles = true
                        } else if (!entry.isDirectory && lower.endsWith(".jar")) {
                            nestedJars += entry.name.substringAfterLast('/')
                        }
                    }
                    entryCount > 0
                }
            }.getOrDefault(false)
            if (!validArchive) {
                throw RuntimeException(
                    "Downloaded plugin archive '$displayName' is corrupted or not a valid JAR/ZIP file (possibly an HTML error page or truncated download)."
                )
            }
            if (!hasPluginDescriptor && !hasClassFiles && nestedJars.isNotEmpty()) {
                val sample = nestedJars.take(4).joinToString(", ")
                throw RuntimeException(
                    "Downloaded file '$displayName' is a ZIP bundle containing nested JAR(s) ($sample), not a runnable plugin JAR. " +
                        "Please install from a direct .jar link, Modrinth slug, or Hangar owner/slug instead."
                )
            }
        }

        /** 根据服务端核心或指定加载器返回 Modrinth 兼容加载器列表（严格隔离插件加载器与模组加载器，防止混装）。 */
        internal fun compatibleModrinthLoaders(loader: String): List<String> {
            val norm = loader.trim().lowercase(Locale.ROOT)
            return when (norm) {
                "" -> emptyList()
                "paper", "purpur" -> listOf("paper", "purpur", "spigot", "bukkit")
                "spigot", "bukkit" -> listOf("spigot", "bukkit", "paper", "purpur")
                "velocity" -> listOf("velocity")
                "bungeecord", "waterfall" -> listOf("bungeecord", "waterfall")
                else -> listOf(norm)
            }
        }

        /** 生成 Modrinth 版本查询降级顺序：有 loader 约束时绝不丢弃 loader（避免给 Paper 错装 Fabric 模组）。 */
        internal fun buildModrinthVersionQueries(mcVersion: String, loaders: List<String>): List<String> {
            val cleanMc = mcVersion.trim()
            val cleanLoaders = loaders.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct()
            val encMc = if (cleanMc.isNotEmpty()) {
                java.net.URLEncoder.encode("[\"$cleanMc\"]", "UTF-8")
            } else ""
            val encLoaders = if (cleanLoaders.isNotEmpty()) {
                val arr = cleanLoaders.joinToString(",") { "\"$it\"" }
                java.net.URLEncoder.encode("[$arr]", "UTF-8")
            } else ""
            return when {
                encLoaders.isNotEmpty() && encMc.isNotEmpty() -> listOf(
                    "?game_versions=$encMc&loaders=$encLoaders",
                    "?loaders=$encLoaders"
                )
                encLoaders.isNotEmpty() -> listOf("?loaders=$encLoaders")
                encMc.isNotEmpty() -> listOf("?game_versions=$encMc", "")
                else -> listOf("")
            }
        }

        private val SAFE_REPO_SEGMENT_RE = Regex("^[A-Za-z0-9._-]+$")

        internal fun parseOwnerSlugPair(raw: String, stripPrefixHost: String): Pair<String, String>? {
            val cleaned = raw.trim()
                .removePrefix("https://$stripPrefixHost/")
                .removePrefix("http://$stripPrefixHost/")
                .substringBefore('?')
                .substringBefore('#')
                .trim('/')
            val parts = cleaned.split('/').filter { it.isNotEmpty() }
            if (parts.size < 2) return null
            val owner = parts[0]
            val repo = parts[1].removeSuffix(".git")
            if (owner == "." || owner == ".." || repo == "." || repo == "..") return null
            if (!SAFE_REPO_SEGMENT_RE.matches(owner) || !SAFE_REPO_SEGMENT_RE.matches(repo)) return null
            return owner to repo
        }

        private const val UPDATE_CHECK_COOLDOWN_MS = 5 * 60 * 1000L  // 更新检测冷却 5 分钟
    }

    /**
     * 精选插件库
     *
     * URL 选择策略：优先使用 GitHub Releases latest 重定向（自动跟随最新版本）
     */
    data class CuratedPlugin(
        val id: String,
        val name: String,
        val author: String,
        val description: String,
        val avatarText: String,
        val homepage: String,
        val downloadUrl: String,
        val targetFileName: String,
        /** GitHub 仓库全名（owner/repo），用于更新检测 API */
        val repo: String,
        /** asset 文件名包含模式；非空时下载前用 GitHub API 动态解析最新 asset 直链（如 ViaVersion） */
        val githubAssetPattern: String? = null
    )

    /** 精选插件已下线（统一从 Modrinth 等平台获取，避免失效链接） */
    val curatedPlugins: List<CuratedPlugin> = emptyList()

    /**
     * 从 plugin.yml 解析出的插件元信息
     * 兼容 Bukkit/Spigot/Paper 的 plugin.yml 和 paper-plugin.yml
     */
    data class PluginMeta(
        val name: String,
        val version: String,
        val mainClass: String,
        val author: String,
        val description: String,
        val apiVersion: String,
        val depends: List<String>,
        val softDepends: List<String>
    )

    /**
     * 真实已安装插件（来自文件系统扫描 + plugin.yml 解析）
     */
    data class InstalledPlugin(
        val fileName: String,
        val baseName: String,
        val sizeBytes: Long,
        val sizeText: String,
        val lastModified: Long,
        val lastModifiedText: String,
        val isEnabled: Boolean,
        val sourceTag: String,          // "精选" / "本地"
        val meta: PluginMeta?           // plugin.yml 解析结果，可能为空（非插件 jar）
    )

    /**
     * 检测插件冲突：plugin.yml 同名或同主类的插件（可能导致加载失败或互相覆盖）。
     * @return 人类可读的冲突描述列表，无冲突时为空
     */
    fun detectPluginConflicts(plugins: List<InstalledPlugin>): List<String> {
        val withMeta = plugins.filter { it.meta != null }
        val conflicts = mutableListOf<String>()
        withMeta.groupBy { it.meta!!.name.lowercase() }
            .filter { it.value.size > 1 }
            .forEach { (_, group) ->
                conflicts += "插件名称重复「${group.first().meta!!.name}」: ${group.joinToString("、") { it.fileName }}"
            }
        withMeta.filter { it.meta!!.mainClass.isNotBlank() }
            .groupBy { it.meta!!.mainClass }
            .filter { it.value.size > 1 }
            .forEach { (mainClass, group) ->
                conflicts += "主类重复「$mainClass」: ${group.joinToString("、") { it.fileName }}"
            }
        return conflicts
    }

    /**
     * 精选插件的更新检测结果
     */
    data class CuratedUpdateInfo(
        val curated: CuratedPlugin,
        val latestVersion: String,      // GitHub Releases 最新 tag
        val latestReleaseUrl: String,   // GitHub Releases 页面
        val installedVersion: String?,  // 已安装版本（从 plugin.yml 解析），null 表示未安装
        val hasUpdate: Boolean          // 是否有更新
    )

    // ── plugin.yml 解析缓存：key = jar.absolutePath，value = (lastModified, meta) ──
    private val metaCache = ConcurrentHashMap<String, Pair<Long, PluginMeta?>>()

    // ── 更新检测缓存：key = curated.id，value = (检测时间戳, info) ──
    private val updateCache = ConcurrentHashMap<String, Pair<Long, CuratedUpdateInfo>>()

    // ── 文件 SHA-1 缓存：key = absolutePath，value = Triple(lastModified, length, sha1) ──
    private val sha1Cache = ConcurrentHashMap<String, Triple<Long, Long, String>>()

    // ── 通用 Modrinth SHA-1 更新检查缓存：key = cacheKey，value = (timestamp, items) ──
    private val addonUpdateCache = ConcurrentHashMap<String, Pair<Long, List<AddonUpdateItem>>>()

    /**
     * 扫描指定核心目录下 plugins/ 文件夹的所有 .jar / .pmod 文件
     * 并行解析 plugin.yml 以加速
     */
    suspend fun scan(dirName: String): List<InstalledPlugin> = withContext(Dispatchers.IO) {
        val pluginsDir = pluginsDirOf(dirName)
        if (!pluginsDir.exists() || !pluginsDir.isDirectory) {
            pluginsDir.mkdirs()
            return@withContext emptyList()
        }
        val jarFiles = pluginsDir.listFiles { f ->
            f.isFile && hasAddonExtension(f.name)
        }?.toList() ?: emptyList()

        // 并行解析每个 jar 的 plugin.yml
        val installed = jarFiles.map { f ->
            async { toInstalledPlugin(f) }
        }.map { it.await() }

        installed.sortedWith(
            compareByDescending<InstalledPlugin> { it.isEnabled }
                .thenByDescending { it.lastModified }
        )
    }

    /**
     * 校验下载临时文件的 SHA-1 摘要（当上游如 Modrinth 提供期望哈希时强制比对，防止 CDN/镜像陈旧或被篡改）。
     */
    internal fun verifyExpectedSha1(file: File, expectedSha1: String?, displayName: String) {
        val expected = expectedSha1?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (expected.isEmpty()) return
        val actual = computeSha1Hex(file).lowercase(Locale.ROOT)
        if (actual != expected) {
            throw RuntimeException("SHA-1 完整性校验失败（$displayName）：期望 $expected，实际 $actual")
        }
    }

    /**
     * 从 URL 下载插件到指定核心的 plugins/ 目录
     * @param expectedSha1 可选：上游提供的 SHA-1 摘要，非空时下载后强制校验，不匹配即拒绝落盘并删除临时文件
     * @param onProgress (已下载字节, 总字节, 速度 bytes/s)
     */
    suspend fun installFromUrl(
        url: String,
        targetFileName: String,
        dirName: String,
        expectedSha1: String? = null,
        onProgress: (Long, Long, Long) -> Unit = { _, _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        val pluginsDir = pluginsDirOf(dirName).apply { mkdirs() }
        val target = File(pluginsDir, ensureJarExtension(sanitizeFileName(targetFileName, "plugin.jar")))
        val tmp = File(pluginsDir, "${target.name}.tmp")
        val backup: File? = if (target.exists()) File(pluginsDir, "${target.name}.bak") else null
        if (tmp.exists()) tmp.delete()
        // 清缓存（旧文件解析结果失效）
        metaCache.remove(target.absolutePath)

        try {
            downloadTo(url, tmp, onProgress)
            if (!tmp.exists() || tmp.length() < 1024) {
                throw RuntimeException(context.getString(R.string.s128, tmp.length()))
            }
            verifyExpectedSha1(tmp, expectedSha1, target.name)
            validatePluginArchive(tmp, target.name)
            if (backup != null) {
                if (backup.exists()) backup.delete()
                target.renameTo(backup)
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            backup?.takeIf { it.exists() }?.delete()
            target
        } catch (e: Exception) {
            if (tmp.exists()) tmp.delete()
            if (backup?.exists() == true && !target.exists()) backup.renameTo(target)
            throw e
        }
    }

    /**
     * 从本地 Uri 上传插件到指定核心的 plugins/ 目录
     * @return 实际保存的文件名
     */
    suspend fun installFromUri(uri: Uri, dirName: String, fallbackName: String = "plugin.jar"): String =
        withContext(Dispatchers.IO) {
            val pluginsDir = pluginsDirOf(dirName).apply { mkdirs() }
            val safeName = ensureJarExtension(sanitizeFileName(queryFileName(uri), fallbackName))
            val target = File(pluginsDir, safeName)

            val input = context.contentResolver.openInputStream(uri)
                ?: throw RuntimeException(context.getString(R.string.s129, uri.toString()))
            input.use { ins ->
                FileOutputStream(target).use { fos ->
                    ins.copyTo(fos, bufferSize = 64 * 1024)
                }
            }
            if (target.length() < 1024) {
                target.delete()
                throw RuntimeException(context.getString(R.string.s130))
            }
            target.name
        }

    /**
     * 删除指定插件文件
     * @param alsoRemoveDataDir 是否同时删除插件数据目录（plugins/插件名/）
     */
    suspend fun delete(fileName: String, dirName: String, alsoRemoveDataDir: Boolean = false): Boolean =
        withContext(Dispatchers.IO) {
            val pluginsDir = pluginsDirOf(dirName)
            // 文件名可能来自外部（MCP / 导入）：`../server.properties` 经 File(dir, name)
            // 会落到服务端目录里。这里要求它必须是不含目录成分的纯文件名。
            val safe = sanitizeFileName(fileName, "")
            if (safe.isEmpty() || safe != fileName) return@withContext false
            val file = File(pluginsDir, safe)
            if (!file.exists()) return@withContext false
            if (file.canonicalFile.parentFile?.canonicalPath != pluginsDir.canonicalPath) return@withContext false

            // 先尝试解析元信息获取插件名（用于清理数据目录）
            val pluginName = if (alsoRemoveDataDir) {
                val installed = toInstalledPlugin(file)
                installed.meta?.name ?: installed.baseName
            } else null

            // 清缓存
            metaCache.remove(file.absolutePath)

            val ok = file.delete()
            if (!ok) {
                termux.execOnce("rm", "-f", file.absolutePath)
            }

            // 清理插件数据目录。
            //
            // pluginName 来自插件自己的 plugin.yml（`name: ../world` 这种可以任意构造），
            // 它和新插件文件名一样是**外部输入**：只做 File(pluginsDir, name) 拼路径的话，
            // `../world` 会落到服务端目录里，deleteRecursively() 直接把世界删掉。
            // 所以这里的净化规则必须与上面的 fileName 完全一致（纯文件名 + canonical 父目录校验）。
            if (alsoRemoveDataDir && pluginName != null) {
                val safeDataName = sanitizeFileName(pluginName, "")
                if (safeDataName.isNotEmpty() && safeDataName == pluginName) {
                    val dataDir = File(pluginsDir, safeDataName)
                    val insidePlugins = dataDir.canonicalFile.parentFile?.canonicalPath == pluginsDir.canonicalPath
                    if (insidePlugins && dataDir.exists() && dataDir.isDirectory) {
                        dataDir.deleteRecursively()
                    } else {
                        Log.w(TAG, "delete: 跳过可疑插件数据目录 ${dataDir.absolutePath}")
                    }
                } else {
                    Log.w(TAG, "delete: 插件名不是纯文件名，已跳过数据目录清理: $pluginName")
                }
            }
            !file.exists()
        }

    /**
     * 切换插件启用状态
     * Bukkit 标准：文件名以 `-` 前缀表示禁用
     * @return 切换后的新文件名
     */
    suspend fun toggleEnabled(fileName: String, dirName: String): String? = withContext(Dispatchers.IO) {
        val pluginsDir = pluginsDirOf(dirName)
        // 与 delete 同规则：拒绝含目录成分的文件名，避免 `../xxx` 改写服务端目录里的其它文件
        val safe = sanitizeFileName(fileName, "")
        if (safe.isEmpty() || safe != fileName) return@withContext null
        val file = File(pluginsDir, safe)
        if (!file.exists()) return@withContext null
        if (file.canonicalFile.parentFile?.canonicalPath != pluginsDir.canonicalPath) return@withContext null

        val newName = if (safe.startsWith(DISABLED_PREFIX)) safe.substring(1) else "$DISABLED_PREFIX$safe"
        val target = File(pluginsDir, newName)

        // 同步迁移缓存 key
        val oldCache = metaCache.remove(file.absolutePath)
        if (file.renameTo(target)) {
            if (oldCache != null) metaCache[target.absolutePath] = oldCache
            newName
        } else null
    }

    /**
     * 检测某个精选插件是否已安装（同 baseName 视为已安装，不区分大小写和禁用前缀）
     */
    fun isCuratedInstalled(curated: CuratedPlugin, installedList: List<InstalledPlugin>): Boolean {
        val targetBase = curated.targetFileName.removeSuffix(JAR_EXT)
        return installedList.any { it.baseName.equals(targetBase, ignoreCase = true) }
    }

    /**
     * 检测精选插件的更新状态
     * 5 分钟内复用缓存，避免频繁请求 GitHub API
     */
    suspend fun checkCuratedUpdates(installedList: List<InstalledPlugin>): List<CuratedUpdateInfo> =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            // 找出需要重新检测的项（未缓存或已过期）
            val needFetch = curatedPlugins.filter { c ->
                val cached = updateCache[c.id]
                cached == null || now - cached.first > UPDATE_CHECK_COOLDOWN_MS
            }

            // 并行请求 GitHub API
            val freshInfos = needFetch.map { c ->
                async {
                    val installed = installedList.find {
                        it.baseName.equals(c.targetFileName.removeSuffix(JAR_EXT), ignoreCase = true)
                    }
                    val installedVersion = installed?.meta?.version
                    try {
                        val (latestVer, releaseUrl) = fetchLatestRelease(c.repo)
                        val hasUpdate = installedVersion != null && !installedVersion.equals(latestVer, ignoreCase = true)
                        CuratedUpdateInfo(c, latestVer, releaseUrl, installedVersion, hasUpdate)
                    } catch (e: Exception) {
                        Log.w(TAG, "checkUpdates failed for ${c.id}: ${e.message}")
                        CuratedUpdateInfo(c, context.getString(R.string.s131), c.homepage, installedVersion, false)
                    }
                }
            }.map { it.await() }

            // 写入缓存
            freshInfos.forEach { info ->
                updateCache[info.curated.id] = now to info
            }

            // 合并缓存与新检测
            curatedPlugins.map { c ->
                updateCache[c.id]?.second ?: run {
                    val installed = installedList.find {
                        it.baseName.equals(c.targetFileName.removeSuffix(JAR_EXT), ignoreCase = true)
                    }
                    CuratedUpdateInfo(c, context.getString(R.string.s131), c.homepage, installed?.meta?.version, false)
                }
            }
        }

    /**
     * 清空更新检测缓存（强制下次重新检测）
     */
    fun invalidateUpdateCache() {
        updateCache.clear()
        addonUpdateCache.clear()
    }

    // ── 私有辅助 ────────────────────────────────────────────

    private fun pluginsDirOf(dirName: String): File {
        return File(termux.serverDirFor(dirName), "plugins").apply { mkdirs() }
    }

    private fun toInstalledPlugin(f: File): InstalledPlugin {
        val rawName = f.name
        val isEnabled = !rawName.startsWith(DISABLED_PREFIX)
        val baseName = if (isEnabled) rawName else rawName.substring(1)
        val baseNameNoExt = stripSuffixIgnoreCase(stripSuffixIgnoreCase(baseName, JAR_EXT), PMOD_EXT)

        val sourceTag = when {
            curatedPlugins.any { it.targetFileName.equals(baseName, ignoreCase = true) } -> "精选"
            else -> "本地"
        }

        // 解析 plugin.yml（带缓存）
        val meta = readPluginMetaCached(f)

        return InstalledPlugin(
            fileName = rawName,
            baseName = baseNameNoExt,
            sizeBytes = f.length(),
            sizeText = formatFileSize(f.length()),
            lastModified = f.lastModified(),
            lastModifiedText = formatTime(f.lastModified()),
            isEnabled = isEnabled,
            sourceTag = sourceTag,
            meta = meta
        )
    }

    /**
     * 读取 jar 内的 plugin.yml / paper-plugin.yml，带 lastModified 缓存
     */
    private fun readPluginMetaCached(f: File): PluginMeta? {
        val lastMod = f.lastModified()
        val cached = metaCache[f.absolutePath]
        if (cached != null && cached.first == lastMod) {
            return cached.second
        }
        val meta = try {
            readPluginMeta(f)
        } catch (e: Exception) {
            Log.w(TAG, "readPluginMeta failed for ${f.name}: ${e.message}")
            null
        }
        metaCache[f.absolutePath] = lastMod to meta
        return meta
    }

    /**
     * 从 jar 内读取 plugin.yml 或 paper-plugin.yml
     * 支持 Bukkit/Spigot/Paper 三种格式
     */
    private fun readPluginMeta(f: File): PluginMeta? {
        JarFile(f).use { jar ->
            // 优先 paper-plugin.yml，其次 plugin.yml
            val entry = jar.getEntry("paper-plugin.yml") ?: jar.getEntry("plugin.yml") ?: return null
            val yamlText = jar.getInputStream(entry).bufferedReader().use { it.readText() }
            return parsePluginYaml(yamlText)
        }
    }

    /**
     * 解析 plugin.yml 文本
     * 简单行解析，兼容 Bukkit/Spigot/Paper 格式，避免引入完整 YAML 库
     * 仅提取顶层字段，不支持嵌套结构
     */
    private fun parsePluginYaml(text: String): PluginMeta? {
        // 收集顶层 key: value 对（缩进为 0 的行）
        val topFields = mutableMapOf<String, String>()
        var currentKey: String? = null
        var currentValue = StringBuilder()
        var inList = false

        fun flush() {
            if (currentKey != null) {
                val value = currentValue.toString().trim()
                if (value.isNotEmpty()) {
                    topFields[currentKey!!] = value
                }
                currentKey = null
                currentValue = StringBuilder()
            }
        }

        for (line in text.lines()) {
            if (line.isBlank() || line.trim().startsWith("#")) continue
            val indent = line.takeWhile { it == ' ' }.length
            val trimmed = line.trim()

            if (indent == 0 && trimmed.contains(":")) {
                // 顶层字段
                flush()
                val idx = trimmed.indexOf(":")
                currentKey = trimmed.substring(0, idx).trim()
                val rest = trimmed.substring(idx + 1).trim()
                if (rest.isNotEmpty()) {
                    currentValue.append(rest)
                    inList = false
                } else {
                    // 可能是多行列表（下一行检查）
                    inList = false
                }
            } else if (currentKey != null) {
                // 多行列表项
                if (trimmed.startsWith("- ") || trimmed.startsWith("-")) {
                    val item = trimmed.removePrefix("-").trim().trim('\'').trim('"')
                    if (currentValue.isNotEmpty()) currentValue.append(", ")
                    currentValue.append(item)
                    inList = true
                } else if (!inList) {
                    // 多行字符串值（换行续行）
                    currentValue.append(" ").append(trimmed)
                }
            }
        }
        flush()

        val name = topFields["name"] ?: return null
        val version = topFields["version"] ?: "未知"
        val mainClass = topFields["main"] ?: topFields["bootstrap"] ?: ""
        val author = topFields["author"] ?: topFields["authors"] ?: "未知"
        val description = topFields["description"] ?: ""
        val apiVersion = topFields["api-version"] ?: ""
        val depends = topFields["depend"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
        val softDepends = topFields["softdepend"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()

        return PluginMeta(
            name = name,
            version = version,
            mainClass = mainClass,
            author = author,
            description = description,
            apiVersion = apiVersion,
            depends = depends,
            softDepends = softDepends
        )
    }

    /**
     * 拉取 GitHub API 响应体（跟随重定向）。
     *
     * 直连优先（api.github.com 延迟最低），失败时退到 `cdn.gh-proxy.com`——它是 2026-10 实测
     * 唯一能代理 `api.github.com` 的镜像（ghfast.top / gh-proxy.com / ghproxy.net 对 api 请求均 403）。
     */
    private fun fetchGithubApiBody(path: String): String {
        val candidates = com.mineserve.mobile.data.MirrorUrlResolver.githubApiUrls(
            apiUrl = "https://api.github.com/$path",
            includeStaticProxiesAsLastResort = false
        )
        var last: Exception? = null
        for (api in candidates) {
            val conn = (URL(api).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "McServerManager/1.0 (Android)")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) throw RuntimeException("GitHub API HTTP $code")
                return conn.inputStream.bufferedReader().use { it.readText() }
            } catch (e: Exception) {
                last = e
                Log.w(TAG, "GitHub API 源失败，尝试下一个: $api (${e.message})")
            } finally {
                conn.disconnect()
            }
        }
        throw last ?: RuntimeException("GitHub API unavailable")
    }

    /**
     * 调用 GitHub API 获取最新 Release 信息
     * @return (tag_name, html_url)
     */
    private fun fetchLatestRelease(repo: String): Pair<String, String> {
        val body = fetchGithubApiBody("repos/$repo/releases/latest")
        // 简单 JSON 解析（避免引入完整 JSON 库）
        val tagRegex = """"tag_name"\s*:\s*"([^"]+)"""".toRegex()
        val urlRegex = """"html_url"\s*:\s*"([^"]+)"""".toRegex()
        val tag = tagRegex.find(body)?.groupValues?.get(1)
            ?: throw RuntimeException("未找到 tag_name 字段")
        val releaseUrl = urlRegex.find(body)?.groupValues?.get(1) ?: "https://github.com/$repo/releases"
        return tag to releaseUrl
    }

    data class GithubAssetResolution(
        val tagName: String,
        val downloadUrl: String?,
        val fileName: String?,
        val availableAssets: List<String>
    )

    @Serializable
    private data class GithubReleasePayload(
        val tag_name: String = "",
        val assets: List<GithubReleaseAsset> = emptyList()
    )

    @Serializable
    private data class GithubReleaseAsset(
        val name: String = "",
        val browser_download_url: String = ""
    )

    internal fun parseGithubReleaseAssets(body: String, pattern: String = ""): GithubAssetResolution {
        val payload = modrinthJson.decodeFromString<GithubReleasePayload>(body)
        val cleanPattern = pattern.trim().lowercase(Locale.ROOT)
        val validAssets = payload.assets.filter { it.name.isNotBlank() && it.browser_download_url.isNotBlank() }
        val jarAssets = validAssets.filter { a ->
            val lower = a.name.lowercase(Locale.ROOT)
            lower.endsWith(".jar") &&
                !lower.contains("-sources") &&
                !lower.contains("-dev") &&
                !lower.contains("-javadoc") &&
                !lower.contains("-api")
        }
        val matched = if (cleanPattern.isNotEmpty()) {
            jarAssets.firstOrNull { it.name.lowercase(Locale.ROOT).contains(cleanPattern) }
                ?: validAssets.firstOrNull {
                    val lower = it.name.lowercase(Locale.ROOT)
                    lower.endsWith(".jar") && lower.contains(cleanPattern)
                }
        } else {
            jarAssets.minByOrNull { it.name.length }
        }
        return GithubAssetResolution(
            tagName = payload.tag_name,
            downloadUrl = matched?.browser_download_url,
            fileName = matched?.name,
            availableAssets = validAssets.map { it.name }
        )
    }

    /**
     * 解析 GitHub 最新 release 的 .jar 附件（结构化 JSON 解析，同时返回全部可用附件名以便排障）。
     */
    fun resolveLatestGithubReleaseJar(repo: String, pattern: String = ""): GithubAssetResolution {
        val (owner, name) = parseOwnerSlugPair(repo, "github.com")
            ?: throw IllegalArgumentException("Invalid github_repo '$repo': expected 'owner/repo'.")
        val body = fetchGithubApiBody("repos/$owner/$name/releases/latest")
        return parseGithubReleaseAssets(body, pattern)
    }

    /**
     * 解析 GitHub 最新 release 中匹配指定名称模式的 .jar asset 下载直链。
     * 用于 asset 文件名带版本号的仓库（如 ViaVersion-4.x.x.jar，无固定 latest/download 文件名）。
     * @param repo GitHub 仓库全名（owner/repo）
     * @param pattern asset 文件名包含的模式（如 "ViaVersion"）
     * @return 匹配的 browser_download_url；解析失败返回 null
     */
    fun resolveLatestAsset(repo: String, pattern: String): String? {
        return runCatching {
            resolveLatestGithubReleaseJar(repo, pattern).downloadUrl
        }.getOrNull()
    }

    private fun ensureJarExtension(name: String): String {
        return if (name.endsWith(JAR_EXT, ignoreCase = true)) name else "$name$JAR_EXT"
    }

    /**
     * 净化来自 SAF（`_display_name` / `lastPathSegment`）或远端的文件名。
     *
     * 只取最后一段路径，拒绝空串、`.`、`..`，否则回退 [fallback]。不净化的话，
     * provider 返回 `../../server.jar` 这类名字会经 `File(dir, name)` 写出目录之外。
     * 思路与 `ServerImportLayout.importedJarFileName` 一致。
     */
    private fun sanitizeFileName(name: String?, fallback: String): String {
        val base = name?.substringAfterLast('/')?.substringAfterLast('\\')?.trim().orEmpty()
        return if (base.isEmpty() || base == "." || base == "..") fallback else base
    }

    private fun queryFileName(uri: Uri): String? {
        return try {
            val cursor = context.contentResolver.query(uri, null, null, null, null)
            cursor?.use {
                if (it.moveToFirst()) {
                    val idx = it.getColumnIndex("_display_name")
                    if (idx >= 0) it.getString(idx) else uri.lastPathSegment
                } else null
            }
        } catch (e: Exception) {
            Log.w(TAG, "queryFileName failed: ${e.message}")
            uri.lastPathSegment
        }
    }

    private fun formatFileSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.ROOT, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.ROOT, "%.2f MB", mb)
    }

    private fun formatTime(ts: Long): String {
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(ts))
    }

    /**
     * 下载到 [target]，失败重试一次。
     *
     * 为什么要自带重试：下载层在「分片中途断流」时会把失败交回调用方（保留分片等续传），
     * 而这里是插件/模组下载**唯一**的下载入口、没有外层重试循环。以前下载层会自己回退
     * 单流兜住，现在不兜了 —— 不在这一层补一次重试，就是「网络抖一下插件就装不上」。
     *
     * 必须是 suspend（不能套 runBlocking）：套 runBlocking 之后这个函数跟调用方的协程
     * 就断了联系，用户点取消 / 页面销毁时既不中断下载、也走不到下面的取消分支，
     * 只能干等两轮重试跑完。
     *
     * 两次都失败就清掉续传残留：plugins/ 和 mods/ 是用户会自己翻的目录，
     * 不该留一堆 `.part<偏移>` 的碎文件。
     */
    private suspend fun downloadTo(
        url: String,
        target: File,
        onProgress: (Long, Long, Long) -> Unit
    ) {
        var last: Exception? = null
        for (attempt in 1..DOWNLOAD_ATTEMPTS) {
            try {
                MultiThreadDownloader.download(
                    url = url,
                    target = target,
                    onProgress = onProgress,
                    onLog = { logMsg -> Log.i(TAG, "download: $logMsg") }
                )
                return
            } catch (e: kotlinx.coroutines.CancellationException) {
                // 用户取消/页面销毁：不重试，也不清理（下次下载还能续传）。
                throw e
            } catch (e: Exception) {
                last = e
                Log.w(TAG, "download attempt $attempt/$DOWNLOAD_ATTEMPTS failed: ${e.message}")
                if (attempt < DOWNLOAD_ATTEMPTS) kotlinx.coroutines.delay(1_500L)
            }
        }
        MultiThreadDownloader.clearResumeState(target)
        throw last ?: RuntimeException("下载失败")
    }

    // ── 模组管理（Fabric/Forge 的 mods/ 目录） ─────────────────────

    /** 模组目录：{serverDir}/mods */
    fun modsDirOf(dirName: String): File =
        File(termux.serverDirFor(dirName), "mods")

    /** 已安装模组条目（简化，不解析 jar 内元信息） */
    data class ModEntry(
        val fileName: String,
        val baseName: String,
        val sizeText: String,
        val isEnabled: Boolean
    )

    /** 读取 mods/ 目录下的模组列表。除标准 .jar/.jar.disabled 外，还识别历史版本
     *  遗留的禁用形态（.disabled、`-` 前缀、无后缀的 jar 文件），避免条目凭空消失。 */
    fun readMods(dirName: String): List<ModEntry> {
        val dir = modsDirOf(dirName)
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles { f -> f.isFile && isModCandidate(f) }
            ?.sortedBy { it.name.lowercase() }
            ?.map { f ->
                val (baseName, isEnabled) = parseModFileName(f.name)
                ModEntry(f.name, baseName, formatSize(f.length()), isEnabled)
            } ?: emptyList()
    }

    /** 切换模组启用状态（.jar ↔ .jar.disabled），并自愈历史遗留的坏文件名。 */
    suspend fun toggleModEnabled(fileName: String, dirName: String): String? = withContext(Dispatchers.IO) {
        val dir = modsDirOf(dirName)
        val file = File(dir, fileName)
        if (!file.exists()) return@withContext null
        val (_, isEnabled) = parseModFileName(fileName)
        val target = modToggleTarget(fileName, !isEnabled)
        if (target == fileName) return@withContext null
        return@withContext if (file.renameTo(File(dir, target))) target else null
    }

    /** 删除模组文件 */
    suspend fun deleteMod(fileName: String, dirName: String): Boolean = withContext(Dispatchers.IO) {
        val dir = modsDirOf(dirName)
        val file = File(dir, fileName)
        if (!file.exists()) return@withContext false
        file.delete() || run { termux.execOnce("rm", "-f", file.absolutePath); !file.exists() }
    }

    /** 从 URL 下载安装模组到 mods/ 目录（先写入 .tmp 并校验可选 SHA-1 与 JAR/ZIP 完整性后再原子落盘） */
    suspend fun installModFromUrl(
        url: String,
        targetFileName: String,
        dirName: String,
        expectedSha1: String? = null,
        onProgress: (Long, Long, Long) -> Unit = { _, _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        val dir = modsDirOf(dirName).apply { mkdirs() }
        val target = File(dir, ensureJarExtension(sanitizeFileName(targetFileName, "mod.jar")))
        val tmp = File(dir, "${target.name}.tmp")
        val backup: File? = if (target.exists()) File(dir, "${target.name}.bak") else null
        if (tmp.exists()) tmp.delete()
        try {
            downloadTo(url, tmp, onProgress)
            if (!tmp.exists() || tmp.length() < 1024) {
                throw RuntimeException(context.getString(R.string.s128, tmp.length()))
            }
            verifyExpectedSha1(tmp, expectedSha1, target.name)
            val validArchive = runCatching {
                JarFile(tmp).use { it.entries().hasMoreElements() }
            }.getOrDefault(false)
            if (!validArchive) {
                throw RuntimeException("Downloaded mod archive '${target.name}' is corrupted or truncated (invalid ZIP/JAR header).")
            }
            if (backup != null) {
                if (backup.exists()) backup.delete()
                target.renameTo(backup)
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            backup?.takeIf { it.exists() }?.delete()
            target
        } catch (e: Exception) {
            if (tmp.exists()) tmp.delete()
            if (backup?.exists() == true && !target.exists()) backup.renameTo(target)
            throw e
        }
    }

    /** 从本地 Uri 上传模组到 mods/ 目录 */
    suspend fun installModFromUri(uri: Uri, dirName: String, fallbackName: String = "mod.jar"): String =
        withContext(Dispatchers.IO) {
            val dir = modsDirOf(dirName).apply { mkdirs() }
            val safeName = ensureJarExtension(sanitizeFileName(queryFileName(uri), fallbackName))
            val target = File(dir, safeName)
            val input = context.contentResolver.openInputStream(uri)
                ?: throw RuntimeException(context.getString(R.string.s129, uri.toString()))
            input.use { ins ->
                FileOutputStream(target).use { fos ->
                    ins.copyTo(fos, bufferSize = 64 * 1024)
                }
            }
            if (target.length() < 1024) {
                target.delete()
                throw RuntimeException(context.getString(R.string.s130))
            }
            target.name
        }

    // ── 精选模组（GitHub 动态解析最新版） ─────────────────────────

    data class CuratedMod(
        val id: String,
        val name: String,
        val author: String,
        val description: String,
        val avatarText: String,
        val homepage: String,
        val targetFileName: String,
        val repo: String,
        val githubAssetPattern: String
    )

    /** 精选模组已下线（统一从 Modrinth 获取，避免失效链接） */
    val curatedMods: List<CuratedMod> = emptyList()

    /** 当前核心的 mods 目录路径 */
    fun currentModsPath(dirName: String): String = modsDirOf(dirName).absolutePath

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024 -> String.format("%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    // ── Modrinth 模组获取（开放 API，需 User-Agent） ───────────────

    @Serializable
    data class ModrinthHit(
        val title: String = "",
        val slug: String = "",
        val description: String = "",
        val author: String = "",
        val downloads: Long = 0,
        val icon_url: String = "",
        val categories: List<String> = emptyList(),
        val server_side: String = "",
        val client_side: String = ""
    )

    @Serializable
    data class ModrinthProjectInfo(
        val id: String = "",
        val title: String = "",
        val slug: String = "",
        val icon_url: String = "",
        val project_type: String = "",
        val server_side: String = "",
        val client_side: String = ""
    )

    @Serializable
    private data class ModrinthSearchResponse(val hits: List<ModrinthHit> = emptyList())

    @Serializable
    internal data class ModrinthDependency(
        val project_id: String? = null,
        val dependency_type: String = ""
    )

    @Serializable
    internal data class ModrinthVersion(
        val id: String = "",
        val project_id: String = "",
        val version_number: String = "",
        val version_type: String = "",
        val changelog: String = "",
        val files: List<ModrinthFile> = emptyList(),
        val dependencies: List<ModrinthDependency> = emptyList()
    )

    @Serializable
    internal data class ModrinthFile(
        val url: String = "",
        val filename: String = "",
        val primary: Boolean = false,
        val size: Long = 0L,
        val hashes: Map<String, String> = emptyMap()
    )

    @Serializable
    private data class ModrinthHashesRequest(
        val hashes: List<String>,
        val algorithm: String = "sha1"
    )

    @Serializable
    private data class ModrinthUpdateRequest(
        val hashes: List<String>,
        val algorithm: String = "sha1",
        val loaders: List<String>,
        val game_versions: List<String>
    )

    data class ModrinthResolvedVersion(
        val projectId: String,
        val versionId: String,
        val versionNumber: String,
        val versionType: String,
        val fileName: String,
        val downloadUrl: String,
        val sha1: String?,
        val changelog: String = "",
        val requiredDependencyProjectIds: List<String> = emptyList()
    )

    enum class OptPackItemStatus { Installed, SkippedExisting, Unsupported, Failed }

    data class OptPackInstallProgress(
        val index: Int,
        val total: Int,
        val currentName: String
    )

    data class OptPackItemResult(
        val spec: OptPackModSpec,
        val status: OptPackItemStatus,
        val fileName: String? = null,
        val versionNumber: String? = null,
        val reason: String? = null
    )

    enum class AddonTargetKind(val dirSegment: String) {
        Mod("mods"),
        Plugin("plugins")
    }

    data class AddonUpdateItem(
        val kind: AddonTargetKind,
        val fileName: String,
        val fileSha1: String,
        val projectId: String,
        val slug: String,
        val title: String,
        val iconUrl: String,
        val currentVersionId: String,
        val currentVersionNumber: String,
        val latestVersionId: String,
        val latestVersionNumber: String,
        val latestVersionType: String,
        val changelog: String,
        val downloadUrl: String,
        val targetFileName: String,
        val hasUpdate: Boolean,
        val latestFileSha1: String? = null
    )

    data class AddonBackupEntry(
        val oldFileName: String,
        val newFileName: String,
        val backupFilePath: String
    )

    data class AddonBackupBatch(
        val dirName: String,
        val kind: AddonTargetKind,
        val batchTag: String,
        val entries: List<AddonBackupEntry>
    )

    data class AddonUpdateOutcome(
        val oldFileName: String,
        val newFileName: String,
        val backupFilePath: String,
        val ok: Boolean,
        val error: String? = null
    )

    private val modrinthJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** 搜索 Modrinth 模组/插件（多加载器 OR 过滤 + 版本筛选 + 排序，最多 20 条）
     * @param loaders 加载器列表（fabric/forge/quilt/neoforge/bukkit/paper 等），空表示不限
     * @param mcVersion MC 游戏版本筛选（不匹配即返回空），空表示不限
     * @param projectType 项目类型：mod / plugin
     * @param sort 排序：relevance/downloads/newest
     */
    fun searchModrinth(
        query: String,
        loaders: List<String>,
        sort: String,
        projectType: String = "mod",
        mcVersion: String = "",
        offset: Int = 0
    ): List<ModrinthHit> {
        if (query.isBlank()) return emptyList()
        return try {
            val facets = buildString {
                append("[")
                if (loaders.isNotEmpty()) {
                    append("[")
                    loaders.forEachIndexed { i, l ->
                        if (i > 0) append(",")
                        append("\"categories:$l\"")
                    }
                    append("],")
                }
                if (mcVersion.isNotBlank()) {
                    append("[\"versions:$mcVersion\"],")
                }
                append("[\"project_type:$projectType\"]")
                append("]")
            }
            val urlStr = "https://api.modrinth.com/v2/search?query=${java.net.URLEncoder.encode(query, "UTF-8")}" +
                "&facets=${java.net.URLEncoder.encode(facets, "UTF-8")}" +
                "&index=${java.net.URLEncoder.encode(sort, "UTF-8")}&limit=20&offset=$offset"
            val body = fetchModrinthText(urlStr)
            modrinthJson.decodeFromString<ModrinthSearchResponse>(body).hits
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 拉取 Modrinth 支持的 MC 游戏版本列表（过滤 rc/pre/snapshot，取最新 N 个） */
    private val gameVersionCache = ConcurrentHashMap<String, Pair<Long, List<String>>>()

    fun fetchModrinthGameVersions(limit: Int = 40): List<String> {
        val now = System.currentTimeMillis()
        val cached = gameVersionCache["all"]
        if (cached != null && now - cached.first < 10 * 60 * 1000L) {
            return cached.second
        }
        val versions = try {
            val body = fetchModrinthText("https://api.modrinth.com/v2/tag/game_version")
            val raw = modrinthJson.decodeFromString<List<ModrinthGameVersion>>(body).map { it.version }
            raw.filter { v ->
                v.matches(Regex("\\d+\\.\\d+(\\.\\d+)?")) &&
                    !v.contains("rc", ignoreCase = true) &&
                    !v.contains("pre", ignoreCase = true) &&
                    !v.contains("snapshot", ignoreCase = true)
            }
                .distinct()
                .sortedWith(compareByDescending { versionKey(it) })
                .take(limit)
        } catch (e: Exception) {
            DEFAULT_GAME_VERSIONS
        }
        if (versions.isNotEmpty()) gameVersionCache["all"] = now to versions
        return versions
    }

    /** MC 版本 → 可比较排序键（1.20.4 → 1040200） */
    private fun versionKey(v: String): Long {
        val parts = v.split(".").map { it.toIntOrNull() ?: 0 }
        return when (parts.size) {
            1 -> parts[0] * 1_000_000L
            2 -> parts[0] * 1_000_000L + parts[1] * 1_000L
            else -> parts[0] * 1_000_000L + parts[1] * 1_000L + parts[2]
        }
    }

    @Serializable
    private data class ModrinthGameVersion(val version: String = "")

    private val DEFAULT_GAME_VERSIONS = listOf(
        "1.21.9", "1.21.8", "1.21.7", "1.21.6", "1.21.5", "1.21.4", "1.21.3", "1.21.2", "1.21.1", "1.21",
        "1.20.6", "1.20.5", "1.20.4", "1.20.3", "1.20.2", "1.20.1", "1.20",
        "1.19.4", "1.19.3", "1.19.2", "1.19.1", "1.19",
        "1.18.2", "1.18.1", "1.18",
        "1.17.1", "1.17",
        "1.16.5", "1.16.4", "1.16.3", "1.16.2", "1.16.1", "1.16"
    )

    /** 服务端核心对应的 Modrinth 加载器白名单（与服务端核心选择界面 9 类核心一一对应）：
     *  模组加载器池（5）：Fabric/Forge/NeoForge/Quilt/Vanilla
     *  插件加载器池（4）：Paper/Purpur/Velocity/BungeeCord
     *  两类筛选池完全隔离，其余 Modrinth 加载器不进入筛选列表。 */
    val MOD_LOADERS = listOf("fabric", "forge", "neoforge", "quilt", "vanilla")
    val PLUGIN_LOADERS = listOf("paper", "purpur", "velocity", "bungeecord")

    /** 拉取 Modrinth 全部可用加载器列表 */
    fun fetchModrinthLoaders(): List<String> {
        return try {
            val body = fetchModrinthText("https://api.modrinth.com/v2/tag/loader")
            modrinthJson.decodeFromString<List<ModrinthLoader>>(body).map { it.name }
        } catch (e: Exception) {
            listOf("fabric", "forge", "quilt", "neoforge")
        }
    }

    /** 模组筛选池：仅保留模组专用加载器（顺序与核心选择界面一致） */
    fun filterModLoaders(all: List<String>): List<String> =
        MOD_LOADERS.filter { it in all }

    /** 插件筛选池：仅保留插件专用加载器（顺序与核心选择界面一致） */
    fun filterPluginLoaders(all: List<String>): List<String> =
        PLUGIN_LOADERS.filter { it in all }

    @Serializable
    private data class ModrinthLoader(val name: String = "")

    /** 查询 Modrinth 项目元信息（用于识别 client_side / server_side 兼容性） */
    fun fetchModrinthProjectInfo(slug: String): ModrinthProjectInfo? {
        return try {
            val encoded = java.net.URLEncoder.encode(slug.trim(), "UTF-8")
            val body = fetchModrinthText("https://api.modrinth.com/v2/project/$encoded")
            modrinthJson.decodeFromString<ModrinthProjectInfo>(body)
        } catch (e: Exception) {
            null
        }
    }

    /** 解析 Modrinth 模组/插件在指定 MC 版本+加载器下的最新 release 下载直链（严格保留加载器兼容约束） */
    fun resolveModrinthDownload(slug: String, mcVersion: String, loader: String): String? {
        return resolveModrinthVersion(slug, mcVersion, loader, strictMcVersion = false)?.downloadUrl
    }

    /**
     * 解析 Modrinth 模组/插件的结构化版本信息。
     *
     * @param strictMcVersion true 时严格限定 `mcVersion`（绝不回退到无版本查询，适用于优化包等强版本耦合模组）
     */
    fun resolveModrinthVersion(
        slugOrId: String,
        mcVersion: String,
        loader: String,
        strictMcVersion: Boolean = true
    ): ModrinthResolvedVersion? {
        return try {
            val encodedSlug = java.net.URLEncoder.encode(slugOrId.trim(), "UTF-8")
            val compatibleLoaders = compatibleModrinthLoaders(loader)
            val queries = if (strictMcVersion && mcVersion.isNotBlank()) {
                buildModrinthVersionQueries(mcVersion, compatibleLoaders).take(1)
            } else {
                buildModrinthVersionQueries(mcVersion, compatibleLoaders)
            }
            for (query in queries) {
                val body = fetchModrinthText("https://api.modrinth.com/v2/project/$encodedSlug/version$query")
                val resolved = parseModrinthVersionList(body)
                if (resolved != null) return resolved
            }
            null
        } catch (e: Exception) {
            Log.w(TAG, "resolveModrinthVersion failed for '$slugOrId': ${e.message}")
            null
        }
    }

    internal fun parseModrinthVersionList(body: String): ModrinthResolvedVersion? {
        val versions = runCatching {
            modrinthJson.decodeFromString<List<ModrinthVersion>>(body)
        }.getOrNull() ?: return null
        val v = versions.firstOrNull { it.version_type == "release" }
            ?: versions.firstOrNull()
            ?: return null
        val file = pickBestModrinthFile(v.files) ?: return null
        val fileName = file.filename.trim().ifEmpty {
            file.url.substringAfterLast('/').substringBefore('?').ifBlank { "${v.project_id}.jar" }
        }
        val reqDeps = v.dependencies
            .filter { it.dependency_type.equals("required", ignoreCase = true) && !it.project_id.isNullOrBlank() }
            .mapNotNull { it.project_id?.trim() }
            .distinct()
        return ModrinthResolvedVersion(
            projectId = v.project_id,
            versionId = v.id,
            versionNumber = v.version_number,
            versionType = v.version_type.ifBlank { "release" },
            fileName = fileName,
            downloadUrl = file.url,
            sha1 = file.hashes["sha1"],
            changelog = v.changelog.trim(),
            requiredDependencyProjectIds = reqDeps
        )
    }

    internal fun pickBestModrinthFile(files: List<ModrinthFile>): ModrinthFile? {
        if (files.isEmpty()) return null
        return files.firstOrNull { it.primary && (hasAddonExtension(it.filename) || hasAddonExtension(it.url)) }
            ?: files.firstOrNull { hasAddonExtension(it.filename) || hasAddonExtension(it.url) }
            ?: files.firstOrNull { it.primary }
            ?: files.firstOrNull()
    }

    // ── 手机优化包一键安装（仅 Fabric 核心） ────────────────────────

    /**
     * 通过 SHA-1 识别目录内已安装文件对应的 Modrinth projectId 与 slug 集合（用于精准去重）。
     */
    internal fun identifyInstalledModrinthProjects(files: List<File>): Pair<Set<String>, Set<String>> {
        if (files.isEmpty()) return emptySet<String>() to emptySet()
        val hashes = files.mapNotNull { runCatching { sha1OfFileCached(it) }.getOrNull() }.distinct()
        if (hashes.isEmpty()) return emptySet<String>() to emptySet()
        val projectIds = mutableSetOf<String>()
        val slugs = mutableSetOf<String>()
        runCatching {
            hashes.chunked(MODRINTH_HASH_BATCH_SIZE).forEach { chunk ->
                val req = modrinthJson.encodeToString(ModrinthHashesRequest(chunk, "sha1"))
                val body = postModrinthJson("https://api.modrinth.com/v2/version_files", req)
                val map = modrinthJson.decodeFromString<Map<String, ModrinthVersion>>(body)
                map.values.forEach { v -> if (v.project_id.isNotBlank()) projectIds += v.project_id }
            }
            if (projectIds.isNotEmpty()) {
                val idsJson = modrinthJson.encodeToString(projectIds.toList())
                val projBody = fetchModrinthText(
                    "https://api.modrinth.com/v2/projects?ids=${java.net.URLEncoder.encode(idsJson, "UTF-8")}"
                )
                val projects = modrinthJson.decodeFromString<List<ModrinthProjectInfo>>(projBody)
                projects.forEach { p -> if (p.slug.isNotBlank()) slugs += p.slug.lowercase(Locale.ROOT) }
            }
        }
        return projectIds to slugs
    }

    /**
     * 批量安装 Fabric 手机优化包，严格按当前 MC 版本匹配并复用 [installModFromUrl]。
     *
     * 采用「SHA-1 反查 Modrinth projectId/slug + 规范化文件名」双保险去重，避免重复安装冲突。
     */
    suspend fun installMobileOptPack(
        dirName: String,
        mcVersion: String,
        loader: String = "fabric",
        selectedSlugs: List<String> = MOBILE_OPT_PACK_MODS.map { it.slug },
        onItemProgress: (index: Int, total: Int, spec: OptPackModSpec, downloaded: Long, totalBytes: Long, speed: Long) -> Unit = { _, _, _, _, _, _ -> }
    ): List<OptPackItemResult> = withContext(Dispatchers.IO) {
        val specs = MOBILE_OPT_PACK_MODS.filter { it.slug in selectedSlugs }
        if (specs.isEmpty()) return@withContext emptyList()
        val dir = modsDirOf(dirName).apply { mkdirs() }
        val existingFiles = dir.listFiles { f -> f.isFile && isModCandidate(f) }?.toList() ?: emptyList()
        val existingNames = existingFiles.map { it.name }.toMutableList()
        val (knownProjectIdsRaw, knownSlugsRaw) = identifyInstalledModrinthProjects(existingFiles)
        val installedProjectIds = knownProjectIdsRaw.toMutableSet()
        val installedSlugs = knownSlugsRaw.toMutableSet()

        val results = mutableListOf<OptPackItemResult>()
        val depVisited = mutableSetOf<String>()

        suspend fun installDependencyIfMissing(depProjectId: String) {
            if (depProjectId.isBlank() || depProjectId in installedProjectIds || !depVisited.add(depProjectId)) return
            val projInfo = fetchModrinthProjectInfo(depProjectId)
            val depSlug = projInfo?.slug?.lowercase(Locale.ROOT).orEmpty()
            if (depSlug.isNotEmpty() && (depSlug in installedSlugs || existingNames.any { fileNameMatchesSlug(it, depSlug) })) {
                installedProjectIds += depProjectId
                return
            }
            val resolved = resolveModrinthVersion(depProjectId, mcVersion, loader, strictMcVersion = true) ?: return
            runCatching {
                val saved = installModFromUrl(
                    url = resolved.downloadUrl,
                    targetFileName = resolved.fileName,
                    dirName = dirName,
                    expectedSha1 = resolved.sha1
                )
                existingNames += saved.name
                installedProjectIds += depProjectId
                if (depSlug.isNotEmpty()) installedSlugs += depSlug
            }.onFailure { e ->
                Log.w(TAG, "opt-pack required dep '$depProjectId' failed: ${e.message}")
            }
        }

        specs.forEachIndexed { idx, spec ->
            val slugLower = spec.slug.lowercase(Locale.ROOT)
            val alreadyBySlugOrName = slugLower in installedSlugs || existingNames.any { fileNameMatchesSlug(it, spec.slug) }
            if (alreadyBySlugOrName) {
                results += OptPackItemResult(spec, OptPackItemStatus.SkippedExisting, reason = "已安装")
                return@forEachIndexed
            }
            try {
                val resolved = resolveModrinthVersion(spec.slug, mcVersion, loader, strictMcVersion = true)
                if (resolved == null) {
                    results += OptPackItemResult(
                        spec = spec,
                        status = OptPackItemStatus.Unsupported,
                        reason = "Modrinth 暂无 $loader $mcVersion 对应版本"
                    )
                    return@forEachIndexed
                }
                if (resolved.projectId.isNotBlank() && resolved.projectId in installedProjectIds) {
                    results += OptPackItemResult(spec, OptPackItemStatus.SkippedExisting, reason = "已安装")
                    return@forEachIndexed
                }
                onItemProgress(idx + 1, specs.size, spec, 0L, 0L, 0L)
                val saved = installModFromUrl(
                    url = resolved.downloadUrl,
                    targetFileName = resolved.fileName,
                    dirName = dirName,
                    expectedSha1 = resolved.sha1
                ) { d, t, s ->
                    onItemProgress(idx + 1, specs.size, spec, d, t, s)
                }
                existingNames += saved.name
                if (resolved.projectId.isNotBlank()) installedProjectIds += resolved.projectId
                installedSlugs += slugLower
                // 补装必需依赖（如某优化模组需要 fabric-api 且用户未勾）
                resolved.requiredDependencyProjectIds.forEach { depId ->
                    installDependencyIfMissing(depId)
                }
                results += OptPackItemResult(
                    spec = spec,
                    status = OptPackItemStatus.Installed,
                    fileName = saved.name,
                    versionNumber = resolved.versionNumber
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "installMobileOptPack item '${spec.slug}' failed: ${e.message}")
                results += OptPackItemResult(
                    spec = spec,
                    status = OptPackItemStatus.Failed,
                    reason = e.message ?: "下载失败"
                )
            }
        }
        invalidateUpdateCache()
        results
    }

    // ── 通用 Modrinth SHA-1 模组/插件更新检查与备份更新 ─────────────

    private fun sha1OfFileCached(file: File): String {
        val mtime = file.lastModified()
        val len = file.length()
        val cached = sha1Cache[file.absolutePath]
        if (cached != null && cached.first == mtime && cached.second == len) {
            return cached.third
        }
        val sha1 = computeSha1Hex(file)
        sha1Cache[file.absolutePath] = Triple(mtime, len, sha1)
        return sha1
    }

    private fun addonDirOf(dirName: String, kind: AddonTargetKind): File = when (kind) {
        AddonTargetKind.Mod -> modsDirOf(dirName)
        AddonTargetKind.Plugin -> pluginsDirOf(dirName)
    }

    internal fun listEnabledAddonFiles(dir: File, kind: AddonTargetKind): List<File> {
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles { f ->
            if (!f.isFile || !hasAddonExtension(f.name)) return@listFiles false
            when (kind) {
                AddonTargetKind.Mod -> parseModFileName(f.name).second
                AddonTargetKind.Plugin -> !f.name.startsWith(DISABLED_PREFIX)
            }
        }?.sortedBy { it.name.lowercase(Locale.ROOT) } ?: emptyList()
    }

    internal fun buildAddonUpdateItems(
        kind: AddonTargetKind,
        fileHashes: List<Pair<String, String>>,
        currentByHash: Map<String, ModrinthVersion>,
        projectsById: Map<String, ModrinthProjectInfo>,
        latestByHash: Map<String, ModrinthVersion>
    ): List<AddonUpdateItem> {
        return fileHashes.mapNotNull { (fileName, hash) ->
            val current = currentByHash[hash] ?: return@mapNotNull null
            val project = projectsById[current.project_id]
            val latest = latestByHash[hash]
            val latestFile = latest?.let { pickBestModrinthFile(it.files) }
            val validTargetName = latestFile?.filename?.trim()?.takeIf { hasAddonExtension(it) }
                ?: latestFile?.url?.substringAfterLast('/')?.substringBefore('?')?.takeIf { hasAddonExtension(it) }
            val hasUpdate = latest != null &&
                latest.id.isNotBlank() &&
                latest.id != current.id &&
                latestFile != null &&
                latestFile.url.startsWith("http", ignoreCase = true) &&
                validTargetName != null
            AddonUpdateItem(
                kind = kind,
                fileName = fileName,
                fileSha1 = hash,
                projectId = current.project_id,
                slug = project?.slug.orEmpty(),
                title = project?.title?.ifBlank { null } ?: parseModFileName(fileName).first,
                iconUrl = project?.icon_url.orEmpty(),
                currentVersionId = current.id,
                currentVersionNumber = current.version_number.ifBlank { "?" },
                latestVersionId = if (hasUpdate) latest!!.id else current.id,
                latestVersionNumber = if (hasUpdate) latest!!.version_number.ifBlank { "?" } else current.version_number.ifBlank { "?" },
                latestVersionType = if (hasUpdate) latest!!.version_type.ifBlank { "release" } else current.version_type.ifBlank { "release" },
                changelog = if (hasUpdate) latest!!.changelog.trim() else "",
                downloadUrl = if (hasUpdate) latestFile!!.url else "",
                targetFileName = if (hasUpdate) validTargetName!! else fileName,
                hasUpdate = hasUpdate,
                latestFileSha1 = if (hasUpdate) latestFile?.hashes?.get("sha1")?.trim()?.takeIf { it.isNotEmpty() } else null
            )
        }.sortedWith(compareByDescending<AddonUpdateItem> { it.hasUpdate }.thenBy { it.title.lowercase(Locale.ROOT) })
    }

    /**
     * 扩展版通用更新检查：通过已安装 `.jar` / `.pmod` 文件的 SHA-1 向 Modrinth 批量反查当前版本与可更新版本。
     * 5 分钟内同文件集复用缓存；传入 `forceRefresh = true` 时强制联网刷新。
     */
    suspend fun checkInstalledUpdates(
        dirName: String,
        kind: AddonTargetKind,
        mcVersion: String,
        loader: String,
        forceRefresh: Boolean = false
    ): List<AddonUpdateItem> = withContext(Dispatchers.IO) {
        val dir = addonDirOf(dirName, kind)
        val files = listEnabledAddonFiles(dir, kind)
        if (files.isEmpty()) return@withContext emptyList()

        val fileHashes = files.map { f -> f.name to sha1OfFileCached(f) }
        val cleanMc = mcVersion.trim()
        val loaders = compatibleModrinthLoaders(loader)
        val cacheKey = "${dir.absolutePath}|${kind.name}|$cleanMc|${loaders.joinToString(",")}|" +
            fileHashes.joinToString(";") { "${it.first}:${it.second}" }
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            val cached = addonUpdateCache[cacheKey]
            if (cached != null && now - cached.first <= UPDATE_CHECK_COOLDOWN_MS) {
                return@withContext cached.second
            }
        }

        val allHashes = fileHashes.map { it.second }.distinct()
        val currentByHash = mutableMapOf<String, ModrinthVersion>()
        allHashes.chunked(MODRINTH_HASH_BATCH_SIZE).forEach { chunk ->
            val req = modrinthJson.encodeToString(ModrinthHashesRequest(chunk, "sha1"))
            val body = postModrinthJson("https://api.modrinth.com/v2/version_files", req)
            currentByHash += modrinthJson.decodeFromString<Map<String, ModrinthVersion>>(body)
        }
        if (currentByHash.isEmpty()) {
            addonUpdateCache[cacheKey] = now to emptyList()
            return@withContext emptyList()
        }

        val projectIds = currentByHash.values.map { it.project_id }.filter { it.isNotBlank() }.distinct()
        val projectsById = mutableMapOf<String, ModrinthProjectInfo>()
        projectIds.chunked(MODRINTH_HASH_BATCH_SIZE).forEach { chunk ->
            val idsParam = java.net.URLEncoder.encode(modrinthJson.encodeToString(chunk), "UTF-8")
            val projBody = fetchModrinthText("https://api.modrinth.com/v2/projects?ids=$idsParam")
            modrinthJson.decodeFromString<List<ModrinthProjectInfo>>(projBody)
                .forEach { p -> if (p.id.isNotBlank()) projectsById[p.id] = p }
        }

        val latestByHash = mutableMapOf<String, ModrinthVersion>()
        val knownHashes = currentByHash.keys.toList()
        if (knownHashes.isNotEmpty() && cleanMc.isNotEmpty()) {
            knownHashes.chunked(MODRINTH_HASH_BATCH_SIZE).forEach { chunk ->
                val req = modrinthJson.encodeToString(
                    ModrinthUpdateRequest(
                        hashes = chunk,
                        algorithm = "sha1",
                        loaders = loaders,
                        game_versions = listOf(cleanMc)
                    )
                )
                val body = postModrinthJson("https://api.modrinth.com/v2/version_files/update", req)
                latestByHash += modrinthJson.decodeFromString<Map<String, ModrinthVersion>>(body)
            }
        }

        val items = buildAddonUpdateItems(kind, fileHashes, currentByHash, projectsById, latestByHash)
        addonUpdateCache[cacheKey] = now to items
        items
    }

    /** 将待更新旧文件备份至 `{serverDir}/.addon-backups/{mods|plugins}/{batchTag}/`，校验完整后返回备份文件。 */
    internal fun backupAddonFile(
        serverDir: File,
        kind: AddonTargetKind,
        sourceFile: File,
        batchTag: String
    ): File {
        require(sourceFile.isFile) { "旧文件不存在: ${sourceFile.name}" }
        val safeBatch = sanitizeFileName(batchTag, "batch")
        val backupDir = File(File(File(serverDir, ADDON_BACKUPS_DIR), kind.dirSegment), safeBatch).apply { mkdirs() }
        val safeName = sanitizeFileName(sourceFile.name, "addon.jar")
        val dest = File(backupDir, safeName)
        sourceFile.copyTo(dest, overwrite = true)
        if (!dest.isFile || dest.length() != sourceFile.length()) {
            dest.delete()
            throw RuntimeException("备份旧文件失败: ${sourceFile.name}")
        }
        return dest
    }

    /** 保留最近 [keepBatches] 批更新备份，清理更早批次。 */
    internal fun pruneAddonBackups(
        serverDir: File,
        kind: AddonTargetKind,
        keepBatches: Int = MAX_ADDON_BACKUP_BATCHES
    ) {
        val kindRoot = File(File(serverDir, ADDON_BACKUPS_DIR), kind.dirSegment)
        if (!kindRoot.isDirectory) return
        val batches = kindRoot.listFiles { f -> f.isDirectory }
            ?.sortedByDescending { it.name }
            ?: return
        batches.drop(keepBatches.coerceAtLeast(1)).forEach { dir ->
            runCatching { dir.deleteRecursively() }
        }
    }

    /**
     * 更新单个已安装模组/插件：
     * 1. 先备份旧文件到独立目录 `.addon-backups/`；
     * 2. 复用 `installModFromUrl` / `installFromUrl` 下载并校验新版本（支持保留 `.pmod` 后缀）；
     * 3. 若新旧文件名不同，待新文件安全落盘后再删除旧文件；
     * 4. 任一步骤失败自动从备份还原旧文件。
     */
    suspend fun updateInstalledAddon(
        dirName: String,
        item: AddonUpdateItem,
        batchTag: String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()),
        onProgress: (Long, Long, Long) -> Unit = { _, _, _ -> }
    ): AddonUpdateOutcome = withContext(Dispatchers.IO) {
        val serverDir = termux.serverDirFor(dirName)
        val dir = addonDirOf(dirName, item.kind).apply { mkdirs() }
        val safeOldName = sanitizeFileName(item.fileName, "")
        val oldFile = File(dir, safeOldName)
        if (safeOldName.isEmpty() || safeOldName != item.fileName || !oldFile.isFile) {
            return@withContext AddonUpdateOutcome(item.fileName, item.targetFileName, "", false, "未找到已安装文件")
        }
        val backupFile = try {
            backupAddonFile(serverDir, item.kind, oldFile, batchTag)
        } catch (e: Exception) {
            return@withContext AddonUpdateOutcome(item.fileName, item.targetFileName, "", false, e.message ?: "备份旧文件失败")
        }

        val targetName = sanitizeFileName(item.targetFileName, item.fileName)
        try {
            val installedFile = if (targetName.endsWith(PMOD_EXT, ignoreCase = true)) {
                installAddonRawUrl(item.downloadUrl, targetName, dir, item.kind, item.latestFileSha1, onProgress)
            } else {
                when (item.kind) {
                    AddonTargetKind.Mod -> installModFromUrl(item.downloadUrl, targetName, dirName, item.latestFileSha1, onProgress)
                    AddonTargetKind.Plugin -> installFromUrl(item.downloadUrl, targetName, dirName, item.latestFileSha1, onProgress)
                }
            }
            if (!installedFile.name.equals(oldFile.name, ignoreCase = true) && oldFile.exists()) {
                metaCache.remove(oldFile.absolutePath)
                sha1Cache.remove(oldFile.absolutePath)
                oldFile.delete()
            }
            sha1Cache.remove(installedFile.absolutePath)
            pruneAddonBackups(serverDir, item.kind)
            invalidateUpdateCache()
            AddonUpdateOutcome(
                oldFileName = oldFile.name,
                newFileName = installedFile.name,
                backupFilePath = backupFile.absolutePath,
                ok = true
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "updateInstalledAddon failed for ${item.fileName}: ${e.message}")
            runCatching {
                if (!oldFile.exists() && backupFile.isFile) {
                    backupFile.copyTo(oldFile, overwrite = true)
                }
            }
            AddonUpdateOutcome(
                oldFileName = oldFile.name,
                newFileName = targetName,
                backupFilePath = backupFile.absolutePath,
                ok = false,
                error = e.message ?: "更新失败"
            )
        }
    }

    /** 保留 .pmod 后缀的原子安装（与 installModFromUrl 共用同一 downloadTo、SHA-1 与 ZIP 校验逻辑）。 */
    private suspend fun installAddonRawUrl(
        url: String,
        targetFileName: String,
        dir: File,
        kind: AddonTargetKind,
        expectedSha1: String? = null,
        onProgress: (Long, Long, Long) -> Unit
    ): File {
        val target = File(dir, sanitizeFileName(targetFileName, "addon$PMOD_EXT"))
        val tmp = File(dir, "${target.name}.tmp")
        val backup = if (target.exists()) File(dir, "${target.name}.bak") else null
        if (tmp.exists()) tmp.delete()
        try {
            downloadTo(url, tmp, onProgress)
            if (!tmp.exists() || tmp.length() < 1024) {
                throw RuntimeException(context.getString(R.string.s128, tmp.length()))
            }
            verifyExpectedSha1(tmp, expectedSha1, target.name)
            if (kind == AddonTargetKind.Plugin) {
                validatePluginArchive(tmp, target.name)
            } else {
                val valid = runCatching { JarFile(tmp).use { it.entries().hasMoreElements() } }.getOrDefault(false)
                if (!valid) throw RuntimeException("Downloaded archive '${target.name}' is corrupted.")
            }
            if (backup != null) {
                if (backup.exists()) backup.delete()
                target.renameTo(backup)
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            backup?.takeIf { it.exists() }?.delete()
            return target
        } catch (e: Exception) {
            if (tmp.exists()) tmp.delete()
            if (backup?.exists() == true && !target.exists()) backup.renameTo(target)
            throw e
        }
    }

    /** 一键回滚最近一次更新批次：移除新版文件并从 `.addon-backups/` 原样还原旧文件。 */
    suspend fun rollbackAddonUpdateBatch(batch: AddonBackupBatch): Int = withContext(Dispatchers.IO) {
        val dir = addonDirOf(batch.dirName, batch.kind).apply { mkdirs() }
        var restored = 0
        for (entry in batch.entries) {
            val backupFile = File(entry.backupFilePath)
            if (!backupFile.isFile) continue
            val newFile = File(dir, sanitizeFileName(entry.newFileName, ""))
            val oldFile = File(dir, sanitizeFileName(entry.oldFileName, ""))
            if (oldFile.name.isEmpty()) continue
            runCatching {
                if (newFile.isFile && !newFile.name.equals(oldFile.name, ignoreCase = true)) {
                    metaCache.remove(newFile.absolutePath)
                    sha1Cache.remove(newFile.absolutePath)
                    newFile.delete()
                }
                backupFile.copyTo(oldFile, overwrite = true)
                metaCache.remove(oldFile.absolutePath)
                sha1Cache.remove(oldFile.absolutePath)
                restored++
            }.onFailure { e ->
                Log.w(TAG, "rollback failed for ${entry.oldFileName}: ${e.message}")
            }
        }
        invalidateUpdateCache()
        restored
    }

    // ── Hangar（PaperMC 官方插件平台）搜索与直链解析 ─────────────

    data class HangarHit(
        val name: String,
        val owner: String,
        val slug: String,
        val description: String,
        val downloads: Long
    ) {
        val fullSlug: String get() = "$owner/$slug"
    }

    data class HangarDownload(
        val version: String,
        val fileName: String,
        val downloadUrl: String
    )

    @Serializable
    private data class HangarSearchResponse(val result: List<HangarProjectItem> = emptyList())

    @Serializable
    private data class HangarProjectItem(
        val name: String = "",
        val namespace: HangarNamespace = HangarNamespace(),
        val description: String = "",
        val stats: HangarStats = HangarStats()
    )

    @Serializable
    private data class HangarNamespace(val owner: String = "", val slug: String = "")

    @Serializable
    private data class HangarStats(val downloads: Long = 0)

    @Serializable
    private data class HangarVersionsResponse(val result: List<HangarVersionItem> = emptyList())

    @Serializable
    private data class HangarVersionItem(
        val name: String = "",
        val channel: HangarChannel = HangarChannel(),
        val downloads: Map<String, HangarPlatformDownload> = emptyMap(),
        val platformDependencies: Map<String, List<String>> = emptyMap()
    )

    @Serializable
    private data class HangarChannel(val name: String = "")

    @Serializable
    private data class HangarPlatformDownload(
        val fileInfo: HangarFileInfo? = null,
        val externalUrl: String? = null,
        val downloadUrl: String? = null
    )

    @Serializable
    private data class HangarFileInfo(val name: String = "")

    internal fun parseHangarSearch(body: String): List<HangarHit> {
        val resp = modrinthJson.decodeFromString<HangarSearchResponse>(body)
        return resp.result.mapNotNull { item ->
            val owner = item.namespace.owner.trim()
            val slug = item.namespace.slug.trim()
            if (owner.isEmpty() || slug.isEmpty()) return@mapNotNull null
            HangarHit(
                name = item.name.ifBlank { slug },
                owner = owner,
                slug = slug,
                description = item.description.trim(),
                downloads = item.stats.downloads
            )
        }
    }

    internal fun parseHangarVersions(
        body: String,
        mcVersion: String = "",
        platform: String = "PAPER"
    ): HangarDownload? {
        val resp = modrinthJson.decodeFromString<HangarVersionsResponse>(body)
        val platKey = platform.trim().uppercase(Locale.ROOT).ifEmpty { "PAPER" }
        val cleanMc = mcVersion.trim()

        fun extractDownload(v: HangarVersionItem): HangarDownload? {
            val dl = v.downloads[platKey] ?: v.downloads.entries.firstOrNull { it.key.equals(platKey, ignoreCase = true) }?.value
                ?: return null
            val url = dl.downloadUrl?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: dl.externalUrl?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) && it.endsWith(".jar", ignoreCase = true) }
                ?: return null
            val fileName = dl.fileInfo?.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: url.substringAfterLast('/').substringBefore('?').ifBlank { "${v.name}.jar" }
            return HangarDownload(version = v.name, fileName = fileName, downloadUrl = url)
        }

        fun matchesMc(v: HangarVersionItem): Boolean {
            if (cleanMc.isEmpty()) return true
            val deps = v.platformDependencies[platKey]
                ?: v.platformDependencies.entries.firstOrNull { it.key.equals(platKey, ignoreCase = true) }?.value
                ?: return false
            return deps.any { it.equals(cleanMc, ignoreCase = true) }
        }

        val candidates = resp.result.mapNotNull { v ->
            val dl = extractDownload(v) ?: return@mapNotNull null
            Triple(v, dl, v.channel.name.equals("Release", ignoreCase = true))
        }
        if (candidates.isEmpty()) return null

        // 优先策略：Release+精确版本 → 任意通道+精确版本 → 最新 Release → 最新任意通道
        return candidates.firstOrNull { (v, _, isRel) -> isRel && matchesMc(v) }?.second
            ?: candidates.firstOrNull { (v, _, _) -> matchesMc(v) }?.second
            ?: candidates.firstOrNull { (_, _, isRel) -> isRel }?.second
            ?: candidates.first().second
    }

    /** 搜索 Hangar（PaperMC 官方插件库），最多返回 [limit] 条 */
    fun searchHangar(query: String, platform: String = "PAPER", limit: Int = 8): List<HangarHit> {
        if (query.isBlank()) return emptyList()
        return try {
            val encQuery = java.net.URLEncoder.encode(query.trim(), "UTF-8")
            val plat = platform.trim().uppercase(Locale.ROOT).ifEmpty { "PAPER" }
            val urlStr = "https://hangar.papermc.io/api/v1/projects?query=$encQuery&limit=${limit.coerceIn(1, 20)}&platform=$plat"
            parseHangarSearch(fetchModrinthText(urlStr))
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 解析 Hangar 插件（owner/slug）在指定平台与 MC 版本下的最佳下载直链 */
    fun resolveHangarDownload(
        ownerSlug: String,
        mcVersion: String = "",
        platform: String = "PAPER"
    ): HangarDownload? {
        val (rawOwner, rawSlug) = parseOwnerSlugPair(ownerSlug, "hangar.papermc.io") ?: return null
        val owner = java.net.URLEncoder.encode(rawOwner, "UTF-8")
        val slug = java.net.URLEncoder.encode(rawSlug, "UTF-8")
        val plat = platform.trim().uppercase(Locale.ROOT).ifEmpty { "PAPER" }
        return try {
            val urlStr = "https://hangar.papermc.io/api/v1/projects/$owner/$slug/versions?limit=25&platform=$plat"
            parseHangarVersions(fetchModrinthText(urlStr), mcVersion = mcVersion, platform = plat)
        } catch (e: Exception) {
            null
        }
    }

    /** 读取 URL 文本（支持 Modrinth 国内镜像自动回退；低版本 Android 启用 TLS 1.3 兼容） */
    private fun fetchModrinthText(urlStr: String): String {
        val candidates = com.mineserve.mobile.data.MirrorUrlResolver.modrinthApiUrls(urlStr)
        var lastError: Exception? = null
        for (candidate in candidates) {
            val conn = URL(candidate).openConnection() as HttpURLConnection
            try {
                com.mineserve.mobile.data.Tls13Compat.configure(conn)
                conn.connectTimeout = 10_000
                conn.readTimeout = 15_000
                conn.setRequestProperty("User-Agent", "McServerManager/1.0 (mcserver-manager)")
                val code = conn.responseCode
                if (code !in 200..299) {
                    lastError = RuntimeException("HTTP $code ($candidate)")
                    continue
                }
                return conn.inputStream.bufferedReader().use { it.readText() }
            } catch (e: Exception) {
                lastError = e
            } finally {
                conn.disconnect()
            }
        }
        throw (lastError ?: RuntimeException("请求失败: $urlStr"))
    }

    /** 发送 JSON POST 到 Modrinth API（支持国内镜像回退） */
    private fun postModrinthJson(urlStr: String, jsonBody: String): String {
        val candidates = com.mineserve.mobile.data.MirrorUrlResolver.modrinthApiUrls(urlStr)
        var lastError: Exception? = null
        val payload = jsonBody.toByteArray(Charsets.UTF_8)
        for (candidate in candidates) {
            val conn = URL(candidate).openConnection() as HttpURLConnection
            try {
                com.mineserve.mobile.data.Tls13Compat.configure(conn)
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 10_000
                conn.readTimeout = 20_000
                conn.setRequestProperty("User-Agent", "McServerManager/1.0 (mcserver-manager)")
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setRequestProperty("Accept", "application/json")
                conn.setFixedLengthStreamingMode(payload.size)
                conn.outputStream.use { it.write(payload) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    lastError = RuntimeException("HTTP $code ($candidate)")
                    continue
                }
                return conn.inputStream.bufferedReader().use { it.readText() }
            } catch (e: Exception) {
                lastError = e
            } finally {
                conn.disconnect()
            }
        }
        throw (lastError ?: RuntimeException("POST 请求失败: $urlStr"))
    }
}