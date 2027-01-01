package com.mineserve.mobile.runtime

import android.util.Log
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.JvmFlavor
import com.mineserve.mobile.data.isProotGuestRuntime
import java.io.File

/**
 * Java 版 Minecraft 服务端进程启动器：
 *  - launchMc：分派「PRoot 来宾容器」与「Termux / FCL 原生宿主」两条启动链路
 *  - startMcInProot：在 PRoot Ubuntu 容器内组装 Forge/Vanilla 启动命令并挂接工作目录
 */
internal class JvmProcessLauncher(
    private val paths: RuntimePaths,
    private val executor: CommandExecutor,
    private val logger: RuntimeSessionLogger,
    private val launchCommandBuilder: JvmLaunchCommandBuilder,
    private val trustStoreManager: TrustStoreManager,
    private val prootManager: ProotContainerManager,
    private val startManagedProcess: (ManagedProcessSpec) -> Process
) {
    /** 由持有启动锁的监督器调用，启动指定目录的 Java 版 MC 服务端。 */
    fun launchMc(
        jarPath: String,
        maxHeapMb: Int,
        javaVersion: JavaVersion,
        serverDir: File,
        logFile: File,
        onExit: (Int) -> Unit,
        launchArgs: String?,
        appendNogui: Boolean,
        jvmFlavor: JvmFlavor,
        javaVendor: JavaVendor,
        mobileJvmOptimizationsEnabled: Boolean = true
    ): Process {
        if (isProotGuestRuntime(javaVendor, javaVersion)) {
            if (jvmFlavor == JvmFlavor.PatchedJdk) {
                logger.emitLog(
                    "[startMc] 提示: ${javaVersion.displayName} 运行在 proot 容器内，" +
                        "${NativeLibraryBundler.IPV6_FIX_LIB} 无法注入，IPv6 监听仍不可用"
                )
            }
            return startMcInProot(
                javaVersion = javaVersion,
                javaVendor = javaVendor,
                jarPath = jarPath,
                maxHeapMb = maxHeapMb,
                serverDir = serverDir,
                onExit = onExit,
                launchArgs = launchArgs,
                logFile = logFile,
                appendNogui = appendNogui,
                mobileJvmOptimizationsEnabled = mobileJvmOptimizationsEnabled
            )
        }

        val javaPath = resolveJavaPath(javaVersion, javaVendor) ?: run {
            logger.emitLog(
                "[startMc] 错误: 找不到 ${javaVendor.logName} 的 ${javaVersion.displayName}，" +
                    "请先在「依赖与环境管理」里安装该运行环境"
            )
            throw RuntimeException("java not found: vendor=$javaVendor version=$javaVersion")
        }
        Log.i(TAG, "startMc: resolved java path = $javaPath")
        logger.emitLog("[startMc] java 路径: $javaPath")
        when (javaVendor) {
            JavaVendor.Fcl -> logger.emitLog(
                "[startMc] JVM 实现: FCL 原生 JRE（自带 IPv6 支持，server-ip 可写 ::）"
            )
            JavaVendor.Termux -> when (jvmFlavor) {
                JvmFlavor.TermuxJdk -> logger.emitLog(
                    "[startMc] JVM 实现: Termux JDK（IPv6 监听不可用，server-ip 请留空或 0.0.0.0）"
                )
                JvmFlavor.PatchedJdk -> logger.emitLog(
                    if (paths.ipv6FixLibPath() != null) {
                        "[startMc] JVM 实现: Termux JDK + IPv6 兼容层（${NativeLibraryBundler.IPV6_FIX_LIB} 已注入）"
                    } else {
                        "[startMc] 警告: 缺少 ${NativeLibraryBundler.IPV6_FIX_LIB}（未随 APK 打包），本次 IPv6 监听不可用"
                    }
                )
            }
            JavaVendor.Proot -> logger.emitLog(
                "[startMc] 警告: PRoot 来源不应走宿主 JVM 分支，请检查启动分派"
            )
        }

        val jvmTmpDir = paths.prepareCleanServerTmpDir(serverDir)
        val nativeAccessArg = if (javaVersion == JavaVersion.Java25) "--enable-native-access=ALL-UNNAMED " else ""
        val trustStoreArgs = if (javaVendor == JavaVendor.Termux) {
            val decision = trustStoreManager.javaTrustStoreDecision(javaVersion)
            if (decision.injected) {
                logger.emitLog("[startMc] 使用并集信任库：${decision.args.joinToString(" ")}")
            } else {
                logger.emitLog("[startMc] 未注入并集信任库：${decision.note}（本次 HTTPS 走 JDK 自带 cacerts）")
            }
            decision.args.joinToString(" ") { "'$it'" }
        } else ""

        val launcherBin = FclLaunchSpecBuilder.findLauncherBinary(paths.bundledLibDir)
            ?: throw RuntimeException("缺少原生 JVM 启动器 (${NativeLibraryBundler.LAUNCHER_LIB})，请重新安装应用")
        val hostJvmHome = if (javaVendor == JavaVendor.Termux) {
            paths.jdkHome(javaVersion) ?: File(javaPath).parentFile?.parentFile
        } else {
            File(javaPath).parentFile?.parentFile
        } ?: throw RuntimeException("无法解析 ${javaVendor.logName} JRE 根目录: $javaPath")
        val activeMobileOpts = activeMobileJvmOptimizations(
            javaVersion = javaVersion,
            enabled = mobileJvmOptimizationsEnabled,
            userLaunchArgs = launchArgs
        )
        logMobileOptimizations(mobileJvmOptimizationsEnabled, activeMobileOpts)
        val netherNetArg = NetherNetNativeManager.jvmPropertyArgFor(paths.appContext.filesDir, launchArgs)
        val rawTokens = buildList {
            if (nativeAccessArg.isNotBlank()) add(nativeAccessArg.trim())
            if (trustStoreArgs.isNotBlank()) {
                addAll(JvmArgfileExpander.splitCommandTokens(trustStoreArgs))
            }
            if (netherNetArg != null) {
                add(netherNetArg)
            }
            addAll(
                JvmArgfileExpander.splitCommandTokens(
                    launchCommandBuilder.baseJvmProperties(
                        maxHeapMb = maxHeapMb,
                        javaVersion = javaVersion,
                        mobileOptimizationsEnabled = mobileJvmOptimizationsEnabled,
                        userLaunchArgs = launchArgs
                    )
                )
            )
            add("-Xmx${maxHeapMb}m")
            val tail = launchArgs ?: "-jar $jarPath"
            addAll(JvmArgfileExpander.splitCommandTokens(tail))
            if (appendNogui) add("nogui")
        }
        val extraLibDirs = if (javaVendor == JavaVendor.Termux) paths.nativeRuntimeLibDirs() else emptyList()
        val extraEnv = when (javaVendor) {
            JavaVendor.Termux -> launchCommandBuilder.buildHostTermuxJvmEnv(jvmFlavor)
            JavaVendor.Fcl -> launchCommandBuilder.buildHostFclJvmEnv(jvmFlavor)
            JavaVendor.Proot -> emptyMap()
        }
        val spec = FclLaunchSpecBuilder.build(
            launcherBinary = launcherBin,
            jvmHome = hostJvmHome,
            nativeLibDir = paths.bundledLibDir!!,
            serverDir = serverDir,
            tmpDir = jvmTmpDir,
            jvmArgs = rawTokens,
            baseEnv = executor.termuxEnv(),
            timeZoneId = paths.systemTimeZoneId(),
            extraLibraryDirs = extraLibDirs,
            extraEnv = extraEnv
        )
        val netherNetSummary = if (netherNetArg != null) "native(arm64-v8a)" else "off"
        val envSummary = "[startMc] 启动环境: 来源=${javaVendor.logName} 实现=LibLaunch($jvmFlavor) " +
            "java=${launcherBin.name} jre=${hostJvmHome.name} heaptagfix=内置mallopt(-204) " +
            "nethernet=$netherNetSummary LD_PRELOAD=${extraEnv["LD_PRELOAD"] ?: "(无)"}"
        logger.lastLaunchEnvSummary = envSummary
        logger.emitLog(envSummary)
        Log.i(TAG, envSummary)
        return startManagedProcess(
            ManagedProcessSpec(
                label = if (javaVendor == JavaVendor.Fcl) "mc-fcl" else "mc-termux-native",
                command = spec.argv,
                env = spec.env,
                serverDir = serverDir,
                logFile = logFile,
                captureNativeAbort = true,
                onExit = onExit
            )
        )
    }

    private fun resolveJavaPath(
        version: JavaVersion? = null,
        vendor: JavaVendor = JavaVendor.Termux
    ): String? {
        val resolved = paths.resolveJavaPath(version, vendor)
        if (resolved == null && vendor == JavaVendor.Termux) {
            logger.emitLog("[startMc] 错误: 未找到 ${version?.displayName ?: "OpenJDK"} 安装目录")
        }
        return resolved
    }

    private fun logMobileOptimizations(
        enabled: Boolean,
        active: List<MobileJvmOptimization>
    ) {
        val summary = when {
            !enabled -> "已关闭"
            active.isEmpty() -> "已开启（当前环境无额外注入项）"
            else -> active.joinToString(", ") { it.logTag }
        }
        logger.emitLog("[startMc] 移动端 JVM 优化: $summary")
    }

    private fun startMcInProot(
        javaVersion: JavaVersion,
        javaVendor: JavaVendor,
        jarPath: String,
        maxHeapMb: Int,
        serverDir: File,
        onExit: (Int) -> Unit,
        launchArgs: String?,
        logFile: File,
        appendNogui: Boolean,
        mobileJvmOptimizationsEnabled: Boolean = true
    ): Process {
        val profile = if (javaVendor == JavaVendor.Proot) {
            prootManager.awaitProotProfile(javaVersion)
        } else {
            prootManager.legacyJava8Profile
        }
        if (!prootManager.isContainerJavaReady(profile)) {
            logger.emitLog("[startMc] ${profile.displayName} 运行环境未安装或不完整")
            throw RuntimeException("${profile.displayName} runtime is not ready")
        }
        val guestDir = GUEST_SERVER_DIR
        val guestJar = prootManager.guestJarPath(jarPath, serverDir)
        val guestLaunchArgs = launchArgs?.replace(serverDir.absolutePath, guestDir)
        val isLegacyForgeLaunch = launchArgs?.trim()?.startsWith("-jar") == true &&
            launchArgs.contains("forge-")
        val launchesVerifiedLibraryJar = isLegacyForgeLaunch &&
            launchArgs?.contains("libraries/", ignoreCase = true) == true
        val forgeServerClasspath = if (launchesVerifiedLibraryJar) {
            "forge_jar=\"${'$'}(find libraries/net/minecraftforge/forge -type f -name 'forge-*.jar' -print -quit 2>/dev/null)\"; " +
                "if [ -z \"${'$'}forge_jar\" ]; then echo '[startMc] ${javaVersion.displayName} Forge: launch jar not found in libraries'; exit 1; fi; " +
                "if jar tf \"${'$'}forge_jar\" 2>/dev/null | grep -q 'net/minecraftforge/fml/relauncher/ServerLaunchWrapper.class'; then " +
                "forge_classpath=\"${'$'}(find libraries -type f -name '*.jar' -printf '%p:' 2>/dev/null)${'$'}(find . -maxdepth 1 -type f -name 'minecraft_server.*.jar' -printf '%p:' 2>/dev/null)\"; " +
                "LAUNCH_LEGACY_CP=1; else LAUNCH_LEGACY_CP=0; fi; "
        } else ""
        val forgeLibraryRepair = ""
        val javaArguments = if (launchesVerifiedLibraryJar) {
            "if [ \"${'$'}LAUNCH_LEGACY_CP\" = 1 ]; then " +
                "-cp \"${'$'}forge_classpath\" net.minecraftforge.fml.relauncher.ServerLaunchWrapper; " +
                "else -jar \"${'$'}forge_jar\"; fi"
        } else if (!guestLaunchArgs.isNullOrBlank()) {
            guestLaunchArgs
        } else if (guestJar.isNotEmpty()) {
            "-jar '$guestJar'"
        } else {
            logger.emitLog(
                "[startMc] 未找到可启动入口：目录里既没有入口 JAR，" +
                    "也没有 unix_args.txt / 启动脚本；请重新下载核心或补充入口文件"
            )
            throw RuntimeException("未找到可启动入口（无入口 JAR，也无 unix_args.txt）")
        }
        val activeMobileOpts = activeMobileJvmOptimizations(
            javaVersion = javaVersion,
            enabled = mobileJvmOptimizationsEnabled,
            userLaunchArgs = launchArgs
        )
        logMobileOptimizations(mobileJvmOptimizationsEnabled, activeMobileOpts)
        val javaBin = profile.guestJavaBinaryCandidates.first()
        val command = "export JAVA_HOME=${profile.javaHomeInGuest}; " +
            "export PATH=\"${profile.javaHomeInGuest}/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\"; " +
            "export TMPDIR=/tmp; export HOME=/root; export FONTCONFIG_PATH=/etc/fonts; " +
            "cd '$guestDir' && $forgeLibraryRepair$forgeServerClasspath exec $javaBin " +
            "-Djava.io.tmpdir=/tmp " +
            launchCommandBuilder.baseJvmProperties(
                maxHeapMb = maxHeapMb,
                javaVersion = javaVersion,
                mobileOptimizationsEnabled = mobileJvmOptimizationsEnabled,
                userLaunchArgs = launchArgs
            ) +
            "-Xmx${maxHeapMb}m $javaArguments" + if (appendNogui) " nogui" else ""
        val rootfs = prootManager.containerRootfs(profile)
        val prootTmp = profile.prootTmpDir(paths.installer.rootDir).apply {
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
            profile.hostResolvConf(paths.installer.rootDir),
            "${profile.distro.dirName}-resolv.conf"
        )
        val proot = ProotCommandBuilder.resolveProot(paths.installer.rootDir, paths.bundledLibDir)
        val shellArgs = ProotCommandBuilder.build(
            ProotCommandBuilder.Spec(
                prootPath = proot.absolutePath,
                rootfs = rootfs.absolutePath,
                sharedMemoryPath = sharedMemory.absolutePath,
                resolvConfPath = resolver.absolutePath,
                workDir = "/root",
                killOnExit = true,
                sysvipc = true,
                extraBinds = listOf("${serverDir.absolutePath}:$guestDir"),
                includeDebianFrontend = true,
                includeTimeZone = true,
                shellMode = ProotCommandBuilder.ShellMode.LOGIN,
                command = command,
                equalsStyle = false,
            ),
            timeZoneId = paths.systemTimeZoneId(),
        )
        logger.emitLog("[startMc] ${profile.displayName} PRoot 临时目录: ${prootTmp.absolutePath}")
        Log.i(TAG, "startMc ${profile.displayName} command: $command")
        launchCommandBuilder.assertLaunchCommandComplete(command, "startMcInProot")
        if (isLegacyForgeLaunch) {
            logger.emitLog("[startMc] ${javaVersion.displayName} Forge: validating launch jar from verified library")
        }
        if (launchesVerifiedLibraryJar) {
            logger.emitLog("[startMc] ${javaVersion.displayName} Forge: using ServerLaunchWrapper classpath mode")
        }
        logger.emitLog("[startMc] java 路径: ${profile.displayName} → $javaBin")
        logger.emitLog("[startMc] 正在启动 ${profile.displayName} 服务端...")
        val env = LinkedHashMap(executor.termuxEnv()).apply {
            putAll(prootManager.prootEnvironment())
            put("PROOT_TMP_DIR", prootTmp.absolutePath)
            put("TMPDIR", prootTmp.absolutePath)
        }
        val useDirectProot = paths.nativeProotBinary()?.absolutePath == proot.absolutePath
        return startManagedProcess(
            ManagedProcessSpec(
                label = "mc-ubuntu",
                command = if (useDirectProot) shellArgs else listOf(
                    "/system/bin/sh",
                    "-c",
                    ProotCommandBuilder.toShellScript(shellArgs, prootTmp.absolutePath) { paths.shellQuote(it) }
                ),
                env = env,
                serverDir = serverDir,
                logFile = logFile,
                onExit = { code ->
                    Log.w(TAG, "${profile.displayName} MC process exited code=$code")
                    logger.emitLog("[startMc] ${profile.displayName} 服务端已退出 (exit=$code)")
                    onExit(code)
                }
            )
        )
    }

    companion object {
        private const val TAG = "TermuxRuntime"
        private const val GUEST_SERVER_DIR = TermuxRuntime.GUEST_SERVER_DIR
    }
}
