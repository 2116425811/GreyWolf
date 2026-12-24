package com.example.pachong.data

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONTokener
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 抖音 WebView 解析器（v1.7 起的主通道）。
 *
 * 背景：iesdouyin 分享页（RENDER_DATA）与 iteminfo 接口均已失效，网页版 aweme/detail 接口
 * 需要 a_bogus 签名，只能由页面自身 JS 发出。因此这里用隐藏 WebView 以桌面 UA 打开
 * https://www.douyin.com/video/{id}，在文档起始阶段注入钩子包装 fetch / XMLHttpRequest，
 * 只截获 URL 含 aweme/v1/web/aweme/detail 的响应，原样交给 [DouyinApi.parseAwemeDetail] 解析：
 * - aweme_detail.video.play_addr：无水印地址（播放需带 Referer: https://www.douyin.com/）
 * - aweme_detail.video.bit_rate：4K / 2K / 1080P / 720P / 540P 等清晰度档位
 *
 * 图文作品（/video/{id} 会跳到 /note/{id}）不会请求 detail 接口，详情内嵌在页面 SSR 流式脚本中。
 * 钩子同时定义 window.__dyPickNote(id)：从 __pace_f 脚本里解出 aweme.detail 并包装成 aweme_detail，
 * 轮询时优先取 __dyDetail，没有就调用 __dyPickNote，后续复用同一套 parseAwemeDetail 解析图片与实况视频。
 *
 * App 内「抖音登录」过的话，WebView 自动带上登录 Cookie（v1.7 起解析前需先登录）。
 *
 * 使用注意：必须在主线程调用 resolve()，回调 onDone 已切回主线程。
 */
object DouyinWebResolver {

    /** 单页最大等待时长 */
    private const val PAGE_TIMEOUT_MS = 35_000L

    /** 轮询 window.__dyDetail 的间隔（AndroidBridge 回调的兜底） */
    private const val POLL_INTERVAL_MS = 800L
    private const val MAX_POLLS = 40

    /** 解析结果：成功条目 + 每条失败原因 */
    data class ResolveResult(val items: List<DouyinItem>, val errors: List<String>)

    /**
     * 解析分享文本，逐个 ID 用 WebView 取流。
     * @param onDone 全部解析结束（可能为空），已切回主线程
     */
    fun resolve(context: Context, text: String, onDone: (ResolveResult) -> Unit) {
        val tokens = DouyinApi.extractAwemeIds(text)
        if (tokens.isEmpty()) {
            onDone(ResolveResult(emptyList(), listOf("未找到抖音视频链接或 ID")))
            return
        }
        val appContext = context.applicationContext
        val mainHandler = Handler(Looper.getMainLooper())
        val items = mutableListOf<DouyinItem>()
        val errors = mutableListOf<String>()

        fun step(i: Int) {
            if (i >= tokens.size) {
                onDone(ResolveResult(items, errors))
                return
            }
            val token = tokens[i]
            if (token.startsWith("short:")) {
                // 短链先在后台线程逐跳拿 ID，再进 WebView
                Thread {
                    val code = token.removePrefix("short:")
                    val id = DouyinApi.resolveShortId(code)
                    mainHandler.post {
                        if (id == null) {
                            errors.add("短链解析失败：https://v.douyin.com/$code/")
                            step(i + 1)
                        } else {
                            parseOne(appContext, id, mainHandler) { item, err ->
                                if (item != null) items.add(item) else if (err.isNotEmpty()) errors.add(err)
                                step(i + 1)
                            }
                        }
                    }
                }.start()
            } else {
                parseOne(appContext, token, mainHandler) { item, err ->
                    if (item != null) items.add(item) else if (err.isNotEmpty()) errors.add(err)
                    step(i + 1)
                }
            }
        }
        step(0)
    }

    /**
     * 解析单个 awemeId：隐藏 WebView 加载桌面版视频页，钩子截获 detail 接口的 JSON。
     * @param onResult item 非空表示成功；否则 err 为失败原因
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun parseOne(
        context: Context,
        awemeId: String,
        mainHandler: Handler,
        onResult: (DouyinItem?, String) -> Unit
    ) {
        val webView = WebView(context)
        val finished = AtomicBoolean(false)
        var pollRunnable: Runnable? = null
        var timeoutRunnable: Runnable? = null
        var pollStarted = false

        fun cleanup() {
            pollRunnable?.let { mainHandler.removeCallbacks(it) }
            timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            mainHandler.post {
                runCatching {
                    webView.stopLoading()
                    webView.removeJavascriptInterface("AndroidBridge")
                    webView.clearHistory()
                    webView.destroy()
                }
            }
        }

        fun deliver(item: DouyinItem?, error: String) {
            if (!finished.compareAndSet(false, true)) return
            cleanup()
            mainHandler.post { onResult(item, error) }
        }

        fun handleDetail(json: String) {
            if (finished.get()) return
            val r = try {
                DouyinApi.parseAwemeDetail(awemeId, json)
            } catch (t: Throwable) {
                DouyinApi.ParseResult(error = "解析失败：${t.message.orEmpty()}")
            }
            deliver(r.item, r.error.ifEmpty { "解析失败" })
        }

        val bridge = object {
            @JavascriptInterface
            fun onDetail(json: String?) {
                if (json.isNullOrEmpty()) return
                mainHandler.post { handleDetail(json) }
            }
        }
        webView.addJavascriptInterface(bridge, "AndroidBridge")

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            userAgentString = DouyinApi.DESKTOP_UA
            blockNetworkImage = true
        }
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(webView, true)
        // 不挂载到窗口也能执行页面 JS 的布局 hack
        webView.measure(100, 100)
        webView.layout(0, 0, 100, 100)

        // 文档起始注入钩子（WebView 92+ 支持）；旧内核退回 onPageStarted 注入
        var documentStartHooked = false
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(webView, HOOK_JS, setOf("*"))
                documentStartHooked = true
            }
        } catch (_: Throwable) {
            documentStartHooked = false
        }

        fun startPolling(view: WebView) {
            if (pollStarted) return
            pollStarted = true
            var tries = 0
            // 视频页：拦截到的 aweme/detail 存在 window.__dyDetail；
            // 图文页：不请求 detail，调用 __dyPickNote 从 SSR 流式脚本里解出详情（包装成 aweme_detail）
            val pollJs = "(function(){var d=(window.__dyDetail||'');if(d)return d;" +
                "try{return window.__dyPickNote?window.__dyPickNote('$awemeId'):'';}catch(e){return '';}})()"
            val r = object : Runnable {
                override fun run() {
                    if (finished.get()) return
                    tries++
                    if (tries > MAX_POLLS) {
                        deliver(null, "解析超时：请确认抖音登录态有效，并检查网络后重试")
                        return
                    }
                    try {
                        view.evaluateJavascript(pollJs) { value ->
                            if (finished.get()) return@evaluateJavascript
                            val text = decodeJsString(value)
                            if (text.isNotEmpty()) handleDetail(text)
                        }
                    } catch (_: Throwable) {
                    }
                    if (!finished.get()) mainHandler.postDelayed(this, POLL_INTERVAL_MS)
                }
            }
            pollRunnable = r
            mainHandler.postDelayed(r, POLL_INTERVAL_MS)
        }

        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (!documentStartHooked && view != null) {
                    view.evaluateJavascript(HOOK_JS, null)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (finished.get() || view == null) return
                startPolling(view)
            }
        }

        webView.loadUrl("https://www.douyin.com/video/$awemeId")

        val timeout = Runnable { deliver(null, "解析超时：请确认抖音登录态有效，并检查网络后重试") }
        timeoutRunnable = timeout
        mainHandler.postDelayed(timeout, PAGE_TIMEOUT_MS)
    }

    /** evaluateJavascript 返回的是 JSON 编码过的字符串，这里还原成原文 */
    private fun decodeJsString(value: String?): String {
        if (value.isNullOrEmpty() || value == "null") return ""
        return try {
            val v = JSONTokener(value).nextValue()
            if (v is String) v else ""
        } catch (_: Throwable) {
            ""
        }
    }

    /**
     * 文档起始注入的钩子：包装 fetch 与 XMLHttpRequest，只截获 aweme detail 响应。
     * 纯 ASCII、无模板字符串，避免转义问题。
     */
    private val HOOK_JS = """
        (function(){
          try {
            window.__dyDetail = window.__dyDetail || '';
            if (window.__dyHooked) return;
            window.__dyHooked = true;
            function report(t){
              if (!t) return;
              window.__dyDetail = t;
              try { if (window.AndroidBridge && window.AndroidBridge.onDetail) window.AndroidBridge.onDetail(t); } catch(e) {}
            }
            function isDetail(u){ return typeof u === 'string' && u.indexOf('/aweme/v1/web/aweme/detail') >= 0; }
            var of = window.fetch;
            if (of) {
              window.fetch = function(input, init){
                var u = (typeof input === 'string') ? input : ((input && input.url) || '');
                var p = of.apply(this, arguments);
                if (isDetail(u)) {
                  try {
                    p.then(function(resp){
                      try { resp.clone().text().then(report).catch(function(){}); } catch(e) {}
                    }).catch(function(){});
                  } catch(e) {}
                }
                return p;
              };
            }
            var xo = XMLHttpRequest.prototype.open;
            XMLHttpRequest.prototype.open = function(m, u){
              try { this.__dyu = u; } catch(e) {}
              return xo.apply(this, arguments);
            };
            var xs = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.send = function(){
              var x = this;
              try {
                if (isDetail(x.__dyu)) {
                  x.addEventListener('load', function(){ try { report(x.responseText); } catch(e) {} });
                }
              } catch(e) {}
              return xs.apply(this, arguments);
            };
          } catch(e) {}
          // 图文作品（/note/{id}）页面不会请求 aweme/detail，详情直接内嵌在 SSR 流式脚本
          // self.__pace_f.push([1,"7:[...{\"awemeId\":\"...\",\"aweme\":{...detail...}}..."]]) 里。
          // 这里从脚本中解出 aweme 对象（把 RSC 的 undefined 占位符字符串替换成 null），包装成 aweme_detail 返回给 Kotlin。
          try {
            window.__dyPickNote = function(id){
              try {
                if (window.__dyNoteResult) return window.__dyNoteResult;
                var idStr = String(id);
                var idJson = '"' + idStr + '"';
                var ss = document.scripts;
                for (var i = 0; i < ss.length; i++) {
                  var t = ss[i].textContent || '';
                  if (t.indexOf('__pace_f.push') < 0 || t.indexOf(idStr) < 0 || t.indexOf('aweme') < 0) continue;
                  var m = t.match(/push\(\[1,"([\s\S]*)"\]\)/);
                  if (!m) continue;
                  var dec = JSON.parse('"' + m[1] + '"');
                  if (dec.indexOf('"aweme":') < 0 || dec.indexOf(idJson) < 0) continue;
                  var k = dec.indexOf('"aweme":');
                  var start = dec.indexOf('{', k + 8);
                  if (start < 0) continue;
                  var depth = 0, inStr = false, esc = false, end = -1;
                  for (var j = start; j < dec.length; j++) {
                    var c = dec[j];
                    if (inStr) {
                      if (esc) esc = false;
                      else if (c === '\\') esc = true;
                      else if (c === '"') inStr = false;
                    } else {
                      if (c === '"') inStr = true;
                      else if (c === '{') depth++;
                      else if (c === '}') { depth--; if (depth === 0) { end = j + 1; break; } }
                    }
                  }
                  if (end < 0) continue;
                  var aw = dec.slice(start, end);
                  var undef = '"' + String.fromCharCode(36) + 'undefined"';
                  aw = aw.split(undef).join('null');
                  var obj = JSON.parse(aw);
                  if (!obj || !obj.detail) continue;
                  var det = obj.detail;
                  if (det.awemeId && String(det.awemeId) !== idStr) continue;
                  window.__dyNoteResult = JSON.stringify({ aweme_detail: det });
                  return window.__dyNoteResult;
                }
              } catch(e) {}
              return '';
            };
          } catch(e) {}
        })();
    """.trimIndent()
}