package com.example.pachong.ui.screens

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.pachong.data.DouyinApi
import com.example.pachong.data.DouyinSession
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 抖音网页版登录页：WebView 打开 www.douyin.com（桌面 UA）。
 * 可用手机号验证码 / 密码登录（也可用另一台设备扫码），
 * 登录成功后 Cookie 写入系统 CookieManager，解析与播放共用这份登录态。
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DouyinLoginScreen(
    onBack: () -> Unit,
    onLoggedIn: () -> Unit
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    val finished = remember { AtomicBoolean(false) }

    fun markLoggedIn() {
        if (finished.compareAndSet(false, true)) {
            DouyinSession.flush()
            onLoggedIn()
        }
    }

    // 轮询登录态：sessionid（HttpOnly Cookie）或 document.cookie 里的 login_time
    LaunchedEffect(Unit) {
        while (!finished.get()) {
            delay(1500)
            if (finished.get()) break
            if (DouyinSession.isLoggedIn()) {
                markLoggedIn()
                break
            }
            val wv = webView ?: continue
            wv.evaluateJavascript(
                "(function(){try{return (document.cookie.indexOf('login_time=')>=0||document.cookie.indexOf('sessionid=')>=0)?'1':'0'}catch(e){return '0'}})()"
            ) { v ->
                if (v != null && v.contains("1")) markLoggedIn()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            DouyinSession.flush()
            webView?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.destroy()
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("抖音登录") },
                navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
                actions = {
                    TextButton(onClick = {
                        if (DouyinSession.isLoggedIn()) markLoggedIn() else onBack()
                    }) { Text("完成") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Text(
                "在下方网页里登录抖音（验证码 / 密码 / 扫码均可），成功后会自动返回",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            )
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = DouyinApi.DESKTOP_UA
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                DouyinSession.flush()
                            }
                        }
                        loadUrl("https://www.douyin.com/")
                        webView = this
                    }
                }
            )
        }
    }
}