package com.mineserve.mobile.ui.screens.themestore

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.data.skin.SkinRepository
import com.mineserve.mobile.data.skin.SkinState
import com.mineserve.mobile.data.skin.store.STORE_PAGE_SIZE
import com.mineserve.mobile.data.skin.store.SukiThemeImportMeta
import com.mineserve.mobile.data.skin.store.ThemeDownloadProgress
import com.mineserve.mobile.data.skin.store.ThemeStoreDefaults
import com.mineserve.mobile.data.skin.store.ThemeStoreItem
import com.mineserve.mobile.data.skin.store.ThemeStoreRepository
import com.mineserve.mobile.data.skin.store.ThemeStoreSort
import com.mineserve.mobile.data.skin.store.ThemeStoreSource
import com.mineserve.mobile.data.skin.store.filterByQuery
import com.mineserve.mobile.data.skin.store.filterByThemeTags
import com.mineserve.mobile.data.skin.store.isR18Theme
import com.mineserve.mobile.data.skin.store.popularThemeTags
import com.mineserve.mobile.data.skin.store.sortedByStoreOrder
import com.mineserve.mobile.data.skin.store.themeTagDisplayLabel
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Muted
import kotlinx.coroutines.launch

/**
 * 「主题商店」标签页内容（嵌入在 [com.mineserve.mobile.ui.screens.ThemeScreen] 内）。
 *
 * 直接复用 SukiSU-Nova 商店的目录结构、双列封面网格、标签/搜索/排序、源切换与详情下载流程。
 */
@Composable
fun ThemeStoreTabContent(
    skinState: SkinState,
    skinRepository: SkinRepository,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val storeRepo = remember { ThemeStoreRepository(context.applicationContext) }
    val scope = rememberCoroutineScope()

    var sources by remember { mutableStateOf(storeRepo.getAllSources()) }
    var selectedSourceUrl by remember { mutableStateOf(storeRepo.getSelectedSourceUrl()) }
    val activeSource = remember(sources, selectedSourceUrl) {
        sources.firstOrNull { it.baseUrl.equals(selectedSourceUrl, ignoreCase = true) }
            ?: sources.firstOrNull()
            ?: ThemeStoreDefaults.BUILTIN_SOURCES.first()
    }

    var allItems by remember { mutableStateOf<List<ThemeStoreItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var fromCache by remember { mutableStateOf(false) }
    var maintenance by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    var searchQuery by remember { mutableStateOf("") }
    var selectedTags by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sortOrder by remember { mutableStateOf(ThemeStoreSort.Heat) }
    var showR18 by remember { mutableStateOf(false) }
    var visibleCount by remember { mutableIntStateOf(STORE_PAGE_SIZE) }

    var detailItem by remember { mutableStateOf<ThemeStoreItem?>(null) }
    var showSourcesDialog by remember { mutableStateOf(false) }
    var downloadingKey by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableStateOf<ThemeDownloadProgress?>(null) }

    fun loadCatalog(source: ThemeStoreSource, force: Boolean) {
        scope.launch {
            if (force) refreshing = true else loading = allItems.isEmpty()
            errorText = null
            if (!force && allItems.isEmpty()) {
                storeRepo.readCachedCatalog(source)?.let { cached ->
                    maintenance = cached.maintenance
                    allItems = cached.themes.map { ThemeStoreItem(it, source) }
                    fromCache = true
                    loading = false
                }
            }
            storeRepo.fetchCatalog(source, forceRefresh = force)
                .onSuccess { res ->
                    maintenance = res.catalog.maintenance
                    allItems = res.catalog.themes.map { ThemeStoreItem(it, source) }
                    fromCache = res.fromCache
                    errorText = null
                }
                .onFailure { err ->
                    errorText = err.message ?: "无法连接到主题商店源"
                }
            loading = false
            refreshing = false
        }
    }

    LaunchedEffect(activeSource.baseUrl) {
        visibleCount = STORE_PAGE_SIZE
        selectedTags = emptySet()
        loadCatalog(activeSource, force = false)
    }

    val safeItems = remember(allItems, showR18) {
        if (showR18) allItems else allItems.filterNot { it.isR18Theme() }
    }
    val popularTags = remember(safeItems) { safeItems.popularThemeTags(limit = 14) }
    val filteredItems = remember(safeItems, searchQuery, selectedTags, sortOrder) {
        safeItems
            .filterByThemeTags(selectedTags)
            .filterByQuery(searchQuery)
            .sortedByStoreOrder(sortOrder)
    }
    val pagedItems = remember(filteredItems, visibleCount) {
        filteredItems.take(visibleCount)
    }
    val installedIds = remember(skinState.installed) {
        skinState.installed.map { it.id }.toSet()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = McSpacing.Page),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 顶部源信息 + 刷新/换源操作行
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedButton(
                onClick = { showSourcesDialog = true },
                shape = McShape.Control,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Outlined.Dns, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = activeSource.name.ifBlank { activeSource.baseUrl },
                    fontSize = 11.5.sp,
                    maxLines = 1
                )
            }
            OutlinedButton(
                onClick = { loadCatalog(activeSource, force = true) },
                enabled = !loading && !refreshing,
                shape = McShape.Control
            ) {
                if (refreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Outlined.Refresh, contentDescription = "刷新", modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(4.dp))
                Text("刷新", fontSize = 11.5.sp)
            }
        }

        // 搜索栏
        OutlinedTextField(
            value = searchQuery,
            onValueChange = {
                searchQuery = it
                visibleCount = STORE_PAGE_SIZE
            },
            singleLine = true,
            shape = McShape.Control,
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            trailingIcon = if (searchQuery.isNotEmpty()) {
                {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Outlined.Close, contentDescription = "清除", modifier = Modifier.size(16.dp))
                    }
                }
            } else null,
            placeholder = { Text("搜索主题名称、作者或标签…", fontSize = 12.sp) },
            modifier = Modifier.fillMaxWidth()
        )

        // 排序 + 热门标签筛选条
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ThemeStoreSort.entries.forEach { s ->
                FilterChip(
                    selected = sortOrder == s,
                    onClick = {
                        sortOrder = s
                        visibleCount = STORE_PAGE_SIZE
                    },
                    label = { Text(s.label, fontSize = 11.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                )
            }
            if (popularTags.isNotEmpty()) {
                Text("|", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 2.dp))
                popularTags.forEach { tag ->
                    val chosen = tag in selectedTags
                    FilterChip(
                        selected = chosen,
                        onClick = {
                            selectedTags = if (chosen) selectedTags - tag else selectedTags + tag
                            visibleCount = STORE_PAGE_SIZE
                        },
                        label = { Text(themeTagDisplayLabel(tag), fontSize = 11.sp) }
                    )
                }
            }
        }

        // 状态横幅
        if (maintenance) {
            ThemeStoreInlineNotice(
                text = "当前商店源正在维护中，请稍后刷新或切换至备用源。",
                isError = true,
                icon = Icons.Outlined.CloudOff
            )
        } else if (errorText != null) {
            ThemeStoreInlineNotice(
                text = "目录加载失败：$errorText（可点击右上角切换备用源或重试）",
                isError = true,
                icon = Icons.Outlined.CloudOff
            )
        } else if (fromCache && allItems.isNotEmpty()) {
            ThemeStoreInlineNotice(
                text = "已加载本地缓存目录（共 ${filteredItems.size} 个主题），点击刷新获取最新内容。"
            )
        }

        // 主体内容区
        when {
            loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Indigo, strokeWidth = 2.5.dp)
                        Spacer(Modifier.height(10.dp))
                        Text("正在连接主题商店…", fontSize = 12.sp, color = Muted)
                    }
                }
            }
            filteredItems.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (allItems.isEmpty()) "暂无可展示的主题" else "没有符合筛选条件的主题",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = Muted,
                        textAlign = TextAlign.Center
                    )
                    if (selectedTags.isNotEmpty() || searchQuery.isNotBlank()) {
                        TextButton(onClick = {
                            selectedTags = emptySet()
                            searchQuery = ""
                        }) { Text("清空筛选条件") }
                    }
                }
            }
            else -> {
                // 双列网格（兼容外层 verticalScroll，避免嵌套 LazyVerticalGrid 高度冲突）
                pagedItems.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        pair.forEach { item ->
                            val localId = item.localSkinId
                            ThemeStoreGridCard(
                                item = item,
                                repository = storeRepo,
                                installed = localId in installedIds,
                                active = localId == skinState.activeId,
                                onClick = { detailItem = item },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (pair.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }

                if (visibleCount < filteredItems.size) {
                    OutlinedButton(
                        onClick = { visibleCount += STORE_PAGE_SIZE },
                        shape = McShape.Control,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                    ) {
                        Text("加载更多（已显示 ${pagedItems.size} / ${filteredItems.size}）", fontSize = 12.sp)
                    }
                }
            }
        }
    }

    // 详情弹窗
    val inspecting = detailItem
    if (inspecting != null) {
        val localId = inspecting.localSkinId
        ThemeStoreDetailDialog(
            item = inspecting,
            repository = storeRepo,
            installed = localId in installedIds,
            active = localId == skinState.activeId,
            downloading = downloadingKey == inspecting.key,
            downloadProgress = if (downloadingKey == inspecting.key) downloadProgress else null,
            busyOther = downloadingKey != null && downloadingKey != inspecting.key,
            onDismiss = { detailItem = null },
            onApplyInstalled = {
                detailItem = null
                scope.launch {
                    skinRepository.select(localId)
                    onNotice("已应用主题：${inspecting.entry.name}")
                }
            },
            onDownloadAndInstall = {
                if (downloadingKey != null) return@ThemeStoreDetailDialog
                downloadingKey = inspecting.key
                downloadProgress = null
                scope.launch {
                    val downloadRes = storeRepo.downloadThemePackage(inspecting) { prog ->
                        downloadProgress = prog
                    }
                    downloadRes.onSuccess { pkgFile ->
                        try {
                            val meta = SukiThemeImportMeta(
                                id = inspecting.entry.id,
                                name = inspecting.entry.name,
                                version = "v${inspecting.entry.version}",
                                author = inspecting.entry.author,
                                description = inspecting.entry.description
                            )
                            skinRepository.installDownloaded(pkgFile, sukiMeta = meta)
                                .onSuccess { installed ->
                                    detailItem = null
                                    onNotice("已下载并应用：${installed.name}")
                                }
                                .onFailure { err ->
                                    onNotice("安装失败：${err.message ?: "主题包格式异常"}")
                                }
                        } finally {
                            runCatching { pkgFile.delete() }
                        }
                    }.onFailure { err ->
                        onNotice("下载失败：${err.message ?: "网络异常"}")
                    }
                    downloadingKey = null
                    downloadProgress = null
                }
            }
        )
    }

    // 商店源切换与自定义源弹窗
    if (showSourcesDialog) {
        ThemeStoreSourcesDialog(
            sources = sources,
            selectedUrl = selectedSourceUrl,
            onSelect = { src ->
                storeRepo.setSelectedSourceUrl(src.baseUrl)
                selectedSourceUrl = src.baseUrl
                showSourcesDialog = false
            },
            onAddCustom = { raw ->
                val added = storeRepo.addCustomSource(raw)
                if (added == null) {
                    "请输入有效的 http:// 或 https:// 地址"
                } else {
                    sources = storeRepo.getAllSources()
                    storeRepo.setSelectedSourceUrl(added.baseUrl)
                    selectedSourceUrl = added.baseUrl
                    showSourcesDialog = false
                    null
                }
            },
            onRemoveCustom = { src ->
                storeRepo.removeCustomSource(src.baseUrl)
                sources = storeRepo.getAllSources()
                selectedSourceUrl = storeRepo.getSelectedSourceUrl()
            },
            onDismiss = { showSourcesDialog = false }
        )
    }
}
