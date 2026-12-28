package com.example.pachong.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * X / Twitter 推文解析（纯解析，不发起网络请求）：
 * - 从粘贴文本提取推文 ID（x.com / twitter.com 以及第三方镜像域名）
 * - 兼容 fxtwitter 的 tweet.media.all 结构与 vxtwitter 的 media_extended 结构
 */
object XApi {

    /** 下载媒体时使用桌面 UA，CDN 对移动 UA 较挑剔 */
    const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    /** 第三方镜像接口使用应用自己的 UA，浏览器 UA 会触发 Cloudflare 校验 */
    const val API_UA = "GreyWolf/2.0"

    /** 推文链接：x.com / twitter.com / 第三方镜像，支持 /user/status/ID、/i/web/status/ID、/statuses/ID */
    private val statusUrlRegex = Regex(
        """(?i)(?:https?://)?(?:www\.|mobile\.|m\.)?(?:x|twitter|fxtwitter|vxtwitter|fixupx|fixvx)\.com/(?:[^/\s?#]{1,40}|i(?:/web)?)/status(?:es)?/(\d+)"""
    )

    private val bareIdRegex = Regex("""^\s*(\d{15,20})\s*$""")

    /** 从分享文本里提取全部推文 ID（去重、保序）；没有链接时允许直接粘贴纯数字 ID */
    fun extractStatusIds(text: String): List<String> {
        val out = statusUrlRegex.findAll(text).map { it.groupValues[1] }.toMutableList()
        if (out.isEmpty()) bareIdRegex.find(text)?.groupValues?.get(1)?.let { out.add(it) }
        return out.distinct()
    }

    data class ParseResult(val item: XItem? = null, val error: String = "")

    /** 解析 fxtwitter 接口返回（api.fxtwitter.com/status/{id}） */
    fun parseFxTweet(id: String, json: String): ParseResult {
        val root = try {
            JSONObject(json)
        } catch (_: Throwable) {
            return ParseResult(error = "接口返回不是合法 JSON")
        }
        val tweet = root.optJSONObject("tweet")
            ?: return ParseResult(error = apiError(root.optInt("code", 0), root.optString("message", "")))
        val author = tweet.optJSONObject("author")
        val mediaObj = tweet.optJSONObject("media")
        val arr = mediaObj?.optJSONArray("all")
            ?: JSONArray().also { merged ->
                listOfNotNull(mediaObj?.optJSONArray("videos"), mediaObj?.optJSONArray("photos"))
                    .forEach { a -> for (i in 0 until a.length()) merged.put(a.opt(i)) }
            }
        val media = parseFxMediaArray(arr)
        if (media.isEmpty()) {
            return ParseResult(error = "该推文没有可下载的视频或图片（纯文字或仅引用其他推文）")
        }
        val rawText = tweet.optString("text").ifEmpty { tweet.optString("raw_text") }
        val title = cleanTweetText(rawText).ifEmpty { "X 作品 #$id" }
        val cover = media.firstOrNull { it.type != "photo" && it.thumbnailUrl.isNotEmpty() }?.thumbnailUrl
            ?: media.firstOrNull { it.type == "photo" }?.url
            ?: media.firstOrNull()?.thumbnailUrl.orEmpty()
        return ParseResult(
            item = XItem(
                id = tweet.optString("id").ifEmpty { id },
                title = title,
                author = author?.optString("screen_name").orEmpty(),
                authorName = author?.optString("name").orEmpty(),
                coverUrl = cover,
                createdAt = tweet.optString("created_at").orEmpty(),
                media = media
            )
        )
    }

    /** 解析 vxtwitter 接口返回（api.vxtwitter.com/Twitter/status/{id}），作为 fxtwitter 失败时的备用源 */
    fun parseVxTweet(id: String, json: String): ParseResult {
        val root = try {
            JSONObject(json)
        } catch (_: Throwable) {
            return ParseResult(error = "备用接口返回不是合法 JSON")
        }
        if (root.optString("tweetID").isEmpty()) {
            val msg = root.optString("error").ifEmpty { root.optString("message") }
            return ParseResult(error = msg.ifEmpty { "备用接口未返回推文数据" })
        }
        val arr = root.optJSONArray("media_extended")
        val media = mutableListOf<XMedia>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val type = normalizeType(o.optString("type"), o.optString("url"))
                val url = o.optString("url")
                if (url.isEmpty() || type == "unknown") continue
                val size = o.optJSONObject("size")
                val w = size?.optInt("width") ?: 0
                val h = size?.optInt("height") ?: 0
                val thumb = o.optString("thumbnail_url")
                if (type == "photo") {
                    media.add(XMedia("photo", url, thumbnailUrl = thumb.ifEmpty { url }, width = w, height = h))
                } else {
                    val label = if (type == "gif") "GIF" else resolutionLabel(w, h).ifEmpty { "原画" }
                    val q = XQuality(label, url, 0, w, h)
                    media.add(
                        XMedia(
                            type, url, thumbnailUrl = thumb, width = w, height = h,
                            duration = o.optLong("duration_millis") / 1000.0,
                            qualities = listOf(q)
                        )
                    )
                }
            }
        }
        if (media.isEmpty()) {
            return ParseResult(error = "该推文没有可下载的视频或图片（纯文字或仅引用其他推文）")
        }
        val text = cleanTweetText(root.optString("text")).ifEmpty { "X 作品 #$id" }
        val cover = media.firstOrNull { it.type != "photo" && it.thumbnailUrl.isNotEmpty() }?.thumbnailUrl
            ?: media.firstOrNull { it.type == "photo" }?.url
            ?: media.firstOrNull()?.thumbnailUrl.orEmpty()
        return ParseResult(
            item = XItem(
                id = root.optString("tweetID").ifEmpty { id },
                title = text,
                author = root.optString("user_screen_name"),
                authorName = root.optString("user_name"),
                coverUrl = cover,
                createdAt = root.optString("date"),
                media = media
            )
        )
    }

    // ==================== 内部实现 ====================

    private fun cleanTweetText(raw: String): String =
        raw.replace(Regex("""https?://t\.co/\S+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun normalizeType(raw: String, url: String): String = when (raw.lowercase()) {
        "photo", "image" -> "photo"
        "video" -> "video"
        "gif" -> "gif"
        else -> {
            val path = url.substringBefore('?').lowercase()
            when {
                path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png") || path.endsWith(".webp") -> "photo"
                path.endsWith(".mp4") -> "video"
                else -> "unknown"
            }
        }
    }

    private fun apiError(code: Int, message: String): String = when {
        code == 404 -> "推文不存在、已删除或不可见"
        code == 401 || code == 403 -> "推文受保护或接口拒绝访问（仅支持公开推文）"
        code == 429 -> "接口请求过于频繁，请稍后再试"
        message.isNotBlank() -> "解析失败：$message"
        code != 0 -> "解析失败（错误码 $code）"
        else -> "接口未返回推文数据"
    }

    private fun parseFxMediaArray(arr: JSONArray?): List<XMedia> {
        if (arr == null) return emptyList()
        val out = mutableListOf<XMedia>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url")
            val type = normalizeType(o.optString("type"), url)
            if (type == "unknown") continue
            val w = o.optInt("width")
            val h = o.optInt("height")
            val thumb = o.optString("thumbnail_url")
            if (type == "photo") {
                if (url.isEmpty()) continue
                out.add(XMedia("photo", url, thumbnailUrl = thumb.ifEmpty { url }, width = w, height = h))
                continue
            }
            val isGif = type == "gif"
            val qualities = parseFxQualities(o, isGif, w, h)
            if (qualities.isEmpty()) continue
            val duration = o.optDouble("duration", 0.0).let { if (it.isNaN()) 0.0 else it }
            out.add(
                XMedia(
                    type = type,
                    url = qualities.first().url,
                    thumbnailUrl = thumb,
                    width = w,
                    height = h,
                    duration = duration,
                    qualities = qualities
                )
            )
        }
        return out
    }

    /** 从 fxtwitter 的 variants / formats 里挑出全部 MP4 档位，按分辨率、码率从高到低排序并按标签去重 */
    private fun parseFxQualities(media: JSONObject, isGif: Boolean, fallbackW: Int, fallbackH: Int): List<XQuality> {
        val found = mutableListOf<XQuality>()
        val variants = media.optJSONArray("variants")
        if (variants != null) {
            for (i in 0 until variants.length()) {
                val v = variants.optJSONObject(i) ?: continue
                val url = v.optString("url")
                if (url.isEmpty()) continue
                val ct = v.optString("content_type").lowercase()
                val path = url.substringBefore('?').lowercase()
                val isMp4 = ct == "video/mp4" || (ct.isEmpty() && path.endsWith(".mp4"))
                if (!isMp4) continue
                val bitrate = v.optInt("bitrate")
                val (w, h) = resolutionFromUrl(url).let { if (it.first > 0) it else Pair(fallbackW, fallbackH) }
                found.add(XQuality("", url, bitrate, w, h))
            }
        }
        if (found.isEmpty()) {
            val formats = media.optJSONArray("formats")
            if (formats != null) {
                for (i in 0 until formats.length()) {
                    val f = formats.optJSONObject(i) ?: continue
                    val url = f.optString("url")
                    if (url.isEmpty()) continue
                    val container = f.optString("container").lowercase()
                    val path = url.substringBefore('?').lowercase()
                    if (container != "mp4" && !(container.isEmpty() && path.endsWith(".mp4"))) continue
                    val bitrate = f.optInt("bitrate")
                    val (w, h) = resolutionFromUrl(url).let { if (it.first > 0) it else Pair(fallbackW, fallbackH) }
                    found.add(XQuality("", url, bitrate, w, h))
                }
            }
        }
        val mediaUrl = media.optString("url")
        if (found.isEmpty() && mediaUrl.isNotEmpty() && mediaUrl.substringBefore('?').lowercase().endsWith(".mp4")) {
            val (w, h) = resolutionFromUrl(mediaUrl).let { if (it.first > 0) it else Pair(fallbackW, fallbackH) }
            found.add(XQuality("", mediaUrl, 0, w, h))
        }
        if (found.isEmpty()) return emptyList()

        fun score(q: XQuality): Long = q.width.toLong() * q.height.toLong() * 1000 + q.bitrate
        // 同标签只保留码率更高的一条
        val best = LinkedHashMap<String, XQuality>()
        for (q in found.sortedByDescending { score(it) }) {
            val label = if (isGif) "GIF" else qualityLabel(q.width, q.height, q.bitrate)
            if (!best.containsKey(label)) best[label] = q.copy(label = label)
        }
        return best.values.sortedByDescending { score(it) }
    }

    private fun resolutionFromUrl(url: String): Pair<Int, Int> {
        val m = Regex("""/(\d{2,5})x(\d{2,5})(?:/|$)""").find(url.substringBefore('?'))
        return if (m != null) {
            Pair(m.groupValues[1].toIntOrNull() ?: 0, m.groupValues[2].toIntOrNull() ?: 0)
        } else Pair(0, 0)
    }

    private fun resolutionLabel(w: Int, h: Int): String {
        val short = minOf(w, h)
        return when {
            short >= 2160 -> "4K"
            short >= 1440 -> "2K"
            short >= 1080 -> "1080P"
            short >= 720 -> "720P"
            short >= 540 -> "540P"
            short >= 480 -> "480P"
            short >= 360 -> "360P"
            short > 0 -> "${short}P"
            else -> ""
        }
    }

    private fun qualityLabel(w: Int, h: Int, bitrate: Int): String {
        val res = resolutionLabel(w, h).ifEmpty { if (w > 0 && h > 0) "${w}x$h" else "原画" }
        if (bitrate <= 0) return res
        val mbps = bitrate / 1_000_000.0
        return "$res · " + String.format(java.util.Locale.US, "%.1f", mbps) + " Mbps"
    }
}