package com.example.pachong.desktop

import com.example.pachong.data.DouyinApi
import com.example.pachong.data.DouyinItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 极简 Chrome DevTools Protocol 客户端（JDK 自带 WebSocket，无第三方依赖）。
 * 桌面端没有 WebView，改用本机 Edge / Chrome 作为抓包载体：
 * 独立 user-data-dir 启动带调试端口的浏览器 → 注入与 Android 端相同的 fetch/XHR 钩子 → 读取 window.__dyDetail。
 */
class CdpClient(private val wsUrl: String) {
    private val seq = AtomicLong(0)
    private val pending = ConcurrentHashMap<Long, CompletableFuture<JSONObject>>()
    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
    private val buf = StringBuilder()
    private val ws: WebSocket

    init {
        val listener = object : WebSocket.Listener {
            override fun onOpen(webSocket: WebSocket) {
                webSocket.request(1)
            }

            override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                synchronized(buf) {
                    buf.append(data)
                    if (last) {
                        val text = buf.toString()
                        buf.setLength(0)
                        dispatch(text)
                    }
                }
                webSocket.request(1)
                return null
            }

            override fun onError(webSocket: WebSocket, error: Throwable) {
                failAll(error)
            }

            override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
                failAll(IOException("浏览器连接已关闭"))
                return null
            }
        }
        ws = http.newWebSocketBuilder().buildAsync(URI(wsUrl), listener).get(15, TimeUnit.SECONDS)
    }

    private fun dispatch(text: String) {
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
        if (obj.has("id")) {
            val id = obj.optLong("id", -1)
            pending.remove(id)?.complete(obj)
        }
    }

    private fun failAll(t: Throwable) {
        val err = IOException(t.message ?: "CDP 连接异常")
        pending.values.forEach { it.completeExceptionally(err) }
        pending.clear()
    }

    fun call(method: String, params: JSONObject? = null, sessionId: String? = null, timeoutSec: Long = 30): JSONObject {
        val id = seq.incrementAndGet()
        val req = JSONObject().put("id", id).put("method", method)
        if (params != null) req.put("params", params)
        if (sessionId != null) req.put("sessionId", sessionId)
        val future = CompletableFuture<JSONObject>()
        pending[id] = future
        try {
            ws.sendText(req.toString(), true).get(10, TimeUnit.SECONDS)
        } catch (e: Exception) {
            pending.remove(id)
            throw IOException("发送 CDP 指令失败：${e.message}")
        }
        val resp = try {
            future.get(timeoutSec, TimeUnit.SECONDS)
        } catch (e: Exception) {
            pending.remove(id)
            throw IOException("CDP $method 超时或中断")
        }
        val error = resp.optJSONObject("error")
        if (error != null) throw IOException("CDP $method 失败：${error.optString("message")}")
        return resp.optJSONObject("result") ?: JSONObject()
    }

    fun close() {
        runCatching { ws.abort() }
    }

    companion object {
        /** 伪装成普通 Windows Chrome 的 UA 与 Client Hints */
        fun uaOverrideParams(): JSONObject {
            val brands = JSONArray()
                .put(JSONObject().put("brand", "Chromium").put("version", "131"))
                .put(JSONObject().put("brand", "Google Chrome").put("version", "131"))
                .put(JSONObject().put("brand", "Not_A Brand").put("version", "24"))
            val full = JSONArray()
                .put(JSONObject().put("brand", "Chromium").put("version", "131.0.6778.86"))
                .put(JSONObject().put("brand", "Google Chrome").put("version", "131.0.6778.86"))
                .put(JSONObject().put("brand", "Not_A Brand").put("version", "24.0.0.0"))
            return JSONObject()
                .put("userAgent", DouyinApi.DESKTOP_UA)
                .put("acceptLanguage", "zh-CN,zh;q=0.9,en;q=0.8")
                .put("platform", "Win32")
                .put(
                    "userAgentMetadata", JSONObject()
                        .put("brands", brands)
                        .put("fullVersionList", full)
                        .put("fullVersion", "131.0.6778.86")
                        .put("platform", "Windows")
                        .put("platformVersion", "15.0.0")
                        .put("architecture", "x86")
                        .put("model", "")
                        .put("mobile", false)
                )
        }
    }
}

/** 一次浏览器实例（含调试连接） */
class BrowserSession(val cdp: CdpClient, val process: Process?, val headless: Boolean) {
    private var pageSession: String? = null

    /** 懒创建一个 about:blank 页面并装好钩子；之后所有解析都复用这个页面 */
    fun page(): String {
        pageSession?.let { return it }
        val targetId = cdp.call("Target.createTarget", JSONObject().put("url", "about:blank")).getString("targetId")
        val sid = cdp.call(
            "Target.attachToTarget",
            JSONObject().put("targetId", targetId).put("flatten", true)
        ).getString("sessionId")
        cdp.call("Page.enable", null, sid)
        cdp.call("Runtime.enable", null, sid)
        cdp.call("Network.enable", null, sid)
        cdp.call("Emulation.setUserAgentOverride", CdpClient.uaOverrideParams(), sid)
        cdp.call("Page.addScriptToEvaluateOnNewDocument", JSONObject().put("source", HOOK_JS), sid)
        pageSession = sid
        return sid
    }

    fun alive(): Boolean = runCatching {
        cdp.call("Browser.getVersion", null, null, 3)
        true
    }.getOrDefault(false)

    fun close() {
        runCatching { cdp.call("Browser.close", null, null, 3) }
        runCatching { cdp.close() }
        runCatching {
            process?.let { p -> if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroy() }
        }
    }
}

object BrowserLauncher {
    fun findBrowser(): String? {
        System.getenv("GREYWOLF_BROWSER")?.takeIf { it.isNotBlank() }?.let { return it }
        if (isWindows()) {
            val local = System.getenv("LOCALAPPDATA").orEmpty()
            val candidates = listOf(
                "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
                "C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe",
                "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
                "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
                "$local\\Microsoft\\Edge\\Application\\msedge.exe",
                "$local\\Google\\Chrome\\Application\\chrome.exe"
            )
            return candidates.firstOrNull { File(it).exists() }
        }
        val names = listOf("google-chrome", "chromium", "chromium-browser", "microsoft-edge", "chrome")
        val dirs = (System.getenv("PATH") ?: "").split(File.pathSeparator).filter { it.isNotBlank() }
        for (n in names) for (d in dirs) {
            val f = File(d, n)
            if (f.exists()) return f.absolutePath
        }
        val mac = listOf(
            "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
            "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge",
            "/Applications/Chromium.app/Contents/MacOS/Chromium"
        )
        return mac.firstOrNull { File(it).exists() }
    }
}

object DouyinBrowser {
    private var current: BrowserSession? = null

    @Synchronized
    fun session(headless: Boolean = true): BrowserSession {
        current?.let { s ->
            if (s.headless == headless && s.alive()) return s
            s.close()
            current = null
        }
        val s = launch(headless)
        current = s
        return s
    }

    @Synchronized
    fun closeSession() {
        current?.let { runCatching { it.close() } }
        current = null
    }

    private fun launch(headless: Boolean): BrowserSession {
        val exe = BrowserLauncher.findBrowser()
            ?: throw IOException("未找到 Edge 或 Chrome 浏览器：抖音解析需要本机装有 Edge 或 Chrome")
        AppPaths.browserProfile.mkdirs()
        if (headless) {
            connectExisting()?.let { return it }
        } else {
            // 登录要弹可见窗口：先关掉可能残留的实例，释放 profile
            connectExisting()?.let {
                runCatching { it.cdp.call("Browser.close", null, null, 3) }
                it.close()
                Thread.sleep(600)
            }
        }
        val portFile = File(AppPaths.browserProfile, "DevToolsActivePort")
        portFile.delete()

        val args = mutableListOf(
            exe,
            "--remote-debugging-port=0",
            "--user-data-dir=${AppPaths.browserProfile.absolutePath}",
            "--no-first-run",
            "--no-default-browser-check",
            "--disable-sync",
            "--window-size=1280,880",
            "--disable-features=msEdgeFirstRunExperience,msEdgeSidebarV2"
        )
        if (headless) {
            args += listOf("--headless=new", "--disable-gpu")
            args += "about:blank"
        } else {
            args += "https://www.douyin.com/"
        }
        val proc = ProcessBuilder(args)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(AppPaths.browserLog))
            .start()

        val deadline = System.currentTimeMillis() + 25_000
        var port = 0
        var path = ""
        while (System.currentTimeMillis() < deadline) {
            if (portFile.exists()) {
                val lines = runCatching { portFile.readLines() }.getOrDefault(emptyList())
                val p = lines.getOrNull(0)?.trim()?.toIntOrNull()
                val wsPath = lines.getOrNull(1)?.trim().orEmpty()
                if (p != null && p > 0 && wsPath.startsWith("/devtools/browser/")) {
                    port = p
                    path = wsPath
                    break
                }
            }
            if (!proc.isAlive) {
                throw IOException("浏览器启动后立即退出（退出码 ${proc.exitValue()}），详见 ${AppPaths.browserLog.absolutePath}")
            }
            Thread.sleep(150)
        }
        if (port == 0) {
            proc.destroy()
            throw IOException("等待浏览器调试端口超时，请查看 ${AppPaths.browserLog.absolutePath}")
        }
        val cdp = CdpClient("ws://127.0.0.1:$port$path")
        return BrowserSession(cdp, proc, headless)
    }

    /** profile 目录里若有上次残留但仍在运行的浏览器，直接复用它 */
    private fun connectExisting(): BrowserSession? {
        val portFile = File(AppPaths.browserProfile, "DevToolsActivePort")
        if (!portFile.exists()) return null
        val lines = runCatching { portFile.readLines() }.getOrNull() ?: return null
        val port = lines.getOrNull(0)?.trim()?.toIntOrNull() ?: return null
        val path = lines.getOrNull(1)?.trim().orEmpty()
        if (!path.startsWith("/devtools/browser/")) return null
        return try {
            val cdp = CdpClient("ws://127.0.0.1:$port$path")
            val s = BrowserSession(cdp, null, true)
            if (s.alive()) s else {
                s.close()
                null
            }
        } catch (_: Throwable) {
            null
        }
    }
}

/** 桌面端抖音解析（CDP 版 DouyinWebResolver） */
object DouyinDesktop {
    private const val PAGE_TIMEOUT_MS = 35_000L

    data class ResolveResult(val items: List<DouyinItem>, val errors: List<String>)

    @Synchronized
    fun resolve(text: String, onProgress: (String) -> Unit = {}): ResolveResult {
        val tokens = DouyinApi.extractAwemeIds(text)
        if (tokens.isEmpty()) return ResolveResult(emptyList(), listOf("未找到抖音视频链接或 ID"))
        val items = mutableListOf<DouyinItem>()
        val errors = mutableListOf<String>()
        tokens.forEachIndexed { idx, token ->
            onProgress("正在解析第 ${idx + 1}/${tokens.size} 条…")
            val id = if (token.startsWith("short:")) DouyinApi.resolveShortId(token.removePrefix("short:")) else token
            if (id == null) {
                errors.add("短链解析失败：https://v.douyin.com/${token.removePrefix("short:")}/")
                return@forEachIndexed
            }
            val r = resolveOne(id)
            if (r.item != null) items.add(r.item!!) else if (r.error.isNotEmpty()) errors.add(r.error)
        }
        return ResolveResult(items, errors)
    }

    /** 检查本机浏览器 profile 里是否有抖音登录态（sessionid Cookie） */
    @Synchronized
    fun checkLogin(): Boolean {
        val s = DouyinBrowser.session(headless = true)
        return loggedInOn(s)
    }

    fun loggedInOn(s: BrowserSession): Boolean {
        val sid = s.page()
        val result = s.cdp.call("Network.getAllCookies", null, sid)
        val cookies = result.optJSONArray("cookies") ?: return false
        for (i in 0 until cookies.length()) {
            val c = cookies.getJSONObject(i)
            val name = c.optString("name")
            val domain = c.optString("domain")
            val value = c.optString("value")
            if (domain.contains("douyin.com") && (name == "sessionid" || name == "sessionid_ss") && value.isNotEmpty()) return true
        }
        return false
    }

    private fun resolveOne(awemeId: String): DouyinApi.ParseResult {
        return try {
            val s = DouyinBrowser.session(headless = true)
            val sid = s.page()
            s.cdp.call("Page.navigate", JSONObject().put("url", "https://www.douyin.com/video/$awemeId"), sid, 20)
            val deadline = System.currentTimeMillis() + PAGE_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(700)
                val r = s.cdp.call(
                    "Runtime.evaluate",
                    JSONObject().put("expression", "(window.__dyDetail||'')").put("returnByValue", true),
                    sid,
                    10
                )
                val value = r.optJSONObject("result")?.optString("value").orEmpty()
                if (value.isNotEmpty() && value != "null") {
                    runCatching { s.cdp.call("Page.stopLoading", null, sid, 5) }
                    return DouyinApi.parseAwemeDetail(awemeId, value)
                }
            }
            DouyinApi.ParseResult(error = "解析超时：请确认抖音登录态有效（点「抖音登录」在浏览器里登录一次），并检查网络后重试")
        } catch (t: Throwable) {
            DouyinApi.ParseResult(error = "解析失败：${t.message ?: t.javaClass.simpleName}")
        }
    }
}

/** 抖音登录：弹出可见的浏览器窗口让用户扫码/验证码，检测到 sessionid 后自动关闭浏览器 */
object DouyinLogin {
    /** 阻塞直到登录成功/超时/窗口被关闭；需在 IO 线程调用 */
    fun login(onStatus: (String) -> Unit): Boolean {
        DouyinBrowser.closeSession()
        onStatus("正在打开浏览器窗口…")
        val s = try {
            DouyinBrowser.session(headless = false)
        } catch (t: Throwable) {
            onStatus("无法启动浏览器：${t.message}")
            return false
        }
        try {
            onStatus("请在浏览器窗口中登录抖音（扫码或验证码）…")
            val deadline = System.currentTimeMillis() + 5 * 60_000
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(1500)
                val ok = runCatching { DouyinDesktop.loggedInOn(s) }.getOrDefault(false)
                if (ok) {
                    Thread.sleep(1500)
                    onStatus("登录成功")
                    return true
                }
                if (!s.alive()) {
                    onStatus("浏览器窗口已关闭，登录未完成")
                    return false
                }
            }
            onStatus("等待登录超时")
            return false
        } finally {
            DouyinBrowser.closeSession()
        }
    }
}

/**
 * 文档起始注入的钩子：与 Android 端 DouyinWebResolver.HOOK_JS 相同（去掉 AndroidBridge 调用），
 * 包装 fetch 与 XMLHttpRequest，只截获 aweme detail 响应写入 window.__dyDetail。
 */
private const val HOOK_JS = """
(function(){
  try {
    window.__dyDetail = window.__dyDetail || '';
    if (window.__dyHooked) return;
    window.__dyHooked = true;
    function report(t){
      if (!t) return;
      window.__dyDetail = t;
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
})();
"""