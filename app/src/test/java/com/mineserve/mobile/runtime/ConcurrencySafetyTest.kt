package com.mineserve.mobile.runtime

import android.content.ContextWrapper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 并发原语与状态锁回归测试（覆盖 Batch 2 并发安全改造）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ConcurrencySafetyTest {

    private fun isolatedRuntime(name: String): Pair<TermuxRuntime, () -> Unit> {
        val tempFiles = kotlin.io.path.createTempDirectory("$name-files").toFile()
        val tempCache = kotlin.io.path.createTempDirectory("$name-cache").toFile()
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir(): File = tempFiles
            override fun getCacheDir(): File = tempCache
        }
        val runtime = TermuxRuntime(context)
        return runtime to {
            tempFiles.deleteRecursively()
            tempCache.deleteRecursively()
        }
    }

    @Test
    fun `beginStartRequest issues strictly distinct generations under concurrent contention`() {
        val (runtime, cleanup) = isolatedRuntime("gen-race")
        try {
            val threadCount = 8
            val perThread = 200
            val ready = CountDownLatch(threadCount)
            val go = CountDownLatch(1)
            val done = CountDownLatch(threadCount)
            val seen = ConcurrentHashMap.newKeySet<Long>()

            repeat(threadCount) {
                Thread {
                    ready.countDown()
                    go.await()
                    repeat(perThread) {
                        seen.add(runtime.beginStartRequest())
                    }
                    done.countDown()
                }.start()
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS))
            go.countDown()
            assertTrue(done.await(10, TimeUnit.SECONDS))

            assertEquals(threadCount * perThread, seen.size)
        } finally {
            cleanup()
        }
    }

    @Test
    fun `newer startGeneration or stop request invalidates older generation`() {
        val (runtime, cleanup) = isolatedRuntime("gen-cancel")
        try {
            val gen1 = runtime.beginStartRequest()
            assertFalse(runtime.isStartCancelled(gen1))

            val gen2 = runtime.beginStartRequest()
            assertTrue(runtime.isStartCancelled(gen1))
            assertFalse(runtime.isStartCancelled(gen2))

            runBlocking { runtime.stopMc() }
            assertTrue(runtime.isStartCancelled(gen2))
        } finally {
            cleanup()
        }
    }

    @Test
    fun `process queries are safe when no server is running`() {
        val (runtime, cleanup) = isolatedRuntime("proc-idle")
        try {
            assertFalse(runtime.isMcRunning())
            assertFalse(runtime.isMcRunningIn("survival"))
            runtime.sendCommand("list")
        } finally {
            cleanup()
        }
    }
}
