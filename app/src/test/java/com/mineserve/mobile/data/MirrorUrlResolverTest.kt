package com.mineserve.mobile.data

import com.mineserve.mobile.runtime.BootstrapInstaller
import com.mineserve.mobile.runtime.FclJrePackages
import com.mineserve.mobile.runtime.TermuxBootstrapInstaller
import com.mineserve.mobile.server.tunnel.easytier.EasyTierEngineStore
import com.mineserve.mobile.server.tunnel.frpc.FrpcEngineConfig
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MirrorUrlResolverTest {

    private lateinit var originalLocale: Locale

    @Before
    fun saveLocale() {
        originalLocale = Locale.getDefault()
    }

    @After
    fun restoreState() {
        DownloadPrefs.setDownloadMirror(DownloadMirror.Auto)
        Locale.setDefault(originalLocale)
    }

    @Test
    fun giteeOptionIsActiveAndDoesNotWrapGithubUrls() {
        assertTrue(DownloadMirror.Gitee in DownloadMirror.active)
        assertFalse(DownloadMirror.Gitee.retired)
        assertEquals("", DownloadMirror.Gitee.proxyPrefix)
    }

    @Test
    fun autoModeUsesGiteeFirstWhenLocaleIsChineseAndGithubFirstOtherwise() {
        assertTrue(MirrorUrlResolver.isChineseLocale(Locale.SIMPLIFIED_CHINESE))
        assertTrue(MirrorUrlResolver.isChineseLocale(Locale.TRADITIONAL_CHINESE))
        assertFalse(MirrorUrlResolver.isChineseLocale(Locale.US))

        assertEquals(
            DownloadMirror.Gitee,
            MirrorUrlResolver.effectiveMirror(DownloadMirror.Auto, isChinese = true)
        )
        assertEquals(
            DownloadMirror.GitHub,
            MirrorUrlResolver.effectiveMirror(DownloadMirror.Auto, isChinese = false)
        )

        val cnAuto = MirrorUrlResolver.runtimeAssetUrls(
            "easytier-2.7.0",
            "libeasytier_android_jni.so",
            DownloadMirror.Auto,
            isChinese = true
        )
        assertTrue(cnAuto.first().startsWith("https://gitee.com/minexa-assets/runtime-assets/releases/download/"))
        assertTrue(cnAuto.any { it.startsWith("https://github.com/Minexa-Assets/runtime-assets/releases/download/") })

        val enAuto = MirrorUrlResolver.runtimeAssetUrls(
            "easytier-2.7.0",
            "libeasytier_android_jni.so",
            DownloadMirror.Auto,
            isChinese = false
        )
        assertTrue(enAuto.first().startsWith("https://github.com/Minexa-Assets/runtime-assets/releases/download/"))
        assertTrue(enAuto.any { it.startsWith("https://gitee.com/minexa-assets/runtime-assets/releases/download/") })
    }

    @Test
    fun explicitMirrorOverridesLocaleDefault() {
        val githubUrls = MirrorUrlResolver.runtimeAssetUrls(
            "easytier-2.7.0",
            "libeasytier_android_jni.so",
            DownloadMirror.GitHub,
            isChinese = true
        )
        assertTrue(githubUrls.first().startsWith("https://github.com/Minexa-Assets/runtime-assets/releases/download/"))

        val proxyUrls = MirrorUrlResolver.runtimeAssetUrls(
            "easytier-2.7.0",
            "libeasytier_android_jni.so",
            DownloadMirror.GhProxy,
            isChinese = true
        )
        assertTrue(proxyUrls.first().startsWith("https://gh-proxy.com/https://github.com/Minexa-Assets/runtime-assets/"))
    }

    @Test
    fun allRuntimeDownloadersFollowGlobalDownloadMirrorAndChineseLocale() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        DownloadPrefs.setDownloadMirror(DownloadMirror.Auto)
        assertTrue(EasyTierEngineStore.DOWNLOAD_URLS.first().startsWith("https://gitee.com/minexa-assets/"))
        assertTrue(BdsSources.pinnedBundles.first().url.startsWith("https://gitee.com/minexa-assets/"))
        assertTrue(
            FclJrePackages.orderedUrlsFor(FclJrePackages.forVersion(JavaVersion.Java17)!!).first()
                .startsWith("https://gitee.com/minexa-assets/")
        )

        DownloadPrefs.setDownloadMirror(DownloadMirror.GitHub)
        assertTrue(EasyTierEngineStore.DOWNLOAD_URLS.first().startsWith("https://github.com/Minexa-Assets/"))
        assertTrue(BdsSources.pinnedBundles.first().url.startsWith("https://github.com/Minexa-Assets/"))
        assertTrue(FrpcEngineConfig.resolvedMetadataUrls().first().startsWith("https://raw.githubusercontent.com/Minexa-Assets/"))
        assertTrue(
            FclJrePackages.orderedUrlsFor(FclJrePackages.forVersion(JavaVersion.Java17)!!).first()
                .startsWith("https://github.com/Minexa-Assets/")
        )

        DownloadPrefs.setDownloadMirror(DownloadMirror.Gitee)
        assertTrue(EasyTierEngineStore.DOWNLOAD_URLS.first().startsWith("https://gitee.com/minexa-assets/"))
        assertTrue(BdsSources.pinnedBundles.first().url.startsWith("https://gitee.com/minexa-assets/"))
        assertTrue(BdsSources.pinnedBundles.none { it.url.contains("lovehutaocute/minexa-bds-assets") })
        val jre25Urls = FclJrePackages.forVersion(JavaVersion.Java25)!!.urls
        assertTrue(jre25Urls.first().startsWith("https://gitee.com/minexa-assets/"))
        assertTrue(jre25Urls[1].startsWith("https://gitee.com/venti1112/"))
        assertTrue(
            TermuxBootstrapInstaller.bootstrapUrl(DownloadMirror.Gitee, "aarch64")
                .startsWith("https://gitee.com/minexa-assets/runtime-assets/")
        )
        assertTrue(
            TermuxBootstrapInstaller.bootstrapUrl(DownloadMirror.Gitee, "arm")
                .startsWith("https://ghfast.top/")
        )
        assertTrue(
            BootstrapInstaller.probeUrl(DownloadMirror.Gitee)
                .startsWith("https://gitee.com/minexa-assets/runtime-assets/")
        )
    }

    @Test
    fun githubApiUrlsFollowMirrorPreference() {
        val api = "https://api.github.com/repos/AllayMC/Allay/releases"
        val directOrder = MirrorUrlResolver.githubApiUrls(api, DownloadMirror.GitHub, isChinese = true)
        assertEquals(api, directOrder.first())

        val cnAutoOrder = MirrorUrlResolver.githubApiUrls(api, DownloadMirror.Auto, isChinese = true)
        assertTrue(cnAutoOrder.first().startsWith("https://cdn.gh-proxy.com/"))

        val nonCnAutoOrder = MirrorUrlResolver.githubApiUrls(api, DownloadMirror.Auto, isChinese = false)
        assertEquals(api, nonCnAutoOrder.first())
    }
}
