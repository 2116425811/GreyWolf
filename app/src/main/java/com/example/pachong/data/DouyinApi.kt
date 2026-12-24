package com.example.pachong.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 抖音接口封装：
 * - 从分享文本里提取 awemeId / 短链短码
 * - 短链跟随重定向拿到 awemeId
 * - 解析网页版 aweme detail 接口返回的 JSON（由 DouyinWebResolver 的 WebView 抓包拿到）
 *
 * 说明：旧版 iesdouyin 分享页（RENDER_DATA）与 iteminfo 接口均已失效，
 * 现在唯一能匿名/登录拿到无水印地址的是桌面网页版 /video/{id} 页面内部的 aweme/detail 请求，
 * 该请求带 a_bogus 签名，只能由 WebView 里的页面 JS 自己发出。
 */
object DouyinApi {

    /** 网页版桌面 UA：移动 UA 的分享页会提示「请尝试在抖音内观看」，桌面页才下发完整数据 */
    const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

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

    /** 详情解析结果：item 与 error 二选一 */
    data class ParseResult(val item: DouyinItem? = null, val error: String = "")

    /**
     * 解析作品详情 JSON。兼容两种来源：
     * - 网页接口 aweme/detail（snake_case：aweme_detail.video.play_addr.url_list …）
     * - 图文 /note 页面 SSR 流式数据（camelCase：detail.images[].urlList …，由 WebView 侧包装成 aweme_detail）
     * 图文作品：images 非空，按原图地址返回（video 里通常只是背景音乐，不能当视频下载）
     * 普通视频：video.play_addr / bit_rate → 无水印地址 + 清晰度列表
     * - 不可见：aweme_detail 为 null，filter_detail.filter_reason 给出原因
     */
    fun parseAwemeDetail(awemeId: String, json: String): ParseResult {
        val root = try {
            JSONObject(json)
        } catch (_: Throwable) {
            return ParseResult(error = "接口返回不是合法 JSON")
        }
        val detail = root.optJSONObject("aweme_detail") ?: root.optJSONObject("detail")
        if (detail == null) {
            val filter = root.optJSONObject("filter_detail")
            val reason = filter?.optString("filter_reason").orEmpty()
            val msg = filter?.optString("detail_msg").orEmpty()
            val text = when (reason) {
                "status_audit_not_pass" -> "该作品未通过审核或已下架，网页端无法观看"
                "status_deleted" -> "该作品已删除"
                "status_not_exist" -> "作品不存在"
                "status_private" -> "该作品仅作者本人可见"
                "status_friend_visible" -> "该作品仅好友可见"
                "" -> ""
                else -> "作品不可用（$reason）"
            }
            return ParseResult(error = msg.ifEmpty { text }.ifEmpty { "作品不可用" })
        }
        val video = detail.optJSONObject("video")
        val author = detail.optJSONObject("author")?.optString("nickname").orEmpty()
            .ifEmpty { detail.optJSONObject("authorInfo")?.optString("nickname").orEmpty() }
        val desc = detail.optString("desc").trim()

        // 图文作品：逐张图片下载；实况图顺带保存对应视频
        val imagesArr = detail.optJSONArray("images")
        if (imagesArr != null && imagesArr.length() > 0) {
            val images = mutableListOf<DouyinImage>()
            for (i in 0 until imagesArr.length()) {
                val img = imagesArr.optJSONObject(i) ?: continue
                val url = pickImageUrl(img)
                if (url.isEmpty()) continue
                images.add(
                    DouyinImage(
                        url = url,
                        videoUrl = extractPlayUrl(img.optJSONObject("video")),
                        width = img.optInt("width"),
                        height = img.optInt("height")
                    )
                )
            }
            if (images.isEmpty()) return ParseResult(error = "未取到图文作品的图片地址")
            val live = images.count { it.videoUrl.isNotEmpty() }
            val label = "图文 ${images.size} 张" + if (live > 0) " · 含 $live 段实况" else ""
            return ParseResult(
                item = DouyinItem(
                    awemeId = awemeId,
                    title = desc.ifEmpty { "抖音图文 #$awemeId" },
                    coverUrl = images.first().url,
                    playUrl = "",
                    author = author,
                    quality = label,
                    qualities = emptyList(),
                    images = images
                )
            )
        }

        val defaultUrl = extractPlayUrl(video)
        if (defaultUrl.isEmpty()) return ParseResult(error = "未取到播放地址")
        val cover = firstUrl(video?.optJSONObject("cover")?.optJSONArray("url_list"))
            .ifEmpty { firstUrl(video?.optJSONArray("coverUrlList")) }
        val qualities = buildQualities(video, defaultUrl)
        // 默认选 H.264 里分辨率最高的一档；没有 H.264 时退回列表第一档
        val preferred = qualities.firstOrNull { !it.label.contains("HEVC") } ?: qualities.first()
        return ParseResult(
            item = DouyinItem(
                awemeId = awemeId,
                title = desc.ifEmpty { "抖音视频 #$awemeId" },
                coverUrl = cover,
                playUrl = preferred.url,
                author = author,
                quality = preferred.label,
                qualities = qualities
            )
        )
    }

    /** 短链 → awemeId（逐跳读取 Location，不自动跳转） */
    fun resolveShortId(shortCode: String): String? = followRedirects(shortCode, maxHops = 5)

    // ==================== 内部实现 ====================

    private fun firstUrl(arr: JSONArray?): String {
        if (arr == null) return ""
        for (i in 0 until arr.length()) {
            val e = arr.opt(i)
            val s = when (e) {
                is String -> e
                is JSONObject -> e.optString("src").ifEmpty { e.optString("url") }
                else -> ""
            }
            if (s.isNotEmpty()) return s
        }
        return ""
    }

    /** 把各种 URL 容器（字符串数组 / {src} 数组 / {url_list} / {urlList} / 单字符串）统一成列表 */
    private fun urlsOf(v: Any?): List<String> {
        val out = mutableListOf<String>()
        when (v) {
            is JSONArray -> for (i in 0 until v.length()) out.addAll(urlsOf(v.opt(i)))
            is JSONObject -> {
                val ul = v.optJSONArray("url_list") ?: v.optJSONArray("urlList")
                if (ul != null) out.addAll(urlsOf(ul))
                if (out.isEmpty()) v.optString("src").takeIf { it.isNotEmpty() }?.let { out.add(it) }
                if (out.isEmpty()) v.optString("url").takeIf { it.isNotEmpty() }?.let { out.add(it) }
            }
            is String -> if (v.isNotEmpty()) out.add(v)
        }
        return out
    }

    /** 兼容 play_addr.url_list（接口）与 playAddr[{src}]（页面 SSR）两种结构 */
    private fun extractPlayUrl(video: JSONObject?): String {
        if (video == null) return ""
        val pa: Any? = video.optJSONObject("play_addr") ?: video.opt("playAddr")
        return urlsOf(pa).firstOrNull { it.isNotEmpty() }.orEmpty()
    }

    /** 选图文原图：优先普通地址里的 jpeg/png（无水印），其次下载地址里的 jpeg/png，最后退回任意地址 */
    private fun pickImageUrl(img: JSONObject): String {
        val normal = urlsOf(img.opt("url_list") ?: img.opt("urlList"))
        val download = urlsOf(img.opt("download_url_list") ?: img.opt("downloadUrlList"))
        fun nonWebp(list: List<String>): String? = list.firstOrNull { u ->
            val p = u.substringBefore('?').lowercase()
            p.endsWith(".jpeg") || p.endsWith(".jpg") || p.endsWith(".png")
        }
        return nonWebp(normal) ?: nonWebp(download) ?: normal.firstOrNull() ?: download.firstOrNull().orEmpty()
    }

    /** 从 bit_rate 数组构建清晰度列表：按「分辨率 + 编码」去重保留最高码率，按分辨率从高到低排序 */
    private fun buildQualities(video: JSONObject?, defaultUrl: String): List<DouyinQuality> {
        val best = LinkedHashMap<String, Pair<Int, String>>() // label -> (bitrate, url)
        val arr = video?.optJSONArray("bit_rate") ?: video?.optJSONArray("bitRateList")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                val pa = it.optJSONObject("play_addr")
                val url = (if (pa != null) urlsOf(pa).firstOrNull() else urlsOf(it.opt("playAddr")).firstOrNull()).orEmpty()
                if (url.isEmpty()) continue
                val w = pa?.optInt("width") ?: it.optInt("width")
                val h = pa?.optInt("height") ?: it.optInt("height")
                val short = minOf(w, h)
                val h265 = it.optInt("is_h265") == 1 || it.optInt("is_bytevc1") == 1 || it.optInt("isH265") == 1
                val res = if (short > 0) resolutionLabel(short)
                    else it.optString("gear_name").ifEmpty { it.optString("gearName").ifEmpty { "未知" } }
                val label = "$res ${if (h265) "HEVC" else "H.264"}"
                val br = it.optInt("bit_rate").takeIf { b -> b > 0 } ?: it.optInt("bitRate")
                val cur = best[label]
                if (cur == null || br > cur.first) best[label] = Pair(br, url)
            }
        }
        if (best.isEmpty()) {
            return listOf(DouyinQuality("原画", defaultUrl))
        }
        return best.keys
            .map { DouyinQuality(it, best[it]!!.second) }
            .sortedWith(
                compareByDescending<DouyinQuality> { resScore(it.label) }
                    .thenByDescending { best[it.label]!!.first }
            )
    }

    private fun resolutionLabel(short: Int): String = when {
        short >= 2160 -> "4K"
        short >= 1440 -> "2K"
        short >= 1080 -> "1080P"
        short >= 720 -> "720P"
        short >= 540 -> "540P"
        short >= 480 -> "480P"
        short >= 360 -> "360P"
        else -> "${short}P"
    }

    /** 标签里的分辨率换算成分数，仅用于排序 */
    private fun resScore(label: String): Int {
        val head = label.substringBefore(" ").removeSuffix("P").removeSuffix("K")
        val n = head.toIntOrNull() ?: return 0
        return if (label.contains("K") && !label.contains("P")) n * 540 else n
    }

    /**
     * 跟随短链重定向（不自动跳转、逐跳读取 Location）：
     * 1. Location 中直接含 /video/{id}、/note/{id}、modal_id={id} 时直接返回；
     * 2. Location 为嵌套短链或完整 URL 时继续下一跳（最多 maxHops 跳）；
     * 3. 最终 200 页面仍可解析出 ID 时兜底返回。
     */
    private fun followRedirects(shortCode: String, maxHops: Int): String? {
        var current = shortCode
        var hops = 0
        while (hops < maxHops) {
            val target = if (current.startsWith("http")) current else "https://v.douyin.com/$current/"
            val conn = try {
                URL(target).openConnection() as HttpURLConnection
            } catch (_: Exception) {
                return null
            }
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                conn.setRequestProperty("User-Agent", DESKTOP_UA)
                conn.setRequestProperty("Referer", "https://www.douyin.com/")
                val code = conn.responseCode
                val location = conn.getHeaderField("Location")
                if (code in 300..399 && !location.isNullOrEmpty()) {
                    val direct = awemeIdRegex.find(location)?.groupValues?.get(1)
                    if (direct != null) return direct
                    val nested = shortUrlRegex.find(location)?.groupValues?.get(1)
                    if (nested != null) {
                        current = nested
                        hops++
                        continue
                    }
                    val abs = Regex("""https?://\S+""").find(location)?.value
                    if (abs != null) {
                        current = abs
                        hops++
                        continue
                    }
                    return null
                }
                if (code == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    awemeIdRegex.find(body)?.groupValues?.get(1)?.let { return it }
                }
                return null
            } catch (_: Exception) {
                return null
            } finally {
                conn.disconnect()
            }
        }
        return null
    }
}