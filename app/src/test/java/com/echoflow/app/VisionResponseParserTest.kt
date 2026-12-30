package com.echoflow.app

import com.echoflow.app.data.remote.VisionResponseParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionResponseParserTest {

    @Test
    fun parsesCleanPhotoJson() {
        val raw = """
            {
              "scene_summary_en": "Morning coffee corner",
              "scene_summary_zh": "晨间咖啡角",
              "items": [
                {
                  "word": "ceramic mug",
                  "ipa": "/səˈræmɪk mʌɡ/",
                  "zh": "陶瓷马克杯",
                  "example_en": "I poured coffee into the ceramic mug.",
                  "example_zh": "我把咖啡倒进了陶瓷杯。",
                  "bbox": [300, 400, 700, 800]
                }
              ]
            }
        """.trimIndent()

        val result = VisionResponseParser.parsePhotoJson(raw)
        assertEquals("Morning coffee corner", result.sceneSummaryEn)
        assertEquals(1, result.items.size)
        val item = result.items.first()
        assertEquals("ceramic mug", item.word)
        assertEquals(300, item.bboxYmin)
        assertEquals(800, item.bboxXmax)
    }

    @Test
    fun stripsMarkdownCodeFencesAndClampsBbox() {
        val raw = """
            Here is your result:
            ```json
            {
              "scene_summary_en": "Desk setup",
              "scene_summary_zh": "书桌",
              "items": [
                {
                  "word": "laptop",
                  "zh": "笔记本电脑",
                  "bbox": [-50, 1200, 500, 100]
                }
              ]
            }
            ```
        """.trimIndent()

        val result = VisionResponseParser.parsePhotoJson(raw)
        assertEquals(1, result.items.size)
        val item = result.items.first()
        assertEquals(0, item.bboxYmin)
        assertEquals(500, item.bboxYmax)
        assertEquals(100, item.bboxXmin)
        assertEquals(1000, item.bboxXmax)
    }

    @Test
    fun handlesMalformedJsonGracefully() {
        val result = VisionResponseParser.parsePhotoJson("not json at all")
        assertTrue(result.items.isEmpty())
    }

    @Test
    fun parsesSpeakingReviewArray() {
        val raw = """
            [
              {
                "original": "I open the light",
                "issue_zh": "开灯要用 turn on",
                "natural_daily": "I turned on the light.",
                "natural_advanced": "I flipped the lights on.",
                "tip_zh": "open 只用于门窗等物理打开"
              }
            ]
        """.trimIndent()
        val cards = VisionResponseParser.parseSpeakingReviewJson(raw)
        assertEquals(1, cards.size)
        assertEquals("I turned on the light.", cards.first().naturalDaily)
    }

    @Test
    fun parsesExplicitPointObjectWithoutAxisSwap() {
        val raw = """
            {
              "scene_summary_en": "Desk with laptop corner",
              "scene_summary_zh": "桌面与笔记本一角",
              "items": [
                {
                  "word": "laptop corner",
                  "zh": "笔记本一角",
                  "point": {"x": 850, "y": 95}
                }
              ]
            }
        """.trimIndent()
        val result = VisionResponseParser.parsePhotoJson(raw, xyOrderBbox = true)
        assertEquals(1, result.items.size)
        val item = result.items.first()
        assertEquals(850, (item.bboxXmin + item.bboxXmax) / 2)
        assertEquals(95, (item.bboxYmin + item.bboxYmax) / 2)
    }

    @Test
    fun parsesQwenXyOrderBboxArrayWhenEnabled() {
        val raw = """
            {
              "scene_summary_en": "Top-right laptop",
              "scene_summary_zh": "右上角笔记本",
              "items": [
                {
                  "word": "laptop corner",
                  "zh": "笔记本一角",
                  "bbox": [700, 20, 980, 180]
                }
              ]
            }
        """.trimIndent()
        val result = VisionResponseParser.parsePhotoJson(raw, xyOrderBbox = true)
        assertEquals(1, result.items.size)
        val item = result.items.first()
        assertEquals(700, item.bboxXmin)
        assertEquals(20, item.bboxYmin)
        assertEquals(980, item.bboxXmax)
        assertEquals(180, item.bboxYmax)
    }

    @Test
    fun recoversCompleteItemsFromTruncatedJson() {
        val raw = """
            {"scene_summary_en":"Study desk items","scene_summary_zh":"书桌物品","items":[
              {"word":"correction tape","ipa":"/kəˈrekʃən teɪp/","zh":"修正带","point":{"x":540,"y":360}},
              {"word":"wireless earbuds","ipa":"/ˈwaɪərləs ˈɪrbʌdz/","zh":"无线耳机","point":{"x":480,"y":620}},
              {"word":"gel pen","zh":"中性笔","point":{"x":30
        """.trimIndent()
        val result = VisionResponseParser.parsePhotoJson(raw, xyOrderBbox = true)
        assertEquals(2, result.items.size)
        assertEquals("correction tape", result.items[0].word)
        assertEquals("wireless earbuds", result.items[1].word)
    }
}
