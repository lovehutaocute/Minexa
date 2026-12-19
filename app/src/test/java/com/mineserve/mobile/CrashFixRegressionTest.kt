package com.mineserve.mobile

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.ActivityOptionsCompat
import com.mineserve.mobile.server.tunnel.PlayitBackend
import com.mineserve.mobile.ui.components.SafeActivityResultLauncher
import com.mineserve.mobile.ui.components.launchSafely
import com.mineserve.mobile.ui.theme.PressScaleNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File

/**
 * 针对 Issue #6 与 v1.5.9 / v1.6.0 线上崩溃堆栈的回归测试：
 * 1. Issue #6：`s1004`（JVM 内存上限提示）各语言文案不再出现多余的 `%%`；
 * 2. Playit `Agent-Key` 含换行（粘贴 Docker Compose 片段）不再抛出 OkHttp Header `IllegalArgumentException`；
 * 3. `PressScaleNode` 在节点已解绑（无 owner）时收到 `onCancelPointerInput()` / `animateTo()` 不再抛
 *    `IllegalStateException: This node does not have an owner.`；
 * 4. 缺少 `DocumentsUI`（OPEN_DOCUMENT/CREATE_DOCUMENT）或 `com.android.vpndialogs` 时，
 *    `SafeActivityResultLauncher` 与 `launchSafely` 捕获 `ActivityNotFoundException` 并友好提示。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class CrashFixRegressionTest {

    @Test
    fun issue6_s1004HasSinglePercentAcrossAllLocales() {
        val ctx = RuntimeEnvironment.getApplication()
        val s1004 = ctx.getString(R.string.s1004)
        assertFalse("s1004 不应包含双百分号: $s1004", s1004.contains("%%"))
        assertTrue("s1004 应包含单百分号: $s1004", s1004.contains("%"))

        val resDir = File("src/main/res")
        listOf("values", "values-zh-rTW", "values-en", "values-de", "values-fa").forEach { dir ->
            val file = File(resDir, "$dir/strings.xml")
            if (file.isFile) {
                val line = file.readLines().firstOrNull { it.contains("""name="s1004"""") }
                assertTrue("$dir/strings.xml 缺少 s1004", line != null)
                assertFalse("$dir/strings.xml 的 s1004 不应含 %%: $line", line!!.contains("%%"))
            }
        }
    }

    @Test
    fun playitMultilineInvalidSecretDoesNotThrowHeaderException() {
        val ctx = RuntimeEnvironment.getApplication()
        val backend = PlayitBackend(ctx)
        val brokenYaml = "version: '3'\n\nservices:\n  playit:\n    image: ghcr.io/playit-cloud/playit-agent:2.1"
        assertNull(backend.fetchPlayitTunnels(brokenYaml))

        val composeWithKey = """
            version: '3'

            services:
              playit:
                image: ghcr.io/playit-cloud/playit-agent:2.1
                network_mode: host
                environment:
                - SECRET_KEY=5dfec4c319043b962962afac720005678c9705a09986579865166f4d7faff275
        """.trimIndent()
        assertEquals(
            "5dfec4c319043b962962afac720005678c9705a09986579865166f4d7faff275",
            PlayitBackend.normalizeSecretKey(composeWithKey)
        )
        assertEquals(
            "5dfec4c319043b962962afac720005678c9705a09986579865166f4d7faff275",
            PlayitBackend.sanitizeSecretInput(composeWithKey)
        )
        assertEquals("version: '3'", PlayitBackend.sanitizeSecretInput(brokenYaml))
        assertEquals("SECRET_KEY=", PlayitBackend.sanitizeSecretInput("SECRET_KEY="))
    }

    @Test
    fun pressScaleNodeDoesNotThrowWhenDetachedWithoutOwner() {
        val node = PressScaleNode(0.96f)
        // 未 attach 时 isAttached == false 且无 owner，直接触发取消或回弹动画绝不能抛
        // IllegalStateException("This node does not have an owner.")
        node.animateTo(0.96f)
        node.animateTo(1f)
        node.onCancelPointerInput()
    }

    @Test
    fun safeLauncherCatchesActivityNotFoundForFilePickerAndVpnDialog() {
        val ctx = RuntimeEnvironment.getApplication()
        ShadowToast.reset()

        val throwingDocLauncher = object : ActivityResultLauncher<Array<String>>() {
            override fun launch(input: Array<String>, options: ActivityOptionsCompat?) {
                throw ActivityNotFoundException("No Activity found to handle Intent { act=android.intent.action.OPEN_DOCUMENT }")
            }
            override fun unregister() {}
            override val contract: ActivityResultContract<Array<String>, *> = ActivityResultContracts.OpenDocument()
        }

        val safeDoc = SafeActivityResultLauncher(
            delegate = throwingDocLauncher,
            context = ctx,
            unavailableMessageRes = R.string.err_activity_not_found_file_picker,
            onUnavailableState = mutableStateOf(null)
        )
        assertFalse(safeDoc.launch(arrayOf("*/*")))
        assertEquals(ctx.getString(R.string.err_activity_not_found_file_picker), ShadowToast.getTextOfLatestToast())

        val throwingVpnLauncher = object : ActivityResultLauncher<Intent>() {
            override fun launch(input: Intent, options: ActivityOptionsCompat?) {
                throw ActivityNotFoundException("Unable to find explicit activity class {com.android.vpndialogs/com.android.vpndialogs.ConfirmDialog}")
            }
            override fun unregister() {}
            override val contract: ActivityResultContract<Intent, *> = ActivityResultContracts.StartActivityForResult()
        }

        var vpnCallbackFired = false
        val safeVpn = SafeActivityResultLauncher(
            delegate = throwingVpnLauncher,
            context = ctx,
            unavailableMessageRes = R.string.easytier_vpn_unavailable,
            onUnavailableState = mutableStateOf({ vpnCallbackFired = true })
        )
        assertFalse(safeVpn.launch(Intent()))
        assertTrue(vpnCallbackFired)

        assertFalse(throwingDocLauncher.launchSafely(ctx, arrayOf("*/*")))
    }
}
