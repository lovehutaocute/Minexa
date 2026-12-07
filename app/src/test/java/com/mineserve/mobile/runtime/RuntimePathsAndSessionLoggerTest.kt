package com.mineserve.mobile.runtime

import android.content.ContextWrapper
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.JvmFlavor
import com.mineserve.mobile.data.PhpVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RuntimePathsAndSessionLoggerTest {

    private fun testContext(rootDir: File) = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        private val files = File(rootDir, "files").apply { mkdirs() }
        private val cache = File(rootDir, "cache").apply { mkdirs() }
        override fun getFilesDir(): File = files
        override fun getCacheDir(): File = cache
        override fun getApplicationContext() = this
    }

    @Test
    fun `shellQuote escapes embedded single quotes cleanly`() {
        val tempRoot = kotlin.io.path.createTempDirectory("rt-paths").toFile()
        try {
            val ctx = testContext(tempRoot)
            val paths = RuntimePaths(ctx, BootstrapInstaller(ctx), FclJreInstaller(ctx))

            assertEquals("'plain/path'", paths.shellQuote("plain/path"))
            assertEquals("'it'\\''s a test'", paths.shellQuote("it's a test"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `phpRuntimeDirFor resolves under home runtimeDirName and javaCandidates excludes Java 8`() {
        val tempRoot = kotlin.io.path.createTempDirectory("rt-paths-dirs").toFile()
        try {
            val ctx = testContext(tempRoot)
            val installer = BootstrapInstaller(ctx)
            val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))

            val expectedPhp = File(installer.rootDir, "home/${PhpVersion.Default.runtimeDirName}")
            assertEquals(expectedPhp, paths.phpRuntimeDirFor(PhpVersion.Default))
            assertEquals(File(expectedPhp, "php"), paths.phpBinaryFor(PhpVersion.Default))
            assertTrue(paths.javaCandidates(JavaVersion.Java8).isEmpty())
            assertTrue(paths.javaCandidates(JavaVersion.Java21).isNotEmpty())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `install capture supports nested scopes and only outer scope returns lines`() {
        val tempRoot = kotlin.io.path.createTempDirectory("rt-logger-cap").toFile()
        try {
            val ctx = testContext(tempRoot)
            val installer = BootstrapInstaller(ctx)
            val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
            val executor = CommandExecutor(installer) { paths.bundledLibDir }
            val logger = RuntimeSessionLogger(paths, executor)

            logger.beginInstallCapture()
            logger.emitLog("[bootstrap] outer step")
            logger.beginInstallCapture()
            logger.emitLog("[java] inner step")

            assertTrue(logger.endInstallCapture().isEmpty())
            val captured = logger.endInstallCapture()
            assertEquals(listOf("[bootstrap] outer step", "[java] inner step"), captured)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `prepareMcLogFile and freezeLaunchSession isolate current run output`() {
        val tempRoot = kotlin.io.path.createTempDirectory("rt-logger-sess").toFile()
        try {
            val ctx = testContext(tempRoot)
            val installer = BootstrapInstaller(ctx)
            val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
            val executor = CommandExecutor(installer) { paths.bundledLibDir }
            val logger = RuntimeSessionLogger(paths, executor)

            val serverDir = File(tempRoot, "server-a").apply { mkdirs() }
            val logFile = logger.prepareMcLogFile(serverDir)
            assertTrue(logFile.isFile)

            logger.emitLog("[startMc] launching server")
            val session = logger.freezeLaunchSession()
            assertNotNull(session)
            assertTrue(session!!.isFrozen)

            logger.emitLog("[startMc] post-freeze line should not enter frozen slice")
            val slice = logger.readSessionLog(session)
            assertTrue(slice.contains("[startMc] launching server"))
            assertFalse(slice.contains("post-freeze line"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `jvm launch builder includes timezone and omits heaptagfix cleanly when native lib absent`() {
        val tempRoot = kotlin.io.path.createTempDirectory("rt-launch-builder").toFile()
        try {
            val ctx = testContext(tempRoot)
            val installer = BootstrapInstaller(ctx)
            val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
            val executor = CommandExecutor(installer) { paths.bundledLibDir }
            val logger = RuntimeSessionLogger(paths, executor)
            val builder = JvmLaunchCommandBuilder(paths, logger)

            val props = builder.baseJvmProperties(2048)
            assertTrue(props.contains("-Djava.awt.headless=true"))
            assertTrue(props.contains("-XX:MaxMetaspaceSize=2048m"))
            assertEquals(emptyList<String>(), builder.preloadLibs(JvmFlavor.PatchedJdk, JavaVendor.Fcl))
            assertNull(builder.heapTagLibPath())
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
