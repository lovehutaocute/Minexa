package com.mineserve.mobile

import android.content.Context
import android.os.Build
import com.mineserve.mobile.data.StorageAccess
import com.mineserve.mobile.data.Tls13Compat
import com.mineserve.mobile.ftp.FtpServerManager
import com.mineserve.mobile.server.BdsRuntime
import com.mineserve.mobile.server.BdsSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.ServerSocket

/**
 * Android 9–17 兼容性与体积优化回归测试：
 * - 验证 Android 9 (API 28) 与 Android 10–17 (API 29+) 在 TLS 1.3 / 存储权限上的分支行为；
 * - 验证压缩打包后的 `box64.xz` 与 `x86libs.tar.xz` 可无损解压并通过 ELF 校验；
 * - 验证精简 R8/资源规则后 Apache FTPServer 可正常启停。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AndroidCompatRegressionTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    @Config(sdk = [Build.VERSION_CODES.P])
    fun android9UsesLegacyTlsAndLegacyStorageModel() {
        assertTrue("Android 9 (API 28) 应启用 TLS 1.3 兼容层", Tls13Compat.isLegacyTlsPlatform())
        assertFalse("Android 9 不应要求 MANAGE_EXTERNAL_STORAGE", StorageAccess.requiresAllFilesAccess())
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.Q])
    fun android10SkipsLegacyTlsAndUsesLegacyStorageModel() {
        assertFalse("Android 10 (API 29) 原生支持 TLS 1.3，不应加载兼容层", Tls13Compat.isLegacyTlsPlatform())
        assertFalse("Android 10 仍使用 WRITE_EXTERNAL_STORAGE + requestLegacyExternalStorage", StorageAccess.requiresAllFilesAccess())
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R, Build.VERSION_CODES.TIRAMISU, Build.VERSION_CODES.UPSIDE_DOWN_CAKE, Build.VERSION_CODES.VANILLA_ICE_CREAM])
    fun android11To15PlusRequireAllFilesAccessAndProvideFallbackSettingsIntent() {
        assertFalse(Tls13Compat.isLegacyTlsPlatform())
        assertTrue(StorageAccess.requiresAllFilesAccess())
        val ctx: Context = RuntimeEnvironment.getApplication()
        assertNotNull(StorageAccess.appDetailsIntent(ctx))
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.VANILLA_ICE_CREAM])
    fun bundledBox64XzAndX86LibsTarXzExtractCleanly() {
        val prefix = temp.newFolder("compat-bds-prefix")
        val box64Xz = temp.newFile("box64.xz")
        val aarch64Elf = ByteArray(1_200_000).also { buf ->
            buf[0] = 0x7F; buf[1] = 'E'.code.toByte(); buf[2] = 'L'.code.toByte(); buf[3] = 'F'.code.toByte()
            buf[5] = 1
            buf[18] = 0xB7.toByte(); buf[19] = 0x00
        }
        box64Xz.outputStream().use { os ->
            org.tukaani.xz.XZOutputStream(os, org.tukaani.xz.LZMA2Options(1)).use { xz -> xz.write(aarch64Elf) }
        }
        assertTrue(BdsRuntime.installBox64FromXzFile(box64Xz, prefix, "test-pinned"))
        assertEquals(BdsSupport.ElfArch.AARCH64, BdsSupport.elfArch(BdsRuntime.box64Binary(prefix)))

        val x86Archive = temp.newFile("x86libs.tar.xz")
        val x86Elf = ByteArray(8192).also { buf ->
            buf[0] = 0x7F; buf[1] = 'E'.code.toByte(); buf[2] = 'L'.code.toByte(); buf[3] = 'F'.code.toByte()
            buf[5] = 1
            buf[18] = 0x3E; buf[19] = 0x00
        }
        x86Archive.outputStream().use { os ->
            org.tukaani.xz.XZOutputStream(os, org.tukaani.xz.LZMA2Options(1)).use { xz ->
                org.apache.commons.compress.archivers.tar.TarArchiveOutputStream(xz).use { tar ->
                    BdsRuntime.REQUIRED_X86_LIBS.forEach { lib ->
                        val entry = org.apache.commons.compress.archivers.tar.TarArchiveEntry(lib).apply {
                            size = x86Elf.size.toLong()
                        }
                        tar.putArchiveEntry(entry)
                        tar.write(x86Elf)
                        tar.closeArchiveEntry()
                    }
                }
            }
        }
        val outDir = temp.newFolder("x86libs")
        val extracted = x86Archive.inputStream().use { BdsRuntime.extractX86LibsTarXz(it, outDir) }
        assertTrue("解出库数量不足: $extracted", extracted.size >= BdsRuntime.REQUIRED_X86_LIBS.size)
        BdsRuntime.REQUIRED_X86_LIBS.forEach { lib ->
            val f = File(outDir, lib)
            assertTrue("缺少必需 x86_64 库: $lib", f.isFile)
            assertEquals("$lib 架构应为 x86_64", BdsSupport.ElfArch.X86_64, BdsSupport.elfArch(f))
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.P, Build.VERSION_CODES.VANILLA_ICE_CREAM])
    fun ftpServerStartsAndStopsCleanly() {
        val root = temp.newFolder("ftp-root")
        val freePort = ServerSocket(0).use { it.localPort }
        try {
            FtpServerManager.start(
                rootDir = root.absolutePath,
                port = freePort,
                username = "",
                password = "",
                writable = false,
                ipv6Enabled = false
            )
            assertTrue("FTP 服务启动后应为运行状态", FtpServerManager.isRunning)
        } finally {
            FtpServerManager.stop()
        }
        assertFalse("FTP 服务停止后应为未运行状态", FtpServerManager.isRunning)
    }
}
