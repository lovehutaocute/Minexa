package com.mineserve.mobile.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import com.mineserve.mobile.R

/**
 * Compliant Android battery-optimization diagnostics and settings navigation helpers.
 */
object KeepAliveDiagnostics {

    private const val PREFS_NAME = "keepalive_diag_prefs"
    private const val KEY_OEM_BG_DISMISSED = "oem_bg_prompt_dismissed"

    fun isIgnoringBatteryOptimizations(context: Context): Boolean = runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }.getOrDefault(false)

    /**
     * Opens the official system dialog/settings to exempt this app from battery optimizations.
     *
     * Returns `true` if the app is already exempted.
     */
    fun requestIgnoreBatteryOptimizations(
        context: Context,
        toastOnAlreadyExempt: Boolean = true
    ): Boolean {
        if (isIgnoringBatteryOptimizations(context)) {
            if (toastOnAlreadyExempt) {
                Toast.makeText(context, context.getString(R.string.ui_battery_ok), Toast.LENGTH_SHORT).show()
            }
            return true
        }
        val targets = listOf(
            Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}")
            ),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
        )
        for (intent in targets) {
            val launched = runCatching {
                val launchIntent = Intent(intent).apply {
                    if (context !is android.app.Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                context.startActivity(launchIntent)
            }.isSuccess
            if (launched) break
        }
        return false
    }

    /** Returns true on OEMs known to enforce secondary background freezers beyond AOSP battery whitelist. */
    fun requiresManufacturerBackgroundPrompt(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty()
    ): Boolean {
        val m = manufacturer.lowercase()
        val b = brand.lowercase()
        return OEM_FREEZER_TOKENS.any { token -> m.contains(token) || b.contains(token) }
    }

    fun isOemBackgroundPromptDismissed(context: Context): Boolean = runCatching {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_OEM_BG_DISMISSED, false)
    }.getOrDefault(false)

    fun dismissOemBackgroundPrompt(context: Context) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_OEM_BG_DISMISSED, true)
                .apply()
        }
    }

    /** Opens the OEM's autostart / background high-power management page, falling back to app details. */
    fun openManufacturerAutostart(context: Context) {
        val m = (Build.MANUFACTURER ?: "").lowercase()
        val brand = (Build.BRAND ?: "").lowercase()
        fun component(pkg: String, cls: String) = Intent().setComponent(ComponentName(pkg, cls))

        val candidates: List<Intent> = when {
            m.contains("xiaomi") || m.contains("redmi") || brand.contains("poco") -> listOf(
                component("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                Intent("miui.intent.action.OP_AUTO_START"),
                Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", context.packageName)
            )
            m.contains("huawei") || m.contains("honor") || brand.contains("hihonor") -> listOf(
                component("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                component("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
                component("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                component("com.hihonor.systemmanager", "com.hihonor.systemmanager.optimize.process.ProtectActivity")
            )
            m.contains("oppo") || m.contains("realme") || m.contains("oneplus") -> listOf(
                component("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                component("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                component("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
                component("com.oplus.safecenter", "com.oplus.safecenter.startupapp.StartupAppListActivity")
            )
            m.contains("vivo") || m.contains("iqoo") -> listOf(
                component("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                component("com.vivo.abe", "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity")
            )
            m.contains("meizu") || m.contains("mblu") -> listOf(
                component("com.meizu.safe", "com.meizu.safe.permission.SecurePermissionActivity"),
                component("com.meizu.safe", "com.meizu.safe.security.SHOW_APPSEC")
            )
            m.contains("samsung") -> listOf(
                component("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
                component("com.samsung.android.sm", "com.samsung.android.sm.ui.battery.BatteryActivity")
            )
            m.contains("asus") -> listOf(
                component("com.asus.mobilemanager", "com.asus.mobilemanager.entry.FunctionActivity")
            )
            m.contains("nokia") -> listOf(
                component("com.evenwell.powersaving.g3", "com.evenwell.powersaving.g3.exception.PowerSaverExceptionActivity")
            )
            else -> emptyList()
        }

        val flags = PackageManager.MATCH_DISABLED_COMPONENTS
        val resolved = candidates.firstOrNull { intent ->
            runCatching { intent.resolveActivity(context.packageManager) != null }.getOrDefault(false) ||
                runCatching {
                    intent.component?.let {
                        context.packageManager.getActivityInfo(it, flags)
                        true
                    } ?: false
                }.getOrDefault(false)
        }

        val target = resolved
            ?: Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
        try {
            context.startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    private val OEM_FREEZER_TOKENS = listOf(
        "vivo", "iqoo", "xiaomi", "redmi", "poco",
        "huawei", "honor", "hihonor", "oppo", "realme", "oneplus",
        "meizu", "mblu", "samsung", "asus", "nokia"
    )
}
