package com.example.pachong.data

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/** 抖音 API 封装：分享文本批量解析无水印视频 */
object DouyinApi {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private const val MOBILE_UA =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.0 Mobile/15E148 Safari/604.1"

    /** 直接视频 ID：modal_id= / /video/ / /note/ 后跟数字 */
    private val awemeIdRegex = Regex("(?:modal_id=|/video/|/note/)(\\d+)")

    /** v.douyin.com 短链短码（如 GdEghtZud2c），兼容 http/https、结尾可跟乱码 */
    private val shortUrlRegex = Regex("""https?://v\.douyin\.com/([A-Za-z0-9_-]+)""")

    /**
     * 从抖音分享文本/链接中提取全部视频标识（去重、保序）：
     * 直接 ID（modal_id / /video/ / /note/）原样返回；
     * v.douyin.com 短链以 "short:" 前缀标记，交由短链跳转解析
     */
    fun extractAwemeIds(text: String): List<String> {
        val direct = awemeIdRegex.findAll(text).map { it.groupValues[1] }.toList()
        val shorts = shortUrlRegex.findAll(text).map { "short:" + it.groupValues[1] }.toList()
        return (direct + shorts).distinct()
    }

    /**
     * 解析单个视频 ID 为无水印条目：
     * 1. 请求 iesdouyin 分享页，读取 RENDER_DATA
     * 2. 提取标题/作者/封面/播放地址
     * 3. 播放地址 /playwm/ -> /play/ 去水印
     * 失败返回 null
     */
    fun resolveAweme(awemeId: String): DouyinItem? = runCatching {
        val shareUrl = "https://www.iesdouyin.com/share/video/$awemeId"
        val request = Request.Builder()
            .url(shareUrl)
            .header("User-Agent", MOBILE_UA)
            .header("Referer", "https://www.douyin.com/")
            .build()
        client.newCall(request).execute().use { resp ->
            val html = resp.body?.string() ?: return@use null
            val m = Regex("""id="RENDER_DATA"[^>]*>([^<]+)""").find(html) ?: return@use null
            val data = URLDecoder.decode(m.groupValues[1], "UTF-8")
            val root = JSONObject(data)
            val keys = root.keys()
            while (keys.hasNext()) {
                val page = root.getJSONObject(keys.next())
                val items = page.optJSONArray("item_list")
                if (items != null && items.length() > 0) {
                    val item = items.getJSONObject(0)
                    val video = item.optJSONObject("video") ?: continue
                    val playAddr = video.optJSONObject("play_addr") ?: continue
                    val urls = playAddr.optJSONArray("url_list") ?: continue
                    if (urls.length() == 0) continue
                    var playUrl = urls.getString(0)
                    if (playUrl.contains("/playwm/")) {
                        playUrl = playUrl.replace("/playwm/", "/play/")
                    }
                    val cover = video.optJSONObject("cover")?.optJSONArray("url_list")?.getString(0) ?: ""
                    return@use DouyinItem(
                        awemeId = awemeId,
                        title = item.optString("desc").ifEmpty { "抖音视频 #$awemeId" },
                        coverUrl = cover,
                        playUrl = playUrl,
                        author = item.optJSONObject("author")?.optString("nickname") ?: ""
                    )
                }
            }
            null
        }
    }.getOrNull()

    /** 解析一整个分享文本，返回成功解析的条目列表（按文本中出现顺序） */
    fun resolveShareText(text: String): List<DouyinItem> {
        val tokens = extractAwemeIds(text)
        if (tokens.isEmpty()) return emptyList()
        return tokens.mapNotNull { token ->
            if (token.startsWith("short:")) resolveShort(token.removePrefix("short:")) else resolveAweme(token)
        }
    }

    /** v.douyin.com 短链：跟随重定向解析出真实视频 ID 后走无水印解析 */
    private fun resolveShort(shortCode: String): DouyinItem? {
        val awemeId = followRedirects(shortCode, maxHops = 5) ?: return null
        return resolveAweme(awemeId)
    }

    /**
     * 跟随短链重定向（禁用自动跳转、逐跳读取 Location）：
     * 1. Location 中直接含 /video/{id}、/note/{id}、modal_id={id} 时直接返回；
     * 2. Location 为嵌套短链或完整 URL 时继续下一跳（最多 maxHops 跳）；
     * 3. 最终 200 页面仍可解析出 ID 时兜底返回。
     */
    private fun followRedirects(shortCode: String, maxHops: Int): String? {
        var current = shortCode
        var hops = 0
        val noRedirectClient = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        while (hops < maxHops) {
            val target = if (current.startsWith("http")) current else "https://v.douyin.com/$current/"
            val request = Request.Builder()
                .url(target)
                .header("User-Agent", MOBILE_UA)
                .header("Referer", "https://www.douyin.com/")
                .build()
            val resp = try { noRedirectClient.newCall(request).execute() } catch (_: Exception) { return null }
            val code = resp.code
            val location = resp.header("Location")
            if ((code == 301 || code == 302 || code == 303 || code == 307 || code == 308) && location != null) {
                resp.close()
                val direct = awemeIdRegex.find(location)?.groupValues?.get(1)
                if (direct != null) return direct
                val nested = shortUrlRegex.find(location)?.groupValues?.get(1)
                if (nested != null) { current = nested; hops++; continue }
                val abs = Regex("""https?://\S+""").find(location)?.value
                if (abs != null) { current = abs; hops++; continue }
                return null
            }
            val body = if (code == 200) resp.body?.string() else null
            resp.close()
            if (body != null) {
                awemeIdRegex.find(body)?.groupValues?.get(1)?.let { return it }
            }
            return null
        }
        return null
    }
}
