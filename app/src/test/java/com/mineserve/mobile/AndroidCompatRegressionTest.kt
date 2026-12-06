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
        val box64Xz = listOf(
            File("src/main/assets/box64/box64.xz"),
            File("app/src/main/assets/box64/box64.xz")
        ).firstOrNull { it.isFile }
        assertTrue("缺少压缩后的 box64.xz", box64Xz != null)

        val outBin = temp.newFile("box64")
        box64Xz!!.inputStream().buffered().use { raw ->
            org.tukaani.xz.XZInputStream(raw).use { xz ->
                outBin.outputStream().use { os -> xz.copyTo(os, 256 * 1024) }
            }
        }
        assertTrue("解压后的 box64 体积异常: ${outBin.length()}", outBin.length() > 20L * 1024 * 1024)
        assertEquals(BdsSupport.ElfArch.AARCH64, BdsSupport.elfArch(outBin))

        val x86Archive = listOf(
            File("src/main/assets/box64/x86libs.tar.xz"),
            File("app/src/main/assets/box64/x86libs.tar.xz")
        ).firstOrNull { it.isFile }
        assertTrue("缺少压缩后的 x86libs.tar.xz", x86Archive != null)

        val outDir = temp.newFolder("x86libs")
        val extracted = x86Archive!!.inputStream().use { BdsRuntime.extractX86LibsTarXz(it, outDir) }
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
