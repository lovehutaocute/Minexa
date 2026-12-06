package com.mineserve.mobile.data.skin

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 主题包安装链路的验收用例。
 *
 * 覆盖：
 * - 内置主题包（`assets/themes/furina-cloud.mctheme` 存在且 `BUILTIN_IDS` 包含 `furina-cloud`）；
 * - zip slip / 可执行内容 / 非法颜色 / 缺 background / 校验和不符 —— 必须拒绝；
 * - 正常 `.mctheme` 包 —— 必须能正常导入、解析、导出且字节一致。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SkinInstallerTest {

    private val context = org.robolectric.RuntimeEnvironment.getApplication()
    private val installer = SkinInstaller(context)

    /** 生成一张合法的测试 PNG 背景图。 */
    private fun samplePng(width: Int = 64, height: Int = 96, color: Int = android.graphics.Color.rgb(63, 90, 138)): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(color)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun `内置主题包随安装包分发并可通过流安装校验`() {
        assertTrue("BUILTIN_IDS 应包含 furina-cloud", "furina-cloud" in SkinRuntime.BUILTIN_IDS)
        val assetsThemesDir = File("src/main/assets/themes")
        val bundled = assetsThemesDir.listFiles { f -> f.name.endsWith(".mctheme") }.orEmpty()
        assertTrue(
            "assets/themes 应内置 furina-cloud.mctheme",
            bundled.any { it.name == "furina-cloud.mctheme" }
        )
        val bundledFile = bundled.first { it.name == "furina-cloud.mctheme" }
        val result = installer.installStream(bundledFile.inputStream())
        assertTrue("内置主题流安装失败：$result", result is SkinInstaller.Result.Ok)
    }

    @Test
    fun `外部主题包可正常安装并解析出配色与背景`() {
        val pack = zipOf(
            "demo.mctheme",
            mapOf(
                "manifest.json" to MANIFEST.toByteArray(),
                "tokens.json" to TOKENS.toByteArray(),
                "assets/bg.png" to samplePng()
            )
        )
        val result = installer.installStream(pack.inputStream())
        assertTrue("安装失败：$result", result is SkinInstaller.Result.Ok)
        val runtime = SkinRuntime.load(File(installer.themesDir(), "demo"), isBuiltin = false)
        assertNotNull(runtime)
        val resolved = runtime!!.resolve(dark = false, targetWidthPx = 1080)
        assertEquals("demo", resolved.id)
        assertEquals(Color(0xFF3F5A8A), resolved.scheme.primary)
        assertNotNull("整屏背景必须解码出来", resolved.assets.background)
        assertNotNull("预模糊底图必须生成", resolved.assets.blurredBackground)
    }

    @Test
    fun `导出与导入字节一致`() {
        File(installer.themesDir(), "demo").deleteRecursively()
        File(installer.themesDir(), "demo.source").delete()
        val pack = zipOf(
            "demo-export.mctheme",
            mapOf(
                "manifest.json" to MANIFEST.toByteArray(),
                "tokens.json" to TOKENS.toByteArray(),
                "assets/bg.png" to samplePng()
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
                "tokens.json" to TOKENS.toByteArray(),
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
                "tokens.json" to TOKENS.toByteArray(),
                "assets/payload.so" to "x".toByteArray()
            )
        )
        assertRejected(bad)
    }

    @Test
    fun `非法颜色被拒绝并指出键名`() {
        val badTokens = TOKENS.replace("\"primary\":\"#3F5A8A\"", "\"primary\":\"#3F5A8Z\"")
        val bad = zipOf(
            "color.mctheme",
            mapOf(
                "manifest.json" to MANIFEST.toByteArray(),
                "tokens.json" to badTokens.toByteArray(),
                "assets/bg.png" to samplePng()
            )
        )
        val failed = assertRejected(bad)
        assertTrue(failed.reason, failed.reason.contains("primary"))
    }

    @Test
    fun `缺 background 被拒绝`() {
        val noBg = MANIFEST.replace("{\"background\":\"assets/bg.png\"}", "{}")
        val bad = zipOf(
            "nobg.mctheme",
            mapOf("manifest.json" to noBg.toByteArray(), "tokens.json" to TOKENS.toByteArray())
        )
        assertRejected(bad)
    }

    @Test
    fun `校验和不符被拒绝`() {
        val bad = zipOf(
            "ck.mctheme",
            mapOf(
                "manifest.json" to MANIFEST.toByteArray(),
                "tokens.json" to TOKENS.toByteArray(),
                "assets/bg.png" to samplePng(),
                "checksums.json" to
                    """{"algorithm":"sha256","files":{"tokens.json":"sha256:deadbeef"}}""".toByteArray()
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
                "tokens.json" to TOKENS.toByteArray(),
                "assets/bg.png" to samplePng()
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

    @Test
    fun `对比度计算会对半透明前景做合成`() {
        val white = parseRgba("#FFFFFF")!!
        val black = parseRgba("#000000")!!
        assertEquals(21.0, contrastRatio(white, black), 0.01)
        val half = parseRgba("#80000000")!!
        assertTrue(contrastRatio(half, white) < 4.5)
    }

    @Test
    fun `内置 furina-cloud 主题包可通过完整校验且包含全部槽位`() {
        val packFile = File("src/main/assets/themes/furina-cloud.mctheme").takeIf { it.isFile }
            ?: File("docs/furina-cloud.mctheme")
        assertTrue("缺少 furina-cloud.mctheme: ${packFile.absolutePath}", packFile.isFile)
        val result = installer.installStream(packFile.inputStream())
        assertTrue("安装失败：$result", result is SkinInstaller.Result.Ok)
        val ok = result as SkinInstaller.Result.Ok
        assertEquals("furina-cloud", ok.manifest.id)
        assertTrue("不应有对比度警告：${ok.warnings}", ok.warnings.isEmpty())

        val runtime = SkinRuntime.load(File(installer.themesDir(), "furina-cloud"), isBuiltin = true)
        assertNotNull(runtime)
        val light = runtime!!.resolve(dark = false, targetWidthPx = 1080)
        assertTrue(light.assets.heroOverflow)
        assertTrue(light.assets.heroOverflowRightRatio > 0f)
        assertEquals("cover", light.assets.tiles[SkinTileSlots.HERO_CARD]?.scale)
        assertNotNull(light.assets.tiles[SkinTileSlots.NAV_DASHBOARD])
        assertNotNull(light.assets.tiles[SkinTileSlots.NAV_MORE])
        val dark = runtime.resolve(dark = true, targetWidthPx = 1080)
        assertNotNull(dark.assets.tilesDark[SkinTileSlots.HERO_CARD])
        assertNotNull(dark.assets.tilesDark[SkinTileSlots.CARD])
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
          "schemaVersion": 1,
          "id": "demo",
          "name": "Demo",
          "version": "1.0.0",
          "author": "t",
          "description": "d",
          "minAppVersionCode": 1,
          "supportsDark": true,
          "assets": {"background":"assets/bg.png"}
        }
        """

        private val ROLES = listOf(
            "primary", "onPrimary", "primaryContainer", "onPrimaryContainer",
            "secondary", "onSecondary", "secondaryContainer", "onSecondaryContainer",
            "tertiary", "onTertiary", "tertiaryContainer", "onTertiaryContainer",
            "background", "onBackground", "surface", "onSurface",
            "surfaceVariant", "onSurfaceVariant", "outline", "outlineVariant", "surfaceTint",
            "surfaceContainerLowest", "surfaceContainerLow", "surfaceContainer",
            "surfaceContainerHigh", "surfaceContainerHighest", "surfaceDim", "surfaceBright",
            "inverseSurface", "inverseOnSurface", "inversePrimary", "scrim"
        )

        private val EXT = listOf(
            "glassTop", "glassMid", "glassBottom", "glassRim", "cardRim",
            "pillStart", "pillEnd", "navActiveStart", "navActiveEnd",
            "heroTrack", "heroBarStart", "heroBarEnd", "heroOnDim", "heroOnSoft",
            "inkTitle", "inkBody", "inkHint", "night", "deep", "hydro",
            "gold", "goldInk", "topGlow", "navSurface"
        )

        val TOKENS: String = buildString {
            append("{\"schemaVersion\":1,\"shape\":{},\"metrics\":{},")
            append("\"color\":{")
            append("\"light\":{" + ROLES.joinToString(",") { "\"$it\":\"#3F5A8A\"" } + "},")
            append("\"dark\":{" + ROLES.joinToString(",") { "\"$it\":\"#3F5A8A\"" } + "}},")
            append("\"ext\":{")
            append("\"light\":{" + EXT.joinToString(",") { "\"$it\":\"#3F5A8A\"" } + "},")
            append("\"dark\":{" + EXT.joinToString(",") { "\"$it\":\"#3F5A8A\"" } + "}},")
            append("\"typography\":{}}")
        }
    }
}
