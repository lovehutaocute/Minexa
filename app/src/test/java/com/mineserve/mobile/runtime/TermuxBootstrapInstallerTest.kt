package com.mineserve.mobile.runtime

import android.content.ContextWrapper
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.DownloadMirror
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TermuxBootstrapInstallerTest {

    @Test
    fun `bootstrapUrl builds mirror, gitee and direct GitHub URLs`() {
        assertEquals(
            "https://gitee.com/minexa-assets/runtime-assets/releases/download/${TermuxBootstrapInstaller.BOOTSTRAP_RELEASE_TAG}/bootstrap-aarch64.zip",
            TermuxBootstrapInstaller.bootstrapUrl(DownloadMirror.Gitee, "aarch64")
        )
        assertEquals(
            "https://gh-proxy.com/https://github.com/Minexa-Assets/runtime-assets/releases/download/${TermuxBootstrapInstaller.BOOTSTRAP_RELEASE_TAG}/bootstrap-aarch64.zip",
            TermuxBootstrapInstaller.bootstrapUrl(DownloadMirror.GhProxy, "aarch64")
        )
        assertEquals(
            "https://github.com/Minexa-Assets/runtime-assets/releases/download/${TermuxBootstrapInstaller.BOOTSTRAP_RELEASE_TAG}/bootstrap-aarch64.zip",
            TermuxBootstrapInstaller.bootstrapUrl(DownloadMirror.GitHub, "aarch64")
        )
    }

    @Test
    fun `deleteTermux removes only isolated termux files and preserves server and native data`() {
        val tempFilesDir = kotlin.io.path.createTempDirectory("termux-iso-files").toFile()
        val tempCacheDir = kotlin.io.path.createTempDirectory("termux-iso-cache").toFile()
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir(): File = tempFilesDir
            override fun getCacheDir(): File = tempCacheDir
        }
        try {
            val installer = TermuxBootstrapInstaller(context)
            installer.preferredAptMirror = AptMirror.Ustc

            // 模拟已装 Termux 目录与关键文件
            File(installer.usrDir, "bin/bash").apply { parentFile?.mkdirs(); writeText("bash") }
            File(installer.usrDir, "lib/libandroid-support.so").apply { parentFile?.mkdirs(); writeText("so") }
            installer.postSetup()
            File(tempFilesDir, ".termux_bootstrap_ready").writeText("123")
            File(tempCacheDir, "termux/bootstrap-aarch64.zip").apply { parentFile?.mkdirs(); writeText("zip") }

            // 模拟与 Termux 并存的 MC 服务端存档、原生运行时和 PRoot 容器
            val serverJar = File(tempFilesDir, "home/home/servers/survival/server.jar")
                .apply { parentFile?.mkdirs(); writeText("jar") }
            val nativeJdk = File(tempFilesDir, "native-runtime/lib/jvm/java-21-openjdk/bin/java")
                .apply { parentFile?.mkdirs(); writeText("java") }
            val prootJava = File(tempFilesDir, "home/var/lib/mineserve/jammy-rootfs/usr/bin/java")
                .apply { parentFile?.mkdirs(); writeText("proot") }

            assertTrue(installer.isReady())
            assertTrue(File(installer.usrDir, "etc/apt/sources.list").readText().contains(AptMirror.Ustc.url))
            assertTrue(File(installer.homeDir, ".bashrc").isFile)
            assertTrue(installer.sizeBytes() > 0L)

            installer.deleteTermux(cleanCache = true)

            assertFalse(installer.isReady())
            assertFalse(installer.termuxRootDir.exists())
            assertFalse(File(tempCacheDir, "termux").exists())
            // 绝不影响其他功能数据
            assertTrue(serverJar.isFile)
            assertTrue(nativeJdk.isFile)
            assertTrue(prootJava.isFile)
        } finally {
            tempFilesDir.deleteRecursively()
            tempCacheDir.deleteRecursively()
        }
    }
}
