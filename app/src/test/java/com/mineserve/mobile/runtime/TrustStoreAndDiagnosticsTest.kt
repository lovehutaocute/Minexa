package com.mineserve.mobile.runtime

import android.content.ContextWrapper
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import kotlinx.coroutines.runBlocking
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
class TrustStoreAndDiagnosticsTest {

    private fun testContext(rootDir: File) = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        private val files = File(rootDir, "files").apply { mkdirs() }
        private val cache = File(rootDir, "cache").apply { mkdirs() }
        override fun getFilesDir(): File = files
        override fun getCacheDir(): File = cache
        override fun getApplicationContext() = this
    }

    @Test
    fun `trustStoreDecision returns empty args with reason for Java 8 and missing JDK`() {
        val tempRoot = kotlin.io.path.createTempDirectory("ts-mgr").toFile()
        try {
            val ctx = testContext(tempRoot)
            val installer = BootstrapInstaller(ctx)
            val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
            val logger = RuntimeSessionLogger(paths, CommandExecutor(installer) { paths.bundledLibDir })
            val manager = TrustStoreManager(
                paths = paths,
                logger = logger,
                preferredAptMirrorProvider = { AptMirror.Tuna },
                isReady = { false },
                installedJavaVersions = { emptySet() },
                repairLegacyJava8TrustStore = { _, steps -> TrustStoreRepair(false, "unused", steps) }
            )

            assertNull(manager.cacertsFile(JavaVersion.Java8))
            val java8Decision = manager.javaTrustStoreDecision(JavaVersion.Java8)
            assertFalse(java8Decision.injected)
            assertTrue(java8Decision.note.contains("Java 8"))

            val fclRepair = runBlocking {
                manager.repairTrustStore(JavaVersion.Java21, JavaVendor.Fcl)
            }
            assertFalse(fclRepair.ok)
            assertTrue(fclRepair.summary.contains("Pojav JRE"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `cacertsFile locates native runtime cacerts directory when present`() {
        val tempRoot = kotlin.io.path.createTempDirectory("ts-cacerts").toFile()
        try {
            val ctx = testContext(tempRoot)
            val installer = BootstrapInstaller(ctx)
            val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
            val logger = RuntimeSessionLogger(paths, CommandExecutor(installer) { paths.bundledLibDir })
            val manager = TrustStoreManager(
                paths = paths,
                logger = logger,
                preferredAptMirrorProvider = { AptMirror.Tuna },
                isReady = { true },
                installedJavaVersions = { setOf(JavaVersion.Java21) },
                repairLegacyJava8TrustStore = { _, steps -> TrustStoreRepair(false, "unused", steps) }
            )

            val jdkDir = File(paths.nativeRuntimeDir, "lib/jvm/${JavaVersion.Java21.directoryName}")
            val cacerts = File(jdkDir, "lib/security/cacerts").apply {
                parentFile?.mkdirs()
                writeText("stub")
            }
            assertEquals(cacerts, manager.cacertsFile(JavaVersion.Java21))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `diagnostics sampler computes proc stat deltas and formats command diagnostics`() {
        val tempRoot = kotlin.io.path.createTempDirectory("rt-diag").toFile()
        try {
            val ctx = testContext(tempRoot)
            val installer = BootstrapInstaller(ctx)
            val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
            val logger = RuntimeSessionLogger(paths, CommandExecutor(installer) { paths.bundledLibDir })
            val sampler = RuntimeDiagnosticsSampler(
                paths = paths,
                logger = logger,
                isInstallerReady = { false },
                isCommandInstalled = { it == "java" },
                processLock = Any(),
                mcProcessProvider = { null },
                mcPidProvider = { null },
                setMcPid = {},
                mcServerPidProvider = { null },
                setMcServerPid = {}
            )

            assertNull(sampler.sampleProcStatLine("cpu  100 0 100 800 0 0 0 0 0 0"))
            val second = sampler.sampleProcStatLine("cpu  150 0 150 900 0 0 0 0 0 0")
            assertNotNull(second)
            assertEquals(50, second)

            val diag = sampler.diagnoseCommand("java -version")
            assertTrue(diag.contains("[诊断]"))
            assertTrue(diag.contains("命令 java 可用: true"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `deviceCpuPercent caches proc stat unavailability after first miss and still reads when available`() {
        val tempRoot = kotlin.io.path.createTempDirectory("rt-diag-procstat").toFile()
        try {
            val ctx = testContext(tempRoot)
            val installer = BootstrapInstaller(ctx)
            val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
            val logger = RuntimeSessionLogger(paths, CommandExecutor(installer) { paths.bundledLibDir })

            fun newSampler() = RuntimeDiagnosticsSampler(
                paths = paths,
                logger = logger,
                isInstallerReady = { false },
                isCommandInstalled = { false },
                processLock = Any(),
                mcProcessProvider = { null },
                mcPidProvider = { null },
                setMcPid = {},
                mcServerPidProvider = { null },
                setMcServerPid = {}
            )

            // 1. Missing /proc/stat sets procStatUnavailable = true so subsequent calls skip /proc/stat
            val deniedSampler = newSampler()
            val missingStat = File(tempRoot, "no_such_proc_stat")
            deniedSampler.procStatFile = missingStat
            assertFalse(deniedSampler.procStatUnavailable)
            deniedSampler.deviceCpuPercent()
            assertTrue(deniedSampler.procStatUnavailable)

            // Even if file appears later, cached denial prevents re-probing /proc/stat
            missingStat.writeText("cpu  100 0 100 800 0 0 0 0 0 0\n")
            deniedSampler.deviceCpuPercent()
            assertTrue(deniedSampler.procStatUnavailable)

            // 2. Readable /proc/stat stays enabled across first baseline tick and returns delta on second tick
            val okSampler = newSampler()
            val readableStat = File(tempRoot, "readable_proc_stat").apply {
                writeText("cpu  100 0 100 800 0 0 0 0 0 0\n")
            }
            okSampler.procStatFile = readableStat
            okSampler.deviceCpuPercent()
            assertFalse(okSampler.procStatUnavailable)
            readableStat.writeText("cpu  150 0 150 900 0 0 0 0 0 0\n")
            assertEquals(50, okSampler.deviceCpuPercent())
            assertFalse(okSampler.procStatUnavailable)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
