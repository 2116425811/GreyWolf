package com.example.pachong.data

/** 运行测试用：地址由启动参数注入，指向本地模拟 CDN */
object BiliApi {
    fun resolvePlayUrl(
        bvid: String,
        cid: Long,
        qn: Int,
        sessdata: String?,
        epId: Long = 0L
    ): String = resolvePlayUrls(bvid, cid, qn, sessdata, epId).first()

    fun resolvePlayUrls(
        bvid: String,
        cid: Long,
        qn: Int,
        sessdata: String?,
        epId: Long = 0L
    ): List<String> {
        val good = System.getProperty("test.url") ?: "http://127.0.0.1:18090/media.bin"
        val dead = System.getProperty("test.deadurl")
        return if (dead != null) listOf(dead, good) else listOf(good)
    }

    fun mp4QualityCap(bvid: String, cid: Long, epId: Long, sessdata: String?): Int =
        (System.getProperty("test.cap") ?: "80").toInt()

    fun resolveDash(
        bvid: String,
        cid: Long,
        epId: Long,
        sessdata: String?,
        maxQn: Int
    ): DashStreams? {
        if (System.getProperty("test.dash") != "1") return null
        val v = listOfNotNull(
            System.getProperty("test.vdead"),
            System.getProperty("test.vurl") ?: "http://127.0.0.1:18090/v.m4s"
        )
        val a = listOfNotNull(
            System.getProperty("test.adead"),
            System.getProperty("test.aurl") ?: "http://127.0.0.1:18090/a.m4s"
        )
        return DashStreams(v, a, 120, 3840, 2160)
    }
}
