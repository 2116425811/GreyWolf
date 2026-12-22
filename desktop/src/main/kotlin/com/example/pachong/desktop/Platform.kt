package com.example.pachong.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.json.JSONArray
import org.json.JSONObject
import java.awt.Desktop
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

/** 本机数据目录：~/.greywolf（配置、浏览器登录态、缓存） */
object AppPaths {
    val home: File = File(System.getProperty("user.home"), ".greywolf").apply { mkdirs() }
    val configFile: File = File(home, "config.json")
    val browserProfile: File = File(home, "browser-profile")
    val cacheDir: File = File(home, "cache").apply { mkdirs() }
    val imageCacheDir: File = File(cacheDir, "img").apply { mkdirs() }
    val browserLog: File = File(home, "browser.log")
    val browserPid: File = File(home, "browser.pid")
    val defaultDownloadDir: File = File(System.getProperty("user.home"), "Downloads${File.separator}GreyWolf")
}

/** 桌面端设置（JSON 持久化） */
object AppConfig {
    var sessdata by mutableStateOf<String?>(null)
    var downloadDir by mutableStateOf(AppPaths.defaultDownloadDir)
    var theme by mutableStateOf("system") // system | light | dark
    var recentSearch by mutableStateOf<List<String>>(emptyList())

    fun load() {
        try {
            if (!AppPaths.configFile.exists()) return
            val json = JSONObject(AppPaths.configFile.readText())
            sessdata = json.optString("sessdata", "").takeIf { it.isNotEmpty() && it != "null" }
            val dir = json.optString("downloadDir", "")
            if (dir.isNotEmpty()) downloadDir = File(dir)
            theme = json.optString("theme", "system").takeIf { it in setOf("system", "light", "dark") } ?: "system"
            val arr = json.optJSONArray("recentSearch")
            if (arr != null) {
                recentSearch = (0 until arr.length()).mapNotNull { arr.optString(it, "").takeIf { s -> s.isNotEmpty() } }
            }
        } catch (_: Throwable) {
        }
    }

    fun save() {
        try {
            val json = JSONObject()
            json.put("sessdata", sessdata ?: "")
            json.put("downloadDir", downloadDir.absolutePath)
            json.put("theme", theme)
            json.put("recentSearch", JSONArray(recentSearch))
            AppPaths.configFile.writeText(json.toString(2))
        } catch (_: Throwable) {
        }
    }

    fun updateSessdata(value: String?) {
        sessdata = value?.takeIf { it.isNotEmpty() }
        save()
    }

    fun updateDownloadDir(dir: File) {
        downloadDir = dir
        dir.mkdirs()
        save()
    }

    fun updateTheme(value: String) {
        theme = value
        save()
    }

    fun addRecentSearch(keyword: String) {
        recentSearch = (listOf(keyword) + recentSearch.filter { it != keyword }).take(12)
        save()
    }
}

/** 封面图加载：内存 + 磁盘缓存，按来源补 Referer */
object ImageCache {
    private val mem = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean = size > 160
    }

    @Synchronized
    private fun memGet(url: String): ImageBitmap? = mem[url]

    @Synchronized
    private fun memPut(url: String, bmp: ImageBitmap) {
        mem[url] = bmp
    }

    fun loadBlocking(url: String): ImageBitmap? {
        if (url.isEmpty()) return null
        memGet(url)?.let { return it }
        val file = File(AppPaths.imageCacheDir, md5(url))
        val bytes = try {
            if (file.exists() && file.length() > 0) file.readBytes()
            else fetch(url)?.also { runCatching { file.writeBytes(it) }.getOrNull() }
        } catch (_: Throwable) {
            null
        } ?: return null
        val bmp = runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull() ?: return null
        memPut(url, bmp)
        return bmp
    }

    private fun fetch(url: String): ByteArray? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8000
            conn.readTimeout = 15000
            conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            )
            val host = url.substringAfter("://").substringBefore("/")
            val referer = when {
                host.contains("douyin") || host.contains("byteimg") || host.contains("douyinpic") || host.contains("snssdk") -> "https://www.douyin.com/"
                else -> "https://www.bilibili.com/"
            }
            conn.setRequestProperty("Referer", referer)
            if (conn.responseCode !in 200..299) return null
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }
}

object DesktopOps {
    fun openFile(path: String) {
        runCatching { Desktop.getDesktop().open(File(path)) }
    }

    fun openFolder(path: String) {
        val f = File(path)
        val dir = if (f.isDirectory) f else f.parentFile
        if (dir != null) runCatching { Desktop.getDesktop().open(dir) }
    }

    fun browse(url: String) {
        runCatching { Desktop.getDesktop().browse(URI(url)) }
    }

    /** 弹系统/ Swing 目录选择框；取消返回 null */
    fun chooseDirectory(current: File): File? {
        val chooser = javax.swing.JFileChooser(current).apply {
            fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
            dialogTitle = "选择下载保存目录"
        }
        return if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }
}

fun md5(text: String): String =
    MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

/** 去掉 Windows 文件名非法字符，限制长度 */
fun sanitizeFileName(name: String): String {
    val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]"), "_").replace(Regex("\\s+"), " ").trim().trimEnd('.')
    return cleaned.take(64).ifEmpty { "video" }
}

fun isWindows(): Boolean = System.getProperty("os.name").orEmpty().lowercase().contains("win")

fun formatBytes(n: Long): String = when {
    n >= 1L shl 30 -> String.format("%.2f GB", n / (1L shl 30).toDouble())
    n >= 1L shl 20 -> String.format("%.1f MB", n / (1L shl 20).toDouble())
    n >= 1L shl 10 -> String.format("%.0f KB", n / 1024.0)
    else -> "$n B"
}