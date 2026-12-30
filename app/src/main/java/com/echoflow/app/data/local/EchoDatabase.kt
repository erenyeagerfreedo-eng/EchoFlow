package com.echoflow.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Database(
    entities = [
        PhotoSnapEntity::class,
        VocabCardEntity::class,
        AudioEntryEntity::class,
        DailyActivityEntity::class,
        BuddyMemoryEntity::class,
        ApiUsageEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class EchoDatabase : RoomDatabase() {
    abstract fun echoDao(): EchoDao

    companion object {
        @Volatile
        private var INSTANCE: EchoDatabase? = null

        fun getInstance(context: Context): EchoDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    EchoDatabase::class.java,
                    "echoflow.db"
                ).build()
                INSTANCE = instance
                // Seed starter audio & editable memories once (never fake user stats)
                CoroutineScope(Dispatchers.IO).launch {
                    seedIfEmpty(instance.echoDao())
                    instance.echoDao().cleanLegacySubtitles()
                }
                instance
            }
        }

        private suspend fun seedIfEmpty(dao: EchoDao) {
            if (dao.countAudioEntries() == 0) {
                val sampleScript = """
                    [
                      {"en":"Hey, welcome back to Echo FM. Take a deep breath and relax your shoulders.","zh":"嗨，欢迎回到 Echo FM。深呼吸，放松肩膀。"},
                      {"en":"When native speakers talk fast, words blend together like music.","zh":"母语者说话很快时，单词会像音乐一样连在一起。"},
                      {"en":"For example, 'Did you eat yet?' often sounds like 'Djeet yet?'.","zh":"比如 'Did you eat yet?' 听起来常常像 'Djeet yet?'。"},
                      {"en":"You do not need to catch every single syllable to follow the story.","zh":"你不需要听清每一个音节也能跟上整件事的意思。"},
                      {"en":"Next time something feels blurry, just rewind five seconds and notice the stressed words.","zh":"下次听糊了，就倒退五秒，专门抓住重读的词。"}
                    ]
                """.trimIndent()
                dao.insertAudioEntries(
                    listOf(
                        AudioEntryEntity(
                            title = "Morning Commute · Connected Speech",
                            subtitle = "Echo FM · 01:40 · 示例引导",
                            sourceType = "AI_PODCAST",
                            audioPathOrUrl = "tts_preview",
                            coverColorInt = 0xFF8C5332.toInt(),
                            durationMs = 100_000L,
                            transcriptJson = sampleScript
                        ),
                        AudioEntryEntity(
                            title = "Coffee Shop Small Talk (Starter)",
                            subtitle = "Echo FM · 06:00 · 咖啡点单示例",
                            sourceType = "RSS",
                            audioPathOrUrl = "tts_preview",
                            coverColorInt = 0xFF3E5C5E.toInt(),
                            durationMs = 360_000L,
                            transcriptJson = """
                                [
                                  {"en":"Hi there! What can I get started for you today?","zh":"你好！今天想点些什么？"},
                                  {"en":"Could I grab an iced oat latte with less ice, please?","zh":"能给我来杯少冰的冰燕麦拿铁吗？"},
                                  {"en":"Coming right up. Is that for here or to go?","zh":"马上好。堂食还是打包？"}
                                ]
                            """.trimIndent()
                        )
                    )
                )
            }
            if (dao.countMemories() == 0) {
                dao.insertMemory(
                    BuddyMemoryEntity(
                        factText = "通勤和散步时习惯戴耳机听英语",
                        category = "习惯"
                    )
                )
                dao.insertMemory(
                    BuddyMemoryEntity(
                        factText = "能看懂英文文字，但想攻克母语快语速和口语卡壳",
                        category = "目标"
                    )
                )
            }
        }
    }
}
