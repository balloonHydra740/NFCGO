package com.nfcgo.app.nfc.media

import android.content.Context
import android.os.Build
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 媒体压缩：让图片 / 音频能塞进 NFC 标签（NTAG213 只有 492 字节，NTAG216 也只有 2 KB）。
 *
 * 图片：等比缩放 + JPEG 质量阶梯（85→40）+ 逐步缩小，直到小于目标字节数；
 * 音频：MediaExtractor 解码 → MediaCodec 重新编码 AAC-LC → MediaMuxer 封装 MP4，
 *      码率按“目标字节 / 时长”反推，失败时返回原因而不是抛异常。
 *
 * 说明：NFC 标签带宽极低，音频只适合几秒的提示音、门铃、短语音；长音频会得到极低码率，
 * 实际听感会很差，UI 里会明确提示。
 */
object MediaCompressor {

    data class Result(
        val bytes: ByteArray?,
        val mime: String,
        val note: String,
        val originalBytes: Long,
        val finalBytes: Int,
    ) {
        val fits: Boolean get() = bytes != null
    }

    fun readBytes(context: Context, uri: Uri): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    }.getOrNull()

    fun sizeOf(context: Context, uri: Uri): Long = runCatching {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    }.getOrDefault(-1L)

    fun mimeOf(context: Context, uri: Uri): String =
        context.contentResolver.getType(uri) ?: "application/octet-stream"

    fun displayName(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "文件"

    /** 按 MIME 选择压缩器。 */
    fun compressToFit(
        context: Context,
        uri: Uri,
        targetBytes: Int,
        mimeHint: String? = null,
    ): Result {
        val mime = mimeHint ?: mimeOf(context, uri)
        return when {
            mime.startsWith("image/") -> compressImage(context, uri, targetBytes)
            mime.startsWith("audio/") -> compressAudio(context, uri, targetBytes)
            else -> {
                val size = sizeOf(context, uri)
                if (size > 2L * 1024 * 1024) {
                    return Result(
                        null, mime,
                        "文件 ${human(size.toInt())} 超过 2MB，NFC 标签放不下，请先裁剪",
                        size, 0,
                    )
                }
                val raw = readBytes(context, uri)
                if (raw == null || raw.size > targetBytes) {
                    Result(null, mime, "文件超过 $targetBytes 字节且无法压缩，请换更小的文件", size, raw?.size ?: 0)
                } else {
                    Result(raw, mime, "无需压缩", raw.size.toLong(), raw.size)
                }
            }
        }
    }

    /** 小图用 WebP：JPEG 光文件头就有 600 字节左右，NTAG213 根本放不下。 */
    private fun imageFormat(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY
        else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP

    private fun imageMime(): String = "image/webp"

    // ------------------------------------------------------------ 图片

    fun compressImage(context: Context, uri: Uri, targetBytes: Int): Result {
        val originalSize = sizeOf(context, uri)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return Result(null, imageMime(), "无法解码图片", originalSize, 0)
        }

        val longEdge = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longEdge / sample > 1600) sample *= 2

        val qualities = intArrayOf(80, 70, 60, 50, 40, 30, 20, 10)
        val scales = doubleArrayOf(1.0, 0.8, 0.65, 0.5, 0.35, 0.25, 0.18, 0.12, 0.08)
        var best: ByteArray? = null
        var usedNote = ""

        outer@ for (scale in scales) {
            val bitmap = decodeScaled(context, uri, sample, scale) ?: continue
            for (q in qualities) {
                val out = ByteArrayOutputStream()
                bitmap.compress(imageFormat(), q, out)
                val bytes = out.toByteArray()
                val prev = best
                if (prev == null || bytes.size < prev.size) best = bytes
                if (bytes.size <= targetBytes) {
                    usedNote = "WebP 质量 $q · 缩放 ${(scale * 100).roundToInt()}% · " +
                        "${bitmap.width}×${bitmap.height}"
                    bitmap.recycle()
                    break@outer
                }
            }
            bitmap.recycle()
        }

        val bytes = best
        return if (bytes == null) {
            Result(null, imageMime(), "图片压缩失败", originalSize, 0)
        } else if (bytes.size <= targetBytes) {
            Result(bytes, imageMime(), usedNote, originalSize, bytes.size)
        } else {
            Result(
                null, imageMime(),
                "已压到最小 ${bytes.size} 字节，仍超过 $targetBytes：换 NTAG216 / 4K 卡，或裁掉画面",
                originalSize, bytes.size,
            )
        }
    }

    private fun decodeScaled(context: Context, uri: Uri, sample: Int, scale: Double): Bitmap? = runCatching {
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null
        if (scale >= 0.999) return raw
        val w = (raw.width * scale).roundToInt().coerceAtLeast(32)
        val h = (raw.height * scale).roundToInt().coerceAtLeast(32)
        val scaled = Bitmap.createScaledBitmap(raw, w, h, true)
        if (scaled != raw) raw.recycle()
        scaled
    }.getOrNull()

    // ------------------------------------------------------------ 音频

    fun compressAudio(context: Context, uri: Uri, targetBytes: Int): Result {
        val originalSize = sizeOf(context, uri)
        val probe = probeAudio(context, uri)
            ?: return Result(null, "audio/mp4", "无法解析音频轨道", originalSize, 0)
        val seconds = probe.durationUs / 1_000_000.0
        if (seconds <= 0.1) return Result(null, "audio/mp4", "音频时长异常", originalSize, 0)

        // 目标码率：目标字节 × 8 / 秒数，留 15% 封装余量
        val ideal = (targetBytes * 8.0 / seconds * 0.85).toInt()

        val factors = doubleArrayOf(1.0, 0.7, 0.5)
        var lastNote = ""
        for (f in factors) {
            val bitrate = (ideal * f).toInt().coerceIn(16_000, 128_000)
            val bytes = runCatching { transcodeAac(context, uri, bitrate) }.getOrNull()
            if (bytes == null) {
                lastNote = "AAC 转码失败（设备缺少编码器或文件受保护）"
                continue
            }
            if (bytes.size <= targetBytes) {
                return Result(
                    bytes, "audio/mp4",
                    "AAC ${bitrate / 1000} kbps · ${"%.1f".format(seconds)} 秒 · ${bytes.size} 字节",
                    originalSize, bytes.size,
                )
            }
            lastNote = "AAC ${bitrate / 1000} kbps 后仍有 ${bytes.size} 字节，超过 $targetBytes"
        }
        return Result(null, "audio/mp4", lastNote.ifBlank { "音频过大，无法压到目标容量" }, originalSize, 0)
    }

    private data class AudioProbe(val durationUs: Long, val sampleRate: Int, val channels: Int, val mime: String)

    private fun probeAudio(context: Context, uri: Uri): AudioProbe? = runCatching {
        val ex = MediaExtractor()
        ex.setDataSource(context, uri, null)
        try {
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("audio/")) continue
                return AudioProbe(
                    durationUs = f.getLong(MediaFormat.KEY_DURATION),
                    sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                    mime = mime,
                )
            }
            null
        } finally {
            runCatching { ex.release() }
        }
    }.getOrNull()

    /**
     * 解码 → AAC-LC 重编码 → MP4 封装，返回文件字节。
     * 只做码率压缩，不改采样率/声道（避免重采样引入的额外复杂度）。
     */
    /**
     * 解码 → AAC-LC 重编码 → MP4 封装，返回文件字节。
     * 只压码率，不改采样率/声道，避免重采样带来额外故障点。
     */
    private fun transcodeAac(context: Context, uri: Uri, bitrate: Int): ByteArray {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)
        var track = -1
        var srcMime = ""
        var inFormat: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val m = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (m.startsWith("audio/")) {
                track = i; srcMime = m; inFormat = f; break
            }
        }
        require(track >= 0 && inFormat != null) { "没有音频轨道" }
        extractor.selectTrack(track)

        val sampleRate = inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)

        val decoder = MediaCodec.createDecoderByType(srcMime)
        decoder.configure(inFormat, null, null, 0)
        decoder.start()

        val outFormat = MediaFormat.createAudioFormat("audio/mp4a-latm", sampleRate, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32 * 1024)
        }
        val encoder = MediaCodec.createEncoderByType("audio/mp4a-latm")
        encoder.configure(outFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()

        val tmp = File.createTempFile("nfcgo_aac_", ".m4a", context.cacheDir)
        val muxer = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        var muxerStarted = false
        var encoderTrack = -1
        var writtenSamples = 0
        val info = MediaCodec.BufferInfo()

        try {
            fun drainEncoder(): Boolean {
                while (true) {
                    val idx = encoder.dequeueOutputBuffer(info, 0)
                    when {
                        idx == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                encoderTrack = muxer.addTrack(encoder.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                        }

                        idx >= 0 -> {
                            val out = encoder.getOutputBuffer(idx) ?: continue
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                            if (info.size > 0 && muxerStarted) {
                                out.position(info.offset)
                                out.limit(info.offset + info.size)
                                muxer.writeSampleData(encoderTrack, out, info)
                                writtenSamples++
                            }
                            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            encoder.releaseOutputBuffer(idx, false)
                            if (eos) return true
                        }
                    }
                }
            }

            fun feedEncoder(pcm: java.nio.ByteBuffer, size: Int, pts: Long): Boolean {
                var tries = 0
                while (tries++ < 400) {
                    val idx = encoder.dequeueInputBuffer(10_000)
                    if (idx >= 0) {
                        val buf = encoder.getInputBuffer(idx) ?: return false
                        buf.clear()
                        buf.put(pcm)
                        encoder.queueInputBuffer(idx, 0, size, pts, 0)
                        return true
                    }
                }
                return false
            }

            fun queueEncoderEos(): Boolean {
                var tries = 0
                while (tries++ < 400) {
                    val idx = encoder.dequeueInputBuffer(10_000)
                    if (idx >= 0) {
                        encoder.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        return true
                    }
                }
                return false
            }

            var inputDone = false
            var encoderEosQueued = false
            var outputDone = false
            var guard = 0

            var idle = 0
            while (!outputDone && guard++ < 50_000) {
                val samplesBefore = writtenSamples
                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = decoder.getInputBuffer(inIdx)
                        if (buf == null) {
                            inputDone = true
                        } else {
                            val size = extractor.readSampleData(buf, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(
                                    inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val decIdx = decoder.dequeueOutputBuffer(info, 10_000)
                if (decIdx >= 0) {
                    if (info.size > 0) {
                        val pcm = decoder.getOutputBuffer(decIdx)
                        if (pcm != null) {
                            pcm.position(info.offset)
                            pcm.limit(info.offset + info.size)
                            if (!feedEncoder(pcm, info.size, info.presentationTimeUs)) {
                                // 编码器堵住，放弃这一帧继续推进，避免死循环
                            }
                        }
                    }
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    decoder.releaseOutputBuffer(decIdx, false)
                    if (eos && !encoderEosQueued) {
                        encoderEosQueued = queueEncoderEos()
                    }
                }

                val drained = drainEncoder()
                if (drained) outputDone = true
                // 编解码器都没有推进时及时止损，避免在坏文件上空转
                idle = if (writtenSamples > samplesBefore) 0 else idle + 1
                if (idle > 400 && encoderEosQueued) break
            }

            if (!muxerStarted) throw IllegalStateException("编码器没有输出有效轨道")
        } finally {
            runCatching { muxer.stop() }
            runCatching { muxer.release() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { decoder.stop() }
            runCatching { decoder.release() }
            runCatching { extractor.release() }
        }

        val bytes = tmp.readBytes()
        tmp.delete()
        require(bytes.isNotEmpty()) { "转码输出为空" }
        return bytes
    }

    /** UI 用：把字节数变成可读文本。 */
    fun human(bytes: Int): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    }

    fun suggestCapacity(bytes: Int): String = when {
        bytes <= 492 -> "NTAG213（492B）"
        bytes <= 888 -> "NTAG215（888B）"
        bytes <= 2048 -> "NTAG216（2KB）"
        bytes <= 3000 -> "M1 4K / NTAG216 高端"
        else -> "超出普通标签容量，建议拆分成多条记录"
    }

    /** 供自检 / 预览使用：把生成的位图压到目标字节数（WebP，小尺寸下比 JPEG 省得多）。 */
    fun compressBitmapToFit(bitmap: Bitmap, targetBytes: Int, qualityFrom: Int = 80): ByteArray? {
        var best: ByteArray? = null
        var scale = 1.0
        repeat(16) {
            val bmp = if (scale >= 0.999) bitmap else Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).roundToInt().coerceAtLeast(16),
                (bitmap.height * scale).roundToInt().coerceAtLeast(16),
                true,
            )
            var q = qualityFrom
            while (q >= 10) {
                val out = ByteArrayOutputStream()
                bmp.compress(imageFormat(), q, out)
                val bytes = out.toByteArray()
                val prev = best
                if (prev == null || bytes.size < prev.size) best = bytes
                if (bytes.size <= targetBytes) {
                    if (bmp !== bitmap) bmp.recycle()
                    return bytes
                }
                q -= 10
            }
            if (bmp !== bitmap) bmp.recycle()
            scale *= 0.7
        }
        return best?.takeIf { it.size <= targetBytes }
    }

    fun minEdge(a: Int, b: Int): Int = min(a, b)
}
