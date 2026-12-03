package ir.tabdil.app.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes the audio track of any media file into a 16 kHz mono 16-bit PCM WAV file,
 * using only platform decoders (no FFmpeg).
 */
object MediaAudioExtractor {
    const val TARGET_SAMPLE_RATE = 16000

    class NoAudioTrackException : IOException("این فایل هیچ صدایی ندارد. یک ویدیو یا فایل صوتی انتخاب کن.")

    fun extract(
        context: Context,
        uri: Uri,
        out: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): Long {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(i)
                val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = candidate
                    break
                }
            }
            if (trackIndex < 0 || format == null) throw NoAudioTrackException()
            extractor.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                -1L
            }

            val writer = WavFileWriter(out, TARGET_SAMPLE_RATE, 1)
            try {
                if (mime == "audio/raw") {
                    decodeRaw(extractor, format, writer, durationUs, isCancelled, onProgress)
                } else {
                    decodeCompressed(extractor, format, mime, writer, durationUs, isCancelled, onProgress)
                }
            } finally {
                writer.close()
            }
            return writer.framesWritten * 1000L / TARGET_SAMPLE_RATE
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun decodeRaw(
        extractor: MediaExtractor,
        format: MediaFormat,
        writer: WavFileWriter,
        durationUs: Long,
        isCancelled: () -> Boolean,
        onProgress: (Long, Long) -> Unit,
    ) {
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
        val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }
        val resampler = MonoResampler(rate, channels, TARGET_SAMPLE_RATE)
        val buffer = ByteBuffer.allocateDirect(256 * 1024)
        while (true) {
            if (isCancelled()) throw IOException("لغو شد")
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            buffer.position(0)
            buffer.limit(size)
            resampler.push(buffer, size, encoding, writer)
            onProgress(extractor.sampleTime.coerceAtLeast(0L), durationUs)
            extractor.advance()
        }
        resampler.drain(writer)
    }

    private fun decodeCompressed(
        extractor: MediaExtractor,
        format: MediaFormat,
        mime: String,
        writer: WavFileWriter,
        durationUs: Long,
        isCancelled: () -> Boolean,
        onProgress: (Long, Long) -> Unit,
    ) {
        val codec = MediaCodec.createDecoderByType(mime)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
        var encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }
        var resampler = MonoResampler(rate, channels, TARGET_SAMPLE_RATE)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var emptyPolls = 0
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            while (!outputDone) {
                if (isCancelled()) throw IOException("لغو شد")
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val input = codec.getInputBuffer(inIndex)
                        if (input == null) {
                            inputDone = true
                        } else {
                            val size = extractor.readSampleData(input, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                onProgress(extractor.sampleTime.coerceAtLeast(0L), durationUs)
                                extractor.advance()
                            }
                        }
                    }
                }
                when (val outIndex = codec.dequeueOutputBuffer(info, 10_000)) {
                    in 0..Int.MAX_VALUE -> {
                        val output = codec.getOutputBuffer(outIndex)
                        if (output != null && info.size > 0) {
                            output.position(info.offset)
                            output.limit(info.offset + info.size)
                            resampler.push(output, info.size, encoding, writer)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        emptyPolls = 0
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }

                    MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (inputDone) {
                            emptyPolls++
                            if (emptyPolls > 500) outputDone = true
                        }
                    }

                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFormat = codec.outputFormat
                        val newChannels = newFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        val newRate = newFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                        val newEncoding = if (newFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            newFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        } else {
                            AudioFormat.ENCODING_PCM_16BIT
                        }
                        if (newChannels != channels || newRate != rate || newEncoding != encoding) {
                            resampler.drain(writer)
                            resampler = MonoResampler(newRate, newChannels, TARGET_SAMPLE_RATE)
                            channels = newChannels
                            rate = newRate
                            encoding = newEncoding
                        }
                    }
                }
            }
            resampler.drain(writer)
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }
    }

    private class MonoResampler(
        private val srcRate: Int,
        private val srcChannels: Int,
        private val dstRate: Int,
    ) {
        private val step = srcRate.toDouble() / dstRate
        private var position = 0.0
        private var frameIndex = -1L
        private var lastFrame = 0f
        private var out = ShortArray(4096)
        private var outCount = 0

        fun push(buffer: ByteBuffer, size: Int, encoding: Int, writer: WavFileWriter) {
            buffer.order(ByteOrder.LITTLE_ENDIAN)
            when (encoding) {
                AudioFormat.ENCODING_PCM_FLOAT -> {
                    val frames = size / (4 * srcChannels)
                    for (f in 0 until frames) {
                        var sum = 0f
                        for (c in 0 until srcChannels) sum += buffer.getFloat()
                        accept((sum / srcChannels).coerceIn(-1f, 1f))
                    }
                }

                AudioFormat.ENCODING_PCM_8BIT -> {
                    val frames = size / srcChannels
                    for (f in 0 until frames) {
                        var sum = 0
                        for (c in 0 until srcChannels) sum += buffer.get().toInt() and 0xFF
                        accept((sum.toFloat() / srcChannels - 128f) / 128f)
                    }
                }

                else -> {
                    val frames = size / (2 * srcChannels)
                    for (f in 0 until frames) {
                        var sum = 0
                        for (c in 0 until srcChannels) sum += buffer.getShort().toInt()
                        accept(sum.toFloat() / srcChannels / 32768f)
                    }
                }
            }
            flush(writer)
        }

        private fun accept(frame: Float) {
            frameIndex++
            if (frameIndex == 0L) {
                lastFrame = frame
                position = 0.0
                return
            }
            while (position < frameIndex.toDouble()) {
                val fraction = (position - (frameIndex - 1)).coerceIn(0.0, 1.0).toFloat()
                append(lastFrame * (1f - fraction) + frame * fraction)
                position += step
            }
            lastFrame = frame
        }

        private fun append(value: Float) {
            if (outCount == out.size) out = out.copyOf(out.size * 2)
            out[outCount++] = (value * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }

        fun flush(writer: WavFileWriter) {
            if (outCount > 0) {
                writer.write(out, outCount)
                outCount = 0
            }
        }

        fun drain(writer: WavFileWriter) {
            if (frameIndex >= 0) {
                val target = frameIndex + 1
                while (position < target.toDouble()) {
                    append(lastFrame)
                    position += step
                }
            }
            flush(writer)
        }
    }
}
