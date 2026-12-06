package com.mineserve.mobile.server

import com.mineserve.mobile.data.ServerCore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.Locale
import java.util.jar.JarFile

/**
 * 服务器核心、版本与启动入口自动识别（启发式，不联网，纯 JVM 可单测）：
 *
 * 依据服务器目录中的特征文件 / 启动脚本 / 目录结构 / 核心 JAR 内容 / 整合包清单与 mods 元数据判断：
 *  - 核心类型：BDS / PocketMine-MP / PowerNukkitX / Allay / Quilt / Fabric / Velocity / BungeeCord /
 *    Forge / NeoForge / Leaves / Leaf / Purpur / Paper / Spigot / CraftBukkit / Vanilla
 *  - 启动入口（`serverFile`）：支持根目录 JAR、`.phar`、`bedrock_server`，以及 Forge 1.17+/NeoForge 的
 *    相对路径 `libraries/.../unix_args.txt`；支持解析 `run.sh`/`start.sh`/`run.bat`/`start.bat`
 *  - 待执行安装器（`pendingInstaller`）：识别未安装的 Forge/NeoForge/Fabric/Quilt 安装包（即便被改名为 `server.jar`）
 *  - 缺核心兜底推断：当目录仅有 `mods/` 或整合包清单而无核心 JAR 时，从 `modrinth.index.json`、
 *    CurseForge `manifest.json`、`mmc-pack.json` 或 `mods/<mod>.jar` 元数据推断加载器与 MC 版本。
 */
object ServerCoreDetector {

    data class PendingInstaller(
        val file: File,
        val core: ServerCore,
        val mcVersion: String? = null,
        val loaderVersion: String? = null
    )

    data class Detection(
        val core: ServerCore?,
        val version: String?,
        /** 实际可启动入口相对路径（如 `server.jar`、`libraries/.../unix_args.txt`、`PocketMine-MP.phar`）；不会被改名为 server.jar。 */
        val serverFile: String? = null,
        /** 解析自启动脚本或目录布局的启动参数（如 `@libraries/.../unix_args.txt` 或 `-cp ... MainClass`）。 */
        val launchArgs: String? = null,
        /** 从清单、安装器或 jar 名读取的加载器版本（如 Fabric loader / Forge / NeoForge / Quilt 版本）。 */
        val loaderVersion: String? = null,
        /** 根目录存在尚未执行的安装器 JAR（不会把它误当成可启动服务器核心）。 */
        val pendingInstaller: PendingInstaller? = null,
        /** 识别依据简述，供导入日志与诊断展示。 */
        val sourceNote: String? = null
    )

    internal data class ParsedLaunchScript(
        val scriptFile: File,
        val entryRelativePath: String? = null,
        val launchArgs: String? = null,
        val isInstallerOnly: Boolean = false
    )

    private val json = Json { ignoreUnknownKeys = true }

    private val STARTUP_SCRIPT_CANDIDATES = listOf(
        "start.sh", "run.sh", "launch.sh", "server.sh", "ServerStart.sh", "startserver.sh",
        "start.bat", "run.bat", "launch.bat", "ServerStart.bat", "startserver.bat"
    )

    private val HELPER_JAR_TOKENS = listOf(
        "installer", "client", "library", "javadoc", "sources",
        "authlib-injector", "geyser", "spark", "viaversion", "floodgate"
    )

    /**
     * 安全解析 [InstalledCore.serverFile] 为 [serverDir] 下的具体文件。
     * 兼容传统纯文件名（`server.jar`）与相对路径（`libraries/net/minecraftforge/forge/.../unix_args.txt`），
     * 并阻止 `..` 路径逃逸。
     */
    fun resolveEntryFile(serverDir: File, serverFile: String?): File? {
        val raw = serverFile?.trim()?.replace('\\', '/')
            ?.trimStart('/')
            ?.removePrefix("./")
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val segments = raw.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
        return runCatching {
            val canonicalRoot = serverDir.canonicalFile
            val candidate = File(canonicalRoot, raw).canonicalFile
            val rootPrefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separatorChar
            if (candidate.path.startsWith(rootPrefix)) candidate else null
        }.getOrNull()
    }

    fun detect(serverDir: File): Detection {
        if (!serverDir.isDirectory) return Detection(null, null)
        val rootVersion = readVersionJson(File(serverDir, "version.json"))
        val rootJars = serverDir.listFiles { f ->
            f.isFile && f.name.endsWith(".jar", ignoreCase = true)
        }?.sortedBy { it.name.lowercase(Locale.US) } ?: emptyList()

        // ── 0. 官方基岩版 BDS（原生可执行文件，无 jar） ──────────────
        if (BdsSupport.isBdsDir(serverDir)) {
            return Detection(
                core = ServerCore.Bds,
                version = bdsVersion(serverDir),
                serverFile = BdsSupport.ENTRY_NAME,
                sourceNote = "BDS 原生可执行文件"
            )
        }

        // ── 0.5 PocketMine-MP（.phar） ────────────────────────────────
        val pharFiles = serverDir.listFiles { f ->
            f.isFile && f.name.endsWith(".phar", ignoreCase = true)
        }?.sortedBy { it.name.lowercase(Locale.US) }.orEmpty()
        if (pharFiles.isNotEmpty()) {
            val phar = pharFiles.firstOrNull { it.name.equals("PocketMine-MP.phar", ignoreCase = true) }
                ?: pharFiles.singleOrNull()
            if (phar != null) {
                return Detection(
                    core = ServerCore.PocketMine,
                    version = rootVersion,
                    serverFile = phar.name,
                    sourceNote = "PHAR 核心文件"
                )
            }
        }

        // 先识别出安装器 JAR（哪怕它被改名为 server.jar），防止后续把它当成 Vanilla/普通核心直接启动
        val installers = rootJars.mapNotNull { inspectInstallerJar(it) }
        val installerFileSet = installers.map { it.file.absolutePath }.toHashSet()
        val runnableRootJars = rootJars.filterNot { it.absolutePath in installerFileSet }

        // 解析目录内已有的启动脚本（run.sh / start.sh / run.bat / start.bat 等）
        val parsedScript = parseLaunchScripts(serverDir, installerFileSet)

        // ── 1. PowerNukkitX（基岩版） ────────────────────────────────
        if (runnableRootJars.any { it.name.equals("powernukkitx.jar", ignoreCase = true) } ||
            hasClassEntry(runnableRootJars, "cn/nukkit/Server.class") ||
            hasClassEntry(runnableRootJars, "org/powernukkitx/Server.class") ||
            hasClassEntry(runnableRootJars, "org/powernukkitx/JarStart.class")
        ) {
            val gameVersion = mojangCacheVersion(serverDir)
            val pnxJar = entryJar(runnableRootJars, "powernukkitx.jar")
                ?: runnableRootJars.firstOrNull {
                    hasClassEntry(listOf(it), "org/powernukkitx/JarStart.class") ||
                        hasClassEntry(listOf(it), "org/powernukkitx/Server.class") ||
                        hasClassEntry(listOf(it), "cn/nukkit/Server.class")
                }
            val coreVersion = jarManifestValue(pnxJar, "Implementation-Version")
            return Detection(
                core = ServerCore.PowerNukkitX,
                version = gameVersion ?: coreVersion ?: rootVersion,
                serverFile = pnxJar?.name,
                sourceNote = "PowerNukkitX 核心类特征"
            )
        }

        // ── 1.5 Allay（基岩版） ───────────────────────────────────────
        val allayJar = runnableRootJars.firstOrNull { jar ->
            hasClassPrefix(listOf(jar), "org/allaymc/") ||
                jarManifestValue(jar, "Main-Class")?.startsWith("org.allaymc.") == true
        }
        if (allayJar != null) {
            return Detection(
                core = ServerCore.Allay,
                version = jarManifestValue(allayJar, "Implementation-Version") ?: rootVersion,
                serverFile = allayJar.name,
                sourceNote = "Allay 核心类特征"
            )
        }

        // ── 2. Hybrid 端（Arclight / Mohist / CatServer / Banner / Magma） ──
        // 这类端同时自带 libraries/net/minecraftforge/forge，但启动入口是根目录的独立 JAR（-jar xxx.jar），
        // 必须在 Forge unix_args 检查之前识别，否则会误判为缺少 unix_args.txt。
        detectHybridJar(runnableRootJars)?.let { hybrid ->
            return Detection(
                core = hybrid.core,
                version = rootVersion ?: jarVersionJson(listOf(hybrid.jar)) ?: extractMcVersionFromName(hybrid.jar.name),
                serverFile = hybrid.jar.name,
                sourceNote = "混合端 ${hybrid.brand} 启动 JAR"
            )
        }

        // ── 3. Quilt ────────────────────────────────────────────────
        val quiltJar = runnableRootJars.firstOrNull { jar ->
            jar.name.equals("quilt-server-launch.jar", ignoreCase = true) ||
                jarManifestValue(jar, "Main-Class")?.contains("org.quiltmc.loader", ignoreCase = true) == true
        }
        val quiltInstaller = installers.firstOrNull { it.core == ServerCore.Quilt }
        if (quiltJar != null || File(serverDir, ".quilt").isDirectory || quiltInstaller != null) {
            return Detection(
                core = ServerCore.Quilt,
                version = rootVersion ?: jarVersionJson(runnableRootJars) ?: quiltInstaller?.mcVersion,
                serverFile = quiltJar?.name,
                loaderVersion = quiltInstaller?.loaderVersion,
                pendingInstaller = if (quiltJar == null) quiltInstaller else null,
                sourceNote = if (quiltJar != null) "Quilt 启动器 JAR" else "Quilt 目录/安装器"
            )
        }

        // ── 4. Fabric ───────────────────────────────────────────────
        val fabricJar = findFabricLaunchJar(runnableRootJars)
        val fabricInstaller = installers.firstOrNull { it.core == ServerCore.Fabric }
        if (fabricJar != null || File(serverDir, ".fabric").isDirectory || fabricInstaller != null) {
            val fabricMeta = readFabricMeta(serverDir, fabricJar)
            return Detection(
                core = ServerCore.Fabric,
                version = rootVersion ?: fabricMeta.first ?: jarVersionJson(runnableRootJars) ?: fabricInstaller?.mcVersion,
                serverFile = fabricJar?.name,
                loaderVersion = fabricMeta.second ?: fabricInstaller?.loaderVersion,
                pendingInstaller = if (fabricJar == null) fabricInstaller else null,
                sourceNote = if (fabricJar != null) "Fabric 启动器 JAR" else "Fabric 目录/安装器（缺少启动 JAR）"
            )
        }

        // ── 5. Velocity（代理端） ────────────────────────────────────
        runnableRootJars.firstOrNull {
            it.name.startsWith("velocity-", ignoreCase = true) ||
                hasClassPrefix(listOf(it), "com/velocitypowered/proxy/")
        }?.let { jar ->
            val v = jar.name.removePrefix("velocity-").removeSuffix(".jar").ifBlank { null }
                ?: jarManifestValue(jar, "Implementation-Version")
            return Detection(ServerCore.Velocity, v, jar.name, sourceNote = "Velocity 代理端")
        }

        // ── 6. BungeeCord / Waterfall（代理端） ──────────────────────
        runnableRootJars.firstOrNull {
            it.name.equals("BungeeCord.jar", ignoreCase = true) ||
                it.name.equals("bungee.jar", ignoreCase = true) ||
                it.name.startsWith("waterfall", ignoreCase = true)
        }?.let { jar ->
            return Detection(
                ServerCore.BungeeCord,
                jarManifestValue(jar, "Implementation-Version"),
                jar.name,
                sourceNote = "BungeeCord/Waterfall 代理端"
            )
        }
        if (hasManifestMain(runnableRootJars, "net.md_5.bungee.BungeeCord") ||
            hasManifestMain(runnableRootJars, "io.github.waterfallmc.waterfall.WaterfallBootstrap")
        ) {
            val bungeeJar = runnableRootJars.firstOrNull {
                hasManifestMain(listOf(it), "net.md_5.bungee.BungeeCord") ||
                    hasManifestMain(listOf(it), "io.github.waterfallmc.waterfall.WaterfallBootstrap")
            }
            return Detection(
                ServerCore.BungeeCord,
                jarManifestValue(bungeeJar, "Implementation-Version"),
                bungeeJar?.name,
                sourceNote = "BungeeCord Main-Class"
            )
        }

        // ── 7. Forge（libraries/net/minecraftforge/forge/、unix_args.txt、legacy jar 或安装器） ──
        val forgeRoot = File(serverDir, "libraries/net/minecraftforge/forge")
        val forgeInstaller = installers.firstOrNull { it.core == ServerCore.Forge }
        val legacyForgeJar = findLegacyForgeJar(serverDir, runnableRootJars)
        if (forgeRoot.isDirectory || legacyForgeJar != null || forgeInstaller != null) {
            val firstDir = forgeRoot.listFiles { f -> f.isDirectory }?.firstOrNull()
            val mcFromDir = firstDir?.name?.substringBefore("-")?.takeIf { it.isNotEmpty() }
            val loaderFromDir = firstDir?.name?.substringAfter("-", "")?.takeIf { it.isNotEmpty() }
            val unixArgs = findUnixArgsFile(forgeRoot)
            val resolvedEntry = when {
                unixArgs != null -> unixArgs.relativeTo(serverDir).invariantSeparatorsPath
                legacyForgeJar != null -> legacyForgeJar.relativeTo(serverDir).invariantSeparatorsPath
                parsedScript?.entryRelativePath != null -> parsedScript.entryRelativePath
                else -> entryJar(runnableRootJars)?.name
            }
            val resolvedArgs = when {
                unixArgs != null -> "@${unixArgs.relativeTo(serverDir).invariantSeparatorsPath}"
                else -> parsedScript?.launchArgs
            }
            return Detection(
                core = ServerCore.Forge,
                version = mcFromDir ?: rootVersion ?: forgeInstaller?.mcVersion,
                serverFile = resolvedEntry,
                launchArgs = resolvedArgs,
                loaderVersion = loaderFromDir ?: forgeInstaller?.loaderVersion,
                pendingInstaller = if (resolvedEntry == null) forgeInstaller else null,
                sourceNote = when {
                    unixArgs != null -> "Forge unix_args.txt"
                    legacyForgeJar != null -> "Forge 旧版启动 JAR"
                    forgeInstaller != null -> "Forge 安装器（待安装）"
                    else -> "Forge 依赖目录"
                }
            )
        }

        // ── 8. NeoForge（libraries/net/neoforged/neoforge/<nv>/ 或安装器） ──
        val neoRoot = File(serverDir, "libraries/net/neoforged/neoforge")
        val neoInstaller = installers.firstOrNull { it.core == ServerCore.NeoForge }
        if (neoRoot.isDirectory || neoInstaller != null) {
            val nv = neoRoot.listFiles { f -> f.isDirectory }?.firstOrNull()?.name
            val mcVersion = nv?.let { neoForgeMcVersion(it) }
            val unixArgs = findUnixArgsFile(neoRoot)
            val resolvedEntry = unixArgs?.relativeTo(serverDir)?.invariantSeparatorsPath
                ?: parsedScript?.entryRelativePath
                ?: entryJar(runnableRootJars)?.name
            return Detection(
                core = ServerCore.NeoForge,
                version = mcVersion ?: rootVersion ?: neoInstaller?.mcVersion,
                serverFile = resolvedEntry,
                launchArgs = unixArgs?.let { "@${it.relativeTo(serverDir).invariantSeparatorsPath}" } ?: parsedScript?.launchArgs,
                loaderVersion = nv ?: neoInstaller?.loaderVersion,
                pendingInstaller = if (resolvedEntry == null) neoInstaller else null,
                sourceNote = when {
                    unixArgs != null -> "NeoForge unix_args.txt"
                    neoInstaller != null -> "NeoForge 安装器（待安装）"
                    else -> "NeoForge 依赖目录"
                }
            )
        }

        // ── 9. Paper 分支（Leaves / Leaf / Purpur，先于 Paper 检查） ──
        if (hasClassPrefix(runnableRootJars, "org/leavesmc/leaves/") ||
            hasClassPrefix(runnableRootJars, "org/leavesmc/leaf/")
        ) {
            val jar = runnableRootJars.firstOrNull {
                hasClassPrefix(listOf(it), "org/leavesmc/leaves/") || hasClassPrefix(listOf(it), "org/leavesmc/leaf/")
            }
            val core = if (hasClassPrefix(runnableRootJars, "org/leavesmc/leaves/")) ServerCore.Leaves else ServerCore.Leaf
            return Detection(core, rootVersion ?: jarVersionJson(runnableRootJars), jar?.name ?: entryJar(runnableRootJars)?.name)
        }

        if (hasClassPrefix(runnableRootJars, "org/purpurmc/") ||
            hasPaperclipBranding(runnableRootJars, "purpur")
        ) {
            val jar = runnableRootJars.firstOrNull {
                hasClassPrefix(listOf(it), "org/purpurmc/") || hasPaperclipBranding(listOf(it), "purpur")
            }
            return Detection(ServerCore.Purpur, rootVersion ?: jarVersionJson(runnableRootJars), jar?.name)
        }

        // ── 10. Paper / Folia（paperclip / bundler） ──────────────────
        if (hasClassPrefix(runnableRootJars, "io/papermc/paper/") ||
            hasClassPrefix(runnableRootJars, "io/papermc/folia/") ||
            hasManifestMain(runnableRootJars, "io.papermc.paperclip.Main") ||
            hasPaperclipBranding(runnableRootJars, "paper")
        ) {
            val jar = runnableRootJars.firstOrNull {
                hasClassPrefix(listOf(it), "io/papermc/paper/") ||
                    hasClassPrefix(listOf(it), "io/papermc/folia/") ||
                    hasManifestMain(listOf(it), "io.papermc.paperclip.Main") ||
                    hasPaperclipBranding(listOf(it), "paper")
            }
            return Detection(ServerCore.Paper, rootVersion ?: jarVersionJson(runnableRootJars), jar?.name)
        }

        // ── 11. Spigot / CraftBukkit ────────────────────────────────
        if (hasClassEntry(runnableRootJars, "org/bukkit/Bukkit.class") ||
            hasClassPrefix(runnableRootJars, "org/bukkit/craftbukkit/")
        ) {
            val bukkitJar = runnableRootJars.firstOrNull {
                hasClassEntry(listOf(it), "org/bukkit/Bukkit.class") ||
                    hasClassPrefix(listOf(it), "org/bukkit/craftbukkit/")
            }
            val name = bukkitJar?.name?.lowercase(Locale.US) ?: ""
            val craft = name.startsWith("craftbukkit-") ||
                (!name.startsWith("spigot-") && hasClassPrefix(runnableRootJars, "org/bukkit/craftbukkit/"))
            return Detection(
                if (craft) ServerCore.CraftBukkit else ServerCore.Spigot,
                rootVersion ?: jarManifestValue(bukkitJar, "Implementation-Version"),
                bukkitJar?.name
            )
        }

        // ── 12. Vanilla（server.jar 或 bundler/MinecraftServer JAR） ──
        val vanillaJar = runnableRootJars.firstOrNull { it.name.equals("server.jar", ignoreCase = true) }
            ?: runnableRootJars.firstOrNull { jar ->
                hasClassEntry(listOf(jar), "net/minecraft/bundler/Main.class") ||
                    hasClassEntry(listOf(jar), "net/minecraft/server/MinecraftServer.class")
            }
        if (vanillaJar != null) {
            return Detection(
                ServerCore.Vanilla,
                rootVersion ?: jarVersionJson(listOf(vanillaJar)) ?: extractMcVersionFromName(vanillaJar.name),
                vanillaJar.name,
                sourceNote = "Vanilla 服务端 JAR"
            )
        }

        // ── 13. 启动脚本已指明入口 / 单一非辅助核心 JAR ───────────────
        val scriptEntryFile = parsedScript?.entryRelativePath?.let { resolveEntryFile(serverDir, it) }?.takeIf { it.isFile }
        val fallbackJar = scriptEntryFile ?: entryJar(runnableRootJars)
        val fallbackEntry = fallbackJar?.relativeTo(serverDir)?.invariantSeparatorsPath
        if (fallbackEntry != null || parsedScript?.launchArgs != null) {
            return Detection(
                core = null,
                version = rootVersion ?: jarVersionJson(runnableRootJars),
                serverFile = fallbackEntry,
                launchArgs = parsedScript?.launchArgs,
                sourceNote = if (parsedScript != null) "从 ${parsedScript.scriptFile.name} 解析启动入口" else "根目录唯一可启动 JAR"
            )
        }

        // ── 14. 兜底：无任何核心/启动文件时，从整合包清单或 mods/ 推断加载器与版本 ──
        inferFromPackOrMods(serverDir)?.let { hint ->
            return hint.copy(version = hint.version ?: rootVersion)
        }

        return Detection(null, rootVersion ?: jarVersionJson(runnableRootJars), null)
    }

    // ── 启动脚本解析 ────────────────────────────────────────────────

    internal fun parseLaunchScripts(
        serverDir: File,
        installerFilePaths: Set<String> = emptySet()
    ): ParsedLaunchScript? {
        val dirFiles = serverDir.listFiles { f -> f.isFile }.orEmpty()
        for (candidateName in STARTUP_SCRIPT_CANDIDATES) {
            val script = dirFiles.firstOrNull { it.name.equals(candidateName, ignoreCase = true) } ?: continue
            val parsed = parseSingleLaunchScript(serverDir, script, installerFilePaths)
            if (parsed != null) return parsed
        }
        return null
    }

    private fun parseSingleLaunchScript(
        serverDir: File,
        script: File,
        installerFilePaths: Set<String>
    ): ParsedLaunchScript? {
        val text = runCatching { script.readText() }.getOrNull() ?: return null
        val vars = linkedMapOf<String, String>()
        var isInstallerOnly = false

        val normalizedLines = text.replace("\\\r\n", " ").replace("\\\n", " ").lines()
        for (rawLine in normalizedLines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("::") || line.startsWith("REM ", true)) continue

            // 提取 shell / bat 变量赋值：VAR=val 或 set VAR=val
            Regex("""^(?:export\s+|set\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.+)$""", RegexOption.IGNORE_CASE)
                .matchEntire(line)?.let { m ->
                    val k = m.groupValues[1]
                    val v = m.groupValues[2].trim().trim('"', '\'')
                    vars[k] = v
                }

            val expanded = substituteScriptVars(line, vars)
            if (expanded.contains("--installServer", ignoreCase = true) ||
                expanded.contains("install server", ignoreCase = true)
            ) {
                isInstallerOnly = true
            }

            // 1) @libraries/.../unix_args.txt 或 win_args.txt
            Regex("""@([^\s"']+(?:unix_args|win_args)\.txt)|@"([^"]+(?:unix_args|win_args)\.txt)"""")
                .find(expanded)?.let { m ->
                    val rawRef = (m.groupValues[1].ifEmpty { m.groupValues[2] })
                        .replace('\\', '/')
                        .removePrefix("./")
                    val relPath = if (rawRef.endsWith("win_args.txt", ignoreCase = true)) {
                        rawRef.dropLast("win_args.txt".length) + "unix_args.txt"
                    } else rawRef
                    val resolved = resolveEntryFile(serverDir, relPath)
                    if (resolved != null && resolved.isFile) {
                        val rel = resolved.relativeTo(serverDir).invariantSeparatorsPath
                        return ParsedLaunchScript(script, entryRelativePath = rel, launchArgs = "@$rel")
                    }
                }

            // 2) -jar <jarFile>
            Regex("""(?:^|\s)-jar\s+(?:"([^"]+)"|'([^']+)'|([^\s]+))""")
                .find(expanded)?.let { m ->
                    val rawJar = (m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] })
                        .replace('\\', '/')
                        .removePrefix("./")
                    if (!rawJar.contains('$') && !rawJar.contains('%')) {
                        val resolved = resolveEntryFile(serverDir, rawJar)
                        if (resolved != null && resolved.isFile && resolved.absolutePath !in installerFilePaths &&
                            inspectInstallerJar(resolved) == null
                        ) {
                            val rel = resolved.relativeTo(serverDir).invariantSeparatorsPath
                            return ParsedLaunchScript(script, entryRelativePath = rel)
                        }
                    }
                }

            // 3) -cp <classpath> <mainClass>
            Regex("""(?:^|\s)(?:-cp|-classpath)\s+(?:"([^"]+)"|'([^']+)'|([^\s]+))\s+([A-Za-z_][A-Za-z0-9_$.]+)""")
                .find(expanded)?.let { m ->
                    val rawCp = m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] }
                    val mainClass = m.groupValues[4]
                    if (!rawCp.contains('$') && !rawCp.contains('%') && !mainClass.startsWith("-")) {
                        val cpEntries = rawCp.split(':', ';')
                            .map { it.trim().replace('\\', '/').removePrefix("./") }
                            .filter { it.isNotEmpty() }
                            .mapNotNull { resolveEntryFile(serverDir, it)?.takeIf { f -> f.exists() } }
                        if (cpEntries.isNotEmpty()) {
                            val cpArg = cpEntries.joinToString(":") { "'${it.absolutePath}'" }
                            return ParsedLaunchScript(
                                scriptFile = script,
                                entryRelativePath = cpEntries.first().relativeTo(serverDir).invariantSeparatorsPath,
                                launchArgs = "-cp $cpArg $mainClass"
                            )
                        }
                    }
                }
        }
        return if (isInstallerOnly) ParsedLaunchScript(script, isInstallerOnly = true) else null
    }

    private fun substituteScriptVars(line: String, vars: Map<String, String>): String {
        var out = line
        for ((k, v) in vars) {
            out = out.replace("\${$k}", v)
                .replace("$$k", v)
                .replace("%$k%", v)
        }
        return out
    }

    // ── 安装器识别（Forge / NeoForge / Fabric / Quilt） ────────────

    internal fun inspectInstallerJar(jar: File): PendingInstaller? {
        if (!jar.isFile) return null
        return runCatching {
            JarFile(jar).use { jf ->
                val mainClass = jf.manifest?.mainAttributes?.getValue("Main-Class")?.trim().orEmpty()
                val profileEntry = jf.getJarEntry("install_profile.json")
                val profileText = profileEntry?.let { jf.getInputStream(it).bufferedReader().use { r -> r.readText() } }

                // NeoForge Installer
                if (jf.getJarEntry("net/neoforged/installer/SimpleInstaller.class") != null ||
                    (mainClass.contains("SimpleInstaller", true) && profileText?.contains("neoforge", true) == true)
                ) {
                    val (mc, loader) = parseInstallProfileVersions(profileText, isNeoForge = true)
                    return@use PendingInstaller(jar, ServerCore.NeoForge, mc, loader)
                }

                // Forge Installer
                if (mainClass.contains("SimpleInstaller", true) ||
                    jf.getJarEntry("net/minecraftforge/installer/SimpleInstaller.class") != null
                ) {
                    val (mc, loader) = parseInstallProfileVersions(profileText, isNeoForge = false)
                    return@use PendingInstaller(jar, ServerCore.Forge, mc, loader)
                }

                // Fabric Installer（独立安装器 Main，而非可直接开服的 ServerLauncher）
                if (mainClass == "net.fabricmc.installer.Main" ||
                    (jf.getJarEntry("net/fabricmc/installer/Main.class") != null &&
                        jf.getJarEntry("net/fabricmc/installer/ServerLauncher.class") == null &&
                        jf.getJarEntry("net/fabricmc/loader/impl/launch/server/FabricServerLauncher.class") == null)
                ) {
                    return@use PendingInstaller(jar, ServerCore.Fabric, null, null)
                }

                // Quilt Installer
                if (mainClass == "org.quiltmc.installer.Main" ||
                    (jf.getJarEntry("org/quiltmc/installer/Main.class") != null &&
                        !jar.name.equals("quilt-server-launch.jar", true))
                ) {
                    return@use PendingInstaller(jar, ServerCore.Quilt, null, null)
                }

                null
            }
        }.getOrNull()
    }

    private fun parseInstallProfileVersions(profileText: String?, isNeoForge: Boolean): Pair<String?, String?> {
        if (profileText.isNullOrBlank()) return null to null
        return runCatching {
            val root = json.parseToJsonElement(profileText).jsonObject
            val installObj = root["install"]?.jsonObject ?: root
            val mc = installObj["minecraft"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val rawVer = installObj["version"]?.jsonPrimitive?.contentOrNull
            val path = installObj["path"]?.jsonPrimitive?.contentOrNull
            val loader = when {
                isNeoForge -> {
                    val fromPath = path?.substringAfterLast(':')?.takeIf { it.isNotBlank() }
                    val fromVer = rawVer?.removePrefix("neoforge-")?.takeIf { it.isNotBlank() }
                    fromPath ?: fromVer
                }
                else -> {
                    val fromPath = path?.substringAfterLast(':')?.substringAfter('-')?.takeIf { it.isNotBlank() }
                    val fromVer = rawVer?.substringAfter("forge-")?.takeIf { it.isNotBlank() }
                    fromPath ?: fromVer
                }
            }
            val inferredMc = mc ?: loader?.takeIf { isNeoForge }?.let { neoForgeMcVersion(it) }
            inferredMc to loader
        }.getOrDefault(null to null)
    }

    // ── Hybrid / Fabric / Forge / Paper 专项探测 ────────────────────

    private data class HybridHit(val core: ServerCore, val jar: File, val brand: String)

    private fun detectHybridJar(jars: List<File>): HybridHit? {
        for (jar in jars) {
            val lower = jar.name.lowercase(Locale.US)
            val main = jarManifestValue(jar, "Main-Class").orEmpty()
            when {
                main.contains("arclight", true) || hasClassPrefix(listOf(jar), "io/izzel/arclight/") -> {
                    val core = when {
                        lower.contains("fabric") -> ServerCore.Fabric
                        lower.contains("neoforge") -> ServerCore.NeoForge
                        else -> ServerCore.Forge
                    }
                    return HybridHit(core, jar, "Arclight")
                }
                main.contains("banner", true) || hasClassPrefix(listOf(jar), "com/mohistmc/banner/") ->
                    return HybridHit(ServerCore.Fabric, jar, "Banner")
                main.contains("mohist", true) || hasClassPrefix(listOf(jar), "com/mohistmc/") -> {
                    val core = if (lower.contains("neoforge")) ServerCore.NeoForge else ServerCore.Forge
                    return HybridHit(core, jar, "Mohist")
                }
                main.contains("catserver", true) || hasClassPrefix(listOf(jar), "catserver/") ->
                    return HybridHit(ServerCore.Forge, jar, "CatServer")
                main.contains("magma", true) || hasClassPrefix(listOf(jar), "org/magmafoundation/") ->
                    return HybridHit(ServerCore.Forge, jar, "Magma")
            }
        }
        return null
    }

    private fun findFabricLaunchJar(jars: List<File>): File? {
        jars.firstOrNull { it.name.equals("fabric-server-launch.jar", ignoreCase = true) }?.let { return it }
        jars.firstOrNull { jar ->
            val main = jarManifestValue(jar, "Main-Class").orEmpty()
            main == "net.fabricmc.loader.impl.launch.server.FabricServerLauncher" ||
                main == "net.fabricmc.installer.ServerLauncher" ||
                hasClassEntry(listOf(jar), "net/fabricmc/loader/impl/launch/server/FabricServerLauncher.class") ||
                hasClassEntry(listOf(jar), "net/fabricmc/installer/ServerLauncher.class")
        }?.let { return it }
        return jars.firstOrNull { it.name.startsWith("fabric-server-", ignoreCase = true) }
    }

    private fun readFabricMeta(serverDir: File, fabricJar: File?): Pair<String?, String?> {
        var mc: String? = null
        var loader: String? = null
        fabricJar?.name?.let { name ->
            Regex("""fabric-server-mc\.([0-9.]+)-loader\.([0-9.]+)""", RegexOption.IGNORE_CASE).find(name)?.let { m ->
                mc = m.groupValues[1]
                loader = m.groupValues[2]
            }
        }
        if (mc == null) {
            val remappedDir = File(serverDir, ".fabric/remappedJars")
            if (remappedDir.isDirectory) {
                remappedDir.listFiles { f -> f.isDirectory && f.name.startsWith("minecraft-") }
                    ?.firstOrNull()?.name
                    ?.removePrefix("minecraft-")
                    ?.substringBefore('-')
                    ?.takeIf { it.isNotBlank() }
                    ?.let { mc = it }
            }
        }
        if (fabricJar != null && (mc == null || loader == null)) {
            runCatching {
                JarFile(fabricJar).use { jf ->
                    jf.getJarEntry("install.properties")?.let { entry ->
                        val props = jf.getInputStream(entry).bufferedReader().use { it.readText() }
                        Regex("""(?m)^game-version\s*=\s*(.+)$""").find(props)?.let { if (mc == null) mc = it.groupValues[1].trim() }
                        Regex("""(?m)^loader-version\s*=\s*(.+)$""").find(props)?.let { if (loader == null) loader = it.groupValues[1].trim() }
                    }
                }
            }
        }
        return mc to loader
    }

    private fun findUnixArgsFile(baseDir: File): File? {
        if (!baseDir.isDirectory) return null
        return baseDir.walkTopDown().firstOrNull { it.isFile && it.name == "unix_args.txt" }
    }

    private fun findLegacyForgeJar(serverDir: File, runnableRootJars: List<File>): File? {
        val forgeLibRoot = File(serverDir, "libraries/net/minecraftforge/forge")
        val libJars = if (forgeLibRoot.isDirectory) {
            forgeLibRoot.walkTopDown().filter { it.isFile && it.name.startsWith("forge-") && it.name.endsWith(".jar") }.toList()
        } else emptyList()
        val candidates = (runnableRootJars.filter { it.name.startsWith("forge-", true) } + libJars)
            .filter { jar ->
                val main = jarManifestValue(jar, "Main-Class").orEmpty()
                !main.contains("SimpleInstaller", true) && (
                    main.contains("ServerLaunchWrapper", true) ||
                        main.contains("FMLServerTweaker", true) ||
                        main.contains("net.minecraftforge.server.ServerMain", true)
                    )
            }
        return candidates.maxByOrNull { it.lastModified() }
    }

    private fun hasPaperclipBranding(jars: List<File>, brand: String): Boolean {
        for (jar in jars) {
            val hit = runCatching {
                JarFile(jar).use { jf ->
                    val versionsList = jf.getJarEntry("META-INF/versions.list")
                        ?.let { jf.getInputStream(it).bufferedReader().use { r -> r.readText() } }
                    val patchProps = jf.getJarEntry("patch.properties")
                        ?.let { jf.getInputStream(it).bufferedReader().use { r -> r.readText() } }
                    (versionsList?.contains(brand, ignoreCase = true) == true) ||
                        (patchProps?.contains(brand, ignoreCase = true) == true)
                }
            }.getOrDefault(false)
            if (hit) return true
        }
        return false
    }

    // ── 缺核心目录的整合包 / mods 推断 ──────────────────────────────

    /**
     * 当服务器目录中既没有核心 JAR、也没有 `unix_args.txt` 时，
     * 尝试从整合包清单（`modrinth.index.json` / CurseForge `manifest.json` / `mmc-pack.json`）
     * 或 `mods/<mod>.jar` 内的模组描述文件推断核心类型与 Minecraft 版本。
     */
    internal fun inferFromPackOrMods(serverDir: File): Detection? {
        // 1) Modrinth manifest
        val mrpackIndex = File(serverDir, "modrinth.index.json")
        if (mrpackIndex.isFile) {
            runCatching {
                val root = json.parseToJsonElement(mrpackIndex.readText()).jsonObject
                val deps = root["dependencies"]?.jsonObject
                val mc = deps?.get("minecraft")?.jsonPrimitive?.contentOrNull
                val (core, lv) = when {
                    deps?.containsKey("neoforge") == true -> ServerCore.NeoForge to deps["neoforge"]?.jsonPrimitive?.contentOrNull
                    deps?.containsKey("forge") == true -> ServerCore.Forge to deps["forge"]?.jsonPrimitive?.contentOrNull
                    deps?.containsKey("fabric-loader") == true -> ServerCore.Fabric to deps["fabric-loader"]?.jsonPrimitive?.contentOrNull
                    deps?.containsKey("quilt-loader") == true -> ServerCore.Quilt to deps["quilt-loader"]?.jsonPrimitive?.contentOrNull
                    else -> null to null
                }
                if (core != null) {
                    return Detection(core, mc, serverFile = null, loaderVersion = lv, sourceNote = "Modrinth 清单推断")
                }
            }
        }

        // 2) CurseForge manifest.json
        val cfManifest = File(serverDir, "manifest.json")
        if (cfManifest.isFile) {
            parseCurseForgeManifestHint(cfManifest)?.let { return it }
        }

        // 3) MultiMC / PrismLauncher mmc-pack.json
        val mmcPack = File(serverDir, "mmc-pack.json")
        if (mmcPack.isFile) {
            parseMmcPackHint(mmcPack)?.let { return it }
        }

        // 4) 扫描 mods/*.jar 元数据推断（fabric.mod.json / quilt.mod.json / neoforge.mods.toml / mods.toml / mcmod.info）
        val modsDir = File(serverDir, "mods")
        if (modsDir.isDirectory) {
            inferFromModsDir(modsDir)?.let { return it }
        }

        return null
    }

    private fun parseCurseForgeManifestHint(file: File): Detection? = runCatching {
        val root = json.parseToJsonElement(file.readText()).jsonObject
        val mcObj = root["minecraft"]?.jsonObject ?: return null
        val mcVersion = mcObj["version"]?.jsonPrimitive?.contentOrNull
        val loaders = mcObj["modLoaders"]?.jsonArray.orEmpty()
        val primaryId = loaders.firstOrNull {
            it.jsonObject["primary"]?.jsonPrimitive?.contentOrNull == "true"
        }?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
            ?: loaders.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
            ?: return null
        val (core, lv) = parseLoaderId(primaryId)
        if (core != null) {
            Detection(core, mcVersion, serverFile = null, loaderVersion = lv, sourceNote = "CurseForge 清单推断")
        } else null
    }.getOrNull()

    private fun parseMmcPackHint(file: File): Detection? = runCatching {
        val root = json.parseToJsonElement(file.readText()).jsonObject
        val components = root["components"]?.jsonArray.orEmpty()
        var mc: String? = null
        var core: ServerCore? = null
        var lv: String? = null
        for (item in components) {
            val obj = item.jsonObject
            val uid = obj["uid"]?.jsonPrimitive?.contentOrNull ?: continue
            val ver = obj["version"]?.jsonPrimitive?.contentOrNull
            when (uid) {
                "net.minecraft" -> mc = ver
                "net.fabricmc.fabric-loader" -> { core = ServerCore.Fabric; lv = ver }
                "org.quiltmc.quilt-loader" -> { core = ServerCore.Quilt; lv = ver }
                "net.minecraftforge" -> { core = ServerCore.Forge; lv = ver }
                "net.neoforged" -> { core = ServerCore.NeoForge; lv = ver }
            }
        }
        core?.let { Detection(it, mc, serverFile = null, loaderVersion = lv, sourceNote = "MultiMC/Prism 清单推断") }
    }.getOrNull()

    internal fun parseLoaderId(id: String): Pair<ServerCore?, String?> {
        val lower = id.lowercase(Locale.US).trim()
        return when {
            lower.startsWith("neoforge-") -> ServerCore.NeoForge to id.substringAfter("-").ifBlank { null }
            lower.startsWith("forge-") -> ServerCore.Forge to id.substringAfter("-").ifBlank { null }
            lower.startsWith("fabric-") -> ServerCore.Fabric to id.substringAfter("-").ifBlank { null }
            lower.startsWith("quilt-") -> ServerCore.Quilt to id.substringAfter("-").ifBlank { null }
            else -> null to null
        }
    }

    private fun inferFromModsDir(modsDir: File): Detection? {
        val modJars = modsDir.listFiles { f ->
            f.isFile && f.name.endsWith(".jar", ignoreCase = true)
        }?.take(40) ?: return null
        if (modJars.isEmpty()) return null

        val coreVotes = mutableMapOf<ServerCore, Int>()
        val mcVotes = mutableMapOf<String, Int>()
        val versionRegex = Regex("""\b(1\.\d+(?:\.\d+)?)\b""")

        for (jar in modJars) {
            runCatching {
                JarFile(jar).use { jf ->
                    when {
                        jf.getJarEntry("quilt.mod.json") != null -> {
                            coreVotes[ServerCore.Quilt] = (coreVotes[ServerCore.Quilt] ?: 0) + 1
                            val text = jf.getInputStream(jf.getJarEntry("quilt.mod.json")).bufferedReader().use { it.readText() }
                            extractMcVersionVote(text, mcVotes)
                        }
                        jf.getJarEntry("fabric.mod.json") != null -> {
                            coreVotes[ServerCore.Fabric] = (coreVotes[ServerCore.Fabric] ?: 0) + 1
                            val text = jf.getInputStream(jf.getJarEntry("fabric.mod.json")).bufferedReader().use { it.readText() }
                            extractFabricMcVersionVote(text, mcVotes)
                        }
                        jf.getJarEntry("META-INF/neoforge.mods.toml") != null -> {
                            coreVotes[ServerCore.NeoForge] = (coreVotes[ServerCore.NeoForge] ?: 0) + 1
                            val text = jf.getInputStream(jf.getJarEntry("META-INF/neoforge.mods.toml")).bufferedReader().use { it.readText() }
                            extractTomlMcVersionVote(text, mcVotes)
                        }
                        jf.getJarEntry("META-INF/mods.toml") != null -> {
                            val text = jf.getInputStream(jf.getJarEntry("META-INF/mods.toml")).bufferedReader().use { it.readText() }
                            val c = if (text.contains("modId=\"neoforge\"", true) || text.contains("modId='neoforge'", true)) {
                                ServerCore.NeoForge
                            } else {
                                ServerCore.Forge
                            }
                            coreVotes[c] = (coreVotes[c] ?: 0) + 1
                            extractTomlMcVersionVote(text, mcVotes)
                        }
                        jf.getJarEntry("mcmod.info") != null -> {
                            coreVotes[ServerCore.Forge] = (coreVotes[ServerCore.Forge] ?: 0) + 1
                            val text = jf.getInputStream(jf.getJarEntry("mcmod.info")).bufferedReader().use { it.readText() }
                            Regex(""""mcversion"\s*:\s*"([^"]+)"""").find(text)?.let { m ->
                                versionRegex.find(m.groupValues[1])?.groupValues?.get(1)?.let { v ->
                                    mcVotes[v] = (mcVotes[v] ?: 0) + 1
                                }
                            }
                        }
                    }
                }
            }
        }

        val bestCore = coreVotes.maxByOrNull { it.value }?.key ?: return null
        val bestMc = mcVotes.maxByOrNull { it.value }?.key
        return Detection(
            core = bestCore,
            version = bestMc,
            serverFile = null,
            sourceNote = "从 mods/ 元数据推断"
        )
    }

    private fun extractFabricMcVersionVote(jsonText: String, votes: MutableMap<String, Int>) {
        runCatching {
            val root = json.parseToJsonElement(jsonText).jsonObject
            val mcEl = root["depends"]?.jsonObject?.get("minecraft") ?: return
            val raw = when {
                mcEl is kotlinx.serialization.json.JsonPrimitive -> mcEl.contentOrNull
                mcEl is kotlinx.serialization.json.JsonArray -> mcEl.firstOrNull()?.jsonPrimitive?.contentOrNull
                else -> null
            } ?: return
            Regex("""1\.\d+(?:\.\d+)?""").find(raw)?.value?.let { v ->
                votes[v] = (votes[v] ?: 0) + 1
            }
        }
    }

    private fun extractMcVersionVote(text: String, votes: MutableMap<String, Int>) {
        Regex(""""minecraft"\s*:\s*"[^"]*?(1\.\d+(?:\.\d+)?)""").find(text)?.groupValues?.get(1)?.let { v ->
            votes[v] = (votes[v] ?: 0) + 1
        }
    }

    private fun extractTomlMcVersionVote(tomlText: String, votes: MutableMap<String, Int>) {
        val block = Regex("""(?s)modId\s*=\s*["']minecraft["'].*?versionRange\s*=\s*["']([^"']+)["']""")
            .find(tomlText)?.groupValues?.get(1) ?: return
        Regex("""1\.\d+(?:\.\d+)?""").find(block)?.value?.let { v ->
            votes[v] = (votes[v] ?: 0) + 1
        }
    }

    private fun extractMcVersionFromName(name: String): String? =
        Regex("""\b(1\.\d+(?:\.\d+)?)\b""").find(name)?.groupValues?.get(1)

    // ── 原有辅助工具 ────────────────────────────────────────────────

    private fun bdsVersion(serverDir: File): String? {
        listOf("bds-version.txt", "version.txt").forEach { name ->
            val file = File(serverDir, name)
            if (!file.isFile) return@forEach
            val text = runCatching { file.readText().trim() }.getOrNull()
            if (!text.isNullOrBlank()) return text.lineSequence().first().trim().take(32)
        }
        return null
    }

    /** 只返回唯一的根目录入口 JAR（或明确有唯一 Main-Class 的核心 JAR），绝不把 installer/client/library/辅助插件当成启动文件。 */
    private fun entryJar(jars: List<File>, vararg preferredNames: String): File? {
        preferredNames.firstNotNullOfOrNull { name -> jars.firstOrNull { it.name.equals(name, true) } }?.let { return it }
        val filtered = jars.filter { jar ->
            val name = jar.name.lowercase(Locale.US)
            HELPER_JAR_TOKENS.none { name.contains(it) }
        }
        filtered.singleOrNull()?.let { return it }
        // 多个 JAR 并存时，若仅有一个声明了 Main-Class（排除纯库包/辅助包），采用它；
        // 若多个均无 Main-Class（如单元测试 emptyJar）或均有 Main-Class，保持返回 null 不瞎猜。
        val withMain = filtered.filter { jarManifestValue(it, "Main-Class") != null }
        return withMain.singleOrNull()
    }

    /** NeoForge 版本号 → MC 版本：20.4.x → 1.20.4；21.0.x → 1.21；21.1.x → 1.21.1 … */
    private fun neoForgeMcVersion(neoForgeVersion: String): String? {
        val parts = neoForgeVersion.split(".")
        return when {
            parts.size >= 2 && parts[0] == "20" -> "1.20." + parts[1]
            parts.size >= 2 && parts[0] == "21" ->
                if (parts[1] == "0") "1.21" else "1.21." + parts[1]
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

    private fun readVersionJson(file: File): String? = try {
        if (!file.isFile) null else parseId(file.readText())
    } catch (_: Exception) {
        null
    }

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

    private fun mojangCacheVersion(serverDir: File): String? {
        val cacheDir = File(serverDir, "cache")
        if (!cacheDir.isDirectory) return null
        return cacheDir.listFiles { f -> f.isFile && f.name.startsWith("mojang_") }
            ?.mapNotNull { f ->
                val name = f.name
                val end = name.lastIndexOf(".jar")
                if (end > 7) name.substring(7, end) else null
            }
            ?.firstOrNull()
    }

    private fun jarManifestValue(jar: File?, attribute: String): String? {
        if (jar == null) return null
        return try {
            JarFile(jar).use { jf -> jf.manifest?.mainAttributes?.getValue(attribute) }
        } catch (_: Exception) {
            null
        }
    }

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
