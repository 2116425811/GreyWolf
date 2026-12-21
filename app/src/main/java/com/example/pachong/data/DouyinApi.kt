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
     * 解析网页版 aweme detail 返回的 JSON。
     * - 正常：aweme_detail.video.play_addr / bit_rate → 无水印地址 + 清晰度列表
     * - 不可见：aweme_detail 为 null，filter_detail.filter_reason 给出原因
     */
    fun parseAwemeDetail(awemeId: String, json: String): ParseResult {
        val root = try {
            JSONObject(json)
        } catch (_: Throwable) {
            return ParseResult(error = "接口返回不是合法 JSON")
        }
        val detail = root.optJSONObject("aweme_detail")
        if (detail == null) {
            val filter = root.optJSONObject("filter_detail")
            val reason = filter?.optString("filter_reason").orEmpty()
            val msg = filter?.optString("detail_msg").orEmpty()
            val text = when (reason) {
                "status_audit_not_pass" -> "该视频未通过审核或已下架，网页端无法观看"
                "status_deleted" -> "该视频已删除"
                "status_not_exist" -> "视频不存在"
                "status_private" -> "该视频仅作者本人可见"
                "status_friend_visible" -> "该视频仅好友可见"
                "" -> ""
                else -> "视频不可用（$reason）"
            }
            return ParseResult(error = msg.ifEmpty { text }.ifEmpty { "视频不可用" })
        }
        val video = detail.optJSONObject("video")
        val playAddr = video?.optJSONObject("play_addr")
        val defaultUrl = firstUrl(playAddr?.optJSONArray("url_list"))
        if (defaultUrl.isEmpty()) {
            val images = detail.optJSONArray("images")
            if (images != null && images.length() > 0) {
                return ParseResult(error = "图文作品，暂不支持下载")
            }
            return ParseResult(error = "未取到播放地址")
        }
        val author = detail.optJSONObject("author")?.optString("nickname").orEmpty()
        val desc = detail.optString("desc").trim()
        val cover = firstUrl(video?.optJSONObject("cover")?.optJSONArray("url_list"))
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
            val s = arr.optString(i, "")
            if (s.isNotEmpty()) return s
        }
        return ""
    }

    /** 从 bit_rate 数组构建清晰度列表：按「分辨率 + 编码」去重保留最高码率，按分辨率从高到低排序 */
    private fun buildQualities(video: JSONObject?, defaultUrl: String): List<DouyinQuality> {
        val best = LinkedHashMap<String, Pair<Int, String>>() // label -> (bitrate, url)
        val arr = video?.optJSONArray("bit_rate")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                val pa = it.optJSONObject("play_addr") ?: continue
                val url = firstUrl(pa.optJSONArray("url_list"))
                if (url.isEmpty()) continue
                val short = minOf(pa.optInt("width"), pa.optInt("height"))
                val h265 = it.optInt("is_h265") == 1 || it.optInt("is_bytevc1") == 1
                val res = if (short > 0) resolutionLabel(short) else it.optString("gear_name").ifEmpty { "未知" }
                val label = "$res ${if (h265) "HEVC" else "H.264"}"
                val br = it.optInt("bit_rate")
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