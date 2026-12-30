package com.echoflow.app

import com.echoflow.app.data.caption.WavFileWriter
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavFileWriterTest {

    @Test
    fun writesValidRiffWaveHeaderAndPayload() {
        val tmp = File.createTempFile("echoflow_test_", ".wav")
        try {
            val samples = shortArrayOf(0, 1000, -1000, 16000, -16000)
            WavFileWriter.writeClip(tmp, samples, sampleRate = 16000)

            val bytes = tmp.readBytes()
            val expectedDataLen = samples.size * 2
            assertEquals(44 + expectedDataLen, bytes.size)

            val riff = String(bytes, 0, 4, Charsets.US_ASCII)
            val wave = String(bytes, 8, 4, Charsets.US_ASCII)
            val data = String(bytes, 36, 4, Charsets.US_ASCII)
            assertEquals("RIFF", riff)
            assertEquals("WAVE", wave)
            assertEquals("data", data)

            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(36 + expectedDataLen, buf.getInt(4))
            assertEquals(16000, buf.getInt(24))
            assertEquals(expectedDataLen, buf.getInt(40))
        } finally {
            tmp.delete()
        }
    }
}
