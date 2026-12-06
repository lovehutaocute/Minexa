package com.mineserve.mobile.server

import com.mineserve.mobile.data.InstalledCore
import com.mineserve.mobile.data.ServerCore
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 服务端实例目录的 ASCII 命名与去重策略。
 */
internal object ServerDirNaming {

    private const val DIR_NAME_RANDOM_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789"

    /**
     * 在 servers 目录下为 [base] 找一个未被占用的目录名（静态版，需自行传入已占用集合）。
     *
     * 冲突时依次尝试 `base_2`、`base_3`… 判重同时看磁盘目录与 [taken]（已登记的核心）。
     */
    fun uniqueDirName(base: String, taken: Set<String>, serversDir: File): String {
        var candidate = base
        var i = 2
        while (candidate in taken || File(serversDir, candidate).exists()) {
            candidate = "${base}_$i"
            i++
        }
        return candidate
    }

    /**
     * 自动生成的服务器目录名：`server-<yyyyMMdd>-<核心类型>-<4位随机串>`。
     *
     * 例：`server-20261031-paper-k3f9`。
     *
     * 为什么不再拿用户的显示名去清洗：显示名常常是中文，[sanitizeDirName] 会把它
     * 整串抹成下划线、再兜底成 `server` + 12 位 sha256，得到 `server-e73e38c1f65d`
     * 这种看不出任何信息、也无从排序的名字。自动命名一开始就用 ASCII 结构，
     * 日期 + 核心类型一眼可读，随机串只负责同一天建多个服时的区分。
     *
     * 显示名仍然是用户的原文（[InstalledCore.name]），只有磁盘目录走这套规则。
     */
    fun autoDirName(core: ServerCore, dateMs: Long = System.currentTimeMillis()): String =
        autoDirNameByKind(coreSlug(core), dateMs)

    /** 只给类型位、不给 [ServerCore] 的场景（如导入：核心类型此时还未知）。 */
    fun autoDirNameByKind(kind: String, dateMs: Long = System.currentTimeMillis()): String {
        val date = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(dateMs))
        return "server-$date-$kind-${randomSuffix()}"
    }

    /** 核心类型在目录名里的短标识（全小写 ASCII），如 `Paper` → `paper`。 */
    fun coreSlug(core: ServerCore): String =
        core.name.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")

    /**
     * 用户给的名字 → 目录名（导入、MCP 建服等「名字由外部提供」的场景）。
     *
     *  - 纯 ASCII 且清洗后仍有内容：保留原样。这类名字有信息量（`paper-1.21.4`），
     *    属于用户输入而不是自动生成。
     *  - 其余（中文 / emoji / 只有符号）：按 [autoDirName] 生成可读结构。
     *    [kind] 用于覆盖类型位，例如导入时核心类型还未确定，传 `"imported"`。
     */
    fun dirNameForDisplayName(
        displayName: String,
        core: ServerCore = ServerCore.Unknown,
        kind: String? = null
    ): String {
        val usable = displayName.isNotBlank() &&
            displayName.all { it.code in 32..126 } &&
            displayName.none { it == '/' || it == '\\' }
        val sanitized = sanitizeDirName(displayName)
        return when {
            usable && sanitized != "server" -> sanitized
            kind != null -> autoDirNameByKind(kind)
            else -> autoDirName(core)
        }
    }

    private fun randomSuffix(length: Int = 4): String =
        (1..length).map { DIR_NAME_RANDOM_CHARS.random() }.joinToString("")

    /** 服务端工作目录必须是 ASCII，避免 Forge/Java 25 解析 file URI 时出现 Bad escape。 */
    fun sanitizeDirName(name: String): String {
        val normalized = name
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .replace(Regex("_+"), "_")
            .trimEnd('_')
            .ifEmpty { "server" }
        return if (normalized == name) normalized else {
            val suffix = MessageDigest.getInstance("SHA-256")
                .digest(name.toByteArray(Charsets.UTF_8))
                .take(6)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            "$normalized-$suffix"
        }
    }
}
