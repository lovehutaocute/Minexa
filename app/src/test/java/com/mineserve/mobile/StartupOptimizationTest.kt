package com.mineserve.mobile

import android.content.ContextWrapper
import android.content.pm.ProviderInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import bin.mt.file.content.MTDataFilesProvider
import com.mineserve.mobile.crash.CrashReporter
import com.mineserve.mobile.data.skin.AppearanceColorRole
import com.mineserve.mobile.data.skin.SkinInstaller
import com.mineserve.mobile.data.skin.SkinRepository
import com.mineserve.mobile.data.skin.SkinRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * 冷启动白屏优化回归测试：
 * 1. MTDataFilesProvider.attachInfo 不在冷启动阶段触发外部存储目录 IPC；
 * 2. SkinRuntime 在 allowSyncAssetDecode=false 时不阻塞主线程解码位图，预热后立即可用；
 * 3. SkinRepository.bootstrap 无需 primeSync 也能异步还原颜色与背景图；
 * 4. CrashReporter.hasPendingReports 只读探测且不创建多余目录。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StartupOptimizationTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun mtDataFilesProviderDefersExternalStorageQueriesUntilUsed() {
        val externalDirCalls = AtomicInteger(0)
        val obbDirCalls = AtomicInteger(0)
        val base = RuntimeEnvironment.getApplication()
        val filesRoot = temp.newFolder("files")
        val trackingContext = object : ContextWrapper(base) {
            override fun getFilesDir(): File = filesRoot
            override fun getExternalFilesDir(type: String?): File? {
                externalDirCalls.incrementAndGet()
                return super.getExternalFilesDir(type)
            }

            override fun getObbDir(): File? {
                obbDirCalls.incrementAndGet()
                return super.getObbDir()
            }
        }

        val provider = MTDataFilesProvider()
        val info = ProviderInfo().apply {
            authority = "${base.packageName}.MTDataFilesProvider"
            exported = true
            grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
            writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        }
        provider.attachInfo(trackingContext, info)

        assertEquals("attachInfo 不得触发 getExternalFilesDir IPC", 0, externalDirCalls.get())
        assertEquals("attachInfo 不得触发 getObbDir IPC", 0, obbDirCalls.get())

        // 真正发生文档查询时才懒初始化路径并正常返回结果
        provider.queryChildDocuments(base.packageName, null, null as String?).use { cursor ->
            assertNotNull(cursor)
            assertTrue("懒初始化后应能列出根目录", cursor.count >= 1)
        }
        assertEquals("首次查询应完成一次外部存储目录懒初始化", 1, externalDirCalls.get())
        assertEquals("首次查询应完成一次 OBB 目录懒初始化", 1, obbDirCalls.get())
    }

    @Test
    fun mtDataFilesProviderManifestAndUpgradeRecoveryGuard() {
        val app = RuntimeEnvironment.getApplication()
        val pm = app.packageManager
        val authority = "${app.packageName}.MTDataFilesProvider"
        val providerInfo = pm.resolveContentProvider(authority, 0)
        assertNotNull("Manifest 必须声明 MTDataFilesProvider", providerInfo)
        assertEquals("bin.mt.file.content.MTDataFilesProvider", providerInfo!!.name)
        assertTrue("MTDataFilesProvider 必须 enabled=true", providerInfo.enabled)
        assertTrue("MTDataFilesProvider 必须 exported=true", providerInfo.exported)
        assertTrue("MTDataFilesProvider 必须 grantUriPermissions=true", providerInfo.grantUriPermissions)
        assertEquals(android.Manifest.permission.MANAGE_DOCUMENTS, providerInfo.readPermission)
        assertEquals(android.Manifest.permission.MANAGE_DOCUMENTS, providerInfo.writePermission)

        val wakeUp = android.content.ComponentName(app, "bin.mt.file.content.MTDataFilesWakeUpActivity")
        val actInfo = pm.getActivityInfo(wakeUp, 0)
        assertTrue("MTDataFilesWakeUpActivity 必须 enabled=true", actInfo.enabled)
        assertTrue("MTDataFilesWakeUpActivity 必须 exported=true", actInfo.exported)

        // 即使被异常禁用，ProviderHealth.ensureEnabledAndNotify 也应能自动拉回启用态
        pm.setComponentEnabledSetting(
            android.content.ComponentName(app, "bin.mt.file.content.MTDataFilesProvider"),
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            android.content.pm.PackageManager.DONT_KILL_APP
        )
        com.mineserve.mobile.data.ProviderHealth.ensureEnabledAndNotify(app)
        val restoredState = pm.getComponentEnabledSetting(
            android.content.ComponentName(app, "bin.mt.file.content.MTDataFilesProvider")
        )
        assertEquals(
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            restoredState
        )

        // 外置存储接口异常时，不得锁死 pathsInitialized 导致内部 dataDir 无法列出
        val filesRoot = temp.newFolder("mt-fallback-files")
        val flakyContext = object : ContextWrapper(app) {
            override fun getFilesDir(): File = filesRoot
            override fun getExternalFilesDir(type: String?): File? {
                throw SecurityException("simulated external storage error")
            }
            override fun getObbDir(): File? {
                throw SecurityException("simulated obb error")
            }
        }
        val provider = MTDataFilesProvider()
        val info = ProviderInfo().apply {
            this.authority = authority
            exported = true
            grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
            writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        }
        provider.attachInfo(flakyContext, info)
        provider.queryRoots(null).use { roots ->
            assertTrue(roots.moveToFirst())
            assertEquals(app.packageName, roots.getString(0))
        }
        provider.queryChildDocuments(app.packageName, null, null as String?).use { children ->
            assertTrue("外置存储异常时仍应正常列出 data 根目录", children.count >= 1)
        }
    }

    @Test
    fun skinRuntimeSkipsSyncDecodeUntilPrewarmed() {
        val packDir = temp.newFolder("skin-pack")
        val tileFile = File(packDir, "assets/tiles/card.png").apply {
            parentFile?.mkdirs()
        }
        val bmp = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(android.graphics.Color.BLUE)
        tileFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        File(packDir, "manifest.json").writeText(
            """
            {
              "schemaVersion": 1,
              "id": "startup-test-skin",
              "name": "启动测试主题",
              "version": "1.0.0",
              "author": "test",
              "assets": { "card": "assets/tiles/card.png" }
            }
            """.trimIndent()
        )
        File(packDir, "tokens.json").writeText("""{"schemaVersion":1}""")

        val runtime = SkinRuntime.load(packDir)!!
        assertFalse("初始加载不应已完成位图预热", runtime.isPrewarmed(1080))

        // 首帧模式：不解码位图，避免主线程卡顿
        val firstFrame = runtime.resolve(dark = false, targetWidthPx = 1080, allowSyncAssetDecode = false)
        assertNull("未预热时首帧模式不得同步解码贴图", firstFrame.assets.tiles["card"])
        assertFalse("首帧模式调用后仍保持未预热状态", runtime.isPrewarmed(1080))

        // 后台预热后再解析即可立刻拿到完整位图
        runtime.prewarm(1080)
        assertTrue("预热后 isPrewarmed 应为 true", runtime.isPrewarmed(1080))
        val afterPrewarm = runtime.resolve(dark = false, targetWidthPx = 1080, allowSyncAssetDecode = false)
        assertNotNull("预热后应立刻返回已解码贴图", afterPrewarm.assets.tiles["card"])
    }

    @Test
    fun skinRepositoryBootstrapRestoresAppearanceWithoutPrimeSync() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val dsFile = File(temp.root, "skin-bootstrap-${System.nanoTime()}.preferences_pb")
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo1 = SkinRepository(context, SkinInstaller(context), PreferenceDataStoreFactory.create(scope = scope1) { dsFile })
        repo1.bootstrap()
        val expectedPrimary = 0xFF336699.toInt()
        repo1.setColor(AppearanceColorRole.Primary, expectedPrimary)
        repo1.setGlass(true)
        scope1.coroutineContext[Job]?.cancelAndJoin()

        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val repo2 = SkinRepository(context, SkinInstaller(context), PreferenceDataStoreFactory.create(scope = scope2) { dsFile })
            // 不调用 primeSync()，仅靠异步 bootstrap() 也应完整恢复状态
            repo2.bootstrap()
            assertFalse(repo2.state.value.loading)
            assertEquals(expectedPrimary, repo2.state.value.appearance.primaryColor)
            assertTrue(repo2.state.value.glassEnabled)
        } finally {
            scope2.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    @Test
    fun skinRepositoryBootstrapRestoresPackAssetsAcrossRestart() = runBlocking {
        val base = RuntimeEnvironment.getApplication()
        val filesRoot = temp.newFolder("restart-pack-files")
        val ctx = object : ContextWrapper(base) {
            override fun getFilesDir(): File = filesRoot
            override fun getCacheDir(): File = File(filesRoot, "cache").apply { mkdirs() }
            override fun getApplicationContext() = this
        }
        val themesDir = File(filesRoot, "themes")
        val packDir = File(themesDir, "restart-skin").apply { mkdirs() }
        val tilesDir = File(packDir, "assets/tiles").apply { mkdirs() }
        val bmp = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(0xFF1E88E5.toInt())
        File(packDir, "assets/bg.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        File(tilesDir, "card.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        File(packDir, "manifest.json").writeText(
            """
            {
              "schemaVersion": 1,
              "id": "restart-skin",
              "name": "重启图包",
              "version": "1.0.0",
              "author": "test",
              "assets": {
                "background": "assets/bg.png",
                "card": "assets/tiles/card.png"
              }
            }
            """.trimIndent()
        )
        File(packDir, "tokens.json").writeText("""{"schemaVersion":1}""")

        val dsFile = File(temp.root, "skin-restart-${System.nanoTime()}.preferences_pb")
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo1 = SkinRepository(ctx, SkinInstaller(ctx), PreferenceDataStoreFactory.create(scope = scope1) { dsFile })
        repo1.bootstrap()
        repo1.select("restart-skin")
        assertTrue(repo1.state.value.activeAssetsReady)
        scope1.coroutineContext[Job]?.cancelAndJoin()

        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val repo2 = SkinRepository(ctx, SkinInstaller(ctx), PreferenceDataStoreFactory.create(scope = scope2) { dsFile })
            repo2.bootstrap()
            val restored = repo2.state.value
            assertEquals("restart-skin", restored.activeId)
            assertTrue("重启后应标记 activeAssetsReady=true 以触发 UI 重组加载贴图", restored.activeAssetsReady)
            val width = ctx.resources.displayMetrics.widthPixels.coerceAtLeast(720)
            val resolved = restored.active!!.resolve(dark = false, targetWidthPx = width, allowSyncAssetDecode = false)
            assertNotNull("重启后背景图不得丢失", resolved.assets.background)
            assertNotNull("重启后组件贴图不得丢失", resolved.assets.tiles["card"])
        } finally {
            scope2.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    @Test
    fun crashReporterHasPendingReportsAvoidsCreatingDirectory() {
        val base = RuntimeEnvironment.getApplication()
        val isolatedFiles = temp.newFolder("crash-files")
        val ctx = object : ContextWrapper(base) {
            override fun getFilesDir(): File = isolatedFiles
            override fun getApplicationContext() = this
        }

        assertFalse(CrashReporter.hasPendingReports(ctx))
        assertFalse("只读探测不应创建 crash/pending 目录", File(isolatedFiles, "crash/pending").exists())

        val pendingDir = File(isolatedFiles, "crash/pending").apply { mkdirs() }
        File(pendingDir, "12345.json").writeText("{}")
        assertTrue(CrashReporter.hasPendingReports(ctx))
    }
}
