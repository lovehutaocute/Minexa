package com.mineserve.mobile.runtime

/**
 * 清洗 PTY / 终端原始字节流中的 ANSI CSI / OSC 转义序列与回车符，
 * 生成适合写入 `latest.log` 与喂给 `ConsoleLineParser` 的纯文本行。
 */
object ConsoleAnsiStripper {
    private val CSI_REGEX = Regex("\\x1B\\[[0-?]*[ -/]*[@-~]")
    private val OSC_REGEX = Regex("\\x1B\\][^\\x07\\x1B]*(?:\\x07|\\x1B\\\\)")
    private val ESC_SINGLE_REGEX = Regex("\\x1B[@-Z\\\\-_]")

    fun stripLine(raw: String): String {
        val noOsc = OSC_REGEX.replace(raw, "")
        val noCsi = CSI_REGEX.replace(noOsc, "")
        val noEsc = ESC_SINGLE_REGEX.replace(noCsi, "")
        val filtered = noEsc.filter { ch ->
            ch == '\r' || ch == '\t' || (ch.code >= 0x20 && ch.code != 0x7F)
        }
        // 终端进度条常用 '\r' 回到行首覆盖前面内容（含末尾携带 '\r' 的行）：取最后一个非空覆盖段
        return if ('\r' in filtered) {
            filtered.split('\r').lastOrNull { it.isNotEmpty() }.orEmpty()
        } else {
            filtered
        }
    }
}
