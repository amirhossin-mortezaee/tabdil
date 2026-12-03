package ir.tabdil.app.speech

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import ir.tabdil.app.audio.WavFileReader
import ir.tabdil.app.ml.ModelManager
import java.io.File

/**
 * Offline speech recognition with Whisper (int8) plus Silero VAD segmentation.
 * Everything runs on the device through sherpa-onnx; no network is used.
 */
object Transcriber {
    const val SAMPLE_RATE = 16000
    private const val TAG = "Transcriber"

    data class Segment(val startMs: Long, val endMs: Long, val text: String)

    private var recognizer: OfflineRecognizer? = null
    private var recognizerLanguage: String? = null

    @Synchronized
    fun recognizer(context: Context, language: String): OfflineRecognizer {
        val existing = recognizer
        if (existing != null && recognizerLanguage == language) return existing
        if (existing != null) runCatching { existing.release() }
        recognizer = null

        val app = context.applicationContext
        if (!ModelManager.isReady(app)) {
            throw IllegalStateException("مدل‌ها دانلود نشده‌اند")
        }

        val whisper = OfflineWhisperModelConfig(
            encoder = ModelManager.path(app, ModelManager.ENCODER),
            decoder = ModelManager.path(app, ModelManager.DECODER),
            language = language,
            task = "transcribe",
        )
        val modelConfig = OfflineModelConfig(
            whisper = whisper,
            tokens = ModelManager.path(app, ModelManager.TOKENS),
            numThreads = 2,
            modelType = "whisper",
        )
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = modelConfig,
        ).apply {
            decodingMethod = "greedy_search"
        }

        val created = OfflineRecognizer(config = config)
        recognizer = created
        recognizerLanguage = language
        return created
    }

    @Synchronized
    fun decodeSamples(context: Context, language: String, samples: FloatArray): String {
        if (samples.size < SAMPLE_RATE / 4) return ""
        val engine = recognizer(context, language)
        val stream = engine.createStream()
        return try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            engine.decode(stream)
            engine.getResult(stream).text.trim()
        } catch (t: Throwable) {
            Log.w(TAG, "decode failed", t)
            ""
        } finally {
            runCatching { stream.release() }
        }
    }

    fun createVad(context: Context): Vad {
        val app = context.applicationContext
        if (!ModelManager.isReady(app)) {
            throw IllegalStateException("مدل‌ها دانلود نشده‌اند")
        }
        val silero = SileroVadModelConfig(
            model = ModelManager.path(app, ModelManager.VAD),
            threshold = 0.5f,
            minSilenceDuration = 0.25f,
            minSpeechDuration = 0.25f,
            windowSize = 512,
            maxSpeechDuration = 20f,
        )
        val config = VadModelConfig(
            sileroVadModelConfig = silero,
            sampleRate = SAMPLE_RATE,
            numThreads = 1,
        )
        return Vad(config = config)
    }

    fun transcribeWav(
        context: Context,
        wav: File,
        language: String,
        onProgress: (Float) -> Unit = {},
        onText: (String) -> Unit = {},
    ): List<Segment> {
        val reader = WavFileReader(wav)
        val total = reader.totalSamples.coerceAtLeast(1L)
        val segments = ArrayList<Segment>()
        val text = StringBuilder()
        val vad = createVad(context)
        val chunk = ShortArray(512)
        val window = FloatArray(512)
        try {
            var position = 0L
            while (position < total) {
                val n = reader.read(position, chunk)
                if (n <= 0) break
                for (i in 0 until n) window[i] = chunk[i] / 32768f
                vad.acceptWaveform(window.copyOf(n))
                position += n
                drain(context, vad, language, segments, text, onText)
                onProgress(position.toFloat() / total)
            }
            vad.flush()
            drain(context, vad, language, segments, text, onText)
            if (segments.isEmpty() && total > SAMPLE_RATE) {
                decodeWindows(context, reader, total, language, segments, text, onText, onProgress)
            }
        } finally {
            runCatching { vad.release() }
            reader.close()
        }
        return segments
    }

    private fun drain(
        context: Context,
        vad: Vad,
        language: String,
        segments: MutableList<Segment>,
        text: StringBuilder,
        onText: (String) -> Unit,
    ) {
        while (!vad.empty()) {
            val segment = vad.front()
            vad.pop()
            val samples = segment.samples ?: continue
            if (samples.size < SAMPLE_RATE / 5) continue
            val startMs = segment.start * 1000L / SAMPLE_RATE
            val endMs = startMs + samples.size * 1000L / SAMPLE_RATE
            val result = decodeSamples(context, language, samples)
            if (result.isNotBlank()) {
                segments.add(Segment(startMs, endMs, result))
                if (text.isNotEmpty()) text.append(' ')
                text.append(result)
                onText(text.toString())
            }
        }
    }

    private fun decodeWindows(
        context: Context,
        reader: WavFileReader,
        total: Long,
        language: String,
        segments: MutableList<Segment>,
        text: StringBuilder,
        onText: (String) -> Unit,
        onProgress: (Float) -> Unit,
    ) {
        val windowSamples = 25 * SAMPLE_RATE
        val buffer = ShortArray(windowSamples)
        var start = 0L
        while (start < total) {
            val length = minOf(windowSamples.toLong(), total - start).toInt()
            var read = 0
            while (read < length) {
                val n = reader.read(start + read, buffer, read, length - read)
                if (n <= 0) break
                read += n
            }
            if (read <= 0) break
            val floats = FloatArray(read) { buffer[it] / 32768f }
            val result = decodeSamples(context, language, floats)
            if (result.isNotBlank()) {
                val startMs = start * 1000L / SAMPLE_RATE
                val endMs = (start + read) * 1000L / SAMPLE_RATE
                segments.add(Segment(startMs, endMs, result))
                if (text.isNotEmpty()) text.append(' ')
                text.append(result)
                onText(text.toString())
            }
            start += read
            onProgress(start.toFloat() / total)
        }
    }
}
