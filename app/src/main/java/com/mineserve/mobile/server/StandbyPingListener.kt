package com.mineserve.mobile.server

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

enum class StandbyTransport {
    JAVA_TCP,
    BEDROCK_UDP
}

data class StandbyTarget(
    val dirName: String,
    val serverName: String,
    val port: Int,
    val transport: StandbyTransport,
    val maxPlayers: Int = 20,
    val gameVersion: String = "1.21.4",
    val bedrockProtocol: Int = 748
)

/**
 * Low-power standby socket listener.
 *
 * Binds lightweight TCP (Java SLP) or UDP (Bedrock RakNet Unconnected Ping)
 * listeners on the stopped server's port, responds with a standby MOTD, and triggers
 * [onWakeRequested] when a Minecraft client queries or connects.
 */
class StandbyPingListener(
    val target: StandbyTarget,
    private val onWakeRequested: (StandbyTarget) -> Unit,
    private val onBindFailed: ((StandbyTarget, Exception) -> Unit)? = null,
    private val onLog: (String) -> Unit = {}
) {
    companion object {
        private const val MAX_BIND_ATTEMPTS = 30
        private const val BIND_RETRY_DELAY_MS = 500L
        private const val MAX_HANDSHAKE_PACKET_BYTES = 4096

        private val RAKNET_MAGIC = byteArrayOf(
            0x00.toByte(), 0xff.toByte(), 0xff.toByte(), 0x00.toByte(),
            0xfe.toByte(), 0xfe.toByte(), 0xfe.toByte(), 0xfe.toByte(),
            0xfd.toByte(), 0xfd.toByte(), 0xfd.toByte(), 0xfd.toByte(),
            0x12.toByte(), 0x34.toByte(), 0x56.toByte(), 0x78.toByte()
        )
    }

    private val running = AtomicBoolean(false)
    private val tcpBound = AtomicBoolean(false)
    private val udpBound = AtomicBoolean(false)
    @Volatile
    private var tcpServerSocket: ServerSocket? = null
    @Volatile
    private var udpSocket: DatagramSocket? = null
    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.IO + job)
    private val serverGuid: Long by lazy {
        val bits = UUID.nameUUIDFromBytes(target.dirName.toByteArray(Charsets.UTF_8)).mostSignificantBits
        if (bits == 0L) 0x123456789ABCDEF0L else bits
    }

    fun isRunning(): Boolean = running.get()

    fun isListening(): Boolean = running.get() && (tcpBound.get() || udpBound.get())

    fun start() {
        if (!running.compareAndSet(false, true)) return

        when (target.transport) {
            StandbyTransport.JAVA_TCP -> scope.launch { startTcpListener() }
            StandbyTransport.BEDROCK_UDP -> scope.launch { startUdpListener() }
        }
    }

    fun stop() {
        if (running.compareAndSet(true, false)) {
            closeSockets()
            scope.cancel()
        }
    }

    private suspend fun startTcpListener() {
        var attempts = 0
        var ss: ServerSocket? = null

        while (running.get() && attempts < MAX_BIND_ATTEMPTS) {
            var candidate: ServerSocket? = null
            try {
                candidate = ServerSocket()
                candidate.reuseAddress = true
                candidate.bind(InetSocketAddress(target.port))
                ss = candidate
                tcpServerSocket = candidate
                tcpBound.set(true)
                onLog("[standby] TCP 待机监听已启动，端口 ${target.port}")
                break
            } catch (_: SocketException) {
                runCatching { candidate?.close() }
                attempts++
                delay(BIND_RETRY_DELAY_MS)
            } catch (e: Exception) {
                runCatching { candidate?.close() }
                onBindFailed?.invoke(target, e)
                return
            }
        }

        if (ss == null || ss.isClosed) {
            onBindFailed?.invoke(
                target,
                java.net.BindException("Standby TCP port ${target.port} in use after $MAX_BIND_ATTEMPTS retries")
            )
            return
        }

        try {
            while (running.get() && !ss.isClosed) {
                val clientSocket = try {
                    ss.accept()
                } catch (_: Exception) {
                    break
                }
                handleTcpClient(clientSocket)
            }
        } finally {
            runCatching { ss.close() }
            if (tcpServerSocket === ss) {
                tcpServerSocket = null
                tcpBound.set(false)
            }
        }
    }

    private fun handleTcpClient(socket: Socket) {
        scope.launch {
            var isMinecraftHandshake = false
            try {
                socket.soTimeout = 3000
                val input = socket.getInputStream()
                val dataIn = DataInputStream(input)
                val output = socket.getOutputStream()

                val packetLen = readVarInt(input)
                if (packetLen in 1..MAX_HANDSHAKE_PACKET_BYTES) {
                    val packetId = readVarInt(input)
                    if (packetId == 0x00) {
                        readVarInt(input) // protocolVersion
                        val addressLen = readVarInt(input)
                        if (addressLen in 0..255) {
                            val addressBytes = ByteArray(addressLen)
                            if (addressLen > 0) dataIn.readFully(addressBytes)
                            val port = dataIn.readUnsignedShort()
                            val nextState = readVarInt(input)
                            if (port > 0 && (nextState == 1 || nextState == 2)) {
                                isMinecraftHandshake = true
                                if (nextState == 1) {
                                    val reqLen = readVarInt(input)
                                    if (reqLen > 0) {
                                        val reqId = readVarInt(input)
                                        if (reqId == 0x00) {
                                            val motdJson = buildStatusJson()
                                            sendPacket(output, 0x00) { packetOut ->
                                                writeString(packetOut, motdJson)
                                            }
                                            try {
                                                val pingLen = readVarInt(input)
                                                if (pingLen == 9) {
                                                    val pingId = readVarInt(input)
                                                    if (pingId == 0x01) {
                                                        val payload = ByteArray(8)
                                                        dataIn.readFully(payload)
                                                        sendPacket(output, 0x01) { packetOut ->
                                                            packetOut.write(payload)
                                                        }
                                                    }
                                                }
                                            } catch (_: Exception) {
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { socket.close() }
                if (isMinecraftHandshake) {
                    triggerWake()
                }
            }
        }
    }

    private suspend fun startUdpListener() {
        val bedrockPort = target.port.takeIf { it in 1..65535 } ?: 19132
        var attempts = 0
        var ds: DatagramSocket? = null

        while (running.get() && attempts < MAX_BIND_ATTEMPTS) {
            var candidate: DatagramSocket? = null
            try {
                candidate = DatagramSocket(null)
                candidate.reuseAddress = true
                candidate.bind(InetSocketAddress(bedrockPort))
                ds = candidate
                udpSocket = candidate
                udpBound.set(true)
                onLog("[standby] UDP 待机监听已启动，端口 $bedrockPort")
                break
            } catch (_: SocketException) {
                runCatching { candidate?.close() }
                attempts++
                delay(BIND_RETRY_DELAY_MS)
            } catch (e: Exception) {
                runCatching { candidate?.close() }
                onBindFailed?.invoke(target, e)
                return
            }
        }

        if (ds == null || ds.isClosed) {
            onBindFailed?.invoke(
                target,
                java.net.BindException("Standby UDP port $bedrockPort in use after $MAX_BIND_ATTEMPTS retries")
            )
            return
        }

        try {
            val buf = ByteArray(1500)
            while (running.get() && !ds.isClosed) {
                val packet = DatagramPacket(buf, buf.size)
                try {
                    ds.receive(packet)
                    handleUdpPacket(ds, packet, bedrockPort)
                } catch (_: Exception) {
                    break
                }
            }
        } finally {
            runCatching { ds.close() }
            if (udpSocket === ds) {
                udpSocket = null
                udpBound.set(false)
            }
        }
    }

    private fun handleUdpPacket(ds: DatagramSocket, packet: DatagramPacket, bedrockPort: Int) {
        val data = packet.data
        val len = packet.length
        if (len < 1) return

        val packetId = data[0].toInt() and 0xFF
        if (packetId == 0x01 || packetId == 0x02) {
            runCatching {
                val clientTime = if (len >= 9) {
                    ByteBuffer.wrap(data, 1, 8).long
                } else {
                    System.currentTimeMillis()
                }
                val cleanName = target.serverName.replace(";", "")
                val safeVersion = target.gameVersion.replace(";", "")
                val maxPlayers = target.maxPlayers.coerceAtLeast(1)
                val motd = "MCPE;§e⚡ $cleanName (Standby);${target.bedrockProtocol};$safeVersion;0;$maxPlayers;$serverGuid;Mineoxa;Survival;1;$bedrockPort;$bedrockPort;"
                val motdBytes = motd.toByteArray(Charsets.UTF_8)

                val pongBuffer = ByteBuffer.allocate(1 + 8 + 8 + 16 + 2 + motdBytes.size)
                pongBuffer.put(0x1c.toByte())
                pongBuffer.putLong(clientTime)
                pongBuffer.putLong(serverGuid)
                pongBuffer.put(RAKNET_MAGIC)
                pongBuffer.putShort(motdBytes.size.toShort())
                pongBuffer.put(motdBytes)

                val pongBytes = pongBuffer.array()
                ds.send(DatagramPacket(pongBytes, pongBytes.size, packet.socketAddress))
            }
            triggerWake()
        } else if (packetId == 0x05) {
            triggerWake()
        }
    }

    private fun triggerWake() {
        if (running.compareAndSet(true, false)) {
            onLog("[standby] 检测到玩家 Ping/连接，正在自动唤醒服务器 ${target.serverName}…")
            closeSockets()
            scope.cancel()
            onWakeRequested(target)
        }
    }

    private fun closeSockets() {
        runCatching { tcpServerSocket?.close() }
        tcpServerSocket = null
        tcpBound.set(false)

        runCatching { udpSocket?.close() }
        udpSocket = null
        udpBound.set(false)
    }

    private fun buildStatusJson(): String {
        val escapedName = target.serverName
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", " ")
            .replace("\r", " ")
        val escapedVer = target.gameVersion
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        val maxPlayers = target.maxPlayers.coerceAtLeast(1)
        return """{"version":{"name":"Mineoxa Standby ($escapedVer)","protocol":-1},"players":{"max":$maxPlayers,"online":0,"sample":[]},"description":{"text":"§e⚡ $escapedName (Standby)\n§aPinging wakes the server..."}}"""
    }

    private fun readVarInt(input: InputStream): Int {
        var value = 0
        var length = 0
        while (true) {
            val currentByte = input.read()
            if (currentByte == -1) throw EOFException("VarInt stream ended prematurely")
            value = value or ((currentByte and 0x7F) shl (length * 7))
            length++
            if (length > 5) throw RuntimeException("VarInt is too big")
            if ((currentByte and 0x80) != 0x80) break
        }
        return value
    }

    private fun writeVarInt(output: OutputStream, value: Int) {
        var v = value
        while (true) {
            if ((v and 0x7F.inv()) == 0) {
                output.write(v)
                return
            } else {
                output.write((v and 0x7F) or 0x80)
                v = v ushr 7
            }
        }
    }

    private fun writeString(output: OutputStream, str: String) {
        val bytes = str.toByteArray(Charsets.UTF_8)
        writeVarInt(output, bytes.size)
        output.write(bytes)
    }

    private fun sendPacket(output: OutputStream, packetId: Int, block: (OutputStream) -> Unit) {
        val payloadStream = ByteArrayOutputStream()
        writeVarInt(payloadStream, packetId)
        block(payloadStream)
        val payload = payloadStream.toByteArray()
        writeVarInt(output, payload.size)
        output.write(payload)
        output.flush()
    }
}
