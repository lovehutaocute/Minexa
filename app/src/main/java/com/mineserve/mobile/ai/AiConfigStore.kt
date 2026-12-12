package com.mineserve.mobile.ai

import android.content.Context
import com.mineserve.ai.api.AiAgentSettings
import com.mineserve.ai.api.AiProviderProfile
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * AI Agent 配置与多供应商 Profile 持久化（不含任何明文 API Key）。
 * 存放在 `filesDir/ai-agent/config.json`，与主配置 `McConfig` 隔离。
 */
class AiConfigStore(private val file: File) {

    constructor(context: Context) : this(File(File(context.filesDir, "ai-agent"), "config.json"))

    @Serializable
    data class Snapshot(
        val settings: AiAgentSettings = AiAgentSettings(),
        val profiles: List<AiProviderProfile> = emptyList()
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
