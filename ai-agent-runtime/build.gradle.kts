import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // 运行时通过宿主 DexClassLoader 共享以下公共依赖，因此仅 compileOnly，
    // 保证下载包 ai-agent-runtime.dex 仅含运行时自身字节码（~150–300 KB），零重复依赖膨胀。
    compileOnly(project(":ai-agent-api"))
    compileOnly(libs.kotlinx.coroutines.core)
    compileOnly(libs.kotlinx.serialization.json)

    testImplementation(project(":ai-agent-api"))
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

/**
 * 打包 AI 运行时与工具包并同步至仓库内的 `ai-registry/` 分发目录：
 * - `ai-registry/releases/v<version>/ai-agent-runtime.dex`（使用 Android SDK d8 编译）
 * - `ai-registry/releases/v<version>/tool-pack.json`（由工具包模板产出）
 * - `ai-registry/manifest.json`（含多源直链、版本号、最低 App 版本、ABI 版本与强制 SHA-256）
 *
 * 用法：`./gradlew :ai-agent-runtime:packageAiDist`
 * 可选参数：`-PaiRegistryRepo=owner/repo` `-PaiRegistryBranch=master` `-PaiRegistryDir=ai-registry` `-PaiRuntimeVersion=1.4.5` `-PaiRuntimeVersionCode=13`
 */
val packageAiDist by tasks.registering {
    group = "distribution"
    description = "Compile ai-agent-runtime.dex, generate tool-pack.json and manifest.json, and sync to ai-registry/."
    dependsOn("jar", "compileKotlin")

    doLast {
        val versionName = (findProperty("aiRuntimeVersion") as? String)?.trim().takeIf { !it.isNullOrEmpty() } ?: "1.4.10"
        val versionCode = (findProperty("aiRuntimeVersionCode") as? String)?.toIntOrNull() ?: 18
        val registryRepo = (findProperty("aiRegistryRepo") as? String)?.trim().takeIf { !it.isNullOrEmpty() }
            ?: "lovehutaocute/Minexa"
        val registryBranch = (findProperty("aiRegistryBranch") as? String)?.trim().takeIf { !it.isNullOrEmpty() }
            ?: "master"
        val registryDir = (findProperty("aiRegistryDir") as? String)?.trim()?.trim('/')?.takeIf { it.isNotEmpty() }
            ?: "ai-registry"
        val minAppVersionCode = (findProperty("aiMinAppVersionCode") as? String)?.toIntOrNull() ?: 70

        // 1. 定位 Android SDK 的 d8 工具
        val localProps = Properties().apply {
            val f = rootProject.file("local.properties")
            if (f.isFile) f.inputStream().use { load(it) }
        }
        val sdkDirPath = localProps.getProperty("sdk.dir")
            ?: System.getenv("ANDROID_HOME")
            ?: System.getenv("ANDROID_SDK_ROOT")
            ?: error("Cannot locate Android SDK (check local.properties sdk.dir)")
        val buildToolsDir = File(sdkDirPath, "build-tools")
        val latestBuildTools = buildToolsDir.listFiles()
            ?.filter { it.isDirectory }
            ?.maxByOrNull { it.name }
            ?: error("No build-tools found under ${buildToolsDir.absolutePath}")
        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        val d8Exec = File(latestBuildTools, if (isWindows) "d8.bat" else "d8")
        require(d8Exec.isFile) { "d8 tool not found at ${d8Exec.absolutePath}" }

        // 2. 准备输出目录
        val distRoot = layout.buildDirectory.dir("ai-dist").get().asFile
        val releaseDir = File(distRoot, "releases/v$versionName").apply { mkdirs() }
        val dexStagingDir = File(layout.buildDirectory.asFile.get(), "dex-staging").apply {
            deleteRecursively()
            mkdirs()
        }

        // 3. 运行 d8 将运行时 JAR 转为单文件 DEX（min-api 26 对齐主工程 minSdk）
        val jarTask = tasks.named("jar", org.gradle.jvm.tasks.Jar::class.java).get()
        val inputJar = jarTask.archiveFile.get().asFile
        val cmd = listOf(
            d8Exec.absolutePath,
            "--release",
            "--min-api", "26",
            "--output", dexStagingDir.absolutePath,
            inputJar.absolutePath
        )
        val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
        val d8Log = proc.inputStream.bufferedReader().readText()
        val exitCode = proc.waitFor()
        if (exitCode != 0) {
            error("d8 failed (exit=$exitCode):\n$d8Log")
        }
        val rawDex = File(dexStagingDir, "classes.dex")
        require(rawDex.isFile) { "d8 did not produce classes.dex in ${dexStagingDir.absolutePath}" }
        val outDex = File(releaseDir, "ai-agent-runtime.dex")
        rawDex.copyTo(outDex, overwrite = true)

        // 4. 生成默认 tool-pack.json（同步至仓库内 ai-registry/ 目录，后续可直接编辑 JSON 热更新）
        val toolPackFile = File(releaseDir, "tool-pack.json")
        val templatePack = file("src/main/resources/default-tool-pack.json")
        require(templatePack.isFile) { "Missing default-tool-pack.json at ${templatePack.absolutePath}" }
        templatePack.copyTo(toolPackFile, overwrite = true)

        // 5. 计算强制 SHA-256 并生成 manifest.json
        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        val dexSha = sha256(outDex)
        val packSha = sha256(toolPackFile)
        val dexRelPath = "releases/v$versionName/ai-agent-runtime.dex"
        val packRelPath = "releases/v$versionName/tool-pack.json"

        val dexRepoPath = "$registryDir/$dexRelPath"
        val packRepoPath = "$registryDir/$packRelPath"

        val manifestJson = """
{
  "schemaVersion": 1,
  "registryRepo": "$registryRepo",
  "updatedAt": "${Instant.now()}",
  "runtime": {
    "versionName": "$versionName",
    "versionCode": $versionCode,
    "abiVersion": 4,
    "minAppVersionCode": $minAppVersionCode,
    "size": ${outDex.length()},
    "sha256": "$dexSha",
    "urls": [
      "https://cdn.jsdelivr.net/gh/$registryRepo@$registryBranch/$dexRepoPath",
      "https://fastly.jsdelivr.net/gh/$registryRepo@$registryBranch/$dexRepoPath",
      "https://raw.githubusercontent.com/$registryRepo/$registryBranch/$dexRepoPath"
    ]
  },
  "toolPack": {
    "version": "$versionName",
    "size": ${toolPackFile.length()},
    "sha256": "$packSha",
    "urls": [
      "https://cdn.jsdelivr.net/gh/$registryRepo@$registryBranch/$packRepoPath",
      "https://fastly.jsdelivr.net/gh/$registryRepo@$registryBranch/$packRepoPath",
      "https://raw.githubusercontent.com/$registryRepo/$registryBranch/$packRepoPath"
    ]
  }
}
        """.trimIndent() + "\n"

        File(distRoot, "manifest.json").writeText(manifestJson, Charsets.UTF_8)

        // 6. 同步写入主仓库内的 ai-registry/ 目录（便于直接提交发布）
        val syncToRepo = (findProperty("aiSyncToRepo") as? String)?.lowercase() != "false"
        if (syncToRepo) {
            val repoRegistryRoot = rootProject.file(registryDir)
            val repoReleaseDir = File(repoRegistryRoot, "releases/v$versionName").apply { mkdirs() }
            outDex.copyTo(File(repoReleaseDir, "ai-agent-runtime.dex"), overwrite = true)
            toolPackFile.copyTo(File(repoReleaseDir, "tool-pack.json"), overwrite = true)
            File(repoRegistryRoot, "manifest.json").writeText(manifestJson, Charsets.UTF_8)
            logger.lifecycle("Synced AI registry artifacts to: ${repoRegistryRoot.absolutePath}")
        }

        logger.lifecycle("AI Agent dist packaged at: ${distRoot.absolutePath}")
        logger.lifecycle("  ai-agent-runtime.dex: ${outDex.length()} bytes, sha256=$dexSha")
        logger.lifecycle("  tool-pack.json:       ${toolPackFile.length()} bytes, sha256=$packSha")
    }
}
