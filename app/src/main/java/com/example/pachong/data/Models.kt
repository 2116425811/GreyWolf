package com.example.pachong.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** B站视频条目 */
data class VideoItem(
    val title: String,
    val coverUrl: String,
    val bvid: String,
    val upName: String = "",
    val viewCount: Long = 0L,
    val danmakuCount: Long = 0L,
    val epId: Long = 0L,
    val episodes: List<Episode> = emptyList()
)

/** 番剧单集 */
data class Episode(val epId: Long, val title: String, val bvid: String)

/** 清晰度选项 */
data class QualityOption(val qn: Int, val desc: String)

/** 抖音无水印视频条目 */
data class DouyinItem(
    val awemeId: String,
    val title: String,
    val coverUrl: String = "",
    val playUrl: String,
    val author: String = ""
)

/** 下载任务（含 Compose 可观察状态） */
class DownloadTask(
    val url: String,
    val title: String
) {
    var totalBytes by mutableStateOf(0L)
    var downloadedBytes by mutableStateOf(0L)
    var status by mutableStateOf("pending")
    var errorMsg by mutableStateOf("")
    var outputPath by mutableStateOf("")
    var localFile by mutableStateOf<java.io.File?>(null)
}
