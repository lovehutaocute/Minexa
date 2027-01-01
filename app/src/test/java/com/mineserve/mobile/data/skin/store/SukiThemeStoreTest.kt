package com.mineserve.mobile.data.skin.store

import android.graphics.Bitmap
import android.graphics.Canvas
import com.mineserve.mobile.data.skin.SkinInstaller
import com.mineserve.mobile.data.skin.SkinNavSlots
import com.mineserve.mobile.data.skin.SkinRuntime
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 验证 SukiSU-Nova 主题包加解密、自适应格式转换安装，以及主题商店目录标签/筛选/排序逻辑。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SukiThemeStoreTest {

    private val context = org.robolectric.RuntimeEnvironment.getApplication()
    private val installer = SkinInstaller(context)

    private fun samplePng(color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(48, 64, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(color)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun `SukiSU 加密主题包可被 SkinInstaller 自动识别解密并安装为自适应 v2 主题`() {
        val sukiJson = """
            {
              "version": 3,
              "adaptive": true,
              "keyColor": ${0xFF2563EB.toInt()},
              "cardBackgroundAlphaPercent": 80,
              "enableBlur": true,
              "light": {
                "keyColor": ${0xFF0E8A78.toInt()},
                "cardBackgroundAlphaPercent": 88,
                "enableBlur": true
              },
              "dark": {
                "keyColor": ${0xFF7C3AED.toInt()},
                "cardBackgroundAlphaPercent": 62,
                "enableBlur": true
              }
            }
        """.trimIndent()

        // 构造标准 SukiSU-Nova 加密包（SKTH + AES-GCM + ZIP）
        val plainZip = ByteArrayOutputStream()
        ZipOutputStream(plainZip).use { zos ->
            zos.putNextEntry(ZipEntry("theme.json"))
            zos.write(sukiJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("background_light"))
            zos.write(samplePng(android.graphics.Color.rgb(220, 240, 255)))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("background_dark"))
            zos.write(samplePng(android.graphics.Color.rgb(16, 20, 36)))
            zos.closeEntry()
        }
        val encryptedBytes = SukiThemePackageCrypto.encrypt(plainZip.toByteArray())
        assertTrue(SukiThemePackageCrypto.hasValidHeader(encryptedBytes))

        val meta = SukiThemeImportMeta(
            id = "aurora-night",
            name = "极光昼夜",
            version = "v3",
            author = "ShirkNeko",
            description = "测试自适应主题包"
        )
        val result = installer.installStream(encryptedBytes.inputStream(), sukiMeta = meta)
        assertTrue("SukiSU 主题包安装失败：$result", result is SkinInstaller.Result.Ok)
        val ok = result as SkinInstaller.Result.Ok
        assertEquals("suki-aurora-night", ok.manifest.id)
        assertEquals("极光昼夜", ok.manifest.name)

        val runtime = SkinRuntime.load(File(installer.themesDir(), ok.manifest.id))
        assertNotNull(runtime)
        val light = runtime!!.resolve(dark = false, targetWidthPx = 720)
        val dark = runtime.resolve(dark = true, targetWidthPx = 720)
        assertEquals(0.88f, light.cardAlpha, 0.001f)
        assertEquals(0.62f, dark.cardAlpha, 0.001f)
        assertNotNull(light.assets.background)
        assertNotNull(dark.assets.background)
        assertTrue(light.assets.background !== dark.assets.background)
    }

    @Test
    fun `SukiSU v6 完整主题包（Hero图、贴纸、覆盖层、模糊压罩、底栏图标循环映射、动态媒体）全量转换并生效`() {
        val sukiJson = """
            {
              "version": 6,
              "themeMode": 2,
              "keyColor": ${0xFF3B82F6.toInt()},
              "colorStyle": "VIBRANT",
              "cardBackgroundAlphaPercent": 75,
              "customBackgroundBlurPercent": 35,
              "customBackgroundScrimPercent": 45,
              "enableBlur": true,
              "enableFloatingBottomBarBlur": true,
              "homeCardStickerTransforms": [
                {"offsetX": 0.25, "offsetY": -0.2, "rotation": -12.0, "size": 0.24, "offsetYPct": -0.15}
              ],
              "bottomBarIcons": ["home", "superuser", "module", "settings"],
              "appearance": {
                "schema": 1,
                "colors": {
                  "shared": {
                    "accent": "#FF3366",
                    "outline": "#445566"
                  },
                  "dark": {
                    "textPrimary": "#F5F7FF",
                    "card": "#1A1E2E"
                  }
                },
                "image": {
                  "background": {
                    "saturation": 125.0,
                    "contrast": 110.0,
                    "brightness": -8.0
                  }
                }
              },
              "dynamic": {
                "hasWallpaper": true,
                "hasHomeCard": true,
                "wallpaperTransform": {"fit": 1, "zoom": 1.4, "offsetX": 0.2, "offsetY": -0.1},
                "homeCardTransform": {"fit": 0, "zoom": 1.2, "offsetX": -0.1, "offsetY": 0.1}
              }
            }
        """.trimIndent()

        // 构造含全部 v6 资产的 SukiSU 加密包
        val fakeMp4 = byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 0x6D, 0x70, 0x34, 0x32)
        val fakeGif = "GIF89a\u0001\u0000\u0001\u0000\u0000\u0000\u0000;".toByteArray(Charsets.ISO_8859_1)

        val plainZip = ByteArrayOutputStream()
        ZipOutputStream(plainZip).use { zos ->
            fun put(name: String, data: ByteArray) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
            put("theme.json", sukiJson.toByteArray(Charsets.UTF_8))
            put("background", samplePng(android.graphics.Color.rgb(24, 30, 52)))
            put("card_background", samplePng(android.graphics.Color.rgb(60, 80, 140)))
            put("card_sticker_0", samplePng(android.graphics.Color.rgb(255, 180, 60)))
            put("bottom_bar_icon_home", samplePng(android.graphics.Color.RED))
            put("bottom_bar_icon_superuser", samplePng(android.graphics.Color.GREEN))
            put("bottom_bar_icon_module", samplePng(android.graphics.Color.BLUE))
            put("bottom_bar_icon_settings", samplePng(android.graphics.Color.YELLOW))
            put("dynamic_wallpaper", fakeMp4)
            put("dynamic_home_card", fakeGif)
        }
        val encrypted = SukiThemePackageCrypto.encrypt(plainZip.toByteArray())
        val result = installer.installStream(
            encrypted.inputStream(),
            sukiMeta = SukiThemeImportMeta(id = "full-v6", name = "完整V6主题", author = "Nova")
        )
        assertTrue("完整 v6 主题安装失败：$result", result is SkinInstaller.Result.Ok)
        val ok = result as SkinInstaller.Result.Ok

        // 1. 底栏 4 槽位循环填满 Minexa 全部 6 个 Tab
        assertEquals(SkinNavSlots.ORDERED_ALL.toSet(), ok.manifest.bottomBarIcons.keys)
        // 2. 动态媒体按魔数识别出 mp4 / gif 后缀
        assertTrue(ok.manifest.dynamicWallpaper?.endsWith(".mp4") == true)
        assertTrue(ok.manifest.dynamicHeroCard?.endsWith(".gif") == true)

        // 3. 运行时解析全部资产与覆盖层参数
        val runtime = SkinRuntime.load(File(installer.themesDir(), ok.manifest.id))
        assertNotNull(runtime)
        assertEquals(2, runtime!!.preferredThemeMode())

        val resolved = runtime.resolve(dark = true, targetWidthPx = 720)
        assertEquals(35, resolved.backgroundBlurPercent)
        assertEquals(45, resolved.backgroundScrimPercent)
        assertTrue(resolved.floatingBottomBarBlur)
        assertEquals(125f, resolved.backgroundEffects?.effectiveSaturation ?: 0f, 0.01f)
        assertEquals(0xFFFF3366.toInt(), resolved.scheme.primary.hashCode().let { android.graphics.Color.rgb(
            (resolved.scheme.primary.red * 255).toInt(),
            (resolved.scheme.primary.green * 255).toInt(),
            (resolved.scheme.primary.blue * 255).toInt()
        ) })
        assertNotNull(resolved.assets.heroCardBackground)
        assertEquals(1, resolved.assets.heroCardStickers.size)
        assertEquals(-12f, resolved.assets.heroCardStickers[0].transform.rotation, 0.01f)
        assertEquals(6, resolved.assets.bottomBarIcons.size)
        assertTrue(resolved.assets.dynamicWallpaperFile?.isFile == true)
        assertTrue(resolved.assets.dynamicHeroCardFile?.isFile == true)
        assertEquals(1.4f, resolved.assets.dynamicWallpaperGeometry.zoom, 0.01f)
        assertEquals(0, resolved.assets.dynamicHeroCardGeometry.fit)
    }

    @Test
    fun `商店标签归一化与筛选和排序工作正常`() {
        val src = ThemeStoreDefaults.BUILTIN_SOURCES.first()
        val items = listOf(
            ThemeStoreItem(
                ThemeStoreEntry(
                    id = "a", name = "星空", author = "Alice",
                    tags = listOf("自适应", "极简"), adaptive = true,
                    downloads = 120, heat = 300, updatedAt = "2026-12-01"
                ),
                src
            ),
            ThemeStoreItem(
                ThemeStoreEntry(
                    id = "b", name = "赛博动态", author = "Bob",
                    tags = listOf("动态壁纸", "霓虹"), dynamic = true, formatVersion = 6,
                    downloads = 500, heat = 200, updatedAt = "2026-12-20"
                ),
                src
            ),
            ThemeStoreItem(
                ThemeStoreEntry(
                    id = "c", name = "限制级", author = "Carol",
                    tags = listOf("nsfw"), r18 = true,
                    downloads = 10, heat = 10
                ),
                src
            )
        )

        assertTrue(items[0].isAdaptiveTheme())
        assertTrue(items[1].isDynamicTheme())
        assertTrue(items[2].isR18Theme())
        assertFalse(items[0].isR18Theme())

        val adaptiveOnly = items.filterByThemeTags(setOf(ADAPTIVE_TAG))
        assertEquals(listOf("a"), adaptiveOnly.map { it.entry.id })

        val byDownloads = items.sortedByStoreOrder(ThemeStoreSort.Downloads)
        assertEquals(listOf("b", "a", "c"), byDownloads.map { it.entry.id })

        val searchBob = items.filterByQuery("bob")
        assertEquals(listOf("b"), searchBob.map { it.entry.id })
    }

    @Test
    fun `商店地址归一化与资源路径拼接正确`() {
        assertEquals(
            "https://theme.shirkneko.top/",
            ThemeStoreDefaults.normalizeBaseUrl("https://theme.shirkneko.top")
        )
        assertEquals(
            "https://theme.shirkneko.top/previews/a.png",
            ThemeStoreRepository.assetUrl("https://theme.shirkneko.top/", "/previews/a.png")
        )
        assertEquals(
            "https://cdn.example.com/x.png",
            ThemeStoreRepository.assetUrl("https://theme.shirkneko.top/", "https://cdn.example.com/x.png")
        )
    }

    @Test
    fun `商店目录拉取自动完成 client access 设备令牌握手并携带 X-Sukisu-Theme-Token`() = runBlocking {
        val expectedToken = "sa_" + "a".repeat(64)
        val nowSec = System.currentTimeMillis() / 1000L
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            repeat(2) {
                runCatching {
                    server.accept().use { sock ->
                        val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                        val reqLine = reader.readLine().orEmpty()
                        val headers = mutableMapOf<String, String>()
                        var contentLen = 0
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            val idx = line.indexOf(':')
                            if (idx > 0) {
                                val k = line.substring(0, idx).trim().lowercase()
                                val v = line.substring(idx + 1).trim()
                                headers[k] = v
                                if (k == "content-length") contentLen = v.toIntOrNull() ?: 0
                            }
                        }
                        if (contentLen > 0) {
                            val bodyChars = CharArray(contentLen)
                            reader.read(bodyChars)
                        }
                        val (status, body) = when {
                            reqLine.startsWith("POST /client/access") && headers["x-requested-with"] == "SukiSUThemeAdmin" ->
                                "200 OK" to """{"accessToken":"$expectedToken","refreshToken":"sr_${"b".repeat(64)}","expiresAt":${nowSec + 3600},"refreshExpiresAt":${nowSec + 86400},"refreshAfter":${nowSec + 3000}}"""
                            reqLine.startsWith("GET /catalog.json") && headers["x-sukisu-theme-token"] == expectedToken ->
                                "200 OK" to """{"schema":1,"themes":[{"id":"ok-theme","name":"测试主题","author":"Tester","version":2}]}"""
                            else -> "401 Unauthorized" to """{"error":"unauthorized"}"""
                        }
                        val bytes = body.toByteArray(Charsets.UTF_8)
                        val resp = "HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        sock.getOutputStream().apply {
                            write(resp.toByteArray(Charsets.UTF_8))
                            write(bytes)
                            flush()
                        }
                    }
                }
            }
        }
        try {
            val baseUrl = "http://127.0.0.1:${server.localPort}/"
            val repo = ThemeStoreRepository(context)
            val res = repo.fetchCatalog(ThemeStoreSource(name = "Local", baseUrl = baseUrl), forceRefresh = true)
            assertTrue("带设备令牌握手后应成功拉取目录：$res", res.isSuccess)
            val catalog = res.getOrThrow().catalog
            assertEquals(1, catalog.themes.size)
            assertEquals("ok-theme", catalog.themes.first().id)
        } finally {
            runCatching { server.close() }
            worker.join(2_000)
        }
    }
}
