package com.smartscan.reader.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.smartscan.reader.data.local.dao.DocumentDao
import com.smartscan.reader.data.local.dao.OcrDao
import com.smartscan.reader.data.local.dao.TranslationDao
import com.smartscan.reader.data.local.dao.VocabDao
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.local.entity.TranslationCacheEntity
import com.smartscan.reader.data.local.entity.VocabEntity

@Database(
    entities = [
        DocumentEntity::class,
        PageEntity::class,
        ParagraphEntity::class,
        SentenceEntity::class,
        TranslationCacheEntity::class,
        VocabEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun ocrDao(): OcrDao
    abstract fun translationDao(): TranslationDao
    abstract fun vocabDao(): VocabDao

    companion object {
        private const val DATABASE_NAME = "smartscan_reader.db"

        fun create(context: Context): AppDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                DATABASE_NAME
            ).build()
        }
    }
}
