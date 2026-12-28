package com.mineserve.mobile.server.tunnel

/**
 * STUN 直连的可用性结论。
 */
enum class StunVerdict {
    /** 尚未探测过。 */
    Unknown,

    /** 探测成功，且映射地址是公网地址 —— 全锥形 NAT 场景下最理想的结果。 */
    PublicDirect,

    /** 探测到了映射，但地址是内网 / CGNAT —— 外网必然连不进来，直连不可用。 */
    NonPublicAddress,

    /** 所有 STUN 服务器都不可用（连不上、不回包、被拒）。 */
    Unreachable,

    /** 拿到了公网映射，但没能在该端口上建立监听，该地址实际不可用。 */
    BindFailed
}

/**
 * 同端口双 STUN 交叉验证得出的 NAT 映射类型。
 */
enum class StunNatType {
    /** 尚未验证（如仅配置了单台服务器，或第二台验证超时）。 */
    Unknown,

    /** 端点独立映射（全锥形/锥形 NAT）：对不同外部服务器保持同一个公网端口，适合打洞。 */
    Cone,

    /** 对称型 NAT（NAT4）：对不同目标分配不同外网端口，纯 STUN 直连通常无法穿透。 */
    Symmetric
}

/**
 * 探测失败的原因分类。
 */
enum class StunFailCategory {
    /** 未失败。 */
    None,

    /** TCP 都连不上：DNS 失败、被防火墙拦、服务器下线。 */
    Unreachable,

    /** TCP 能连上但不回 STUN 响应 —— 典型的「只支持 UDP 的 STUN 服务器」。 */
    NoResponse,

    /** 服务器回了 ERROR-CODE。 */
    ServerRejected,

    /** 响应里没有可用的映射地址。 */
    NoMapping,

    /** 有响应，但地址不是公网地址（内网 / CGNAT / 保留段）。 */
    NonPublicAddress,

    /** 映射端口无法监听。 */
    BindFailed
}

/**
 * STUN 直连的运行期诊断快照，供「STUN 直连」卡片展示。
 */
data class StunDiagnostics(
    /** 当前结论。 */
    val verdict: StunVerdict = StunVerdict.Unknown,

    /** 最近一次探测失败的原因分类（成功时为 [StunFailCategory.None]）。 */
    val failCategory: StunFailCategory = StunFailCategory.None,

    /** 探测到的公网映射地址 `host:port`；未成功时为空。 */
    val publicAddress: String = "",

    /** 映射端口（NAT 内侧端点，也是监听端口）。 */
    val localPort: Int = 0,

    /**
     * 探测到但**不是公网**的地址。
     */
    val nonPublicAddress: String = "",

    /** 最近一次探测耗时（毫秒）。 */
    val probeDurationMs: Long = 0,

    /** 最近一次探测尝试的服务器台数。 */
    val serversTried: Int = 0,

    /** 其中 TCP 连接成功（不代表取到了映射）的台数。 */
    val serversConnected: Int = 0,

    /** 保活期间公网地址是否稳定（端口未变）。 */
    val portStable: Boolean = true,

    /** 本次会话内公网地址变化的累计次数。 */
    val addressChanges: Int = 0,

    /** 最近一次地址变化的时刻（毫秒时间戳），0 表示从未变化。 */
    val lastAddressChangeAt: Long = 0,

    /** 因「入站后迟迟不发数据」被回收的连接数。 */
    val idleTimeouts: Int = 0,

    /** 因达到并发上限被拒绝的连接数。 */
    val limitRejects: Int = 0,

    /** 当前活跃连接数。 */
    val activeConnections: Int = 0,

    /** 同端口双 STUN 验证得到的 NAT 映射类型。 */
    val natType: StunNatType = StunNatType.Unknown,

    /** 是否已通过局域网路由器 UPnP IGD 放行了当前映射端口。 */
    val upnpMapped: Boolean = false,

    /** 监听套接字是否启用了 `SO_REUSEPORT`（启用后保活重连与复检无需关闭监听，零中断）。 */
    val reusePortActive: Boolean = false,

    /** 是否正在使用独立的 HTTP/1.1 Keep-Alive 保活（与 STUN 服务器解耦）。 */
    val httpKeepAliveActive: Boolean = false
) {
    /** 是否有可供界面展示的结论（未探测时为 false）。 */
    val hasResult: Boolean get() = verdict != StunVerdict.Unknown
}
