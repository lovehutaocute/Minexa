package com.mineserve.mobile.runtime

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import com.mineserve.mobile.data.JavaVersion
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
class JvmLaunchCommandBuilderTest {

    private fun testBuilder(tempRoot: File): JvmLaunchCommandBuilder {
        val filesDir = File(tempRoot, "files").apply { mkdirs() }
        val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
        val ctx: Context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir(): File = filesDir
            override fun getCacheDir(): File = cacheDir
            override fun getApplicationContext(): Context = this
            override fun getApplicationInfo(): ApplicationInfo = ApplicationInfo(super.getApplicationInfo()).apply {
                nativeLibraryDir = ""
            }
        }
        val installer = BootstrapInstaller(ctx)
        val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
        val executor = CommandExecutor(installer) { paths.bundledLibDir }
        val logger = RuntimeSessionLogger(paths, executor)
        return JvmLaunchCommandBuilder(paths, logger)
    }

    @Test
    fun `java 25 enables compact object headers when optimizations are on`() {
        val active = activeMobileJvmOptimizations(
            javaVersion = JavaVersion.Java25,
            sdkInt = 35,
            enabled = true
        )
        assertEquals(listOf(MobileJvmOptimization.CompactObjectHeaders), active)
    }

    @Test
    fun `java 21 does not enable compact object headers`() {
        val active = activeMobileJvmOptimizations(
            javaVersion = JavaVersion.Java21,
            sdkInt = 35,
            enabled = true
        )
        assertTrue(active.isEmpty())
    }

    @Test
    fun `android below 14 enables disable zip memory mapping`() {
        val active = activeMobileJvmOptimizations(
            javaVersion = JavaVersion.Java17,
            sdkInt = 33,
            enabled = true
        )
        assertEquals(listOf(MobileJvmOptimization.DisableZipMmap), active)
    }

    @Test
    fun `java 25 on android 13 enables both mobile optimizations`() {
        val active = activeMobileJvmOptimizations(
            javaVersion = JavaVersion.Java25,
            sdkInt = 33,
            enabled = true
        )
        assertEquals(
            listOf(
                MobileJvmOptimization.CompactObjectHeaders,
                MobileJvmOptimization.DisableZipMmap
            ),
            active
        )
    }

    @Test
    fun `disabling toggle suppresses all mobile jvm optimizations`() {
        val active = activeMobileJvmOptimizations(
            javaVersion = JavaVersion.Java25,
            sdkInt = 31,
            enabled = false
        )
        assertTrue(active.isEmpty())
    }

    @Test
    fun `explicit user flags suppress conflicting auto injected properties`() {
        val active = activeMobileJvmOptimizations(
            javaVersion = JavaVersion.Java25,
            sdkInt = 31,
            enabled = true,
            userLaunchArgs = "-XX:-UseCompactObjectHeaders -Dsun.zip.disableMemoryMapping=false -jar server.jar"
        )
        assertTrue(active.isEmpty())
    }

    @Test
    fun `baseJvmProperties injects expected arguments for java 25 and android 13`() {
        val tempRoot = kotlin.io.path.createTempDirectory("jvm-opt-test").toFile()
        try {
            val builder = testBuilder(tempRoot)
            val props = builder.baseJvmProperties(
                maxHeapMb = 2048,
                javaVersion = JavaVersion.Java25,
                sdkInt = 33,
                mobileOptimizationsEnabled = true
            )
            assertTrue(props.contains("-XX:+UseCompactObjectHeaders"))
            assertTrue(props.contains("-Dsun.zip.disableMemoryMapping=true"))

            val disabledProps = builder.baseJvmProperties(
                maxHeapMb = 2048,
                javaVersion = JavaVersion.Java25,
                sdkInt = 33,
                mobileOptimizationsEnabled = false
            )
            assertFalse(disabledProps.contains("-XX:+UseCompactObjectHeaders"))
            assertFalse(disabledProps.contains("-Dsun.zip.disableMemoryMapping=true"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
