package ir.tabdil.app.audio

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

object TextFileReader {
    private const val MAX_BYTES = 8 * 1024 * 1024

    fun read(context: Context, uri: Uri): String {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("خواندن فایل ممکن نشد")
        val bytes = stream.use { input ->
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                buffer.write(chunk, 0, n)
                if (buffer.size() >= MAX_BYTES) break
            }
            buffer.toByteArray()
        }
        if (bytes.isEmpty()) return ""
        return decode(bytes)
    }

    private fun decode(bytes: ByteArray): String {
        var start = 0
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            start = 3
        }
        val body = if (start > 0) bytes.copyOfRange(start, bytes.size) else bytes
        val utf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body))
                .toString()
        }.getOrNull()
        if (utf8 != null) return utf8
        return String(body, Charset.forName("windows-1256"))
    }
}
