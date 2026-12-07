package com.mineserve.mobile.runtime

import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 管理 JVM TLS 信任库（`cacerts`）体检、本地重建、并集信任库生成与 `keytool` / JVM 复检。
 *
 * 从 [TermuxRuntime] 拆出，与容器生命周期及进程监控解耦；对遗留 Java 8 容器修复保留回调入口
 * [repairLegacyJava8TrustStore]，由容器管理模块提供实现。
 */
internal class TrustStoreManager(
    private val paths: RuntimePaths,
    private val logger: RuntimeSessionLogger,
    private val preferredAptMirrorProvider: () -> AptMirror,
    private val isReady: () -> Boolean,
    private val installedJavaVersions: () -> Set<JavaVersion>,
    private val repairLegacyJava8TrustStore: suspend (note: (String) -> Unit, steps: List<String>) -> TrustStoreRepair
) {
    private data class ExecOutput(val code: Int, val text: String)

    /** 并集信任库的复检结论缓存：路径 → 通过复检时的 mtime。 */
    private val trustStoreVerified = ConcurrentHashMap<String, Long>()

    /** 指定 Java 版本实际在使用的那份 cacerts 文件（不存在时返回第一个候选路径）。 */
    fun cacertsFile(version: JavaVersion): File? {
        if (version == JavaVersion.Java8) return null
        val dirs = paths.javaCandidates(version).filter { File(it).isDirectory }
        if (dirs.isEmpty()) return null
        return dirs.map { File(it, "lib/security/cacerts") }.firstOrNull { it.exists() }
            ?: File(dirs.first(), "lib/security/cacerts")
    }

    /** cacerts 深度体检；Java 8（容器内）与未安装时返回 null（由调用方按安装状态处理）。 */
    fun cacertsHealth(version: JavaVersion): TrustStoreHealth? {
        val file = cacertsFile(version) ?: return null
        return TrustStoreRepairer.inspect(file)
    }

    /** 用本机证书包离线补齐 cacerts（不动系统包、不联网）；成功返回 true。 */
    fun repairCacertsLocally(version: JavaVersion): Boolean {
        val file = cacertsFile(version) ?: return false
        val certs = collectRuntimeTrustCerts()
        if (certs.size < TrustStoreRepairer.MIN_USABLE_CERTIFICATES) {
            logger.emitLog("[bootstrap] cacerts 离线补齐：可用证书只有 ${certs.size} 张，不足以重建")
            return false
        }
        return rebuildStoreWithJdk(version, file, certs)
    }

    /**
     * 一键修复 Java 根证书库（cacerts）。
     *
     * 按深度体检 → JDK 增量/重建 → 原生 APT 重装 → 复检顺序执行，返回可展示的修复结论。
     */
    suspend fun repairTrustStore(
        version: JavaVersion,
        vendor: JavaVendor = JavaVendor.Termux
    ): TrustStoreRepair {
        val steps = mutableListOf<String>()
        fun note(message: String) {
            logger.emitLog("[repair] $message")
            steps += message
        }

        if (vendor == JavaVendor.Fcl) {
            return TrustStoreRepair(
                ok = false,
                summary = "Pojav JRE 是整包解压的运行时，证书库不能单独修复；请在「运行环境」重新导入 JRE 包，或改用 Termux JDK。",
                steps = steps
            )
        }
        if (!isReady()) {
            return TrustStoreRepair(false, "运行环境还没有初始化完成，请先在「运行环境」里初始化后再修复。", steps)
        }

        if (version == JavaVersion.Java8) {
            return repairLegacyJava8TrustStore(::note, steps)
        }

        val target = cacertsFile(version)
            ?: return TrustStoreRepair(false, "${version.displayName} 没有安装，请先在「运行环境」里安装。", steps)
        note("cacerts 路径 ${target.path}（软链=${runCatching { Files.isSymbolicLink(target.toPath()) }.getOrDefault(false)}）")

        val before = TrustStoreRepairer.inspect(target)
        note("当前证书库 ${target.path}：${before.describe()}（格式 ${before.format}）")

        val sources = readLocalCertificatePemSources()
        val available = TrustStoreRepairer.collectCertificates(sources)
        note("本机证书包 ${sources.size} 份，可解析 ${available.size} 张证书")

        var write = TrustStoreWrite(0, before)
        var jvmCheck = verifyStoreWithJvm(version, target.path)
        if (jvmCheck == true) {
            write = TrustStoreRepairer.topUp(target, sources)
            if (write.error != null) {
                note("离线补齐失败：${write.error}")
            } else {
                note("离线写入：导入 ${write.imported} 张，现共 ${write.health.certificates} 张（${write.health.format}）")
            }
            jvmCheck = verifyStoreWithJvm(version, target.path)
        }

        var rebuiltUnion = false
        if (jvmCheck != true) {
            val union = TrustStoreRepairer.certificatesOf(target) + available
            note("正在用 JDK 自己重建证书库（${union.size} 张证书）…")
            rebuiltUnion = rebuildStoreWithJdk(version, target, union)
            note(if (rebuiltUnion) "JDK 重建完成" else "JDK 重建失败")
            jvmCheck = verifyStoreWithJvm(version, target.path)
        }

        var reinstalled = false
        if (jvmCheck != true) {
            note("JVM 仍读不到证书库，尝试通过原生 APT 客户端重装 ${version.packageName}")
            val cacheDir = File(paths.nativeRuntimeDir, "var/cache/apt").apply { mkdirs() }
            val result = withContext(Dispatchers.IO) {
                TermuxAptClient.installPackages(
                    rootPackages = listOf(version.packageName),
                    targetDir = paths.nativeRuntimeDir,
                    cacheDir = cacheDir,
                    preferredMirror = preferredAptMirrorProvider(),
                    includeTur = (version == JavaVersion.Java11),
                    excludedDeps = TermuxAptClient.HEADLESS_JDK_EXCLUDED_DEPS,
                    forceRefreshIndex = true,
                    onLog = { note(it) }
                )
            }
            if (result.success) {
                note("重装后证书库：${TrustStoreRepairer.inspect(target).describe()}")
                jvmCheck = verifyStoreWithJvm(version, target.path)
                if (jvmCheck == true) {
                    reinstalled = true
                } else {
                    val again = TrustStoreRepairer.topUp(target, sources)
                    note("重装后再补齐：导入 ${again.imported} 张（${again.error ?: "成功"}）")
                    write = again
                    jvmCheck = verifyStoreWithJvm(version, target.path)
                }
            } else {
                note("软件源拉取失败，跳过重装：${result.error}")
            }
        }

        val finalHealth = TrustStoreRepairer.inspect(target)
        val good = if (jvmCheck == null) finalHealth.usable else jvmCheck
        note("复检：${finalHealth.describe()}；JVM 读库=${jvmCheck?.let { if (it) "通过" else "失败" } ?: "无法复检（keytool 缺失）"}")

        return when {
            !good -> TrustStoreRepair(
                ok = false,
                summary = "证书库修复失败（当前${finalHealth.describe()}）。" +
                    "本机证书包${if (available.isEmpty()) "也读不到" else "已全部导入"}，" +
                    "请连网后在「运行环境」里卸载并重新安装 ${version.displayName}。",
                steps = steps
            )
            before.usable && write.imported == 0 && !reinstalled -> TrustStoreRepair(
                ok = false,
                summary = "${version.displayName} 的证书库本身是正常的（${finalHealth.certificates} 张证书），" +
                    "所以下载失败的根因不在证书库：更可能是网络侧拦截（VPN / 代理 / 广告过滤）" +
                    "或对端证书链不完整。请关掉 VPN/代理或换一个网络后，回核心页重新安装核心；" +
                    "仍失败就把「全部日志」完整发给开发者。",
                steps = steps
            )
            else -> TrustStoreRepair(
                ok = true,
                summary = "${version.displayName} 证书库已就绪（${finalHealth.certificates} 张证书" +
                    (if (rebuiltUnion) "，已重建为 JDK 可读的并集信任库"
                    else if (before.format == TrustStoreFormat.PEM) "，已从 PEM 转成 JDK 可读的 keystore"
                    else if (write.imported > 0) "，本次补入 ${write.imported} 张" else "") +
                    (if (reinstalled) "，已重装恢复" else "") +
                    "），回核心页重新安装/更新核心即可。",
                steps = steps
            )
        }
    }

    /** 本机所有可用的 PEM 证书包（全部返回，由调用方合并去重）。 */
    private fun readLocalCertificatePemSources(): List<String> {
        val prefix = paths.installer.rootDir
        val candidates = listOf(
            File(prefix, "etc/tls/cacerts.pem"),
            File(prefix, "etc/ssl/certs/ca-certificates.crt"),
            File(prefix, "etc/tls/cert.pem"),
            File(prefix, "etc/ssl/cert.pem"),
            File("/apex/com.android.conscrypt/cacerts"),
            File("/system/etc/security/cacerts")
        )
        val out = mutableListOf<String>()
        for (src in candidates) {
            val text = runCatching {
                when {
                    src.isFile && src.length() > 0 -> src.readText()
                    src.isDirectory -> src.listFiles()
                        ?.filter { it.isFile }
                        ?.sortedBy { it.name }
                        ?.joinToString("\n") { it.readText() }
                    else -> null
                }
            }.getOrNull() ?: continue
            if (text.contains("-----BEGIN CERTIFICATE-----")) out += text
        }
        return out
    }

    /**
     * 运行期统一信任库（`var/lib/mineserve/ca/java-truststore.p12`）：installer 与服务端启动共用同一份。
     */
    fun ensureRuntimeTrustStore(version: JavaVersion, forceUnion: Boolean = false): String? {
        val jdkCacerts = cacertsFile(version)
        val jdkHealth = jdkCacerts?.let { TrustStoreRepairer.inspect(it) }
        if (!forceUnion && jdkHealth?.usable == true) {
            val mtime = runCatching { jdkCacerts.lastModified() }.getOrDefault(0L)
            val verified = if (trustStoreVerified[jdkCacerts.path] == mtime) true
            else verifyStoreWithJvm(version, jdkCacerts.path).also {
                if (it == true) trustStoreVerified[jdkCacerts.path] = mtime
            }
            if (verified == true) {
                if (TrustStoreRepairer.detectStoreType(jdkCacerts) != "JKS" &&
                    rebuildStoreWithJdk(version, jdkCacerts, collectRuntimeTrustCerts())
                ) {
                    trustStoreVerified[jdkCacerts.path] =
                        runCatching { jdkCacerts.lastModified() }.getOrDefault(0L)
                }
                return jdkCacerts.absolutePath
            }
            logger.emitLog(
                "[ca] JDK cacerts 体检通过但子 JVM 复检" +
                    (if (verified == null) "跑不起来（keytool 不可用）" else "失败") +
                    "，正在用 JDK 原地重建"
            )
            if (rebuildStoreWithJdk(version, jdkCacerts, collectRuntimeTrustCerts())) {
                trustStoreVerified[jdkCacerts.path] =
                    runCatching { jdkCacerts.lastModified() }.getOrDefault(0L)
                return jdkCacerts.absolutePath
            }
            logger.emitLog("[ca] JDK cacerts 原地重建失败，改用并集信任库")
        }

        val file = File(paths.installer.rootDir, "var/lib/mineserve/ca/java-truststore.p12")
        if (TrustStoreRepairer.inspect(file).usable) {
            if (verifyStoreWithJvm(version, file.absolutePath) == true) return file.absolutePath
            logger.emitLog("[ca] 已有并集库 JDK 读不了（App 也读得动 ≠ JDK 读得动），准备用 JDK 重建")
            val certs = collectRuntimeTrustCerts()
            if (rebuildStoreWithJdk(version, file, certs)) {
                healJdkCacerts(version, certs)
                return file.absolutePath
            }
            return null
        }

        logger.emitLog("[ca] JDK cacerts 体检：${jdkHealth?.describe() ?: "未找到"}，改用并集信任库")

        val certs = collectRuntimeTrustCerts()
        if (certs.size < TrustStoreRepairer.MIN_USABLE_CERTIFICATES) {
            logger.emitLog("[ca] 并集信任库来源不足（${certs.size} 张证书），继续用 JDK 自带 cacerts")
            return null
        }
        if (rebuildStoreWithJdk(version, file, certs)) {
            healJdkCacerts(version, certs)
            return file.absolutePath
        }
        logger.emitLog("[ca] 并集信任库重建失败，继续用 JDK 自带 cacerts")
        return null
    }

    /**
     * 让 JVM 自己读一遍信任库，确认信任锚不为空。
     */
    fun verifyStoreWithJvm(version: JavaVersion, storePath: String): Boolean? {
        val jvmDir = paths.jdkHome(version) ?: return null
        val storeFile = File(storePath)
        if (!storeFile.isFile) {
            logger.emitLog("[ca] 信任库文件不存在: $storePath")
            return false
        }
        val launcherBin = FclLaunchSpecBuilder.findLauncherBinary(paths.bundledLibDir)
        if (launcherBin != null) {
            val work = File(paths.appContext.cacheDir, "ca-verify").apply { mkdirs() }
            val verifySrc = File(work, "VerifyTrustStore.java")
            runCatching { verifySrc.writeText(VERIFY_TRUST_STORE_JAVA) }.getOrNull() ?: return null
            val res = runJdkViaLauncher(
                jvmDir = jvmDir,
                args = listOf(verifySrc.absolutePath, storePath, TrustStoreRepairer.DEFAULT_PASSWORD),
                timeoutSeconds = 20
            ) ?: return null
            if (res.code != 0) {
                logger.emitLog("[ca] JVM 校验信任库失败（exit=${res.code}）：${res.text.take(200).replace("\n", " ")}")
                return false
            }
            val entries = Regex("""entries=(\d+)""").find(res.text)?.groupValues?.get(1)?.toIntOrNull()
            if (entries == null) {
                logger.emitLog("[ca] JVM 校验未返回条目数: ${res.text.take(120)}")
                return null
            }
            val ok = entries >= TrustStoreRepairer.MIN_USABLE_CERTIFICATES
            logger.emitLog("[ca] JVM 复检 $storePath：$entries 条${if (ok) "，可用" else "，不可用"}")
            return ok
        }
        val keytool = File(jvmDir, "bin/keytool")
        if (!keytool.exists()) {
            logger.emitLog("[ca] $keytool 不存在，跳过 JVM 复检")
            return null
        }
        val result = runJdkTool(
            jvmDir,
            keytool,
            listOf("-list", "-keystore", storePath, "-storepass", TrustStoreRepairer.DEFAULT_PASSWORD)
        ) ?: return null
        if (result.code != 0) {
            logger.emitLog("[ca] keytool 读库失败（exit=${result.code}）：${result.text.take(200).replace("\n", " ")}")
            return false
        }
        val entries = Regex("""contains (\d+) entr""").find(result.text)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("""证书条目数[:：]\s*(\d+)""").find(result.text)?.groupValues?.get(1)?.toIntOrNull()
            ?: result.text.lines().count { it.contains(", trustedCertEntry") }
        val ok = entries >= TrustStoreRepairer.MIN_USABLE_CERTIFICATES
        logger.emitLog("[ca] keytool 复检 $storePath：$entries 条${if (ok) "，可用" else "，不可用"}")
        return ok
    }

    private fun runJdkViaLauncher(
        jvmDir: File,
        args: List<String>,
        timeoutSeconds: Long = 20
    ): ExecOutput? {
        val launcherBin = FclLaunchSpecBuilder.findLauncherBinary(paths.bundledLibDir) ?: return null
        val workDir = File(paths.appContext.filesDir, "home").apply { mkdirs() }
        val tmpDir = File(paths.appContext.cacheDir, "jdk-tool-tmp").apply { mkdirs() }
        val spec = FclLaunchSpecBuilder.build(
            launcherBinary = launcherBin,
            jvmHome = jvmDir,
            nativeLibDir = paths.bundledLibDir!!,
            serverDir = workDir,
            tmpDir = tmpDir,
            jvmArgs = args,
            baseEnv = System.getenv(),
            timeZoneId = paths.systemTimeZoneId(),
            extraLibraryDirs = paths.nativeRuntimeLibDirs(),
            extraEnv = mapOf("LANG" to "en_US.UTF-8")
        )
        return runCatching {
            val pb = ProcessBuilder(spec.argv)
                .redirectErrorStream(true)
                .apply {
                    directory(workDir)
                    environment().clear()
                    environment().putAll(spec.env)
                }
                .start()
            collectProcessOutput(pb, timeoutSeconds)
        }.getOrNull()
    }

    private fun collectProcessOutput(pb: Process, timeoutSeconds: Long): ExecOutput {
        val out = StringBuilder()
        val reader = Thread {
            runCatching {
                pb.inputStream.bufferedReader().use { r -> out.append(r.readText()) }
            }
        }.also { it.isDaemon = true; it.start() }
        val finished = pb.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            pb.destroyForcibly()
            runCatching { pb.waitFor(2, TimeUnit.SECONDS) }
        }
        reader.join(2_000)
        return ExecOutput(if (finished) pb.exitValue() else 124, synchronized(out) { out.toString() })
    }

    private fun runJdkTool(
        jvmDir: File,
        executable: File,
        args: List<String>,
        timeoutSeconds: Long = 20
    ): ExecOutput? {
        if (executable.name == "java") {
            runJdkViaLauncher(jvmDir, args, timeoutSeconds)?.let { return it }
        }
        return runCatching {
            val pb = ProcessBuilder(listOf(executable.absolutePath) + args)
                .redirectErrorStream(true)
                .apply {
                    environment()["LD_LIBRARY_PATH"] = paths.jdkLibPath(jvmDir)
                    environment()["JAVA_HOME"] = jvmDir.absolutePath
                    environment()["LANG"] = "en_US.UTF-8"
                    directory(File(paths.appContext.filesDir, "home").apply { mkdirs() })
                }
                .start()
            collectProcessOutput(pb, timeoutSeconds)
        }.getOrNull()
    }

    /** 用 JDK 自己重建信任库：写 PEM 目录 → 让 JDK 跑小程序生成 JKS → keytool 复检。 */
    private fun rebuildStoreWithJdk(
        version: JavaVersion,
        target: File,
        certs: List<X509Certificate>
    ): Boolean {
        val jvmDir = paths.jdkHome(version) ?: return false
        if (FclLaunchSpecBuilder.findLibJli(jvmDir) == null && !File(jvmDir, "bin/java").isFile) {
            logger.emitLog("[ca] $jvmDir 不完整，无法用 JDK 重建信任库")
            return false
        }
        if (certs.size < TrustStoreRepairer.MIN_USABLE_CERTIFICATES) {
            logger.emitLog("[ca] 可用证书只有 ${certs.size} 张，不足以重建信任库")
            return false
        }
        val work = File(paths.nativeRuntimeDir, "ca/rebuild").apply {
            runCatching { deleteRecursively() }
            mkdirs()
        }
        val pemDir = File(work, "pem").apply { mkdirs() }
        var written = 0
        certs.forEachIndexed { index, cert ->
            if (TrustStoreRepairer.writePemFile(File(pemDir, "%04d.pem".format(index)), cert)) written++
        }
        if (written == 0) {
            logger.emitLog("[ca] 证书导出 PEM 全部失败，无法重建信任库")
            return false
        }
        val source = File(work, "RebuildTrustStore.java")
        runCatching { source.writeText(REBUILD_TRUST_STORE_JAVA) }.getOrElse {
            logger.emitLog("[ca] 写重建脚本失败：${it.message}")
            return false
        }
        val tmp = File(paths.appContext.cacheDir, "ca-tmp").apply { mkdirs() }
        target.parentFile?.mkdirs()
        val staged = File(target.parentFile, target.name + ".jdk")
        runCatching { staged.delete() }
        logger.emitLog("[ca] 正在用 JDK 重建信任库（$written 张证书），可能要十几秒…")
        val rebuildArgs = listOf(
            "-Djava.io.tmpdir=${tmp.absolutePath}",
            source.absolutePath,
            pemDir.absolutePath,
            staged.absolutePath
        )
        val result = runJdkViaLauncher(jvmDir, rebuildArgs, timeoutSeconds = 180)
            ?: runJdkTool(jvmDir, File(jvmDir, "bin/java"), rebuildArgs, timeoutSeconds = 180)
        if (result == null) {
            logger.emitLog("[ca] JDK 重建进程起不来")
            return false
        }
        if (result.code != 0) {
            logger.emitLog("[ca] JDK 重建信任库失败（exit=${result.code}）：${result.text.take(300).replace("\n", " ")}")
            return false
        }
        if (verifyStoreWithJvm(version, staged.absolutePath) != true) {
            logger.emitLog("[ca] JDK 重建出的库仍过不了 keytool 复检，放弃")
            runCatching { staged.delete() }
            return false
        }
        val ok = runCatching {
            if (target.isFile && target.length() > 0L) {
                target.copyTo(File(target.parentFile, target.name + ".bak"), overwrite = true)
            }
            if (!staged.renameTo(target)) {
                target.delete()
                staged.copyTo(target, overwrite = true)
                staged.delete()
            }
            true
        }.getOrDefault(false)
        if (ok) {
            logger.emitLog("[ca] 已用 JDK 重建信任库 ${target.absolutePath}（${certs.size} 张证书）")
        } else {
            logger.emitLog("[ca] JDK 重建的库写入 $target 失败")
        }
        return ok
    }

    private fun healJdkCacerts(version: JavaVersion, certs: List<X509Certificate>) {
        val jdk = cacertsFile(version) ?: return
        if (verifyStoreWithJvm(version, jdk.path) == true) return
        logger.emitLog("[ca] JDK 自带 cacerts 也读不了，一并用 JDK 重建：${jdk.path}")
        rebuildStoreWithJdk(version, jdk, certs)
    }

    private fun collectRuntimeTrustCerts(): List<X509Certificate> {
        val sources = mutableListOf<String>()
        installedJavaVersions().filter { it != JavaVersion.Java8 }.forEach { v ->
            cacertsFile(v)?.let { jdk -> TrustStoreRepairer.exportPem(jdk)?.let(sources::add) }
        }
        sources += readLocalCertificatePemSources()
        return TrustStoreRepairer.collectCertificates(sources)
    }

    fun javaTrustStoreProps(version: JavaVersion): Array<String> =
        javaTrustStoreDecision(version).args

    fun javaTrustStoreDecision(version: JavaVersion): TermuxRuntime.TrustStoreDecision {
        if (version == JavaVersion.Java8) {
            return TermuxRuntime.TrustStoreDecision(emptyArray(), "Java 8 用容器内的 cacerts，不需要宿主信任库")
        }
        val path = runCatching { ensureRuntimeTrustStore(version) }.getOrNull()
            ?: return TermuxRuntime.TrustStoreDecision(
                emptyArray(),
                "JDK cacerts 体检不通过，且并集库也建不起来（已装 JDK 的 cacerts + 本机 PEM 合计不足 " +
                    "${TrustStoreRepairer.MIN_USABLE_CERTIFICATES} 张，或写入失败）"
            )
        val mtime = runCatching { File(path).lastModified() }.getOrDefault(0L)
        val verdict = if (trustStoreVerified[path] == mtime) true else
            verifyStoreWithJvm(version, path).also { if (it == true) trustStoreVerified[path] = mtime }
        if (verdict == false) {
            logger.emitLog("[ca] 并集库 JDK 读不了，正在用 JDK 重建：$path")
            val rebuilt = rebuildStoreWithJdk(version, File(path), collectRuntimeTrustCerts()) &&
                verifyStoreWithJvm(version, path) == true
            if (!rebuilt) {
                return TermuxRuntime.TrustStoreDecision(
                    emptyArray(),
                    "并集库 $path 用 keytool 复检失败，且用 JDK 重建也没成功，拒绝注入"
                )
            }
        }
        if (verdict == null) {
            val health = TrustStoreRepairer.inspect(File(path))
            if (!health.usable) {
                return TermuxRuntime.TrustStoreDecision(
                    emptyArray(),
                    "并集库无法复检（keytool 不可用），且体检不通过：${health.describe()}"
                )
            }
        }
        val storeType = TrustStoreRepairer.detectStoreType(File(path))
        return TermuxRuntime.TrustStoreDecision(
            arrayOf(
                "-Djavax.net.ssl.trustStore=$path",
                "-Djavax.net.ssl.trustStoreType=$storeType",
                "-Djavax.net.ssl.trustStorePassword=${TrustStoreRepairer.DEFAULT_PASSWORD}"
            ),
            "信任库 $path（$storeType，${TrustStoreRepairer.inspect(File(path)).certificates} 张证书）"
        )
    }

    fun installerTrustStoreProps(version: JavaVersion): Array<String> {
        if (version == JavaVersion.Java8) return emptyArray()
        val path = runCatching { ensureRuntimeTrustStore(version, forceUnion = true) }.getOrNull()
        if (path == null) {
            logger.emitLog("[ca] installer 并集信任库不可用，installer 将使用 JDK 自带 cacerts")
            return emptyArray()
        }
        val mtime = runCatching { File(path).lastModified() }.getOrDefault(0L)
        val verified = if (trustStoreVerified[path] == mtime) true
        else verifyStoreWithJvm(version, path).also { if (it == true) trustStoreVerified[path] = mtime }
        if (verified != true) {
            logger.emitLog("[ca] installer 信任库复检未通过（$path），installer 将使用 JDK 自带 cacerts")
            return emptyArray()
        }
        logger.emitLog("[ca] installer 注入并集信任库：$path")
        return arrayOf(
            "-Djavax.net.ssl.trustStore=$path",
            "-Djavax.net.ssl.trustStoreType=PKCS12",
            "-Djavax.net.ssl.trustStorePassword=${TrustStoreRepairer.DEFAULT_PASSWORD}"
        )
    }

    companion object {
        /** 用 JDK 自己生成 JKS 信任库的单文件源码（JEP 330）。 */
        private const val REBUILD_TRUST_STORE_JAVA = """
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;

public class RebuildTrustStore {
    public static void main(String[] args) throws Exception {
        char[] pass = "changeit".toCharArray();
        KeyStore ks = KeyStore.getInstance("JKS");
        ks.load(null, pass);
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        int n = 0;
        DirectoryStream<Path> files = Files.newDirectoryStream(Paths.get(args[0]), "*.pem");
        try {
            for (Path p : files) {
                try (InputStream in = Files.newInputStream(p)) {
                    for (Certificate c : cf.generateCertificates(in)) {
                        ks.setCertificateEntry("minexa-" + n, c);
                        n++;
                    }
                } catch (Exception ignored) {
                }
            }
        } finally {
            files.close();
        }
        System.out.println("certificates=" + n);
        if (n == 0) {
            System.exit(2);
        }
        try (OutputStream os = Files.newOutputStream(Paths.get(args[1]))) {
            ks.store(os, pass);
        }
        System.out.println("done");
    }
}
"""

        private const val VERIFY_TRUST_STORE_JAVA = """
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.KeyStore;

public class VerifyTrustStore {
    public static void main(String[] args) throws Exception {
        String path = args[0];
        char[] pass = args[1].toCharArray();
        byte[] head = new byte[4];
        try (InputStream in = Files.newInputStream(Paths.get(path))) {
            in.read(head);
        }
        String type = ((head[0] & 0xFF) == 0xFE && (head[1] & 0xFF) == 0xED) ? "JKS" : "PKCS12";
        KeyStore ks = KeyStore.getInstance(type);
        try (InputStream in = Files.newInputStream(Paths.get(path))) {
            ks.load(in, pass);
        }
        System.out.println("entries=" + ks.size());
    }
}
"""
    }
}
