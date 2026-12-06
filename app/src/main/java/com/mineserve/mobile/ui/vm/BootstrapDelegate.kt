package com.mineserve.mobile.ui.vm

import com.mineserve.mobile.McApplication
import com.mineserve.mobile.runtime.TermuxEnvState
import kotlinx.coroutines.flow.StateFlow

internal class BootstrapDelegate(
    private val app: McApplication
) {
    val isBootstrapped: StateFlow<Boolean> get() = app.isBootstrapped
    val bootstrapError: StateFlow<String?> get() = app.bootstrapError
    val bootstrapSpeed: StateFlow<Long> get() = app.bootstrapSpeed
    val currentMirrorIndex: StateFlow<Int> get() = app.currentMirrorIndex
    val mirrorSources: List<String> get() = app.mirrorSources

    val termuxEnvState: StateFlow<TermuxEnvState> get() = app.termuxEnvState
    val termuxMirrorSources: List<String> get() = app.termuxMirrorSources

    fun switchBootstrapMirror() {
        android.util.Log.i("McViewModel", "[切换] switchBootstrapMirror 调用, 线程=${Thread.currentThread().name}")
        app.switchBootstrapMirror()
    }

    fun retryBootstrap() {
        app.startBootstrap()
    }

    fun deleteBootstrap() {
        app.deleteBootstrap()
    }

    fun forceDeleteBootstrap() {
        app.forceDeleteBootstrap()
    }

    fun refreshTermuxEnv() {
        app.refreshTermuxEnv()
    }

    fun installTermuxEnv() {
        app.installTermuxEnv()
    }

    fun reinstallTermuxEnv() {
        app.reinstallTermuxEnv()
    }

    fun uninstallTermuxEnv() {
        app.uninstallTermuxEnv()
    }

    fun switchTermuxMirror() {
        app.switchTermuxMirror()
    }
}
