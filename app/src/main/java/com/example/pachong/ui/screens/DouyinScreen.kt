package com.example.pachong.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.pachong.data.DouyinApi
import com.example.pachong.data.DouyinItem
import com.example.pachong.data.DouyinWebResolver
import com.example.pachong.data.DownloadManager
import com.example.pachong.data.ImageLoaders
import com.example.pachong.ui.components.MessageBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 抖音模块：分享链接批量解析无水印视频 → 视频列表 → 点击播放 / 下载
 * 与 B站侧体验对齐：列表浏览、播放、下载管理统一复用 DownloadManager
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DouyinScreen(
    onPlay: (DouyinItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var shareText by remember { mutableStateOf("") }
    var items by remember { mutableStateOf<List<DouyinItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun parse() {
        if (shareText.isBlank()) {
            message = "请先粘贴抖音分享内容"
            return
        }
        loading = true
        message = null
        scope.launch {
            val parsed = withContext(Dispatchers.IO) { DouyinApi.resolveShareText(shareText) }
            if (parsed.isNotEmpty()) {
                loading = false
                items = parsed + items
                message = "成功解析 ${parsed.size} 条无水印视频"
                shareText = ""
                return@launch
            }
            // 网络接口取流失败（iesdouyin RENDER_DATA 已失效 / detail 接口需签名），自动降级 WebView 取流
            message = "网络接口未取到播放地址，正在用网页模式解析..."
            DouyinWebResolver.resolve(context, shareText) { result ->
                loading = false
                if (result.isEmpty()) {
                    message = "未解析到视频，请确认分享内容格式（如 https://v.douyin.com/xxxx 或视频ID）"
                } else {
                    items = result + items
                    message = "成功解析 ${result.size} 条视频（网页模式）"
                    shareText = ""
                }
            }
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(title = { Text("抖音视频") })
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // 输入与解析区
            Column(Modifier.padding(12.dp)) {
                OutlinedTextField(
                    value = shareText,
                    onValueChange = { shareText = it },
                    label = { Text("粘贴抖音分享链接") },
                    placeholder = { Text("可一次粘贴多条，如 v.douyin.com/xxx") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { parse() },
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (loading) {
                        CircularProgressIndicator(
                            Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("解析中...")
                    } else {
                        Text("解析无水印视频")
                    }
                }
                message?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (it.startsWith("成功")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    )
                }
            }
            // 解析结果列表
            if (items.isEmpty()) {
                MessageBox(
                    "暂无解析记录\n粘贴抖音分享链接后点上方按钮",
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(items, key = { it.awemeId + it.playUrl }) { item ->
                        DouyinCard(
                            item = item,
                            imageLoader = ImageLoaders.douyin(context),
                            onPlay = { onPlay(item) },
                            onDownload = {
                                DownloadManager.start(context, item.playUrl, item.title, null)
                                Toast.makeText(context, "已开始下载", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                }
            }
        }
    }
}

/** 抖音视频条目卡片：封面 + 标题 + 作者 + 下载按钮 */
@Composable
private fun DouyinCard(
    item: DouyinItem,
    imageLoader: coil.ImageLoader,
    onPlay: () -> Unit,
    onDownload: () -> Unit
) {
    Card(
        onClick = onPlay,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = item.coverUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                imageLoader = imageLoader,
                modifier = Modifier.size(width = 120.dp, height = 72.dp).clip(RoundedCornerShape(8.dp))
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.author.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "@${item.author}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onDownload) { Text("下载") }
        }
    }
}
