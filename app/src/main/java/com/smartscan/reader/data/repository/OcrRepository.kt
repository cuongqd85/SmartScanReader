package com.smartscan.reader.data.repository

import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.dao.DocumentDao
import com.smartscan.reader.data.local.dao.OcrDao
import com.smartscan.reader.data.local.dao.OcrSearchTrigger
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.domain.export.ExportPageData
import com.smartscan.reader.domain.ocr.OcrLinesCodec
import com.smartscan.reader.domain.ocr.OcrRunner
import com.smartscan.reader.domain.ocr.SentenceSplitter
import com.smartscan.reader.domain.ocr.TextNormalizer
import com.smartscan.reader.domain.search.ContentSearchHit
import com.smartscan.reader.domain.search.FullTextSearchHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
    val engineLabel: String,
    val isBackground: Boolean = false
)

data class DocumentOcrSummary(
    val processedPages: Int,
    val totalPages: Int,
    val failedPages: Int,
    val totalParagraphs: Int,
    val totalSentences: Int,
    val firstErrorMessage: String? = null
)

class OcrAlreadyRunningException(message: String) : IllegalStateException(message)

class OcrRepository(
    private val documentDao: DocumentDao,
    private val ocrDao: OcrDao,
    private val ocrRunner: OcrRunner,
    private val settingsProvider: suspend () -> AppSettings,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val backgroundScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val ocrStateLock = Any()
    private val inFlightDocumentIds = mutableSetOf<String>()
    private val inFlightPageIds = mutableSetOf<String>()
    private val backgroundJobs = mutableMapOf<String, Job>()

    private val _activeDocumentOcr = MutableStateFlow<Map<String, OcrProgress>>(emptyMap())
    val activeDocumentOcr: StateFlow<Map<String, OcrProgress>> = _activeDocumentOcr.asStateFlow()

    fun isDocumentOcrRunning(documentId: String): Boolean = synchronized(ocrStateLock) {
        documentId in inFlightDocumentIds
    }

    fun isPageOcrRunning(pageId: String): Boolean = synchronized(ocrStateLock) {
        pageId in inFlightPageIds
    }

    /**
     * Khởi chạy OCR Offline chạy nền ở tầng repository/app để không khóa UI.
     * Trả về `false` nếu tài liệu này đang có tiến trình OCR chạy rồi (tránh chạy trùng lặp).
     */
    fun enqueueBackgroundOcr(
        documentId: String,
        mode: OcrMode = OcrMode.MLKIT_OFFLINE,
        skipAlreadyDone: Boolean = true
    ): Boolean {
        val reserved = synchronized(ocrStateLock) {
            if (documentId in inFlightDocumentIds) {
                false
            } else {
                inFlightDocumentIds.add(documentId)
                true
            }
        }
        if (!reserved) return false

        _activeDocumentOcr.update { current ->
            current + (
                documentId to OcrProgress(
                    currentPage = 0,
                    totalPages = 1,
                    pageLabel = "Đang chuẩn bị...",
                    engineLabel = mode.shortLabel,
                    isBackground = true
                )
            )
        }

        val job = backgroundScope.launch {
            try {
                runOcrForDocumentInternal(
                    documentId = documentId,
                    modeOverride = mode,
                    skipAlreadyDone = skipAlreadyDone,
                    isBackground = true,
                    skipInFlightPages = true,
                    onProgress = { progress ->
                        _activeDocumentOcr.update { current ->
                            current + (documentId to progress)
                        }
                    }
                )
            } catch (_: CancellationException) {
                // Hủy gọn (ví dụ khi người dùng xóa tài liệu hoặc bấm hủy OCR nền)
            } finally {
                synchronized(ocrStateLock) {
                    inFlightDocumentIds.remove(documentId)
                    backgroundJobs.remove(documentId)
                }
                _activeDocumentOcr.update { current -> current - documentId }
            }
        }

        synchronized(ocrStateLock) {
            if (documentId in inFlightDocumentIds) {
                backgroundJobs[documentId] = job
            } else {
                job.cancel()
            }
        }
        return true
    }

    fun cancelBackgroundOcr(documentId: String) {
        val jobToCancel = synchronized(ocrStateLock) {
            backgroundJobs.remove(documentId)
        }
        jobToCancel?.cancel()
    }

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
            val pages = documentDao.getPagesByDocument(documentId).sortedBy { it.pageIndex }
            if (pages.isEmpty()) return@withContext emptyList()
            val paragraphsByPage = ocrDao.getParagraphsForDocument(documentId).groupBy { it.pageId }
            val sentencesByParagraph = ocrDao.getSentencesForDocument(documentId).groupBy { it.paragraphId }
            pages.map { page ->
                val items = paragraphsByPage[page.id]
                    .orEmpty()
                    .sortedBy { it.orderIndex }
                    .map { paragraph ->
                        ParagraphWithSentences(
                            paragraph = paragraph,
                            sentences = sentencesByParagraph[paragraph.id]
                                .orEmpty()
                                .sortedBy { it.orderIndex }
                        )
                    }
                ExportPageData(
                    page = page,
                    paragraphs = items
                )
            }
        }

    fun observeOcrSearchTrigger(): Flow<OcrSearchTrigger> = ocrDao.observeOcrSearchTrigger()

    suspend fun searchContent(
        rawQuery: String,
        selectedFolder: String? = null,
        maxHits: Int = FullTextSearchHelper.DEFAULT_MAX_HITS
    ): List<ContentSearchHit> = withContext(Dispatchers.IO) {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()
        val ftsQuery = FullTextSearchHelper.buildFtsMatchQuery(trimmed)
        val sqlLimit = (maxHits.coerceAtLeast(1) * 3).coerceAtLeast(80)
        val uncategorized = com.smartscan.reader.ui.library.FOLDER_FILTER_UNCATEGORIZED
        val rows = if (ftsQuery.isNotEmpty()) {
            ocrDao.searchParagraphsFts(
                ftsQuery = ftsQuery,
                selectedFolder = selectedFolder,
                uncategorizedSentinel = uncategorized,
                limit = sqlLimit
            )
        } else {
            val escaped = FullTextSearchHelper.escapeLikePattern(trimmed)
            ocrDao.searchParagraphs(
                escapedQuery = escaped,
                selectedFolder = selectedFolder,
                uncategorizedSentinel = uncategorized,
                limit = sqlLimit
            )
        }
        FullTextSearchHelper.buildHits(
            rows = rows,
            rawQuery = trimmed,
            selectedFolder = selectedFolder,
            maxHits = maxHits
        )
    }

    suspend fun runOcrForPage(
        pageId: String,
        modeOverride: OcrMode? = null
    ): Result<PageOcrContent> = withContext(Dispatchers.IO) {
        val reservedPage = synchronized(ocrStateLock) {
            if (pageId in inFlightPageIds) {
                false
            } else {
                inFlightPageIds.add(pageId)
                true
            }
        }
        if (!reservedPage) {
            return@withContext Result.failure(
                OcrAlreadyRunningException("Trang này đang được nhận dạng chữ, vui lòng đợi.")
            )
        }
        try {
            runOcrForPageUnchecked(pageId, modeOverride)
        } finally {
            synchronized(ocrStateLock) {
                inFlightPageIds.remove(pageId)
            }
        }
    }

    private suspend fun runOcrForPageUnchecked(
        pageId: String,
        modeOverride: OcrMode?
    ): Result<PageOcrContent> {
        val page = documentDao.getPageById(pageId)
            ?: return Result.failure(IllegalArgumentException("Không tìm thấy trang tài liệu."))

        val imageFile = File(page.imagePath)
        if (!imageFile.exists()) {
            return Result.failure(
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
            return Result.failure(err)
        }

        val paragraphEntities = mutableListOf<ParagraphEntity>()
        val sentenceEntities = mutableListOf<SentenceEntity>()
        val paired = mutableListOf<ParagraphWithSentences>()

        ocrData.blocks.forEach { block ->
            val normalizedText = TextNormalizer.normalizeParagraph(block.text)
            if (normalizedText.isEmpty()) return@forEach

            val paragraphId = idGenerator()
            val clampedBox = block.bbox.clamped()
            val encodedLines = OcrLinesCodec.encode(block.lines)
            val paragraphEntity = ParagraphEntity(
                id = paragraphId,
                pageId = pageId,
                orderIndex = paragraphEntities.size,
                text = normalizedText,
                translatedText = null,
                bboxLeft = clampedBox.left,
                bboxTop = clampedBox.top,
                bboxRight = clampedBox.right,
                bboxBottom = clampedBox.bottom,
                linesJson = encodedLines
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
        return Result.success(PageOcrContent(updatedPage, paired))
    }

    suspend fun runOcrForDocument(
        documentId: String,
        modeOverride: OcrMode? = null,
        skipAlreadyDone: Boolean = false,
        onProgress: (OcrProgress) -> Unit = {}
    ): Result<DocumentOcrSummary> = withContext(Dispatchers.IO) {
        val reservedDoc = synchronized(ocrStateLock) {
            if (documentId in inFlightDocumentIds) {
                false
            } else {
                inFlightDocumentIds.add(documentId)
                true
            }
        }
        if (!reservedDoc) {
            return@withContext Result.failure(
                OcrAlreadyRunningException("Tài liệu này đang được OCR nền, vui lòng đợi hoặc hủy OCR nền rồi thử lại.")
            )
        }
        try {
            runOcrForDocumentInternal(
                documentId = documentId,
                modeOverride = modeOverride,
                skipAlreadyDone = skipAlreadyDone,
                isBackground = false,
                skipInFlightPages = false,
                onProgress = { progress ->
                    _activeDocumentOcr.update { current -> current + (documentId to progress) }
                    onProgress(progress)
                }
            )
        } finally {
            synchronized(ocrStateLock) {
                inFlightDocumentIds.remove(documentId)
            }
            _activeDocumentOcr.update { current -> current - documentId }
        }
    }

    private suspend fun runOcrForDocumentInternal(
        documentId: String,
        modeOverride: OcrMode?,
        skipAlreadyDone: Boolean,
        isBackground: Boolean,
        skipInFlightPages: Boolean,
        onProgress: (OcrProgress) -> Unit
    ): Result<DocumentOcrSummary> {
        val allPages = documentDao.getPagesByDocument(documentId)
        if (allPages.isEmpty()) {
            return Result.failure(IllegalStateException("Tài liệu chưa có trang nào."))
        }

        val mode = modeOverride ?: settingsProvider().defaultOcrMode
        val targets = if (skipAlreadyDone) {
            allPages.filter { it.ocrStatus != OcrStatus.DONE }
        } else {
            allPages
        }

        if (targets.isEmpty()) {
            return Result.success(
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
                    engineLabel = mode.shortLabel,
                    isBackground = isBackground
                )
            )

            runOcrForPage(page.id, modeOverride = mode)
                .onSuccess { content ->
                    processed++
                    totalParagraphs += content.paragraphs.size
                    totalSentences += content.paragraphs.sumOf { it.sentences.size }
                }
                .onFailure { err ->
                    if (skipInFlightPages && err is OcrAlreadyRunningException) {
                        // Bỏ qua gọn nếu người dùng đang chạy OCR thủ công trên chính trang này
                        return@onFailure
                    }
                    failed++
                    if (firstError == null) {
                        firstError = err.message ?: "Lỗi nhận dạng chữ"
                    }
                }
        }

        if (processed == 0 && failed > 0) {
            return Result.failure(
                IllegalStateException(firstError ?: "Không thể nhận dạng chữ cho tài liệu.")
            )
        }

        return Result.success(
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

        val updatedParagraph = existing.copy(text = cleanText, translatedText = null, linesJson = "")
        Result.success(ParagraphWithSentences(updatedParagraph, newSentences))
    }

    suspend fun clearPageOcr(pageId: String) = withContext(Dispatchers.IO) {
        ocrDao.clearPageOcr(pageId)
    }

    companion object {
        fun buildPageText(paragraphs: List<ParagraphWithSentences>): String {
            return paragraphs.joinToString("\n\n") { it.paragraph.text }
        }
    }
}
