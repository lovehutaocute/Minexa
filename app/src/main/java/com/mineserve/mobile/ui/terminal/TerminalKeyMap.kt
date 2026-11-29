package com.mineserve.mobile.ui.terminal

/** 终端特殊按键枚举（映射为标准 VT100/ANSI 控制字节序列）。 */
enum class TerminalSpecialKey {
    Esc,
    Tab,
    Up,
    Down,
    Left,
    Right,
    Home,
    End,
    PageUp,
    PageDown,
    Backspace,
    Enter,
    Interrupt,
    Eof
}

/**
 * 纯 Kotlin 终端按键编码器：
 * - 支持粘滞 CTRL / ALT 修饰键与单字符组合（如 Ctrl+C -> 0x03, Alt+b -> ESC b）
 * - 支持常见 VT 导航与控制键转义序列
 */
object TerminalKeyMap {

    fun encodeSpecialKey(
        key: TerminalSpecialKey,
        ctrl: Boolean = false,
        alt: Boolean = false
    ): ByteArray {
        val base = when (key) {
            TerminalSpecialKey.Esc -> byteArrayOf(0x1B)
            TerminalSpecialKey.Tab -> byteArrayOf(0x09)
            TerminalSpecialKey.Up -> csiArrow('A', ctrl, alt)
            TerminalSpecialKey.Down -> csiArrow('B', ctrl, alt)
            TerminalSpecialKey.Right -> csiArrow('C', ctrl, alt)
            TerminalSpecialKey.Left -> csiArrow('D', ctrl, alt)
            TerminalSpecialKey.Home -> "\u001B[H".toByteArray(Charsets.US_ASCII)
            TerminalSpecialKey.End -> "\u001B[F".toByteArray(Charsets.US_ASCII)
            TerminalSpecialKey.PageUp -> "\u001B[5~".toByteArray(Charsets.US_ASCII)
            TerminalSpecialKey.PageDown -> "\u001B[6~".toByteArray(Charsets.US_ASCII)
            TerminalSpecialKey.Backspace -> byteArrayOf(if (ctrl) 0x08 else 0x7F)
            TerminalSpecialKey.Enter -> byteArrayOf(0x0D)
            TerminalSpecialKey.Interrupt -> byteArrayOf(0x03)
            TerminalSpecialKey.Eof -> byteArrayOf(0x04)
        }
        if (alt && key !in setOf(
                TerminalSpecialKey.Up,
                TerminalSpecialKey.Down,
                TerminalSpecialKey.Left,
                TerminalSpecialKey.Right,
                TerminalSpecialKey.Esc
            )
        ) {
            return byteArrayOf(0x1B) + base
        }
        return base
    }

    fun encodeText(data: String, ctrl: Boolean, alt: Boolean): ByteArray {
        if (data.isEmpty()) return ByteArray(0)
        if (data.length == 1 && (ctrl || alt)) {
            var code = data[0].code
            if (ctrl) {
                if (code in 'a'.code..'z'.code) code -= 0x20
                if (code in '@'.code..'_'.code) {
                    val ctrlByte = (code and 0x1F).toByte()
                    return if (alt) byteArrayOf(0x1B, ctrlByte) else byteArrayOf(ctrlByte)
                }
            }
            if (alt) {
                return byteArrayOf(0x1B) + data.toByteArray(Charsets.UTF_8)
            }
        }
        return data.toByteArray(Charsets.UTF_8)
    }

    private fun csiArrow(dir: Char, ctrl: Boolean, alt: Boolean): ByteArray {
        val mod = when {
            ctrl && alt -> ";7"
            ctrl -> ";5"
            alt -> ";3"
            else -> ""
        }
        val seq = if (mod.isEmpty()) "\u001B[$dir" else "\u001B[1$mod$dir"
        return seq.toByteArray(Charsets.US_ASCII)
    }
}
