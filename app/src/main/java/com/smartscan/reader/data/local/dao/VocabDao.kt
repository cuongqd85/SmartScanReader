package com.smartscan.reader.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.smartscan.reader.data.local.entity.VocabEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface VocabDao {

    @Query("SELECT * FROM vocab ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<VocabEntity>>

    @Query("SELECT * FROM vocab WHERE nextReviewAt <= :nowMillis ORDER BY nextReviewAt ASC")
    fun observeDueForReview(nowMillis: Long): Flow<List<VocabEntity>>

    @Query("SELECT * FROM vocab WHERE documentId = :documentId ORDER BY createdAt DESC")
    fun observeByDocument(documentId: String): Flow<List<VocabEntity>>

    @Query("SELECT * FROM vocab WHERE id = :id")
    suspend fun getById(id: String): VocabEntity?

    @Query("SELECT * FROM vocab WHERE normalizedWord = :normalizedWord LIMIT 1")
    suspend fun findByNormalizedWord(normalizedWord: String): VocabEntity?

    suspend fun findByWordIgnoreCase(word: String): VocabEntity? {
        return findByNormalizedWord(VocabEntity.normalizeWord(word))
    }

    @Query("SELECT normalizedWord FROM vocab")
    suspend fun getAllNormalizedWords(): List<String>

    @Query("SELECT * FROM vocab ORDER BY createdAt DESC")
    suspend fun getAll(): List<VocabEntity>

    @Upsert
    suspend fun upsert(entry: VocabEntity)

    @Upsert
    suspend fun upsertAll(entries: List<VocabEntity>)

    @Transaction
    suspend fun insertIgnoringNormalizedDuplicates(candidates: List<VocabEntity>): Int {
        if (candidates.isEmpty()) return 0
        val existing = getAllNormalizedWords().toMutableSet()
        val toInsert = mutableListOf<VocabEntity>()
        for (entry in candidates) {
            val normalized = VocabEntity.normalizeWord(entry.word)
            if (existing.add(normalized)) {
                toInsert.add(entry.copy(normalizedWord = normalized))
            }
        }
        if (toInsert.isNotEmpty()) {
            upsertAll(toInsert)
        }
        return toInsert.size
    }

    @Query("DELETE FROM vocab WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query(
        "UPDATE vocab SET reviewCount = :reviewCount, nextReviewAt = :nextReviewAt, " +
            "easeFactor = :easeFactor, intervalDays = :intervalDays, lapses = :lapses " +
            "WHERE id = :id"
    )
    suspend fun updateReviewProgress(
        id: String,
        reviewCount: Int,
        nextReviewAt: Long,
        easeFactor: Float,
        intervalDays: Int,
        lapses: Int
    )

    @Query("SELECT COUNT(*) FROM vocab")
    suspend fun count(): Int
}
