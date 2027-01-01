package com.mineserve.mobile.server

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class StandbyPingListenerTest {

    private fun findFreeTcpPort(): Int = ServerSocket(0).use { it.localPort }

    private fun findFreeUdpPort(): Int = DatagramSocket(0).use { it.localPort }

    @Test
    fun javaTcpStatusPingRespondsWithMotdAndWakesTarget() = runBlocking {
        val port = findFreeTcpPort()
        val target = StandbyTarget("server-paper", "Survival", port, StandbyTransport.JAVA_TCP)
        val latch = CountDownLatch(1)
        val woke = AtomicReference<StandbyTarget?>(null)

        val listener = StandbyPingListener(
            target = target,
            onWakeRequested = {
                woke.set(it)
                latch.countDown()
            }
        )
        listener.start()

        var bound = false
        for (i in 0 until 25) {
            if (listener.isListening()) {
                bound = true
                break
            }
            delay(50)
        }
        assertTrue("Expected TCP standby socket to bind on $port", bound)

        Socket("127.0.0.1", port).use { client ->
            client.soTimeout = 4000
            val out = client.getOutputStream()
            val inp = client.getInputStream()

            val hs = ByteArrayOutputStream().apply {
                writeVarInt(this, 0x00)
                writeVarInt(this, 767)
                writeString(this, "127.0.0.1")
                write((port shr 8) and 0xFF)
                write(port and 0xFF)
                writeVarInt(this, 1) // Status
            }.toByteArray()
            writeVarInt(out, hs.size)
            out.write(hs)

            val req = byteArrayOf(0x01, 0x00)
            out.write(req)
            out.flush()

            val respLen = readVarInt(inp)
            assertTrue(respLen > 10)
            assertEquals(0x00, readVarInt(inp))
            val jsonStr = readString(inp)
            assertTrue(jsonStr.contains("Mineoxa Standby"))
            assertTrue(jsonStr.contains("Survival"))
        }

        assertTrue("Expected wake callback to fire", latch.await(3, TimeUnit.SECONDS))
        assertEquals(target, woke.get())
        assertFalse(listener.isRunning())
    }

    @Test
    fun bedrockUdpPingRespondsWithRakNetPongAndWakesTarget() = runBlocking {
        val port = findFreeUdpPort()
        val target = StandbyTarget(
            dirName = "server-bds",
            serverName = "BedrockRealm",
            port = port,
            transport = StandbyTransport.BEDROCK_UDP,
            maxPlayers = 42,
            gameVersion = "1.21.60",
            bedrockProtocol = 776
        )
        val latch = CountDownLatch(1)
        val woke = AtomicReference<StandbyTarget?>(null)

        val listener = StandbyPingListener(
            target = target,
            onWakeRequested = {
                woke.set(it)
                latch.countDown()
            }
        )
        listener.start()

        var bound = false
        for (i in 0 until 25) {
            if (listener.isListening()) {
                bound = true
                break
            }
            delay(50)
        }
        assertTrue("Expected UDP standby socket to bind on $port", bound)

        DatagramSocket().use { client ->
            client.soTimeout = 4000
            val pingPayload = ByteBuffer.allocate(9).apply {
                put(0x01.toByte())
                putLong(123456789L)
            }.array()
            client.send(DatagramPacket(pingPayload, pingPayload.size, InetAddress.getByName("127.0.0.1"), port))

            val recvBuf = ByteArray(1024)
            val respPacket = DatagramPacket(recvBuf, recvBuf.size)
            client.receive(respPacket)
            assertEquals(0x1c, respPacket.data[0].toInt() and 0xFF)
            val str = String(respPacket.data, 0, respPacket.length, Charsets.UTF_8)
            assertTrue(str.contains("MCPE;"))
            assertTrue(str.contains("BedrockRealm"))
            assertTrue(str.contains(";776;1.21.60;0;42;"))
        }

        assertTrue("Expected UDP wake callback to fire", latch.await(3, TimeUnit.SECONDS))
        assertEquals(target, woke.get())
        assertFalse(listener.isRunning())
    }

    @Test
    fun stopClosesListenerWithoutTriggeringWake() = runBlocking {
        val port = findFreeTcpPort()
        val target = StandbyTarget("s1", "Idle", port, StandbyTransport.JAVA_TCP)
        val latch = CountDownLatch(1)

        val listener = StandbyPingListener(target = target, onWakeRequested = { latch.countDown() })
        listener.start()
        for (i in 0 until 20) {
            if (listener.isListening()) break
            delay(50)
        }
        listener.stop()
        assertFalse(listener.isRunning())
        assertFalse(latch.await(200, TimeUnit.MILLISECONDS))
    }

    private fun readVarInt(input: InputStream): Int {
        var value = 0
        var length = 0
        while (true) {
            val b = input.read()
            if (b == -1) throw RuntimeException("EOF")
            value = value or ((b and 0x7F) shl (length * 7))
            length++
            if ((b and 0x80) != 0x80) break
        }
        return value
    }

    private fun writeVarInt(out: OutputStream, value: Int) {
        var v = value
        while (true) {
            if ((v and 0x7F.inv()) == 0) {
                out.write(v)
                return
            } else {
                out.write((v and 0x7F) or 0x80)
                v = v ushr 7
            }
        }
    }

    private fun writeString(out: OutputStream, s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        writeVarInt(out, bytes.size)
        out.write(bytes)
    }

    private fun readString(input: InputStream): String {
        val len = readVarInt(input)
        val buf = ByteArray(len)
        var read = 0
        while (read < len) {
            val n = input.read(buf, read, len - read)
            if (n < 0) break
            read += n
        }
        return String(buf, Charsets.UTF_8)
    }
}
