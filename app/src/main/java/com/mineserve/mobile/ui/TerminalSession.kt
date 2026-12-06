package com.mineserve.mobile.ui

import com.mineserve.mobile.data.ProotDistro
import java.util.concurrent.atomic.AtomicLong
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

enum class TerminalSessionType { Minecraft, Container }

/**
 * 终端容器类型（独立运行环境，与 MC 控制台正交）。
 */
sealed interface TerminalContainer {
    /** 稳定标识 key，用于去重、计数与按容器回收会话。 */
    val key: String

    /** 宿主内置原生 Shell（libmksh.so / mksh），无需下载，立即可用。 */
    data object Native : TerminalContainer {
        override val key: String = "native"
    }

    /** 独立 Termux bootstrap 运行环境（filesDir/termux，仅终端页使用）。 */
    data object Termux : TerminalContainer {
        override val key: String = "termux"
    }

    /** PRoot Ubuntu 容器（与 Java / BDS 共用各自发行版 rootfs）。 */
    data class Proot(val distro: ProotDistro) : TerminalContainer {
        override val key: String = "proot-${distro.dirName}"
    }
}

data class TerminalContainerStatus(
    val container: TerminalContainer,
    val ready: Boolean
)

enum class TerminalLogTone { Default, Command, Error, Warning, Info, Debug, Download, Success }

data class TerminalDisplayLine(
    val text: String,
    val tone: TerminalLogTone = TerminalLogTone.Default,
    val id: Long = nextId.incrementAndGet()
) {
    private companion object {
        val nextId = AtomicLong()
    }
}

data class TerminalSession(
    val id: String,
    val name: String,
    val type: TerminalSessionType,
    val container: TerminalContainer? = null,
    val lines: ImmutableList<TerminalDisplayLine> = persistentListOf(),
    val busy: Boolean = false
)
