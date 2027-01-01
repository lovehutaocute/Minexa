package com.mineserve.mobile.runtime

import com.mineserve.mobile.data.DownloadMirror
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NetherNetNativeManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun writeFakeAarch64Elf(file: File, sizeBytes: Int = 300 * 1024) {
        file.parentFile?.mkdirs()
        val bytes = ByteArray(sizeBytes)
        bytes[0] = 0x7F
        bytes[1] = 'E'.code.toByte()
        bytes[2] = 'L'.code.toByte()
        bytes[3] = 'F'.code.toByte()
        bytes[4] = 2 // ELFCLASS64
        bytes[5] = 1 // ELFDATA2LSB
        bytes[18] = 183.toByte() // EM_AARCH64 (0x00B7)
        bytes[19] = 0
        file.writeBytes(bytes)
    }

    @Test
    fun parseManifest_decodesStandardFields() {
        val raw = """
            {
              "version": "0.24.6.0-20261211.180842-17",
              "upstreamCommit": "15919aa293f5",
              "assetFileName": "libdatachannel-java-arm64-v8a.so",
              "soSha256": "abcdef0123456789",
              "soSize": 3912345,
              "jniSymbolCount": 80,
              "jniSymbolsSha256": "5ed40e87bee545c26ceb373d96d3098162b99c11dfa4b32a7ee0980c04564047",
              "updatedAt": "2027-01-01T08:00:00Z"
            }
        """.trimIndent()

        val manifest = NetherNetNativeManager.parseManifest(raw)
        assertNotNull(manifest)
        assertEquals("0.24.6.0-20261211.180842-17", manifest!!.version)
        assertEquals(80, manifest.jniSymbolCount)
        assertEquals(3912345L, manifest.soSize)
    }

    @Test
    fun validateDownloadedSo_acceptsValidAarch64ElfAndRejectsCorruptOrWrongArch() {
        val root = tempFolder.newFolder("files")
        val valid = File(root, "valid.so")
        writeFakeAarch64Elf(valid)
        val sha = NetherNetNativeManager.sha256Hex(valid)

        assertNull(NetherNetNativeManager.validateDownloadedSo(valid, expectedSha256 = sha, expectedSize = valid.length()))
        assertNotNull(NetherNetNativeManager.validateDownloadedSo(valid, expectedSha256 = "0000", expectedSize = valid.length()))
        assertNotNull(NetherNetNativeManager.validateDownloadedSo(valid, expectedSha256 = sha, expectedSize = 1234L))

        val html = File(root, "error.so")
        html.writeBytes(("<html>404 Not Found</html>".repeat(15000)).toByteArray())
        assertNotNull(NetherNetNativeManager.validateDownloadedSo(html))

        val x86Elf = File(root, "x86.so")
        writeFakeAarch64Elf(x86Elf)
        val patched = x86Elf.readBytes()
        patched[18] = 62 // EM_X86_64
        x86Elf.writeBytes(patched)
        assertNotNull(NetherNetNativeManager.validateDownloadedSo(x86Elf))
    }

    @Test
    fun jvmPropertyArgFor_injectsWhenInstalledAndRespectsUserOverride() {
        val filesDir = tempFolder.newFolder("app_files")
        assertNull(NetherNetNativeManager.jvmPropertyArgFor(filesDir))

        val lib = NetherNetNativeManager.libFile(filesDir)
        writeFakeAarch64Elf(lib)

        val arg = NetherNetNativeManager.jvmPropertyArgFor(filesDir)
        assertEquals("-D${NetherNetNativeManager.JVM_PATH_PROPERTY}=${lib.absolutePath}", arg)

        val overridden = NetherNetNativeManager.jvmPropertyArgFor(
            filesDir,
            userLaunchArgs = "-Dlibdatachannel.native.datachannel-java.path=/custom/lib.so -jar server.jar"
        )
        assertNull(overridden)

        assertTrue(NetherNetNativeManager.deleteInstalled(filesDir))
        assertFalse(NetherNetNativeManager.inspectStatus(filesDir).installed)
    }

    @Test
    fun needsUpdateCheck_respects24HourThrottle() {
        val now = 1_800_000_000_000L
        assertTrue(NetherNetNativeManager.needsUpdateCheck(null, now))
        val recent = NetherNetNativeManifest(version = "0.24.6", checkedAtMs = now - 60_000L)
        assertFalse(NetherNetNativeManager.needsUpdateCheck(recent, now))
        val stale = NetherNetNativeManifest(
            version = "0.24.6",
            checkedAtMs = now - NetherNetNativeManager.UPDATE_CHECK_INTERVAL_MS - 1L
        )
        assertTrue(NetherNetNativeManager.needsUpdateCheck(stale, now))
    }

    @Test
    fun buildDownloadSources_ordersDomesticVsInternationalProperly() {
        val cn = NetherNetNativeManager.buildDownloadSources(
            fileName = NetherNetNativeManager.REMOTE_ASSET_NAME,
            mirror = DownloadMirror.Auto,
            isChinese = true
        )
        assertTrue(cn.isNotEmpty())
        assertTrue(cn.first().url.contains("gitee.com"))
        assertTrue(cn.any { it.url.contains("lovehutaocute/Mineoxa/releases/download/libdatachannel-android/") })

        val intl = NetherNetNativeManager.buildDownloadSources(
            fileName = NetherNetNativeManager.REMOTE_ASSET_NAME,
            mirror = DownloadMirror.Auto,
            isChinese = false
        )
        assertTrue(intl.first().url.startsWith("https://github.com/"))
    }
}
