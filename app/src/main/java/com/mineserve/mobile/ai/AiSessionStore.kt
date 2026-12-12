package com.mineserve.mobile.ai

import android.content.Context
import com.mineserve.ai.api.AiAuditEntry
import com.mineserve.ai.api.AiExecutionPhase
import com.mineserve.ai.api.AiSession
import com.mineserve.ai.api.AiToolCallStatus
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 多会话检查点与操作审计日志的原子落盘存储。
 *
 * - 每个会话独立保存在 `filesDir/ai-agent/sessions/<id>.json`，单次工具执行完成即原子落盘；
 * - App 被强杀或断电重启后，若某会话落盘时仍处于 `Thinking`/`RunningTool`/`WaitingApproval`，
 *   加载时自动转为 `Interrupted`，触发 UI 的「一键恢复继续」提示条。
 */
class AiSessionStore(private val baseDir: File) {

    constructor(context: Context) : this(File(context.filesDir, "ai-agent"))

    private val sessionsDir get() = File(baseDir, "sessions")
    private val auditFile get() = File(baseDir, "audit.json")

    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    fun listSessions(): List<AiSession> = synchronized(lock) {
        val dir = sessionsDir
        if (!dir.isDirectory) return emptyList()
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.mapNotNull { f ->
                runCatching { json.decodeFromString<AiSession>(f.readText(Charsets.UTF_8)) }.getOrNull()
            }
            ?.sortedByDescending { it.updatedAtMs }
            ?: emptyList()
    }

    /**
     * 冷启动恢复检查：若会话上次落盘时尚在执行中，将其标记为 [AiExecutionPhase.Interrupted]，
     * 保留当前步骤号与未完成的后台 jobId，供用户一键恢复。
     */
    fun listSessionsRecoveringInterrupted(): List<AiSession> {
        val raw = listSessions()
        val now = System.currentTimeMillis()
        return raw.map { s ->
            val phase = s.executionState.phase
            val hasStaleInFlight = s.messages.any { msg ->
                msg.isStreaming || msg.toolCalls.any {
                    it.status == AiToolCallStatus.Running || it.status == AiToolCallStatus.PendingApproval
                }
            }
            val wasActivePhase = phase == AiExecutionPhase.Thinking ||
                phase == AiExecutionPhase.RunningTool ||
                phase == AiExecutionPhase.WaitingApproval
            if (wasActivePhase || hasStaleInFlight) {
                val cleanedMessages = s.messages.map { msg ->
                    val cleanedCalls = msg.toolCalls.map { tc ->
                        if (tc.status == AiToolCallStatus.Running || tc.status == AiToolCallStatus.PendingApproval) {
                            tc.copy(
                                status = AiToolCallStatus.Cancelled,
                                finishedAtMs = if (tc.finishedAtMs > 0L) tc.finishedAtMs else now,
                                resultText = tc.resultText.ifBlank { "执行已暂停或因应用退出中断" }
                            )
                        } else tc
                    }
                    msg.copy(isStreaming = false, toolCalls = cleanedCalls)
                }
                val recovered = s.copy(
                    messages = cleanedMessages,
                    executionState = if (wasActivePhase) {
                        s.executionState.copy(
                            phase = AiExecutionPhase.Interrupted,
                            activeToolName = "",
                            activeToolDisplayName = "",
                            pendingApprovalCallId = null,
                            message = "上次执行因应用退出或中断而暂停，可点击继续恢复"
                        )
                    } else s.executionState
                )
                saveSession(recovered)
                recovered
            } else {
                s
            }
        }
    }

    fun saveSession(session: AiSession) = synchronized(lock) {
        val dir = sessionsDir.apply { mkdirs() }
        val safeId = session.id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            .ifEmpty { "session" }
        val target = File(dir, "$safeId.json")
        atomicWrite(target, json.encodeToString(session))
    }

    fun deleteSession(sessionId: String) = synchronized(lock) {
        val safeId = sessionId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        if (safeId.isNotEmpty()) {
            File(sessionsDir, "$safeId.json").delete()
        }
    }

    fun loadAuditLog(): List<AiAuditEntry> = synchronized(lock) {
        if (!auditFile.isFile) return emptyList()
        runCatching {
            json.decodeFromString<List<AiAuditEntry>>(auditFile.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
    }

    fun appendAuditEntry(entry: AiAuditEntry): List<AiAuditEntry> = synchronized(lock) {
        val updated = (listOf(entry) + loadAuditLog()).take(MAX_AUDIT_ENTRIES)
        atomicWrite(auditFile, json.encodeToString(updated))
        updated
    }

    fun clearAuditLog() = synchronized(lock) {
        if (auditFile.exists()) auditFile.delete()
    }

    private fun atomicWrite(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (target.exists() && !target.delete()) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        } else if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        private const val MAX_AUDIT_ENTRIES = 200
    }
}
