package com.example.pachong.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.net.HttpURLConnection

/** B站视频条目 */
data class VideoItem(
    val title: String,
    val coverUrl: String,
    val bvid: String,
    val upName: String = "",
    val viewCount: Long = 0L,
    val danmakuCount: Long = 0L,
    val epId: Long = 0L,
    val episodes: List<Episode> = emptyList(),
    val pages: List<VideoPage> = emptyList()
)

/** 普通视频的分P */
data class VideoPage(val page: Int, val cid: Long, val part: String)

/** 番剧单集 */
data class Episode(val epId: Long, val title: String, val bvid: String)

/** DASH 流：番剧/高清晰度需要视频流与音频流分开下载再合并；含多组备用地址 */
data class DashStreams(
    val videoUrls: List<String>,
    val audioUrls: List<String>,
    val qn: Int,
    val width: Int,
    val height: Int
) {
    val videoUrl: String get() = videoUrls.firstOrNull().orEmpty()
    val audioUrl: String get() = audioUrls.firstOrNull().orEmpty()
}

/** 清晰度选项 */
data class QualityOption(val qn: Int, val desc: String)

/** 抖音清晰度档位（play_addr 地址自带签名，可直接下载/播放） */
data class DouyinQuality(val label: String, val url: String)

/** 抖音图文作品的单张图片；实况图的 videoUrl 为对应短视频，普通图留空 */
data class DouyinImage(
    val url: String,
    val videoUrl: String = "",
    val width: Int = 0,
    val height: Int = 0
)

/** 抖音作品：普通视频或图文作品（images 非空） */
data class DouyinItem(
    val awemeId: String,
    val title: String,
    val coverUrl: String = "",
    val playUrl: String = "",
    val author: String = "",
    /** 默认清晰度标签，如「1080P H.264」；图文为「图文 N 张 · 含 M 段实况」 */
    val quality: String = "",
    /** 全部清晰度，按分辨率从高到低；图文为空 */
    val qualities: List<DouyinQuality> = emptyList(),
    /** 图文作品的图片列表；普通视频为空 */
    val images: List<DouyinImage> = emptyList()
) {
    val isSlides: Boolean get() = images.isNotEmpty()
    val hasLiveImages: Boolean get() = images.any { it.videoUrl.isNotEmpty() }
    val liveCount: Int get() = images.count { it.videoUrl.isNotEmpty() }
}

/** 下载任务（含 Compose 可观察状态） */
class DownloadTask(
    val url: String,
    val title: String,
    val isBili: Boolean = false,
    val bvid: String = "",
    val cid: Long = 0L,
    val epId: Long = 0L,
    val qn: Int = 0,
    /** 抖音作品 ID（图文任务用于生成固定 key） */
    val awemeId: String = "",
    /** 是否为抖音图文作品（多文件，保存到单独文件夹） */
    val isSlides: Boolean = false,
    /** 图文任务的图片列表（重试时使用） */
    var dyImages: List<DouyinImage> = emptyList()
) {
    /** 任务唯一标识：B站按视频+分P+清晰度，抖音图文按作品 ID，普通抖音视频沿用地址 */
    val key: String = when {
        isBili -> "bili:$bvid:$cid:$epId:$qn"
        isSlides -> "dy:slides:$awemeId"
        else -> url
    }

    var totalBytes by mutableStateOf(0L)
    var downloadedBytes by mutableStateOf(0L)
    var status by mutableStateOf("pending")
    var errorMsg by mutableStateOf("")
    /** 完成后的附加说明（例如合并失败已回退），不算错误 */
    var note by mutableStateOf("")
    var outputPath by mutableStateOf("")
    /** 保存到相册/自定义文件夹后的 Uri；为空表示就是本地文件路径 */
    var outputUri by mutableStateOf("")
    var localFile by mutableStateOf<File?>(null)

    /** 图文任务交付后的全部文件 Uri（用于查看与删除时逐个清理） */
    val outputUris: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    // ==== 运行时状态，不参与 Compose 观察 ====

    /** 每次开始下载自增，旧线程凭此判断自己是否已过期 */
    @Volatile
    internal var generation: Int = 0

    /** 当前可用的播放地址（B站签名地址会过期，恢复时重新解析） */
    @Volatile
    internal var currentUrl: String = url

    /** 本地文件路径，下载开始前确定，便于删除与恢复 */
    @Volatile
    internal var filePath: String = ""

    /** 是否在等待并发槽位 */
    @Volatile
    internal var queued: Boolean = false

    /** 已确认连续的字节数，断点续传以它为准（分段下载时可能小于已写入总量） */
    @Volatile
    internal var safeBytes: Long = -1L

    /** 当前任务持有的连接，暂停/删除时统一断开 */
    internal val conns: MutableList<HttpURLConnection> =
        java.util.Collections.synchronizedList(mutableListOf())
}
