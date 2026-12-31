package com.echoflow.app.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class LifetimeStats(
    val totalListenSeconds: Int = 0,
    val totalSpokenSentences: Int = 0,
    val totalPhotos: Int = 0,
    val totalMastered: Int = 0,
    val activeDays: Int = 0
)

@Dao
interface EchoDao {
    // Photo Snaps
    @Query("SELECT * FROM photo_snaps ORDER BY createdAt DESC")
    fun observePhotoSnaps(): Flow<List<PhotoSnapEntity>>

    @Query("SELECT * FROM photo_snaps WHERE id = :id")
    suspend fun getPhotoSnapById(id: Long): PhotoSnapEntity?

    @Query("SELECT * FROM photo_snaps ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatestPhotoSnap(): PhotoSnapEntity?

    @Query("SELECT * FROM photo_snaps ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentPhotoSnaps(limit: Int = 20): List<PhotoSnapEntity>

    @Insert
    suspend fun insertPhotoSnap(snap: PhotoSnapEntity): Long

    @Delete
    suspend fun deletePhotoSnap(snap: PhotoSnapEntity)

    // Vocab Cards
    @Query("SELECT * FROM vocab_cards ORDER BY createdAt DESC")
    fun observeAllVocab(): Flow<List<VocabCardEntity>>

    @Query("SELECT * FROM vocab_cards WHERE photoSnapId = :snapId ORDER BY id ASC")
    fun observeVocabForPhoto(snapId: Long): Flow<List<VocabCardEntity>>

    @Query("SELECT * FROM vocab_cards WHERE photoSnapId = :snapId ORDER BY id ASC")
    suspend fun getVocabForPhoto(snapId: Long): List<VocabCardEntity>

    @Query("SELECT * FROM vocab_cards WHERE isStarred = 1 ORDER BY createdAt DESC LIMIT 12")
    fun observeStarredVocab(): Flow<List<VocabCardEntity>>

    @Query("SELECT * FROM vocab_cards ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentVocab(limit: Int = 8): List<VocabCardEntity>

    @Query("SELECT * FROM vocab_cards WHERE nextReviewAt <= :nowMs ORDER BY nextReviewAt ASC LIMIT 20")
    fun observeDueVocab(nowMs: Long): Flow<List<VocabCardEntity>>

    @Insert
    suspend fun insertVocabCards(cards: List<VocabCardEntity>): List<Long>

    @Query("SELECT COUNT(*) FROM vocab_cards WHERE exampleEn = :exampleEn")
    suspend fun countVocabByExample(exampleEn: String): Int

    @Update
    suspend fun updateVocabCard(card: VocabCardEntity)

    @Delete
    suspend fun deleteVocabCard(card: VocabCardEntity)

    // Audio Entries
    @Query("SELECT * FROM audio_entries ORDER BY createdAt DESC")
    fun observeAudioEntries(): Flow<List<AudioEntryEntity>>

    @Query("SELECT COUNT(*) FROM audio_entries")
    suspend fun countAudioEntries(): Int

    @Insert
    suspend fun insertAudioEntry(entry: AudioEntryEntity): Long

    @Insert
    suspend fun insertAudioEntries(entries: List<AudioEntryEntity>)

    @Query("UPDATE audio_entries SET subtitle = 'Echo FM · 咖啡点单示例' WHERE subtitle LIKE '%阶段三%' OR subtitle LIKE '%占位%'")
    suspend fun cleanLegacySubtitles()

    @Delete
    suspend fun deleteAudioEntry(entry: AudioEntryEntity)

    @Query("UPDATE audio_entries SET transcriptJson = :transcriptJson WHERE id = :id")
    suspend fun updateAudioTranscript(id: Long, transcriptJson: String)

    @Query("UPDATE audio_entries SET subtitle = :subtitle WHERE id = :id")
    suspend fun updateAudioSubtitle(id: Long, subtitle: String)

    @Query("SELECT * FROM audio_entries WHERE sourceType = 'RSS' AND audioPathOrUrl LIKE '/%' AND title = :title LIMIT 1")
    suspend fun findCachedByTitle(title: String): AudioEntryEntity?

    @Query("DELETE FROM audio_entries WHERE audioPathOrUrl = :path")
    suspend fun deleteAudioEntryByPath(path: String)

    @Query("SELECT title FROM audio_entries WHERE sourceType = 'AI_PODCAST' ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentAiPodcastTitles(limit: Int = 8): List<String>

    @Query("SELECT * FROM vocab_cards WHERE nextReviewAt <= :nowMs ORDER BY nextReviewAt ASC LIMIT :limit")
    suspend fun getDueVocabOnce(nowMs: Long, limit: Int = 6): List<VocabCardEntity>

    @Query("SELECT * FROM vocab_cards WHERE photoSnapId IS NOT NULL ORDER BY nextReviewAt ASC, createdAt DESC LIMIT :limit")
    suspend fun getAllPhotoVocabOnce(limit: Int = 60): List<VocabCardEntity>

    // Daily Activity
    @Query("SELECT * FROM daily_activity ORDER BY dateKey DESC LIMIT 90")
    fun observeRecentActivity(): Flow<List<DailyActivityEntity>>

    @Query(
        """
        SELECT
            COALESCE(SUM(listenSeconds), 0) AS totalListenSeconds,
            COALESCE(SUM(spokenSentences), 0) AS totalSpokenSentences,
            COALESCE(SUM(photoCount), 0) AS totalPhotos,
            COALESCE(SUM(masteredCount), 0) AS totalMastered,
            COUNT(CASE WHEN listenSeconds > 0 OR spokenSentences > 0 OR photoCount > 0 THEN 1 END) AS activeDays
        FROM daily_activity
        """
    )
    fun observeLifetimeStats(): Flow<LifetimeStats>

    @Query("SELECT * FROM daily_activity WHERE dateKey = :dateKey")
    suspend fun getActivityForDate(dateKey: String): DailyActivityEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertActivity(activity: DailyActivityEntity)

    // Buddy Memories
    @Query("SELECT * FROM buddy_memories ORDER BY createdAt DESC")
    fun observeMemories(): Flow<List<BuddyMemoryEntity>>

    @Query("SELECT * FROM buddy_memories ORDER BY createdAt DESC LIMIT 15")
    suspend fun getRecentMemories(): List<BuddyMemoryEntity>

    @Query("SELECT COUNT(*) FROM buddy_memories")
    suspend fun countMemories(): Int

    @Insert
    suspend fun insertMemory(memory: BuddyMemoryEntity): Long

    @Delete
    suspend fun deleteMemory(memory: BuddyMemoryEntity)

    // API Usage
    @Query("SELECT * FROM api_usage WHERE monthKey = :monthKey ORDER BY createdAt DESC")
    fun observeUsageForMonth(monthKey: String): Flow<List<ApiUsageEntity>>

    @Insert
    suspend fun insertUsage(usage: ApiUsageEntity)
}
