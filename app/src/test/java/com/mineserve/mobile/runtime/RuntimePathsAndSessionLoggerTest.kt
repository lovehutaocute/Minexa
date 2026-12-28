package com.mineserve.mobile.runtime

import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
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

    private fun testContext(rootDir: File, nativeLibDir: File? = null) = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        private val files = File(rootDir, "files").apply { mkdirs() }
        private val cache = File(rootDir, "cache").apply { mkdirs() }
        override fun getFilesDir(): File = files
        override fun getCacheDir(): File = cache
        override fun getApplicationContext() = this
        override fun getApplicationInfo(): ApplicationInfo = ApplicationInfo(super.getApplicationInfo()).apply {
            if (nativeLibDir != null) {
                nativeLibraryDir = nativeLibDir.absolutePath
            }
        }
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
    fun `prepareMcLogFile rotates oversized console log and onConsoleLogRotated resets active session offset`() {
        val tempRoot = kotlin.io.path.createTempDirectory("rt-logger-rotate").toFile()
        try {
            val ctx = testContext(tempRoot)
            val installer = BootstrapInstaller(ctx)
            val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
            val executor = CommandExecutor(installer) { paths.bundledLibDir }
            val logger = RuntimeSessionLogger(paths, executor)

            val serverDir = File(tempRoot, "server-rot").apply { mkdirs() }
            val existingLog = File(serverDir, RuntimePaths.MC_CONSOLE_LOG_NAME).apply {
                parentFile?.mkdirs()
                java.io.RandomAccessFile(this, "rw").use { raf ->
                    raf.setLength(RuntimeSessionLogger.CONSOLE_LOG_MAX_BYTES + 1024L)
                }
            }

            val prepared = logger.prepareMcLogFile(serverDir)
            assertEquals(existingLog, prepared)
            assertEquals(0L, prepared.length())
            assertEquals(0L, logger.lastMcLogStartOffset)
            val backup = File(prepared.parentFile, prepared.name + ".1")
            assertTrue(backup.isFile)
            assertTrue(backup.length() > RuntimeSessionLogger.CONSOLE_LOG_MAX_BYTES)

            // Simulate mid-run rotation after writing initial content
            logger.emitLog("[startMc] before rotation")
            val session = logger.currentLaunchSession()!!
            val beforeBytes = prepared.length()
            assertTrue(beforeBytes > 0L)
            prepared.writeText("")
            logger.onConsoleLogRotated(prepared)
            assertEquals(0L, session.startOffset)
            assertEquals(0L, logger.lastMcLogStartOffset)

            logger.emitLog("[startMc] after rotation")
            val slice = logger.readSessionLog(session)
            assertTrue(slice.contains("[startMc] after rotation"))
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
            assertEquals(emptyMap<String, String>(), builder.buildHostFclJvmEnv(JvmFlavor.PatchedJdk))
            assertNull(builder.heapTagLibPath())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `fcl host jvm env injects heaptagfix via LD_PRELOAD when library exists`() {
        val tempRoot = kotlin.io.path.createTempDirectory("rt-fcl-heaptag").toFile()
        try {
            val nativeLibDir = File(tempRoot, "nativeLibs").apply { mkdirs() }
            val heapTagLib = File(nativeLibDir, NativeLibraryBundler.HEAP_TAG_FIX_LIB).apply {
                writeBytes(byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))
            }
            val ctx = testContext(tempRoot, nativeLibDir)
            val installer = BootstrapInstaller(ctx)
            val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
            val executor = CommandExecutor(installer) { paths.bundledLibDir }
            val logger = RuntimeSessionLogger(paths, executor)
            val builder = JvmLaunchCommandBuilder(paths, logger)

            val env = builder.buildHostFclJvmEnv(JvmFlavor.PatchedJdk)
            assertEquals(heapTagLib.absolutePath, env["LD_PRELOAD"])
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `prepareCleanServerTmpDir clears stale native temp libs in private storage`() {
        val tempRoot = kotlin.io.path.createTempDirectory("rt-jvm-tmp-clean").toFile()
        try {
            val ctx = testContext(tempRoot)
            val installer = BootstrapInstaller(ctx)
            val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
            val serverDir = File(tempRoot, "server-pvp").apply { mkdirs() }

            val tmpDir = paths.serverTmpDirFor(serverDir).apply { mkdirs() }
            val staleSo = File(tmpDir, "sqlite-3.49.1.0-old-libsqlitejdbc.so").apply { writeText("stale") }
            assertTrue(staleSo.isFile)

            val cleaned = paths.prepareCleanServerTmpDir(serverDir)
            assertTrue(cleaned.isDirectory)
            assertFalse(staleSo.exists())
            assertTrue(cleaned.listFiles().orEmpty().isEmpty())
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
