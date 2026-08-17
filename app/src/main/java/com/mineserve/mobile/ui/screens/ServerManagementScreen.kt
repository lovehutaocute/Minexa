package com.mineserve.mobile.ui.screens

import androidx.compose.ui.res.stringResource
import com.mineserve.mobile.R

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.Muted

@Composable
fun ServerManagementScreen(
    vm: McViewModel,
    onPlugins: () -> Unit,
    onProperties: () -> Unit,
    onIcon: () -> Unit,
    onBackup: () -> Unit
) {
    val config by vm.config.collectAsState()
    val state by vm.serverState.collectAsState()
    val active = config.installedCores.firstOrNull { it.name == config.activeCoreName }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.sm_title), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(
            active?.let { stringResource(R.string.sm_active, it.name, it.core.displayName, it.version) } ?: stringResource(R.string.sm_no_core),
            color = if (active == null) Color(0xFFD94B4B) else Muted,
            fontSize = 12.sp
        )
        Text(if (state.isRunning) stringResource(R.string.sm_running) else stringResource(R.string.sm_stopped), color = if (state.isRunning) Color(0xFF2E9B62) else Muted, fontSize = 12.sp)
        ManagementEntry(stringResource(R.string.sm_mods), stringResource(R.string.sm_mods_desc), Icons.Outlined.Extension, onPlugins)
        ManagementEntry(stringResource(R.string.sm_config), stringResource(R.string.sm_config_desc), Icons.Outlined.Tune, onProperties)
        ManagementEntry(stringResource(R.string.sm_icon), stringResource(R.string.sm_icon_desc), Icons.Outlined.Image, onIcon)
        ManagementEntry(stringResource(R.string.sm_backup), stringResource(R.string.sm_backup_desc), Icons.Outlined.Backup, onBackup)
        if (active?.core?.isBedrock == true) {
            Text(stringResource(R.string.sm_pnx_icon_warn), color = Color(0xFFD94B4B), fontSize = 11.sp)
        }
    }
}

@Composable
private fun ManagementEntry(title: String, description: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors()) {
        androidx.compose.foundation.layout.Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null, tint = Indigo)
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(description, color = Muted, fontSize = 12.sp)
            }
        }
    }
}
