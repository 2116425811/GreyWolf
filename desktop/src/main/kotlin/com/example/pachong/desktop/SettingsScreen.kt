package com.example.pachong.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.pachong.data.BiliApi
import com.example.pachong.data.QrCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(state: AppState) {
    var showLogin by remember { mutableStateOf(false) }
    val ffmpeg = remember { Ffmpeg.path }
    val browser = remember { BrowserLauncher.findBrowser() }
    val sessdata = AppConfig.sessdata
    val downloadDir = AppConfig.downloadDir
    val theme = AppConfig.theme

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("设置", "B站账号、下载目录、外观与运行环境") {}
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SettingsCard("B站账号") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (sessdata != null) "已登录（SESSDATA 已保存在本机）" else "未登录（默认最高 480P）",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    if (sessdata != null) {
                        TextButton(onClick = {
                            AppConfig.updateSessdata(null)
                            state.notify("已退出 B站登录")
                        }) { Text("退出登录") }
                    }
                    Button(onClick = { showLogin = true }) { Text(if (sessdata != null) "重新扫码登录" else "扫码登录") }
                }
            }

            SettingsCard("下载目录") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        downloadDir.absolutePath,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = {
                        DesktopOps.chooseDirectory(downloadDir)?.let {
                            AppConfig.updateDownloadDir(it)
                            state.notify("下载目录已更新")
                        }
                    }) { Text("更改目录…") }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = {
                        downloadDir.mkdirs()
                        DesktopOps.openFolder(downloadDir.absolutePath)
                    }) { Text("打开目录") }
                }
            }

            SettingsCard("外观") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色").forEach { (value, label) ->
                        FilterChip(
                            selected = theme == value,
                            onClick = { AppConfig.updateTheme(value) },
                            label = { Text(label) }
                        )
                    }
                }
            }

            SettingsCard("运行环境") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    EnvLine(
                        "ffmpeg",
                        if (ffmpeg != null) "已找到：$ffmpeg" else "未找到（1080P 及以上清晰度需要它合并 DASH 音视频）"
                    )
                    EnvLine(
                        "浏览器（抖音解析）",
                        if (browser != null) "已找到：$browser" else "未找到 Edge / Chrome"
                    )
                    EnvLine("数据目录", AppPaths.home.absolutePath)
                }
            }

            SettingsCard("关于") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("灰狼 GreyWolf 桌面版 1.0.0", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            "开源地址：https://github.com/2116425811/GreyWolf",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(onClick = { DesktopOps.browse("https://github.com/2116425811/GreyWolf") }) { Text("打开 GitHub") }
                }
            }
        }
    }

    if (showLogin) BiliLoginDialog(state) { showLogin = false }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun EnvLine(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(170.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun BiliLoginDialog(state: AppState, onDismiss: () -> Unit) {
    var qr by remember { mutableStateOf<ImageBitmap?>(null) }
    var status by remember { mutableStateOf("正在生成二维码…") }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(attempt) {
        qr = null
        status = "正在生成二维码…"
        try {
            val (key, url) = withContext(Dispatchers.IO) { BiliApi.getLoginQr() }
            qr = withContext(Dispatchers.Default) { qrImageBitmap(url) }
            status = "请用手机 B 站 App 扫码登录"
            while (true) {
                delay(2000)
                val (code, cookie) = withContext(Dispatchers.IO) {
                    runCatching { BiliApi.pollLogin(key) }.getOrElse { 90001 to null }
                }
                when (code) {
                    0 -> {
                        AppConfig.updateSessdata(cookie)
                        state.notify("B站登录成功")
                        onDismiss()
                        return@LaunchedEffect
                    }
                    86090 -> status = "已扫码，请在手机上确认"
                    86101 -> status = "未扫描，请打开 B 站 App 扫码"
                    86038 -> {
                        status = "二维码已失效，正在刷新…"
                        delay(500)
                        attempt++
                        return@LaunchedEffect
                    }
                    else -> status = "等待中…"
                }
            }
        } catch (e: Exception) {
            status = "获取二维码失败：${e.message ?: "网络异常"}"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        title = { Text("B站扫码登录") },
        text = {
            Column(Modifier.width(300.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(220.dp).clip(RoundedCornerShape(12.dp)).background(Color.White),
                    contentAlignment = Alignment.Center
                ) {
                    val img = qr
                    if (img != null) {
                        Image(img, "登录二维码", Modifier.fillMaxSize())
                    } else {
                        CircularProgressIndicator(Modifier.size(28.dp))
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Text(
                    "登录后可使用 1080P 及以上清晰度与完整下载功能",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    )
}

/** 把纯 JVM 生成的二维码矩阵画成 Compose ImageBitmap（黑白色块） */
private fun qrImageBitmap(text: String, size: Int = 512): ImageBitmap {
    val m = QrCode.matrix(text, size)
    val bytes = ByteArray(size * size * 4)
    for (x in 0 until size) for (y in 0 until size) {
        val v: Byte = if (m[x][y]) 0 else 0xFF.toByte()
        val i = (y * size + x) * 4
        bytes[i] = v
        bytes[i + 1] = v
        bytes[i + 2] = v
        bytes[i + 3] = 0xFF.toByte()
    }
    val img = org.jetbrains.skia.Image.makeRaster(
        org.jetbrains.skia.ImageInfo.makeN32Premul(size, size),
        bytes,
        size * 4
    )
    return img.toComposeImageBitmap()
}