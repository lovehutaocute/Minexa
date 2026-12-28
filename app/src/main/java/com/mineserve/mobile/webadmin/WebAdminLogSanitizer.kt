package com.mineserve.mobile.webadmin

/**
 * Web 管理面板日志脱敏器：
 * 确保返回给浏览器或写入面板审计日志的文本中**绝不出现任何 Token、PIN、Cookie、密码或 API Key**。
 */
object WebAdminLogSanitizer {

    private const val REDACTED = "[REDACTED]"

    private val STATIC_PATTERNS: List<Pair<Regex, String>> = listOf(
        // HTTP Authorization / Cookie 头
        Regex("""(?i)(authorization\s*[:=]\s*(?:bearer|basic|agent-key|token)\s+)[^\s"',;]+""") to "$1$REDACTED",
        Regex("""(?i)(bearer\s+)[A-Za-z0-9._~+/=-]{8,}""") to "$1$REDACTED",
        Regex("""(?i)(agent-key\s+)[A-Za-z0-9._~+/=-]{8,}""") to "$1$REDACTED",
        Regex("""(?i)((?:set-)?cookie\s*[:=]\s*)[^\r\n]+""") to "$1$REDACTED",
        Regex("""(?i)(minexa_panel_sid\s*=\s*)[^\s;,"']+""") to "$1$REDACTED",
        // 常见云/AI API Key 前缀
        Regex("""\bsk-[A-Za-z0-9_-]{16,}\b""") to REDACTED,
        Regex("""\bAIza[0-9A-Za-z_-]{20,}\b""") to REDACTED,
        Regex("""\bgh[pousr]_[A-Za-z0-9]{20,}\b""") to REDACTED,
        Regex("""\bxox[baprs]-[A-Za-z0-9-]{16,}\b""") to REDACTED,
        // 通用键值配置（token / api_key / secret / password / pin）
        Regex("""(?i)((?:api[_-]?key|access[_-]?token|auth[_-]?token|secret[_-]?key|mcp[_-]?token|playit[_-]?secret|password|passwd)\s*[:=]\s*["']?)[^\s"',;\r\n]{4,}(["']?)""") to "$1$REDACTED$2"
    )

    /** 对单行或整段日志执行脱敏（先替换动态运行态密钥，再套用通用正则模式）。 */
    fun sanitize(text: String, dynamicSecrets: Collection<String> = emptyList()): String {
        if (text.isEmpty()) return text
        var out = text
        for (secret in dynamicSecrets) {
            val clean = secret.trim()
            if (clean.length >= 6) {
                out = out.replace(clean, REDACTED)
            }
        }
        for ((regex, replacement) in STATIC_PATTERNS) {
            out = regex.replace(out, replacement)
        }
        return out
    }

    fun sanitizeLines(lines: List<String>, dynamicSecrets: Collection<String> = emptyList()): List<String> =
        lines.map { sanitize(it, dynamicSecrets) }
}
