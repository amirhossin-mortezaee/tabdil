package ir.tabdil.app.speech

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineStream
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import ir.tabdil.app.audio.WavFileReader
import ir.tabdil.app.ml.ModelManager
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Offline speech recognition with Whisper (int8) and Silero VAD segmentation.
 * Models are loaded from the app's files directory; no network is used here.
 */
object Transcriber {
    const val SAMPLE_RATE = 16000
    private const val TAG = "Transcriber"

    data class Segment(val startMs: Long, val endMs: Long, val text: String)

    private const val WINDOW = 512

    private var liveRecognizer: OfflineRecognizer? = null
    private var liveLanguage: String? = null

    fun createRecognizer(context: Context, language: String): OfflineRecognizer {
        val app = context.applicationContext
        val model = ModelManager.selected(app)
        if (!ModelManager.isInstalled(app, model)) {
            throw IllegalStateException("مدل دانلود نشده است")
        }
        val whisper = OfflineWhisperModelConfig(
            encoder = ModelManager.path(app, model.encoder),
            decoder = ModelManager.path(app, model.decoder),
            language = language,
            task = "transcribe",
        )
        val modelConfig = OfflineModelConfig(
            whisper = whisper,
            tokens = ModelManager.path(app, model.tokens),
            numThreads = 2,
            modelType = "whisper",
        )
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = modelConfig,
        ).apply {
            decodingMethod = "greedy_search"
        }
        return OfflineRecognizer(config = config)
    }

    fun createVad(context: Context): Vad {
        val app = context.applicationContext
        if (!ModelManager.isInstalled(app, ModelManager.selected(app))) {
            throw IllegalStateException("مدل دانلود نشده است")
        }
        val silero = SileroVadModelConfig(
            model = ModelManager.vadPath(app),
            threshold = 0.5f,
            minSilenceDuration = 0.25f,
            minSpeechDuration = 0.25f,
            windowSize = WINDOW,
            maxSpeechDuration = 20f,
        )
        val config = VadModelConfig(
            sileroVadModelConfig = silero,
            sampleRate = SAMPLE_RATE,
            numThreads = 1,
        )
        return Vad(config = config)
    }

    @Synchronized
    private fun sharedRecognizer(context: Context, language: String): OfflineRecognizer {
        val existing = liveRecognizer
        if (existing != null && liveLanguage == language) return existing
        if (existing != null) runCatching { existing.release() }
        liveRecognizer = null
        val created = createRecognizer(context, language)
        liveRecognizer = created
        liveLanguage = language
        return created
    }

    /** Used by the live recording service, where a single stream decodes as audio arrives. */
    @Synchronized
    fun decodeSamples(context: Context, language: String, samples: FloatArray): String {
        if (samples.size < SAMPLE_RATE / 4) return ""
        val engine = sharedRecognizer(context, language)
        return decodeWith(engine, samples)
    }

    private fun decodeWith(engine: OfflineRecognizer, samples: FloatArray): String {
        if (samples.size < SAMPLE_RATE / 4) return ""
        val stream: OfflineStream = engine.createStream()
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

    /**
     * Transcribes a 16 kHz mono WAV file. Each call owns its own recognizer and VAD,
     * so several queued files can be converted at the same time.
     */
    fun transcribeWav(
        context: Context,
        wav: File,
        language: String,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {},
    ): List<Segment> {
        val app = context.applicationContext
        val reader = WavFileReader(wav)
        val total = reader.totalSamples.coerceAtLeast(1L)
        val segments = ArrayList<Segment>()
        val text = StringBuilder()
        val vad = createVad(app)
        val recognizer = createRecognizer(app, language)
        val chunk = ShortArray(WINDOW)
        val window = FloatArray(WINDOW)
        try {
            var position = 0L
            while (position < total) {
                if (isCancelled()) throw CancellationException()
                val n = reader.read(position, chunk)
                if (n <= 0) break
                for (i in 0 until n) window[i] = chunk[i] / 32768f
                vad.acceptWaveform(window.copyOf(n))
                position += n
                drain(recognizer, vad, segments, text)
                onProgress(position.toFloat() / total)
            }
            vad.flush()
            drain(recognizer, vad, segments, text)

            if (segments.isEmpty() && total > SAMPLE_RATE) {
                decodeWindows(recognizer, reader, total, segments, text, onProgress, isCancelled)
            }
        } finally {
            runCatching { vad.release() }
            runCatching { recognizer.release() }
            reader.close()
        }
        return segments
    }

    private fun drain(
        recognizer: OfflineRecognizer,
        vad: Vad,
        segments: MutableList<Segment>,
        text: StringBuilder,
    ) {
        while (!vad.empty()) {
            val segment = vad.front()
            vad.pop()
            val samples = segment.samples ?: continue
            if (samples.size < SAMPLE_RATE / 5) continue
            val startMs = segment.start * 1000L / SAMPLE_RATE
            val endMs = startMs + samples.size * 1000L / SAMPLE_RATE
            val result = decodeWith(recognizer, samples)
            if (result.isNotBlank()) {
                segments.add(Segment(startMs, endMs, result))
                if (text.isNotEmpty()) text.append(' ')
                text.append(result)
            }
        }
    }

    private fun decodeWindows(
        recognizer: OfflineRecognizer,
        reader: WavFileReader,
        total: Long,
        segments: MutableList<Segment>,
        text: StringBuilder,
        onProgress: (Float) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        val windowSamples = 25 * SAMPLE_RATE
        val buffer = ShortArray(windowSamples)
        var start = 0L
        while (start < total) {
            if (isCancelled()) throw CancellationException()
            val length = minOf(windowSamples.toLong(), total - start).toInt()
            var read = 0
            while (read < length) {
                val n = reader.read(start + read, buffer, read, length - read)
                if (n <= 0) break
                read += n
            }
            if (read <= 0) break

            val floats = FloatArray(read) { buffer[it] / 32768f }
            val result = decodeWith(recognizer, floats)
            if (result.isNotBlank()) {
                val startMs = start * 1000L / SAMPLE_RATE
                val endMs = (start + read) * 1000L / SAMPLE_RATE
                segments.add(Segment(startMs, endMs, result))
                if (text.isNotEmpty()) text.append(' ')
                text.append(result)
            }
            start += read
            onProgress(start.toFloat() / total)
        }
    }
}
