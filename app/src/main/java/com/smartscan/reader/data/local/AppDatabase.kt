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
import java.util.Locale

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
        const val SCHEMA_VERSION = 6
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

        const val CREATE_VOCAB_NEW_SQL =
            "CREATE TABLE IF NOT EXISTS `vocab_new` (" +
                "`id` TEXT NOT NULL, " +
                "`word` TEXT NOT NULL, " +
                "`normalizedWord` TEXT NOT NULL, " +
                "`meaning` TEXT NOT NULL, " +
                "`ipa` TEXT NOT NULL, " +
                "`contextSentence` TEXT NOT NULL, " +
                "`documentId` TEXT, " +
                "`createdAt` INTEGER NOT NULL, " +
                "`reviewCount` INTEGER NOT NULL, " +
                "`nextReviewAt` INTEGER NOT NULL, " +
                "`easeFactor` REAL NOT NULL, " +
                "`intervalDays` INTEGER NOT NULL, " +
                "`lapses` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`documentId`) REFERENCES `documents`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL" +
                ")"

        val MIGRATION_3_4_INDEX_SQL: List<String> = listOf(
            "CREATE INDEX IF NOT EXISTS `index_vocab_documentId` ON `vocab` (`documentId`)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_vocab_normalizedWord` ON `vocab` (`normalizedWord`)",
            "CREATE INDEX IF NOT EXISTS `index_vocab_nextReviewAt` ON `vocab` (`nextReviewAt`)"
        )

        val MIGRATION_4_5_SQL: List<String> = listOf(
            "ALTER TABLE pages ADD COLUMN annotationsJson TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE pages ADD COLUMN adjustmentsJson TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE paragraphs ADD COLUMN linesJson TEXT NOT NULL DEFAULT ''"
        )

        val MIGRATION_5_6_SQL: List<String> = listOf(
            "ALTER TABLE documents ADD COLUMN deletedAt INTEGER",
            "CREATE INDEX IF NOT EXISTS `index_documents_deletedAt` ON `documents` (`deletedAt`)"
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

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                migrateVocabV3ToV4(db)
            }
        }

        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_4_5_SQL.forEach { sql ->
                    db.execSQL(sql)
                }
            }
        }

        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_5_6_SQL.forEach { sql ->
                    db.execSQL(sql)
                }
            }
        }

        data class LegacyVocabRow(
            val id: String,
            val word: String,
            val meaning: String,
            val ipa: String,
            val contextSentence: String,
            val documentId: String?,
            val createdAt: Long,
            val reviewCount: Int,
            val nextReviewAt: Long
        )

        /**
         * Thuần Kotlin: chuẩn hóa `normalizedWord` và khử trùng không phân biệt hoa/thường
         * cho dữ liệu cũ khi migrate `v3 -> v4` (ưu tiên giữ bản ghi có tiến độ ôn cao hơn,
         * gộp IPA/câu ví dụ/documentId nếu bản giữ lại còn thiếu).
         */
        internal fun deduplicateLegacyVocabRows(rows: List<LegacyVocabRow>): List<VocabEntity> {
            val grouped = linkedMapOf<String, VocabEntity>()
            val sorted = rows.sortedWith(
                compareByDescending<LegacyVocabRow> { it.reviewCount.coerceAtLeast(0) }
                    .thenBy { it.createdAt }
            )
            for (row in sorted) {
                val cleanWord = row.word.trim()
                val normalized = cleanWord.lowercase(Locale.ROOT)
                if (normalized.isEmpty()) continue
                val existing = grouped[normalized]
                if (existing == null) {
                    grouped[normalized] = VocabEntity(
                        id = row.id,
                        word = cleanWord,
                        normalizedWord = normalized,
                        meaning = row.meaning,
                        ipa = row.ipa,
                        contextSentence = row.contextSentence,
                        documentId = row.documentId,
                        createdAt = row.createdAt,
                        reviewCount = row.reviewCount.coerceAtLeast(0),
                        nextReviewAt = row.nextReviewAt.coerceAtLeast(0L),
                        easeFactor = VocabEntity.DEFAULT_EASE_FACTOR,
                        intervalDays = 0,
                        lapses = 0
                    )
                } else {
                    grouped[normalized] = existing.copy(
                        ipa = existing.ipa.ifBlank { row.ipa },
                        contextSentence = existing.contextSentence.ifBlank { row.contextSentence },
                        documentId = existing.documentId ?: row.documentId
                    )
                }
            }
            return grouped.values.toList()
        }

        internal fun migrateVocabV3ToV4(db: SupportSQLiteDatabase) {
            val legacyRows = mutableListOf<LegacyVocabRow>()
            db.query(
                "SELECT `id`, `word`, `meaning`, `ipa`, `contextSentence`, `documentId`, `createdAt`, `reviewCount`, `nextReviewAt` FROM `vocab`"
            ).use { cursor ->
                val idIdx = cursor.getColumnIndex("id")
                val wordIdx = cursor.getColumnIndex("word")
                val meaningIdx = cursor.getColumnIndex("meaning")
                val ipaIdx = cursor.getColumnIndex("ipa")
                val contextIdx = cursor.getColumnIndex("contextSentence")
                val docIdIdx = cursor.getColumnIndex("documentId")
                val createdIdx = cursor.getColumnIndex("createdAt")
                val reviewIdx = cursor.getColumnIndex("reviewCount")
                val nextReviewIdx = cursor.getColumnIndex("nextReviewAt")
                while (cursor.moveToNext()) {
                    val id = if (idIdx >= 0 && !cursor.isNull(idIdx)) cursor.getString(idIdx).orEmpty() else ""
                    if (id.isEmpty()) continue
                    legacyRows.add(
                        LegacyVocabRow(
                            id = id,
                            word = if (wordIdx >= 0 && !cursor.isNull(wordIdx)) cursor.getString(wordIdx).orEmpty() else "",
                            meaning = if (meaningIdx >= 0 && !cursor.isNull(meaningIdx)) cursor.getString(meaningIdx).orEmpty() else "",
                            ipa = if (ipaIdx >= 0 && !cursor.isNull(ipaIdx)) cursor.getString(ipaIdx).orEmpty() else "",
                            contextSentence = if (contextIdx >= 0 && !cursor.isNull(contextIdx)) cursor.getString(contextIdx).orEmpty() else "",
                            documentId = if (docIdIdx >= 0 && !cursor.isNull(docIdIdx)) cursor.getString(docIdIdx) else null,
                            createdAt = if (createdIdx >= 0 && !cursor.isNull(createdIdx)) cursor.getLong(createdIdx) else 0L,
                            reviewCount = if (reviewIdx >= 0 && !cursor.isNull(reviewIdx)) cursor.getInt(reviewIdx) else 0,
                            nextReviewAt = if (nextReviewIdx >= 0 && !cursor.isNull(nextReviewIdx)) cursor.getLong(nextReviewIdx) else 0L
                        )
                    )
                }
            }

            val deduped = deduplicateLegacyVocabRows(legacyRows)
            db.execSQL("DROP TABLE IF EXISTS `vocab_new`")
            db.execSQL(CREATE_VOCAB_NEW_SQL)
            for (entity in deduped) {
                db.execSQL(
                    "INSERT INTO `vocab_new` (" +
                        "`id`, `word`, `normalizedWord`, `meaning`, `ipa`, `contextSentence`, " +
                        "`documentId`, `createdAt`, `reviewCount`, `nextReviewAt`, " +
                        "`easeFactor`, `intervalDays`, `lapses`" +
                        ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    arrayOf<Any?>(
                        entity.id,
                        entity.word,
                        entity.normalizedWord,
                        entity.meaning,
                        entity.ipa,
                        entity.contextSentence,
                        entity.documentId,
                        entity.createdAt,
                        entity.reviewCount,
                        entity.nextReviewAt,
                        entity.easeFactor,
                        entity.intervalDays,
                        entity.lapses
                    )
                )
            }
            db.execSQL("DROP TABLE `vocab`")
            db.execSQL("ALTER TABLE `vocab_new` RENAME TO `vocab`")
            MIGRATION_3_4_INDEX_SQL.forEach { sql -> db.execSQL(sql) }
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
                .addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6
                )
                .addCallback(FTS_TRIGGER_CALLBACK)
                .build()
        }
    }
}
