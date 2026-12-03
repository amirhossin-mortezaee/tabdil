package ir.tabdil.app.ml

import android.content.Context
import ir.tabdil.app.Preferences
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads the selected Whisper model on demand. Files live in the app's
 * private files directory and are loaded from disk by sherpa-onnx
 * (assetManager = null), so the APK itself carries no model.
 */
object ModelManager {
    private const val BASE_URL =
        "https://github.com/amirhossin-mortezaee/tabdil/releases/download"

    @Volatile private var cancelled = false

    fun directory(context: Context): File = File(context.filesDir, "models")

    fun path(context: Context, name: String): String =
        File(directory(context), name).absolutePath

    fun vadPath(context: Context): String = path(context, ModelCatalog.VAD)

    fun selected(context: Context): ModelCatalog.Model {
        val stored = ModelCatalog.byId(Preferences.model(context))
        if (stored != null) return stored
        val recommended = ModelCatalog.recommendation(context).model
        if (isInstalled(context, recommended)) return recommended
        return ModelCatalog.models.firstOrNull { isInstalled(context, it) } ?: recommended
    }

    fun isInstalled(context: Context, model: ModelCatalog.Model): Boolean {
        val dir = directory(context)
        if (File(dir, ModelCatalog.VAD).length() != ModelCatalog.VAD_BYTES) return false
        return model.parts.all { File(dir, it.name).length() == it.bytes }
    }

    fun isAnyInstalled(context: Context): Boolean =
        ModelCatalog.models.any { isInstalled(context, it) }

    fun select(context: Context, model: ModelCatalog.Model) {
        Preferences.setModel(context, model.id)
    }

    fun cancel() {
        cancelled = true
    }

    fun resetCancel() {
        cancelled = false
    }

    fun delete(context: Context, model: ModelCatalog.Model) {
        val dir = directory(context)
        for (part in model.parts) {
            File(dir, part.name).delete()
            File(dir, part.name + ".part").delete()
        }
        if (Preferences.model(context) == model.id) {
            Preferences.setModel(context, "")
        }
    }

    fun download(
        context: Context,
        model: ModelCatalog.Model,
        onProgress: (Float) -> Unit,
    ) {
        cancelled = false
        val dir = directory(context).apply { mkdirs() }
        val total = model.downloadBytes + ModelCatalog.VAD_BYTES
        var done = 0L

        val vad = File(dir, ModelCatalog.VAD)
        if (vad.length() != ModelCatalog.VAD_BYTES) {
            downloadFile("$BASE_URL/${ModelCatalog.VAD_TAG}/${ModelCatalog.VAD}", vad, ModelCatalog.VAD_BYTES) { written ->
                onProgress(((done + written).toFloat() / total).coerceIn(0f, 1f))
            }
            done += ModelCatalog.VAD_BYTES
            onProgress(done.toFloat() / total)
        }

        for (part in model.parts) {
            val target = File(dir, part.name)
            if (target.length() == part.bytes) {
                done += part.bytes
                onProgress(done.toFloat() / total)
                continue
            }
            downloadFile("$BASE_URL/${model.releaseTag}/${part.name}", target, part.bytes) { written ->
                onProgress(((done + written).toFloat() / total).coerceIn(0f, 1f))
            }
            done += part.bytes
            onProgress(done.toFloat() / total)
        }
    }

    private fun downloadFile(
        url: String,
        target: File,
        bytes: Long,
        onWritten: (Long) -> Unit,
    ) {
        val part = File(target.parentFile, target.name + ".part")
        if (part.exists()) part.delete()

        var attempt = 0
        while (true) {
            attempt++
            try {
                fetchInto(url, part, onWritten)
                if (part.length() != bytes) {
                    throw IOException("دانلود ${target.name} کامل نشد")
                }
                if (target.exists() && !target.delete()) {
                    throw IOException("جایگزینی ${target.name} ممکن نشد")
                }
                if (!part.renameTo(target)) {
                    throw IOException("ذخیرهٔ ${target.name} ممکن نشد")
                }
                return
            } catch (t: IOException) {
                part.delete()
                if (cancelled || attempt >= 3) throw t
                onWritten(0L)
            }
        }
    }

    private fun fetchInto(url: String, target: File, onWritten: (Long) -> Unit) {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "Tabdil-Android")
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw IOException("دانلود با خطای $code متوقف شد")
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
