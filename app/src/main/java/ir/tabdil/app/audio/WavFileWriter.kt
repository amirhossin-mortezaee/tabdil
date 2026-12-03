package ir.tabdil.app.audio

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavFileWriter(
    file: File,
    private val sampleRate: Int = 16000,
    private val channels: Int = 1,
) : Closeable {

    private val raf = RandomAccessFile(file, "rw")
    private var dataBytes = 0L
    private var closed = false

    val framesWritten: Long
        get() = dataBytes / (2L * channels)

    init {
        raf.setLength(0L)
        raf.write(ByteArray(HEADER_SIZE))
    }

    fun write(samples: ShortArray, count: Int) {
        if (count <= 0) return
        val bytes = ByteArray(count * 2)
        var j = 0
        for (i in 0 until count) {
            val value = samples[i].toInt()
            bytes[j++] = (value and 0xFF).toByte()
            bytes[j++] = ((value shr 8) and 0xFF).toByte()
        }
        raf.write(bytes)
        dataBytes += bytes.size
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            raf.seek(0L)
            writeHeader()
            raf.setLength(HEADER_SIZE + dataBytes)
        } finally {
            raf.close()
        }
    }

    private fun writeHeader() {
        val byteRate = sampleRate * channels * 2
        val header = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt((36 + dataBytes).toInt())
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1)
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort((channels * 2).toShort())
        header.putShort(16)
        header.put("data".toByteArray())
        header.putInt(dataBytes.toInt())
        raf.write(header.array())
    }

    companion object {
        const val HEADER_SIZE = 44
    }
}
