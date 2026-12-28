import com.example.pachong.data.DownloadManager
import com.example.pachong.data.DownloadPrefs
import com.example.pachong.data.XItem
import com.example.pachong.data.XMedia
import com.example.pachong.data.XQuality
import java.io.File
import java.security.MessageDigest

private fun sha256(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buf = ByteArray(1 shl 16)
        while (true) {
            val r = input.read(buf)
            if (r <= 0) break
            md.update(buf, 0, r)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

fun main(args: Array<String>) {
    val mode = args.getOrElse(0) { "normal" }
    val appDir = File(System.getProperty("test.appdir"))
    appDir.mkdirs()

    val ctx = android.content.Context()
    DownloadManager.init(ctx)
    com.example.pachong.data.DownloadPrefs.init(ctx)

    val expectedName = "测试视频_BVtest_q80.mp4"

    if (mode == "download") {
        val egBvid = System.getProperty("test.bvid") ?: "BVtest"
        val egEp = (System.getProperty("test.ep") ?: "0").toLong()
        val egTitle = System.getProperty("test.title") ?: "测试视频"
        DownloadManager.startBili(ctx, egBvid, 123L, egEp, 80, egTitle, null)
        var st = "timeout"
        val dl = System.currentTimeMillis() + 300_000
        while (System.currentTimeMillis() < dl) {
            val t = DownloadManager.tasks.first()
            if (t.status == "done" || t.status == "error") {
                st = t.status
                println("STATUS=${t.status} downloaded=${t.downloadedBytes} total=${t.totalBytes}")
                println("ERR=${t.errorMsg}")
                println("NOTE=${t.note}")
                break
            }
            Thread.sleep(200)
        }
        val f = File(DownloadManager.tasks.first().filePath)
        println("FILE=${f.absolutePath} size=${f.length()}")
        if (f.exists() && f.length() > 12) {
            val head = f.inputStream().use { b -> ByteArray(12).also { b.read(it) } }
            val ascii = head.joinToString("") { c -> if (c in 32..126) c.toChar().toString() else "." }
            println("HEAD=$ascii ftyp=${ascii.contains("ftyp")}")
        }
        kotlin.system.exitProcess(if (st == "done") 0 else 1)
    }

    if (mode == "deliverremove") {
        DownloadManager.startBili(ctx, "BVtest", 123L, 0L, 80, "测试视频", null)
        val dl = System.currentTimeMillis() + 120_000
        while (System.currentTimeMillis() < dl) {
            val t = DownloadManager.tasks.firstOrNull()
            if (t != null && t.status == "done") break
            Thread.sleep(100)
        }
        Thread.sleep(1500)
        val t = DownloadManager.tasks.first()
        println("DONE uri=${t.outputUri} path=${t.outputPath}")
        val before = java.io.File(System.getProperty("test.gallerydir")!!).listFiles()?.size ?: 0
        DownloadManager.remove(t.key)
        Thread.sleep(500)
        val after = java.io.File(System.getProperty("test.gallerydir")!!).listFiles()?.size ?: 0
        println("GALLERY_BEFORE=$before AFTER=$after TASKS=${DownloadManager.tasks.size}")
        kotlin.system.exitProcess(0)
    }

    if (mode == "remove") {
        val t = DownloadManager.tasks.firstOrNull()
        println("BEFORE=${DownloadManager.tasks.size}")
        if (t != null) DownloadManager.remove(t.key)
        println("AFTER=${DownloadManager.tasks.size}")
        kotlin.system.exitProcess(0)
    }

    if (mode == "list") {
        println("TASKS=${DownloadManager.tasks.size}")
        DownloadManager.tasks.forEach { t ->
            println("T status=${t.status} title=${t.title} key=${t.key} path=${t.outputPath} uri=${t.outputUri} done=${t.downloadedBytes}/${t.totalBytes} err=${t.errorMsg} slides=${t.isSlides} uris=${t.outputUris.size} dir=${t.filePath}")
        }
        kotlin.system.exitProcess(0)
    }

    if (mode == "resume") {
        val restored = DownloadManager.tasks.firstOrNull()
        if (restored == null) {
            println("NO_TASK_RESTORED")
            kotlin.system.exitProcess(2)
        }
        println("RESTORED key=${restored.key} status=${restored.status} done=${restored.downloadedBytes} total=${restored.totalBytes}")
        DownloadManager.resume(ctx, restored.key, null)
        var st = "timeout"
        val dl = System.currentTimeMillis() + 180_000
        while (System.currentTimeMillis() < dl) {
            val t = DownloadManager.tasks.first()
            if (t.status == "done" || t.status == "error") {
                st = t.status
                println("STATUS=${t.status} downloaded=${t.downloadedBytes} total=${t.totalBytes}")
                println("ERR=${t.errorMsg}")
                break
            }
            Thread.sleep(100)
        }
        val f = File(appDir, "Movies/$expectedName")
        val src = File(System.getProperty("test.src"))
        println("SIZE=${f.length()} EXPECT=${src.length()}")
        println("SHA_MATCH=${f.exists() && sha256(f) == sha256(src)}")
        System.exit(0)
    }

    if (mode == "complete") {
        val source = File(System.getProperty("test.src"))
        File(appDir, "Movies").mkdirs()
        source.copyTo(File(File(appDir, "Movies"), expectedName), overwrite = true)
        println("PREPLACED complete file")
    }

    if (mode.startsWith("dash")) {
        val vsrc = File(System.getProperty("test.vsrc"))
        val asrc = File(System.getProperty("test.asrc"))
        val mp4src = File(System.getProperty("test.src"))
        DownloadManager.startBili(ctx, "BVtest", 123L, 0L, 120, "测试视频", null)
        var paused = false
        var resumeAt = 0L
        var finalStatus = "timeout"
        val deadline = System.currentTimeMillis() + 180_000
        while (System.currentTimeMillis() < deadline) {
            val t = DownloadManager.tasks.firstOrNull()
            if (t == null) {
                Thread.sleep(50)
                continue
            }
            if (mode == "dashpause" && !paused && t.status == "downloading" && t.downloadedBytes > 2_000_000) {
                DownloadManager.pause(t.key)
                paused = true
                resumeAt = System.currentTimeMillis() + 1500
                println("PAUSED at ${t.downloadedBytes}/${t.totalBytes}")
            }
            if (paused && resumeAt > 0 && System.currentTimeMillis() > resumeAt) {
                DownloadManager.resume(ctx, t.key, null)
                resumeAt = 0
                println("RESUMED")
            }
            if (t.status == "done" || t.status == "error") {
                finalStatus = t.status
                println("STATUS=${t.status} downloaded=${t.downloadedBytes} total=${t.totalBytes}")
                println("ERR=${t.errorMsg}")
                println("NOTE=${t.note}")
                val out = File(t.outputPath)
                println("OUT=${out.absolutePath}")
                println("LEN=${out.length()} MUX_EXPECT=${vsrc.length() + asrc.length()} MP4_EXPECT=${mp4src.length()}")
                println("PATH_NAME=${out.name}")
                break
            }
            Thread.sleep(50)
        }
        if (finalStatus == "timeout") println("STATUS=timeout")
        kotlin.system.exitProcess(if (finalStatus == "done") 0 else 1)
    }

    if (mode == "slides" || mode == "slidesgallery") {
        val base = System.getProperty("test.base") ?: "http://127.0.0.1:18090"
        val gallery = mode == "slidesgallery"
        DownloadPrefs.chooseMode(if (gallery) DownloadPrefs.MODE_GALLERY else DownloadPrefs.MODE_PRIVATE)
        val item = com.example.pachong.data.DouyinItem(
            awemeId = "7722354685421003647",
            title = "图文测试：圣诞小埋",
            author = "小埋",
            images = listOf(
                com.example.pachong.data.DouyinImage("$base/s1.jpg", "", 1320, 1006),
                com.example.pachong.data.DouyinImage("$base/s2.jpg", "$base/s2.mp4", 1280, 720)
            )
        )
        DownloadManager.startDouyinSlides(ctx, item)
        val deadline = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < deadline) {
            val t = DownloadManager.tasks.firstOrNull()
            if (t != null && (t.status == "done" || t.status == "error")) {
                println("STATUS=${t.status} downloaded=${t.downloadedBytes} total=${t.totalBytes}")
                println("ERR=${t.errorMsg}")
                println("NOTE=${t.note}")
                println("OUT=${t.outputPath} DIR=${t.filePath} URIS=${t.outputUris.size}")
                val srcDir = File("data")
                val sha1 = sha256(File(srcDir, "s1.jpg"))
                val sha2 = sha256(File(srcDir, "s2.jpg"))
                val shaLive = sha256(File(srcDir, "s2.mp4"))
                if (gallery) {
                    val dir = File(System.getProperty("test.gallerydir")!!)
                    val names = dir.listFiles()?.map { it.name }?.sorted().orEmpty()
                    println("GALLERY=" + names.joinToString(","))
                    println("RELS=" + android.content.ContentResolver.history.joinToString(" ; ") {
                        it.map["mime_type"] + "|" + it.map["relative_path"]
                    })
                    val ok = t.status == "done" && names.size == 3 &&
                        names.count { it.endsWith(".jpg") } == 2 && names.count { it.endsWith(".mp4") } == 1 &&
                        dir.listFiles()!!.any { it.name.endsWith(".jpg") && sha256(it) == sha1 } &&
                        dir.listFiles()!!.any { it.name.endsWith(".jpg") && sha256(it) == sha2 } &&
                        dir.listFiles()!!.any { it.name.endsWith(".mp4") && sha256(it) == shaLive } &&
                        t.outputUris.size == 3 && t.filePath.isEmpty() && !File(appDir, "Movies").walkTopDown().any { it.isFile }
                    println("GALLERY_OK=$ok")
                    DownloadManager.remove(t.key)
                    Thread.sleep(500)
                    val left = dir.listFiles()?.size ?: 0
                    println("AFTER_REMOVE galleryLeft=$left tasks=${DownloadManager.tasks.size} stagingFiles=${File(appDir, "Movies").walkTopDown().count { it.isFile }}")
                    kotlin.system.exitProcess(if (ok && left == 0 && DownloadManager.tasks.isEmpty()) 0 else 1)
                }
                val dir = File(t.outputPath)
                val names = dir.listFiles()?.map { it.name }?.sorted().orEmpty()
                println("FILES=" + names.joinToString(","))
                val ok = t.status == "done" && names == listOf("01.jpg", "02.jpg", "02_实况.mp4") &&
                    sha256(File(dir, "01.jpg")) == sha1 && sha256(File(dir, "02.jpg")) == sha2 &&
                    sha256(File(dir, "02_实况.mp4")) == shaLive && t.outputUri.isEmpty() && t.outputUris.isEmpty()
                println("PRIVATE_OK=$ok")
                // 完成后再次点击不应新建重复任务
                DownloadManager.startDouyinSlides(ctx, item)
                Thread.sleep(300)
                println("TASKS_AFTER_RECLICK=${DownloadManager.tasks.size} STATUS=${DownloadManager.tasks.firstOrNull()?.status}")
                kotlin.system.exitProcess(if (ok && DownloadManager.tasks.size == 1) 0 else 1)
            }
            Thread.sleep(50)
        }
        println("STATUS=timeout")
        kotlin.system.exitProcess(1)
    }

    if (mode == "xproxy") {
        com.example.pachong.data.XProxyPrefs.init(ctx)
        var ok = com.example.pachong.data.XProxyPrefs.host.isEmpty() &&
            com.example.pachong.data.XProxyPrefs.port == 7890 &&
            com.example.pachong.data.XProxyPrefs.describe().contains("跟随系统") &&
            com.example.pachong.data.XNet.proxyOrNull() == null
        com.example.pachong.data.XProxyPrefs.save(ctx, " http://127.0.0.1:7891/path ", 7890)
        ok = ok && com.example.pachong.data.XProxyPrefs.host == "127.0.0.1" &&
            com.example.pachong.data.XProxyPrefs.port == 7891 &&
            com.example.pachong.data.XProxyPrefs.describe() == "手动代理 127.0.0.1:7891" &&
            com.example.pachong.data.XNet.proxyOrNull() != null
        val selector = java.net.ProxySelector.getDefault()
        val xProxy = selector?.select(java.net.URI("https://video.twimg.com/test"))?.firstOrNull()
        val xProxyOk = xProxy != null && xProxy.type() == java.net.Proxy.Type.HTTP &&
            xProxy.address() == java.net.InetSocketAddress("127.0.0.1", 7891)
        println("SELECTOR_XPROXY_OK=$xProxyOk address=${xProxy?.address()}")
        // 重新 init 应恢复手动代理设置
        com.example.pachong.data.XProxyPrefs.init(ctx)
        ok = ok && xProxyOk && com.example.pachong.data.XProxyPrefs.host == "127.0.0.1" &&
            com.example.pachong.data.XProxyPrefs.port == 7891
        com.example.pachong.data.XProxyPrefs.clear(ctx)
        ok = ok && com.example.pachong.data.XProxyPrefs.host.isEmpty() &&
            com.example.pachong.data.XProxyPrefs.describe().contains("跟随系统") &&
            com.example.pachong.data.XNet.proxyOrNull() == null &&
            java.net.ProxySelector.getDefault() !== selector
        println("XPROXY_OK=$ok")
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }

    if (mode == "xsingle") {
        val base = System.getProperty("test.base") ?: "http://127.0.0.1:18090"
        DownloadPrefs.chooseMode(DownloadPrefs.MODE_PRIVATE)
        val item = XItem(
            id = "2135661712451719216",
            title = "X单视频测试",
            author = "medalist_PR",
            media = listOf(
                XMedia(
                    type = "video",
                    url = "$base/s2.mp4",
                    width = 1280,
                    height = 720,
                    duration = 6.0,
                    qualities = listOf(
                        XQuality("1080P · 10.4 Mbps", "$base/s2.mp4", 10_400_000, 1920, 1080),
                        XQuality("360P · 0.8 Mbps", "$base/s2.mp4", 800_000, 640, 360)
                    )
                )
            )
        )
        DownloadManager.startXSingle(ctx, item, item.media[0].qualities[1])
        val deadline = System.currentTimeMillis() + 60_000
        var st = "timeout"
        while (System.currentTimeMillis() < deadline) {
            val t = DownloadManager.tasks.firstOrNull()
            if (t != null && (t.status == "done" || t.status == "error")) {
                st = t.status
                println("STATUS=${t.status} downloaded=${t.downloadedBytes} total=${t.totalBytes}")
                println("ERR=${t.errorMsg} NOTE=${t.note}")
                break
            }
            Thread.sleep(50)
        }
        val t = DownloadManager.tasks.firstOrNull()
        val src = File("data/s2.mp4")
        val out = t?.outputPath?.let { File(it) }
        val ok = t != null && st == "done" &&
            t.key == "x:video:2135661712451719216:360P · 0.8 Mbps" &&
            t.xQuality == "360P · 0.8 Mbps" && t.isX && !t.isXFolder &&
            t.url == "$base/s2.mp4" && t.currentUrl == "$base/s2.mp4" &&
            out != null && out.exists() && out.name == "X单视频测试_360P_0.8_Mbps.mp4" &&
            out.parentFile?.name == "x_2135661712451719216" &&
            sha256(out) == sha256(src) && out.length() == src.length() &&
            t.totalBytes == src.length() && t.downloadedBytes == src.length() &&
            t.outputUri.isEmpty() && t.note.isEmpty()
        println("OUT=${out?.absolutePath} NAME=${out?.name}")
        println("SIZE=${out?.length()} EXPECT=${src.length()} SHA_MATCH=${out != null && out.exists() && sha256(out) == sha256(src)}")
        println("XSINGLE_OK=$ok")
        // 完成后再次点击同一档位不应新建重复任务
        DownloadManager.startXSingle(ctx, item, item.media[0].qualities[1])
        Thread.sleep(300)
        println("TASKS_AFTER_RECLICK=${DownloadManager.tasks.size}")
        kotlin.system.exitProcess(if (ok && DownloadManager.tasks.size == 1) 0 else 1)
    }

    if (mode == "xsinglepause") {
        val base = System.getProperty("test.base") ?: "http://127.0.0.1:18090"
        DownloadPrefs.chooseMode(DownloadPrefs.MODE_PRIVATE)
        val item = XItem(
            id = "2135661712451719217",
            title = "X续传测试",
            media = listOf(
                XMedia(
                    type = "video",
                    url = "$base/media.bin",
                    qualities = listOf(XQuality("720P · 2.2 Mbps", "$base/media.bin", 2_200_000, 1280, 720))
                )
            )
        )
        DownloadManager.startXSingle(ctx, item, item.media[0].qualities[0])
        var paused = false
        var partialLen = 0L
        var resumeAt = 0L
        var pausedOk = false
        var st = "timeout"
        val deadline = System.currentTimeMillis() + 120_000
        while (System.currentTimeMillis() < deadline) {
            val t = DownloadManager.tasks.firstOrNull()
            if (t == null) {
                Thread.sleep(50)
                continue
            }
            if (!paused && t.status == "downloading" && t.downloadedBytes > 3_000_000) {
                DownloadManager.pause(t.key)
                paused = true
                Thread.sleep(600)
                partialLen = File(t.filePath).length()
                pausedOk = t.status == "paused" && partialLen > 3_000_000 && partialLen < File("data/media.bin").length()
                resumeAt = System.currentTimeMillis() + 200
                println("PAUSED at ${t.downloadedBytes}/${t.totalBytes} fileLen=$partialLen pausedOk=$pausedOk")
            }
            if (paused && resumeAt > 0 && System.currentTimeMillis() > resumeAt) {
                println("RESUMED at fileLen=${File(t.filePath).length()}")
                DownloadManager.resume(ctx, t.key, null)
                resumeAt = 0
            }
            if (t.status == "done" || t.status == "error") {
                st = t.status
                println("STATUS=${t.status} downloaded=${t.downloadedBytes} total=${t.totalBytes}")
                println("ERR=${t.errorMsg}")
                break
            }
            Thread.sleep(50)
        }
        val t = DownloadManager.tasks.firstOrNull()
        val src = File("data/media.bin")
        val out = t?.outputPath?.let { File(it) }
        val ok = st == "done" && pausedOk && out != null && out.exists() &&
            sha256(out) == sha256(src) && out.length() == src.length()
        println("SIZE=${out?.length()} EXPECT=${src.length()} SHA_MATCH=${out != null && out.exists() && sha256(out) == sha256(src)}")
        println("XSINGLE_PAUSE_OK=$ok")
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }

    if (mode == "xfolder" || mode == "xfolderGallery") {
        val base = System.getProperty("test.base") ?: "http://127.0.0.1:18090"
        val gallery = mode == "xfolderGallery"
        DownloadPrefs.chooseMode(if (gallery) DownloadPrefs.MODE_GALLERY else DownloadPrefs.MODE_PRIVATE)
        val item = XItem(
            id = "1600649710662213632",
            title = "X整组测试",
            author = "JocelynVLaidlaw",
            media = listOf(
                XMedia("photo", "$base/s1.jpg", width = 1320, height = 1006),
                XMedia("video", "$base/s2.mp4", qualities = listOf(XQuality("720P", "$base/s2.mp4", 2_200_000, 720, 1280))),
                XMedia("gif", "$base/s2.mp4", qualities = listOf(XQuality("GIF", "$base/s2.mp4"))),
                XMedia("photo", "$base/s2.jpg", width = 1280, height = 720)
            )
        )
        DownloadManager.startXFolder(ctx, item)
        val deadline = System.currentTimeMillis() + 60_000
        var st = "timeout"
        while (System.currentTimeMillis() < deadline) {
            val t = DownloadManager.tasks.firstOrNull()
            if (t != null && (t.status == "done" || t.status == "error")) {
                st = t.status
                println("STATUS=${t.status} downloaded=${t.downloadedBytes} total=${t.totalBytes}")
                println("ERR=${t.errorMsg}")
                println("NOTE=${t.note}")
                break
            }
            Thread.sleep(50)
        }
        val t = DownloadManager.tasks.firstOrNull()
        val sha1 = sha256(File("data/s1.jpg"))
        val sha2 = sha256(File("data/s2.jpg"))
        val shaMp4 = sha256(File("data/s2.mp4"))
        val expectedTotal = File("data/s1.jpg").length() + File("data/s2.jpg").length() + 2 * File("data/s2.mp4").length()
        if (gallery) {
            val dir = File(System.getProperty("test.gallerydir")!!)
            val names = dir.listFiles()?.map { it.name }?.sorted().orEmpty()
            println("GALLERY=" + names.joinToString(","))
            println("RELS=" + android.content.ContentResolver.history.joinToString(" ; ") {
                it.map["mime_type"] + "|" + it.map["relative_path"]
            })
            val ok = t != null && st == "done" &&
                t.key == "x:folder:1600649710662213632" && t.isXFolder && !t.isX &&
                t.xTweetId == "1600649710662213632" &&
                t.totalBytes == expectedTotal && t.downloadedBytes == expectedTotal &&
                names == listOf("动图_01.mp4", "图片_01.jpg", "图片_02.jpg", "视频_01.mp4") &&
                dir.listFiles()!!.any { it.name == "图片_01.jpg" && sha256(it) == sha1 } &&
                dir.listFiles()!!.any { it.name == "图片_02.jpg" && sha256(it) == sha2 } &&
                dir.listFiles()!!.any { it.name == "视频_01.mp4" && sha256(it) == shaMp4 } &&
                dir.listFiles()!!.any { it.name == "动图_01.mp4" && sha256(it) == shaMp4 } &&
                t.outputUris.size == 4 && t.filePath.isEmpty() &&
                t.note == "1 段视频 + GIF + 2 张图片 · 已保存到相册（视频在 Movies/GreyWolf）" &&
                !File(appDir, "Movies").walkTopDown().any { it.isFile }
            println("XFOLDER_GALLERY_OK=$ok")
            t?.key?.let { DownloadManager.remove(it) }
            Thread.sleep(400)
            val left = dir.listFiles()?.size ?: 0
            println("AFTER_REMOVE galleryLeft=$left tasks=${DownloadManager.tasks.size}")
            kotlin.system.exitProcess(if (ok && left == 0 && DownloadManager.tasks.isEmpty()) 0 else 1)
        } else {
            val dir = t?.outputPath?.let { File(it) }
            val names = dir?.listFiles()?.map { it.name }?.sorted().orEmpty()
            println("FILES=" + names.joinToString(",") + " DIR=${dir?.absolutePath}")
            val ok = t != null && st == "done" &&
                t.key == "x:folder:1600649710662213632" && t.isXFolder && !t.isX &&
                t.totalBytes == expectedTotal && t.downloadedBytes == expectedTotal &&
                dir != null && dir.isDirectory && dir.name == "X整组测试" &&
                dir.parentFile?.absolutePath == File(appDir, "Movies").absolutePath &&
                names == listOf("动图_01.mp4", "图片_01.jpg", "图片_02.jpg", "视频_01.mp4") &&
                sha256(File(dir, "图片_01.jpg")) == sha1 &&
                sha256(File(dir, "图片_02.jpg")) == sha2 &&
                sha256(File(dir, "视频_01.mp4")) == shaMp4 &&
                sha256(File(dir, "动图_01.mp4")) == shaMp4 &&
                t.filePath == dir.absolutePath && t.outputUri.isEmpty() && t.outputUris.isEmpty() &&
                t.note == "1 段视频 + GIF + 2 张图片 · 应用私有目录"
            println("XFOLDER_PRIVATE_OK=$ok")
            // 完成后再次点击不应新建重复任务
            DownloadManager.startXFolder(ctx, item)
            Thread.sleep(300)
            println("TASKS_AFTER_RECLICK=${DownloadManager.tasks.size}")
            kotlin.system.exitProcess(if (ok && DownloadManager.tasks.size == 1) 0 else 1)
        }
    }

    val tBvid = System.getProperty("test.bvid") ?: "BVtest"
    val tEp = (System.getProperty("test.ep") ?: "0").toLong()
    val tTitle = System.getProperty("test.title") ?: "测试视频"
    DownloadManager.startBili(ctx, tBvid, 123L, tEp, 80, tTitle, null)

    val deadline = System.currentTimeMillis() + 180_000
    var pauseRequested = false
    var resumeAt = 0L
    var finalStatus = "timeout"

    while (System.currentTimeMillis() < deadline) {
        val task = DownloadManager.tasks.firstOrNull()
        if (task == null) {
            Thread.sleep(50)
            continue
        }
        if (mode == "pause" && !pauseRequested && task.totalBytes > 0 &&
            task.downloadedBytes > task.totalBytes * 3 / 10 && task.status == "downloading"
        ) {
            DownloadManager.pause(task.key)
            pauseRequested = true
            resumeAt = System.currentTimeMillis() + 1500
            println("PAUSED at ${task.downloadedBytes}/${task.totalBytes}")
        }
        if (pauseRequested && resumeAt > 0 && System.currentTimeMillis() > resumeAt) {
            DownloadManager.resume(ctx, task.key, null)
            resumeAt = 0
            println("RESUMED")
        }
        if (mode == "pauseexit" && task.totalBytes > 0 && task.downloadedBytes > task.totalBytes * 4 / 10) {
            DownloadManager.pause(task.key)
            Thread.sleep(800)
            println("PAUSED_AND_EXIT done=${task.downloadedBytes} total=${task.totalBytes} fileLen=${File(task.filePath).length()}")
            System.exit(0)
        }
        if (task.status == "done" || task.status == "error") {
            finalStatus = task.status
            println("STATUS=${task.status} downloaded=${task.downloadedBytes} total=${task.totalBytes}")
            println("ERR=${task.errorMsg}")
            println("PATH=${task.outputPath}")
            break
        }
        Thread.sleep(50)
    }
    if (finalStatus == "timeout") println("STATUS=timeout")

    val out = File(appDir, "Movies/$expectedName")
    val source = File(System.getProperty("test.src"))
    if (out.exists()) {
        val a = sha256(out)
        val b = sha256(source)
        println("SIZE=${out.length()} EXPECT=${source.length()}")
        println("SHA_MATCH=${a == b}")
    } else {
        println("OUTPUT_MISSING")
    }
    System.exit(0)
}
