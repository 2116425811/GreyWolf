package com.example.pachong.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.CookieManager
import androidx.compose.runtime.mutableStateListOf
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 全局下载管理。
 *
 * B站：多段 Range 并发 + 断点续传（恢复时重新解析签名地址）+ 任务落盘。
 * 抖音：沿用原有单连接逻辑，行为不变。
 */
object DownloadManager {

    val tasks = mutableStateListOf<DownloadTask>()

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    // B站 番剧 CDN 会拒绝移动端 UA（实测 403），这里必须用桌面端 UA
    private const val BILI_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    private const val CONNECT_TIMEOUT = 10_000
    private const val READ_TIMEOUT = 30_000
    private const val BUF_SIZE = 64 * 1024
    private const val MIN_SEGMENT = 2L * 1024 * 1024L
    private const val MAX_SEGMENTS = 6
    private const val MAX_CONCURRENT = 2
    private const val PREFS_NAME = "dl_tasks"
    private const val PREFS_KEY = "tasks"

    private val main = Handler(Looper.getMainLooper())
    private val active = AtomicInteger(0)
    private val queue = ConcurrentLinkedQueue<() -> Unit>()
    private var appContext: Context? = null
    private var restored = false

    // ==================== 初始化与持久化 ====================

    /** 在 Application 或 MainActivity 启动时调用一次，用于恢复未完成任务 */
    fun init(context: Context) {
        appContext = context.applicationContext
        if (restored) return
        restored = true
        restore()
    }

    private fun ui(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post { block() }
    }

    private fun persist() = ui { writePrefs() }

    /** Activity 进入后台/销毁时同步落盘，避免进程被杀丢任务列表 */
    fun flush() {
        runCatching { writePrefs() }
    }

    private fun writePrefs() {
        val ctx = appContext ?: return
        val arr = JSONArray()
        tasks.forEach { t ->
            arr.put(
                JSONObject().apply {
                    put("key", t.key)
                    put("url", t.currentUrl)
                    put("title", t.title)
                    put("bili", t.isBili)
                    put("bvid", t.bvid)
                    put("cid", t.cid)
                    put("epId", t.epId)
                    put("qn", t.qn)
                    put("awemeId", t.awemeId)
                    put("slides", t.isSlides)
                    put("x", t.isX)
                    put("xFolder", t.isXFolder)
                    put("xTweetId", t.xTweetId)
                    put("xQuality", t.xQuality)
                    if (t.isSlides) {
                        put("images", imagesToJson(t.dyImages))
                    }
                    if (t.isXFolder) {
                        put("xMedia", xMediaToJson(t.xMedia))
                    }
                    if (t.isFolder) {
                        val uris = JSONArray()
                        t.outputUris.toList().forEach { uris.put(it) }
                        put("uris", uris)
                    }
                    put(
                        "path",
                        t.outputPath.ifEmpty {
                            t.filePath.ifEmpty { t.localFile?.absolutePath ?: "" }
                        }
                    )
                    put("total", t.totalBytes)
                    put("done", t.downloadedBytes)
                    put("safe", t.safeBytes)
                    put("status", t.status)
                    put("uri", t.outputUri)
                }
            )
        }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(PREFS_KEY, arr.toString()).commit()
    }

    private fun restore() {
        val ctx = appContext ?: return
        val raw = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREFS_KEY, null) ?: return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val path = o.optString("path")
                val isSlides = o.optBoolean("slides")
                val isX = o.optBoolean("x")
                val isXFolder = o.optBoolean("xFolder")
                val isFolder = isSlides || isXFolder
                if (!isFolder && path.isEmpty()) continue
                val t = DownloadTask(
                    url = o.optString("url"),
                    title = o.optString("title"),
                    isBili = o.optBoolean("bili"),
                    bvid = o.optString("bvid"),
                    cid = o.optLong("cid"),
                    epId = o.optLong("epId"),
                    qn = o.optInt("qn"),
                    awemeId = o.optString("awemeId"),
                    isSlides = isSlides,
                    dyImages = imagesFromJson(o.optJSONArray("images")),
                    isX = isX,
                    isXFolder = isXFolder,
                    xTweetId = o.optString("xTweetId"),
                    xQuality = o.optString("xQuality"),
                    xMedia = xMediaFromJson(o.optJSONArray("xMedia"))
                )
                if (tasks.any { it.key == t.key }) continue
                val storedStatus = o.optString("status")
                val uri = o.optString("uri")
                val stored = o.optLong("total")
                val done = o.optLong("done")

                // 多文件文件夹（抖音图文 / X 整组媒体），不能按单文件长度判断
                if (isFolder) {
                    val urisArr = o.optJSONArray("uris")
                    if (urisArr != null) {
                        for (k in 0 until urisArr.length()) {
                            val u = urisArr.optString(k, "")
                            if (u.isNotEmpty()) t.outputUris.add(u)
                        }
                    }
                    t.totalBytes = stored
                    t.downloadedBytes = done
                    val dir = if (path.isNotEmpty() && !path.startsWith("content://")) File(path) else null
                    when {
                        // 已交付到相册/自定义文件夹：暂存目录删了，按 Uri 记录恢复成已完成
                        storedStatus == "done" && uri.isNotEmpty() -> {
                            t.status = "done"
                            t.outputUri = uri
                            t.outputPath = uri
                            t.filePath = ""
                            t.localFile = null
                        }
                        storedStatus == "done" && dir != null && dir.isDirectory -> {
                            t.status = "done"
                            t.outputPath = dir.absolutePath
                            t.filePath = dir.absolutePath
                            t.localFile = dir
                        }
                        storedStatus == "done" -> {
                            t.status = "error"
                            t.errorMsg = "本地文件不存在，可重试"
                        }
                        else -> {
                            // 未完成：保留任务，继续时重新下载（暂存目录还在就复用）
                            t.status = "paused"
                            if (dir != null && dir.isDirectory) t.filePath = dir.absolutePath
                        }
                    }
                    tasks.add(t)
                    continue
                }

                val file = File(path)
                val exists = file.exists() && file.length() > 0L
                t.filePath = file.absolutePath
                val safe = o.optLong("safe")
                val size = if (exists) file.length() else 0L
                // 预分配过的文件可能比真实进度长，优先信持久化的连续水位
                val known = when {
                    safe in 1..size -> safe
                    done in 1..size -> done
                    else -> size
                }
                t.safeBytes = known
                t.totalBytes = if (stored > 0) stored else size
                t.downloadedBytes = if (uri.isNotEmpty() && stored > 0) stored else known
                when {
                    // 已交付到相册/自定义文件夹：暂存文件本来就删了，按记录恢复成已完成
                    storedStatus == "done" && uri.isNotEmpty() -> {
                        t.status = "done"
                        t.outputUri = uri
                        t.outputPath = uri
                        t.filePath = ""
                        t.localFile = null
                    }
                    // 文件被清理或从没写成：保留记录，标成失败，别让列表变空
                    !exists -> {
                        t.status = "error"
                        t.errorMsg = "本地文件不存在，可重试"
                    }
                    stored > 0 && known >= stored -> {
                        t.status = "done"
                        t.localFile = file
                        t.outputPath = file.absolutePath
                    }
                    storedStatus == "done" -> {
                        t.status = "done"
                        t.localFile = file
                        t.outputPath = file.absolutePath
                    }
                    else -> t.status = "paused"
                }
                tasks.add(t)
            }
        } catch (_: Exception) {
            // 存档损坏当作没有任务
        }
    }

    // ==================== 并发调度 ====================

    private fun enqueue(block: () -> Unit) {
        queue.add(block)
        drain()
    }

    private fun drain() {
        while (active.get() < MAX_CONCURRENT) {
            val next = queue.poll() ?: return
            active.incrementAndGet()
            Thread {
                try {
                    next()
                } catch (_: Throwable) {
                    // 任务内部已处理异常，这里只保证槽位释放
                } finally {
                    active.decrementAndGet()
                    drain()
                }
            }.apply {
                name = "dl-worker"
                isDaemon = true
            }.start()
        }
    }

    // ==================== B站下载入口 ====================

    fun startBili(
        context: Context,
        bvid: String,
        cid: Long,
        epId: Long,
        qn: Int,
        title: String,
        sessdata: String?
    ) {
        val key = "bili:$bvid:$cid:$epId:$qn"
        val task = tasks.firstOrNull { it.key == key } ?: DownloadTask(
            url = "",
            title = title,
            isBili = true,
            bvid = bvid,
            cid = cid,
            epId = epId,
            qn = qn
        ).also { tasks.add(0, it) }

        if (task.status == "downloading" || task.queued || task.status == "done") return

        task.status = "pending"
        task.errorMsg = ""
        task.queued = true
        enqueue { runBili(context.applicationContext, task, sessdata) }
        persist()
    }

    private fun runBili(context: Context, task: DownloadTask, sessdata: String?) {
        if (task.status == "paused" || task.status == "deleted") {
            task.queued = false
            return
        }

        val gen = task.generation + 1
        task.generation = gen
        task.queued = false

        try {
            ui {
                if (task.generation == gen) {
                    task.status = "downloading"
                    task.errorMsg = ""
                }
            }

            // 1080P/4K 只能走 DASH（视频流、音频流分开下再合并）；
            // 当前账号/片源没有 DASH 时回退 MP4，并把这次降级如实写进备注
            var qnForMp4 = task.qn
            if (task.qn >= 80) {
                // MP4 单文件能直接给到的档位优先走 MP4（不用合并、最稳）
                val cap = runCatching {
                    BiliApi.mp4QualityCap(task.bvid, task.cid, task.epId, sessdata)
                }.getOrDefault(0)
                if (task.qn > cap) {
                    val dash = runCatching {
                        BiliApi.resolveDash(task.bvid, task.cid, task.epId, sessdata, task.qn)
                    }.getOrNull()
                    if (dash != null && dash.qn > cap) {
                        val merged = runDash(context, task, dash, sessdata, gen)
                        if (merged) return
                        if (task.generation != gen) return
                        if (task.status == "paused" || task.status == "deleted") return
                        ui {
                            if (task.generation == gen) {
                                // 回退到 MP4 是一条新通道，状态要回到下载中，进度重新计
                                task.note = "合并失败，已回退 MP4"
                                task.errorMsg = ""
                                task.status = "downloading"
                                task.totalBytes = 0L
                                task.downloadedBytes = 0L
                            }
                        }
                        runMp4(context, task, sessdata, gen, if (cap >= 16) cap else 16)
                        return
                    }
                    if (cap >= 16) qnForMp4 = minOf(task.qn, cap)
                }
            }

            runMp4(context, task, sessdata, gen, qnForMp4)
        } catch (t: Throwable) {
            if (task.generation != gen) return
            if (task.status == "paused" || task.status == "deleted") return
            ui {
                if (task.generation == gen) {
                    task.status = "error"
                    task.errorMsg = t.message ?: t.javaClass.simpleName
                }
            }
            persist()
        }
    }

    /** DASH：分别下视频流与音频流，再从缓存合并成 MP4。返回 false 表示合并失败（可回退 MP4） */
    private fun runDash(
        context: Context,
        task: DownloadTask,
        dash: DashStreams,
        sessdata: String?,
        gen: Int
    ): Boolean {
        val tag = task.key.hashCode().toString(16)
        val vFile = File(context.cacheDir, "dash_${tag}_v.m4s")
        val aFile = File(context.cacheDir, "dash_${tag}_a.m4s")

        val vSize = downloadOne(dash.videoUrls, task, vFile, gen, sessdata, 0L, 0L)
        if (vSize < 0) return false

        var aSize = 0L
        if (dash.audioUrls.isNotEmpty()) {
            aSize = downloadOne(dash.audioUrls, task, aFile, gen, sessdata, vSize, vSize)
            if (aSize < 0) return false
        }

        ui {
            if (task.generation == gen) {
                task.status = "merging"
                task.totalBytes = 100L
                task.downloadedBytes = 100L
            }
        }
        persist()

        val out = buildFile(context, task, dash.qn)
        if (out.exists()) out.delete()
        val ok = DashMuxer.mux(vFile, if (aSize > 0) aFile else null, out)
        if (!ok || !out.exists() || out.length() < 1024L) {
            runCatching { out.delete() }
            return false
        }

        runCatching { vFile.delete() }
        runCatching { aFile.delete() }
        finishBili(context, task, out, out.length())
        return true
    }

    /**
     * 单连接顺序下载一个流，支持断点续传。
     * prefixBytes：前面已完成流的字节数；otherTotal：前面已完成流的总长度（用于合并进度）。
     * 返回写入后的文件长度；返回 -1 表示被暂停或代次变化（不算失败）。
     */
    private fun downloadOne(
        urls: List<String>,
        task: DownloadTask,
        file: File,
        gen: Int,
        sessdata: String?,
        prefixBytes: Long,
        otherTotal: Long
    ): Long {
        if (urls.isEmpty()) throw IOException("没有可用的流地址")
        var last: Throwable? = null
        for (u in urls) {
            if (task.generation != gen) return -1L
            if (task.status != "downloading" && task.status != "pending") return -1L
            try {
                return downloadOneUrl(u, task, file, gen, sessdata, prefixBytes, otherTotal)
            } catch (t: Throwable) {
                if (t !is IOException) throw t
                if (task.generation != gen) return -1L
                if (task.status != "downloading" && task.status != "pending") return -1L
                last = t
            }
        }
        throw last ?: IOException("所有流地址都连不上")
    }

    private fun downloadOneUrl(
        url: String,
        task: DownloadTask,
        file: File,
        gen: Int,
        sessdata: String?,
        prefixBytes: Long,
        otherTotal: Long
    ): Long {
        task.currentUrl = url
        var start = if (file.exists()) file.length() else 0L
        val probe = openConn(url, task, start, -1L, sessdata)
        var total = -1L
        try {
            when (val code = probe.responseCode) {
               206 -> {
                   total = totalFromContentRange(probe.getHeaderField("Content-Range"))
                   if (total <= 0) {
                       val len = probe.contentLengthLong
                       if (len > 0) total = start + len
                   }
               }
               200 -> {
                   if (start > 0) {
                       file.delete()
                       start = 0L
                   }
                   total = probe.contentLengthLong
               }
               416 -> {
                   val t = totalFromContentRange(probe.getHeaderField("Content-Range"))
                   if (t > 0 && start >= t) {
                       if (start > t) runCatching { RandomAccessFile(file, "rw").use { it.setLength(t) } }
                       return t
                   }
                   throw IOException("HTTP 416")
               }
               else -> throw IOException("HTTP $code ${probe.responseMessage}")
            }

            ui {
                if (task.generation == gen) {
                    task.totalBytes = (if (total > 0) total else 0L) + otherTotal
                    task.downloadedBytes = prefixBytes + start
                }
            }

            FileOutputStream(file, true).use { out ->
                val buf = ByteArray(256 * 1024)
                var written = start
                var lastFlush = 0L
                while (true) {
                    if (task.generation != gen) return -1L
                    if (task.status != "downloading" && task.status != "pending") return -1L
                    val n = probe.inputStream.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    out.write(buf, 0, n)
                    written += n
                    ui { if (task.generation == gen) task.downloadedBytes = prefixBytes + written }
                    if (written - lastFlush >= 4L * 1024 * 1024) {
                        out.flush()
                        lastFlush = written
                    }
                }
                out.flush()
            }

            val size = file.length()
            if (total > 0 && size < total) throw IOException("流不完整 ${size}B / ${total}B")
            return size
        } finally {
            task.conns.remove(probe)
            runCatching { probe.disconnect() }
        }
    }

    private fun runMp4(
        context: Context,
        task: DownloadTask,
        sessdata: String?,
        gen: Int,
        qn: Int
    ) {
        // 每次开始都重新解析，B站签名地址会过期
        val urls = BiliApi.resolvePlayUrls(task.bvid, task.cid, qn, sessdata, task.epId)
        if (urls.isEmpty()) throw IOException("没有可用的播放地址")
        var last: Throwable? = null
        for (u in urls) {
            if (task.generation != gen) return
            if (task.status == "paused" || task.status == "deleted") return
            try {
                runMp4Url(context, task, u, gen, qn, sessdata)
                return
            } catch (t: Throwable) {
                if (t !is IOException) throw t
                if (task.generation != gen) return
                if (task.status == "paused" || task.status == "deleted") return
                last = t
                // 一条线路不通就换下一条，已经下好的字节保留
                ui { if (task.generation == gen) task.errorMsg = "线路异常，正在换线：${t.message ?: "连接失败"}" }
            }
        }
        throw last ?: IOException("所有线路都连不上")
    }

    private fun runMp4Url(
        context: Context,
        task: DownloadTask,
        freshUrl: String,
        gen: Int,
        qn: Int,
        sessdata: String?
    ) {
        task.currentUrl = freshUrl

        val file = buildFile(context, task, qn)
        var start = if (file.exists()) file.length() else 0L

        // 有更小的可信进度时以它为准，并截掉预分配留下的空洞
        val known = task.downloadedBytes
        if (file.exists() && known > 0 && known < start) {
            runCatching { RandomAccessFile(file, "rw").use { it.setLength(known) } }
            start = known
        }

        // 探测：是否支持 Range、总长度多少
        var total = -1L
        var rangeOk = false
        val probe = openConn(freshUrl, task, start, -1L, sessdata)
        try {
            val code = probe.responseCode
            when {
                code == 206 -> {
                    rangeOk = true
                    total = totalFromContentRange(probe.getHeaderField("Content-Range"))
                }
                code == 200 -> {
                    if (start > 0) {
                        file.delete()
                        start = 0L
                    }
                    total = probe.contentLengthLong
                    // 服务器忽略了 Range，只能单连接顺序下
                    rangeOk = false
                }
                code == 416 -> {
                    val t = totalFromContentRange(probe.getHeaderField("Content-Range"))
                    if (t > 0 && start >= t) {
                        // 本地文件已达或超过总长度，超出部分截掉后直接完成
                        if (start > t) {
                            runCatching { RandomAccessFile(file, "rw").use { it.setLength(t) } }
                        }
                        ui { task.totalBytes = t; task.downloadedBytes = t }
                        finishBili(context, task, file, t)
                        return
                    }
                    throw IOException("HTTP 416")
                }
                else -> throw IOException("HTTP $code ${probe.responseMessage}")
            }
        } finally {
            task.conns.remove(probe)
            runCatching { probe.disconnect() }
        }

        ui {
            if (task.generation == gen) {
                task.totalBytes = if (total > 0) total else 0L
                task.downloadedBytes = start
            }
        }

        val remaining = if (total > 0) total - start else -1L
        if (rangeOk && remaining > MIN_SEGMENT) {
            downloadSegments(freshUrl, task, file, start, total, gen, sessdata)
        } else {
            downloadSingle(freshUrl, task, file, start, gen, sessdata)
        }

        if (task.generation != gen) return
        if (task.status == "paused" || task.status == "deleted") return

        val size = file.length()
        if (total > 0 && size != total) {
            throw IOException("文件不完整 ${size}B / ${total}B")
        }
        finishBili(context, task, file, if (total > 0) total else size)
    }

    /**
     * 连续进度水位：从起点开始，逐段累积"整段完成"的长度；
     * 遇到第一段未完成的，就停在它的写入位置。
     */
    private fun watermark(
        positions: java.util.concurrent.atomic.AtomicLongArray,
        bounds: List<Pair<Long, Long>>
    ): Long {
        var w = bounds.first().first
        for (i in bounds.indices) {
            val to = bounds[i].second
            val p = positions.get(i)
            if (p > to) {
                w = to + 1
            } else {
                w = p
                break
            }
        }
        return w
    }

    private fun downloadSegments(
        url: String,
        task: DownloadTask,
        file: File,
        start: Long,
        total: Long,
        gen: Int,
        sessdata: String?
    ) {
        val span = total - start
        if (span <= 0) return

        // 固定 2MB 分块，线程从队列里领任务，避免某一段拖慢整体水位
        val chunkSize = 2L * 1024 * 1024
        val bounds = ArrayList<Pair<Long, Long>>()
        var cursor = start
        while (cursor < total) {
            val end = minOf(cursor + chunkSize - 1, total - 1)
            bounds.add(cursor to end)
            cursor = end + 1
        }

        val positions = java.util.concurrent.atomic.AtomicLongArray(bounds.size)
        bounds.forEachIndexed { i, b -> positions.set(i, b.first) }
        val nextChunk = AtomicInteger(0)

        val stop = AtomicBoolean(false)
        val error = AtomicReference<Throwable?>(null)

        val raf = RandomAccessFile(file, "rw")
        raf.setLength(total)

        val updater = Thread {
            var tick = 0
            while (!stop.get()) {
                val shown = start + bounds.indices.sumOf { positions.get(it) - bounds[it].first }
                task.safeBytes = watermark(positions, bounds)
                ui {
                    if (task.generation == gen && task.status == "downloading") {
                        task.downloadedBytes = shown
                    }
                }
                if (++tick % 10 == 0) persist()
                try {
                    Thread.sleep(200)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }.apply { isDaemon = true }
        updater.start()

        val workerCount = minOf(MAX_SEGMENTS, bounds.size)
        val workers = (0 until workerCount).map {
            Thread {
                while (true) {
                    if (task.generation != gen || task.status != "downloading") return@Thread
                    val index = nextChunk.getAndIncrement()
                    if (index >= bounds.size) return@Thread
                    try {
                        fetchRange(url, task, raf, positions, index, bounds[index].second, gen, sessdata)
                    } catch (t: Throwable) {
                        error.compareAndSet(null, t)
                        task.conns.toList().forEach { conn -> runCatching { conn.disconnect() } }
                        return@Thread
                    }
                }
            }.apply { isDaemon = true }
        }

        workers.forEach { it.start() }
        workers.forEach { it.join() }

        stop.set(true)
        updater.interrupt()

        // 中断时把文件截到连续进度，避免预分配的空洞被当成已下载
        // 注意：若已经开始了新一轮下载（代际号变化），这里不能再动文件
        val safe = watermark(positions, bounds)
        task.safeBytes = safe
        if (task.generation == gen && safe < total) {
            runCatching { raf.setLength(safe) }
            ui { if (task.generation == gen) task.downloadedBytes = safe }
        }
        runCatching { raf.close() }

        error.get()?.let { throw it }
    }

    /** 下载 [from, to] 区间，失败自动从断点重试 */
    private fun fetchRange(
        url: String,
        task: DownloadTask,
        raf: RandomAccessFile,
        positions: java.util.concurrent.atomic.AtomicLongArray,
        index: Int,
        to: Long,
        gen: Int,
        sessdata: String?
    ) {
        var attempt = 0
        while (true) {
            if (task.generation != gen || task.status != "downloading") return
            val pos = positions.get(index)
            if (pos > to) return

            val conn = openConn(url, task, pos, to, sessdata)
            try {
                val code = conn.responseCode
                if (code == 200) throw IOException("服务器未按范围返回")
                if (code != 206) throw IOException("HTTP $code")

                conn.inputStream.use { input ->
                    val buf = ByteArray(BUF_SIZE)
                    while (task.generation == gen && task.status == "downloading") {
                        val cur = positions.get(index)
                        if (cur > to) break
                        val r = input.read(buf)
                        if (r <= 0) break
                        val n = minOf(r.toLong(), to - cur + 1).toInt()
                        synchronized(raf) {
                            raf.seek(cur)
                            raf.write(buf, 0, n)
                        }
                        positions.addAndGet(index, n.toLong())
                    }
                }
                if (positions.get(index) > to) return
                throw IOException("分段提前结束 ${positions.get(index)}/$to")
            } catch (e: Exception) {
                if (task.generation != gen || task.status != "downloading") return
                if (++attempt > 2) throw e
                Thread.sleep(500L * attempt)
            } finally {
                task.conns.remove(conn)
                runCatching { conn.disconnect() }
            }
        }
    }

    private fun downloadSingle(
        url: String,
        task: DownloadTask,
        file: File,
        start: Long,
        gen: Int,
        sessdata: String?
    ) {
        val conn = openConn(url, task, start, -1L, sessdata)
        try {
            val code = conn.responseCode
            if (code == 200 && start > 0) {
                // 服务器忽略 Range，从头重来
                task.conns.remove(conn)
                runCatching { conn.disconnect() }
                file.delete()
                ui { if (task.generation == gen) task.downloadedBytes = 0 }
                return downloadSingle(url, task, file, 0L, gen, sessdata)
            }
            if (code != 200 && code != 206) throw IOException("HTTP $code")

            FileOutputStream(file, true).use { out ->
                conn.inputStream.use { input ->
                    var written = start
                    var last = 0L
                    var tick = 0
                    val buf = ByteArray(BUF_SIZE)
                    while (task.generation == gen && task.status == "downloading") {
                        val r = input.read(buf)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        written += r
                        val now = System.currentTimeMillis()
                        if (now - last > 200) {
                            last = now
                            val w = written
                            ui { if (task.generation == gen) task.downloadedBytes = w }
                            if (++tick % 10 == 0) persist()
                        }
                    }
                    val w = written
                    ui { if (task.generation == gen) task.downloadedBytes = w }
                }
            }
        } finally {
            task.conns.remove(conn)
            runCatching { conn.disconnect() }
        }
    }

    private fun openConn(
        url: String,
        task: DownloadTask,
        from: Long,
        to: Long,
        sessdata: String?
    ): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = CONNECT_TIMEOUT
        conn.readTimeout = READ_TIMEOUT
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", BILI_UA)
        conn.setRequestProperty("Referer", refererFor(task))
        conn.setRequestProperty("Origin", "https://www.bilibili.com")
        conn.setRequestProperty("Accept", "*/*")
        conn.setRequestProperty("Accept-Encoding", "identity")
        if (!sessdata.isNullOrEmpty()) {
            conn.setRequestProperty("Cookie", "SESSDATA=$sessdata")
        }
        conn.setRequestProperty("Range", if (to >= 0) "bytes=$from-$to" else "bytes=$from-")
        task.conns.add(conn)
        return conn
    }

    /** 番剧用播放页做 Referer，普通视频用视频页，更贴近真实播放请求 */
    private fun refererFor(task: DownloadTask): String = when {
        task.epId > 0L -> "https://www.bilibili.com/bangumi/play/ep${task.epId}"
        task.bvid.isNotEmpty() -> "https://www.bilibili.com/video/${task.bvid}"
        else -> "https://www.bilibili.com"
    }

    private fun totalFromContentRange(value: String?): Long {
        if (value.isNullOrEmpty()) return -1L
        val slash = value.lastIndexOf('/')
        if (slash <= 0) return -1L
        return value.substring(slash + 1).trim().toLongOrNull() ?: -1L
    }

    private fun buildFile(context: Context, task: DownloadTask, qn: Int): File {
        val dir = DownloadPrefs.stagingDir(context)
        val base = task.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(40)
        val suffix = when {
            task.bvid.isNotEmpty() -> "_${task.bvid}_q$qn"
            task.epId > 0L -> "_ep${task.epId}_q$qn"
            else -> "_${task.url.hashCode()}"
        }
        val file = File(dir, "$base$suffix.mp4")
        task.filePath = file.absolutePath
        return file
    }

    private fun finishBili(context: Context, task: DownloadTask, file: File, total: Long) {
        ui {
            if (task.status == "deleted") return@ui
            task.totalBytes = total
            task.downloadedBytes = file.length()
            task.localFile = file
            task.outputPath = file.absolutePath
            task.safeBytes = file.length()
            task.errorMsg = ""
            task.status = "done"
        }
        persist()
        deliver(context, task, file)
    }

    // ==================== 暂停 / 继续 / 删除 ====================

    fun pause(id: String) {
        val task = tasks.firstOrNull { it.key == id || it.url == id } ?: return
        if (task.status != "downloading" && task.status != "pending") return
        task.status = "paused"
        task.queued = false
        task.conns.toList().forEach { runCatching { it.disconnect() } }
        persist()
    }

    fun resume(context: Context, id: String, sessdata: String?) {
        val task = tasks.firstOrNull { it.key == id || it.url == id } ?: return
        if (task.status == "downloading" || task.queued) return

        if (task.isSlides) {
            task.status = "pending"
            task.errorMsg = ""
            task.queued = true
            enqueue { runDouyinSlides(context.applicationContext, task) }
            persist()
        } else if (task.isXFolder) {
            task.status = "pending"
            task.errorMsg = ""
            task.queued = true
            enqueue { runXFolder(context.applicationContext, task) }
            persist()
        } else if (task.isX) {
            task.status = "pending"
            task.errorMsg = ""
            task.queued = true
            enqueue { runXSingle(context.applicationContext, task) }
            persist()
        } else if (task.isBili) {
            task.status = "pending"
            task.errorMsg = ""
            task.queued = true
            enqueue { runBili(context.applicationContext, task, sessdata) }
            persist()
        } else {
            start(context, task.url, task.title, sessdata)
        }
    }

    fun remove(id: String) {
        val task = tasks.firstOrNull { it.key == id || it.url == id } ?: return
        task.status = "deleted"
        task.queued = false
        task.conns.toList().forEach { runCatching { it.disconnect() } }

        deleteOutput(appContext, task)
        if (task.isFolder) {
            if (task.filePath.isNotEmpty()) runCatching { File(task.filePath).deleteRecursively() }
            if (task.outputPath.isNotEmpty() && !task.outputPath.startsWith("content://")) {
                runCatching { File(task.outputPath).deleteRecursively() }
            }
        } else {
            task.localFile?.delete()
            if (task.filePath.isNotEmpty()) runCatching { File(task.filePath).delete() }
        }

        tasks.remove(task)
        persist()
    }

    // ==================== 抖音：沿用原逻辑 ====================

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
                val dir = DownloadPrefs.stagingDir(context)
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

    // ==================== 抖音图文作品（多文件文件夹） ====================

    /** 开始下载图文作品：全部图片（实况图附带视频）保存到以标题命名的文件夹 */
    fun startDouyinSlides(context: Context, item: DouyinItem) {
        if (item.images.isEmpty()) return
        val key = "dy:slides:${item.awemeId}"
        val existing = tasks.firstOrNull { it.key == key }
        if (existing != null) {
            if (existing.status == "downloading" || existing.status == "pending" ||
                existing.queued || existing.status == "done"
            ) return
            // 失败/暂停的旧任务：用最新解析到的地址重下
            existing.dyImages = item.images
            existing.status = "pending"
            existing.errorMsg = ""
            existing.note = ""
            existing.queued = true
            enqueue { runDouyinSlides(context.applicationContext, existing) }
            persist()
            return
        }
        val task = DownloadTask(
            url = "",
            title = item.title,
            awemeId = item.awemeId,
            isSlides = true,
            dyImages = item.images
        )
        tasks.add(0, task)
        task.status = "pending"
        task.queued = true
        enqueue { runDouyinSlides(context.applicationContext, task) }
        persist()
    }

    private fun runDouyinSlides(context: Context, task: DownloadTask) {
        if (task.status == "paused" || task.status == "deleted") {
            task.queued = false
            return
        }
        val gen = task.generation + 1
        task.generation = gen
        task.queued = false
        val images = task.dyImages
        if (images.isEmpty()) {
            ui { if (task.generation == gen) { task.status = "error"; task.errorMsg = "没有可下载的图片" } }
            persist()
            return
        }

        try {
            ui {
                if (task.generation == gen) {
                    task.status = "downloading"
                    task.errorMsg = ""
                    task.note = ""
                    task.outputUri = ""
                    task.outputUris.clear()
                    task.localFile = null
                    task.totalBytes = 0L
                    task.downloadedBytes = 0L
                }
            }

            // 暂存目录：继续/重试时复用上次目录，否则新建唯一目录，避免覆盖同名任务
            val root = DownloadPrefs.stagingDir(context)
            val base = sanitizeFileName(task.title).take(40).ifEmpty { "抖音图文_${task.awemeId}" }
            val reuse = task.filePath.takeIf { it.isNotEmpty() }?.let { File(it) }
                ?.takeIf { it.parentFile?.absolutePath == root.absolutePath }
            val dir = reuse ?: uniqueStagingDir(root, base)
            if (dir.exists()) dir.deleteRecursively()
            if (!dir.mkdirs()) throw IOException("无法创建保存目录")
            task.filePath = dir.absolutePath

            // 预估总大小（HEAD 不支持时返回 0，不影响下载）
            var expectedTotal = 0L
            for (img in images) {
                expectedTotal += probeDouyinSize(img.url)
                if (img.videoUrl.isNotEmpty()) expectedTotal += probeDouyinSize(img.videoUrl)
            }
            ui { if (task.generation == gen) task.totalBytes = expectedTotal }

            var completed = 0L
            for ((idx, img) in images.withIndex()) {
                if (task.generation != gen || task.status != "downloading") break
                val num = idx + 1
                val ext = extFromUrl(img.url).ifEmpty { "jpg" }
                val imgFile = File(dir, String.format(Locale.US, "%02d.%s", num, ext))
                val beforeImg = completed
                completed += downloadDouyinFile(img.url, imgFile, task, gen) { written ->
                    val total = beforeImg + written
                    ui { if (task.generation == gen && task.status == "downloading") task.downloadedBytes = total }
                }
                if (task.generation != gen || task.status != "downloading") break
                normalizeImageFile(imgFile)

                if (img.videoUrl.isNotEmpty()) {
                    val liveFile = File(dir, String.format(Locale.US, "%02d_实况.mp4", num))
                    val beforeLive = completed
                    completed += downloadDouyinFile(img.videoUrl, liveFile, task, gen) { written ->
                        val total = beforeLive + written
                        ui { if (task.generation == gen && task.status == "downloading") task.downloadedBytes = total }
                    }
                    if (task.generation != gen || task.status != "downloading") break
                }
            }

            if (task.generation != gen) return
            if (task.status == "paused" || task.status == "deleted") {
                persist()
                return
            }

            val files = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
            if (files.isEmpty()) throw IOException("没有下载到任何文件")
            val total = files.sumOf { it.length() }
            ui {
                if (task.generation == gen) {
                    task.totalBytes = total
                    task.downloadedBytes = total
                }
            }
            deliverSlides(context, task, dir, files, images)
        } catch (t: Throwable) {
            if (task.generation != gen) return
            if (task.status == "paused" || task.status == "deleted") {
                persist()
                return
            }
            ui {
                if (task.generation == gen) {
                    task.status = "error"
                    task.errorMsg = t.message ?: t.javaClass.simpleName
                }
            }
            persist()
        }
    }

    /** 下载单个图文文件；连接断开/暂停时由调用方根据任务状态收尾 */
    private fun downloadDouyinFile(
        url: String,
        file: File,
        task: DownloadTask,
        gen: Int,
        onProgress: (Long) -> Unit
    ): Long {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = CONNECT_TIMEOUT
        conn.readTimeout = READ_TIMEOUT
        conn.instanceFollowRedirects = true
        applyDouyinHeaders(conn)
        task.conns.add(conn)
        try {
            val code = conn.responseCode
            if (code != 200 && code != 206) throw IOException("HTTP $code")
            val expected = conn.contentLengthLong
            file.parentFile?.mkdirs()
            var written = 0L
            FileOutputStream(file, false).use { out ->
                conn.inputStream.use { input ->
                    val buf = ByteArray(BUF_SIZE)
                    var last = 0L
                    while (true) {
                        if (task.generation != gen || task.status != "downloading") break
                        val r = input.read(buf)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        written += r
                        val now = System.currentTimeMillis()
                        if (now - last > 200) {
                            last = now
                            onProgress(written)
                        }
                    }
                    onProgress(written)
                }
            }
            if (task.generation != gen || task.status != "downloading") return written
            if (expected > 0 && written != expected) throw IOException("下载不完整（$written/$expected）")
            return written
        } finally {
            task.conns.remove(conn)
            runCatching { conn.disconnect() }
        }
    }

    private fun applyDouyinHeaders(conn: HttpURLConnection) {
        conn.setRequestProperty("User-Agent", DouyinApi.DESKTOP_UA)
        conn.setRequestProperty("Referer", "https://www.douyin.com/")
        conn.setRequestProperty("Accept", "*/*")
        conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
        val cookies = runCatching { CookieManager.getInstance().getCookie("https://www.douyin.com/") }.getOrNull()
        if (!cookies.isNullOrEmpty()) conn.setRequestProperty("Cookie", cookies)
    }

    /** HEAD 探测文件大小，失败返回 0 */
    private fun probeDouyinSize(url: String): Long {
        var conn: HttpURLConnection? = null
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "HEAD"
            c.connectTimeout = CONNECT_TIMEOUT
            c.readTimeout = 15_000
            c.instanceFollowRedirects = true
            applyDouyinHeaders(c)
            val code = c.responseCode
            val len = c.contentLengthLong
            return if (code in 200..299 && len > 0) len else 0L
        } catch (_: Throwable) {
            return 0L
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trimEnd('.')

    private fun uniqueStagingDir(root: File, base: String): File {
        var name = base
        var n = 1
        while (File(root, name).exists()) {
            name = "$base ($n)"
            n++
        }
        return File(root, name)
    }

    private fun uniqueTreeFolder(tree: DocumentFile, base: String): DocumentFile? {
        var name = base
        var n = 1
        while (tree.findFile(name) != null) {
            name = "$base ($n)"
            n++
        }
        return tree.createDirectory(name)
    }

    /** 从 URL 路径推断图片扩展名（jpg / png / webp / gif），未知时返回空串 */
    private fun extFromUrl(url: String): String {
        val path = url.substringBefore('?').substringBefore('#').substringAfterLast('/').lowercase()
        val dot = path.lastIndexOf('.')
        if (dot < 0) return ""
        return when (val ext = path.substring(dot + 1)) {
            "jpeg" -> "jpg"
            "jpg", "png", "webp", "gif" -> ext
            else -> ""
        }
    }

    /** 按文件头修正图片扩展名，避免 CDN 返回格式与 URL 后缀不一致 */
    private fun normalizeImageFile(file: File) {
        if (!file.exists()) return
        val head = ByteArray(12)
        val n = runCatching { file.inputStream().use { it.read(head) } }.getOrDefault(0)
        fun b(i: Int) = if (i < n) head[i].toInt() and 0xFF else -1
        val actual = when {
            n >= 3 && b(0) == 0xFF && b(1) == 0xD8 && b(2) == 0xFF -> "jpg"
            n >= 4 && b(0) == 0x89 && b(1) == 0x50 && b(2) == 0x4E && b(3) == 0x47 -> "png"
            n >= 3 && b(0) == 0x47 && b(1) == 0x49 && b(2) == 0x46 -> "gif"
            n >= 12 && b(0) == 0x52 && b(1) == 0x49 && b(2) == 0x46 && b(3) == 0x46 &&
                b(8) == 0x57 && b(9) == 0x45 && b(10) == 0x42 && b(11) == 0x50 -> "webp"
            else -> return
        }
        val cur = file.extension.lowercase()
        val same = cur == actual || (actual == "jpg" && cur == "jpeg")
        if (same) return
        val target = File(file.parentFile, "${file.nameWithoutExtension}.$actual")
        if (target.exists()) target.delete()
        runCatching { file.renameTo(target) }
    }

    private fun mimeOf(file: File): String = when (file.extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "mp4" -> "video/mp4"
        else -> "application/octet-stream"
    }

    /** 抖音图文按保存位置交付：相册（图片进 Pictures，实况进 Movies）、自定义文件夹或应用私有目录 */
    private fun deliverSlides(
        context: Context,
        task: DownloadTask,
        dir: File,
        files: List<File>,
        images: List<DouyinImage>
    ) {
        val live = files.count { it.extension.equals("mp4", true) }
        val summary = "图文 ${images.size} 张" + if (live > 0) " · 含 $live 段实况" else ""
        val suffix = if (live > 0) "（实况在 Movies/GreyWolf）" else ""
        deliverFolder(context, task, dir, files, summary, suffix)
    }

    /** 多文件文件夹（抖音图文 / X 整组）统一按保存位置交付 */
    private fun deliverFolder(
        context: Context,
        task: DownloadTask,
        dir: File,
        files: List<File>,
        summary: String,
        gallerySuffix: String = ""
    ) {
        val total = files.sumOf { it.length() }

        fun markDone(folder: File?, uri: String, path: String, uris: List<String>, noteText: String) {
            ui {
                if (task.status == "deleted") return@ui
                task.localFile = folder
                task.filePath = folder?.absolutePath ?: ""
                task.outputUri = uri
                task.outputPath = path
                task.outputUris.clear()
                task.outputUris.addAll(uris)
                task.status = "done"
                task.errorMsg = ""
                task.note = noteText
                task.totalBytes = total
                task.downloadedBytes = total
                task.safeBytes = total
            }
            persist()
        }

        when (DownloadPrefs.mode) {
            DownloadPrefs.MODE_PRIVATE -> {
                markDone(dir, "", dir.absolutePath, emptyList(), "$summary · 应用私有目录")
            }
            DownloadPrefs.MODE_TREE -> {
                val created = mutableListOf<String>()
                var subDir: DocumentFile? = null
                var ok = false
                try {
                    val treeUri = DownloadPrefs.treeUri
                    val tree = if (treeUri.isEmpty()) null else DocumentFile.fromTreeUri(context, Uri.parse(treeUri))
                    if (tree != null) {
                        subDir = uniqueTreeFolder(tree, dir.name)
                        if (subDir != null) {
                            for (f in files) {
                                val doc = subDir.createFile(mimeOf(f), f.name)
                                    ?: throw IOException("无法创建 ${f.name}")
                                created.add(doc.uri.toString())
                                context.contentResolver.openOutputStream(doc.uri)?.use { out ->
                                    f.inputStream().use { it.copyTo(out, 256 * 1024) }
                                } ?: throw IOException("无法写入 ${f.name}")
                            }
                            ok = true
                        }
                    }
                } catch (_: Throwable) {
                    ok = false
                }
                if (ok) {
                    runCatching { dir.deleteRecursively() }
                    markDone(null, created.firstOrNull().orEmpty(), created.firstOrNull().orEmpty(), created, summary)
                } else {
                    created.forEach { u -> runCatching { DocumentFile.fromSingleUri(context, Uri.parse(u))?.delete() } }
                    runCatching { subDir?.delete() }
                    markDone(dir, "", dir.absolutePath, emptyList(), "$summary · 保存到自定义文件夹失败，文件留在应用目录")
                }
            }
            else -> {
                val created = mutableListOf<String>()
                var ok = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                if (ok) {
                    val folderName = dir.name
                    for (f in files) {
                        val isVideo = f.extension.equals("mp4", true)
                        val collection = if (isVideo) {
                            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        } else {
                            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        }
                        val rel = if (isVideo) {
                            "${Environment.DIRECTORY_MOVIES}/GreyWolf/$folderName"
                        } else {
                            "${Environment.DIRECTORY_PICTURES}/GreyWolf/$folderName"
                        }
                        val uri = insertMedia(context, collection, f, f.name, mimeOf(f), rel)
                        if (uri == null) {
                            ok = false
                            break
                        }
                        created.add(uri)
                    }
                }
                if (ok) {
                    runCatching { dir.deleteRecursively() }
                    val noteText = summary + " · 已保存到相册" + gallerySuffix
                    markDone(null, created.firstOrNull().orEmpty(), created.firstOrNull().orEmpty(), created, noteText)
                } else {
                    created.forEach { u -> runCatching { context.contentResolver.delete(Uri.parse(u), null, null) } }
                    markDone(dir, "", dir.absolutePath, emptyList(), "$summary · 写入相册失败，文件留在应用目录")
                }
            }
        }
    }

    /** 写入相册（MediaStore），返回新条目 Uri；Android 9 及以下返回 null 由调用方兜底 */
    private fun insertMedia(
        context: Context,
        collection: Uri,
        file: File,
        displayName: String,
        mime: String,
        relPath: String
    ): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: return null
        try {
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out, 256 * 1024) }
            } ?: throw IOException("无法写入相册")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri.toString()
        } catch (_: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            return null
        }
    }

    private fun imagesToJson(images: List<DouyinImage>): JSONArray {
        val arr = JSONArray()
        for (img in images) {
            arr.put(
                JSONObject().apply {
                    put("url", img.url)
                    put("videoUrl", img.videoUrl)
                    put("width", img.width)
                    put("height", img.height)
                }
            )
        }
        return arr
    }

    private fun imagesFromJson(arr: JSONArray?): List<DouyinImage> {
        if (arr == null) return emptyList()
        val out = mutableListOf<DouyinImage>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url")
            if (url.isEmpty()) continue
            out.add(DouyinImage(url, o.optString("videoUrl"), o.optInt("width"), o.optInt("height")))
        }
        return out
    }

    // ==================== X 推文下载 ====================

    /** 开始下载 X 单视频（指定清晰度）；同一推文同一档位只建一个任务 */
    fun startXSingle(context: Context, item: XItem, quality: XQuality) {
        val key = "x:video:${item.id}:${quality.label}"
        val existing = tasks.firstOrNull { it.key == key }
        if (existing != null) {
            if (existing.status == "downloading" || existing.status == "pending" ||
                existing.queued || existing.status == "done"
            ) return
            existing.currentUrl = quality.url
            existing.status = "pending"
            existing.errorMsg = ""
            existing.note = ""
            existing.queued = true
            enqueue { runXSingle(context.applicationContext, existing) }
            persist()
            return
        }
        val task = DownloadTask(
            url = quality.url,
            title = item.title,
            isX = true,
            xTweetId = item.id,
            xQuality = quality.label
        )
        tasks.add(0, task)
        task.status = "pending"
        task.queued = true
        enqueue { runXSingle(context.applicationContext, task) }
        persist()
    }

    /** 开始下载 X 整组媒体（多视频 / 图片 / 混合），保存到以标题命名的文件夹 */
    fun startXFolder(context: Context, item: XItem) {
        if (item.media.isEmpty()) return
        val key = "x:folder:${item.id}"
        val existing = tasks.firstOrNull { it.key == key }
        if (existing != null) {
            if (existing.status == "downloading" || existing.status == "pending" ||
                existing.queued || existing.status == "done"
            ) return
            existing.xMedia = item.media
            existing.status = "pending"
            existing.errorMsg = ""
            existing.note = ""
            existing.queued = true
            enqueue { runXFolder(context.applicationContext, existing) }
            persist()
            return
        }
        val task = DownloadTask(
            url = "",
            title = item.title,
            isXFolder = true,
            xTweetId = item.id,
            xMedia = item.media
        )
        tasks.add(0, task)
        task.status = "pending"
        task.queued = true
        enqueue { runXFolder(context.applicationContext, task) }
        persist()
    }

    private fun xQualityTag(label: String): String =
        label.replace("·", "")
            .replace(Regex("[^A-Za-z0-9.]+"), "_")
            .trim('_')
            .ifEmpty { "video" }

    private fun buildXFile(context: Context, task: DownloadTask): File {
        val root = DownloadPrefs.stagingDir(context)
        val dir = File(root, "x_${task.xTweetId}").apply { mkdirs() }
        val base = sanitizeFileName(task.title).take(40).ifEmpty { "X_${task.xTweetId}" }
        val file = File(dir, "${base}_${xQualityTag(task.xQuality)}.mp4")
        task.filePath = file.absolutePath
        return file
    }

    private fun applyXHeaders(conn: HttpURLConnection, isPhoto: Boolean = false) {
        conn.setRequestProperty("User-Agent", XApi.DESKTOP_UA)
        conn.setRequestProperty("Referer", "https://x.com/")
        conn.setRequestProperty("Accept", if (isPhoto) "image/avif,image/webp,image/apng,image/*,*/*;q=0.8" else "*/*")
        conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
    }

    private fun runXSingle(context: Context, task: DownloadTask) {
        if (task.status == "paused" || task.status == "deleted") {
            task.queued = false
            return
        }
        val gen = task.generation + 1
        task.generation = gen
        task.queued = false
        val url = task.currentUrl.ifEmpty { task.url }
        if (url.isEmpty()) {
            ui { if (task.generation == gen) { task.status = "error"; task.errorMsg = "没有可用的视频地址" } }
            persist()
            return
        }
        try {
            ui {
                if (task.generation == gen) {
                    task.status = "downloading"
                    task.errorMsg = ""
                    task.note = ""
                    task.outputUri = ""
                    task.localFile = null
                }
            }
            val file = if (task.filePath.isNotEmpty()) File(task.filePath) else buildXFile(context, task)
            val start = if (file.exists()) file.length() else 0L
            val conn = XNet.open(url, CONNECT_TIMEOUT, READ_TIMEOUT)
            conn.requestMethod = "GET"
            applyXHeaders(conn)
            conn.setRequestProperty("Range", if (start > 0) "bytes=$start-" else "bytes=0-")
            task.conns.add(conn)
            var total = -1L
            try {
                val code = conn.responseCode
                when (code) {
                    206 -> {
                        total = totalFromContentRange(conn.getHeaderField("Content-Range"))
                        if (total <= 0) {
                            val len = conn.contentLengthLong
                            if (len > 0) total = start + len
                        }
                    }
                    200 -> {
                        if (start > 0) {
                            file.delete()
                        }
                        total = conn.contentLengthLong
                    }
                    416 -> {
                        val t = totalFromContentRange(conn.getHeaderField("Content-Range"))
                        if (t > 0 && start >= t) {
                            if (start > t) runCatching { RandomAccessFile(file, "rw").use { it.setLength(t) } }
                            finishBili(context, task, file, t)
                            return
                        }
                        throw IOException("HTTP 416")
                    }
                    else -> throw IOException("HTTP $code ${conn.responseMessage}")
                }
                val realStart = if (code == 200) 0L else start
                ui {
                    if (task.generation == gen) {
                        task.totalBytes = if (total > 0) total else 0L
                        task.downloadedBytes = realStart
                    }
                }
                FileOutputStream(file, true).use { out ->
                    conn.inputStream.use { input ->
                        val buf = ByteArray(BUF_SIZE)
                        var written = realStart
                        var last = 0L
                        var tick = 0
                        while (task.generation == gen && task.status == "downloading") {
                            val r = input.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                            written += r
                            val now = System.currentTimeMillis()
                            if (now - last > 200) {
                                last = now
                                val w = written
                                ui { if (task.generation == gen) task.downloadedBytes = w }
                                if (++tick % 10 == 0) persist()
                            }
                        }
                        val w = written
                        ui { if (task.generation == gen) task.downloadedBytes = w }
                    }
                }
            } finally {
                task.conns.remove(conn)
                runCatching { conn.disconnect() }
            }
            if (task.generation != gen) return
            if (task.status == "paused" || task.status == "deleted") {
                persist()
                return
            }
            val size = file.length()
            if (total > 0 && size != total) throw IOException("文件不完整 ${size}B / ${total}B")
            finishBili(context, task, file, if (total > 0) total else size)
        } catch (t: Throwable) {
            if (task.generation != gen) return
            if (task.status == "paused" || task.status == "deleted") {
                persist()
                return
            }
            ui {
                if (task.generation == gen) {
                    task.status = "error"
                    task.errorMsg = t.message ?: t.javaClass.simpleName
                }
            }
            persist()
        }
    }

    private fun runXFolder(context: Context, task: DownloadTask) {
        if (task.status == "paused" || task.status == "deleted") {
            task.queued = false
            return
        }
        val gen = task.generation + 1
        task.generation = gen
        task.queued = false
        val media = task.xMedia
        if (media.isEmpty()) {
            ui { if (task.generation == gen) { task.status = "error"; task.errorMsg = "没有可下载的媒体" } }
            persist()
            return
        }
        try {
            ui {
                if (task.generation == gen) {
                    task.status = "downloading"
                    task.errorMsg = ""
                    task.note = ""
                    task.outputUri = ""
                    task.outputUris.clear()
                    task.localFile = null
                    task.totalBytes = 0L
                    task.downloadedBytes = 0L
                }
            }

            val root = DownloadPrefs.stagingDir(context)
            val base = sanitizeFileName(task.title).take(40).ifEmpty { "X_${task.xTweetId}" }
            val reuse = task.filePath.takeIf { it.isNotEmpty() }?.let { File(it) }
                ?.takeIf { it.parentFile?.absolutePath == root.absolutePath }
            val dir = reuse ?: uniqueStagingDir(root, base)
            if (dir.exists()) dir.deleteRecursively()
            if (!dir.mkdirs()) throw IOException("无法创建保存目录")
            task.filePath = dir.absolutePath

            var expectedTotal = 0L
            for (m in media) {
                expectedTotal += probeXSize(if (m.isVideo) m.bestUrl else m.url)
            }
            ui { if (task.generation == gen) task.totalBytes = expectedTotal }

            var completed = 0L
            var videoNo = 0
            var gifNo = 0
            var photoNo = 0
            for (m in media) {
                if (task.generation != gen || task.status != "downloading") break
                val url: String
                val file: File
                when (m.type) {
                    "video" -> {
                        videoNo++
                        url = m.bestUrl
                        file = File(dir, String.format(Locale.US, "视频_%02d.mp4", videoNo))
                    }
                    "gif" -> {
                        gifNo++
                        url = m.bestUrl
                        file = File(dir, String.format(Locale.US, "动图_%02d.mp4", gifNo))
                    }
                    else -> {
                        photoNo++
                        val ext = extFromUrl(m.url).ifEmpty { "jpg" }
                        url = m.url
                        file = File(dir, String.format(Locale.US, "图片_%02d.%s", photoNo, ext))
                    }
                }
                if (url.isEmpty()) continue
                val before = completed
                completed += downloadXFile(url, file, task, gen, m.type == "photo") { written ->
                    val t = before + written
                    ui { if (task.generation == gen && task.status == "downloading") task.downloadedBytes = t }
                }
                if (task.generation != gen || task.status != "downloading") break
                if (m.type == "photo") normalizeImageFile(file)
            }

            if (task.generation != gen) return
            if (task.status == "paused" || task.status == "deleted") {
                persist()
                return
            }

            val files = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
            if (files.isEmpty()) throw IOException("没有下载到任何文件")
            val total = files.sumOf { it.length() }
            ui {
                if (task.generation == gen) {
                    task.totalBytes = total
                    task.downloadedBytes = total
                }
            }
            val summary = XItem(task.xTweetId, task.title, media = media).summary
            val suffix = if (files.any { it.extension.equals("mp4", true) }) "（视频在 Movies/GreyWolf）" else ""
            deliverFolder(context, task, dir, files, summary, suffix)
        } catch (t: Throwable) {
            if (task.generation != gen) return
            if (task.status == "paused" || task.status == "deleted") {
                persist()
                return
            }
            ui {
                if (task.generation == gen) {
                    task.status = "error"
                    task.errorMsg = t.message ?: t.javaClass.simpleName
                }
            }
            persist()
        }
    }

    private fun downloadXFile(
        url: String,
        file: File,
        task: DownloadTask,
        gen: Int,
        isPhoto: Boolean,
        onProgress: (Long) -> Unit
    ): Long {
        val conn = XNet.open(url, CONNECT_TIMEOUT, READ_TIMEOUT)
        conn.requestMethod = "GET"
        applyXHeaders(conn, isPhoto)
        task.conns.add(conn)
        try {
            val code = conn.responseCode
            if (code != 200 && code != 206) throw IOException("HTTP $code")
            val expected = conn.contentLengthLong
            file.parentFile?.mkdirs()
            var written = 0L
            FileOutputStream(file, false).use { out ->
                conn.inputStream.use { input ->
                    val buf = ByteArray(BUF_SIZE)
                    var last = 0L
                    while (true) {
                        if (task.generation != gen || task.status != "downloading") break
                        val r = input.read(buf)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        written += r
                        val now = System.currentTimeMillis()
                        if (now - last > 200) {
                            last = now
                            onProgress(written)
                        }
                    }
                    onProgress(written)
                }
            }
            if (task.generation != gen || task.status != "downloading") return written
            if (expected > 0 && written != expected) throw IOException("下载不完整（$written/$expected）")
            return written
        } finally {
            task.conns.remove(conn)
            runCatching { conn.disconnect() }
        }
    }

    /** 用 1 字节 Range 请求探测 X 媒体大小（HEAD 常被 CDN/代理拒绝），失败返回 0（不影响下载） */
    private fun probeXSize(url: String): Long {
        var conn: HttpURLConnection? = null
        try {
            val c = XNet.open(url, CONNECT_TIMEOUT, 15_000)
            conn = c
            c.requestMethod = "GET"
            applyXHeaders(c)
            c.setRequestProperty("Range", "bytes=0-0")
            val code = c.responseCode
            if (code == 206) {
                val total = totalFromContentRange(c.getHeaderField("Content-Range"))
                if (total > 0) return total
            }
            if (code in 200..299) {
                val len = c.contentLengthLong
                if (len > 0) return len
            }
            return 0L
        } catch (_: Throwable) {
            return 0L
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun xMediaToJson(media: List<XMedia>): JSONArray {
        val arr = JSONArray()
        for (m in media) {
            arr.put(
                JSONObject().apply {
                    put("type", m.type)
                    put("url", m.url)
                    put("thumbnailUrl", m.thumbnailUrl)
                    put("width", m.width)
                    put("height", m.height)
                    put("duration", m.duration)
                    put(
                        "qualities",
                        JSONArray().apply {
                            for (q in m.qualities) {
                                put(
                                    JSONObject().apply {
                                        put("label", q.label)
                                        put("url", q.url)
                                        put("bitrate", q.bitrate)
                                        put("width", q.width)
                                        put("height", q.height)
                                    }
                                )
                            }
                        }
                    )
                }
            )
        }
        return arr
    }

    private fun xMediaFromJson(arr: JSONArray?): List<XMedia> {
        if (arr == null) return emptyList()
        val out = mutableListOf<XMedia>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val type = o.optString("type")
            val url = o.optString("url")
            if (type.isEmpty() || url.isEmpty()) continue
            val qArr = o.optJSONArray("qualities")
            val qualities = mutableListOf<XQuality>()
            if (qArr != null) {
                for (j in 0 until qArr.length()) {
                    val q = qArr.optJSONObject(j) ?: continue
                    val qu = q.optString("url")
                    if (qu.isEmpty()) continue
                    qualities.add(
                        XQuality(
                            q.optString("label"),
                            qu,
                            q.optInt("bitrate"),
                            q.optInt("width"),
                            q.optInt("height")
                        )
                    )
                }
            }
            out.add(
                XMedia(
                    type = type,
                    url = url,
                    thumbnailUrl = o.optString("thumbnailUrl"),
                    width = o.optInt("width"),
                    height = o.optInt("height"),
                    duration = o.optDouble("duration", 0.0),
                    qualities = qualities
                )
            )
        }
        return out
    }

    /**
     * 按用户设定的保存位置交付文件：
     * 相册 / 自定义文件夹 → 搬过去并删掉暂存文件（只有一份）；
     * 应用私有目录 → 原地保留。
     */
    private fun deliver(context: Context, task: DownloadTask, file: File) {
        val base = file.nameWithoutExtension
        when (DownloadPrefs.mode) {
            DownloadPrefs.MODE_PRIVATE -> {
                ui {
                    task.localFile = file
                    task.outputPath = file.absolutePath
                    task.outputUri = ""
                }
                persist()
            }
            DownloadPrefs.MODE_TREE -> {
                val uri = runCatching { copyToTree(context, DownloadPrefs.treeUri, file, "$base.mp4") }
                    .getOrNull()
                if (uri != null) {
                    runCatching { file.delete() }
                    ui {
                        task.localFile = null
                        task.outputUri = uri
                        task.outputPath = uri
                    }
                } else {
                    ui {
                        task.localFile = file
                        task.outputPath = file.absolutePath
                        task.note = "保存到自定义文件夹失败，文件留在应用目录"
                    }
                }
                persist()
            }
            else -> {
                val uri = runCatching { copyToGallery(context, file, base) }.getOrNull()
                if (uri != null) {
                    runCatching { file.delete() }
                    ui {
                        task.localFile = null
                        task.outputUri = uri
                        task.outputPath = uri
                    }
                } else {
                    ui {
                        task.localFile = file
                        task.outputPath = file.absolutePath
                        task.note = "写入相册失败，文件留在应用目录"
                    }
                }
                persist()
            }
        }
    }

    /** 写入相册 Movies/GreyWolf，返回新条目的 Uri */
    private fun copyToGallery(context: Context, file: File, name: String): String? {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            // Android 9 及以下写相册需要存储权限，直接留在应用目录，避免失败
            return null
        }
        val resolver = context.contentResolver
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = android.content.ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_MOVIES}/GreyWolf")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: return null
        try {
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                    }
                }
            } ?: run {
                resolver.delete(uri, null, null)
                return null
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri.toString()
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            return null
        }
    }

    /** 写入用户选定的文件夹（SAF），返回新文件 Uri */
    private fun copyToTree(context: Context, treeUri: String, file: File, name: String): String? {
        if (treeUri.isEmpty()) return null
        val tree = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, android.net.Uri.parse(treeUri))
            ?: return null
        val target = tree.findFile(name)?.takeIf { it.isFile }
            ?: tree.createFile("video/mp4", name)
            ?: return null
        context.contentResolver.openOutputStream(target.uri)?.use { out ->
            file.inputStream().use { it.copyTo(out) }
        } ?: return null
        return target.uri.toString()
    }

    /** 删除任务时顺带清掉相册或自定义目录里的文件 */
    private fun deleteOutput(context: Context?, task: DownloadTask) {
        if (context == null) return
        // 多文件任务（图文 / X 整组）有多个文件：逐个删除，避免只删掉第一张
        if (task.isFolder) {
            task.outputUris.toList().forEach { uri ->
                runCatching {
                    when {
                        uri.startsWith("content://com.android.providers.media") ||
                            uri.contains("/media/") -> context.contentResolver.delete(Uri.parse(uri), null, null)
                        else -> DocumentFile.fromSingleUri(context, Uri.parse(uri))?.delete()
                    }
                }
            }
            return
        }
        val uri = task.outputUri
        if (uri.isNotEmpty()) {
            runCatching {
                when {
                    uri.startsWith("content://com.android.providers.media") ||
                        uri.contains("/media/") -> context.contentResolver.delete(Uri.parse(uri), null, null)
                    else -> DocumentFile.fromSingleUri(context, Uri.parse(uri))?.delete()
                }
            }
        }
    }
}
