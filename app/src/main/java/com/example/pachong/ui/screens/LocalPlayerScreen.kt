package com.example.pachong.ui.screens

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

/**
 * 内置播放器：全屏、手势调进度/音量/亮度、倍速、画面比例切换。
 * 下载完成的文件直接在这里播，不用跳系统播放器。
 */
@OptIn(UnstableApi::class)
@Composable
fun LocalPlayerScreen(uriString: String, title: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? Activity
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    val prefs = remember { context.getSharedPreferences("playpos", Context.MODE_PRIVATE) }
    val player = remember {
        val resumeAt = prefs.getLong(uriString, 0L)
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = true
            setMediaItem(MediaItem.fromUri(Uri.parse(uriString)))
            if (resumeAt > 3000L) seekTo(resumeAt)
            prepare()
        }
    }

    fun quit() {
        // 退出前把方向交还给系统，否则会卡在横屏
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        onBack()
    }

    androidx.activity.compose.BackHandler {
        quit()
    }

    DisposableEffect(Unit) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            // 记住进度，下次从断开处继续
            runCatching {
                val d = player.duration
                val p = player.currentPosition
                if (d > 0 && p in 1..(d - 3000)) prefs.edit().putLong(uriString, p).apply()
                else prefs.edit().remove(uriString).apply()
            }
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            activity?.window?.attributes = activity?.window?.attributes?.apply {
                screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            player.release()
        }
    }

    var isPlaying by remember { mutableStateOf(true) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var speed by remember { mutableFloatStateOf(1f) }
    var resizeMode by remember { mutableStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var showControls by remember { mutableStateOf(true) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var seekPreview by remember { mutableStateOf<Long?>(null) }
    var hint by remember { mutableStateOf("") }
    var brightness by remember { mutableFloatStateOf(1f) }
    var volume by remember { mutableFloatStateOf(0.5f) }

    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVolume = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).toFloat() }
    LaunchedEffect(Unit) {
        volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) / maxVolume
        brightness = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f
    }

    LaunchedEffect(Unit) {
        while (true) {
            isPlaying = player.isPlaying
            if (seekPreview == null) position = player.currentPosition
            duration = player.duration.coerceAtLeast(0L)
            delay(300)
        }
    }

    // 播放中 4 秒无操作自动收起控制栏
    LaunchedEffect(showControls, isPlaying) {
        if (showControls && isPlaying) {
            delay(4000)
            if (seekPreview == null) showControls = false
        }
    }

    fun togglePlay() {
        if (player.isPlaying) {
            player.pause()
        } else {
            // 播完后再点播放，从头开始
            if (player.playbackState == androidx.media3.common.Player.STATE_ENDED) player.seekTo(0)
            player.play()
        }
        showControls = true
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { showControls = !showControls },
                    onDoubleTap = { togglePlay() }
                )
            }
            .pointerInput(duration) {
                var base = 0L
                var acc = 0f
                detectHorizontalDragGestures(
                    onDragStart = {
                        base = player.currentPosition
                        acc = 0f
                        showControls = true
                    },
                    onDragEnd = {
                        val target = seekPreview
                        if (target != null) player.seekTo(target)
                        seekPreview = null
                        hint = ""
                    },
                    onHorizontalDrag = { _, dx ->
                        acc += dx
                        val delta = (acc / size.width * 120_000).toLong()
                        val target = (base + delta).coerceIn(0L, duration.coerceAtLeast(1L))
                        seekPreview = target
                        hint = "${fmt(target)} / ${fmt(duration)}"
                    }
                )
            }
            .pointerInput(maxVolume) {
                var startX = 0f
                var baseBrightness = 0f
                var baseVolume = 0f
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        startX = offset.x
                        baseBrightness = brightness
                        baseVolume = volume
                        showControls = true
                    },
                    onVerticalDrag = { _, dy ->
                        val sizeH = size.height.toFloat().coerceAtLeast(1f)
                        val delta = -dy / sizeH
                        if (startX < size.width / 2f) {
                            brightness = (baseBrightness + delta).coerceIn(0.02f, 1f)
                            activity?.window?.attributes = activity?.window?.attributes?.apply {
                                screenBrightness = brightness
                            }
                            hint = "亮度 ${(brightness * 100).toInt()}%"
                        } else {
                            volume = (baseVolume + delta).coerceIn(0f, 1f)
                            audioManager.setStreamVolume(
                                AudioManager.STREAM_MUSIC,
                                (volume * maxVolume).toInt(),
                                0
                            )
                            hint = "音量 ${(volume * 100).toInt()}%"
                        }
                    },
                    onDragEnd = { hint = "" }
                )
            }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    this.player = player
                    this.resizeMode = resizeMode
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            },
            update = { view ->
                view.resizeMode = resizeMode
                view.player = player
            },
            modifier = Modifier.fillMaxSize()
        )

        if (showControls) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, start = 8.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { quit() },
                        modifier = Modifier
                            .background(Color(0x66000000))
                            .padding(horizontal = 4.dp)
                    ) { Text("‹ 返回", color = Color.White, fontSize = 16.sp) }
                    Text(
                        title,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { togglePlay() },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(if (isPlaying) "⏸ 暂停" else "▶ 播放", color = Color.White, fontSize = 20.sp)
                }
                Spacer(Modifier.weight(1f))
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    val shown = seekPreview ?: position
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(fmt(shown), color = Color.White, fontSize = 12.sp)
                        Slider(
                            value = shown.toFloat().coerceIn(0f, duration.coerceAtLeast(1L).toFloat()),
                            onValueChange = { seekPreview = it.toLong() },
                            onValueChangeFinished = {
                                seekPreview?.let { player.seekTo(it) }
                                seekPreview = null
                            },
                            valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color(0xFFFB7299),
                                inactiveTrackColor = Color(0x66FFFFFF)
                            ),
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                        )
                        Text(fmt(duration), color = Color.White, fontSize = 12.sp)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row {
                            TextButton(onClick = { seekBy(player, -10_000) }) {
                                Text("-10s", color = Color.White)
                            }
                            TextButton(onClick = { seekBy(player, 10_000) }) {
                                Text("+10s", color = Color.White)
                            }
                            Box {
                                TextButton(onClick = { showSpeedMenu = true }) {
                                    Text("${speed}x", color = Color.White)
                                }
                                DropdownMenu(
                                    expanded = showSpeedMenu,
                                    onDismissRequest = { showSpeedMenu = false }
                                ) {
                                    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { s ->
                                        DropdownMenuItem(
                                            text = { Text("${s}x") },
                                            onClick = {
                                                speed = s
                                                player.setPlaybackSpeed(s)
                                                showSpeedMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        Row {
                            TextButton(onClick = {
                                resizeMode = if (resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FIT) {
                                    AspectRatioFrameLayout.RESIZE_MODE_FILL
                                } else {
                                    AspectRatioFrameLayout.RESIZE_MODE_FIT
                                }
                            }) { Text(if (resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FIT) "铺满" else "适应", color = Color.White) }
                            TextButton(onClick = {
                                activity?.requestedOrientation = if (isLandscape) {
                                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                } else {
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                }
                            }) { Text(if (isLandscape) "竖屏" else "全屏", color = Color.White) }
                        }
                    }
                }
            }
        }

        if (hint.isNotEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    hint,
                    color = Color.White,
                    fontSize = 16.sp,
                    modifier = Modifier
                        .background(Color(0x99000000))
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
    }
}

private fun seekBy(player: ExoPlayer, delta: Long) {
    val target = (player.currentPosition + delta).coerceAtLeast(0L)
    player.seekTo(target)
}

private fun fmt(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
