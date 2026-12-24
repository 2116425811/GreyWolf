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

    /** 浏览器主进程 PID（启动后由 SystemInfo.getProcessInfo 获取；ProcessBuilder 拿到的进程句柄不一定就是浏览器主进程） */
    var browserPid: Long? = null

    /** 启动后记录浏览器主进程 PID，并写入 browser.pid 供下次启动时清理残留 */
    fun learnPid() {
        val r = try {
            cdp.call("SystemInfo.getProcessInfo", null, null, 5)
        } catch (t: Throwable) {
            logBrowser("learnPid failed: ${t.message}")
            return
        }
        val arr = r.optJSONArray("processInfo")
        if (arr == null) {
            logBrowser("learnPid: no processInfo in result")
            return
        }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("type") == "browser") {
                val id = o.optLong("id", -1)
                if (id > 0) {
                    browserPid = id
                    val wrote = runCatching { AppPaths.browserPid.writeText(id.toString()) }
                    logBrowser("browser pid=$id pidFile=${if (wrote.isSuccess) "ok" else "ERR " + wrote.exceptionOrNull()?.message}")
                }
                break
            }
        }
    }

    fun close() {
        runCatching { cdp.call("Browser.close", null, null, 3) }
        runCatching { cdp.close() }
        val p = process
        runCatching { p?.let { if (!it.waitFor(1200, TimeUnit.MILLISECONDS)) it.destroy() } }
        val pid = browserPid ?: readBrowserPid()
        if (pid != null && pid > 0 && pid != ProcessHandle.current().pid()) {
            killPidAndWait(pid, 1200)
            runCatching { AppPaths.browserPid.delete() }
        } else if (p != null) {
            killPidAndWait(p.pid(), 1200)
        }
    }
}

/** 结束指定 PID 及其子进程：先温和，超时后强制。返回是否已退出 */
private fun killPidAndWait(pid: Long, waitMs: Long): Boolean {
    val h = runCatching { ProcessHandle.of(pid).orElse(null) }.getOrNull() ?: return true
    if (!h.isAlive) return true
    runCatching { h.descendants().forEach { runCatching { it.destroy() } } }
    runCatching { h.destroy() }
    val deadline = System.currentTimeMillis() + waitMs
    while (System.currentTimeMillis() < deadline) {
        if (!h.isAlive) return true
        Thread.sleep(100)
    }
    runCatching { h.descendants().forEach { runCatching { it.destroyForcibly() } } }
    runCatching { h.destroyForcibly() }
    val deadline2 = System.currentTimeMillis() + 1500
    while (System.currentTimeMillis() < deadline2) {
        if (!h.isAlive) return true
        Thread.sleep(100)
    }
    return !h.isAlive
}

private fun readBrowserPid(): Long? =
    runCatching { AppPaths.browserPid.readText().trim().toLong() }.getOrNull()

private fun logBrowser(msg: String) {
    runCatching {
        val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        AppPaths.browserLog.appendText("[greywolf $t] $msg\n")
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
            runCatching { s.close() }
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
        // 双保险：清掉可能残留的旧实例（上次异常退出留下的浏览器仍会锁着 profile）
        killStaleBrowser()
    }

    /** 若 browser.pid 记录的进程仍存活（上次异常退出遗留），结束它释放 profile 锁 */
    private fun killStaleBrowser() {
        val pid = readBrowserPid() ?: return
        if (pid > 0 && pid != ProcessHandle.current().pid()) {
            val h = runCatching { ProcessHandle.of(pid).orElse(null) }.getOrNull()
            if (h != null && h.isAlive) {
                val cmd = runCatching { h.info().command().orElse("") }.getOrDefault("").lowercase()
                val looksBrowser = cmd.isEmpty() || cmd.contains("msedge") || cmd.contains("chrome") ||
                    cmd.contains("chromium") || cmd.contains("edge")
                if (looksBrowser) killPidAndWait(pid, 1500)
            }
        }
        runCatching { AppPaths.browserPid.delete() }
    }

    /**
     * 兜底清理：按独立配置目录找出残留的 msedge/chrome 并结束。
     * Windows 上 msedge.exe 有时只是启动器：把浏览器交给子进程后自身立刻退出，
     * 这时进程句柄失效、pid 追踪不上，只能靠配置目录路径识别残留实例。
     */
    private fun killOrphanBrowsers() {
        if (!isWindows()) return
        runCatching {
            val profile = AppPaths.browserProfile.absolutePath
            val script = "Get-CimInstance Win32_Process | Where-Object { \$_.Name -in @('msedge.exe','chrome.exe') -and \$_.CommandLine -and \$_.CommandLine.IndexOf('$profile', [System.StringComparison]::OrdinalIgnoreCase) -ge 0 } | ForEach-Object { Stop-Process -Id \$_.ProcessId -Force -ErrorAction SilentlyContinue }"
            val encoded = java.util.Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
            val p = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
            if (!p.waitFor(8, TimeUnit.SECONDS)) p.destroyForcibly()
        }
    }

    private fun launch(headless: Boolean): BrowserSession {
        val exe = BrowserLauncher.findBrowser()
            ?: throw IOException("未找到 Edge 或 Chrome 浏览器：抖音解析需要本机装有 Edge 或 Chrome")
        AppPaths.browserProfile.mkdirs()
        // 每次启动前先清掉上次遗留的浏览器进程：否则 profile 被锁，新进程会因
        // "Lock file can not be created"（ProcessSingleton）直接退出，表现为登录没反应
        killStaleBrowser()
        killOrphanBrowsers()
        val portFile = File(AppPaths.browserProfile, "DevToolsActivePort")
        portFile.delete()

        val args = mutableListOf(
            exe,
            "--remote-debugging-port=0",
            "--user-data-dir=${AppPaths.browserProfile.absolutePath}",
            "--no-first-run",
            "--no-default-browser-check",
            "--disable-sync",
            "--disable-background-mode",
            "--hide-crash-restore-bubble",
            "--window-size=1280,880",
            "--disable-features=msEdgeFirstRunExperience,msEdgeSidebarV2"
        )
        if (headless) {
            args += listOf("--headless=new", "--disable-gpu")
            args += "about:blank"
        } else {
            // 「我的」页未登录时会直接弹出扫码/验证码登录框，用户不用自己在首页找登录入口
            args += "https://www.douyin.com/user/self"
        }
        val proc = ProcessBuilder(args)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(AppPaths.browserLog))
            .start()
        logBrowser("launch headless=$headless exe=${File(exe).name} processPid=${proc.pid()}")
        try {
            val deadline = System.currentTimeMillis() + 25_000
            var port = 0
            var path = ""
            var exitedAt = 0L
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
                    // Windows 上 msedge.exe 可能只是启动器：把真正的浏览器交给子进程后自身立刻退出（退出码 0）。
                    // 先给子进程一点时间写 DevToolsActivePort，超过 4 秒还没写出才判定为启动失败
                    if (exitedAt == 0L) exitedAt = System.currentTimeMillis()
                    else if (System.currentTimeMillis() - exitedAt > 4000) {
                        throw IOException("浏览器启动后立即退出（退出码 ${proc.exitValue()}），详见 ${AppPaths.browserLog.absolutePath}")
                    }
                }
                Thread.sleep(150)
            }
            if (port == 0) {
                throw IOException("等待浏览器调试端口超时，请查看 ${AppPaths.browserLog.absolutePath}")
            }
            val cdp = CdpClient("ws://127.0.0.1:$port$path")
            logBrowser("cdp connected port=$port")
            val s = BrowserSession(cdp, proc, headless)
            s.learnPid()
            return s
        } catch (t: Throwable) {
            // 启动中途失败（如运行时缺模块、连不上调试端口）时，把已经拉起的浏览器关掉，避免它占着 profile 锁
            logBrowser("launch failed: ${t.javaClass.name}: ${t.message}")
            runCatching { portFile.delete() }
            runCatching { killPidAndWait(proc.pid(), 800) }
            killOrphanBrowsers()
            throw t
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
        // 浏览器级 Storage.getCookies：不新建标签页。之前用 s.page() 会新开 about:blank 标签并切到前台，
        // 把可见窗口里的抖音登录页挤到后台，用户只看到一片空白
        val result = s.cdp.call("Storage.getCookies", null, null)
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
            // 先清掉上一个作品残留的捕获结果，避免复用同一标签页时误读旧数据
            runCatching {
                s.cdp.call(
                    "Runtime.evaluate",
                    JSONObject().put("expression", "window.__dyDetail='';window.__dyNoteResult='';").put("returnByValue", true),
                    sid,
                    5
                )
            }
            s.cdp.call("Page.navigate", JSONObject().put("url", "https://www.douyin.com/video/$awemeId"), sid, 20)
            val pollExpr = "(function(){var d=window.__dyDetail||'';if(d)return d;" +
                "try{return window.__dyPickNote?window.__dyPickNote(\"$awemeId\"):'';}catch(e){return '';}})()"
            val deadline = System.currentTimeMillis() + PAGE_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(700)
                val r = s.cdp.call(
                    "Runtime.evaluate",
                    JSONObject().put("expression", pollExpr).put("returnByValue", true),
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
            var tick = 0
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(1500)
                tick++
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
                // 抖音未登录时偶尔会把页面跳回推荐流并收起登录框：每 3 秒检查一次，登录框不在就点开
                if (tick % 2 == 0) runCatching { ensureLoginDialog(s) }
            }
            onStatus("等待登录超时")
            return false
        } finally {
            DouyinBrowser.closeSession()
        }
    }

    /** 在可见窗口里找到抖音页面：若扫码/验证码登录框还在就不动，不在就点一下页面上的「登录」按钮 */
    private fun ensureLoginDialog(s: BrowserSession) {
        val targets = s.cdp.call("Target.getTargets", null, null, 5).optJSONArray("targetInfos") ?: return
        var targetId: String? = null
        for (i in 0 until targets.length()) {
            val t = targets.optJSONObject(i) ?: continue
            if (t.optString("type") == "page" && t.optString("url").contains("douyin.com")) {
                targetId = t.getString("targetId")
                break
            }
        }
        if (targetId == null) return
        val sid = s.cdp.call(
            "Target.attachToTarget",
            JSONObject().put("targetId", targetId).put("flatten", true),
            null,
            5
        ).getString("sessionId")
        try {
            s.cdp.call(
                "Runtime.evaluate",
                JSONObject().put("expression", LOGIN_DIALOG_JS).put("returnByValue", true),
                sid,
                5
            )
        } finally {
            runCatching { s.cdp.call("Target.detachFromTarget", JSONObject().put("sessionId", sid), null, 3) }
        }
    }
}

/** 登录框已显示（扫码登录/验证码登录/手机号登录任一）则返回 dialog；否则点击页面右上角的「登录」 */
private const val LOGIN_DIALOG_JS = """
(function(){
  try {
    var t = document.body ? document.body.innerText : '';
    if (t.indexOf('扫码登录') >= 0 || t.indexOf('验证码登录') >= 0 || t.indexOf('手机号登录') >= 0) return 'dialog';
    var els = [].slice.call(document.querySelectorAll('*')).filter(function(e){
      return e.children.length === 0 && /^登录$/.test((e.innerText || '').trim());
    });
    if (!els.length) return 'no-btn';
    els[0].click();
    return 'clicked';
  } catch (e) { return 'err'; }
})()
"""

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
    // 图文作品（/note/{id}）页面不会请求 aweme/detail，详情直接内嵌在 SSR 流式脚本
    // self.__pace_f.push([1,"7:[...{\"awemeId\":\"...\",\"aweme\":{...detail...}}..."]]) 里。
    // 这里从脚本中解出 aweme 对象（把 RSC 的 undefined 占位符字符串替换成 null），包装成 aweme_detail 返回给 Kotlin。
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
"""