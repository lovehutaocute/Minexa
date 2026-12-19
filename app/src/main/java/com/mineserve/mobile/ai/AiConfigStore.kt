package com.mineserve.mobile.ai

import android.content.Context
import com.mineserve.ai.api.AiAgentSettings
import com.mineserve.ai.api.AiProviderProfile
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 宿主侧 AI 界面与系统悬浮窗偏好（独立于 `ai-agent-api` 的 ABI 契约，避免破坏动态 DEX 二进制兼容）。
 */
@Serializable
data class AiHostUiPrefs(
    /** AI 智能体界面动态背景光晕效果（默认开启，细腻低饱和呼吸光场）。 */
    val ambientGlowEnabled: Boolean = true,
    /** 应用退至后台后通过系统悬浮窗实时展示 AI Agent 运行进度（需悬浮窗权限，默认关闭）。 */
    val backgroundOverlayEnabled: Boolean = false
)

/**
 * AI Agent 配置与多供应商 Profile 持久化（不含任何明文 API Key）。
 * 存放在 `filesDir/ai-agent/config.json`，与主配置 `McConfig` 隔离。
 */
class AiConfigStore(private val file: File) {

    constructor(context: Context) : this(File(File(context.filesDir, "ai-agent"), "config.json"))

    @Serializable
    data class Snapshot(
        val settings: AiAgentSettings = AiAgentSettings(),
        val profiles: List<AiProviderProfile> = emptyList(),
        val uiPrefs: AiHostUiPrefs = AiHostUiPrefs()
    )

    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun load(): Snapshot = synchronized(lock) {
        if (!file.isFile) return Snapshot()
        runCatching {
            json.decodeFromString<Snapshot>(file.readText(Charsets.UTF_8))
        }.getOrDefault(Snapshot())
    }

    fun save(snapshot: Snapshot) {
        synchronized(lock) {
            val parent = file.parentFile ?: return
            parent.mkdirs()
            val tmp = File(parent, "${file.name}.tmp")
            val text = json.encodeToString(snapshot)
            tmp.writeText(text, Charsets.UTF_8)
            if (file.exists() && !file.delete()) {
                file.writeText(text, Charsets.UTF_8)
                tmp.delete()
            } else if (!tmp.renameTo(file)) {
                file.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
