package com.mineserve.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * 容器内 jar 路径换算的回归测试。
 *
 * ## 背景（issue #4，2026-11 线上反馈）
 * 导入型 Forge 服务端（Forge 1.20.1，启动入口是 `unix_args.txt`，没有入口 jar）
 * 在「PRoot 容器 + Java 17」下点启动**秒崩**，MC 日志一行都没有，崩溃分析只能报
 * 「未能明确归因」。根因是 `File("").relativeTo(serverDir)` 抛
 * `IllegalArgumentException: this and base files have different roots`：
 * 空路径的根是「相对根」，`serverDir` 是绝对根，两者永远不同。
 *
 * 这里的用例锁住三件事：空串不炸、正常路径仍映射正确、越界路径退化成文件名。
 */
class GuestJarPathTest {

    private val guestDir = "/srv/mineserve"
    private val serverDir = File("/storage/emulated/0/Minexa/Minecraftserver/forge1201")

    @Test
    fun blankJarPathYieldsEmptyStringInsteadOfThrowing() {
        // 这就是 issue #4 的崩溃点：Forge/NeoForge 没有入口 jar，传进来的是空串。
        assertEquals("", guestJarPathInContainer("", serverDir, guestDir))
        assertEquals("", guestJarPathInContainer("   ", serverDir, guestDir))
    }

    @Test
    fun jarInsideServerDirMapsToRelativeGuestPath() {
        val jar = File(serverDir, "server.jar").absolutePath
        assertEquals("$guestDir/server.jar", guestJarPathInContainer(jar, serverDir, guestDir))
    }

    @Test
    fun jarInSubdirectoryKeepsRelativeStructure() {
        // 1.12 的 Forge launcher 在 libraries/ 下，相对结构必须保留。
        // 这条同时守住 `relativeTo` 的坑：它在 Windows 上会因为
        // 「this 带盘符 / base 不带盘符」直接抛 different roots，
        // 所以实现里退化成纯字符串前缀比较。
        val jar = File(serverDir, "libraries/net/minecraftforge/forge/1.12.2/forge.jar").absolutePath
        assertEquals(
            "$guestDir/libraries/net/minecraftforge/forge/1.12.2/forge.jar",
            guestJarPathInContainer(jar, serverDir, guestDir)
        )
    }

    @Test
    fun relativeJarPathFallsBackToFileName() {
        // `File("server.jar").relativeTo(绝对目录)` 同样抛 different roots，
        // 但容器工作目录就是 serverDir 的 bind，用文件名依然能启动。
        assertEquals("$guestDir/server.jar", guestJarPathInContainer("server.jar", serverDir, guestDir))
    }

    @Test
    fun jarOutsideServerDirFallsBackToFileName() {
        // 绝不能产出 `$guestDir/../..` 这种越界路径：bind 之外的文件在容器里根本不存在。
        val outside = File("/storage/emulated/0/Download/server.jar").absolutePath
        assertEquals("$guestDir/server.jar", guestJarPathInContainer(outside, serverDir, guestDir))
    }

    @Test
    fun parentEscapeIsNotPropagated() {
        // serverDir 里的软链/`..` 拼接不应把路径带出 bind
        val escaping = File(serverDir, "../other/server.jar").absolutePath
        assertEquals("$guestDir/server.jar", guestJarPathInContainer(escaping, serverDir, guestDir))
    }

    @Test
    fun windowsSeparatorsAreNormalized() {
        // 用户在 PC 上装好再导入时，配置里可能留着反斜杠路径。
        // 换算要按 `\` 也能切成文件名，而不是把整串当名字。
        assertEquals(
            "$guestDir/forge.jar",
            guestJarPathInContainer("D:\\mc\\libs\\forge.jar", serverDir, guestDir)
        )
        assertEquals(
            "$guestDir/build/libs/x.jar",
            guestJarPathInContainer("${serverDir.absolutePath}\\build\\libs\\x.jar", serverDir, guestDir)
        )
    }
}
