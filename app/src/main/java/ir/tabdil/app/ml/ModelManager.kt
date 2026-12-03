package ir.tabdil.app.ml

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads the speech models on first use so the APK stays small.
 * Files are stored in the app's private files directory and loaded from disk
 * by sherpa-onnx (assetManager = null).
 */
object ModelManager {
    private const val BASE_URL =
        "https://github.com/amirhossin-mortezaee/tabdil/releases/download/models-v1"

    data class Spec(val name: String, val bytes: Long)

    const val ENCODER = "base-encoder.int8.onnx"
    const val DECODER = "base-decoder.int8.onnx"
    const val TOKENS = "base-tokens.txt"
    const val VAD = "silero_vad.onnx"

    private val specs = listOf(
        Spec(ENCODER, 29_120_534L),
        Spec(DECODER, 130_672_026L),
        Spec(TOKENS, 816_730L),
        Spec(VAD, 643_854L),
    )

    @Volatile private var cancelled = false

    fun directory(context: Context): File = File(context.filesDir, "models")

    fun path(context: Context, name: String): String =
        File(directory(context), name).absolutePath

    fun totalBytes(): Long = specs.sumOf { it.bytes }

    fun isReady(context: Context): Boolean = specs.all { spec ->
        File(directory(context), spec.name).length() == spec.bytes
    }

    fun cancel() {
        cancelled = true
    }

    fun resetCancel() {
        cancelled = false
    }

    fun download(context: Context, onProgress: (Float) -> Unit) {
        cancelled = false
        val dir = directory(context).apply { mkdirs() }
        val total = totalBytes()
        var done = 0L

        for (spec in specs) {
            if (cancelled) throw IOException("دانلود لغو شد")

            val target = File(dir, spec.name)
            if (target.length() == spec.bytes) {
                done += spec.bytes
                onProgress(done.toFloat() / total)
                continue
            }

            val part = File(dir, spec.name + ".part")
            if (part.exists()) part.delete()

            var reported = 0L
            downloadOne("$BASE_URL/${spec.name}", part) { written ->
                if (written - reported >= 256 * 1024) {
                    reported = written
                    onProgress(((done + written).toFloat() / total).coerceIn(0f, 1f))
                }
            }

            if (part.length() != spec.bytes) {
                part.delete()
                throw IOException("دانلود ${spec.name} کامل نشد؛ دوباره تلاش کن")
            }
            if (target.exists() && !target.delete()) {
                throw IOException("جایگزینی ${spec.name} ممکن نشد")
            }
            if (!part.renameTo(target)) {
                throw IOException("ذخیرهٔ ${spec.name} ممکن نشد")
            }

            done += spec.bytes
            onProgress(done.toFloat() / total)
        }
    }

    private fun downloadOne(url: String, target: File, onWritten: (Long) -> Unit) {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "Tabdil-Android")
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw IOException("دانلود مدل با خطای $code متوقف شد")
            }
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var written = 0L
                    while (true) {
                        if (cancelled) throw IOException("دانلود لغو شد")
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        written += n
                        onWritten(written)
                    }
                    output.flush()
                }
            }
        } finally {
            connection.disconnect()
        }
    }
}
