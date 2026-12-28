package com.mineserve.mobile.server

import android.util.Log
import com.mineserve.mobile.data.BackupScopeItem
import com.mineserve.mobile.data.FileOps
import com.mineserve.mobile.runtime.TermuxRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 备份管理器：列出 / 创建 / 恢复 / 删除世界快照。
 *
 * 快照存放于 /home/snapshots/world_yyyyMMdd_HHmmss.zip，
 * 世界目录位于 /home/servers/{dirName}/world/。
 *
 * 恢复流程：停止服务器 → 备份当前 world（重命名为 world.bak.<ts>）
 *           → 删除 world → 解压快照到 world 目录。
 */
class BackupManager(private val termux: TermuxRuntime?) {

    enum class BackupKind { World, Server, Custom }
    enum class BackupOrigin(val label: String) { Manual("手动"), Automatic("自动") }

    data class ExternalBackupInfo(
        val kind: BackupKind,
        val origin: BackupOrigin?,
        val dirName: String?,
        val coreTag: String?,
        val createdTime: Long,
        val scopeItems: Set<BackupScopeItem> = when (kind) {
            BackupKind.World -> setOf(BackupScopeItem.Worlds)
            BackupKind.Server -> BackupScopeItem.entries.toSet()
            BackupKind.Custom -> emptySet()
        }
    )

    data class ScopePreviewItem(
        val item: BackupScopeItem,
        val matchedEntries: List<String>
    ) {
        val exists: Boolean get() = matchedEntries.isNotEmpty()
    }

    data class ScopePreview(
        val items: Map<BackupScopeItem, ScopePreviewItem>,
        val totalMatchedTopLevel: Int
    )

    /** 快照信息数据类 */
    data class SnapshotInfo(
        val name: String,           // 文件名（不含路径）
        val path: String,           // 完整路径
        val sizeBytes: Long,        // 文件大小
        val sizeText: String,       // 友好显示（如 "12.3 MB"）
        val createdTime: Long,      // 时间戳
        val createdText: String     // 友好显示（如 "2026-07-28 15:30"）
    )

    private val snapshotDir: File get() = File(requireNotNull(termux).installer.rootDir, "home/snapshots")

    private val TAG = "BackupManager"

    private fun worldDir(dirName: String): File =
        File(requireNotNull(termux).serverDirFor(dirName), "world")

    /**
     * 需要备份 / 还原的世界目录列表。
     *
     * **BDS 的世界在 `worlds/<level-name>`，不是 Java 版的 `world/`。**
     * 旧实现只认 `world` / `world_nether` / `world_the_end`，基岩服上
     * 「备份世界」永远找不到存档 → 恒定失败（真机实测）。
     */
    private fun worldBackupTargets(dir: File): List<File> = when {
        BdsSupport.isBdsDir(dir) -> listOf(File(dir, BdsSupport.WORLDS_DIR))
        PowerNukkitXLayout.isPowerNukkitX(dir) -> PowerNukkitXLayout.worldDirectories(dir)
        else -> {
            val names = linkedSetOf("world", "world_nether", "world_the_end")
            customJavaLevelName(dir)?.let { lvl ->
                names += lvl
                names += "${lvl}_nether"
                names += "${lvl}_the_end"
            }
            names.map { File(dir, it) }
        }
    }

    /** 与 [worldBackupTargets] 对应，只取目录名（还原时按同名前缀判断） */
    internal fun worldTargetNames(dir: File): List<String> =
        worldBackupTargets(dir).map { it.name }

    /** 列出所有快照，按时间倒序（最新在前） */
    fun listSnapshots(): List<SnapshotInfo> {
        val dir = snapshotDir.apply { mkdirs() }
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".zip") }
            ?: return emptyList()
        val parser = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        return files.map { f ->
            val (ts, tsText) = parseSnapshotTime(f.name, parser)
            SnapshotInfo(
                name = f.name,
                path = f.absolutePath,
                sizeBytes = f.length(),
                sizeText = formatSize(f.length()),
                createdTime = ts,
                createdText = tsText
            )
        }.sortedByDescending { it.createdTime }
    }

    /** 从文件名 world_yyyyMMdd_HHmmss.zip 解析时间戳与友好文本 */
    private fun parseSnapshotTime(
        fileName: String,
        parser: SimpleDateFormat
    ): Pair<Long, String> {
        val base = fileName.removeSuffix(".zip")
        val prefix = "world_"
        if (!base.startsWith(prefix)) return 0L to "--"
        val tsStr = base.substring(prefix.length)
        return try {
            val date = parser.parse(tsStr) ?: return 0L to "--"
            val outFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            date.time to outFmt.format(date)
        } catch (e: Exception) {
            0L to "--"
        }
    }

    /** 新建世界备份统一写入公共备份目录；私有快照目录仅用于兼容旧文件。 */
    fun createSnapshot(dirName: String): String? = backupWorldToExternal(dirName, BackupOrigin.Manual)

    // ── 外部备份（/storage/emulated/0/世界与服务器的备份/） ─────────────

    private fun serverDir(dirName: String): File =
        requireNotNull(termux).serverDirFor(dirName)

    private fun ts(): String = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())

    private fun safeSegment(value: String): String =
        value.replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), "_").trim().ifBlank { "unknown" }

    private fun backupName(
        kind: BackupKind,
        dirName: String,
        coreTag: String? = null,
        origin: BackupOrigin,
        scopeItems: Set<BackupScopeItem> = emptySet()
    ): String {
        val prefix = when (kind) {
            BackupKind.World -> "world"
            BackupKind.Server -> "server"
            BackupKind.Custom -> "custom"
        }
        val fields = mutableListOf(prefix, safeSegment(dirName), ts())
        if (kind == BackupKind.Server || kind == BackupKind.Custom) {
            fields += safeSegment(coreTag ?: "Unknown")
        }
        if (kind == BackupKind.Custom) {
            fields += BackupScopeItem.toCodes(scopeItems).ifBlank { "W" }
        }
        fields += origin.label
        return fields.joinToString("_") + ".zip"
    }

    /** 判断顶层条目是否为需排除的日志、锁文件或临时备份目录。 */
    private fun isExcludedTopLevel(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower == "logs" ||
            lower == "crash-reports" ||
            lower == "server.lock" ||
            lower == "session.lock" ||
            lower == ".addon-backups" ||
            lower == ".restore-trash" ||
            lower == MANIFEST_ENTRY ||
            ".bak." in lower
    }

    /** 判断相对路径（任意层级）是否为不应打包的日志/锁文件/临时文件。 */
    private fun isExcludedRelativePath(relStr: String): Boolean {
        val norm = relStr.replace('\\', '/')
        return norm == "logs" || norm.startsWith("logs/") ||
            norm == "crash-reports" || norm.startsWith("crash-reports/") ||
            norm == ".addon-backups" || norm.startsWith(".addon-backups/") ||
            norm == "server.lock" || norm == "session.lock" ||
            norm.endsWith("/server.lock") || norm.endsWith("/session.lock") ||
            norm == MANIFEST_ENTRY
    }

    /** 读取 server.properties 中的自定义 level-name（若存在）。 */
    private fun customJavaLevelName(dir: File): String? {
        val props = File(dir, "server.properties")
        if (!props.isFile) return null
        return runCatching {
            props.useLines { lines ->
                lines.map { it.trim() }
                    .firstOrNull { !it.startsWith("#") && it.startsWith("level-name=") }
                    ?.substringAfter('=')
                    ?.trim()
                    ?.takeIf { it.isNotBlank() && '/' !in it && '\\' !in it && ".." !in it }
            }
        }.getOrNull()
    }

    /** 将服务器目录下的顶层条目按 [BackupScopeItem] 精确归类，供预览与自定义打包共用。 */
    internal fun classifyTopLevelEntries(dir: File): Map<BackupScopeItem, List<File>> {
        val buckets = BackupScopeItem.entries.associateWith { mutableListOf<File>() }
        if (!dir.isDirectory) return buckets
        val children = dir.listFiles()?.sortedBy { it.name.lowercase(Locale.US) } ?: return buckets

        val worldNames = buildSet {
            worldTargetNames(dir).forEach { add(it.lowercase(Locale.US)) }
            customJavaLevelName(dir)?.let { lvl ->
                val l = lvl.lowercase(Locale.US)
                add(l)
                add("${l}_nether")
                add("${l}_the_end")
            }
        }

        for (child in children) {
            val name = child.name
            if (isExcludedTopLevel(name)) continue
            val lower = name.lowercase(Locale.US)
            val bucket = when {
                child.isDirectory && lower in worldNames -> BackupScopeItem.Worlds
                (child.isDirectory && lower == "config") || (child.isFile && lower in CONFIG_ROOT_FILES) ->
                    BackupScopeItem.Configs
                child.isDirectory && lower in ADDON_ROOT_DIRS ->
                    BackupScopeItem.Addons
                (child.isDirectory && lower in CORE_ROOT_DIRS) ||
                    (child.isFile && (lower in CORE_ROOT_FILES || lower.endsWith(".jar") || lower.endsWith(".phar") || lower.startsWith("bedrock_server"))) ->
                    BackupScopeItem.Core
                else -> BackupScopeItem.OtherFiles
            }
            buckets.getValue(bucket).add(child)
        }
        return buckets
    }

    /** 扫描当前核心目录，返回每个备份范围项实际匹配到的顶层文件/目录，便于备份前确认。 */
    fun inspectScopeEntries(dirName: String): ScopePreview =
        inspectScopeEntriesInDir(serverDir(dirName))

    internal fun inspectScopeEntriesInDir(dir: File): ScopePreview {
        val classified = classifyTopLevelEntries(dir)
        val previewItems = BackupScopeItem.entries.associateWith { item ->
            val names = classified[item].orEmpty().map { f ->
                if (f.isDirectory) "${f.name}/" else f.name
            }
            ScopePreviewItem(item = item, matchedEntries = names)
        }
        val total = classified.values.sumOf { it.size }
        return ScopePreview(items = previewItems, totalMatchedTopLevel = total)
    }

    /** 将选定的顶层文件/目录集合打包为 zip，并写入 `.minexa-backup-manifest.json`。 */
    internal fun zipSelectedScopeInDir(
        dir: File,
        scopes: Set<BackupScopeItem>,
        out: File
    ): Boolean {
        if (!dir.isDirectory || scopes.isEmpty()) return false
        val classified = classifyTopLevelEntries(dir)
        val selectedTopLevel = scopes.flatMap { classified[it].orEmpty() }.distinctBy { it.name }
        if (selectedTopLevel.isEmpty()) return false
        val tmpOut = File(out.parentFile, ".${out.name}.tmp")
        return try {
            out.parentFile?.mkdirs()
            if (tmpOut.exists()) tmpOut.delete()
            ZipOutputStream(FileOutputStream(tmpOut)).use { zos ->
                // 写入清单，便于识别与审计局部备份包含的精确顶层条目
                val manifest = buildJsonObject {
                    put("version", 1)
                    put("scopes", buildJsonArray {
                        BackupScopeItem.entries.filter { it in scopes }.forEach { add(JsonPrimitive(it.name)) }
                    })
                    put("entries", buildJsonArray {
                        selectedTopLevel.forEach { add(JsonPrimitive(it.name)) }
                    })
                }.toString()
                zos.putNextEntry(ZipEntry(MANIFEST_ENTRY))
                zos.write(manifest.toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                selectedTopLevel.forEach { top ->
                    if (top.isDirectory) {
                        top.walkTopDown().forEach { f ->
                            val relStr = f.relativeTo(dir).path.replace(File.separatorChar, '/')
                            if (relStr.isEmpty() || isExcludedRelativePath(relStr)) return@forEach
                            if (f.isDirectory) {
                                zos.putNextEntry(ZipEntry("$relStr/"))
                                zos.closeEntry()
                            } else {
                                zos.putNextEntry(ZipEntry(relStr))
                                FileInputStream(f).use { it.copyTo(zos) }
                                zos.closeEntry()
                            }
                        }
                    } else if (top.isFile) {
                        val relStr = top.name
                        if (!isExcludedRelativePath(relStr)) {
                            zos.putNextEntry(ZipEntry(relStr))
                            FileInputStream(top).use { it.copyTo(zos) }
                            zos.closeEntry()
                        }
                    }
                }
            }
            finalizeAtomicZip(tmpOut, out)
        } catch (e: Exception) {
            Log.w(TAG, "zipSelectedScopeInDir 失败: ${e.message}")
            tmpOut.delete()
            false
        }
    }

    /**
     * 按自定义范围备份至外部备份目录：
     * - 仅勾选 [BackupScopeItem.Worlds] → 沿用 `world_...zip` 兼容格式；
     * - 全选 5 项 → 沿用 `server_...zip` 兼容格式；
     * - 其余组合 → `custom_{dir}_{ts}_{core}_{scopeCodes}_{手动|自动}.zip`。
     */
    fun backupCustomToExternal(
        dirName: String,
        scopes: Set<BackupScopeItem>,
        coreTag: String? = null,
        origin: BackupOrigin = BackupOrigin.Manual,
        maxAutomaticBackups: Int = 0
    ): String? {
        if (scopes.isEmpty()) return null
        if (scopes == setOf(BackupScopeItem.Worlds)) {
            return backupWorldToExternal(dirName, origin, maxAutomaticBackups)
        }
        if (scopes.containsAll(BackupScopeItem.entries)) {
            return backupServerToExternal(dirName, coreTag, origin, maxAutomaticBackups)
        }
        if (!ExternalBackupStore.ensure()) return null
        val dir = serverDir(dirName)
        if (!dir.isDirectory) return null
        val out = File(
            ExternalBackupStore.rootDir,
            backupName(BackupKind.Custom, dirName, coreTag, origin, scopes)
        )
        return if (zipSelectedScopeInDir(dir, scopes, out)) {
            cleanupAutomaticBackups(dirName, BackupKind.Custom, maxAutomaticBackups, origin)
            out.absolutePath
        } else {
            null
        }
    }

    /** 将临时打包产物原子重命名为最终 zip，避免中途异常留下半截坏包。 */
    private fun finalizeAtomicZip(tmpOut: File, out: File): Boolean {
        if (!tmpOut.isFile || tmpOut.length() <= 0L) {
            tmpOut.delete()
            return false
        }
        if (out.exists()) out.delete()
        if (tmpOut.renameTo(out)) {
            return out.isFile && out.length() > 0L
        }
        return try {
            tmpOut.copyTo(out, overwrite = true)
            tmpOut.delete()
            out.isFile && out.length() > 0L
        } catch (_: Exception) {
            tmpOut.delete()
            out.delete()
            false
        }
    }

    /** 打包目录列表到 zip（保留顶层目录名，排除 session.lock / server.lock，跳过空相对路径避免双斜杠） */
    private fun zipDirs(dirs: List<File>, out: File): Boolean {
        val tmpOut = File(out.parentFile, ".${out.name}.tmp")
        return try {
            out.parentFile?.mkdirs()
            if (tmpOut.exists()) tmpOut.delete()
            ZipOutputStream(FileOutputStream(tmpOut)).use { zos ->
                dirs.forEach { dir ->
                    if (!dir.isDirectory) return@forEach
                    dir.walkTopDown().forEach { f ->
                        val relStr = f.relativeTo(dir).path.replace(File.separatorChar, '/')
                        val entryPath = if (relStr.isEmpty()) dir.name else "${dir.name}/$relStr"
                        if (isExcludedRelativePath(entryPath)) return@forEach
                        if (f.isDirectory) {
                            zos.putNextEntry(ZipEntry("$entryPath/"))
                            zos.closeEntry()
                        } else {
                            zos.putNextEntry(ZipEntry(entryPath))
                            FileInputStream(f).use { it.copyTo(zos) }
                            zos.closeEntry()
                        }
                    }
                }
            }
            finalizeAtomicZip(tmpOut, out)
        } catch (e: Exception) {
            Log.w(TAG, "zipDirs 失败: ${e.message}")
            tmpOut.delete()
            false
        }
    }

    /** 打包整个目录到 zip（统一排除 logs/、crash-reports/、.addon-backups/、.bak.*、锁文件与根空条目） */
    private fun zipDirFiltered(dir: File, out: File): Boolean {
        val tmpOut = File(out.parentFile, ".${out.name}.tmp")
        return try {
            out.parentFile?.mkdirs()
            if (tmpOut.exists()) tmpOut.delete()
            ZipOutputStream(FileOutputStream(tmpOut)).use { zos ->
                dir.walkTopDown().onEnter { sub ->
                    if (sub == dir) return@onEnter true
                    val relDir = sub.relativeTo(dir).path.replace(File.separatorChar, '/')
                    val topSeg = relDir.substringBefore('/')
                    !isExcludedTopLevel(topSeg) && !isExcludedRelativePath(relDir)
                }.forEach { f ->
                    val relStr = f.relativeTo(dir).path.replace(File.separatorChar, '/')
                    if (relStr.isEmpty()) return@forEach
                    val topSeg = relStr.substringBefore('/')
                    if (isExcludedTopLevel(topSeg) || isExcludedRelativePath(relStr)) return@forEach
                    if (f.isDirectory) {
                        zos.putNextEntry(ZipEntry("$relStr/"))
                        zos.closeEntry()
                    } else {
                        zos.putNextEntry(ZipEntry(relStr))
                        FileInputStream(f).use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            }
            finalizeAtomicZip(tmpOut, out)
        } catch (e: Exception) {
            Log.w(TAG, "zipDirFiltered 失败: ${e.message}")
            tmpOut.delete()
            false
        }
    }

    /** 外部备份整个世界（Java: world + world_nether + world_the_end；BDS: worlds/）。 */
    fun backupWorldToExternal(
        dirName: String,
        origin: BackupOrigin = BackupOrigin.Manual,
        maxAutomaticBackups: Int = 0
    ): String? {
        if (!ExternalBackupStore.ensure()) return null
        val dir = serverDir(dirName)
        val worlds = worldBackupTargets(dir)
        if (!worlds.any { it.isDirectory }) return null
        val out = File(ExternalBackupStore.rootDir, backupName(BackupKind.World, dirName, origin = origin))
        return if (zipDirs(worlds, out)) {
            cleanupAutomaticBackups(dirName, BackupKind.World, maxAutomaticBackups, origin)
            out.absolutePath
        } else null
    }

    /**
     * 外部备份整个服务器目录（world + 核心 jar + 配置 + 插件，排除 logs/session.lock）。
     * 文件名 server_{dir}_{ts}__{core}.zip（__ 后置核心类型，便于还原时识别核心；
     * 旧格式无 __ 段兼容）。
     */
    fun backupServerToExternal(
        dirName: String,
        coreTag: String? = null,
        origin: BackupOrigin = BackupOrigin.Manual,
        maxAutomaticBackups: Int = 0
    ): String? {
        if (!ExternalBackupStore.ensure()) return null
        val dir = serverDir(dirName)
        if (!dir.isDirectory) return null
        val out = File(ExternalBackupStore.rootDir, backupName(BackupKind.Server, dirName, coreTag, origin))
        return if (zipDirFiltered(dir, out)) {
            cleanupAutomaticBackups(dirName, BackupKind.Server, maxAutomaticBackups, origin)
            out.absolutePath
        } else null
    }

    /**
     * BDS 更新前的专用备份：只打包**用户数据面**，不含 265MB 的 `bedrock_server`。
     *
     * 为什么不复用 [backupServerToExternal]：那个会把整个服务器目录（含核心本体）
     * 压进 zip，BDS 的核心是 265MB 单文件，压完仍有近百兆 —— 每次升级都多一份，
     * 而升级流程本身已经把旧核心保留成 `bedrock_server.old-<版本>`，核心不需要再备份一份。
     *
     * 备份范围（更新会碰到的都在内）：
     *  - `worlds/`：基岩版世界存档（官方安装包里**没有**这一项，但必须备份，
     *    否则将来官方一旦带上就会出事）；
     *  - `server.properties` / `allowlist.json` / `permissions.json`：
     *    玩家设置、白名单、权限；
     *  - `behavior_packs/` / `resource_packs/` / `config/`：用户装的行为包、
     *    资源包与改过的引擎配置（官方包里也有同名项，更新会覆盖）。
     *
     * 条目名一律写成**相对服务器目录的路径**（`worlds/xxx`、`server.properties`），
     * 这样还原时直接按同名路径解压回去即可，不需要额外映射。
     *
     * @return 备份 zip 的绝对路径；目录不存在或打包失败返回 null（调用方必须中止更新）
     */
    fun backupBdsBeforeUpdate(dirName: String, fromVersion: String?): String? {
        val dir = serverDir(dirName)
        if (!dir.isDirectory) return null
        // coreTag 里带 bds-update 前缀：备份列表里一眼能看出这份是升级前自动生成的，
        // 也让它与「整服备份」共用同一套文件名解析（parseServerZipInfo 按 __ 分段）。
        val tag = "bds-update-" + (fromVersion?.takeIf { it.isNotBlank() } ?: "unknown")
        val name = backupName(BackupKind.Server, dirName, tag, BackupOrigin.Automatic)
        // 没有「所有文件访问」权限时外部备份目录不可写：退回应用私有目录，
        // 而不是让「更新核心」这个功能直接不可用（备份存在私有目录同样能救回数据，
        // 完整路径会写进日志）。
        val out = if (ExternalBackupStore.ensure()) {
            File(ExternalBackupStore.rootDir, name)
        } else {
            File(requireNotNull(termux).installer.rootDir, "bds-backup").apply { mkdirs() }.let { File(it, name) }
        }
        return if (zipBdsUserData(dir, out)) out.absolutePath else null
    }

    /** 更新前备份的内容清单：目录按整棵子树打包，文件按单文件打包 */
    private val BDS_UPDATE_BACKUP_DIRS = listOf("worlds", "behavior_packs", "resource_packs", "config")

    private val BDS_UPDATE_BACKUP_FILES = listOf(
        "server.properties",
        "allowlist.json",
        "permissions.json",
        "valid_known_packs.json"
    )

    private fun zipBdsUserData(dir: File, out: File): Boolean = try {
        java.util.zip.ZipOutputStream(FileOutputStream(out)).use { zos ->
            BDS_UPDATE_BACKUP_DIRS.forEach { name ->
                val root = File(dir, name)
                if (!root.isDirectory) return@forEach
                root.walkTopDown().forEach { f ->
                    val rel = f.relativeTo(dir).path.replace(File.separatorChar, '/')
                    if (f.isDirectory) {
                        zos.putNextEntry(java.util.zip.ZipEntry("$rel/"))
                        zos.closeEntry()
                    } else {
                        zos.putNextEntry(java.util.zip.ZipEntry(rel))
                        FileInputStream(f).use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            }
            BDS_UPDATE_BACKUP_FILES.forEach { name ->
                val f = File(dir, name)
                if (!f.isFile) return@forEach
                zos.putNextEntry(java.util.zip.ZipEntry(name))
                FileInputStream(f).use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        out.exists() && out.length() > 0
    } catch (e: Exception) {
        Log.w(TAG, "BDS 更新前备份失败: ${e.message}")
        out.delete()
        false
    }

    /** 停止当前运行中的服务器（若在运行） */
    private suspend fun stopServerIfRunning() {
        val rt = termux ?: return
        if (rt.isMcRunning()) {
            rt.sendCommand("stop")
            var waited = 0
            while (rt.isMcRunning() && waited < 10_000) { delay(500); waited += 500 }
            if (rt.isMcRunning()) rt.stopMc()
        }
    }

    /** 从外部 zip 还原世界（zip 内为 world/… 或 worlds/… 前缀） */
    suspend fun restoreWorldFromExternal(file: File, dirName: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!file.exists()) return@withContext false
            // 与 restoreServerFromExternal / restoreSnapshot 保持一致：先在原世界未动的前提下整包校验。
            // 缺了这一步，坏 zip 或半截下载会先把旧世界挪走甚至删掉，再解压失败——
            // 用户看到「还原失败」，数据却已经没了。
            if (!validateZipFile(file)) {
                Log.w(TAG, "restoreWorldFromExternal: ${file.name} 校验未通过，已拒绝还原（原世界未改动）")
                return@withContext false
            }
            stopServerIfRunning()
            val serverDir = serverDir(dirName)
            val dims = worldTargetNames(serverDir)
            // 备份旧 world。rename 失败时**不能**直接 deleteRecursively：
            // 那等于在没能保留副本的情况下主动毁掉用户唯一的世界。
            // 退化为「复制成 .bak 再删」，复制也不成功就中止还原，原世界保持原样。
            val backedUp = mutableListOf<Pair<File, File>>()
            for (dim in dims) {
                val d = File(serverDir, dim)
                if (!FileOps.existsNoFollow(d)) continue
                val bak = File(serverDir, "$dim.bak.${ts()}")
                if (d.renameTo(bak)) {
                    backedUp += d to bak
                } else if (runCatching { d.copyRecursively(bak, overwrite = true) }.getOrDefault(false)) {
                    if (!FileOps.deleteRecursively(d)) {
                        Log.w(TAG, "restoreWorldFromExternal: $dim 已复制备份但原目录删除失败，继续还原")
                    }
                    backedUp += d to bak
                } else {
                    Log.e(TAG, "restoreWorldFromExternal: 无法备份 $dim，已中止还原（原世界保持不变）")
                    backedUp.forEach { (original, oldBak) -> restoreBackupEntry(original, oldBak) }
                    return@withContext false
                }
            }
            val extract = runCatching { extractZipToDir(file, serverDir) }
            val hasWorld = dims.any { dim ->
                val d = File(serverDir, dim)
                d.isDirectory && d.listFiles()?.isNotEmpty() == true
            }
            if (extract.isFailure || !hasWorld) {
                // 解压失败、或解出来的根本不是世界：回滚到备份，不留空壳服务端目录。
                Log.e(TAG, "restoreWorldFromExternal: 解压失败或内容不是世界，正在回滚", extract.exceptionOrNull())
                dims.forEach { FileOps.deleteRecursively(File(serverDir, it)) }
                backedUp.forEach { (original, bak) -> restoreBackupEntry(original, bak) }
                return@withContext false
            }
            // 解压成功并确认世界完整后清理临时 .bak.<ts>，避免目录持续膨胀
            backedUp.forEach { (_, bak) -> runCatching { FileOps.deleteRecursively(bak) } }
            true
        } catch (e: Exception) {
            Log.e(TAG, "restoreWorldFromExternal: ${e.message}", e)
            false
        }
    }

    /**
     * 从外部 zip 还原整个服务器（zip 内为服务器目录相对路径）。
     * @param overwrite true 时覆盖同名目录，false 时目标存在则失败（用于重名检测）
     *
     * 覆盖时的顺序是「先校验 → 解压到暂存目录 → 再换入」，**全程不先删原目录**：
     *
     * 旧实现是 `target.deleteRecursively()` 之后直接对着 target 解压。zip 损坏、
     * 半截下载、解压中途异常，任何一种都会让原目录已经不存在、也无法回滚，
     * 用户只看到一句「还原失败」——数据实际已经没了。这个是不可逆的，
     * 而 zip 恰恰是「本来就可能有问题」的东西（用户从别处拷来的）。
     */
    suspend fun restoreServerFromExternal(file: File, targetDirName: String, overwrite: Boolean): Boolean = withContext(Dispatchers.IO) {
        // 暂存目录无论成败都要清掉，别在 rootDir/tmp 里留垃圾。
        var staging: File? = null
        try {
            if (!file.exists()) return@withContext false

            // ① 先整包校验（全条目 CRC 读一遍）。这一步在动原目录之前，失败就原样返回。
            if (!validateZipFile(file)) {
                Log.w(TAG, "restoreServerFromExternal: ${file.name} 校验未通过，已拒绝还原（原目录未改动）")
                return@withContext false
            }

            stopServerIfRunning()

            val target = serverDir(targetDirName)
            if (target.exists() && !overwrite) return@withContext false

            // ② 解压到独立暂存目录。放在 rootDir/tmp 下而不是 servers/ 旁边——
            //    servers/ 的子目录会被当作服务器实例全量列出来（McViewModel 按 isDirectory 枚举）。
            val stageDir = File(requireNotNull(termux).installer.rootDir, "tmp/restore-${System.currentTimeMillis()}")
            staging = stageDir
            stageDir.mkdirs()
            try {
                extractZipToDir(file, stageDir)
            } catch (e: Exception) {
                Log.e(TAG, "restoreServerFromExternal: 解压失败: ${e.message}", e)
                return@withContext false // 原目录一步都没动过
            }

            // ③ 换入。先把旧目录改名暂离，失败就整体放弃。
            //
            // **暂离目录必须和 target 同卷**：原来放在 rootDir/tmp（= /data/data/…/files/home/tmp，
            // 应用私有分区），/storage/emulated/0 与 /data 是两个文件系统，
            // renameTo 一定失败（EXDEV）→ 每次都走「无法暂离，已中止覆盖」，
            // 用户看到的却是对话框关掉、什么都没发生（真机实测 2026-11-14）。
            // 放在 Minecraftserver 的**上一级**（同一卷）既能成功 rename，
            // 又不会被「按子目录枚举服务器」扫成一台假服务器。
            var rollback: File? = null
            if (target.exists()) {
                val trashDir = File(requireNotNull(termux).serversDir.parentFile, ".restore-trash")
                    .apply { mkdirs() }
                val old = File(trashDir, "${target.name}-${System.currentTimeMillis()}")
                if (!target.renameTo(old)) {
                    Log.e(TAG, "restoreServerFromExternal: 无法暂离 ${target.name}，已中止覆盖（原目录未改动）")
                    return@withContext false
                }
                rollback = old
            }
            // 暂存目录在 /data，目标在 /storage —— 跨卷只能"复制"，不能 rename。
            val moved = runCatching { stageDir.copyRecursively(target, overwrite = true) }
                .getOrDefault(false)
            if (!moved) {
                Log.e(TAG, "restoreServerFromExternal: 复制到 ${target.name} 失败，正在回滚")
                target.deleteRecursively()
                rollback?.let {
                    if (it.renameTo(target)) Log.i(TAG, "已回滚到还原前状态")
                    else Log.e(TAG, "回滚失败，旧目录仍保留在 ${it.absolutePath}")
                }
                return@withContext false
            }
            rollback?.deleteRecursively()
            true
        } catch (e: Exception) {
            Log.e(TAG, "restoreServerFromExternal failed: ${e.message}", e)
            false
        } finally {
            runCatching { staging?.deleteRecursively() }
        }
    }

    /**
     * 局部安全合并还原（用于自定义范围备份 `custom_...zip`）。
     *
     * 只备份并覆盖 zip 中实际包含的顶层文件/目录，**绝不触碰未包含在本次备份范围中的文件或目录**
     * （例如只备份了配置+模组，还原时不会误删现有的 world/ 或 server.jar）；解压异常时自动回滚。
     */
    suspend fun restoreCustomFromExternal(file: File, dirName: String): Boolean = withContext(Dispatchers.IO) {
        if (!file.exists() || !validateZipFile(file)) {
            Log.w(TAG, "restoreCustomFromExternal: ${file.name} 校验未通过，已拒绝还原")
            return@withContext false
        }
        stopServerIfRunning()
        restoreCustomFromZip(file, serverDir(dirName))
    }

    internal fun restoreCustomFromZip(file: File, serverDir: File): Boolean {
        if (!file.exists() || !validateZipFile(file)) return false
        serverDir.mkdirs()
        val topLevelTargets = runCatching {
            ZipFile(file).use { zip ->
                val names = linkedSetOf<String>()
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val raw = entries.nextElement().name.removePrefix("./").trimStart('/')
                    if (raw.isEmpty() || raw == MANIFEST_ENTRY) continue
                    val seg = raw.substringBefore('/')
                    if (seg.isNotBlank() && seg != "." && seg != "..") {
                        names += seg
                    }
                }
                names.toList()
            }
        }.getOrElse { return false }

        if (topLevelTargets.isEmpty()) return false

        val stamp = ts()
        val backedUp = mutableListOf<Pair<File, File>>()
        for (name in topLevelTargets) {
            val target = File(serverDir, name)
            if (!FileOps.existsNoFollow(target)) continue
            val bak = File(serverDir, "$name.bak.$stamp")
            val moved = target.renameTo(bak) ||
                (runCatching { target.copyRecursively(bak, overwrite = true) }.getOrDefault(false) &&
                    FileOps.deleteRecursively(target))
            if (moved) {
                backedUp += target to bak
            } else {
                Log.e(TAG, "restoreCustomFromZip: 无法备份 $name，正在回滚")
                backedUp.forEach { (orig, oldBak) -> restoreBackupEntry(orig, oldBak) }
                return false
            }
        }

        val extracted = runCatching {
            extractZipToDir(file, serverDir, skipEntries = setOf(MANIFEST_ENTRY))
        }
        if (extracted.isFailure) {
            Log.e(TAG, "restoreCustomFromZip: 解压失败，正在回滚", extracted.exceptionOrNull())
            topLevelTargets.forEach { FileOps.deleteRecursively(File(serverDir, it)) }
            backedUp.forEach { (orig, oldBak) -> restoreBackupEntry(orig, oldBak) }
            return false
        }
        // 解压成功后清理临时 .bak.<ts>，避免反复局部还原导致服务器目录持续膨胀
        backedUp.forEach { (_, bak) -> runCatching { FileOps.deleteRecursively(bak) } }
        return true
    }

    private fun restoreBackupEntry(orig: File, oldBak: File) {
        if (!FileOps.existsNoFollow(oldBak)) return
        if (!oldBak.renameTo(orig)) {
            runCatching {
                if (oldBak.copyRecursively(orig, overwrite = true)) {
                    FileOps.deleteRecursively(oldBak)
                }
            }
        }
    }

    /** 解析新旧外部备份命名；无法识别的导入 ZIP 延续旧行为，按服务器备份处理。 */
    fun parseExternalBackup(name: String, modifiedTime: Long = 0L): ExternalBackupInfo {
        val base = name.removeSuffix(".zip")
        val customMatch = NEW_CUSTOM_BACKUP.matchEntire(base)
        if (customMatch != null) {
            val timestamp = parseTime(customMatch.groupValues[2], NEW_TIME) ?: modifiedTime
            val scopes = BackupScopeItem.fromCodes(customMatch.groupValues[4])
            return ExternalBackupInfo(
                kind = BackupKind.Custom,
                dirName = customMatch.groupValues[1],
                coreTag = customMatch.groupValues[3].ifBlank { null },
                origin = if (customMatch.groupValues[5] == BackupOrigin.Automatic.label) BackupOrigin.Automatic else BackupOrigin.Manual,
                createdTime = timestamp,
                scopeItems = scopes
            )
        }

        val newMatch = NEW_BACKUP.matchEntire(base)
        if (newMatch != null) {
            val kind = if (newMatch.groupValues[1] == "world") BackupKind.World else BackupKind.Server
            val timestamp = parseTime(newMatch.groupValues[3], NEW_TIME) ?: modifiedTime
            return ExternalBackupInfo(
                kind = kind,
                dirName = newMatch.groupValues[2],
                coreTag = newMatch.groupValues[4].ifBlank { null },
                origin = if (newMatch.groupValues[5] == BackupOrigin.Automatic.label) BackupOrigin.Automatic else BackupOrigin.Manual,
                createdTime = timestamp
            )
        }

        val legacyWorld = LEGACY_WORLD.matchEntire(base)
        if (legacyWorld != null) {
            return ExternalBackupInfo(
                kind = BackupKind.World,
                origin = null,
                dirName = legacyWorld.groupValues[1].ifBlank { null },
                coreTag = null,
                createdTime = parseTime(legacyWorld.groupValues[2], LEGACY_TIME) ?: modifiedTime
            )
        }

        val legacyServer = LEGACY_SERVER.matchEntire(base)
        if (legacyServer != null) {
            return ExternalBackupInfo(
                kind = BackupKind.Server,
                origin = null,
                dirName = legacyServer.groupValues[1].ifBlank { "default" },
                coreTag = legacyServer.groupValues[3].ifBlank { null },
                createdTime = parseTime(legacyServer.groupValues[2], LEGACY_TIME) ?: modifiedTime
            )
        }
        return ExternalBackupInfo(BackupKind.Server, null, "default", null, modifiedTime)
    }

    /** 兼容新旧服务器命名，目录名含下划线时通过时间字段定位，不再按 split 推测。 */
    fun parseServerZipInfo(name: String): Pair<String, String?> {
        val info = parseExternalBackup(name)
        return (info.dirName ?: "default") to info.coreTag
    }

    private fun cleanupAutomaticBackups(
        dirName: String,
        kind: BackupKind,
        keepCount: Int,
        origin: BackupOrigin
    ) {
        if (origin != BackupOrigin.Automatic || keepCount <= 0) return
        val safeDir = safeSegment(dirName)
        val files = ExternalBackupStore.listBackups().map { file -> file to parseExternalBackup(file.name, file.lastModified()) }
            .filter { (_, info) ->
                info.kind == kind && info.origin == BackupOrigin.Automatic && info.dirName == safeDir
            }
            .sortedByDescending { (_, info) -> info.createdTime }
        files.drop(keepCount).forEach { (file, _) -> file.delete() }
    }

    /** 删除外部备份文件 */
    fun deleteExternalBackup(name: String): Boolean {
        val f = File(ExternalBackupStore.rootDir, name)
        return f.exists() && f.isFile && f.delete()
    }

    /** 重命名外部备份文件（仅改名，须保留 .zip 后缀；目标重名时返回 false） */
    fun renameExternalBackup(oldName: String, newName: String): Boolean {
        val trimmed = newName.trim()
        if (trimmed.isBlank() || !trimmed.endsWith(".zip", ignoreCase = true)) return false
        val safeNew = safeSegment(trimmed)
        val src = File(ExternalBackupStore.rootDir, oldName)
        val dst = File(ExternalBackupStore.rootDir, safeNew)
        if (!src.exists() || !src.isFile || dst.exists()) return false
        return src.renameTo(dst)
    }

    /** 校验 zip 完整性：遍历全部条目并读取数据（触发 CRC 校验），损坏返回 false */
    fun validateZip(name: String): Boolean =
        validateZipFile(File(ExternalBackupStore.rootDir, name))

    /**
     * 同 [validateZip]，但直接针对文件对象。
     *
     * 还原流程需要在**动原目录之前**校验来源 zip，而那时手上只有 `File`（可能来自 SAF 临时拷贝，
     * 不一定在 ExternalBackupStore.rootDir 里）。
     */
    fun validateZipFile(file: File): Boolean {
        if (!file.exists() || !file.isFile) return false
        return try {
            java.util.zip.ZipFile(file).use { zip ->
                val entries = zip.entries()
                var count = 0
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (!entry.isDirectory) {
                        zip.getInputStream(entry).use { input ->
                            val buf = ByteArray(64 * 1024)
                            while (input.read(buf) >= 0) {
                                // 读取以触发 CRC 校验
                            }
                        }
                    }
                    count++
                    if (count > 200_000) break // 防御性上限
                }
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * 恢复快照：
     * 1. 若 MC 在运行，发送 stop 命令并轮询等待退出（最多 10s），超时则强制停止
     * 2. 备份当前三维度目录（优先 rename，失败退化为「复制成 .bak 再删」，都不行就中止）
     * 3. 解压快照到 serverDir
     * 4. 解压失败则把 .bak 换回来（回滚）
     */
    suspend fun restoreSnapshot(snapshotName: String, dirName: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val snapshotFile = File(snapshotDir, snapshotName)
            if (!snapshotFile.exists() || !snapshotFile.isFile) return@withContext false
            // 还原前先整包 CRC 校验：失败必须在这里就返回，因为下一步就是挪走当前世界。
            if (!validateZipFile(snapshotFile)) {
                Log.e(TAG, "restoreSnapshot: 快照 CRC 校验未通过，已中止还原: $snapshotName")
                return@withContext false
            }

            // 1. 停止服务器（如果在运行）
            stopServerIfRunning()

            val serverDir = serverDir(dirName)
            val dims = worldTargetNames(serverDir)

            // 2. 备份当前三维度目录（优先重命名为 *.bak.<timestamp>）
            //
            //    与 restoreWorldFromExternal 用同一套约定：**rename 失败时绝不能直接
            //    deleteRecursively** —— 那等于在没能保留副本的情况下主动毁掉用户唯一的
            //    世界。公共存储是 FUSE，rename 在跨挂载点 / 目录被占用 / 权限抖动时
            //    都会返回 false。这里退化为「复制成 .bak 再删」，复制也不成功就中止
            //    还原并回滚已处理的部分，原世界保持原样。
            val backedUp = mutableListOf<Pair<File, File>>() // 原目录 to 备份副本
            for (dim in dims) {
                val dimDir = File(serverDir, dim)
                if (!FileOps.existsNoFollow(dimDir)) continue
                val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val backup = File(serverDir, "$dim.bak.$ts")
                if (dimDir.renameTo(backup)) {
                    backedUp += dimDir to backup
                } else if (runCatching { dimDir.copyRecursively(backup, overwrite = true) }.getOrDefault(false)) {
                    if (!FileOps.deleteRecursively(dimDir)) {
                        Log.w(TAG, "restoreSnapshot: $dim 已复制备份但原目录删除失败，继续还原")
                    }
                    backedUp += dimDir to backup
                } else {
                    Log.e(TAG, "restoreSnapshot: 无法备份 $dim，已中止还原（原世界保持不变）")
                    backedUp.forEach { (orig, bak) ->
                        if (!bak.renameTo(orig)) {
                            Log.e(TAG, "restoreSnapshot: 回滚失败，备份仍保留在 ${bak.absolutePath}")
                        }
                    }
                    return@withContext false
                }
            }

            // 3. 解压快照到 serverDir（zip 条目带 world/ 前缀，恢复三维度目录）
            val extracted = runCatching { extractZipToDir(snapshotFile, serverDir) }
            if (extracted.isFailure) {
                // 解压没成功就必须把备份换回来，否则用户的世界只剩一堆 .bak 目录、
                // 界面上又看不到（不认 .bak），等于永久丢失。
                Log.e(TAG, "restoreSnapshot: 解压失败，正在回滚到还原前状态", extracted.exceptionOrNull())
                dims.forEach { FileOps.deleteRecursively(File(serverDir, it)) }
                backedUp.forEach { (orig, bak) ->
                    if (!bak.renameTo(orig)) {
                        Log.e(TAG, "restoreSnapshot: 回滚失败，旧世界保留在 ${bak.absolutePath}")
                    }
                }
                return@withContext false
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "restoreSnapshot failed: ${e.message}", e)
            false
        }
    }

    /**
     * 压缩包是否可完整读取。
     *
     * 用 [ZipFile] 走中央目录：比逐个条目解压更快，而且能检出「尾部中央目录缺失」
     * 这种典型截断。zip-slip 类的单条目多数 ballistic 情况仍要靠 [extractZipToDir] 的路径校验。
     */
    private fun isValidZip(file: File): Boolean = try {
        java.util.zip.ZipFile(file).use { zip ->
            zip.entries().toList()
            true
        }
    } catch (e: Exception) {
        Log.w(TAG, "invalid zip ${file.name}: ${e.message}")
        false
    }

    /** 删除快照文件 */
    fun deleteSnapshot(snapshotName: String): Boolean {
        val file = File(snapshotDir, snapshotName)
        return file.exists() && file.isFile && file.delete()
    }

    /**
     * 解压 zip 到目标目录。
     * 含 zip-slip 防护（参考 BootstrapInstaller.extractZipToDir）：
     * 校验每个条目的 canonical 路径必须以 destDir 的 canonical 路径为前缀，
     * 防止恶意 zip 通过 ../ 逃逸出目标目录。
     */
    private fun extractZipToDir(
        zipFile: File,
        destDir: File,
        skipEntries: Set<String> = emptySet()
    ) {
        destDir.mkdirs()
        FileInputStream(zipFile).buffered().use { fis ->
            ZipInputStream(fis).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null) {
                    val entryName = entry.name.removePrefix("./")
                    if (entryName in skipEntries) {
                        entry = zis.nextEntry
                        continue
                    }
                    val outFile = File(destDir, entryName)

                    // zip-slip / path traversal 防护
                    val canonicalDest = destDir.canonicalPath + File.separator
                    val canonicalEntry = outFile.canonicalPath
                    if (!canonicalEntry.startsWith(canonicalDest)) {
                        entry = zis.nextEntry
                        continue
                    }

                    if (entry.isDirectory) {
                        // 若路径上已有同名文件，先删除
                        if (outFile.exists() && !outFile.isDirectory) outFile.delete()
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { out -> zis.copyTo(out) }
                    }
                    entry = zis.nextEntry
                }
            }
        }
    }

    private fun parseTime(value: String, format: String): Long? = try {
        SimpleDateFormat(format, Locale.US).apply { isLenient = false }.parse(value)?.time
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val TAG = "BackupManager"
        const val MANIFEST_ENTRY = ".minexa-backup-manifest.json"
        const val NEW_TIME = "yyyy-MM-dd_HH-mm-ss"
        const val LEGACY_TIME = "yyyyMMdd_HHmmss"
        val NEW_CUSTOM_BACKUP = Regex("^custom_(.+)_(\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2})_(.*)_([WCAKO]+)_(手动|自动)$")
        val NEW_BACKUP = Regex("^(world|server)_(.+)_(\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2})(?:_(.*))?_(手动|自动)$")
        val LEGACY_WORLD = Regex("^world_(?:(.+)_)?(\\d{8}_\\d{6})$")
        val LEGACY_SERVER = Regex("^server_(.+)_(\\d{8}_\\d{6})(?:__(.*))?$")

        val CONFIG_ROOT_FILES = setOf(
            "server.properties",
            "whitelist.json",
            "allowlist.json",
            "ops.json",
            "permissions.json",
            "banned-ips.json",
            "banned-players.json",
            "usercache.json",
            "bukkit.yml",
            "spigot.yml",
            "paper.yml",
            "paper-global.yml",
            "paper-world-defaults.yml",
            "purpur.yml",
            "pufferfish.yml",
            "leaves.yml",
            "leaf.yml",
            "pnx.yml",
            "nukkit.yml",
            "pocketmine.yml",
            "velocity.toml",
            "forwarding.secret",
            "valid_known_packs.json",
            "eula.txt",
            "commands.yml",
            "help.yml",
            "permissions.yml",
            "wepif.yml",
            "settings.yml"
        )

        val ADDON_ROOT_DIRS = setOf(
            "mods",
            "plugins",
            "behavior_packs",
            "resource_packs",
            "datapacks",
            "plugin_data",
            "virions",
            "shaderpacks"
        )

        val CORE_ROOT_DIRS = setOf(
            "libraries",
            "versions",
            "cache",
            "bundler",
            ".fabric",
            ".mixin.out",
            "bin",
            "definitions"
        )

        val CORE_ROOT_FILES = setOf(
            "server.jar",
            "bedrock_server",
            "pocketmine-mp.phar",
            "user_jvm_args.txt",
            "run.sh",
            "run.bat",
            "start.sh",
            "start.bat"
        )
    }

    /** 格式化文件大小为 KB/MB/GB 友好文本 */
    private fun formatSize(bytes: Long): String {
        val kb = 1024.0
        val mb = kb * 1024
        val gb = mb * 1024
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.1f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}