package com.example.pachong.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.pachong.data.BiliApi
import com.example.pachong.data.DashStreams
import com.example.pachong.data.DouyinApi
import com.example.pachong.data.DouyinImage
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** 桌面端下载任务（Compose 可观察状态） */
class DlTask(
    val key: String,
    val title: String,
    val isBili: Boolean,
    val bvid: String = "",
    val cid: Long = 0L,
    val epId: Long = 0L,
    val qn: Int = 0,
    val dyUrl: String = "",
    val dyQuality: String = "",
    val dyAwemeId: String = "",
    /** 非空表示这是抖音图文任务，按图片列表批量下载到单独文件夹 */
    val dyImages: List<DouyinImage> = emptyList()
) {
    val isSlides: Boolean get() = dyImages.isNotEmpty()
    /** pending / downloading / merging / done / error */
    var status by mutableStateOf("pending")
    var totalBytes by mutableStateOf(0L)
    var downloadedBytes by mutableStateOf(0L)
    var speedBps by mutableStateOf(0L)
    var errorMsg by mutableStateOf("")
    /** 完成后的附加说明（例如合并失败已回退），不算错误 */
    var note by mutableStateOf("")
    var outputPath by mutableStateOf("")

    @Volatile
    internal var cancelFlag: Boolean = false

    @Volatile
    internal var currentConn: HttpURLConnection? = null
}

/**
 * 桌面端下载引擎：
 * - B站：与 Android 端同样的策略——MP4 能直接给的档位走 MP4，1080P 及以上走 DASH（视频流 + 音频流，再用 ffmpeg 无损合并）
 * - 抖音：带 Referer/UA 直接下载解析出的无水印地址
 * 文件先写缓存目录的 .part，完整后再移动到下载目录，避免半截文件混进保存目录。
 */
object DownloadEngine {
    val tasks = mutableStateListOf<DlTask>()

    private val pool = Executors.newFixedThreadPool(3) { r ->
        Thread(r, "dl-worker").apply { isDaemon = true }
    }

    private const val BUF = 64 * 1024

    // ==================== 入口 ====================

    fun startBili(bvid: String, cid: Long, epId: Long, qn: Int, title: String, sessdata: String?) {
        val key = "bili:$bvid:$cid:$epId:$qn"
        val task = tasks.firstOrNull { it.key == key }
            ?: DlTask(key, title, true, bvid = bvid, cid = cid, epId = epId, qn = qn).also { tasks.add(0, it) }
        if (task.status == "downloading" || task.status == "merging" || task.status == "done") return
        reset(task)
        pool.submit { runBili(task, sessdata) }
    }

    fun startDouyin(url: String, title: String, quality: String, awemeId: String) {
        val key = "dy:$url"
        val task = tasks.firstOrNull { it.key == key }
            ?: DlTask(key, title, false, dyUrl = url, dyQuality = quality, dyAwemeId = awemeId).also { tasks.add(0, it) }
        if (task.status == "downloading" || task.status == "merging" || task.status == "done") return
        reset(task)
        pool.submit { runDouyin(task) }
    }

    /** 图文作品：所有图片（含实况视频）保存到下载目录下以标题命名的文件夹 */
    fun startDouyinSlides(title: String, awemeId: String, images: List<DouyinImage>) {
        if (images.isEmpty()) return
        val key = "dy:slides:$awemeId"
        val task = tasks.firstOrNull { it.key == key }
            ?: DlTask(
                key, title, false,
                dyQuality = "图文 ${images.size} 张" + if (images.any { it.videoUrl.isNotEmpty() }) " · 含实况" else "",
                dyAwemeId = awemeId,
                dyImages = images
            ).also { tasks.add(0, it) }
        if (task.status == "downloading" || task.status == "merging" || task.status == "done") return
        reset(task)
        pool.submit { runDouyinSlides(task) }
    }

    fun retry(task: DlTask, sessdata: String?) {
        if (task.isBili) startBili(task.bvid, task.cid, task.epId, task.qn, task.title, sessdata)
        else if (task.isSlides) startDouyinSlides(task.title, task.dyAwemeId, task.dyImages)
        else startDouyin(task.dyUrl, task.title, task.dyQuality, task.dyAwemeId)
    }

    /** 取消进行中的任务：立即从列表移除，后台线程负责删掉临时文件 */
    fun cancel(task: DlTask) {
        task.cancelFlag = true
        runCatching { task.currentConn?.disconnect() }
        tasks.remove(task)
    }

    fun remove(task: DlTask, deleteFile: Boolean) {
        if (deleteFile && task.outputPath.isNotEmpty()) runCatching {
            val f = File(task.outputPath)
            if (task.isSlides) f.deleteRecursively() else f.delete()
        }
        tasks.remove(task)
    }

    private fun reset(task: DlTask) {
        task.cancelFlag = false
        task.status = "pending"
        task.totalBytes = 0L
        task.downloadedBytes = 0L
        task.speedBps = 0L
        task.errorMsg = ""
        task.note = ""
        task.outputPath = ""
    }

    // ==================== B站 ====================

    private fun biliHeaders(sessdata: String?): Map<String, String> = buildMap {
        put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
        put("Referer", "https://www.bilibili.com/")
        if (sessdata != null) put("Cookie", "SESSDATA=$sessdata")
    }

    private fun runBili(task: DlTask, sessdata: String?) {
        try {
            task.status = "downloading"
            task.errorMsg = ""
            task.speedBps = 0L
            var qnForMp4 = task.qn
            if (task.qn >= 80) {
                // MP4 单文件能直接给的档位优先走 MP4（不用合并、最稳）
                val cap = runCatching { BiliApi.mp4QualityCap(task.bvid, task.cid, task.epId, sessdata) }.getOrDefault(0)
                if (task.qn > cap) {
                    val dash = runCatching { BiliApi.resolveDash(task.bvid, task.cid, task.epId, sessdata, task.qn) }.getOrNull()
                    if (dash != null && dash.qn > cap) {
                        val done = runDash(task, dash, sessdata)
                        if (done || task.cancelFlag) return
                        // DASH 走不通（没装 ffmpeg / 合并失败 / 流下载失败），回退 MP4 并在备注里说明
                        if (task.note.isEmpty()) task.note = "DASH 下载失败，已回退 MP4"
                        task.errorMsg = ""
                        task.status = "downloading"
                        task.totalBytes = 0L
                        task.downloadedBytes = 0L
                        task.speedBps = 0L
                    }
                    if (cap >= 16) qnForMp4 = minOf(task.qn, cap)
                }
            }
            runMp4(task, qnForMp4, sessdata)
        } catch (t: Throwable) {
            if (task.cancelFlag) return
            task.status = "error"
            task.errorMsg = t.message ?: t.javaClass.simpleName
            task.speedBps = 0L
        }
    }

    private fun runMp4(task: DlTask, qn: Int, sessdata: String?) {
        val urls = BiliApi.resolvePlayUrls(task.bvid, task.cid, qn, sessdata, task.epId)
        val tmp = File(AppPaths.cacheDir, "mp4_${md5(task.key)}.part").also { it.delete() }
        try {
            downloadStream(urls, biliHeaders(sessdata), tmp, task, 0L)
        } catch (e: Exception) {
            tmp.delete()
            if (task.cancelFlag) return
            throw e
        }
        if (task.cancelFlag) {
            tmp.delete()
            return
        }
        val dest = uniqueFile("${sanitizeFileName(task.title)}_${qnLabel(qn)}")
        moveFile(tmp, dest)
        finish(task, dest)
    }

    /** @return true 表示任务已到终态（完成或已取消），调用方直接返回；false 表示需要回退 MP4 */
    private fun runDash(task: DlTask, dash: DashStreams, sessdata: String?): Boolean {
        val tag = md5(task.key).take(12)
        val vFile = File(AppPaths.cacheDir, "dash_${tag}_v.m4s")
        val aFile = File(AppPaths.cacheDir, "dash_${tag}_a.m4s")
        val outFile = File(AppPaths.cacheDir, "dash_${tag}_out.mp4")

        fun cleanup() {
            vFile.delete(); aFile.delete(); outFile.delete()
        }
        cleanup()

        val headers = biliHeaders(sessdata)
        try {
            // 1) 视频流
            downloadStream(dash.videoUrls, headers, vFile, task, 0L)
            if (task.cancelFlag) {
                cleanup(); return true
            }
            // 2) 音频流
            val hasAudio = dash.audioUrls.isNotEmpty()
            if (hasAudio) {
                downloadStream(dash.audioUrls, headers, aFile, task, vFile.length())
            }
            if (task.cancelFlag) {
                cleanup(); return true
            }
            // 3) ffmpeg 无损合并
            val ffmpeg = Ffmpeg.path
            if (ffmpeg == null) {
                task.note = "未找到 ffmpeg，无法合并 1080P 及以上的 DASH 音视频，已回退 MP4"
                cleanup(); return false
            }
            task.status = "merging"
            task.speedBps = 0L
            val (ok, log) = Ffmpeg.merge(vFile, if (hasAudio) aFile else null, outFile, ffmpeg)
            if (!ok) {
                task.note = "ffmpeg 合并失败（${log.take(80)}），已回退 MP4"
                cleanup(); return false
            }
            val dest = uniqueFile("${sanitizeFileName(task.title)}_${qnLabel(dash.qn)}")
            moveFile(outFile, dest)
            cleanup()
            finish(task, dest)
            return true
        } catch (e: Exception) {
            cleanup()
            if (task.cancelFlag) return true
            task.note = "DASH 流下载失败（${e.message}），已回退 MP4"
            return false
        }
    }

    private fun finish(task: DlTask, dest: File) {
        task.outputPath = dest.absolutePath
        task.totalBytes = dest.length()
        task.downloadedBytes = dest.length()
        task.speedBps = 0L
        task.status = "done"
    }

    // ==================== 抖音 ====================

    private fun runDouyin(task: DlTask) {
        val tmp = File(AppPaths.cacheDir, "dy_${md5(task.key)}.part").also { it.delete() }
        try {
            task.status = "downloading"
            task.errorMsg = ""
            task.speedBps = 0L
            val headers = mapOf(
                "User-Agent" to DouyinApi.DESKTOP_UA,
                "Referer" to "https://www.douyin.com/"
            )
            downloadStream(listOf(task.dyUrl), headers, tmp, task, 0L)
            if (task.cancelFlag) {
                tmp.delete()
                return
            }
            val qPart = task.dyQuality.replace(" ", "_").ifEmpty { "原画" }
            val dest = uniqueFile("${sanitizeFileName(task.title)}_$qPart")
            moveFile(tmp, dest)
            finish(task, dest)
        } catch (t: Throwable) {
            tmp.delete()
            if (task.cancelFlag) return
            task.status = "error"
            task.errorMsg = t.message ?: t.javaClass.simpleName
            task.speedBps = 0L
        }
    }

    /** 抖音图文：逐张下载图片到「下载目录/<标题>/01.jpg…」，实况图另存「01_实况.mp4」；全部写完后才算完成 */
    private fun runDouyinSlides(task: DlTask) {
        val headers = mapOf(
            "User-Agent" to DouyinApi.DESKTOP_UA,
            "Referer" to "https://www.douyin.com/"
        )
        val tmp = File(AppPaths.cacheDir, "dy_${md5(task.key)}.part").also { it.delete() }
        var dir: File? = null
        try {
            task.status = "downloading"
            task.errorMsg = ""
            task.totalBytes = 0L
            task.downloadedBytes = 0L
            task.speedBps = 0L
            // 先 HEAD 探测各文件大小，多文件进度条才不会先到 100% 再往回跳
            val allUrls = task.dyImages.flatMap { img ->
                listOf(img.url) + listOfNotNull(img.videoUrl.takeIf { it.isNotEmpty() })
            }
            val probed = allUrls.sumOf { probeSize(it, headers) }
            if (probed > 0) task.totalBytes = probed

            val baseName = sanitizeFileName(task.title).ifEmpty { "抖音图文_${task.dyAwemeId}" }
            dir = uniqueDir(baseName)
            if (!dir.mkdirs() && !dir.isDirectory) throw IOException("无法创建保存文件夹：${dir.absolutePath}")

            var doneBytes = 0L
            for ((i, img) in task.dyImages.withIndex()) {
                if (task.cancelFlag) throw InterruptedIOException("已取消")
                tmp.delete()
                downloadStream(listOf(img.url), headers, tmp, task, doneBytes)
                if (task.cancelFlag) throw InterruptedIOException("已取消")
                val imgFile = File(dir, "%02d.%s".format(i + 1, imageExt(tmp)))
                moveFile(tmp, imgFile)
                doneBytes += imgFile.length()

                if (img.videoUrl.isNotEmpty()) {
                    tmp.delete()
                    downloadStream(listOf(img.videoUrl), headers, tmp, task, doneBytes)
                    if (task.cancelFlag) throw InterruptedIOException("已取消")
                    val vFile = File(dir, "%02d_实况.mp4".format(i + 1))
                    moveFile(tmp, vFile)
                    doneBytes += vFile.length()
                }
                task.downloadedBytes = doneBytes
            }

            val files = dir.listFiles()?.filter { it.isFile }.orEmpty()
            if (files.isEmpty()) throw IOException("没有下载到任何文件")
            val total = files.sumOf { it.length() }
            task.outputPath = dir.absolutePath
            task.totalBytes = total
            task.downloadedBytes = total
            task.speedBps = 0L
            task.status = "done"
        } catch (t: Throwable) {
            tmp.delete()
            if (dir != null) runCatching { dir.deleteRecursively() }
            if (task.cancelFlag) return
            task.status = "error"
            task.errorMsg = t.message ?: t.javaClass.simpleName
            task.speedBps = 0L
        }
    }

    // ==================== 底层 HTTP ====================

    /**
     * 依次尝试候选地址下载到 dest（每个地址都从 0 开始重写）。
     * progressBase：本段已完成的字节数（DASH 音频段续接视频段进度）。
     */
    private fun downloadStream(
        urls: List<String>,
        headers: Map<String, String>,
        dest: File,
        task: DlTask,
        progressBase: Long
    ) {
        var lastErr = "没有可用的下载地址"
        for (url in urls) {
            if (task.cancelFlag) throw InterruptedIOException("已取消")
            if (url.isBlank()) continue
            var conn: HttpURLConnection? = null
            try {
                dest.delete()
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                task.currentConn = conn
                val code = conn.responseCode
                if (code != 200 && code != 206) {
                    lastErr = "HTTP $code"
                    conn.disconnect()
                    task.currentConn = null
                    continue
                }
                val len = conn.contentLengthLong
                if (len > 0) task.totalBytes = maxOf(task.totalBytes, progressBase + len)
                task.downloadedBytes = progressBase
                conn.inputStream.use { input ->
                    FileOutputStream(dest).use { out -> copyLoop(input, out, task, progressBase) }
                }
                task.currentConn = null
                conn.disconnect()
                return
            } catch (e: Exception) {
                task.currentConn = null
                runCatching { conn?.disconnect() }
                if (task.cancelFlag) throw InterruptedIOException("已取消")
                lastErr = e.message ?: e.javaClass.simpleName
            }
        }
        throw IOException(lastErr)
    }

    private fun copyLoop(input: InputStream, out: OutputStream, task: DlTask, progressBase: Long) {
        val buf = ByteArray(BUF)
        var lastTick = System.currentTimeMillis()
        var lastBytes = progressBase
        while (true) {
            if (task.cancelFlag) throw InterruptedIOException("已取消")
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            task.downloadedBytes += n
            val now = System.currentTimeMillis()
            if (now - lastTick >= 500) {
                val dt = (now - lastTick) / 1000.0
                task.speedBps = ((task.downloadedBytes - lastBytes) / dt).toLong().coerceAtLeast(0)
                lastTick = now
                lastBytes = task.downloadedBytes
            }
        }
        task.speedBps = 0L
    }

    // ==================== 文件工具 ====================

    /** HEAD 探测文件大小，失败返回 0（仅用于提示进度，不影响下载） */
    private fun probeSize(url: String, headers: Map<String, String>): Long {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 8000
                readTimeout = 8000
                instanceFollowRedirects = true
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            if (conn.responseCode in 200..299) conn.contentLengthLong.coerceAtLeast(0L) else 0L
        } catch (_: Throwable) {
            0L
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /** 按文件头识别图片/视频真实扩展名，避免把 webp 存成 .jpg、把 mp4 存成 .jpg */
    private fun imageExt(file: File): String {
        val head = ByteArray(12)
        val n = runCatching { file.inputStream().use { it.read(head) } }.getOrDefault(0)
        if (n >= 12 && String(head, 4, 4, Charsets.US_ASCII) == "ftyp") return "mp4"
        if (n >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte()) return "jpg"
        if (n >= 8 && head[0] == 0x89.toByte() && head[1] == 0x50.toByte() && head[2] == 0x4E.toByte() && head[3] == 0x47.toByte()) return "png"
        if (n >= 12 && String(head, 0, 4, Charsets.US_ASCII) == "RIFF" && String(head, 8, 4, Charsets.US_ASCII) == "WEBP") return "webp"
        if (n >= 6 && String(head, 0, 6, Charsets.US_ASCII).startsWith("GIF8")) return "gif"
        return "jpg"
    }

    private fun uniqueDir(baseName: String): File {
        val dir = AppConfig.downloadDir.also { it.mkdirs() }
        val base = baseName.trim().trimEnd('.', ' ').ifEmpty { "抖音图文" }
        var f = File(dir, base)
        var i = 1
        while (f.exists()) {
            f = File(dir, "$base ($i)")
            i++
        }
        return f
    }

    private fun uniqueFile(baseName: String): File {
        val dir = AppConfig.downloadDir.also { it.mkdirs() }
        val base = baseName.trimEnd('.', ' ')
        var f = File(dir, "$base.mp4")
        var i = 1
        while (f.exists()) {
            f = File(dir, "$base ($i).mp4")
            i++
        }
        return f
    }

    private fun moveFile(src: File, dst: File) {
        if (dst.exists()) dst.delete()
        if (!src.renameTo(dst)) {
            src.copyTo(dst, overwrite = true)
            src.delete()
        }
    }

    private fun qnLabel(qn: Int): String = when (qn) {
        127 -> "8K"
        126 -> "杜比视界"
        125 -> "HDR"
        120 -> "4K"
        116 -> "1080P60"
        112 -> "1080P+"
        80 -> "1080P"
        74 -> "720P60"
        64 -> "720P"
        32 -> "480P"
        16 -> "360P"
        else -> "q$qn"
    }
}