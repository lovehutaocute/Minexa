package com.mineserve.mobile.ai

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.mineserve.ai.api.AiAgentSettings
import com.mineserve.ai.api.AiAuditEntry
import com.mineserve.ai.api.AiDiagnosticReportInfo
import com.mineserve.mobile.McApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 纯 JVM 可测的隐私与凭据自动脱敏器。
 * 保证生成的诊断 TXT 不会泄漏用户 API Key、密码、Token、邮箱、手机号或公网 IP。
 */
object SensitiveDataRedactor {

    private val PATTERNS: List<Pair<Regex, String>> = listOf(
        // OpenAI / DeepSeek / Anthropic / Gemini / Tavily / GitHub Token
        Regex("""\bsk-ant-[A-Za-z0-9_\-]{12,}\b""") to "[REDACTED_API_KEY]",
        Regex("""\bsk-[A-Za-z0-9_\-]{12,}\b""") to "[REDACTED_API_KEY]",
        Regex("""\bAIza[A-Za-z0-9_\-]{20,}\b""") to "[REDACTED_API_KEY]",
        Regex("""\btvly-[A-Za-z0-9_\-]{12,}\b""") to "[REDACTED_API_KEY]",
        Regex("""\bghp_[A-Za-z0-9]{16,}\b""") to "[REDACTED_TOKEN]",
        Regex("""\bgithub_pat_[A-Za-z0-9_]{20,}\b""") to "[REDACTED_TOKEN]",
        // Bearer / Basic / x-api-key 请求头
        Regex("""(?i)(Bearer\s+)[A-Za-z0-9._\-+/=]{8,}""") to "$1[REDACTED_TOKEN]",
        Regex("""(?i)(x-api-key\s*[:=]\s*)\S+""") to "$1[REDACTED_API_KEY]",
        // 常见配置键（密码、密钥、令牌）
        Regex("""(?i)\b(rcon\.password|password|passwd|pwd|secret|api_key|apikey|access_token|refresh_token|auth_token|token)\s*([:=])\s*([^\s,"'\]}]+)""") to "$1$2[REDACTED]",
        // 邮箱地址
        Regex("""\b[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}\b""") to "[REDACTED_EMAIL]",
        // 中国大陆手机号
        Regex("""(?<!\d)1[3-9]\d{9}(?!\d)""") to "[REDACTED_PHONE]"
    )

    private val IPV4_REGEX = Regex("""\b(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})\b""")

    fun redact(raw: String): Pair<String, Int> {
        var text = raw
        var count = 0
        for ((regex, replacement) in PATTERNS) {
            val matches = regex.findAll(text).count()
            if (matches > 0) {
                count += matches
                text = regex.replace(text, replacement)
            }
        }
        // 仅对公网 IPv4 脱敏，保留 127.x / 10.x / 192.168.x / 172.16-31.x / 0.0.0.0 便于本地网络排错
        text = IPV4_REGEX.replace(text) { m ->
            val a = m.groupValues[1].toIntOrNull() ?: 999
            val b = m.groupValues[2].toIntOrNull() ?: 999
            val c = m.groupValues[3].toIntOrNull() ?: 999
            val d = m.groupValues[4].toIntOrNull() ?: 999
            val validOctets = a in 0..255 && b in 0..255 && c in 0..255 && d in 0..255
            val isPrivateOrSpecial = a == 0 || a == 10 || a == 127 ||
                (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) ||
                (a == 169 && b == 254)
            if (validOctets && !isPrivateOrSpecial) {
                count++
                "[REDACTED_PUBLIC_IP]"
            } else {
                m.value
            }
        }
        return text to count
    }
}

/**
 * 智能异常诊断 TXT 报告生成器：
 * - 全部设备信息、权限状态与最近日志均从宿主实时真实采集，绝不编造；
 * - 写入前强制经过 [SensitiveDataRedactor] 自动脱敏；
 * - 仅保存在应用私有目录 `filesDir/ai-agent/diagnostics/`，未经用户主动点击绝不上传或外发。
 */
class AiDiagnosticReporter(private val app: McApplication) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    val diagnosticsDir: File
        get() = File(app.filesDir, "ai-agent/diagnostics").apply { mkdirs() }

    fun generateReport(
        argumentsJson: String,
        settings: AiAgentSettings,
        runtimeVersion: String,
        envSnapshot: String,
        recentAudit: List<AiAuditEntry>
    ): AiDiagnosticReportInfo {
        val args = runCatching {
            if (argumentsJson.isBlank()) JsonObject(emptyMap())
            else (json.parseToJsonElement(argumentsJson) as? JsonObject) ?: JsonObject(emptyMap())
        }.getOrElse { JsonObject(emptyMap()) }

        fun strArg(key: String, fallback: String = ""): String =
            (args[key] as? JsonPrimitive)?.content?.trim().orEmpty().ifEmpty { fallback }

        fun listArg(key: String): List<String> = when (val el = args[key]) {
            is JsonArray -> el.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }.filter { it.isNotEmpty() }
            is JsonPrimitive -> el.content.lines().map { it.trim() }.filter { it.isNotEmpty() }
            else -> emptyList()
        }

        val now = System.currentTimeMillis()
        val timeStamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
        val readableTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.getDefault()).format(Date(now))
        val title = strArg("title", "发现应用问题，已生成反馈报告").take(80)
        val symptom = strArg("symptom", "未填写具体现象")
        val steps = listArg("steps").ifEmpty { listArg("steps_taken") }
        val confirmedCauses = listArg("confirmed_causes")
        val suspectedCauses = listArg("suspected_causes")
        val involvedPermissions = listArg("involved_permissions")
        val impactScope = strArg("impact_scope", "待进一步确认")
        val suggestedFix = strArg("suggested_fix", "请结合日志与复现步骤进一步排查")
        val observedErrors = strArg("observed_errors", "")

        val realPermissions = collectRealPermissionSnapshot()
        val realAppCrashTail = readRealCrashLogTail()
        val realFailedAudit = recentAudit.filter { !it.ok }.take(10)

        val pkgInfo = runCatching {
            @Suppress("DEPRECATION")
            app.packageManager.getPackageInfo(app.packageName, 0)
        }.getOrNull()
        val appVerName = pkgInfo?.versionName ?: "unknown"
        val appVerCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo?.longVersionCode ?: 0L
        } else {
            @Suppress("DEPRECATION")
            (pkgInfo?.versionCode ?: 0).toLong()
        }

        val rawReport = buildString {
            appendLine("============================================================")
            appendLine("Mineoxa 应用问题反馈报告（隐私已自动隐藏 · 请确认后发送给作者）")
            appendLine("============================================================")
            appendLine("报告标题：$title")
            appendLine("生成时间：$readableTime")
            appendLine("应用版本：$appVerName (versionCode=$appVerCode, package=${app.packageName})")
            appendLine("AI 运行时：v$runtimeVersion · 操作模式=${settings.operationMode.name} · 权限档位=${settings.permissionMode.name}")
            appendLine("设备信息：${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) / ABI=${Build.SUPPORTED_ABIS.joinToString(",")}")
            appendLine()
            appendLine("【1. 问题现象】")
            appendLine(symptom)
            appendLine()
            appendLine("【2. 复现 / 操作步骤】")
            if (steps.isEmpty()) {
                appendLine("- （未提供具体步骤）")
            } else {
                steps.forEachIndexed { idx, s -> appendLine("${idx + 1}. $s") }
            }
            appendLine()
            appendLine("【3. 原因定位（严格区分已确认与推测性原因）】")
            appendLine("▶ 已确认的问题（有实证依据）：")
            if (confirmedCauses.isEmpty()) {
                appendLine("  - （暂未有百分百确认的根因，以下列出推测方向）")
            } else {
                confirmedCauses.forEach { appendLine("  - $it") }
            }
            appendLine("▶ 推测性原因（需结合日志/作者进一步核实）：")
            if (suspectedCauses.isEmpty()) {
                appendLine("  - （无额外推测）")
            } else {
                suspectedCauses.forEach { appendLine("  - $it") }
            }
            appendLine()
            appendLine("【4. 涉及权限与真实系统状态（实时采集，非模型猜测）】")
            if (involvedPermissions.isNotEmpty()) {
                appendLine("本次问题可能涉及的权限：${involvedPermissions.joinToString(", ")}")
            }
            realPermissions.forEach { (k, v) -> appendLine("- $k: $v") }
            appendLine()
            appendLine("【5. 影响范围】")
            appendLine(impactScope)
            appendLine()
            appendLine("【6. 建议修复方案】")
            appendLine(suggestedFix)
            appendLine()
            appendLine("【7. 当前实时运行环境快照】")
            appendLine(envSnapshot)
            appendLine()
            appendLine("【8. 本次任务中实际观测到的错误/异常记录】")
            if (observedErrors.isNotBlank()) {
                appendLine(observedErrors)
            } else {
                appendLine("（AI 未附加额外观察摘录，详见下方自动采集的真实审计与崩溃日志）")
            }
            appendLine()
            appendLine("【9. 真实工具执行失败审计记录（最多最近 10 条）】")
            if (realFailedAudit.isEmpty()) {
                appendLine("（本次无失败的工具审计记录）")
            } else {
                realFailedAudit.forEach { e ->
                    appendLine("- [${e.toolName}] outcome=${e.approvalOutcome}, duration=${e.durationMs}ms, args=${e.argumentsSummary}")
                    appendLine("  result=${e.resultSummary}")
                }
            }
            appendLine()
            appendLine("【10. 真实应用崩溃日志尾部（crash_log.txt）】")
            appendLine(realAppCrashTail)
            appendLine("============================================================")
            appendLine("隐私声明：本文件仅保存在本地，未自动上传。敏感凭据与公网 IP 已自动脱敏。")
        }

        val (redactedText, redactedCount) = SensitiveDataRedactor.redact(rawReport)
        val fileName = "minexa-diag-$timeStamp.txt"
        val outFile = File(diagnosticsDir, fileName)
        outFile.writeText(redactedText, Charsets.UTF_8)

        return AiDiagnosticReportInfo(
            id = "diag-${UUID.randomUUID().toString().take(8)}",
            fileName = fileName,
            filePath = outFile.absolutePath,
            title = title,
            summary = symptom.lineSequence().firstOrNull()?.take(120).orEmpty(),
            createdAtMs = now,
            sizeBytes = outFile.length(),
            redactedCount = redactedCount
        )
    }

    private fun collectRealPermissionSnapshot(): Map<String, String> = linkedMapOf(
        "所有文件访问权限 (MANAGE_EXTERNAL_STORAGE)" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) "已授予" else "未授予"
        } else {
            val granted = ContextCompat.checkSelfPermission(app, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            if (granted) "已授予 (旧版存储)" else "未授予 (旧版存储)"
        },
        "通知权限 (POST_NOTIFICATIONS)" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (granted) "已授予" else "未授予"
        } else {
            "系统版本 < Android 13（默认允许）"
        },
        "电池优化豁免 (IGNORE_BATTERY_OPTIMIZATIONS)" to runCatching {
            val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm?.isIgnoringBatteryOptimizations(app.packageName) == true) "已豁免（后台保活较稳）" else "未豁免（可能受 Doze/厂商杀后台影响）"
        }.getOrDefault("查询失败"),
        "精确闹钟权限 (SCHEDULE_EXACT_ALARM)" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val am = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                if (am?.canScheduleExactAlarms() == true) "已授予" else "未授予（定时任务降级为非精确闹钟）"
            }.getOrDefault("查询失败")
        } else {
            "系统版本 < Android 12（默认允许）"
        },
        "悬浮窗权限 (SYSTEM_ALERT_WINDOW，可选)" to runCatching {
            if (Settings.canDrawOverlays(app)) "已授予" else "未授予（不影响 AI 与核心功能）"
        }.getOrDefault("查询失败")
    )

    private fun readRealCrashLogTail(): String {
        val candidates = listOf(app.crashLogFile, File(app.filesDir, "home/crash_log_read.txt"))
        val existing = candidates.firstOrNull { it.isFile && it.length() > 0L }
            ?: return "（本地暂无未清理的崩溃日志 crash_log.txt）"
        return runCatching {
            val text = existing.readText(Charsets.UTF_8)
            val header = "[来源：${existing.name}]\n"
            if (text.length <= 4000) header + text
            else header + "...[已省略前文 ${text.length - 4000} 字符]...\n" + text.takeLast(4000)
        }.getOrElse { "（读取 ${existing.name} 失败：${it.message}）" }
    }

    companion object {
        /** 仅在用户主动点击「分享给作者」时调用，通过系统分享面板将本地脱敏 TXT 发出。 */
        fun buildShareIntent(context: Context, report: AiDiagnosticReportInfo): Intent? {
            val file = File(report.filePath)
            if (!file.isFile) return null
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            return Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "[Mineoxa 诊断反馈] ${report.title}")
                putExtra(Intent.EXTRA_TEXT, "这是 Mineoxa AI 诊断工具生成的已脱敏诊断文件（${report.fileName}），请查收。")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }
}
