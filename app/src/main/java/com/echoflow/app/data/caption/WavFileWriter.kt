package com.echoflow.app.data.caption

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Streaming writer for 16-bit signed little-endian mono PCM WAV files.
 */
class WavFileWriter(
    val file: File,
    private val sampleRate: Int = 16000,
    private val channels: Int = 1
) : Closeable {

    private var out: BufferedOutputStream
    private var byteBuf = ByteArray(4096)
    var dataBytesWritten: Long = 0L
        private set
    private var finished = false

    init {
        file.parentFile?.mkdirs()
        out = BufferedOutputStream(FileOutputStream(file))
        out.write(buildHeader(0L, sampleRate, channels))
    }

    fun appendSamples(samples: ShortArray, count: Int = samples.size) {
        if (finished || count <= 0) return
        val n = count.coerceAtMost(samples.size)
        val needed = n * 2
        if (byteBuf.size < needed) {
            byteBuf = ByteArray(needed)
        }
        var j = 0
        for (i in 0 until n) {
            val s = samples[i].toInt()
            byteBuf[j++] = (s and 0xFF).toByte()
            byteBuf[j++] = ((s ushr 8) and 0xFF).toByte()
        }
        out.write(byteBuf, 0, needed)
        dataBytesWritten += needed
    }

    fun finish() {
        if (finished) return
        finished = true
        try {
            out.flush()
            out.close()
        } catch (_: Exception) {}
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0L)
            raf.write(buildHeader(dataBytesWritten, sampleRate, channels))
        }
    }

    override fun close() {
        finish()
    }

    companion object {
        fun buildHeader(dataLenBytes: Long, sampleRate: Int = 16000, channels: Int = 1): ByteArray {
            val byteRate = sampleRate * channels * 2
            val blockAlign = (channels * 2).toShort()
            val bitsPerSample: Short = 16
            val riffChunkSize = (36L + dataLenBytes).toInt()

            return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put('R'.code.toByte())
                put('I'.code.toByte())
                put('F'.code.toByte())
                put('F'.code.toByte())
                putInt(riffChunkSize)
                put('W'.code.toByte())
                put('A'.code.toByte())
                put('V'.code.toByte())
                put('E'.code.toByte())
                put('f'.code.toByte())
                put('m'.code.toByte())
                put('t'.code.toByte())
                put(' '.code.toByte())
                putInt(16) // PCM subchunk size
                putShort(1) // AudioFormat PCM = 1
                putShort(channels.toShort())
                putInt(sampleRate)
                putInt(byteRate)
                putShort(blockAlign)
                putShort(bitsPerSample)
                put('d'.code.toByte())
                put('a'.code.toByte())
                put('t'.code.toByte())
                put('a'.code.toByte())
                putInt(dataLenBytes.toInt())
            }.array()
        }

        fun writeClip(file: File, samples: ShortArray, sampleRate: Int = 16000) {
            WavFileWriter(file, sampleRate = sampleRate, channels = 1).use { writer ->
                writer.appendSamples(samples, samples.size)
            }
        }
    }
}
