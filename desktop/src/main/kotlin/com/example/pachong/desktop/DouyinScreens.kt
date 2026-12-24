package com.example.pachong.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pachong.data.DouyinItem
import com.example.pachong.data.DouyinQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DouyinScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var parsing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    val results = remember { mutableStateListOf<DouyinItem>() }
    val errors = remember { mutableStateListOf<String>() }
    val selectedQuality = remember { mutableStateMapOf<String, Int>() }
    var loggedIn by remember { mutableStateOf<Boolean?>(null) }
    var loggingIn by remember { mutableStateOf(false) }
    var loginStatus by remember { mutableStateOf("") }
    val browserMissing = remember { BrowserLauncher.findBrowser() == null }

    LaunchedEffect(Unit) {
        if (loggedIn == null && !browserMissing) {
            loggedIn = withContext(Dispatchers.IO) {
                runCatching { DouyinDesktop.checkLogin() }.getOrElse { e ->
                    loginStatus = "检测登录态失败：${e.message ?: e.javaClass.simpleName}"
                    false
                }
            }
        }
    }

    fun startLogin() {
        if (loggingIn) return
        loggingIn = true
        loginStatus = "正在打开浏览器窗口…"
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                DouyinLogin.login { msg -> loginStatus = msg }
            }
            loggingIn = false
            loggedIn = ok
            if (ok) {
                loginStatus = ""
                state.notify("抖音登录成功")
            }
        }
    }

    fun startParse() {
        if (parsing) return
        if (loggedIn == false) {
            state.notify("抖音解析需要先登录：点上方「抖音登录」")
            return
        }
        val text = input
        if (text.isBlank()) return
        parsing = true
        errors.clear()
        progress = "正在解析…"
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                DouyinDesktop.resolve(text) { msg -> progress = msg }
            }
            // 重复解析同一作品时替换旧结果，避免列表出现重复 key
            results.removeAll { old -> r.items.any { it.awemeId == old.awemeId } }
            results.addAll(0, r.items)
            errors.addAll(r.errors)
            if (r.items.isNotEmpty()) input = ""
            progress = ""
            parsing = false
            if (r.items.isNotEmpty()) state.notify("解析到 ${r.items.size} 个作品")
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("抖音无水印解析", "粘贴分享链接或视频 ID，支持视频（4K / 2K / 1080P …）与图文作品（按原图保存到单独文件夹）") {}

        // 登录态与输入区
        Column(Modifier.padding(horizontal = 24.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val dotColor = when {
                            browserMissing -> MaterialTheme.colorScheme.error
                            loggedIn == true -> Color(0xFF22C55E)
                            loggedIn == false -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Box(Modifier.size(9.dp).clip(CircleShape).background(dotColor))
                        val statusText = when {
                            browserMissing -> "未找到 Edge / Chrome 浏览器（抖音解析依赖本机浏览器）"
                            loggingIn -> loginStatus.ifEmpty { "正在打开浏览器窗口…" }
                            loggedIn == null -> "正在检测抖音登录态…"
                            loggedIn == true -> "抖音已登录"
                            else -> loginStatus.ifEmpty { "抖音未登录" }
                        }
                        Text(statusText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        if (!browserMissing) {
                            TextButton(onClick = { startLogin() }, enabled = !loggingIn) {
                                Text(if (loggedIn == true) "重新登录" else "抖音登录")
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("粘贴抖音分享链接 / 视频页链接 / 视频 ID，可一次粘贴多条") },
                            maxLines = 3,
                            shape = RoundedCornerShape(12.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Button(onClick = { startParse() }, enabled = !parsing && input.isNotBlank() && !browserMissing) {
                            Text(if (parsing) "解析中…" else "解析")
                        }
                    }
                    if (parsing) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(progress.ifEmpty { "正在解析…" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (errors.isNotEmpty()) {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f))
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        errors.forEach { e ->
                            Text("· $e", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }

        if (results.isEmpty()) {
            CenterBox {
                if (parsing) {
                    Text("正在通过浏览器抓取作品详情，请稍候…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("解析结果会显示在这里", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "解析原理与手机端一致：用本机浏览器的独立配置文件打开抖音网页版，截获页面自己发出的详情请求；首次使用需先点「抖音登录」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(results, key = { it.awemeId + ":" + it.playUrl.hashCode() }) { item ->
                    val isSlides = item.isSlides
                    val qualities = item.qualities.ifEmpty {
                        listOf(DouyinQuality(item.quality.ifEmpty { "原画" }, item.playUrl))
                    }
                    val defaultIdx = qualities.indexOfFirst { it.url == item.playUrl }.coerceAtLeast(0)
                    val idx = (selectedQuality[item.awemeId] ?: defaultIdx).coerceIn(0, qualities.size - 1)
                    val q = qualities[idx]
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            RemoteImage(
                                item.coverUrl,
                                Modifier.width(210.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    item.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "@${item.author.ifEmpty { "未知作者" }}  ·  ${if (isSlides) "图文" else "视频"} ID ${item.awemeId}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (isSlides) {
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                        ) {
                                            Text(
                                                "${item.quality} · 原图无水印",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        Button(onClick = {
                                            DownloadEngine.startDouyinSlides(item.title, item.awemeId, item.images)
                                            state.notify("已加入下载列表：${item.title}")
                                        }) {
                                            Icon(Icons.Default.Download, null, Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("下载全部")
                                        }
                                    } else {
                                        SelectorBox(
                                            label = "清晰度",
                                            options = qualities,
                                            selectedIndex = idx,
                                            optionText = { it.label },
                                            onSelect = { selectedQuality[item.awemeId] = it }
                                        )
                                        Button(onClick = {
                                            DownloadEngine.startDouyin(q.url, item.title, q.label, item.awemeId)
                                            state.notify("已加入下载列表：${item.title}")
                                        }) {
                                            Icon(Icons.Default.Download, null, Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("下载")
                                        }
                                    }
                                    OutlinedButton(onClick = {
                                        DesktopOps.browse(if (isSlides) "https://www.douyin.com/note/${item.awemeId}" else "https://www.douyin.com/video/${item.awemeId}")
                                    }) {
                                        Icon(Icons.Default.OpenInNew, null, Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("打开网页")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DouyinDetailScreen(state: AppState, item: DouyinItem) {
    val isSlides = item.isSlides
    val liveCount = item.images.count { it.videoUrl.isNotEmpty() }
    val qualities = item.qualities.ifEmpty { listOf(DouyinQuality(item.quality.ifEmpty { "原画" }, item.playUrl)) }
    var idx by remember(item) { mutableStateOf(qualities.indexOfFirst { it.url == item.playUrl }.coerceAtLeast(0)) }
    val q = qualities[idx.coerceIn(0, qualities.size - 1)]
    val pageUrl = if (isSlides) "https://www.douyin.com/note/${item.awemeId}" else "https://www.douyin.com/video/${item.awemeId}"

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 24.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { state.detail = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            Text(if (isSlides) "抖音图文" else "抖音视频", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = { DesktopOps.browse(pageUrl) }) {
                Icon(Icons.Default.OpenInNew, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("打开网页")
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                if (isSlides) {
                    DownloadEngine.startDouyinSlides(item.title, item.awemeId, item.images)
                } else {
                    DownloadEngine.startDouyin(q.url, item.title, q.label, item.awemeId)
                }
                state.notify("已加入下载列表：${item.title}")
            }) {
                Icon(Icons.Default.Download, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (isSlides) "下载全部（${item.images.size} 张）" else "下载 ${q.label}")
            }
        }
        Row(
            Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Column(Modifier.weight(1.25f)) {
                RemoteImage(item.coverUrl, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp)))
                Spacer(Modifier.height(14.dp))
                Text(item.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, lineHeight = 30.sp)
                Spacer(Modifier.height(10.dp))
                Text(
                    "@${item.author.ifEmpty { "未知作者" }}  ·  ${if (isSlides) "图文" else "视频"} ID ${item.awemeId}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (isSlides) {
                            Text(item.quality, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                            Text(
                                "共 ${item.images.size} 张图片" +
                                    (if (liveCount > 0) "（含 $liveCount 段实况）" else "") +
                                    "，按 01.jpg、02.jpg… 保存到以作品标题命名的文件夹，原图无水印。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            SelectorBox(
                                label = "清晰度（共 ${qualities.size} 档）",
                                options = qualities,
                                selectedIndex = idx,
                                optionText = { it.label },
                                onSelect = { idx = it }
                            )
                            Text(
                                "无 watermark 地址来自网页版 aweme detail 接口，下载时自动携带 Referer。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                HintCard(
                    if (isSlides) "抖音图文下载：每张图片取无水印原图，实况图会同时保存对应视频（01_实况.mp4）。完成后在左侧「下载」里点「打开文件夹」。"
                    else "抖音下载：所选清晰度的地址可直接下载为 MP4（已去除水印）。完成后在左侧「下载」里用系统默认播放器打开，或点「打开所在文件夹」。"
                )
            }
        }
    }
}