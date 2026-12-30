package com.echoflow.app

import com.echoflow.app.data.caption.TranscriptFormatter
import com.echoflow.app.data.caption.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptFormatterTest {

    @Test
    fun formatsAllSegmentsAndTrailingLiveUtterance() {
        val segs = listOf(
            TranscriptSegment(0, 2000, "First sentence.", "第一句。"),
            TranscriptSegment(2000, 4500, "Second sentence.", "")
        )
        val bilingual = TranscriptFormatter.formatAll(segs, "Live partial", "实时中", includeChinese = true)
        assertEquals("First sentence.\n第一句。\n\nSecond sentence.\n\nLive partial\n实时中", bilingual)

        val englishOnly = TranscriptFormatter.formatAll(segs, "Live partial", "实时中", includeChinese = false)
        assertEquals("First sentence.\n\nSecond sentence.\n\nLive partial", englishOnly)

        assertEquals(3, TranscriptFormatter.countSentences(segs, "Live partial"))
    }

    @Test
    fun handlesEmptyTranscript() {
        assertEquals("", TranscriptFormatter.formatAll(emptyList()))
        assertEquals(0, TranscriptFormatter.countSentences(emptyList()))
    }
}
