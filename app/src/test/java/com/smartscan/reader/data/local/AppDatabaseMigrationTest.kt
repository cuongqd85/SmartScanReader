package com.smartscan.reader.data.local

import com.smartscan.reader.domain.branding.AppIconOption
import com.smartscan.reader.domain.search.FullTextSearchHelper
import com.smartscan.reader.domain.search.VietnameseSearchNormalizer
import com.smartscan.reader.data.local.dao.ParagraphSearchRow
import com.smartscan.reader.ui.library.FOLDER_FILTER_UNCATEGORIZED
import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.text.Normalizer

class AppDatabaseMigrationTest {

    @Test
    fun databaseVersionIsSixWithCompleteMigrations1To6AndMatchingExportedSchema() {
        assertEquals(6, AppDatabase.SCHEMA_VERSION)
        val sql12 = AppDatabase.MIGRATION_1_2_SQL
        assertEquals(6, sql12.size)
        assertTrue(sql12.contains("ALTER TABLE pages ADD COLUMN qualityScore INTEGER NOT NULL DEFAULT -1"))
        assertTrue(sql12.contains("ALTER TABLE pages ADD COLUMN qualityIssues TEXT NOT NULL DEFAULT ''"))
        assertTrue(sql12.contains("ALTER TABLE documents ADD COLUMN docCategory TEXT NOT NULL DEFAULT ''"))
        assertTrue(sql12.contains("ALTER TABLE documents ADD COLUMN aiSummary TEXT NOT NULL DEFAULT ''"))
        assertTrue(sql12.contains("ALTER TABLE documents ADD COLUMN cloudSyncStatus TEXT NOT NULL DEFAULT 'LOCAL_ONLY'"))
        assertTrue(sql12.contains("ALTER TABLE documents ADD COLUMN cloudRemotePath TEXT NOT NULL DEFAULT ''"))
        assertEquals(1, AppDatabase.MIGRATION_1_2.startVersion)
        assertEquals(2, AppDatabase.MIGRATION_1_2.endVersion)

        assertEquals(2, AppDatabase.MIGRATION_2_3.startVersion)
        assertEquals(3, AppDatabase.MIGRATION_2_3.endVersion)
        assertTrue(AppDatabase.CREATE_PARAGRAPHS_FTS_SQL.contains("USING FTS4("))
        assertTrue(AppDatabase.CREATE_PARAGRAPHS_FTS_SQL.contains("tokenize=unicode61"))
        assertTrue(AppDatabase.CREATE_PARAGRAPHS_FTS_SQL.contains("notindexed=`paragraphId`"))
        assertTrue(AppDatabase.CREATE_PARAGRAPHS_DELETE_TRIGGER_SQL.contains("paragraphs_ad"))
        assertEquals(2, AppDatabase.MIGRATION_2_3_SQL.size)

        assertEquals(3, AppDatabase.MIGRATION_3_4.startVersion)
        assertEquals(4, AppDatabase.MIGRATION_3_4.endVersion)
        assertTrue(AppDatabase.CREATE_VOCAB_NEW_SQL.contains("`normalizedWord` TEXT NOT NULL"))
        assertTrue(AppDatabase.CREATE_VOCAB_NEW_SQL.contains("`easeFactor` REAL NOT NULL"))
        assertTrue(AppDatabase.CREATE_VOCAB_NEW_SQL.contains("`intervalDays` INTEGER NOT NULL"))
        assertTrue(AppDatabase.CREATE_VOCAB_NEW_SQL.contains("`lapses` INTEGER NOT NULL"))
        assertTrue(AppDatabase.MIGRATION_3_4_INDEX_SQL.any { it.contains("UNIQUE INDEX") && it.contains("normalizedWord") })

        assertEquals(4, AppDatabase.MIGRATION_4_5.startVersion)
        assertEquals(5, AppDatabase.MIGRATION_4_5.endVersion)
        val sql45 = AppDatabase.MIGRATION_4_5_SQL
        assertEquals(3, sql45.size)
        assertTrue(sql45.contains("ALTER TABLE pages ADD COLUMN annotationsJson TEXT NOT NULL DEFAULT ''"))
        assertTrue(sql45.contains("ALTER TABLE pages ADD COLUMN adjustmentsJson TEXT NOT NULL DEFAULT ''"))
        assertTrue(sql45.contains("ALTER TABLE paragraphs ADD COLUMN linesJson TEXT NOT NULL DEFAULT ''"))

        assertEquals(5, AppDatabase.MIGRATION_5_6.startVersion)
        assertEquals(6, AppDatabase.MIGRATION_5_6.endVersion)
        val sql56 = AppDatabase.MIGRATION_5_6_SQL
        assertEquals(2, sql56.size)
        assertTrue(sql56.contains("ALTER TABLE documents ADD COLUMN deletedAt INTEGER"))
        assertTrue(sql56.contains("CREATE INDEX IF NOT EXISTS `index_documents_deletedAt` ON `documents` (`deletedAt`)"))

        // Xác minh file schema Room 5.json & 6.json đã được KSP xuất ra và khớp 100% các cột mới
        val schema5Candidates = listOf(
            File("schemas/com.smartscan.reader.data.local.AppDatabase/5.json"),
            File("app/schemas/com.smartscan.reader.data.local.AppDatabase/5.json")
        )
        val schema5File = schema5Candidates.firstOrNull { it.exists() }
        assertNotNull("Expected Room exported schema 5.json to exist", schema5File)
        val schema5Json = schema5File!!.readText()
        assertTrue(schema5Json.contains("\"version\": 5"))
        assertTrue(schema5Json.contains("`annotationsJson` TEXT NOT NULL"))
        assertTrue(schema5Json.contains("`adjustmentsJson` TEXT NOT NULL"))
        assertTrue(schema5Json.contains("`linesJson` TEXT NOT NULL"))

        val schema6Candidates = listOf(
            File("schemas/com.smartscan.reader.data.local.AppDatabase/6.json"),
            File("app/schemas/com.smartscan.reader.data.local.AppDatabase/6.json")
        )
        val schema6File = schema6Candidates.firstOrNull { it.exists() }
        assertNotNull("Expected Room exported schema 6.json to exist", schema6File)
        val schema6Json = schema6File!!.readText()
        assertTrue(schema6Json.contains("\"version\": 6"))
        assertTrue(schema6Json.contains("`deletedAt` INTEGER"))
        assertTrue(schema6Json.contains("index_documents_deletedAt"))
    }

    private fun buildProxyCursor(
        columns: List<String>,
        rows: List<List<Any?>>
    ): Cursor {
        var rowIdx = -1
        return Proxy.newProxyInstance(
            Cursor::class.java.classLoader,
            arrayOf(Cursor::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getColumnIndex" -> columns.indexOf(args[0] as String)
                "moveToNext" -> {
                    rowIdx++
                    rowIdx < rows.size
                }
                "isNull" -> {
                    val col = args[0] as Int
                    col !in columns.indices || rowIdx !in rows.indices || rows[rowIdx][col] == null
                }
                "getString" -> rows[rowIdx][args[0] as Int]?.toString()
                "getLong" -> (rows[rowIdx][args[0] as Int] as? Number)?.toLong() ?: 0L
                "getInt" -> (rows[rowIdx][args[0] as Int] as? Number)?.toInt() ?: 0
                "close" -> null
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    else -> null
                }
            }
        } as Cursor
    }

    @Test
    fun fullMigrationChainV1ToV6ExecutesInOrderAndPreservesLegacyData() {
        val executedSql = mutableListOf<String>()
        val boundInserts = mutableListOf<Pair<String, List<Any?>>>()

        val fakeDb = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            when (method.name) {
                "execSQL" -> {
                    val sql = args[0] as String
                    executedSql += sql
                    if (args.size == 2 && args[1] is Array<*>) {
                        @Suppress("UNCHECKED_CAST")
                        val bindArgs = (args[1] as Array<Any?>).toList()
                        boundInserts += sql to bindArgs
                    }
                    null
                }
                "query" -> {
                    val q = args[0].toString()
                    when {
                        q.contains("FROM `paragraphs`") -> {
                            buildProxyCursor(
                                columns = listOf("id", "text", "translatedText"),
                                rows = listOf(
                                    listOf("para_legacy_1", "Quyết định phê duyệt", "Approval decision")
                                )
                            )
                        }
                        q.contains("FROM `vocab`") -> {
                            buildProxyCursor(
                                columns = listOf(
                                    "id", "word", "meaning", "ipa", "contextSentence",
                                    "documentId", "createdAt", "reviewCount", "nextReviewAt"
                                ),
                                rows = listOf(
                                    listOf("voc_1", "Resilient", "kiên cường", "/rɪˈzɪl.jənt/", "Stay resilient.", "doc_1", 1000L, 2, 5000L)
                                )
                            )
                        }
                        else -> buildProxyCursor(emptyList(), emptyList())
                    }
                }
                "close" -> null
                else -> null
            }
        } as SupportSQLiteDatabase

        // Chạy tuần tự toàn bộ chuỗi Migration v1 -> v2 -> v3 -> v4 -> v5 -> v6
        AppDatabase.MIGRATION_1_2.migrate(fakeDb)
        AppDatabase.MIGRATION_2_3.migrate(fakeDb)
        AppDatabase.MIGRATION_3_4.migrate(fakeDb)
        AppDatabase.MIGRATION_4_5.migrate(fakeDb)
        AppDatabase.MIGRATION_5_6.migrate(fakeDb)

        // Kiểm tra toàn bộ lệnh SQL quan trọng của cả 5 bước migration đã thực thi đúng thứ tự
        val idx12 = executedSql.indexOfFirst { it.contains("ADD COLUMN qualityScore") }
        val idx23 = executedSql.indexOfFirst { it.contains("CREATE VIRTUAL TABLE IF NOT EXISTS `paragraphs_fts`") }
        val idx34 = executedSql.indexOfFirst { it.contains("ALTER TABLE `vocab_new` RENAME TO `vocab`") }
        val idx45Ann = executedSql.indexOfFirst { it.contains("ALTER TABLE pages ADD COLUMN annotationsJson") }
        val idx45Adj = executedSql.indexOfFirst { it.contains("ALTER TABLE pages ADD COLUMN adjustmentsJson") }
        val idx45Lines = executedSql.indexOfFirst { it.contains("ALTER TABLE paragraphs ADD COLUMN linesJson") }
        val idx56Col = executedSql.indexOfFirst { it.contains("ALTER TABLE documents ADD COLUMN deletedAt INTEGER") }
        val idx56Idx = executedSql.indexOfFirst { it.contains("index_documents_deletedAt") }

        assertTrue(idx12 >= 0)
        assertTrue(idx23 > idx12)
        assertTrue(idx34 > idx23)
        assertTrue(idx45Ann > idx34)
        assertTrue(idx45Adj > idx34)
        assertTrue(idx45Lines > idx34)
        assertTrue(idx56Col > idx45Lines)
        assertTrue(idx56Idx > idx56Col)

        // Xác minh dữ liệu legacy đoạn văn (v2->v3) & từ vựng (v3->v4) được bảo toàn trọn vẹn qua chuỗi migrate
        assertTrue(
            boundInserts.any { (sql, vals) ->
                sql.contains("INSERT INTO `paragraphs_fts`") &&
                    vals[0] == "para_legacy_1" &&
                    vals[1] == "quyet dinh phe duyet"
            }
        )
        assertTrue(
            boundInserts.any { (sql, vals) ->
                sql.contains("INSERT INTO `vocab_new`") &&
                    vals[0] == "voc_1" &&
                    vals[2] == "resilient"
            }
        )
    }

    @Test
    fun migrateVocabV3ToV4DeduplicatesCaseInsensitiveRowsAndKeepsBestProgress() {
        val deduped = AppDatabase.deduplicateLegacyVocabRows(
            listOf(
                AppDatabase.Companion.LegacyVocabRow(
                    id = "old_1",
                    word = "  Resilient ",
                    meaning = "nghĩa cũ",
                    ipa = "/rɪˈzɪl.jənt/",
                    contextSentence = "",
                    documentId = "doc_a",
                    createdAt = 1_000L,
                    reviewCount = -2,
                    nextReviewAt = 5_000L
                ),
                AppDatabase.Companion.LegacyVocabRow(
                    id = "old_2",
                    word = "resilient",
                    meaning = "kiên cường",
                    ipa = "",
                    contextSentence = "Teams stay resilient.",
                    documentId = null,
                    createdAt = 2_000L,
                    reviewCount = 3,
                    nextReviewAt = 9_000L
                ),
                AppDatabase.Companion.LegacyVocabRow(
                    id = "old_3",
                    word = "Eloquent",
                    meaning = "hùng hồn",
                    ipa = "",
                    contextSentence = "",
                    documentId = null,
                    createdAt = 3_000L,
                    reviewCount = 1,
                    nextReviewAt = 10_000L
                )
            )
        )

        assertEquals(2, deduped.size)
        val resilient = deduped.first { it.normalizedWord == "resilient" }
        assertEquals("old_2", resilient.id)
        assertEquals(3, resilient.reviewCount)
        assertEquals("/rɪˈzɪl.jənt/", resilient.ipa)
        assertEquals("doc_a", resilient.documentId)
        assertEquals(2.5f, resilient.easeFactor, 0.001f)
        assertEquals(0, resilient.intervalDays)
        assertEquals(0, resilient.lapses)
    }

    @Test
    fun vietnameseSearchNormalizerHandlesAccentedUnaccentedUppercaseAndNfd() {
        val upper = "QUYẾT ĐỊNH PHÊ DUYỆT DỰ ÁN"
        val title = "Quyết định phê duyệt dự án"
        val decomposed = Normalizer.normalize(title, Normalizer.Form.NFD)

        assertEquals("quyet dinh phe duyet du an", VietnameseSearchNormalizer.foldForSearch(upper))
        assertEquals("quyet dinh phe duyet du an", VietnameseSearchNormalizer.foldForSearch(title))
        assertEquals("quyet dinh phe duyet du an", VietnameseSearchNormalizer.foldForSearch(decomposed))
        assertEquals("quyet* dinh*", VietnameseSearchNormalizer.buildFtsMatchQuery("Quyết   Định!"))

        val range = VietnameseSearchNormalizer.findFoldedMatchRange("Ban hành QUYẾT ĐỊNH số 125", "quyet dinh")
        assertNotNull(range)
        assertEquals("QUYẾT ĐỊNH", "Ban hành QUYẾT ĐỊNH số 125".substring(range!!))

        val nfdSource = Normalizer.normalize("Ban hành Quyết định số 125", Normalizer.Form.NFD)
        val nfdRange = VietnameseSearchNormalizer.findFoldedMatchRange(nfdSource, "quyet dinh")
        assertNotNull(nfdRange)
        assertEquals("quyet dinh", VietnameseSearchNormalizer.foldForSearch(nfdSource.substring(nfdRange!!)))

        val snippet = FullTextSearchHelper.buildSnippet(
            "Căn cứ văn bản cũ, hôm nay ban hành QUYẾT ĐỊNH   số 125 về nâng cấp.",
            "quyet   dinh"
        )
        assertTrue(snippet.text.contains("QUYẾT ĐỊNH"))

        val hits = FullTextSearchHelper.buildHits(
            rows = listOf(
                ParagraphSearchRow(
                    paragraphId = "p1",
                    documentId = "d1",
                    documentTitle = "VB 125",
                    folderName = "Hành chính",
                    pageIndex = 0,
                    text = "QUYẾT ĐỊNH phê duyệt dự án",
                    translatedText = null
                )
            ),
            rawQuery = "quyet dinh"
        )
        assertEquals(1, hits.size)
        assertEquals(FOLDER_FILTER_UNCATEGORIZED, "__UNCATEGORIZED__")
    }

    @Test
    fun appIconOptionsDefineUniqueLauncherAliasesAndSafeDefault() {
        val entries = AppIconOption.entries
        assertEquals(5, entries.size)
        assertEquals(AppIconOption.DEFAULT_MRC_STUDY, AppIconOption.fromName(null))
        assertEquals(AppIconOption.DEFAULT_MRC_STUDY, AppIconOption.fromName("unknown_icon"))
        assertEquals(AppIconOption.OBSIDIAN_CRIMSON, AppIconOption.fromName("obsidian_crimson"))
        assertEquals(AppIconOption.SAPPHIRE_SCARLET, AppIconOption.fromName("SAPPHIRE_SCARLET"))

        val aliases = entries.map { it.aliasRelativeClassName }.toSet()
        assertEquals(entries.size, aliases.size)
        entries.forEach { option ->
            assertTrue(option.aliasRelativeClassName.startsWith(".Launcher"))
        }
    }
}
