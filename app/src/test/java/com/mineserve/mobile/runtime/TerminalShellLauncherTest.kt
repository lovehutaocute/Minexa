package com.mineserve.mobile.runtime

import android.content.ContextWrapper
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.ui.TerminalContainer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TerminalShellLauncherTest {

    private fun testContext(rootDir: File) = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        private val files = File(rootDir, "files").apply { mkdirs() }
        private val cache = File(rootDir, "cache").apply { mkdirs() }
        override fun getFilesDir(): File = files
        override fun getCacheDir(): File = cache
        override fun getApplicationContext() = this
    }

    private fun buildLauncher(ctx: ContextWrapper): TerminalShellLauncher {
        val installer = BootstrapInstaller(ctx)
        val termuxInstaller = TermuxBootstrapInstaller(ctx)
        val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
        val executor = CommandExecutor(installer) { paths.bundledLibDir }
        val logger = RuntimeSessionLogger(paths, executor)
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
        return TerminalShellLauncher(paths, termuxInstaller, executor, prootMgr)
    }

    @Test
    fun `execContainerCommand reports missing termux or proot container cleanly`() {
        val tempRoot = kotlin.io.path.createTempDirectory("term-shell-test").toFile()
        try {
            val launcher = buildLauncher(testContext(tempRoot))

            val termuxLines = mutableListOf<String>()
            val termuxCode = launcher.execContainerCommand(TerminalContainer.Termux, "echo hi") {
                termuxLines += it
            }
            assertEquals(127, termuxCode)
            assertTrue(termuxLines.any { it.contains("Termux") })

            val prootLines = mutableListOf<String>()
            val prootCode = launcher.execContainerCommand(
                TerminalContainer.Proot(ProotDistro.Jammy),
                "echo hi"
            ) {
                prootLines += it
            }
            assertEquals(126, prootCode)
            assertTrue(prootLines.any { it.contains("容器") })
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
