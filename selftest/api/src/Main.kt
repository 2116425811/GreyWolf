import com.example.pachong.data.BiliApi
import java.net.HttpURLConnection
import java.net.URL

private var pass = 0
private var fail = 0

private fun check(name: String, ok: Boolean, extra: String = "") {
    if (ok) {
        pass++
        println("PASS  $name ${if (extra.isEmpty()) "" else "| $extra"}")
    } else {
        fail++
        println("FAIL  $name ${if (extra.isEmpty()) "" else "| $extra"}")
    }
}

/** 真实网络：Range 请求拿 1KB，验证签名地址可用 */
private fun rangeOk(url: String): String {
    return try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        conn.setRequestProperty("Referer", "https://www.bilibili.com")
        conn.setRequestProperty("Range", "bytes=0-1023")
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        val code = conn.responseCode
        val body = conn.inputStream.readBytes()
        conn.disconnect()
        "code=$code len=${body.size}"
    } catch (e: Exception) {
        "EX=${e.javaClass.simpleName}:${e.message}"
    }
}

fun main() {
    println("=== B站接口集成测试 ${System.currentTimeMillis()} ===")

    // T1 普通视频搜索
    try {
        val r = BiliApi.searchVideos("考研数学", null)
        check("T1 搜索返回结果", r.isNotEmpty(), "n=${r.size}")
        check("T1 标题已去掉高亮标签", r.none { it.title.contains("<em") })
        check("T1 含普通视频条目", r.any { it.epId == 0L && it.bvid.isNotEmpty() })
    } catch (e: Exception) {
        check("T1 搜索", false, "EX=${e.message}")
    }

    // T2 番剧搜索（eps 兜底）
    var epId = 0L
    var epBvid = ""
    try {
        val r = BiliApi.searchVideos("间谍过家家", null)
        val bg = r.filter { it.epId > 0L }
        println("  T2 标签分布: " + r.groupingBy { it.title.substringAfterLast(' ').take(6) }.eachCount())
        check("T2 搜到番剧", bg.isNotEmpty(), "n=${r.size}")
        check("T2 番剧带分集", bg.firstOrNull()?.episodes?.isNotEmpty() == true, "eps=${bg.firstOrNull()?.episodes?.size}")
        check("T2 番剧标签为[番剧]", r.any { it.title.contains("[番剧]") })
        check("T2 影视标签为[影视]", r.any { it.title.contains("[影视]") })
        val bangumi = bg.firstOrNull { it.title.contains("[番剧]") } ?: bg.first()
        epId = bangumi.epId
        epBvid = bangumi.bvid
    } catch (e: Exception) {
        check("T2 番剧搜索", false, "EX=${e.message}")
    }

    // T3 影视搜索标签
    try {
        val r = BiliApi.searchVideos("流浪地球", null)
        check("T3 搜到影视", r.isNotEmpty(), "n=${r.size}")
        check("T3 影视标签为[影视]", r.any { it.title.contains("[影视]") })
        check("T3 影视不再误标[番剧]", r.none { it.title.contains("[番剧]") })
    } catch (e: Exception) {
        check("T3 影视搜索", false, "EX=${e.message}")
    }

    // T4 分P
    var p1Cid = 0L
    var p2Cid = 0L
    try {
        val pages = BiliApi.fetchPages("BV1ys411472E", null)
        check("T4 分P数量", pages.size == 16, "n=${pages.size}")
        check("T4 P1 cid", pages.getOrNull(0)?.cid == 10959711L, "${pages.getOrNull(0)?.cid}")
        check("T4 P2 part 非空", pages.getOrNull(1)?.part?.isNotEmpty() == true, pages.getOrNull(1)?.part ?: "")
        p1Cid = pages.getOrNull(0)?.cid ?: 0L
        p2Cid = pages.getOrNull(1)?.cid ?: 0L
    } catch (e: Exception) {
        check("T4 分P", false, "EX=${e.message}")
    }
    check("T4 单P视频返回空列表", BiliApi.fetchPages("BV1GJ411x7h7", null).isEmpty())

    // T5 清晰度（默认 P1）
    try {
        val (qs, cid) = BiliApi.getPlayQualities("BV1ys411472E", null)
        check("T5 清晰度非空", qs.isNotEmpty(), qs.joinToString { "${it.qn}:${it.desc}" })
        check("T5 返回 P1 cid", cid == p1Cid, "cid=$cid")
        check("T5 清晰度都是数字档位", qs.all { it.qn >= 16 })
    } catch (e: Exception) {
        check("T5 清晰度", false, "EX=${e.message}")
    }

    // T6 指定 P2
    try {
        val (_, cid) = BiliApi.getPlayQualities("BV1ys411472E", null, 0L, p2Cid)
        check("T6 指定 P2 的 cid 被采用", cid == p2Cid, "cid=$cid")
    } catch (e: Exception) {
        check("T6 指定分P", false, "EX=${e.message}")
    }

    // T7 普通视频地址 + Range
    try {
        val url = BiliApi.resolvePlayUrl("BV1ys411472E", p1Cid, 64, null)
        check("T7 地址为 http", url.startsWith("http"), url.take(60))
        val r = rangeOk(url)
        check("T7 Range 可用", r.contains("code=206") && r.contains("len=1024"), r)
    } catch (e: Exception) {
        check("T7 解析地址", false, "EX=${e.message}")
    }

    // T8 番剧清晰度与地址（fnval=1 只列 MP4 档）
    if (epId > 0L) {
        try {
            val (qs, _) = BiliApi.getPlayQualities(epBvid, null, epId)
            check("T8 番剧清晰度非空", qs.isNotEmpty(), qs.joinToString { "${it.qn}:${it.desc}" })
            val url = BiliApi.resolvePlayUrl(epBvid, 0L, qs.first().qn, null, epId)
            check("T8 番剧地址为 http", url.startsWith("http"))
            val r = rangeOk(url)
            check("T8 番剧 Range 可用", r.contains("code=206"), r)
        } catch (e: Exception) {
            check("T8 番剧", false, "EX=${e.message}")
        }
    } else {
        check("T8 番剧", false, "没有拿到 epId")
    }

    // T9 连续多次搜索（验证 WBI 缓存复用与重复可用）
    repeat(3) { i ->
        try {
            val r = BiliApi.searchVideos("线性代数", null)
            check("T9 第${i + 1}次搜索", r.isNotEmpty(), "n=${r.size}")
        } catch (e: Exception) {
            check("T9 第${i + 1}次搜索", false, "EX=${e.message}")
        }
    }

    // T10 WBI 签名算法正确性（与独立实现比对）
    try {
        val img = "7cd084941338484aae1ad9425b84077c"
        val sub = "4932caff0ff746eab6f01bf08b70ac45"
        fun field(n: String) = BiliApi::class.java.getDeclaredField(n).apply { isAccessible = true }
        field("wbiImgKey").set(BiliApi, img)
        field("wbiSubKey").set(BiliApi, sub)
        field("wbiFetchedAt").set(BiliApi, System.currentTimeMillis())

        val m = BiliApi::class.java.getDeclaredMethod(
            "wbiSign", MutableMap::class.java, Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val signed = m.invoke(
            BiliApi,
            mutableMapOf("search_type" to "video", "keyword" to "考研 数学", "page" to "1"),
            false
        ) as String

        val tab = intArrayOf(
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35, 27, 43, 5, 49,
            33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13, 37, 48, 7, 16, 24, 55, 40, 61,
            26, 17, 0, 1, 60, 51, 30, 4, 22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36,
            20, 34, 44, 52
        )
        val rawKey = img + sub
        val mixin = tab.map { rawKey[it] }.joinToString("").substring(0, 32)
        val q = signed.substringBefore("&w_rid=")
        val expect = java.security.MessageDigest.getInstance("MD5")
            .digest((q + mixin).toByteArray()).joinToString("") { "%02x".format(it) }
        check("T10 参数按字典序", q.startsWith("keyword=") || q.startsWith("page="))
        check("T10 空格编码为 %20", q.contains("%20"), q)
        check("T10 w_rid 与独立实现一致", expect == signed.substringAfter("&w_rid="), signed.take(50))
    } catch (e: Exception) {
        check("T10 WBI 签名", false, "EX=${e.message}")
    }

    // T11 签名失效重试：直接打重试机制（真实网络里 B站目前对错签名也放行，触不到该分支）
    try {
        fun field(n: String) = BiliApi::class.java.getDeclaredField(n).apply { isAccessible = true }
        val dead = "deadbeefdeadbeefdeadbeefdeadbeef"
        field("wbiImgKey").set(BiliApi, dead)
        field("wbiSubKey").set(BiliApi, dead)
        field("wbiFetchedAt").set(BiliApi, System.currentTimeMillis())

        val retry = BiliApi::class.java.getDeclaredMethod("withWbiRetry", Function0::class.java)
            .apply { isAccessible = true }

        var attempts = 0
        val block = object : Function0<String> {
            override fun invoke(): String {
                attempts++
                if (attempts == 1) throw Exception("code=-352 风控校验失败")
                return "ok"
            }
        }
        val result = retry.invoke(BiliApi, block)
        check("T11 -352 会重试一次", attempts == 2, "attempts=$attempts")
        check("T11 重试后拿到结果", result == "ok")
        val refreshed = field("wbiImgKey").get(BiliApi) as String
        check("T11 重试前已换新密钥", refreshed != dead, refreshed.take(12))

        // 非风控异常不应吞掉重试
        var n2 = 0
        val plainError = object : Function0<String> {
            override fun invoke(): String {
                n2++
                throw Exception("network down")
            }
        }
        val thrown = try {
            retry.invoke(BiliApi, plainError); false
        } catch (e: java.lang.reflect.InvocationTargetException) {
            true
        }
        check("T11 普通异常直接抛出", thrown && n2 == 1, "n=$n2")
    } catch (e: Exception) {
        check("T11 重试机制", false, "EX=${e.message}")
    }


    // T12 DASH 解析（1080P/4K 通道）
    try {
        val (quals, cid) = BiliApi.getPlayQualities("BV1c4411L7v9", null)
        check("T12 普通视频清晰度非空", quals.isNotEmpty(), "n=${quals.size}")
        check("T12 清晰度都是真实可下的档", quals.all { it.qn >= 16 })
        val dash = BiliApi.resolveDash("BV1c4411L7v9", cid, 0L, null, 127)
        check("T12 UGC 匿名能解析 DASH", dash != null)
        if (dash != null) {
            check("T12 DASH 视频流地址可用", dash.videoUrl.startsWith("https://"))
            check("T12 DASH 上限不超过可用最高档", dash.qn in quals.map { it.qn }, "qn=${dash.qn}")
            check("T12 DASH 带音频流", dash.audioUrl.startsWith("https://"))
            check("T12 DASH 分辨率合理", dash.width > 0 && dash.height > 0, "${dash.width}x${dash.height}")
        }
        // 匿名番剧没有 DASH，必须返回 null 让上层回退 MP4
        check("T12 匿名番剧 DASH 为 null", BiliApi.resolveDash("", 0L, 2782159L, null, 127) == null)
    } catch (e: Exception) {
        check("T12 DASH", false, "EX=${e.message}")
    }

    // T13 多线路：主地址 + backup_url，官方 CDN 排前面
    try {
        val urls = BiliApi.resolvePlayUrls("BV1c4411L7v9", 93229914L, 32, null)
        check("T13 至少一个播放地址", urls.isNotEmpty(), "n=${urls.size}")
        check("T13 地址不重复", urls.size == urls.distinct().size)
        val firstHost = urls.first().substringAfter("://").substringBefore("/")
        val isPcdn = firstHost.contains("mcdn") || firstHost.startsWith("edge.") || firstHost.contains(":")
        check("T13 主地址不是 PCDN", !isPcdn, firstHost)
        val epUrls = BiliApi.resolvePlayUrls("", 0L, 32, null, 2782159L)
        check("T13 番剧能解析多线路", epUrls.isNotEmpty(), "n=${epUrls.size}")
        val epHost = epUrls.first().substringAfter("://").substringBefore("/")
        check("T13 番剧官方 CDN 优先", epHost.startsWith("upos-"), epHost)
    } catch (e: Exception) {
        check("T13 多线路", false, "EX=${e.message}")
    }
    println("=== 通过 $pass 失败 $fail ===")
    if (fail > 0) kotlin.system.exitProcess(1)
}
