package com.echoflow.app.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "photo_snaps")
data class PhotoSnapEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val imagePath: String,
    val dominantColorInt: Int,
    val sceneSummaryEn: String,
    val sceneSummaryZh: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "vocab_cards",
    foreignKeys = [
        ForeignKey(
            entity = PhotoSnapEntity::class,
            parentColumns = ["id"],
            childColumns = ["photoSnapId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [Index("photoSnapId"), Index("sourceType")]
)
data class VocabCardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceType: String, // "PHOTO", "GRABBED", "SPEAKING"
    val photoSnapId: Long? = null,
    val word: String,
    val ipa: String,
    val zhMeaning: String,
    val exampleEn: String,
    val exampleZh: String,
    val bboxYmin: Int = 500,
    val bboxXmin: Int = 500,
    val bboxYmax: Int = 500,
    val bboxXmax: Int = 500,
    val isStarred: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val nextReviewAt: Long = System.currentTimeMillis(),
    val fsrsStability: Float = 1.0f,
    val fsrsDifficulty: Float = 5.0f
)

@Entity(tableName = "audio_entries")
data class AudioEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val subtitle: String,
    val sourceType: String, // "AI_PODCAST", "RSS", "RECORDING", "IMPORT"
    val audioPathOrUrl: String,
    val coverColorInt: Int,
    val durationMs: Long,
    val transcriptJson: String,
    val createdAt: Long = System.currentTimeMillis(),
    val listenedMs: Long = 0L
)

@Entity(tableName = "daily_activity")
data class DailyActivityEntity(
    @PrimaryKey val dateKey: String, // YYYY-MM-DD
    val listenSeconds: Int = 0,
    val spokenSentences: Int = 0,
    val masteredCount: Int = 0,
    val photoCount: Int = 0
)

@Entity(tableName = "buddy_memories")
data class BuddyMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val factText: String,
    val category: String = "日常",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "api_usage")
data class ApiUsageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val monthKey: String, // YYYY-MM
    val modelName: String,
    val callType: String, // "VISION", "CHAT", "REVIEW", "TEST"
    val inputTokens: Int,
    val outputTokens: Int,
    val estimatedFen: Int, // 0.01 RMB units (hundredths of yuan)
    val createdAt: Long = System.currentTimeMillis()
)
