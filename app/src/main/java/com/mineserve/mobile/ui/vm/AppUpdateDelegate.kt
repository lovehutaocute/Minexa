package com.mineserve.mobile.ui.vm

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.mineserve.mobile.BuildConfig
import com.mineserve.mobile.MainActivity
import com.mineserve.mobile.R
import com.mineserve.mobile.data.AppRelease
import com.mineserve.mobile.data.AppUpdateService
import com.mineserve.mobile.data.NetworkState
import com.mineserve.mobile.ui.McViewModel.UpdateUiState
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class AppUpdateDelegate(
    private val app: Context,
    private val scope: CoroutineScope,
    private val reportMessage: (String) -> Unit,
    private val currentVersion: String = BuildConfig.VERSION_NAME,
    private val checkLatest: suspend (String) -> AppRelease? = AppUpdateService::latest,
    private val isOnline: () -> Boolean = { NetworkState.isOnline(app) },
    private val nowElapsedMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val notifyUpdate: (AppRelease) -> Unit = { release -> showUpdateNotification(app, release) }
) {
    private val _updateState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    private val _updateDialogVisible = MutableStateFlow(false)
    val updateDialogVisible: StateFlow<Boolean> = _updateDialogVisible.asStateFlow()

    private val _lastUpdateCheckResult = MutableStateFlow<String?>(null)
    val lastUpdateCheckResult: StateFlow<String?> = _lastUpdateCheckResult.asStateFlow()
    private var skippedReleaseTag: String? = null

    /** 当前进行中的检测是否需要按「手动检查」口径反馈（支持把进行中的自动检测无缝升级为手动检测）。 */
    @Volatile private var activeCheckManual = false
    /** 本次会话是否已有一次成功完成的检测（成功判为最新或已发现新版）。 */
    @Volatile private var hasCompletedCheck = false
    /** 上一次自动检测的启动时间戳，用于回前台补检防抖。 */
    @Volatile private var lastAutoCheckAttemptMs = 0L

    fun dismissUpdateDialog() {
        if (_updateState.value is UpdateUiState.Checking) {
            // 用户主动取消了「正在检查更新」弹窗：不再在结束后反向弹窗打扰。
            activeCheckManual = false
        }
        _updateDialogVisible.value = false
    }

    fun checkForUpdate(manual: Boolean = false) {
        when (_updateState.value) {
            is UpdateUiState.Downloading,
            is UpdateUiState.Downloaded -> {
                // 正在下载或已下载待安装时，不要覆盖进度；手动点击直接唤出弹窗。
                if (manual) _updateDialogVisible.value = true
                return
            }
            is UpdateUiState.Checking -> {
                // 自动检测正在进行时用户手动点「检查更新」：直接复用本次请求并升级为手动反馈，
                // 不再静默吞掉用户点击。
                if (manual) {
                    activeCheckManual = true
                    _updateDialogVisible.value = true
                }
                return
            }
            else -> Unit
        }
        if (!manual) {
            lastAutoCheckAttemptMs = nowElapsedMs()
        }
        activeCheckManual = manual
        _updateState.value = UpdateUiState.Checking
        if (manual) _updateDialogVisible.value = true // 手动检查：立即显示检查中对话框
        scope.launch {
            try {
                val release = checkLatest(currentVersion)
                val isManualFeedback = activeCheckManual
                hasCompletedCheck = true
                if (release == null) {
                    _updateState.value = UpdateUiState.Idle
                    _lastUpdateCheckResult.value =
                        "${app.getString(R.string.update_already_latest)} · ${nowTime()}"
                    if (isManualFeedback) {
                        _updateDialogVisible.value = false
                        reportMessage(app.getString(R.string.update_already_latest))
                    }
                } else {
                    _updateState.value = UpdateUiState.Available(release)
                    _lastUpdateCheckResult.value =
                        "${app.getString(R.string.update_available, release.tag)} · ${nowTime()}"
                    if (isManualFeedback || skippedReleaseTag != release.tag) {
                        _updateDialogVisible.value = true
                        if (!isManualFeedback) notifyUpdate(release)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val isManualFeedback = activeCheckManual
                _updateState.value = UpdateUiState.Failed(e.message ?: str(R.string.msg_update_check_failed))
                _lastUpdateCheckResult.value =
                    "${app.getString(R.string.update_check_failed)} · ${nowTime()}"
                if (isManualFeedback) {
                    _updateDialogVisible.value = true
                }
            } finally {
                activeCheckManual = false
            }
        }
    }

    /**
     * 回到前台时的轻量补检：
     * 仅在本次会话尚未成功完成过更新检测（例如冷启动当时离线、Wi-Fi 刚唤醒或首次探测遇到瞬时抖动）
     * 且当前已联网、距上次自动尝试超过 [AUTO_RETRY_COOLDOWN_MS] 时触发。
     */
    fun retryAutoCheckIfNeeded() {
        if (hasCompletedCheck) return
        val state = _updateState.value
        if (state is UpdateUiState.Checking ||
            state is UpdateUiState.Available ||
            state is UpdateUiState.Downloading ||
            state is UpdateUiState.Downloaded
        ) {
            return
        }
        val now = nowElapsedMs()
        if (lastAutoCheckAttemptMs > 0L && now - lastAutoCheckAttemptMs < AUTO_RETRY_COOLDOWN_MS) {
            return
        }
        if (!isOnline()) return
        checkForUpdate(manual = false)
    }

    private fun nowTime(): String =
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date())

    fun showUpdateDialog() {
        when (_updateState.value) {
            is UpdateUiState.Available,
            is UpdateUiState.Downloading,
            is UpdateUiState.Downloaded,
            is UpdateUiState.Checking -> _updateDialogVisible.value = true
            is UpdateUiState.Idle,
            is UpdateUiState.Failed -> {
                // 例如用户点击系统更新通知时进程曾被回收重启：重新拉起检查并展示弹窗。
                checkForUpdate(manual = true)
            }
        }
    }

    fun skipCurrentUpdate() {
        val state = _updateState.value as? UpdateUiState.Available ?: return
        skippedReleaseTag = state.release.tag
        dismissUpdateDialog()
    }

    fun openGithubUpdate() {
        val url = (_updateState.value as? UpdateUiState.Available)?.release?.releaseUrl
            ?: AppUpdateService.PROJECT_URL
        try {
            val intent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse(url)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            app.startActivity(intent)
        } catch (e: Exception) {
            reportMessage(str(R.string.msg_open_browser_fail, e.message))
        }
    }

    fun downloadUpdate() {
        val state = _updateState.value
        val release = when (state) {
            is UpdateUiState.Available -> state.release
            is UpdateUiState.Failed -> state.release
            else -> null
        } ?: return
        _updateState.value = UpdateUiState.Downloading(0f, release)
        scope.launch {
            try {
                val target = File(app.cacheDir, "update/Minexa-latest.apk")
                AppUpdateService.download(release.apkUrls, target) { p ->
                    _updateState.value = UpdateUiState.Downloading(p, release)
                }
                _updateState.value = UpdateUiState.Downloaded(release, target.absolutePath)
            } catch (e: Exception) {
                _updateState.value = UpdateUiState.Failed(e.message ?: app.getString(R.string.update_download_failed), release)
            }
        }
    }

    fun installApk(context: Context, file: File) {
        try {
            if (!AppUpdateService.isApk(file)) {
                throw IllegalStateException(str(R.string.err_apk_corrupt))
            }
            val archive = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageArchiveInfo(
                    file.absolutePath,
                    android.content.pm.PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
            } ?: throw IllegalStateException(str(R.string.err_apk_read_pkg))
            if (archive.packageName != context.packageName) {
                throw IllegalStateException(str(R.string.err_apk_pkg_mismatch))
            }
            // 签名要比对：下载源全是第三方 GitHub 反代，包名对了还不够。
            // 同签名才是"我们自己发的那个更新"，不同签名一律拒绝。
            if (!AppUpdateService.verifySignature(context, file)) {
                throw IllegalStateException(str(R.string.err_apk_sig_mismatch))
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                context.startActivity(
                    Intent(
                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                reportMessage(str(R.string.msg_allow_unknown_install))
                return
            }
            val uri = FileProvider.getUriForFile(
                context, context.packageName + ".fileprovider", file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                clipData = ClipData.newRawUri("update-apk", uri)
            }
            val installers = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.queryIntentActivities(
                    intent,
                    android.content.pm.PackageManager.ResolveInfoFlags.of(
                        android.content.pm.PackageManager.MATCH_DEFAULT_ONLY.toLong()
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.queryIntentActivities(
                    intent,
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
                )
            }
            if (installers.isEmpty()) {
                throw IllegalStateException(str(R.string.err_no_installer))
            }
            installers.forEach { handler ->
                context.grantUriPermission(
                    handler.activityInfo.packageName,
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            val activeRelease = (_updateState.value as? UpdateUiState.Downloaded)?.release
                ?: (_updateState.value as? UpdateUiState.Failed)?.release
            _updateState.value = UpdateUiState.Failed(e.message ?: "install error", activeRelease)
        }
    }

    fun installDownloadedUpdate(path: String) = installApk(app, File(path))

    private fun str(id: Int, vararg args: Any?): String =
        app.getString(id, *args)

    internal companion object {
        private const val UPDATE_NOTIFICATION_ID = 2109
        internal const val AUTO_RETRY_COOLDOWN_MS = 30_000L

        /** 自动检查发现新版时发系统通知，点击进入更新对话框（独立 ID，不覆盖前台服务 1001 通知） */
        private fun showUpdateNotification(app: Context, info: AppRelease) {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notifId = UPDATE_NOTIFICATION_ID
            val contentIntent = PendingIntent.getActivity(
                app, notifId,
                Intent(app, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra("open_update", true)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(app, app.getString(R.string.notif_channel_id))
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(app.getString(R.string.update_notif_title, info.tag))
                .setContentText(app.getString(R.string.update_notif_text))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build()
            try { nm.notify(notifId, notification) } catch (_: Exception) {}
        }
    }
}
