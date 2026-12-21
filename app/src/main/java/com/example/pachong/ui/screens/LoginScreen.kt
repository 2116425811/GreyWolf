package com.example.pachong.ui.screens

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.example.pachong.data.BiliApi
import com.example.pachong.data.QrCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** B站扫码登录页 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(
    onBack: () -> Unit,
    onLoggedIn: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var qrBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var status by remember { mutableStateOf("正在生成二维码...") }
    var qrcodeKey by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        scope.launch {
            val (key, url) = withContext(Dispatchers.IO) { BiliApi.getLoginQr() }
            qrcodeKey = key
            qrBitmap = qrImage(url)
            status = "请用手机 B 站 App 扫码"
            while (true) {
                delay(2000)
                val (code, cookie) = withContext(Dispatchers.IO) { BiliApi.pollLogin(qrcodeKey) }
                when (code) {
                    0 -> { onLoggedIn(cookie ?: ""); break }
                    86090 -> status = "等待扫码..."
                    86101 -> status = "未扫描，请打开B站App扫码"
                    86038 -> status = "二维码失效，正在重新加载"
                    else -> status = "状态码 $code"
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("B站扫码登录") },
                navigationIcon = { TextButton(onClick = onBack) { Text("返回") } }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            qrBitmap?.let {
                Image(
                    it,
                    contentDescription = "登录二维码",
                    modifier = Modifier.size(220.dp).clip(RoundedCornerShape(12.dp))
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Text(
                "登录后可使用高清清晰度与下载功能",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 把纯 JVM 生成的二维码矩阵画成 Android Bitmap */
private fun qrImage(text: String, size: Int = 512): ImageBitmap {
    val m = QrCode.matrix(text, size)
    val px = IntArray(size * size)
    for (x in 0 until size) for (y in 0 until size) {
        px[y * size + x] = if (m[x][y]) Color.BLACK else Color.WHITE
    }
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    bmp.setPixels(px, 0, size, 0, 0, size, size)
    return bmp.asImageBitmap()
}
