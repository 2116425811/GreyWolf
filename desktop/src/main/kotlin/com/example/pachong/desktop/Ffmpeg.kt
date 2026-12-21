package com.example.pachong.desktop

import java.io.File

/** 调用系统 ffmpeg 把 DASH 的视频流与音频流无损合并成一个 mp4 */
object Ffmpeg {
    val path: String? by lazy { locate() }

    private fun locate(): String? {
        System.getenv("FFMPEG_PATH")?.takeIf { it.isNotBlank() }?.let { if (File(it).exists()) return it }
        val exe = if (isWindows()) "ffmpeg.exe" else "ffmpeg"
        val dirs = (System.getenv("PATH") ?: "").split(File.pathSeparator).filter { it.isNotBlank() }
        for (d in dirs) {
            val f = File(d, exe)
            if (f.exists()) return f.absolutePath
        }
        val common = if (isWindows()) listOf(
            "C:\\ffmpeg\\bin\\ffmpeg.exe",
            "C:\\Program Files\\ffmpeg\\bin\\ffmpeg.exe",
            "D:\\ffmpeg\\bin\\ffmpeg.exe",
            "E:\\ffmpeg\\bin\\ffmpeg.exe"
        ) else listOf("/usr/bin/ffmpeg", "/usr/local/bin/ffmpeg", "/opt/homebrew/bin/ffmpeg")
        return common.firstOrNull { File(it).exists() }
    }

    /**
     * @param audio 为 null 表示只有视频流
     * @return (是否成功, ffmpeg 输出/错误信息)
     */
    fun merge(video: File, audio: File?, out: File, ffmpeg: String = path.orEmpty()): Pair<Boolean, String> {
        if (ffmpeg.isEmpty()) return false to "未找到 ffmpeg"
        if (out.exists()) out.delete()
        val cmd = mutableListOf(ffmpeg, "-y", "-hide_banner", "-loglevel", "error", "-i", video.absolutePath)
        if (audio != null && audio.exists() && audio.length() > 0) cmd += listOf("-i", audio.absolutePath)
        cmd += listOf("-c", "copy", "-movflags", "+faststart", out.absolutePath)
        return try {
            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val log = proc.inputStream.bufferedReader().use { it.readText() }.trim()
            val finished = proc.waitFor(180, java.util.concurrent.TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return false to "ffmpeg 超时"
            }
            val ok = proc.exitValue() == 0 && out.exists() && out.length() > 0
            ok to (if (ok) "" else log.ifEmpty { "ffmpeg 退出码 ${proc.exitValue()}" })
        } catch (t: Throwable) {
            false to (t.message ?: t.javaClass.simpleName)
        }
    }
}