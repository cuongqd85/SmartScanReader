package com.smartscan.reader.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
    version = AppDatabase.SCHEMA_VERSION,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun ocrDao(): OcrDao
    abstract fun translationDao(): TranslationDao
    abstract fun vocabDao(): VocabDao

    companion object {
        const val SCHEMA_VERSION = 2
        private const val DATABASE_NAME = "smartscan_reader.db"

        val MIGRATION_1_2_SQL: List<String> = listOf(
            "ALTER TABLE pages ADD COLUMN qualityScore INTEGER NOT NULL DEFAULT -1",
            "ALTER TABLE pages ADD COLUMN qualityIssues TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE documents ADD COLUMN docCategory TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE documents ADD COLUMN aiSummary TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE documents ADD COLUMN cloudSyncStatus TEXT NOT NULL DEFAULT 'LOCAL_ONLY'",
            "ALTER TABLE documents ADD COLUMN cloudRemotePath TEXT NOT NULL DEFAULT ''"
        )

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_1_2_SQL.forEach { sql ->
                    db.execSQL(sql)
                }
            }
        }

        fun create(context: Context): AppDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                DATABASE_NAME
            )
                .addMigrations(MIGRATION_1_2)
                .build()
        }
    }
}
