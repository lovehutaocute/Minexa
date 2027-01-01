package com.mineserve.mobile.data.skin.store

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * SukiSU-Nova 主题包（`SKTH`）AES-GCM 流式加解密器（移植自 SukiSU-Nova `ThemePackageCrypto`）。
 */
object SukiThemePackageCrypto {
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'K'.code.toByte(), 'T'.code.toByte(), 'H'.code.toByte())
    const val HEADER_SIZE = 4
    private const val IV_SIZE = 12
    private const val TAG_BIT_LENGTH = 128
    private const val STREAM_BUFFER_SIZE = 256 * 1024

    private val HASH_BYTES = byteArrayOf(
        0x41.toByte(), 0xdc.toByte(), 0x17.toByte(), 0x4e.toByte(), 0x50.toByte(), 0x96.toByte(), 0xb4.toByte(), 0xee.toByte(),
        0x93.toByte(), 0x31.toByte(), 0x1c.toByte(), 0xc8.toByte(), 0x92.toByte(), 0xb1.toByte(), 0x32.toByte(), 0xe2.toByte(),
        0x19.toByte(), 0x61.toByte(), 0x01.toByte(), 0x2b.toByte(), 0x14.toByte(), 0xcf.toByte(), 0x21.toByte(), 0x79.toByte(),
        0x54.toByte(), 0x0f.toByte(), 0x20.toByte(), 0x3c.toByte(), 0xa7.toByte(), 0x2a.toByte(), 0xb9.toByte(), 0xc1.toByte(),
        0xd9.toByte(), 0xcd.toByte(), 0xa5.toByte(), 0x45.toByte(), 0x2e.toByte(), 0x58.toByte(), 0xe6.toByte(), 0xdf.toByte(),
        0x56.toByte(), 0x79.toByte(), 0xa1.toByte(), 0x46.toByte(), 0x4d.toByte(), 0x44.toByte(), 0x0a.toByte(), 0x0a.toByte()
    )

    private val secretKey = SecretKeySpec(HASH_BYTES.copyOfRange(0, 32), "AES")
    private val secureRandom = SecureRandom()

    fun hasValidHeader(bytes: ByteArray): Boolean =
        bytes.size >= MAGIC.size && MAGIC.indices.all { bytes[it] == MAGIC[it] }

    fun encrypt(plainBytes: ByteArray): ByteArray {
        val iv = ByteArray(IV_SIZE)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(TAG_BIT_LENGTH, iv))
        val cipherText = cipher.doFinal(plainBytes)
        val result = ByteArray(MAGIC.size + IV_SIZE + cipherText.size)
        System.arraycopy(MAGIC, 0, result, 0, MAGIC.size)
        System.arraycopy(iv, 0, result, MAGIC.size, IV_SIZE)
        System.arraycopy(cipherText, 0, result, MAGIC.size + IV_SIZE, cipherText.size)
        return result
    }

    fun encryptingStream(output: OutputStream): OutputStream {
        val iv = ByteArray(IV_SIZE)
        secureRandom.nextBytes(iv)
        output.write(MAGIC)
        output.write(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(TAG_BIT_LENGTH, iv))
        return CipherSink(output, cipher)
    }

    fun decrypt(encryptedBytes: ByteArray): ByteArray {
        if (encryptedBytes.size < MAGIC.size + IV_SIZE) {
            error("Invalid SukiSU theme package: payload too small")
        }
        if (!hasValidHeader(encryptedBytes)) {
            error("Invalid SukiSU theme package: header mismatch")
        }
        val iv = ByteArray(IV_SIZE)
        System.arraycopy(encryptedBytes, MAGIC.size, iv, 0, IV_SIZE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BIT_LENGTH, iv))
        return cipher.doFinal(encryptedBytes, MAGIC.size + IV_SIZE, encryptedBytes.size - MAGIC.size - IV_SIZE)
    }

    fun decryptingStream(input: InputStream): InputStream {
        val header = ByteArray(MAGIC.size + IV_SIZE)
        readFully(input, header)
        if (!hasValidHeader(header)) {
            error("Invalid SukiSU theme package: header mismatch")
        }
        val iv = header.copyOfRange(MAGIC.size, MAGIC.size + IV_SIZE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BIT_LENGTH, iv))
        return CipherSource(input, cipher)
    }

    private fun readFully(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) error("Invalid SukiSU theme package: truncated header")
            offset += read
        }
    }

    private class CipherSink(
        private val output: OutputStream,
        private val cipher: Cipher,
    ) : OutputStream() {
        private val buffer = ByteArray(STREAM_BUFFER_SIZE)
        private val singleByte = ByteArray(1)
        private val lock = Any()
        private var buffered = 0
        private var closed = false

        override fun write(b: Int) {
            singleByte[0] = b.toByte()
            write(singleByte, 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (off < 0 || len < 0 || off + len > b.size) throw IndexOutOfBoundsException()
            synchronized(lock) {
                if (closed) throw IOException("Stream closed")
                var offset = off
                var remaining = len
                while (remaining > 0) {
                    val count = minOf(remaining, buffer.size - buffered)
                    System.arraycopy(b, offset, buffer, buffered, count)
                    buffered += count
                    offset += count
                    remaining -= count
                    if (buffered == buffer.size) flushBuffer()
                }
            }
        }

        private fun flushBuffer() {
            if (buffered == 0) return
            val encrypted = cipher.update(buffer, 0, buffered)
            if (encrypted != null && encrypted.isNotEmpty()) output.write(encrypted)
            buffered = 0
        }

        override fun flush() {
            synchronized(lock) {
                if (closed) throw IOException("Stream closed")
                output.flush()
            }
        }

        override fun close() {
            synchronized(lock) {
                if (closed) return
                closed = true
                output.use { out ->
                    flushBuffer()
                    val tail = cipher.doFinal()
                    if (tail != null && tail.isNotEmpty()) out.write(tail)
                    out.flush()
                }
            }
        }
    }

    private class CipherSource(
        private val input: InputStream,
        private val cipher: Cipher,
    ) : InputStream() {
        private val encrypted = ByteArray(STREAM_BUFFER_SIZE)
        private val singleByte = ByteArray(1)
        private var plain = ByteArray(0)
        private var plainOffset = 0
        private var eof = false
        private var closed = false

        override fun read(): Int {
            val count = read(singleByte, 0, 1)
            return if (count < 0) -1 else singleByte[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (off < 0 || len < 0 || off + len > b.size) throw IndexOutOfBoundsException()
            if (len == 0) return 0
            if (closed) throw IOException("Stream closed")
            while (plainOffset >= plain.size) {
                if (eof) return -1
                fill()
            }
            val count = minOf(len, plain.size - plainOffset)
            System.arraycopy(plain, plainOffset, b, off, count)
            plainOffset += count
            return count
        }

        private fun fill() {
            while (true) {
                val read = input.read(encrypted)
                if (read < 0) {
                    eof = true
                    plain = cipher.doFinal()
                    plainOffset = 0
                    return
                }
                if (read == 0) continue
                val decrypted = cipher.update(encrypted, 0, read)
                if (decrypted != null && decrypted.isNotEmpty()) {
                    plain = decrypted
                    plainOffset = 0
                    return
                }
            }
        }

        override fun close() {
            if (closed) return
            try {
                if (!eof) {
                    val sink = ByteArray(64 * 1024)
                    while (read(sink, 0, sink.size) >= 0) {
                        // Drain so GCM verifies the tag.
                    }
                }
            } finally {
                closed = true
                input.close()
            }
        }
    }
}

/**
 * SukiSU-Nova 商店媒体信封（`SKM1`）解密器，用于解开镜像/CNB 直链返回的加密预览图与截图。
 */
object SukiThemeMediaCrypto {
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'K'.code.toByte(), 'M'.code.toByte(), '1'.code.toByte())
    private const val IV_SIZE = 12
    private const val LENGTH_SIZE = 8
    const val HEADER_SIZE = 4 + IV_SIZE + LENGTH_SIZE
    private const val TAG_BIT_LENGTH = 128

    private const val KEY_HEX =
        "13c4b9e823e7bce77af4b5e7add9af20f773cf51c25e968a8ab830f905113b31"

    private val keyBytes: ByteArray = ByteArray(KEY_HEX.length / 2) { index ->
        KEY_HEX.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
    private val secretKey = SecretKeySpec(keyBytes, "AES")

    fun isSealed(prefix: ByteArray): Boolean =
        prefix.size >= MAGIC.size && MAGIC.indices.all { prefix[it] == MAGIC[it] }

    fun decryptIfSealed(bytes: ByteArray): ByteArray =
        if (isSealed(bytes)) decrypt(bytes) else bytes

    fun decrypt(bytes: ByteArray): ByteArray {
        require(bytes.size >= HEADER_SIZE) { "Invalid sealed media payload" }
        require(isSealed(bytes)) { "Invalid sealed media header" }
        val iv = bytes.copyOfRange(4, 16)
        val declared = ByteBuffer.wrap(bytes, 16, LENGTH_SIZE).long
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BIT_LENGTH, iv))
        val plain = try {
            cipher.doFinal(bytes, HEADER_SIZE, bytes.size - HEADER_SIZE)
        } catch (error: GeneralSecurityException) {
            throw IllegalStateException("Sealed media authentication failed", error)
        }
        require(plain.size.toLong() == declared) { "Sealed media length mismatch" }
        return plain
    }
}
