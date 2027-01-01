package com.mineserve.mobile.data.skin

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 验证外观设置（自定义颜色、卡片不透明度、自定义背景图、提取背景色调、毛玻璃开关、导出当前外观为主题包）
 * 真正生效并在应用重启（新建 SkinRepository 实例）后完整保留。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppearancePersistenceTest {

    private val context = org.robolectric.RuntimeEnvironment.getApplication()

    private fun newDataStore(file: File, scope: CoroutineScope) =
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })

    private fun createSampleWallpaper(file: File) {
        val bmp = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(android.graphics.Color.rgb(34, 139, 120))
        val paint = android.graphics.Paint().apply { color = android.graphics.Color.rgb(225, 112, 85) }
        canvas.drawRect(0f, 110f, 120f, 160f, paint)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    @Test
    fun `颜色与卡片透明度与毛玻璃与背景设置在重启后完整保留`() = runBlocking {
        val dsFile = File(context.cacheDir, "appearance-persist-${System.nanoTime()}.preferences_pb")
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val installer = SkinInstaller(context)
        val repo1 = SkinRepository(context, installer, newDataStore(dsFile, scope1))

        repo1.bootstrap()
        assertEquals("", repo1.state.value.activeId)
        assertFalse(repo1.state.value.glassEnabled)

        // 设置自定义颜色、卡片不透明度与毛玻璃开关
        val customPrimary = 0xFF2E8B57.toInt()
        val customSurface = 0xFFFDFBF7.toInt()
        repo1.setColor(AppearanceColorRole.Primary, customPrimary)
        repo1.setColor(AppearanceColorRole.Surface, customSurface)
        repo1.setCardAlpha(0.72f)
        repo1.setGlass(true)

        // 设置自定义背景图并提取背景色调
        val wallpaper = File(context.cacheDir, "wallpaper-${System.nanoTime()}.png")
        createSampleWallpaper(wallpaper)
        val bgResult = repo1.saveNormalizedBackdrop(wallpaper)
        assertTrue("保存背景图失败: $bgResult", bgResult.isSuccess)
        assertTrue(repo1.state.value.appearance.hasCustomBackdrop)
        assertNotNull(repo1.state.value.customBackdrop)
        assertNotNull(repo1.state.value.customBlurredBackdrop)

        val extractResult = repo1.extractAndApplyBackdropColors()
        assertTrue("提取色调失败: $extractResult", extractResult.isSuccess)
        val extracted = extractResult.getOrThrow()
        assertEquals(extracted.primary, repo1.state.value.appearance.primaryColor)
        assertEquals(extracted.secondary, repo1.state.value.appearance.secondaryColor)
        assertEquals(extracted.tertiary, repo1.state.value.appearance.tertiaryColor)

        // 导出当前外观为标准 v2 .mctheme 并验证可重新安装
        val exported = File(context.cacheDir, "exported-current-${System.nanoTime()}.mctheme")
        exported.outputStream().use { repo1.exportCurrentAppearance(name = "My Theme", out = it) }
        val importRes = installer.installStream(exported.inputStream())
        assertTrue("导出的主题包应能通过 v2 校验：$importRes", importRes is SkinInstaller.Result.Ok)

        // 等待旧 DataStore 作用域彻底释放文件句柄，模拟进程重启后新建实例重新读取同一磁盘文件
        scope1.coroutineContext[Job]?.cancelAndJoin()

        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val repo2 = SkinRepository(context, installer, newDataStore(dsFile, scope2))
            repo2.bootstrap()
            assertEquals(extracted.primary, repo2.state.value.appearance.primaryColor)
            assertEquals(extracted.secondary, repo2.state.value.appearance.secondaryColor)
            assertEquals(extracted.tertiary, repo2.state.value.appearance.tertiaryColor)
            assertEquals(customSurface, repo2.state.value.appearance.surfaceColor)
            assertEquals(0.72f, repo2.state.value.appearance.cardAlpha ?: 0f, 0.001f)
            assertTrue(repo2.state.value.glassEnabled)
            assertTrue(repo2.state.value.appearance.hasCustomBackdrop)
            assertNotNull("重启后背景图必须恢复", repo2.state.value.customBackdrop)
            assertNotNull("重启后毛玻璃模糊图必须恢复", repo2.state.value.customBlurredBackdrop)

            // 关闭毛玻璃并恢复默认背景与卡片不透明度
            repo2.setGlass(false)
            repo2.setCardAlpha(null)
            repo2.clearCustomBackdrop()
            assertFalse(repo2.state.value.glassEnabled)
            assertNull(repo2.state.value.appearance.cardAlpha)
            assertFalse(repo2.state.value.appearance.hasCustomBackdrop)
            assertNull(repo2.state.value.customBackdrop)
        } finally {
            scope2.coroutineContext[Job]?.cancelAndJoin()
            wallpaper.delete()
            exported.delete()
            dsFile.delete()
        }
    }
}
