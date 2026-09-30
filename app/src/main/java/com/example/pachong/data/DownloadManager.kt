package com.example.pachong.data

import android.content.Context
import android.provider.MediaStore
import android.webkit.CookieManager
import androidx.compose.runtime.mutableStateListOf
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** 全局下载管理：断点续传、暂停/继续/删除、完成后保存到系统相册 */
object DownloadManager {

    val tasks = mutableStateListOf<DownloadTask>()
    private var lastUpdate = 0L

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    fun start(context: Context, url: String, title: String, sessdata: String?) {
        if (tasks.any { it.url == url && it.status == "downloading" }) return
        val task = tasks.find { it.url == url } ?: DownloadTask(url, title).also { tasks.add(0, it) }
        task.status = "downloading"
        task.errorMsg = ""

        Thread {
            try {
                var downloadUrl = url
                if (url.contains("douyin")) {
                    // 抖音：先探测 /play/ 无水印地址是否可用，失败则回退 /playwm/
                    val cookies = CookieManager.getInstance().getCookie("https://www.douyin.com/")
                    val nowmUrl = url.replace("/playwm/", "/play/")
                    val testConn = (URL(nowmUrl).openConnection() as HttpURLConnection)
                    testConn.requestMethod = "GET"
                    testConn.setRequestProperty("User-Agent", MOBILE_UA)
                    testConn.setRequestProperty("Referer", "https://www.douyin.com/")
                    if (!cookies.isNullOrEmpty()) testConn.setRequestProperty("Cookie", cookies)
                    testConn.instanceFollowRedirects = true
                    testConn.connectTimeout = 8000
                    try {
                        val tc = testConn.responseCode
                        if (tc == 200 || tc == 206) downloadUrl = nowmUrl
                    } catch (_: Exception) {}
                    testConn.disconnect()
                }
                val conn = (URL(downloadUrl).openConnection() as HttpURLConnection)
                conn.requestMethod = "GET"
                val ua = if (url.contains("douyin")) MOBILE_UA else "Mozilla/5.0"
                conn.setRequestProperty("User-Agent", ua)
                val referer = if (url.contains("douyin")) "https://www.douyin.com/" else "https://www.bilibili.com"
                conn.setRequestProperty("Referer", referer)
                conn.setRequestProperty("Accept", "*/*")
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
                conn.instanceFollowRedirects = true
                if (sessdata != null) conn.setRequestProperty("Cookie", "SESSDATA=$sessdata")
                if (url.contains("douyin")) {
                    val cookies = CookieManager.getInstance().getCookie("https://www.douyin.com/")
                    if (!cookies.isNullOrEmpty()) {
                        conn.setRequestProperty("Cookie", cookies)
                    }
                }

                // 断点续传
                val startByte = task.downloadedBytes
                if (startByte > 0) conn.setRequestProperty("Range", "bytes=$startByte-")

                val code = conn.responseCode
                if (code != 200 && code != 206) {
                    throw Exception("HTTP $code: ${conn.responseMessage}")
                }
                task.totalBytes = conn.contentLengthLong + startByte
                val input = conn.inputStream

                // 保存到应用私有目录
                val dir = File(context.getExternalFilesDir(null), "Movies").apply { mkdirs() }
                val safeName = title.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(50)
                val file = File(dir, "$safeName.mp4")
                if (startByte == 0L) file.delete()

                val output = FileOutputStream(file, true) // append mode
                val buffer = ByteArray(32768)
                var bytesRead: Int
                var totalRead = startByte
                var lastUpdateTime = 0L

                while (input.read(buffer).also { bytesRead = it } != -1) {
                    if (task.status == "paused" || task.status == "deleted") break
                    output.write(buffer, 0, bytesRead)
                    totalRead += bytesRead
                    // 每 200ms 更新一次进度，避免卡顿
                    val now = System.currentTimeMillis()
                    if (now - lastUpdateTime > 200) {
                        task.downloadedBytes = totalRead
                        lastUpdateTime = now
                    }
                }
                task.downloadedBytes = totalRead
                output.close()
                input.close()

                if (task.status != "paused") {
                    task.status = "done"
                    task.localFile = file
                    task.outputPath = file.absolutePath
                    // 完成后复制到相册
                    copyToGallery(context, file, safeName)
                }
            } catch (e: Exception) {
                task.status = "error"
                task.errorMsg = e.message ?: "下载失败"
            }
        }.start()
    }

    private fun copyToGallery(context: Context, file: File, name: String) {
        try {
            val resolver = context.contentResolver
            val collection = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            val values = android.content.ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_MOVIES}/Bili")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(collection, values)!!
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
        } catch (_: Exception) {
            // 相册保存失败不影响本地文件下载成功
        }
    }

    fun pause(url: String) {
        val task = tasks.find { it.url == url } ?: return
        if (task.status == "downloading") task.status = "paused"
    }

    fun resume(context: Context, url: String, sessdata: String?) {
        val task = tasks.find { it.url == url } ?: return
        if (task.status == "paused" || task.status == "error" || task.status == "pending") {
            start(context, task.url, task.title, sessdata)
        }
    }

    fun remove(url: String) {
        val task = tasks.find { it.url == url } ?: return
        task.status = "deleted"
        task.localFile?.delete()
        tasks.remove(task)
    }
}
