package com.example.pachong.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pachong.data.DouyinItem
import com.example.pachong.data.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

enum class NavTab(val label: String) {
    Bili("热门"), Search("搜索"), Douyin("抖音"), Downloads("下载"), Settings("设置")
}

sealed interface DetailTarget {
    data class Bili(val video: VideoItem) : DetailTarget
    data class Douyin(val item: DouyinItem) : DetailTarget
}

class AppState {
    var tab by mutableStateOf(NavTab.Bili)
    var detail by mutableStateOf<DetailTarget?>(null)
    var toast by mutableStateOf<Pair<String, Long>?>(null)

    fun notify(msg: String) {
        toast = msg to System.nanoTime()
    }
}

@Composable
fun App(state: AppState) {
    val dark = when (AppConfig.theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    GreyWolfTheme(dark) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Row(Modifier.fillMaxSize()) {
                Sidebar(state)
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    val detail = state.detail
                    if (detail != null) {
                        when (detail) {
                            is DetailTarget.Bili -> BiliDetailScreen(state, detail.video)
                            is DetailTarget.Douyin -> DouyinDetailScreen(state, detail.item)
                        }
                    } else {
                        when (state.tab) {
                            NavTab.Bili -> BiliPopularScreen(state)
                            NavTab.Search -> SearchScreen(state)
                            NavTab.Douyin -> DouyinScreen(state)
                            NavTab.Downloads -> DownloadsScreen(state)
                            NavTab.Settings -> SettingsScreen(state)
                        }
                    }
                }
            }
            ToastHost(state)
        }
    }
}

@Composable
private fun ToastHost(state: AppState) {
    val toast = state.toast ?: return
    val msg = toast.first
    LaunchedEffect(toast.second) {
        delay(2600)
        if (state.toast?.second == toast.second) state.toast = null
    }
    Box(Modifier.fillMaxSize().padding(bottom = 30.dp), contentAlignment = Alignment.BottomCenter) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 6.dp
        ) {
            Text(msg, Modifier.padding(horizontal = 22.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Sidebar(state: AppState) {
    val activeCount = DownloadEngine.tasks.count { it.status == "pending" || it.status == "downloading" || it.status == "merging" }
    Column(
        Modifier.width(92.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface).padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("灰狼", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Text("GreyWolf", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(22.dp))
        NavItem(Icons.Default.Home, "热门", state.tab == NavTab.Bili && state.detail == null) {
            state.tab = NavTab.Bili; state.detail = null
        }
        NavItem(Icons.Default.Search, "搜索", state.tab == NavTab.Search && state.detail == null) {
            state.tab = NavTab.Search; state.detail = null
        }
        NavItem(Icons.Default.Movie, "抖音", state.tab == NavTab.Douyin && state.detail == null) {
            state.tab = NavTab.Douyin; state.detail = null
        }
        NavItem(Icons.Default.Download, "下载", state.tab == NavTab.Downloads && state.detail == null, badge = activeCount) {
            state.tab = NavTab.Downloads; state.detail = null
        }
        Spacer(Modifier.weight(1f))
        NavItem(Icons.Default.Settings, "设置", state.tab == NavTab.Settings && state.detail == null) {
            state.tab = NavTab.Settings; state.detail = null
        }
    }
}

@Composable
private fun NavItem(icon: ImageVector, label: String, selected: Boolean, badge: Int = 0, onClick: () -> Unit) {
    val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else Color.Transparent)
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box {
            Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
            if (badge > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 9.dp, y = (-6).dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                        .padding(horizontal = 4.dp)
                ) {
                    Text("$badge", fontSize = 9.sp, color = MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 11.sp, color = tint, fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal)
    }
}

// ==================== 通用组件 ====================

@Composable
fun ScreenHeader(title: String, subtitle: String = "", actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (subtitle.isNotEmpty()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

@Composable
fun RemoteImage(url: String, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    var bmp by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        if (url.isEmpty()) return@LaunchedEffect
        bmp = withContext(Dispatchers.IO) { ImageCache.loadBlocking(url) }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        val image = bmp
        if (image != null) {
            Image(bitmap = image, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = contentScale)
        }
    }
}

@Composable
fun CenterBox(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}