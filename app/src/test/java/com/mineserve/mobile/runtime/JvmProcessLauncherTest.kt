package com.mineserve.mobile.runtime

import android.content.ContextWrapper
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.JvmFlavor
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class JvmProcessLauncherTest {

    private fun testContext(rootDir: File) = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        private val files = File(rootDir, "files").apply { mkdirs() }
        private val cache = File(rootDir, "cache").apply { mkdirs() }
        override fun getFilesDir(): File = files
        override fun getCacheDir(): File = cache
        override fun getApplicationContext() = this
    }

    private fun buildLauncher(ctx: ContextWrapper): Pair<JvmProcessLauncher, RuntimePaths> {
        val installer = BootstrapInstaller(ctx)
        val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
        val executor = CommandExecutor(installer) { paths.bundledLibDir }
        val logger = RuntimeSessionLogger(paths, executor)
        val launchBuilder = JvmLaunchCommandBuilder(paths, logger)
        val trustStoreMgr = TrustStoreManager(
            paths = paths,
            logger = logger,
            preferredAptMirrorProvider = { AptMirror.Tuna },
            isReady = { installer.isReady() },
            installedJavaVersions = { emptySet() },
            repairLegacyJava8TrustStore = { _, steps -> TrustStoreRepair(false, "stub", steps) }
        )
        val diagnostics = RuntimeDiagnosticsSampler(
            paths = paths,
            logger = logger,
            isInstallerReady = { installer.isReady() },
            isCommandInstalled = { false },
            processLock = Any(),
            mcProcessProvider = { null },
            mcPidProvider = { null },
            setMcPid = {},
            mcServerPidProvider = { null },
            setMcServerPid = {}
        )
        val prootMgr = ProotContainerManager(
            paths = paths,
            executor = executor,
            logger = logger,
            trustStoreManager = trustStoreMgr,
            diagnostics = diagnostics,
            preferredAptMirrorProvider = { AptMirror.Tuna },
            isMcRunning = { false }
        )
        val launcher = JvmProcessLauncher(
            paths = paths,
            executor = executor,
            logger = logger,
            launchCommandBuilder = launchBuilder,
            trustStoreManager = trustStoreMgr,
            prootManager = prootMgr,
            startManagedProcess = { error("not expected to spawn process") }
        )
        return launcher to paths
    }

    @Test
    fun `launchMc fails clearly when host Java or PRoot Java is not installed`() {
        val tempRoot = kotlin.io.path.createTempDirectory("jvm-launcher-test").toFile()
        try {
            val (launcher, paths) = buildLauncher(testContext(tempRoot))
            val serverDir = paths.ensureServerDir("world1")
            val logFile = File(serverDir, "logs/test.log").apply { parentFile?.mkdirs() }

            try {
                launcher.launchMc(
                    jarPath = "server.jar",
                    maxHeapMb = 1024,
                    javaVersion = JavaVersion.Java17,
                    serverDir = serverDir,
                    logFile = logFile,
                    onExit = {},
                    launchArgs = null,
                    appendNogui = true,
                    jvmFlavor = JvmFlavor.PatchedJdk,
                    javaVendor = JavaVendor.Termux
                )
                fail("Expected RuntimeException when Termux Java 17 is missing")
            } catch (e: RuntimeException) {
                assertTrue(e.message!!.contains("Java17"))
            }

            try {
                launcher.launchMc(
                    jarPath = "server.jar",
                    maxHeapMb = 1024,
                    javaVersion = JavaVersion.Java17,
                    serverDir = serverDir,
                    logFile = logFile,
                    onExit = {},
                    launchArgs = null,
                    appendNogui = true,
                    jvmFlavor = JvmFlavor.PatchedJdk,
                    javaVendor = JavaVendor.Proot
                )
                fail("Expected RuntimeException when PRoot Java 17 container is not ready")
            } catch (e: RuntimeException) {
                assertTrue(e.message!!.contains("runtime is not ready"))
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
