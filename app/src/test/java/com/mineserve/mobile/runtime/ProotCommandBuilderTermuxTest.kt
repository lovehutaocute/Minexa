package com.mineserve.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ProotCommandBuilderTermuxTest {

    @Test
    fun `buildTermuxArgs binds termux prefix without fake root id`() {
        val args = ProotCommandBuilder.buildTermuxArgs(
            prootPath = "/data/app/lib/arm64/libproot.so",
            usrDir = "/data/user/0/com.mineserve.mobile/files/termux/files/usr",
            homeDir = "/data/user/0/com.mineserve.mobile/files/termux/files/home",
            workspaceDir = "/data/user/0/com.mineserve.mobile/files/home/home",
            timeZoneId = "Asia/Shanghai",
            command = null
        )

        assertFalse("Termux 不应使用 --change-id=0:0", "--change-id=0:0" in args)
        assertEquals(
            listOf(
                "/data/app/lib/arm64/libproot.so",
                "--kill-on-exit",
                "--link2symlink",
                "-L",
                "-r",
                "/",
                "-b",
                "/data/user/0/com.mineserve.mobile/files/termux/files/usr:/data/data/com.termux/files/usr",
                "-b",
                "/data/user/0/com.mineserve.mobile/files/termux/files/home:/data/data/com.termux/files/home",
                "-b",
                "/data/user/0/com.mineserve.mobile/files/home/home:/srv/minexa",
                "-w",
                "/data/data/com.termux/files/home",
                "/data/data/com.termux/files/usr/bin/env",
                "-i",
                "HOME=/data/data/com.termux/files/home",
                "PREFIX=/data/data/com.termux/files/usr",
                "PATH=/data/data/com.termux/files/usr/bin:/data/data/com.termux/files/usr/bin/applets:/system/bin:/system/xbin",
                "LD_LIBRARY_PATH=/data/data/com.termux/files/usr/lib",
                "TMPDIR=/data/data/com.termux/files/usr/tmp",
                "TERM=xterm-256color",
                "COLORTERM=true",
                "LANG=en_US.UTF-8",
                "SSL_CERT_FILE=/data/data/com.termux/files/usr/etc/tls/cert.pem",
                "CURL_CA_BUNDLE=/data/data/com.termux/files/usr/etc/tls/cert.pem",
                "TZ=Asia/Shanghai",
                "/data/data/com.termux/files/usr/bin/bash",
                "-l",
                "-i"
            ),
            args
        )
    }
}
