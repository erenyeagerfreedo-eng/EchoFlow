package com.echoflow.app

import com.echoflow.app.data.caption.VadSentenceChunker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class VadSentenceChunkerTest {

    @Test
    fun cutsAtNaturalSilenceValleyBetweenSpeechSegments() {
        val sr = 16000
        val totalSamples = sr * 9 // 9 seconds: 3.5s speech + 0.6s silence + 4.9s speech
        val pcm = ShortArray(totalSamples) { i ->
            val t = i.toDouble() / sr
            if (t in 3.5..4.1) {
                0
            } else {
                (sin(t * 2.0 * Math.PI * 220.0) * 8000.0).toInt().toShort()
            }
        }
        val cuts = VadSentenceChunker.findCutPoints(pcm, sr)
        assertEquals("Should split into exactly 2 sentences at the silence valley", 2, cuts.size)
        val cutSec = cuts[0].endSample.toDouble() / sr
        assertTrue("Cut point ($cutSec s) must fall inside silence gap [3.4, 4.2]", cutSec in 3.4..4.2)
    }

    @Test
    fun forceSplitsContinuousSpeechWithinMaxLength() {
        val sr = 16000
        val totalSamples = sr * 15
        val pcm = ShortArray(totalSamples) { i ->
            val t = i.toDouble() / sr
            (sin(t * 2.0 * Math.PI * 260.0) * 7000.0).toInt().toShort()
        }
        val cuts = VadSentenceChunker.findCutPoints(pcm, sr, minSentenceMs = 2500, maxSentenceMs = 9200)
        assertTrue("Continuous 15s speech should split into at least 2 parts", cuts.size >= 2)
        assertEquals(0, cuts.first().startSample)
        assertEquals(totalSamples, cuts.last().endSample)
    }
}
