package com.echoflow.app

import com.echoflow.app.data.remote.ModelAutoSelector
import com.echoflow.app.data.remote.ModelListParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelListParserTest {

    @Test
    fun parsesOpenAiCompatibleModelsList() {
        val json = """
            {
              "object": "list",
              "data": [
                {"id": "qwen3-vl-plus", "object": "model"},
                {"id": "qwen-omni-turbo", "object": "model"},
                {"id": "qwen-flash", "object": "model"}
              ]
            }
        """.trimIndent()
        val ids = ModelListParser.parseModelIds(json)
        assertEquals(listOf("qwen-flash", "qwen-omni-turbo", "qwen3-vl-plus"), ids)
    }

    @Test
    fun handlesInvalidModelsJsonSafely() {
        assertTrue(ModelListParser.parseModelIds("oops").isEmpty())
    }

    @Test
    fun autoPicksBailianModelsAndExcludesNonChatModels() {
        val ids = listOf(
            "text-embedding-v3",
            "cosyvoice-v2",
            "wanx2.1-t2i-plus",
            "paraformer-realtime-v2",
            "qwen-flash",
            "qwen-plus",
            "qwen3-vl-flash",
            "qwen-vl-plus",
            "qwen-omni-turbo"
        )
        val picked = ModelAutoSelector.autoPick(
            availableIds = ids,
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            fallbackText = "old-text",
            fallbackVision = "old-vision",
            fallbackAudio = "old-audio"
        )
        assertTrue(picked.matchedFromServer)
        assertEquals("qwen-flash", picked.textModel)
        assertEquals("qwen3-vl-flash", picked.visionModel)
        assertEquals("qwen-omni-turbo", picked.audioModel)
    }

    @Test
    fun autoPicksGeminiFlashAcrossAllModalities() {
        val ids = listOf("text-embedding-004", "gemini-2.5-flash", "gemini-2.0-flash")
        val picked = ModelAutoSelector.autoPick(
            availableIds = ids,
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            fallbackText = "old",
            fallbackVision = "old",
            fallbackAudio = "old"
        )
        assertTrue(picked.matchedFromServer)
        assertEquals("gemini-2.5-flash", picked.textModel)
        assertEquals("gemini-2.5-flash", picked.visionModel)
        assertEquals("gemini-2.5-flash", picked.audioModel)
    }

    @Test
    fun fallsBackByBaseUrlWhenServerModelsUnavailable() {
        val bailian = ModelAutoSelector.autoPick(
            availableIds = emptyList(),
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            fallbackText = "x",
            fallbackVision = "y",
            fallbackAudio = "z"
        )
        assertFalse(bailian.matchedFromServer)
        assertEquals("qwen-flash", bailian.textModel)
        assertEquals("qwen-vl-plus", bailian.visionModel)
        assertEquals("qwen-omni-turbo", bailian.audioModel)

        val gemini = ModelAutoSelector.autoPick(
            availableIds = emptyList(),
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            fallbackText = "x",
            fallbackVision = "y",
            fallbackAudio = "z"
        )
        assertFalse(gemini.matchedFromServer)
        assertEquals("gemini-2.5-flash", gemini.textModel)
        assertEquals("gemini-2.5-flash", gemini.visionModel)
        assertEquals("gemini-2.5-flash", gemini.audioModel)

        val deepseek = ModelAutoSelector.autoPick(
            availableIds = emptyList(),
            baseUrl = "https://api.deepseek.com/v1",
            fallbackText = "x",
            fallbackVision = "qwen-vl-plus",
            fallbackAudio = "qwen-omni-turbo"
        )
        assertFalse(deepseek.matchedFromServer)
        assertEquals("deepseek-chat", deepseek.textModel)
        assertEquals("qwen-vl-plus", deepseek.visionModel)
        assertEquals("qwen-omni-turbo", deepseek.audioModel)
    }
}
