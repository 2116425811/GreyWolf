package com.example.pachong.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.URL

/**
 * X 访问代理设置：
 * - 默认「跟随系统」：系统 VPN / TUN 直接接管流量，或 Wi-Fi 代理由系统 HttpURLConnection 自动处理
 * - 也支持手动填本地代理（如手机上的 Clash 混合端口 127.0.0.1:7890）
 */

/** 规范化手动代理输入：去掉 http(s):// 与路径，并兼容把 host:port 粘贴到「主机」一栏的情况 */
private fun parseHostPort(rawHost: String, defaultPort: Int): Pair<String, Int> {
    var h = rawHost.trim()
        .removePrefix("http://")
        .removePrefix("https://")
        .substringBefore('/')
        .trim()
    var p = defaultPort
    val colon = h.lastIndexOf(':')
    if (colon > 0 && h.indexOf(':') == colon) {
        val parsed = h.substring(colon + 1).toIntOrNull()
        if (parsed != null) {
            h = h.substring(0, colon).trim()
            p = parsed
        }
    }
    return h to p.coerceIn(1, 65535)
}

object XProxyPrefs {
    private const val SP = "x_net"

    private var appContext: Context? = null

    var host by mutableStateOf("")
        private set
    var port by mutableStateOf(7890)
        private set

    /** 设置变化计数，供 Compose 刷新图片加载器 */
    var version by mutableStateOf(0)
        private set

    fun init(context: Context) {
        appContext = context.applicationContext
        val sp = context.getSharedPreferences(SP, Context.MODE_PRIVATE)
        val storedPort = sp.getString("port", "7890")?.toIntOrNull()?.coerceIn(1, 65535) ?: 7890
        val (h, p) = parseHostPort(sp.getString("host", "") ?: "", storedPort)
        host = h
        port = p
        XNet.syncProxySelector()
    }

    fun save(context: Context, newHost: String, newPort: Int) {
        val (h, parsedPort) = parseHostPort(newHost, newPort)
        val p = parsedPort.coerceIn(1, 65535)
        host = h
        port = p
        version++
        context.applicationContext
            .getSharedPreferences(SP, Context.MODE_PRIVATE)
            .edit().putString("host", h).putString("port", p.toString()).apply()
        XNet.syncProxySelector()
    }

    fun clear(context: Context) {
        host = ""
        port = 7890
        version++
        context.applicationContext
            .getSharedPreferences(SP, Context.MODE_PRIVATE)
            .edit().putString("host", "").putString("port", "7890").apply()
        XNet.syncProxySelector()
    }

    fun describe(): String =
        if (host.isNotEmpty()) "手动代理 $host:$port" else "跟随系统（VPN / 系统代理）"
}

/** X 网络访问：统一处理手动代理与超时，只作用于 X 相关请求 */
object XNet {

    fun proxyOrNull(): Proxy? {
        val h = XProxyPrefs.host.trim()
        val p = XProxyPrefs.port
        if (h.isEmpty() || p !in 1..65535) return null
        return Proxy(Proxy.Type.HTTP, InetSocketAddress(h, p))
    }

    // 只对 X 相关域名生效的全局 ProxySelector：让 ExoPlayer/OkHttp 等未显式走 XNet 的组件
    // 在手动代理模式下也能访问 X；B站/抖音等其它域名仍交给系统默认代理（VPN/系统代理）。
    private val xHosts = listOf(
        "x.com", "twitter.com", "twimg.com", "t.co",
        "fxtwitter.com", "vxtwitter.com", "fixupx.com", "fixvx.com"
    )
    private var originalSelector: ProxySelector? = null
    private var selectorInstalled = false

    private fun isXHost(host: String): Boolean {
        val h = host.lowercase()
        return xHosts.any { h == it || h.endsWith(".$it") }
    }

    fun syncProxySelector() {
        val host = XProxyPrefs.host.trim()
        val port = XProxyPrefs.port
        if (host.isEmpty() || port !in 1..65535) {
            if (selectorInstalled) {
                originalSelector?.let { ProxySelector.setDefault(it) }
                originalSelector = null
                selectorInstalled = false
            }
            return
        }
        if (!selectorInstalled) {
            originalSelector = ProxySelector.getDefault()
            selectorInstalled = true
        }
        val base = originalSelector
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI?): MutableList<Proxy> {
                val h = uri?.host.orEmpty()
                if (isXHost(h)) {
                    return mutableListOf(Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port)))
                }
                val fallback = base?.select(uri)
                return if (fallback.isNullOrEmpty()) mutableListOf(Proxy.NO_PROXY) else fallback.toMutableList()
            }

            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
                base?.connectFailed(uri, sa, ioe)
            }
        })
    }

    fun open(url: String, connectMs: Int = 8000, readMs: Int = 15000): HttpURLConnection {
        val proxy = proxyOrNull()
        val conn = (if (proxy != null) URL(url).openConnection(proxy) else URL(url).openConnection()) as HttpURLConnection
        conn.connectTimeout = connectMs
        conn.readTimeout = readMs
        conn.instanceFollowRedirects = true
        return conn
    }

    /** 解析推文接口是否可用：既可测当前已保存设置，也可在保存前测试输入框里的地址 */
    fun testConnection(context: Context, host: String, port: Int): String {
        val (h, p) = parseHostPort(host, port)
        val proxy = if (h.isNotEmpty() && p in 1..65535) {
            Proxy(Proxy.Type.HTTP, InetSocketAddress(h, p))
        } else null
        val started = System.currentTimeMillis()
        return try {
            val conn = (if (proxy != null) {
                URL("https://api.fxtwitter.com/status/20").openConnection(proxy)
            } else {
                URL("https://api.fxtwitter.com/status/20").openConnection()
            }) as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 12000
            conn.setRequestProperty("User-Agent", XApi.API_UA)
            conn.setRequestProperty("Accept", "application/json")
            try {
                val code = conn.responseCode
                val ms = System.currentTimeMillis() - started
                if (code in 200..299) "连接成功（HTTP $code · ${ms}ms）"
                else "接口有响应但返回 HTTP $code，请检查代理或稍后再试"
            } finally {
                runCatching { conn.disconnect() }
            }
        } catch (e: IOException) {
            "连接失败：${e.message ?: e.javaClass.simpleName}（请检查代理地址、端口与网络）"
        } catch (e: Throwable) {
            "连接失败：${e.message ?: e.javaClass.simpleName}"
        }
    }
}

/** X 解析：fxtwitter 为主，vxtwitter 兜底；不需要登录，支持公开推文 */
object XResolver {

    data class ResolveResult(val items: List<XItem>, val errors: List<String>)
    private data class HttpResult(val code: Int, val body: String, val error: String = "")

    fun resolve(context: Context, text: String, onProgress: (String) -> Unit = {}): ResolveResult {
        val ids = XApi.extractStatusIds(text)
        if (ids.isEmpty()) return ResolveResult(emptyList(), listOf("未找到 X / Twitter 推文链接或 ID"))
        val items = mutableListOf<XItem>()
        val errors = mutableListOf<String>()
        ids.forEachIndexed { idx, id ->
            onProgress("正在解析第 ${idx + 1}/${ids.size} 条…")
            val (item, err) = resolveOne(id)
            if (item != null) items.add(item) else if (err.isNotEmpty()) errors.add("推文 $id：$err")
        }
        return ResolveResult(items, errors)
    }

    private fun resolveOne(id: String): Pair<XItem?, String> {
        var primaryError = ""
        val fx = get("https://api.fxtwitter.com/status/$id")
        if (fx.error.isEmpty() && fx.code in 200..299) {
            val r = XApi.parseFxTweet(id, fx.body)
            if (r.item != null) return r.item to ""
            // 接口正常返回但没有媒体（纯文字 / 仅引用），无需再查备用源
            return null to r.error.ifEmpty { "该推文没有可下载的视频或图片（纯文字或仅引用其他推文）" }
        } else if (fx.error.isEmpty()) {
            val parsed = runCatching { JSONObject(fx.body) }.getOrNull()
            val msg = parsed?.optString("message").orEmpty()
            primaryError = when (fx.code) {
                404 -> "推文不存在、已删除或不可见"
                401, 403 -> "推文受保护或接口拒绝访问（仅支持公开推文）"
                429 -> "接口请求过于频繁，请稍后再试"
                else -> if (msg.isNotBlank()) "解析失败：$msg" else "接口请求失败（HTTP ${fx.code}）"
            }
        } else {
            primaryError = fx.error
        }

        // 主接口失败时用 vxtwitter 兜底（只提供默认画质）；带 /Twitter/ 前缀的路径比根路径更稳定
        val vx = get("https://api.vxtwitter.com/Twitter/status/$id")
        if (vx.error.isEmpty() && vx.code in 200..299) {
            val r = XApi.parseVxTweet(id, vx.body)
            if (r.item != null) return r.item to ""
            if (r.error.isNotBlank()) return null to primaryError.ifEmpty { r.error }
        }
        val fallbackError = when {
            vx.error.isNotEmpty() -> vx.error
            vx.code == 404 -> "推文不存在、已删除或不可见"
            vx.code == 403 -> "备用接口拒绝访问（HTTP 403）"
            vx.code != 0 -> "备用接口 HTTP ${vx.code}"
            else -> ""
        }
        return null to primaryError.ifEmpty { fallbackError }.ifEmpty { "解析失败" }
    }

    private fun get(url: String): HttpResult {
        return try {
            val conn = XNet.open(url)
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", XApi.API_UA)
            conn.setRequestProperty("Accept", "application/json")
            try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                HttpResult(code, body)
            } finally {
                runCatching { conn.disconnect() }
            }
        } catch (e: IOException) {
            HttpResult(
                0, "",
                "网络请求失败：${e.message ?: e.javaClass.simpleName}（访问 X 请开启 VPN/代理，或在右上角「代理」里设置）"
            )
        } catch (e: Throwable) {
            HttpResult(0, "", "网络请求失败：${e.message ?: e.javaClass.simpleName}")
        }
    }
}