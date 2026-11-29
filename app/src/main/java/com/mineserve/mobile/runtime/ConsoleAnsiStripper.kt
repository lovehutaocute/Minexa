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
        // 终端进度条常用 '\r' 回到行首覆盖前面内容：保留最后一个有效覆盖段
        val lastCr = noEsc.lastIndexOf('\r')
        val effective = if (lastCr >= 0 && lastCr < noEsc.length - 1) {
            noEsc.substring(lastCr + 1)
        } else {
            noEsc.replace("\r", "")
        }
        return effective.filter { ch -> ch == '\t' || ch.code >= 0x20 }
    }
}
