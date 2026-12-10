package com.example.pachong.data

import java.io.File

/** 测试用替身：-Dtest.mux=fail 模拟合并失败，否则把两段拼起来代表合并产物 */
object DashMuxer {
    fun mux(video: File, audio: File?, out: File): Boolean {
        if (System.getProperty("test.mux") == "fail") return false
        out.outputStream().use { o ->
            video.inputStream().use { it.copyTo(o) }
            audio?.takeIf { it.exists() }?.inputStream()?.use { it.copyTo(o) }
        }
        return true
    }
}
