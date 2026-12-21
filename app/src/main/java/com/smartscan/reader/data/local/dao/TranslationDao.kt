package com.smartscan.reader.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.smartscan.reader.data.local.entity.TranslationCacheEntity

@Dao
interface TranslationDao {

    @Query("SELECT * FROM translation_cache ORDER BY updatedAt DESC")
    suspend fun getAll(): List<TranslationCacheEntity>

    @Query("SELECT * FROM translation_cache WHERE hashKey = :hashKey")
    suspend fun getByHash(hashKey: String): TranslationCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: TranslationCacheEntity)

    @Query("DELETE FROM translation_cache")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM translation_cache")
    suspend fun count(): Int
}
