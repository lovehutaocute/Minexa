package com.mineserve.mobile.server.tunnel

import android.content.ContextWrapper
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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
class PlayitBackendProcessIdentityTest {

    private class StubProcess : Process() {
        @Volatile var alive = true
        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun waitFor(): Int = 0
        override fun exitValue(): Int = 0
        override fun destroy() { alive = false }
        override fun isAlive(): Boolean = alive
    }

    @Test
    fun `releaseOwnedProcess ignores stale process after newer start replaces it`() {
        val tempRoot = kotlin.io.path.createTempDirectory("playit-id").toFile()
        try {
            val ctx = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
                private val files = File(tempRoot, "files").apply { mkdirs() }
                private val cache = File(tempRoot, "cache").apply { mkdirs() }
                override fun getFilesDir(): File = files
                override fun getCacheDir(): File = cache
            }
            val backend = PlayitBackend(ctx)
            val older = StubProcess()
            val newer = StubProcess()

            assertTrue(backend.trackProcess(older))
            assertSame(older, backend.process)

            assertTrue(backend.trackProcess(newer))
            assertSame(newer, backend.process)

            // 旧协程 finally 收尾时不应清空或误伤新进程
            assertFalse(backend.releaseOwnedProcess(older))
            assertSame(newer, backend.process)
            assertTrue(newer.isAlive)

            // 只有当前进程自己释放时才会清空登记
            assertTrue(backend.releaseOwnedProcess(newer))
            assertNull(backend.process)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
