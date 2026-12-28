package com.mineserve.mobile

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.mineserve.mobile.data.ScheduleManager
import com.mineserve.mobile.data.AutomationScheduler
import com.mineserve.mobile.data.ServerEventNotifier
import com.mineserve.mobile.service.McForegroundService
import kotlinx.coroutines.launch

/**
 * 开机自启动：设备开机完成后，若开启「开机自启」开关，拉起前台保活服务；
 * 同时按配置重注册每日定时开/停服闹钟（进程与闹钟在重启后不会保留）。
 * 开关状态存于 SharedPreferences（mc_config_meta），由保活页面设置。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // manifest 同时声明了 BOOT_COMPLETED 与 QUICKBOOT_POWERON（部分厂商快速启动广播）。
        // 原实现只放行 BOOT_COMPLETED，导致 QUICKBOOT_POWERON 分支永远不可达。
        // 局部变量刻意不叫 action：下面 Intent.apply 里的 `action = ...` 会被它遮蔽，
        // 变成「给 val 赋值」而编译不过。
        val intentAction = intent.action
        val isBoot = intentAction == Intent.ACTION_BOOT_COMPLETED ||
            intentAction == "android.intent.action.QUICKBOOT_POWERON" ||
            intentAction == "com.htc.intent.action.QUICKBOOT_POWERON"
        val isPackageReplaced = intentAction == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!isBoot && !isPackageReplaced) return

        // 覆盖更新或开机后，确保 MTDataFilesProvider 组件处于启用态并刷新系统 DocumentsUI Roots 缓存
        runCatching { com.mineserve.mobile.data.ProviderHealth.ensureEnabledAndNotify(context) }

        // 重新注册每日定时开/停服与自动化闹钟（系统重启或应用更新后闹钟会清空）
        val pending = goAsync()
        McApplication.get(context).scope().launch {
            try {
                runCatching { McApplication.get(context).repository.currentConfig() }
                    .getOrNull()
                    ?.let { config ->
                        ScheduleManager.register(context, config)
                        val assigned = AutomationScheduler.withNextRunsAssigned(config.automationTasks)
                        AutomationScheduler.register(context, assigned)
                        com.mineserve.mobile.service.WebDavBackupWorker.syncSchedule(context, config)
                    }
                // 开机后纠正桌面组件（重启前可能停留在“运行中”）
                if (isBoot) {
                    com.mineserve.mobile.data.WidgetUpdater.refresh(context)
                }
            } finally {
                pending.finish()
            }
        }

        val bootAuto = isBoot && context.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_BOOT_AUTO_START, false)
        if (bootAuto) {
            Log.i(TAG, "开机自启：拉起前台保活服务")
            try {
                context.startForegroundService(
                    Intent(context, McForegroundService::class.java).apply {
                        action = McForegroundService.ACTION_START
                    }
                )
            } catch (e: Exception) {
                Log.w(TAG, "开机自启前台服务被系统拦截 (targetSdk 35+ 策略或未加电池白名单): ${e.message}")
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val pi = PendingIntent.getActivity(
                    context,
                    ServerEventNotifier.ID_BOOT_FGS_BLOCKED,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                ServerEventNotifier.notify(
                    context = context,
                    title = context.getString(R.string.boot_fgs_blocked_title),
                    text = context.getString(R.string.boot_fgs_blocked_text),
                    id = ServerEventNotifier.ID_BOOT_FGS_BLOCKED,
                    requiredLevel = 1,
                    contentIntent = pi
                )
            }
        }
    }

    companion object {
        const val META_PREFS = "mc_config_meta"
        const val KEY_BOOT_AUTO_START = "boot_auto_start"
        const val KEY_KEEP_ALIVE = "keep_alive_enabled"
        private const val TAG = "BootReceiver"
    }
}
