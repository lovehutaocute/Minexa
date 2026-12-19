package com.mineserve.mobile.ui.screens

import android.content.Context
import android.provider.OpenableColumns
import com.mineserve.mobile.ui.components.rememberSafeLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.server.JavaResourcePack
import com.mineserve.mobile.server.Worlds
import com.mineserve.mobile.ui.CardHeaderRow
import com.mineserve.mobile.ui.EmptyHint
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.FieldGray
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.Muted

/**
 * Java 版的「内容扩展」两块：世界级数据包 + 服务端资源包。
 *
 * 与基岩版附加包的本质差别（实测见 `docs/JAVA-ADVANCED-WORLD-MANAGEMENT-PLAN.md`）：
 * - 数据包是**世界级**的，放 `world/datapacks`，启用顺序 = 加载顺序；
 * - 资源包只支持**一个**，且必须是外部 URL —— 服务端自己不提供文件下载。
 */

/** 数据包：列表 + 启用开关 + 导入。 */
@Composable
fun JavaDataPackTab(vm: McViewModel) {
    val packs by vm.javaDataPacks.collectAsState()
    val running by vm.serverState.collectAsState()
    val isBootstrapped by vm.isBootstrapped.collectAsState()
    val context = LocalContext.current

    val importLauncher = rememberSafeLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importJavaDataPackFromUri(uri, pickDisplayName(context, uri))
    }

    LaunchedEffect(isBootstrapped) { if (isBootstrapped) vm.loadJavaAddons() }

    Column {
        TonalSurfaceCard {
            CardHeaderRow(
                icon = Icons.Outlined.FolderZip,
                iconBg = IndigoSoft,
                iconTint = Indigo,
                title = stringResource(R.string.jv_datapacks_title)
            )
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.jv_datapacks_desc), color = Muted, fontSize = 11.5.sp, lineHeight = 16.5.sp)
            if (running.isRunning) {
                Spacer(Modifier.height(10.dp))
                JavaStopFirstBanner()
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                // 只传 */* 时，国产文件管理器会落到「文档」分类，zip 根本选不到
                onClick = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed", "*/*")) },
                enabled = !running.isRunning,
                shape = McShape.ControlCompact,
                border = BorderStroke(1.dp, if (!running.isRunning) Indigo.copy(alpha = 0.4f) else Line),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.FileUpload, null, tint = if (!running.isRunning) Indigo else Muted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.jv_import),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (!running.isRunning) Indigo else Muted
                )
            }
        }

        TonalSurfaceCard {
            CardHeaderRow(
                icon = Icons.Outlined.FolderZip,
                iconBg = IndigoSoft,
                iconTint = Indigo,
                title = stringResource(R.string.jv_datapacks_installed, packs.size),
                trailing = if (packs.isNotEmpty()) {
                    {
                        StatusDotPill(
                            text = "${packs.count { it.enabled }}/${packs.size}",
                            color = Indigo,
                            showDot = false
                        )
                    }
                } else null
            )
            Spacer(Modifier.height(10.dp))
            if (packs.isEmpty()) {
                EmptyHint(icon = Icons.Outlined.FolderZip, text = stringResource(R.string.jv_empty))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    packs.forEach { pack ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = McShape.Row,
                            color = if (pack.enabled) {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            } else {
                                FieldGray.copy(alpha = 0.35f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (pack.problem != null) Coral.copy(alpha = 0.35f) else Line.copy(alpha = 0.65f)
                            )
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 11.dp, vertical = 9.dp)
                            ) {
                                IconBadge(
                                    icon = Icons.Outlined.FolderZip,
                                    containerColor = if (pack.enabled) IndigoSoft else FieldGray,
                                    contentColor = if (pack.enabled) Indigo else Muted,
                                    size = 34.dp,
                                    iconSize = 18.dp,
                                    cornerRadius = 10.dp
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        pack.name,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (pack.enabled) MaterialTheme.colorScheme.onSurface else Muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        buildString {
                                            append(Worlds.formatSize(pack.sizeBytes))
                                            pack.packFormat?.let {
                                                append(" · ")
                                                append(stringResource(R.string.jv_pack_format, it))
                                            }
                                        },
                                        fontSize = 10.5.sp,
                                        color = Muted
                                    )
                                    pack.problem?.let {
                                        Spacer(Modifier.height(2.dp))
                                        Text(it, fontSize = 10.5.sp, color = Coral, maxLines = 2)
                                    }
                                }
                                Spacer(Modifier.width(6.dp))
                                McSwitch(
                                    checked = pack.enabled,
                                    enabled = !running.isRunning && pack.problem == null,
                                    onCheckedChange = { vm.setJavaDataPackEnabled(pack, it) },
                                    modifier = Modifier.scale(0.86f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 资源包：单包表单（URL / SHA-1 / ID / 提示语 / 强制）。 */
@Composable
fun JavaResourcePackTab(vm: McViewModel) {
    val cfg by vm.resourcePack.collectAsState()
    val issues by vm.resourcePackIssues.collectAsState()
    val running by vm.serverState.collectAsState()
    val isBootstrapped by vm.isBootstrapped.collectAsState()

    var url by remember(cfg?.url) { mutableStateOf(cfg?.url.orEmpty()) }
    var sha1 by remember(cfg?.sha1) { mutableStateOf(cfg?.sha1.orEmpty()) }
    var packId by remember(cfg?.id) { mutableStateOf(cfg?.id.orEmpty()) }
    var prompt by remember(cfg?.prompt) { mutableStateOf(cfg?.prompt.orEmpty()) }
    var required by remember(cfg?.required) { mutableStateOf(cfg?.required ?: false) }

    val sha1Launcher = rememberSafeLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) vm.fillResourcePackSha1(uri) }

    LaunchedEffect(isBootstrapped) { if (isBootstrapped) vm.loadJavaAddons() }

    TonalSurfaceCard {
        CardHeaderRow(
            icon = Icons.Outlined.Image,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = stringResource(R.string.jv_rp_title)
        )
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.jv_rp_desc), color = Muted, fontSize = 11.5.sp, lineHeight = 16.5.sp)
        if (running.isRunning) {
            Spacer(Modifier.height(10.dp))
            JavaStopFirstBanner()
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text(stringResource(R.string.jv_rp_url), fontSize = 12.sp) },
            placeholder = { Text("https://…/pack.zip", fontSize = 12.sp) },
            singleLine = true,
            enabled = !running.isRunning,
            shape = McShape.ControlCompact,
            modifier = Modifier
                .fillMaxWidth()
                .skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.ControlCompact)
        )
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = sha1,
                onValueChange = { sha1 = it },
                label = { Text(stringResource(R.string.jv_rp_sha1), fontSize = 12.sp) },
                singleLine = true,
                enabled = !running.isRunning,
                shape = McShape.ControlCompact,
                modifier = Modifier
                    .weight(1f)
                    .skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.ControlCompact)
            )
            Spacer(Modifier.width(8.dp))
            TextButton(
                onClick = { sha1Launcher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                enabled = !running.isRunning
            ) {
                Icon(Icons.Outlined.Image, null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.jv_rp_pick_file), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(stringResource(R.string.jv_rp_sha1_hint), color = Muted, fontSize = 10.5.sp)
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = packId,
            onValueChange = { packId = it },
            label = { Text(stringResource(R.string.jv_rp_id), fontSize = 12.sp) },
            singleLine = true,
            enabled = !running.isRunning,
            shape = McShape.ControlCompact,
            modifier = Modifier
                .fillMaxWidth()
                .skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.ControlCompact)
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it },
            label = { Text(stringResource(R.string.jv_rp_prompt), fontSize = 12.sp) },
            singleLine = true,
            enabled = !running.isRunning,
            shape = McShape.ControlCompact,
            modifier = Modifier
                .fillMaxWidth()
                .skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.ControlCompact)
        )
        Spacer(Modifier.height(12.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = McShape.Row,
            color = FieldGray.copy(alpha = 0.55f),
            border = BorderStroke(1.dp, Line.copy(alpha = 0.65f))
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.jv_rp_required), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(stringResource(R.string.jv_rp_required_desc), color = Muted, fontSize = 11.sp)
                }
                Spacer(Modifier.width(8.dp))
                McSwitch(
                    checked = required,
                    enabled = !running.isRunning,
                    onCheckedChange = { required = it }
                )
            }
        }
        if (issues.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Row)
                    .background(CoralSoft.copy(alpha = 0.65f))
                    .border(1.dp, Coral.copy(alpha = 0.28f), McShape.Row)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                issues.forEach { Text("• $it", color = Coral, fontSize = 11.sp) }
            }
        }
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = { vm.saveResourcePack(JavaResourcePack.Config(url, sha1, packId, prompt, required)) },
            enabled = !running.isRunning,
            shape = McShape.ControlCompact,
            colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
            modifier = Modifier
                .fillMaxWidth()
                .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
        ) {
            Icon(Icons.Outlined.Save, null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.jv_rp_save), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun JavaStopFirstBanner() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(McShape.Row)
            .background(CoralSoft.copy(alpha = 0.7f))
            .border(1.dp, Coral.copy(alpha = 0.28f), McShape.Row)
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Outlined.WarningAmber, null, tint = Coral, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(7.dp))
        Text(stringResource(R.string.jv_stop_first), color = Coral, fontSize = 11.5.sp)
    }
}

private fun pickDisplayName(context: Context, uri: android.net.Uri): String =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() else "" }
            .orEmpty()
    }.getOrDefault("")
