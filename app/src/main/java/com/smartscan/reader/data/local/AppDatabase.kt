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
import com.smartscan.reader.data.local.entity.ParagraphFtsEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.local.entity.TranslationCacheEntity
import com.smartscan.reader.data.local.entity.VocabEntity
import com.smartscan.reader.domain.search.VietnameseSearchNormalizer

@Database(
    entities = [
        DocumentEntity::class,
        PageEntity::class,
        ParagraphEntity::class,
        ParagraphFtsEntity::class,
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
        const val SCHEMA_VERSION = 3
        private const val DATABASE_NAME = "smartscan_reader.db"

        const val CREATE_PARAGRAPHS_FTS_SQL =
            "CREATE VIRTUAL TABLE IF NOT EXISTS `paragraphs_fts` USING FTS4(" +
                "`paragraphId` TEXT NOT NULL, " +
                "`normalizedText` TEXT NOT NULL, " +
                "`normalizedTranslatedText` TEXT NOT NULL, " +
                "tokenize=unicode61, " +
                "notindexed=`paragraphId`" +
                ")"

        const val CREATE_PARAGRAPHS_DELETE_TRIGGER_SQL =
            "CREATE TRIGGER IF NOT EXISTS `paragraphs_ad` AFTER DELETE ON `paragraphs` " +
                "BEGIN DELETE FROM `paragraphs_fts` WHERE `paragraphId` = old.`id`; END"

        val MIGRATION_1_2_SQL: List<String> = listOf(
            "ALTER TABLE pages ADD COLUMN qualityScore INTEGER NOT NULL DEFAULT -1",
            "ALTER TABLE pages ADD COLUMN qualityIssues TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE documents ADD COLUMN docCategory TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE documents ADD COLUMN aiSummary TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE documents ADD COLUMN cloudSyncStatus TEXT NOT NULL DEFAULT 'LOCAL_ONLY'",
            "ALTER TABLE documents ADD COLUMN cloudRemotePath TEXT NOT NULL DEFAULT ''"
        )

        val MIGRATION_2_3_SQL: List<String> = listOf(
            CREATE_PARAGRAPHS_FTS_SQL,
            CREATE_PARAGRAPHS_DELETE_TRIGGER_SQL
        )

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_1_2_SQL.forEach { sql ->
                    db.execSQL(sql)
                }
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_2_3_SQL.forEach { sql ->
                    db.execSQL(sql)
                }
                backfillParagraphsFts(db)
            }
        }

        internal fun backfillParagraphsFts(db: SupportSQLiteDatabase) {
            db.execSQL("DELETE FROM `paragraphs_fts`")
            db.query("SELECT `id`, `text`, `translatedText` FROM `paragraphs`").use { cursor ->
                val idIdx = cursor.getColumnIndex("id")
                val textIdx = cursor.getColumnIndex("text")
                val transIdx = cursor.getColumnIndex("translatedText")
                while (cursor.moveToNext()) {
                    val id = if (idIdx >= 0) cursor.getString(idIdx).orEmpty() else ""
                    if (id.isEmpty()) continue
                    val rawText = if (textIdx >= 0 && !cursor.isNull(textIdx)) cursor.getString(textIdx).orEmpty() else ""
                    val rawTrans = if (transIdx >= 0 && !cursor.isNull(transIdx)) cursor.getString(transIdx).orEmpty() else ""
                    db.execSQL(
                        "INSERT INTO `paragraphs_fts`(`paragraphId`, `normalizedText`, `normalizedTranslatedText`) VALUES (?, ?, ?)",
                        arrayOf<Any>(
                            id,
                            VietnameseSearchNormalizer.foldForSearch(rawText),
                            VietnameseSearchNormalizer.foldForSearch(rawTrans)
                        )
                    )
                }
            }
        }

        private val FTS_TRIGGER_CALLBACK = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                db.execSQL(CREATE_PARAGRAPHS_DELETE_TRIGGER_SQL)
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                db.execSQL(CREATE_PARAGRAPHS_DELETE_TRIGGER_SQL)
            }
        }

        fun create(context: Context): AppDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                DATABASE_NAME
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .addCallback(FTS_TRIGGER_CALLBACK)
                .build()
        }
    }
}
