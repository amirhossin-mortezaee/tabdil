package ir.tabdil.app.speech

import android.content.Context
import android.net.Uri
import ir.tabdil.app.Preferences
import ir.tabdil.app.audio.MediaAudioExtractor
import kotlinx.coroutines.CancellationException
import java.io.File

object FileTranscription {

    const val STAGE_EXTRACT = "استخراج صدا از فایل"
    const val STAGE_PREPARE = "آماده‌سازی موتور تشخیص گفتار"
    const val STAGE_RECOGNIZE = "تشخیص گفتار"
    const val STAGE_SAVE = "ذخیرهٔ متن"

    data class Result(val text: String, val durationMs: Long)

    fun transcribe(
        context: Context,
        uri: Uri,
        onUpdate: (String, Float) -> Unit,
        isCancelled: () -> Boolean,
    ): Result {
        val language = Preferences.language(context)
        val dir = File(context.cacheDir, "transcribe").apply { mkdirs() }
        val wav = File(dir, "input-${System.nanoTime()}.wav")
        try {
            onUpdate(STAGE_EXTRACT, 0f)
            val extractedMs = MediaAudioExtractor.extract(
                context = context,
                uri = uri,
                out = wav,
                isCancelled = isCancelled,
            ) { done, total ->
                if (total > 0) {
                    onUpdate(
                        STAGE_EXTRACT,
                        (done.toFloat() / total.toFloat()).coerceIn(0f, 1f),
                    )
                }
            }
            if (isCancelled()) throw CancellationException()

            onUpdate(STAGE_PREPARE, 0f)
            val segments = Transcriber.transcribeWav(
                context = context,
                wav = wav,
                language = language,
                isCancelled = isCancelled,
                onProgress = { fraction -> onUpdate(STAGE_RECOGNIZE, fraction) },
            )

            onUpdate(STAGE_SAVE, 1f)
            val text = segments.joinToString(" ") { it.text }.trim()
            val durationMs = if (extractedMs > 0) extractedMs else segments.lastOrNull()?.endMs ?: 0L
            return Result(text, durationMs)
        } finally {
            runCatching { wav.delete() }
        }
    }
}
