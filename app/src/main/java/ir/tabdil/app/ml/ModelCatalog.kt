package ir.tabdil.app.ml

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * The Whisper models a person can download inside the app, plus a
 * hardware-based recommendation. Nothing is bundled with the APK.
 */
object ModelCatalog {

    data class Part(val name: String, val bytes: Long)

    data class Model(
        val id: String,
        val title: String,
        val description: String,
        val releaseTag: String,
        val encoder: String,
        val encoderBytes: Long,
        val decoder: String,
        val decoderBytes: Long,
        val tokens: String,
        val tokensBytes: Long,
    ) {
        val parts: List<Part>
            get() = listOf(
                Part(encoder, encoderBytes),
                Part(decoder, decoderBytes),
                Part(tokens, tokensBytes),
            )

        val downloadBytes: Long
            get() = encoderBytes + decoderBytes + tokensBytes
    }

    const val VAD = "silero_vad.onnx"
    const val VAD_BYTES = 643_854L
    const val VAD_TAG = "models-v1"

    val tiny = Model(
        id = "tiny",
        title = "Whisper Tiny",
        description = "سبک‌ترین مدل برای گوشی‌های کم‌حافظه؛ فارسی را می‌فهمد ولی دقتش کمتر است.",
        releaseTag = "models-tiny",
        encoder = "tiny-encoder.int8.onnx",
        encoderBytes = 12_937_772L,
        decoder = "tiny-decoder.int8.onnx",
        decoderBytes = 89_855_401L,
        tokens = "tiny-tokens.txt",
        tokensBytes = 816_730L,
    )

    val base = Model(
        id = "base",
        title = "Whisper Base",
        description = "تعادل حجم و دقت؛ فارسی و کلمه‌های انگلیسی را با هم خوب می‌فهمد.",
        releaseTag = "models-v1",
        encoder = "base-encoder.int8.onnx",
        encoderBytes = 29_120_534L,
        decoder = "base-decoder.int8.onnx",
        decoderBytes = 130_672_026L,
        tokens = "base-tokens.txt",
        tokensBytes = 816_730L,
    )

    val small = Model(
        id = "small",
        title = "Whisper Small",
        description = "دقیق‌ترین مدل برای جمله‌های فارسی با کلمه‌های انگلیسی؛ حدود ۳۴۳ مگابایت.",
        releaseTag = "models-small",
        encoder = "small-encoder.int8.onnx",
        encoderBytes = 96_589_312L,
        decoder = "small-decoder.int8.onnx",
        decoderBytes = 262_226_114L,
        tokens = "small-tokens.txt",
        tokensBytes = 816_730L,
    )

    val models: List<Model> = listOf(tiny, base, small)

    fun byId(id: String?): Model? = models.firstOrNull { it.id == id }

    data class Recommendation(val model: Model, val reason: String)

    @Suppress("DEPRECATION")
    fun recommendation(context: Context): Recommendation {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        val ramGb = (info.totalMem / (1024.0 * 1024.0 * 1024.0)).toInt()
        val cores = Runtime.getRuntime().availableProcessors()
        val lowRam = manager.isLowRamDevice

        val model = when {
            lowRam || ramGb < 4 || cores < 4 -> tiny
            ramGb >= 7 && cores >= 8 -> small
            else -> base
        }

        val reason = buildString {
            append("گوشی تو $ramGb گیگ رم و $cores هسته دارد — ")
            when (model) {
                small -> append("برای همین Small را پیشنهاد می‌کنم: دقیق‌ترین برای فارسی، ولی دانلودش ۳۴۳ مگابایت است.")
                base -> append("برای همین Base را پیشنهاد می‌کنم: دقت خوب با دانلود ۱۵۳ مگابایت. اگر گوشی قوی‌تر داری، Small دقیق‌تر است.")
                else -> append("برای همین Tiny را پیشنهاد می‌کنم: سبک‌ترین، ولی دقت فارسی‌اش کمتر است.")
            }
        }
        return Recommendation(model, reason)
    }
}
