package com.mineserve.mobile.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.ui.graphics.vector.ImageVector
import com.mineserve.mobile.R

/** 底部导航 Tab：labelRes 为本地化资源 id（渲染处用 stringResource 取当前语言） */
enum class McTab(val labelRes: Int, val icon: ImageVector) {
    Dashboard(R.string.tab_dashboard, Icons.Outlined.Dashboard),
    /** 底栏特色「建服」Tab（保留 Download 枚举名以 100% 兼容历史配置与皮肤槽位） */
    Download(R.string.tab_download, Icons.Outlined.RocketLaunch),
    ServerManagement(R.string.tab_server_management, Icons.Outlined.Dns),
    Terminal(R.string.tab_terminal, Icons.Outlined.Terminal),
    Settings(R.string.tab_settings, Icons.Outlined.Settings)
}
