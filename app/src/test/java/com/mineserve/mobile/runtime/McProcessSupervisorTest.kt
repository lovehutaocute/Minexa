package com.mineserve.mobile.runtime

import android.content.ContextWrapper
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.BdsContainerProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class McProcessSupervisorTest {

    private fun testContext(rootDir: File) = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        private val files = File(rootDir, "files").apply { mkdirs() }
        private val cache = File(rootDir, "cache").apply { mkdirs() }
        override fun getFilesDir(): File = files
        override fun getCacheDir(): File = cache
        override fun getApplicationContext() = this
    }

    private class FakeProcess(var alive: Boolean = true) : Process() {
        val stdinCapture = ByteArrayOutputStream()
        override fun getOutputStream(): OutputStream = stdinCapture
        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun waitFor(): Int = 0
        override fun exitValue(): Int = 0
        override fun destroy() { alive = false }
        override fun isAlive(): Boolean = alive
    }

    private fun buildSupervisor(ctx: ContextWrapper): Pair<McProcessSupervisor, RuntimePaths> {
        val installer = BootstrapInstaller(ctx)
        val termuxInstaller = TermuxBootstrapInstaller(ctx)
        val paths = RuntimePaths(ctx, installer, FclJreInstaller(ctx))
        val executor = CommandExecutor(installer) { paths.bundledLibDir }
        val logger = RuntimeSessionLogger(paths, executor)
        val launchBuilder = JvmLaunchCommandBuilder(paths, logger)
        val lock = Any()
        lateinit var supervisor: McProcessSupervisor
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
            processLock = lock,
            mcProcessProvider = { supervisor.mcProcess },
            mcPidProvider = { supervisor.mcPid },
            setMcPid = { supervisor.mcPid = it },
            mcServerPidProvider = { supervisor.mcServerPid },
            setMcServerPid = { supervisor.mcServerPid = it }
        )
        val prootMgr = ProotContainerManager(
            paths = paths,
            executor = executor,
            logger = logger,
            trustStoreManager = trustStoreMgr,
            diagnostics = diagnostics,
            preferredAptMirrorProvider = { AptMirror.Tuna },
            isMcRunning = { supervisor.isMcRunning() }
        )
        supervisor = McProcessSupervisor(
            paths = paths,
            termuxInstaller = termuxInstaller,
            executor = executor,
            logger = logger,
            launchCommandBuilder = launchBuilder,
            trustStoreManager = trustStoreMgr,
            diagnostics = diagnostics,
            prootManager = prootMgr,
            mcProcessLock = lock
        )
        return supervisor to paths
    }

    @Test
    fun `start generation and user stop flags cancel older starts cleanly`() {
        val tempRoot = kotlin.io.path.createTempDirectory("proc-sup-gen").toFile()
        try {
            val (supervisor, _) = buildSupervisor(testContext(tempRoot))

            val gen1 = supervisor.beginStartRequest()
            assertFalse(supervisor.isStartCancelled(gen1))
            assertEquals(0L, supervisor.lastUserStopRequestAtMs)

            supervisor.markUserStopRequested()
            assertTrue(supervisor.lastUserStopRequestAtMs > 0L)
            assertTrue(supervisor.isStartCancelled(gen1))

            val gen2 = supervisor.beginStartRequest()
            assertEquals(0L, supervisor.lastUserStopRequestAtMs)
            assertTrue(supervisor.isStartCancelled(gen1))
            assertFalse(supervisor.isStartCancelled(gen2))

            supervisor.markStartInFlight()
            assertTrue(supervisor.isStartupPending())
            supervisor.clearStartInFlight()
            assertTrue(supervisor.isStartupPending())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `trackMcProcess enforces identity guard and multi-instance reuse isolation`() {
        val tempRoot = kotlin.io.path.createTempDirectory("proc-sup-track").toFile()
        try {
            val (supervisor, paths) = buildSupervisor(testContext(tempRoot))
            val alphaDir = paths.ensureServerDir("alpha")
            val procA = FakeProcess(alive = true)
            val procB = FakeProcess(alive = true)

            supervisor.trackMcProcess(procA, alphaDir)
            assertTrue(supervisor.isMcRunning())
            assertTrue(supervisor.isMcRunningIn("alpha"))
            assertFalse(supervisor.isMcRunningIn("beta"))

            supervisor.sendCommand("/say hello")
            assertEquals("say hello\n", procA.stdinCapture.toString(Charsets.UTF_8.name()))

            assertSame(procA, supervisor.reuseLiveMcProcess("alpha"))
            try {
                supervisor.reuseLiveMcProcess("beta")
                fail("Expected IllegalStateException when reusing process from another instance")
            } catch (e: IllegalStateException) {
                assertTrue(e.message!!.contains("alpha"))
                assertTrue(e.message!!.contains("beta"))
            }

            assertFalse(supervisor.clearMcProcessIfCurrent(procB))
            assertTrue(supervisor.isMcRunning())

            assertTrue(supervisor.clearMcProcessIfCurrent(procA))
            assertFalse(supervisor.isMcRunning())
            assertNull(supervisor.reuseLiveMcProcess("alpha"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `bds profile is fixed and stopMcGraceful succeeds immediately when idle`() {
        val tempRoot = kotlin.io.path.createTempDirectory("proc-sup-idle").toFile()
        try {
            val (supervisor, _) = buildSupervisor(testContext(tempRoot))
            assertEquals(BdsContainerProfile, supervisor.bdsContainerProfile())
            val stopped = runBlocking { supervisor.stopMcGraceful(100L) }
            assertTrue(stopped)
            assertTrue(supervisor.lastUserStopRequestAtMs > 0L)
            assertFalse(supervisor.isMcRunning())
            assertFalse(supervisor.sendMcRawBytes(byteArrayOf(0x03)))
            assertFalse(supervisor.sendMcRawBytes(ByteArray(0)))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `sendMcRawBytes and stopMcGraceful operate on snapshotted process cleanly`() {
        val tempRoot = kotlin.io.path.createTempDirectory("proc-sup-stop").toFile()
        try {
            val (supervisor, paths) = buildSupervisor(testContext(tempRoot))
            val alphaDir = paths.ensureServerDir("alpha")
            val proc = object : Process() {
                @Volatile var alive = true
                val stdinCapture = ByteArrayOutputStream()
                private val wrapper = object : OutputStream() {
                    override fun write(b: Int) { stdinCapture.write(b) }
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        stdinCapture.write(b, off, len)
                        if (stdinCapture.toString(Charsets.UTF_8.name()).contains("stop\n")) {
                            alive = false
                        }
                    }
                }
                override fun getOutputStream(): OutputStream = wrapper
                override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
                override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
                override fun waitFor(): Int = 0
                override fun exitValue(): Int = 0
                override fun destroy() { alive = false }
                override fun isAlive(): Boolean = alive
            }

            supervisor.trackMcProcess(proc, alphaDir)
            assertTrue(supervisor.sendMcRawBytes("hi".toByteArray()))
            assertEquals("hi", proc.stdinCapture.toString(Charsets.UTF_8.name()))

            val stopped = runBlocking { supervisor.stopMcGraceful(500L) }
            assertTrue(stopped)
            assertFalse(supervisor.isMcRunning())
            assertTrue(proc.stdinCapture.toString(Charsets.UTF_8.name()).endsWith("stop\n"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
