package com.mineserve.mobile.server

import java.io.File
import java.util.Locale

/**
 * 压缩包与目录导入布局判定（纯逻辑，无 Android 依赖，便于 JVM 单元测试）：
 *  - [computeStripPrefix]：计算需要剥离的顶层目录（规避「压缩包整体打包服务器文件夹」导致的多层嵌套）
 *  - [organizeExtractedDirectory]：解压或复制后的目录整理（处理多层嵌套、服务端/客户端混装目录、垃圾文件清理）
 *  - [isJunkEntry]：macOS/系统垃圾条目
 *  - [strippedPath]：剥离顶层目录后的相对路径
 *  - [entryLooksLikeServerDir]：顶层目录下是否含有服务器特征文件/目录
 */
object ServerImportLayout {

    data class OrganizationResult(
        val organized: Boolean,
        val promotedFrom: String? = null,
        val removedJunkCount: Int = 0
    )

    private val STARTUP_SCRIPT_NAMES = setOf(
        "run.sh", "start.sh", "launch.sh", "server.sh", "serverstart.sh", "startserver.sh",
        "run.bat", "start.bat", "launch.bat", "server.bat", "serverstart.bat", "startserver.bat"
    )

    private val SERVER_ROOT_DIRS = setOf(
        "world", "world_nether", "world_the_end", "worlds",
        "plugins", "mods", "libraries", "cache", "versions",
        ".fabric", ".quilt", ".paper"
    )

    private val SERVER_ROOT_FILES = setOf(
        "server.jar", "eula.txt", "server.properties", "version.json",
        "user_jvm_args.txt", "bedrock_server", "bedrock_server.exe",
        "pocketmine-mp.phar", "modrinth.index.json", "manifest.json", "mmc-pack.json"
    )

    /**
     * 计算需要剥离的顶层目录：
     * 排除 macOS/系统垃圾条目后，若所有条目共享唯一顶层目录且该目录下有实际内容，
     * 则返回该目录名（解压时剥离），否则返回 null。
     * 多顶层项时：若恰有一个顶层目录像服务器根目录、其余顶层项只是零散文件（readme 等），仍剥离该目录。
     */
    fun computeStripPrefix(entryNames: List<String>): String? {
        val meaningful = entryNames.map { it.trim('/') }.filter { !isJunkEntry(it) }
        if (meaningful.isEmpty()) return null
        val topLevel = meaningful.map { it.substringBefore('/') }.distinct()

        // 单顶层目录：剥离它（压缩包直接把整个服务器文件夹打进去的常见情况）
        if (topLevel.size == 1) {
            val prefix = topLevel.first()
            if (prefix.isEmpty()) return null
            val hasContent = meaningful.any { it != prefix && it.removePrefix("$prefix/").isNotEmpty() }
            return if (hasContent) prefix else null
        }

        // 多顶层项：若恰有一个顶层目录像服务器根目录、其余顶层项只是零散文件，仍剥离该目录
        val serverRootCandidates = topLevel.filter { p ->
            meaningful.any { it.startsWith("$p/") } && entryLooksLikeServerDir(meaningful, p)
        }
        if (serverRootCandidates.size == 1) {
            val candidate = serverRootCandidates.first()
            val othersFlat = topLevel.filter { it != candidate }
                .all { p -> meaningful.none { it.startsWith("$p/") } }
            if (othersFlat) return candidate
        }
        return null
    }

    /** 顶层目录下是否含有服务器特征文件/目录（仅按条目名判断） */
    fun entryLooksLikeServerDir(entryNames: List<String>, prefix: String): Boolean {
        val under = entryNames.filter { it.startsWith("$prefix/") }
            .map { it.removePrefix("$prefix/").substringBefore('/') }
        return under.any { n ->
            val lower = n.lowercase(Locale.US)
            lower in SERVER_ROOT_DIRS ||
                lower in SERVER_ROOT_FILES ||
                lower in STARTUP_SCRIPT_NAMES ||
                lower.endsWith(".jar") ||
                lower.endsWith(".phar")
        }
    }

    /** 系统垃圾条目：__MACOSX、.DS_Store、Thumbs.db、AppleDouble ._* 等 */
    fun isJunkEntry(entryName: String): Boolean {
        val n = entryName.trim('/')
        if (n.isEmpty()) return true
        if (n == "__MACOSX" || n.startsWith("__MACOSX/")) return true
        val base = n.substringAfterLast('/')
        return base == ".DS_Store" || base == "Thumbs.db" || base.startsWith("._")
    }

    /** 剥离顶层目录后的相对路径；纯垃圾/目录自身返回 null（跳过） */
    fun strippedPath(entryName: String, stripPrefix: String?): String? {
        val n = entryName.trim('/')
        if (n.isEmpty()) return null
        if (stripPrefix == null) return n
        if (n == stripPrefix) return null
        if (n.startsWith("$stripPrefix/")) return n.removePrefix("$stripPrefix/").ifEmpty { null }
        return n
    }

    /** SAF providers should return a display name, but never let it create nested targets. */
    fun importedJarFileName(displayName: String): String =
        displayName.substringAfterLast('/').substringAfterLast('\\').ifBlank { "server.jar" }

    /**
     * 解压/复制完成后的目录整理：
     * 1. 清理系统垃圾目录/文件（`__MACOSX`、`.DS_Store`、`Thumbs.db`、`._*`）；
     * 2. 若当前目录已直接包含服务端特征（核心 JAR / 脚本 / mods / libraries / 整合包清单等），原样保留；
     * 3. 若因多层打包（如 `整合包v1/服务端/server.jar`）或与说明/客户端目录并列（如 `Server/` + `docs/`）
     *    导致根目录没有服务端文件，则自动定位最佳服务端子目录并将其内容提升到根目录。
     */
    fun organizeExtractedDirectory(
        targetDir: File,
        onLog: (String) -> Unit = {}
    ): OrganizationResult {
        if (!targetDir.isDirectory) return OrganizationResult(false)
        val removedJunk = removeJunkEntries(targetDir)
        if (removedJunk > 0) {
            onLog("已清理 $removedJunk 个系统垃圾文件/目录")
        }

        if (looksLikeServerRoot(targetDir)) {
            return OrganizationResult(organized = removedJunk > 0, removedJunkCount = removedJunk)
        }

        val bestCandidate = findBestServerRootCandidate(targetDir) ?: return OrganizationResult(
            organized = removedJunk > 0,
            removedJunkCount = removedJunk
        )

        val relPath = runCatching {
            bestCandidate.relativeTo(targetDir).invariantSeparatorsPath
        }.getOrDefault(bestCandidate.name)
        onLog("检测到嵌套服务端目录「$relPath」，正在整理到启动根目录...")
        promoteDirectoryContents(bestCandidate, targetDir)
        onLog("目录整理完成：已将「$relPath」提升为启动根目录")
        return OrganizationResult(
            organized = true,
            promotedFrom = relPath,
            removedJunkCount = removedJunk
        )
    }

    /** 判断磁盘目录本身是否已像一个可识别的服务器/整合包根目录 */
    fun looksLikeServerRoot(dir: File): Boolean {
        val children = dir.listFiles() ?: return false
        return children.any { f ->
            val lower = f.name.lowercase(Locale.US)
            if (f.isDirectory) {
                lower in SERVER_ROOT_DIRS
            } else {
                lower in SERVER_ROOT_FILES ||
                    lower in STARTUP_SCRIPT_NAMES ||
                    lower.endsWith(".jar") ||
                    lower.endsWith(".phar")
            }
        }
    }

    private fun removeJunkEntries(root: File): Int {
        var count = 0
        fun clean(dir: File) {
            val children = dir.listFiles() ?: return
            for (child in children) {
                val name = child.name
                if (name == "__MACOSX" || name == ".DS_Store" || name == "Thumbs.db" || name.startsWith("._")) {
                    if (child.deleteRecursively()) count++
                } else if (child.isDirectory) {
                    clean(child)
                }
            }
        }
        clean(root)
        return count
    }

    private fun findBestServerRootCandidate(targetDir: File): File? {
        data class Candidate(val dir: File, val depth: Int, val score: Int)
        val candidates = mutableListOf<Candidate>()

        fun scan(dir: File, depth: Int) {
            if (depth > 4) return
            val subdirs = dir.listFiles { f -> f.isDirectory && !f.name.startsWith("__MACOSX") }.orEmpty()
            for (sub in subdirs) {
                val score = scoreServerRootCandidate(sub)
                if (score >= 30) {
                    candidates += Candidate(sub, depth, score)
                }
                scan(sub, depth + 1)
            }
        }
        scan(targetDir, 1)
        if (candidates.isEmpty()) return null
        return candidates.maxWithOrNull(
            compareBy<Candidate> { it.score }.thenBy { -it.depth }
        )?.dir
    }

    private fun scoreServerRootCandidate(dir: File): Int {
        val children = dir.listFiles() ?: return 0
        if (children.isEmpty()) return 0
        var score = 0
        val dirNameLower = dir.name.lowercase(Locale.US)

        if (dirNameLower.contains("server") || dirNameLower.contains("服务端") ||
            dirNameLower.contains("服务器") || dirNameLower.contains("开服")
        ) {
            score += 25
        }
        if (dirNameLower.contains("client") || dirNameLower.contains("客户端") ||
            dirNameLower.contains("docs") || dirNameLower.contains("教程") ||
            dirNameLower.contains("readme") || dirNameLower.contains("backup") ||
            dirNameLower.contains("java") || dirNameLower == ".minecraft"
        ) {
            score -= 80
        }

        var hasServerProps = false
        var hasClientIndicators = false

        for (child in children) {
            val lower = child.name.lowercase(Locale.US)
            if (child.isDirectory) {
                when (lower) {
                    "libraries" -> {
                        score += 40
                        if (File(child, "net/minecraftforge/forge").isDirectory ||
                            File(child, "net/neoforged/neoforge").isDirectory
                        ) {
                            score += 50
                        }
                    }
                    ".fabric", ".quilt", ".paper" -> score += 50
                    "mods", "plugins", "world", "worlds", "world_nether", "world_the_end" -> score += 30
                    "config", "kubejs", "defaultconfigs" -> score += 15
                    "assets", "saves", "resourcepacks", "shaderpacks", "screenshots" -> hasClientIndicators = true
                }
            } else {
                when {
                    lower == "bedrock_server" || lower == "bedrock_server.exe" -> score += 100
                    lower == "pocketmine-mp.phar" || lower.endsWith(".phar") -> score += 90
                    lower == "server.jar" || lower == "fabric-server-launch.jar" ||
                        lower == "quilt-server-launch.jar" || lower == "powernukkitx.jar" -> score += 100
                    lower.endsWith(".jar") -> score += 75
                    lower in STARTUP_SCRIPT_NAMES -> score += 60
                    lower == "modrinth.index.json" || lower == "manifest.json" || lower == "mmc-pack.json" -> score += 55
                    lower == "server.properties" -> {
                        hasServerProps = true
                        score += 25
                    }
                    lower == "eula.txt" || lower == "user_jvm_args.txt" || lower == "version.json" -> score += 20
                    lower == "options.txt" -> hasClientIndicators = true
                }
            }
        }

        if (hasClientIndicators && !hasServerProps) {
            score -= 90
        }
        return score
    }

    private fun promoteDirectoryContents(sourceDir: File, targetDir: File) {
        val originalParent = sourceDir.parentFile
        val staging = File(targetDir, ".minexa_promote_${System.nanoTime()}")
        if (!sourceDir.renameTo(staging)) {
            sourceDir.copyRecursively(targetDir, overwrite = true)
            sourceDir.deleteRecursively()
            pruneEmptyAncestors(originalParent, targetDir)
            return
        }
        val children = staging.listFiles().orEmpty()
        for (child in children) {
            val dest = File(targetDir, child.name)
            if (dest.exists()) {
                if (dest.isDirectory && child.isDirectory) {
                    child.copyRecursively(dest, overwrite = true)
                    child.deleteRecursively()
                } else {
                    dest.deleteRecursively()
                    if (!child.renameTo(dest)) {
                        child.copyRecursively(dest, overwrite = true)
                        child.deleteRecursively()
                    }
                }
            } else if (!child.renameTo(dest)) {
                child.copyRecursively(dest, overwrite = true)
                child.deleteRecursively()
            }
        }
        staging.deleteRecursively()
        pruneEmptyAncestors(originalParent, targetDir)
    }

    private fun pruneEmptyAncestors(start: File?, stopAt: File) {
        var cur = start
        while (cur != null && cur != stopAt && cur.isDirectory) {
            val remaining = cur.listFiles()
            if (remaining != null && remaining.isEmpty()) {
                val parent = cur.parentFile
                cur.delete()
                cur = parent
            } else {
                break
            }
        }
    }
}
