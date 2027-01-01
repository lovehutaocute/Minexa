package com.mineserve.mobile.server

import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.ServerPort
import com.mineserve.mobile.runtime.TermuxRuntime
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates low-power [StandbyPingListener] instances across Mineoxa servers.
 */
object StandbyPingManager {

    private val listeners = ConcurrentHashMap<String, StandbyPingListener>()

    fun targetFor(config: McConfig, termux: TermuxRuntime? = null): StandbyTarget? {
        val active = config.installedCores.find { it.name == config.activeCoreName } ?: return null
        val transport = if (active.core.isBedrock) StandbyTransport.BEDROCK_UDP else StandbyTransport.JAVA_TCP
        val port = config.localPort.takeIf { it in 1..65535 } ?: ServerPort.defaultFor(active.core)
        val rawVersion = active.version.takeIf { it.isNotBlank() && it != "latest" }
            ?: config.mcVersion.takeIf { it.isNotBlank() && it != "latest" }
            ?: if (active.core.isBedrock) "1.21.50" else "1.21.4"
        val maxPlayers = readConfiguredMaxPlayers(active.core, active.dirName, termux) ?: 20
        return StandbyTarget(
            dirName = active.dirName,
            serverName = active.name,
            port = port,
            transport = transport,
            maxPlayers = maxPlayers,
            gameVersion = rawVersion,
            bedrockProtocol = bedrockProtocolFor(rawVersion)
        )
    }

    private fun readConfiguredMaxPlayers(core: ServerCore, dirName: String, termux: TermuxRuntime?): Int? {
        if (termux == null) return null
        return runCatching {
            val raw = if (core == ServerCore.PowerNukkitX) {
                PowerNukkitXConfigManager(termux).read(dirName)["max-players"]
            } else {
                ServerPropertiesManager(termux).readProperties(dirName)["max-players"]
            }
            raw?.trim()?.toIntOrNull()?.takeIf { it in 1..10000 }
        }.getOrNull()
    }

    private fun bedrockProtocolFor(version: String): Int {
        val parts = Regex("\\d+").findAll(version).mapNotNull { it.value.toIntOrNull() }.toList()
        val major = parts.getOrElse(0) { 1 }
        val minor = parts.getOrElse(1) { 21 }
        val patch = parts.getOrElse(2) { 0 }
        return when {
            major > 1 -> 776
            minor >= 21 && patch >= 60 -> 776
            minor >= 21 && patch >= 50 -> 766
            minor >= 21 && patch >= 20 -> 712
            minor >= 21 -> 685
            minor == 20 && patch >= 80 -> 671
            minor == 20 -> 649
            else -> 589
        }
    }

    fun startStandby(
        target: StandbyTarget,
        onLog: (String) -> Unit = {},
        onBindFailed: ((StandbyTarget, Exception) -> Unit)? = null,
        onWake: (StandbyTarget) -> Unit
    ) {
        stopAllExcept(target.dirName)
        val existing = listeners[target.dirName]
        if (existing != null && existing.isRunning() && existing.target == target) {
            return
        }
        stopStandby(target.dirName)
        val listener = StandbyPingListener(
            target = target,
            onWakeRequested = { wokeTarget ->
                listeners.remove(wokeTarget.dirName)
                onWake(wokeTarget)
            },
            onBindFailed = { failedTarget, e ->
                listeners.remove(failedTarget.dirName)
                onBindFailed?.invoke(failedTarget, e)
            },
            onLog = onLog
        )
        listeners[target.dirName] = listener
        listener.start()
    }

    fun stopStandby(dirName: String) {
        listeners.remove(dirName)?.stop()
    }

    fun stopAll() {
        for (key in listeners.keys.toList()) {
            listeners.remove(key)?.stop()
        }
    }

    private fun stopAllExcept(dirName: String) {
        for (key in listeners.keys.toList()) {
            if (key != dirName) {
                listeners.remove(key)?.stop()
            }
        }
    }

    fun isStandbyActive(dirName: String? = null): Boolean {
        return if (dirName != null) {
            listeners[dirName]?.isRunning() == true
        } else {
            listeners.values.any { it.isRunning() }
        }
    }

    fun activeTarget(): StandbyTarget? =
        listeners.values.firstOrNull { it.isRunning() }?.target
}
