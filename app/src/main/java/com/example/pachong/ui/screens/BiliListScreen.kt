package com.example.pachong.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.pachong.data.BiliApi
import com.example.pachong.data.ImageLoaders
import com.example.pachong.data.VideoItem
import com.example.pachong.ui.components.LoadingBox
import com.example.pachong.ui.components.MessageBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** B站热门视频列表（简约卡片式） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BiliListScreen(
    sessdata: String?,
    onVideoClick: (VideoItem) -> Unit,
    onLoginClick: () -> Unit,
    onSearchClick: () -> Unit,
    onDownloadClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var videos by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        try {
            videos = withContext(Dispatchers.IO) { BiliApi.fetchPopularVideos(sessdata) }
        } catch (e: Exception) {
            errorMsg = e.message ?: "加载失败"
        }
        loading = false
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("热门视频") },
                actions = {
                    TextButton(onClick = onSearchClick) { Text("搜索") }
                    TextButton(onClick = onDownloadClick) { Text("下载") }
                    TextButton(onClick = onLoginClick) {
                        Text(if (sessdata == null) "登录" else "已登录")
                    }
                }
            )
        }
    ) { padding ->
        when {
            loading -> LoadingBox(Modifier.padding(padding))
            errorMsg.isNotEmpty() -> MessageBox(errorMsg, isError = true, modifier = Modifier.padding(padding))
            videos.isEmpty() -> MessageBox("暂无内容", modifier = Modifier.padding(padding))
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(videos, key = { it.bvid }) { v ->
                    VideoCard(video = v, imageLoader = ImageLoaders.bili(context)) { onVideoClick(v) }
                }
            }
        }
    }
}

/** 视频卡片：16:9 封面 + 标题 + 作者/播放/弹幕 */
@Composable
fun VideoCard(video: VideoItem, imageLoader: coil.ImageLoader, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column {
            AsyncImage(
                model = video.coverUrl,
                contentDescription = video.title,
                contentScale = ContentScale.Crop,
                imageLoader = imageLoader,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
            )
            Column(Modifier.padding(12.dp)) {
                Text(
                    video.title,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (video.upName.isNotEmpty()) {
                        Text(
                            video.upName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    if (video.viewCount > 0) {
                        Text(
                            "播放 ${BiliApi.formatCount(video.viewCount)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (video.danmakuCount > 0) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "弹幕 ${BiliApi.formatCount(video.danmakuCount)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
