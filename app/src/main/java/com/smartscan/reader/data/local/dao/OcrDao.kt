package com.smartscan.reader.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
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

@Dao
interface OcrDao {

    @Query("SELECT * FROM paragraphs WHERE pageId = :pageId ORDER BY orderIndex ASC")
    fun observeParagraphs(pageId: String): Flow<List<ParagraphEntity>>

    @Query("SELECT * FROM paragraphs WHERE pageId = :pageId ORDER BY orderIndex ASC")
    suspend fun getParagraphsForPage(pageId: String): List<ParagraphEntity>

    @Query("SELECT * FROM paragraphs WHERE id = :paragraphId")
    suspend fun getParagraphById(paragraphId: String): ParagraphEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertParagraphs(paragraphs: List<ParagraphEntity>)

    @Query("DELETE FROM paragraphs WHERE pageId = :pageId")
    suspend fun deleteParagraphsForPage(pageId: String)

    @Query("UPDATE paragraphs SET text = :text WHERE id = :paragraphId")
    suspend fun updateParagraphText(paragraphId: String, text: String)

    @Query("UPDATE paragraphs SET text = :text, translatedText = NULL WHERE id = :paragraphId")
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

    @Query("SELECT * FROM sentences WHERE paragraphId = :paragraphId ORDER BY orderIndex ASC")
    suspend fun getSentencesForParagraph(paragraphId: String): List<SentenceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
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
            "WHERE pg.pageIndex <= 1 " +
            "ORDER BY pg.documentId ASC, pg.pageIndex ASC, p.orderIndex ASC"
    )
    fun observeDocumentLeadParagraphs(): Flow<List<DocumentOcrTextRow>>

    @Query(
        "SELECT pg.documentId AS documentId, " +
            "SUM(CASE WHEN pg.ocrStatus = 'DONE' THEN 1 ELSE 0 END) AS donePageCount, " +
            "SUM(CASE WHEN pg.ocrSource = 'TEXT_IMPORT' THEN 1 ELSE 0 END) AS textImportPageCount " +
            "FROM pages pg " +
            "GROUP BY pg.documentId"
    )
    fun observeDocumentPageStats(): Flow<List<DocumentPageStatsRow>>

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
            "WHERE p.text LIKE '%' || :escapedQuery || '%' ESCAPE '\\' " +
            "OR (p.translatedText IS NOT NULL AND p.translatedText LIKE '%' || :escapedQuery || '%' ESCAPE '\\') " +
            "ORDER BY d.updatedAt DESC, pg.pageIndex ASC, p.orderIndex ASC " +
            "LIMIT :limit"
    )
    suspend fun searchParagraphs(escapedQuery: String, limit: Int = 80): List<ParagraphSearchRow>

    @Transaction
    suspend fun replacePageOcrResults(
        pageId: String,
        paragraphs: List<ParagraphEntity>,
        sentences: List<SentenceEntity>,
        status: String,
        source: String
    ) {
        val existingParagraphs = getParagraphsForPage(pageId)
        for (old in existingParagraphs) {
            deleteSentencesForParagraph(old.id)
        }
        deleteParagraphsForPage(pageId)
        if (paragraphs.isNotEmpty()) {
            upsertParagraphs(paragraphs)
        }
        if (sentences.isNotEmpty()) {
            upsertSentences(sentences)
        }
        updatePageOcrStatus(pageId, status, source)
    }

    @Transaction
    suspend fun updateParagraphTextAndSentences(
        paragraphId: String,
        newText: String,
        newSentences: List<SentenceEntity>
    ) {
        updateParagraphTextAndClearTranslation(paragraphId, newText)
        deleteSentencesForParagraph(paragraphId)
        if (newSentences.isNotEmpty()) {
            upsertSentences(newSentences)
        }
    }
}
