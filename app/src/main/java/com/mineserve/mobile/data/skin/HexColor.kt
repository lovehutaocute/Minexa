package com.mineserve.mobile.data.skin

import androidx.compose.ui.graphics.Color

/**
 * 十六进制颜色解析工具（`#RRGGBB` / `#AARRGGBB`）。
 *
 * 主题包来自外部，非法格式统一返回 null，绝不抛出异常。
 */
private val HEX = Regex("^#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")

/** 解析 `#RRGGBB` / `#AARRGGBB` 为 Compose [Color]。 */
fun parseHexColor(s: String?): Color? = parseHexArgb(s)?.let { Color(it) }

/** 解析 `#RRGGBB` / `#AARRGGBB` 为 Android ARGB Int（6 位自动补齐不透明 alpha）。 */
fun parseHexArgb(s: String?): Int? {
    if (s == null || !HEX.matches(s)) return null
    val h = s.substring(1)
    // 8 位色值可能超过 Int.MAX_VALUE，必须先走 toLong(16) 再截断。
    val argb = h.toLong(16).toInt()
    return if (h.length == 6) argb or 0xFF000000.toInt() else argb
}
