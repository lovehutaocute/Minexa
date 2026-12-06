package com.mineserve.mobile.ui.vm

import android.content.ContextWrapper
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.runtime.TermuxEnvState
import com.mineserve.mobile.runtime.TermuxRuntime
import com.mineserve.mobile.ui.TerminalContainer
import com.mineserve.mobile.ui.TerminalSessionType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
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
class TerminalSessionsDelegateTest {

    @Test
    fun `creates switches and closes independent container sessions`() {
        val tempFilesDir = kotlin.io.path.createTempDirectory("term-sess-test").toFile()
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir(): File = tempFilesDir
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val runtime = TermuxRuntime(context)
            val isBootstrapped = MutableStateFlow(true)
            val termuxEnvState = MutableStateFlow(TermuxEnvState(installed = false))
            val delegate = TerminalSessionsDelegate(
                app = context,
                scope = scope,
                termuxRuntime = runtime,
                isBootstrapped = isBootstrapped,
                termuxEnvState = termuxEnvState,
                isUiVisible = { true },
                maxLogLines = 200,
                logFlushMs = 100L,
                idleLogFlushMs = 500L
            )

            // 初始包含 MC 控制台与 原生终端 1
            val initial = delegate.terminalSessions.value
            assertEquals(2, initial.size)
            assertEquals(TerminalSessionType.Minecraft, initial[0].type)
            assertEquals(TerminalContainer.Native, initial[1].container)

            // 添加 Termux、PRoot Focal、PRoot Jammy 会话并验证切换
            delegate.createTerminalSession(TerminalContainer.Termux)
            val termuxSession = delegate.terminalSessions.value.last()
            assertEquals(TerminalContainer.Termux, termuxSession.container)
            assertEquals(termuxSession.id, delegate.activeTerminalSessionId.value)

            delegate.createTerminalSession(TerminalContainer.Proot(ProotDistro.Focal))
            val focalSession = delegate.terminalSessions.value.last()
            assertEquals(TerminalContainer.Proot(ProotDistro.Focal), focalSession.container)
            assertEquals(focalSession.id, delegate.activeTerminalSessionId.value)

            delegate.createTerminalSession(TerminalContainer.Proot(ProotDistro.Jammy))
            val jammySession = delegate.terminalSessions.value.last()
            assertEquals(5, delegate.terminalSessions.value.size)

            // MC 控制台不可关闭
            delegate.closeTerminalSession("minecraft")
            assertTrue(delegate.terminalSessions.value.any { it.id == "minecraft" })

            // 按容器精确回收只关闭 Termux 会话，保留 Native 与 PRoot
            delegate.closeSessionsFor(TerminalContainer.Termux)
            val remainingAfterTermuxClose = delegate.terminalSessions.value
            assertFalse(remainingAfterTermuxClose.any { it.container == TerminalContainer.Termux })
            assertTrue(remainingAfterTermuxClose.any { it.id == focalSession.id })
            assertTrue(remainingAfterTermuxClose.any { it.id == jammySession.id })

            // 关闭剩余容器会话直到只剩 MC 控制台，不会强行重建
            delegate.closeTerminalSession(jammySession.id)
            delegate.closeTerminalSession(focalSession.id)
            delegate.closeTerminalSession("native-1")
            assertEquals(listOf("minecraft"), delegate.terminalSessions.value.map { it.id })
            assertEquals("minecraft", delegate.activeTerminalSessionId.value)

            // Termux 状态变更联动容器可用性列表
            termuxEnvState.value = TermuxEnvState(installed = true)
            val termuxReady = delegate.terminalContainers.value
                .first { it.container == TerminalContainer.Termux }
                .ready
            assertTrue(termuxReady)
        } finally {
            scope.cancel()
            tempFilesDir.deleteRecursively()
        }
    }
}
