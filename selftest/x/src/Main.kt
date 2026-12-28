import com.example.pachong.data.XApi
import com.example.pachong.data.XMedia
import com.example.pachong.data.XItem
import java.io.File

/** X 推文解析自测：离线 fixture（真实抓取的 fxtwitter / vxtwitter JSON），不依赖网络与设备 */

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

fun main(args: Array<String>) {
    val dir = File(args.getOrNull(0) ?: "fixtures")

    // ---------- 链接提取 ----------
    val text = """
        看这个 https://x.com/medalist_PR/status/2135661712451719216?s=20
        还有 https://twitter.com/CTVJLaidlaw/status/1600649710662213632
        https://mobile.twitter.com/jack/statuses/20
        https://fxtwitter.com/user/status/12345678901234567
        https://x.com/i/web/status/99999999999999999
        重复一次 https://x.com/medalist_PR/status/2135661712451719216
    """.trimIndent()
    val ids = XApi.extractStatusIds(text)
    check(
        "提取 x/twitter/镜像/复数 status/移动端/i-web 链接并去重保序",
        ids == listOf(
            "2135661712451719216",
            "1600649710662213632",
            "20",
            "12345678901234567",
            "99999999999999999"
        ),
        ids.toString()
    )
    check("纯数字推文 ID", XApi.extractStatusIds("2135661712451719216") == listOf("2135661712451719216"))
    check("非链接文本不误识别", XApi.extractStatusIds("hello 123 https://example.com/a/status/12345678901234567").isEmpty())

    // ---------- 单视频：medalist_PR ----------
    val fxMedalist = File(dir, "fx_medalist.json").readText()
    val r1 = XApi.parseFxTweet("2135661712451719216", fxMedalist)
    val m = r1.item
    check("单视频解析成功", m != null, r1.error)
    if (m != null) {
        check("推文 ID", m.id == "2135661712451719216", m.id)
        check("作者 screen_name", m.author == "medalist_PR", m.author)
        check("标题清理 t.co 且非空", m.title.isNotEmpty() && !m.title.contains("https://t.co/"), m.title.take(24))
        check("媒体数量 1 且为视频", m.media.size == 1 && m.media[0].type == "video" && m.isSingleVideo)
        val v = m.media[0]
        check("视频尺寸 1920x1080", v.width == 1920 && v.height == 1080, "${v.width}x${v.height}")
        check("时长 96.096s", kotlin.math.abs(v.duration - 96.096) < 0.001, v.duration.toString())
        check("封面地址 pbs.twimg.com", m.coverUrl.startsWith("https://pbs.twimg.com/"), m.coverUrl.take(50))
        val labels = v.qualities.map { it.label }
        val expected = listOf("1080P · 10.4 Mbps", "720P · 2.2 Mbps", "360P · 0.8 Mbps", "270P · 0.3 Mbps")
        check("4 档清晰度按高到低排序", labels == expected, labels.toString())
        check("全部档位为 MP4 且地址独立", v.qualities.all { it.url.contains(".mp4") } && v.qualities.map { it.url }.toSet().size == 4)
        check("bestUrl = 最高档", v.bestUrl == v.qualities.first().url)
        check("summary = 1 段视频", m.summary == "1 段视频", m.summary)
    }

    // ---------- 多视频 ----------
    val fxMulti = File(dir, "fx_multi.json").readText()
    val r2 = XApi.parseFxTweet("1600649710662213632", fxMulti)
    val multi = r2.item
    check("多视频解析成功", multi != null, r2.error)
    if (multi != null) {
        check("识别 2 段视频且非单视频", multi.media.size == 2 && multi.videos.size == 2 && !multi.isSingleVideo)
        check("每段各 3 档清晰度", multi.videos.all { it.qualities.size == 3 }, multi.videos.map { it.qualities.size }.toString())
        check("每段 720x1280", multi.videos.all { it.width == 720 && it.height == 1280 })
        check("summary = 2 段视频", multi.summary == "2 段视频", multi.summary)
        check("两段视频时长不同", multi.videos[0].duration > 100 && multi.videos[1].duration > 90)
    }

    // ---------- 混合媒体（转推） ----------
    val fxMixed = File(dir, "fx_mixed.json").readText()
    val r3 = XApi.parseFxTweet("1623739803874349067", fxMixed)
    val mixed = r3.item
    check("混合媒体解析成功（ID 取接口返回的转推源）", mixed != null && mixed.id == "1623274856664948736", r3.error)
    if (mixed != null) {
        check("1 视频 + 2 图片", mixed.videos.size == 1 && mixed.photos.size == 2 && mixed.media.size == 3)
        check("视频 3 档清晰度", mixed.videos[0].qualities.size == 3)
        check("图片带原图地址", mixed.photos.all { it.url.contains("pbs.twimg.com/media/") && it.qualities.isEmpty() })
        check("summary = 1 段视频 + 2 张图片", mixed.summary == "1 段视频 + 2 张图片", mixed.summary)
        check("封面优先视频缩略图", mixed.coverUrl.contains("video_thumb"), mixed.coverUrl.take(60))
        check("非单视频", !mixed.isSingleVideo)
    }

    // ---------- 纯文字推文 ----------
    val fxText = File(dir, "fx_text.json").readText()
    val r4 = XApi.parseFxTweet("20", fxText)
    check("纯文字推文给出可读错误且无 item", r4.item == null && r4.error.contains("没有可下载"), r4.error)

    // ---------- vxtwitter 备用接口 ----------
    val vx = File(dir, "vx_medalist.json").readText()
    val r5 = XApi.parseVxTweet("2135661712451719216", vx)
    val vm = r5.item
    check("备用接口解析成功", vm != null, r5.error)
    if (vm != null) {
        check("备用接口作者/标题", vm.author == "medalist_PR" && vm.title.contains("メダリスト"), vm.author)
        check("备用接口单视频 1080P 单档", vm.media.size == 1 && vm.media[0].qualities.size == 1 &&
            vm.media[0].qualities[0].label == "1080P" && vm.media[0].qualities[0].width == 1920 &&
            vm.media[0].qualities[0].height == 1080, vm.media[0].qualities.map { it.label }.toString())
        check("备用接口时长 96.096s", kotlin.math.abs(vm.media[0].duration - 96.096) < 0.001)
    }

    // ---------- GIF（内联样例） ----------
    val gifJson = """
        {"code":200,"tweet":{"id":"1111111111111111111","text":"gif test","author":{"screen_name":"tester","name":"Tester"},
        "media":{"all":[{"type":"gif","url":"https://video.twimg.com/tweet_video/abc.mp4","thumbnail_url":"https://pbs.twimg.com/tweet_video_thumb/abc.jpg",
        "width":480,"height":270,"duration":2.5,"variants":[{"content_type":"video/mp4","bitrate":500000,"url":"https://video.twimg.com/tweet_video/abc.mp4"}]}]}}}
    """.trimIndent()
    val rg = XApi.parseFxTweet("1111111111111111111", gifJson)
    val gm = rg.item
    check("GIF 解析成功", gm != null && gm.media[0].isGif && gm.media[0].isVideo, rg.error)
    if (gm != null) {
        check("GIF 单档标签 GIF", gm.media[0].qualities.size == 1 && gm.media[0].qualities[0].label == "GIF")
        check("summary = GIF", gm.summary == "GIF", gm.summary)
    }

    // ---------- 异常输入 ----------
    val bad = XApi.parseFxTweet("1", "not json")
    check("非法 JSON 不崩溃", bad.item == null && bad.error.isNotEmpty(), bad.error)
    val empty = XApi.parseFxTweet("1", "{}")
    check("空对象不崩溃", empty.item == null && empty.error.isNotEmpty(), empty.error)
    val err404 = XApi.parseFxTweet("1", """{"code":404,"message":"NOT_FOUND"}""")
    check("404 错误文案可读", err404.item == null && err404.error.contains("不存在"), err404.error)
    val vxBad = XApi.parseVxTweet("1", "{}")
    check("备用接口空对象不崩溃", vxBad.item == null && vxBad.error.isNotEmpty(), vxBad.error)

    println("RESULT pass=$pass fail=$fail")
    kotlin.system.exitProcess(if (fail == 0) 0 else 1)
}