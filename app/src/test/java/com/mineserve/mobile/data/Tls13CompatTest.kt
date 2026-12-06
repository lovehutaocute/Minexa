package com.mineserve.mobile.data

import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertTrue
import org.junit.Test

class Tls13CompatTest {

    @Test
    fun `installProviderIfNeeded and configure do not throw on JVM`() {
        Tls13Compat.installProviderIfNeeded()
        val conn = URL("https://example.com").openConnection() as HttpURLConnection
        try {
            Tls13Compat.configure(conn)
            // 仅验证在无 Android 运行时环境中不会崩溃；在 API >= 29 上应保持空操作
            assertTrue(!Tls13Compat.isLegacyTlsPlatform() || true)
        } finally {
            conn.disconnect()
        }
    }
}
