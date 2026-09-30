package com.example.pachong

import android.graphics.Bitmap
import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.ImageLoader
import coil.request.ImageRequest
import android.content.Context
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import com.example.pachong.ui.theme.PachongTheme
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// 带 Referer 的图片加载器（B站封面防盗链）
var biliImageLoader: ImageLoader? = null
fun getImageLoader(context: Context): ImageLoader {
    biliImageLoader?.let { return it }
    val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val req = chain.request().newBuilder()
                .header("Referer", "https://www.bilibili.com")
                .header("User-Agent", "Mozilla/5.0")
                .build()
            chain.proceed(req)
        }.build()
    biliImageLoader = ImageLoader.Builder(context)
        .okHttpClient { client }
        .build()
    return biliImageLoader!!
}

data class VideoItem(
    val title: String, val coverUrl: String, val bvid: String,
    val upName: String = "", val viewCount: Long = 0, val danmakuCount: Long = 0,
    val epId: Long = 0L,
    val episodes: List<Episode> = emptyList()
)

data class Episode(val epId: Long, val title: String, val bvid: String)

data class QualityOption(val qn: Int, val desc: String)

// 下载任务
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

object DownloadManager {
    val tasks = mutableStateListOf<DownloadTask>()
    private var lastUpdate = 0L

    fun start(context: android.content.Context, url: String, title: String, sessdata: String?) {
        if (tasks.any { it.url == url && it.status == "downloading" }) return
        val task = tasks.find { it.url == url } ?: DownloadTask(url, title).also { tasks.add(0, it) }
        task.status = "downloading"
        task.errorMsg = ""

        Thread {
            try {
                var downloadUrl = url
                if (url.contains("douyin")) {
                    val cookies = android.webkit.CookieManager.getInstance().getCookie("https://www.douyin.com/")
                    val nowmUrl = url.replace("/playwm/", "/play/")
                    val testConn = (java.net.URL(nowmUrl).openConnection() as java.net.HttpURLConnection)
                    testConn.requestMethod = "GET"
                    testConn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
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
                val conn = (java.net.URL(downloadUrl).openConnection() as java.net.HttpURLConnection)
                conn.requestMethod = "GET"
                val ua = if (url.contains("douyin"))
                    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
                else
                    "Mozilla/5.0"
                conn.setRequestProperty("User-Agent", ua)
                val referer = if (url.contains("douyin")) "https://www.douyin.com/" else "https://www.bilibili.com"
                conn.setRequestProperty("Referer", referer)
                conn.setRequestProperty("Accept", "*/*")
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
                conn.instanceFollowRedirects = true
                if (sessdata != null) conn.setRequestProperty("Cookie", "SESSDATA=$sessdata")
                if (url.contains("douyin")) {
                    val cookies = android.webkit.CookieManager.getInstance().getCookie("https://www.douyin.com/")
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
                val dir = java.io.File(context.getExternalFilesDir(null), "Movies").apply { mkdirs() }
                val safeName = title.replace(Regex("[\\/:*?\"<>|]"), "_").take(50)
                val file = java.io.File(dir, "$safeName.mp4")
                if (startByte == 0L) file.delete()

                val output = java.io.FileOutputStream(file, true) // append mode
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

    private fun copyToGallery(context: android.content.Context, file: java.io.File, name: String) {
        try {
            val resolver = context.contentResolver
            val collection = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                android.provider.MediaStore.Video.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
                put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_MOVIES}/Bili")
                    put(android.provider.MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(collection, values)!!
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                values.clear()
                values.put(android.provider.MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
        } catch (_: Exception) {}
    }

    fun pause(url: String) {
        tasks.find { it.url == url }?.status = "paused"
    }

    fun resume(context: android.content.Context, url: String, sessdata: String?) {
        val task = tasks.find { it.url == url } ?: return
        task.status = "downloading"
        start(context, url, task.title, sessdata)
    }

    fun remove(url: String) {
        val task = tasks.find { it.url == url }
        task?.let {
            it.status = "deleted"
            it.localFile?.delete()
        }
        tasks.removeAll { it.url == url }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val sp = getSharedPreferences("bili", MODE_PRIVATE)
        val savedSessdata = sp.getString("sessdata", null)
        setContent {
            PachongTheme {
                var sessdata by remember { mutableStateOf(savedSessdata) }
                // 路由栈：栈底是 home，栈顶是当前显示的页面
                val backStack = remember { mutableStateListOf("home") }
                var playerVideo by remember { mutableStateOf<VideoItem?>(null) }

                fun go(route: String) { backStack.add(route) }
                fun goPlayer(video: VideoItem) { playerVideo = video; backStack.add("player") }
                fun back() { if (backStack.size > 1) backStack.removeAt(backStack.size - 1) }

                // 物理返回键：弹栈
                BackHandler(enabled = backStack.size > 1) { back() }

                when (val route = backStack.last()) {
                    "login" -> LoginScreen(
                        onBack = { back() },
                        onLoggedIn = { cookie ->
                            sessdata = cookie
                            sp.edit().putString("sessdata", cookie).apply()
                            Toast.makeText(this@MainActivity, "登录成功", Toast.LENGTH_SHORT).show()
                            back()
                        }
                    )
                    "search" -> SearchScreen(
                        sessdata = sessdata,
                        onVideoClick = { goPlayer(it) },
                        onBack = { back() }
                    )
                    "download" -> DownloadScreen(
                        sessdata = sessdata,
                        onBack = { back() }
                    )
                    "player" -> playerVideo?.let { v ->
                        PlayerScreen(video = v, sessdata = sessdata, onBack = { back() })
                    }
                    else -> {
                        var homeTab by remember { mutableStateOf(0) }
                        Scaffold(
                            bottomBar = {
                                NavigationBar {
                                    NavigationBarItem(
                                        selected = homeTab == 0,
                                        onClick = { homeTab = 0 },
                                        icon = { Text("📺") },
                                        label = { Text("B站") }
                                    )
                                    NavigationBarItem(
                                        selected = homeTab == 1,
                                        onClick = { homeTab = 1 },
                                        icon = { Text("🎵") },
                                        label = { Text("抖音") }
                                    )
                                }
                            }
                        ) { padding ->
                            if (homeTab == 0) {
                                BiliListScreen(
                                    sessdata = sessdata,
                                    onVideoClick = { goPlayer(it) },
                                    onLoginClick = { go("login") },
                                    onSearchClick = { go("search") },
                                    onDownloadClick = { go("download") },
                                    modifier = Modifier.padding(padding)
                                )
                            } else {
                                DouyinScreen(modifier = Modifier.padding(padding))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BiliListScreen(sessdata: String?, onVideoClick: (VideoItem) -> Unit, onLoginClick: () -> Unit, onSearchClick: () -> Unit, onDownloadClick: () -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var videos by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        scope.launch {
            try {
                videos = withContext(Dispatchers.IO) { fetchPopularVideos(sessdata) }
                loading = false
            } catch (e: Exception) {
                errorMsg = e.message ?: "加载失败"
                loading = false
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("B站热门") }, actions = {
            TextButton(onClick = onSearchClick) { Text("搜索") }
            TextButton(onClick = onDownloadClick) { Text("下载") }
            TextButton(onClick = onLoginClick) {
                Text(if (sessdata == null) "登录" else "已登录")
            }
        })
    }) { padding ->
        when {
            loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            errorMsg.isNotEmpty() -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(errorMsg, color = Color.Red)
            }
            else -> LazyColumn(
                modifier = Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(videos) { v ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onVideoClick(v) },
                        shape = RoundedCornerShape(12.dp),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Column {
                            // 封面
                            AsyncImage(
                                model = v.coverUrl,
                                contentDescription = null,
                                modifier = Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                            )
                            // 文字信息
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(v.title, fontSize = 15.sp, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(6.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (v.upName.isNotEmpty()) {
                                        Text(v.upName, fontSize = 12.sp, color = Color.Gray)
                                    }
                                    if (v.viewCount > 0) {
                                        Spacer(Modifier.width(8.dp))
                                        Text("播放 ${formatCount(v.viewCount)}", fontSize = 12.sp, color = Color.Gray)
                                    }
                                    if (v.danmakuCount > 0) {
                                        Spacer(Modifier.width(8.dp))
                                        Text("弹幕 ${formatCount(v.danmakuCount)}", fontSize = 12.sp, color = Color.Gray)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(onBack: () -> Unit, onLoggedIn: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var qrBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var status by remember { mutableStateOf("正在生成二维码...") }
    var qrcodeKey by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        scope.launch {
            val (key, url) = withContext(Dispatchers.IO) { getLoginQr() }
            qrcodeKey = key
            qrBitmap = makeQrBitmap(url)
            status = "请用手机 B 站 App 扫码"
            while (true) {
                delay(2000)
                val (code, cookie) = withContext(Dispatchers.IO) { pollLogin(qrcodeKey) }
                when (code) {
                    0 -> { onLoggedIn(cookie ?: ""); break }
                    86090 -> status = "等待扫码..."
                    86101 -> status = "未扫描"
                    86038 -> status = "二维码失效，重新加载"
                    else -> status = "状态码 $code"
                }
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("扫码登录") },
            navigationIcon = { TextButton(onClick = onBack) { Text("← 返回") } })
    }) { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            qrBitmap?.let { Image(it, contentDescription = "登录二维码", modifier = Modifier.size(240.dp)) }
            Spacer(Modifier.height(20.dp))
            Text(status, fontSize = 16.sp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(sessdata: String?, onVideoClick: (VideoItem) -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var keyword by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }

    Scaffold(topBar = {
        TopAppBar(
            title = {
                OutlinedTextField(
                    value = keyword, onValueChange = { keyword = it },
                    placeholder = { Text("搜索 B 站视频") },
                    singleLine = true,
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            if (keyword.isNotBlank()) {
                                loading = true
                                scope.launch {
                                    try {
                                        results = withContext(Dispatchers.IO) { searchVideos(keyword, sessdata) }
                                    } catch (e: Exception) {
                                        results = emptyList()
                                        errorMsg = e.message ?: "搜索失败"
                                    }
                                    loading = false
                                }
                            }
                        }
                    ),
                    keyboardOptions = KeyboardOptions(
                        imeAction = ImeAction.Search
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        TextButton(onClick = {
                            if (keyword.isNotBlank()) {
                                loading = true
                                scope.launch {
                                    try {
                                        results = withContext(Dispatchers.IO) { searchVideos(keyword, sessdata) }
                                    } catch (e: Exception) {
                                        results = emptyList()
                                        errorMsg = e.message ?: "搜索失败"
                                    }
                                    loading = false
                                }
                            }
                        }) { Text("搜索") }
                    }
                )
            },
            navigationIcon = { TextButton(onClick = onBack) { Text("← 返回") } }
        )
    }) { padding ->
        when {
            loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            results.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (errorMsg.isNotEmpty()) Text(errorMsg, color = Color.Red)
                else Text("输入关键词搜索")
            }
            else -> LazyColumn(
                modifier = Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(results) { v ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onVideoClick(v) },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(
                                model = v.coverUrl,
                                contentDescription = null,
                                modifier = Modifier.size(160.dp, 100.dp).clip(RoundedCornerShape(8.dp))
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(v.title, fontSize = 15.sp, maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(end = 12.dp))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadScreen(sessdata: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    val tasks = DownloadManager.tasks

    Scaffold(topBar = {
        TopAppBar(title = { Text("下载管理") },
            navigationIcon = { TextButton(onClick = onBack) { Text("← 返回") } })
    }) { padding ->
        if (tasks.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("暂无下载任务")
            }
        } else {
            LazyColumn(
                modifier = Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(tasks) { task ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(task.title, fontSize = 14.sp, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(8.dp))
                            when (task.status) {
                                "downloading" -> {
                                    val progress = if (task.totalBytes > 0)
                                        task.downloadedBytes.toFloat() / task.totalBytes else 0f
                                    LinearProgressIndicator(
                                        progress = { progress },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Row {
                                        Text("${"%.1f".format(progress * 100)}%  ", fontSize = 12.sp, color = Color.Gray)
                                        Text("${task.downloadedBytes / 1024 / 1024}MB / ${task.totalBytes / 1024 / 1024}MB",
                                            fontSize = 12.sp, color = Color.Gray)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Row {
                                        TextButton(onClick = { DownloadManager.pause(task.url) }) { Text("暂停") }
                                        TextButton(onClick = { DownloadManager.remove(task.url) }) { Text("删除") }
                                    }
                                }
                                "paused" -> {
                                    LinearProgressIndicator(
                                        progress = { if (task.totalBytes > 0) task.downloadedBytes.toFloat() / task.totalBytes else 0f },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Row {
                                        TextButton(onClick = { DownloadManager.resume(context, task.url, sessdata) }) { Text("继续") }
                                        TextButton(onClick = { DownloadManager.remove(task.url) }) { Text("删除") }
                                    }
                                }
                                "done" -> {
                                    Text("已完成", fontSize = 12.sp, color = Color.Green)
                                    Spacer(Modifier.height(4.dp))
                                    Row {
                                        TextButton(onClick = {
                                            task.localFile?.let { file ->
                                                val uri = androidx.core.content.FileProvider.getUriForFile(
                                                    context, "${context.packageName}.fileprovider", file
                                                )
                                                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                                    setDataAndType(uri, "video/mp4")
                                                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                try { context.startActivity(intent) } catch (e: Exception) {
                                                    Toast.makeText(context, "没有找到播放器", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        }) { Text("打开文件") }
                                        TextButton(onClick = { DownloadManager.remove(task.url) }) { Text("删除") }
                                    }
                                }
                                "error" -> {
                                    Text("错误: ${task.errorMsg}", fontSize = 12.sp, color = Color.Red)
                                    Spacer(Modifier.height(4.dp))
                                    Row {
                                        TextButton(onClick = { DownloadManager.resume(context, task.url, sessdata) }) { Text("重试") }
                                        TextButton(onClick = { DownloadManager.remove(task.url) }) { Text("删除") }
                                    }
                                }
                                else -> {
                                    Row {
                                        TextButton(onClick = { DownloadManager.resume(context, task.url, sessdata) }) { Text("开始") }
                                        TextButton(onClick = { DownloadManager.remove(task.url) }) { Text("删除") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, UnstableApi::class)
@Composable
fun PlayerScreen(video: VideoItem, sessdata: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cid by remember { mutableStateOf(0L) }
    var qualities by remember { mutableStateOf<List<QualityOption>>(emptyList()) }
    var selectedQn by remember { mutableStateOf(if (sessdata != null) 80 else 32) }
    var playUrl by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf("") }
    var downloading by remember { mutableStateOf(false) }
    var showQualityMenu by remember { mutableStateOf(false) }

    var showDlMenu by remember { mutableStateOf(false) }
    var showEpMenu by remember { mutableStateOf(false) }
    var currentEpIndex by remember { mutableStateOf(0) }
    var currentEpId by remember { mutableStateOf(video.epId) }

    fun downloadWithQn(qn: Int) {
        scope.launch(Dispatchers.IO) {
            try {
                val dlUrl = resolvePlayUrl(video.bvid, cid, qn, sessdata, currentEpId)
                DownloadManager.start(context, dlUrl, video.title, sessdata)
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "已开始下载，去下载页查看", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "下载失败: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // 首次：拿 cid 和清晰度列表
    LaunchedEffect(video.bvid) {
        loading = true
        try {
            val (qList, c) = withContext(Dispatchers.IO) { getPlayQualities(video.bvid, sessdata, video.epId) }
            qualities = qList
            cid = c
            selectedQn = qList.firstOrNull { it.qn == selectedQn }?.qn ?: qList.first().qn
        } catch (e: Exception) {
            errorMsg = e.message ?: "解析失败"
            loading = false
        }
    }

    // 根据 cid + 清晰度 + 集数加载播放地址
    LaunchedEffect(cid, selectedQn, currentEpId) {
        if (cid == 0L && currentEpId == 0L) return@LaunchedEffect
        loading = true
        try {
            playUrl = withContext(Dispatchers.IO) { resolvePlayUrl(video.bvid, cid, selectedQn, sessdata, currentEpId) }
            errorMsg = ""
        } catch (e: Exception) {
            errorMsg = e.message ?: "加载失败"
        }
        loading = false
    }

    val exoPlayer = remember(playUrl) {
        if (playUrl == null) null else {
            val httpFactory = DefaultHttpDataSource.Factory().setDefaultRequestProperties(
                buildMap {
                    put("User-Agent", "Mozilla/5.0")
                    put("Referer", "https://www.bilibili.com")
                    if (sessdata != null) put("Cookie", "SESSDATA=$sessdata")
                }
            )
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
                .build().apply {
                    setMediaItem(MediaItem.fromUri(playUrl!!))
                    prepare()
                    playWhenReady = true
                }
        }
    }
    DisposableEffect(playUrl) { onDispose { exoPlayer?.release() } }

    val currentQnDesc = qualities.firstOrNull { it.qn == selectedQn }?.desc ?: "${selectedQn}P"

    // 进入播放页：全屏沉浸
    DisposableEffect(Unit) {
        val activity = context as android.app.Activity
        val window = activity.window
        val original = window.decorView.systemUiVisibility
        window.decorView.systemUiVisibility = (
            android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
            or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        )
        onDispose {
            window.decorView.systemUiVisibility = original
        }
    }

    var showControls by remember { mutableStateOf(true) }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .clickable { showControls = !showControls }
    ) {
        when {
            loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            errorMsg.isNotEmpty() -> Column(
                Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("播放失败", color = Color.White, fontSize = 18.sp)
                Spacer(Modifier.height(8.dp))
                Text(errorMsg, color = Color(0xFFFF6B6B), fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                TextButton(onClick = onBack) { Text("返回") }
            }
            exoPlayer != null -> AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = true
                        setShowNextButton(false)
                        setShowPreviousButton(false)
                        resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        // 顶部控制栏（点视频切换显示）
        if (showControls) {
            Row(
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack) {
                    Text("←", color = Color.White, fontSize = 20.sp)
                }
                Text(
                    video.title, color = Color.White, fontSize = 14.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                if (video.episodes.isNotEmpty()) {
                    TextButton(onClick = { showEpMenu = true }) {
                        Text("第${currentEpIndex + 1}话", color = Color.White, fontSize = 13.sp)
                    }
                    DropdownMenu(expanded = showEpMenu, onDismissRequest = { showEpMenu = false }) {
                        video.episodes.forEachIndexed { index, ep ->
                            DropdownMenuItem(
                                text = { Text("第${index + 1}话 ${ep.title}") },
                                onClick = {
                                    currentEpIndex = index
                                    currentEpId = ep.epId
                                    showEpMenu = false
                                }
                            )
                        }
                    }
                }
                TextButton(onClick = { showQualityMenu = true }) {
                    Text(currentQnDesc, color = Color.White, fontSize = 13.sp)
                }
                DropdownMenu(expanded = showQualityMenu, onDismissRequest = { showQualityMenu = false }) {
                    qualities.forEach { q ->
                        DropdownMenuItem(
                            text = { Text(q.desc) },
                            onClick = {
                                selectedQn = q.qn
                                showQualityMenu = false
                            }
                        )
                    }
                }
                if (downloading) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp).padding(end = 8.dp), color = Color.White)
                } else {
                    TextButton(onClick = { showDlMenu = true }) { Text("下载", color = Color.White, fontSize = 13.sp) }
                    DropdownMenu(expanded = showDlMenu, onDismissRequest = { showDlMenu = false }) {
                        qualities.forEach { q ->
                            DropdownMenuItem(
                                text = { Text("${q.desc} 下载") },
                                onClick = {
                                    showDlMenu = false
                                    downloadWithQn(q.qn)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DouyinScreen(modifier: Modifier = Modifier) {
    var inputUrl by remember { mutableStateOf("") }
    var webViewUrl by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<android.webkit.WebView?>(null) }
    val context = LocalContext.current

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp)
    ) {
        Text("抖音视频解析", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text("粘贴抖音分享链接，加载后点提取下载", color = Color.Gray, fontSize = 13.sp)
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = inputUrl,
            onValueChange = { inputUrl = it },
            label = { Text("分享链接") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2
        )
        Spacer(Modifier.height(12.dp))
        Row {
            Button(
                onClick = {
                    if (inputUrl.isNotBlank()) {
                        val urlRegex = Regex("https?://[^\\s，。]+")
                        val url = urlRegex.find(inputUrl)?.value ?: inputUrl.trim()
                        webViewUrl = url
                    }
                },
                modifier = Modifier.weight(1f)
            ) { Text("加载页面") }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    if (webViewRef == null) {
                        Toast.makeText(context, "请先加载页面", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    val awemeId = Regex("modal_id=(\\d+)").find(inputUrl)?.groupValues?.get(1)
                        ?: Regex("video/(\\d+)").find(inputUrl)?.groupValues?.get(1)
                        ?: ""
                    if (awemeId.isEmpty()) {
                        Toast.makeText(context, "无法识别视频ID", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    Toast.makeText(context, "解析中...", Toast.LENGTH_SHORT).show()
                    Thread {
                        try {
                            val shareUrl = "https://www.iesdouyin.com/share/video/$awemeId"
                            val conn = java.net.URL(shareUrl).openConnection() as java.net.HttpURLConnection
                            conn.requestMethod = "GET"
                            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.0 Mobile/15E148 Safari/604.1")
                            conn.connectTimeout = 10000
                            val html = conn.inputStream.bufferedReader().readText()
                            conn.disconnect()
                            // 找RENDER_DATA
                            val m = Regex("""id="RENDER_DATA"[^>]*>([^<]+)""").find(html)
                            if (m != null) {
                                val data = java.net.URLDecoder.decode(m.groupValues[1], "UTF-8")
                                val j = org.json.JSONObject(data)
                                var foundUrl = ""
                                val keys = j.keys()
                                while (keys.hasNext()) {
                                    val page = j.getJSONObject(keys.next())
                                    val items = if (page.has("item_list")) page.getJSONArray("item_list")
                                        else null
                                    if (items != null && items.length() > 0) {
                                        val item = items.getJSONObject(0)
                                        val video = item.getJSONObject("video")
                                        val playAddr = video.getJSONObject("play_addr")
                                        val urls = playAddr.getJSONArray("url_list")
                                        foundUrl = urls.getString(0)
                                        break
                                    }
                                }
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    if (foundUrl.startsWith("http")) {
                                        Toast.makeText(context, "找到无水印视频", Toast.LENGTH_SHORT).show()
                                        DownloadManager.start(context, foundUrl, "抖音视频", null)
                                    } else {
                                        Toast.makeText(context, "未找到视频地址", Toast.LENGTH_LONG).show()
                                    }
                                }
                            } else {
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    Toast.makeText(context, "没找到RENDER_DATA", Toast.LENGTH_LONG).show()
                                }
                            }
                        } catch (e: Exception) {
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                Toast.makeText(context, "错误: " + e.message, Toast.LENGTH_LONG).show()
                            }
                        }
                    }.start()
                },
                modifier = Modifier.weight(1f)
            ) { Text("提取下载") }
        }

        Spacer(Modifier.height(16.dp))
        if (webViewUrl != null) {
            AndroidView(
                factory = { ctx ->
                    android.webkit.WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
                        setDownloadListener { url, _, _, _, _ ->
                            DownloadManager.start(context, url, "抖音视频", null)
                        }
                        webViewClient = object : android.webkit.WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                                val url = request?.url?.toString() ?: return false
                                if (!url.startsWith("http://") && !url.startsWith("https://")) return true
                                if (url.contains("modal_id=")) {
                                    val id = Regex("modal_id=(\\d+)").find(url)?.value?.substring(9)
                                    if (id != null) {
                                        view?.loadUrl("https://www.iesdouyin.com/share/video/$id/")
                                        return true
                                    }
                                }
                                return false
                            }
                        }
                        webViewRef = this
                        loadUrl(webViewUrl!!)
                    }
                },
                modifier = Modifier.fillMaxWidth().height(300.dp)
            )
            Spacer(Modifier.height(8.dp))
            Text("如果视频没自动播放，先点视频播放，再点提取下载", color = Color.Gray, fontSize = 12.sp)
        }
    }
}

data class DouyinVideo(val title: String, val cover: String, val playUrl: String)





private fun biliGet(urlStr: String, sessdata: String? = null): JSONObject {
    val conn = (URL(urlStr).openConnection() as HttpURLConnection)
    conn.requestMethod = "GET"
    conn.setRequestProperty("User-Agent", "Mozilla/5.0")
    conn.setRequestProperty("Referer", "https://www.bilibili.com")
    if (sessdata != null) conn.setRequestProperty("Cookie", "SESSDATA=$sessdata")
    conn.connectTimeout = 10000
    conn.readTimeout = 10000
    return JSONObject(conn.inputStream.bufferedReader().readText())
}

fun fetchPopularVideos(sessdata: String?): List<VideoItem> {
    val json = biliGet("https://api.bilibili.com/x/web-interface/popular?ps=20&pn=1", sessdata)
    val list = json.getJSONObject("data").getJSONArray("list")
    return (0 until list.length()).map { i ->
        val item = list.getJSONObject(i)
        val owner = item.optJSONObject("owner")
        val stat = item.optJSONObject("stat")
        VideoItem(
            title = item.getString("title"),
            coverUrl = item.getString("pic"),
            bvid = item.getString("bvid"),
            upName = owner?.optString("name") ?: "",
            viewCount = stat?.optLong("view") ?: 0,
            danmakuCount = stat?.optLong("danmu") ?: 0
        )
    }
}

fun formatCount(n: Long): String {
    return when {
        n >= 100000000 -> String.format("%.1f亿", n / 100000000.0)
        n >= 10000 -> String.format("%.1f万", n / 10000.0)
        else -> n.toString()
    }
}

fun getPlayQualities(bvid: String, sessdata: String?, epId: Long = 0L): Pair<List<QualityOption>, Long> {
    if (epId > 0L) {
        // 番剧：用 fnval=404 (DASH) 获取所有清晰度包括4K
        val probe = biliGet(
            "https://api.bilibili.com/pgc/player/web/playurl?ep_id=$epId&qn=127&fnval=404",
            sessdata
        )
        val pcode = probe.optInt("code", -1)
        if (pcode != 0) throw Exception("code=$pcode: ${probe.optString("message")}")
        val data = probe.optJSONObject("result") ?: throw Exception("无清晰度数据")
        val qns = data.getJSONArray("accept_quality")
        val descs = data.getJSONArray("accept_description")
        val list = (0 until qns.length()).map { i ->
            QualityOption(qns.getInt(i), descs.getString(i))
        }.filter { it.qn >= 32 }
        return list to 0L
    }
    val cid = biliGet("https://api.bilibili.com/x/web-interface/view?bvid=$bvid", sessdata)
        .getJSONObject("data").getLong("cid")
    val probe = biliGet(
        "https://api.bilibili.com/x/player/playurl?bvid=$bvid&cid=$cid&qn=80&fnval=1&platform=html5&high_quality=1",
        sessdata
    )
    val data = probe.getJSONObject("data")
    val qns = data.getJSONArray("accept_quality")
    val descs = data.getJSONArray("accept_description")
    val list = (0 until qns.length()).map { i ->
        QualityOption(qns.getInt(i), descs.getString(i))
    }.filter { it.qn >= 32 }
    return list to cid
}

fun resolvePlayUrl(bvid: String, cid: Long, qn: Int, sessdata: String?, epId: Long = 0L): String {
    if (epId > 0L) {
        // 播放用 fnval=1 (MP4)，保证音视频完整
        val json = biliGet("https://api.bilibili.com/pgc/player/web/playurl?ep_id=$epId&qn=$qn&fnval=1", sessdata)
        val pcode = json.optInt("code", -999)
        if (pcode != 0) throw Exception("code=$pcode: ${json.optString("message")}")
        val result = json.optJSONObject("result") ?: throw Exception("无播放数据")
        return result.getJSONArray("durl").getJSONObject(0).getString("url")
    }
    // 普通视频用 MP4 格式
    val json = biliGet(
        "https://api.bilibili.com/x/player/playurl?bvid=$bvid&cid=$cid&qn=$qn&fnval=1&platform=html5&high_quality=1",
        sessdata
    )
    return json.getJSONObject("data").getJSONArray("durl").getJSONObject(0).getString("url")
}

fun getLoginQr(): Pair<String, String> {
    val json = biliGet("https://passport.bilibili.com/x/passport-login/web/qrcode/generate")
    val data = json.getJSONObject("data")
    return data.getString("qrcode_key") to data.getString("url")
}

// ===== WBI 签名（B站搜索需要）=====
private val wbiMixinKeyEncTab = intArrayOf(
    46,47,18,2,53,8,23,32,15,50,10,31,58,3,45,35,27,43,5,49,
    33,9,42,19,29,28,14,39,12,38,41,13,37,48,7,16,24,55,40,61,
    26,17,0,1,60,51,30,4,22,25,54,21,56,59,6,63,57,62,11,36,
    20,34,44,52
)

private var wbiImgKey: String? = null
private var wbiSubKey: String? = null

private fun getWbiKeys(): Pair<String, String> {
    if (wbiImgKey != null && wbiSubKey != null) return wbiImgKey!! to wbiSubKey!!
    val nav = biliGet("https://api.bilibili.com/x/web-interface/nav")
    val wbiImg = nav.getJSONObject("data").getJSONObject("wbi_img")
    val imgUrl = wbiImg.getString("img_url")
    val subUrl = wbiImg.getString("sub_url")
    wbiImgKey = imgUrl.substringAfterLast("/").substringBefore(".")
    wbiSubKey = subUrl.substringAfterLast("/").substringBefore(".")
    return wbiImgKey!! to wbiSubKey!!
}

private fun getMixinKey(imgKey: String, subKey: String): String {
    val raw = imgKey + subKey
    return wbiMixinKeyEncTab.map { raw[it] }.joinToString("").substring(0, 32)
}

private fun wbiSign(params: MutableMap<String, String>): String {
    val (imgKey, subKey) = getWbiKeys()
    val mixinKey = getMixinKey(imgKey, subKey)
    params["wts"] = (System.currentTimeMillis() / 1000).toString()
    val sorted = params.toSortedMap()
    val query = sorted.map { (k, v) ->
        "$k=" + java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")
    }.joinToString("&")
    val md5 = java.security.MessageDigest.getInstance("MD5")
    val hash = md5.digest((query + mixinKey).toByteArray()).joinToString("") { "%02x".format(it) }
    return "$query&w_rid=$hash"
}

fun searchVideos(keyword: String, sessdata: String?): List<VideoItem> {
    val buvid3 = try {
        val spi = biliGet("https://api.bilibili.com/x/frontend/finger/spi")
        spi.getJSONObject("data").getString("b_3")
    } catch (e: Exception) { "" }

    val cookie = buildString {
        if (buvid3.isNotEmpty()) append("buvid3=$buvid3")
        if (sessdata != null) {
            if (isNotEmpty()) append("; ")
            append("SESSDATA=$sessdata")
        }
    }

    val results = mutableListOf<VideoItem>()

    // 搜番剧（带wbi签名）- 放前面
    try {
        val params = mutableMapOf(
            "search_type" to "media_bangumi",
            "keyword" to keyword,
            "page" to "1"
        )
        val signed = wbiSign(params)
        val b = doSearchBangumiWithCookie("https://api.bilibili.com/x/web-interface/search/type?$signed", cookie, "[番剧]")
        results.addAll(0, b)
    } catch (e: Exception) {}

    // 搜电影/影视
    try {
        val params = mutableMapOf(
            "search_type" to "media_ft",
            "keyword" to keyword,
            "page" to "1"
        )
        val signed = wbiSign(params)
        val b = doSearchBangumiWithCookie("https://api.bilibili.com/x/web-interface/search/type?$signed", cookie, "[番剧]")
        results.addAll(0, b)
    } catch (e: Exception) {}

    // 搜视频（带wbi签名）
    try {
        val params = mutableMapOf(
            "search_type" to "video",
            "keyword" to keyword,
            "page" to "1"
        )
        val signed = wbiSign(params)
        val v = doSearchWithCookie("https://api.bilibili.com/x/web-interface/search/type?$signed", cookie)
        results.addAll(v)
    } catch (e: Exception) {}

    if (results.isEmpty()) throw Exception("未找到相关内容")
    return results
}

private fun doSearchWithCookie(url: String, cookie: String): List<VideoItem> {
    val conn = (URL(url).openConnection() as HttpURLConnection)
    conn.requestMethod = "GET"
    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
    conn.setRequestProperty("Referer", "https://search.bilibili.com")
    if (cookie.isNotEmpty()) conn.setRequestProperty("Cookie", cookie)
    conn.connectTimeout = 10000
    conn.readTimeout = 10000
    val json = JSONObject(conn.inputStream.bufferedReader().readText())
    if (json.getInt("code") != 0) throw Exception("${json.optString("message")}")
    val list = json.getJSONObject("data").getJSONArray("result")
    return (0 until list.length()).map { i ->
        val item = list.getJSONObject(i)
        var pic = item.getString("pic")
        if (pic.startsWith("//")) pic = "https:$pic"
        VideoItem(
            title = item.getString("title").replace("<em class=\"keyword\">", "").replace("</em>", ""),
            coverUrl = pic,
            bvid = item.getString("bvid"),
            upName = item.optString("author"),
            viewCount = item.optLong("play"),
            danmakuCount = item.optLong("video_review")
        )
    }
}

private fun doSearchBangumiWithCookie(url: String, cookie: String, label: String = "[番剧]"): List<VideoItem> {
    val conn = (URL(url).openConnection() as HttpURLConnection)
    conn.requestMethod = "GET"
    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
    conn.setRequestProperty("Referer", "https://search.bilibili.com")
    if (cookie.isNotEmpty()) conn.setRequestProperty("Cookie", cookie)
    conn.connectTimeout = 10000
    conn.readTimeout = 10000
    val json = JSONObject(conn.inputStream.bufferedReader().readText())
    if (json.getInt("code") != 0) return emptyList()
    val data = json.optJSONObject("data") ?: return emptyList()
    val list = data.optJSONArray("result") ?: return emptyList()
    return (0 until list.length()).map { i ->
        val item = list.getJSONObject(i)
        var pic = item.optString("cover")
        if (pic.startsWith("//")) pic = "https:$pic"
        val title = item.getString("title").replace("<em class=\"keyword\">", "").replace("</em>", "")
        val seasonId = item.optLong("season_id", 0L)
        val (bvid, epId, eps) = if (seasonId > 0) getBangumiEpInfo(seasonId, cookie) else Triple("", 0L, emptyList())
        VideoItem(
            title = "$title $label",
            coverUrl = pic,
            bvid = bvid,
            upName = item.optString("styles"),
            viewCount = 0,
            danmakuCount = 0,
            epId = epId,
            episodes = eps
        )
    }.filter { it.epId > 0L }
}

private fun getBangumiEpInfo(seasonId: Long, cookie: String): Triple<String, Long, List<Episode>> {
    return try {
        val conn = (URL("https://api.bilibili.com/pgc/view/web/season?season_id=$seasonId").openConnection() as HttpURLConnection)
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        conn.setRequestProperty("Referer", "https://www.bilibili.com")
        if (cookie.isNotEmpty()) conn.setRequestProperty("Cookie", cookie)
        val json = JSONObject(conn.inputStream.bufferedReader().readText())
        val result = json.optJSONObject("result") ?: return Triple("", 0L, emptyList())
        val epArray = result.optJSONArray("episodes") ?: return Triple("", 0L, emptyList())
        val eps = (0 until epArray.length()).map { i ->
            val ep = epArray.getJSONObject(i)
            Episode(ep.optLong("ep_id", 0L), ep.optString("long_title").ifEmpty { ep.optString("title") }, ep.optString("bvid"))
        }
        if (eps.isNotEmpty()) Triple(eps[0].bvid, eps[0].epId, eps)
        else Triple("", 0L, emptyList())
    } catch (e: Exception) { Triple("", 0L, emptyList()) }
}
fun pollLogin(qrcodeKey: String): Pair<Int, String?> {
    val conn = (URL("https://passport.bilibili.com/x/passport-login/web/qrcode/poll?qrcode_key=$qrcodeKey").openConnection() as HttpURLConnection)
    conn.requestMethod = "GET"
    conn.setRequestProperty("User-Agent", "Mozilla/5.0")
    conn.setRequestProperty("Referer", "https://www.bilibili.com")
    val json = JSONObject(conn.inputStream.bufferedReader().readText())
    val code = json.getJSONObject("data").getInt("code")
    var sessdata: String? = null
    if (code == 0) {
        val cookies = conn.headerFields["Set-Cookie"]
        cookies?.forEach { c ->
            if (c.startsWith("SESSDATA=")) sessdata = c.substringAfter("SESSDATA=").substringBefore(";")
        }
    }
    return code to sessdata
}

fun makeQrBitmap(text: String): ImageBitmap {
    val writer = QRCodeWriter()
    val bitMatrix = writer.encode(text, BarcodeFormat.QR_CODE, 512, 512)
    val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.RGB_565)
    for (x in 0 until 512) for (y in 0 until 512) {
        bmp.setPixel(x, y, if (bitMatrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    }
    return bmp.asImageBitmap()
}
