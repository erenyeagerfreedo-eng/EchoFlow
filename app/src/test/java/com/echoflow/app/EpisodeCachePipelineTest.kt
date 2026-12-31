package com.echoflow.app

import com.echoflow.app.data.caption.TranscriptSegment
import com.echoflow.app.data.podcast.CacheTaskPhase
import com.echoflow.app.data.podcast.TranscriptHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeCachePipelineTest {

    @Test
    fun hasBilingualDetectsChineseTranslations() {
        assertFalse(TranscriptHelper.hasBilingual("[]"))
        assertFalse(TranscriptHelper.hasBilingual("""[{"en":"Hello","zh":""}]"""))
        assertTrue(TranscriptHelper.hasBilingual("""[{"en":"Hello","zh":"你好"}]"""))
    }

    @Test
    fun serializeAndParseRoundTrip() {
        val src = listOf(
            TranscriptSegment(startMs = 1000L, endMs = 4500L, en = "Take a deep breath.", zh = "深呼吸。", isGrabbed = true),
            TranscriptSegment(startMs = 4600L, endMs = 8200L, en = "Relax your shoulders.", zh = "放松肩膀。")
        )
        val json = TranscriptHelper.serializeSegments(src)
        val back = TranscriptHelper.parseSegments(json)
        assertEquals(2, back.size)
        assertEquals("Take a deep breath.", back[0].en)
        assertEquals("深呼吸。", back[0].zh)
        assertTrue(back[0].isGrabbed)
        assertEquals(4600L, back[1].startMs)
    }

    @Test
    fun mapPipelineProgressStaysMonotonic() {
        val d0 = TranscriptHelper.mapPipelineProgress(CacheTaskPhase.DOWNLOADING, 0)
        val d100 = TranscriptHelper.mapPipelineProgress(CacheTaskPhase.DOWNLOADING, 100)
        val g0 = TranscriptHelper.mapPipelineProgress(CacheTaskPhase.GENERATING, 0)
        val g50 = TranscriptHelper.mapPipelineProgress(CacheTaskPhase.GENERATING, 50)
        val g100 = TranscriptHelper.mapPipelineProgress(CacheTaskPhase.GENERATING, 100)
        assertTrue(d0 < d100)
        assertEquals(d100, g0, 0.001f)
        assertTrue(g0 < g50 && g50 < g100)
        assertTrue(g100 <= 0.99f)
    }
}
