package com.echoflow.app.data.remote

object DemoData {
    val deskDemoResult = ParsedPhotoResult(
        sceneSummaryEn = "Sunny morning workspace with coffee",
        sceneSummaryZh = "阳光晨间书桌与咖啡",
        items = listOf(
            ParsedPhotoItem(
                word = "laptop",
                ipa = "/ˈlæptɑːp/",
                zhMeaning = "笔记本电脑",
                exampleEn = "I flipped open my laptop to catch up on emails.",
                exampleZh = "我掀开笔记本电脑回了几封邮件。",
                bboxYmin = 310, bboxXmin = 180, bboxYmax = 620, bboxXmax = 530
            ),
            ParsedPhotoItem(
                word = "ceramic mug",
                ipa = "/səˈræmɪk mʌɡ/",
                zhMeaning = "陶瓷马克杯",
                exampleEn = "Nothing beats a hot latte in a heavy ceramic mug.",
                exampleZh = "没有什么比厚实陶瓷杯里的热拿铁更舒服了。",
                bboxYmin = 510, bboxXmin = 640, bboxYmax = 700, bboxXmax = 805
            ),
            ParsedPhotoItem(
                word = "spiral notebook",
                ipa = "/ˈspaɪrəl ˈnoʊtbʊk/",
                zhMeaning = "手账笔记本",
                exampleEn = "I jot down new phrases in my notebook before commuting.",
                exampleZh = "我习惯在通勤前把新短语记在手账本上。",
                bboxYmin = 715, bboxXmin = 240, bboxYmax = 900, bboxXmax = 560
            ),
            ParsedPhotoItem(
                word = "succulent",
                ipa = "/ˈsʌkjələnt/",
                zhMeaning = "多肉植物",
                exampleEn = "That little succulent brightens up the corner of my desk.",
                exampleZh = "那盆小多肉让书桌一角明亮了不少。",
                bboxYmin = 325, bboxXmin = 805, bboxYmax = 560, bboxXmax = 920
            )
        )
    )

    val demoReviewCards = listOf(
        SpeakingReviewCard(
            original = "Yesterday I open the meeting and feel very nervous.",
            issueZh = "动词搭配和时态：过去发生要用过去式，且“开会”不说 open",
            naturalDaily = "I kicked off the meeting yesterday and felt pretty nervous.",
            naturalAdvanced = "Leading yesterday's meeting definitely got my heart racing.",
            tipZh = "试试把 \"kicked off\" 连读成 /kɪkt-ɒf/，口语里超级地道。"
        ),
        SpeakingReviewCard(
            original = "I want to say 我很累 so I just go home.",
            issueZh = "夹中文救场很棒！这里给你母语者最常用的表达",
            naturalDaily = "I was totally wiped out, so I just headed straight home.",
            naturalAdvanced = "I was running on empty, so I called it a day and went home.",
            tipZh = "比起 \"very tired\"，母语朋友更常说 \"wiped out\" 或 \"exhausted\"。"
        )
    )
}
