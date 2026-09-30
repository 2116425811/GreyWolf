package com.example.pachong.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 抖音 WebView 取流解析器：网络接口（iesdouyin RENDER_DATA / web detail 签名接口）
 * 失效时的兜底通道。
 *
 * 原理：用 WebView 加载 www.douyin.com/video/{id}（或 v.douyin.com 短链自动跳转），
 * 页面内的签名请求由 WebView 自带的 JS 引擎执行完成，播放器渲染后注入脚本轮询：
 * 1) 页面中 <video> 标签的 currentSrc/src（播放器实际播放地址）
 * 2) performance 资源列表中的 .mp4 地址（CDN 播放资源）
 * 拿到地址后通过 AndroidBridge 回调返回，逐个 ID 解析，全部结束后统一回调。
 *
 * 使用注意：必须在主线程调用 resolve()，回调 onDone 已切回主线程。
 */
object DouyinWebResolver {

    private const val MOBILE_UA =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.0 Mobile/15E148 Safari/604.1"

    /** 单页最大等待秒数（页面 JS 异步取流 + 播放器渲染可能较慢） */
    private const val PAGE_TIMEOUT_MS = 30_000L

    /** JS 轮询间隔 */
    private const val POLL_INTERVAL_MS = 600L

    /**
     * 解析分享文本，逐个 ID 用 WebView 取流。
     * @param onDone 全部解析结束（可能为空列表），已切回主线程
     */
    fun resolve(context: Context, text: String, onDone: (List<DouyinItem>) -> Unit) {
        val tokens = DouyinApi.extractAwemeIds(text)
        if (tokens.isEmpty()) {
            onDone(emptyList())
            return
        }
        val mainHandler = Handler(Looper.getMainLooper())
        val results = mutableListOf<DouyinItem>()
        val index = AtomicBoolean(false)

        fun next() {
            mainHandler.post {
                if (index.get()) return@post
                val i = tokens.size - results.size - 1
                if (i < 0) {
                    index.set(true)
                    onDone(results)
                    return@post
                }
                parseOne(context, tokens[i], mainHandler) { item ->
                    if (item != null) {
                        results.add(0, item)
                    }
                    if (results.size == tokens.size) {
                        index.set(true)
                        onDone(results)
                    } else {
                        next()
                    }
                }
            }
        }
        next()
    }

    /**
     * 解析单个 token 为 DouyinItem：
     * - "short:xxx" → 加载 v.douyin.com 短链，WebView 自动跟随跳转到视频页
     * - 数字 ID / 完整链接 → 归一为 www.douyin.com/video/{id} 页面
     */
    private fun parseOne(
        context: Context,
        token: String,
        mainHandler: Handler,
        onResult: (DouyinItem?) -> Unit
    ) {
        val url = when {
            token.startsWith("short:") -> "https://v.douyin.com/${token.removePrefix("short:")}/"
            token.matches(Regex("\\d+")) -> "https://www.douyin.com/video/$token"
            else -> token
        }
        val awemeId = token.removePrefix("short:")
        val webView = WebView(context.applicationContext)
        val done = AtomicBoolean(false)

        @SuppressLint("SetJavaScriptEnabled")
        fun configure() {
            webView.settings.javaScriptEnabled = true
            webView.settings.domStorageEnabled = true
            webView.settings.mediaPlaybackRequiresUserGesture = false
            webView.settings.userAgentString = MOBILE_UA
            webView.settings.blockNetworkImage = true
            // 不挂载到窗口也能执行页面 JS 的布局 hack
            webView.measure(100, 100)
            webView.layout(0, 0, 100, 100)
        }

        fun finish() {
            if (done.getAndSet(true)) return
            mainHandler.post {
                webView.stopLoading()
                webView.removeJavascriptInterface("AndroidBridge")
                webView.clearHistory()
                webView.destroy()
            }
        }

        val bridge = object {
            @JavascriptInterface
            fun onVideo(title: String, cover: String, playUrl: String) {
                if (done.get()) return
                finish()
                mainHandler.post {
                    var cleanUrl = playUrl.trim()
                    if (cleanUrl.contains("/playwm/")) {
                        cleanUrl = cleanUrl.replace("/playwm/", "/play/")
                    }
                    onResult(
                        DouyinItem(
                            awemeId = awemeId,
                            title = title.ifBlank { "抖音视频 #$awemeId" },
                            coverUrl = cover.trim(),
                            playUrl = cleanUrl
                        )
                    )
                }
            }

            @JavascriptInterface
            fun onTimeout() {
                if (done.get()) return
                finish()
                mainHandler.post { onResult(null) }
            }
        }
        webView.addJavascriptInterface(bridge, "AndroidBridge")

        val client = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (done.get()) return
                view?.evaluateJavascript(INJECT_JS, null)
            }

            override fun onReceivedError(
                view: WebView?,
                errorCode: Int,
                description: String?,
                failingUrl: String?
            ) {
                // 页面加载错误也保留轮询窗口（SPA 壳加载可能报错但 JS 仍能取流）
            }
        }
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = client
        configure()
        webView.loadUrl(url)

        mainHandler.postDelayed({
            if (!done.get()) {
                bridge.onTimeout()
            }
        }, PAGE_TIMEOUT_MS)
    }

    /**
     * 注入脚本：轮询 <video> 播放地址与 .mp4 资源，命中后回调并停止。
     * 使用英文标识符与纯 ASCII，避免转义问题。
     */
    private val INJECT_JS =
        "(function(){" +
            "if(window.__dyGrabDone){return;}" +
            "function grab(){" +
            "var v=document.querySelector('video');" +
            "var url=v?(v.currentSrc||v.src||''):'';" +
            "if(!url){" +
            "var res=performance.getEntriesByType('resource').map(function(e){return e.name;});" +
            "for(var i=res.length-1;i>=0;i--){if(/\\.mp4([?&#]|$)/i.test(res[i])){url=res[i];break;}}" +
            "}" +
            "if(url){window.__dyGrabDone=true;if(window.AndroidBridge){" +
            "window.AndroidBridge.onVideo(document.title||'',v&&v.poster?v.poster:'',url);}return;}" +
            "}" +
            "grab();" +
            "var tries=0;" +
            "window.__dyTimer=setInterval(function(){" +
            "tries++;" +
            "if(window.__dyGrabDone){clearInterval(window.__dyTimer);return;}" +
            "if(tries>50){clearInterval(window.__dyTimer);if(window.AndroidBridge){window.AndroidBridge.onTimeout();}return;}" +
            "grab();" +
            "}," + POLL_INTERVAL_MS + ");" +
            "})();"
}
