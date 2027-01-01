package com.mineserve.mobile.mcp

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import com.mineserve.mobile.BuildConfig
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.AutoBackupType
import com.mineserve.mobile.data.AutomationFrequency
import com.mineserve.mobile.data.AutomationScheduler
import com.mineserve.mobile.data.AutomationServerCondition
import com.mineserve.mobile.data.AutomationTask
import com.mineserve.mobile.data.AutomationTaskType
import com.mineserve.mobile.data.AutomationTriggerType
import com.mineserve.mobile.data.BackupScopeItem
import com.mineserve.mobile.data.BdsChannel
import com.mineserve.mobile.data.BdsDigestStore
import com.mineserve.mobile.data.BdsVersionCatalogLoader
import com.mineserve.mobile.data.CronExpression
import com.mineserve.mobile.data.DownloadMirror
import com.mineserve.mobile.data.FileOps
import com.mineserve.mobile.data.FrpLocalTarget
import com.mineserve.mobile.data.FrpProfiles
import com.mineserve.mobile.data.InstalledCore
import com.mineserve.mobile.data.JavaRuntime
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.JvmFlavor
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.PhpVersion
import com.mineserve.mobile.data.ProotContainerProfile
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.data.RuntimeKind
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.ServerPort
import com.mineserve.mobile.data.ServerRepository
import com.mineserve.mobile.data.ServerStorage
import com.mineserve.mobile.data.StartupPhase
import com.mineserve.mobile.data.StepStatus
import com.mineserve.mobile.data.StorageLocation
import com.mineserve.mobile.data.TunnelType
import com.mineserve.mobile.data.WebDavSyncScheduleMode
import com.mineserve.mobile.ftp.FtpServerManager
import com.mineserve.mobile.server.BackupManager
import com.mineserve.mobile.server.BdsPacks
import com.mineserve.mobile.server.BdsSupport
import com.mineserve.mobile.server.BdsUpdater
import com.mineserve.mobile.server.BdsWorldGen
import com.mineserve.mobile.server.ChunkOptimizer
import com.mineserve.mobile.server.CrashCaseStore
import com.mineserve.mobile.server.CrashInsight
import com.mineserve.mobile.server.CrashInsightEngine
import com.mineserve.mobile.server.CrashReportAnalyzer
import com.mineserve.mobile.server.CrashReportManager
import com.mineserve.mobile.server.EnvInfo
import com.mineserve.mobile.server.ExternalBackupStore
import com.mineserve.mobile.server.JavaWorldGen
import com.mineserve.mobile.server.McServerController
import com.mineserve.mobile.server.PlayerManager
import com.mineserve.mobile.server.PluginManager
import com.mineserve.mobile.server.PowerNukkitXConfigManager
import com.mineserve.mobile.server.ServerCoreDetector
import com.mineserve.mobile.server.ServerPropertiesManager
import com.mineserve.mobile.server.TriggerInfo
import com.mineserve.mobile.server.WebDavBackupSyncer
import com.mineserve.mobile.server.WorldManager
import com.mineserve.mobile.server.Worlds
import com.mineserve.mobile.server.sendSaveWorld
import com.mineserve.mobile.service.AutomationRunner
import com.mineserve.mobile.service.WebDavBackupWorker
import com.mineserve.mobile.ui.TerminalContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * MCP 工具执行器：覆盖运行环境、核心实例、服务端属性、玩家、世界与区块、BDS、
 * 诊断与崩溃报告、网络穿透、自动化任务、快照、插件/模组下载与后台任务管理。
 */
internal class McpToolRunner(
    private val app: McApplication,
    private val repo: ServerRepository,
    private val controller: McServerController,
    private val pluginManager: PluginManager,
    private val jobs: McpJobRegistry,
    private val startKeepAlive: () -> Unit = {}
) {
    private val termux get() = repo.termuxRuntime
    private val backups = BackupManager(repo.termuxRuntime)

    /** 返回 null 表示该工具名不由本类处理 */
    suspend fun call(name: String, args: JsonObject?): McpToolResult? = when (name) {
        // 运行环境与依赖
        "get_runtime_info" -> runtimeInfo()
        "select_java" -> selectJava(args)
        "install_java" -> installJava(args)
        "remove_java" -> removeJava(args)
        "reinstall_java" -> reinstallJava(args)
        "delete_proot_container" -> deleteProotContainer(args)
        "install_php" -> installPhp(args)
        "remove_php" -> removePhp(args)
        "install_dependencies" -> installDependencies(args)
        "remove_dependencies" -> removeDependencies(args)
        "install_apt_package" -> installAptPackage(args)
        "repair_runtime" -> repairRuntime(args)
        "check_command" -> checkCommand(args)
        "set_download_mirror" -> setDownloadMirror(args)
        "set_apt_mirror" -> setAptMirror(args)
        // 核心与实例
        "list_core_versions" -> listCoreVersions(args)
        "create_server" -> createServer(args)
        "delete_server" -> deleteServer(args)
        "restart_server" -> restartServer(args)
        // 服务端配置与玩家
        "get_server_properties" -> getServerProperties(args)
        "set_server_properties" -> setServerProperties(args)
        "list_players" -> listPlayers(args)
        "manage_player" -> managePlayer(args)
        // 世界与备份
        "list_worlds" -> listWorlds(args)
        "switch_world" -> switchWorld(args)
        "create_world" -> createWorld(args)
        "delete_world" -> deleteWorld(args)
        "optimize_chunks" -> optimizeChunks(args)
        "get_world_map_summary" -> getWorldMapSummary(args)
        "manage_world_waypoints" -> manageWorldWaypoints(args)
        "backup_server" -> backupServer(args)
        "sync_webdav_backup" -> syncWebDavBackup(args)
        "list_snapshots" -> listSnapshots()
        "create_snapshot" -> createSnapshot(args)
        "restore_snapshot" -> restoreSnapshot(args)
        "delete_snapshot" -> deleteSnapshot(args)
        // BDS 专项
        "get_bds_status" -> getBdsStatus(args)
        "init_bds_environment" -> initBdsEnvironment(args)
        "list_bds_addons" -> listBdsAddons(args)
        "toggle_bds_addon" -> toggleBdsAddon(args)
        "list_bds_versions" -> listBdsVersions(args)
        "update_bds_core" -> updateBdsCore(args)
        // 插件与模组
        "list_plugins" -> listPlugins(args)
        "install_plugin" -> installPlugin(args)
        "toggle_plugin" -> togglePlugin(args)
        "delete_plugin" -> deletePlugin(args)
        "install_mod" -> installMod(args)
        "update_addons" -> updateAddons(args)
        // 日志与诊断
        "run_diagnostics" -> runDiagnostics(args)
        "get_app_log" -> appLog(args)
        "clear_app_log" -> clearAppLog()
        "get_last_run_log" -> lastRunLog(args)
        "get_crash_insight" -> crashInsight(args)
        "list_crash_reports" -> listCrashReports(args)
        "read_crash_report" -> readCrashReport(args)
        "get_device_info" -> deviceInfo()
        "check_port" -> checkPort(args)
        "http_probe" -> httpProbe(args)
        // 网络、FTP 与自动化
        "get_tunnel_status" -> getTunnelStatus()
        "control_tunnel" -> controlTunnel(args)
        "get_ftp_status" -> getFtpStatus()
        "control_ftp" -> controlFtp(args)
        "control_web_admin" -> controlWebAdmin(args)
        "list_automation_tasks" -> listAutomationTasks()
        "run_automation_task" -> runAutomationTask(args)
        "toggle_automation_task" -> toggleAutomationTask(args)
        "create_automation_task" -> createAutomationTask(args)
        "update_automation_task" -> updateAutomationTask(args)
        "delete_automation_task" -> deleteAutomationTask(args)
        // 应用配置与任务
        "get_config" -> getConfig()
        "set_config" -> setConfig(args)
        "wait_for_server" -> waitForServer(args)
        "wait_for_log" -> waitForLog(args)
        "file_hash" -> fileHash(args)
        "get_job" -> getJob(args)
        "list_jobs" -> listJobs()
        else -> null
    }

    // ══════════════════════════════════════════════════════════
    // 运行环境与依赖
    // ══════════════════════════════════════════════════════════

    private fun runtimeInfo(): McpToolResult {
        val config = repo.currentConfig()
        val installedRuntimes = termux.installedJavaRuntimes()
        val installedPhp = PhpVersion.entries.filter { termux.isPhpInstalled(it) }
        val deps = termux.installedDependencySteps()
        val doneDeps = deps.count { it.status == StepStatus.Done }
        app.bdsEnvironment.refresh()
        val bdsEnv = app.bdsEnvironment.status.value
        val json = buildJsonObject {
            put("appVersion", BuildConfig.VERSION_NAME)
            put("bootstrapReady", termux.isReady())
            put("nativeShellReady", termux.hasNativeShell())
            put("termuxContainerReady", termux.isTermuxEnvReady())
            put("serverRunning", termux.isMcRunning())
            put("rootDir", termux.installer.rootDir.absolutePath)
            put("serversDir", termux.serversDir.absolutePath)
            put("selectedJavaVendor", config.selectedJavaVendor.name)
            put("selectedJavaVersion", config.selectedJavaVersion.name)
            put("prootDistro", config.prootDistro.name)
            put("selectedPhpVersion", config.selectedPhpVersion.name)
            put("downloadMirror", config.downloadMirror.name)
            put("aptMirror", config.aptMirror.name)
            val notInstalledJava = mutableListOf<String>()
            put("java", buildJsonObject {
                JavaVendor.entries.forEach { vendor ->
                    vendor.versions.forEach { v ->
                        val runtime = JavaRuntime(vendor, v)
                        val installed = runtime in installedRuntimes
                        val isSelected = vendor == config.selectedJavaVendor && v == config.selectedJavaVersion
                        val key = "${vendor.name}.${v.name}"
                        if (installed || isSelected) {
                            val (usable, detail) = termux.javaRuntimeDiagnostic(v, vendor)
                            put(key, buildJsonObject {
                                put("vendor", vendor.name)
                                put("version", v.name)
                                put("installed", installed)
                                put("usable", usable)
                                put("detail", detail)
                            })
                        } else {
                            notInstalledJava += key
                        }
                    }
                }
            })
            if (notInstalledJava.isNotEmpty()) {
                put("notInstalledJava", buildJsonArray {
                    notInstalledJava.forEach { add(JsonPrimitive(it)) }
                })
            }
            put("prootContainers", buildJsonObject {
                ProotDistro.entries.forEach { distro ->
                    val st = termux.prootContainerState(distro)
                    val sizeMb = termux.prootContainerSizeBytes(distro) / MIB
                    put(distro.name, buildJsonObject {
                        put("label", distro.displayName)
                        put("rootfsPresent", st.rootfsPresent)
                        put("shellUsable", st.shellUsable)
                        put("ready", st.readyMarkerPresent)
                        put("sizeMb", sizeMb)
                        put("availableJavaVersions", buildJsonArray {
                            distro.availableJavaVersions.forEach { add(JsonPrimitive(it.name)) }
                        })
                        put("installedJavaVersions", buildJsonArray {
                            st.installedVersions.forEach { add(JsonPrimitive(it.name)) }
                        })
                    })
                }
            })
            put("bdsEnvironment", buildJsonObject {
                put("installed", bdsEnv.installed)
                put("upgradeRequired", bdsEnv.upgradeRequired)
                put("installing", bdsEnv.installing)
                put("stage", bdsEnv.stage?.name ?: "")
                put("box64Version", bdsEnv.box64Version ?: "")
                put("distroLabel", bdsEnv.distroLabel ?: "")
                put("error", bdsEnv.error?.name ?: "")
            })
            put("phpInstalled", buildJsonArray { installedPhp.forEach { add(JsonPrimitive(it.name)) } })
            put("dependencies", buildJsonArray {
                deps.forEach { state ->
                    add(buildJsonObject {
                        put("step", state.step.name)
                        put("label", state.step.label)
                        put("status", state.status.name)
                        put("done", state.status == StepStatus.Done)
                    })
                }
            })
            put("commands", buildJsonObject {
                listOf("sh", "bash", "java", "frpc", "proot", "php", "easyTier").forEach { cmd ->
                    put(cmd, termux.isCommandInstalled(cmd))
                }
            })
            val stat = runCatching { StatFs(termux.installer.rootDir.absolutePath) }.getOrNull()
            if (stat != null) {
                put("runtimeDiskFreeMb", stat.availableBytes / MIB)
                put("runtimeDiskTotalMb", stat.totalBytes / MIB)
            }
        }
        val summary = "bootstrap=" + (if (termux.isReady()) "ready" else "NOT ready") +
            " java=" + (
                installedRuntimes.joinToString(",") { "${it.vendor.name}.${it.version.name}" }
                    .ifEmpty { "none" }
                ) +
            " prootDistro=${config.prootDistro.name}" +
            " bdsEnv=" + (if (bdsEnv.installed) "ready" else "not_installed") +
            " php=" + (installedPhp.joinToString(",") { it.name }.ifEmpty { "none" }) +
            " dependencies=$doneDeps/${deps.size}"
        return McpToolResult(summary + "\n" + json)
    }

    private suspend fun installJava(args: JsonObject?): McpToolResult {
        val config0 = repo.currentConfig()
        val vendor = parseJavaVendor(args) ?: return bad(
            "Unknown vendor. Use one of: " + JavaVendor.entries.joinToString(", ") { it.name }
        )
        if (termux.isMcRunning()) return serverBusyError("installing a Java runtime")
        val rawVersion = McpArgs.string(args, "version")
        val rawDistro = McpArgs.string(args, "distro")?.trim()?.takeIf { it.isNotEmpty() }
        val distro = if (rawDistro != null) {
            parseProotDistro(rawDistro) ?: return bad(
                "Unknown distro '$rawDistro'. Use one of: " + ProotDistro.entries.joinToString(", ") { it.name }
            )
        } else {
            val parsedGuess = parseJavaVersion(rawVersion, null)
            if (vendor == JavaVendor.Proot && parsedGuess == JavaVersion.Java8) ProotDistro.Focal else config0.prootDistro
        }
        val allowed = vendor.availableVersions(distro)
        val version = parseJavaVersion(rawVersion, vendor, distro)
            ?: return bad(
                "Missing/invalid argument: version for ${vendor.name}" +
                    (if (vendor == JavaVendor.Proot) "/${distro.name}" else "") +
                    ". Use one of: " + allowed.joinToString(", ") { it.name }
            )
        if (vendor == JavaVendor.Proot && !termux.isCommandInstalled("proot")) {
            return bad("PRoot native loader is unavailable on this build/device.")
        }
        val label = "${vendor.name}" + (if (vendor == JavaVendor.Proot) "(${distro.name})" else "") + ".${version.name}"
        return runJob(args, "install_java:$label") { job ->
            job.log("Installing ${vendor.logName} ${version.displayName} (distro=${distro.displayName})...")
            val lastPct = AtomicInteger(-10)
            val ok = termux.installJava(
                version = version,
                vendor = vendor,
                onProgress = { pct ->
                    if (pct >= 0 && pct / 10 != lastPct.get() / 10) {
                        lastPct.set(pct)
                        job.log("  $pct%")
                    }
                },
                distro = distro
            )
            if (!ok) {
                dumpAppLog(job)
                throw IllegalStateException("$label installation reported failure")
            }
            val updatedCfg = repo.updateAndSaveConfig {
                it.copy(
                    selectedJavaVendor = vendor,
                    selectedJavaVersion = version,
                    prootDistro = if (vendor == JavaVendor.Proot) distro else it.prootDistro
                )
            }
            termux.selectedProotVendor = vendor
            if (vendor == JavaVendor.Proot) termux.selectedProotDistro = distro
            runCatching { termux.ensureShellRcFile(version, vendor, updatedCfg.jvmFlavor) }
            val (usable, detail) = termux.javaRuntimeDiagnostic(version, vendor)
            if (!usable) dumpAppLog(job)
            "$label installed (usable=$usable, detail=$detail). Default Java runtime has been automatically switched to $label; call start_server + wait_for_server directly without UI clicking or manual shell workarounds."
        }
    }

    private suspend fun selectJava(args: JsonObject?): McpToolResult {
        val config0 = repo.currentConfig()
        val vendor = parseJavaVendor(args) ?: return bad(
            "Unknown vendor. Use one of: " + JavaVendor.entries.joinToString(", ") { it.name }
        )
        val rawVersion = McpArgs.string(args, "version")
        val rawDistro = McpArgs.string(args, "distro")?.trim()?.takeIf { it.isNotEmpty() }
        val distro = if (rawDistro != null) {
            parseProotDistro(rawDistro) ?: return bad(
                "Unknown distro '$rawDistro'. Use one of: " + ProotDistro.entries.joinToString(", ") { it.name }
            )
        } else {
            val parsedGuess = parseJavaVersion(rawVersion, null)
            if (vendor == JavaVendor.Proot && parsedGuess == JavaVersion.Java8) ProotDistro.Focal else config0.prootDistro
        }
        val allowed = vendor.availableVersions(distro)
        val version = parseJavaVersion(rawVersion, vendor, distro)
            ?: return bad(
                "Missing/invalid argument: version for ${vendor.name}" +
                    (if (vendor == JavaVendor.Proot) "/${distro.name}" else "") +
                    ". Use one of: " + allowed.joinToString(", ") { it.name }
            )
        val label = "${vendor.name}" + (if (vendor == JavaVendor.Proot) "(${distro.name})" else "") + ".${version.name}"
        if (vendor == JavaVendor.Proot) termux.selectedProotDistro = distro
        val (usable, detail) = withContext(Dispatchers.IO) { termux.javaRuntimeDiagnostic(version, vendor) }
        if (!usable) {
            return bad("$label is not installed or usable ($detail). Install it first with install_java.")
        }
        val updatedCfg = repo.updateAndSaveConfig {
            it.copy(
                selectedJavaVendor = vendor,
                selectedJavaVersion = version,
                prootDistro = if (vendor == JavaVendor.Proot) distro else it.prootDistro
            )
        }
        termux.selectedProotVendor = vendor
        if (vendor == JavaVendor.Proot) termux.selectedProotDistro = distro
        runCatching { termux.ensureShellRcFile(version, vendor, updatedCfg.jvmFlavor) }
        return McpToolResult("Default Java runtime switched to $label ($detail).")
    }

    private suspend fun removeJava(args: JsonObject?): McpToolResult {
        val config0 = repo.currentConfig()
        val vendor = parseJavaVendor(args) ?: return bad(
            "Unknown vendor. Use one of: " + JavaVendor.entries.joinToString(", ") { it.name }
        )
        val rawDistro = McpArgs.string(args, "distro")?.trim()?.takeIf { it.isNotEmpty() }
        val distro = if (rawDistro != null) {
            parseProotDistro(rawDistro) ?: return bad(
                "Unknown distro '$rawDistro'. Use one of: " + ProotDistro.entries.joinToString(", ") { it.name }
            )
        } else {
            val parsedGuess = parseJavaVersion(McpArgs.string(args, "version"), null)
            if (vendor == JavaVendor.Proot && parsedGuess == JavaVersion.Java8) ProotDistro.Focal else config0.prootDistro
        }
        val version = parseJavaVersion(McpArgs.string(args, "version"), vendor, distro)
            ?: return bad(
                "Missing/invalid argument: version. Use one of: " +
                    vendor.availableVersions(distro).joinToString(", ") { it.name }
            )
        val label = "${vendor.logName}" + (if (vendor == JavaVendor.Proot) "(${distro.name})" else "") + " ${version.displayName}"
        requireConfirm(args, "remove $label")?.let { return it }
        if (termux.isMcRunning()) return bad("The server is running; stop it before removing a Java runtime.")
        val ok = if (vendor == JavaVendor.Proot) {
            if (!termux.isJavaReadyForDistro(version, distro)) {
                return McpToolResult("$label is not installed; nothing to remove.")
            }
            termux.uninstallProotJava(ProotContainerProfile(distro, version))
        } else {
            if (!termux.isJavaInstalled(version, vendor)) {
                return McpToolResult("$label is not installed; nothing to remove.")
            }
            termux.deleteJava(version, vendor)
        }
        return McpToolResult(
            if (ok) "Removed $label." else "Failed to remove $label; it is still present.",
            isError = !ok
        )
    }

    private suspend fun reinstallJava(args: JsonObject?): McpToolResult {
        val config0 = repo.currentConfig()
        val vendor = parseJavaVendor(args, config0.selectedJavaVendor) ?: return bad(
            "Unknown vendor. Use one of: " + JavaVendor.entries.joinToString(", ") { it.name }
        )
        if (termux.isMcRunning()) return bad("The server is running; stop it before reinstalling the Java runtime.")
        val rawDistro = McpArgs.string(args, "distro")?.trim()?.takeIf { it.isNotEmpty() }
        val distro = if (rawDistro != null) {
            parseProotDistro(rawDistro) ?: return bad(
                "Unknown distro '$rawDistro'. Use one of: " + ProotDistro.entries.joinToString(", ") { it.name }
            )
        } else {
            val parsedGuess = parseJavaVersion(McpArgs.string(args, "version"), null)
            if (vendor == JavaVendor.Proot && parsedGuess == JavaVersion.Java8) ProotDistro.Focal else config0.prootDistro
        }
        val available = vendor.availableVersions(distro)
        val rawVer = McpArgs.string(args, "version")
        val version = if (!rawVer.isNullOrBlank()) {
            parseJavaVersion(rawVer, vendor, distro) ?: return bad(
                "Invalid version '$rawVer' for ${vendor.name}" +
                    (if (vendor == JavaVendor.Proot) "/${distro.name}" else "") +
                    ". Use one of: " + available.joinToString(", ") { it.name }
            )
        } else {
            config0.selectedJavaVersion.takeIf { it in available } ?: available.first()
        }
        val label = "${vendor.name}" + (if (vendor == JavaVendor.Proot) "(${distro.name})" else "") + ".${version.name}"
        return runJob(args, "reinstall_java:$label") { job ->
            job.log("Re-installing ${vendor.logName} ${version.displayName} (distro=${distro.displayName})...")
            if (vendor == JavaVendor.Proot) {
                termux.uninstallProotJava(ProotContainerProfile(distro, version))
            } else {
                termux.deleteJava(version, vendor)
            }
            if (!termux.installJava(version, vendor, distro = distro)) {
                dumpAppLog(job)
                throw IllegalStateException("$label reinstallation reported failure")
            }
            if (vendor == JavaVendor.Proot) {
                termux.selectedProotDistro = distro
                repo.updateAndSaveConfig { it.copy(selectedJavaVendor = vendor, selectedJavaVersion = version, prootDistro = distro) }
            }
            val (usable, detail) = termux.javaRuntimeDiagnostic(version, vendor)
            if (!usable) dumpAppLog(job)
            "reinstalled; $label usable=$usable detail=$detail"
        }
    }

    private suspend fun deleteProotContainer(args: JsonObject?): McpToolResult {
        val rawDistro = McpArgs.string(args, "distro")?.trim()
        val distro = parseProotDistro(rawDistro) ?: return bad(
            "Missing/invalid argument: distro. Use one of: " + ProotDistro.entries.joinToString(", ") { it.name }
        )
        requireConfirm(args, "permanently delete the entire PRoot ${distro.displayName} container")?.let { return it }
        if (termux.isMcRunning()) return bad("The server is running; stop it before deleting a PRoot container.")
        val st = termux.prootContainerState(distro)
        if (!st.rootfsPresent) {
            return McpToolResult("PRoot container ${distro.displayName} (${distro.name}) is not installed; nothing to remove.")
        }
        val ok = withContext(Dispatchers.IO) { termux.deleteProotContainer(distro) }
        return McpToolResult(
            if (ok) "Deleted PRoot container ${distro.displayName} (${distro.name})."
            else "Failed to delete PRoot container ${distro.displayName}; check file locks.",
            isError = !ok
        )
    }

    private suspend fun installPhp(args: JsonObject?): McpToolResult {
        if (!termux.isReady()) return notReady()
        val version = parsePhpVersion(McpArgs.string(args, "version"))
            ?: return bad("Invalid argument: version. Use one of: " + PhpVersion.entries.joinToString(", ") { it.name })
        return runJob(args, "install_php:${version.name}") { job ->
            job.log("Installing ${version.displayName} (${version.tarballAsset})...")
            val ok = termux.installPhp(version) { line -> job.log(line) }
            if (!ok) {
                dumpAppLog(job)
                throw IllegalStateException("${version.displayName} installation reported failure")
            }
            "${version.name} installed at ${termux.phpRuntimeDirFor(version).absolutePath}"
        }
    }

    private suspend fun removePhp(args: JsonObject?): McpToolResult {
        val version = parsePhpVersion(McpArgs.string(args, "version"))
            ?: return bad("Invalid argument: version. Use one of: " + PhpVersion.entries.joinToString(", ") { it.name })
        if (termux.isMcRunning()) return bad("The server is running; stop it before removing a PHP runtime.")
        if (!termux.isPhpInstalled(version)) return McpToolResult("${version.displayName} is not installed; nothing to remove.")
        val ok = termux.deletePhp(version)
        return McpToolResult(
            if (ok) "Removed ${version.displayName}." else "Failed to remove ${version.displayName}; it is still present.",
            isError = !ok
        )
    }

    private suspend fun installDependencies(args: JsonObject?): McpToolResult {
        if (termux.isMcRunning()) {
            return bad(
                "The server is running; stop it before installing dependencies " +
                    "(runtime files cannot be updated while MC is running)."
            )
        }
        return runJob(args, "install_dependencies") { job ->
            job.log("Installing runtime dependencies (fonts / native proot)...")
            val ok = controller.installDependencies()
            if (!ok) {
                dumpAppLog(job)
                throw IllegalStateException("installDependencies reported failure; check apt mirror with set_apt_mirror")
            }
            termux.installedDependencySteps().joinToString(", ") { "${it.step.name}=${it.status.name}" }
        }
    }

    private suspend fun removeDependencies(args: JsonObject?): McpToolResult {
        requireConfirm(args, "remove the installed runtime dependencies (fonts / proot)")?.let { return it }
        if (termux.isMcRunning()) return bad("The server is running; stop it before removing dependencies.")
        val removed = termux.deleteDependencies()
        return McpToolResult("Dependency removal finished ($removed entries touched). Verify with get_runtime_info.")
    }

    private suspend fun installAptPackage(args: JsonObject?): McpToolResult {
        if (termux.isMcRunning()) return serverBusyError("installing apt packages")
        val packages = McpArgs.stringList(args, "packages")
        if (packages.isEmpty()) return bad("Missing required argument: packages (string or array of apt package names)")
        val invalid = packages.firstOrNull { !APT_PACKAGE_RE.matches(it) }
        if (invalid != null) {
            return bad("Invalid package name '$invalid'. Allowed: letters, digits, '.', '+', '-', '_' (max 64 chars).")
        }
        val container = McpArgs.string(args, "container")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "proot"
        val rawDistro = McpArgs.string(args, "distro")?.trim()?.takeIf { it.isNotEmpty() }
        val distro = if (rawDistro != null) {
            parseProotDistro(rawDistro) ?: return bad(
                "Unknown distro '$rawDistro'. Use one of: " + ProotDistro.entries.joinToString(", ") { it.name }
            )
        } else repo.currentConfig().prootDistro

        return when (container) {
            "native" -> runJob(args, "install_apt_package:native:${packages.joinToString("+")}") { job ->
                job.log("apt(native): resolving & unpacking ${packages.joinToString(" ")} into native-runtime")
                val res = termux.installAptPackagesNative(packages) { msg -> job.log(msg) }
                if (!res.success) {
                    throw IllegalStateException(res.error ?: "Native APT installation failed; try set_apt_mirror")
                }
                "installed ${res.installedPackages.joinToString(", ")} (${res.filesWritten} files)"
            }
            "proot" -> {
                val st = termux.prootContainerState(distro)
                if (!st.shellUsable) {
                    return bad(
                        "PRoot ${distro.displayName} container is not initialized yet. " +
                            "Install a PRoot Java runtime first (install_java vendor=Proot distro=${distro.name}), " +
                            "or pass container=native for shared libraries/fonts."
                    )
                }
                runJob(args, "install_apt_package:proot(${distro.name}):${packages.joinToString("+")}") { job ->
                    val pkgList = packages.joinToString(" ")
                    val cmd = "apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends $pkgList"
                    job.log("apt(proot/${distro.name}): $cmd")
                    val code = withContext(Dispatchers.IO) {
                        termux.execContainerCommand(TerminalContainer.Proot(distro), cmd) { line ->
                            job.log(line)
                        }
                    }
                    if (code != 0) {
                        throw IllegalStateException("apt-get inside PRoot ${distro.name} exited with code $code")
                    }
                    "installed $pkgList inside PRoot ${distro.displayName}"
                }
            }
            else -> bad("Unknown container '$container'. Use: proot (default) or native")
        }
    }

    private suspend fun repairRuntime(args: JsonObject?): McpToolResult {
        val target = McpArgs.string(args, "target")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "auto"
        if (target !in REPAIR_TARGETS) {
            return bad("Unknown target '$target'. Use one of: " + REPAIR_TARGETS.joinToString(", "))
        }
        if (target != "bootstrap" && !termux.isReady()) return notReady()
        if (target in REPAIR_TARGETS_TOUCHING_ROOTFS && termux.isMcRunning()) {
            return serverBusyError("repairing the runtime (target=$target)")
        }
        return runJob(args, "repair_runtime:$target") { job ->
            val config = repo.currentConfig()
            job.log("repair target=$target")
            when (target) {
                "bootstrap" -> {
                    val ok = termux.bootstrap { phase, pct -> job.log("  bootstrap $phase $pct%") }
                    if (!ok) throw IllegalStateException("bootstrap reported failure")
                    "native-runtime skeleton rebuilt"
                }
                "refresh" -> "refreshTermux applied ${termux.refreshTermux()} fix(es)"
                "jvm" -> when (config.selectedJavaVendor) {
                    JavaVendor.Fcl -> "selected runtime is FCL (${config.selectedJavaVersion.name}); use reinstall_java with vendor=Fcl"
                    JavaVendor.Proot -> {
                        val tr = termux.repairTrustStore(config.selectedJavaVersion, JavaVendor.Proot)
                        val st = termux.prootContainerState(config.prootDistro)
                        "PRoot ${config.prootDistro.name} shellUsable=${st.shellUsable}; truststore=${tr.summary}"
                    }
                    JavaVendor.Termux -> {
                        val fixed = termux.ensureJvmComplete(config.selectedJavaVersion)
                        val tr = termux.repairTrustStore(config.selectedJavaVersion, JavaVendor.Termux)
                        "ensureJvmComplete(${config.selectedJavaVersion.name}) -> $fixed; truststore=${tr.summary}"
                    }
                }
                "truststore" -> {
                    val tr = termux.repairTrustStore(config.selectedJavaVersion, config.selectedJavaVendor)
                    "repairTrustStore(${config.selectedJavaVendor.name}.${config.selectedJavaVersion.name}) ok=${tr.ok} (${tr.summary})"
                }
                "fonts" -> "repairFontRuntime -> ${termux.repairFontRuntime()}"
                else -> {
                    val activeCore = config.activeCoresOrNull()
                    val needed = activeCore?.let { termux.needsFontRuntime(it) } ?: false
                    val fixes = termux.autoRepairRuntime(
                        config.selectedJavaVersion,
                        needed,
                        config.selectedJavaVendor
                    )
                    "autoRepairRuntime applied $fixes fix(es)"
                }
            }
        }
    }

    private suspend fun checkCommand(args: JsonObject?): McpToolResult {
        val command = McpArgs.string(args, "command")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: command")
        // diagnoseCommand 会真的去跑一遍探测命令，只在「没装上」时才调用，避免无谓开销
        val installed = termux.isCommandInstalled(command)
        val detail = if (installed) "(present in the native PATH)" else termux.diagnoseCommand(command)
        return McpToolResult("$command installed=$installed\n$detail")
    }

    private suspend fun setDownloadMirror(args: JsonObject?): McpToolResult {
        val raw = McpArgs.string(args, "mirror")?.trim()
        val mirror = DownloadMirror.entries.firstOrNull {
            !it.retired && (it.name.equals(raw, true) || it.displayName == raw)
        } ?: return bad(
            "Unknown or retired mirror '$raw'. Use one of: " +
                DownloadMirror.entries.filter { !it.retired }.joinToString(", ") { it.name }
        )
        repo.updateAndSaveConfig { it.copy(downloadMirror = mirror) }
        com.mineserve.mobile.data.DownloadPrefs.setDownloadMirror(mirror)
        termux.setDownloadMirror(mirror)
        return McpToolResult("downloadMirror = ${mirror.name} (${mirror.displayName}). Takes effect on the next download.")
    }

    private suspend fun setAptMirror(args: JsonObject?): McpToolResult {
        val raw = McpArgs.string(args, "mirror")?.trim()
        val picked = AptMirror.entries.firstOrNull {
            !it.retired && (it.name.equals(raw, true) || it.displayName == raw)
        } ?: return bad(
            "Unknown or retired mirror '$raw'. Use one of: " +
                AptMirror.entries.filter { !it.retired }.joinToString(", ") { it.name }
        )
        repo.updateAndSaveConfig { it.copy(aptMirror = picked) }
        withContext(Dispatchers.IO) { termux.setAptMirror(picked) }
        return McpToolResult("aptMirror = ${picked.name} (${picked.displayName}). APT mirror updated.")
    }

    // ══════════════════════════════════════════════════════════
    // 核心与实例
    // ══════════════════════════════════════════════════════════

    private suspend fun listCoreVersions(args: JsonObject?): McpToolResult {
        val core = parseCore(McpArgs.string(args, "core"))
            ?: return bad("Missing/invalid argument: core. Use one of: " + coreNames())
        val limit = (McpArgs.int(args, "limit") ?: 60).coerceIn(1, 400)
        val versions = controller.fetchVersions(core).take(limit)
        if (versions.isEmpty()) {
            return McpToolResult(
                "No versions returned for ${core.displayName}. The upstream API may be unreachable from this device; " +
                    "check the network or retry.",
                isError = true
            )
        }
        return McpToolResult(
            "${core.displayName} (${versions.size} versions shown):\n" + versions.joinToString(", ") +
                "\nCreate with create_server {\"core\":\"${core.name}\",\"version\":\"${versions.first()}\",\"name\":\"...\"}."
        )
    }

    private suspend fun createServer(args: JsonObject?): McpToolResult {
        if (!termux.isReady()) return notReady()
        val core = parseCore(McpArgs.string(args, "core"))
            ?: return bad("Missing/invalid argument: core. Use one of: " + coreNames())
        val version = McpArgs.string(args, "version")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: version (see list_core_versions)")
        runCatching { ServerStorage.requireInternalWritable(app) }.onFailure {
            return bad(it.message ?: "Servers directory is not writable.")
        }
        val config = repo.currentConfig()
        val name = McpArgs.string(args, "name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: "${core.displayName} $version"
        controller.duplicateNameOf(name, config)?.let {
            return bad("A server named '$it' already exists; pass a different name.")
        }
        if (core.needsInstaller && !termux.isJavaInstalled(config.selectedJavaVersion, config.selectedJavaVendor)) {
            return bad(
                "${core.displayName} runs an installer that needs " +
                    "${config.selectedJavaVendor.logName} ${config.selectedJavaVersion.displayName}. " +
                    "Install it first (install_java) and then retry."
            )
        }
        if (core == ServerCore.PocketMine && !termux.isPhpInstalled()) {
            return bad(
                "PocketMine-MP runs on PHP. Install the PHP runtime first (install_php) and then retry create_server."
            )
        }
        val launchKind = if (core == ServerCore.PocketMine) RuntimeKind.Php else RuntimeKind.Java
        val launch = config.copy(selectedCore = core, mcVersion = version, runtimeKind = launchKind)
        if (config.runtimeKind != launchKind) {
            repo.updateAndSaveConfig { it.copy(runtimeKind = launchKind) }
        }
        return runJob(args, "create_server:$name") { job ->
            job.log("Downloading ${core.displayName} $version as '$name'...")
            if (core == ServerCore.Bds && !app.bdsEnvironment.status.value.installed) {
                job.log("note: BDS glibc/box64 environment is not initialized yet; call init_bds_environment before starting.")
            }
            val lastPct = AtomicInteger(-1)
            val dirName = controller.downloadCore(launch, name) { done, total, speed ->
                val pct = if (total > 0) ((done * 100) / total).toInt() else -1
                if (pct >= 0 && pct / 5 != lastPct.get() / 5) {
                    lastPct.set(pct)
                    job.log("  $pct% ($done/$total bytes, ${speed / 1024} KB/s)")
                }
            }
            val serverDir = termux.serverDirFor(dirName)
            if (!core.isBedrock && !File(serverDir, "eula.txt").exists()) {
                job.log("warning: eula.txt was not created; the server may refuse to start")
            }
            "created '$name' at ${serverDir.absolutePath} (dirName=$dirName, active). " +
                "You can call set_server_properties directly before first boot (no need to call get_server_properties or start/stop first), " +
                "then start with start_server(wait=true)."
        }
    }

    private suspend fun deleteServer(args: JsonObject?): McpToolResult {
        val (config, core) = McpServers.resolve(repo, args)
        val dir = termux.serverDirFor(core.dirName)
        if (McpArgs.bool(args, "confirm") != true) {
            return bad(
                "Refusing to delete '${core.name}': this permanently removes ${dir.absolutePath} " +
                    "including its world, configs and plugins. Re-issue with \"confirm\": true to proceed."
            )
        }
        if (termux.isMcRunning() && config.activeCoreName == core.name) {
            return bad("'${core.name}' is the running server; stop it first (stop_server).")
        }
        if (dir.exists() && !FileOps.deleteRecursively(dir)) {
            return bad("Failed to delete ${dir.absolutePath}; some files may be in use.")
        }
        repo.updateAndSaveConfig { current ->
            val remaining = current.installedCores.filter { it.name != core.name }
            current.copy(
                installedCores = remaining,
                activeCoreName = if (current.activeCoreName == core.name) remaining.firstOrNull()?.name else current.activeCoreName
            )
        }
        return McpToolResult("Deleted '${core.name}' (directory ${core.dirName}). Remaining: " + McpServers.nameList(repo.currentConfig()))
    }

    // ══════════════════════════════════════════════════════════
    // 应用配置
    // ══════════════════════════════════════════════════════════

    private fun getConfig(): McpToolResult = McpToolResult(configJson(repo.currentConfig()).toString())

    private fun configJson(c: McConfig): JsonObject = buildJsonObject {
        val webDavStatus = WebDavBackupSyncer.readStatus(app)
        put("activeCoreName", c.activeCoreName ?: "")
        put("localPort", c.localPort)
        put("maxHeapMb", c.maxHeapMb)
        put("autoRestartOnCrash", c.autoRestartOnCrash)
        put("selectedJavaVendor", c.selectedJavaVendor.name)
        put("selectedJavaVersion", c.selectedJavaVersion.name)
        put("prootDistro", c.prootDistro.name)
        put("selectedPhpVersion", c.selectedPhpVersion.name)
        put("runtimeKind", c.runtimeKind.name)
        put("javaIpv6ListenAvailable", c.ipv6ListenAvailable)
        put("jvmFlavor", c.jvmFlavor.name)
        put("autoBackupIntervalMin", c.autoBackupIntervalMin)
        put("autoBackupType", c.autoBackupType.name)
        put("backupScopeItems", BackupScopeItem.entries.filter { it in c.backupScopeItems }.joinToString(",") { it.name })
        put("maxSnapshots", c.maxSnapshots)
        put("stopAutoBackup", c.stopAutoBackup)
        put("webDavEnabled", c.webDavEnabled)
        put("webDavConfigured", c.webDavUrl.isNotBlank())
        put("webDavScheduleMode", c.webDavScheduleMode.name)
        put("webDavSyncIntervalMinutes", c.effectiveWebDavIntervalMinutes)
        put("webDavDailyHour", c.webDavDailyHour)
        put("webDavDailyMinute", c.webDavDailyMinute)
        put("webDavScheduleSummary", WebDavBackupSyncer.formatScheduleSummary(c))
        put("webDavKeepCount", c.webDavKeepCount)
        put("webDavWifiOnly", c.webDavWifiOnly)
        val webDavLastSummary = when {
            webDavStatus.lastSyncTimeMs <= 0L -> "尚未同步"
            webDavStatus.lastSuccess -> "成功: ${webDavStatus.lastFileName}"
            else -> "失败: ${webDavStatus.lastError.ifBlank { "未知错误" }}"
        }
        put("webDavLastSyncStatus", webDavLastSummary)
        put("webAdminEnabled", c.webAdminEnabled)
        put("webAdminPort", c.webAdminPort)
        put("webAdminAllowLan", c.webAdminAllowLan)
        put("webAdminGuestStatusEnabled", c.webAdminGuestStatusEnabled)
        put("standbyAutoWakeEnabled", c.standbyAutoWakeEnabled)
        put("downloadMirror", c.downloadMirror.name)
        put("aptMirror", c.aptMirror.name)
        put("keepWifiLock", c.keepWifiLock)
        put("keepCpuWakelock", c.keepCpuWakelock)
        put("keepScreenOnWhileRunning", c.keepScreenOnWhileRunning)
        put("keepStatusOverlay", c.keepStatusOverlay)
        put("skipStartupProgress", c.skipStartupProgress)
        put("mobileJvmOptimizationsEnabled", c.mobileJvmOptimizationsEnabled)
        put("advancedCustomCommandEnabled", c.advancedCustomCommandEnabled)
        put("advancedCustomCommand", c.advancedCustomCommand)
        put("installedCores", buildJsonArray { c.installedCores.forEach { add(JsonPrimitive(it.name)) } })
    }

    private suspend fun setConfig(args: JsonObject?): McpToolResult {
        val key = McpArgs.string(args, "key")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: key")
        val raw = McpArgs.string(args, "value") ?: return bad("Missing required argument: value")
        val text = raw.trim()

        var transform: ((McConfig) -> McConfig)? = null
        var syncAptMirror: AptMirror? = null
        var syncWebDavSchedule = false
        var invalid: String? = null
        val intVal = text.toIntOrNull()
        val boolVal = McpArgs.bool(args, "value")

        fun intField(range: IntRange, apply: (McConfig, Int) -> McConfig) {
            val v = intVal
            if (v == null) {
                invalid = "'$key' requires an integer, got '$raw'"
            } else if (v !in range) {
                invalid = "'$key' must be in ${range.first}..${range.last}, got $v"
            } else {
                transform = { c -> apply(c, v) }
            }
        }

        fun boolField(apply: (McConfig, Boolean) -> McConfig) {
            val v = boolVal
            if (v == null) invalid = "'$key' requires a boolean (true/false), got '$raw'"
            else transform = { c -> apply(c, v) }
        }

        when (key) {
            "localPort" -> intField(1..65535) { c, v -> c.copy(localPort = v) }
            "maxHeapMb" -> intField(128..65536) { c, v -> c.copy(maxHeapMb = v) }
            "mobileJvmOptimizationsEnabled" -> boolField { c, v -> c.copy(mobileJvmOptimizationsEnabled = v) }
            "autoBackupIntervalMin" -> intField(0..10080) { c, v -> c.copy(autoBackupIntervalMin = v) }
            "maxSnapshots" -> intField(1..100) { c, v -> c.copy(maxSnapshots = v) }
            "autoRestartOnCrash" -> boolField { c, v -> c.copy(autoRestartOnCrash = v) }
            "keepWifiLock" -> boolField { c, v -> c.copy(keepWifiLock = v) }
            "keepCpuWakelock" -> boolField { c, v -> c.copy(keepCpuWakelock = v) }
            "keepScreenOnWhileRunning" -> boolField { c, v -> c.copy(keepScreenOnWhileRunning = v) }
            "keepStatusOverlay" -> boolField { c, v -> c.copy(keepStatusOverlay = v) }
            "skipStartupProgress" -> boolField { c, v -> c.copy(skipStartupProgress = v) }
            "stopAutoBackup" -> boolField { c, v -> c.copy(stopAutoBackup = v) }
            "standbyAutoWakeEnabled" -> boolField { c, v -> c.copy(standbyAutoWakeEnabled = v) }
            "advancedCustomCommandEnabled" -> boolField { c, v -> c.copy(advancedCustomCommandEnabled = v) }
            "advancedCustomCommand" -> transform = { c -> c.copy(advancedCustomCommand = raw) }
            "prootDistro" -> {
                val d = parseProotDistro(text)
                if (d == null) {
                    invalid = "Unknown prootDistro '$text'. Use one of: " + ProotDistro.entries.joinToString(", ") { it.name }
                } else transform = { c ->
                    val nextVer = if (c.selectedJavaVendor == JavaVendor.Proot) {
                        c.selectedJavaVersion.takeIf { it in d.availableJavaVersions } ?: d.availableJavaVersions.first()
                    } else c.selectedJavaVersion
                    c.copy(prootDistro = d, selectedJavaVersion = nextVer)
                }
            }
            "selectedJavaVersion" -> {
                val v = parseJavaVersion(text, null)
                if (v == null) {
                    invalid = "Unknown Java version '$text'. Valid versions: " + JavaVersion.entries.joinToString(", ") { it.name }
                } else transform = { c ->
                    when {
                        v in c.selectedJavaVendor.availableVersions(c.prootDistro) -> c.copy(selectedJavaVersion = v)
                        v == JavaVersion.Java8 -> c.copy(
                            selectedJavaVendor = JavaVendor.Proot,
                            prootDistro = ProotDistro.Focal,
                            selectedJavaVersion = v
                        )
                        v in JavaVendor.Termux.versions -> c.copy(
                            selectedJavaVendor = JavaVendor.Termux,
                            selectedJavaVersion = v
                        )
                        else -> {
                            val matchingDistro = ProotDistro.entries.firstOrNull { v in it.availableJavaVersions }
                            if (matchingDistro != null) {
                                c.copy(selectedJavaVendor = JavaVendor.Proot, prootDistro = matchingDistro, selectedJavaVersion = v)
                            } else c.copy(selectedJavaVersion = v)
                        }
                    }
                }
            }
            "selectedJavaVendor" -> {
                val v = JavaVendor.entries.firstOrNull {
                    it.name.equals(text, true) || it.logName.equals(text, true)
                }
                if (v == null) {
                    invalid = "Unknown selectedJavaVendor '$text'. Use one of: " +
                        JavaVendor.entries.joinToString(", ") { it.name }
                } else transform = { c ->
                    val pool = v.availableVersions(c.prootDistro)
                    c.copy(
                        selectedJavaVendor = v,
                        selectedJavaVersion = c.selectedJavaVersion.takeIf { it in pool } ?: pool.first()
                    )
                }
            }
            "selectedPhpVersion" -> {
                val v = parsePhpVersion(text)
                if (v == null) invalid = "Unknown PHP version '$text'. Use: " + PhpVersion.entries.joinToString(", ") { it.name }
                else transform = { c -> c.copy(selectedPhpVersion = v) }
            }
            "runtimeKind" -> {
                val v = RuntimeKind.entries.firstOrNull { it.name.equals(text, true) }
                if (v == null) invalid = "Unknown runtimeKind '$text'. Use: Java, Php"
                else transform = { c -> c.copy(runtimeKind = v) }
            }
            "jvmFlavor" -> {
                val v = JvmFlavor.entries.firstOrNull { it.name.equals(text, true) }
                if (v == null) invalid = "Unknown jvmFlavor '$text'. Use one of: " + JvmFlavor.entries.joinToString(", ") { it.name }
                else transform = { c -> c.copy(jvmFlavor = v) }
            }
            "autoBackupType" -> {
                val v = AutoBackupType.entries.firstOrNull { it.name.equals(text, true) }
                if (v == null) invalid = "Unknown autoBackupType '$text'. Use one of: " + AutoBackupType.entries.joinToString(", ") { it.name }
                else transform = { c -> c.copy(autoBackupType = v) }
            }
            "backupScopeItems" -> {
                val parsed = parseBackupScopes(text)
                if (parsed == null) {
                    invalid = "Invalid backupScopeItems '$text'. Use comma-separated values from: " +
                        BackupScopeItem.entries.joinToString(", ") { it.name }
                } else {
                    transform = { c -> c.copy(backupScopeItems = parsed) }
                }
            }
            "webDavScheduleMode" -> {
                val v = WebDavSyncScheduleMode.entries.firstOrNull { it.name.equals(text, true) }
                if (v == null) {
                    invalid = "Unknown webDavScheduleMode '$text'. Use: Interval, Daily"
                } else {
                    syncWebDavSchedule = true
                    transform = { c -> c.copy(webDavScheduleMode = v) }
                }
            }
            "webDavSyncIntervalMinutes" -> {
                syncWebDavSchedule = true
                intField(5..10080) { c, v ->
                    c.copy(
                        webDavSyncIntervalMinutes = v,
                        webDavSyncIntervalHours = ((v + 59) / 60).coerceIn(1, 168)
                    )
                }
            }
            "webDavDailyHour" -> {
                syncWebDavSchedule = true
                intField(0..23) { c, v -> c.copy(webDavDailyHour = v) }
            }
            "webDavDailyMinute" -> {
                syncWebDavSchedule = true
                intField(0..59) { c, v -> c.copy(webDavDailyMinute = v) }
            }
            "webDavKeepCount" -> intField(1..50) { c, v -> c.copy(webDavKeepCount = v) }
            "webDavWifiOnly" -> {
                syncWebDavSchedule = true
                boolField { c, v -> c.copy(webDavWifiOnly = v) }
            }
            "webAdminGuestStatusEnabled" -> boolField { c, v -> c.copy(webAdminGuestStatusEnabled = v) }
            "downloadMirror" -> {
                val v = DownloadMirror.entries.firstOrNull { !it.retired && it.name.equals(text, true) }
                if (v == null) {
                    invalid = "Unknown or retired downloadMirror '$text'. Use one of: " +
                        DownloadMirror.entries.filter { !it.retired }.joinToString(", ") { it.name }
                } else transform = { c ->
                    com.mineserve.mobile.data.DownloadPrefs.setDownloadMirror(v)
                    c.copy(downloadMirror = v)
                }
            }
            "aptMirror" -> {
                val picked = AptMirror.entries.firstOrNull { !it.retired && it.name.equals(text, true) }
                if (picked == null) {
                    invalid = "Unknown or retired aptMirror '$text'. Use one of: " +
                        AptMirror.entries.filter { !it.retired }.joinToString(", ") { it.name }
                } else {
                    syncAptMirror = picked
                    transform = { c -> c.copy(aptMirror = picked) }
                }
            }
            in SELF_LOCKOUT_KEYS -> return bad(
                "'$key' is intentionally not writable over MCP: changing it restarts or disables the very HTTP channel " +
                    "this call arrived on, so the client would lose the connection with no way back. Change it in the app UI."
            )
            in SENSITIVE_CREDENTIAL_KEYS -> return bad(
                "'$key' is a security-sensitive credential/endpoint and cannot be read or modified over MCP. Configure it directly in the app UI."
            )
            else -> return bad("Unknown or read-only config key '$key'. Writable keys: " + WRITABLE_CONFIG_KEYS.joinToString(", "))
        }

        invalid?.let { return bad(it) }
        val apply = transform ?: return bad("Invalid value '$raw' for '$key'.")
        repo.updateAndSaveConfig(apply)
        val after = repo.currentConfig()
        termux.selectedProotDistro = after.prootDistro
        termux.selectedProotVendor = after.selectedJavaVendor
        syncAptMirror?.let { mirror -> withContext(Dispatchers.IO) { termux.setAptMirror(mirror) } }
        if (syncWebDavSchedule) {
            WebDavBackupWorker.syncSchedule(app, after)
        }
        val applied = (configJson(after)[key] as? JsonPrimitive)?.content ?: ""
        return McpToolResult("config.$key = $applied")
    }

    // ══════════════════════════════════════════════════════════
    // 快照
    // ══════════════════════════════════════════════════════════

    private fun listSnapshots(): McpToolResult {
        val snapshots = backups.listSnapshots()
        if (snapshots.isEmpty()) return McpToolResult("(no snapshots)")
        val json = buildJsonArray {
            snapshots.forEach { s ->
                add(buildJsonObject {
                    put("name", s.name)
                    put("size", s.sizeText)
                    put("created", s.createdText)
                })
            }
        }
        return McpToolResult(json.toString())
    }

    private suspend fun createSnapshot(args: JsonObject?): McpToolResult {
        val (config, core) = McpServers.resolve(repo, args)
        val serverDir = termux.serverDirFor(core.dirName)
        // Java 系的世界直接在服务端目录下（`world/`），基岩系（PowerNukkitX）在 `worlds/<名字>/`。
        // 以前只看 `world/`，于是 PNX 实例的备份链路整条不可用，还给出误导性的归因。
        val worldsRoot = Worlds.worldsRoot(serverDir, core.core.isBedrock)
        val hasWorld = Worlds.WORLD_DIR_NAMES.any { File(serverDir, it).isDirectory } ||
            Worlds.list(worldsRoot, "").isNotEmpty()
        if (!hasWorld) {
            return bad(
                "'${core.name}' has no world directory yet; start the server once before snapshotting " +
                    "(looked for ${Worlds.WORLD_DIR_NAMES.joinToString(" / ")})."
            )
        }
        return runJob(args, "create_snapshot:${core.name}") { job ->
            // 必须走 TermuxRuntime.createSnapshot：它落盘的是 home/snapshots/world_<ts>.zip，
            // 也就是 listSnapshots / restoreSnapshot / deleteSnapshot 认的那一份。
            //
            // 不要用 BackupManager.createSnapshot —— 那个名字实际是
            // `backupWorldToExternal(dirName, BackupOrigin.Manual)`，产物只写到公共存储
            // /storage/emulated/0/世界与服务器的备份/，home/snapshots 始终为空。
            // 用它会出现「create_snapshot 报成功、list_snapshots 却查不到、restore_snapshot
            // 永远说找不到」的自相矛盾，AI 的备份-还原链路直接断掉（实测踩过）。
            job.log("Zipping $worldsRoot into home/snapshots ...")
            val path = termux.createSnapshot(config.maxSnapshots, core.dirName)
                ?: throw IllegalStateException("snapshot creation failed (check free space and the app log)")
            // 回文件名而不是绝对路径：restore_snapshot / delete_snapshot 的 `snapshot` 参数收的就是它
            "snapshot created: ${File(path).name}"
        }
    }

    private suspend fun restoreSnapshot(args: JsonObject?): McpToolResult {
        val snapshot = McpArgs.string(args, "snapshot")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: snapshot (see list_snapshots)")
        val (_, core) = McpServers.resolve(repo, args)
        requireConfirm(args, "restore '$snapshot' over the world of '${core.name}' (current progress is lost)")?.let { return it }
        if (!backups.listSnapshots().any { it.name == snapshot }) {
            return bad("Snapshot '$snapshot' not found. See list_snapshots.")
        }
        return runJob(args, "restore_snapshot:$snapshot") { job ->
            job.log("Restoring $snapshot into ${core.name} (the running server, if any, is stopped first)...")
            val ok = backups.restoreSnapshot(snapshot, core.dirName)
            if (!ok) {
                dumpAppLog(job)
                throw IllegalStateException("restoreSnapshot returned false")
            }
            "restored $snapshot into '${core.name}'"
        }
    }

    private fun deleteSnapshot(args: JsonObject?): McpToolResult {
        val snapshot = McpArgs.string(args, "snapshot")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: snapshot (see list_snapshots)")
        requireConfirm(args, "delete snapshot '$snapshot'")?.let { return it }
        val file = resolveSnapshotFile(snapshot)
            ?: return bad("Snapshot '$snapshot' not found or outside home/snapshots (see list_snapshots).")
        if (!file.isFile) return bad("'$snapshot' is not a snapshot file.")
        val ok = file.delete()
        return McpToolResult(
            if (ok) "Deleted snapshot $snapshot." else "Failed to delete $snapshot (${file.absolutePath}).",
            isError = !ok
        )
    }

    /**
     * 把快照名收敛到 `home/snapshots/` 内的一个真实文件。
     *
     * 参数直接进 `File(dir, name)` 时 `../servers/<dir>/server.jar` 能删掉任意服务端文件，
     * 所以这里走 [McpFileUtils.sandboxedFile] 做 canonical 校验，并要求结果确实是文件。
     */
    private fun resolveSnapshotFile(snapshot: String): File? {
        val dir = File(termux.installer.rootDir, "home/snapshots")
        val file = try {
            McpFileUtils.sandboxedFile(dir, snapshot)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return file.takeIf { it.isFile }
    }

    // ══════════════════════════════════════════════════════════
    // 插件
    // ══════════════════════════════════════════════════════════

    private suspend fun listPlugins(args: JsonObject?): McpToolResult {
        val (_, core) = McpServers.resolve(repo, args)
        val plugins = pluginManager.scan(core.dirName)
        if (plugins.isEmpty()) return McpToolResult("(no plugins installed in ${core.name}/plugins)")
        val json = buildJsonArray {
            plugins.forEach { p ->
                add(buildJsonObject {
                    put("fileName", p.fileName)
                    put("name", p.meta?.name ?: p.baseName)
                    put("version", p.meta?.version ?: "")
                    put("size", p.sizeText)
                    put("enabled", p.isEnabled)
                    put("source", p.sourceTag)
                })
            }
        }
        val conflicts = pluginManager.detectPluginConflicts(plugins)
        val note = if (conflicts.isEmpty()) "" else "\nconflicts: " + conflicts.joinToString(" | ")
        return McpToolResult(json.toString() + note)
    }

    private suspend fun installPlugin(args: JsonObject?): McpToolResult {
        val slug = McpArgs.string(args, "slug")?.trim()?.takeIf { it.isNotEmpty() }
        val hangar = McpArgs.string(args, "hangar")?.trim()?.takeIf { it.isNotEmpty() }
        val githubRepo = McpArgs.string(args, "github_repo")?.trim()?.takeIf { it.isNotEmpty() }
        val assetPattern = McpArgs.string(args, "asset_pattern")?.trim().orEmpty()
        val rawUrl = McpArgs.string(args, "url")?.trim()?.takeIf { it.isNotEmpty() }

        if (slug == null && hangar == null && githubRepo == null && rawUrl == null) {
            return bad(
                "Missing plugin source: provide one of 'slug' (Modrinth), 'hangar' (owner/slug), " +
                    "'github_repo' (owner/repo), or 'url' (direct .jar link). Use search_plugins to discover slugs."
            )
        }
        if (rawUrl != null) {
            val urlCheck = withContext(Dispatchers.IO) {
                McpFileUtils.validatePublicHttpsDownloadUrl(rawUrl)
            }
            urlCheck.exceptionOrNull()?.let { return bad(it.message ?: "Invalid plugin download URL.") }
        }
        val (config, core) = McpServers.resolve(repo, args)
        if (!core.core.supportsPlugins) {
            return bad("${core.core.displayName} has no plugin system.")
        }
        if (termux.isMcRunning() && config.activeCoreName == core.name) {
            return bad("'${core.name}' is running; stop it before changing plugins (stop_server).")
        }

        if (core.core == ServerCore.PowerNukkitX && (slug != null || hangar != null)) {
            return bad(
                "PowerNukkitX is a Bedrock server and cannot run Java Paper/Spigot plugins from Modrinth or Hangar. " +
                    "Use 'github_repo' or 'url' with a PowerNukkitX plugin .jar instead."
            )
        }

        val mcVersion = McpArgs.string(args, "mc_version")?.trim()?.takeIf { it.isNotEmpty() } ?: core.version
        val inferredLoader = when (core.core) {
            ServerCore.Paper, ServerCore.Leaves, ServerCore.Leaf -> "paper"
            ServerCore.Purpur -> "purpur"
            ServerCore.Spigot -> "spigot"
            ServerCore.CraftBukkit -> "bukkit"
            ServerCore.Velocity -> "velocity"
            ServerCore.BungeeCord -> "bungeecord"
            else -> "paper"
        }
        val loader = McpArgs.string(args, "loader")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: inferredLoader
        val hangarPlatform = when (loader) {
            "velocity" -> "VELOCITY"
            "bungeecord", "waterfall" -> "WATERFALL"
            else -> "PAPER"
        }
        val customName = McpArgs.string(args, "name")?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { if (it.endsWith(".jar", true)) it else "$it.jar" }
        val jobLabel = slug ?: hangar ?: githubRepo ?: core.name

        return runJob(args, "install_plugin:$jobLabel") { job ->
            val (resolvedUrl, resolvedFileName, sourceNote, expectedSha1) = when {
                slug != null -> {
                    job.log("Resolving Modrinth plugin '$slug' (mc=$mcVersion, loader=$loader)...")
                    val resolved = withContext(Dispatchers.IO) {
                        pluginManager.resolveModrinthVersion(slug, mcVersion, loader, strictMcVersion = false)
                    } ?: throw IllegalStateException(
                        "No compatible $loader plugin release found on Modrinth for '$slug' (mc=$mcVersion). " +
                            "Use search_plugins to verify the slug or try Hangar/GitHub."
                    )
                    val derived = customName ?: McpFileUtils.safeRemoteFileName(resolved.fileName.ifBlank { resolved.downloadUrl }, "$slug.jar")
                    Quad(resolved.downloadUrl, derived, "modrinth:$slug", resolved.sha1)
                }
                hangar != null -> {
                    job.log("Resolving Hangar plugin '$hangar' (platform=$hangarPlatform, mc=$mcVersion)...")
                    val dl = withContext(Dispatchers.IO) {
                        pluginManager.resolveHangarDownload(hangar, mcVersion = mcVersion, platform = hangarPlatform)
                    } ?: throw IllegalStateException(
                        "No direct .jar download found on Hangar for '$hangar' (platform=$hangarPlatform, mc=$mcVersion). " +
                            "Check owner/slug via search_plugins(source='hangar') or try Modrinth/GitHub."
                    )
                    val derived = customName ?: McpFileUtils.safeRemoteFileName(dl.fileName, "${hangar.substringAfter('/')}.jar")
                    Quad(dl.downloadUrl, derived, "hangar:$hangar@${dl.version}", null)
                }
                githubRepo != null -> {
                    job.log("Resolving latest GitHub release for '$githubRepo'${if (assetPattern.isNotEmpty()) " (pattern=$assetPattern)" else ""}...")
                    val res = withContext(Dispatchers.IO) {
                        pluginManager.resolveLatestGithubReleaseJar(githubRepo, assetPattern)
                    }
                    val dlUrl = res.downloadUrl ?: run {
                        val assetsHint = if (res.availableAssets.isEmpty()) {
                            "no release assets found"
                        } else {
                            "available assets in ${res.tagName.ifBlank { "latest" }}: ${res.availableAssets.joinToString(", ")}"
                        }
                        throw IllegalStateException(
                            "No direct .jar asset matched in GitHub repo '$githubRepo' ($assetsHint). " +
                                "Do NOT loop web_fetch on GitHub API; switch to search_plugins (Modrinth/Hangar) or pick an alternative plugin."
                        )
                    }
                    val derived = customName ?: McpFileUtils.safeRemoteFileName(res.fileName ?: dlUrl, "${githubRepo.substringAfter('/')}.jar")
                    Quad(dlUrl, derived, "github:$githubRepo@${res.tagName}", null)
                }
                else -> {
                    val directUrl = rawUrl!!
                    val derived = customName ?: McpFileUtils.safeRemoteFileName(directUrl, "plugin.jar")
                    Quad(directUrl, derived, "url", null)
                }
            }

            job.log("Downloading $resolvedUrl -> plugins/$resolvedFileName")
            val lastPct = AtomicInteger(-10)
            val installed = pluginManager.installFromUrl(
                url = resolvedUrl,
                targetFileName = resolvedFileName,
                dirName = core.dirName,
                expectedSha1 = expectedSha1
            ) { done, total, _ ->
                val pct = if (total > 0) ((done * 100) / total).toInt() else -1
                if (pct >= 0 && pct / 10 != lastPct.get() / 10) {
                    lastPct.set(pct)
                    job.log("  $pct%")
                }
            }
            "installed ${installed.name} (${installed.length() / 1024} KB, source=$sourceNote) into ${core.name}/plugins"
        }
    }

    private suspend fun togglePlugin(args: JsonObject?): McpToolResult {
        val fileName = McpArgs.string(args, "file_name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: file_name (see list_plugins)")
        val (config, core) = McpServers.resolve(repo, args)
        if (termux.isMcRunning() && config.activeCoreName == core.name) {
            return bad("'${core.name}' is running; stop it before enabling/disabling plugins.")
        }
        val newName = pluginManager.toggleEnabled(fileName, core.dirName)
            ?: return bad("Plugin '$fileName' not found in ${core.name}/plugins.")
        return McpToolResult("Renamed to '$newName' (leading '-' means disabled).")
    }

    private suspend fun deletePlugin(args: JsonObject?): McpToolResult {
        val fileName = McpArgs.string(args, "file_name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: file_name (see list_plugins)")
        val (config, core) = McpServers.resolve(repo, args)
        requireConfirm(args, "delete plugin '$fileName' from '${core.name}'")?.let { return it }
        if (termux.isMcRunning() && config.activeCoreName == core.name) {
            return bad("'${core.name}' is running; stop it before deleting plugins.")
        }
        // 文件名是外部输入：直接交给下层 `File(pluginsDir, name)` 时 `../server.properties`
        // 会删掉服务端配置，而失败路径还会把它拼进 `rm -f` 命令行。这里要求它是不含
        // 目录成分的纯文件名，越界直接拒绝（不静默剥成另一个文件）。
        val safeName = McpFileUtils.safeRemoteFileName(fileName, "plugin")
        if (safeName != fileName) {
            return bad("Invalid file_name '$fileName': must be a plain file name inside plugins/ (see list_plugins).")
        }
        val alsoRemoveData = McpArgs.bool(args, "also_remove_data") == true
        val ok = pluginManager.delete(safeName, core.dirName, alsoRemoveData)
        return McpToolResult(
            if (ok) "Deleted $fileName" + if (alsoRemoveData) " and its data directory." else "."
            else "Plugin '$fileName' not found.",
            isError = !ok
        )
    }

    // ══════════════════════════════════════════════════════════
    // 日志与诊断
    // ══════════════════════════════════════════════════════════

    private fun appLog(args: JsonObject?): McpToolResult {
        val lines = (McpArgs.int(args, "lines") ?: 200).coerceIn(1, 2000)
        val tail = termux.readAppLogTail(lines)
        if (tail.isEmpty()) return McpToolResult("(app log is empty)")
        return McpToolResult(tail.joinToString("\n"))
    }

    private fun clearAppLog(): McpToolResult {
        termux.clearAppLog()
        return McpToolResult("App log cleared. Useful right before a test run to keep the output readable.")
    }

    private suspend fun lastRunLog(args: JsonObject?): McpToolResult {
        val maxBytes = (McpArgs.int(args, "max_bytes") ?: 262_144).coerceIn(1024, 4 * 1024 * 1024).toLong()
        val text = termux.readLastMcRunLog(maxBytes)
        if (text.isBlank()) return McpToolResult("(no previous server run log found)")
        return McpToolResult(text)
    }

    /**
     * 结构化崩溃分析（与 App 内「分析」页同源）。
     *
     * 入参：`crash_id` 可选（`crash_20260101_101500` 或文件名），缺省取最新一份报告。
     * 输出：`CrashInsight` JSON（根因/置信度/证据行号/修复步骤/知识来源/相似案例）。
     * 已有 sidecar 直接读；没有则现场生成并落盘，保证 MCP 与 UI 结论一致。
     */
    private suspend fun crashInsight(args: JsonObject?): McpToolResult = withContext(Dispatchers.IO) {
        val manager = CrashReportManager(termux)
        val reports = manager.listCrashReports()
        if (reports.isEmpty()) return@withContext McpToolResult("(no crash report found)", isError = true)
        val requested = McpArgs.string(args, "crash_id")
        val target = requested?.let { id ->
            val normalized = id.removeSuffix(".txt")
            reports.firstOrNull { it.crashId == normalized || it.fileName == id }
        } ?: reports.first()
            ?: return@withContext McpToolResult("(crash report '$requested' not found)", isError = true)

        val cached = manager.readInsight(target.crashId)
        val insight = cached ?: run {
            val reportText = runCatching { File(target.path).readText() }.getOrDefault("")
            val sessionLog = manager.readSessionLogSidecar(target.crashId)
            val config = repo.currentConfig()
            val generated = CrashInsightEngine(CrashCaseStore(File(app.filesDir, "crash-cases")))
                .analyze(
                    CrashInsightEngine.Input(
                        crashId = target.crashId,
                        env = EnvInfo(
                            core = config.activeCoreName ?: "unknown",
                            coreVersion = config.mcVersion,
                            mcVersion = config.mcVersion,
                            javaVersion = config.selectedJavaVersion.displayName.removePrefix("Java "),
                            javaVendor = config.selectedJavaVendor.logName,
                            heapMb = config.maxHeapMb,
                            android = Build.VERSION.RELEASE.orEmpty(),
                            abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
                            device = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
                        ),
                        trigger = TriggerInfo(exitCode = CrashReportAnalyzer.analyze(reportText).exitCode ?: -1),
                        logText = sessionLog.ifBlank { reportText },
                        sessionId = "",
                        startedAt = 0L,
                        endedAt = target.createdTime
                    )
                )
            manager.writeInsight(target.crashId, CrashInsight.encode(generated))
            generated
        }
        McpToolResult(CrashInsight.encode(insight))
    }

    private fun deviceInfo(): McpToolResult {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memory = ActivityManager.MemoryInfo()
        runCatching { am?.getMemoryInfo(memory) }
        val dataStat = runCatching { StatFs(app.filesDir.absolutePath) }.getOrNull()
        val json = buildJsonObject {
            put("appVersion", BuildConfig.VERSION_NAME)
            put("packageName", app.packageName)
            put("androidRelease", Build.VERSION.RELEASE)
            put("sdkInt", Build.VERSION.SDK_INT)
            put("manufacturer", Build.MANUFACTURER)
            put("model", Build.MODEL)
            put("abis", buildJsonArray { Build.SUPPORTED_ABIS.forEach { add(JsonPrimitive(it)) } })
            put("cpuCores", Runtime.getRuntime().availableProcessors())
            put("jvmMaxHeapMb", Runtime.getRuntime().maxMemory() / MIB)
            put("deviceTotalMemMb", memory.totalMem / MIB)
            put("deviceAvailMemMb", memory.availMem / MIB)
            put("lowMemory", memory.lowMemory)
            if (dataStat != null) {
                put("dataFreeMb", dataStat.availableBytes / MIB)
                put("dataTotalMb", dataStat.totalBytes / MIB)
            }
        }
        return McpToolResult(json.toString())
    }

    private suspend fun checkPort(args: JsonObject?): McpToolResult {
        val port = McpArgs.int(args, "port")
            ?: return bad("Missing required argument: port")
        if (port !in 1..65535) return bad("port must be 1-65535")
        val host = McpArgs.string(args, "host")?.trim()?.takeIf { it.isNotEmpty() } ?: "127.0.0.1"
        val protocol = McpArgs.string(args, "protocol")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "tcp"
        if (protocol != "tcp" && protocol != "udp") {
            return bad("Invalid protocol '$protocol'. Use: tcp or udp")
        }
        val timeoutMs = (McpArgs.int(args, "timeout_ms") ?: 1500).coerceIn(200, 10_000)
        val reachable = withContext(Dispatchers.IO) {
            if (protocol == "udp") {
                probeBedrockUdp(host, port, timeoutMs)
            } else {
                runCatching {
                    Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
                }.isSuccess
            }
        }
        return McpToolResult("$protocol $host:$port reachable=$reachable (timeout ${timeoutMs}ms)")
    }

    private fun probeBedrockUdp(host: String, port: Int, timeoutMs: Int): Boolean = runCatching {
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMs
            val packet = ByteBuffer.allocate(33).order(ByteOrder.BIG_ENDIAN)
                .put(0x01.toByte())
                .putLong(System.currentTimeMillis())
                .put(
                    byteArrayOf(
                        0x00, 0xff.toByte(), 0xff.toByte(), 0x00,
                        0xfe.toByte(), 0xfe.toByte(), 0xfe.toByte(), 0xfe.toByte(),
                        0xfd.toByte(), 0xfd.toByte(), 0xfd.toByte(), 0xfd.toByte(),
                        0x12, 0x34, 0x56, 0x78
                    )
                )
                .putLong(System.nanoTime())
                .array()
            socket.send(DatagramPacket(packet, packet.size, InetAddress.getByName(host), port))
            val response = DatagramPacket(ByteArray(2048), 2048)
            socket.receive(response)
            response.length > 0
        }
    }.getOrDefault(false)

    private suspend fun httpProbe(args: JsonObject?): McpToolResult {
        val raw = McpArgs.string(args, "url")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: url")
        val uri = runCatching { URI(raw) }.getOrNull() ?: return bad("Invalid URL: $raw")
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return bad("Only http/https URLs are supported.")
        val method = McpArgs.string(args, "method")?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "GET"
        if (method !in HTTP_METHODS) return bad("Unsupported method '$method'. Use one of: " + HTTP_METHODS.joinToString(", "))
        val timeoutMs = (McpArgs.int(args, "timeout_ms") ?: 10_000).coerceIn(500, 60_000)
        val body = McpArgs.string(args, "body")
        val maxBody = 4096

        return withContext(Dispatchers.IO) {
            if (scheme == "http") return@withContext rawHttpProbe(uri, method, body, timeoutMs, maxBody)
            var conn: HttpURLConnection? = null
            try {
                conn = uri.toURL().openConnection() as HttpURLConnection
                conn.requestMethod = method
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "Mineoxa-MCP/${BuildConfig.VERSION_NAME}")
                if (body != null && method !in setOf("GET", "HEAD")) {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                val stream: InputStream? = if (code >= 400) conn.errorStream else conn.inputStream
                val text = stream?.let { readAtMostText(it, maxBody) } ?: ""
                val out = StringBuilder()
                out.append("$method ${conn.url} -> HTTP $code ${conn.responseMessage ?: ""}\n")
                conn.headerFields?.forEach { (header, values) ->
                    if (header != null && !values.isNullOrEmpty()) out.append("  $header: ${values.joinToString(", ")}\n")
                }
                if (text.isNotEmpty()) out.append("--- body (first $maxBody bytes) ---\n").append(text)
                McpToolResult(out.toString())
            } catch (e: Exception) {
                McpToolResult("$method $raw failed: ${e.message ?: e.javaClass.simpleName}", isError = true)
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
    }

    /**
     * 明文 http 的探测走裸 socket（见 [McpRawHttp] 的说明）：
     * HttpURLConnection 会被 Android 的明文策略直接拒掉（连 127.0.0.1 都不放过），
     * 而 http_probe 最主要的用途恰恰是探内网/环回的明文端点。
     */
    private fun rawHttpProbe(
        uri: URI,
        method: String,
        body: String?,
        timeoutMs: Int,
        maxBody: Int
    ): McpToolResult {
        val host = runCatching { McpRawHttp.host(uri) }.getOrElse {
            return McpToolResult("$method $uri failed: ${it.message}", isError = true)
        }
        val port = McpRawHttp.port(uri)
        val userAgent = "Mineoxa-MCP/${BuildConfig.VERSION_NAME}"
        var socket: Socket? = null
        return try {
            socket = Socket().apply { connect(InetSocketAddress(host, port), timeoutMs) }
            socket.soTimeout = timeoutMs
            socket.getOutputStream().apply {
                write(McpRawHttp.buildRequest(uri, method, body, userAgent))
                flush()
            }
            // Connection: close ⇒ 读到 EOF 即响应结束；上限 64KB，避免恶意/异常服务把内存拉爆
            val raw = readAtMostText(socket.getInputStream(), 65_536)
            val r = McpRawHttp.parseResponse(raw, maxBody)
            val out = StringBuilder()
            out.append("$method ${uri} -> ${r.statusLine.ifEmpty { "(no status line)" }}\n")
            r.headerLines.forEach { out.append("  ").append(it).append('\n') }
            if (r.body.isNotEmpty()) {
                out.append("--- body (first $maxBody bytes) ---\n").append(r.body)
            } else if (r.code < 0) {
                out.append("(empty response; the port may not speak HTTP)\n")
            }
            McpToolResult(out.toString())
        } catch (e: Exception) {
            McpToolResult(
                "$method ${uri} failed: ${e.message ?: e.javaClass.simpleName}",
                isError = true
            )
        } finally {
            runCatching { socket?.close() }
        }
    }

    // ══════════════════════════════════════════════════════════
    // 自动化测试辅助
    // ══════════════════════════════════════════════════════════

    private suspend fun waitForServer(args: JsonObject?): McpToolResult {
        val condition = McpArgs.string(args, "condition")?.trim()?.takeIf { it.isNotEmpty() } ?: "ready"
        val timeoutSec = (McpArgs.int(args, "timeout_sec") ?: 180).coerceIn(1, 1800)
        val pollMs = (McpArgs.int(args, "poll_ms") ?: 1000).coerceIn(200, 10_000)
        val settleMs = (McpArgs.int(args, "settle_ms") ?: DEFAULT_READY_SETTLE_MS)
            .coerceIn(0, MAX_READY_SETTLE_MS)
        return waitForCondition(
            condition = condition,
            timeoutSec = timeoutSec,
            pollMs = pollMs,
            settleMs = settleMs,
            serverArgs = args,
            includeReadyHighlights = false
        )
    }

    internal suspend fun waitForCondition(
        condition: String,
        timeoutSec: Int = 180,
        pollMs: Int = 1000,
        settleMs: Int = DEFAULT_READY_SETTLE_MS,
        serverArgs: JsonObject? = null,
        includeReadyHighlights: Boolean = true
    ): McpToolResult {
        val normalized = condition.lowercase(Locale.ROOT)
        val phaseWanted = if (normalized.startsWith("phase:")) normalized.removePrefix("phase:").trim() else null
        if (phaseWanted == null && normalized !in SERVER_CONDITIONS) {
            return bad("Unknown condition '$condition'. Use one of: " + SERVER_CONDITIONS.joinToString(", ") + ", phase:<Name>")
        }
        val startedAt = System.currentTimeMillis()
        val deadline = startedAt + timeoutSec * 1000L
        val failFastOnCrash = normalized in setOf("ready", "running") ||
            (phaseWanted != null &&
                !phaseWanted.equals("failed", ignoreCase = true) &&
                !phaseWanted.equals("idle", ignoreCase = true))
        var sawActive = false
        while (true) {
            val state = repo.serverState.value
            if (state.isRunning ||
                (state.startupPhase != StartupPhase.Idle && state.startupPhase != StartupPhase.Failed)
            ) {
                sawActive = true
            }
            val met = when {
                phaseWanted != null -> state.startupPhase.name.equals(phaseWanted, ignoreCase = true)
                normalized == "ready" -> state.isRunning && state.startupPhase == StartupPhase.Ready
                normalized == "running" -> state.isRunning
                normalized == "stopped" -> !state.isRunning
                normalized == "failed" -> state.startupPhase == StartupPhase.Failed
                else -> false
            }
            val elapsedMs = System.currentTimeMillis() - startedAt
            val elapsed = elapsedMs / 1000
            if (met) {
                val effectiveSettle = settleMs.coerceIn(0, MAX_READY_SETTLE_MS)
                if (effectiveSettle > 0 && normalized in SETTLE_CONDITIONS) {
                    delay(effectiveSettle.toLong())
                }
                val settled = repo.serverState.value
                val settleNote = if (effectiveSettle > 0 && normalized in SETTLE_CONDITIONS) {
                    " (+${effectiveSettle}ms settle)"
                } else ""
                val highlights = if (includeReadyHighlights && normalized == "ready") {
                    buildStartupLogHighlights(serverArgs)
                } else ""
                return McpToolResult(
                    "condition '$condition' met after ${elapsed}s$settleNote " + stateLine(settled) + highlights
                )
            }
            if (failFastOnCrash) {
                val failedNow = state.startupPhase == StartupPhase.Failed && (sawActive || elapsedMs >= 3_000L)
                val exitedEarly = sawActive && !state.isRunning
                if (failedNow || exitedEarly) {
                    val tailLines = runCatching {
                        val (_, core) = McpServers.resolve(repo, serverArgs)
                        val logFile = termux.mcLogFileFor(core.dirName)
                        if (logFile != null) withContext(Dispatchers.IO) { McpFileUtils.tailLines(logFile, 25) }
                        else emptyList()
                    }.getOrDefault(emptyList())
                    val tailSection = if (tailLines.isNotEmpty()) {
                        "\n--- last ${tailLines.size} log lines ---\n" + tailLines.joinToString("\n")
                    } else ""
                    return McpToolResult(
                        "Server startup FAILED or exited early while waiting for '$condition' after ${elapsed}s " +
                            stateLine(state) + tailSection,
                        isError = true
                    )
                }
            }
            if (System.currentTimeMillis() >= deadline) {
                return McpToolResult(
                    "condition '$condition' NOT met within ${timeoutSec}s " + stateLine(state), isError = true
                )
            }
            delay(pollMs.toLong())
        }
    }

    private suspend fun buildStartupLogHighlights(serverArgs: JsonObject?): String {
        val recent = runCatching {
            val (_, core) = McpServers.resolve(repo, serverArgs)
            val logFile = termux.mcLogFileFor(core.dirName) ?: return@runCatching emptyList()
            withContext(Dispatchers.IO) { McpFileUtils.tailLines(logFile, 120) }
        }.getOrDefault(emptyList())
        if (recent.isEmpty()) return ""
        val enabling = recent.filter { it.contains("Enabling ") || it.contains("Done (") }
        val issues = recent.filter {
            it.contains("/ERROR]") || it.contains("/FATAL]") ||
                (it.contains("/WARN]") && !it.contains("You are running") && !it.contains("Advanced terminal"))
        }
        val sb = StringBuilder()
        if (enabling.isNotEmpty()) {
            sb.append("\n--- startup summary (${enabling.size} loaded, ${issues.size} warn/error lines) ---\n")
            enabling.takeLast(12).forEach { sb.append(it.take(160)).append('\n') }
        } else {
            sb.append("\n--- startup summary (${issues.size} warn/error lines) ---\n")
        }
        if (issues.isNotEmpty()) {
            sb.append("--- warn/error highlights ---\n")
            issues.takeLast(8).forEach { sb.append(it.take(200)).append('\n') }
        }
        return sb.toString().trimEnd()
    }

    private fun stateLine(state: com.mineserve.mobile.data.ServerState): String {
        val uptime = if (state.isRunning && state.runningSinceMs > 0L) {
            " uptime=" + ((android.os.SystemClock.elapsedRealtime() - state.runningSinceMs) / 1000L) + "s"
        } else ""
        return "(isRunning=${state.isRunning}, phase=${state.startupPhase.name}, players=${state.onlinePlayers}$uptime)"
    }

    private suspend fun waitForLog(args: JsonObject?): McpToolResult {
        val pattern = McpArgs.string(args, "pattern")?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: pattern (regular expression)")
        val ignoreCase = McpArgs.bool(args, "ignore_case") == true
        val options = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
        val regex = runCatching { Regex(pattern, options) }.getOrElse {
            return bad("Invalid regular expression: ${it.message}")
        }
        val timeoutSec = (McpArgs.int(args, "timeout_sec") ?: 120).coerceIn(1, 1800)
        val pollMs = (McpArgs.int(args, "poll_ms") ?: 1000).coerceIn(200, 10_000)
        val (_, core) = McpServers.resolve(repo, args)
        // 日志文件每轮都要重新挑：服务端可能先只往控制台写、latest.log 随后才出现
        // （反过来也有：Forge 早期输出在 latest.log，本轮才切到控制台捕获）。
        val startedAt = System.currentTimeMillis()
        val deadline = startedAt + timeoutSec * 1000L
        var lastTail: List<String> = emptyList()
        while (true) {
            val logFile = termux.mcLogFileFor(core.dirName)
            lastTail = if (logFile == null) emptyList()
            else withContext(Dispatchers.IO) { McpFileUtils.tailLines(logFile, 400) }
            val hits = lastTail.filter { regex.containsMatchIn(it) }
            if (hits.isNotEmpty()) {
                val elapsed = (System.currentTimeMillis() - startedAt) / 1000
                return McpToolResult(
                    "matched /$pattern/ in ${core.name} after ${elapsed}s:\n" + hits.takeLast(20).joinToString("\n")
                )
            }
            if (System.currentTimeMillis() >= deadline) {
                val tail = lastTail.takeLast(20).joinToString("\n")
                return McpToolResult(
                    "no line matched /$pattern/ in ${core.name} within ${timeoutSec}s.\n" +
                        "--- last 20 lines ---\n" + (tail.ifEmpty { "(log is empty)" }),
                    isError = true
                )
            }
            delay(pollMs.toLong())
        }
    }

    private suspend fun fileHash(args: JsonObject?): McpToolResult {
        val algorithm = McpArgs.string(args, "algo")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "sha256"
        if (!McpFileUtils.supportsDigest(algorithm)) {
            return bad("Unsupported algo '$algorithm'. Use one of: " + McpFileUtils.digestAlgorithms().joinToString(", "))
        }
        val (_, core) = McpServers.resolve(repo, args)
        val rel = McpArgs.string(args, "path")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: path")
        val file = McpFileUtils.sandboxedFile(termux.serverDirFor(core.dirName), rel)
        if (!file.isFile) return bad("File not found: $rel")
        val hex = withContext(Dispatchers.IO) { McpFileUtils.digestHex(file, algorithm) }
            ?: return bad("Failed to hash $rel")
        return McpToolResult("$algorithm $hex  size=${file.length()}  path=$rel")
    }

    // ══════════════════════════════════════════════════════════
    // 后台任务
    // ══════════════════════════════════════════════════════════

    private fun getJob(args: JsonObject?): McpToolResult {
        val id = McpArgs.string(args, "job_id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: job_id (see list_jobs)")
        val job = jobs.get(id) ?: return bad("Unknown job '$id'. It may have been pruned; use list_jobs.")
        return jobResult(job, (McpArgs.int(args, "lines") ?: 200).coerceIn(0, 500))
    }

    private fun listJobs(): McpToolResult {
        val all = jobs.listNewestFirst()
        if (all.isEmpty()) return McpToolResult("(no jobs)")
        val json = buildJsonArray {
            all.forEach { job ->
                add(buildJsonObject {
                    put("id", job.id)
                    put("action", job.action)
                    put("state", job.state.label)
                    put("elapsedMs", job.elapsedMs)
                    if (job.summary.isNotEmpty()) put("summary", job.summary)
                })
            }
        }
        return McpToolResult(json.toString())
    }

    // ══════════════════════════════════════════════════════════
    // 通用辅助
    // ══════════════════════════════════════════════════════════

    /**
     * 提交长任务并给出结果。
     *
     * 先等一小段「宽限期」：毫秒级到几秒的任务（多数 repair/查询类）能直接拿到最终结果，
     * 调用方不用为了一件瞬间完成的事多跑一次 get_job；超过宽限期才返回 job id。
     * 传 `wait: true` 则在 `timeout_sec`（默认 600s）内一直等到任务结束。
     */
    private suspend fun runJob(
        args: JsonObject?,
        action: String,
        block: suspend (McpJobRegistry.Job) -> String
    ): McpToolResult {
        val job = jobs.submit(action, block)
        val waitForCompletion = McpArgs.bool(args, "wait") == true
        val budgetMs = if (waitForCompletion) {
            (McpArgs.int(args, "timeout_sec") ?: 600).coerceIn(5, 3600) * 1000L
        } else {
            JOB_GRACE_MS
        }
        val deadline = System.currentTimeMillis() + budgetMs
        while (!job.isFinished && System.currentTimeMillis() < deadline) delay(JOB_POLL_MS)
        return jobResult(job, DEFAULT_JOB_LOG_LINES)
    }

    private fun jobResult(job: McpJobRegistry.Job, lines: Int): McpToolResult {
        val tail = job.tailLines(lines).joinToString("\n").trim()
        val suffix = if (tail.isEmpty()) "" else "\n--- job log (last ${minOf(lines, job.lineCount)} lines) ---\n$tail"
        val seconds = job.elapsedMs / 1000
        return when (job.state) {
            McpJobRegistry.State.Running -> McpToolResult(
                "Job ${job.id} (${job.action}) is still running after ${seconds}s. " +
                    "Poll it with get_job {\"job_id\":\"${job.id}\"}.$suffix"
            )
            McpJobRegistry.State.Succeeded -> McpToolResult(
                "Job ${job.id} (${job.action}) succeeded in ${seconds}s. ${job.summary}$suffix"
            )
            McpJobRegistry.State.Failed -> McpToolResult(
                "Job ${job.id} (${job.action}) FAILED after ${seconds}s. ${job.summary}$suffix",
                isError = true
            )
        }
    }

    /** 失败时把应用日志尾部灌进 job 日志：安装类操作的真实输出都走 emitLog，没有回调可用 */
    private fun dumpAppLog(job: McpJobRegistry.Job) {
        job.log("--- recent app log ---")
        termux.readAppLogTail(120).forEach { job.log("  $it") }
    }

    private fun notReady() = bad("The Termux runtime is not ready yet (bootstrap incomplete). Wait for setup to finish, then retry.")

    /**
     * 「服务端运行中禁止动同一份 rootfs」的统一守卫。
     *
     * 实测：MC 跑着的时候在 rootfs 里装东西会把 JVM SIGKILL 掉（exit=137，phase 变 Failed），
     * 而这类操作大多用 job 封装，AI 只会看到 job succeeded。install_dependencies 早就有这道
     * 守卫，install_java / install_apt_package / repair_runtime 走的同一个 rootfs 却漏了。
     */
    private fun serverBusyError(what: String) = bad(
        "The server is running; stop it before $what. Package installs write into the same rootfs and " +
            "have been observed to kill the MC process with exit=137, while the job still reports success."
    )

    private fun bad(message: String) = McpToolResult(message, isError = true)

    /**
     * 删除/覆盖类操作的统一护栏：没显式传 `confirm=true` 就只回提示、不做任何事。
     *
     * 判定必须用 `== true` 而不是 `!= false`：`McpArgs.bool` 对「没传」返回 null，
     * 语义上要区别于「传了 false」——前者是调用方没读到提示，后者是明确拒绝。
     */
    private fun requireConfirm(args: JsonObject?, what: String): McpToolResult? =
        if (McpArgs.bool(args, "confirm") == true) null
        else bad("Refusing to $what. Re-issue with \"confirm\": true to proceed.")

    // ══════════════════════════════════════════════════════════
    // 重启 / 属性 / 玩家 / 模组 / 世界 / 备份 / BDS / 诊断 / 隧道 / 自动化
    // ══════════════════════════════════════════════════════════

    private suspend fun restartServer(args: JsonObject?): McpToolResult {
        val (config0, target) = McpServers.resolve(repo, args)
        if (target.location == StorageLocation.Legacy) {
            return bad("Server '${target.name}' is still in Legacy private storage and must be migrated in the app UI before starting.")
        }
        if (target.core != ServerCore.Bds && !termux.isReady()) {
            return notReady()
        }
        return runJob(args, "restart_server:${target.name}") { job ->
            if (termux.isMcRunning()) {
                job.log("Stopping running server gracefully...")
                controller.stopGracefully()
                val stopDeadline = System.currentTimeMillis() + 45_000L
                while (termux.isMcRunning() && System.currentTimeMillis() < stopDeadline) {
                    delay(500)
                }
                if (termux.isMcRunning()) {
                    job.log("Graceful stop timed out after 45s; forcing stop...")
                    controller.forceStop()
                    delay(800)
                }
            }
            if (config0.activeCoreName != target.name) {
                repo.updateAndSaveConfigImmediate { it.copy(activeCoreName = target.name) }
            }
            val latest = repo.currentConfig()
            termux.selectedProotDistro = latest.prootDistro
            termux.selectedProotVendor = latest.selectedJavaVendor
            repo.updateServerState {
                it.copy(
                    isRunning = true,
                    runningSinceMs = 0L,
                    startupPhase = StartupPhase.PreparingEnvironment
                )
            }
            job.log("Starting '${target.name}' (${target.core.displayName} ${target.version})...")
            try {
                controller.start(latest)
                if (repo.serverState.value.isRunning) {
                    startKeepAlive()
                }
            } catch (e: Exception) {
                repo.updateServerState {
                    it.copy(isRunning = false, runningSinceMs = 0L, startupPhase = StartupPhase.Failed)
                }
                throw e
            }
            val waitReady = McpArgs.bool(args, "wait_ready") ?: true
            if (waitReady) {
                job.log("Waiting for '${target.name}' to become Ready...")
                val waitTimeoutSec = ((McpArgs.int(args, "timeout_sec") ?: 180) - 5).coerceIn(15, 600)
                val settleMs = (McpArgs.int(args, "settle_ms") ?: DEFAULT_READY_SETTLE_MS)
                    .coerceIn(0, MAX_READY_SETTLE_MS)
                val waitRes = waitForCondition(
                    condition = "ready",
                    timeoutSec = waitTimeoutSec,
                    pollMs = 1000,
                    settleMs = settleMs,
                    serverArgs = args,
                    includeReadyHighlights = true
                )
                if (waitRes.isError) {
                    throw IllegalStateException(waitRes.text)
                }
                "restarted '${target.name}'; ${waitRes.text}"
            } else {
                "restarted '${target.name}'; phase=${repo.serverState.value.startupPhase.name}"
            }
        }
    }

    private fun readConfiguredProps(core: InstalledCore): Map<String, String> =
        if (core.core == ServerCore.PowerNukkitX) {
            PowerNukkitXConfigManager(termux).read(core.dirName)
        } else {
            ServerPropertiesManager(termux).readProperties(core.dirName)
        }

    private suspend fun getServerProperties(args: JsonObject?): McpToolResult {
        val (_, core) = McpServers.resolve(repo, args)
        val isPnx = core.core == ServerCore.PowerNukkitX
        val payload = withContext(Dispatchers.IO) {
            if (isPnx) {
                val mgr = PowerNukkitXConfigManager(termux)
                val exists = mgr.exists(core.dirName)
                val props = if (exists) mgr.read(core.dirName) else emptyMap()
                Triple(exists, "pnx.yml", props)
            } else {
                val mgr = ServerPropertiesManager(termux)
                val exists = mgr.exists(core.dirName)
                val props = if (exists) mgr.readProperties(core.dirName) else emptyMap()
                Triple(exists, "server.properties", props)
            }
        }
        val (exists, fileName, props) = payload
        val json = buildJsonObject {
            put("server", core.name)
            put("dirName", core.dirName)
            put("file", fileName)
            put("exists", exists)
            put("count", props.size)
            put("properties", buildJsonObject {
                props.entries.sortedBy { it.key }.forEach { (k, v) -> put(k, v) }
            })
        }
        val preBootTip = if (!exists && core.core != ServerCore.PowerNukkitX) {
            "\nTip: $fileName has not been generated yet, but you can call set_server_properties directly BEFORE first boot; " +
                "the server will keep your keys and auto-fill remaining defaults on startup (no need to start & stop first)."
        } else ""
        return McpToolResult("${core.name} ($fileName, exists=$exists, ${props.size} keys)\n$json$preBootTip")
    }

    private suspend fun setServerProperties(args: JsonObject?): McpToolResult {
        val (_, core) = McpServers.resolve(repo, args)
        val updatesObj = McpArgs.obj(args, "properties")
            ?: return bad("Missing required argument: properties (JSON object)")
        if (updatesObj.isEmpty()) return bad("properties object must not be empty.")
        val updates = LinkedHashMap<String, String>()
        for ((k, el) in updatesObj) {
            val prim = el as? JsonPrimitive
                ?: return bad("Property '$k' must be a scalar string/number/boolean.")
            updates[k] = prim.content
        }
        val isPnx = core.core == ServerCore.PowerNukkitX
        if (isPnx && termux.isMcRunning()) {
            return bad("PowerNukkitX pnx.yml cannot be modified safely while the server is running; stop the server first.")
        }
        if (isPnx) {
            val supported = PowerNukkitXConfigManager(termux).supportedKeys()
            val unknown = updates.keys.filter { it !in supported }
            if (unknown.isNotEmpty()) {
                return bad("Unsupported pnx.yml key(s): ${unknown.joinToString(", ")}. Supported: ${supported.joinToString(", ")}")
            }
        }
        val ok = withContext(Dispatchers.IO) {
            if (isPnx) {
                PowerNukkitXConfigManager(termux).write(core.dirName, updates)
            } else {
                val mgr = ServerPropertiesManager(termux)
                val merged = mgr.readProperties(core.dirName).toMutableMap()
                merged.putAll(updates)
                mgr.writeProperties(merged, core.dirName)
            }
        }
        if (!ok) return bad("Failed to write properties for '${core.name}'.")
        val newPort = ServerPort.parse(updates["server-port"])
        if (newPort != null) {
            repo.updateAndSaveConfig { it.copy(localPort = newPort) }
        }
        return McpToolResult(
            "Updated ${updates.size} key(s) in ${if (isPnx) "pnx.yml" else "server.properties"} for '${core.name}': " +
                updates.keys.joinToString(", ")
        )
    }

    private suspend fun listPlayers(args: JsonObject?): McpToolResult {
        val (_, core) = McpServers.resolve(repo, args)
        val bds = core.core.isBedrock
        val mgr = PlayerManager(termux)
        val state = repo.serverState.value
        val (ops, whitelist, banned, props) = withContext(Dispatchers.IO) {
            if (bds) mgr.loadBedrockXuidNames(core.dirName)
            val o = mgr.readOps(core.dirName, bds)
            val w = mgr.readWhitelist(core.dirName, bds)
            val ban = mgr.readBanned(core.dirName, bds)
            val p = readConfiguredProps(core)
            listOf(o, w, ban, p)
        }.let {
            @Suppress("UNCHECKED_CAST")
            Quad(
                it[0] as List<PlayerManager.OpEntry>,
                it[1] as List<PlayerManager.WhitelistEntry>,
                it[2] as List<PlayerManager.BannedEntry>,
                it[3] as Map<String, String>
            )
        }
        val wlKey = if (core.core == ServerCore.Bds) "allow-list" else "white-list"
        val whitelistEnabled = props[wlKey]?.equals("true", ignoreCase = true) == true
        val json = buildJsonObject {
            put("server", core.name)
            put("isBedrock", bds)
            put("running", termux.isMcRunning())
            put("onlinePlayers", state.onlinePlayers)
            put("maxPlayers", state.maxPlayers)
            put("whitelistEnabled", whitelistEnabled)
            put("ops", buildJsonArray {
                ops.forEach { op ->
                    add(buildJsonObject {
                        put("name", op.name)
                        put("uuidOrXuid", op.uuid)
                        put("level", op.level)
                    })
                }
            })
            put("whitelist", buildJsonArray {
                whitelist.forEach { w ->
                    add(buildJsonObject {
                        put("name", w.name)
                        put("uuidOrXuid", w.uuid)
                    })
                }
            })
            put("banned", buildJsonArray {
                banned.forEach { b ->
                    add(buildJsonObject {
                        put("name", b.name)
                        put("reason", b.reason)
                        put("expires", b.expires)
                    })
                }
            })
        }
        return McpToolResult(
            "${core.name}: online=${state.onlinePlayers}/${state.maxPlayers}, ops=${ops.size}, whitelist=${whitelist.size}, banned=${banned.size}\n$json"
        )
    }

    private suspend fun managePlayer(args: JsonObject?): McpToolResult {
        val action = McpArgs.string(args, "action")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: action")
        val (_, core) = McpServers.resolve(repo, args)
        val bds = core.core == ServerCore.Bds
        if (!termux.isMcRunning()) {
            return bad("Server is not running; start it first before executing player actions.")
        }
        val player = McpArgs.string(args, "player")?.trim().orEmpty()
        fun needPlayer(): McpToolResult? = if (player.isEmpty()) bad("Missing required argument: player for action '$action'") else null

        val mgr = PlayerManager(termux)
        val ok = when (action) {
            "whitelist_on" -> mgr.whitelistOn(bds)
            "whitelist_off" -> mgr.whitelistOff(bds)
            "op" -> {
                needPlayer()?.let { return it }
                val level = McpArgs.int(args, "level")
                if (!bds && level != null && level in 1..4) mgr.opPlayerWithLevel(player, level, core.dirName, bds = false)
                else mgr.opPlayer(player, bds)
            }
            "deop" -> {
                needPlayer()?.let { return it }
                mgr.deopPlayer(player, core.dirName, bds)
            }
            "whitelist_add" -> {
                needPlayer()?.let { return it }
                mgr.whitelistAdd(player, bds)
            }
            "whitelist_remove" -> {
                needPlayer()?.let { return it }
                mgr.whitelistRemove(player, bds)
            }
            "kick" -> {
                needPlayer()?.let { return it }
                mgr.kickPlayer(player, McpArgs.string(args, "reason")?.trim().orEmpty())
            }
            "ban" -> {
                if (bds) return bad("Official BDS does not provide the console 'ban' command.")
                needPlayer()?.let { return it }
                mgr.banPlayer(player, McpArgs.string(args, "reason")?.trim()?.takeIf { it.isNotEmpty() } ?: "Banned by admin")
            }
            "tempban" -> {
                if (bds) return bad("Official BDS does not provide 'tempban'.")
                needPlayer()?.let { return it }
                val duration = McpArgs.string(args, "duration")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return bad("Missing required argument: duration (e.g. 30m, 1h)")
                mgr.tempBanPlayer(player, duration, McpArgs.string(args, "reason")?.trim().orEmpty())
            }
            "pardon" -> {
                if (bds) return bad("Official BDS does not provide 'pardon'.")
                needPlayer()?.let { return it }
                mgr.pardonPlayer(player)
            }
            "gamemode" -> {
                needPlayer()?.let { return it }
                val rawMode = McpArgs.string(args, "mode")?.trim()?.lowercase(Locale.ROOT)
                    ?: return bad("Missing required argument: mode (survival/creative/adventure/spectator or 0-3)")
                val modeInt = when (rawMode) {
                    "0", "s", "survival" -> 0
                    "1", "c", "creative" -> 1
                    "2", "a", "adventure" -> 2
                    "3", "sp", "spectator" -> 3
                    else -> return bad("Invalid gamemode '$rawMode'. Use survival/creative/adventure/spectator or 0-3.")
                }
                mgr.setGameMode(player, modeInt)
            }
            "xp" -> {
                needPlayer()?.let { return it }
                val amount = McpArgs.int(args, "amount")
                    ?: return bad("Missing required argument: amount (integer)")
                if (amount <= 0) return bad("amount must be > 0")
                mgr.giveXp(player, amount, bds)
            }
            else -> return bad(
                "Unknown action '$action'. Use: op, deop, whitelist_add, whitelist_remove, whitelist_on, whitelist_off, kick, ban, tempban, pardon, gamemode, xp"
            )
        }
        return if (ok) {
            McpToolResult("Executed '$action'" + (if (player.isNotEmpty()) " on '$player'" else "") + " (bds=$bds).")
        } else {
            bad("Failed to dispatch '$action' to console.")
        }
    }

    private suspend fun installMod(args: JsonObject?): McpToolResult {
        if (termux.isMcRunning()) return bad("Server is running; stop it before installing mods.")
        val slug = McpArgs.string(args, "slug")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: slug")
        val (_, core) = McpServers.resolve(repo, args)
        val mcVersion = McpArgs.string(args, "mc_version")?.trim()?.takeIf { it.isNotEmpty() } ?: core.version
        val inferredLoader = when (core.core) {
            ServerCore.Fabric -> "fabric"
            ServerCore.Forge -> "forge"
            ServerCore.NeoForge -> "neoforge"
            ServerCore.Quilt -> "quilt"
            else -> ""
        }
        val loader = McpArgs.string(args, "loader")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: inferredLoader
        val allowClientOnly = McpArgs.bool(args, "allow_client_only") == true
        return runJob(args, "install_mod:$slug") { job ->
            if (!allowClientOnly) {
                val info = withContext(Dispatchers.IO) {
                    pluginManager.fetchModrinthProjectInfo(slug)
                }
                if (info != null && info.server_side.equals("unsupported", ignoreCase = true)) {
                    throw IllegalStateException(
                        "Refused to install '${info.slug.ifBlank { slug }}' (${info.title.ifBlank { slug }}): " +
                            "Modrinth marks this project as client-only (server_side=unsupported, client_side=${info.client_side}). " +
                            "Do NOT install client-only rendering/HUD mods on a dedicated server; skip it and choose server-compatible mods instead."
                    )
                }
            }
            job.log("Resolving Modrinth project '$slug' (mc=$mcVersion, loader=${loader.ifEmpty { "any" }})...")
            val resolved = withContext(Dispatchers.IO) {
                pluginManager.resolveModrinthVersion(slug, mcVersion, loader, strictMcVersion = false)
            } ?: throw IllegalStateException("No matching release found on Modrinth for '$slug' (mc=$mcVersion, loader=$loader)")
            val fileName = McpFileUtils.safeRemoteFileName(resolved.fileName.ifBlank { resolved.downloadUrl }, "$slug.jar")
            job.log("Downloading ${resolved.downloadUrl} -> mods/$fileName")
            val lastPct = AtomicInteger(-10)
            val dest = pluginManager.installModFromUrl(
                url = resolved.downloadUrl,
                targetFileName = fileName,
                dirName = core.dirName,
                expectedSha1 = resolved.sha1
            ) { done, total, _ ->
                val pct = if (total > 0) ((done * 100) / total).toInt() else -1
                if (pct >= 0 && pct / 10 != lastPct.get() / 10) {
                    lastPct.set(pct)
                    job.log("  $pct%")
                }
            }
            "installed ${dest.name} (${dest.length()} bytes) in ${core.name} mods/"
        }
    }

    private suspend fun updateAddons(args: JsonObject?): McpToolResult {
        val dryRun = McpArgs.bool(args, "dry_run") ?: true
        if (!dryRun && termux.isMcRunning()) {
            return bad("Server is running; stop it before updating mods/plugins.")
        }
        val (_, core) = McpServers.resolve(repo, args)
        val rawKind = McpArgs.string(args, "kind")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "auto"
        val inferredModLoader = when (core.core) {
            ServerCore.Fabric -> "fabric"
            ServerCore.Forge -> "forge"
            ServerCore.NeoForge -> "neoforge"
            ServerCore.Quilt -> "quilt"
            else -> ""
        }
        val inferredPluginLoader = when (core.core) {
            ServerCore.Paper, ServerCore.Purpur, ServerCore.Leaves, ServerCore.Leaf -> "paper"
            ServerCore.Spigot, ServerCore.CraftBukkit -> "spigot"
            ServerCore.Velocity -> "velocity"
            ServerCore.BungeeCord -> "bungeecord"
            else -> ""
        }
        val kind = when (rawKind) {
            "mod", "mods" -> PluginManager.AddonTargetKind.Mod
            "plugin", "plugins" -> PluginManager.AddonTargetKind.Plugin
            "auto" -> when {
                inferredModLoader.isNotEmpty() -> PluginManager.AddonTargetKind.Mod
                inferredPluginLoader.isNotEmpty() -> PluginManager.AddonTargetKind.Plugin
                else -> return bad("Server core '${core.core.displayName}' does not support Modrinth mod/plugin updates. Specify kind=mod or kind=plugin if needed.")
            }
            else -> return bad("Unknown kind '$rawKind'. Use: auto, mod, plugin")
        }
        val loader = if (kind == PluginManager.AddonTargetKind.Mod) inferredModLoader else inferredPluginLoader
        if (core.version.isBlank()) {
            return bad("Server '${core.name}' has unknown MC version; cannot query compatible Modrinth updates.")
        }
        val targetFileName = McpArgs.string(args, "file_name")?.trim()?.takeIf { it.isNotEmpty() }
        val forceRefresh = McpArgs.bool(args, "force_refresh") == true

        return runJob(args, "update_addons:${kind.dirSegment}:${core.dirName}:dryRun=$dryRun") { job ->
            job.log("Checking installed ${kind.dirSegment} updates via Modrinth SHA-1 (mc=${core.version}, loader=${loader.ifEmpty { "any" }})...")
            val allItems = pluginManager.checkInstalledUpdates(
                dirName = core.dirName,
                kind = kind,
                mcVersion = core.version,
                loader = loader,
                forceRefresh = forceRefresh
            )
            val updatable = allItems.filter { it.hasUpdate }
            val selected = if (targetFileName != null) {
                updatable.filter { it.fileName.equals(targetFileName, ignoreCase = true) }
            } else updatable

            if (dryRun) {
                val json = buildJsonObject {
                    put("server", core.name)
                    put("kind", kind.dirSegment)
                    put("dryRun", true)
                    put("matchedOnModrinth", allItems.size)
                    put("updatableCount", selected.size)
                    put("updates", buildJsonArray {
                        selected.forEach { item ->
                            add(buildJsonObject {
                                put("fileName", item.fileName)
                                put("title", item.title)
                                put("slug", item.slug)
                                put("currentVersion", item.currentVersionNumber)
                                put("latestVersion", item.latestVersionNumber)
                                put("targetFileName", item.targetFileName)
                            })
                        }
                    })
                }
                return@runJob json.toString()
            }

            if (selected.isEmpty()) {
                return@runJob buildJsonObject {
                    put("server", core.name)
                    put("kind", kind.dirSegment)
                    put("dryRun", false)
                    put("updatedCount", 0)
                    put("message", if (targetFileName != null) "No available update for '$targetFileName'" else "All matched ${kind.dirSegment} are up to date")
                }.toString()
            }
            if (termux.isMcRunning()) {
                throw IllegalStateException("Server started while checking updates; aborted before modifying ${kind.dirSegment}/.")
            }

            val batchTag = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val outcomes = mutableListOf<PluginManager.AddonUpdateOutcome>()
            for (item in selected) {
                job.log("Updating ${item.fileName} (${item.currentVersionNumber} -> ${item.latestVersionNumber})...")
                val res = pluginManager.updateInstalledAddon(core.dirName, item, batchTag)
                outcomes += res
                job.log(if (res.ok) "  OK -> ${res.newFileName}" else "  FAILED: ${res.error}")
            }
            pluginManager.pruneAddonBackups(termux.serverDirFor(core.dirName), kind)
            val okCount = outcomes.count { it.ok }
            val failCount = outcomes.size - okCount
            buildJsonObject {
                put("server", core.name)
                put("kind", kind.dirSegment)
                put("dryRun", false)
                put("batchTag", batchTag)
                put("updatedCount", okCount)
                put("failedCount", failCount)
                put("results", buildJsonArray {
                    outcomes.forEach { o ->
                        add(buildJsonObject {
                            put("oldFileName", o.oldFileName)
                            put("newFileName", o.newFileName)
                            put("ok", o.ok)
                            if (!o.error.isNullOrBlank()) put("error", o.error)
                        })
                    }
                })
            }.toString()
        }
    }

    private suspend fun listWorlds(args: JsonObject?): McpToolResult {
        val (_, core) = McpServers.resolve(repo, args)
        val wm = WorldManager(termux)
        val worlds = withContext(Dispatchers.IO) { wm.listWorlds(core.dirName) }
        val activeLevel = withContext(Dispatchers.IO) { wm.readLevelName(core.dirName) }
        val json = buildJsonObject {
            put("server", core.name)
            put("activeLevelName", activeLevel)
            put("worldsRoot", wm.worldsRoot(core.dirName).absolutePath)
            put("worlds", buildJsonArray {
                worlds.forEach { w ->
                    val meta = if (w.kind == Worlds.Kind.Bedrock) wm.readBedrockMeta(core.dirName, w.name) else null
                    add(buildJsonObject {
                        put("name", w.name)
                        put("kind", w.kind.name)
                        put("isActive", w.isActive)
                        put("sizeBytes", w.sizeBytes)
                        put("sizeTruncated", w.sizeTruncated)
                        put("path", w.dir.absolutePath)
                        if (meta != null) {
                            put("seed", meta.seed?.toString() ?: "")
                            put("generator", meta.generator?.toString() ?: "")
                            put("generated", meta.generated)
                        }
                    })
                }
            })
        }
        return McpToolResult("${core.name}: active='$activeLevel', ${worlds.size} world(s)\n$json")
    }

    private suspend fun switchWorld(args: JsonObject?): McpToolResult {
        if (termux.isMcRunning()) return bad("Server is running; stop it before switching the active world.")
        val targetWorld = McpArgs.string(args, "world")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: world")
        val (_, core) = McpServers.resolve(repo, args)
        val wm = WorldManager(termux)
        val worlds = withContext(Dispatchers.IO) { wm.listWorlds(core.dirName) }
        val match = worlds.firstOrNull { it.name == targetWorld }
            ?: return bad("World '$targetWorld' not found in '${core.name}'. Available: " + worlds.joinToString(", ") { it.name })
        val ok = withContext(Dispatchers.IO) { wm.setLevelName(core.dirName, match.name) }
        return if (ok) McpToolResult("Active world for '${core.name}' switched to '${match.name}'.")
        else bad("Failed to update level-name for '${core.name}'.")
    }

    private suspend fun getWorldMapSummary(args: JsonObject?): McpToolResult {
        val (_, core) = McpServers.resolve(repo, args)
        if (core.core.isBedrock) {
            return bad("Native WorldMap currently supports Java 1.13~26.1+ Anvil worlds; '${core.name}' uses ${core.core.displayName}.")
        }
        val wm = WorldManager(termux)
        val activeName = withContext(Dispatchers.IO) { wm.readLevelName(core.dirName) }
        val requestedWorld = McpArgs.string(args, "world")?.trim()?.takeIf { it.isNotEmpty() } ?: activeName
        val serverDir = termux.serverDirFor(core.dirName)
        val worldDir = wm.worldDir(core.dirName, requestedWorld)
        if (!worldDir.isDirectory) {
            return bad("World directory '$requestedWorld' does not exist in server '${core.name}'.")
        }

        val payload = withContext(Dispatchers.IO) {
            val dims = com.mineserve.mobile.server.worldmap.WorldMapMetadataReader.availableDimensions(serverDir, worldDir)
            val overworldRegions = com.mineserve.mobile.server.worldmap.WorldMapMetadataReader.listRegions(
                com.mineserve.mobile.server.worldmap.WorldMapMetadataReader.resolveRegionDir(
                    serverDir,
                    worldDir,
                    com.mineserve.mobile.server.worldmap.WorldDimension.Overworld
                )
            )
            val meta = com.mineserve.mobile.server.worldmap.WorldMapMetadataReader.readLevelMetadata(worldDir)
            val scan = com.mineserve.mobile.server.worldmap.WorldMapMetadataReader.readPlayersAndDeaths(serverDir, worldDir)
            val waypoints = com.mineserve.mobile.server.worldmap.WorldMapWaypointStore.load(worldDir)
            val caps = com.mineserve.mobile.server.worldmap.WorldMapLogic.resolveWaypointCapabilities(core.version)

            val minRx = overworldRegions.keys.minOfOrNull { it.rx } ?: 0
            val maxRx = overworldRegions.keys.maxOfOrNull { it.rx } ?: 0
            val minRz = overworldRegions.keys.minOfOrNull { it.rz } ?: 0
            val maxRz = overworldRegions.keys.maxOfOrNull { it.rz } ?: 0
            val exploredW = if (overworldRegions.isEmpty()) 0 else (maxRx - minRx + 1) * 512
            val exploredH = if (overworldRegions.isEmpty()) 0 else (maxRz - minRz + 1) * 512

            buildJsonObject {
                put("server", core.name)
                put("world", requestedWorld)
                put("mc_version", core.version)
                put("available_dimensions", buildJsonArray { dims.forEach { add(JsonPrimitive(it.id)) } })
                put("spawn", buildJsonObject {
                    put("x", meta.spawnX)
                    put("y", meta.spawnY)
                    put("z", meta.spawnZ)
                })
                put("day_time", meta.dayTime)
                put("formatted_time", com.mineserve.mobile.server.worldmap.WorldMapLogic.formatMcDayTime(meta.dayTime))
                put("is_raining", meta.isRaining)
                put("is_thundering", meta.isThundering)
                put("overworld_regions", overworldRegions.size)
                put("explored_width_blocks", exploredW)
                put("explored_height_blocks", exploredH)
                put("waypoint_sync_capabilities", buildJsonObject {
                    put("summary", caps.summaryLabel)
                    put("tellraw_card", caps.supportsTellrawCard)
                    put("actionbar_guide", caps.supportsActionBarGuide)
                    put("lodestone_compass", caps.supportsLodestoneCompass)
                    put("locator_bar", caps.supportsLocatorBar)
                })
                put("players", buildJsonArray {
                    scan.players.forEach { p ->
                        add(buildJsonObject {
                            put("name", p.name)
                            put("dimension", p.dimension.id)
                            put("x", p.x)
                            put("y", p.y)
                            put("z", p.z)
                        })
                    }
                })
                put("deaths", buildJsonArray {
                    scan.deaths.forEach { d ->
                        add(buildJsonObject {
                            put("player", d.playerName)
                            put("dimension", d.dimension.id)
                            put("x", d.x)
                            put("y", d.y)
                            put("z", d.z)
                        })
                    }
                })
                put("waypoints", buildJsonArray {
                    waypoints.forEach { wp ->
                        add(buildJsonObject {
                            put("id", wp.id)
                            put("name", wp.name)
                            put("dimension", wp.dimension.id)
                            put("x", wp.x)
                            wp.y?.let { put("y", it) }
                            put("z", wp.z)
                            put("kind", wp.kind.name)
                            put("is_home", wp.isHome)
                        })
                    }
                })
            }
        }
        return McpToolResult(payload.toString())
    }

    private suspend fun manageWorldWaypoints(args: JsonObject?): McpToolResult {
        val action = McpArgs.string(args, "action")?.trim()?.lowercase(Locale.ROOT)
            ?: return bad("Missing required parameter 'action' (list / add / delete / broadcast_card).")
        val (_, core) = McpServers.resolve(repo, args)
        val wm = WorldManager(termux)
        val activeName = withContext(Dispatchers.IO) { wm.readLevelName(core.dirName) }
        val requestedWorld = McpArgs.string(args, "world")?.trim()?.takeIf { it.isNotEmpty() } ?: activeName
        val worldDir = wm.worldDir(core.dirName, requestedWorld)
        if (!worldDir.isDirectory) {
            return bad("World directory '$requestedWorld' does not exist in server '${core.name}'.")
        }

        return when (action) {
            "list" -> {
                val list = withContext(Dispatchers.IO) {
                    com.mineserve.mobile.server.worldmap.WorldMapWaypointStore.load(worldDir)
                }
                McpToolResult(buildJsonObject {
                    put("world", requestedWorld)
                    put("count", list.size)
                    put("waypoints", buildJsonArray {
                        list.forEach { wp ->
                            add(buildJsonObject {
                                put("id", wp.id)
                                put("name", wp.name)
                                put("dimension", wp.dimension.id)
                                put("x", wp.x)
                                wp.y?.let { put("y", it) }
                                put("z", wp.z)
                                put("kind", wp.kind.name)
                                put("is_home", wp.isHome)
                            })
                        }
                    })
                }.toString())
            }

            "add" -> {
                val name = McpArgs.string(args, "name")?.trim().orEmpty()
                if (name.isBlank()) return bad("Missing required parameter 'name'.")
                val x = McpArgs.int(args, "x") ?: return bad("Missing required integer 'x'.")
                val z = McpArgs.int(args, "z") ?: return bad("Missing required integer 'z'.")
                val y = McpArgs.int(args, "y")
                val dim = com.mineserve.mobile.server.worldmap.WorldDimension.fromMcId(McpArgs.string(args, "dimension"))
                val kindName = McpArgs.string(args, "kind")?.trim().orEmpty()
                val kind = com.mineserve.mobile.server.worldmap.WaypointKind.entries.firstOrNull {
                    it.name.equals(kindName, ignoreCase = true)
                } ?: com.mineserve.mobile.server.worldmap.WaypointKind.Place
                val isHome = McpArgs.bool(args, "is_home") ?: (kind == com.mineserve.mobile.server.worldmap.WaypointKind.Home)
                val wp = com.mineserve.mobile.server.worldmap.MapWaypoint(
                    name = name,
                    dimension = dim,
                    x = x,
                    y = y,
                    z = z,
                    kind = if (isHome) com.mineserve.mobile.server.worldmap.WaypointKind.Home else kind,
                    isHome = isHome
                )
                val updated = withContext(Dispatchers.IO) {
                    com.mineserve.mobile.server.worldmap.WorldMapWaypointStore.upsert(worldDir, wp)
                }
                McpToolResult(buildJsonObject {
                    put("saved_id", wp.id)
                    put("name", wp.name)
                    put("total_waypoints", updated.size)
                }.toString())
            }

            "delete" -> {
                val id = McpArgs.string(args, "id")?.trim().orEmpty()
                val name = McpArgs.string(args, "name")?.trim().orEmpty()
                if (id.isBlank() && name.isBlank()) return bad("Provide 'id' or 'name' to delete a waypoint.")
                val list = withContext(Dispatchers.IO) {
                    com.mineserve.mobile.server.worldmap.WorldMapWaypointStore.load(worldDir)
                }
                val match = list.firstOrNull { (id.isNotBlank() && it.id == id) || (name.isNotBlank() && it.name.equals(name, ignoreCase = true)) }
                    ?: return bad("Waypoint not found (id='$id', name='$name').")
                val updated = withContext(Dispatchers.IO) {
                    com.mineserve.mobile.server.worldmap.WorldMapWaypointStore.delete(worldDir, match.id)
                }
                McpToolResult(buildJsonObject {
                    put("deleted_id", match.id)
                    put("deleted_name", match.name)
                    put("remaining", updated.size)
                }.toString())
            }

            "broadcast_card" -> {
                if (!termux.isMcRunning()) return bad("Server is not running; cannot broadcast waypoint card.")
                val id = McpArgs.string(args, "id")?.trim().orEmpty()
                val name = McpArgs.string(args, "name")?.trim().orEmpty()
                val target = McpArgs.string(args, "target")?.trim()?.takeIf { it.isNotEmpty() } ?: "@a"
                val list = withContext(Dispatchers.IO) {
                    com.mineserve.mobile.server.worldmap.WorldMapWaypointStore.load(worldDir)
                }
                val match = list.firstOrNull { (id.isNotBlank() && it.id == id) || (name.isNotBlank() && it.name.equals(name, ignoreCase = true)) }
                    ?: return bad("Waypoint not found (id='$id', name='$name').")
                val cmd = com.mineserve.mobile.server.worldmap.WorldMapLogic.buildTellrawWaypointCommand(match, target)
                controller.sendCommand(cmd)
                McpToolResult(buildJsonObject {
                    put("broadcasted", match.name)
                    put("target", target)
                }.toString())
            }

            else -> bad("Unsupported action '$action'. Use: list / add / delete / broadcast_card.")
        }
    }

    private suspend fun optimizeChunks(args: JsonObject?): McpToolResult {
        if (termux.isMcRunning()) return bad("Server is running; stop it before scanning or pruning world chunks.")
        val (_, core) = McpServers.resolve(repo, args)
        if (core.core.isBedrock) {
            return bad("ChunkOptimizer only supports Java Anvil (.mca) worlds; '${core.name}' uses ${core.core.displayName}.")
        }
        val dryRun = McpArgs.bool(args, "dry_run") ?: true
        if (!dryRun && McpArgs.bool(args, "confirm") != true) {
            return bad("Refusing to prune chunks with dry_run=false. Re-issue with \"confirm\": true to modify region files.")
        }
        val presetRaw = McpArgs.string(args, "preset")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "uninhabited"
        val customTicks = McpArgs.long(args, "threshold_ticks")
        val thresholdTicks = if (customTicks != null) {
            customTicks.coerceAtLeast(0L)
        } else {
            when (presetRaw) {
                "uninhabited", "0" -> ChunkOptimizer.PrunePreset.UNINHABITED.ticks
                "10s", "under_10_sec" -> ChunkOptimizer.PrunePreset.UNDER_10_SEC.ticks
                "1m", "under_1_min" -> ChunkOptimizer.PrunePreset.UNDER_1_MIN.ticks
                "5m", "under_5_min" -> ChunkOptimizer.PrunePreset.UNDER_5_MIN.ticks
                "15m", "under_15_min" -> ChunkOptimizer.PrunePreset.UNDER_15_MIN.ticks
                else -> return bad("Unknown preset '$presetRaw'. Use: uninhabited / 10s / 1m / 5m / 15m")
            }
        }
        val wm = WorldManager(termux)
        val worlds = withContext(Dispatchers.IO) { wm.listWorlds(core.dirName) }
        val activeName = withContext(Dispatchers.IO) { wm.readLevelName(core.dirName) }
        val requestedWorld = McpArgs.string(args, "world")?.trim()?.takeIf { it.isNotEmpty() } ?: activeName
        val allNames = worlds.map { it.name }.toSet()
        val worldDir = wm.worldDir(core.dirName, requestedWorld)
        if (!worldDir.isDirectory) {
            return bad("World directory not found: ${worldDir.absolutePath}")
        }
        val roots = Worlds.includeDimensions(worldDir, allNames)
        return runJob(args, "optimize_chunks:${core.dirName}:$requestedWorld:dry=$dryRun") { job ->
            job.log("Optimizing world '$requestedWorld' (dryRun=$dryRun, thresholdTicks=$thresholdTicks, roots=${roots.size})...")
            val lastPct = AtomicInteger(-10)
            val res = ChunkOptimizer.optimizeWorld(roots, thresholdTicks, dryRun = dryRun) { phase, pct ->
                if (pct / 10 != lastPct.get() / 10) {
                    lastPct.set(pct)
                    job.log("  $pct% $phase")
                }
            }
            "dryRun=$dryRun regions=${res.scannedRegions} deletedRegions=${res.deletedRegions} " +
                "chunks=${res.prunedChunks}/${res.scannedChunks} pruned, skipped=${res.skippedChunks}, " +
                "failedRegions=${res.failedRegions}, savedBytes=${res.savedBytes}"
        }
    }

    private suspend fun backupServer(args: JsonObject?): McpToolResult {
        val kind = McpArgs.string(args, "kind")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "world"
        if (kind != "world" && kind != "custom" && kind != "server") {
            return bad("Unknown backup kind '$kind'. Use: world, custom, or server")
        }
        if (!ExternalBackupStore.hasPermission(app) || !ExternalBackupStore.ensure()) {
            return bad("External backup directory unavailable (${ExternalBackupStore.rootDir.absolutePath}). Grant MANAGE_EXTERNAL_STORAGE if on Android 11+.")
        }
        val (config, core) = McpServers.resolve(repo, args)
        val customScopes = if (kind == "custom") {
            val rawScope = McpArgs.string(args, "scope")?.trim()?.takeIf { it.isNotEmpty() }
            if (rawScope != null) {
                parseBackupScopes(rawScope)
                    ?: return bad("Invalid scope '$rawScope'. Use comma-separated values from: " + BackupScopeItem.entries.joinToString(", ") { it.name })
            } else {
                config.backupScopeItems.ifEmpty { BackupScopeItem.DefaultCustom }
            }
        } else emptySet()
        return runJob(args, "backup_server:$kind:${core.dirName}") { job ->
            if (termux.isMcRunning() && config.backupSendSaveBeforeManual) {
                job.log("Server is running; flushing world via save-all before archiving...")
                runCatching { termux.sendSaveWorld(core.core) }
                delay(1200)
            }
            job.log("Creating external $kind backup for '${core.name}'...")
            val path = withContext(Dispatchers.IO) {
                when (kind) {
                    "server" -> backups.backupServerToExternal(core.dirName, core.core.displayName)
                    "custom" -> backups.backupCustomToExternal(core.dirName, customScopes, core.core.displayName)
                    else -> backups.backupWorldToExternal(core.dirName)
                }
            } ?: throw IllegalStateException("External backup failed or nothing to archive.")
            if (config.webDavEnabled) {
                WebDavBackupWorker.enqueueOneShot(app, config)
            }
            "backed up to $path (${File(path).length()} bytes)"
        }
    }

    private suspend fun syncWebDavBackup(args: JsonObject?): McpToolResult {
        val config = repo.currentConfig()
        if (config.webDavUrl.isBlank()) {
            return bad("WebDAV is not configured yet. Set the WebDAV URL and credentials in the app Backup screen first.")
        }
        if (!ExternalBackupStore.hasPermission(app)) {
            return bad("External storage permission not granted; cannot read local backup directory.")
        }
        val force = McpArgs.bool(args, "force") ?: true
        return runJob(args, "sync_webdav_backup") { job ->
            job.log("Syncing latest backup to configured WebDAV server...")
            val outcome = WebDavBackupSyncer.syncLatestBackup(
                context = app,
                config = config,
                backupManager = backups,
                force = force,
                notifyOnFailure = false,
                logSink = { job.log(it) }
            )
            if (!outcome.ok) {
                throw IllegalStateException(outcome.error ?: "WebDAV sync failed")
            }
            buildJsonObject {
                put("ok", true)
                put("uploadedFileName", outcome.uploadedFileName ?: "")
                put("prunedCount", outcome.prunedCount)
                put("skippedUnchanged", outcome.skippedUnchanged)
                put("skippedByInterval", outcome.skippedByInterval)
            }.toString()
        }
    }

    private suspend fun controlWebAdmin(args: JsonObject?): McpToolResult {
        val action = McpArgs.string(args, "action")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "status"
        if (action !in setOf("status", "start", "stop")) {
            return bad("Unknown action '$action'. Use: status, start, or stop")
        }
        val allowLanArg = McpArgs.bool(args, "allow_lan")
        val guestStatusArg = McpArgs.bool(args, "guest_status")
        if (action == "start") {
            repo.updateAndSaveConfigImmediate { cfg ->
                cfg.copy(
                    webAdminEnabled = true,
                    webAdminAllowLan = allowLanArg ?: cfg.webAdminAllowLan,
                    webAdminGuestStatusEnabled = guestStatusArg ?: cfg.webAdminGuestStatusEnabled
                )
            }
            delay(250)
            if (app.webAdminServerManager.isRunning.value) {
                startKeepAlive()
            }
        } else if (action == "stop") {
            repo.updateAndSaveConfigImmediate { cfg -> cfg.copy(webAdminEnabled = false) }
            runCatching { app.webAdminTunnelManager.stopAll() }
            delay(150)
        }
        val cfg = repo.currentConfig()
        val mgr = app.webAdminServerManager
        val tm = app.webAdminTunnelManager
        val frpStates = tm.frpStates.value
        val stunStates = tm.stunStates.value
        val json = buildJsonObject {
            put("action", action)
            put("enabled", cfg.webAdminEnabled)
            put("running", mgr.isRunning.value)
            put("port", cfg.webAdminPort)
            put("allowLan", cfg.webAdminAllowLan)
            put("guestStatusEnabled", cfg.webAdminGuestStatusEnabled)
            put("activeSessions", mgr.activeSessions.value.size)
            mgr.lastError.value?.let { put("lastError", it) }
            put("frpTunnels", buildJsonArray {
                cfg.webAdminFrpProfiles.forEach { p ->
                    val st = frpStates[p.id]
                    add(buildJsonObject {
                        put("id", p.id)
                        put("name", p.name)
                        put("status", st?.status?.name ?: "Stopped")
                        if (!st?.publicUrl.isNullOrBlank()) put("publicUrl", st!!.publicUrl)
                    })
                }
            })
            put("stunTunnels", buildJsonArray {
                cfg.webAdminStunProfiles.forEach { p ->
                    val st = stunStates[p.id]
                    add(buildJsonObject {
                        put("id", p.id)
                        put("name", p.name)
                        put("status", st?.status?.name ?: "Stopped")
                        if (!st?.publicUrl.isNullOrBlank()) put("publicUrl", st!!.publicUrl)
                    })
                }
            })
        }
        return McpToolResult("webAdmin running=${mgr.isRunning.value} port=${cfg.webAdminPort}\n$json")
    }

    private suspend fun getBdsStatus(args: JsonObject?): McpToolResult {
        app.bdsEnvironment.refresh()
        val env = app.bdsEnvironment.status.value
        val config = repo.currentConfig()
        val targetCore = if (config.installedCores.isNotEmpty()) {
            runCatching { McpServers.resolve(repo, args).second }.getOrNull()
        } else null
        val json = buildJsonObject {
            put("environment", buildJsonObject {
                put("installed", env.installed)
                put("upgradeRequired", env.upgradeRequired)
                put("installing", env.installing)
                put("stage", env.stage?.name ?: "")
                put("percent", env.percent)
                put("box64Version", env.box64Version ?: "")
                put("distroLabel", env.distroLabel ?: "")
                put("error", env.error?.name ?: "")
                put("rawDetail", env.rawDetail ?: "")
            })
            if (targetCore != null) {
                val dir = termux.serverDirFor(targetCore.dirName)
                val isBds = targetCore.core == ServerCore.Bds || BdsSupport.isBdsDir(dir)
                val launchCheck = if (isBds) BdsSupport.checkLaunch(dir, Build.SUPPORTED_ABIS.toList()) else null
                put("server", buildJsonObject {
                    put("name", targetCore.name)
                    put("dirName", targetCore.dirName)
                    put("isBds", isBds)
                    put("installedVersion", if (isBds) controller.bdsInstalledVersion(targetCore.dirName) ?: "" else "")
                    if (launchCheck != null) {
                        put("launchOk", launchCheck.ok)
                        put("launchMode", launchCheck.mode.name)
                        put("needsBox64", launchCheck.needsBox64)
                        put("arch", launchCheck.arch?.name ?: "")
                        put("reason", launchCheck.reason)
                    }
                })
            }
        }
        return McpToolResult("bdsEnv installed=${env.installed} upgradeRequired=${env.upgradeRequired}\n$json")
    }

    private suspend fun initBdsEnvironment(args: JsonObject?): McpToolResult {
        if (termux.isMcRunning()) return bad("Server is running; stop it before initializing the BDS environment.")
        return runJob(args, "init_bds_environment") { job ->
            job.log("Starting BDS glibc/box64 environment initialization...")
            app.bdsEnvironment.startInitialize()
            val deadline = System.currentTimeMillis() + 15 * 60_000L
            while (System.currentTimeMillis() < deadline) {
                delay(1_000)
                val st = app.bdsEnvironment.status.value
                if (!st.installing) {
                    if (st.installed) {
                        return@runJob "BDS environment ready (box64=${st.box64Version ?: "n/a"}, distro=${st.distroLabel ?: "n/a"})"
                    }
                    throw IllegalStateException("BDS init failed: error=${st.error} ${st.rawDetail ?: ""}".trim())
                }
            }
            throw IllegalStateException("Timed out waiting for BDS environment initialization")
        }
    }

    private suspend fun listBdsAddons(args: JsonObject?): McpToolResult {
        val (_, core) = McpServers.resolve(repo, args)
        val serverDir = termux.serverDirFor(core.dirName)
        if (core.core != ServerCore.Bds && !BdsSupport.isBdsDir(serverDir)) {
            return bad("'${core.name}' is not an official BDS server.")
        }
        val worldName = withContext(Dispatchers.IO) { WorldManager(termux).readLevelName(core.dirName) }
        val scan = withContext(Dispatchers.IO) {
            val builtin = BdsPacks.readBuiltinUuids(serverDir)
            BdsPacks.scan(serverDir, worldName, builtin)
        }
        val json = buildJsonObject {
            put("server", core.name)
            put("world", worldName)
            put("behaviorRegistryBroken", scan.behaviorRegistryBroken)
            put("resourceRegistryBroken", scan.resourceRegistryBroken)
            put("packs", buildJsonArray {
                scan.packs.forEach { p ->
                    add(buildJsonObject {
                        put("uuid", p.uuid)
                        put("name", p.name)
                        put("kind", p.kind.jsonName)
                        put("scope", p.scope.name)
                        put("version", p.versionText)
                        put("enabled", scan.isEnabled(p))
                        put("valid", p.valid)
                        put("problems", buildJsonArray { p.problems.forEach { add(JsonPrimitive(it)) } })
                        put("dirName", p.dirName)
                    })
                }
            })
            put("archives", buildJsonArray {
                scan.archives.forEach { a ->
                    add(buildJsonObject {
                        put("fileName", a.file.name)
                        put("kind", a.kind.jsonName)
                        put("scope", a.scope.name)
                    })
                }
            })
        }
        return McpToolResult("${core.name} ($worldName): ${scan.packs.size} pack(s), ${scan.archives.size} archive(s)\n$json")
    }

    private suspend fun toggleBdsAddon(args: JsonObject?): McpToolResult {
        if (termux.isMcRunning()) return bad("Server is running; stop it before toggling BDS addons.")
        val uuid = McpArgs.string(args, "uuid")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: uuid")
        val kindStr = McpArgs.string(args, "kind")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: kind (behavior or resource)")
        val enabled = McpArgs.bool(args, "enabled")
            ?: return bad("Missing required argument: enabled (true/false)")
        val kind = when (kindStr) {
            "behavior", "b" -> BdsPacks.Kind.BEHAVIOR
            "resource", "r" -> BdsPacks.Kind.RESOURCE
            else -> return bad("Unknown kind '$kindStr'. Use: behavior or resource")
        }
        val (_, core) = McpServers.resolve(repo, args)
        val serverDir = termux.serverDirFor(core.dirName)
        if (core.core != ServerCore.Bds && !BdsSupport.isBdsDir(serverDir)) {
            return bad("'${core.name}' is not an official BDS server.")
        }
        val wm = WorldManager(termux)
        val worldName = withContext(Dispatchers.IO) { wm.readLevelName(core.dirName) }
        val worldDir = wm.worldDir(core.dirName, worldName)
        val scan = withContext(Dispatchers.IO) {
            BdsPacks.scan(serverDir, worldName, BdsPacks.readBuiltinUuids(serverDir))
        }
        val pack = scan.packs.firstOrNull { it.kind == kind && it.uuid.equals(uuid, true) }
            ?: return bad("Pack uuid=$uuid kind=${kind.jsonName} not found in '${core.name}'.")
        val ok = withContext(Dispatchers.IO) {
            BdsPacks.setEnabled(worldDir, kind, BdsPacks.Entry(pack.uuid, pack.version), enabled)
        }
        return if (ok) {
            McpToolResult("${if (enabled) "Enabled" else "Disabled"} ${pack.name} (${pack.uuid}) for world '$worldName'.")
        } else {
            bad("Failed to update ${kind.registryName}; the registry JSON may be malformed.")
        }
    }

    private suspend fun runDiagnostics(args: JsonObject?): McpToolResult {
        val config = repo.currentConfig()
        val active = if (config.installedCores.isNotEmpty()) {
            runCatching { McpServers.resolve(repo, args).second }.getOrNull()
        } else null
        val checks = withContext(Dispatchers.IO) {
            val list = mutableListOf<Triple<String, String, String>>()
            val ready = termux.isReady()
            list += Triple("runtime", if (ready) "pass" else "failed", "bootstrapReady=$ready nativeShell=${termux.hasNativeShell()}")
            val (javaOk, javaDetail) = termux.javaRuntimeDiagnostic(config.selectedJavaVersion, config.selectedJavaVendor)
            list += Triple(
                "java",
                if (javaOk) "pass" else "failed",
                "${config.selectedJavaVendor.name}.${config.selectedJavaVersion.name}: $javaDetail"
            )
            if (config.selectedJavaVendor == JavaVendor.Proot) {
                val st = termux.prootContainerState(config.prootDistro)
                list += Triple("proot", if (st.shellUsable) "pass" else "failed", "${config.prootDistro.name} shellUsable=${st.shellUsable}")
            }
            val cmds = listOf("sh", "java", "proot", "frpc", "php").associateWith { termux.isCommandInstalled(it) }
            list += Triple("commands", if (cmds["sh"] == true) "pass" else "warning", cmds.entries.joinToString { "${it.key}=${it.value}" })
            app.bdsEnvironment.refresh()
            val bds = app.bdsEnvironment.status.value
            list += Triple("bds_env", if (bds.installed) "pass" else "info", "installed=${bds.installed} upgradeRequired=${bds.upgradeRequired}")
            if (active != null) {
                val dir = termux.serverDirFor(active.dirName)
                val entryOk = if (active.core == ServerCore.Bds) {
                    BdsSupport.checkLaunch(dir, Build.SUPPORTED_ABIS.toList()).ok
                } else dir.isDirectory
                list += Triple("server_entry", if (entryOk) "pass" else "failed", "${active.name} (${active.core.name}) dirExists=${dir.isDirectory}")
                val rawPort = readConfiguredProps(active)["server-port"]
                val port = ServerPort.resolve(rawPort, active.core, config.localPort)
                val reachable = if (active.core.isBedrock) probeBedrockUdp("127.0.0.1", port, 1200)
                else runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 1200) }; true }.getOrDefault(false)
                list += Triple("port", if (termux.isMcRunning() == reachable) "pass" else "warning", "port=$port running=${termux.isMcRunning()} reachable=$reachable")
            }
            val freeMb = runCatching { StatFs(termux.serversDir.absolutePath).availableBytes / MIB }.getOrDefault(-1L)
            list += Triple("storage", if (freeMb >= 200 || freeMb < 0) "pass" else "warning", "serversFreeMb=$freeMb")
            val latestCrash = CrashReportManager(termux).listCrashReports().maxByOrNull { it.createdTime }
            list += Triple("latest_crash", if (latestCrash == null) "pass" else "warning", latestCrash?.fileName ?: "none")
            list
        }
        val json = buildJsonObject {
            put("serverRunning", termux.isMcRunning())
            put("checks", buildJsonArray {
                checks.forEach { (id, status, detail) ->
                    add(buildJsonObject {
                        put("id", id)
                        put("status", status)
                        put("detail", detail)
                    })
                }
            })
        }
        return McpToolResult("diagnostics (${checks.size} checks)\n$json")
    }

    private suspend fun listCrashReports(args: JsonObject?): McpToolResult {
        val mgr = CrashReportManager(termux)
        val target = if (repo.currentConfig().installedCores.isNotEmpty()) {
            runCatching { McpServers.resolve(repo, args).second }.getOrNull()
        } else null
        val (appReports, nativeReports) = withContext(Dispatchers.IO) {
            mgr.listCrashReports() to (target?.let { mgr.listNativeCrashReports(it.dirName) } ?: emptyList())
        }
        val json = buildJsonObject {
            put("appReports", buildJsonArray {
                appReports.forEach { r ->
                    add(buildJsonObject {
                        put("fileName", r.fileName)
                        put("sizeText", r.sizeText)
                        put("createdTime", r.createdTime)
                        put("hasInsight", r.hasInsight)
                    })
                }
            })
            put("nativeReports", buildJsonArray {
                nativeReports.forEach { r ->
                    add(buildJsonObject {
                        put("fileName", r.fileName)
                        put("sizeText", r.sizeText)
                        put("createdTime", r.createdTime)
                    })
                }
            })
        }
        return McpToolResult("appReports=${appReports.size}, nativeReports=${nativeReports.size}\n$json")
    }

    private suspend fun readCrashReport(args: JsonObject?): McpToolResult {
        val fileName = McpArgs.string(args, "file_name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: file_name")
        if (fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) {
            return bad("file_name must be a plain filename without path separators.")
        }
        val source = McpArgs.string(args, "source")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "app"
        val maxBytes = (McpArgs.int(args, "max_bytes") ?: 262_144).coerceIn(1024, 524_288)
        val mgr = CrashReportManager(termux)
        val reports = when (source) {
            "app" -> withContext(Dispatchers.IO) { mgr.listCrashReports() }
            "native" -> {
                val (_, core) = McpServers.resolve(repo, args)
                withContext(Dispatchers.IO) { mgr.listNativeCrashReports(core.dirName) }
            }
            else -> return bad("Unknown source '$source'. Use: app or native")
        }
        val match = reports.firstOrNull { it.fileName == fileName }
            ?: return bad("Report '$fileName' not found in source=$source.")
        val file = File(match.path)
        if (!file.isFile) return bad("Report file missing on disk: ${file.absolutePath}")
        val text = withContext(Dispatchers.IO) {
            val total = file.length()
            file.inputStream().use { input ->
                val content = readAtMostText(input, maxBytes)
                if (total > maxBytes) "$content\n... [truncated; file=$total bytes]" else content
            }
        }
        return McpToolResult(text)
    }

    private fun getTunnelStatus(): McpToolResult {
        val cfg = repo.currentConfig()
        val tm = app.tunnelManager
        val frpStates = tm.frpProfileStates.value
        val playit = tm.playitState.value
        val stun = tm.stunState.value
        val stunDiag = tm.stunDiagnostics.value
        val easy = tm.easyTierState.value

        fun tunnelObj(s: com.mineserve.mobile.data.TunnelState) = buildJsonObject {
            put("status", s.status.name)
            put("isRunning", s.isRunning)
            put("publicUrl", s.publicUrl)
            put("activeConnections", s.activeConnections)
            put("totalUploadBytes", s.totalUploadBytes)
            put("totalDownloadBytes", s.totalDownloadBytes)
            put("statusMessage", s.statusMessage)
            put("errorMessage", s.errorMessage)
        }

        val json = buildJsonObject {
            put("activeFrpProfileId", cfg.activeFrpProfileId)
            put("frpProfiles", buildJsonArray {
                cfg.frpProfiles.forEach { p ->
                    val st = frpStates[p.id]
                    add(buildJsonObject {
                        put("id", p.id)
                        put("name", p.name)
                        put("kind", p.kind.name)
                        put("tunnelLabel", p.tunnelLabel)
                        put("running", st?.isRunning == true)
                        put("status", st?.status?.name ?: "Idle")
                        put("publicUrl", st?.publicUrl ?: "")
                        put("errorMessage", st?.errorMessage ?: "")
                    })
                }
            })
            put("frpAggregate", tunnelObj(tm.frpState.value))
            put("playit", buildJsonObject {
                put("status", playit.status.name)
                put("isRunning", playit.isRunning)
                put("publicUrl", playit.publicUrl)
                put("claimUrl", playit.claimUrl)
                put("errorMessage", playit.errorMessage)
            })
            put("stun", buildJsonObject {
                put("status", stun.status.name)
                put("isRunning", stun.isRunning)
                put("publicUrl", stun.publicUrl)
                put("natType", stunDiag.verdict.name)
                put("natMappingType", stunDiag.natType.name)
                put("upnpMapped", stunDiag.upnpMapped)
                put("reusePortActive", stunDiag.reusePortActive)
                put("httpKeepAliveActive", stunDiag.httpKeepAliveActive)
                put("portStable", stunDiag.portStable)
                put("addressChanges", stunDiag.addressChanges)
                put("errorMessage", stun.errorMessage)
            })
            put("easyTier", tunnelObj(easy))
        }
        return McpToolResult("frp=${tm.frpState.value.status.name} playit=${playit.status.name} stun=${stun.status.name} easyTier=${easy.status.name}\n$json")
    }

    private suspend fun controlTunnel(args: JsonObject?): McpToolResult {
        val action = McpArgs.string(args, "action")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: action (start or stop)")
        val lane = McpArgs.string(args, "lane")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: lane (frp / playit / stun / easytier / all)")
        if (action != "start" && action != "stop") return bad("Unknown action '$action'. Use: start or stop")

        val tm = app.tunnelManager
        if (action == "stop") {
            when (lane) {
                "all" -> tm.stop()
                "frp" -> {
                    val profileId = McpArgs.string(args, "profile_id")?.trim()?.takeIf { it.isNotEmpty() }
                    if (profileId != null) tm.stopFrpProfile(profileId) else tm.stopFrp()
                }
                "playit" -> tm.stopPlayit()
                "stun" -> tm.stopStun()
                "easytier" -> tm.stopEasyTier()
                else -> return bad("Unknown lane '$lane'. Use: frp, playit, stun, easytier, all")
            }
            return McpToolResult("Stopped tunnel lane '$lane'.")
        }

        // start
        val cfg0 = repo.currentConfig()
        val realPort = withContext(Dispatchers.IO) {
            val active = cfg0.installedCores.firstOrNull { it.name == cfg0.activeCoreName }
            if (active == null) cfg0.localPort
            else {
                val raw = readConfiguredProps(active)["server-port"]
                ServerPort.resolve(raw, active.core, cfg0.localPort)
            }
        }
        val effectiveCfg = cfg0.copy(localPort = realPort)
        val res = when (lane) {
            "frp" -> {
                val profileId = McpArgs.string(args, "profile_id")?.trim()?.takeIf { it.isNotEmpty() }
                val profile = if (profileId != null) {
                    cfg0.frpProfiles.firstOrNull { it.id == profileId }
                        ?: return bad("FRP profile '$profileId' not found.")
                } else {
                    FrpProfiles.active(cfg0) ?: return bad("No FRP profile configured.")
                }
                FrpProfiles.validationError(profile)?.let { return bad("FRP profile invalid: $it") }
                var runtimeCfg = FrpProfiles.applyTo(profile, effectiveCfg)
                if (runtimeCfg.tunnelType == TunnelType.Frp && runtimeCfg.frpConfigText.isNotBlank()) {
                    val aligned = FrpLocalTarget.align(
                        runtimeCfg.frpConfigText,
                        realPort,
                        preservePorts = setOf(cfg0.webAdminPort, cfg0.mcpPort)
                    )
                    runtimeCfg = runtimeCfg.copy(frpConfigText = aligned.text)
                }
                tm.startFrpProfile(profile, runtimeCfg)
            }
            "playit" -> tm.startPlayit(effectiveCfg.copy(tunnelType = TunnelType.Playit))
            "stun" -> tm.startStun(effectiveCfg.copy(tunnelType = TunnelType.Stun))
            "easytier" -> tm.startEasyTier(effectiveCfg.copy(tunnelType = TunnelType.EasyTier))
            else -> return bad("Cannot start lane '$lane'. Use: frp, playit, stun, easytier")
        }
        return res.fold(
            onSuccess = { McpToolResult("Started tunnel lane '$lane' (port=$realPort).") },
            onFailure = { e -> bad("Failed to start tunnel '$lane': ${e.message ?: "unknown error"}") }
        )
    }

    private fun listAutomationTasks(): McpToolResult {
        val tasks = repo.currentConfig().automationTasks
        val json = buildJsonObject {
            put("count", tasks.size)
            put("tasks", buildJsonArray {
                tasks.forEach { t ->
                    add(buildJsonObject {
                        put("id", t.id)
                        put("name", t.name)
                        put("enabled", t.enabled)
                        put("type", t.type.name)
                        put("frequency", t.frequency.name)
                        put("nextRunMs", t.nextRunMs)
                        put("lastRunMs", t.lastRunMs)
                        put("lastRunStatus", t.lastRunStatus.name)
                        put("lastRunMessage", t.lastRunMessage)
                        put("runCount", t.runCount)
                    })
                }
            })
        }
        return McpToolResult("automationTasks=${tasks.size}\n$json")
    }

    private suspend fun runAutomationTask(args: JsonObject?): McpToolResult {
        val taskId = McpArgs.string(args, "task_id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: task_id")
        if (repo.currentConfig().automationTasks.none { it.id == taskId }) {
            return bad("Automation task '$taskId' not found.")
        }
        return runJob(args, "run_automation_task:$taskId") { job ->
            job.log("Executing automation task $taskId...")
            AutomationRunner.runTaskNow(app, taskId)
            val updated = repo.currentConfig().automationTasks.firstOrNull { it.id == taskId }
            "task=$taskId status=${updated?.lastRunStatus?.name ?: "unknown"} message=${updated?.lastRunMessage ?: ""} (runCount=${updated?.runCount ?: 0})"
        }
    }

    private suspend fun toggleAutomationTask(args: JsonObject?): McpToolResult {
        val taskId = McpArgs.string(args, "task_id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: task_id")
        val enabled = McpArgs.bool(args, "enabled")
            ?: return bad("Missing required argument: enabled (true/false)")
        val existing = repo.currentConfig().automationTasks
        if (existing.none { it.id == taskId }) {
            return bad("Automation task '$taskId' not found.")
        }
        var nextTasks = emptyList<com.mineserve.mobile.data.AutomationTask>()
        repo.updateAndSaveConfigImmediate { cfg ->
            val toggled = cfg.automationTasks.map { t ->
                if (t.id == taskId) t.copy(enabled = enabled, nextRunMs = if (enabled) 0L else t.nextRunMs)
                else t
            }
            nextTasks = AutomationScheduler.withNextRunsAssigned(toggled)
            cfg.copy(automationTasks = nextTasks)
        }
        AutomationScheduler.register(app, nextTasks)
        return McpToolResult("Automation task '$taskId' enabled=$enabled.")
    }

    private suspend fun createWorld(args: JsonObject?): McpToolResult {
        val name = McpArgs.string(args, "name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: name")
        val seed = McpArgs.string(args, "seed")?.trim().orEmpty()
        val rawGen = McpArgs.string(args, "generator")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "normal"
        val (_, core) = McpServers.resolve(repo, args)
        if (termux.isMcRunningIn(core.dirName)) {
            return bad("Server '${core.name}' is running; stop it before creating a world.")
        }
        val wm = WorldManager(termux)
        val failure = withContext(Dispatchers.IO) {
            if (wm.isJavaLayout(core.dirName)) {
                val levelType = JavaWorldGen.LevelType.fromId(rawGen)
                    ?: return@withContext WorldManager.CreateFailure.BadName to "Unknown Java generator '$rawGen'. Use: normal, flat, large_biomes, amplified, single_biome"
                wm.createJavaWorld(core.dirName, name, seed, levelType) to null
            } else {
                val gen = when (rawGen) {
                    "normal", "default" -> BdsWorldGen.Generator.NORMAL
                    "flat" -> BdsWorldGen.Generator.FLAT
                    "void" -> BdsWorldGen.Generator.VOID
                    else -> return@withContext WorldManager.CreateFailure.BadName to "Unknown Bedrock generator '$rawGen'. Use: normal, flat, void"
                }
                wm.createBedrockWorld(core.dirName, name, seed, gen) to null
            }
        }
        val (err, customMsg) = failure
        if (customMsg != null) return bad(customMsg)
        if (err != null) return bad("Failed to create world '$name' in '${core.name}': ${err.name}")
        return McpToolResult("Created and activated world '${Worlds.sanitize(name)}' (generator=$rawGen, seed=${seed.ifEmpty { "random" }}) in '${core.name}'.")
    }

    private suspend fun deleteWorld(args: JsonObject?): McpToolResult {
        val worldName = McpArgs.string(args, "world")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: world")
        val backupFirst = McpArgs.bool(args, "backup_first") ?: true
        val (_, core) = McpServers.resolve(repo, args)
        requireConfirm(args, "permanently delete/reset world '$worldName' in '${core.name}'")?.let { return it }
        if (termux.isMcRunningIn(core.dirName)) {
            return bad("Server '${core.name}' is running; stop it before deleting a world.")
        }
        val wm = WorldManager(termux)
        val res = wm.resetWorld(core.dirName, worldName, backupFirst = backupFirst)
        if (res.backupFailed) {
            return bad("Pre-deletion backup failed for '$worldName'; deletion aborted and no files were removed.")
        }
        if (!res.success) {
            return bad("World '$worldName' not found or could not be deleted in '${core.name}'.")
        }
        val backupNote = res.backupPath?.let { " Backup saved to: $it." } ?: ""
        return McpToolResult("Deleted world '$worldName' (${res.removedDirs} directory/directories removed) in '${core.name}'.$backupNote")
    }

    private suspend fun listBdsVersions(args: JsonObject?): McpToolResult {
        val channelArg = McpArgs.string(args, "channel")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "all"
        val limit = (McpArgs.int(args, "limit") ?: 25).coerceIn(1, 100)
        val forceRefresh = McpArgs.bool(args, "force_refresh") == true
        val catalog = BdsVersionCatalogLoader.load(app, force = forceRefresh).getOrElse {
            return bad("Failed to load BDS version catalog: ${it.message ?: it.javaClass.simpleName}")
        }
        val entries = when (channelArg) {
            "stable" -> catalog.byChannel(BdsChannel.Stable)
            "preview" -> catalog.byChannel(BdsChannel.Preview)
            "all" -> catalog.entries
            else -> return bad("Unknown channel '$channelArg'. Use: all, stable, preview")
        }.take(limit)
        val installedVer = runCatching {
            val (_, core) = McpServers.resolve(repo, args)
            val dir = termux.serverDirFor(core.dirName)
            if (core.core == ServerCore.Bds || BdsSupport.isBdsDir(dir)) {
                BdsUpdater(termux, repo).installedVersion(dir) ?: core.version
            } else null
        }.getOrNull()
        val json = buildJsonObject {
            installedVer?.let { put("currentInstalledVersion", it) }
            put("fromCache", catalog.fromCache)
            put("totalAvailable", catalog.entries.size)
            catalog.latest(BdsChannel.Stable)?.let { put("latestStable", it.version) }
            catalog.latest(BdsChannel.Preview)?.let { put("latestPreview", it.version) }
            put("versions", buildJsonArray {
                entries.forEach { e ->
                    add(buildJsonObject {
                        put("version", e.version)
                        put("channel", e.channel.name.lowercase(Locale.ROOT))
                        put("strictDigest", e.strictDigest)
                        put("source", e.source.name)
                    })
                }
            })
        }
        return McpToolResult("BDS versions (showing ${entries.size}/${catalog.entries.size})\n$json")
    }

    private suspend fun updateBdsCore(args: JsonObject?): McpToolResult {
        val rawVersion = McpArgs.string(args, "version")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: version (see list_bds_versions)")
        val (_, core) = McpServers.resolve(repo, args)
        val serverDir = termux.serverDirFor(core.dirName)
        if (core.core != ServerCore.Bds && !BdsSupport.isBdsDir(serverDir)) {
            return bad("'${core.name}' is not an official BDS server.")
        }
        requireConfirm(args, "replace BDS core of '${core.name}' with version '$rawVersion'")?.let { return it }
        if (termux.isMcRunningIn(core.dirName)) {
            return bad("Server '${core.name}' is running; stop it before updating the BDS core.")
        }
        return runJob(args, "update_bds_core:${core.name}:$rawVersion") { job ->
            job.log("Loading BDS version catalog...")
            val catalog = BdsVersionCatalogLoader.load(app, force = false).getOrThrow()
            val targetBase = when (rawVersion.lowercase(Locale.ROOT)) {
                "latest", "latest_stable" -> catalog.latest(BdsChannel.Stable)
                "latest_preview" -> catalog.latest(BdsChannel.Preview)
                else -> catalog.find(rawVersion)
            } ?: throw IllegalArgumentException("BDS version '$rawVersion' not found in catalog.")
            val resolved = BdsVersionCatalogLoader.resolve(app, targetBase.version).getOrDefault(targetBase)
            val updater = BdsUpdater(termux, repo)
            val currentVer = updater.installedVersion(serverDir) ?: core.version
            val result = updater.update(
                dirName = core.dirName,
                currentVersion = currentVer,
                target = resolved,
                digests = BdsDigestStore(app)
            ) { ev ->
                val pct = ev.progress?.let { " ${(it * 100).toInt()}%" }.orEmpty()
                job.log("[${ev.phase.name}$pct] ${ev.message}")
            }
            "Updated '${core.name}' BDS core to ${result.version} (backup=${result.backupPath}, integrity=${result.integrity})."
        }
    }

    private fun getFtpStatus(): McpToolResult {
        val prefs = app.getSharedPreferences(FTP_PREFS, Context.MODE_PRIVATE)
        val port = prefs.getInt("port", 2121)
        val anonymous = prefs.getBoolean("anonymous", false)
        val writable = prefs.getBoolean("writable", true)
        val username = prefs.getString("username", "mc") ?: "mc"
        val json = buildJsonObject {
            put("running", FtpServerManager.isRunning)
            put("port", port)
            put("anonymous", anonymous)
            put("writable", writable)
            put("username", if (anonymous) "anonymous" else username)
            put("rootDir", termux.serversDir.absolutePath)
        }
        return McpToolResult("ftp running=${FtpServerManager.isRunning} port=$port writable=$writable\n$json")
    }

    private suspend fun controlFtp(args: JsonObject?): McpToolResult {
        val action = McpArgs.string(args, "action")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: action (start or stop)")
        if (action == "stop") {
            withContext(Dispatchers.IO) { FtpServerManager.stop() }
            return McpToolResult("FTP server stopped.")
        }
        if (action != "start") return bad("Unknown action '$action'. Use: start or stop")
        if (FtpServerManager.isRunning) {
            return McpToolResult("FTP server is already running.")
        }
        val prefs = app.getSharedPreferences(FTP_PREFS, Context.MODE_PRIVATE)
        val port = (McpArgs.int(args, "port") ?: prefs.getInt("port", 2121)).coerceIn(1024, 65535)
        val writable = McpArgs.bool(args, "writable") ?: prefs.getBoolean("writable", true)
        val anonymous = McpArgs.bool(args, "anonymous") ?: prefs.getBoolean("anonymous", false)
        val username = McpArgs.string(args, "username") ?: (prefs.getString("username", "mc") ?: "mc")
        val password = McpArgs.string(args, "password") ?: (prefs.getString("password", "") ?: "")
        val ipv6 = McpArgs.bool(args, "ipv6") ?: true
        if (!anonymous && username.isBlank()) {
            return bad("Non-anonymous FTP requires a non-empty username.")
        }
        prefs.edit()
            .putInt("port", port)
            .putBoolean("writable", writable)
            .putBoolean("anonymous", anonymous)
            .putString("username", username)
            .apply()
        return withContext(Dispatchers.IO) {
            runCatching {
                FtpServerManager.start(
                    rootDir = termux.serversDir.absolutePath,
                    port = port,
                    username = if (anonymous) "" else username,
                    password = password,
                    writable = writable,
                    ipv6Enabled = ipv6
                )
                McpToolResult("FTP server started on port $port (root=${termux.serversDir.absolutePath}, writable=$writable, anonymous=$anonymous).")
            }.getOrElse { e ->
                bad("Failed to start FTP server: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private suspend fun createAutomationTask(args: JsonObject?): McpToolResult {
        val name = McpArgs.string(args, "name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: name")
        val rawType = McpArgs.string(args, "type")?.trim()
        val type = AutomationTaskType.entries.firstOrNull { it.name.equals(rawType, true) }
            ?: return bad("Invalid type '$rawType'. Use one of: " + AutomationTaskType.entries.joinToString(", ") { it.name })
        val rawTrigger = McpArgs.string(args, "trigger_type")?.trim()
        val triggerType = if (rawTrigger.isNullOrEmpty()) AutomationTriggerType.Schedule
        else AutomationTriggerType.entries.firstOrNull { it.name.equals(rawTrigger, true) }
            ?: return bad("Invalid trigger_type '$rawTrigger'. Use one of: " + AutomationTriggerType.entries.joinToString(", ") { it.name })
        val rawFreq = McpArgs.string(args, "frequency")?.trim()
        val frequency = if (rawFreq.isNullOrEmpty()) AutomationFrequency.Interval
        else AutomationFrequency.entries.firstOrNull { it.name.equals(rawFreq, true) }
            ?: return bad("Invalid frequency '$rawFreq'. Use one of: " + AutomationFrequency.entries.joinToString(", ") { it.name })
        val rawCond = McpArgs.string(args, "server_condition")?.trim()
        val condition = if (rawCond.isNullOrEmpty()) AutomationServerCondition.Any
        else AutomationServerCondition.entries.firstOrNull { it.name.equals(rawCond, true) }
            ?: return bad("Invalid server_condition '$rawCond'. Use one of: " + AutomationServerCondition.entries.joinToString(", ") { it.name })

        val intervalMinutes = (McpArgs.int(args, "interval_minutes") ?: 360).coerceIn(1, 10080)
        val hour = (McpArgs.int(args, "hour") ?: 4).coerceIn(0, 23)
        val minute = (McpArgs.int(args, "minute") ?: 0).coerceIn(0, 59)
        val dayInterval = (McpArgs.int(args, "day_interval") ?: 1).coerceIn(1, 365)
        val daysOfWeek = McpArgs.string(args, "days_of_week")
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull()?.takeIf { d -> d in 1..7 } }
            ?.distinct()
            .orEmpty()
        val cron = McpArgs.string(args, "cron")?.trim().orEmpty()
        if (triggerType == AutomationTriggerType.Schedule && frequency == AutomationFrequency.CustomCron) {
            if (CronExpression.parse(cron) == null) {
                return bad("Invalid 5-field cron expression: '$cron'")
            }
        }
        val command = McpArgs.string(args, "command") ?: ""
        val retentionCount = (McpArgs.int(args, "retention_count") ?: 5).coerceIn(0, 100)
        val thermalMinLevel = (McpArgs.int(args, "thermal_min_level") ?: 2).coerceIn(2, 4)
        val enabled = McpArgs.bool(args, "enabled") ?: true

        val newTask = AutomationTask(
            name = name,
            enabled = enabled,
            type = type,
            triggerType = triggerType,
            frequency = frequency,
            intervalMinutes = intervalMinutes,
            hour = hour,
            minute = minute,
            dayInterval = dayInterval,
            daysOfWeek = daysOfWeek,
            cron = cron,
            command = command,
            retentionCount = retentionCount,
            thermalMinLevel = thermalMinLevel,
            serverCondition = condition
        )
        var nextTasks = emptyList<AutomationTask>()
        repo.updateAndSaveConfigImmediate { cfg ->
            nextTasks = AutomationScheduler.withNextRunsAssigned(cfg.automationTasks + newTask)
            cfg.copy(automationTasks = nextTasks)
        }
        AutomationScheduler.register(app, nextTasks)
        val saved = nextTasks.firstOrNull { it.id == newTask.id } ?: newTask
        return McpToolResult("Created automation task '${saved.name}' (id=${saved.id}, type=${saved.type.name}, trigger=${saved.triggerType.name}, enabled=${saved.enabled}).")
    }

    private suspend fun updateAutomationTask(args: JsonObject?): McpToolResult {
        val taskId = McpArgs.string(args, "task_id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: task_id")
        val existing = repo.currentConfig().automationTasks.firstOrNull { it.id == taskId }
            ?: return bad("Automation task '$taskId' not found.")

        val newName = McpArgs.string(args, "name")?.trim()?.takeIf { it.isNotEmpty() } ?: existing.name
        val newType = McpArgs.string(args, "type")?.trim()?.let { raw ->
            AutomationTaskType.entries.firstOrNull { it.name.equals(raw, true) }
                ?: return bad("Invalid type '$raw'.")
        } ?: existing.type
        val newTrigger = McpArgs.string(args, "trigger_type")?.trim()?.let { raw ->
            AutomationTriggerType.entries.firstOrNull { it.name.equals(raw, true) }
                ?: return bad("Invalid trigger_type '$raw'.")
        } ?: existing.triggerType
        val newFreq = McpArgs.string(args, "frequency")?.trim()?.let { raw ->
            AutomationFrequency.entries.firstOrNull { it.name.equals(raw, true) }
                ?: return bad("Invalid frequency '$raw'.")
        } ?: existing.frequency
        val newCond = McpArgs.string(args, "server_condition")?.trim()?.let { raw ->
            AutomationServerCondition.entries.firstOrNull { it.name.equals(raw, true) }
                ?: return bad("Invalid server_condition '$raw'.")
        } ?: existing.serverCondition
        val newCron = McpArgs.string(args, "cron")?.trim() ?: existing.cron
        if (newTrigger == AutomationTriggerType.Schedule && newFreq == AutomationFrequency.CustomCron) {
            if (CronExpression.parse(newCron) == null) return bad("Invalid 5-field cron expression: '$newCron'")
        }
        val newDays = McpArgs.string(args, "days_of_week")?.let { raw ->
            raw.split(',').mapNotNull { it.trim().toIntOrNull()?.takeIf { d -> d in 1..7 } }.distinct()
        } ?: existing.daysOfWeek

        val updatedTask = existing.copy(
            name = newName,
            type = newType,
            triggerType = newTrigger,
            frequency = newFreq,
            intervalMinutes = (McpArgs.int(args, "interval_minutes") ?: existing.intervalMinutes).coerceIn(1, 10080),
            hour = (McpArgs.int(args, "hour") ?: existing.hour).coerceIn(0, 23),
            minute = (McpArgs.int(args, "minute") ?: existing.minute).coerceIn(0, 59),
            dayInterval = (McpArgs.int(args, "day_interval") ?: existing.dayInterval).coerceIn(1, 365),
            daysOfWeek = newDays,
            cron = newCron,
            command = McpArgs.string(args, "command") ?: existing.command,
            retentionCount = (McpArgs.int(args, "retention_count") ?: existing.retentionCount).coerceIn(0, 100),
            thermalMinLevel = (McpArgs.int(args, "thermal_min_level") ?: existing.thermalMinLevel).coerceIn(2, 4),
            serverCondition = newCond,
            enabled = McpArgs.bool(args, "enabled") ?: existing.enabled,
            nextRunMs = 0L
        )
        var nextTasks = emptyList<AutomationTask>()
        repo.updateAndSaveConfigImmediate { cfg ->
            val mapped = cfg.automationTasks.map { if (it.id == taskId) updatedTask else it }
            nextTasks = AutomationScheduler.withNextRunsAssigned(mapped)
            cfg.copy(automationTasks = nextTasks)
        }
        AutomationScheduler.register(app, nextTasks)
        return McpToolResult("Updated automation task '${updatedTask.name}' (id=$taskId, enabled=${updatedTask.enabled}).")
    }

    private suspend fun deleteAutomationTask(args: JsonObject?): McpToolResult {
        val taskId = McpArgs.string(args, "task_id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return bad("Missing required argument: task_id")
        val target = repo.currentConfig().automationTasks.firstOrNull { it.id == taskId }
            ?: return bad("Automation task '$taskId' not found.")
        requireConfirm(args, "delete automation task '${target.name}' (id=$taskId)")?.let { return it }
        var nextTasks = emptyList<AutomationTask>()
        repo.updateAndSaveConfigImmediate { cfg ->
            nextTasks = AutomationScheduler.withNextRunsAssigned(cfg.automationTasks.filterNot { it.id == taskId })
            cfg.copy(automationTasks = nextTasks)
        }
        AutomationScheduler.register(app, nextTasks)
        return McpToolResult("Deleted automation task '${target.name}' (id=$taskId). Remaining: ${nextTasks.size}.")
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    private fun parseBackupScopes(raw: String): Set<BackupScopeItem>? {
        val tokens = raw.split(',', ';', '|').map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val out = linkedSetOf<BackupScopeItem>()
        for (token in tokens) {
            val match = BackupScopeItem.entries.firstOrNull {
                it.name.equals(token, true) || it.displayName == token || (token.length == 1 && it.code.equals(token[0], true))
            } ?: return null
            out += match
        }
        return out
    }

    private fun parseProotDistro(raw: String?): ProotDistro? {
        val needle = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return ProotDistro.entries.firstOrNull {
            it.name.equals(needle, true) || it.dirName.equals(needle, true) || it.displayName.equals(needle, true)
        }
    }

    /**
     * 解析 Java 来源；缺省用 [default]（当前所选来源）。
     */
    private fun parseJavaVendor(raw: JsonObject?, default: JavaVendor = JavaVendor.Termux): JavaVendor? {
        val needle = McpArgs.string(raw, "vendor")?.trim()?.takeIf { it.isNotEmpty() } ?: return default
        return JavaVendor.entries.firstOrNull {
            it.name.equals(needle, true) || it.logName.equals(needle, true)
        }
    }

    private fun parseJavaVersion(
        raw: String?,
        vendor: JavaVendor? = JavaVendor.Termux,
        distro: ProotDistro? = null
    ): JavaVersion? {
        val needle = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val upper = needle.uppercase(Locale.ROOT)
        val digits = needle.filter { it.isDigit() }
        val pool = when {
            vendor == null -> JavaVersion.entries
            distro != null -> vendor.availableVersions(distro)
            else -> vendor.versions
        }
        return pool.firstOrNull { it.name.equals(needle, true) }
            ?: pool.firstOrNull { it.name.uppercase(Locale.ROOT) == upper }
            ?: pool.firstOrNull { digits.isNotEmpty() && it.name.filter { ch -> ch.isDigit() } == digits }
    }

    private fun parsePhpVersion(raw: String?): PhpVersion? {
        val needle = raw?.trim().orEmpty()
        if (needle.isEmpty()) return PhpVersion.Default
        return PhpVersion.entries.firstOrNull { it.name.equals(needle, true) || it.displayName.equals(needle, true) }
    }

    private fun parseCore(raw: String?): ServerCore? {
        val needle = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return ServerCore.entries
            .filter { it != ServerCore.Unknown }
            .firstOrNull { it.name.equals(needle, true) || it.displayName.equals(needle, true) }
    }

    private fun coreNames(): String =
        ServerCore.entries.filter { it != ServerCore.Unknown }.joinToString(", ") { it.name }

    private fun readAtMostText(stream: InputStream, limit: Int): String {
        val out = java.io.ByteArrayOutputStream(minOf(limit, 4096))
        val buf = ByteArray(2048)
        stream.use { input ->
            var remaining = limit
            while (remaining > 0) {
                val n = input.read(buf, 0, minOf(buf.size, remaining))
                if (n <= 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    /** 取活动服务器的核心类型（repair 时用来判断是否需要字体运行库） */
    private fun McConfig.activeCoresOrNull(): ServerCore? =
        installedCores.firstOrNull { it.name == activeCoreName }?.core

    companion object {
        private const val FTP_PREFS = "ftp_prefs"
        private const val MIB = 1024L * 1024L

        private const val JOB_GRACE_MS = 1500L
        private const val JOB_POLL_MS = 250L
        private const val DEFAULT_JOB_LOG_LINES = 60

        private val APT_PACKAGE_RE = Regex("^[A-Za-z0-9][A-Za-z0-9+._-]{0,63}$")

        private val HTTP_METHODS = listOf("GET", "HEAD", "POST", "PUT", "DELETE", "OPTIONS")

        private val SERVER_CONDITIONS = listOf("ready", "running", "stopped", "failed")

        private const val DEFAULT_READY_SETTLE_MS = 2000
        private const val MAX_READY_SETTLE_MS = 15_000

        private val SETTLE_CONDITIONS = setOf("ready", "running")

        private val REPAIR_TARGETS_TOUCHING_ROOTFS = setOf(
            "auto", "refresh", "jvm", "truststore", "bootstrap"
        )

        private val REPAIR_TARGETS = listOf(
            "auto", "refresh", "jvm", "truststore", "fonts", "bootstrap"
        )

        private val SELF_LOCKOUT_KEYS = listOf("mcpEnabled", "mcpPort", "mcpAllowLan", "mcpToken")

        private val SENSITIVE_CREDENTIAL_KEYS = listOf(
            "webDavUrl", "webDavUsername", "webDavPassword", "webAdminPin", "webAdminPinRevision"
        )

        private val WRITABLE_CONFIG_KEYS = listOf(
            "localPort", "maxHeapMb", "mobileJvmOptimizationsEnabled", "autoRestartOnCrash",
            "selectedJavaVendor", "selectedJavaVersion", "prootDistro", "selectedPhpVersion",
            "runtimeKind", "jvmFlavor", "autoBackupIntervalMin", "autoBackupType", "backupScopeItems", "maxSnapshots", "stopAutoBackup",
            "webDavScheduleMode", "webDavSyncIntervalMinutes", "webDavDailyHour", "webDavDailyMinute", "webDavKeepCount", "webDavWifiOnly",
            "webAdminGuestStatusEnabled",
            "standbyAutoWakeEnabled", "downloadMirror", "aptMirror",
            "keepWifiLock", "keepCpuWakelock", "keepScreenOnWhileRunning",
            "keepStatusOverlay", "skipStartupProgress", "advancedCustomCommandEnabled", "advancedCustomCommand"
        )
    }
}
