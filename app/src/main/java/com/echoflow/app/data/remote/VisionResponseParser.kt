package com.echoflow.app.data.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class ParsedPhotoItem(
    val word: String,
    val ipa: String,
    val zhMeaning: String,
    val exampleEn: String,
    val exampleZh: String,
    val bboxYmin: Int,
    val bboxXmin: Int,
    val bboxYmax: Int,
    val bboxXmax: Int
)

data class ParsedPhotoResult(
    val sceneSummaryEn: String,
    val sceneSummaryZh: String,
    val items: List<ParsedPhotoItem>
)

data class SpeakingReviewCard(
    val original: String,
    val issueZh: String,
    val naturalDaily: String,
    val naturalAdvanced: String,
    val tipZh: String
)

object VisionResponseParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun stripCodeFences(raw: String): String {
        val trimmed = raw.trim()
        val fenceRegex = Regex("^```(?:json)?\\s*([\\s\\S]*?)\\s*```$", RegexOption.IGNORE_CASE)
        val match = fenceRegex.find(trimmed)
        if (match != null) return match.groupValues[1].trim()
        val firstBrace = trimmed.indexOf('{')
        val firstBracket = trimmed.indexOf('[')
        if (firstBracket >= 0 && (firstBrace < 0 || firstBracket < firstBrace)) {
            val lastBracket = trimmed.lastIndexOf(']')
            if (lastBracket > firstBracket) {
                return trimmed.substring(firstBracket, lastBracket + 1)
            }
        }
        if (firstBrace >= 0) {
            val lastBrace = trimmed.lastIndexOf('}')
            if (lastBrace > firstBrace) {
                return trimmed.substring(firstBrace, lastBrace + 1)
            }
        }
        return trimmed
    }

    fun parsePhotoJson(raw: String, xyOrderBbox: Boolean = false): ParsedPhotoResult {
        val cleaned = stripCodeFences(raw)
        val root = try {
            json.parseToJsonElement(cleaned).jsonObject
        } catch (_: Exception) {
            val recovered = recoverTruncatedItems(cleaned, xyOrderBbox)
            return ParsedPhotoResult(
                sceneSummaryEn = extractRegexString(cleaned, "scene_summary_en") ?: "Everyday moment",
                sceneSummaryZh = extractRegexString(cleaned, "scene_summary_zh") ?: "日常场景",
                items = recovered
            )
        }

        val summaryEn = root["scene_summary_en"]?.asStringOrBlank() ?: "Everyday moment"
        val summaryZh = root["scene_summary_zh"]?.asStringOrBlank() ?: "日常场景"
        val rawItems = root["items"] as? JsonArray ?: JsonArray(emptyList())

        val parsed = rawItems.mapIndexedNotNull { idx, elem ->
            val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
            parseSingleItem(obj, idx, xyOrderBbox)
        }

        return ParsedPhotoResult(
            sceneSummaryEn = summaryEn,
            sceneSummaryZh = summaryZh,
            items = parsed
        )
    }

    private fun parseSingleItem(obj: JsonObject, idx: Int, xyOrderBbox: Boolean): ParsedPhotoItem? {
        val word = obj["word"]?.asStringOrBlank() ?: return null
        val ipa = obj["ipa"]?.asStringOrBlank() ?: ""
        val zh = obj["zh"]?.asStringOrBlank() ?: ""
        val exEn = obj["example_en"]?.asStringOrBlank() ?: ""
        val exZh = obj["example_zh"]?.asStringOrBlank() ?: ""
        val fallbackY = 250 + (idx % 3) * 230
        val fallbackX = 250 + (idx % 2) * 450

        val pointObj = obj["point"] as? JsonObject
        val explicitX = (pointObj?.get("x") ?: obj["x"])?.asNormalizedCoordOrNull()
        val explicitY = (pointObj?.get("y") ?: obj["y"])?.asNormalizedCoordOrNull()
        val bboxObj = obj["bbox"] as? JsonObject
        val bboxArr = if (bboxObj == null) {
            try { obj["bbox"]?.jsonArray } catch (_: Exception) { null }
        } else null

        val safeYmin: Int
        val safeXmin: Int
        val safeYmax: Int
        val safeXmax: Int

        if (explicitX != null && explicitY != null) {
            safeXmin = (explicitX - 25).coerceIn(0, 1000)
            safeXmax = (explicitX + 25).coerceIn(0, 1000)
            safeYmin = (explicitY - 25).coerceIn(0, 1000)
            safeYmax = (explicitY + 25).coerceIn(0, 1000)
        } else if (bboxObj != null) {
            val ox1 = (bboxObj["xmin"] ?: bboxObj["x1"] ?: bboxObj["left"])?.asNormalizedCoordOrNull() ?: (fallbackX - 60)
            val ox2 = (bboxObj["xmax"] ?: bboxObj["x2"] ?: bboxObj["right"])?.asNormalizedCoordOrNull() ?: (fallbackX + 60)
            val oy1 = (bboxObj["ymin"] ?: bboxObj["y1"] ?: bboxObj["top"])?.asNormalizedCoordOrNull() ?: (fallbackY - 60)
            val oy2 = (bboxObj["ymax"] ?: bboxObj["y2"] ?: bboxObj["bottom"])?.asNormalizedCoordOrNull() ?: (fallbackY + 60)
            safeXmin = minOf(ox1, ox2).coerceIn(0, 1000)
            safeXmax = maxOf(ox1, ox2).coerceIn(0, 1000)
            safeYmin = minOf(oy1, oy2).coerceIn(0, 1000)
            safeYmax = maxOf(oy1, oy2).coerceIn(0, 1000)
        } else if (xyOrderBbox) {
            val x1 = bboxArr?.getOrNull(0)?.asClampedCoord(fallbackX - 60) ?: (fallbackX - 60).coerceIn(0, 1000)
            val y1 = bboxArr?.getOrNull(1)?.asClampedCoord(fallbackY - 60) ?: (fallbackY - 60).coerceIn(0, 1000)
            val x2 = bboxArr?.getOrNull(2)?.asClampedCoord(fallbackX + 60) ?: (fallbackX + 60).coerceIn(0, 1000)
            val y2 = bboxArr?.getOrNull(3)?.asClampedCoord(fallbackY + 60) ?: (fallbackY + 60).coerceIn(0, 1000)
            safeXmin = minOf(x1, x2)
            safeXmax = maxOf(x1, x2)
            safeYmin = minOf(y1, y2)
            safeYmax = maxOf(y1, y2)
        } else {
            val ymin = bboxArr?.getOrNull(0)?.asClampedCoord(fallbackY - 60) ?: (fallbackY - 60).coerceIn(0, 1000)
            val xmin = bboxArr?.getOrNull(1)?.asClampedCoord(fallbackX - 60) ?: (fallbackX - 60).coerceIn(0, 1000)
            val ymax = bboxArr?.getOrNull(2)?.asClampedCoord(fallbackY + 60) ?: (fallbackY + 60).coerceIn(0, 1000)
            val xmax = bboxArr?.getOrNull(3)?.asClampedCoord(fallbackX + 60) ?: (fallbackX + 60).coerceIn(0, 1000)
            safeYmin = minOf(ymin, ymax)
            safeYmax = maxOf(ymin, ymax)
            safeXmin = minOf(xmin, xmax)
            safeXmax = maxOf(xmin, xmax)
        }
        return ParsedPhotoItem(
            word = word,
            ipa = ipa,
            zhMeaning = zh,
            exampleEn = exEn,
            exampleZh = exZh,
            bboxYmin = safeYmin,
            bboxXmin = safeXmin,
            bboxYmax = safeYmax,
            bboxXmax = safeXmax
        )
    }

    /**
     * 当大模型输出 JSON 被意外截断（缺少末尾 ]}）时，逐块抢救已闭合的物品对象。
     */
    private fun recoverTruncatedItems(raw: String, xyOrderBbox: Boolean): List<ParsedPhotoItem> {
        val itemsIdx = raw.indexOf("\"items\"")
        val slice = if (itemsIdx >= 0) raw.substring(itemsIdx) else raw
        val results = mutableListOf<ParsedPhotoItem>()
        var i = 0
        var idx = 0
        while (i < slice.length) {
            if (slice[i] == '{') {
                var depth = 0
                var j = i
                var inStr = false
                var escaped = false
                while (j < slice.length) {
                    val ch = slice[j]
                    if (inStr) {
                        if (escaped) escaped = false
                        else if (ch == '\\') escaped = true
                        else if (ch == '"') inStr = false
                    } else {
                        if (ch == '"') inStr = true
                        else if (ch == '{') depth++
                        else if (ch == '}') {
                            depth--
                            if (depth == 0) {
                                val candidate = slice.substring(i, j + 1)
                                if (candidate.contains("\"word\"")) {
                                    val parsed = try {
                                        parseSingleItem(json.parseToJsonElement(candidate).jsonObject, idx, xyOrderBbox)
                                    } catch (_: Exception) { null }
                                    if (parsed != null) {
                                        results.add(parsed)
                                        idx++
                                    }
                                }
                                i = j
                                break
                            }
                        }
                    }
                    j++
                }
            }
            i++
        }
        return results
    }

    private fun extractRegexString(raw: String, key: String): String? {
        val m = Regex("\"$key\"\\s*:\\s*\"([^\"]+)\"").find(raw)
        return m?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
    }

    fun parseSpeakingReviewJson(raw: String): List<SpeakingReviewCard> {
        val cleaned = stripCodeFences(raw)
        val array: JsonArray = try {
            val elem = json.parseToJsonElement(cleaned)
            when (elem) {
                is JsonArray -> elem
                is JsonObject -> elem["cards"] as? JsonArray ?: elem["items"] as? JsonArray ?: JsonArray(emptyList())
                else -> JsonArray(emptyList())
            }
        } catch (_: Exception) {
            return emptyList()
        }

        return array.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val original = obj["original"]?.asStringOrBlank() ?: return@mapNotNull null
            val issueZh = obj["issue_zh"]?.asStringOrBlank() ?: "可以表达得更自然"
            val daily = obj["natural_daily"]?.asStringOrBlank() ?: original
            val advanced = obj["natural_advanced"]?.asStringOrBlank() ?: daily
            val tipZh = obj["tip_zh"]?.asStringOrBlank() ?: "试着多用常见短语动词和连读。"
            SpeakingReviewCard(
                original = original,
                issueZh = issueZh,
                naturalDaily = daily,
                naturalAdvanced = advanced,
                tipZh = tipZh
            )
        }
    }

    private fun JsonElement.asStringOrBlank(): String? =
        try {
            jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }

    private fun JsonElement.asNormalizedCoordOrNull(): Int? {
        val rawStr = try { jsonPrimitive.contentOrNull?.trim() } catch (_: Exception) { null } ?: return null
        val d = rawStr.toDoubleOrNull() ?: return null
        val scaled = if (rawStr.contains('.') && d in 0.0..1.0) d * 1000.0 else d
        return scaled.toInt().coerceIn(0, 1000)
    }

    private fun JsonElement.asClampedCoord(fallback: Int): Int {
        return asNormalizedCoordOrNull() ?: fallback.coerceIn(0, 1000)
    }
}
