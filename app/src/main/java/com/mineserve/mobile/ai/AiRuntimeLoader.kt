package com.mineserve.mobile.ai

import android.content.Context
import com.mineserve.ai.api.AiApiContract
import com.mineserve.ai.api.AiRuntimeEntryPoint
import dalvik.system.DexClassLoader
import java.io.File

/**
 * 动态加载按需下载的 `ai-agent-runtime.dex`（0444 只读合规）。
 *
 * - 生产环境通过 [DexClassLoader] 加载已验证的只读 DEX；
 * - 单元测试（JVM/Robolectric）允许通过 [testEntryPointOverride] 注入测试类路径中的运行时，
 *   验证宿主与运行时契约的端到端交互而不依赖 ART DEX 加载器。
 */
class AiRuntimeLoader(
    private val context: Context,
    private val installer: AiComponentInstaller,
    private val testEntryPointOverride: (() -> AiRuntimeEntryPoint?)? = null
) {
    private val lock = Any()
    private var cachedDexStamp: String? = null
    private var cachedEntryPoint: AiRuntimeEntryPoint? = null

    fun loadOrNull(): AiRuntimeEntryPoint? = runCatching { loadOrThrow() }.getOrNull()

    fun loadOrThrow(): AiRuntimeEntryPoint = synchronized(lock) {
        testEntryPointOverride?.invoke()?.let { return it }

        val dexFile = installer.runtimeDexFile
        if (!dexFile.isFile || dexFile.length() < 112L) {
            throw IllegalStateException("AI Agent 运行时组件尚未下载，请先联网安装 AI 组件")
        }
        if (dexFile.canWrite()) {
            dexFile.setWritable(false, false)
            dexFile.setReadOnly()
        }
        val stamp = "${dexFile.name}:${dexFile.length()}:${dexFile.lastModified()}"
        cachedEntryPoint?.let { ep ->
            if (cachedDexStamp == stamp) return ep
        }

        val optRoot = File(context.codeCacheDir, "ai-agent-dex-opt").apply { mkdirs() }
        val optDir = File(optRoot, dexFile.nameWithoutExtension).apply { mkdirs() }
        pruneObsoleteOptDirs(optRoot, keepDirName = optDir.name)
        val loader = DexClassLoader(
            dexFile.absolutePath,
            optDir.absolutePath,
            null,
            context.classLoader
        )
        val cls = loader.loadClass(AiApiContract.RUNTIME_ENTRY_CLASS)
        val instance = cls.getDeclaredConstructor().newInstance() as? AiRuntimeEntryPoint
            ?: throw IllegalStateException("加载的类未实现 AiRuntimeEntryPoint 契约")
        if (instance.abiVersion != AiApiContract.ABI_VERSION) {
            throw IllegalStateException(
                "运行时 ABI 版本不匹配：期望 ${AiApiContract.ABI_VERSION}，实际 ${instance.abiVersion}"
            )
        }
        cachedEntryPoint = instance
        cachedDexStamp = stamp
        instance
    }

    fun invalidate() = synchronized(lock) {
        cachedEntryPoint = null
        cachedDexStamp = null
    }

    private fun pruneObsoleteOptDirs(optRoot: File, keepDirName: String) {
        optRoot.listFiles()?.forEach { child ->
            if (child.name != keepDirName) {
                runCatching { child.deleteRecursively() }
            }
        }
    }
}
