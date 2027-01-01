package com.mineserve.mobile.data.skin

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.mineserve.mobile.BuildConfig
import com.mineserve.mobile.data.skin.store.SukiThemeAdapter
import com.mineserve.mobile.data.skin.store.SukiThemeImportMeta
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 轻量主题包（`.mctheme` Schema v2）安装器：解压 → 校验 → 原子落盘，并支持导出与删除。
 *
 * 彻底移除旧版 v1 的 112 键色表校验与 21 槽位贴图校验：
 * - 只接受 `schemaVersion == 2` 的轻量主题包；
 * - 只需合法 `manifest.json` + `theme.json`，背景图与预览图均为可选；
 * - 仍保持完整的路径穿越防护、ZIP 炸弹限额、图片解码与尺寸校验、SHA-256 校验与原子落盘。
 */
class SkinInstaller(private val context: Context) {

    private var lastError: String = "主题包校验失败"

    sealed interface Result {
        data class Ok(val manifest: SkinManifest, val warnings: List<String>) : Result
        data class Failed(val reason: String) : Result
    }

    fun themesDir(): File = File(context.filesDir, "themes").apply { mkdirs() }

    /** 从 SAF uri 安装。必须在 Dispatchers.IO 上调用。 */
    fun install(uri: Uri): Result {
        val tmp = File(context.cacheDir, "import-${System.nanoTime()}.mctheme")
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out -> copyLimited(input, out, SkinPack.MAX_TOTAL_BYTES) }
            } ?: return Result.Failed("无法读取文件")
            installFrom(tmp)
        } catch (t: Throwable) {
            Log.w(TAG, "install(uri) failed", t)
            Result.Failed(friendly(t))
        } finally {
            tmp.delete()
        }
    }

    /** 从输入流安装（用于内置、本地或在线商店下载流；自动识别 `.mctheme` v2 与 SukiSU-Nova `SKTH` 主题包）。 */
    fun installStream(
        input: InputStream,
        allowBuiltin: Boolean = false,
        sukiMeta: SukiThemeImportMeta? = null
    ): Result {
        val tmp = File(context.cacheDir, "import-${System.nanoTime()}.theme")
        return try {
            tmp.outputStream().use { out -> copyLimited(input, out, MAX_IMPORT_DOWNLOAD_BYTES) }
            installFrom(tmp, allowBuiltin = allowBuiltin, sukiMeta = sukiMeta)
        } catch (t: Throwable) {
            Log.w(TAG, "installStream failed", t)
            Result.Failed(friendly(t))
        } finally {
            tmp.delete()
        }
    }

    /** 从本地已下载文件安装（供主题商店下载完成后调用）。 */
    fun installFile(file: File, sukiMeta: SukiThemeImportMeta? = null): Result =
        installFrom(file, allowBuiltin = false, sukiMeta = sukiMeta)

    /** 将一份已构造好的轻量主题配置和可选背景/扩展资源打包为标准 v2 `.mctheme` 输出流。 */
    fun exportPack(
        manifest: SkinManifest,
        config: SkinThemeConfig,
        backgroundFile: File?,
        out: OutputStream,
        extraFiles: Map<String, File> = emptyMap()
    ) {
        val effectiveManifest = if (backgroundFile != null && backgroundFile.isFile) {
            val ext = backgroundFile.extension.lowercase().takeIf { it in setOf("jpg", "jpeg", "png", "webp") } ?: "jpg"
            val bgName = manifest.background?.takeIf { it.isNotBlank() } ?: "background.$ext"
            manifest.copy(
                schemaVersion = SkinPack.SCHEMA_VERSION,
                theme = "theme.json",
                background = bgName,
                preview = manifest.preview?.takeIf { it.isNotBlank() } ?: bgName
            )
        } else {
            manifest.copy(
                schemaVersion = SkinPack.SCHEMA_VERSION,
                theme = "theme.json"
            )
        }

        val written = HashSet<String>()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(SkinPack.encodeManifest(effectiveManifest).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            written.add("manifest.json")

            zip.putNextEntry(ZipEntry("theme.json"))
            zip.write(SkinPack.encodeThemeConfig(config.copy(schemaVersion = SkinPack.SCHEMA_VERSION)).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            written.add("theme.json")

            val bgPath = effectiveManifest.background
            if (bgPath != null && backgroundFile != null && backgroundFile.isFile && written.add(bgPath)) {
                zip.putNextEntry(ZipEntry(bgPath))
                backgroundFile.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }

            extraFiles.forEach { (relPath, file) ->
                if (file.isFile && SkinPack.unsafeName(relPath) == null && written.add(relPath)) {
                    zip.putNextEntry(ZipEntry(relPath))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
    }

    private fun installFrom(
        tmp: File,
        allowBuiltin: Boolean = false,
        sukiMeta: SukiThemeImportMeta? = null
    ): Result {
        if (tmp.length() <= 0) return Result.Failed("主题包为空")

        // 自动识别 SukiSU-Nova 加密主题包（SKTH 头），解密并转为标准 v2 .mctheme 后走统一校验与落盘。
        if (SukiThemeAdapter.isSukiPackage(tmp)) {
            val converted = File(context.cacheDir, "suki-converted-${System.nanoTime()}.mctheme")
            return try {
                SukiThemeAdapter.convertToMcThemeV2(tmp, converted, meta = sukiMeta)
                installFrom(converted, allowBuiltin = allowBuiltin, sukiMeta = null)
            } catch (t: Throwable) {
                Log.w(TAG, "SukiSU theme conversion failed", t)
                Result.Failed(friendly(t))
            } finally {
                converted.delete()
            }
        }

        val entries = scan(tmp) ?: return Result.Failed(
            lastError.takeIf { it.isNotBlank() && it != "主题包校验失败" }
                ?: "不是合法的主题包（ZIP 解析失败）"
        )
        if (entries.size > SkinPack.MAX_ENTRIES) {
            return Result.Failed("主题包文件数过多（${entries.size} > ${SkinPack.MAX_ENTRIES}）")
        }

        val stagingName = ".staging-${System.nanoTime()}"
        activeTempDirNames.add(stagingName)
        val staging = File(themesDir(), stagingName).apply { mkdirs() }
        return try {
            unzip(tmp, staging, entries)
            val checked = validate(staging) ?: return Result.Failed(lastError)

            if (!allowBuiltin && checked.manifest.id in SkinRuntime.BUILTIN_IDS) {
                return Result.Failed("「${checked.manifest.id}」是内置主题，不能通过导入覆盖")
            }

            val target = File(themesDir(), checked.manifest.id)
            replaceDir(staging, target)
            runCatching { tmp.copyTo(File(themesDir(), "${checked.manifest.id}.source"), overwrite = true) }
            Result.Ok(checked.manifest, checked.warnings)
        } catch (t: Throwable) {
            Log.w(TAG, "installFrom failed", t)
            Result.Failed(friendly(t))
        } finally {
            runCatching { staging.deleteRecursively() }
            activeTempDirNames.remove(stagingName)
        }
    }

    /** 导出已安装主题包：优先原样复制安装时留下的 source 包。 */
    fun export(id: String, out: OutputStream) {
        val source = File(themesDir(), "$id.source")
        if (source.isFile) {
            source.inputStream().use { it.copyTo(out) }
            return
        }
        val dir = File(themesDir(), id)
        if (!dir.isDirectory) throw IllegalStateException("主题不存在：$id")
        ZipOutputStream(out).use { zip ->
            dir.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach { file ->
                val rel = file.relativeTo(dir).invariantSeparatorsPath
                if (rel == "checksums.json") return@forEach
                zip.putNextEntry(ZipEntry(rel))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /** 删除已安装主题目录（含其 source 包）。 */
    fun delete(id: String) {
        if (!SkinPack.validId(id)) return
        File(themesDir(), id).deleteRecursively()
        File(themesDir(), "$id.source").delete()
    }

    private fun copyLimited(input: InputStream, out: OutputStream, limit: Long) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n <= 0) break
            total += n
            if (total > limit) throw IllegalStateException("主题包超过 ${limit / 1024 / 1024}MiB")
            out.write(buffer, 0, n)
        }
        out.flush()
    }

    private fun scan(zip: File): List<ZipEntry>? {
        val entries = ArrayList<ZipEntry>()
        var total = 0L
        try {
            ZipFile(zip).use { zf ->
                val e = zf.entries()
                while (e.hasMoreElements()) {
                    val entry = e.nextElement()
                    SkinPack.unsafeName(entry.name)?.let {
                        lastError = "非法条目 ${entry.name}：$it"
                        return null
                    }
                    SkinPack.unsupportedExt(entry.name)?.let {
                        lastError = "非法条目 ${entry.name}：$it"
                        return null
                    }
                    val size = if (entry.size < 0) SkinPack.MAX_FILE_BYTES else entry.size
                    if (size > SkinPack.MAX_FILE_BYTES) {
                        lastError = "${entry.name} 体积超过 ${SkinPack.MAX_FILE_BYTES / 1024 / 1024}MiB"
                        return null
                    }
                    if (entry.size >= 0) {
                        total += size
                        if (total > SkinPack.MAX_TOTAL_BYTES) {
                            lastError = "主题包解压后超过 ${SkinPack.MAX_TOTAL_BYTES / 1024 / 1024}MiB"
                            return null
                        }
                    }
                    entries.add(entry)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "scan failed", t)
            return null
        }
        if (entries.isEmpty()) return null
        return entries
    }

    private fun unzip(zip: File, dest: File, allowed: List<ZipEntry>) {
        val allowedNames = allowed.map { it.name }.toHashSet()
        var total = 0L
        ZipInputStream(zip.inputStream().buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.name !in allowedNames) {
                    zis.closeEntry()
                    continue
                }
                val target = File(dest, entry.name)
                if (entry.isDirectory) {
                    target.mkdirs()
                    zis.closeEntry()
                    continue
                }
                target.parentFile?.mkdirs()
                target.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var fileBytes = 0L
                    while (true) {
                        val n = zis.read(buffer)
                        if (n <= 0) break
                        fileBytes += n
                        total += n
                        if (fileBytes > SkinPack.MAX_FILE_BYTES) {
                            throw IllegalStateException("${entry.name} 解压后超过 ${SkinPack.MAX_FILE_BYTES / 1024 / 1024}MiB")
                        }
                        if (total > SkinPack.MAX_TOTAL_BYTES) {
                            throw IllegalStateException("主题包解压后超过 ${SkinPack.MAX_TOTAL_BYTES / 1024 / 1024}MiB")
                        }
                        out.write(buffer, 0, n)
                    }
                }
                zis.closeEntry()
            }
        }
    }

    private data class Checked(val manifest: SkinManifest, val warnings: List<String>)

    private fun validate(dir: File): Checked? {
        fun fail(reason: String): Checked? {
            lastError = reason
            return null
        }

        val manifestFile = File(dir, "manifest.json")
        if (!manifestFile.isFile) return fail("缺少 manifest.json")

        val manifest = runCatching { SkinPack.parseManifest(manifestFile.readText()) }
            .getOrElse { return fail("manifest.json 解析失败：${it.message}") }

        if (manifest.schemaVersion != SkinPack.SCHEMA_VERSION) {
            return fail("主题包格式版本 ${manifest.schemaVersion} 不受支持（当前仅支持 v${SkinPack.SCHEMA_VERSION} 轻量主题包）")
        }
        if (!SkinPack.validId(manifest.id)) {
            return fail("id 非法：${manifest.id}（只允许小写字母、数字、. _ -，2–64 字符）")
        }
        for ((key, maxLen) in SkinPack.textLimits) {
            val value = when (key) {
                "name" -> manifest.name
                "author" -> manifest.author
                "description" -> manifest.description
                else -> manifest.version
            }
            if (value.isBlank()) return fail("manifest.$key 不能为空")
            if (value.length > maxLen) return fail("manifest.$key 超过 $maxLen 字符")
        }
        if (manifest.minAppVersionCode > BuildConfig.VERSION_CODE) {
            return fail("该主题需要 App 版本 ${manifest.minAppVersionCode} 或更高，当前为 ${BuildConfig.VERSION_CODE}")
        }

        val themeFileName = manifest.theme.ifBlank { "theme.json" }
        SkinPack.unsafeName(themeFileName)?.let { return fail("manifest.theme 路径非法：$it") }
        val themeFile = File(dir, themeFileName)
        if (!themeFile.isFile) return fail("缺少 $themeFileName")

        val config = runCatching { SkinPack.parseThemeConfig(themeFile.readText()) }
            .getOrElse { return fail("$themeFileName 解析失败：${it.message}") }
        if (config.schemaVersion != SkinPack.SCHEMA_VERSION) {
            return fail("$themeFileName 格式版本 ${config.schemaVersion} 不受支持")
        }

        // 校验显式声明的颜色字符串与卡片透明度范围（省略项自动回退，不强制填写）
        listOf("default" to config.default, "light" to config.light, "dark" to config.dark)
            .forEach { (section, variant) ->
                if (variant == null) return@forEach
                variant.colorEntries().forEach { (key, value) ->
                    if (value != null && parseHexColor(value) == null) {
                        return fail("theme.$section.$key 不是合法颜色：$value")
                    }
                }
                variant.cardAlpha?.let { alpha ->
                    if (alpha.isNaN() || alpha < CARD_ALPHA_MIN || alpha > CARD_ALPHA_MAX) {
                        return fail("theme.$section.cardAlpha 超出范围（需在 $CARD_ALPHA_MIN..$CARD_ALPHA_MAX 之间）")
                    }
                }
            }

        // 校验静态外观覆盖层中的显式颜色字符串
        config.appearanceOverlay?.let { overlay ->
            listOf(
                "shared" to overlay.shared,
                "light" to overlay.light,
                "dark" to overlay.dark
            ).forEach { (section, tokens) ->
                tokens?.colorEntries()?.forEach { (key, value) ->
                    if (value != null && parseHexColor(value) == null) {
                        return fail("theme.appearanceOverlay.$section.$key 不是合法颜色：$value")
                    }
                }
            }
        }

        // 校验声明的所有静态图片（背景图 / Hero 图 / 贴纸 / 底栏图标 / 预览图）路径与可解码性
        val root = dir.canonicalPath
        manifest.declaredImagePaths().forEach { (slot, path) ->
            SkinPack.unsafeName(path)?.let { return fail("$slot 路径非法：$it") }
            val file = File(dir, path)
            val canonical = runCatching { file.canonicalPath }.getOrNull()
                ?: return fail("$slot 路径非法：$path")
            if (canonical != root && !canonical.startsWith(root + File.separator)) {
                return fail("$slot 指向包外路径：$path")
            }
            if (!file.isFile) return fail("$slot 指向的 $path 不存在于包内")
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return fail("$path 不是可解码的图片")
            }
            if (maxOf(bounds.outWidth, bounds.outHeight) > SkinPack.MAX_IMAGE_EDGE) {
                return fail("$path 单边 ${maxOf(bounds.outWidth, bounds.outHeight)}px 超过上限 ${SkinPack.MAX_IMAGE_EDGE}px")
            }
        }

        // 校验声明的所有动态媒体（MP4 / WebM / GIF / WebP）路径安全与存在性
        manifest.declaredDynamicMediaPaths().forEach { (slot, path) ->
            SkinPack.unsafeName(path)?.let { return fail("$slot 路径非法：$it") }
            val file = File(dir, path)
            val canonical = runCatching { file.canonicalPath }.getOrNull()
                ?: return fail("$slot 路径非法：$path")
            if (canonical != root && !canonical.startsWith(root + File.separator)) {
                return fail("$slot 指向包外路径：$path")
            }
            if (!file.isFile || file.length() <= 0L) {
                return fail("$slot 指向的 $path 不存在或为空")
            }
        }

        val checksumsFile = File(dir, "checksums.json")
        if (checksumsFile.isFile) {
            val problem = verifyChecksums(dir, checksumsFile)
            if (problem != null) return fail(problem)
        }

        return Checked(manifest, emptyList())
    }

    private fun verifyChecksums(dir: File, checksumsFile: File): String? = runCatching {
        val node = SkinPack.json.parseToJsonElement(checksumsFile.readText()).jsonObject
        val algorithm = node["algorithm"]?.jsonPrimitive?.content
        if (algorithm != "sha256") return "checksums.json.algorithm 必须为 sha256"
        val files = node["files"]?.jsonObject ?: return "checksums.json.files 缺失"
        files.forEach { (path, expectEl) ->
            SkinPack.unsafeName(path)?.let { return "checksums 条目名非法：$path" }
            val file = File(dir, path)
            if (!file.isFile) return "checksums 引用了不存在的 $path"
            val actual = "sha256:" + sha256(file)
            val expected = expectEl.jsonPrimitive.content
            if (actual != expected) return "$path 校验和不匹配（包可能被改动过）"
        }
        null
    }.getOrElse { "checksums.json 解析失败：${it.message}" }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n <= 0) break
                md.update(buffer, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun replaceDir(src: File, target: File) {
        val parent = target.parentFile ?: return
        val trashName = ".trash-${System.nanoTime()}"
        activeTempDirNames.add(trashName)
        val trash = File(parent, trashName)
        try {
            if (target.exists()) {
                if (!target.renameTo(trash)) {
                    target.deleteRecursively()
                }
            }
            if (!src.renameTo(target)) {
                src.copyRecursively(target, overwrite = true)
                src.deleteRecursively()
            }
        } finally {
            trash.deleteRecursively()
            activeTempDirNames.remove(trashName)
        }
    }

    private fun friendly(t: Throwable): String = when (t) {
        is IllegalStateException -> t.message ?: "导入失败"
        else -> "导入失败：${t.message ?: t.javaClass.simpleName}"
    }

    internal companion object {
        private const val TAG = "SkinInstaller"
        private const val MAX_IMPORT_DOWNLOAD_BYTES = 128L * 1024 * 1024
        private val activeTempDirNames = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        fun isTempDirActive(name: String): Boolean = activeTempDirNames.contains(name)
    }
}
