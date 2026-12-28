package com.mineserve.mobile.data

import android.os.Build
import android.util.Log
import java.net.HttpURLConnection
import java.security.KeyStore
import java.security.Provider
import java.security.Security
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import org.conscrypt.Conscrypt

/**
 * Android 8/9（API 26–28）TLS 1.3 兼容层。
 *
 * ## 为什么需要它
 * Android 平台内置的 Conscrypt 从 **Android 10（API 29）** 才开始支持 TLS 1.3。
 * 部分 CDN / 站点（如 `edgecubemc.com` 所在的 Cloudflare 站点）强制要求最低 TLS 1.3，
 * 仅协商 TLS 1.2 时服务端会在握手阶段直接回 `TLSV1_ALERT_PROTOCOL_VERSION`，
 * 导致 Android 9 及以下设备在 `FrpcRuntimeDownloader.fetchManifest()` 等 HTTPS 请求中报错
 * 「获取引擎元数据失败」。
 *
 * ## 行为边界
 * - **API >= 29（Android 10+）**：完全不做任何操作，不加载 `libconscrypt_jni.so`，零开销。
 * - **API < 29（Android 8/9）**：按需加载独立打包的 Conscrypt（2.10.0，16 KB 页对齐），
 *   保留系统 CA 信任库（`TrustManagerFactory` 默认配置），同时开启 TLS 1.3 与 TLS 1.2
 *   以便同时兼容仅 TLS 1.3 的 `edgecubemc.com` 与仅 TLS 1.2 的 `gitcode.com`。
 * - JVM 单测 / Robolectric 环境下若无本地 JNI 库，自动静默回退到系统默认，不抛异常。
 */
internal object Tls13Compat {

    private const val TAG = "Tls13Compat"

    @Volatile
    private var providerInstalled = false

    private val lock = Any()

    @Volatile
    private var cachedSocketFactory: SSLSocketFactory? = null

    /** 是否运行在需要补齐 TLS 1.3 的低版本系统上（Android 8 / 9；纯 JVM 单测 SDK_INT==0 时跳过）。 */
    fun isLegacyTlsPlatform(): Boolean =
        Build.VERSION.SDK_INT in 1 until Build.VERSION_CODES.Q

    /**
     * 在 `Application.onCreate()` 尽早把 Conscrypt 注册为低版本设备的首选 JSSE 提供者。
     * 只覆盖 TLS/SSL 协议栈，不触碰 `KeyStore`（`TrustStoreRepair` 的 PKCS12/JKS 路径不受影响）。
     */
    fun installProviderIfNeeded() {
        if (!isLegacyTlsPlatform() || providerInstalled) return
        synchronized(lock) {
            if (providerInstalled) return
            runCatching {
                if (!Conscrypt.isAvailable()) return
                val provider = buildProvider()
                if (Security.getProvider(provider.name) == null) {
                    Security.insertProviderAt(provider, 1)
                }
                socketFactoryOrNull(provider)?.let { factory ->
                    cachedSocketFactory = factory
                    HttpsURLConnection.setDefaultSSLSocketFactory(factory)
                }
                providerInstalled = true
                Log.i(TAG, "已为 API ${Build.VERSION.SDK_INT} 启用 Conscrypt TLS 1.3 支持")
            }.onFailure {
                Log.w(TAG, "Conscrypt TLS 1.3 初始化失败，回退系统默认: ${it.message}")
            }
        }
    }

    /**
     * 为单条 [HttpURLConnection] 显式绑定支持 TLS 1.3 + 1.2 的 [SSLSocketFactory]。
     * Android 10+（API >= 29）或非 HTTPS 连接直接跳过。
     */
    fun configure(connection: HttpURLConnection) {
        if (!isLegacyTlsPlatform() || connection !is HttpsURLConnection) return
        val factory = getOrCreateSocketFactory() ?: return
        connection.sslSocketFactory = factory
    }

    /** 获取当前平台适用的 [SSLSocketFactory]（Android 8/9 优先返回 Conscrypt TLS 1.3 工厂，供原始 SSLSocket 使用）。 */
    fun socketFactory(): SSLSocketFactory {
        if (isLegacyTlsPlatform()) {
            getOrCreateSocketFactory()?.let { return it }
        }
        return SSLSocketFactory.getDefault() as SSLSocketFactory
    }

    private fun getOrCreateSocketFactory(): SSLSocketFactory? {
        cachedSocketFactory?.let { return it }
        return synchronized(lock) {
            cachedSocketFactory ?: runCatching {
                if (!Conscrypt.isAvailable()) return null
                val provider = Security.getProvider("Conscrypt") ?: buildProvider()
                socketFactoryOrNull(provider)?.also { cachedSocketFactory = it }
            }.getOrNull()
        }
    }

    private fun buildProvider(): Provider =
        Conscrypt.newProviderBuilder()
            .provideTrustManager(true)
            .build()

    private fun socketFactoryOrNull(provider: Provider): SSLSocketFactory? {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(null as KeyStore?)
        }
        val trustManagers = tmf.trustManagers.filterIsInstance<X509TrustManager>().toTypedArray()
        val ctx = SSLContext.getInstance("TLSv1.3", provider).apply {
            init(null, if (trustManagers.isNotEmpty()) trustManagers else null, null)
        }
        return Tls12And13SocketFactory(ctx.socketFactory)
    }

    /**
     * 显式确保 `TLSv1.3` 与 `TLSv1.2` 同时处于启用列表，避免个别分支只启用其中之一
     * （如 `edgecubemc.com` 仅支持 1.3，而 `gitcode.com` 仅支持 1.2）。
     */
    private class Tls12And13SocketFactory(
        private val delegate: SSLSocketFactory
    ) : SSLSocketFactory() {

        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

        override fun createSocket(s: java.net.Socket, host: String, port: Int, autoClose: Boolean) =
            patch(delegate.createSocket(s, host, port, autoClose))

        override fun createSocket(host: String, port: Int) =
            patch(delegate.createSocket(host, port))

        override fun createSocket(host: String, port: Int, localHost: java.net.InetAddress, localPort: Int) =
            patch(delegate.createSocket(host, port, localHost, localPort))

        override fun createSocket(host: java.net.InetAddress, port: Int) =
            patch(delegate.createSocket(host, port))

        override fun createSocket(address: java.net.InetAddress, port: Int, localAddress: java.net.InetAddress, localPort: Int) =
            patch(delegate.createSocket(address, port, localAddress, localPort))

        private fun patch(socket: java.net.Socket): java.net.Socket {
            if (socket is SSLSocket) {
                val supported = socket.supportedProtocols.toSet()
                val desired = buildList {
                    if ("TLSv1.3" in supported) add("TLSv1.3")
                    if ("TLSv1.2" in supported) add("TLSv1.2")
                }
                if (desired.isNotEmpty()) {
                    socket.enabledProtocols = desired.toTypedArray()
                }
            }
            return socket
        }
    }
}
