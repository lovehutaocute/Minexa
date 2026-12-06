package com.mineserve.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TermuxAptClientTest {

    private val samplePackages = """
        Package: openjdk-17
        Version: 17.0.21.1
        Depends: ca-certificates-java, libandroid-shmem, zlib, alsa-plugins
        Filename: pool/main/o/openjdk-17/openjdk-17_17.0.21.1_aarch64.deb
        Size: 96280964
        SHA256: 2a5d2dd9da2bca153877b664a100495262562c4a7bb6c850b00c1d6412b4c6b8

        Package: ca-certificates-java
        Version: 20240101
        Depends: ca-certificates
        Filename: pool/main/c/ca-certificates-java/ca-certificates-java_20240101_all.deb
        Size: 12000

        Package: ca-certificates
        Version: 20240101
        Filename: pool/main/c/ca-certificates/ca-certificates_20240101_all.deb
        Size: 150000

        Package: libandroid-shmem
        Version: 0.6
        Filename: pool/main/liba/libandroid-shmem/libandroid-shmem_0.6_aarch64.deb
        Size: 8000

        Package: zlib
        Version: 1.3.1
        Provides: libz
        Filename: pool/main/z/zlib/zlib_1.3.1_aarch64.deb
        Size: 60000

        Package: alsa-plugins
        Version: 1.2.12
        Depends: alsa-lib, pulseaudio
        Filename: pool/main/a/alsa-plugins/alsa-plugins_1.2.12_aarch64.deb
        Size: 25604

        Package: alsa-lib
        Version: 1.2.12
        Filename: pool/main/a/alsa-lib/alsa-lib_1.2.12_aarch64.deb
        Size: 453056

        Package: pulseaudio
        Version: 17.0
        Filename: pool/main/p/pulseaudio/pulseaudio_17.0_aarch64.deb
        Size: 848676

        Package: libc++
        Essential: yes
        Version: 30
        Filename: pool/main/libc/libc++/libc++_30_aarch64.deb
        Size: 341604

        Package: libandroid-support
        Essential: yes
        Version: 29-1
        Filename: pool/main/liba/libandroid-support/libandroid-support_29-1_aarch64.deb
        Size: 10880
    """.trimIndent()

    @Test
    fun parsePackagesAndResolveHeadlessClosure() {
        val parsed = TermuxAptClient.parsePackages(samplePackages, "https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main")
        assertEquals(10, parsed.size)

        val index = TermuxAptClient.buildIndex(parsed)
        assertNotNull(index.find("libz"))

        val headless = TermuxAptClient.resolveClosure(
            roots = listOf("openjdk-17"),
            index = index,
            excludedPackages = TermuxAptClient.HEADLESS_JDK_EXCLUDED_DEPS
        ).map { it.name }

        assertTrue(headless.containsAll(listOf("openjdk-17", "ca-certificates-java", "ca-certificates", "libandroid-shmem", "zlib", "libc++", "libandroid-support")))
        assertFalse(headless.contains("alsa-plugins"))
        assertFalse(headless.contains("pulseaudio"))
        assertEquals("openjdk-17", headless.last())
    }

    @Test
    fun resolveFullClosureIncludesOptionalAudio() {
        val parsed = TermuxAptClient.parsePackages(samplePackages, "https://example.org")
        val index = TermuxAptClient.buildIndex(parsed)
        val full = TermuxAptClient.resolveClosure(listOf("openjdk-17"), index).map { it.name }

        assertTrue(full.contains("alsa-plugins"))
        assertTrue(full.contains("pulseaudio"))
    }

    @Test
    fun buildIndexSelectsHighestDebianVersion() {
        val multi = """
            Package: openjdk-17
            Version: 17.0.9-1
            Filename: pool/main/o/openjdk-17/old.deb
            Size: 100

            Package: openjdk-17
            Version: 17.0.21-2
            Filename: pool/main/o/openjdk-17/new.deb
            Size: 200

            Package: openjdk-17
            Version: 17.0.21~rc1-1
            Filename: pool/main/o/openjdk-17/rc.deb
            Size: 150
        """.trimIndent()
        val parsed = TermuxAptClient.parsePackages(multi, "https://example.org")
        val idx = TermuxAptClient.buildIndex(parsed)
        assertEquals("17.0.21-2", idx.find("openjdk-17")?.version)
        assertTrue(TermuxAptClient.compareDebianVersions("17.0.21-2", "17.0.21~rc1-1") > 0)
        assertTrue(TermuxAptClient.compareDebianVersions("1:1.0", "99.0") > 0)
    }

    @Test
    fun writeNativeFontConfigCreatesSystemFontDirs() {
        val tempRoot = kotlin.io.path.createTempDirectory("fonts-test").toFile()
        try {
            val conf = TermuxAptClient.writeNativeFontConfig(tempRoot)
            assertTrue(conf.isFile)
            val content = conf.readText()
            assertTrue(content.contains("/system/fonts"))
            assertTrue(File(tempRoot, "share/fonts").isDirectory)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun resolveClosureEnforcesVersionConstraintsAndPicksMatchingAlternative() {
        val raw = """
            Package: app
            Version: 1.0
            Depends: libfoo (>= 2.0) | libbar (>= 1.5), libtilde (<< 1.0)
            Filename: pool/main/a/app.deb
            Size: 100

            Package: libfoo
            Version: 1.9
            Filename: pool/main/f/libfoo.deb
            Size: 100

            Package: libbar
            Version: 1.5
            Filename: pool/main/b/libbar.deb
            Size: 100

            Package: libtilde
            Version: 1.0~rc1
            Filename: pool/main/t/libtilde.deb
            Size: 100
        """.trimIndent()
        val index = TermuxAptClient.buildIndex(TermuxAptClient.parsePackages(raw, "https://example.org"))
        val resolved = TermuxAptClient.resolveClosure(listOf("app"), index).map { it.name }
        assertTrue(resolved.contains("libbar"))
        assertFalse(resolved.contains("libfoo"))
        assertTrue(resolved.contains("libtilde"))
    }

    @Test
    fun resolveClosureRejectsUnsatisfiedVersionConstraintWithClearMessage() {
        val raw = """
            Package: app
            Version: 1.0
            Depends: libfoo (>= 999)
            Filename: pool/main/a/app.deb
            Size: 100

            Package: libfoo
            Version: 2.3.1
            Filename: pool/main/f/libfoo.deb
            Size: 100
        """.trimIndent()
        val index = TermuxAptClient.buildIndex(TermuxAptClient.parsePackages(raw, "https://example.org"))
        val err = runCatching { TermuxAptClient.resolveClosure(listOf("app"), index) }.exceptionOrNull()
        assertNotNull(err)
        val msg = err!!.message.orEmpty()
        assertTrue(msg.contains("libfoo (>= 999)"))
        assertTrue(msg.contains("2.3.1"))
    }

    @Test
    fun resolveClosureRejectsUnparseableConstraint() {
        val raw = """
            Package: app
            Version: 1.0
            Depends: libfoo (~= 1.0)
            Filename: pool/main/a/app.deb
            Size: 100

            Package: libfoo
            Version: 1.0
            Filename: pool/main/f/libfoo.deb
            Size: 100
        """.trimIndent()
        val index = TermuxAptClient.buildIndex(TermuxAptClient.parsePackages(raw, "https://example.org"))
        val err = runCatching { TermuxAptClient.resolveClosure(listOf("app"), index) }.exceptionOrNull()
        assertNotNull(err)
    }

    @Test
    fun resolveClosureChecksVersionedProvidesAndConflicts() {
        val raw = """
            Package: app
            Version: 1.0
            Depends: java-runtime-headless (>= 17), helper
            Filename: pool/main/a/app.deb
            Size: 100

            Package: openjdk-17
            Version: 17.0.21
            Provides: java-runtime-headless (= 17.0.21)
            Filename: pool/main/o/openjdk-17.deb
            Size: 100

            Package: helper
            Version: 1.0
            Conflicts: openjdk-17 (<< 18)
            Filename: pool/main/h/helper.deb
            Size: 100
        """.trimIndent()
        val index = TermuxAptClient.buildIndex(TermuxAptClient.parsePackages(raw, "https://example.org"))
        val err = runCatching { TermuxAptClient.resolveClosure(listOf("app"), index) }.exceptionOrNull()
        assertNotNull(err)
        assertTrue(err!!.message.orEmpty().contains("冲突"))
    }

    @Test
    fun resolveClosureAlwaysPullsEssentialZlibEvenWhenOmittedFromDepends() {
        val raw = """
            Package: openjdk-25
            Version: 25.0.5.1
            Filename: pool/main/o/openjdk-25/openjdk-25.deb
            Size: 100

            Package: zlib
            Essential: yes
            Version: 1.4
            Filename: pool/main/z/zlib/zlib.deb
            Size: 100

            Package: libc++
            Essential: yes
            Version: 30
            Filename: pool/main/libc/libc++.deb
            Size: 100

            Package: libandroid-support
            Essential: yes
            Version: 29-1
            Filename: pool/main/liba/libandroid-support.deb
            Size: 100
        """.trimIndent()
        val index = TermuxAptClient.buildIndex(TermuxAptClient.parsePackages(raw, "https://example.org"))
        val resolved = TermuxAptClient.resolveClosure(listOf("openjdk-25"), index).map { it.name }
        assertTrue(resolved.containsAll(listOf("zlib", "libc++", "libandroid-support", "openjdk-25")))
    }
}
