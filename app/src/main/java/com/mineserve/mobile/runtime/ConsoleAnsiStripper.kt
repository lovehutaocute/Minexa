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
        var hasEsc = false
        var hasCr = false
        var hasControl = false
        for (i in 0 until raw.length) {
            val ch = raw[i]
            when {
                ch == '\u001B' -> hasEsc = true
                ch == '\r' -> hasCr = true
                ch != '\t' && (ch.code < 0x20 || ch.code == 0x7F) -> hasControl = true
            }
        }
        // 绝大多数普通日志行不含 ESC / CR / 控制字符，零分配直接返回，避免高频创建原生 ICU RegexMatcher
        if (!hasEsc && !hasCr && !hasControl) return raw

        val afterEsc = if (hasEsc) {
            val noOsc = OSC_REGEX.replace(raw, "")
            val noCsi = CSI_REGEX.replace(noOsc, "")
            ESC_SINGLE_REGEX.replace(noCsi, "")
        } else {
            raw
        }

        val filtered = if (hasEsc || hasControl) {
            var needsFilter = false
            for (i in 0 until afterEsc.length) {
                val ch = afterEsc[i]
                if (ch != '\r' && ch != '\t' && (ch.code < 0x20 || ch.code == 0x7F)) {
                    needsFilter = true
                    break
                }
            }
            if (needsFilter) {
                buildString(afterEsc.length) {
                    for (i in 0 until afterEsc.length) {
                        val ch = afterEsc[i]
                        if (ch == '\r' || ch == '\t' || (ch.code >= 0x20 && ch.code != 0x7F)) {
                            append(ch)
                        }
                    }
                }
            } else {
                afterEsc
            }
        } else {
            afterEsc
        }

        // 终端进度条常用 '\r' 回到行首覆盖前面内容（含末尾携带 '\r' 的行）：取最后一个非空覆盖段
        if (!hasCr || filtered.indexOf('\r') < 0) return filtered
        var end = filtered.length
        while (end > 0) {
            val prevCr = filtered.lastIndexOf('\r', end - 1)
            val start = prevCr + 1
            if (start < end) {
                return if (start == 0 && end == filtered.length) filtered else filtered.substring(start, end)
            }
            end = prevCr
        }
        return ""
    }
}
