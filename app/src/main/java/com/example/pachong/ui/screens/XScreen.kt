package com.example.pachong.ui.screens

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.pachong.data.DownloadManager
import com.example.pachong.data.ImageLoaders
import com.example.pachong.data.XItem
import com.example.pachong.data.XNet
import com.example.pachong.data.XProxyPrefs
import com.example.pachong.data.XQuality
import com.example.pachong.data.XResolver
import com.example.pachong.ui.components.MessageBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * X 模块：粘贴公开推文链接批量解析（视频 / GIF / 图片）
 * 单视频多清晰度下载；多视频 / 图片 / 混合整组保存到单独文件夹
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XScreen(
    items: MutableList<XItem> = remember { mutableStateListOf() },
    onPlay: (XItem, XQuality?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val main = remember { Handler(Looper.getMainLooper()) }
    var shareText by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var showProxy by remember { mutableStateOf(false) }
    val proxyVersion = XProxyPrefs.version
    val imageLoader = remember(proxyVersion) { ImageLoaders.x(context) }

    fun parse() {
        if (shareText.isBlank()) {
            message = "请先粘贴 X / Twitter 推文链接"
            return
        }
        val text = shareText.trim()
        loading = true
        message = "正在解析，请稍候…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                XResolver.resolve(context, text) { progress ->
                    main.post { if (loading) message = progress }
                }
            }
            loading = false
            if (result.items.isEmpty()) {
                message = if (result.errors.isNotEmpty()) {
                    result.errors.joinToString("\n")
                } else {
                    "未解析到媒体，请确认链接格式（如 https://x.com/user/status/1234567890）"
                }
            } else {
                val fresh = result.items.filter { new -> items.none { it.id == new.id } }
                items.addAll(0, fresh)
                message = when {
                    result.errors.isEmpty() && fresh.isEmpty() -> "推文已在列表中"
                    result.errors.isEmpty() -> "成功解析 ${fresh.size} 条推文"
                    else -> "成功解析 ${fresh.size} 条，${result.errors.size} 条失败：${result.errors.joinToString("；")}"
                }
                if (fresh.isNotEmpty()) shareText = ""
            }
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("X 作品") },
                actions = {
                    TextButton(onClick = { showProxy = true }) { Text("代理") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    "无需登录 · 支持公开推文（视频 / GIF / 图片）· 国内网络需开启 VPN/代理",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = shareText,
                    onValueChange = { shareText = it },
                    label = { Text("粘贴 X / Twitter 推文链接") },
                    placeholder = { Text("可一次粘贴多条，如 https://x.com/user/status/1234567890") },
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
                        Text("解析推文（视频 / GIF / 图片）")
                    }
                }
                message?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            it.startsWith("成功") -> MaterialTheme.colorScheme.primary
                            it.startsWith("正在") -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.error
                        }
                    )
                }
            }
            if (items.isEmpty()) {
                MessageBox(
                    "暂无解析记录\n粘贴 X 推文链接后点上方按钮",
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(items, key = { it.id }) { item ->
                        XCard(
                            item = item,
                            imageLoader = imageLoader,
                            onPlay = { q -> onPlay(item, q) },
                            onDownloadSingle = { q ->
                                DownloadManager.startXSingle(context, item, q)
                                Toast.makeText(context, "已开始下载（${q.label}）", Toast.LENGTH_SHORT).show()
                            },
                            onDownloadAll = {
                                DownloadManager.startXFolder(context, item)
                                Toast.makeText(context, "已开始下载整组（${item.summary}）", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                }
            }
        }
    }

    if (showProxy) {
        XProxyDialog(onDismiss = { showProxy = false })
    }
}

/** X 推文卡片：封面 + 标题 + 作者/媒体摘要 + 清晰度选择/下载 */
@Composable
private fun XCard(
    item: XItem,
    imageLoader: coil.ImageLoader,
    onPlay: (XQuality?) -> Unit,
    onDownloadSingle: (XQuality) -> Unit,
    onDownloadAll: () -> Unit
) {
    val context = LocalContext.current
    val qualities = item.videos.firstOrNull()?.qualities.orEmpty()
    var selected by remember(item.id) { mutableStateOf(qualities.firstOrNull()) }
    var showQuality by remember { mutableStateOf(false) }

    Card(
        onClick = {
            if (item.isSingleVideo) onPlay(selected)
            else Toast.makeText(context, "多图/多视频作品请点「下载全部」保存到本地", Toast.LENGTH_SHORT).show()
        },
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
                    item.summary.takeIf { it.isNotEmpty() }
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
                if (item.isSingleVideo && qualities.isNotEmpty()) {
                    Box {
                        TextButton(
                            onClick = { showQuality = true },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                        ) {
                            Text(
                                selected?.label ?: "清晰度",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        DropdownMenu(expanded = showQuality, onDismissRequest = { showQuality = false }) {
                            qualities.forEach { q ->
                                DropdownMenuItem(
                                    text = { Text(q.label) },
                                    onClick = {
                                        selected = q
                                        showQuality = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            if (item.isSingleVideo) {
                TextButton(
                    onClick = { selected?.let(onDownloadSingle) },
                    enabled = selected != null
                ) { Text("下载") }
            } else {
                TextButton(onClick = onDownloadAll) { Text("下载全部") }
            }
        }
    }
}

/** X 访问代理设置：默认跟随系统 VPN/系统代理，也可以手动填本地代理地址与端口 */
@Composable
private fun XProxyDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf(XProxyPrefs.host) }
    var portText by remember { mutableStateOf(XProxyPrefs.port.toString()) }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("X 访问代理") },
        text = {
            Column {
                Text("当前：${XProxyPrefs.describe()}", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
                Text(
                    "不填主机名 = 跟随系统 VPN / 系统代理；填本地代理后，只让 X 的解析、封面与下载走该代理，不影响 B站和抖音。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("代理主机（如 127.0.0.1）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text("端口（如 7890）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = {
                            val p = portText.toIntOrNull() ?: 0
                            if (host.isNotBlank() && p !in 1..65535) {
                                result = "端口需在 1–65535 之间"
                            } else {
                                testing = true
                                result = "正在测试连接…"
                                val h = host
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) {
                                        XNet.testConnection(context, h, p)
                                    }
                                    result = r
                                    testing = false
                                }
                            }
                        },
                        enabled = !testing
                    ) { Text("测试连接") }
                    TextButton(
                        onClick = {
                            XProxyPrefs.clear(context)
                            onDismiss()
                        }
                    ) { Text("清除") }
                }
                if (result.isNotEmpty()) {
                    Text(
                        result,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (result.startsWith("连接成功")) MaterialTheme.colorScheme.primary
                        else if (result.startsWith("正在")) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val p = portText.toIntOrNull() ?: 0
                    if (host.isNotBlank() && p !in 1..65535) {
                        result = "端口需在 1–65535 之间"
                    } else {
                        if (host.isBlank()) XProxyPrefs.clear(context)
                        else XProxyPrefs.save(context, host, p)
                        onDismiss()
                    }
                }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}