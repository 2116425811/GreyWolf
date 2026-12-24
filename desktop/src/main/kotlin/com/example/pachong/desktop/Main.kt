package com.example.pachong.desktop

import androidx.compose.runtime.remember
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.example.pachong.data.BiliApi
import java.io.File
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    AppConfig.load()
    if (args.isNotEmpty()) {
        when (args[0]) {
            "--version" -> {
                println("GreyWolf Desktop 1.0.3")
                return
            }
            "--dytest" -> {
                runDyTest(args.drop(1).joinToString(" "))
                exitProcess(0)
            }
            "--dyimgtest" -> {
                runDySlidesCli(args.drop(1).joinToString(" "))
                exitProcess(0)
            }
            "--dlbili" -> {
                runBiliCli(args.getOrNull(1).orEmpty(), args.getOrNull(2)?.toIntOrNull())
                exitProcess(0)
            }
            "--mergetest" -> {
                val v = File(args.getOrNull(1).orEmpty())
                val a = File(args.getOrNull(2).orEmpty())
                val out = File(args.getOrNull(3).orEmpty())
                println("ffmpeg=${Ffmpeg.path}")
                val (ok, log) = Ffmpeg.merge(v, a.takeIf { it.exists() && it.length() > 0 }, out)
                println("merge ok=$ok log=$log out=${out.length()}")
                exitProcess(if (ok) 0 else 1)
            }
        }
    }
    application {
        val state = remember { AppState() }
        val windowState = rememberWindowState(width = 1280.dp, height = 820.dp)
        Window(
            onCloseRequest = {
                runCatching { DouyinBrowser.closeSession() }
                exitApplication()
            },
            title = "灰狼 GreyWolf",
            state = windowState,
            icon = painterResource("icon.png")
        ) {
            window.minimumSize = java.awt.Dimension(1040, 700)
            App(state)
        }
    }
}

/** 命令行自测：不打开窗口，直接用 CDP 解析并打印结果（调试用） */
private fun runDyTest(text: String) {
    try {
        println("browser=${BrowserLauncher.findBrowser()}")
        val r = DouyinDesktop.resolve(text) { println("[progress] $it") }
        r.items.forEach { item ->
            println("OK title=${item.title}")
            println("   author=${item.author} default=${item.quality}${if (item.isSlides) " (slides=${item.images.size})" else ""}")
            if (item.isSlides) {
                item.images.forEachIndexed { i, im ->
                    println("   - [${i + 1}] ${im.width}x${im.height} img=${im.url.take(90)}")
                    if (im.videoUrl.isNotEmpty()) println("         实况=${im.videoUrl.take(90)}")
                }
            } else {
                item.qualities.forEach { println("   - ${it.label}  ${it.url.take(90)}") }
            }
        }
        r.errors.forEach { println("ERR $it") }
    } catch (t: Throwable) {
        println("FATAL ${t.message}")
        t.printStackTrace()
    } finally {
        DouyinBrowser.closeSession()
    }
}

/** 命令行自测：解析一条图文作品并走下载引擎把图片存到下载目录（调试用） */
private fun runDySlidesCli(text: String) {
    try {
        val r = DouyinDesktop.resolve(text) { println("[progress] $it") }
        r.errors.forEach { println("ERR $it") }
        val item = r.items.firstOrNull { it.isSlides } ?: run { println("NO_SLIDES"); return }
        println("SLIDES title=${item.title} count=${item.images.size} live=${item.images.count { it.videoUrl.isNotEmpty() }}")
        DownloadEngine.startDouyinSlides(item.title, item.awemeId, item.images)
        val t = DownloadEngine.tasks.first()
        val deadline = System.currentTimeMillis() + 180_000
        var last = ""
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(300)
            val line = "${t.status} ${t.downloadedBytes}/${t.totalBytes} err=${t.errorMsg}"
            if (line != last) { println(line); last = line }
            if (t.status == "done" || t.status == "error") break
        }
        println("output=${t.outputPath}")
        val dir = File(t.outputPath)
        if (dir.isDirectory) dir.listFiles()?.sortedBy { it.name }?.forEach { println("   ${it.name} ${it.length()} bytes") }
    } catch (t: Throwable) {
        println("FATAL ${t.message}")
        t.printStackTrace()
    } finally {
        DouyinBrowser.closeSession()
    }
}

/** 命令行自测：走与界面相同的下载引擎下载一个 B站视频（调试用） */
private fun runBiliCli(bvid: String, qnArg: Int?) {
    try {
        val (qs, cid) = BiliApi.getPlayQualities(bvid, AppConfig.sessdata, 0L, 0L)
        println("qualities=" + qs.joinToString { "${it.qn}:${it.desc}" } + " cid=$cid ffmpeg=${Ffmpeg.path}")
        if (qs.isEmpty()) return
        val qn = qnArg ?: qs.first().qn
        DownloadEngine.startBili(bvid, cid, 0L, qn, "cli_$bvid", AppConfig.sessdata)
        val t = DownloadEngine.tasks.first()
        val deadline = System.currentTimeMillis() + 180_000
        var last = ""
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(400)
            val line = "${t.status} ${t.downloadedBytes}/${t.totalBytes} note=${t.note} err=${t.errorMsg}"
            if (line != last) {
                println(line)
                last = line
            }
            if (t.status == "done" || t.status == "error") break
        }
        println("output=${t.outputPath}")
    } catch (t: Throwable) {
        println("FATAL ${t.message}")
    }
}