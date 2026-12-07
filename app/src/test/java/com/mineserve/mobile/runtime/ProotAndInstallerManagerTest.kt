package com.mineserve.mobile.runtime

import android.content.ContextWrapper
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.LegacyJava8Distro
import com.mineserve.mobile.data.PhpVersion
import com.mineserve.mobile.data.ProotContainerProfile
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.data.ServerCore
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
class ProotAndInstallerManagerTest {

    private fun testContext(rootDir: File) = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        private val files = File(rootDir, "files").apply { mkdirs() }
        private val cache = File(rootDir, "cache").apply { mkdirs() }
        override fun getFilesDir(): File = files
        override fun getCacheDir(): File = cache
        override fun getApplicationContext() = this
    }

    private fun buildManagers(ctx: ContextWrapper): Pair<ProotContainerManager, JavaAndPhpInstaller> {
        val installer = BootstrapInstaller(ctx)
        val termuxInstaller = TermuxBootstrapInstaller(ctx)
        val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
        val executor = CommandExecutor(installer) { paths.bundledLibDir }
        val logger = RuntimeSessionLogger(paths, executor)
        val launchBuilder = JvmLaunchCommandBuilder(paths, logger)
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
        lateinit var installerMgr: JavaAndPhpInstaller
        lateinit var prootMgr: ProotContainerManager
        val trustStoreMgr = TrustStoreManager(
            paths = paths,
            logger = logger,
            preferredAptMirrorProvider = { installerMgr.preferredAptMirror },
            isReady = { installer.isReady() },
            installedJavaVersions = { installerMgr.installedJavaVersions() },
            repairLegacyJava8TrustStore = { _, steps -> TrustStoreRepair(false, "stub", steps) }
        )
        prootMgr = ProotContainerManager(
            paths = paths,
            executor = executor,
            logger = logger,
            trustStoreManager = trustStoreMgr,
            diagnostics = diagnostics,
            preferredAptMirrorProvider = { installerMgr.preferredAptMirror },
            isMcRunning = { false }
        )
        installerMgr = JavaAndPhpInstaller(
            paths = paths,
            termuxInstaller = termuxInstaller,
            executor = executor,
            logger = logger,
            launchCommandBuilder = launchBuilder,
            trustStoreManager = trustStoreMgr,
            prootManager = prootMgr,
            isReady = { installer.isReady() },
            isMcRunning = { false }
        )
        return prootMgr to installerMgr
    }

    @Test
    fun `prootContainerManager generates valid scripts and resolves profiles cleanly`() {
        val tempRoot = kotlin.io.path.createTempDirectory("proot-mgr").toFile()
        try {
            val ctx = testContext(tempRoot)
            val (prootMgr, _) = buildManagers(ctx)

            prootMgr.selectedProotDistro = ProotDistro.Jammy
            val legacy = prootMgr.resolveProotProfile(JavaVendor.Termux, JavaVersion.Java8)
            assertEquals(LegacyJava8Distro, legacy.distro)
            assertEquals(JavaVersion.Java8, legacy.version)

            val jammy21 = ProotContainerProfile(ProotDistro.Jammy, JavaVersion.Java21)
            val installScript = prootMgr.containerJavaInstallCommand(jammy21)
            assertTrue(installScript.contains(jammy21.aptPackage))
            assertTrue(installScript.contains("grep -q '21\\.'"))

            val uninstallScript = prootMgr.containerJavaUninstallCommand(jammy21)
            assertTrue(uninstallScript.contains("purge -y"))

            val emptyState = prootMgr.prootContainerState(ProotDistro.Jammy)
            assertFalse(emptyState.rootfsPresent)
            assertFalse(emptyState.shellUsable)
            assertEquals(0L, emptyState.sizeBytes)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `javaAndPhpInstaller detects installed runtimes and normalizes official mirror`() {
        val tempRoot = kotlin.io.path.createTempDirectory("inst-mgr").toFile()
        try {
            val ctx = testContext(tempRoot)
            val (_, installerMgr) = buildManagers(ctx)
            val paths = RuntimePaths(ctx, BootstrapInstaller(ctx), FclJreInstaller(ctx))

            installerMgr.setAptMirror(AptMirror.Official)
            assertEquals(AptMirror.Tuna, installerMgr.preferredAptMirror)

            assertTrue(installerMgr.needsFontRuntime(ServerCore.Forge))
            assertTrue(installerMgr.needsFontRuntime(ServerCore.NeoForge))
            assertFalse(installerMgr.needsFontRuntime(ServerCore.Paper))

            assertFalse(installerMgr.isPhpInstalled(PhpVersion.Default))
            val phpBin = paths.phpBinaryFor(PhpVersion.Default).apply {
                parentFile?.mkdirs()
                writeText("stub-php")
                setExecutable(true, false)
            }
            assertTrue(phpBin.isFile)
            assertTrue(installerMgr.installedPhpVersions().contains(PhpVersion.Default))

            val jli = File(paths.nativeRuntimeDir, "lib/jvm/${JavaVersion.Java21.directoryName}/lib/jli/libjli.so")
            jli.parentFile?.mkdirs()
            jli.writeText("stub-jli")
            assertTrue(installerMgr.isJavaInstalled(JavaVersion.Java21, JavaVendor.Termux))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
