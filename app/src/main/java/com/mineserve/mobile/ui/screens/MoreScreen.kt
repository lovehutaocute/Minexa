package com.mineserve.mobile.ui.screens

import androidx.compose.ui.res.stringResource
import com.mineserve.mobile.R

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.ui.HeaderBlock
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.Muted

private data class MoreEntry(val title: String, val description: String, val icon: ImageVector, val onClick: () -> Unit)

@Composable
fun MoreScreen(onNetwork: () -> Unit, onDiagnostics: () -> Unit, onKeepAlive: () -> Unit, onHelp: () -> Unit, onCrashReports: () -> Unit) {
    val entries = listOf(
        MoreEntry(stringResource(R.string.more_network), stringResource(R.string.more_network_desc), Icons.Outlined.Cloud, onNetwork),
        MoreEntry(stringResource(R.string.more_diagnostics), stringResource(R.string.more_diagnostics_desc), Icons.Outlined.HealthAndSafety, onDiagnostics),
        MoreEntry(stringResource(R.string.more_crash), stringResource(R.string.more_crash_desc), Icons.Outlined.Warning, onCrashReports),
        MoreEntry(stringResource(R.string.more_keepalive), stringResource(R.string.more_keepalive_desc), Icons.Outlined.FavoriteBorder, onKeepAlive),
        MoreEntry(stringResource(R.string.more_help), stringResource(R.string.more_help_desc), Icons.AutoMirrored.Outlined.HelpOutline, onHelp)
    )
    Column(Modifier.fillMaxSize()) {
        HeaderBlock("MORE", stringResource(R.string.more_more))
        LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxSize().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(entries) { entry ->
                Card(onClick = entry.onClick, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(entry.icon, null, tint = Indigo, modifier = Modifier.size(26.dp))
                        Text(entry.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(entry.description, fontSize = 11.sp, color = Muted)
                    }
                }
            }
        }
    }
}
