package com.mineserve.mobile.ui.vm

import android.content.Context
import com.mineserve.mobile.R
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.StorageLocation
import com.mineserve.mobile.server.ServerImporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ServerImportDelegate(
    private val app: Context,
    private val scope: CoroutineScope,
    private val serverImporter: ServerImporter,
    private val updateConfig: ((McConfig) -> McConfig) -> Unit,
    private val reportMessage: (String) -> Unit,
    private val reportError: (String) -> Unit
) {
    private val _isImportingServer = MutableStateFlow(false)
    val isImportingServer: StateFlow<Boolean> = _isImportingServer.asStateFlow()

    private val _importProgress = MutableStateFlow<Float?>(null)
    val importProgress: StateFlow<Float?> = _importProgress.asStateFlow()

    private val _importProgressState = MutableStateFlow<ServerImporter.ImportProgressState?>(null)
    val importProgressState: StateFlow<ServerImporter.ImportProgressState?> = _importProgressState.asStateFlow()

    /** 从外部存储文件夹（SAF tree）导入为新的服务器；displayName 为空时自动解析文件夹名 */
    fun importServerFromFolder(uri: android.net.Uri, displayName: String? = null) =
        runImport { onState -> serverImporter.importFromFolder(uri, displayName, onState) }

    /** 从外部存储压缩包（zip/tar/tar.gz/tar.xz/tar.bz2/7z/mrpack）导入为新的服务器；displayName 为空时自动解析 */
    fun importServerFromArchive(uri: android.net.Uri, displayName: String? = null) =
        runImport { onState -> serverImporter.importFromArchive(uri, displayName, onState) }

    /** 从单个服务端 JAR 创建标准服务器目录后导入。 */
    fun importServerFromJar(uri: android.net.Uri, displayName: String? = null) =
        runImport { onState -> serverImporter.importFromJar(uri, displayName, onState) }

    private fun runImport(
        block: suspend (onState: (ServerImporter.ImportProgressState) -> Unit) -> ServerImporter.ImportedServer
    ) {
        if (_isImportingServer.value) return
        scope.launch {
            _isImportingServer.value = true
            _importProgress.value = null
            _importProgressState.value = ServerImporter.ImportProgressState(
                stage = ServerImporter.ImportStage.Preparing,
                stageTitle = "准备导入...",
                progress = null
            )
            try {
                val imported = withContext(Dispatchers.IO) {
                    block { state ->
                        _importProgressState.value = state
                        _importProgress.value = state.progress
                    }
                }
                registerImportedServer(imported)
                if (!imported.warning.isNullOrBlank()) {
                    reportError(importServerMessage(imported) + "；" + imported.warning)
                } else {
                    reportMessage(importServerMessage(imported))
                }
            } catch (e: Exception) {
                reportError(str(R.string.import_server_failed, e.message))
            } finally {
                _isImportingServer.value = false
                _importProgress.value = null
                _importProgressState.value = null
            }
        }
    }

    /** 为导入确认对话框预填名称：kind 为 folder / archive / jar / modpack */
    suspend fun proposeImportName(kind: String, uri: android.net.Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            when (kind) {
                "folder" -> serverImporter.proposeFolderName(uri)
                "jar" -> serverImporter.proposeJarName(uri)
                else -> serverImporter.proposeArchiveName(uri)
            }
        }.getOrNull()
    }

    /** 把导入的服务器注册进已安装核心列表并设为当前选中（核心/版本为自动识别结果） */
    private fun registerImportedServer(imported: ServerImporter.ImportedServer) {
        updateConfig {
            val core = imported.core ?: com.mineserve.mobile.data.ServerCore.Unknown
            it.copy(
                installedCores = it.installedCores.filter { c -> c.dirName != imported.dirName } +
                    com.mineserve.mobile.data.InstalledCore(
                        name = imported.displayName,
                        core = core,
                        version = imported.version ?: str(R.string.ver_imported),
                        dirName = imported.dirName,
                        serverFile = imported.serverFile,
                        location = StorageLocation.Internal
                    ),
                activeCoreName = imported.displayName
            )
        }
    }

    /** 导入完成提示（含自动识别的核心、版本与启动入口） */
    private fun importServerMessage(imported: ServerImporter.ImportedServer): String {
        val coreLabel = if (imported.core != null && imported.core != com.mineserve.mobile.data.ServerCore.Unknown) {
            listOf(imported.core.displayName, imported.version).filter { !it.isNullOrBlank() }.joinToString(" ")
        } else null
        val coreSuffix = if (coreLabel != null) {
            str(R.string.import_server_core, coreLabel)
        } else {
            str(R.string.import_server_core_unknown)
        }
        val entrySuffix = imported.serverFile?.let { "，入口：$it" }.orEmpty()
        return str(R.string.import_server_done, imported.displayName) + "（" + coreSuffix + entrySuffix + "）"
    }

    private fun str(id: Int, vararg args: Any?): String =
        app.getString(id, *args)
}
