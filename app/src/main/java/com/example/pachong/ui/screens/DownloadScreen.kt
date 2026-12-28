package com.example.pachong.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.pachong.data.DownloadManager
import com.example.pachong.data.DownloadPrefs
import com.example.pachong.data.DownloadTask
import com.example.pachong.ui.components.MessageBox
import java.io.File

/** 下载管理页：进度、暂停/继续、删除、打开文件 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadScreen(
    sessdata: String?,
    onBack: () -> Unit,
    onPlayLocal: (uri: String, title: String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val tasks = DownloadManager.tasks
    var showDest by remember { mutableStateOf(false) }
    val currentDest = DownloadPrefs.describe(context)

    val treePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            DownloadPrefs.chooseTree(uri.toString())
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("下载管理") },
                navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
                actions = { TextButton(onClick = { showDest = true }) { Text("保存位置") } }
            )
        }
    ) { padding ->
        if (tasks.isEmpty()) {
            MessageBox("暂无下载任务", modifier = Modifier.padding(padding))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(tasks, key = { it.key }) { task ->
                    TaskCard(
                        task = task,
                        sessdata = sessdata,
                        context = context,
                        onPlayLocal = onPlayLocal
                    )
                }
            }
        }
    }

    if (showDest) {
        AlertDialog(
            onDismissRequest = { showDest = false },
            title = { Text("保存位置") },
            text = {
                Column {
                    Text("当前：$currentDest", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = {
                        DownloadPrefs.chooseMode(DownloadPrefs.MODE_GALLERY)
                        showDest = false
                    }) { Text("相册 Movies/GreyWolf（推荐）") }
                    TextButton(onClick = {
                        DownloadPrefs.chooseMode(DownloadPrefs.MODE_PRIVATE)
                        showDest = false
                    }) { Text("应用私有目录（不进相册）") }
                    TextButton(onClick = {
                        showDest = false
                        treePicker.launch(null)
                    }) { Text("选择文件夹…") }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDest = false }) { Text("关闭") }
            }
        )
    }
}

@Composable
private fun TaskCard(
    task: DownloadTask,
    sessdata: String?,
    context: Context,
    onPlayLocal: (String, String) -> Unit
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                when {
                    task.isSlides -> "【图文】${task.title}"
                    task.isXFolder -> "【X 整组】${task.title}"
                    task.isX -> "【X】${task.title}"
                    else -> task.title
                },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(8.dp))
            when (task.status) {
                "downloading" -> {
                    val progress = if (task.totalBytes > 0) {
                        (task.downloadedBytes.toFloat() / task.totalBytes).coerceIn(0f, 1f)
                    } else 0f
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val sizeText = if (task.totalBytes > 0) {
                            "${task.downloadedBytes / 1024 / 1024}MB / ${task.totalBytes / 1024 / 1024}MB"
                        } else {
                            "${task.downloadedBytes / 1024}KB"
                        }
                        Text(
                            "${(progress * 100).toInt()}%  $sizeText",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { DownloadManager.pause(task.key) }) { Text("暂停") }
                        TextButton(onClick = { DownloadManager.remove(task.key) }) { Text("删除") }
                    }
                }
                "merging" -> {
                    LinearProgressIndicator(progress = { 1f }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "正在合并音视频…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                "paused" -> {
                    val progress = if (task.totalBytes > 0) {
                        (task.downloadedBytes.toFloat() / task.totalBytes).coerceIn(0f, 1f)
                    } else 0f
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val sizeText = if (task.totalBytes > 0) {
                            "${task.downloadedBytes / 1024 / 1024}MB / ${task.totalBytes / 1024 / 1024}MB"
                        } else {
                            "${task.downloadedBytes / 1024}KB"
                        }
                        Text(
                            "已暂停  $sizeText",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { DownloadManager.resume(context, task.key, sessdata) }) { Text("继续") }
                        TextButton(onClick = { DownloadManager.remove(task.key) }) { Text("删除") }
                    }
                }
                "done" -> {
                    if (task.isFolder) {
                        Text(
                            if (task.note.isNotEmpty()) "已完成 · ${task.note}" else "已完成",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = {
                                if (!openSlidesExternally(context, task)) {
                                    val where = task.outputPath.ifEmpty { task.filePath }
                                    Toast.makeText(context, "没有可用的查看器，位置：$where", Toast.LENGTH_LONG).show()
                                }
                            }) { Text("查看") }
                            TextButton(onClick = { DownloadManager.remove(task.key) }) { Text("删除") }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (task.note.isNotEmpty()) "已完成 · ${task.note}" else "已完成",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = {
                                val target = playTarget(context, task)
                                if (target != null) onPlayLocal(target, task.title)
                                else Toast.makeText(context, "文件已被移动或删除", Toast.LENGTH_SHORT).show()
                            }) { Text("播放") }
                            TextButton(onClick = { DownloadManager.remove(task.key) }) { Text("删除") }
                        }
                    }
                }
                "error" -> {
                    Text(
                        "错误: ${task.errorMsg}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.height(4.dp))
                    Row {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { DownloadManager.resume(context, task.key, sessdata) }) { Text("重试") }
                        TextButton(onClick = { DownloadManager.remove(task.key) }) { Text("删除") }
                    }
                }
                else -> {
                    Row {
                        Text("等待开始", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { DownloadManager.resume(context, task.key, sessdata) }) { Text("开始") }
                        TextButton(onClick = { DownloadManager.remove(task.key) }) { Text("删除") }
                    }
                }
            }
        }
    }
}

/** 图文作品：用系统查看器打开第一张图片（或第一段实况），成功返回 true */
private fun openSlidesExternally(context: Context, task: DownloadTask): Boolean {
    val uriStr = task.outputUri.ifEmpty {
        val dir = File(task.outputPath.ifEmpty { task.filePath })
        val first = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }?.firstOrNull() ?: return false
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", first).toString()
    }
    val uri = Uri.parse(uriStr)
    val mime = context.contentResolver.getType(uri) ?: guessMime(uriStr)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return runCatching { context.startActivity(intent); true }.getOrDefault(false)
}

private fun guessMime(uri: String): String {
    val path = uri.substringBefore('?').lowercase()
    return when {
        path.endsWith(".jpg") || path.endsWith(".jpeg") -> "image/jpeg"
        path.endsWith(".png") -> "image/png"
        path.endsWith(".webp") -> "image/webp"
        path.endsWith(".gif") -> "image/gif"
        path.endsWith(".mp4") -> "video/mp4"
        else -> "*/*"
    }
}

/** 已交付到相册/自定义目录用 Uri，私有目录用 FileProvider 的 Uri */
private fun playTarget(context: Context, task: DownloadTask): String? = when {
    task.outputUri.isNotEmpty() -> task.outputUri
    task.localFile != null -> FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        task.localFile!!
    ).toString()
    else -> null
}
