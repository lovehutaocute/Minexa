package com.mineserve.mobile.runtime

import android.os.Build
import android.util.Log
import com.mineserve.mobile.data.BdsContainerProfile
import com.mineserve.mobile.data.ProotContainerProfile
import com.mineserve.mobile.server.BdsElfDeps
import com.mineserve.mobile.server.BdsRuntime
import com.mineserve.mobile.server.BdsSupport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.TimeUnit
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * 基岩版 BDS 服务端进程启动器与容器网络自检器：
 *  - launchBds：按可执行文件架构分派「原生 aarch64 直启」或「PRoot + box64 转译」
 *  - bdsContainerProfile / prepareBdsContainer / verifyBdsBox64：管理固定 Jammy 容器与 box64 自检
 *  - probeBdsNetwork：在 BDS 同款容器内分段探测 DNS / TCP / CA / TLS 握手
 */
internal class BdsProcessLauncher(
    private val paths: RuntimePaths,
    private val executor: CommandExecutor,
    private val logger: RuntimeSessionLogger,
    private val launchCommandBuilder: JvmLaunchCommandBuilder,
    private val prootManager: ProotContainerManager,
    private val startManagedProcess: (ManagedProcessSpec) -> Process
) {
    /** 由持有启动锁的监督器调用，启动指定目录下的 BDS 实例。 */
    fun launchBds(
        dirName: String,
        version: String,
        serverDir: File,
        logFile: File,
        onExit: (Int) -> Unit
    ): Process {
        val entry = File(serverDir, BdsSupport.ENTRY_NAME)
        if (!entry.isFile) throw RuntimeException("BDS 主程序缺失：${entry.absolutePath}")

        val check = BdsSupport.checkLaunch(
            serverDir,
            Build.SUPPORTED_ABIS.toList()
        )
        if (check.needsBox64) {
            return startBdsViaBox64(dirName, version, serverDir, logFile, onExit)
        }

        val cmd = "export PATH='/system/bin:/system/xbin'; " +
            "export LD_LIBRARY_PATH='${serverDir.absolutePath}'; " +
            "export HOME='${paths.installer.rootDir.absolutePath}/home'; " +
            "export TMPDIR='${paths.installer.rootDir.absolutePath}/tmp'; " +
            "cd '${serverDir.absolutePath}' && exec './${entry.name}'"

        Log.i(TAG, "startBds command: $cmd")
        return startManagedProcess(
            ManagedProcessSpec(
                label = "bds",
                command = listOf("/system/bin/sh", "-c", cmd),
                env = mapOf("LD_LIBRARY_PATH" to serverDir.absolutePath),
                serverDir = serverDir,
                logFile = logFile,
                onExit = onExit
            )
        )
    }

    /** BDS 用的容器画像（固定为 Jammy）。 */
    fun bdsContainerProfile(): ProotContainerProfile = BdsContainerProfile

    /** 准备 BDS 用的 glibc 容器（PRoot Ubuntu rootfs + proot 本身）。 */
    suspend fun prepareBdsContainer(
        profile: ProotContainerProfile,
        onProgress: (Int) -> Unit = {}
    ): Boolean = withContext(Dispatchers.IO) {
        prootManager.prepareUbuntuRuntime(profile) { pct -> onProgress(pct) }
    }

    /** 初始化收尾的实测：在容器里真正跑一次 box64。 */
    fun verifyBdsBox64(profile: ProotContainerProfile, bdsRoot: File): String? {
        val guestRoot = BdsRuntime.GUEST_ROOT
        val bind = "${bdsRoot.absolutePath}:$guestRoot"
        val command = "export BOX64_NOBANNER=1; '$guestRoot/box64' -v 2>&1 | grep -qi box64"
        val code = prootManager.runUbuntu(command, 120_000, listOf(bind), profile)
        if (code == 0) return null
        val tail = executor.lastTail.trim().takeLast(300)
        return "容器内执行 box64 失败（exit=$code）" + if (tail.isBlank()) "" else "：$tail"
    }

    /** 在容器里用 box64 启动 BDS。 */
    private fun startBdsViaBox64(
        dirName: String,
        version: String,
        serverDir: File,
        logFile: File,
        onExit: (Int) -> Unit
    ): Process {
        val profile = bdsContainerProfile()
        val prefix = paths.installer.rootDir
        val box64 = BdsRuntime.box64Binary(prefix)
        if (!box64.isFile) {
            throw RuntimeException(
                "BDS 专属运行环境未初始化。请先到「依赖与环境管理 → BDS」点「初始化环境」"
            )
        }
        if (!prootManager.containerRootfsReady(profile)) {
            throw RuntimeException(
                "BDS 运行环境所需的 ${profile.distro.displayName} 容器已不存在。" +
                    "请到「依赖与环境管理 → BDS」重新初始化"
            )
        }
        logger.emitLog("[bds] 正在准备可执行副本（公共存储不可执行，需复制到应用私有目录）")
        var lastPercent = -1
        val payload = BdsRuntime.stageEntry(
            serverDir = serverDir,
            version = version,
            payloadDir = BdsRuntime.payloadDir(prefix, version)
        ) { done, total ->
            if (total > 0) {
                val percent = (done * 100 / total).toInt()
                if (percent / 10 != lastPercent / 10) {
                    lastPercent = percent
                    logger.emitLog("[bds] 复制 bedrock_server $percent%")
                }
            }
        }
        val runDir = BdsRuntime.runDir(prefix, dirName)
        BdsRuntime.prepareRunDir(
            serverDir = serverDir,
            runDir = runDir,
            payloadEntry = payload,
            guestServerDir = GUEST_SERVER_DIR
        )

        val aliases = runCatching {
            val rootfsHost = prootManager.containerRootfs(profile)
            BdsElfDeps.repairAliases(
                entry = File(runDir, BdsRuntime.ENTRY_NAME),
                runDir = runDir,
                guestRunDir = "${BdsRuntime.GUEST_ROOT}/run/$dirName",
                searchDirs = listOf(
                    "/usr/lib/x86_64-linux-gnu",
                    "/lib/x86_64-linux-gnu",
                    "/usr/lib"
                ).map { guest ->
                    BdsElfDeps.LibDir(File(rootfsHost, guest.trimStart('/')), guest)
                } + listOf(
                    BdsElfDeps.LibDir(
                        serverDir,
                        GUEST_SERVER_DIR
                    )
                )
            )
        }.getOrDefault(emptyList())
        aliases.forEach { (alias, real) ->
            logger.emitLog("[bds] 兼容别名：$alias → $real（包内 SONAME 与文件名不一致）")
        }

        val missingDeps = runCatching {
            BdsElfDeps.missingNeeded(
                File(runDir, BdsRuntime.ENTRY_NAME),
                listOf(
                    runDir,
                    serverDir,
                    BdsRuntime.x86LibDir(prefix)
                )
            )
        }.getOrDefault(emptyList())
        if (missingDeps.isNotEmpty()) {
            logger.emitLog(
                "[bds] 注意：该版本还需 x86_64 运行库 ${missingDeps.joinToString()}；" +
                    "回到「BDS 运行环境」点「重新初始化」会自动联网补齐"
            )
        }

        val guestBox64 = "${BdsRuntime.GUEST_ROOT}/box64"
        val guestEntry = "${BdsRuntime.GUEST_ROOT}/run/$dirName/${BdsRuntime.ENTRY_NAME}"
        val guestLibs = "${BdsRuntime.GUEST_ROOT}/x86libs"
        val rcFile = BdsRuntime.box64rcFile(prefix)
        val rcExport = if (rcFile.isFile) {
            "export BOX64_RCFILE='${BdsRuntime.GUEST_ROOT}/${rcFile.name}'; "
        } else ""
        val libExport = "export BOX64_LD_LIBRARY_PATH='$guestLibs:$GUEST_SERVER_DIR:" +
            "${BdsRuntime.GUEST_ROOT}/run/$dirName" +
            ":/usr/lib/x86_64-linux-gnu:/lib/x86_64-linux-gnu'; "
        val command = libExport +
            "export BOX64_NOBANNER=1; " +
            rcExport +
            "cd '$GUEST_SERVER_DIR' && exec '$guestBox64' '$guestEntry'"

        val rootfs = prootManager.containerRootfs(profile)
        val prootTmp = profile.prootTmpDir(prefix).apply {
            mkdirs()
            setReadable(true, false)
            setWritable(true, false)
            setExecutable(true, false)
        }
        val sharedMemory = File(rootfs, "tmp").apply {
            mkdirs()
            setReadable(true, false)
            setWritable(true, false)
            setExecutable(true, false)
        }
        val resolver = prootManager.prepareUbuntuDns(
            rootfs,
            profile.hostResolvConf(prefix),
            "${profile.distro.dirName}-resolv.conf"
        )
        val caCount = BdsRuntime.ensureGuestCaBundle(rootfs)
        when {
            caCount > 0 -> logger.emitLog("[bds] 已为容器补入 $caCount 个 CA 根证书（在线模式需要）")
            caCount == 0 -> logger.emitLog("[bds] 警告：容器缺 CA 根证书且未能补入，在线模式会连不上微软服务")
        }
        val caEnv = if (BdsRuntime.guestCaBundle(rootfs).isFile) {
            listOf(
                "SSL_CERT_FILE=/etc/ssl/certs/ca-certificates.crt",
                "CURL_CA_BUNDLE=/etc/ssl/certs/ca-certificates.crt",
                "SSL_CERT_DIR=/etc/ssl/certs"
            )
        } else emptyList()
        val proot = ProotCommandBuilder.resolveProot(prefix, paths.bundledLibDir)
        val bdsRoot = BdsRuntime.rootDir(prefix)
        val shellArgs = ProotCommandBuilder.build(
            ProotCommandBuilder.Spec(
                prootPath = proot.absolutePath,
                rootfs = rootfs.absolutePath,
                sharedMemoryPath = sharedMemory.absolutePath,
                resolvConfPath = resolver.absolutePath,
                workDir = "/root",
                killOnExit = true,
                sysvipc = true,
                extraBinds = listOf(
                    "${bdsRoot.absolutePath}:${BdsRuntime.GUEST_ROOT}",
                    "${serverDir.absolutePath}:$GUEST_SERVER_DIR",
                ),
                extraEnv = caEnv,
                includeDebianFrontend = true,
                includeTimeZone = true,
                shellMode = ProotCommandBuilder.ShellMode.LOGIN,
                command = command,
                equalsStyle = false,
            ),
            timeZoneId = paths.systemTimeZoneId(),
        )
        launchCommandBuilder.assertLaunchCommandComplete(command, "startBdsViaBox64", requireLauncherMarker = false)
        Log.i(TAG, "startBdsViaBox64 command: $command")
        logger.emitLog("[bds] 正在以 box64 转译启动 BDS ${version}（首次启动较慢，转译执行性能低于原生）")
        logger.emitLog("[bds] 若见到 box64 的 Loading needed libs 提示可忽略，以出现 Starting Server 为准")
        return startManagedProcess(
            ManagedProcessSpec(
                label = "bds-box64",
                command = buildProotCommandLine(proot, shellArgs, prootTmp),
                env = buildProotEnv(prootTmp),
                serverDir = serverDir,
                logFile = logFile,
                watchBdsQuitGuard = true,
                onExit = onExit
            )
        )
    }

    /** 在 BDS 用的同一个 PRoot 容器里做一次出网自检。 */
    suspend fun probeBdsNetwork(dirName: String?): List<String> = withContext(Dispatchers.IO) {
        val profile = bdsContainerProfile()
        val prefix = paths.installer.rootDir
        val rootfs = prootManager.containerRootfs(profile)
        if (!prootManager.containerRootfsReady(profile)) {
            return@withContext listOf("容器未就绪：请先在「依赖与环境管理 → BDS」初始化环境")
        }
        val proot = paths.nativeProotBinary()
            ?: listOf(File(prefix, "bin/proot"), File(prefix, "usr/bin/proot"))
                .firstOrNull { it.isFile && it.canExecute() }
            ?: return@withContext listOf("proot 不可用：请重新初始化 BDS 环境")

        val prootTmp = profile.prootTmpDir(prefix).apply { mkdirs() }
        val sharedMemory = File(rootfs, "tmp").apply { mkdirs() }
        val resolver = prootManager.prepareUbuntuDns(
            rootfs,
            profile.hostResolvConf(prefix),
            "${profile.distro.dirName}-resolv.conf"
        )
        val caPems = BdsRuntime.ensureGuestCaBundle(rootfs)

        val script = """
            echo "容器时间: ${'$'}(date -u '+%Y-%m-%d %H:%M:%S UTC')"
            echo "DNS 配置:"
            sed 's/^/  /' /etc/resolv.conf 2>/dev/null || echo "  (读不到 /etc/resolv.conf)"
            if [ -s /etc/ssl/certs/ca-certificates.crt ]; then
              echo "CA 证书: ${'$'}(wc -c < /etc/ssl/certs/ca-certificates.crt) 字节"
            else
              echo "CA 证书: 缺失"
            fi
            for h in api.minecraftservices.com user.auth.xboxlive.com xsts.auth.xboxlive.com multiplayer.minecraft.net; do
              ip=${'$'}(getent ahostsv4 "${'$'}h" 2>/dev/null | awk 'NR==1{print ${'$'}1}')
              if [ -z "${'$'}ip" ]; then
                ip=${'$'}(getent hosts "${'$'}h" 2>/dev/null | awk 'NR==1{print ${'$'}1}')
              fi
              if [ -z "${'$'}ip" ]; then
                echo "DNS 失败: ${'$'}h"
                continue
              fi
              echo "DNS ok: ${'$'}h -> ${'$'}ip"
              if timeout 8 bash -c "exec 3<>/dev/tcp/${'$'}ip/443" 2>/dev/null; then
                echo "TCP ok: ${'$'}h:443"
              else
                echo "TCP 失败: ${'$'}h:443"
              fi
            done
        """.trimIndent()

        val conditionalBinds = buildList {
            dirName?.let { name ->
                val serverDir = paths.serverDirFor(name)
                if (serverDir.isDirectory) add("${serverDir.absolutePath}:$GUEST_SERVER_DIR")
            }
        }
        val args = ProotCommandBuilder.build(
            ProotCommandBuilder.Spec(
                prootPath = proot.absolutePath,
                rootfs = rootfs.absolutePath,
                sharedMemoryPath = sharedMemory.absolutePath,
                resolvConfPath = resolver.absolutePath,
                workDir = "/root",
                killOnExit = true,
                sysvipc = true,
                extraBinds = conditionalBinds,
                includeDebianFrontend = false,
                includeTimeZone = false,
                shellMode = ProotCommandBuilder.ShellMode.LOGIN,
                command = script,
                equalsStyle = false,
            ),
            timeZoneId = null,
        )

        val process = try {
            val cmdList = buildProotCommandLine(proot, args, prootTmp)
            ProcessBuilder(cmdList).apply {
                redirectErrorStream(true)
                environment().putAll(buildProotEnv(prootTmp))
            }.start()
        } catch (e: Exception) {
            return@withContext listOf("自检启动失败：${e.message}")
        }

        val lines = Collections.synchronizedList(mutableListOf<String>())
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    if (line.isNotBlank()) lines.add(line.trim())
                }
            }
        }.apply { isDaemon = true; start() }

        val finished = runCatching {
            process.waitFor(120, TimeUnit.SECONDS)
        }.getOrDefault(false)
        if (!finished) {
            runCatching { process.destroy() }
            runCatching { process.destroyForcibly() }
            lines.add("自检超时（120s），已中止")
        }
        reader.join(3000)
        val out = lines.toList().toMutableList()
        out += if (caPems > 0) {
            "CA 修复: 已从系统根证书补入 $caPems 个（容器原先缺失）"
        } else if (caPems == 0) {
            "CA 修复: 系统里也没找到根证书，无法补入"
        } else {
            "CA 修复: 已有可用 bundle，未改动"
        }
        for (host in TLS_PROBE_HOSTS) {
            val result = probeTlsHandshake(host)
            out += if (result == "ok") "TLS ok: $host" else "TLS 失败: $host（$result）"
        }
        out.toList()
    }

    private fun buildProotCommandLine(proot: File, shellArgs: List<String>, prootTmp: File): List<String> {
        val useDirectProot = paths.nativeProotBinary()?.absolutePath == proot.absolutePath
        return if (useDirectProot) {
            shellArgs
        } else {
            listOf(
                "/system/bin/sh",
                "-c",
                ProotCommandBuilder.toShellScript(shellArgs, prootTmp.absolutePath) { paths.shellQuote(it) }
            )
        }
    }

    private fun buildProotEnv(prootTmp: File): Map<String, String> =
        LinkedHashMap(executor.termuxEnv()).apply {
            putAll(prootManager.prootEnvironment())
            put("PROOT_TMP_DIR", prootTmp.absolutePath)
            put("TMPDIR", prootTmp.absolutePath)
        }

    /** 对单个域名做一次真实的 TLS 握手（带 SNI），返回 "ok" 或失败原因 */
    private fun probeTlsHandshake(host: String, timeoutMs: Int = 8000): String {
        val socket = try {
            (SSLSocketFactory.getDefault().createSocket()) as SSLSocket
        } catch (e: Exception) {
            return "无法创建 TLS 套接字：${e.message}"
        }
        return try {
            socket.soTimeout = timeoutMs
            socket.connect(InetSocketAddress(host, 443), timeoutMs)
            socket.sslParameters = socket.sslParameters.apply {
                serverNames = listOf(SNIHostName(host))
            }
            socket.startHandshake()
            "ok"
        } catch (e: Exception) {
            (e.message ?: e.javaClass.simpleName).take(80)
        } finally {
            runCatching { socket.close() }
        }
    }

    companion object {
        private const val TAG = "TermuxRuntime"
        private const val GUEST_SERVER_DIR = TermuxRuntime.GUEST_SERVER_DIR

        /** 在线模式启动时 BDS 一定会碰的四个域名 */
        private val TLS_PROBE_HOSTS = listOf(
            "api.minecraftservices.com",
            "user.auth.xboxlive.com",
            "xsts.auth.xboxlive.com",
            "multiplayer.minecraft.net"
        )
    }
}
