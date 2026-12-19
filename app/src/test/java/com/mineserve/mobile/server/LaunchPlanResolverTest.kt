package com.mineserve.mobile.server

import android.content.ContextWrapper
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.ServerRepository
import com.mineserve.mobile.runtime.TermuxRuntime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * 验证 LaunchPlanResolver 中的 BDS 配置同步、Allay 配置更新及启动参数解析逻辑。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LaunchPlanResolverTest {

    private fun newResolver(name: String): Triple<LaunchPlanResolver, File, () -> Unit> {
        val tempFiles = kotlin.io.path.createTempDirectory("$name-files").toFile()
        val tempCache = kotlin.io.path.createTempDirectory("$name-cache").toFile()
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir(): File = tempFiles
            override fun getCacheDir(): File = tempCache
        }
        val termux = TermuxRuntime(context)
        val repo = ServerRepository(context, termux)
        val downloads = CoreDownloadCoordinator(termux, repo, CoreVersionCatalog(context) {})
        val resolver = LaunchPlanResolver(termux, repo, downloads)
        return Triple(resolver, tempFiles) {
            tempFiles.deleteRecursively()
            tempCache.deleteRecursively()
        }
    }

    @Test
    fun `syncBdsProperties generates offline defaults and enforces allow-list off when offline`() {
        val (resolver, root, cleanup) = newResolver("bds-props")
        try {
            val serverDir = File(root, "srv").apply { mkdirs() }
            resolver.syncBdsProperties(serverDir, 19155)
            val propsFile = File(serverDir, BdsSupport.PROPERTIES_NAME)
            val firstContent = propsFile.readText()
            assertTrue(firstContent.contains("server-port=19155"))
            assertTrue(firstContent.contains("online-mode=false"))
            assertTrue(firstContent.contains("allow-list=false"))

            propsFile.writeText("online-mode=false\nallow-list=true\nserver-port=19132\n")
            resolver.syncBdsProperties(serverDir, 25580)
            val secondContent = propsFile.readText()
            assertTrue(secondContent.contains("server-port=25580"))
            assertTrue(secondContent.contains("allow-list=false"))
        } finally {
            cleanup()
        }
    }

    @Test
    fun `syncAllaySettings writes initial yml and updates port on subsequent runs`() {
        val (resolver, root, cleanup) = newResolver("allay-cfg")
        try {
            val serverDir = File(root, "allay").apply { mkdirs() }
            resolver.syncAllaySettings(serverDir, McConfig(localPort = 19132, selectedJavaVendor = JavaVendor.Proot))
            val yml = File(serverDir, "server-settings.yml")
            assertTrue(yml.readText().contains("enablev6: false"))
            assertTrue(yml.readText().contains("port: 19132"))

            resolver.syncAllaySettings(serverDir, McConfig(localPort = 20001, selectedJavaVendor = JavaVendor.Proot))
            assertTrue(yml.readText().contains("port: 20001"))
        } finally {
            cleanup()
        }
    }

    @Test
    fun `resolveLaunchArguments locates quilt-server-launch jar`() {
        val (resolver, root, cleanup) = newResolver("quilt-args")
        try {
            val serverDir = File(root, "quilt").apply { mkdirs() }
            val quiltJar = File(serverDir, "quilt-server-launch.jar").apply { writeText("stub") }
            val args = runBlocking {
                resolver.resolveLaunchArguments(
                    coreType = ServerCore.Quilt,
                    serverDir = serverDir,
                    effectiveLaunchJava = com.mineserve.mobile.data.JavaVersion.Java21,
                    finalLaunchJava = com.mineserve.mobile.data.JavaVersion.Java21,
                    launchVendor = com.mineserve.mobile.data.JavaVendor.Termux,
                    jarPath = null
                )
            }
            assertEquals("-jar ${quiltJar.absolutePath}", args)
            assertFalse(args.isNullOrBlank())
        } finally {
            cleanup()
        }
    }

    @Test
    fun `resolveLaunchJava rejects FCL Java 17 on Paper 1_14_4 without switching vendor`() {
        val (resolver, _, cleanup) = newResolver("paper-legacy-fcl")
        try {
            val cfg = McConfig(
                selectedJavaVendor = JavaVendor.Fcl,
                selectedJavaVersion = com.mineserve.mobile.data.JavaVersion.Java17
            )
            val err = runCatching {
                resolver.resolveLaunchJava(cfg, ServerCore.Paper, "1.14.4")
            }.exceptionOrNull()
            assertTrue("应拒绝 FCL Java 17 启动 Paper 1.14.4", err is RuntimeException)
            assertTrue("报错应说明来源不提供 Java 8/11：${err?.message}", err?.message?.contains("不提供") == true)
            assertTrue("报错应说明不会自动切换来源：${err?.message}", err?.message?.contains("不会自动切换来源") == true)
        } finally {
            cleanup()
        }
    }

    @Test
    fun `resolveLaunchJava rejects Termux Java 17 on Paper 1_14_4 when Java 11 is not installed`() {
        val (resolver, _, cleanup) = newResolver("paper-legacy-termux")
        try {
            val cfg = McConfig(
                selectedJavaVendor = JavaVendor.Termux,
                selectedJavaVersion = com.mineserve.mobile.data.JavaVersion.Java17
            )
            val err = runCatching {
                resolver.resolveLaunchJava(cfg, ServerCore.Paper, "1.14.4")
            }.exceptionOrNull()
            assertTrue("未安装 Java 11 时应明确拒绝而非放行 Java 17", err is RuntimeException)
            assertTrue("报错应提示安装 Java 11：${err?.message}", err?.message?.contains("Java 11") == true)
        } finally {
            cleanup()
        }
    }

    @Test
    fun `resolveLaunchJava keeps Java 17 on Paper 1_16_5`() {
        val (resolver, _, cleanup) = newResolver("paper-1165-java17")
        try {
            val cfg = McConfig(
                selectedJavaVendor = JavaVendor.Fcl,
                selectedJavaVersion = com.mineserve.mobile.data.JavaVersion.Java17
            )
            val (effective, finalJava) = resolver.resolveLaunchJava(cfg, ServerCore.Paper, "1.16.5")
            assertEquals(com.mineserve.mobile.data.JavaVersion.Java17, effective)
            assertEquals(com.mineserve.mobile.data.JavaVersion.Java17, finalJava)
        } finally {
            cleanup()
        }
    }
}
