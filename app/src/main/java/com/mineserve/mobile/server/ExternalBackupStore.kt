package com.mineserve.mobile.server

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import com.mineserve.mobile.data.McConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 远端或本地备份条目元信息 */
data class RemoteBackupEntry(
    val name: String,
    val sizeBytes: Long = 0L,
    val lastModifiedText: String = "",
    val lastModifiedMs: Long = 0L,
    val instanceId: String = ""
)

/**
 * 备份目标抽象接口（参考 EdgeCube `BackupTarget` 并扩展流式进度与远端拉回本地能力）。
 *
 * 本地目录与 WebDAV 远程目录各提供一个实现，调用方无需关心底层文件复制或网络传输细节。
 */
interface BackupTarget {
    /** 测试连通性与凭据有效性，返回 Result（成功或明确错误原因）。 */
    suspend fun testConnection(): Result<Unit>

    /** 确保该实例的备份子目录存在。 */
    suspend fun ensureDir(instanceId: String)

    /** 上传/复制本地文件 [localFile] 到该实例目录下，命名为 [fileName]。 */
    suspend fun upload(
        localFile: File,
        instanceId: String,
        fileName: String,
        onProgress: (uploadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    )

    /** 列出该实例目录下已有的备份 .zip 条目。 */
    suspend fun listFiles(instanceId: String): List<RemoteBackupEntry>

    /** 删除该实例目录下的指定备份文件。 */
    suspend fun delete(instanceId: String, fileName: String)

    /** 将远端备份拉回本地 [destFile]（默认通过原子 .tmp 写入）。 */
    suspend fun download(
        instanceId: String,
        fileName: String,
        destFile: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    )
}

/**
 * 本地目录备份目标实现。
 */
class LocalBackupTarget(private val baseDir: File) : BackupTarget {
    private fun instanceDir(instanceId: String): File =
        if (instanceId.isBlank()) baseDir else File(baseDir, instanceId)

    override suspend fun testConnection(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!baseDir.exists() && !baseDir.mkdirs()) {
                throw IllegalStateException("无法创建本地备份目录：${baseDir.absolutePath}")
            }
        }
    }

    override suspend fun ensureDir(instanceId: String) {
        withContext(Dispatchers.IO) {
            val dir = instanceDir(instanceId)
            if (!dir.exists()) dir.mkdirs()
        }
    }

    override suspend fun upload(
        localFile: File,
        instanceId: String,
        fileName: String,
        onProgress: (Long, Long) -> Unit
    ) {
        withContext(Dispatchers.IO) {
            val dir = instanceDir(instanceId).apply { mkdirs() }
            val dest = File(dir, fileName)
            localFile.copyTo(dest, overwrite = true)
            onProgress(localFile.length(), localFile.length())
        }
    }

    override suspend fun listFiles(instanceId: String): List<RemoteBackupEntry> = withContext(Dispatchers.IO) {
        val dir = instanceDir(instanceId)
        if (!dir.isDirectory) return@withContext emptyList()
        dir.listFiles { f -> f.isFile && f.name.endsWith(".zip", ignoreCase = true) }
            ?.sortedByDescending { it.name }
            ?.map { f ->
                RemoteBackupEntry(
                    name = f.name,
                    sizeBytes = f.length(),
                    lastModifiedMs = f.lastModified()
                )
            }
            ?: emptyList()
    }

    override suspend fun delete(instanceId: String, fileName: String) {
        withContext(Dispatchers.IO) {
            val f = File(instanceDir(instanceId), fileName)
            if (f.isFile) f.delete()
        }
    }

    override suspend fun download(
        instanceId: String,
        fileName: String,
        destFile: File,
        onProgress: (Long, Long) -> Unit
    ) {
        withContext(Dispatchers.IO) {
            val src = File(instanceDir(instanceId), fileName)
            require(src.isFile) { "本地备份不存在: $fileName" }
            src.copyTo(destFile, overwrite = true)
            onProgress(src.length(), src.length())
        }
    }
}

/**
 * 外部备份存储：/storage/emulated/0/世界与服务器的备份/
 *
 * 卸载或覆盖安装应用时该目录保留（位于外部存储，不随 app 数据删除）。
 * Android 11+ 写固定外部路径需「所有文件访问」（MANAGE_EXTERNAL_STORAGE）；
 * 低版本用传统 WRITE_EXTERNAL_STORAGE。
 * 同时提供 [webDavTarget] 工厂方法接入 WebDAV 远程备份目标，不改动既有本地打包与还原逻辑。
 */
object ExternalBackupStore {

    /** 外部备份根目录（/storage/emulated/0/世界与服务器的备份/） */
    val rootDir: File
        get() = File(Environment.getExternalStorageDirectory(), "世界与服务器的备份")

    /** 确保目录存在，返回是否可用 */
    fun ensure(): Boolean {
        return try {
            val d = rootDir
            d.exists() || d.mkdirs()
        } catch (e: Exception) {
            false
        }
    }

    /** 是否有外部存储写权限（所有文件访问 / 传统存储权限） */
    fun hasPermission(context: Context): Boolean {
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            @Suppress("NewApi")
            Environment.isExternalStorageManager()
        } else {
            context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    /** 列出外部目录下所有备份 zip（按最新修改时间倒序，避免 world_/server_/custom_ 前缀混排错序） */
    fun listBackups(): List<File> {
        if (!rootDir.isDirectory) return emptyList()
        return rootDir.listFiles { f -> f.isFile && f.name.endsWith(".zip", ignoreCase = true) }
            ?.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
            ?: emptyList()
    }

    /** 根据当前配置与 Keystore 解密出的密码构造 WebDAV 远程备份目标；地址为空返回 null。 */
    fun webDavTarget(config: McConfig, password: String): WebDavBackupTarget? {
        val url = config.webDavUrl.trim()
        if (url.isEmpty()) return null
        return WebDavBackupTarget(
            url = url,
            username = config.webDavUsername.trim(),
            password = password,
            remotePath = config.webDavRemotePath.trim().ifEmpty { "/MinexaBackups" }
        )
    }
}
