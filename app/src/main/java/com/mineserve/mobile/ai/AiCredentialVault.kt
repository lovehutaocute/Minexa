package com.mineserve.mobile.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AI 密钥安全存储库（Android Keystore AES-256-GCM 硬件级加密）。
 *
 * 安全设计：
 * - 密钥物理存放在 `filesDir/ai-agent/credentials.enc.json`，与 `McConfig` 完全隔离；
 * - MCP 的 `get_config`、世界/服务器备份、导出的 Markdown 对话均无法触及此文件；
 * - 仅在发起单次 LLM/Remote MCP 请求时按需解密到内存，不写入任何日志。
 */
class AiCredentialVault(
    private val storageFile: File,
    private val keyProvider: KeyProvider = AndroidKeystoreKeyProvider()
) {
    constructor(context: Context) : this(
        storageFile = File(File(context.filesDir, "ai-agent"), "credentials.enc.json")
    )

    interface KeyProvider {
        fun getOrCreateKey(): SecretKey
    }

    @Serializable
    private data class VaultPayload(
        val version: Int = 1,
        val entries: Map<String, String> = emptyMap()
    )

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

    fun putSecret(keyId: String, plainSecret: String) {
        synchronized(lock) {
            val map = readEntriesLocked().toMutableMap()
            if (plainSecret.isEmpty()) {
                map.remove(keyId)
            } else {
                map[keyId] = encrypt(plainSecret)
            }
            writeEntriesLocked(map)
        }
    }

    fun getSecret(keyId: String): String {
        synchronized(lock) {
            val enc = readEntriesLocked()[keyId] ?: return ""
            return runCatching { decrypt(enc) }.getOrElse { e ->
                Log.w(TAG, "Failed to decrypt secret '$keyId': ${e.javaClass.simpleName}")
                ""
            }
        }
    }

    fun hasSecret(keyId: String): Boolean = synchronized(lock) {
        !readEntriesLocked()[keyId].isNullOrBlank()
    }

    /** 读取库内全部已加密凭据明文（仅供日志脱敏器屏蔽内存中的密钥，绝不外泄或打印）。 */
    fun getAllSecrets(): List<String> = synchronized(lock) {
        readEntriesLocked().values.mapNotNull { enc ->
            runCatching { decrypt(enc) }.getOrNull()?.takeIf { it.isNotBlank() }
        }
    }

    fun deleteSecret(keyId: String) {
        synchronized(lock) {
            val map = readEntriesLocked().toMutableMap()
            if (map.remove(keyId) != null) {
                writeEntriesLocked(map)
            }
        }
    }

    fun maskedSecret(keyId: String): String {
        val raw = getSecret(keyId)
        if (raw.isEmpty()) return ""
        return when {
            raw.length < 16 -> "••••••••"
            else -> raw.take(4) + "••••••" + raw.takeLast(4)
        }
    }

    private fun readEntriesLocked(): Map<String, String> {
        if (!storageFile.isFile) return emptyMap()
        return runCatching {
            json.decodeFromString<VaultPayload>(storageFile.readText(Charsets.UTF_8)).entries
        }.getOrDefault(emptyMap())
    }

    private fun writeEntriesLocked(entries: Map<String, String>) {
        val parent = storageFile.parentFile ?: return
        parent.mkdirs()
        val tmp = File(parent, "${storageFile.name}.tmp")
        tmp.writeText(json.encodeToString(VaultPayload(entries = entries)), Charsets.UTF_8)
        if (storageFile.exists() && !storageFile.delete()) {
            storageFile.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
            tmp.delete()
        } else if (!tmp.renameTo(storageFile)) {
            storageFile.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider.getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.getEncoder().encodeToString(iv)
        val ctB64 = Base64.getEncoder().encodeToString(ct)
        return "$ivB64:$ctB64"
    }

    private fun decrypt(encoded: String): String {
        val parts = encoded.split(':', limit = 2)
        require(parts.size == 2) { "Malformed encrypted secret" }
        val iv = Base64.getDecoder().decode(parts[0])
        val ct = Base64.getDecoder().decode(parts[1])
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyProvider.getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    /**
     * 真机走 AndroidKeyStore 硬件保护 AES-256-GCM 密钥（fail-closed：不可用时拒绝写入并抛出明确异常，
     * 严禁静默降级为弱密钥或硬编码密钥）；单元测试请通过构造器显式注入 [KeyProvider]。
     */
    private class AndroidKeystoreKeyProvider : KeyProvider {
        override fun getOrCreateKey(): SecretKey {
            return runCatching {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
                val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                gen.init(
                    KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build()
                )
                gen.generateKey()
            }.getOrElse { e ->
                runCatching { Log.e(TAG, "AndroidKeyStore unavailable; refusing insecure fallback", e) }
                throw IllegalStateException(
                    "设备密钥库（AndroidKeyStore）不可用，无法安全加密或读取密钥，请重试或重启设备",
                    e
                )
            }
        }
    }

    companion object {
        private const val TAG = "AiCredentialVault"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "minexa_ai_agent_vault_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
