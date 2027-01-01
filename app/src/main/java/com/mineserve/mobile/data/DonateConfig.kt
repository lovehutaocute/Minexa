package com.mineserve.mobile.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

@Serializable
data class DonateChannelConfig(
    val enabled: Boolean = false,
    val url: String = ""
)

@Serializable
data class DonateConfig(
    val schemaVersion: Int = 1,
    val version: Int = 0,
    val updatedAt: String = "",
    val enabled: Boolean = true,
    val authorMessage: String = "",
    val wechat: DonateChannelConfig = DonateChannelConfig(),
    val alipay: DonateChannelConfig = DonateChannelConfig()
)

enum class DonateConfigSource {
    CLOUDFLARE_PRIMARY,
    GITHUB_FALLBACK,
    LOCAL_CACHE
}

data class DonateFetchAttempt(
    val label: String,
    val ok: Boolean,
    val reason: String? = null
)

data class DonateLoadResult(
    val config: DonateConfig?,
    val source: DonateConfigSource?,
    val attempts: List<DonateFetchAttempt>,
    val fromCacheFallback: Boolean,
    val errorMessage: String? = null
)

/**
 * 捐赠配置严格校验器。
 *
 * 与 Cloudflare Worker 服务端使用同一套约束：
 * - 拒绝非 JSON、版本号异常、HTML 错误页/劫持页；
 * - 微信收款仅允许 `wxp://` / `weixin://wxpay/`；
 * - 支付宝收款仅允许 `https://qr.alipay.com/...`；
 * 防止任意镜像或中间人返回恶意跳转链接。
 */
object DonateConfigValidator {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private val wechatPattern = Regex("""^(wxp://|weixin://wxpay/)[A-Za-z0-9._~:/?#\[\]@!$&'()*+,;=%-]+$""")
    private val scriptTagPattern = Regex("""</?script""", RegexOption.IGNORE_CASE)

    sealed class ValidationResult {
        data class Valid(val config: DonateConfig) : ValidationResult()
        data class Invalid(val reason: String) : ValidationResult()
    }

    fun parseAndValidate(rawText: String): ValidationResult {
        if (rawText.isBlank()) return ValidationResult.Invalid("配置内容为空")
        if (rawText.length > 32 * 1024) return ValidationResult.Invalid("配置体积异常")

        val parsed = runCatching { json.decodeFromString<DonateConfig>(rawText) }
            .getOrElse { return ValidationResult.Invalid("JSON 格式解析失败") }

        if (parsed.schemaVersion != 1) {
            return ValidationResult.Invalid("不支持的 schemaVersion: ${parsed.schemaVersion}")
        }
        if (parsed.version < 1) {
            return ValidationResult.Invalid("版本号必须大于 0")
        }

        val msg = parsed.authorMessage.trim()
        if (hasDisallowedControlChars(msg, allowNewlines = true)) {
            return ValidationResult.Invalid("寄语包含非法控制字符")
        }
        if (scriptTagPattern.containsMatchIn(msg)) {
            return ValidationResult.Invalid("寄语包含不允许的脚本标签")
        }
        if (msg.length > 500) {
            return ValidationResult.Invalid("寄语超出长度限制")
        }
        if (parsed.enabled && msg.isEmpty()) {
            return ValidationResult.Invalid("启用状态下寄语不能为空")
        }

        val wxErr = validateWechat(parsed.wechat)
        if (wxErr != null) return ValidationResult.Invalid(wxErr)

        val aliErr = validateAlipay(parsed.alipay)
        if (aliErr != null) return ValidationResult.Invalid(aliErr)

        if (parsed.enabled && !parsed.wechat.enabled && !parsed.alipay.enabled) {
            return ValidationResult.Invalid("全局启用时至少需要一个可用收款渠道")
        }

        return ValidationResult.Valid(
            parsed.copy(
                updatedAt = parsed.updatedAt.trim(),
                authorMessage = msg,
                wechat = parsed.wechat.copy(url = parsed.wechat.url.trim()),
                alipay = parsed.alipay.copy(url = parsed.alipay.url.trim())
            )
        )
    }

    fun encode(config: DonateConfig): String = json.encodeToString(config)

    private fun validateWechat(channel: DonateChannelConfig): String? {
        val url = channel.url.trim()
        if (url.length > 256 || hasDisallowedControlChars(url, allowNewlines = false) || url.any { it.isWhitespace() }) {
            return "微信收款链接格式非法"
        }
        if (channel.enabled && url.isEmpty()) return "微信已启用但链接为空"
        if (url.isNotEmpty() && (!wechatPattern.matches(url) || url.length < 12)) {
            return "微信收款链接未通过白名单校验"
        }
        return null
    }

    private fun validateAlipay(channel: DonateChannelConfig): String? {
        val url = channel.url.trim()
        if (url.length > 256 || hasDisallowedControlChars(url, allowNewlines = false) || url.any { it.isWhitespace() }) {
            return "支付宝收款链接格式非法"
        }
        if (channel.enabled && url.isEmpty()) return "支付宝已启用但链接为空"
        if (url.isNotEmpty()) {
            val uri = runCatching { URI(url) }.getOrNull() ?: return "支付宝收款链接不是合法 URI"
            val scheme = uri.scheme?.lowercase()
            val host = uri.host?.lowercase()
            if (scheme != "https" || host != "qr.alipay.com") {
                return "支付宝收款链接仅允许 https://qr.alipay.com/"
            }
            if (!uri.userInfo.isNullOrEmpty() || uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") {
                return "支付宝收款链接路径不合法"
            }
        }
        return null
    }

    private fun hasDisallowedControlChars(text: String, allowNewlines: Boolean): Boolean {
        for (ch in text) {
            val code = ch.code
            if (code == 127) return true
            if (code < 32) {
                if (allowNewlines && (code == 10 || code == 13)) continue
                return true
            }
        }
        return false
    }
}

/**
 * 捐赠配置仓库：Cloudflare 主源 + GitHub 多镜像备用源 + 本地原子缓存 + 失败重试。
 */
class DonateRepository(
    private val cacheFile: File,
    private val fetcher: suspend (String) -> String = ::httpGetText,
    private val primaryEndpoints: List<Endpoint> = DEFAULT_PRIMARY_ENDPOINTS,
    private val fallbackEndpoints: List<Endpoint> = DEFAULT_FALLBACK_ENDPOINTS,
    private val primaryRetries: Int = 2,
    private val retryDelayMs: Long = 350L
) {
    constructor(context: Context) : this(
        cacheFile = File(context.applicationContext.filesDir, CACHE_FILE_NAME)
    )

    data class Endpoint(val label: String, val url: String)

    /** 仅从本地缓存读取（用于页面秒开首帧）。 */
    fun readCached(): DonateConfig? {
        if (!cacheFile.exists()) return null
        val text = runCatching { cacheFile.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return (DonateConfigValidator.parseAndValidate(text) as? DonateConfigValidator.ValidationResult.Valid)?.config
    }

    /**
     * 拉取最新配置：
     * 1. Cloudflare 主源（带短暂重试）；
     * 2. 自动故障切换到 GitHub 备用源列表（jsDelivr -> Raw -> gh-proxy）；
     * 3. 全部远端不可用时回退本地有效缓存（已有缓存永不被错误响应覆盖）。
     */
    suspend fun fetchLatest(): DonateLoadResult = withContext(Dispatchers.IO) {
        val attempts = mutableListOf<DonateFetchAttempt>()

        // 1. Cloudflare 主源（支持重试）
        for (ep in primaryEndpoints) {
            var lastReason: String? = null
            for (attemptIdx in 0 until primaryRetries.coerceAtLeast(1)) {
                val res = tryFetchAndValidate(ep.url)
                if (res is DonateConfigValidator.ValidationResult.Valid) {
                    writeCacheAtomically(res.config)
                    attempts += DonateFetchAttempt(ep.label, ok = true)
                    return@withContext DonateLoadResult(
                        config = res.config,
                        source = DonateConfigSource.CLOUDFLARE_PRIMARY,
                        attempts = attempts,
                        fromCacheFallback = false
                    )
                }
                lastReason = (res as DonateConfigValidator.ValidationResult.Invalid).reason
                if (attemptIdx + 1 < primaryRetries && retryDelayMs > 0) {
                    delay(retryDelayMs)
                }
            }
            attempts += DonateFetchAttempt(ep.label, ok = false, reason = lastReason)
        }

        // 2. GitHub 备用源自动切换
        for (ep in fallbackEndpoints) {
            when (val res = tryFetchAndValidate(ep.url)) {
                is DonateConfigValidator.ValidationResult.Valid -> {
                    writeCacheAtomically(res.config)
                    attempts += DonateFetchAttempt(ep.label, ok = true)
                    return@withContext DonateLoadResult(
                        config = res.config,
                        source = DonateConfigSource.GITHUB_FALLBACK,
                        attempts = attempts,
                        fromCacheFallback = false
                    )
                }
                is DonateConfigValidator.ValidationResult.Invalid -> {
                    attempts += DonateFetchAttempt(ep.label, ok = false, reason = res.reason)
                }
            }
        }

        // 3. 本地缓存回退
        val cached = readCached()
        if (cached != null) {
            return@withContext DonateLoadResult(
                config = cached,
                source = DonateConfigSource.LOCAL_CACHE,
                attempts = attempts,
                fromCacheFallback = true,
                errorMessage = attempts.lastOrNull()?.reason
            )
        }

        DonateLoadResult(
            config = null,
            source = null,
            attempts = attempts,
            fromCacheFallback = false,
            errorMessage = attempts.joinToString("；") { "${it.label}: ${it.reason ?: "失败"}" }
        )
    }

    private suspend fun tryFetchAndValidate(url: String): DonateConfigValidator.ValidationResult {
        val text = runCatching { fetcher(url) }
            .getOrElse { e ->
                return DonateConfigValidator.ValidationResult.Invalid(e.message ?: e.javaClass.simpleName)
            }
        return DonateConfigValidator.parseAndValidate(text)
    }

    private fun writeCacheAtomically(config: DonateConfig) {
        runCatching {
            cacheFile.parentFile?.mkdirs()
            val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            tmp.writeText(DonateConfigValidator.encode(config), Charsets.UTF_8)
            if (cacheFile.exists()) cacheFile.delete()
            tmp.renameTo(cacheFile)
        }
    }

    companion object {
        private const val CACHE_FILE_NAME = "donate_config_cache.json"
        private const val CONNECT_TIMEOUT_MS = 6_000
        private const val READ_TIMEOUT_MS = 8_000

        const val PRIMARY_URL = "https://donate.xn--fjqu03a.top/config"

        val DEFAULT_PRIMARY_ENDPOINTS = listOf(
            Endpoint("Cloudflare", PRIMARY_URL)
        )

        val DEFAULT_FALLBACK_ENDPOINTS = listOf(
            Endpoint(
                "GitHub (jsDelivr)",
                "https://cdn.jsdelivr.net/gh/lovehutaocute/Mineoxa@master/docs/donate-config.json"
            ),
            Endpoint(
                "GitHub Raw",
                "https://raw.githubusercontent.com/lovehutaocute/Mineoxa/master/docs/donate-config.json"
            ),
            Endpoint(
                "GitHub Mirror",
                "https://gh-proxy.com/https://raw.githubusercontent.com/lovehutaocute/Mineoxa/master/docs/donate-config.json"
            )
        )

        fun httpGetText(url: String): String {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Mineoxa-Android")
            }
            return try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code")
                }
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
    }
}
