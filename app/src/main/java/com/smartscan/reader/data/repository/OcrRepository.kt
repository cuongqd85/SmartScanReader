package com.smartscan.reader.data.repository

import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.dao.DocumentDao
import com.smartscan.reader.data.local.dao.OcrDao
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.domain.export.ExportPageData
import com.smartscan.reader.domain.ocr.OcrRunner
import com.smartscan.reader.domain.ocr.SentenceSplitter
import com.smartscan.reader.domain.ocr.TextNormalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class ParagraphWithSentences(
    val paragraph: ParagraphEntity,
    val sentences: List<SentenceEntity>
)

data class PageOcrContent(
    val page: PageEntity,
    val paragraphs: List<ParagraphWithSentences>
)

data class OcrProgress(
    val currentPage: Int,
    val totalPages: Int,
    val pageLabel: String,
    val engineLabel: String
)

data class DocumentOcrSummary(
    val processedPages: Int,
    val totalPages: Int,
    val failedPages: Int,
    val totalParagraphs: Int,
    val totalSentences: Int,
    val firstErrorMessage: String? = null
)

class OcrRepository(
    private val documentDao: DocumentDao,
    private val ocrDao: OcrDao,
    private val ocrRunner: OcrRunner,
    private val settingsProvider: suspend () -> AppSettings,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) {

    fun observePageContent(pageId: String): Flow<List<ParagraphWithSentences>> {
        return combine(
            ocrDao.observeParagraphs(pageId),
            ocrDao.observeSentencesForPage(pageId)
        ) { paragraphs, sentences ->
            val sentencesByParagraph = sentences.groupBy { it.paragraphId }
            paragraphs.sortedBy { it.orderIndex }.map { paragraph ->
                ParagraphWithSentences(
                    paragraph = paragraph,
                    sentences = sentencesByParagraph[paragraph.id]
                        .orEmpty()
                        .sortedBy { it.orderIndex }
                )
            }
        }
    }

    suspend fun getPageParagraphs(pageId: String): List<ParagraphWithSentences> =
        withContext(Dispatchers.IO) {
            val paragraphs = ocrDao.getParagraphsForPage(pageId)
            val sentencesByParagraph = ocrDao.getSentencesForPage(pageId).groupBy { it.paragraphId }
            paragraphs.sortedBy { it.orderIndex }.map { paragraph ->
                ParagraphWithSentences(
                    paragraph = paragraph,
                    sentences = sentencesByParagraph[paragraph.id]
                        .orEmpty()
                        .sortedBy { it.orderIndex }
                )
            }
        }

    suspend fun getDocumentExportPages(documentId: String): List<ExportPageData> =
        withContext(Dispatchers.IO) {
            documentDao.getPagesByDocument(documentId)
                .sortedBy { it.pageIndex }
                .map { page ->
                    ExportPageData(
                        page = page,
                        paragraphs = getPageParagraphs(page.id)
                    )
                }
        }

    suspend fun runOcrForPage(
        pageId: String,
        modeOverride: OcrMode? = null
    ): Result<PageOcrContent> = withContext(Dispatchers.IO) {
        val page = documentDao.getPageById(pageId)
            ?: return@withContext Result.failure(IllegalArgumentException("Không tìm thấy trang tài liệu."))

        val imageFile = File(page.imagePath)
        if (!imageFile.exists()) {
            return@withContext Result.failure(
                IllegalStateException("File ảnh của trang ${page.pageIndex + 1} không còn tồn tại.")
            )
        }

        val mode = modeOverride ?: settingsProvider().defaultOcrMode
        val hadPreviousParagraphs = ocrDao.getParagraphsForPage(pageId).isNotEmpty()
        ocrDao.updatePageOcrStatus(pageId, OcrStatus.PENDING, page.ocrSource)

        val result = try {
            ocrRunner.recognize(imageFile, mode)
        } catch (ce: CancellationException) {
            val restoredStatus = if (hadPreviousParagraphs) OcrStatus.DONE else OcrStatus.NONE
            ocrDao.updatePageOcrStatus(pageId, restoredStatus, page.ocrSource)
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }

        val ocrData = result.getOrElse { err ->
            // Giữ lại kết quả OCR cũ nếu chạy lại bị lỗi (ví dụ mất mạng khi dùng AI Pro).
            val fallbackStatus = if (hadPreviousParagraphs) OcrStatus.DONE else OcrStatus.ERROR
            ocrDao.updatePageOcrStatus(pageId, fallbackStatus, page.ocrSource)
            return@withContext Result.failure(err)
        }

        val paragraphEntities = mutableListOf<ParagraphEntity>()
        val sentenceEntities = mutableListOf<SentenceEntity>()
        val paired = mutableListOf<ParagraphWithSentences>()

        ocrData.blocks.forEach { block ->
            val normalizedText = TextNormalizer.normalizeParagraph(block.text)
            if (normalizedText.isEmpty()) return@forEach

            val paragraphId = idGenerator()
            val clampedBox = block.bbox.clamped()
            val paragraphEntity = ParagraphEntity(
                id = paragraphId,
                pageId = pageId,
                orderIndex = paragraphEntities.size,
                text = normalizedText,
                translatedText = null,
                bboxLeft = clampedBox.left,
                bboxTop = clampedBox.top,
                bboxRight = clampedBox.right,
                bboxBottom = clampedBox.bottom
            )
            val splitSentences = SentenceSplitter.split(normalizedText)
            val pSentences = splitSentences.mapIndexed { sentenceIdx, sentenceText ->
                SentenceEntity(
                    id = idGenerator(),
                    paragraphId = paragraphId,
                    orderIndex = sentenceIdx,
                    text = sentenceText,
                    translatedText = null,
                    explanationJson = null
                )
            }

            paragraphEntities.add(paragraphEntity)
            sentenceEntities.addAll(pSentences)
            paired.add(ParagraphWithSentences(paragraphEntity, pSentences))
        }

        ocrDao.replacePageOcrResults(
            pageId = pageId,
            paragraphs = paragraphEntities,
            sentences = sentenceEntities,
            status = OcrStatus.DONE,
            source = ocrData.source
        )

        val updatedPage = page.copy(
            ocrStatus = OcrStatus.DONE,
            ocrSource = ocrData.source
        )
        Result.success(PageOcrContent(updatedPage, paired))
    }

    suspend fun runOcrForDocument(
        documentId: String,
        modeOverride: OcrMode? = null,
        skipAlreadyDone: Boolean = false,
        onProgress: (OcrProgress) -> Unit = {}
    ): Result<DocumentOcrSummary> = withContext(Dispatchers.IO) {
        val allPages = documentDao.getPagesByDocument(documentId)
        if (allPages.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Tài liệu chưa có trang nào."))
        }

        val mode = modeOverride ?: settingsProvider().defaultOcrMode
        val targets = if (skipAlreadyDone) {
            allPages.filter { it.ocrStatus != OcrStatus.DONE }
        } else {
            allPages
        }

        if (targets.isEmpty()) {
            return@withContext Result.success(
                DocumentOcrSummary(
                    processedPages = 0,
                    totalPages = allPages.size,
                    failedPages = 0,
                    totalParagraphs = 0,
                    totalSentences = 0
                )
            )
        }

        var processed = 0
        var failed = 0
        var totalParagraphs = 0
        var totalSentences = 0
        var firstError: String? = null

        targets.forEachIndexed { idx, page ->
            currentCoroutineContext().ensureActive()
            onProgress(
                OcrProgress(
                    currentPage = idx + 1,
                    totalPages = targets.size,
                    pageLabel = "Trang ${page.pageIndex + 1}",
                    engineLabel = mode.shortLabel
                )
            )

            runOcrForPage(page.id, modeOverride = mode)
                .onSuccess { content ->
                    processed++
                    totalParagraphs += content.paragraphs.size
                    totalSentences += content.paragraphs.sumOf { it.sentences.size }
                }
                .onFailure { err ->
                    failed++
                    if (firstError == null) {
                        firstError = err.message ?: "Lỗi nhận dạng chữ"
                    }
                }
        }

        if (processed == 0 && failed > 0) {
            return@withContext Result.failure(
                IllegalStateException(firstError ?: "Không thể nhận dạng chữ cho tài liệu.")
            )
        }

        Result.success(
            DocumentOcrSummary(
                processedPages = processed,
                totalPages = targets.size,
                failedPages = failed,
                totalParagraphs = totalParagraphs,
                totalSentences = totalSentences,
                firstErrorMessage = firstError
            )
        )
    }

    suspend fun updateParagraphText(
        paragraphId: String,
        rawNewText: String
    ): Result<ParagraphWithSentences> = withContext(Dispatchers.IO) {
        val existing = ocrDao.getParagraphById(paragraphId)
            ?: return@withContext Result.failure(IllegalArgumentException("Không tìm thấy khổ văn cần sửa."))

        val cleanText = TextNormalizer.normalizeParagraph(rawNewText)
        if (cleanText.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Nội dung khổ văn không được để trống.")
            )
        }

        val newSentences = SentenceSplitter.split(cleanText).mapIndexed { index, sentenceText ->
            SentenceEntity(
                id = idGenerator(),
                paragraphId = paragraphId,
                orderIndex = index,
                text = sentenceText,
                translatedText = null,
                explanationJson = null
            )
        }

        ocrDao.updateParagraphTextAndSentences(
            paragraphId = paragraphId,
            newText = cleanText,
            newSentences = newSentences
        )

        val updatedParagraph = existing.copy(text = cleanText, translatedText = null)
        Result.success(ParagraphWithSentences(updatedParagraph, newSentences))
    }

    companion object {
        fun buildPageText(paragraphs: List<ParagraphWithSentences>): String {
            return paragraphs.joinToString("\n\n") { it.paragraph.text }
        }
    }
}
