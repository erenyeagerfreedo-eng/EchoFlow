package com.echoflow.app

import com.echoflow.app.data.audio.ChineseVoiceSpeaker
import com.echoflow.app.data.caption.MultiSentenceSplitter
import com.echoflow.app.data.caption.SandwichWindowSelector
import com.echoflow.app.data.caption.SilenceValleySnapper
import com.echoflow.app.data.caption.TranscriptSegment
import com.echoflow.app.data.caption.TranscriptSegmentMerger
import com.echoflow.app.data.podcast.CacheTaskPhase
import com.echoflow.app.data.podcast.TranscriptHelper
import com.echoflow.app.data.remote.ParaformerTranscriptParser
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

    @Test
    fun multiSentenceSplitterSplitsMatchedEnZhAndSnapsToValley() {
        val segs = listOf(
            TranscriptSegment(
                startMs = 0L,
                endMs = 4000L,
                en = "That joke really caught me off guard. Everybody in the room started laughing.",
                zh = "那个笑话真的让我猝不及防。屋里的每个人都笑了起来。"
            )
        )
        // Expected proportional cut near ~1900ms (frame 47); put silence valley at frame 49 (1960ms)
        val rms = MutableList(110) { 1000f }
        rms[49] = 30f
        val split = MultiSentenceSplitter.splitMultiSentenceSegments(segs, rms, frameMs = 40, searchWindowMs = 280)
        assertEquals(2, split.size)
        assertEquals("That joke really caught me off guard.", split[0].en)
        assertEquals("那个笑话真的让我猝不及防。", split[0].zh)
        assertEquals("Everybody in the room started laughing.", split[1].en)
        assertEquals("屋里的每个人都笑了起来。", split[1].zh)
        assertEquals(1960L, split[0].endMs)
        assertEquals(1960L, split[1].startMs)
    }

    @Test
    fun multiSentenceSplitterKeepsAbbreviationsAndMismatchedCountsIntact() {
        val abbrSeg = TranscriptSegment(
            startMs = 0L,
            endMs = 4000L,
            en = "I met Dr. Smith in the U.S. yesterday morning.",
            zh = "我昨天早上在美国见到了史密斯医生。"
        )
        val mismatchSeg = TranscriptSegment(
            startMs = 4000L,
            endMs = 8000L,
            en = "First sentence is here. Second sentence follows right after.",
            zh = "这里把两句话合译成了一句中文"
        )
        val split = MultiSentenceSplitter.splitMultiSentenceSegments(listOf(abbrSeg, mismatchSeg), emptyList())
        assertEquals(2, split.size)
        assertEquals(abbrSeg.en, split[0].en)
        assertEquals(mismatchSeg.en, split[1].en)
        assertEquals(mismatchSeg.zh, split[1].zh)
    }

    @Test
    fun sandwichWindowSelectorRewindsToPreviousSentenceOnReactionDelay() {
        val segs = listOf(
            TranscriptSegment(startMs = 0L, endMs = 3200L, en = "First sentence here.", zh = "第一句。"),
            TranscriptSegment(startMs = 3300L, endMs = 6800L, en = "Second sentence starts.", zh = "第二句。")
        )
        // 刚进第二句 500ms（人类反应延迟） -> 自动回到上一句
        val wPrev = SandwichWindowSelector.selectTargetWindow(segs, curPosMs = 3800L)
        assertEquals(0, wPrev.segIdx)
        assertEquals(0L, wPrev.startMs)
        assertEquals(3200L, wPrev.endMs)

        // 已经在第二句中段 -> 停留在第二句
        val wCur = SandwichWindowSelector.selectTargetWindow(segs, curPosMs = 5200L)
        assertEquals(1, wCur.segIdx)
        assertEquals(3300L, wCur.startMs)
        assertEquals(6800L, wCur.endMs)

        // 无字幕在线听 -> 紧凑回退 3.8s
        val wEmpty = SandwichWindowSelector.selectTargetWindow(emptyList(), curPosMs = 10_000L)
        assertEquals(-1, wEmpty.segIdx)
        assertEquals(6200L, wEmpty.startMs)
        assertEquals(10_000L, wEmpty.endMs)
    }

    @Test
    fun chineseSpeechDynamicTimeoutScalesWithTextLength() {
        val shortMs = ChineseVoiceSpeaker.computeDynamicTimeoutMs("你好")
        val longMs = ChineseVoiceSpeaker.computeDynamicTimeoutMs("这句话比较长，包含三十多个汉字，用来确保完整朗读不会被过早超时截断叠音。")
        val hugeMs = ChineseVoiceSpeaker.computeDynamicTimeoutMs("长".repeat(120))
        assertTrue(shortMs >= 7_500L)
        assertTrue(longMs > 15_000L)
        assertEquals(28_000L, hugeMs)
    }

    @Test
    fun paraformerParserBuildsWordLevelSegmentsAndSplitsLongRunOnSentences() {
        val raw = """
            {
              "transcripts": [
                {
                  "channel_id": 0,
                  "sentences": [
                    {
                      "begin_time": 100,
                      "end_time": 4200,
                      "text": "I met Dr. Smith yesterday. He laughed so hard.",
                      "words": [
                        {"begin_time": 100, "end_time": 250, "text": "I", "punctuation": ""},
                        {"begin_time": 260, "end_time": 480, "text": "met", "punctuation": ""},
                        {"begin_time": 500, "end_time": 760, "text": "Dr", "punctuation": "."},
                        {"begin_time": 780, "end_time": 1150, "text": "Smith", "punctuation": ""},
                        {"begin_time": 1160, "end_time": 1700, "text": "yesterday", "punctuation": "."},
                        {"begin_time": 1820, "end_time": 2000, "text": "He", "punctuation": ""},
                        {"begin_time": 2020, "end_time": 2500, "text": "laughed", "punctuation": ""},
                        {"begin_time": 2520, "end_time": 2800, "text": "so", "punctuation": ""},
                        {"begin_time": 2820, "end_time": 3400, "text": "hard", "punctuation": "."}
                      ]
                    },
                    {
                      "begin_time": 4500,
                      "end_time": 10200,
                      "text": "When we finally walked out onto the stage, everyone stood up immediately and cheered.",
                      "words": [
                        {"begin_time": 4500, "end_time": 4900, "text": "When", "punctuation": ""},
                        {"begin_time": 4920, "end_time": 5300, "text": "we", "punctuation": ""},
                        {"begin_time": 5320, "end_time": 6000, "text": "finally", "punctuation": ""},
                        {"begin_time": 6020, "end_time": 6700, "text": "walked", "punctuation": ""},
                        {"begin_time": 6720, "end_time": 7200, "text": "out", "punctuation": ""},
                        {"begin_time": 7220, "end_time": 7700, "text": "onto", "punctuation": ""},
                        {"begin_time": 7720, "end_time": 8000, "text": "the", "punctuation": ""},
                        {"begin_time": 8020, "end_time": 8500, "text": "stage", "punctuation": ","},
                        {"begin_time": 8750, "end_time": 9200, "text": "everyone", "punctuation": ""},
                        {"begin_time": 9220, "end_time": 9500, "text": "stood", "punctuation": ""},
                        {"begin_time": 9520, "end_time": 9750, "text": "up", "punctuation": ""},
                        {"begin_time": 9770, "end_time": 10200, "text": "cheered", "punctuation": "."}
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val segs = ParaformerTranscriptParser.parseTranscriptionJson(raw)
        assertEquals(4, segs.size)
        // Dr. 缩写不被切开
        assertEquals("I met Dr. Smith yesterday.", segs[0].en)
        assertEquals(100L, segs[0].startMs)
        assertEquals(1760L, segs[0].endMs) // gap 120ms midpoint
        assertEquals("He laughed so hard.", segs[1].en)
        assertEquals(1820L, segs[1].startMs)
        // 长句超过 3.6s 后在逗号处精准切分
        assertEquals("When we finally walked out onto the stage,", segs[2].en)
        assertEquals("everyone stood up cheered.", segs[3].en)
    }
}
