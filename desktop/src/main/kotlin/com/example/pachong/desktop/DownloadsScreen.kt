package com.example.pachong.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun DownloadsScreen(state: AppState) {
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("下载管理", "保存到：${AppConfig.downloadDir.absolutePath}") {
            OutlinedButton(onClick = {
                AppConfig.downloadDir.mkdirs()
                DesktopOps.openFolder(AppConfig.downloadDir.absolutePath)
            }) { Text("打开下载目录") }
        }
        val tasks = DownloadEngine.tasks
        if (tasks.isEmpty()) {
            CenterBox {
                Text("暂无下载任务", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "在 B站 / 抖音 详情页选择清晰度后点「下载」",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(tasks, key = { it.key }) { t -> TaskCard(state, t) }
            }
        }
    }
}

@Composable
private fun TaskCard(state: AppState, t: DlTask) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        t.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.size(2.dp))
                    Text(
                        if (t.isBili) {
                            "B站 · ${if (t.epId > 0) "ep${t.epId}" else t.bvid} · q${t.qn}"
                        } else {
                            "抖音 · ${t.dyQuality.ifEmpty { "原画" }}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusBadge(t.status)
            }

            when (t.status) {
                "downloading", "merging", "pending" -> {
                    val pct = if (t.totalBytes > 0) (t.downloadedBytes.toFloat() / t.totalBytes).coerceIn(0f, 1f) else null
                    if (t.status == "merging" || pct == null) ThinProgress(null) else ThinProgress(pct)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val statusWord = when (t.status) {
                            "merging" -> "正在用 ffmpeg 合并音视频…"
                            "pending" -> "排队中…"
                            else -> "${formatBytes(t.downloadedBytes)} / ${if (t.totalBytes > 0) formatBytes(t.totalBytes) else "…"} · ${formatBytes(t.speedBps)}/s"
                        }
                        Text(
                            statusWord,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        if (pct != null && t.status == "downloading") {
                            Text("${(pct * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                "done" -> {
                    Text(
                        "${formatBytes(t.totalBytes)} · ${t.outputPath}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (t.note.isNotEmpty()) {
                Text(t.note, style = MaterialTheme.typography.bodySmall, color = Color(0xFFD97706))
            }
            if (t.status == "error" && t.errorMsg.isNotEmpty()) {
                Text(t.errorMsg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                when (t.status) {
                    "downloading", "merging", "pending" -> TextButton(onClick = { DownloadEngine.cancel(t) }) { Text("取消") }
                    "error" -> {
                        Button(onClick = { DownloadEngine.retry(t, AppConfig.sessdata) }) { Text("重试") }
                        TextButton(onClick = { DownloadEngine.remove(t, false) }) { Text("移除") }
                    }
                    "done" -> {
                        if (t.isSlides) {
                            OutlinedButton(onClick = { DesktopOps.openFolder(t.outputPath) }) { Text("打开文件夹") }
                        } else {
                            OutlinedButton(onClick = { DesktopOps.openFile(t.outputPath) }) { Text("打开文件") }
                            TextButton(onClick = { DesktopOps.openFolder(t.outputPath) }) { Text("打开所在文件夹") }
                        }
                        TextButton(onClick = {
                            DownloadEngine.remove(t, true)
                            state.notify("已删除：${t.title}")
                        }) { Text("删除") }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(status: String) {
    val (label, color) = when (status) {
        "downloading" -> "下载中" to MaterialTheme.colorScheme.primary
        "merging" -> "合并中" to MaterialTheme.colorScheme.primary
        "pending" -> "排队中" to MaterialTheme.colorScheme.onSurfaceVariant
        "done" -> "已完成" to Color(0xFF16A34A)
        "error" -> "失败" to MaterialTheme.colorScheme.error
        else -> status to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = RoundedCornerShape(8.dp), color = color.copy(alpha = 0.12f)) {
        Text(
            label,
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            color = color
        )
    }
}