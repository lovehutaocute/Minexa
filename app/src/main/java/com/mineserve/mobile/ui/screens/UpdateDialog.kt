package com.mineserve.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.BuildConfig
import com.mineserve.mobile.R
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.McViewModel.UpdateUiState
import com.mineserve.mobile.ui.SmoothProgressBar
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.FieldGray
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted

@Composable
fun UpdateDialog(vm: McViewModel) {
    val visible by vm.updateDialogVisible.collectAsState()
    val state by vm.updateState.collectAsState()
    if (!visible) return
    when (val current = state) {
        UpdateUiState.Checking -> AppDialog(
            onDismissRequest = vm::dismissUpdateDialog,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Outlined.SystemUpdate, IndigoSoft, Indigo, size = 32.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.upd_checking), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp, color = Indigo)
                    Text(
                        "v${BuildConfig.VERSION_NAME}",
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Muted
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = vm::dismissUpdateDialog) {
                    Text(stringResource(R.string.upd_cancel), color = Muted)
                }
            }
        )
        is UpdateUiState.Available -> AppDialog(
            onDismissRequest = vm::skipCurrentUpdate,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Outlined.SystemUpdate, IndigoSoft, Indigo, size = 34.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            stringResource(R.string.upd_found, current.release.tag),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(2.dp))
                        Surface(color = IndigoSoft, shape = McShape.Circle) {
                            Text(
                                "v${BuildConfig.VERSION_NAME} → v${current.release.tag}",
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                color = Indigo,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.upd_notes_title),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Muted
                    )
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(McShape.Row)
                            .background(FieldGray.copy(alpha = 0.65f))
                            .border(1.dp, Line.copy(alpha = 0.65f), McShape.Row)
                            .padding(10.dp)
                    ) {
                        Text(
                            current.release.notes.ifBlank { stringResource(R.string.upd_notes_empty) },
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .heightIn(max = 180.dp)
                                .verticalScroll(rememberScrollState())
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(McShape.Row)
                            .background(CoralSoft.copy(alpha = 0.65f))
                            .border(1.dp, Coral.copy(alpha = 0.25f), McShape.Row)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = Coral,
                            modifier = Modifier
                                .padding(top = 1.dp)
                                .size(15.dp)
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            stringResource(R.string.upd_warn),
                            color = Coral,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
            },
            confirmButton = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TextButton(onClick = vm::openGithubUpdate) {
                        Text(stringResource(R.string.upd_github), color = Muted)
                    }
                    Button(
                        onClick = vm::downloadUpdate,
                        shape = McShape.ControlCompact,
                        colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                        modifier = Modifier.skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
                    ) {
                        Text(stringResource(R.string.upd_download), fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = vm::skipCurrentUpdate) {
                    Text(stringResource(R.string.upd_skip), color = Muted)
                }
            }
        )
        is UpdateUiState.Downloading -> AppDialog(
            onDismissRequest = {},
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Outlined.Download, IndigoSoft, Indigo, size = 32.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.upd_downloading), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                val pct = (current.progress.coerceIn(0f, 1f) * 100).toInt()
                Column(Modifier.fillMaxWidth()) {
                    SmoothProgressBar(
                        progress = current.progress.coerceIn(0f, 1f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                        color = Indigo
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("v${current.release.tag}", fontSize = 12.sp, color = Muted, fontFamily = FontFamily.Monospace)
                        Text("$pct%", fontSize = 12.sp, color = Indigo, fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {}
        )
        is UpdateUiState.Downloaded -> AppDialog(
            onDismissRequest = vm::dismissUpdateDialog,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Outlined.CheckCircle, MintSoft, Mint, size = 32.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.upd_downloaded), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Text(
                    stringResource(R.string.upd_install_hint),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = { vm.installDownloadedUpdate(current.apkPath) },
                    shape = McShape.ControlCompact,
                    colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                    modifier = Modifier.skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
                ) {
                    Text(stringResource(R.string.upd_install), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissUpdateDialog) {
                    Text(stringResource(R.string.upd_install_later), color = Muted)
                }
            }
        )
        is UpdateUiState.Failed -> AppDialog(
            onDismissRequest = vm::dismissUpdateDialog,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Outlined.ErrorOutline, CoralSoft, Coral, size = 32.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.upd_failed), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Text(
                    current.message,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (current.release == null) vm.checkForUpdate(manual = true) else vm.downloadUpdate()
                    },
                    shape = McShape.ControlCompact,
                    colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                    modifier = Modifier.skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
                ) {
                    Text(
                        if (current.release == null) stringResource(R.string.upd_retry_check)
                        else stringResource(R.string.upd_retry_download),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissUpdateDialog) {
                    Text(stringResource(R.string.upd_close), color = Muted)
                }
            }
        )
        UpdateUiState.Idle -> Unit
    }
}
