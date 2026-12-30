package com.echoflow.app.data.audio

/**
 * 14 studio-grade offline neural English voices bundled inside kokoro-int8-multi-lang-v1_0.
 * Uses the real speaker IDs (0..52) from the official multi-lang model map.
 */
enum class KokoroVoice(
    val sid: Int,
    val displayName: String,
    val accent: String,
    val gender: String,
    val style: String,
    val sampleLine: String
) {
    BELLA(2, "Bella", "美音", "女", "温暖自然", "Hey! Let's ease into today's English session."),
    HEART(3, "Heart", "美音", "女", "亲和细腻", "You're doing great — keep the momentum going."),
    SARAH(9, "Sarah", "美音", "女", "清亮主播", "Good morning, here is what caught my eye today."),
    NICOLE(6, "Nicole", "美音", "女", "轻柔播客", "Take a slow breath and listen to the rhythm."),
    SKY(10, "Sky", "美音", "女", "轻松朋友", "Wait, did you hear how those words linked together?"),
    NOVA(7, "Nova", "美音", "女", "明亮轻快", "That phrase comes up all the time in real talk."),
    ADAM(11, "Adam", "美音", "男", "磁性沉稳", "Let's break that sentence down nice and slow."),
    MICHAEL(16, "Michael", "美音", "男", "新闻质感", "In everyday speech, stress tells you what matters."),
    LIAM(15, "Liam", "美音", "男", "清澈青年", "Shall we catch the key words in that clip?"),
    EMMA(21, "Emma", "英音", "女", "优雅克制", "Quite right — a lovely way to put it."),
    ALICE(20, "Alice", "英音", "女", "知性电台", "Notice the gentle cadence in British English."),
    ISABELLA(22, "Isabella", "英音", "女", "柔润叙事", "Welcome back to Echo FM late night edition."),
    GEORGE(26, "George", "英音", "男", "英伦绅士", "Shall we try that phrase once more, slowly?"),
    LEWIS(27, "Lewis", "英音", "男", "播客搭档", "Honestly, that sounds way more natural already.");

    companion object {
        fun fromSid(sid: Int): KokoroVoice =
            entries.firstOrNull { it.sid == sid } ?: when (sid) {
                // Backward compatibility for legacy v1.0-v1.4 saved 0..10 indices
                0 -> BELLA
                1 -> SARAH
                4 -> ADAM
                5 -> MICHAEL
                8 -> GEORGE
                else -> BELLA
            }
    }
}

/**
 * 8 studio-grade offline neural Mandarin Chinese voices bundled inside kokoro-int8-multi-lang-v1_0.
 */
enum class KokoroChineseVoice(
    val sid: Int,
    val displayName: String,
    val gender: String,
    val style: String,
    val sampleLine: String
) {
    XIAOXIAO(47, "晓晓", "女", "温暖主播", "你好，这是三明治精听的中文翻译音色。"),
    XIAOYI(48, "晓伊", "女", "轻柔自然", "放松听，刚才那句话的意思很日常。"),
    XIAOBEI(45, "晓北", "女", "清亮干脆", "抓住关键词，我们再原速听一遍。"),
    XIAONI(46, "晓妮", "女", "知性清晰", "放慢之后是不是一下就听明白了？"),
    YUNXI(50, "云希", "男", "阳光青年", "嗨，用这个声音听中文翻译更轻松。"),
    YUNJIAN(49, "云健", "男", "沉稳新闻", "这一句用自然口语表达会更地道。"),
    YUNXIA(51, "云夏", "男", "轻松温和", "别急，我们再一起复听一遍原声。"),
    YUNYANG(52, "云扬", "男", "磁性播报", "每天坚持十分钟，耳朵会越来越灵。");

    companion object {
        fun fromSid(sid: Int): KokoroChineseVoice =
            entries.firstOrNull { it.sid == sid } ?: XIAOXIAO
    }
}
