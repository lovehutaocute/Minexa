package com.mineserve.mobile.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.zip.GZIPOutputStream

class SafeTextFileTest {

    @Test
    fun `supports expanded minecraft config extensions and log gz files`() {
        assertTrue(SafeTextFile.isSupported(File("velocity.toml")))
        assertTrue(SafeTextFile.isSupported(File("config.cfg")))
        assertTrue(SafeTextFile.isSupported(File("pack.mcmeta")))
        assertTrue(SafeTextFile.isSupported(File("tick.mcfunction")))
        assertTrue(SafeTextFile.isSupported(File("2026-12-30-1.log.gz")))
        assertFalse(SafeTextFile.isSupported(File("backup.tar.gz")))
        assertFalse(SafeTextFile.isSupported(File("server.jar")))
    }

    @Test
    fun `reads gzip log file in read-only mode and truncates large stream to tail`() {
        val root = kotlin.io.path.createTempDirectory("safe-text-gz").toFile()
        try {
            val gzFile = File(root, "2026-12-30-1.log.gz")
            GZIPOutputStream(FileOutputStream(gzFile)).bufferedWriter(Charsets.UTF_8).use { w ->
                for (i in 1..20_000) {
                    w.write("[12:00:00 INFO] Line number $i with enough padding to exceed half a megabyte easily\n")
                }
                w.write("[12:59:59 ERROR] FINAL_TAIL_SENTINEL_LINE\n")
            }

            val content = SafeTextFile.read(root, gzFile)
            assertTrue(content.readOnly)
            assertTrue(content.isCompressed)
            assertTrue(content.truncated)
            assertTrue(content.text.contains("FINAL_TAIL_SENTINEL_LINE"))
            assertFalse(content.text.contains("Line number 1 with"))
            // Starts aligned to a complete line
            assertTrue(content.text.startsWith("[12:00:00 INFO]"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `reads plain text file larger than 1 MiB as read-only aligned tail preview`() {
        val root = kotlin.io.path.createTempDirectory("safe-text-big").toFile()
        try {
            val bigLog = File(root, "latest.log")
            bigLog.bufferedWriter(Charsets.UTF_8).use { w ->
                for (i in 1..25_000) {
                    w.write("[INFO] entry-$i abcdefghijklmnopqrstuvwxyz0123456789\n")
                }
                w.write("[WARN] LAST_ENTRY_MARKER\n")
            }
            assertTrue(bigLog.length() > SafeTextFile.MAX_BYTES)

            val content = SafeTextFile.read(root, bigLog)
            assertTrue(content.readOnly)
            assertFalse(content.isCompressed)
            assertTrue(content.truncated)
            assertTrue(content.text.contains("LAST_ENTRY_MARKER"))
            assertTrue(content.text.startsWith("[INFO]"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `rejects binary gzip payloads and refuses writing to gz files`() {
        val root = kotlin.io.path.createTempDirectory("safe-text-bin").toFile()
        try {
            val binGz = File(root, "data.gz")
            GZIPOutputStream(FileOutputStream(binGz)).use { it.write(byteArrayOf(0x01, 0x00, 0x02, 0x00)) }

            var readFailed = false
            try {
                SafeTextFile.read(root, binGz)
            } catch (_: IllegalArgumentException) {
                readFailed = true
            }
            assertTrue(readFailed)

            var writeFailed = false
            try {
                SafeTextFile.write(root, binGz, "hello")
            } catch (_: IllegalArgumentException) {
                writeFailed = true
            }
            assertTrue(writeFailed)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `pretty prints valid json and rejects invalid json`() {
        val formatted = SafeTextFile.prettyPrintJson("""{"a":1,"b":[true,false]}""")
        assertTrue(formatted.contains("\n"))
        assertTrue(formatted.contains("\"a\": 1"))
        assertEquals(formatted, SafeTextFile.prettyPrintJson(formatted))

        var failed = false
        try {
            SafeTextFile.prettyPrintJson("{broken")
        } catch (_: Exception) {
            failed = true
        }
        assertTrue(failed)
    }
}
