package com.mineserve.mobile.runtime

import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files

/**
 * 纯 Kotlin `.deb`（`ar` + `data.tar.*`）解包器。
 *
 * 供 [TermuxAptClient] 与 [com.mineserve.mobile.server.BdsCompatLibs] 复用，
 * 彻底替代 Termux 的 `dpkg` / `dpkg-deb` / `tar` / `chmod` / `ln` 外部进程。
 */
object DebArchiveExtractor {

    private val AR_MAGIC = "!<arch>\n".toByteArray(Charsets.US_ASCII)

    /** 单个文件解压体积上限（256 MB，防恶意/损坏归档打满分区）。 */
    private const val MAX_ENTRY_BYTES = 256L * 1024 * 1024

    /** 默认剥离的 Termux 前缀（统一归一化为无前导 `/`）。 */
    val TERMUX_STRIP_PREFIXES: List<String> = listOf(
        "data/data/com.termux/files/usr/",
        "data/data/com.termux/files/home/",
        "usr/"
    )

    data class ExtractStats(
        val filesWritten: Int,
        val linksCreated: Int,
        val sharedLibs: List<File>,
        val firstExtractedPath: String? = null
    )

    /**
     * 遍历 `.deb`（Standard AR Archive）成员并定位 `data.tar*` 或任意命中成员。
     * 返回 true 表示找到了至少一个匹配成员并成功处理。
     */
    @Throws(IOException::class)
    fun readArMembers(
        deb: File,
        onMember: (name: String, stream: InputStream) -> Boolean
    ) {
        deb.inputStream().buffered(64 * 1024).use { input ->
            val magic = ByteArray(8)
            var mRead = 0
            while (mRead < 8) {
                val n = input.read(magic, mRead, 8 - mRead)
                if (n <= 0) break
                mRead += n
            }
            if (mRead != 8 || !magic.contentEquals(AR_MAGIC)) {
                throw IOException("${deb.name} 不是有效的 ar (.deb) 归档")
            }
            while (true) {
                val header = ByteArray(60)
                var read = 0
                while (read < 60) {
                    val n = input.read(header, read, 60 - read)
                    if (n <= 0) return
                    read += n
                }
                val rawName = String(header, 0, 16, Charsets.US_ASCII).trim().removeSuffix("/")
                val size = String(header, 48, 10, Charsets.US_ASCII).trim().toLongOrNull() ?: return
                val bounded = LimitedInputStream(input, size)
                val shouldContinue = onMember(rawName, bounded)
                if (!shouldContinue) return
                // 跳过调用方未读完的字节，以及 ar 偶数字节对齐填充
                val remaining = bounded.remainingBytes()
                if (remaining > 0) skipFully(input, remaining)
                if (size % 2L == 1L) skipFully(input, 1L)
            }
        }
    }

    /**
     * 将 `.deb` 中 `data.tar*` 全部解包到 [targetRoot]，自动剥离 [stripPrefixes] 并安全重建软链/硬链。
     *
     * - `.so` 动态库默认设 `0444` 只读（满足 Android 14+ W^X / DCL 安全策略）；
     * - 普通可执行文件按 tar mode 保留 `0755` / `0644`；
     * - 对于无法创建软链的底层路径，自动将软链解析后的真实内容复制落盘。
     */
    @Throws(IOException::class)
    fun extractDebToDirectory(
        deb: File,
        targetRoot: File,
        stripPrefixes: List<String> = TERMUX_STRIP_PREFIXES,
        readOnlySharedLibs: Boolean = true,
        onLog: (String) -> Unit = {}
    ): ExtractStats {
        targetRoot.mkdirs()
        val canonicalRoot = targetRoot.canonicalFile
        var sawData = false
        var filesWritten = 0
        var firstExtractedPath: String? = null
        val sharedLibs = ArrayList<File>()
        // (linkFile, rawTargetInTar)
        val pendingSymlinks = ArrayList<Pair<File, String>>()
        val pendingHardlinks = ArrayList<Pair<File, String>>()

        readArMembers(deb) { memberName, stream ->
            if (!memberName.startsWith("data.tar")) return@readArMembers true
            sawData = true
            ArchiveStreams.openAutoTar(stream).use { tar ->
                var entry: TarArchiveEntry? = tar.nextEntry
                while (entry != null) {
                    val rel = normalizeRelativePath(entry.name, stripPrefixes)
                    if (rel.isNotEmpty()) {
                        val dest = safeResolve(canonicalRoot, rel)
                        when {
                            entry.isDirectory -> dest.mkdirs()
                            entry.isSymbolicLink -> {
                                dest.parentFile?.mkdirs()
                                pendingSymlinks.add(dest to entry.linkName)
                            }
                            entry.isLink -> {
                                dest.parentFile?.mkdirs()
                                val targetRel = normalizeRelativePath(entry.linkName, stripPrefixes)
                                if (targetRel.isNotEmpty()) {
                                    pendingHardlinks.add(dest to targetRel)
                                }
                            }
                            entry.isFile -> {
                                if (entry.size in 0..MAX_ENTRY_BYTES) {
                                    dest.parentFile?.mkdirs()
                                    runCatching { Files.deleteIfExists(dest.toPath()) }
                                    if (dest.exists()) dest.delete()
                                    copyExact(tar, dest, entry.size)
                                    filesWritten++
                                    if (firstExtractedPath == null) firstExtractedPath = rel
                                    val isSharedLib = isSharedLibraryName(dest.name)
                                    val mode = when {
                                        isSharedLib && readOnlySharedLibs -> 0b100_100_100 // 0444
                                        (entry.mode and 0b001_000_000) != 0 -> 0b111_101_101 // 0755
                                        else -> 0b110_100_100 // 0644
                                    }
                                    runCatching { Os.chmod(dest.absolutePath, mode) }
                                    if (isSharedLib) sharedLibs.add(dest)
                                } else {
                                    onLog("[apt] 跳过异常超大条目: $rel (${entry.size} bytes)")
                                }
                            }
                        }
                    }
                    entry = tar.nextEntry
                }
            }
            false
        }

        if (!sawData) throw IOException("${deb.name} 中未找到 data.tar*")

        var linksCreated = 0
        var remainingLinks = pendingSymlinks.map { (linkFile, rawTarget) ->
            val normalizedTarget = if (rawTarget.startsWith("/")) {
                val stripped = normalizeRelativePath(rawTarget, stripPrefixes)
                if (stripped.isNotEmpty()) safeResolve(canonicalRoot, stripped).absolutePath else rawTarget
            } else {
                rawTarget
            }
            validateSymlinkTarget(linkFile, normalizedTarget, canonicalRoot)
            linkFile to normalizedTarget
        }
        // 多轮重建以支持无序/链式软链（在禁用 symlink 而退回复制兜底的文件系统上尤为重要）
        while (remainingLinks.isNotEmpty()) {
            val deferred = ArrayList<Pair<File, String>>()
            var progress = 0
            for ((linkFile, normalizedTarget) in remainingLinks) {
                if (createSymlinkOrCopy(linkFile, normalizedTarget, canonicalRoot, readOnlySharedLibs)) {
                    linksCreated++
                    progress++
                    if (isSharedLibraryName(linkFile.name)) sharedLibs.add(linkFile)
                } else {
                    deferred.add(linkFile to normalizedTarget)
                }
            }
            if (progress == 0) break
            remainingLinks = deferred
        }
        for ((destFile, targetRel) in pendingHardlinks) {
            val srcFile = runCatching { safeResolve(canonicalRoot, targetRel) }.getOrNull()
            if (srcFile != null && srcFile.isFile) {
                if (destFile.exists()) destFile.delete()
                runCatching {
                    Files.createLink(destFile.toPath(), srcFile.toPath())
                }.onFailure {
                    srcFile.copyTo(destFile, overwrite = true)
                }
                linksCreated++
            }
        }

        return ExtractStats(filesWritten, linksCreated, sharedLibs, firstExtractedPath)
    }

    internal fun normalizeRelativePath(raw: String, stripPrefixes: List<String>): String {
        var path = raw.trim().replace('\\', '/')
        while (path.startsWith("./")) path = path.removePrefix("./")
        path = path.trimStart('/')
        for (prefix in stripPrefixes) {
            val norm = prefix.trimStart('/').trimEnd('/') + "/"
            if (path.startsWith(norm)) {
                path = path.removePrefix(norm)
                break
            }
            if (path == norm.trimEnd('/')) return ""
        }
        return path.trimStart('/')
    }

    @Throws(IOException::class)
    private fun validateSymlinkTarget(linkFile: File, linkTarget: String, canonicalRoot: File) {
        if (linkTarget.startsWith("/system/") || linkTarget.startsWith("/apex/") || linkTarget.startsWith("/vendor/")) {
            return
        }
        val rootPath = canonicalRoot.toPath().normalize()
        val resolved = if (linkTarget.startsWith("/")) {
            java.nio.file.Paths.get(linkTarget).normalize()
        } else {
            linkFile.parentFile.toPath().normalize().resolve(linkTarget).normalize()
        }
        // 仅允许指向包解压根目录内的软链（避免通过相对 `..` 软链在跨包解压时跳出沙盒）
        if (!resolved.startsWith(rootPath)) {
            throw IOException("检测到非法越界软链: ${linkFile.name} -> $linkTarget")
        }
    }

    @Throws(IOException::class)
    private fun safeResolve(canonicalRoot: File, relPath: String): File {
        val rootPath = canonicalRoot.toPath().normalize()
        val lexical = rootPath.resolve(relPath).normalize()
        if (!lexical.startsWith(rootPath)) {
            throw IOException("检测到非法路径穿越条目: $relPath")
        }
        val rawTarget = File(canonicalRoot, relPath)
        val parent = rawTarget.parentFile ?: canonicalRoot
        val parentCanon = parent.canonicalFile
        val rootStr = canonicalRoot.path
        val parentStr = parentCanon.path
        if (parentStr != rootStr && !parentStr.startsWith(rootStr + File.separator)) {
            throw IOException("检测到软链穿越根目录条目: $relPath")
        }
        return File(parentCanon, rawTarget.name)
    }

    private fun isSharedLibraryName(name: String): Boolean =
        name.endsWith(".so") || name.contains(".so.")

    private fun createSymlinkOrCopy(
        linkFile: File,
        linkTarget: String,
        canonicalRoot: File,
        readOnlySharedLibs: Boolean
    ): Boolean {
        runCatching { Files.deleteIfExists(linkFile.toPath()) }
        if (linkFile.exists()) linkFile.delete()
        val symOk = runCatching {
            Os.symlink(linkTarget, linkFile.absolutePath)
        }.isSuccess
        if (symOk) return true

        // 兜底：若文件系统/沙盒不允许 symlink，尝试按目标路径复制真实文件
        val resolved = File(
            if (linkTarget.startsWith("/")) linkTarget
            else File(linkFile.parentFile, linkTarget).path
        )
        val canonTarget = runCatching { resolved.canonicalFile }.getOrNull()
        if (canonTarget != null && canonTarget.isFile &&
            canonTarget.path.startsWith(canonicalRoot.path + File.separator)
        ) {
            canonTarget.copyTo(linkFile, overwrite = true)
            if (isSharedLibraryName(linkFile.name) && readOnlySharedLibs) {
                runCatching { Os.chmod(linkFile.absolutePath, 0b100_100_100) }
            }
            return true
        }
        return false
    }

    @Throws(IOException::class)
    private fun copyExact(input: InputStream, out: File, expectedSize: Long) {
        val buf = ByteArray(64 * 1024)
        var remaining = expectedSize
        FileOutputStream(out).use { fos ->
            while (remaining > 0) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val n = input.read(buf, 0, toRead)
                if (n <= 0) break
                fos.write(buf, 0, n)
                remaining -= n
            }
        }
    }

    @Throws(IOException::class)
    fun skipFully(input: InputStream, count: Long) {
        var remaining = count
        val buf = ByteArray(8 * 1024)
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
            if (n <= 0) return
            remaining -= n
        }
    }

    @Throws(IOException::class)
    fun readLimitedBytes(input: InputStream, size: Long): ByteArray {
        val out = ByteArrayOutputStream(minOf(size, 1L shl 20).toInt())
        val buf = ByteArray(64 * 1024)
        var remaining = size
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
            if (n <= 0) break
            out.write(buf, 0, n)
            remaining -= n
        }
        return out.toByteArray()
    }

    class LimitedInputStream(
        private val source: InputStream,
        private var remaining: Long
    ) : InputStream() {
        fun remainingBytes(): Long = remaining

        override fun read(): Int {
            if (remaining <= 0) return -1
            val v = source.read()
            if (v >= 0) remaining--
            return v
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0) return -1
            val n = source.read(b, off, minOf(len.toLong(), remaining).toInt())
            if (n > 0) remaining -= n
            return n
        }

        override fun available(): Int = minOf(remaining, Int.MAX_VALUE.toLong()).toInt()
    }
}
