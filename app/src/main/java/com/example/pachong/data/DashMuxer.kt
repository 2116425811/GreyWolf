package com.example.pachong.data

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * 把 DASH 的视频流（m4s）与音频流（m4s）无损封装成一个 MP4。
 * 不重新编码，只搬样本；输出轨道数与输入一致。
 */
object DashMuxer {

    private const val BUF = 1 shl 20

    fun mux(video: File, audio: File?, out: File): Boolean {
        if (!video.exists() || video.length() == 0L) return false
        if (out.exists()) out.delete()

        val exV = MediaExtractor()
        var exA: MediaExtractor? = null
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            exV.setDataSource(video.absolutePath)
            val vTrack = findTrack(exV, "video/")
            if (vTrack < 0) return false
            exV.selectTrack(vTrack)
            val outV = muxer.addTrack(exV.getTrackFormat(vTrack))

            var outA = -1
            val a = audio?.takeIf { it.exists() && it.length() > 0L }
            if (a != null) {
                val okEx = MediaExtractor()
                okEx.setDataSource(a.absolutePath)
                val aTrack = findTrack(okEx, "audio/")
                if (aTrack >= 0) {
                    okEx.selectTrack(aTrack)
                    outA = muxer.addTrack(okEx.getTrackFormat(aTrack))
                    exA = okEx
                } else {
                    okEx.release()
                }
            }

            muxer.start()
            started = true
            copySamples(exV, muxer, outV)
            if (exA != null && outA >= 0) copySamples(exA, muxer, outA)
            muxer.stop()
            started = false
            return true
        } catch (t: Throwable) {
            runCatching { out.delete() }
            return false
        } finally {
            if (started) runCatching { muxer.stop() }
            runCatching { exV.release() }
            runCatching { exA?.release() }
            runCatching { muxer.release() }
        }
    }

    private fun findTrack(ex: MediaExtractor, prefix: String): Int {
        for (i in 0 until ex.trackCount) {
            val mime = ex.getTrackFormat(i).getString("mime") ?: ""
            if (mime.startsWith(prefix)) return i
        }
        return -1
    }

    private fun copySamples(ex: MediaExtractor, muxer: MediaMuxer, track: Int) {
        val buf = ByteBuffer.allocateDirect(BUF)
        val info = MediaCodec.BufferInfo()
        while (true) {
            val size = ex.readSampleData(buf, 0)
            if (size < 0) break
            info.offset = 0
            info.size = size
            info.presentationTimeUs = ex.sampleTime
            info.flags = ex.sampleFlags
            muxer.writeSampleData(track, buf, info)
            if (!ex.advance()) break
        }
    }
}
