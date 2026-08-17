package com.mineserve.mobile.server

import com.mineserve.mobile.data.ServerCore
import java.io.File
import java.util.jar.JarFile

/**
 * 服务器核心与版本自动识别（启发式，不联网）：
 *
 * 依据服务器目录中的特征文件 / 目录结构 / 核心 jar 内容判断：
 *  - 核心类型：PowerNukkitX / Quilt / Fabric / Velocity / BungeeCord / Forge / NeoForge / Paper / Purpur / Vanilla
 *  - MC 版本：优先根目录 version.json（Vanilla/Paper 系首次启动生成），
 *    其次核心 jar 内嵌 version.json（Paper/Purpur），最后按目录布局推算（Forge/NeoForge）。
 *
 * 识别失败时 core / version 返回 null，由调用方兜底展示，不影响导入流程。
 */
object ServerCoreDetector {

    data class Detection(val core: ServerCore?, val version: String?)

    fun detect(serverDir: File): Detection {
        if (!serverDir.isDirectory) return Detection(null, null)
        val rootVersion = readVersionJson(File(serverDir, "version.json"))
        val rootJars = serverDir.listFiles { f ->
            f.isFile && f.name.endsWith(".jar", ignoreCase = true)
        }?.toList() ?: emptyList()

        // ── 1. PowerNukkitX（基岩版） ────────────────────────────────
        if (rootJars.any { it.name.equals("powernukkitx.jar", ignoreCase = true) } ||
            hasClassEntry(rootJars, "cn/nukkit/Server.class")
        ) {
            val gameVersion = mojangCacheVersion(serverDir)
            val coreVersion = jarManifestValue(
                rootJars.firstOrNull { it.name.equals("powernukkitx.jar", ignoreCase = true) },
                "Implementation-Version"
            )
            return Detection(ServerCore.PowerNukkitX, gameVersion ?: coreVersion ?: rootVersion)
        }

        // ── 2. Quilt ────────────────────────────────────────────────
        if (rootJars.any { it.name.equals("quilt-server-launch.jar", ignoreCase = true) }) {
            return Detection(ServerCore.Quilt, rootVersion ?: jarVersionJson(rootJars))
        }

        // ── 3. Fabric ───────────────────────────────────────────────
        if (rootJars.any { it.name.equals("fabric-server-launch.jar", ignoreCase = true) } ||
            File(serverDir, ".fabric").isDirectory
        ) {
            return Detection(ServerCore.Fabric, rootVersion ?: jarVersionJson(rootJars))
        }

        // ── 4. Velocity（代理端，版本从 jar 文件名读取） ──────────────
        rootJars.firstOrNull { it.name.startsWith("velocity-", ignoreCase = true) }?.let { jar ->
            val v = jar.name.removePrefix("velocity-").removeSuffix(".jar").ifBlank { null }
            return Detection(ServerCore.Velocity, v)
        }

        // ── 5. BungeeCord（代理端） ─────────────────────────────────
        if (rootJars.any { it.name.equals("BungeeCord.jar", ignoreCase = true) }) {
            return Detection(ServerCore.BungeeCord, null)
        }

        // ── 6. Forge（libraries/net/minecraftforge/forge/<mc>-<fv>/） ──
        val forgeRoot = File(serverDir, "libraries/net/minecraftforge/forge")
        if (forgeRoot.isDirectory) {
            val firstDir = forgeRoot.listFiles { f -> f.isDirectory }?.firstOrNull()
            val mcVersion = firstDir?.name?.substringBefore("-")?.takeIf { it.isNotEmpty() }
            return Detection(ServerCore.Forge, mcVersion ?: rootVersion)
        }

        // ── 7. NeoForge（libraries/net/neoforged/neoforge/<nv>/） ────
        val neoRoot = File(serverDir, "libraries/net/neoforged/neoforge")
        if (neoRoot.isDirectory) {
            val nv = neoRoot.listFiles { f -> f.isDirectory }?.firstOrNull()?.name
            val mcVersion = nv?.let { neoForgeMcVersion(it) }
            return Detection(ServerCore.NeoForge, mcVersion ?: rootVersion)
        }

        // ── 8. Paper（核心 jar 内嵌 io/papermc/paper/ 或 paperclip 启动类） ──
        if (hasClassPrefix(rootJars, "io/papermc/paper/") ||
            hasManifestMain(rootJars, "io.papermc.paperclip.Main")
        ) {
            return Detection(ServerCore.Paper, rootVersion ?: jarVersionJson(rootJars))
        }

        // ── 9. Purpur ──────────────────────────────────────────────
        if (hasClassPrefix(rootJars, "org/purpurmc/")) {
            return Detection(ServerCore.Purpur, rootVersion ?: jarVersionJson(rootJars))
        }

        // ── 10. Vanilla（server.jar 且无其它特征） ───────────────────
        if (rootJars.any { it.name.equals("server.jar", ignoreCase = true) }) {
            return Detection(ServerCore.Vanilla, rootVersion)
        }

        // ── 兜底：核心未知，仍尝试给出版本 ───────────────────────────
        return Detection(null, rootVersion ?: jarVersionJson(rootJars))
    }

    /** NeoForge 版本号 → MC 版本：20.4.x → 1.20.4；21.0.x → 1.21；21.1.x → 1.21.1 … */
    private fun neoForgeMcVersion(neoForgeVersion: String): String? {
        val parts = neoForgeVersion.split(".")
        return when {
            parts.size >= 2 && parts[0] == "20" -> "1.20." + parts[1]
            parts.size >= 2 && parts[0] == "21" ->
                if (parts[1] == "0") "1.21" else "1.21." + parts[1]
            // 兼容少数直接以 MC 版本命名的目录（如 1.21.1-xxx）
            parts.isNotEmpty() && parts[0].startsWith("1.") -> {
                val v = neoForgeVersion.substringBefore('-')
                val segs = v.split(".")
                if (segs.size in 2..3 && segs.all { it.isNotEmpty() && it.all(Char::isDigit) }) {
                    v
                } else {
                    null
                }
            }
            else -> null
        }
    }

    /** 读取根目录 version.json 的 id 字段（Vanilla/Paper 系首次启动生成） */
    private fun readVersionJson(file: File): String? = try {
        if (!file.isFile) null else parseId(file.readText())
    } catch (_: Exception) {
        null
    }

    /** 读取核心 jar 内嵌 version.json 的 id 字段（Paper/Purpur 等打包时写入） */
    private fun jarVersionJson(jars: List<File>): String? {
        for (jar in jars) {
            try {
                JarFile(jar).use { jf ->
                    val entry = jf.getJarEntry("version.json")
                    if (entry != null) {
                        val text = jf.getInputStream(entry).bufferedReader().use { it.readText() }
                        return parseId(text)
                    }
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    /** 从 JSON 文本中提取 "id": "..."（手工解析，避免正则转义问题） */
    private fun parseId(jsonText: String): String? {
        val quote = '"'
        val key = quote.toString() + "id" + quote
        val keyIdx = jsonText.indexOf(key)
        if (keyIdx < 0) return null
        val afterKey = jsonText.substring(keyIdx + key.length)
        val colonIdx = afterKey.indexOf(':')
        if (colonIdx < 0) return null
        val afterColon = afterKey.substring(colonIdx + 1).trim()
        if (!afterColon.startsWith(quote)) return null
        val end = afterColon.indexOf(quote, 1)
        if (end < 0) return null
        return afterColon.substring(1, end)
    }

    /** PowerNukkitX：cache/mojang_<基岩版号>.jar 提供游戏版本 */
    private fun mojangCacheVersion(serverDir: File): String? {
        val cacheDir = File(serverDir, "cache")
        if (!cacheDir.isDirectory) return null
        return cacheDir.listFiles { f -> f.isFile && f.name.startsWith("mojang_") }
            ?.mapNotNull { f ->
                val name = f.name
                val end = name.lastIndexOf(".jar")
                if (end > 7) name.substring(7, end) else null // 7 = "mojang_".length
            }
            ?.firstOrNull()
    }

    /** 读取 jar MANIFEST 指定属性 */
    private fun jarManifestValue(jar: File?, attribute: String): String? {
        if (jar == null) return null
        return try {
            JarFile(jar).use { jf -> jf.manifest?.mainAttributes?.getValue(attribute) }
        } catch (_: Exception) {
            null
        }
    }

    /** 精确匹配 jar 内某个 class 条目（如 cn/nukkit/Server.class） */
    private fun hasClassEntry(jars: List<File>, entryName: String): Boolean {
        for (jar in jars) {
            try {
                JarFile(jar).use { jf ->
                    if (jf.getJarEntry(entryName) != null) return true
                }
            } catch (_: Exception) {
            }
        }
        return false
    }

    /** 匹配 jar 内是否存在以 prefix 开头的条目（包前缀，如 io/papermc/paper/） */
    private fun hasClassPrefix(jars: List<File>, prefix: String): Boolean {
        for (jar in jars) {
            try {
                JarFile(jar).use { jf ->
                    val entries = jf.entries()
                    while (entries.hasMoreElements()) {
                        if (entries.nextElement().name.startsWith(prefix)) return true
                    }
                }
            } catch (_: Exception) {
            }
        }
        return false
    }

    /** 匹配 jar MANIFEST 的 Main-Class */
    private fun hasManifestMain(jars: List<File>, mainClass: String): Boolean {
        for (jar in jars) {
            try {
                JarFile(jar).use { jf ->
                    val entry = jf.getJarEntry("META-INF/MANIFEST.MF")
                    if (entry != null) {
                        val text = jf.getInputStream(entry).bufferedReader().use { it.readText() }
                        if (text.lines().any { line ->
                                line.trim().startsWith("Main-Class:") && line.contains(mainClass)
                            }) return true
                    }
                }
            } catch (_: Exception) {
            }
        }
        return false
    }
}
