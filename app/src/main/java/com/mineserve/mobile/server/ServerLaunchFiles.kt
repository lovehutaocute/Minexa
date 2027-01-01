package com.mineserve.mobile.server

import com.mineserve.mobile.data.ServerCore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * 整合包清单解析与启动文件自动生成（纯 JVM，无 Android 依赖，便于单元测试）：
 *  - 解析 Modrinth `modrinth.index.json` 与 CurseForge `manifest.json`
 *  - 合并 `overrides/` 与 `server-overrides/` 到服务器根目录
 *  - 在缺少启动脚本 / JVM 参数模板时自动生成标准 `start.sh` 与 `user_jvm_args.txt`（绝不覆盖已有脚本）
 */
object ServerLaunchFiles {

    data class ModrinthPackFile(
        val relativePath: String,
        val downloads: List<String>,
        val sha1: String?,
        val sha512: String?
    )

    data class ModrinthPackManifest(
        val name: String?,
        val core: ServerCore?,
        val mcVersion: String?,
        val loaderVersion: String?,
        val files: List<ModrinthPackFile>,
        val skippedClientOnlyCount: Int
    )

    data class CurseForgeFileRef(
        val projectId: Int,
        val fileId: Int,
        val required: Boolean
    )

    data class CurseForgeManifest(
        val name: String?,
        val core: ServerCore?,
        val mcVersion: String?,
        val loaderVersion: String?,
        val overridesDir: String,
        val files: List<CurseForgeFileRef>
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun parseModrinthManifest(jsonText: String): ModrinthPackManifest {
        val root = json.parseToJsonElement(jsonText).jsonObject
        val packName = root["name"]?.jsonPrimitive?.contentOrNull
        val deps = root["dependencies"]?.jsonObject ?: emptyMap()
        val mcVersion = deps["minecraft"]?.jsonPrimitive?.contentOrNull
        val loaderEntry = listOf("neoforge", "forge", "fabric-loader", "quilt-loader")
            .firstNotNullOfOrNull { key ->
                deps[key]?.jsonPrimitive?.contentOrNull?.let { ver -> key to ver }
            }
        val core = when (loaderEntry?.first) {
            "fabric-loader" -> ServerCore.Fabric
            "forge" -> ServerCore.Forge
            "neoforge" -> ServerCore.NeoForge
            "quilt-loader" -> ServerCore.Quilt
            else -> null
        }

        val files = mutableListOf<ModrinthPackFile>()
        var skippedClientOnly = 0
        for (item in root["files"]?.jsonArray.orEmpty()) {
            val obj = item.jsonObject
            val env = obj["env"]?.jsonObject
            if (env?.get("server")?.jsonPrimitive?.contentOrNull == "unsupported") {
                skippedClientOnly++
                continue
            }
            val rawPath = obj["path"]?.jsonPrimitive?.contentOrNull ?: continue
            val rel = safeRelativePath(rawPath)
            val urls = obj["downloads"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            val hashes = obj["hashes"]?.jsonObject
            val sha1 = hashes?.get("sha1")?.jsonPrimitive?.contentOrNull
            val sha512 = hashes?.get("sha512")?.jsonPrimitive?.contentOrNull
            files += ModrinthPackFile(rel, urls, sha1, sha512)
        }
        return ModrinthPackManifest(
            name = packName,
            core = core,
            mcVersion = mcVersion,
            loaderVersion = loaderEntry?.second,
            files = files,
            skippedClientOnlyCount = skippedClientOnly
        )
    }

    fun parseCurseForgeManifest(jsonText: String): CurseForgeManifest? {
        val root = runCatching { json.parseToJsonElement(jsonText).jsonObject }.getOrNull() ?: return null
        val manifestType = root["manifestType"]?.jsonPrimitive?.contentOrNull
        val mcObj = root["minecraft"]?.jsonObject ?: return null
        if (manifestType != null && manifestType != "minecraftModpack") return null

        val mcVersion = mcObj["version"]?.jsonPrimitive?.contentOrNull
        val loaders = mcObj["modLoaders"]?.jsonArray.orEmpty()
        val primaryId = loaders.firstOrNull {
            it.jsonObject["primary"]?.jsonPrimitive?.contentOrNull == "true"
        }?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
            ?: loaders.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
        val (core, loaderVer) = primaryId?.let { ServerCoreDetector.parseLoaderId(it) } ?: (null to null)

        val overridesDir = root["overrides"]?.jsonPrimitive?.contentOrNull
            ?.trim()?.trim('/', '\\')?.takeIf { it.isNotBlank() } ?: "overrides"

        val refs = root["files"]?.jsonArray.orEmpty().mapNotNull { el ->
            val obj = el.jsonObject
            val pid = obj["projectID"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val fid = obj["fileID"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val req = obj["required"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: true
            CurseForgeFileRef(pid, fid, req)
        }
        return CurseForgeManifest(
            name = root["name"]?.jsonPrimitive?.contentOrNull,
            core = core,
            mcVersion = mcVersion,
            loaderVersion = loaderVer,
            overridesDir = overridesDir,
            files = refs
        )
    }

    /** 将 `overrides/`、`server-overrides/` 等目录合并至 [targetDir] 根目录，并清理临时目录。 */
    fun applyOverrideDirectories(
        targetDir: File,
        overrideNames: List<String> = listOf("overrides", "server-overrides"),
        cleanupNames: List<String> = listOf("overrides", "server-overrides", "client-overrides")
    ): Int {
        var appliedFiles = 0
        val createdDirs = HashSet<File>().apply { add(targetDir) }
        for (name in overrideNames) {
            val dir = File(targetDir, name)
            if (!dir.isDirectory) continue
            dir.walkTopDown().filter { it.isFile }.forEach { src ->
                val rel = src.relativeTo(dir).invariantSeparatorsPath
                val cleanRel = safeRelativePath(rel)
                val dest = File(targetDir, cleanRel)
                dest.parentFile?.let { parent ->
                    if (createdDirs.add(parent) && !parent.isDirectory) parent.mkdirs()
                }
                // 同分区内优先 O(1) rename 移动，避免在 Android FUSE 上对数百 MB 覆盖文件逐字节拷贝再删除
                if (dest.exists()) dest.delete()
                if (!src.renameTo(dest)) {
                    src.copyTo(dest, overwrite = true)
                    src.delete()
                }
                appliedFiles++
            }
        }
        for (name in cleanupNames) {
            File(targetDir, name).deleteRecursively()
        }
        return appliedFiles
    }

    fun safeRelativePath(path: String): String {
        val normalized = path.replace('\\', '/').trimStart('/')
        require(
            normalized.isNotEmpty() &&
                normalized != "." &&
                !normalized.split('/').contains("..") &&
                !normalized.contains(':')
        ) {
            "整合包包含非法路径: $path"
        }
        return normalized
    }

    /**
     * 为缺少启动脚本的服务器生成标准 `start.sh`（以及 Forge/NeoForge 的 `user_jvm_args.txt`）。
     * 若目录已存在 `start.sh` 或 `run.sh`，绝不覆盖用户/整合包自带脚本。
     *
     * @return 生成的文件名列表（如 `listOf("user_jvm_args.txt", "start.sh")`）
     */
    fun ensureLaunchFiles(
        serverDir: File,
        detection: ServerCoreDetector.Detection
    ): List<String> {
        val created = mutableListOf<String>()
        val entry = detection.serverFile?.trim()?.takeIf { it.isNotBlank() }
        val launchArgs = detection.launchArgs?.trim()?.takeIf { it.isNotBlank() }
        if (entry == null && launchArgs == null) return emptyList()

        val isArgfileLaunch = entry?.endsWith("unix_args.txt", ignoreCase = true) == true ||
            launchArgs?.startsWith("@") == true
        if (isArgfileLaunch) {
            val userJvmArgs = File(serverDir, "user_jvm_args.txt")
            if (!userJvmArgs.exists()) {
                userJvmArgs.writeText(
                    """
                    # Xmx and Xms set the maximum and minimum RAM usage, respectively.
                    # Mineoxa 会优先使用界面配置的内存上限；此文件供手动或命令行启动参考。
                    # -Xmx4G
                    """.trimIndent() + "\n"
                )
                created += userJvmArgs.name
            }
        }

        val hasScript = listOf("start.sh", "run.sh").any { File(serverDir, it).isFile }
        if (!hasScript) {
            val scriptFile = File(serverDir, "start.sh")
            val commandLine = buildStartCommandLine(detection)
            if (commandLine != null) {
                scriptFile.writeText("#!/usr/bin/env sh\n$commandLine\n")
                runCatching { scriptFile.setExecutable(true, false) }
                created += scriptFile.name
            }
        }
        return created
    }

    internal fun buildStartCommandLine(detection: ServerCoreDetector.Detection): String? {
        val entry = detection.serverFile?.trim()?.takeIf { it.isNotBlank() }
        val launchArgs = detection.launchArgs?.trim()?.takeIf { it.isNotBlank() }
        return when {
            detection.core == ServerCore.Bds || entry == BdsSupport.ENTRY_NAME ->
                "exec ./bedrock_server"
            detection.core == ServerCore.PocketMine || entry?.endsWith(".phar", ignoreCase = true) == true ->
                "exec php \"${entry ?: "PocketMine-MP.phar"}\" --no-wizard"
            entry?.endsWith("unix_args.txt", ignoreCase = true) == true ->
                "exec java @user_jvm_args.txt @\"$entry\" nogui \"\$@\""
            launchArgs != null ->
                "exec java $launchArgs nogui \"\$@\""
            entry != null -> {
                val nogui = if (detection.core in setOf(ServerCore.PowerNukkitX, ServerCore.Allay)) "" else " nogui"
                "exec java -jar \"$entry\"$nogui \"\$@\""
            }
            else -> null
        }
    }
}
