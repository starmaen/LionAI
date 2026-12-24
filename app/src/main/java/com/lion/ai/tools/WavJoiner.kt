package com.lion.ai.tools

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * يضمّ مقاطع WAV بالترتيب في ملف واحد (بلا تحميل الناتج في الذاكرة)، ويضع كل مقطع
 * عند وقته بحشو صمت. إن طال مقطع عن فرصته يبدأ التالي بعده مباشرة. نقي بلا أندرويد.
 */
class WavJoiner(out: File) : Closeable {
    private val raf = RandomAccessFile(out, "rw").apply { setLength(0) }
    private var format: ByteArray? = null
    private var written = 0L

    fun add(part: File, startMs: Long = -1L): Boolean {
        val bytes = part.readBytes()
        if (bytes.size < 12 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF") return false
        var pos = 12
        var fmt: ByteArray? = null
        var dataAt = -1
        var dataLen = 0
        while (pos >= 0 && pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val len = le32(bytes, pos + 4)
            if (len < 0) break
            val body = pos + 8
            val available = minOf(len, bytes.size - body)
            if (id == "fmt ") fmt = bytes.copyOfRange(body, body + available)
            if (id == "data") {
                dataAt = body
                dataLen = available
            }
            pos = body + len + (len and 1)
        }
        if (fmt == null || fmt.size < 16 || dataAt < 0) return false
        val first = format
        if (first == null) {
            format = fmt
            raf.write(ByteArray(28 + fmt.size))
        } else if (!first.contentEquals(fmt)) {
            return false
        }
        if (startMs > 0) {
            val byteRate = le32(fmt, 8).toLong()
            val align = ((fmt[12].toInt() and 0xFF) or ((fmt[13].toInt() and 0xFF) shl 8)).coerceAtLeast(1)
            var gap = startMs * byteRate / 1000L / align * align - written
            val silence = ByteArray(8192)
            while (gap > 0) {
                val n = minOf(gap, silence.size.toLong()).toInt()
                raf.write(silence, 0, n)
                written += n
                gap -= n
            }
        }
        raf.write(bytes, dataAt, dataLen)
        written += dataLen
        return true
    }

    override fun close() {
        format?.let { fmt ->
            raf.seek(0)
            raf.writeBytes("RIFF")
            writeLe32(20L + fmt.size + written)
            raf.writeBytes("WAVEfmt ")
            writeLe32(fmt.size.toLong())
            raf.write(fmt)
            raf.writeBytes("data")
            writeLe32(written)
        }
        raf.close()
    }

    private fun writeLe32(value: Long) {
        raf.write(ByteArray(4) { ((value shr (8 * it)) and 0xFF).toByte() })
    }

    private fun le32(b: ByteArray, at: Int): Int =
        (0..3).fold(0) { acc, i -> acc or ((b[at + i].toInt() and 0xFF) shl (8 * i)) }
}
