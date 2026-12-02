package com.mineserve.mobile.runtime

import com.github.luben.zstd.Zstd
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets

class DebArchiveExtractorTest {

    @Test
    fun extractsTermuxDebStrippingPrefixWithZstd() {
        val tarBytes = ByteArrayOutputStream().use { raw ->
            TarArchiveOutputStream(raw).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                addTarFile(tar, "./data/data/com.termux/files/usr/lib/jvm/java-17-openjdk/release", "JAVA_VERSION=\"17\"")
                addTarFile(tar, "./data/data/com.termux/files/usr/lib/libz.so.1.3.1", "ELF_MOCK")
                val link = TarArchiveEntry("./data/data/com.termux/files/usr/lib/libz.so.1", TarArchiveEntry.LF_SYMLINK)
                link.linkName = "libz.so.1.3.1"
                tar.putArchiveEntry(link)
                tar.closeArchiveEntry()
            }
            raw.toByteArray()
        }
        val zstTar = Zstd.compress(tarBytes)
        val debBytes = buildArDeb("data.tar.zst", zstTar)

        val tempDir = kotlin.io.path.createTempDirectory("deb-extract-test").toFile()
        try {
            val debFile = File(tempDir, "sample.deb").apply { writeBytes(debBytes) }
            val outRoot = File(tempDir, "out")
            val stats = DebArchiveExtractor.extractDebToDirectory(debFile, outRoot)
            assertEquals(2, stats.filesWritten)
            val release = File(outRoot, "lib/jvm/java-17-openjdk/release")
            assertTrue(release.isFile)
            assertEquals("JAVA_VERSION=\"17\"", release.readText())
            assertTrue(File(outRoot, "lib/libz.so.1.3.1").isFile)
            assertTrue(File(outRoot, "lib/libz.so.1").exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test(expected = IOException::class)
    fun rejectsPathTraversalEntry() {
        val tarBytes = ByteArrayOutputStream().use { raw ->
            TarArchiveOutputStream(raw).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                addTarFile(tar, "../../evil.sh", "echo pwned")
            }
            raw.toByteArray()
        }
        val debBytes = buildArDeb("data.tar", tarBytes)
        val tempDir = kotlin.io.path.createTempDirectory("deb-sec-test").toFile()
        try {
            val debFile = File(tempDir, "evil.deb").apply { writeBytes(debBytes) }
            DebArchiveExtractor.extractDebToDirectory(debFile, File(tempDir, "out"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test(expected = IOException::class)
    fun rejectsRelativeSymlinkEscapingRoot() {
        val tarBytes = ByteArrayOutputStream().use { raw ->
            TarArchiveOutputStream(raw).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                val link = TarArchiveEntry("./data/data/com.termux/files/usr/bin/escape", TarArchiveEntry.LF_SYMLINK)
                link.linkName = "../../../../etc/passwd"
                tar.putArchiveEntry(link)
                tar.closeArchiveEntry()
            }
            raw.toByteArray()
        }
        val debBytes = buildArDeb("data.tar", tarBytes)
        val tempDir = kotlin.io.path.createTempDirectory("deb-symlink-esc").toFile()
        try {
            val debFile = File(tempDir, "escape.deb").apply { writeBytes(debBytes) }
            DebArchiveExtractor.extractDebToDirectory(debFile, File(tempDir, "out"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun addTarFile(tar: TarArchiveOutputStream, name: String, content: String) {
        val data = content.toByteArray(StandardCharsets.UTF_8)
        val entry = TarArchiveEntry(name)
        entry.size = data.size.toLong()
        tar.putArchiveEntry(entry)
        tar.write(data)
        tar.closeArchiveEntry()
    }

    private fun buildArDeb(memberName: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("!<arch>\n".toByteArray(StandardCharsets.US_ASCII))
        val header = String.format(
            "%-16s%-12d%-6d%-6d%-8s%-10d`\n",
            memberName, 0, 0, 0, "100644", payload.size
        )
        out.write(header.toByteArray(StandardCharsets.US_ASCII))
        out.write(payload)
        if (payload.size % 2 == 1) out.write('\n'.code)
        return out.toByteArray()
    }
}
