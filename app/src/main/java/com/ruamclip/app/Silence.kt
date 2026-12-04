package com.ruamclip.app

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteOrder
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * หาช่วงที่ "มีเสียง" ในคลิป เพื่อตัดช่วงเงียบทิ้ง (ทำในเครื่อง ไม่ใช้เน็ต)
 * คืนค่า null = ไม่ต้องตัด (ไม่มีเสียง / อ่านไม่ได้ / ตัดแล้วเหลือสั้นเกิน)
 */
object Silence {
    private const val WINDOW_MS = 20L

    fun keepRanges(
        path: String,
        minSilenceMs: Long,
        thresholdDb: Double = -40.0,
        padMs: Long = 120,
    ): List<Pair<Long, Long>>? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(path)
            var track = -1
            var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    track = i; fmt = f; break
                }
            }
            if (track < 0 || fmt == null) return null
            if (!fmt.containsKey(MediaFormat.KEY_DURATION)) return null
            val durMs = fmt.getLong(MediaFormat.KEY_DURATION) / 1000
            ex.selectTrack(track)

            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()

            var sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            var winFrames = maxOf(1, (sampleRate * WINDOW_MS / 1000).toInt())
            val threshold = 10.0.pow(thresholdDb / 20.0)
            val loud = ArrayList<Boolean>()
            var acc = 0.0
            var accN = 0

            fun addFrame(meanSquare: Double) {
                acc += meanSquare; accN++
                if (accN >= winFrames) {
                    loud.add(sqrt(acc / accN) > threshold)
                    acc = 0.0; accN = 0
                }
            }

            val info = MediaCodec.BufferInfo()
            var inEos = false
            var outEos = false
            var guard = 0
            while (!outEos && guard < 200_000) {
                guard++
                if (!inEos) {
                    val ii = c.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = c.getInputBuffer(ii)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) {
                            c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inEos = true
                        } else {
                            c.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = c.dequeueOutputBuffer(info, 10_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = c.outputFormat
                    sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = maxOf(1, of.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                    isFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    winFrames = maxOf(1, (sampleRate * WINDOW_MS / 1000).toInt())
                } else if (oi >= 0) {
                    val ob = c.getOutputBuffer(oi)
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        ob.order(ByteOrder.nativeOrder())
                        if (isFloat) {
                            val fb = ob.asFloatBuffer()
                            while (fb.remaining() >= channels) {
                                var s = 0.0
                                repeat(channels) { val v = fb.get().toDouble(); s += v * v }
                                addFrame(s / channels)
                            }
                        } else {
                            val sb = ob.asShortBuffer()
                            while (sb.remaining() >= channels) {
                                var s = 0.0
                                repeat(channels) { val v = sb.get() / 32768.0; s += v * v }
                                addFrame(s / channels)
                            }
                        }
                    }
                    c.releaseOutputBuffer(oi, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outEos = true
                }
            }
            if (loud.isEmpty() || loud.none { it }) return null

            // หาช่วงเงียบที่ยาวพอ แล้วตัดออก (เหลือขอบไว้นิดหน่อยให้ไม่กระตุก)
            val minWin = maxOf(1, (minSilenceMs / WINDOW_MS).toInt())
            val cuts = ArrayList<Pair<Long, Long>>()
            var i = 0
            while (i < loud.size) {
                if (!loud[i]) {
                    var j = i
                    while (j < loud.size && !loud[j]) j++
                    if (j - i >= minWin) {
                        val a = i * WINDOW_MS
                        val b = minOf(j * WINDOW_MS, durMs)
                        val cutStart = if (i == 0) 0L else a + padMs
                        val cutEnd = if (j >= loud.size) durMs else b - padMs
                        if (cutEnd - cutStart > 50) cuts += cutStart to cutEnd
                    }
                    i = j
                } else i++
            }
            if (cuts.isEmpty()) return null

            val keep = ArrayList<Pair<Long, Long>>()
            var pos = 0L
            for ((s, e) in cuts) {
                if (s - pos >= 100) keep += pos to s
                pos = e
            }
            if (durMs - pos >= 100) keep += pos to durMs
            val total = keep.sumOf { it.second - it.first }
            if (keep.isEmpty() || total < 800) return null
            return keep
        } catch (_: Exception) {
            return null
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            ex.release()
        }
    }
}
