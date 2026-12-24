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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.pachong.data.DouyinItem
import com.example.pachong.data.DouyinWebResolver
import com.example.pachong.data.DownloadManager
import com.example.pachong.data.ImageLoaders
import com.example.pachong.ui.components.MessageBox

/**
 * 抖音模块：分享链接批量解析作品（视频 / 图文）→ 列表 → 视频可播放，视频与图文都可下载
 * 与 B站侧体验对齐：列表浏览、播放、下载管理统一复用 DownloadManager
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DouyinScreen(
    loggedIn: Boolean = false,
    onLoginClick: () -> Unit = {},
    items: MutableList<DouyinItem> = remember { mutableStateListOf() },
    onPlay: (DouyinItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var shareText by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun parse() {
        if (shareText.isBlank()) {
            message = "请先粘贴抖音分享内容"
            return
        }
        if (!loggedIn) {
            // 实测匿名访问时网页版会被风控拦下、detail 数据一直不返回，必须先有登录 Cookie
            message = "抖音解析需要登录：请先点右上角「抖音登录」登录后再试"
            return
        }
        loading = true
        message = "正在通过网页模式解析，请稍候…"
        // v1.7：统一走 WebView 桌面视频页，钩子截获 aweme detail 接口（带签名），
        // 可拿到无水印地址与 4K / 2K / 1080P / 720P / 540P 等清晰度
        DouyinWebResolver.resolve(context, shareText) { result ->
            loading = false
            if (result.items.isEmpty()) {
                message = if (result.errors.isNotEmpty()) {
                    result.errors.joinToString("\n")
                } else {
                    "未解析到作品，请确认分享内容格式（如 https://v.douyin.com/xxxx 或作品ID）"
                }
            } else {
                // 同一视频重复解析时不重复入列（列表 key 是 awemeId + playUrl）
                val fresh = result.items.filter { new -> items.none { it.awemeId == new.awemeId } }
                items.addAll(0, fresh)
                message = if (result.errors.isEmpty()) {
                    "成功解析 ${fresh.size} 个作品"
                } else {
                    "成功解析 ${fresh.size} 个，${result.errors.size} 个失败：${result.errors.joinToString("；")}"
                }
                shareText = ""
            }
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("抖音作品") },
                actions = {
                    TextButton(onClick = onLoginClick) {
                        Text(if (loggedIn) "已登录" else "抖音登录")
                    }
                }
            )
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
                        Text("解析作品（视频 / 图文）")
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
                    items(items, key = { it.awemeId }) { item ->
                        DouyinCard(
                            item = item,
                            imageLoader = ImageLoaders.douyin(context),
                            onPlay = {
                                if (item.isSlides) {
                                    Toast.makeText(context, "图文作品请点右侧「下载全部」保存到本地", Toast.LENGTH_SHORT).show()
                                } else {
                                    onPlay(item)
                                }
                            },
                            onDownload = {
                                if (item.isSlides) {
                                    DownloadManager.startDouyinSlides(context, item)
                                    Toast.makeText(context, "已开始下载图文（${item.images.size} 张）", Toast.LENGTH_SHORT).show()
                                } else {
                                    DownloadManager.start(context, item.playUrl, item.title, null)
                                    Toast.makeText(context, "已开始下载", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

/** 抖音作品卡片：封面 + 标题 + 作者/清晰度 + 下载按钮（图文为「下载全部」） */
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
                val meta = listOfNotNull(
                    item.author.takeIf { it.isNotEmpty() }?.let { "@$it" },
                    item.quality.takeIf { it.isNotEmpty() }
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onDownload) { Text(if (item.isSlides) "下载全部" else "下载") }
        }
    }
}
