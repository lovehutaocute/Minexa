package com.mineserve.mobile.server

import com.mineserve.mobile.data.InstalledCore
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.ServerRepository
import com.mineserve.mobile.data.isProotGuestRuntime
import com.mineserve.mobile.data.provides
import com.mineserve.mobile.runtime.TermuxRuntime
import java.io.File

/**
 * 服务端启动计划解析器：负责目录 ASCII 迁移、配置端口回读、Allay/BDS 配置同步、
 * Java 版本匹配以及各核心（Forge/NeoForge/Quilt/Bukkit/PNX）启动参数解析。
 */
internal class LaunchPlanResolver(
    private val termux: TermuxRuntime,
    private val repo: ServerRepository,
    private val downloads: CoreDownloadCoordinator
) {

    /**
     * 启动前以**配置文件**为准重读端口（端口的唯一真源）。
     *
     * 覆盖所有启动入口：界面按钮、MCP `start_server`、定时任务、桌面组件、崩溃自动重启。
     * 配置文件不存在（服务端一次都没启动过）或端口非法时原样返回。
     */
    fun adoptConfigPort(config: McConfig, core: InstalledCore): McConfig {
        val fromFile = try {
            val raw = if (core.core == ServerCore.PowerNukkitX) {
                PowerNukkitXConfigManager(termux).read(core.dirName)["server-port"]
            } else {
                ServerPropertiesManager(termux).readProperties(core.dirName)["server-port"]
            }
            raw?.trim()?.toIntOrNull()?.takeIf { it in 1..65535 }
        } catch (_: Exception) {
            null
        } ?: return config
        if (fromFile == config.localPort) return config
        termux.emitLog(
            "[startMc] 配置文件端口 $fromFile 与本地记录 ${config.localPort} 不一致，本次按配置文件启动"
        )
        return config.copy(localPort = fromFile)
    }

    /** Forge's ZipFileSystem cannot parse percent-encoded non-ASCII working paths on Java 25. */
    suspend fun migrateToAsciiServerDir(
        config: McConfig,
        activeCore: InstalledCore
    ): Pair<McConfig, InstalledCore> {
        if (ServerDirNaming.sanitizeDirName(activeCore.dirName) == activeCore.dirName) {
            return config to activeCore
        }

        val source = termux.serverDirFor(activeCore.dirName)
        if (!source.isDirectory) throw RuntimeException("核心目录不存在：${source.absolutePath}")
        val migratedDirName = ServerDirNaming.uniqueDirName(
            ServerDirNaming.autoDirName(activeCore.core),
            emptySet(),
            source.parentFile!!
        )
        val target = File(source.parentFile, migratedDirName)
        if (target.exists()) throw RuntimeException("无法迁移核心目录，目标目录已存在：${target.name}")
        if (!source.renameTo(target)) throw RuntimeException("无法迁移核心目录，请检查存储空间后重试")

        val migratedCore = activeCore.copy(dirName = migratedDirName)
        val migratedConfig = repo.updateAndSaveConfig { current ->
            current.copy(
                installedCores = current.installedCores.map {
                    if (it.name == activeCore.name && it.dirName == activeCore.dirName) migratedCore else it
                }
            )
        }
        termux.emitLog("[startMc] 已迁移核心目录到 ASCII 名称：$migratedDirName")
        return migratedConfig to migratedCore
    }

    /** 启动前确保 BDS 的 `server.properties` 存在且与端口/离线白名单约束同步。 */
    fun syncBdsProperties(serverDir: File, port: Int) {
        try {
            val file = File(serverDir, BdsSupport.PROPERTIES_NAME)
            val before = if (file.isFile) runCatching { file.readText() }.getOrDefault("") else ""
            var after = before
            if (after.isBlank()) {
                after = DEFAULT_BDS_PROPERTIES.replace("{{port}}", port.toString())
                termux.emitLog("[bds] 已生成 server.properties（离线模式 online-mode=false）")
            } else {
                after = setProperty(after, "server-port", port.toString())
                when (readProperty(after, "online-mode")) {
                    null -> {
                        after = setProperty(after, "online-mode", "false")
                        termux.emitLog("[bds] server.properties 缺少 online-mode，已补为 false（离线模式）")
                    }
                    "true" -> {
                        termux.emitLog(
                            "[bds] 警告：online-mode=true（正版验证）。若启动约 75 秒后出现 " +
                                "\"Could not connect to Minecraft services\" 并自行停止，" +
                                "说明当前网络到不了微软认证服务（国内常见），" +
                                "请到属性页把「在线模式」关掉改用离线模式"
                        )
                    }
                }
            }
            if (readProperty(after, "online-mode") == "false" &&
                readProperty(after, "allow-list") != "false"
            ) {
                after = setProperty(after, "allow-list", "false")
                termux.emitLog("[bds] 已关闭 allow-list：离线模式不允许启用白名单（BDS 会拒绝启动）")
            }
            if (after != before) file.writeText(after)
            termux.emitLog(
                "[bds] server.properties ${file.length()} 字节：" +
                    "online-mode=${readProperty(after, "online-mode") ?: "-"}, " +
                    "allow-list=${readProperty(after, "allow-list") ?: "-"}, " +
                    "server-port=${readProperty(after, "server-port") ?: "-"}"
            )
        } catch (e: Exception) {
            termux.emitLog("[bds] 写入 server.properties 失败（沿用配置文件既有值）：${e.message}")
        }
    }

    /** 写入或更新 Allay 专属 `server-settings.yml`（端口与 IPv6 绑定策略）。 */
    fun syncAllaySettings(serverDir: File, config: McConfig) {
        val settings = File(serverDir, "server-settings.yml")
        val forceDisableIpv6 = !config.ipv6ListenAvailable
        if (!settings.exists()) {
            settings.writeText(
                "network-settings:\n" +
                    "  ip: 0.0.0.0\n" +
                    "  port: ${config.localPort}\n" +
                    "  enablev6: ${if (forceDisableIpv6) "false" else "true"}\n"
            )
            termux.emitLog(
                if (forceDisableIpv6) {
                    "[startMc] 已生成 Allay 配置（禁用 IPv6 绑定，端口 ${config.localPort}）"
                } else {
                    "[startMc] 已生成 Allay 配置（当前 JVM 支持 IPv6，保留 :: 绑定，端口 ${config.localPort}）"
                }
            )
        } else {
            val current = settings.readText()
            var updated = if (forceDisableIpv6) {
                current.replace(Regex("enablev6: *true"), "enablev6: false")
            } else {
                current
            }
            updated = updated.replace(Regex("(\n  port: *)\\d+"), "$1${config.localPort}")
            if (updated != current) {
                settings.writeText(updated)
                termux.emitLog("[startMc] 已修正 Allay 配置（端口 ${config.localPort}）")
            }
        }
    }

    /**
     * 在用户选定的 [JavaVendor] 内自动对齐所需 Java 版本，不跨来源切换。
     * 返回 `(effectiveLaunchJava, finalLaunchJava)`。
     */
    fun resolveLaunchJava(
        config: McConfig,
        coreType: ServerCore,
        mcVersion: String
    ): Pair<JavaVersion, JavaVersion> {
        val recommended = recommendedJavaForMinecraft(mcVersion, coreType)
        val launchVendor = config.selectedJavaVendor

        fun requireVersionInVendor(version: JavaVersion, reason: String): JavaVersion {
            val distro = config.prootDistro
            if (launchVendor.provides(version, distro)) return version
            val label = if (launchVendor == JavaVendor.Proot) {
                "${launchVendor.logName} 容器的 ${distro.displayName}"
            } else {
                launchVendor.logName
            }
            val available = launchVendor.availableVersions(distro).joinToString(" / ") { it.displayName }
            val otherDistro = ProotDistro.entries.firstOrNull { distro2 ->
                distro2 != distro && version in launchVendor.availableVersions(distro2)
            }
            val advice = when {
                launchVendor == JavaVendor.Proot && otherDistro != null ->
                    "把「${distro.shortName}」切换到「${otherDistro.shortName}」即可使用 " +
                        "${version.displayName}（切发行版不会删除已装的其他 Java 版本）"
                else ->
                    "请在「运行环境」里改用其他来源，或换一个该来源支持的版本"
            }
            throw RuntimeException(
                "$reason，但当前来源「$label」不提供 ${version.displayName}" +
                    "（该来源可用：$available）。$advice；" +
                    "为避免换掉你选择的运行链路，这里不会自动切换来源。"
            )
        }

        val launchJava = if (recommended != null && config.selectedJavaVersion.ordinal < recommended.ordinal) {
            val target = requireVersionInVendor(
                recommended,
                "$mcVersion 需要 Java ${recommended.displayName} 及以上"
            )
            termux.emitLog("[startMc] $mcVersion 需要 Java ${target.displayName} 及以上（当前选择 ${config.selectedJavaVersion.displayName}），已自动切换")
            runCatching {
                repo.updateAndSaveConfig { it.copy(selectedJavaVersion = target) }
            }
            target
        } else config.selectedJavaVersion

        val effectiveLaunchJava = if (coreType == ServerCore.Forge && isLegacyForgeMcVersion(mcVersion) &&
            launchJava != JavaVersion.Java8 && launchJava != JavaVersion.Java11
        ) {
            val distro = config.prootDistro
            val candidates = listOf(JavaVersion.Java8, JavaVersion.Java11)
                .filter { launchVendor.provides(it, distro) && termux.isJavaInstalled(it, launchVendor) }
            val fallback = candidates.firstOrNull()
                ?: throw RuntimeException(
                    "Forge $mcVersion 需要 Java 8 或 Java 11 运行（不支持 ${launchJava.displayName}），" +
                        "而当前来源「${launchVendor.logName}」" +
                        if (launchVendor.provides(JavaVersion.Java11, distro)) {
                            "尚未安装 Java 8 / Java 11。请在「Java 管理」卡片安装 Java 8（推荐，Ubuntu 环境稳定）后重试"
                        } else {
                            "不提供 Java 8 / Java 11。请在「运行环境」里改用 PRoot 容器或 Termux Java（二者都提供 Java 8/11）后重试"
                        }
                )
            if (fallback == JavaVersion.Java11) {
                termux.emitLog("[startMc] 警告：TUR Java 11 为 Bionic 构建，运行 Forge ≤1.16 可能触发 libjvm 段错误；建议安装 Java 8（Ubuntu）")
            }
            termux.emitLog("[startMc] Forge $mcVersion 不支持 ${launchJava.displayName} 运行，已自动切换 ${fallback.displayName}")
            runCatching {
                repo.updateAndSaveConfig { it.copy(selectedJavaVersion = fallback) }
            }
            fallback
        } else launchJava

        val maxSupported = if (coreType != ServerCore.Forge) {
            maxSupportedJavaForMinecraft(mcVersion, coreType)
        } else null
        val ceilingAlignedJava = if (maxSupported != null && effectiveLaunchJava.ordinal > maxSupported.ordinal) {
            val distro = config.prootDistro
            val supportedInVendor = JavaVersion.entries
                .filter { it.ordinal <= maxSupported.ordinal && launchVendor.provides(it, distro) }
            val fallback = supportedInVendor
                .filter { termux.isJavaInstalled(it, launchVendor) }
                .lastOrNull()
                ?: run {
                    val supportedText = JavaVersion.entries
                        .filter { it.ordinal <= maxSupported.ordinal }
                        .joinToString(" 或 ") { it.displayName }
                    val vendorAdvice = if (supportedInVendor.isNotEmpty()) {
                        val offerText = supportedInVendor.joinToString(" / ") { it.displayName }
                        "尚未安装 $offerText。请在「运行环境」安装 $offerText 后重试"
                    } else {
                        "不提供 $supportedText。请在「运行环境」里改用 Termux JDK（提供 Java 11）或 PRoot 容器（提供 Java 8 / 11）后重试"
                    }
                    throw RuntimeException(
                        "${coreType.displayName} $mcVersion 需要 $supportedText 运行（不支持 ${effectiveLaunchJava.displayName}），" +
                            "而当前来源「${launchVendor.logName}」$vendorAdvice；" +
                            "为避免换掉你选择的运行链路，这里不会自动切换来源。"
                    )
                }
            termux.emitLog(
                "[startMc] ${coreType.displayName} $mcVersion 不支持 ${effectiveLaunchJava.displayName} 运行" +
                    "（最高支持到 ${maxSupported.displayName}），已自动切换 ${fallback.displayName}"
            )
            runCatching {
                repo.updateAndSaveConfig { it.copy(selectedJavaVersion = fallback) }
            }
            fallback
        } else effectiveLaunchJava

        val finalLaunchJava = if (coreType == ServerCore.Allay && ceilingAlignedJava.ordinal < JavaVersion.Java21.ordinal) {
            requireVersionInVendor(JavaVersion.Java21, "Allay 需要 Java 21 运行（当前 ${ceilingAlignedJava.displayName} 未满足）")
            if (!termux.isJavaInstalled(JavaVersion.Java21, launchVendor)) {
                throw RuntimeException("Allay 需要 Java 21 运行（当前 ${ceilingAlignedJava.displayName} 未满足），请先安装 Java 21 后重试")
            }
            termux.emitLog("[startMc] Allay 需要 Java 21 及以上（当前 ${ceilingAlignedJava.displayName}），已自动切换")
            runCatching {
                repo.updateAndSaveConfig { it.copy(selectedJavaVersion = JavaVersion.Java21) }
            }
            JavaVersion.Java21
        } else ceilingAlignedJava

        return ceilingAlignedJava to finalLaunchJava
    }

    /** 按核心类型解析最终 JVM 启动参数（如 `@unix_args.txt`、`-cp ... Main`、`-jar ...`）。 */
    suspend fun resolveLaunchArguments(
        coreType: ServerCore,
        serverDir: File,
        effectiveLaunchJava: JavaVersion,
        finalLaunchJava: JavaVersion,
        launchVendor: JavaVendor,
        jarPath: String?
    ): String? = when (coreType) {
        ServerCore.Spigot, ServerCore.CraftBukkit -> {
            val coreJar = jarPath?.let(::File)
                ?: throw RuntimeException("${coreType.displayName} 核心入口缺失，请检查导入目录")
            bukkitLaunchArguments(serverDir, coreJar)
        }
        ServerCore.Forge -> forgeLaunchArguments(
            serverDir, effectiveLaunchJava, launchVendor, downloads.installerMavenMirror, jarPath
        )
        ServerCore.NeoForge -> neoforgeLaunchArguments(
            serverDir, finalLaunchJava, launchVendor, jarPath
        )
        ServerCore.Quilt -> {
            val launchJar = jarPath?.let(::File)?.takeIf { it.isFile }
                ?: File(serverDir, "quilt-server-launch.jar")
            if (launchJar.exists()) "-jar ${launchJar.absolutePath}"
            else throw RuntimeException("Quilt 启动文件缺失，请重新下载安装核心")
        }
        ServerCore.PowerNukkitX -> {
            val coreJar = jarPath?.let(::File)
                ?: throw RuntimeException("PowerNukkitX 核心入口缺失，请检查导入目录")
            val mainClass = powerNukkitXMainClass(coreJar)
                ?: throw RuntimeException("PowerNukkitX 核心缺少可识别的启动入口（org.powernukkitx.Server/cn.nukkit.Nukkit），请重新下载")
            val languageArg = if (mainClass == "cn.nukkit.Nukkit") " --language=chs" else ""
            "--add-opens=java.base/java.lang=ALL-UNNAMED -cp '${coreJar.absolutePath}:${File(serverDir, "libs").absolutePath}/*' $mainClass$languageArg"
        }
        else -> if (jarPath == null) ServerCoreDetector.detect(serverDir).launchArgs else null
    }

    private suspend fun forgeLaunchArguments(
        serverDir: File,
        javaVersion: JavaVersion,
        javaVendor: JavaVendor = JavaVendor.Termux,
        mirrorUrl: String? = null,
        configuredJarPath: String? = null
    ): String {
        val isGuest = isProotGuestRuntime(termux.selectedProotVendor, javaVersion)
        serverDir.walkTopDown()
            .firstOrNull { it.name == "unix_args.txt" }
            ?.let {
                termux.emitLog("[startMc] Forge 启动方式: unix_args.txt")
                return "@${it.absolutePath}"
            }

        findLegacyForgeServerJar(serverDir, javaVersion)?.let { jar ->
            termux.emitLog("[startMc] Forge 旧版启动方式: ${jar.name}")
            return if (isGuest) {
                "-jar '${jar.relativeTo(serverDir).invariantSeparatorsPath}'"
            } else {
                "-jar ${jar.absolutePath}"
            }
        }

        configuredJarPath?.let(::File)?.takeIf {
            it.isFile && !isForgeInstallerJar(it, serverDir, javaVersion) &&
                ServerCoreDetector.inspectInstallerJar(it) == null
        }?.let { hybridJar ->
            termux.emitLog("[startMc] Forge/混合端启动方式: ${hybridJar.name}")
            return if (isGuest) {
                "-jar '${hybridJar.relativeTo(serverDir).invariantSeparatorsPath}'"
            } else {
                "-jar ${hybridJar.absolutePath}"
            }
        }

        val installerCandidates = buildList {
            add(File(serverDir, "server.jar"))
            serverDir.listFiles()
                ?.filter { it.isFile && it.name.startsWith("forge-") && it.name.endsWith(".jar") }
                ?.forEach(::add)
        }.distinctBy { it.absolutePath }
        val installerJar = installerCandidates.firstOrNull {
            isForgeInstallerJar(it, serverDir, javaVersion)
        }
        if (installerJar != null) {
            termux.emitLog("[startMc] Forge 安装产物不完整，正在自动执行安装器补全启动文件...")
            val outcome = downloads.runInstallerWithRetry(
                installerJar.absolutePath,
                serverDir,
                "Forge",
                File(termux.installer.rootDir, "tmp").apply { mkdirs() },
                javaVersion,
                javaVendor,
                mirrorUrl
            )
            if (outcome.code == 0) {
                serverDir.walkTopDown().firstOrNull { it.name == "unix_args.txt" }?.let { unixArgs ->
                    termux.emitLog("[startMc] Forge 启动文件已补全: unix_args.txt")
                    return "@${unixArgs.absolutePath}"
                }
                findLegacyForgeServerJar(serverDir, javaVersion)?.let { jar ->
                    termux.emitLog("[startMc] Forge 旧版服务端文件已修复: ${jar.name}")
                    return if (isGuest) {
                        "-jar '${jar.relativeTo(serverDir).invariantSeparatorsPath}'"
                    } else {
                        "-jar ${jar.absolutePath}"
                    }
                }
            }
            throw RuntimeException("Forge 服务端部署不完整，请检查网络后重新下载安装核心")
        }

        throw RuntimeException("Forge 启动文件缺失：未找到 unix_args.txt 或 forge-*.jar，请重新下载安装核心")
    }

    private suspend fun neoforgeLaunchArguments(
        serverDir: File,
        javaVersion: JavaVersion,
        javaVendor: JavaVendor,
        configuredJarPath: String? = null
    ): String {
        val isGuest = isProotGuestRuntime(termux.selectedProotVendor, javaVersion)
        File(serverDir, "libraries/net/neoforged")
            .takeIf { it.isDirectory }
            ?.walkTopDown()
            ?.firstOrNull { it.name == "unix_args.txt" }
            ?.let { return "@${it.absolutePath}" }
        serverDir.walkTopDown()
            .firstOrNull { it.name == "unix_args.txt" }
            ?.let { return "@${it.absolutePath}" }

        configuredJarPath?.let(::File)?.takeIf {
            it.isFile && ServerCoreDetector.inspectInstallerJar(it) == null
        }?.let { hybridJar ->
            return if (isGuest) {
                "-jar '${hybridJar.relativeTo(serverDir).invariantSeparatorsPath}'"
            } else {
                "-jar ${hybridJar.absolutePath}"
            }
        }

        val installerJar = serverDir.listFiles { f -> f.isFile && f.name.endsWith(".jar", true) }
            ?.firstOrNull { ServerCoreDetector.inspectInstallerJar(it)?.core == ServerCore.NeoForge }
        if (installerJar != null) {
            termux.emitLog("[startMc] NeoForge 启动文件缺失，正在执行安装器 ${installerJar.name}...")
            downloads.prepareNeoForgeLibraries(installerJar, serverDir)
            val outcome = downloads.runInstallerWithRetry(
                installerJar.absolutePath,
                serverDir,
                "NeoForge",
                File(termux.installer.rootDir, "tmp").apply { mkdirs() },
                javaVersion,
                javaVendor
            )
            if (outcome.code == 0) {
                serverDir.walkTopDown().firstOrNull { it.name == "unix_args.txt" }?.let {
                    return "@${it.absolutePath}"
                }
            }
        }
        throw RuntimeException("NeoForge 启动文件缺失，请重新下载安装核心")
    }

    private fun readProperty(text: String, key: String): String? =
        Regex("(?m)^\\s*${Regex.escape(key)}\\s*=\\s*(.*)$")
            .find(text)
            ?.groupValues
            ?.get(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun setProperty(text: String, key: String, value: String): String {
        val pattern = Regex("(?m)^\\s*${Regex.escape(key)}\\s*=.*$")
        return when {
            pattern.containsMatchIn(text) -> text.replace(pattern, "$key=$value")
            text.isBlank() -> "$key=$value\n"
            else -> text.trimEnd() + "\n$key=$value\n"
        }
    }

    companion object {
        private val DEFAULT_BDS_PROPERTIES = """
            server-name=Dedicated Server
            gamemode=survival
            force-gamemode=false
            difficulty=easy
            allow-cheats=false
            max-players=10
            online-mode=false
            allow-list=false
            server-port={{port}}
            server-portv6=19133
            enable-lan-visibility=true
            view-distance=32
            tick-distance=4
            player-idle-timeout=30
            max-threads=8
            level-name=Bedrock level
            level-seed=
            default-player-permission-level=member
            texturepack-required=false
            content-log-file-enabled=false
            compression-threshold=1
            compression-algorithm=zlib
            server-authoritative-movement=server-auth
            player-movement-score-threshold=20
            player-movement-distance-threshold=0.3
            player-movement-duration-threshold-in-ms=500
            correct-player-movement=false
            server-authoritative-block-breaking=false
        """.trimIndent() + "\n"
    }
}
