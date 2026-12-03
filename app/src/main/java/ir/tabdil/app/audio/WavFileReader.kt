package ir.tabdil.app.audio

import java.io.File
import java.io.RandomAccessFile

class WavFileReader(file: File) {

    val sampleRate: Int
    val channels: Int
    val totalSamples: Long
    private val raf: RandomAccessFile

    init {
        raf = RandomAccessFile(file, "r")
        val header = ByteArray(WavFileWriter.HEADER_SIZE)
        raf.readFully(header)
        require(String(header, 0, 4) == "RIFF" && String(header, 8, 4) == "WAVE") {
            "فایل صوتی معتبر نیست"
        }
        val format = leShort(header, 20)
        require(format == 1) { "فایل صوتی باید PCM باشد" }
        channels = leShort(header, 22).coerceAtLeast(1)
        sampleRate = leInt(header, 24)
        val bits = leShort(header, 34)
        require(bits == 16) { "فایل صوتی باید ۱۶ بیتی باشد" }
        val dataBytes = leInt(header, 40).toLong()
        totalSamples = if (dataBytes > 0) dataBytes / (2L * channels) else (raf.length() - WavFileWriter.HEADER_SIZE) / (2L * channels)
    }

    fun read(
        startSample: Long,
        out: ShortArray,
        offset: Int = 0,
        count: Int = out.size - offset,
    ): Int {
        if (startSample >= totalSamples) return 0
        val want = minOf(count.toLong(), totalSamples - startSample).toInt()
        if (want <= 0) return 0
        val bytes = ByteArray(want * 2 * channels)
        raf.seek(WavFileWriter.HEADER_SIZE + startSample * 2L * channels)
        var read = 0
        while (read < bytes.size) {
            val n = raf.read(bytes, read, bytes.size - read)
            if (n <= 0) break
            read += n
        }
        val frames = read / (2 * channels)
        var j = 0
        for (i in 0 until frames) {
            var sum = 0
            for (c in 0 until channels) {
                sum += leShort(bytes, j)
                j += 2
            }
            out[offset + i] = (sum / channels).toShort()
        }
        return frames
    }

    fun close() {
        runCatching { raf.close() }
    }

    private fun leShort(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun leInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}
