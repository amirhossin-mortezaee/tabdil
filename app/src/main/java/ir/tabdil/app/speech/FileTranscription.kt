package ir.tabdil.app.speech

import android.content.Context
import android.net.Uri
import ir.tabdil.app.Preferences
import ir.tabdil.app.audio.MediaAudioExtractor
import java.io.File

object FileTranscription {

    data class Result(val text: String, val durationMs: Long)

    fun transcribe(
        context: Context,
        uri: Uri,
        onStage: (String) -> Unit,
        onProgress: (Float) -> Unit,
    ): Result {
        val language = Preferences.language(context)
        val dir = File(context.cacheDir, "transcribe").apply { mkdirs() }
        val wav = File(dir, "input.wav")
        try {
            onStage("استخراج صدا از فایل…")
            onProgress(0f)
            val extractedMs = MediaAudioExtractor.extract(context, uri, wav) { done, total ->
                if (total > 0L) {
                    val fraction = done.toFloat() / total.toFloat()
                    onProgress((fraction * 0.3f).coerceIn(0f, 0.3f))
                }
            }

            onStage("آماده‌سازی موتور تشخیص گفتار…")
            val segments = Transcriber.transcribeWav(
                context = context,
                wav = wav,
                language = language,
                onProgress = { fraction ->
                    onProgress((0.3f + fraction * 0.7f).coerceIn(0.3f, 1f))
                },
            )

            onStage("ذخیرهٔ متن…")
            val text = segments.joinToString(" ") { it.text }.trim()
            val durationMs = if (extractedMs > 0) {
                extractedMs
            } else {
                segments.lastOrNull()?.endMs ?: 0L
            }
            return Result(text, durationMs)
        } finally {
            runCatching { wav.delete() }
        }
    }
}
