package com.smartscan.reader.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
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

    @Query("SELECT * FROM vocab WHERE LOWER(word) = LOWER(:word) LIMIT 1")
    suspend fun findByWordIgnoreCase(word: String): VocabEntity?

    @Query("SELECT * FROM vocab ORDER BY createdAt DESC")
    suspend fun getAll(): List<VocabEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: VocabEntity)

    @Query("DELETE FROM vocab WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("UPDATE vocab SET reviewCount = :reviewCount, nextReviewAt = :nextReviewAt WHERE id = :id")
    suspend fun updateReviewProgress(id: String, reviewCount: Int, nextReviewAt: Long)

    @Query("SELECT COUNT(*) FROM vocab")
    suspend fun count(): Int
}
