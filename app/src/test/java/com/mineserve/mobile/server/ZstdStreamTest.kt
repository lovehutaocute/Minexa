package com.mineserve.mobile.server

import com.github.luben.zstd.Zstd
import com.mineserve.mobile.runtime.ArchiveStreams
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

/**
 * 「导入 .tar.zst」与 APT `.deb` 解包所用 zstd 解码器的守卫测试。
 *
 * 使用 `com.github.luben:zstd-jni`（Android 走 16KB 页对齐的 `@aar`，JVM 单测走桌面原生 JAR），
 * 替代已不再兼容 Android 14+ ART 的 `aircompressor`。
 */
class ZstdStreamTest {

    @Test
    fun decodesStandardZstdStream() {
        val payload = ByteArray(64 * 1024) { (it * 31 % 251).toByte() }
        assertRoundTrip(payload)
    }

    @Test
    fun decodesIncompressiblePayload() {
        var seed = 0x12345678
        val payload = ByteArray(32 * 1024) {
            seed = seed * 1103515245 + 12345
            (seed ushr 16).toByte()
        }
        assertRoundTrip(payload)
    }

    private fun assertRoundTrip(payload: ByteArray) {
        val compressed = Zstd.compress(payload)
        assertTrue("压缩结果不应明显大于原文", compressed.size <= payload.size + 64)

        val decoded = ArchiveStreams.openZstd(ByteArrayInputStream(compressed)).use { it.readBytes() }
        assertArrayEquals("解压结果必须与原文逐字节一致", payload, decoded)
    }
}
