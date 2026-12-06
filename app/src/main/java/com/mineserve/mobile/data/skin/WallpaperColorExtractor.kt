package com.mineserve.mobile.data.skin

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 背景图片主色调提取器（纯 Kotlin，零额外依赖）。
 *
 * 将输入位图缩放到 ≤96px 后在 5-bit/通道 RGB 空间内聚桶，并结合「像素占比 × 饱和度 × 中段亮度权重」
 * 挑选主色、辅助色、点缀色与至多 6 个候选色板：
 * - 避免大片灰白天空或纯黑阴影压过画面真正的主体色；
 * - 对单色/极简图自动推导出和谐的邻近辅助色与点缀色，防止提取结果三个颜色撞成同一块。
 */
object WallpaperColorExtractor {

    private const val SAMPLE_MAX_EDGE = 96
    private const val MAX_SWATCHES = 6

    fun extract(bitmap: Bitmap): ExtractedPalette? {
        if (bitmap.width <= 0 || bitmap.height <= 0) return null
        val scale = SAMPLE_MAX_EDGE.toFloat() / max(bitmap.width, bitmap.height).toFloat()
        val sampled = if (scale < 1f) {
            val w = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
            val h = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, w, h, true)
        } else {
            bitmap
        }
        return try {
            val pixels = IntArray(sampled.width * sampled.height)
            sampled.getPixels(pixels, 0, sampled.width, 0, 0, sampled.width, sampled.height)
            extractFromPixels(pixels)
        } finally {
            if (sampled !== bitmap) sampled.recycle()
        }
    }

    /** 纯像素入口，便于无 Android 依赖的纯 JVM 单元测试直接验证算法。 */
    internal fun extractFromPixels(pixels: IntArray): ExtractedPalette? {
        if (pixels.isEmpty()) return null

        class Bucket {
            var count = 0
            var sumR = 0L
            var sumG = 0L
            var sumB = 0L
        }

        val buckets = HashMap<Int, Bucket>(512)
        var opaqueCount = 0
        for (px in pixels) {
            val a = (px ushr 24) and 0xFF
            if (a < 128) continue
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            opaqueCount++
            // 5-bit quantization (32 levels per channel)
            val key = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
            val bucket = buckets.getOrPut(key) { Bucket() }
            bucket.count++
            bucket.sumR += r
            bucket.sumG += g
            bucket.sumB += b
        }
        if (opaqueCount == 0 || buckets.isEmpty()) return null

        data class Candidate(
            val argb: Int,
            val r: Int,
            val g: Int,
            val b: Int,
            val h: Float,
            val s: Float,
            val l: Float,
            val count: Int,
            val score: Double
        )

        val minNoiseCount = max(1, opaqueCount / 1500)
        val candidates = ArrayList<Candidate>(buckets.size)
        for (bucket in buckets.values) {
            val r = (bucket.sumR / bucket.count).toInt().coerceIn(0, 255)
            val g = (bucket.sumG / bucket.count).toInt().coerceIn(0, 255)
            val b = (bucket.sumB / bucket.count).toInt().coerceIn(0, 255)
            val hsl = rgbToHsl(r, g, b)
            val h = hsl[0]
            val s = hsl[1]
            val l = hsl[2]
            val argb = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

            val populationScore = sqrt(bucket.count.toDouble())
            val vibrancyBoost = 0.28 + 1.9 * s.toDouble()
            val lightnessWeight = (1.0 - abs(l - 0.46) * 1.35).coerceIn(0.12, 1.0)
            val extremePenalty = if (l < 0.08f || l > 0.93f) 0.15 else 1.0
            val noisePenalty = if (bucket.count < minNoiseCount) 0.35 else 1.0
            val score = populationScore * vibrancyBoost * lightnessWeight * extremePenalty * noisePenalty
            candidates.add(Candidate(argb, r, g, b, h, s, l, bucket.count, score))
        }

        candidates.sortByDescending { it.score }

        // 选择视觉上彼此可区分的至多 6 个代表色
        val picked = ArrayList<Candidate>(MAX_SWATCHES)
        for (c in candidates) {
            if (picked.size >= MAX_SWATCHES) break
            val distinct = picked.none { existing ->
                val rgbDist = colorDistance(c.r, c.g, c.b, existing.r, existing.g, existing.b)
                val hueDiff = hueDistance(c.h, existing.h)
                rgbDist < 42.0 || (hueDiff < 20f && abs(c.l - existing.l) < 0.18f && abs(c.s - existing.s) < 0.25f)
            }
            if (distinct) picked.add(c)
        }
        if (picked.isEmpty()) picked.add(candidates.first())

        // 主色优先选饱和度与亮度处于舒适区间的最高分色
        val primaryCand = picked.firstOrNull { it.s >= 0.18f && it.l in 0.14f..0.82f }
            ?: picked.first()
        val primaryArgb = normalizeForThemeAccent(primaryCand.r, primaryCand.g, primaryCand.b, targetLightnessRange = 0.28f..0.52f)

        // 辅助色优先从色板中选色相差距 ≥ 32° 且有彩度的候选
        val secondaryCand = picked.firstOrNull {
            it !== primaryCand &&
                it.s >= 0.16f &&
                it.l in 0.16f..0.82f &&
                hueDistance(it.h, primaryCand.h) >= 32f
        }
        val secondaryArgb = if (secondaryCand != null) {
            normalizeForThemeAccent(secondaryCand.r, secondaryCand.g, secondaryCand.b, targetLightnessRange = 0.32f..0.54f)
        } else {
            // 单色图：推导一个顺眼的邻近色相
            val shiftedHue = (primaryCand.h + 42f) % 360f
            val sat = primaryCand.s.coerceIn(0.32f, 0.72f)
            hslToArgb(shiftedHue, sat, 0.44f)
        }

        // 点缀色：与主色、辅助色均保持色相分离
        val secHsl = argbToHsl(secondaryArgb)
        val tertiaryCand = picked.firstOrNull {
            it !== primaryCand &&
                it !== secondaryCand &&
                it.s >= 0.18f &&
                it.l in 0.18f..0.82f &&
                hueDistance(it.h, primaryCand.h) >= 32f &&
                hueDistance(it.h, secHsl[0]) >= 28f
        }
        val tertiaryArgb = if (tertiaryCand != null) {
            normalizeForThemeAccent(tertiaryCand.r, tertiaryCand.g, tertiaryCand.b, targetLightnessRange = 0.36f..0.56f)
        } else {
            val shiftedHue = (primaryCand.h + 155f) % 360f
            val sat = primaryCand.s.coerceIn(0.35f, 0.75f)
            hslToArgb(shiftedHue, sat, 0.50f)
        }

        val swatches = picked.map { it.argb }.distinct()
        return ExtractedPalette(
            primary = primaryArgb,
            secondary = secondaryArgb,
            tertiary = tertiaryArgb,
            swatches = swatches
        )
    }

    /** 把提取色微调到适合 UI 主/辅强调色的亮度范围，保留原始色相与彩度倾向。 */
    private fun normalizeForThemeAccent(
        r: Int,
        g: Int,
        b: Int,
        targetLightnessRange: ClosedFloatingPointRange<Float>
    ): Int {
        val hsl = rgbToHsl(r, g, b)
        val h = hsl[0]
        val s = if (hsl[1] < 0.08f) hsl[1] else hsl[1].coerceIn(0.24f, 0.85f)
        val l = hsl[2].coerceIn(targetLightnessRange.start, targetLightnessRange.endInclusive)
        return hslToArgb(h, s, l)
    }

    private fun colorDistance(r1: Int, g1: Int, b1: Int, r2: Int, g2: Int, b2: Int): Double {
        val dr = (r1 - r2).toDouble()
        val dg = (g1 - g2).toDouble()
        val db = (b1 - b2).toDouble()
        return sqrt(dr * dr + dg * dg + db * db)
    }

    private fun hueDistance(h1: Float, h2: Float): Float {
        val diff = abs(h1 - h2) % 360f
        return if (diff > 180f) 360f - diff else diff
    }

    internal fun argbToHsl(argb: Int): FloatArray =
        rgbToHsl((argb ushr 16) and 0xFF, (argb ushr 8) and 0xFF, argb and 0xFF)

    internal fun rgbToHsl(r: Int, g: Int, b: Int): FloatArray {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val maxC = max(rf, max(gf, bf))
        val minC = min(rf, min(gf, bf))
        val delta = maxC - minC
        val l = (maxC + minC) / 2f
        val s = if (delta == 0f) 0f else delta / (1f - abs(2f * l - 1f))
        val h = when {
            delta == 0f -> 0f
            maxC == rf -> 60f * (((gf - bf) / delta) % 6f)
            maxC == gf -> 60f * (((bf - rf) / delta) + 2f)
            else -> 60f * (((rf - gf) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }
        return floatArrayOf(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
    }

    internal fun hslToArgb(h: Float, s: Float, l: Float): Int {
        val hue = ((h % 360f) + 360f) % 360f
        val sat = s.coerceIn(0f, 1f)
        val light = l.coerceIn(0f, 1f)
        val c = (1f - abs(2f * light - 1f)) * sat
        val x = c * (1f - abs((hue / 60f) % 2f - 1f))
        val m = light - c / 2f
        val (r1, g1, b1) = when {
            hue < 60f -> Triple(c, x, 0f)
            hue < 120f -> Triple(x, c, 0f)
            hue < 180f -> Triple(0f, c, x)
            hue < 240f -> Triple(0f, x, c)
            hue < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
