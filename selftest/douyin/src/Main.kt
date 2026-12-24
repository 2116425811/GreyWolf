import com.example.pachong.data.DouyinApi
import org.json.JSONObject
import java.io.File

/** 抖音 detail 解析自测：离线 fixture，不依赖网络与设备 */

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
    val raw = File(dir, "aweme_detail.json").readText()
    val detail = JSONObject(raw).optJSONObject("aweme_detail")!!
    val video = detail.optJSONObject("video")!!
    val expectedPlay = video.optJSONObject("play_addr")!!.optJSONArray("url_list")!!.optString(0, "")

    val r = DouyinApi.parseAwemeDetail("7687587010736158186", raw)
    val item = r.item
    check("detail 解析成功", item != null, r.error)
    if (item != null) {
        check("标题=desc", item.title == "最炽热的那颗心✌️ #敢不敢手势舞挑战#活人感一夏", item.title)
        check("作者昵称", item.author == "李沛恩", item.author)
        check("封面地址", item.coverUrl.startsWith("https://"), item.coverUrl.take(40))
        val labels = item.qualities.map { it.label }
        val expectedLabels = listOf(
            "4K HEVC", "2K HEVC", "1080P H.264", "1080P HEVC",
            "720P H.264", "720P HEVC", "540P H.264", "540P HEVC"
        )
        check("15 档去重为 8 档且按分辨率排序", labels == expectedLabels, labels.toString())
        check("默认档 1080P H.264", item.quality == "1080P H.264", item.quality)
        check("默认地址=play_addr 首地址", item.playUrl == expectedPlay && expectedPlay.isNotEmpty())
        check(
            "档位地址都非空且互不相同",
            item.qualities.all { it.url.startsWith("https://") } &&
                item.qualities.map { it.url }.toSet().size == item.qualities.size
        )
        val q4k = item.qualities.firstOrNull { it.label == "4K HEVC" }
        val q2k = item.qualities.firstOrNull { it.label == "2K HEVC" }
        check(
            "4K / 2K 地址独立于默认地址",
            q4k != null && q2k != null && q4k.url != item.playUrl && q2k.url != item.playUrl && q4k.url != q2k.url
        )
    }

    // 未过审 / 已下架（用户那条 v.douyin.com/uq63XIIOoW4 就是此原因）
    val filtered =
        """{"aweme_detail":null,"filter_detail":{"aweme_id":"7703570153082749504","filter_reason":"status_audit_not_pass","filtered_reason":"status_audit_not_pass"}}"""
    val f = DouyinApi.parseAwemeDetail("7703570153082749504", filtered)
    check("filter_detail 给出可读原因", f.item == null && f.error.contains("未通过审核"), f.error)

    // 图文：/note 页面 SSR 流式数据（camelCase，字段与真实抓取一致）
    val ssr = File(dir, "aweme_note_ssr.json").readText()
    val n = DouyinApi.parseAwemeDetail("7722354685421003647", ssr)
    val ni = n.item
    check("图文 SSR 解析成功", ni != null, n.error)
    if (ni != null) {
        check("识别为图文", ni.isSlides && ni.images.size == 2 && ni.hasLiveImages && ni.liveCount == 1)
        check("图文标题=desc", ni.title.startsWith("宝宝们原视频"), ni.title.take(20))
        check("图文作者 authorInfo.nickname", ni.author == "小埋", ni.author)
        check("图文不把背景音乐当视频", ni.playUrl.isEmpty() && ni.qualities.isEmpty())
        check(
            "图文优先无水印 jpeg 而非 webp",
            ni.images[0].url.endsWith(".jpeg?x-expires=1") && ni.images[0].url.contains("aweme-images"),
            ni.images[0].url.take(80)
        )
        check(
            "实况视频地址",
            ni.images[1].videoUrl == "https://v3-web.douyinvod.com/abc/live.mp4?a=1",
            ni.images[1].videoUrl
        )
        check("封面=首图", ni.coverUrl == ni.images[0].url)
        check(
            "图文尺寸、数量与标签",
            ni.images[0].width == 1320 && ni.images[0].height == 1006 && ni.quality == "图文 2 张 · 含 1 段实况",
            ni.quality
        )
    }

    // 图文：aweme/detail 接口结构（snake_case）
    val apiNote = File(dir, "aweme_note_api.json").readText()
    val n2 = DouyinApi.parseAwemeDetail("7722354685421003647", apiNote)
    val ni2 = n2.item
    check("图文接口结构解析成功", ni2 != null && ni2.isSlides && ni2.images.size == 2, n2.error)
    if (ni2 != null) {
        check(
            "接口结构取无水印 jpeg 原图",
            ni2.images[0].url.endsWith(".jpeg") && !ni2.images[0].url.contains("water"),
            ni2.images[0].url
        )
        check("接口结构实况地址", ni2.images[1].videoUrl == "https://v3-web.douyinvod.com/def/live.mp4", ni2.images[1].videoUrl)
    }

    // 图文但没有图片地址
    val imgEmpty = """{"aweme_detail":{"desc":"图文","images":[{},{}],"video":null}}"""
    val g = DouyinApi.parseAwemeDetail("1", imgEmpty)
    check("图文缺图片地址给出原因", g.item == null && g.error.contains("图片地址"), g.error)

    // 坏输入
    check("非法 JSON 不崩溃", DouyinApi.parseAwemeDetail("1", "<html>").let { it.item == null && it.error.isNotEmpty() })
    check("空对象给出原因", DouyinApi.parseAwemeDetail("1", "{}").let { it.item == null && it.error.isNotEmpty() })

    // 链接提取
    val short = DouyinApi.extractAwemeIds("https://v.douyin.com/Vll5sFRZqaE/")
    check("提取短链", short == listOf("short:Vll5sFRZqaE"), short.toString())
    check("提取 video id", DouyinApi.extractAwemeIds("https://www.douyin.com/video/7687587010736158186") == listOf("7687587010736158186"))
    check("提取 modal_id", DouyinApi.extractAwemeIds("https://www.douyin.com/jingxuan?modal_id=123").contains("123"))
    check("提取 note id", DouyinApi.extractAwemeIds("https://www.douyin.com/note/456").contains("456"))
    check("去重保序", DouyinApi.extractAwemeIds("7687587010736158186 https://www.douyin.com/video/7687587010736158186").size == 1)
    check("一条文本多个短链", DouyinApi.extractAwemeIds("https://v.douyin.com/abc/ 看看 https://v.douyin.com/def/").size == 2)

    println("\n结果：$pass 通过, $fail 失败")
    if (fail > 0) kotlin.system.exitProcess(1)
}