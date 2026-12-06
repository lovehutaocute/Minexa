package com.mineserve.mobile.ui

/** Background-safe log translation and keyword classification. */
object TerminalLogProcessor {
    private val ERROR_LEVEL_RE = Regex(
        """(?:\[(?:[^\]]*/)?(?:ERROR|FATAL|SEVERE)\]|\[\d{4}-\d{2}-\d{2}[^\]]*\s(?:ERROR|FATAL)\]|\[\d{2}:\d{2}:\d{2}\s+(?:ERROR|FATAL|SEVERE)\]|^\s*(?:ERROR|FATAL|SEVERE):)""",
        RegexOption.IGNORE_CASE
    )
    private val WARN_LEVEL_RE = Regex(
        """(?:\[(?:[^\]]*/)?(?:WARN|WARNING)\]|\[\d{4}-\d{2}-\d{2}[^\]]*\s(?:WARN|WARNING)\]|\[\d{2}:\d{2}:\d{2}\s+(?:WARN|WARNING)\]|^\s*(?:WARN|WARNING):)""",
        RegexOption.IGNORE_CASE
    )
    private val INFO_LEVEL_RE = Regex(
        """(?:\[(?:[^\]]*/)?INFO\]|\[\d{4}-\d{2}-\d{2}[^\]]*\sINFO\]|\[\d{2}:\d{2}:\d{2}\s+INFO\])""",
        RegexOption.IGNORE_CASE
    )
    private val DEBUG_LEVEL_RE = Regex(
        """(?:\[(?:[^\]]*/)?DEBUG\]|\[\d{4}-\d{2}-\d{2}[^\]]*\sDEBUG\]|\[\d{2}:\d{2}:\d{2}\s+DEBUG\])""",
        RegexOption.IGNORE_CASE
    )

    fun process(line: String, translate: Boolean): TerminalDisplayLine {
        val text = if (translate) TerminalLogTranslator.translate(line) else line
        return TerminalDisplayLine(text, classify(raw = line, display = text))
    }

    private fun classify(raw: String, display: String): TerminalLogTone = when {
        raw.startsWith("$ ") || raw.startsWith("> ") -> TerminalLogTone.Command
        display.contains("错误：") ||
            ERROR_LEVEL_RE.containsMatchIn(raw) ||
            raw.contains("Exception", true) ||
            raw.contains("failed", true) -> TerminalLogTone.Error
        display.contains("警告：") ||
            WARN_LEVEL_RE.containsMatchIn(raw) ||
            raw.contains("warning", true) -> TerminalLogTone.Warning
        display.contains("启动完成") ||
            display.contains("下载完成") ||
            raw.contains("Server started", true) -> TerminalLogTone.Success
        raw.contains("[bootstrap]", true) ||
            raw.contains("[download]", true) ||
            raw.contains("[import]", true) -> TerminalLogTone.Download
        INFO_LEVEL_RE.containsMatchIn(raw) || display.contains("信息：") -> TerminalLogTone.Info
        DEBUG_LEVEL_RE.containsMatchIn(raw) || display.contains("调试：") -> TerminalLogTone.Debug
        else -> TerminalLogTone.Default
    }
}
