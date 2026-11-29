package com.mineserve.mobile.server

import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.ServerPort
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates low-power [StandbyPingListener] instances across Minexa servers.
 */
object StandbyPingManager {

    private val listeners = ConcurrentHashMap<String, StandbyPingListener>()

    fun targetFor(config: McConfig): StandbyTarget? {
        val active = config.installedCores.find { it.name == config.activeCoreName } ?: return null
        val transport = if (active.core.isBedrock) StandbyTransport.BEDROCK_UDP else StandbyTransport.JAVA_TCP
        val port = config.localPort.takeIf { it in 1..65535 } ?: ServerPort.defaultFor(active.core)
        return StandbyTarget(
            dirName = active.dirName,
            serverName = active.name,
            port = port,
            transport = transport
        )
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
