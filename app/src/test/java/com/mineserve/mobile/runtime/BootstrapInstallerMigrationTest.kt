package com.mineserve.mobile.runtime

import android.content.ContextWrapper
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BootstrapInstallerMigrationTest {

    @Test
    fun legacyTermuxMigrationMovesJdksLibsAndPreservesContainersAndPhp() {
        val tempFilesDir = kotlin.io.path.createTempDirectory("bootstrap-mig-test").toFile()
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir(): File = tempFilesDir
        }
        try {
            val installer = BootstrapInstaller(context)
            val rootDir = installer.rootDir
            val nativeRuntimeDir = installer.nativeRuntimeDir

            // 1. 模拟 v1.5.8 遗留 JDK（files/home/lib/jvm 与 files/home/usr/lib/jvm）
            val jdk17 = File(rootDir, "lib/jvm/java-17-openjdk")
            File(jdk17, "lib/jli/libjli.so").apply { parentFile?.mkdirs(); writeText("jli17") }
            val jdk21 = File(rootDir, "usr/lib/jvm/java-21-openjdk")
            File(jdk21, "lib/jli/libjli.so").apply { parentFile?.mkdirs(); writeText("jli21") }
            // 模拟被 v1 迁移放错目录的 JDK（native-runtime/usr/lib/jvm）
            val jdk11Wrong = File(nativeRuntimeDir, "usr/lib/jvm/java-11-openjdk")
            File(jdk11Wrong, "lib/jli/libjli.so").apply { parentFile?.mkdirs(); writeText("jli11") }

            // 2. 模拟遗留共享库与 TLS 证书
            File(rootDir, "lib/libc++_shared.so").apply { parentFile?.mkdirs(); writeText("cpp") }
            File(rootDir, "usr/lib/libandroid-spawn.so").apply { parentFile?.mkdirs(); writeText("spawn") }
            File(rootDir, "etc/tls/cert.pem").apply { parentFile?.mkdirs(); writeText("cert") }

            // 3. 模拟不能被误删的 PRoot 容器、BDS、PHP、存档、truststore
            val prootJava = File(rootDir, "var/lib/mineserve/focal-rootfs/usr/bin/java")
                .apply { parentFile?.mkdirs(); writeText("proot-java") }
            val bdsBin = File(rootDir, "var/lib/mineserve/bds/box64")
                .apply { parentFile?.mkdirs(); writeText("box64") }
            val truststore = File(rootDir, "var/lib/mineserve/ca/java-truststore.p12")
                .apply { parentFile?.mkdirs(); writeText("p12") }
            val phpBin = File(rootDir, "home/php-pmmp/php")
                .apply { parentFile?.mkdirs(); writeText("php-elf") }
            val legacyServer = File(rootDir, "home/servers/survival/server.jar")
                .apply { parentFile?.mkdirs(); writeText("jar") }

            // 4. 模拟应当清理的旧 apt/dpkg/bin 目录
            val oldApt = File(rootDir, "var/lib/apt/lists/pkg").apply { parentFile?.mkdirs(); writeText("apt") }
            val oldDpkg = File(rootDir, "var/lib/dpkg/status").apply { parentFile?.mkdirs(); writeText("dpkg") }
            val oldBin = File(rootDir, "bin/bash").apply { parentFile?.mkdirs(); writeText("bash") }

            installer.migrateLegacyTermuxDataIfNeeded()

            // 验证所有 JDK 落到 native-runtime/lib/jvm/
            assertTrue(File(nativeRuntimeDir, "lib/jvm/java-17-openjdk/lib/jli/libjli.so").isFile)
            assertTrue(File(nativeRuntimeDir, "lib/jvm/java-21-openjdk/lib/jli/libjli.so").isFile)
            assertTrue(File(nativeRuntimeDir, "lib/jvm/java-11-openjdk/lib/jli/libjli.so").isFile)
            assertFalse(File(nativeRuntimeDir, "usr").exists())

            // 验证共享库和证书迁移到位且 W^X 只读
            val migratedCpp = File(nativeRuntimeDir, "lib/libc++_shared.so")
            assertTrue(migratedCpp.isFile)
            assertFalse(migratedCpp.canWrite())
            assertTrue(File(nativeRuntimeDir, "lib/libandroid-spawn.so").isFile)
            assertTrue(File(nativeRuntimeDir, "etc/tls/cert.pem").isFile)

            // 验证关键数据未被删除
            assertTrue(prootJava.isFile)
            assertTrue(bdsBin.isFile)
            assertTrue(truststore.isFile)
            assertTrue(phpBin.isFile)
            assertTrue(legacyServer.isFile)

            // 验证废弃目录已清理
            assertFalse(oldApt.exists())
            assertFalse(oldDpkg.exists())
            assertFalse(oldBin.exists())
        } finally {
            tempFilesDir.walkBottomUp().forEach { it.setWritable(true) }
            tempFilesDir.deleteRecursively()
        }
    }
}
