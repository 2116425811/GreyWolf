package com.example.pachong.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pachong.data.BiliApi
import com.example.pachong.data.Episode
import com.example.pachong.data.QualityOption
import com.example.pachong.data.VideoItem
import com.example.pachong.data.VideoPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ==================== 热门 ====================

@Composable
fun BiliPopularScreen(state: AppState) {
    var videos by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(reload) {
        loading = true
        error = ""
        try {
            videos = withContext(Dispatchers.IO) { BiliApi.fetchPopularVideos(AppConfig.sessdata) }
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        }
        loading = false
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            "B站热门",
            if (AppConfig.sessdata != null) "已登录 B站：可选 1080P 及以上清晰度"
            else "未登录：默认最高 480P，可在「设置」里扫码登录"
        ) {
            OutlinedButton(onClick = { reload++ }) { Text("刷新") }
        }
        Box(Modifier.fillMaxSize()) {
            when {
                loading -> CenterBox {
                    CircularProgressIndicator()
                    Text("正在加载热门视频…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                error.isNotEmpty() -> CenterBox {
                    Text(error, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = { reload++ }) { Text("重试") }
                }
                videos.isEmpty() -> CenterBox { Text("暂无数据", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                else -> VideoGrid(videos) { state.detail = DetailTarget.Bili(it) }
            }
        }
    }
}

@Composable
private fun VideoGrid(videos: List<VideoItem>, onClick: (VideoItem) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(232.dp),
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(videos) { v -> VideoCard(v) { onClick(v) } }
    }
}

@Composable
private fun VideoCard(video: VideoItem, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column {
            RemoteImage(video.coverUrl, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            Column(Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
                Text(
                    video.title,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        video.upName.ifEmpty { " " },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "▶ ${BiliApi.formatCount(video.viewCount)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

// ==================== 搜索 ====================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(state: AppState) {
    var keyword by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var searched by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun doSearch(text: String) {
        val k = text.trim()
        if (k.isEmpty() || loading) return
        keyword = k
        AppConfig.addRecentSearch(k)
        scope.launch {
            loading = true
            error = ""
            searched = true
            try {
                results = withContext(Dispatchers.IO) { BiliApi.searchVideos(k, AppConfig.sessdata) }
            } catch (e: Exception) {
                error = e.message ?: "搜索失败"
                results = emptyList()
            }
            loading = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("搜索 B站视频 / 番剧", "支持普通视频、番剧与影视，结果来自 B站搜索接口") {}
        Row(Modifier.padding(horizontal = 24.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("输入视频、番剧或 UP 主关键词") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                shape = RoundedCornerShape(12.dp)
            )
            Spacer(Modifier.width(10.dp))
            Button(
                onClick = { doSearch(keyword) },
                enabled = keyword.isNotBlank() && !loading,
                modifier = Modifier.height(56.dp)
            ) { Text("搜索") }
        }
        Box(Modifier.fillMaxSize().padding(top = 6.dp)) {
            when {
                loading -> CenterBox {
                    CircularProgressIndicator()
                    Text("搜索中…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                searched && error.isNotEmpty() -> CenterBox {
                    Text(error, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = { doSearch(keyword) }) { Text("重试") }
                }
                searched && results.isEmpty() -> CenterBox { Text("没有找到相关结果", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                searched -> VideoGrid(results) { state.detail = DetailTarget.Bili(it) }
                else -> RecentSearchPanel(onPick = { doSearch(it) })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecentSearchPanel(onPick: (String) -> Unit) {
    val recent = AppConfig.recentSearch
    if (recent.isEmpty()) {
        CenterBox {
            Text("输入关键词开始搜索", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("搜索历史会保存在本机", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 14.dp)) {
        Text("最近搜索", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            recent.forEach { k -> AssistChip(onClick = { onPick(k) }, label = { Text(k) }) }
        }
    }
}

// ==================== 详情 ====================

@Composable
fun BiliDetailScreen(state: AppState, video: VideoItem) {
    val sessdata = AppConfig.sessdata
    var pages by remember(video) { mutableStateOf<List<VideoPage>>(emptyList()) }
    var pageIndex by remember(video) { mutableStateOf(0) }
    var epIndex by remember(video) { mutableStateOf(0) }
    var currentEpId by remember(video) { mutableStateOf(video.epId) }
    var cid by remember(video) { mutableStateOf(0L) }
    var qualities by remember(video) { mutableStateOf<List<QualityOption>>(emptyList()) }
    var selectedQn by remember(video) { mutableStateOf(if (sessdata != null) 80 else 32) }
    var loading by remember(video) { mutableStateOf(true) }
    var error by remember(video) { mutableStateOf("") }
    var reload by remember(video) { mutableStateOf(0) }

    // 普通视频：取分P列表
    LaunchedEffect(video, sessdata) {
        if (video.epId == 0L) {
            pages = withContext(Dispatchers.IO) {
                runCatching { BiliApi.fetchPages(video.bvid, sessdata) }.getOrDefault(emptyList())
            }
        }
    }

    // 清晰度列表（番剧按 epId，普通视频按 cid）
    LaunchedEffect(video, sessdata, currentEpId, pageIndex, reload) {
        if (currentEpId == 0L && video.bvid.isEmpty()) return@LaunchedEffect
        loading = true
        error = ""
        try {
            val pageCid = pages.getOrNull(pageIndex)?.cid ?: 0L
            val (q, c) = withContext(Dispatchers.IO) {
                BiliApi.getPlayQualities(video.bvid, sessdata, currentEpId, pageCid)
            }
            qualities = q
            cid = c
            if (q.none { it.qn == selectedQn }) selectedQn = q.firstOrNull()?.qn ?: 32
        } catch (e: Exception) {
            error = e.message ?: "清晰度加载失败"
            qualities = emptyList()
        }
        loading = false
    }

    val selectedQual = qualities.firstOrNull { it.qn == selectedQn } ?: qualities.firstOrNull()
    val ep: Episode? = video.episodes.getOrNull(epIndex)
    val downloadTitle = buildString {
        append(video.title)
        if (pages.size > 1) append("_P${pageIndex + 1}")
        if (currentEpId > 0 && ep != null && ep.title.isNotEmpty()) append(" - ").append(ep.title)
    }
    val browserUrl = when {
        currentEpId > 0 -> "https://www.bilibili.com/bangumi/play/ep$currentEpId"
        pages.size > 1 -> "https://www.bilibili.com/video/${video.bvid}?p=${pageIndex + 1}"
        else -> "https://www.bilibili.com/video/${video.bvid}"
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 24.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { state.detail = null }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
            }
            Text(
                if (video.episodes.isNotEmpty()) "番剧详情" else "视频详情",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = { DesktopOps.browse(browserUrl) }) {
                Icon(Icons.Default.OpenInNew, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("在浏览器中打开")
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    val q = selectedQual ?: return@Button
                    val bvidForDownload = video.bvid.ifEmpty { ep?.bvid.orEmpty() }
                    DownloadEngine.startBili(bvidForDownload, cid, currentEpId, q.qn, downloadTitle, sessdata)
                    state.notify("已加入下载列表：${q.desc}")
                },
                enabled = selectedQual != null && !loading
            ) {
                Icon(Icons.Default.Download, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (selectedQual != null) "下载 ${selectedQual.desc}" else "下载")
            }
        }

        Row(
            Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            // 左侧：封面与基本信息
            Column(Modifier.weight(1.25f)) {
                RemoteImage(video.coverUrl, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp)))
                Spacer(Modifier.height(14.dp))
                Text(video.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, lineHeight = 30.sp)
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Text(
                        if (video.upName.isNotEmpty()) "UP：${video.upName}" else if (video.episodes.isNotEmpty()) "番剧" else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text("播放 ${BiliApi.formatCount(video.viewCount)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("弹幕 ${BiliApi.formatCount(video.danmakuCount)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // 右侧：清晰度 / 分P / 选集 / 下载说明
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        when {
                            loading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text("正在获取清晰度…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            error.isNotEmpty() -> {
                                Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                                OutlinedButton(onClick = { reload++ }) { Text("重试") }
                            }
                            else -> {
                                SelectorBox(
                                    label = "清晰度",
                                    options = qualities,
                                    selectedIndex = qualities.indexOfFirst { it.qn == selectedQn },
                                    optionText = { it.desc },
                                    onSelect = { selectedQn = qualities[it].qn }
                                )
                                if (pages.size > 1) {
                                    SelectorBox(
                                        label = "分P（共 ${pages.size} P）",
                                        options = pages,
                                        selectedIndex = pageIndex,
                                        optionText = { "P${it.page}  ${it.part}" },
                                        onSelect = { pageIndex = it }
                                    )
                                }
                                if (video.episodes.isNotEmpty()) {
                                    SelectorBox(
                                        label = "选集（共 ${video.episodes.size} 集）",
                                        options = video.episodes,
                                        selectedIndex = epIndex,
                                        optionText = { it.title.ifEmpty { "第 ${it.epId} 集" } },
                                        onSelect = {
                                            epIndex = it
                                            currentEpId = video.episodes[it].epId
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                if (selectedQual != null && selectedQual.qn >= 80 && Ffmpeg.path == null) {
                    HintCard("未检测到 ffmpeg：1080P 及以上清晰度需要 ffmpeg 合并 DASH 音视频流。可把 ffmpeg 加入 PATH 或设置环境变量 FFMPEG_PATH；否则下载时会自动回退到 MP4 能直接提供的最高档位。")
                }
                HintCard("下载说明：较低清晰度直接下载 MP4 单文件；1080P 及以上通过 DASH 分离流下载，再用 ffmpeg 无损合并，清晰度与网页端一致。进度可在左侧「下载」查看，完成后用系统默认播放器打开。")
            }
        }
    }
}

@Composable
fun <T> SelectorBox(
    label: String,
    options: List<T>,
    selectedIndex: Int,
    optionText: (T) -> String,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(5.dp))
        Box {
            OutlinedButton(onClick = { expanded = true }, enabled = options.isNotEmpty(), shape = RoundedCornerShape(10.dp)) {
                Text(
                    options.getOrNull(selectedIndex)?.let(optionText) ?: "—",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(220.dp)
                )
                Icon(Icons.Default.ArrowDropDown, null)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEachIndexed { i, o ->
                    DropdownMenuItem(
                        text = { Text(optionText(o)) },
                        onClick = {
                            expanded = false
                            onSelect(i)
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun HintCard(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    ) {
        Text(
            text,
            Modifier.padding(14.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 19.sp
        )
    }
}

@Composable
fun ThinProgress(progress: Float?, modifier: Modifier = Modifier) {
    if (progress == null) {
        LinearProgressIndicator(modifier = modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(progress = { progress }, modifier = modifier.fillMaxWidth())
    }
}