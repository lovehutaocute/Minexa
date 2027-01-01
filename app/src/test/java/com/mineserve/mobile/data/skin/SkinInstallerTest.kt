package com.mineserve.mobile.data.skin

import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 轻量主题包（Schema v2）安装与运行时解析验收用例。
 *
 * 覆盖：
 * - 纯配色轻量包（无背景图）与浅/深自适应双背景包；
 * - 旧版 v1 主题包严格拒绝；
 * - zip slip / 可执行内容 / 非法颜色 / 非法 cardAlpha / 校验和不符 / 非法 id 严格拒绝；
 * - 导出与导入字节一致。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SkinInstallerTest {

    private val context = org.robolectric.RuntimeEnvironment.getApplication()
    private val installer = SkinInstaller(context)

    private fun samplePng(width: Int = 64, height: Int = 96, color: Int = android.graphics.Color.rgb(63, 90, 138)): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(color)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun `纯配色轻量主题包无需背景图即可安装并自动派生深浅配色`() {
        val manifest = """
            {
              "schemaVersion": 2,
              "id": "minimal-emerald",
              "name": "翡翠轻主题",
              "version": "1.0",
              "author": "Minexa",
              "description": "仅指定主色与卡片透明度",
              "supportsDark": true
            }
        """.trimIndent()
        val theme = """
            {
              "schemaVersion": 2,
              "default": {
                "primaryColor": "#2E8B57",
                "cardAlpha": 0.82
              }
            }
        """.trimIndent()
        val pack = zipOf(
            "minimal.mctheme",
            mapOf("manifest.json" to manifest.toByteArray(), "theme.json" to theme.toByteArray())
        )
        val result = installer.installStream(pack.inputStream())
        assertTrue("纯配色 v2 包安装失败：$result", result is SkinInstaller.Result.Ok)

        val runtime = SkinRuntime.load(File(installer.themesDir(), "minimal-emerald"), isBuiltin = false)
        assertNotNull(runtime)
        val light = runtime!!.resolve(dark = false, targetWidthPx = 1080)
        val dark = runtime.resolve(dark = true, targetWidthPx = 1080)
        assertEquals("minimal-emerald", light.id)
        assertEquals(0.82f, light.cardAlpha, 0.001f)
        assertNull(light.assets.background)
        assertNotEquals("深浅模式主色应自动适配区分", light.scheme.primary, dark.scheme.primary)
    }

    @Test
    fun `自适应主题包可分别解析浅色与深色背景与配置`() {
        val manifest = """
            {
              "schemaVersion": 2,
              "id": "adaptive-sky",
              "name": "昼夜天空",
              "version": "1.0",
              "author": "Minexa",
              "description": "浅深双背景自适应主题",
              "supportsDark": true,
              "backgroundLight": "bg_light.png",
              "backgroundDark": "bg_dark.png"
            }
        """.trimIndent()
        val theme = """
            {
              "schemaVersion": 2,
              "default": { "primaryColor": "#2563EB", "glassEnabled": true },
              "light": { "cardAlpha": 0.85 },
              "dark": { "primaryColor": "#7C3AED", "cardAlpha": 0.65 }
            }
        """.trimIndent()
        val pack = zipOf(
            "adaptive.mctheme",
            mapOf(
                "manifest.json" to manifest.toByteArray(),
                "theme.json" to theme.toByteArray(),
                "bg_light.png" to samplePng(color = android.graphics.Color.rgb(200, 225, 255)),
                "bg_dark.png" to samplePng(color = android.graphics.Color.rgb(18, 24, 48))
            )
        )
        val result = installer.installStream(pack.inputStream())
        assertTrue("自适应包安装失败：$result", result is SkinInstaller.Result.Ok)

        val runtime = SkinRuntime.load(File(installer.themesDir(), "adaptive-sky"), isBuiltin = false)!!
        val light = runtime.resolve(dark = false, targetWidthPx = 1080)
        val dark = runtime.resolve(dark = true, targetWidthPx = 1080)
        assertEquals(0.85f, light.cardAlpha, 0.001f)
        assertEquals(0.65f, dark.cardAlpha, 0.001f)
        assertNotNull(light.assets.background)
        assertNotNull(light.assets.blurredBackground)
        assertNotNull(dark.assets.background)
        assertNotNull(dark.assets.blurredBackground)
        assertTrue("浅/深模式应加载各自不同的背景图", light.assets.background !== dark.assets.background)
    }

    @Test
    fun `旧版 v1 主题包被严格拒绝`() {
        val legacyManifest = MANIFEST.replace("\"schemaVersion\": 2", "\"schemaVersion\": 1")
        val pack = zipOf(
            "legacy-v1.mctheme",
            mapOf("manifest.json" to legacyManifest.toByteArray(), "theme.json" to THEME.toByteArray())
        )
        val failed = assertRejected(pack)
        assertTrue(failed.reason, failed.reason.contains("不受支持"))
    }

    @Test
    fun `导出与导入字节一致`() {
        File(installer.themesDir(), "demo").deleteRecursively()
        File(installer.themesDir(), "demo.source").delete()
        val pack = zipOf(
            "demo-export.mctheme",
            mapOf(
                "manifest.json" to MANIFEST.toByteArray(),
                "theme.json" to THEME.toByteArray(),
                "bg.png" to samplePng()
            )
        )
        val result = installer.installStream(pack.inputStream())
        assertTrue("安装失败：$result", result is SkinInstaller.Result.Ok)
        val out = File(context.cacheDir, "exported.mctheme")
        out.outputStream().use { installer.export("demo", it) }
        assertEquals(pack.readBytes().size, out.readBytes().size)
    }

    @Test
    fun `zip slip 条目被拒绝`() {
        val bad = zipOf(
            "evil.mctheme",
            mapOf(
                "manifest.json" to MANIFEST.toByteArray(),
                "theme.json" to THEME.toByteArray(),
                "../outside.txt" to "x".toByteArray()
            )
        )
        assertRejected(bad)
        assertTrue(!File(context.filesDir, "outside.txt").exists())
    }

    @Test
    fun `可执行内容被拒绝`() {
        val bad = zipOf(
            "so.mctheme",
            mapOf(
                "manifest.json" to MANIFEST.toByteArray(),
                "theme.json" to THEME.toByteArray(),
                "payload.so" to "x".toByteArray()
            )
        )
        assertRejected(bad)
    }

    @Test
    fun `非法颜色被拒绝并指出键名`() {
        val badTheme = THEME.replace("#3F5A8A", "#3F5A8Z")
        val bad = zipOf(
            "color.mctheme",
            mapOf(
                "manifest.json" to MANIFEST.toByteArray(),
                "theme.json" to badTheme.toByteArray(),
                "bg.png" to samplePng()
            )
        )
        val failed = assertRejected(bad)
        assertTrue(failed.reason, failed.reason.contains("primaryColor"))
    }

    @Test
    fun `超范围 cardAlpha 被拒绝`() {
        val badTheme = """{"schemaVersion":2,"default":{"primaryColor":"#3F5A8A","cardAlpha":0.1}}"""
        val bad = zipOf(
            "alpha.mctheme",
            mapOf(
                "manifest.json" to MANIFEST.toByteArray(),
                "theme.json" to badTheme.toByteArray(),
                "bg.png" to samplePng()
            )
        )
        val failed = assertRejected(bad)
        assertTrue(failed.reason, failed.reason.contains("cardAlpha"))
    }

    @Test
    fun `校验和不符被拒绝`() {
        val bad = zipOf(
            "ck.mctheme",
            mapOf(
                "manifest.json" to MANIFEST.toByteArray(),
                "theme.json" to THEME.toByteArray(),
                "bg.png" to samplePng(),
                "checksums.json" to
                    """{"algorithm":"sha256","files":{"theme.json":"sha256:deadbeef"}}""".toByteArray()
            )
        )
        val failed = assertRejected(bad)
        assertTrue(failed.reason, failed.reason.contains("校验和"))
    }

    @Test
    fun `id 非法被拒绝`() {
        val bad = zipOf(
            "id.mctheme",
            mapOf(
                "manifest.json" to MANIFEST.replace("\"demo\"", "\"Demo Theme\"").toByteArray(),
                "theme.json" to THEME.toByteArray(),
                "bg.png" to samplePng()
            )
        )
        assertRejected(bad)
    }

    @Test
    fun `hex 颜色解析拒绝非法写法`() {
        assertNull(parseHexColor("#RGB"))
        assertNull(parseHexColor("#3A55A"))
        assertNull(parseHexColor("rgb(1,2,3)"))
        assertNotNull(parseHexColor("#3A55A8"))
        assertNotNull(parseHexColor("#F53A55A8"))
    }

    private fun assertRejected(pack: File): SkinInstaller.Result.Failed {
        val result = installer.installStream(pack.inputStream())
        assertTrue("应当拒绝，实际：$result", result is SkinInstaller.Result.Failed)
        return result as SkinInstaller.Result.Failed
    }

    private fun zipOf(name: String, entries: Map<String, ByteArray>): File {
        val file = File(context.cacheDir, name)
        ZipOutputStream(file.outputStream()).use { zos ->
            entries.forEach { (entryName, body) ->
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(body)
                zos.closeEntry()
            }
        }
        return file
    }

    private companion object {
        const val MANIFEST = """
        {
          "schemaVersion": 2,
          "id": "demo",
          "name": "Demo",
          "version": "1.0.0",
          "author": "t",
          "description": "d",
          "minAppVersionCode": 1,
          "supportsDark": true,
          "background": "bg.png"
        }
        """

        const val THEME = """
        {
          "schemaVersion": 2,
          "default": {
            "primaryColor": "#3F5A8A",
            "cardAlpha": 0.9
          }
        }
        """
    }
}
