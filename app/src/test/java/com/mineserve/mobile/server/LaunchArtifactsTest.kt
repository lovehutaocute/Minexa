package com.mineserve.mobile.server

import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.ServerCore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.jar.Attributes
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest

/**
 * 验证从 McServerController 抽离到 LaunchArtifacts 的版本与产物校验逻辑。
 */
class LaunchArtifactsTest {

    @Test
    fun `recommendedJavaForMinecraft maps major and minor versions accurately`() {
        assertEquals(JavaVersion.Java8, recommendedJavaForMinecraft("1.12.2", ServerCore.Forge))
        assertEquals(JavaVersion.Java17, recommendedJavaForMinecraft("1.20.1", ServerCore.Paper))
        assertEquals(JavaVersion.Java21, recommendedJavaForMinecraft("v1.21.4", ServerCore.Paper))
        assertEquals(JavaVersion.Java25, recommendedJavaForMinecraft("26.1", ServerCore.Paper))
        assertNull(recommendedJavaForMinecraft("1.20.4", ServerCore.PowerNukkitX))
    }

    @Test
    fun `legacy Forge and PNX predicates match boundary versions`() {
        assertTrue(isLegacyForgeMcVersion("1.16.5"))
        assertFalse(isLegacyForgeMcVersion("1.17.1"))
        assertTrue(isLegacyPowerNukkitXVersion("v1.19.60-r2"))
        assertTrue(isLegacyPowerNukkitXVersion("1.20.0-PNX"))
        assertFalse(isLegacyPowerNukkitXVersion("2.0.0"))
    }

    @Test
    fun `maxSupportedJavaForMinecraft caps legacy Paper Spigot and Forge versions accurately`() {
        assertEquals(JavaVersion.Java11, maxSupportedJavaForMinecraft("1.14.4", ServerCore.Paper))
        assertEquals(JavaVersion.Java11, maxSupportedJavaForMinecraft("1.15.2", ServerCore.Paper))
        assertEquals(JavaVersion.Java11, maxSupportedJavaForMinecraft("1.12.2", ServerCore.Spigot))
        assertEquals(JavaVersion.Java11, maxSupportedJavaForMinecraft("1.16.5", ServerCore.Forge))
        assertNull(maxSupportedJavaForMinecraft("1.16.5", ServerCore.Paper))
        assertNull(maxSupportedJavaForMinecraft("1.17.1", ServerCore.Forge))
        assertNull(maxSupportedJavaForMinecraft("1.21.4", ServerCore.Paper))
    }

    @Test
    fun `updatePowerNukkitXProperties sets port and allow-shaded without clobbering existing keys`() {
        val updated = updatePowerNukkitXProperties("motd=Minexa\nserver-port=19132\n", 25570)
        assertTrue(updated.contains("motd=Minexa"))
        assertTrue(updated.contains("server-port=25570"))
        assertTrue(updated.contains("allow-shaded=true"))
    }

    @Test
    fun `hasForgeInstallerMainClass distinguishes installer and server launcher jars`() {
        val dir = kotlin.io.path.createTempDirectory("launch-artifacts").toFile()
        try {
            val installerJar = File(dir, "forge-installer.jar")
            writeManifestJar(installerJar, "net.minecraftforge.installer.SimpleInstaller")
            assertTrue(hasForgeInstallerMainClass(installerJar))

            val serverJar = File(dir, "forge-server.jar")
            writeManifestJar(serverJar, "net.minecraftforge.server.ServerMain")
            assertFalse(hasForgeInstallerMainClass(serverJar))
            assertTrue(isLegacyForgeServerJar(serverJar, dir, JavaVersion.Java8))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun writeManifestJar(target: File, mainClass: String) {
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes[Attributes.Name.MAIN_CLASS] = mainClass
        }
        JarOutputStream(target.outputStream(), manifest).use { jos ->
            jos.putNextEntry(JarEntry("dummy/Stub.class"))
            jos.write(byteArrayOf(0xCA.toByte(), 0xFE.toByte(), 0xBA.toByte(), 0xBE.toByte()))
            jos.closeEntry()
        }
    }
}
