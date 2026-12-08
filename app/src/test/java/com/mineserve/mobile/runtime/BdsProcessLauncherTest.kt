package com.mineserve.mobile.runtime

import android.content.ContextWrapper
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.BdsContainerProfile
import com.mineserve.mobile.server.BdsSupport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
class BdsProcessLauncherTest {

    private fun testContext(rootDir: File) = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        private val files = File(rootDir, "files").apply { mkdirs() }
        private val cache = File(rootDir, "cache").apply { mkdirs() }
        override fun getFilesDir(): File = files
        override fun getCacheDir(): File = cache
        override fun getApplicationContext() = this
    }

    private fun buildLauncher(ctx: ContextWrapper): Pair<BdsProcessLauncher, RuntimePaths> {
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
        val launcher = BdsProcessLauncher(
            paths = paths,
            executor = executor,
            logger = logger,
            launchCommandBuilder = launchBuilder,
            prootManager = prootMgr,
            startManagedProcess = { error("not expected to spawn process") }
        )
        return launcher to paths
    }

    @Test
    fun `bds profile is fixed Jammy and probeBdsNetwork reports unready container`() {
        val tempRoot = kotlin.io.path.createTempDirectory("bds-launcher-test").toFile()
        try {
            val (launcher, paths) = buildLauncher(testContext(tempRoot))
            assertEquals(BdsContainerProfile, launcher.bdsContainerProfile())

            val output = runBlocking { launcher.probeBdsNetwork("demo") }
            assertTrue(output.any { it.contains("容器未就绪") })

            val serverDir = paths.ensureServerDir("demo")
            val logFile = File(serverDir, "logs/test.log").apply { parentFile?.mkdirs() }
            try {
                launcher.launchBds("demo", "1.21.0", serverDir, logFile) {}
                fail("Expected RuntimeException when bedrock_server is absent")
            } catch (e: RuntimeException) {
                assertTrue(e.message!!.contains(BdsSupport.ENTRY_NAME) || e.message!!.contains("BDS 主程序缺失"))
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
