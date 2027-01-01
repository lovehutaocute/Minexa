package com.mineserve.mobile.server

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.ServerStorage
import com.mineserve.mobile.runtime.ArchiveStreams
import com.mineserve.mobile.runtime.TermuxRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.jar.JarFile
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * 服务器导入器：
 *  - 从外部存储「文件夹」导入（SAF DocumentsContract 递归复制，自动下钻多层嵌套根目录）
 *  - 从外部存储「压缩包 / 整合包」导入（支持 zip / tar / tar.gz / tar.xz / tar.bz2 / 7z / .mrpack；
 *    自动剥离顶层与多层嵌套目录、清理垃圾条目、解析 Modrinth / CurseForge 整合包）
 *  - 从单个核心「JAR」导入
 *
 * 导入全过程推送结构化阶段与实时日志，并在缺少启动文件时自动识别加载器/版本、
 * 运行安装器或下载核心、并补全 `eula.txt` / `user_jvm_args.txt` / `start.sh`。
 */
class ServerImporter(
    private val context: Context,
    private val termux: TermuxRuntime,
    private val controller: McServerController? = null
) {

    private val TAG = "ServerImporter"

    enum class ImportStage(val stepIndex: Int, val totalSteps: Int) {
        Preparing(1, 7),
        Copying(2, 7),
        Extracting(3, 7),
        Organizing(4, 7),
        DownloadingPack(5, 7),
        Detecting(6, 7),
        InstallingCore(6, 7),
        ConfiguringLaunch(7, 7),
        Completed(7, 7)
    }

    data class ImportProgressState(
        val stage: ImportStage = ImportStage.Preparing,
        val stageTitle: String = "",
        val detail: String = "",
        val progress: Float? = null,
        val counterText: String = "",
        val logs: List<String> = emptyList()
    )

    data class ImportedServer(
        val dirName: String,
        val displayName: String,
        val core: ServerCore?,
        val version: String?,
        /** 导入目录中检测或配置到的真实入口；没有入口时保持为空，绝不伪造 server.jar。 */
        val serverFile: String? = null,
        val warning: String? = null,
        val autoActions: List<String> = emptyList()
    )

    private class ImportTracker(
        private val termux: TermuxRuntime,
        private val onState: (ImportProgressState) -> Unit
    ) {
        private val logLines = ArrayList<String>(24)
        private var current = ImportProgressState()
        private var lastEmitMs = 0L

        @Synchronized
        fun enterStage(
            stage: ImportStage,
            title: String,
            detail: String = "",
            progress: Float? = null,
            counterText: String = "",
            logMessage: String? = null
        ) {
            if (!logMessage.isNullOrBlank()) appendLogLocked(logMessage)
            current = current.copy(
                stage = stage,
                stageTitle = title,
                detail = detail,
                progress = progress?.coerceIn(0f, 1f),
                counterText = counterText,
                logs = logLines.toList()
            )
            lastEmitMs = System.currentTimeMillis()
            onState(current)
        }

        @Synchronized
        fun updateProgress(
            done: Long,
            total: Long,
            detail: String = current.detail,
            counterText: String = if (total > 0) "$done / $total" else "",
            force: Boolean = false
        ) {
            val now = System.currentTimeMillis()
            val finished = total > 0 && done >= total
            if (!force && !finished && now - lastEmitMs < 65L) return
            val pct = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
            current = current.copy(
                detail = detail,
                progress = pct,
                counterText = counterText,
                logs = logLines.toList()
            )
            lastEmitMs = now
            onState(current)
        }

        @Synchronized
        fun log(message: String) {
            appendLogLocked(message)
            current = current.copy(logs = logLines.toList())
            lastEmitMs = System.currentTimeMillis()
            onState(current)
        }

        private fun appendLogLocked(message: String) {
            if (logLines.size >= 24) logLines.removeAt(0)
            logLines += message
            termux.emitLog("[import] $message")
        }
    }

    // ── 文件夹导入（SAF tree） ─────────────────────────────────────

    suspend fun importFromFolder(
        treeUri: Uri,
        requestedName: String? = null,
        onState: (ImportProgressState) -> Unit = {}
    ): ImportedServer = withContext(Dispatchers.IO) {
        ServerStorage.requireInternalWritable(context)
        val tracker = ImportTracker(termux, onState)
        tracker.enterStage(ImportStage.Preparing, "正在扫描所选文件夹", "读取目录结构...", logMessage = "开始扫描外部文件夹...")

        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val children = listTreeChildren(treeUri, rootId)
        if (children.isEmpty()) throw IOException("所选文件夹为空")

        val (rootDocId, rootName) = resolveServerRoot(treeUri, rootId, children)
        if (rootDocId != rootId && rootName != null) {
            tracker.log("已自动定位内部服务端目录：$rootName")
        }
        val displayName = requestedName?.takeIf { it.isNotBlank() } ?: rootName ?: "imported_server"
        val dirName = uniqueDirName(importDirName(displayName))
        val target = File(termux.serversDir, dirName)
        val totalFiles = countTreeFiles(treeUri, rootDocId)
        tracker.enterStage(
            ImportStage.Copying,
            "正在复制服务器文件",
            "共 $totalFiles 个文件",
            progress = 0f,
            counterText = "0 / $totalFiles",
            logMessage = "准备导入到 $dirName（共 $totalFiles 个文件）"
        )
        importInto(target) {
            walkTreeCopy(treeUri, rootDocId, target, tracker, totalFiles)
            finalizeImportedServer(target, displayName, dirName, tracker)
        }
    }

    /** 向下递归定位真正的服务器根目录（最多 3 层，支持套壳目录与含启动脚本/mods/BDS 的目录）。 */
    private fun resolveServerRoot(
        treeUri: Uri,
        rootId: String,
        children: List<TreeChild>,
        depth: Int = 0
    ): Pair<String, String?> {
        if (looksLikeServerRoot(children)) return rootId to queryName(treeUri, rootId)
        if (depth >= 3) return rootId to queryName(treeUri, rootId)

        val subdirs = children.filter { it.isDir && !ServerImportLayout.isJunkEntry(it.name) }
        val directCandidates = subdirs.filter { child ->
            looksLikeServerRoot(listTreeChildren(treeUri, child.docId))
        }
        return when {
            directCandidates.size == 1 ->
                directCandidates.first().docId to directCandidates.first().name
            directCandidates.size > 1 -> {
                val serverNamed = directCandidates.filter {
                    val lower = it.name.lowercase(Locale.US)
                    lower.contains("server") || lower.contains("服务端") || lower.contains("服务器")
                }
                if (serverNamed.size == 1) {
                    serverNamed.first().docId to serverNamed.first().name
                } else {
                    throw IOException("所选文件夹包含多个服务器目录，请直接选择要导入的服务器文件夹")
                }
            }
            subdirs.size == 1 -> {
                val only = subdirs.first()
                resolveServerRoot(treeUri, only.docId, listTreeChildren(treeUri, only.docId), depth + 1)
            }
            else -> rootId to queryName(treeUri, rootId)
        }
    }

    private fun looksLikeServerRoot(children: List<TreeChild>): Boolean =
        children.any { child ->
            val n = child.name.lowercase(Locale.US)
            if (child.isDir) {
                n == "world" || n == "world_nether" || n == "world_the_end" || n == "worlds" ||
                    n == "plugins" || n == "mods" || n == "libraries" ||
                    n == "cache" || n == "versions" || n == "config" ||
                    n == ".fabric" || n == ".quilt" || n == ".paper"
            } else {
                n == "server.jar" || n == "eula.txt" || n == "server.properties" ||
                    n == "version.json" || n == "user_jvm_args.txt" ||
                    n == "bedrock_server" || n == "bedrock_server.exe" ||
                    n == "run.sh" || n == "start.sh" || n == "launch.sh" ||
                    n == "run.bat" || n == "start.bat" || n == "launch.bat" ||
                    n == "modrinth.index.json" || n == "manifest.json" || n == "mmc-pack.json" ||
                    n.endsWith(".jar") || n.endsWith(".phar")
            }
        }

    private fun walkTreeCopy(
        treeUri: Uri,
        docId: String,
        destDir: File,
        tracker: ImportTracker,
        total: Long
    ) {
        var done = 0L
        val buffer = ByteArray(128 * 1024)
        val createdDirs = HashSet<File>()
        fun copyRecursive(uri: Uri, id: String, dest: File) {
            if (createdDirs.add(dest) && !dest.isDirectory) dest.mkdirs()
            listTreeChildren(uri, id).forEach { child ->
                if (ServerImportLayout.isJunkEntry(child.name)) return@forEach
                val d = safeChild(dest, child.name)
                if (child.isDir) {
                    copyRecursive(uri, child.docId, d)
                } else {
                    d.parentFile?.let { parent ->
                        if (createdDirs.add(parent) && !parent.isDirectory) parent.mkdirs()
                    }
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(uri, child.docId)
                    try {
                        context.contentResolver.openInputStream(docUri)?.use { input ->
                            BufferedOutputStream(FileOutputStream(d), buffer.size).use { out ->
                                while (true) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    out.write(buffer, 0, n)
                                }
                            }
                        }
                    } catch (e: Exception) {
                        throw IOException("复制文件失败: " + child.name, e)
                    }
                    done++
                    tracker.updateProgress(done, total, detail = child.name)
                }
            }
        }
        copyRecursive(treeUri, docId, destDir)
    }

    private fun countTreeFiles(treeUri: Uri, docId: String): Long {
        var count = 0L
        listTreeChildren(treeUri, docId).forEach { child ->
            if (ServerImportLayout.isJunkEntry(child.name)) return@forEach
            if (child.isDir) count += countTreeFiles(treeUri, child.docId) else count++
        }
        return count
    }

    fun proposeFolderName(treeUri: Uri): String? {
        return runCatching {
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val children = listTreeChildren(treeUri, rootId)
            if (children.isEmpty()) return@runCatching null
            val (_, name) = runCatching { resolveServerRoot(treeUri, rootId, children) }.getOrNull()
                ?: return@runCatching queryName(treeUri, rootId)
            name
        }.getOrNull()
    }

    fun proposeArchiveName(uri: Uri): String? {
        val name = queryDisplayName(uri) ?: return null
        return archiveBaseName(name)
    }

    fun proposeJarName(uri: Uri): String? = queryDisplayName(uri)
        ?.removeSuffix(".jar")
        ?.ifBlank { null }

    private data class TreeChild(val docId: String, val name: String, val isDir: Boolean)

    private fun listTreeChildren(treeUri: Uri, docId: String): List<TreeChild> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val result = mutableListOf<TreeChild>()
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
            val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (c.moveToNext()) {
                val id = if (idIdx >= 0) c.getString(idIdx) else null
                val name = if (nameIdx >= 0) c.getString(nameIdx) else null
                if (id != null && name != null) {
                    val mime = if (mimeIdx >= 0) c.getString(mimeIdx) else ""
                    result += TreeChild(id, name, mime == DocumentsContract.Document.MIME_TYPE_DIR)
                }
            }
        }
        return result
    }

    private fun queryName(treeUri: Uri, docId: String): String? {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        return context.contentResolver.query(
            docUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }

    // ── 压缩包 / 整合包导入 ─────────────────────────────────────────

    suspend fun importFromArchive(
        uri: Uri,
        requestedName: String? = null,
        onState: (ImportProgressState) -> Unit = {}
    ): ImportedServer = withContext(Dispatchers.IO) {
        ServerStorage.requireInternalWritable(context)
        val tracker = ImportTracker(termux, onState)
        val fileName = queryDisplayName(uri) ?: ("server_import_" + System.currentTimeMillis() + ".zip")
        val sourceBytes = queryFileSize(uri)
        val temp = File(
            termux.installer.tmpDir,
            "import_" + System.currentTimeMillis() + "_" + McServerController.sanitizeDirName(fileName)
        )
        try {
            tracker.enterStage(
                ImportStage.Copying,
                "正在读取导入文件",
                fileName,
                progress = if (sourceBytes > 0) 0f else null,
                counterText = if (sourceBytes > 0) "0 MB / ${formatSize(sourceBytes)}" else "",
                logMessage = "开始读取压缩包：$fileName"
            )
            copyUriToFile(uri, temp, sourceBytes, tracker)

            tracker.enterStage(
                ImportStage.Preparing,
                "正在解析压缩包结构",
                "识别压缩格式并扫描目录布局...",
                progress = null,
                logMessage = "解析压缩包格式与目录层级..."
            )
            val format = detectFormat(temp, fileName)
            val entryNames = listEntryNames(temp, format)
            val stripPrefix = ServerImportLayout.computeStripPrefix(entryNames)
            if (stripPrefix != null) {
                tracker.log("检测到单层包装目录「$stripPrefix」，解压时将自动剥离")
            }

            val autoName = stripPrefix ?: archiveBaseName(fileName)
            val displayName = requestedName?.takeIf { it.isNotBlank() } ?: autoName
            val dirName = uniqueDirName(importDirName(displayName))
            val target = File(termux.serversDir, dirName)

            importInto(target) {
                tracker.enterStage(
                    ImportStage.Extracting,
                    "正在解压文件",
                    "共 ${entryNames.size} 个条目",
                    progress = 0f,
                    counterText = "0 / ${entryNames.size}",
                    logMessage = "开始解压 ${entryNames.size} 个条目到 $dirName"
                )
                extractArchive(temp, format, target, stripPrefix, tracker, entryNames.size.toLong())
                finalizeImportedServer(target, displayName, dirName, tracker)
            }
        } finally {
            temp.delete()
        }
    }

    /** 从单个服务端 JAR 创建独立服务器目录。 */
    suspend fun importFromJar(
        uri: Uri,
        requestedName: String? = null,
        onState: (ImportProgressState) -> Unit = {}
    ): ImportedServer = withContext(Dispatchers.IO) {
        ServerStorage.requireInternalWritable(context)
        val tracker = ImportTracker(termux, onState)
        val fileName = queryDisplayName(uri) ?: "server.jar"
        if (!fileName.endsWith(".jar", ignoreCase = true)) throw IOException("请选择 JAR 核心文件")
        val sourceBytes = queryFileSize(uri)
        val displayName = requestedName?.takeIf { it.isNotBlank() }
            ?: fileName.removeSuffix(".jar").ifBlank { "imported_server" }
        val dirName = uniqueDirName(importDirName(displayName))
        val target = File(termux.serversDir, dirName)
        val targetJar = File(target, ServerImportLayout.importedJarFileName(fileName))

        importInto(target) {
            target.mkdirs()
            tracker.enterStage(
                ImportStage.Copying,
                "正在复制核心 JAR",
                fileName,
                progress = if (sourceBytes > 0) 0f else null,
                logMessage = "导入核心 JAR：$fileName"
            )
            copyUriToFile(uri, targetJar, sourceBytes, tracker)
            JarFile(targetJar).use { }

            tracker.enterStage(
                ImportStage.Detecting,
                "正在识别核心类型",
                targetJar.name,
                logMessage = "校验并识别核心 JAR..."
            )
            var detection = ServerCoreDetector.detect(target)
            val autoActions = mutableListOf<String>()
            var warning: String? = null

            if (detection.pendingInstaller != null && controller != null) {
                val pending = detection.pendingInstaller!!
                tracker.enterStage(
                    ImportStage.InstallingCore,
                    "检测到安装器，正在生成启动环境",
                    "${pending.core.displayName} ${pending.mcVersion.orEmpty()}".trim(),
                    logMessage = "${targetJar.name} 是 ${pending.core.displayName} 安装器，正在自动安装服务端..."
                )
                val prov = controller.provisionCoreIntoImportedDir(
                    serverDir = target,
                    core = pending.core,
                    mcVersion = pending.mcVersion,
                    loaderVersion = pending.loaderVersion,
                    existingInstallerJar = pending.file,
                    onProgress = { d, t, detail ->
                        val counter = if (t > 0) "${formatSize(d)} / ${formatSize(t)}" else ""
                        tracker.updateProgress(d, t, detail = detail, counterText = counter)
                    },
                    onLog = { tracker.log(it) }
                )
                if (prov.installed && prov.detection != null) {
                    detection = prov.detection
                    autoActions += "已执行 ${pending.core.displayName} 安装器"
                } else {
                    warning = prov.warning
                }
            }

            tracker.enterStage(
                ImportStage.ConfiguringLaunch,
                "正在初始化目录与启动配置",
                "补全配置与启动脚本...",
                logMessage = "生成目录结构与启动配置..."
            )
            prepareJarLayout(target, detection.core)
            ensureEula(target)
            val created = ServerLaunchFiles.ensureLaunchFiles(target, detection)
            if (created.isNotEmpty()) {
                autoActions += "已生成 ${created.joinToString("、")}"
                tracker.log("已生成启动文件：${created.joinToString("、")}")
            }
            tracker.enterStage(
                ImportStage.Completed,
                "导入完成",
                detection.serverFile ?: targetJar.name,
                progress = 1f,
                logMessage = "导入完成：${detection.core?.displayName ?: "未知核心"} ${detection.version.orEmpty()}"
            )
            ImportedServer(
                dirName = dirName,
                displayName = displayName,
                core = detection.core,
                version = detection.version,
                serverFile = detection.serverFile ?: targetJar.name,
                warning = warning,
                autoActions = autoActions
            )
        }
    }

    /**
     * 解压/复制完成后的统一后处理管道：
     * 目录整理 -> 整合包解析与模组下载 -> 核心与脚本识别 -> 缺失核心自动补全 -> 启动文件生成。
     */
    private suspend fun finalizeImportedServer(
        target: File,
        displayName: String,
        dirName: String,
        tracker: ImportTracker
    ): ImportedServer {
        val autoActions = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        // 1. 目录整理
        tracker.enterStage(
            ImportStage.Organizing,
            "正在整理目录结构",
            "检查多层嵌套与垃圾文件...",
            progress = null,
            logMessage = "检查并整理服务器目录结构..."
        )
        val orgResult = ServerImportLayout.organizeExtractedDirectory(target) { tracker.log(it) }
        if (orgResult.promotedFrom != null) {
            autoActions += "已整理嵌套目录(${orgResult.promotedFrom})"
        }

        // 2. 整合包处理（Modrinth .mrpack / CurseForge manifest.json）
        val packResult = processModpackIfPresent(target, tracker)
        if (packResult != null) {
            autoActions.addAll(packResult.actions)
            packResult.warning?.let { warnings += it }
        }

        // 3. 文件识别与核心探测
        tracker.enterStage(
            ImportStage.Detecting,
            "正在识别核心与启动文件",
            "扫描核心 JAR、启动脚本与依赖结构...",
            progress = null,
            logMessage = "正在识别服务端核心、版本与启动入口..."
        )
        var detection = ServerCoreDetector.detect(target)
        tracker.log(
            buildString {
                append("识别结果：核心=${detection.core?.displayName ?: "未识别"}")
                if (!detection.version.isNullOrBlank()) append(" 版本=${detection.version}")
                if (!detection.serverFile.isNullOrBlank()) append(" 入口=${detection.serverFile}")
                if (!detection.sourceNote.isNullOrBlank()) append("（${detection.sourceNote}）")
            }
        )

        // 4. 缺失启动文件时自动补全核心 / 执行安装器
        if (detection.serverFile == null && detection.launchArgs == null) {
            val targetCore = detection.pendingInstaller?.core ?: detection.core ?: packResult?.core
            val targetMc = detection.pendingInstaller?.mcVersion ?: detection.version ?: packResult?.mcVersion
            val targetLoader = detection.pendingInstaller?.loaderVersion ?: detection.loaderVersion ?: packResult?.loaderVersion

            if (targetCore != null && targetCore != ServerCore.Unknown && controller != null) {
                tracker.enterStage(
                    ImportStage.InstallingCore,
                    "正在自动安装缺失的核心与启动文件",
                    "${targetCore.displayName} ${targetMc.orEmpty()}".trim(),
                    progress = null,
                    logMessage = "目录缺少启动文件，尝试自动补全 ${targetCore.displayName} ${targetMc.orEmpty()}..."
                )
                val prov = controller.provisionCoreIntoImportedDir(
                    serverDir = target,
                    core = targetCore,
                    mcVersion = targetMc,
                    loaderVersion = targetLoader,
                    existingInstallerJar = detection.pendingInstaller?.file,
                    onProgress = { d, t, detail ->
                        val counter = if (t > 0) "${formatSize(d)} / ${formatSize(t)}" else ""
                        tracker.updateProgress(d, t, detail = detail, counterText = counter)
                    },
                    onLog = { tracker.log(it) }
                )
                if (prov.installed && prov.detection != null) {
                    detection = prov.detection
                    autoActions += "已自动安装 ${targetCore.displayName} 启动核心"
                } else if (!prov.warning.isNullOrBlank()) {
                    warnings += prov.warning
                    tracker.log(prov.warning)
                }
            } else {
                val hintMsg = "未在目录内检测到可启动的核心 JAR、unix_args.txt 或整合包清单；若原包仅含配置/模组，请在文件管理中补充核心文件"
                warnings += hintMsg
                tracker.log(hintMsg)
            }
        }

        // 5. 配置与生成启动文件
        tracker.enterStage(
            ImportStage.ConfiguringLaunch,
            "正在配置启动文件",
            "检查 EULA、JVM 参数与启动脚本...",
            progress = 0.9f,
            logMessage = "校验 eula.txt 与启动脚本..."
        )
        ensureEula(target)
        val createdFiles = ServerLaunchFiles.ensureLaunchFiles(target, detection)
        if (createdFiles.isNotEmpty()) {
            autoActions += "已生成 ${createdFiles.joinToString("、")}"
            tracker.log("已自动生成启动配置：${createdFiles.joinToString("、")}")
        }

        val finalCore = detection.core ?: packResult?.core
        val finalVersion = detection.version ?: packResult?.mcVersion
        tracker.enterStage(
            ImportStage.Completed,
            "导入完成",
            detection.serverFile ?: "等待补充启动文件",
            progress = 1f,
            logMessage = "服务器「$displayName」导入完成（${finalCore?.displayName ?: "未知核心"} ${finalVersion.orEmpty()}）"
        )
        return ImportedServer(
            dirName = dirName,
            displayName = displayName,
            core = finalCore,
            version = finalVersion,
            serverFile = detection.serverFile,
            warning = warnings.firstOrNull(),
            autoActions = autoActions
        )
    }

    private data class ModpackApplyResult(
        val core: ServerCore?,
        val mcVersion: String?,
        val loaderVersion: String?,
        val actions: List<String> = emptyList(),
        val warning: String? = null
    )

    private suspend fun processModpackIfPresent(target: File, tracker: ImportTracker): ModpackApplyResult? {
        val mrpackFile = File(target, "modrinth.index.json")
        if (mrpackFile.isFile) {
            return applyModrinthPackFromDir(target, mrpackFile, tracker)
        }
        val cfManifestFile = File(target, "manifest.json")
        if (cfManifestFile.isFile) {
            val parsed = ServerLaunchFiles.parseCurseForgeManifest(
                runCatching { cfManifestFile.readText() }.getOrDefault("")
            )
            if (parsed != null) {
                return applyCurseForgePackFromDir(target, cfManifestFile, parsed, tracker)
            }
        }
        return null
    }

    private suspend fun applyModrinthPackFromDir(
        target: File,
        manifestFile: File,
        tracker: ImportTracker
    ): ModpackApplyResult {
        val manifest = ServerLaunchFiles.parseModrinthManifest(manifestFile.readText())
        val total = manifest.files.size.toLong()
        val parallelism = ModpackDownloader.recommendedParallelism(manifest.files.size)
        tracker.enterStage(
            ImportStage.DownloadingPack,
            "正在处理 Modrinth 整合包",
            "${manifest.name ?: "整合包"}（${manifest.core?.displayName ?: "未知加载器"} ${manifest.mcVersion.orEmpty()}）",
            progress = if (total > 0) 0f else null,
            counterText = if (total > 0) "0 / $total" else "",
            logMessage = "识别为 Modrinth .mrpack：${manifest.core?.displayName ?: "未知"} ${manifest.mcVersion.orEmpty()}，" +
                "需下载 $total 个服务端文件（$parallelism 路并发，跳过 ${manifest.skippedClientOnlyCount} 个纯客户端模组）"
        )

        val tasks = manifest.files.mapIndexed { idx, item ->
            ModpackDownloader.Task(
                id = "mr-$idx-${item.relativePath}",
                target = File(target, item.relativePath),
                urls = item.downloads,
                expectedSha1 = item.sha1,
                expectedSha512 = item.sha512
            )
        }
        val batch = ModpackDownloader.downloadAll(
            tasks = tasks,
            parallelism = parallelism,
            failFast = true
        ) { p ->
            val speedSuffix = if (p.bytesPerSecond > 0L) " · ${formatSpeed(p.bytesPerSecond)}" else ""
            tracker.updateProgress(
                done = p.completedCount.toLong(),
                total = p.totalCount.toLong(),
                detail = p.currentFileName,
                counterText = "${p.completedCount} / ${p.totalCount}$speedSuffix"
            )
        }
        val done = (batch.downloadedCount + batch.skippedCount).toLong()

        val overridesApplied = ServerLaunchFiles.applyOverrideDirectories(target)
        manifestFile.delete()
        val actions = buildList {
            if (done > 0) add("已下载 $done 个模组/资源文件")
            if (overridesApplied > 0) add("已应用 $overridesApplied 个覆盖文件")
        }
        val elapsedSec = String.format(Locale.US, "%.1f", batch.elapsedMs / 1000.0)
        val sizeSummary = if (batch.totalBytesDownloaded > 0L) "，共 ${formatSize(batch.totalBytesDownloaded)}" else ""
        tracker.log("Modrinth 整合包内容已就绪（处理 $done 项$sizeSummary，耗时 ${elapsedSec}s，应用覆盖 $overridesApplied 项）")
        return ModpackApplyResult(manifest.core, manifest.mcVersion, manifest.loaderVersion, actions)
    }

    private suspend fun applyCurseForgePackFromDir(
        target: File,
        manifestFile: File,
        manifest: ServerLaunchFiles.CurseForgeManifest,
        tracker: ImportTracker
    ): ModpackApplyResult {
        tracker.enterStage(
            ImportStage.DownloadingPack,
            "正在处理 CurseForge 整合包",
            "${manifest.name ?: "整合包"}（${manifest.core?.displayName ?: "未知加载器"} ${manifest.mcVersion.orEmpty()}）",
            progress = null,
            logMessage = "识别为 CurseForge 整合包：${manifest.core?.displayName ?: "未知"} ${manifest.mcVersion.orEmpty()}（清单含 ${manifest.files.size} 个模组）"
        )
        val overridesApplied = ServerLaunchFiles.applyOverrideDirectories(
            targetDir = target,
            overrideNames = listOf(manifest.overridesDir, "server-overrides").distinct(),
            cleanupNames = listOf(manifest.overridesDir, "overrides", "server-overrides", "client-overrides").distinct()
        )
        File(target, "modlist.html").delete()

        val modsDir = File(target, "mods")
        val existingMods = modsDir.listFiles { f -> f.isFile && f.name.endsWith(".jar", true) }?.size ?: 0
        var downloaded = 0
        var unresolved = 0

        if (manifest.files.isNotEmpty() && existingMods == 0) {
            tracker.log("正在并发解析 CurseForge 模组下载地址（${manifest.files.size} 项）...")
            val resolvedUrls = resolveCurseForgeFileUrls(manifest.files)
            val total = manifest.files.size.toLong()
            val destDir = File(target, "mods").apply { mkdirs() }
            val tasks = ArrayList<ModpackDownloader.Task>(resolvedUrls.size)
            var skippedUnresolved = 0
            for (ref in manifest.files) {
                val info = resolvedUrls[ref.fileId]
                if (info != null) {
                    tasks += ModpackDownloader.Task(
                        id = "cf-${ref.fileId}",
                        target = File(destDir, info.fileName),
                        urls = listOf(info.downloadUrl),
                        expectedSha1 = info.sha1
                    )
                } else {
                    skippedUnresolved++
                }
            }
            unresolved = skippedUnresolved
            val parallelism = ModpackDownloader.recommendedParallelism(tasks.size)
            if (tasks.isNotEmpty()) {
                tracker.log("开始并发下载 ${tasks.size} 个 CurseForge 模组（$parallelism 路并发）...")
                val batch = ModpackDownloader.downloadAll(
                    tasks = tasks,
                    parallelism = parallelism,
                    failFast = false
                ) { p ->
                    val doneTotal = (skippedUnresolved + p.completedCount).toLong()
                    val speedSuffix = if (p.bytesPerSecond > 0L) " · ${formatSpeed(p.bytesPerSecond)}" else ""
                    tracker.updateProgress(
                        done = doneTotal,
                        total = total,
                        detail = p.currentFileName,
                        counterText = "$doneTotal / $total$speedSuffix"
                    )
                }
                downloaded = batch.downloadedCount + batch.skippedCount
                unresolved += batch.failedTasks.size
                val elapsedSec = String.format(Locale.US, "%.1f", batch.elapsedMs / 1000.0)
                tracker.log("CurseForge 模组下载完成：成功 $downloaded 项，失败/跳过 $unresolved 项（耗时 ${elapsedSec}s）")
            } else {
                tracker.updateProgress(total, total, detail = "无可用直链模组", force = true)
            }
        }
        manifestFile.delete()

        val actions = buildList {
            if (overridesApplied > 0) add("已应用 $overridesApplied 个覆盖文件")
            if (downloaded > 0) add("已下载 $downloaded 个 CurseForge 模组")
        }
        val warning = if (unresolved > 0) {
            "CurseForge 清单中有 $unresolved 个模组因平台限制或网络原因未能自动下载，请优先导入作者提供的「Server Pack（服务端包）」或手动补齐 mods/ 目录"
        } else null
        if (warning != null) tracker.log(warning)
        return ModpackApplyResult(manifest.core, manifest.mcVersion, manifest.loaderVersion, actions, warning)
    }

    private data class CfFileDownload(val fileName: String, val downloadUrl: String, val sha1: String?)

    private suspend fun resolveCurseForgeFileUrls(
        refs: List<ServerLaunchFiles.CurseForgeFileRef>
    ): Map<Int, CfFileDownload> = coroutineScope {
        ModpackDownloader.ensureKeepAlivePoolConfigured()
        val result = java.util.concurrent.ConcurrentHashMap<Int, CfFileDownload>()
        val json = Json { ignoreUnknownKeys = true }
        val chunks = refs.map { it.fileId }.distinct().chunked(100)
        val permits = Semaphore(minOf(4, chunks.size).coerceAtLeast(1))
        chunks.map { chunk ->
            async(Dispatchers.IO) {
                permits.withPermit {
                    val payload = "{\"fileIds\":[${chunk.joinToString(",")}]}"
                    val payloadBytes = payload.toByteArray(Charsets.UTF_8)
                    repeat(2) { attempt ->
                        currentCoroutineContext().ensureActive()
                        var conn: HttpURLConnection? = null
                        var keepAlive = false
                        try {
                            conn = (URL("https://api.curse.tools/v1/cf/mods/files").openConnection() as HttpURLConnection).apply {
                                requestMethod = "POST"
                                doOutput = true
                                connectTimeout = 10_000
                                readTimeout = 20_000
                                setRequestProperty("Content-Type", "application/json")
                                setRequestProperty("Connection", "keep-alive")
                                setRequestProperty("User-Agent", "Mineoxa/1.5")
                            }
                            conn.outputStream.use { it.write(payloadBytes) }
                            val code = conn.responseCode
                            if (code in 200..299) {
                                val body = conn.inputStream.bufferedReader().use { it.readText() }
                                keepAlive = true
                                val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray.orEmpty()
                                for (item in data) {
                                    val obj = item.jsonObject
                                    val id = obj["id"]?.jsonPrimitive?.intOrNull ?: continue
                                    val fileName = obj["fileName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                                    val url = obj["downloadUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                                    val sha1 = obj["hashes"]?.jsonArray
                                        ?.firstOrNull { it.jsonObject["algo"]?.jsonPrimitive?.intOrNull == 1 }
                                        ?.jsonObject?.get("value")?.jsonPrimitive?.contentOrNull
                                    result[id] = CfFileDownload(fileName, url, sha1)
                                }
                                return@withPermit
                            } else {
                                runCatching { conn.errorStream?.close() }
                            }
                        } catch (_: Exception) {
                            // 公共镜像瞬断时重试一次，仍不可达则静默降级为提示用户使用 Server Pack
                        } finally {
                            if (!keepAlive) runCatching { conn?.disconnect() }
                        }
                        if (attempt == 0) delay(500L)
                    }
                }
            }
        }.awaitAll()
        result
    }

    private inline fun <T> importInto(target: File, block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        target.deleteRecursively()
        throw e
    }

    private fun safeChild(parent: File, name: String): File {
        require(name.isNotBlank() && name != "." && name != ".." &&
            !name.contains('/') && !name.contains('\\')) { "导入文件名非法: $name" }
        return File(parent, name)
    }

    private fun prepareJarLayout(serverDir: File, core: ServerCore?) {
        listOf("plugins", "logs").forEach { File(serverDir, it).mkdirs() }
        if (core == ServerCore.PowerNukkitX) {
            listOf("worlds", "players", "resource_packs").forEach { File(serverDir, it).mkdirs() }
            val properties = File(serverDir, "server.properties")
            if (!properties.exists()) properties.writeText("server-port=19132\n")
            val nukkit = File(serverDir, "nukkit.yml")
            if (!nukkit.exists()) nukkit.writeText("# PowerNukkitX / Nukkit configuration\n")
        } else {
            File(serverDir, "world").mkdirs()
            val properties = File(serverDir, "server.properties")
            if (!properties.exists()) properties.writeText("server-port=25565\n")
        }
    }

    private fun ensureEula(serverDir: File) {
        if (BdsSupport.isBdsDir(serverDir)) return
        try {
            val eula = File(serverDir, "eula.txt")
            if (!eula.exists()) eula.writeText("eula=true\n")
        } catch (_: Exception) {
        }
    }

    private fun queryDisplayName(uri: Uri): String? =
        context.contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }

    private fun queryFileSize(uri: Uri): Long =
        runCatching {
            context.contentResolver.query(
                uri, arrayOf(OpenableColumns.SIZE), null, null, null
            )?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L } ?: -1L
        }.getOrDefault(-1L)

    private fun copyUriToFile(uri: Uri, target: File, totalBytes: Long, tracker: ImportTracker) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            BufferedOutputStream(FileOutputStream(target), 256 * 1024).use { out ->
                val buf = ByteArray(256 * 1024)
                var copied = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    copied += n
                    val counter = if (totalBytes > 0) "${formatSize(copied)} / ${formatSize(totalBytes)}" else formatSize(copied)
                    tracker.updateProgress(copied, totalBytes, counterText = counter)
                }
                out.flush()
                tracker.updateProgress(copied, if (totalBytes > 0) totalBytes else copied, force = true)
            }
        } ?: throw IOException("无法读取所选文件")
    }

    private fun formatSpeed(bytesPerSec: Long): String = "${formatSize(bytesPerSec)}/s"

    private fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    private enum class ArchiveFormat { ZIP, TAR, TAR_GZ, TAR_XZ, TAR_BZ2, TAR_ZST, TAR_LZ4, SEVEN_Z }

    private fun detectFormat(file: File, fileName: String): ArchiveFormat {
        val lower = fileName.lowercase(Locale.US)
        return when {
            lower.endsWith(".zip") || lower.endsWith(".mrpack") -> ArchiveFormat.ZIP
            lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> ArchiveFormat.TAR_GZ
            lower.endsWith(".tar.xz") || lower.endsWith(".txz") -> ArchiveFormat.TAR_XZ
            lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") -> ArchiveFormat.TAR_BZ2
            lower.endsWith(".tar.zst") || lower.endsWith(".tzst") -> ArchiveFormat.TAR_ZST
            lower.endsWith(".tar.lz4") -> ArchiveFormat.TAR_LZ4
            lower.endsWith(".tar") -> ArchiveFormat.TAR
            lower.endsWith(".7z") -> ArchiveFormat.SEVEN_Z
            else -> sniffFormat(file) ?: ArchiveFormat.ZIP
        }
    }

    private fun sniffFormat(file: File): ArchiveFormat? {
        val magic = ByteArray(6)
        FileInputStream(file).use { input ->
            val read = input.read(magic)
            if (read < 4) return null
        }
        return when {
            magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte() -> ArchiveFormat.ZIP
            magic[0] == 0x1f.toByte() && magic[1] == 0x8b.toByte() -> ArchiveFormat.TAR_GZ
            magic[0] == 'B'.code.toByte() && magic[1] == 'Z'.code.toByte() &&
                magic[2] == 'h'.code.toByte() -> ArchiveFormat.TAR_BZ2
            magic[0] == 0xfd.toByte() && magic[1] == 0x37.toByte() &&
                magic[2] == 0x7a.toByte() -> ArchiveFormat.TAR_XZ
            magic[0] == 0x28.toByte() && magic[1] == 0xb5.toByte() &&
                magic[2] == 0x2f.toByte() && magic[3] == 0xfd.toByte() -> ArchiveFormat.TAR_ZST
            magic[0] == 0x04.toByte() && magic[1] == 0x22.toByte() &&
                magic[2] == 0x4d.toByte() && magic[3] == 0x18.toByte() -> ArchiveFormat.TAR_LZ4
            magic[0] == 0x37.toByte() && magic[1] == 0x7a.toByte() &&
                magic[2] == 0xbc.toByte() -> ArchiveFormat.SEVEN_Z
            else -> {
                val ustar = ByteArray(5)
                try {
                    RandomAccessFile(file, "r").use { raf ->
                        raf.seek(257)
                        raf.read(ustar)
                    }
                    if (String(ustar) == "ustar") ArchiveFormat.TAR else null
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    private fun listEntryNames(file: File, format: ArchiveFormat): List<String> {
        val names = mutableListOf<String>()
        when (format) {
            ArchiveFormat.ZIP -> {
                // ZipFile 直接读取尾部 Central Directory，O(条目数) 毫秒级完成，避免 ZipInputStream 全盘顺序扫描。
                val listedViaZipFile = runCatching {
                    ZipFile(file).use { zf ->
                        val entries = zf.entries()
                        while (entries.hasMoreElements()) {
                            names += entries.nextElement().name.replace('\\', '/')
                        }
                    }
                    true
                }.getOrDefault(false)
                if (!listedViaZipFile) {
                    names.clear()
                    ZipInputStream(BufferedInputStream(FileInputStream(file), 128 * 1024)).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            names += entry.name.replace('\\', '/')
                            entry = zis.nextEntry
                        }
                    }
                }
            }
            ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_XZ, ArchiveFormat.TAR_BZ2,
            ArchiveFormat.TAR_ZST, ArchiveFormat.TAR_LZ4 -> {
                openTar(file, format).use { tar ->
                    var entry = tar.nextTarEntry
                    while (entry != null) {
                        names += entry.name.replace('\\', '/')
                        entry = tar.nextTarEntry
                    }
                }
            }
            ArchiveFormat.SEVEN_Z -> {
                SevenZFile(file).use { sz ->
                    var entry = sz.nextEntry
                    while (entry != null) {
                        names += entry.name.replace('\\', '/')
                        entry = sz.nextEntry
                    }
                }
            }
        }
        return names
    }

    private fun archiveBaseName(fileName: String): String =
        fileName.substringBeforeLast('.')
            .let { if (it.endsWith(".tar", ignoreCase = true)) it.removeSuffix(".tar") else it }
            .ifBlank { "imported_server" }

    private fun importDirName(displayName: String): String =
        McServerController.dirNameForDisplayName(displayName, kind = "imported")

    private fun uniqueDirName(base: String): String {
        val configured = runCatching {
            com.mineserve.mobile.McApplication.get(context).repository
                .currentConfigOrNull()?.installedCores?.map { it.dirName }
        }.getOrNull().orEmpty()
        val taken = ServerStorage.takenDirNames(context, configured)
        var candidate = base
        var i = 2
        while (candidate in taken) {
            candidate = base + "_" + i
            i++
        }
        return candidate
    }

    // ── 解压（含剥离与防路径穿越） ─────────────────────────────────

    internal companion object {
        internal const val MAX_TOTAL_BYTES = 32L * 1024 * 1024 * 1024
        internal const val MAX_ENTRIES = 400_000L
    }

    private fun extractArchive(
        file: File,
        format: ArchiveFormat,
        dest: File,
        stripPrefix: String?,
        tracker: ImportTracker,
        total: Long
    ) {
        dest.mkdirs()
        val counter = ProgressCounter(tracker, total)
        try {
            when (format) {
                ArchiveFormat.ZIP -> extractZip(file, dest, stripPrefix, counter)
                ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_XZ, ArchiveFormat.TAR_BZ2,
                ArchiveFormat.TAR_ZST, ArchiveFormat.TAR_LZ4 ->
                    extractTar(file, format, dest, stripPrefix, counter)
                ArchiveFormat.SEVEN_Z -> extractSevenZ(file, dest, stripPrefix, counter)
            }
        } catch (e: Exception) {
            Log.e(TAG, "解压失败，清理已写出的部分: ${dest.absolutePath}", e)
            dest.deleteRecursively()
            throw e
        }
    }

    private class ProgressCounter(
        private val tracker: ImportTracker,
        private val total: Long
    ) {
        private var done = 0L
        fun tick(entryName: String) {
            done++
            val shortName = entryName.trimEnd('/').substringAfterLast('/')
            if (total > 0) tracker.updateProgress(done, total, detail = shortName)
        }
    }

    private fun openTar(file: File, format: ArchiveFormat): TarArchiveInputStream {
        val buffered = BufferedInputStream(FileInputStream(file), 64 * 1024)
        return when (format) {
            ArchiveFormat.TAR -> TarArchiveInputStream(buffered)
            ArchiveFormat.TAR_GZ -> TarArchiveInputStream(GzipCompressorInputStream(buffered))
            ArchiveFormat.TAR_XZ -> TarArchiveInputStream(XZCompressorInputStream(buffered))
            ArchiveFormat.TAR_BZ2 -> TarArchiveInputStream(BZip2CompressorInputStream(buffered))
            ArchiveFormat.TAR_ZST -> TarArchiveInputStream(ArchiveStreams.openZstd(buffered))
            ArchiveFormat.TAR_LZ4 -> TarArchiveInputStream(FramedLZ4CompressorInputStream(buffered))
            else -> throw IOException("不是 tar 格式")
        }
    }

    internal class ExtractBudget {
        var entries = 0L
        var bytes = 0L

        fun addEntry() {
            entries++
            if (entries > MAX_ENTRIES) {
                throw IOException("压缩包条目数超过上限 $MAX_ENTRIES，已中止导入（疑似压缩炸弹）")
            }
        }

        fun addBytes(n: Long) {
            bytes += n
            if (bytes > MAX_TOTAL_BYTES) {
                throw IOException("解压体积超过上限 ${MAX_TOTAL_BYTES / (1024L * 1024 * 1024)} GiB，已中止导入")
            }
        }
    }

    /** 快速判断相对路径是否安全（零 FUSE realpath 系统调用）；含可疑片段时回退 canonicalPath 校验。 */
    private fun isSafeOutputFile(dest: File, canonicalDest: String, rel: String, outFile: File): Boolean {
        if (rel.isEmpty() || rel.startsWith('/') || rel.contains('\u0000')) return false
        val hasSuspiciousSegment = rel == ".." || rel.startsWith("../") || rel.endsWith("/..") || rel.contains("/../") ||
            rel.contains(':')
        if (!hasSuspiciousSegment) return true
        return outFile.canonicalPath.startsWith(canonicalDest)
    }

    private fun ensureParentDir(dir: File?, cache: MutableSet<File>) {
        if (dir == null) return
        if (cache.add(dir) && !dir.isDirectory) {
            dir.mkdirs()
        }
    }

    private fun extractZip(file: File, dest: File, stripPrefix: String?, counter: ProgressCounter? = null) {
        val canonicalDest = dest.canonicalPath + File.separator
        val budget = ExtractBudget()
        val buf = ByteArray(128 * 1024)
        val createdDirs = HashSet<File>()
        createdDirs.add(dest)

        val extractedViaZipFile = runCatching {
            ZipFile(file).use { zf ->
                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    budget.addEntry()
                    val raw = entry.name.replace('\\', '/')
                    val rel = ServerImportLayout.strippedPath(raw, stripPrefix)
                    if (rel != null && !ServerImportLayout.isJunkEntry(raw)) {
                        val outFile = File(dest, rel)
                        if (isSafeOutputFile(dest, canonicalDest, rel, outFile)) {
                            if (entry.isDirectory) {
                                if (outFile.exists() && !outFile.isDirectory) outFile.delete()
                                ensureParentDir(outFile, createdDirs)
                            } else {
                                ensureParentDir(outFile.parentFile, createdDirs)
                                zf.getInputStream(entry).use { input ->
                                    BufferedOutputStream(FileOutputStream(outFile), buf.size).use { out ->
                                        while (true) {
                                            val n = input.read(buf)
                                            if (n < 0) break
                                            budget.addBytes(n.toLong())
                                            out.write(buf, 0, n)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    counter?.tick(raw)
                }
            }
            true
        }.getOrElse { e ->
            // 压缩炸弹/IO 预算中止必须原样抛出，不能静默回退
            if (budget.entries > MAX_ENTRIES || budget.bytes > MAX_TOTAL_BYTES) throw e
            false
        }
        if (extractedViaZipFile) return

        // 回退 ZipInputStream（兼容极少数 Central Directory 受损的压缩包）
        val fallbackBudget = ExtractBudget()
        ZipInputStream(BufferedInputStream(FileInputStream(file), 128 * 1024)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                fallbackBudget.addEntry()
                val raw = entry.name.replace('\\', '/')
                val rel = ServerImportLayout.strippedPath(raw, stripPrefix)
                if (rel != null && !ServerImportLayout.isJunkEntry(raw)) {
                    val outFile = File(dest, rel)
                    if (isSafeOutputFile(dest, canonicalDest, rel, outFile)) {
                        if (entry.isDirectory) {
                            if (outFile.exists() && !outFile.isDirectory) outFile.delete()
                            ensureParentDir(outFile, createdDirs)
                        } else {
                            ensureParentDir(outFile.parentFile, createdDirs)
                            BufferedOutputStream(FileOutputStream(outFile), buf.size).use { out ->
                                while (true) {
                                    val n = zis.read(buf)
                                    if (n < 0) break
                                    fallbackBudget.addBytes(n.toLong())
                                    out.write(buf, 0, n)
                                }
                            }
                        }
                    }
                }
                counter?.tick(raw)
                entry = zis.nextEntry
            }
        }
    }

    private fun extractTar(file: File, format: ArchiveFormat, dest: File, stripPrefix: String?, counter: ProgressCounter? = null) {
        val canonicalDest = dest.canonicalPath + File.separator
        val budget = ExtractBudget()
        val buf = ByteArray(128 * 1024)
        val createdDirs = HashSet<File>().apply { add(dest) }
        openTar(file, format).use { tar ->
            var entry = tar.nextTarEntry
            while (entry != null) {
                budget.addEntry()
                val raw = entry.name.replace('\\', '/')
                if (!entry.isSymbolicLink && !entry.isLink) {
                    val rel = ServerImportLayout.strippedPath(raw, stripPrefix)
                    if (rel != null && !ServerImportLayout.isJunkEntry(raw)) {
                        val outFile = File(dest, rel)
                        if (isSafeOutputFile(dest, canonicalDest, rel, outFile)) {
                            if (entry.isDirectory) {
                                if (outFile.exists() && !outFile.isDirectory) outFile.delete()
                                ensureParentDir(outFile, createdDirs)
                            } else {
                                ensureParentDir(outFile.parentFile, createdDirs)
                                BufferedOutputStream(FileOutputStream(outFile), buf.size).use { out ->
                                    while (true) {
                                        val n = tar.read(buf)
                                        if (n < 0) break
                                        budget.addBytes(n.toLong())
                                        out.write(buf, 0, n)
                                    }
                                }
                            }
                        }
                    }
                }
                counter?.tick(raw)
                entry = tar.nextTarEntry
            }
        }
    }

    private fun extractSevenZ(file: File, dest: File, stripPrefix: String?, counter: ProgressCounter? = null) {
        val canonicalDest = dest.canonicalPath + File.separator
        val budget = ExtractBudget()
        val buffer = ByteArray(128 * 1024)
        val createdDirs = HashSet<File>().apply { add(dest) }
        SevenZFile(file).use { sz ->
            var entry = sz.nextEntry
            while (entry != null) {
                budget.addEntry()
                val raw = entry.name.replace('\\', '/')
                if (!entry.isAntiItem) {
                    val rel = ServerImportLayout.strippedPath(raw, stripPrefix)
                    if (rel != null && !ServerImportLayout.isJunkEntry(raw)) {
                        val outFile = File(dest, rel)
                        if (isSafeOutputFile(dest, canonicalDest, rel, outFile)) {
                            if (entry.isDirectory) {
                                ensureParentDir(outFile, createdDirs)
                            } else {
                                ensureParentDir(outFile.parentFile, createdDirs)
                                BufferedOutputStream(FileOutputStream(outFile), buffer.size).use { out ->
                                    while (true) {
                                        val n = sz.read(buffer)
                                        if (n < 0) break
                                        budget.addBytes(n.toLong())
                                        out.write(buffer, 0, n)
                                    }
                                }
                            }
                        }
                    }
                }
                counter?.tick(raw)
                entry = sz.nextEntry
            }
        }
    }
}
