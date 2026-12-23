package com.smartscan.reader.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.smartscan.reader.data.local.entity.OcrSource
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.ParagraphFtsEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.domain.search.VietnameseSearchNormalizer
import kotlinx.coroutines.flow.Flow

data class ParagraphSearchRow(
    val paragraphId: String,
    val documentId: String,
    val documentTitle: String,
    val folderName: String,
    val pageIndex: Int,
    val text: String,
    val translatedText: String?
)

data class DocumentOcrTextRow(
    val documentId: String,
    val pageIndex: Int,
    val orderIndex: Int,
    val text: String
)

data class DocumentPageStatsRow(
    val documentId: String,
    val donePageCount: Int,
    val textImportPageCount: Int
)

data class OcrSearchTrigger(
    val donePages: Int,
    val paragraphCount: Int,
    val translatedCount: Int
)

@Dao
interface OcrDao {

    @Query("SELECT * FROM paragraphs WHERE pageId = :pageId ORDER BY orderIndex ASC")
    fun observeParagraphs(pageId: String): Flow<List<ParagraphEntity>>

    @Query("SELECT * FROM paragraphs WHERE pageId = :pageId ORDER BY orderIndex ASC")
    suspend fun getParagraphsForPage(pageId: String): List<ParagraphEntity>

    @Query(
        "SELECT p.* FROM paragraphs p " +
            "INNER JOIN pages pg ON p.pageId = pg.id " +
            "WHERE pg.documentId = :documentId " +
            "ORDER BY pg.pageIndex ASC, p.orderIndex ASC"
    )
    suspend fun getParagraphsForDocument(documentId: String): List<ParagraphEntity>

    @Query("SELECT * FROM paragraphs WHERE id = :paragraphId")
    suspend fun getParagraphById(paragraphId: String): ParagraphEntity?

    @Upsert
    suspend fun upsertParagraphs(paragraphs: List<ParagraphEntity>)

    @Insert
    suspend fun insertParagraphFts(entries: List<ParagraphFtsEntity>)

    @Query("DELETE FROM paragraphs_fts WHERE paragraphId = :paragraphId")
    suspend fun deleteParagraphFts(paragraphId: String)

    @Query("DELETE FROM paragraphs_fts WHERE paragraphId IN (:paragraphIds)")
    suspend fun deleteParagraphFtsByIds(paragraphIds: List<String>)

    @Query("DELETE FROM paragraphs WHERE pageId = :pageId")
    suspend fun deleteParagraphsForPage(pageId: String)

    @Query("UPDATE paragraphs SET text = :text WHERE id = :paragraphId")
    suspend fun updateParagraphText(paragraphId: String, text: String)

    @Query("UPDATE paragraphs SET text = :text, translatedText = NULL, linesJson = '' WHERE id = :paragraphId")
    suspend fun updateParagraphTextAndClearTranslation(paragraphId: String, text: String)

    @Query("UPDATE paragraphs SET translatedText = :translatedText WHERE id = :paragraphId")
    suspend fun updateParagraphTranslation(paragraphId: String, translatedText: String?)

    @Query("SELECT * FROM sentences WHERE paragraphId = :paragraphId ORDER BY orderIndex ASC")
    fun observeSentences(paragraphId: String): Flow<List<SentenceEntity>>

    @Query(
        "SELECT s.* FROM sentences s " +
            "INNER JOIN paragraphs p ON s.paragraphId = p.id " +
            "WHERE p.pageId = :pageId " +
            "ORDER BY p.orderIndex ASC, s.orderIndex ASC"
    )
    fun observeSentencesForPage(pageId: String): Flow<List<SentenceEntity>>

    @Query(
        "SELECT s.* FROM sentences s " +
            "INNER JOIN paragraphs p ON s.paragraphId = p.id " +
            "WHERE p.pageId = :pageId " +
            "ORDER BY p.orderIndex ASC, s.orderIndex ASC"
    )
    suspend fun getSentencesForPage(pageId: String): List<SentenceEntity>

    @Query(
        "SELECT s.* FROM sentences s " +
            "INNER JOIN paragraphs p ON s.paragraphId = p.id " +
            "INNER JOIN pages pg ON p.pageId = pg.id " +
            "WHERE pg.documentId = :documentId " +
            "ORDER BY pg.pageIndex ASC, p.orderIndex ASC, s.orderIndex ASC"
    )
    suspend fun getSentencesForDocument(documentId: String): List<SentenceEntity>

    @Query("SELECT * FROM sentences WHERE paragraphId = :paragraphId ORDER BY orderIndex ASC")
    suspend fun getSentencesForParagraph(paragraphId: String): List<SentenceEntity>

    @Upsert
    suspend fun upsertSentences(sentences: List<SentenceEntity>)

    @Query("DELETE FROM sentences WHERE paragraphId = :paragraphId")
    suspend fun deleteSentencesForParagraph(paragraphId: String)

    @Query("UPDATE sentences SET translatedText = :translatedText WHERE id = :sentenceId")
    suspend fun updateSentenceTranslation(sentenceId: String, translatedText: String?)

    @Query("UPDATE sentences SET explanationJson = :explanationJson WHERE id = :sentenceId")
    suspend fun updateSentenceExplanation(sentenceId: String, explanationJson: String?)

    @Query("UPDATE pages SET ocrStatus = :status, ocrSource = :source WHERE id = :pageId")
    suspend fun updatePageOcrStatus(pageId: String, status: String, source: String)

    @Query(
        "SELECT pg.documentId AS documentId, pg.pageIndex AS pageIndex, " +
            "p.orderIndex AS orderIndex, p.text AS text " +
            "FROM paragraphs p " +
            "INNER JOIN pages pg ON p.pageId = pg.id " +
            "INNER JOIN documents d ON pg.documentId = d.id " +
            "WHERE d.deletedAt IS NULL AND pg.pageIndex <= 1 " +
            "ORDER BY pg.documentId ASC, pg.pageIndex ASC, p.orderIndex ASC"
    )
    fun observeDocumentLeadParagraphs(): Flow<List<DocumentOcrTextRow>>

    @Query(
        "SELECT pg.documentId AS documentId, " +
            "SUM(CASE WHEN pg.ocrStatus = 'DONE' THEN 1 ELSE 0 END) AS donePageCount, " +
            "SUM(CASE WHEN pg.ocrSource = 'TEXT_IMPORT' THEN 1 ELSE 0 END) AS textImportPageCount " +
            "FROM pages pg " +
            "INNER JOIN documents d ON pg.documentId = d.id " +
            "WHERE d.deletedAt IS NULL " +
            "GROUP BY pg.documentId"
    )
    fun observeDocumentPageStats(): Flow<List<DocumentPageStatsRow>>

    @Query(
        "SELECT " +
            "(SELECT COUNT(*) FROM pages WHERE ocrStatus = 'DONE') AS donePages, " +
            "COUNT(*) AS paragraphCount, " +
            "COALESCE(SUM(CASE WHEN translatedText IS NOT NULL THEN 1 ELSE 0 END), 0) AS translatedCount " +
            "FROM paragraphs"
    )
    fun observeOcrSearchTrigger(): Flow<OcrSearchTrigger>

    @Query(
        "SELECT p.id AS paragraphId, " +
            "d.id AS documentId, " +
            "d.title AS documentTitle, " +
            "d.folderName AS folderName, " +
            "pg.pageIndex AS pageIndex, " +
            "p.text AS text, " +
            "p.translatedText AS translatedText " +
            "FROM paragraphs_fts fts " +
            "INNER JOIN paragraphs p ON fts.paragraphId = p.id " +
            "INNER JOIN pages pg ON p.pageId = pg.id " +
            "INNER JOIN documents d ON pg.documentId = d.id " +
            "WHERE paragraphs_fts MATCH :ftsQuery " +
            "AND d.deletedAt IS NULL " +
            "AND (:selectedFolder IS NULL " +
            "OR (:selectedFolder = :uncategorizedSentinel AND d.folderName = '') " +
            "OR LOWER(d.folderName) = LOWER(:selectedFolder)) " +
            "ORDER BY d.updatedAt DESC, pg.pageIndex ASC, p.orderIndex ASC " +
            "LIMIT :limit"
    )
    suspend fun searchParagraphsFts(
        ftsQuery: String,
        selectedFolder: String?,
        uncategorizedSentinel: String,
        limit: Int = 120
    ): List<ParagraphSearchRow>

    @Query(
        "SELECT p.id AS paragraphId, " +
            "d.id AS documentId, " +
            "d.title AS documentTitle, " +
            "d.folderName AS folderName, " +
            "pg.pageIndex AS pageIndex, " +
            "p.text AS text, " +
            "p.translatedText AS translatedText " +
            "FROM paragraphs p " +
            "INNER JOIN pages pg ON p.pageId = pg.id " +
            "INNER JOIN documents d ON pg.documentId = d.id " +
            "WHERE d.deletedAt IS NULL " +
            "AND (p.text LIKE '%' || :escapedQuery || '%' ESCAPE '\\' " +
            "OR (p.translatedText IS NOT NULL AND p.translatedText LIKE '%' || :escapedQuery || '%' ESCAPE '\\')) " +
            "AND (:selectedFolder IS NULL " +
            "OR (:selectedFolder = :uncategorizedSentinel AND d.folderName = '') " +
            "OR LOWER(d.folderName) = LOWER(:selectedFolder)) " +
            "ORDER BY d.updatedAt DESC, pg.pageIndex ASC, p.orderIndex ASC " +
            "LIMIT :limit"
    )
    suspend fun searchParagraphs(
        escapedQuery: String,
        selectedFolder: String? = null,
        uncategorizedSentinel: String = "__UNCATEGORIZED__",
        limit: Int = 120
    ): List<ParagraphSearchRow>

    @Transaction
    suspend fun upsertParagraphsWithFts(paragraphs: List<ParagraphEntity>) {
        if (paragraphs.isEmpty()) return
        upsertParagraphs(paragraphs)
        paragraphs.chunked(500).forEach { chunk ->
            deleteParagraphFtsByIds(chunk.map { it.id })
        }
        val ftsEntries = paragraphs.map { p ->
            ParagraphFtsEntity(
                paragraphId = p.id,
                normalizedText = VietnameseSearchNormalizer.foldForSearch(p.text),
                normalizedTranslatedText = VietnameseSearchNormalizer.foldForSearch(p.translatedText.orEmpty())
            )
        }
        insertParagraphFts(ftsEntries)
    }

    @Transaction
    suspend fun updateParagraphTranslationAndFts(paragraphId: String, translatedText: String?) {
        updateParagraphTranslation(paragraphId, translatedText)
        val existing = getParagraphById(paragraphId) ?: return
        deleteParagraphFts(paragraphId)
        insertParagraphFts(
            listOf(
                ParagraphFtsEntity(
                    paragraphId = paragraphId,
                    normalizedText = VietnameseSearchNormalizer.foldForSearch(existing.text),
                    normalizedTranslatedText = VietnameseSearchNormalizer.foldForSearch(translatedText.orEmpty())
                )
            )
        )
    }

    @Transaction
    suspend fun replacePageOcrResults(
        pageId: String,
        paragraphs: List<ParagraphEntity>,
        sentences: List<SentenceEntity>,
        status: String,
        source: String
    ) {
        // Dựa vào ON DELETE CASCADE cho bảng sentences và trigger paragraphs_ad cho bảng paragraphs_fts.
        deleteParagraphsForPage(pageId)
        if (paragraphs.isNotEmpty()) {
            upsertParagraphsWithFts(paragraphs)
        }
        if (sentences.isNotEmpty()) {
            upsertSentences(sentences)
        }
        updatePageOcrStatus(pageId, status, source)
    }

    @Transaction
    suspend fun clearPageOcr(pageId: String) {
        // Dựa vào ON DELETE CASCADE cho bảng sentences và trigger paragraphs_ad cho bảng paragraphs_fts.
        deleteParagraphsForPage(pageId)
        updatePageOcrStatus(pageId, OcrStatus.NONE, OcrSource.NONE)
    }

    @Transaction
    suspend fun updateParagraphTextAndSentences(
        paragraphId: String,
        newText: String,
        newSentences: List<SentenceEntity>
    ) {
        updateParagraphTextAndClearTranslation(paragraphId, newText)
        deleteParagraphFts(paragraphId)
        insertParagraphFts(
            listOf(
                ParagraphFtsEntity(
                    paragraphId = paragraphId,
                    normalizedText = VietnameseSearchNormalizer.foldForSearch(newText),
                    normalizedTranslatedText = ""
                )
            )
        )
        deleteSentencesForParagraph(paragraphId)
        if (newSentences.isNotEmpty()) {
            upsertSentences(newSentences)
        }
    }
}
