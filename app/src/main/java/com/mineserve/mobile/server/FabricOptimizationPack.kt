package com.mineserve.mobile.server

import android.util.Log
import com.mineserve.mobile.data.MultiSourceDownload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Fabric 手机服务端优化包单条模组规格。
 */
data class FabricOptModSpec(
    val slug: String,
    val displayName: String,
    val summary: String,
    val defaultSelected: Boolean = true
)

/**
 * Fabric 手机优化包安装汇总。
 */
data class FabricOptPackResult(
    val installed: List<String>,
    val skipped: List<String>,
    val failed: List<String>
)

/**
 * Fabric 手机端专属服务端优化包（8 款主流服务端纯优化模组，原版客户端无需安装任何模组即可直连）。
 *
 * 动态从 Modrinth 拉取与目标 MC 版本严格匹配的 Fabric 构建；
 * 若个别模组尚未适配最新 MC 版本，自动跳过并记录，绝不中断建服流程。
 */
object FabricOptimizationPack {

    private const val TAG = "FabricOptPack"

    val MODS: List<FabricOptModSpec> = listOf(
        FabricOptModSpec("lithium", "Lithium", "物理、AI、区块与 Tick 逻辑全面加速"),
        FabricOptModSpec("ferrite-core", "FerriteCore", "大幅压缩方块状态内存占用，缓解手机爆内存"),
        FabricOptModSpec("krypton", "Krypton", "优化 Netty 网络发包与压缩栈，降低联机延迟"),
        FabricOptModSpec("c2me-fabric", "C2ME", "多线程并行区块加载与生成，跑图不卡顿"),
        FabricOptModSpec("scalablelux", "ScalableLux", "重写光照引擎，显著降低区块光照计算耗时"),
        FabricOptModSpec("vmp-fabric", "Very Many Players", "优化高实体与多人场景下的 Tick 调度"),
        FabricOptModSpec("alternate-current", "Alternate Current", "高效红石算法，减少红石高频卡顿"),
        FabricOptModSpec("servercore", "ServerCore", "动态视距、刷怪与实体激活范围自适应调优")
    )

    suspend fun installToServer(
        serverDir: File,
        mcVersion: String,
        selectedSlugs: Set<String> = MODS.map { it.slug }.toSet(),
        onProgress: (AddonDownloadProgress) -> Unit = {}
    ): FabricOptPackResult = withContext(Dispatchers.IO) {
        val modsDir = File(serverDir, "mods").apply { mkdirs() }
        val targets = MODS.filter { it.slug in selectedSlugs }
        val installed = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val failed = mutableListOf<String>()
        val total = targets.size.coerceAtLeast(1)

        targets.forEachIndexed { idx, spec ->
            val artifact = GeyserSetupManager.resolveModrinthArtifact(
                slug = spec.slug,
                displayName = spec.displayName,
                mcVersion = mcVersion,
                loaders = listOf("fabric"),
                strictMcVersion = true
            )
            if (artifact == null) {
                skipped += "${spec.displayName}（暂无 $mcVersion 版本）"
                return@forEachIndexed
            }

            val targetFile = File(modsDir, artifact.fileName)
            val sourceLabel = artifact.sources.firstOrNull()?.label ?: "Modrinth"
            onProgress(
                AddonDownloadProgress(
                    itemIndex = idx + 1,
                    totalItems = total,
                    displayName = spec.displayName,
                    fileName = artifact.fileName,
                    downloadedBytes = 0L,
                    totalBytes = -1L,
                    speedBps = 0L,
                    sourceLabel = sourceLabel
                )
            )
            runCatching {
                MultiSourceDownload.download(
                    sources = artifact.sources,
                    target = targetFile,
                    perSourceTimeoutMs = 60_000L,
                    overallTimeoutMs = 120_000L,
                    onProgress = { downloaded, totalBytes, speed ->
                        onProgress(
                            AddonDownloadProgress(
                                itemIndex = idx + 1,
                                totalItems = total,
                                displayName = spec.displayName,
                                fileName = artifact.fileName,
                                downloadedBytes = downloaded,
                                totalBytes = totalBytes,
                                speedBps = speed,
                                sourceLabel = sourceLabel
                            )
                        )
                    },
                    validate = { f -> GeyserSetupManager.validateDownloadedJar(f, expectedSha1 = artifact.expectedSha1) }
                )
            }.onSuccess {
                installed += spec.displayName
            }.onFailure { err ->
                Log.w(TAG, "Opt mod ${spec.displayName} failed: ${err.message}")
                failed += "${spec.displayName}（下载失败）"
            }
        }

        FabricOptPackResult(installed, skipped, failed)
    }
}
