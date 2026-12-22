package com.smartscan.reader.data.local

import com.smartscan.reader.domain.branding.AppIconOption
import com.smartscan.reader.domain.search.FullTextSearchHelper
import com.smartscan.reader.domain.search.VietnameseSearchNormalizer
import com.smartscan.reader.data.local.dao.ParagraphSearchRow
import com.smartscan.reader.ui.library.FOLDER_FILTER_UNCATEGORIZED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.Normalizer

class AppDatabaseMigrationTest {

    @Test
    fun databaseVersionIsFourWithCompleteMigrations1To4() {
        assertEquals(4, AppDatabase.SCHEMA_VERSION)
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
