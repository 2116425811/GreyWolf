package com.example.pachong.data

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** B站 API 封装：热门、播放、搜索、扫码登录 */
object BiliApi {

    private var buvidCookie: String? = null

    /**
     * 没有 buvid3 的设备指纹，view / playurl 这类接口会直接返回 412 风控，
     * 这里取一次并复用；失败就退回不带指纹（部分接口仍可用）。
     */
    @Synchronized
    private fun ensureBuvid(): String {
        buvidCookie?.takeIf { it.isNotEmpty() }?.let { return it }
        val value = try {
            val spi = biliGet("https://api.bilibili.com/x/frontend/finger/spi", null, withBuvid = false)
            val data = spi.optJSONObject("data") ?: return ""
            val b3 = data.optString("b_3")
            val b4 = data.optString("b_4")
            buildString {
                if (b3.isNotEmpty()) append("buvid3=$b3")
                if (b4.isNotEmpty()) {
                    if (isNotEmpty()) append("; ")
                    append("buvid4=$b4")
                }
            }
        } catch (e: Exception) {
            ""
        }
        buvidCookie = value
        return value
    }

    private fun biliGet(
        urlStr: String,
        sessdata: String? = null,
        withBuvid: Boolean = true
    ): JSONObject {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection)
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        conn.setRequestProperty("Referer", "https://www.bilibili.com")
        val cookie = buildString {
            if (withBuvid) {
                val b = ensureBuvid()
                if (b.isNotEmpty()) append(b)
            }
            if (sessdata != null) {
                if (isNotEmpty()) append("; ")
                append("SESSDATA=$sessdata")
            }
        }
        if (cookie.isNotEmpty()) conn.setRequestProperty("Cookie", cookie)
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        return JSONObject(conn.inputStream.bufferedReader().readText())
    }

    fun fetchPopularVideos(sessdata: String?): List<VideoItem> {
        val json = biliGet("https://api.bilibili.com/x/web-interface/popular?ps=20&pn=1", sessdata)
        val list = json.getJSONObject("data").getJSONArray("list")
        return (0 until list.length()).map { i ->
            val item = list.getJSONObject(i)
            val owner = item.optJSONObject("owner")
            val stat = item.optJSONObject("stat")
            VideoItem(
                title = item.getString("title"),
                coverUrl = item.getString("pic"),
                bvid = item.getString("bvid"),
                upName = owner?.optString("name") ?: "",
                viewCount = stat?.optLong("view") ?: 0,
                danmakuCount = stat?.optLong("danmu") ?: 0
            )
        }
    }

    fun getPlayQualities(
        bvid: String,
        sessdata: String?,
        epId: Long = 0L,
        pageCid: Long = 0L
    ): Pair<List<QualityOption>, Long> {
        // 番剧按 ep_id 取流，不需要 bvid→cid
        val cid = if (epId > 0L) 0L else resolveCid(bvid, sessdata, pageCid)
        val data = mp4Data(bvid, cid, epId, sessdata)
        val dashIds = runCatching { dashVideoIds(bvid, cid, epId, sessdata) }
            .getOrDefault(emptySet())
        return buildQualityList(data, dashIds) to (if (epId > 0L) 0L else cid)
    }

    /** MP4 单文件通道实际能给的最高档位（下载前判断要不要走 DASH） */
    fun mp4QualityCap(bvid: String, cid: Long, epId: Long, sessdata: String?): Int {
        val data = mp4Data(bvid, cid, epId, sessdata)
        return data.optInt("quality", 16)
    }

    private fun resolveCid(bvid: String, sessdata: String?, pageCid: Long): Long {
        if (pageCid > 0L) return pageCid
        return biliGet("https://api.bilibili.com/x/web-interface/view?bvid=$bvid", sessdata)
            .getJSONObject("data").getLong("cid")
    }

    private fun mp4Data(bvid: String, cid: Long, epId: Long, sessdata: String?): JSONObject {
        val json = if (epId > 0L) {
            val probe = biliGet(
                "https://api.bilibili.com/pgc/player/web/playurl?ep_id=$epId&qn=116&fnval=1",
                sessdata
            )
            val pcode = probe.optInt("code", -1)
            if (pcode != 0) throw Exception("code=$pcode: ${probe.optString("message")}")
            probe.optJSONObject("result") ?: probe.optJSONObject("data")
        } else {
            biliGet(
                "https://api.bilibili.com/x/player/playurl?bvid=$bvid&cid=$cid&qn=80&fnval=1&platform=html5&high_quality=1",
                sessdata
            ).optJSONObject("data")
        }
        return json ?: throw Exception("无清晰度数据")
    }

    /**
     * 清晰度列表 = MP4 实际能给的档位 ∪ DASH 里真实存在的档位。
     * 只列这两条通道都能真下到的档，不做虚标。
     */
    private fun buildQualityList(data: JSONObject, dashIds: Set<Int>): List<QualityOption> {
        val mp4Max = data.optInt("quality", 16)
        val names = HashMap<Int, String>()
        val qns = data.optJSONArray("accept_quality")
        val descs = data.optJSONArray("accept_description")
        if (qns != null) {
            for (i in 0 until qns.length()) {
                val q = qns.optInt(i, 0)
                if (q > 0) {
                    val name = descs?.optString(i, "")?.takeIf { it.isNotEmpty() } ?: qnName(q)
                    names[q] = name
                }
            }
        }
        return (names.keys + dashIds)
            .filter { it >= 16 && (it <= mp4Max || dashIds.contains(it)) }
            .sortedDescending()
            .map { QualityOption(it, names[it] ?: qnName(it)) }
    }

    private fun qnName(qn: Int): String = when (qn) {
        127 -> "超清 8K"
        126 -> "杜比视界"
        125 -> "HDR 真彩"
        120 -> "超清 4K"
        116 -> "高码率 1080P"
        112 -> "高清 1080P+"
        80 -> "高清 1080P"
        74 -> "高清 720P60"
        64 -> "高清 720P"
        32 -> "清晰 480P"
        16 -> "流畅 360P"
        else -> "q$qn"
    }

    /** 取 DASH 的 data/result 节点（番剧与普通视频字段层级不同） */
    private fun dashData(bvid: String, cid: Long, epId: Long, sessdata: String?): JSONObject? {
        val json = if (epId > 0L) biliGet(
            "https://api.bilibili.com/pgc/player/web/playurl?ep_id=$epId&qn=127&fnval=16&fourk=1",
            sessdata
        ) else biliGet(
            "https://api.bilibili.com/x/player/playurl?bvid=$bvid&cid=$cid&qn=127&fnval=16&fourk=1",
            sessdata
        )
        return json.optJSONObject("result") ?: json.optJSONObject("data")
    }

    /** DASH 里真实存在的视频档位（只列能下的） */
    private fun dashVideoIds(bvid: String, cid: Long, epId: Long, sessdata: String?): Set<Int> {
        val data = dashData(bvid, cid, epId, sessdata) ?: return emptySet()
        val dash = data.optJSONObject("dash") ?: return emptySet()
        val videos = dash.optJSONArray("video") ?: return emptySet()
        val ids = mutableSetOf<Int>()
        for (i in 0 until videos.length()) {
            val id = videos.getJSONObject(i).optInt("id", 0)
            if (id > 0) ids.add(id)
        }
        return ids
    }

    /**
     * 解析可下载的 DASH 视频流与音频流。
     * 返回 null 表示当前账号/片源没有 DASH（例如未登录的番剧），调用方应回退 MP4。
     */
    fun resolveDash(
        bvid: String,
        cid: Long,
        epId: Long,
        sessdata: String?,
        maxQn: Int
    ): DashStreams? {
        val data = dashData(bvid, cid, epId, sessdata) ?: return null
        val dash = data.optJSONObject("dash") ?: return null
        val videos = dash.optJSONArray("video") ?: return null
        if (videos.length() == 0) return null

        var bestId = -1
        var best: JSONObject? = null
        for (i in 0 until videos.length()) {
            val v = videos.getJSONObject(i)
            val id = v.optInt("id", 0)
            if (id <= maxQn && id > bestId) {
                bestId = id
                best = v
            }
        }
        val video = best ?: return null

        val audioUrls = mutableListOf<String>()
        val audios = dash.optJSONArray("audio")
        if (audios != null && audios.length() > 0) {
            var bestBw = -1L
            var bestAudio: JSONObject? = null
            for (i in 0 until audios.length()) {
                val a = audios.getJSONObject(i)
                val bw = a.optLong("bandwidth", 0L)
                if (bw > bestBw) {
                    bestBw = bw
                    bestAudio = a
                }
            }
            if (bestAudio != null) audioUrls.addAll(collectUrls(bestAudio))
        }

        return DashStreams(
            videoUrls = orderByHost(collectUrls(video)),
            audioUrls = orderByHost(audioUrls),
            qn = bestId,
            width = video.optInt("width", 0),
            height = video.optInt("height", 0)
        )
    }

    /** 拉取分P列表；单P视频返回空列表 */
    fun fetchPages(bvid: String, sessdata: String?): List<VideoPage> {
        return try {
            val data = biliGet("https://api.bilibili.com/x/web-interface/view?bvid=$bvid", sessdata)
                .getJSONObject("data")
            val arr = data.optJSONArray("pages")
            if (arr == null || arr.length() <= 1) emptyList()
            else (0 until arr.length()).map { i ->
                val p = arr.getJSONObject(i)
                VideoPage(p.optInt("page"), p.optLong("cid"), p.optString("part"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun resolvePlayUrl(bvid: String, cid: Long, qn: Int, sessdata: String?, epId: Long = 0L): String =
        resolvePlayUrls(bvid, cid, qn, sessdata, epId).firstOrNull()
            ?: throw Exception("没有可用的播放地址")

    /**
     * MP4 通道的全部候选地址：主地址 + backup_url。
     * 官方 upos 节点排前面，PCDN（mcdn / edge. / 非标端口）排最后——这类节点常常连不上。
     */
    fun resolvePlayUrls(
        bvid: String,
        cid: Long,
        qn: Int,
        sessdata: String?,
        epId: Long = 0L
    ): List<String> {
        val durl = if (epId > 0L) {
            // 播放用 fnval=1 (MP4)，保证音视频完整
            val json = biliGet(
                "https://api.bilibili.com/pgc/player/web/playurl?ep_id=$epId&qn=$qn&fnval=1",
                sessdata
            )
            val pcode = json.optInt("code", -999)
            if (pcode != 0) throw Exception("code=$pcode: ${json.optString("message")}")
            val result = json.optJSONObject("result") ?: json.optJSONObject("data")
                ?: throw Exception("无播放数据")
            result.getJSONArray("durl").getJSONObject(0)
        } else {
            val json = biliGet(
                "https://api.bilibili.com/x/player/playurl?bvid=$bvid&cid=$cid&qn=$qn&fnval=1&platform=html5&high_quality=1",
                sessdata
            )
            json.getJSONObject("data").getJSONArray("durl").getJSONObject(0)
        }
        val urls = mutableListOf(durl.optString("url"))
        val backups = durl.optJSONArray("backup_url") ?: durl.optJSONArray("backupUrl")
        if (backups != null) {
            for (i in 0 until backups.length()) urls.add(backups.optString(i, ""))
        }
        return orderByHost(urls)
    }

    /** 取一个流的 baseUrl 与全部备用地址 */
    private fun collectUrls(stream: JSONObject): List<String> {
        val urls = mutableListOf(stream.optString("baseUrl"))
        val backups = stream.optJSONArray("backupUrl") ?: stream.optJSONArray("backup_url")
        if (backups != null) {
            for (i in 0 until backups.length()) urls.add(backups.optString(i, ""))
        }
        return urls
    }

    /** 官方 CDN 优先，PCDN 兜底，去掉空值与重复 */
    private fun orderByHost(urls: List<String>): List<String> {
        fun score(u: String): Int {
            val host = u.substringAfter("://").substringBefore("/")
            return when {
                host.isEmpty() -> 9
                host.contains("mcdn") || host.startsWith("edge.") || host.contains(":") -> 2
                host.startsWith("upos-") -> 0
                else -> 1
            }
        }
        return urls.filter { it.isNotEmpty() }.distinct().sortedBy { score(it) }
    }

    fun getLoginQr(): Pair<String, String> {
        val json = biliGet("https://passport.bilibili.com/x/passport-login/web/qrcode/generate")
        val data = json.getJSONObject("data")
        return data.getString("qrcode_key") to data.getString("url")
    }

    fun pollLogin(qrcodeKey: String): Pair<Int, String?> {
        val conn = (URL("https://passport.bilibili.com/x/passport-login/web/qrcode/poll?qrcode_key=$qrcodeKey").openConnection() as HttpURLConnection)
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        conn.setRequestProperty("Referer", "https://www.bilibili.com")
        val json = JSONObject(conn.inputStream.bufferedReader().readText())
        val code = json.getJSONObject("data").getInt("code")
        var sessdata: String? = null
        if (code == 0) {
            val cookies = conn.headerFields["Set-Cookie"]
            cookies?.forEach { c ->
                if (c.startsWith("SESSDATA=")) sessdata = c.substringAfter("SESSDATA=").substringBefore(";")
            }
        }
        return code to sessdata
    }

    fun searchVideos(keyword: String, sessdata: String?): List<VideoItem> {
        val buvid = ensureBuvid()

        val cookie = buildString {
            if (buvid.isNotEmpty()) append(buvid)
            if (sessdata != null) {
                if (isNotEmpty()) append("; ")
                append("SESSDATA=$sessdata")
            }
        }

        val results = mutableListOf<VideoItem>()

        // 搜番剧（带wbi签名）
        try {
            val params = mutableMapOf(
                "search_type" to "media_bangumi",
                "keyword" to keyword,
                "page" to "1"
            )
            results.addAll(0, withWbiRetry {
                val signed = wbiSign(params.toMutableMap())
                doSearchBangumiWithCookie("https://api.bilibili.com/x/web-interface/search/type?$signed", cookie, "[番剧]")
            })
        } catch (e: Exception) {}

        // 搜电影/影视
        try {
            val params = mutableMapOf(
                "search_type" to "media_ft",
                "keyword" to keyword,
                "page" to "1"
            )
            results.addAll(0, withWbiRetry {
                val signed = wbiSign(params.toMutableMap())
                doSearchBangumiWithCookie("https://api.bilibili.com/x/web-interface/search/type?$signed", cookie, "[影视]")
            })
        } catch (e: Exception) {}

        // 搜视频（带wbi签名）
        try {
            val params = mutableMapOf(
                "search_type" to "video",
                "keyword" to keyword,
                "page" to "1"
            )
            results.addAll(withWbiRetry {
                val signed = wbiSign(params.toMutableMap())
                doSearchWithCookie("https://api.bilibili.com/x/web-interface/search/type?$signed", cookie)
            })
        } catch (e: Exception) {}

        if (results.isEmpty()) throw Exception("未找到相关内容")
        return results
    }

    private fun doSearchWithCookie(url: String, cookie: String): List<VideoItem> {
        val conn = (URL(url).openConnection() as HttpURLConnection)
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
        conn.setRequestProperty("Referer", "https://search.bilibili.com")
        if (cookie.isNotEmpty()) conn.setRequestProperty("Cookie", cookie)
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        val json = JSONObject(conn.inputStream.bufferedReader().readText())
        if (json.getInt("code") != 0) throw Exception("${json.optString("message")}")
        val list = json.getJSONObject("data").getJSONArray("result")
        return (0 until list.length()).map { i ->
            val item = list.getJSONObject(i)
            var pic = item.getString("pic")
            if (pic.startsWith("//")) pic = "https:$pic"
            VideoItem(
                title = item.getString("title").replace("<em class=\"keyword\">", "").replace("</em>", ""),
                coverUrl = pic,
                bvid = item.getString("bvid"),
                upName = item.optString("author"),
                viewCount = item.optLong("play"),
                danmakuCount = item.optLong("video_review")
            )
        }
    }

    private fun doSearchBangumiWithCookie(url: String, cookie: String, label: String = "[番剧]"): List<VideoItem> {
        val conn = (URL(url).openConnection() as HttpURLConnection)
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
        conn.setRequestProperty("Referer", "https://search.bilibili.com")
        if (cookie.isNotEmpty()) conn.setRequestProperty("Cookie", cookie)
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        val json = JSONObject(conn.inputStream.bufferedReader().readText())
        val code = json.getInt("code")
        if (code != 0) throw Exception("code=$code ${json.optString("message")}")
        val data = json.optJSONObject("data") ?: return emptyList()
        val list = data.optJSONArray("result") ?: return emptyList()
        return (0 until list.length()).map { i ->
            val item = list.getJSONObject(i)
            var pic = item.optString("cover")
            if (pic.startsWith("//")) pic = "https:$pic"
            val title = item.getString("title").replace("<em class=\"keyword\">", "").replace("</em>", "")
            val seasonId = item.optLong("season_id", 0L)
            var (bvid, epId, eps) = if (seasonId > 0) getBangumiEpInfo(seasonId, cookie) else Triple("", 0L, emptyList())
            if (eps.isEmpty()) {
                val fromSearch = epsFromSearchResult(item)
                if (fromSearch.isNotEmpty()) {
                    eps = fromSearch
                    epId = fromSearch[0].epId
                    bvid = fromSearch[0].bvid
                }
            }
            VideoItem(
                title = "$title $label",
                coverUrl = pic,
                bvid = bvid,
                upName = item.optString("styles"),
                viewCount = 0,
                danmakuCount = 0,
                epId = epId,
                episodes = eps
            )
        }.filter { it.epId > 0L }
    }

    /** 搜索结果的 eps 字段兜底：新番/未开播的 season 接口可能返回空集 */
    private fun epsFromSearchResult(item: JSONObject): List<Episode> {
        val arr = item.optJSONArray("eps") ?: return emptyList()
        return (0 until arr.length()).map { i ->
            val e = arr.getJSONObject(i)
            val title = e.optString("long_title").ifEmpty { e.optString("title") }
            Episode(e.optLong("id", 0L), title, "")
        }.filter { it.epId > 0L }
    }

    private fun getBangumiEpInfo(seasonId: Long, cookie: String): Triple<String, Long, List<Episode>> {
        return try {
            val conn = (URL("https://api.bilibili.com/pgc/view/web/season?season_id=$seasonId").openConnection() as HttpURLConnection)
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            conn.setRequestProperty("Referer", "https://www.bilibili.com")
            if (cookie.isNotEmpty()) conn.setRequestProperty("Cookie", cookie)
            val json = JSONObject(conn.inputStream.bufferedReader().readText())
            val result = json.optJSONObject("result") ?: return Triple("", 0L, emptyList())
            val epArray = result.optJSONArray("episodes") ?: return Triple("", 0L, emptyList())
            val eps = (0 until epArray.length()).map { i ->
                val ep = epArray.getJSONObject(i)
                Episode(ep.optLong("ep_id", 0L), ep.optString("long_title").ifEmpty { ep.optString("title") }, ep.optString("bvid"))
            }
            if (eps.isNotEmpty()) Triple(eps[0].bvid, eps[0].epId, eps)
            else Triple("", 0L, emptyList())
        } catch (e: Exception) { Triple("", 0L, emptyList()) }
    }

    // ===== WBI 签名（B站搜索需要）=====
    private val wbiMixinKeyEncTab = intArrayOf(
        46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35, 27, 43, 5, 49,
        33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13, 37, 48, 7, 16, 24, 55, 40, 61,
        26, 17, 0, 1, 60, 51, 30, 4, 22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36,
        20, 34, 44, 52
    )

    private var wbiImgKey: String? = null
    private var wbiSubKey: String? = null
    private var wbiFetchedAt = 0L

    /** 签名密钥按天轮换，缓存不能无限期使用 */
    private val wbiTtlMs = 30 * 60 * 1000L

    @Synchronized
    private fun getWbiKeys(force: Boolean = false): Pair<String, String> {
        val fresh = wbiImgKey != null && wbiSubKey != null &&
            System.currentTimeMillis() - wbiFetchedAt < wbiTtlMs
        if (!force && fresh) return wbiImgKey!! to wbiSubKey!!
        val nav = biliGet("https://api.bilibili.com/x/web-interface/nav")
        val wbiImg = nav.getJSONObject("data").getJSONObject("wbi_img")
        val imgUrl = wbiImg.getString("img_url")
        val subUrl = wbiImg.getString("sub_url")
        wbiImgKey = imgUrl.substringAfterLast("/").substringBefore(".")
        wbiSubKey = subUrl.substringAfterLast("/").substringBefore(".")
        wbiFetchedAt = System.currentTimeMillis()
        return wbiImgKey!! to wbiSubKey!!
    }

    /** 签名失效（-352 风控 / -403 / -401）时换新密钥重试一次 */
    private fun <T> withWbiRetry(block: () -> T): T {
        return try {
            block()
        } catch (e: Exception) {
            val msg = e.message ?: ""
            val expired = msg.contains("-352") || msg.contains("-403") || msg.contains("-401")
            if (!expired) throw e
            getWbiKeys(force = true)
            block()
        }
    }

    private fun getMixinKey(imgKey: String, subKey: String): String {
        val raw = imgKey + subKey
        return wbiMixinKeyEncTab.map { raw[it] }.joinToString("").substring(0, 32)
    }

    private fun wbiSign(params: MutableMap<String, String>, force: Boolean = false): String {
        val (imgKey, subKey) = getWbiKeys(force)
        val mixinKey = getMixinKey(imgKey, subKey)
        params["wts"] = (System.currentTimeMillis() / 1000).toString()
        val sorted = params.toSortedMap()
        val query = sorted.map { (k, v) ->
            "$k=" + java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")
        }.joinToString("&")
        val md5 = java.security.MessageDigest.getInstance("MD5")
        val hash = md5.digest((query + mixinKey).toByteArray()).joinToString("") { "%02x".format(it) }
        return "$query&w_rid=$hash"
    }

    fun makeQrBitmap(text: String): ImageBitmap {
        val writer = QRCodeWriter()
        val bitMatrix = writer.encode(text, BarcodeFormat.QR_CODE, 512, 512)
        val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.RGB_565)
        for (x in 0 until 512) for (y in 0 until 512) {
            bmp.setPixel(x, y, if (bitMatrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
        return bmp.asImageBitmap()
    }

    fun formatCount(n: Long): String {
        return when {
            n >= 100000000 -> String.format("%.1f亿", n / 100000000.0)
            n >= 10000 -> String.format("%.1f万", n / 10000.0)
            else -> n.toString()
        }
    }
}
