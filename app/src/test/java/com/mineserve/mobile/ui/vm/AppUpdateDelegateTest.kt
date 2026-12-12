package com.mineserve.mobile.ui.vm

import com.mineserve.mobile.data.AppRelease
import com.mineserve.mobile.ui.McViewModel.UpdateUiState
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AppUpdateDelegateTest {

    @Test
    fun manualCheckPromotesInFlightAutoCheckInsteadOfIgnoringTap() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val gate = CompletableDeferred<AppRelease?>()
        val messages = mutableListOf<String>()
        val invocations = AtomicInteger(0)

        val delegate = AppUpdateDelegate(
            app = RuntimeEnvironment.getApplication(),
            scope = scope,
            reportMessage = { messages += it },
            currentVersion = "1.5.9",
            checkLatest = {
                invocations.incrementAndGet()
                gate.await()
            },
            notifyUpdate = {}
        )

        // 自动检测先启动（不弹「检查中」框）
        delegate.checkForUpdate(manual = false)
        assertEquals(UpdateUiState.Checking, delegate.updateState.value)
        assertFalse(delegate.updateDialogVisible.value)

        // 自动检测进行中，用户主动点击设置页「检查更新」：必须立刻显示弹窗且不重复发起请求
        delegate.checkForUpdate(manual = true)
        assertTrue(delegate.updateDialogVisible.value)

        gate.complete(null)
        scope.advanceUntilIdle()

        assertEquals(1, invocations.get())
        assertEquals(UpdateUiState.Idle, delegate.updateState.value)
        assertFalse(delegate.updateDialogVisible.value)
        assertTrue("升级为手动检查后，已是最新也应提示用户", messages.isNotEmpty())
    }

    @Test
    fun retryAutoCheckRecoversAfterColdStartFailureWithCooldown() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val clockMs = AtomicLong(1_000L)
        val online = AtomicBoolean(true)
        val attempt = AtomicInteger(0)
        val notified = mutableListOf<String>()

        val delegate = AppUpdateDelegate(
            app = RuntimeEnvironment.getApplication(),
            scope = scope,
            reportMessage = {},
            currentVersion = "1.5.9",
            checkLatest = {
                if (attempt.incrementAndGet() == 1) {
                    throw IllegalStateException("cold network hiccup")
                }
                AppRelease("1.6.0", "优化更新检测", listOf("https://example.com/1.6.0.apk"), "https://example.com/tag/v1.6.0")
            },
            isOnline = { online.get() },
            nowElapsedMs = { clockMs.get() },
            notifyUpdate = { notified += it.tag }
        )

        // 冷启动首次自动检测失败
        delegate.checkForUpdate(manual = false)
        scope.advanceUntilIdle()
        assertTrue(delegate.updateState.value is UpdateUiState.Failed)
        assertFalse(delegate.updateDialogVisible.value)

        // 冷却期内回前台不重复刷请求
        clockMs.addAndGet(5_000L)
        delegate.retryAutoCheckIfNeeded()
        scope.advanceUntilIdle()
        assertEquals(1, attempt.get())

        // 过冷却期但离线也不发请求
        clockMs.addAndGet(AppUpdateDelegate.AUTO_RETRY_COOLDOWN_MS + 1_000L)
        online.set(false)
        delegate.retryAutoCheckIfNeeded()
        scope.advanceUntilIdle()
        assertEquals(1, attempt.get())

        // 恢复联网后回前台自动补检成功并立即弹出新版本提示与通知
        online.set(true)
        delegate.retryAutoCheckIfNeeded()
        scope.advanceUntilIdle()

        assertEquals(2, attempt.get())
        assertTrue(delegate.updateState.value is UpdateUiState.Available)
        assertTrue(delegate.updateDialogVisible.value)
        assertEquals(listOf("1.6.0"), notified)
    }

    @Test
    fun showUpdateDialogTriggersCheckWhenIdleAfterProcessRestart() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val delegate = AppUpdateDelegate(
            app = RuntimeEnvironment.getApplication(),
            scope = scope,
            reportMessage = {},
            currentVersion = "1.5.9",
            checkLatest = {
                AppRelease("1.6.0", "新版本", listOf("https://example.com/1.6.0.apk"), "https://example.com/tag/v1.6.0")
            },
            notifyUpdate = {}
        )

        // 模拟点击更新通知时进程刚冷启（状态为 Idle）
        delegate.showUpdateDialog()
        assertTrue(delegate.updateDialogVisible.value)
        scope.advanceUntilIdle()

        val state = delegate.updateState.value
        assertTrue(state is UpdateUiState.Available)
        assertEquals("1.6.0", (state as UpdateUiState.Available).release.tag)
        assertTrue(delegate.updateDialogVisible.value)
    }
}
