package com.example.pachong.ui.screens

import android.app.Activity
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.pachong.data.BiliApi
import com.example.pachong.data.DownloadManager
import com.example.pachong.data.DouyinItem
import com.example.pachong.data.QualityOption
import com.example.pachong.data.VideoItem
import com.example.pachong.data.VideoPage
import com.example.pachong.data.XApi
import com.example.pachong.data.XItem
import com.example.pachong.data.XQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 播放源：B站视频、抖音无水印视频 或 X 视频 */
sealed interface PlaySource {
    data class Bili(val video: VideoItem, val sessdata: String?) : PlaySource
    data class Douyin(val item: DouyinItem) : PlaySource
    data class X(val item: XItem, val quality: XQuality? = null) : PlaySource
}

/** 通用播放页：B站（清晰度/选集/下载）+ 抖音（无水印/下载）+ X（多清晰度/下载） */
@OptIn(ExperimentalMaterial3Api::class, UnstableApi::class)
@Composable
fun PlayerScreen(source: PlaySource, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isBili = source is PlaySource.Bili
    val isX = source is PlaySource.X
    val video = (source as? PlaySource.Bili)?.video
    val douyinItem = (source as? PlaySource.Douyin)?.item
    val xItem = (source as? PlaySource.X)?.item
    val xInitialQuality = (source as? PlaySource.X)?.quality
    val sessdata = (source as? PlaySource.Bili)?.sessdata

    var cid by remember { mutableStateOf(0L) }
    var qualities by remember { mutableStateOf<List<QualityOption>>(emptyList()) }
    var selectedQn by remember { mutableStateOf(if (sessdata != null) 80 else 32) }
    var playUrl by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf("") }
    var downloading by remember { mutableStateOf(false) }
    var showQualityMenu by remember { mutableStateOf(false) }
    var showDlMenu by remember { mutableStateOf(false) }
    var showEpMenu by remember { mutableStateOf(false) }
    var showPageMenu by remember { mutableStateOf(false) }
    var pages by remember { mutableStateOf<List<VideoPage>>(emptyList()) }
    var currentPageIndex by remember { mutableStateOf(0) }
    var currentEpIndex by remember { mutableStateOf(0) }
    var currentEpId by remember { mutableStateOf(video?.epId ?: 0L) }
    var douyinQualityIndex by remember { mutableStateOf(0) }
    var xQualityIndex by remember { mutableStateOf(0) }

    fun startDownload(qn: Int? = null, douyinUrl: String? = null) {
        if (isBili) {
            val target = qn ?: selectedQn
            // 地址解析放到下载引擎内部：恢复下载时需要用最新签名地址重新解析
            DownloadManager.startBili(
                context = context,
                bvid = video!!.bvid,
                cid = cid,
                epId = currentEpId,
                qn = target,
                title = if (pages.size > 1) "${video.title}_P${currentPageIndex + 1}" else video.title,
                sessdata = sessdata
            )
            Toast.makeText(context, "已开始下载，去下载页查看", Toast.LENGTH_SHORT).show()
        } else {
            douyinItem?.let {
                DownloadManager.start(context, douyinUrl ?: it.playUrl, it.title, null)
                Toast.makeText(context, "已开始下载，去下载页查看", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 首次加载：B站拿清晰度列表 + cid；抖音直接用无水印地址
    LaunchedEffect(source) {
        loading = true
        try {
            if (isBili) {
                val (qList, c, pgs) = withContext(Dispatchers.IO) {
                    val list = if (video!!.epId == 0L) BiliApi.fetchPages(video.bvid, sessdata) else emptyList()
                    val firstCid = list.firstOrNull()?.cid ?: 0L
                    val (q, cc) = BiliApi.getPlayQualities(video.bvid, sessdata, video.epId, firstCid)
                    Triple(q, cc, list)
                }
                qualities = qList
                pages = pgs
                currentPageIndex = 0
                cid = c
                selectedQn = qList.firstOrNull { it.qn == selectedQn }?.qn ?: qList.firstOrNull()?.qn ?: 32
            } else if (isX) {
                val qs = xItem?.videos?.firstOrNull()?.qualities.orEmpty()
                xQualityIndex = qs.indexOfFirst { it.url == xInitialQuality?.url }.coerceAtLeast(0)
                playUrl = qs.getOrNull(xQualityIndex)?.url ?: xItem?.videos?.firstOrNull()?.bestUrl
            } else {
                // 抖音：默认档位 = 解析时选定的 H.264 最高分辨率，其余档位可在清晰度菜单切换
                val qs = douyinItem?.qualities.orEmpty()
                douyinQualityIndex = qs.indexOfFirst { it.url == douyinItem?.playUrl }.coerceAtLeast(0)
                playUrl = qs.getOrNull(douyinQualityIndex)?.url ?: douyinItem?.playUrl
            }
            errorMsg = ""
        } catch (e: Exception) {
            errorMsg = e.message ?: "加载失败"
        }
        loading = false
    }

    // B站：清晰度/选集变化后重新解析播放地址
    LaunchedEffect(cid, selectedQn, currentEpId) {
        if (!isBili) return@LaunchedEffect
        if (cid == 0L && currentEpId == 0L) return@LaunchedEffect
        loading = true
        try {
            playUrl = withContext(Dispatchers.IO) {
                BiliApi.resolvePlayUrl(video!!.bvid, cid, selectedQn, sessdata, currentEpId)
            }
            errorMsg = ""
        } catch (e: Exception) {
            errorMsg = e.message ?: "加载失败"
        }
        loading = false
    }

    val exoPlayer = remember(playUrl) {
        if (playUrl == null) null else {
            val props = if (isBili) {
                buildMap<String, String> {
                    put("User-Agent", "Mozilla/5.0")
                    put("Referer", "https://www.bilibili.com")
                    if (sessdata != null) put("Cookie", "SESSDATA=$sessdata")
                }
            } else if (isX) {
                buildMap<String, String> {
                    put("User-Agent", XApi.DESKTOP_UA)
                    put("Referer", "https://x.com/")
                }
            } else {
                buildMap<String, String> {
                    put("User-Agent", "Mozilla/5.0")
                    put("Referer", "https://www.douyin.com/")
                }
            }
            val httpFactory = DefaultHttpDataSource.Factory().setDefaultRequestProperties(props)
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
                .build().apply {
                    setMediaItem(MediaItem.fromUri(playUrl!!))
                    prepare()
                    playWhenReady = true
                }
        }
    }
    DisposableEffect(playUrl) { onDispose { exoPlayer?.release() } }

    // 播放页沉浸全屏
    DisposableEffect(Unit) {
        val activity = context as Activity
        val window = activity.window
        val original = window.decorView.systemUiVisibility
        window.decorView.systemUiVisibility = (
            android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            )
        onDispose { window.decorView.systemUiVisibility = original }
    }

    var showControls by remember { mutableStateOf(true) }
    val currentQnDesc = qualities.firstOrNull { it.qn == selectedQn }?.desc ?: "${selectedQn}P"
    val currentDouyinQuality = douyinItem?.qualities?.getOrNull(douyinQualityIndex)?.label
        ?: douyinItem?.quality.orEmpty()
    val xQualities = xItem?.videos?.firstOrNull()?.qualities.orEmpty()
    val currentXQuality = xQualities.getOrNull(xQualityIndex)?.label.orEmpty()
    val title = when {
        isBili -> video?.title ?: ""
        isX -> xItem?.title ?: ""
        else -> douyinItem?.title ?: ""
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black).clickable { showControls = !showControls }
    ) {
        when {
            loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            errorMsg.isNotEmpty() -> Column(
                Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("播放失败", color = Color.White, fontSize = 18.sp)
                Spacer(Modifier.height(8.dp))
                Text(errorMsg, color = Color(0xFFFF6B6B), fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                TextButton(onClick = onBack) { Text("返回") }
            }
            exoPlayer != null -> AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = true
                        setShowNextButton(false)
                        setShowPreviousButton(false)
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                },
                update = { view ->
                    // 抖音切换清晰度时 playUrl 直接变化，复用同一个 PlayerView 换绑新实例
                    if (view.player !== exoPlayer) view.player = exoPlayer
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        if (showControls) {
            Row(
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack) { Text("←", color = Color.White, fontSize = 20.sp) }
                Text(
                    title,
                    color = Color.White,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isBili && video?.episodes?.isNotEmpty() == true) {
                    TextButton(onClick = { showEpMenu = true }) {
                        Text("第${currentEpIndex + 1}话", color = Color.White, fontSize = 13.sp)
                    }
                    DropdownMenu(expanded = showEpMenu, onDismissRequest = { showEpMenu = false }) {
                        video.episodes.forEachIndexed { index, ep ->
                            DropdownMenuItem(
                                text = { Text("第${index + 1}话 ${ep.title}") },
                                onClick = {
                                    currentEpIndex = index
                                    currentEpId = ep.epId
                                    showEpMenu = false
                                }
                            )
                        }
                    }
                }
                if (isBili && pages.size > 1) {
                    TextButton(onClick = { showPageMenu = true }) {
                        Text("P${currentPageIndex + 1}", color = Color.White, fontSize = 13.sp)
                    }
                    DropdownMenu(expanded = showPageMenu, onDismissRequest = { showPageMenu = false }) {
                        pages.forEachIndexed { index, pg ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "P${pg.page} ${pg.part}",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                onClick = {
                                    currentPageIndex = index
                                    cid = pg.cid
                                    showPageMenu = false
                                }
                            )
                        }
                    }
                }
                if (isBili && qualities.isNotEmpty()) {
                    TextButton(onClick = { showQualityMenu = true }) {
                        Text(currentQnDesc, color = Color.White, fontSize = 13.sp)
                    }
                    DropdownMenu(expanded = showQualityMenu, onDismissRequest = { showQualityMenu = false }) {
                        qualities.forEach { q ->
                            DropdownMenuItem(
                                text = { Text(q.desc) },
                                onClick = {
                                    selectedQn = q.qn
                                    showQualityMenu = false
                                }
                            )
                        }
                    }
                }
                if (isX && xQualities.isNotEmpty()) {
                    TextButton(onClick = { showQualityMenu = true }) {
                        Text(currentXQuality, color = Color.White, fontSize = 13.sp)
                    }
                    DropdownMenu(expanded = showQualityMenu, onDismissRequest = { showQualityMenu = false }) {
                        xQualities.forEachIndexed { idx, q ->
                            DropdownMenuItem(
                                text = { Text(q.label) },
                                onClick = {
                                    xQualityIndex = idx
                                    playUrl = q.url
                                    showQualityMenu = false
                                }
                            )
                        }
                    }
                }
                if (!isBili && !isX && douyinItem != null && douyinItem.qualities.isNotEmpty()) {
                    TextButton(onClick = { showQualityMenu = true }) {
                        Text(currentDouyinQuality, color = Color.White, fontSize = 13.sp)
                    }
                    DropdownMenu(expanded = showQualityMenu, onDismissRequest = { showQualityMenu = false }) {
                        douyinItem.qualities.forEachIndexed { idx, q ->
                            DropdownMenuItem(
                                text = { Text(q.label) },
                                onClick = {
                                    douyinQualityIndex = idx
                                    playUrl = q.url
                                    showQualityMenu = false
                                }
                            )
                        }
                    }
                }
                if (downloading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp).padding(end = 8.dp),
                        color = Color.White
                    )
                } else {
                    TextButton(onClick = { showDlMenu = true }) { Text("下载", color = Color.White, fontSize = 13.sp) }
                    DropdownMenu(expanded = showDlMenu, onDismissRequest = { showDlMenu = false }) {
                        if (isBili) {
                            qualities.forEach { q ->
                                DropdownMenuItem(
                                    text = { Text("${q.desc} 下载") },
                                    onClick = { showDlMenu = false; startDownload(q.qn) }
                                )
                            }
                        } else if (isX) {
                            xQualities.forEach { q ->
                                DropdownMenuItem(
                                    text = { Text("${q.label} 下载") },
                                    onClick = {
                                        showDlMenu = false
                                        xItem?.let {
                                            DownloadManager.startXSingle(context, it, q)
                                            Toast.makeText(context, "已开始下载，去下载页查看", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                )
                            }
                        } else {
                            val qs = douyinItem?.qualities.orEmpty()
                            if (qs.isNotEmpty()) {
                                qs.forEach { q ->
                                    DropdownMenuItem(
                                        text = { Text("${q.label} 无水印下载") },
                                        onClick = { showDlMenu = false; startDownload(douyinUrl = q.url) }
                                    )
                                }
                            } else {
                                DropdownMenuItem(
                                    text = { Text("无水印下载") },
                                    onClick = { showDlMenu = false; startDownload() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
