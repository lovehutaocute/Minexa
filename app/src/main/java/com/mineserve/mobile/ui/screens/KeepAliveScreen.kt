package com.mineserve.mobile.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.service.KeepAliveDiagnostics
import com.mineserve.mobile.service.McForegroundService
import com.mineserve.mobile.ui.CardHeaderRow
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.SubPageTopHeader
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 后台保活设置页：
 * - 单一 SubPageTopHeader（消除原先 BackBar + HeaderBlock 双标题）；
 * - 将「系统限制诊断」与「电池优化豁免 / 自启动引导」整合为一张带直达操作按钮的统一诊断卡；
 * - 统一采用 TonalSurfaceCard 体系，保持全应用视觉一致。
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun KeepAliveScreen(vm: McViewModel, onBack: () -> Unit) {
    val config by vm.config.collectAsState()
    val context = LocalContext.current
    var bootAuto by remember { mutableStateOf(vm.isBootAutoStart()) }
    var keepAlive by remember { mutableStateOf(vm.isKeepAliveEnabled()) }
    var serviceRunning by remember { mutableStateOf(McForegroundService.isRunning) }
    var batteryExempt by remember { mutableStateOf(isBatteryExempt(context)) }
    var exactAlarmOk by remember { mutableStateOf(isExactAlarmAllowed(context)) }
    var standbyBucket by remember { mutableStateOf(appStandbyBucket(context)) }
    var serviceBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        while (true) {
            val running = McForegroundService.isRunning
            if (serviceRunning != running) serviceRunning = running
            val exempt = isBatteryExempt(context)
            if (batteryExempt != exempt) batteryExempt = exempt
            val exact = isExactAlarmAllowed(context)
            if (exactAlarmOk != exact) exactAlarmOk = exact
            val bucket = appStandbyBucket(context)
            if (standbyBucket != bucket) standbyBucket = bucket
            delay(5000)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SubPageTopHeader(
            title = stringResource(R.string.s542),
            subtitle = "前台守护、系统防杀与唤醒锁",
            statusBarPadding = true,
            trailing = {
                StatusDotPill(
                    text = if (serviceRunning) stringResource(R.string.s544) else stringResource(R.string.s545),
                    color = if (serviceRunning) Mint else Coral,
                    pulsing = serviceRunning
                )
            }
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp)
        ) {
            // ── 1. 前台保活服务控制 ──────────────────────────────
            TonalSurfaceCard {
                CardHeaderRow(
                    icon = Icons.Outlined.PowerSettingsNew,
                    iconBg = if (serviceRunning) MintSoft else CoralSoft,
                    iconTint = if (serviceRunning) Mint else Coral,
                    title = stringResource(R.string.s543)
                )
                Spacer(Modifier.height(McSpacing.Section))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            serviceBusy = true
                            scope.launch { delay(1500); serviceBusy = false }
                            vm.startKeepAliveService()
                        },
                        enabled = !serviceBusy,
                        colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                        shape = McShape.ControlCompact,
                        modifier = Modifier
                            .weight(1f)
                            .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
                    ) {
                        Text(stringResource(R.string.s546), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            serviceBusy = true
                            scope.launch { delay(1500); serviceBusy = false }
                            vm.stopKeepAliveService()
                        },
                        enabled = !serviceBusy,
                        border = BorderStroke(1.dp, Coral.copy(alpha = 0.45f)),
                        shape = McShape.ControlCompact,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.s547), color = Coral, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // ── 2. 系统限制诊断与厂商优化（合并原诊断卡 + 电池优化卡 + 自启动卡）──
            val diagAllGood = batteryExempt && exactAlarmOk && (standbyBucketOk(standbyBucket) != false)
            TonalSurfaceCard {
                CardHeaderRow(
                    icon = Icons.Outlined.HealthAndSafety,
                    iconBg = if (diagAllGood) MintSoft else CoralSoft,
                    iconTint = if (diagAllGood) Mint else Coral,
                    title = stringResource(R.string.kax_diag_title),
                    trailing = {
                        StatusDotPill(
                            text = if (diagAllGood) "全部达标" else "需优化",
                            color = if (diagAllGood) Mint else Coral
                        )
                    }
                )
                Spacer(Modifier.height(McSpacing.CardHeader))
                DiagRow(
                    label = stringResource(R.string.kax_diag_battery),
                    ok = batteryExempt,
                    value = if (batteryExempt) stringResource(R.string.kax_diag_ok)
                    else stringResource(R.string.kax_diag_warn)
                )
                Spacer(Modifier.height(6.dp))
                DiagRow(
                    label = stringResource(R.string.kax_diag_bucket),
                    ok = standbyBucketOk(standbyBucket),
                    value = bucketLabel(standbyBucket)
                )
                Spacer(Modifier.height(6.dp))
                DiagRow(
                    label = stringResource(R.string.kax_diag_alarm),
                    ok = exactAlarmOk,
                    value = if (exactAlarmOk) stringResource(R.string.kax_diag_ok)
                    else stringResource(R.string.kax_diag_warn)
                )
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = Line.copy(alpha = 0.65f))
                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            Toast.makeText(context, context.getString(R.string.ui_battery_btn), Toast.LENGTH_SHORT).show()
                            requestIgnoreBatteryOptimizations(context)
                        },
                        colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                        shape = McShape.ControlCompact,
                        modifier = Modifier
                            .weight(1f)
                            .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
                    ) {
                        Text(stringResource(R.string.ui_battery_btn), color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            Toast.makeText(context, context.getString(R.string.ui_autostart_btn), Toast.LENGTH_SHORT).show()
                            KeepAliveDiagnostics.openManufacturerAutostart(context)
                        },
                        border = BorderStroke(1.dp, Indigo.copy(alpha = 0.4f)),
                        shape = McShape.ControlCompact,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.ui_autostart_btn), color = Indigo, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.kax_diag_hint), color = Muted, fontSize = 10.5.sp, lineHeight = 14.5.sp)
                if (!exactAlarmOk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                                        .setData(Uri.parse("package:${context.packageName}"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        border = BorderStroke(1.dp, Coral.copy(alpha = 0.45f)),
                        shape = McShape.ControlCompact,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("授权精确闹钟权限（保活心跳必需）", color = Coral, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // ── 3. 保活与运行开关 ────────────────────────────────
            TonalSurfaceCard {
                CardHeaderRow(
                    icon = Icons.Outlined.Tune,
                    iconBg = IndigoSoft,
                    iconTint = Indigo,
                    title = stringResource(R.string.s548)
                )
                Spacer(Modifier.height(McSpacing.CardHeader))
                KeepAliveToggle(
                    title = stringResource(R.string.s549),
                    subtitle = stringResource(R.string.s550),
                    checked = bootAuto,
                    onChange = { vm.setBootAutoStart(it); bootAuto = it }
                )
                Spacer(Modifier.height(8.dp))
                KeepAliveToggle(
                    title = stringResource(R.string.s551),
                    subtitle = stringResource(R.string.s552),
                    checked = keepAlive,
                    onChange = { vm.setKeepAliveEnabled(it); keepAlive = it }
                )
                Spacer(Modifier.height(8.dp))
                KeepAliveToggle(
                    title = stringResource(R.string.s396),
                    subtitle = stringResource(R.string.s553),
                    checked = config.autoRestartOnCrash,
                    onChange = { vm.setAutoRestart(it) }
                )
                Spacer(Modifier.height(8.dp))
                KeepAliveToggle(
                    title = stringResource(R.string.s1014),
                    subtitle = stringResource(R.string.s1015),
                    checked = config.keepWifiLock,
                    onChange = { vm.setKeepWifiLock(it) }
                )
                Spacer(Modifier.height(8.dp))
                KeepAliveToggle(
                    title = stringResource(R.string.s1016),
                    subtitle = stringResource(R.string.s1017),
                    checked = config.keepCpuWakelock,
                    onChange = { vm.setKeepCpuWakelock(it) }
                )
                Spacer(Modifier.height(8.dp))
                KeepAliveToggle(
                    title = stringResource(R.string.kax_screen_on_title),
                    subtitle = stringResource(R.string.kax_screen_on_subtitle),
                    checked = config.keepScreenOnWhileRunning,
                    onChange = vm::setKeepScreenOnWhileRunning
                )
                Spacer(Modifier.height(8.dp))
                KeepAliveToggle(
                    title = stringResource(R.string.kax_overlay_title),
                    subtitle = stringResource(R.string.kax_overlay_subtitle),
                    checked = config.keepStatusOverlay,
                    onChange = { enabled ->
                        if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
                            val opened = runCatching {
                                context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                            }.isSuccess
                            if (!opened) {
                                runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) }
                            }
                        }
                        vm.setKeepStatusOverlay(enabled)
                        if (enabled) vm.startKeepAliveService()
                    }
                )
            }

            // ── 4. 保活机制说明 ──────────────────────────────────
            TonalSurfaceCard {
                CardHeaderRow(
                    icon = Icons.Outlined.Info,
                    iconBg = IndigoSoft,
                    iconTint = Indigo,
                    title = stringResource(R.string.s554)
                )
                Spacer(Modifier.height(McSpacing.CardHeaderCompact))
                Text(
                    stringResource(R.string.ka_bg_hint) + stringResource(R.string.s556),
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 17.sp
                )
            }
        }
    }
}

@Composable
private fun KeepAliveToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Muted, fontSize = 10.5.sp, lineHeight = 14.5.sp)
        }
        Spacer(Modifier.width(8.dp))
        McSwitch(checked = checked, onCheckedChange = onChange)
    }
}

/** 诊断行：左侧名称，右侧状态；`ok=null` 表示系统不支持、不做评判。 */
@Composable
private fun DiagRow(label: String, ok: Boolean?, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(
            value,
            color = when (ok) {
                true -> Mint
                false -> Coral
                null -> Muted
            },
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/** `UsageStatsManager.STANDBY_BUCKET_EXEMPTED` 在部分 SDK 上不可见，直接取字面值 5。 */
private const val STANDBY_BUCKET_EXEMPTED = 5

@Composable
private fun bucketLabel(bucket: Int): String = when (bucket) {
    android.app.usage.UsageStatsManager.STANDBY_BUCKET_ACTIVE,
    STANDBY_BUCKET_EXEMPTED ->
        stringResource(R.string.kax_bucket_active)

    android.app.usage.UsageStatsManager.STANDBY_BUCKET_WORKING_SET,
    android.app.usage.UsageStatsManager.STANDBY_BUCKET_FREQUENT ->
        stringResource(R.string.kax_bucket_normal)

    android.app.usage.UsageStatsManager.STANDBY_BUCKET_RARE ->
        stringResource(R.string.kax_bucket_rare)

    android.app.usage.UsageStatsManager.STANDBY_BUCKET_RESTRICTED ->
        stringResource(R.string.kax_bucket_restricted)

    else -> stringResource(R.string.kax_diag_unknown)
}

/** 「极少使用 / 受限」两个分组下系统会主动冻结应用，是保活失效的典型状态。 */
private fun standbyBucketOk(bucket: Int): Boolean? = when (bucket) {
    -1 -> null
    android.app.usage.UsageStatsManager.STANDBY_BUCKET_RARE,
    android.app.usage.UsageStatsManager.STANDBY_BUCKET_RESTRICTED -> false

    else -> true
}

private fun isBatteryExempt(context: Context): Boolean =
    KeepAliveDiagnostics.isIgnoringBatteryOptimizations(context)

private fun isExactAlarmAllowed(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
    return runCatching {
        (context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager).canScheduleExactAlarms()
    }.getOrDefault(false)
}

/** 本应用的待机分组（API 28+ 免授权可读），-1 表示系统不支持。 */
private fun appStandbyBucket(context: Context): Int {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return -1
    return runCatching {
        (context.getSystemService(Context.USAGE_STATS_SERVICE) as android.app.usage.UsageStatsManager)
            .appStandbyBucket
    }.getOrDefault(-1)
}

/** 引导关闭电池优化（Android 12+ 优先跳专项页，失败兜底应用详情） */
private fun requestIgnoreBatteryOptimizations(context: Context) {
    KeepAliveDiagnostics.requestIgnoreBatteryOptimizations(context)
}
