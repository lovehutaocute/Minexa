package com.mineserve.mobile.runtime

import com.github.luben.zstd.ZstdInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream

/**
 * 归档流识别与解压入口。
 *
 * 集中封装 zstd / gzip / xz / bzip2 等魔数探测与流构建，避免各处重复实现：
 * - zstd 使用 `com.github.luben:zstd-jni`（Android 走 `@aar` 原生 16KB 对齐库），
 *   彻底替代在 Android 14+ 上因移除 `Unsafe` 常量而崩溃的 `aircompressor`。
 */
object ArchiveStreams {

    /** 打开 zstd 解压流；将底层库加载异常统一包装为 [IOException]。 */
    @Throws(IOException::class)
    fun openZstd(input: InputStream): InputStream {
        return try {
            ZstdInputStream(input)
        } catch (e: Throwable) {
            throw IOException("无法初始化 zstd 解压器: ${e.message}", e)
        }
    }

    /** 按流头魔数自动解压（支持 gz / xz / zst / bz2 / 裸 tar）。 */
    @Throws(IOException::class)
    fun detectAndDecompress(raw: InputStream): InputStream {
        val buffered = raw as? BufferedInputStream ?: BufferedInputStream(raw, 64 * 1024)
        buffered.mark(8)
        val magic = ByteArray(6)
        val len = buffered.read(magic)
        buffered.reset()
        return when {
            len >= 2 && magic[0] == 0x1F.toByte() && magic[1] == 0x8B.toByte() ->
                GzipCompressorInputStream(buffered)
            len >= 6 && magic[0] == 0xFD.toByte() && magic[1] == 0x37.toByte() &&
                magic[2] == 0x7A.toByte() && magic[3] == 0x58.toByte() && magic[4] == 0x5A.toByte() ->
                XZCompressorInputStream(buffered)
            len >= 4 && magic[0] == 0x28.toByte() && magic[1] == 0xB5.toByte() &&
                magic[2] == 0x2F.toByte() && magic[3] == 0xFD.toByte() ->
                openZstd(buffered)
            len >= 3 && magic[0] == 0x42.toByte() && magic[1] == 0x5A.toByte() &&
                magic[2] == 0x68.toByte() ->
                BZip2CompressorInputStream(buffered)
            else -> buffered
        }
    }

    /** 按流头魔数打开 [TarArchiveInputStream]。 */
    @Throws(IOException::class)
    fun openAutoTar(raw: InputStream): TarArchiveInputStream =
        TarArchiveInputStream(detectAndDecompress(raw))
}
