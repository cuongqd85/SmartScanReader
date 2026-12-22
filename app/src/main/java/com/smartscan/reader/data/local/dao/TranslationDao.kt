package com.smartscan.reader.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.smartscan.reader.data.local.entity.TranslationCacheEntity

@Dao
interface TranslationDao {

    @Query("SELECT * FROM translation_cache ORDER BY updatedAt DESC")
    suspend fun getAll(): List<TranslationCacheEntity>

    @Query("SELECT * FROM translation_cache WHERE hashKey = :hashKey")
    suspend fun getByHash(hashKey: String): TranslationCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: TranslationCacheEntity)

    @Query(
        "UPDATE translation_cache " +
            "SET translatedText = :translatedText, provider = :provider, updatedAt = :updatedAt " +
            "WHERE hashKey = :hashKey"
    )
    suspend fun updateTranslationOnly(
        hashKey: String,
        translatedText: String,
        provider: String,
        updatedAt: Long
    ): Int

    @Query(
        "UPDATE translation_cache " +
            "SET explanationJson = :explanationJson, " +
            "translatedText = CASE WHEN :translatedText != '' THEN :translatedText ELSE translatedText END, " +
            "provider = :provider, updatedAt = :updatedAt " +
            "WHERE hashKey = :hashKey"
    )
    suspend fun updateExplanation(
        hashKey: String,
        explanationJson: String,
        translatedText: String,
        provider: String,
        updatedAt: Long
    ): Int

    @Transaction
    suspend fun upsertTranslationPreservingExplanation(
        hashKey: String,
        sourceText: String,
        contextHash: String,
        translatedText: String,
        provider: String,
        updatedAt: Long
    ) {
        val updated = updateTranslationOnly(
            hashKey = hashKey,
            translatedText = translatedText,
            provider = provider,
            updatedAt = updatedAt
        )
        if (updated == 0) {
            upsert(
                TranslationCacheEntity(
                    hashKey = hashKey,
                    sourceText = sourceText,
                    contextHash = contextHash,
                    translatedText = translatedText,
                    explanationJson = null,
                    provider = provider,
                    updatedAt = updatedAt
                )
            )
        }
    }

    @Transaction
    suspend fun upsertExplanationPreservingTranslation(
        hashKey: String,
        sourceText: String,
        contextHash: String,
        translatedText: String,
        explanationJson: String,
        provider: String,
        updatedAt: Long
    ) {
        val updated = updateExplanation(
            hashKey = hashKey,
            explanationJson = explanationJson,
            translatedText = translatedText,
            provider = provider,
            updatedAt = updatedAt
        )
        if (updated == 0) {
            upsert(
                TranslationCacheEntity(
                    hashKey = hashKey,
                    sourceText = sourceText,
                    contextHash = contextHash,
                    translatedText = translatedText,
                    explanationJson = explanationJson,
                    provider = provider,
                    updatedAt = updatedAt
                )
            )
        }
    }

    @Query(
        "DELETE FROM translation_cache WHERE hashKey NOT IN (" +
            "SELECT hashKey FROM translation_cache ORDER BY updatedAt DESC LIMIT :maxEntries" +
            ")"
    )
    suspend fun pruneOldEntries(maxEntries: Int)

    @Query("DELETE FROM translation_cache")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM translation_cache")
    suspend fun count(): Int
}
