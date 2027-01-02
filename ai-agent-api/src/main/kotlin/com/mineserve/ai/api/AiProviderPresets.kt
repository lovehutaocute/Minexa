package com.mineserve.ai.api

/**
 * 常用大模型供应商预设列表（用户可一键填充后按需自定义 API 地址与模型名）。
 */
object AiProviderPresets {

    val all: List<AiProviderPreset> = listOf(
        AiProviderPreset(
            id = "openai",
            displayName = "OpenAI",
            protocol = AiProtocol.OpenAiCompatible,
            defaultBaseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-4o"
        ),
        AiProviderPreset(
            id = "deepseek",
            displayName = "DeepSeek",
            protocol = AiProtocol.OpenAiCompatible,
            defaultBaseUrl = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-chat"
        ),
        AiProviderPreset(
            id = "anthropic",
            displayName = "Anthropic Claude",
            protocol = AiProtocol.Anthropic,
            defaultBaseUrl = "https://api.anthropic.com",
            defaultModel = "claude-sonnet-4-20250514"
        ),
        AiProviderPreset(
            id = "gemini",
            displayName = "Google Gemini",
            protocol = AiProtocol.Gemini,
            defaultBaseUrl = "https://generativelanguage.googleapis.com",
            defaultModel = "gemini-2.5-flash"
        ),
        AiProviderPreset(
            id = "siliconflow",
            displayName = "硅基流动 SiliconFlow",
            protocol = AiProtocol.OpenAiCompatible,
            defaultBaseUrl = "https://api.siliconflow.cn/v1",
            defaultModel = "Qwen/Qwen2.5-72B-Instruct"
        ),
        AiProviderPreset(
            id = "zhipu",
            displayName = "智谱 BigModel",
            protocol = AiProtocol.OpenAiCompatible,
            defaultBaseUrl = "https://open.bigmodel.cn/api/paas/v4",
            defaultModel = "glm-4-plus"
        ),
        AiProviderPreset(
            id = "qwen",
            displayName = "通义千问 DashScope",
            protocol = AiProtocol.OpenAiCompatible,
            defaultBaseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            defaultModel = "qwen-plus"
        ),
        AiProviderPreset(
            id = "openrouter",
            displayName = "OpenRouter",
            protocol = AiProtocol.OpenAiCompatible,
            defaultBaseUrl = "https://openrouter.ai/api/v1",
            defaultModel = "anthropic/claude-sonnet-4"
        ),
        AiProviderPreset(
            id = "aiapi-network",
            displayName = "AI API (aiapi.network)",
            protocol = AiProtocol.OpenAiCompatible,
            defaultBaseUrl = "https://api.aiapi.network/v1",
            defaultModel = "gpt-6.1-terra"
        ),
        AiProviderPreset(
            id = "ollama",
            displayName = "本地 Ollama / LAN",
            protocol = AiProtocol.OpenAiCompatible,
            defaultBaseUrl = "http://127.0.0.1:11434/v1",
            defaultModel = "qwen2.5:14b",
            requiresApiKey = false
        ),
        AiProviderPreset(
            id = "custom",
            displayName = "自定义 OpenAI 兼容 / 中转站",
            protocol = AiProtocol.OpenAiCompatible,
            defaultBaseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-4o-mini"
        )
    )

    fun byId(id: String): AiProviderPreset =
        all.firstOrNull { it.id == id } ?: all.last()
}
