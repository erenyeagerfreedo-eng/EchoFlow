package com.echoflow.app

import com.echoflow.app.data.caption.SilenceValleySnapper
import com.echoflow.app.data.caption.TranscriptSegment
import com.echoflow.app.data.caption.TranscriptSegmentMerger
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

    @Test
    fun mergeShortFragmentsCombinesIsolatedWords() {
        val raw = listOf(
            TranscriptSegment(startMs = 0L, endMs = 1000L, en = "Weak I", zh = ""),
            TranscriptSegment(startMs = 1200L, endMs = 5200L, en = "really enjoy learning English with podcasts", zh = ""),
            TranscriptSegment(startMs = 6000L, endMs = 9500L, en = "every single morning during my commute", zh = "")
        )
        val merged = TranscriptSegmentMerger.mergeShortFragments(raw)
        assertEquals(2, merged.size)
        assertTrue(merged[0].en.startsWith("Weak I really enjoy"))
    }

    @Test
    fun silenceValleySnapperMovesBoundaryToLowestEnergy() {
        val segs = listOf(
            TranscriptSegment(startMs = 0L, endMs = 2000L, en = "First full sentence here", zh = "第一句"),
            TranscriptSegment(startMs = 2000L, endMs = 4500L, en = "Second full sentence here", zh = "第二句")
        )
        // Frame 40ms -> boundary at 2000ms is frame 50; place silence valley at frame 55 (2200ms)
        val rms = MutableList(120) { 1200f }
        rms[55] = 40f
        val snapped = SilenceValleySnapper.snapBoundaries(segs, rms, frameMs = 40, searchWindowMs = 360)
        assertEquals(2200L, snapped[0].endMs)
        assertEquals(2200L, snapped[1].startMs)
    }
}
