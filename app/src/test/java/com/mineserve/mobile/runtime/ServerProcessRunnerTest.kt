package com.mineserve.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ServerProcessRunnerTest {

    private fun echoLinesCommand(lines: Int): List<String> {
        val isWindows = System.getProperty("os.name").orEmpty().lowercase().contains("win")
        return if (isWindows) {
            listOf(
                "cmd",
                "/c",
                "for /L %i in (1,1,$lines) do @echo [INFO] soak-line-%i-0123456789abcdef0123456789abcdef"
            )
        } else {
            listOf(
                "/bin/sh",
                "-c",
                "i=1; while [ \$i -le $lines ]; do printf '[INFO] soak-line-%d-0123456789abcdef0123456789abcdef\\r\\n' \$i; i=\$((i+1)); done"
            )
        }
    }

    @Test
    fun `rotates console log file when maxLogBytes exceeded and preserves all emitted lines`() {
        val tempDir = kotlin.io.path.createTempDirectory("srv-runner-rot").toFile()
        try {
            val logFile = File(tempDir, "logs/mineserve-console.log").apply { parentFile?.mkdirs() }
            val lines = Collections.synchronizedList(ArrayList<String>())
            val rotations = AtomicInteger(0)
            val exitLatch = CountDownLatch(1)
            val totalLines = 80
            val maxBytes = 1024L

            ServerProcessRunner.startAndMonitor(
                ServerProcessRunner.LaunchRequest(
                    label = "test-rot",
                    command = echoLinesCommand(totalLines),
                    env = emptyMap(),
                    workingDir = tempDir,
                    logFile = logFile,
                    sessionLogLock = Any(),
                    maxLogBytes = maxBytes,
                    onLogRotated = { rotations.incrementAndGet() },
                    trackProcess = { _, _ -> },
                    clearIfCurrent = { true },
                    onRawBytes = { _, _ -> },
                    onLine = { line -> lines.add(line) },
                    onExit = { exitLatch.countDown() }
                )
            )

            assertTrue("process should exit within 10s", exitLatch.await(10, TimeUnit.SECONDS))
            assertEquals(totalLines, lines.size)
            assertTrue("first line stripped of CR", lines.first().startsWith("[INFO] soak-line-1-"))
            assertTrue("last line stripped of CR", lines.last().startsWith("[INFO] soak-line-$totalLines-"))
            assertTrue("expected at least one log rotation, got ${rotations.get()}", rotations.get() >= 1)

            val backup = File(logFile.parentFile, logFile.name + ".1")
            assertTrue("backup .1 file should exist", backup.isFile)
            assertTrue("active log file should stay bounded near maxLogBytes (was ${logFile.length()})", logFile.length() < maxBytes * 2)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
