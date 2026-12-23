package com.smartscan.reader.data.repository

import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.dao.DocumentDao
import com.smartscan.reader.data.local.dao.DocumentOcrTextRow
import com.smartscan.reader.data.local.dao.DocumentPageStatsRow
import com.smartscan.reader.data.local.dao.OcrDao
import com.smartscan.reader.data.local.dao.OcrSearchTrigger
import com.smartscan.reader.data.local.dao.ParagraphSearchRow
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.OcrSource
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.ParagraphFtsEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.domain.search.VietnameseSearchNormalizer
import com.smartscan.reader.domain.ocr.NormalizedRect
import com.smartscan.reader.domain.ocr.OcrBlock
import com.smartscan.reader.domain.ocr.OcrPageResult
import com.smartscan.reader.domain.ocr.OcrRunner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OcrRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemoryDocumentDao : DocumentDao {
        private val docs = MutableStateFlow<List<DocumentEntity>>(emptyList())
        val pages = MutableStateFlow<List<PageEntity>>(emptyList())

        override fun observeAllDocuments(): Flow<List<DocumentEntity>> =
            docs.map { list -> list.filter { it.deletedAt == null } }
        override suspend fun getAllDocuments(): List<DocumentEntity> =
            docs.value.filter { it.deletedAt == null }
        override fun observeTrashedDocuments(): Flow<List<DocumentEntity>> =
            docs.map { list -> list.filter { it.deletedAt != null } }
        override suspend fun getTrashedDocuments(): List<DocumentEntity> =
            docs.value.filter { it.deletedAt != null }
        override fun observeTrashedCount(): Flow<Int> =
            docs.map { list -> list.count { it.deletedAt != null } }
        override suspend fun getExpiredTrashedDocuments(cutoffMillis: Long): List<DocumentEntity> =
            docs.value.filter { it.deletedAt != null && it.deletedAt <= cutoffMillis }
        override fun observeDocument(documentId: String): Flow<DocumentEntity?> =
            docs.map { it.firstOrNull { d -> d.id == documentId } }
        override suspend fun getDocumentById(documentId: String): DocumentEntity? =
            docs.value.firstOrNull { it.id == documentId }
        override suspend fun count(): Int = docs.value.count { it.deletedAt == null }
        override fun observeFolders(): Flow<List<String>> = docs.map { emptyList() }
        override suspend fun markDocumentDeleted(documentId: String, deletedAt: Long) {
            docs.value = docs.value.map { if (it.id == documentId) it.copy(deletedAt = deletedAt) else it }
        }
        override suspend fun restoreDocument(documentId: String, updatedAt: Long) {
            docs.value = docs.value.map { if (it.id == documentId) it.copy(deletedAt = null, updatedAt = updatedAt) else it }
        }
        override suspend fun upsertDocument(document: DocumentEntity) {
            docs.value = docs.value.filterNot { it.id == document.id } + document
        }
        override suspend fun updateDocumentTitle(documentId: String, title: String, updatedAt: Long) {}
        override suspend fun updateDocumentFolder(documentId: String, folderName: String, updatedAt: Long) {}
        override suspend fun updateDocumentAiMetadata(
            documentId: String,
            docCategory: String,
            aiSummary: String,
            updatedAt: Long
        ) {}
        override suspend fun updateDocumentCloudSync(
            documentId: String,
            cloudSyncStatus: String,
            cloudRemotePath: String,
            updatedAt: Long
        ) {}
        override suspend fun updateDocumentMeta(
            documentId: String,
            pdfPath: String,
            coverImagePath: String,
            pageCount: Int,
            updatedAt: Long
        ) {}
        override suspend fun deleteDocumentById(documentId: String) {}
        override fun observePages(documentId: String): Flow<List<PageEntity>> =
            pages.map { list -> list.filter { it.documentId == documentId }.sortedBy { it.pageIndex } }
        override suspend fun getPagesByDocument(documentId: String): List<PageEntity> =
            pages.value.filter { it.documentId == documentId }.sortedBy { it.pageIndex }
        override suspend fun getPageById(pageId: String): PageEntity? =
            pages.value.firstOrNull { it.id == pageId }
        override suspend fun upsertPage(page: PageEntity) {
            pages.value = pages.value.filterNot { it.id == page.id } + page
        }
        override suspend fun upsertPages(pages: List<PageEntity>) {
            val ids = pages.map { it.id }.toSet()
            this.pages.value = this.pages.value.filterNot { it.id in ids } + pages
        }
        override suspend fun deletePageById(pageId: String) {}
        override suspend fun updatePageIndex(pageId: String, pageIndex: Int) {}
        override suspend fun decrementPageIndicesAfter(documentId: String, deletedIndex: Int) {}
        override suspend fun shiftPageIndicesFrom(documentId: String, fromIndex: Int, shiftBy: Int) {}
        override suspend fun updatePageImageAndFilter(
            pageId: String,
            imagePath: String,
            originalImagePath: String,
            filterType: String,
            rotationDegrees: Int,
            width: Int,
            height: Int
        ) {}

        override suspend fun updatePageRenderState(
            pageId: String,
            imagePath: String,
            originalImagePath: String,
            filterType: String,
            rotationDegrees: Int,
            width: Int,
            height: Int,
            annotationsJson: String,
            adjustmentsJson: String
        ) {}

        override suspend fun updatePageQuality(
            pageId: String,
            qualityScore: Int,
            qualityIssues: String
        ) {}

        override suspend fun replacePageImageAndQuality(
            pageId: String,
            imagePath: String,
            originalImagePath: String,
            filterType: String,
            rotationDegrees: Int,
            width: Int,
            height: Int,
            qualityScore: Int,
            qualityIssues: String,
            ocrStatus: String,
            ocrSource: String,
            annotationsJson: String,
            adjustmentsJson: String
        ) {}

        fun setPageOcrState(pageId: String, status: String, source: String) {
            pages.value = pages.value.map {
                if (it.id == pageId) it.copy(ocrStatus = status, ocrSource = source) else it
            }
        }
    }

    private class InMemoryOcrDao(
        private val documentDao: InMemoryDocumentDao
    ) : OcrDao {
        private val paragraphs = MutableStateFlow<List<ParagraphEntity>>(emptyList())
        private val sentences = MutableStateFlow<List<SentenceEntity>>(emptyList())

        private val ftsEntries = mutableMapOf<String, ParagraphFtsEntity>()

        override fun observeParagraphs(pageId: String): Flow<List<ParagraphEntity>> =
            paragraphs.map { list -> list.filter { it.pageId == pageId }.sortedBy { it.orderIndex } }

        override suspend fun getParagraphsForPage(pageId: String): List<ParagraphEntity> =
            paragraphs.value.filter { it.pageId == pageId }.sortedBy { it.orderIndex }

        override suspend fun getParagraphsForDocument(documentId: String): List<ParagraphEntity> {
            val pageOrder = documentDao.getPagesByDocument(documentId).associate { it.id to it.pageIndex }
            return paragraphs.value
                .filter { it.pageId in pageOrder }
                .sortedWith(compareBy({ pageOrder[it.pageId] ?: 0 }, { it.orderIndex }))
        }

        override suspend fun getParagraphById(paragraphId: String): ParagraphEntity? =
            paragraphs.value.firstOrNull { it.id == paragraphId }

        override suspend fun upsertParagraphs(paragraphs: List<ParagraphEntity>) {
            val ids = paragraphs.map { it.id }.toSet()
            this.paragraphs.value = this.paragraphs.value.filterNot { it.id in ids } + paragraphs
        }

        override suspend fun insertParagraphFts(entries: List<ParagraphFtsEntity>) {
            entries.forEach { ftsEntries[it.paragraphId] = it }
        }

        override suspend fun deleteParagraphFts(paragraphId: String) {
            ftsEntries.remove(paragraphId)
        }

        override suspend fun deleteParagraphFtsByIds(paragraphIds: List<String>) {
            paragraphIds.forEach { ftsEntries.remove(it) }
        }

        override suspend fun deleteParagraphsForPage(pageId: String) {
            val removedIds = paragraphs.value.filter { it.pageId == pageId }.map { it.id }.toSet()
            paragraphs.value = paragraphs.value.filterNot { it.pageId == pageId }
            sentences.value = sentences.value.filterNot { it.paragraphId in removedIds }
            removedIds.forEach { ftsEntries.remove(it) }
        }

        override suspend fun updateParagraphText(paragraphId: String, text: String) {
            paragraphs.value = paragraphs.value.map {
                if (it.id == paragraphId) it.copy(text = text) else it
            }
        }

        override suspend fun updateParagraphTextAndClearTranslation(paragraphId: String, text: String) {
            paragraphs.value = paragraphs.value.map {
                if (it.id == paragraphId) it.copy(text = text, translatedText = null, linesJson = "") else it
            }
        }

        override suspend fun updateParagraphTranslation(paragraphId: String, translatedText: String?) {
            paragraphs.value = paragraphs.value.map {
                if (it.id == paragraphId) it.copy(translatedText = translatedText) else it
            }
        }

        override fun observeSentences(paragraphId: String): Flow<List<SentenceEntity>> =
            sentences.map { list -> list.filter { it.paragraphId == paragraphId }.sortedBy { it.orderIndex } }

        override fun observeSentencesForPage(pageId: String): Flow<List<SentenceEntity>> =
            combine(paragraphs, sentences) { pList, sList ->
                val pOrder = pList.filter { it.pageId == pageId }.associate { it.id to it.orderIndex }
                sList.filter { it.paragraphId in pOrder }
                    .sortedWith(compareBy({ pOrder[it.paragraphId] ?: 0 }, { it.orderIndex }))
            }

        override suspend fun getSentencesForPage(pageId: String): List<SentenceEntity> =
            observeSentencesForPage(pageId).first()

        override suspend fun getSentencesForDocument(documentId: String): List<SentenceEntity> {
            val pageOrder = documentDao.getPagesByDocument(documentId).associate { it.id to it.pageIndex }
            val pOrder = paragraphs.value.filter { it.pageId in pageOrder }
                .associate { it.id to ((pageOrder[it.pageId] ?: 0) to it.orderIndex) }
            return sentences.value
                .filter { it.paragraphId in pOrder }
                .sortedWith(compareBy({ pOrder[it.paragraphId]?.first ?: 0 }, { pOrder[it.paragraphId]?.second ?: 0 }, { it.orderIndex }))
        }

        override suspend fun getSentencesForParagraph(paragraphId: String): List<SentenceEntity> =
            sentences.value.filter { it.paragraphId == paragraphId }.sortedBy { it.orderIndex }

        override suspend fun upsertSentences(sentences: List<SentenceEntity>) {
            val ids = sentences.map { it.id }.toSet()
            this.sentences.value = this.sentences.value.filterNot { it.id in ids } + sentences
        }

        override suspend fun deleteSentencesForParagraph(paragraphId: String) {
            sentences.value = sentences.value.filterNot { it.paragraphId == paragraphId }
        }

        override suspend fun updateSentenceTranslation(sentenceId: String, translatedText: String?) {}
        override suspend fun updateSentenceExplanation(sentenceId: String, explanationJson: String?) {}

        override suspend fun updatePageOcrStatus(pageId: String, status: String, source: String) {
            documentDao.setPageOcrState(pageId, status, source)
        }

        override fun observeDocumentLeadParagraphs(): Flow<List<DocumentOcrTextRow>> =
            paragraphs.map { list ->
                val allPages = documentDao.pages.value.associateBy { it.id }
                list.mapNotNull { p ->
                    val page = allPages[p.pageId] ?: return@mapNotNull null
                    if (page.pageIndex > 1) return@mapNotNull null
                    DocumentOcrTextRow(
                        documentId = page.documentId,
                        pageIndex = page.pageIndex,
                        orderIndex = p.orderIndex,
                        text = p.text
                    )
                }
            }

        override fun observeDocumentPageStats(): Flow<List<DocumentPageStatsRow>> =
            documentDao.pages.map { pageList ->
                pageList.groupBy { it.documentId }.map { (docId, docsPages) ->
                    DocumentPageStatsRow(
                        documentId = docId,
                        donePageCount = docsPages.count { it.ocrStatus == OcrStatus.DONE },
                        textImportPageCount = docsPages.count { it.ocrSource == OcrSource.TEXT_IMPORT }
                    )
                }
            }

        override fun observeOcrSearchTrigger(): Flow<OcrSearchTrigger> =
            combine(documentDao.pages, paragraphs) { pageList, pList ->
                OcrSearchTrigger(
                    donePages = pageList.count { it.ocrStatus == OcrStatus.DONE },
                    paragraphCount = pList.size,
                    translatedCount = pList.count { it.translatedText != null }
                )
            }

        override suspend fun searchParagraphsFts(
            ftsQuery: String,
            selectedFolder: String?,
            uncategorizedSentinel: String,
            limit: Int
        ): List<ParagraphSearchRow> {
            val terms = ftsQuery.split(Regex("\\s+"))
                .map { it.trim('"', '*') }
                .filter { it.isNotEmpty() }
            val allPages = documentDao.pages.value.associateBy { it.id }
            return paragraphs.value.mapNotNull { p ->
                val page = allPages[p.pageId] ?: return@mapNotNull null
                val doc = documentDao.getDocumentById(page.documentId)
                val folder = doc?.folderName ?: "English"
                val folderMatches = selectedFolder == null ||
                    (selectedFolder == uncategorizedSentinel && folder.isEmpty()) ||
                    folder.equals(selectedFolder, ignoreCase = true)
                if (!folderMatches) return@mapNotNull null
                val entry = ftsEntries[p.id] ?: ParagraphFtsEntity(
                    paragraphId = p.id,
                    normalizedText = VietnameseSearchNormalizer.foldForSearch(p.text),
                    normalizedTranslatedText = VietnameseSearchNormalizer.foldForSearch(p.translatedText.orEmpty())
                )
                val haystack = "${entry.normalizedText} ${entry.normalizedTranslatedText}"
                if (!terms.all { haystack.contains(it) }) return@mapNotNull null
                ParagraphSearchRow(
                    paragraphId = p.id,
                    documentId = page.documentId,
                    documentTitle = doc?.title ?: "Doc ${page.documentId}",
                    folderName = folder,
                    pageIndex = page.pageIndex,
                    text = p.text,
                    translatedText = p.translatedText
                )
            }.take(limit)
        }

        override suspend fun searchParagraphs(
            escapedQuery: String,
            selectedFolder: String?,
            uncategorizedSentinel: String,
            limit: Int
        ): List<ParagraphSearchRow> {
            val rawQuery = escapedQuery
                .replace("\\%", "%")
                .replace("\\_", "_")
                .replace("\\\\", "\\")
            val allPages = documentDao.pages.value.associateBy { it.id }
            return paragraphs.value.mapNotNull { p ->
                val page = allPages[p.pageId] ?: return@mapNotNull null
                val doc = documentDao.getDocumentById(page.documentId)
                val folder = doc?.folderName ?: "English"
                val folderMatches = selectedFolder == null ||
                    (selectedFolder == uncategorizedSentinel && folder.isEmpty()) ||
                    folder.equals(selectedFolder, ignoreCase = true)
                if (!folderMatches) return@mapNotNull null
                val matches = p.text.contains(rawQuery, ignoreCase = true) ||
                    (p.translatedText?.contains(rawQuery, ignoreCase = true) == true)
                if (!matches) return@mapNotNull null
                ParagraphSearchRow(
                    paragraphId = p.id,
                    documentId = page.documentId,
                    documentTitle = doc?.title ?: "Doc ${page.documentId}",
                    folderName = folder,
                    pageIndex = page.pageIndex,
                    text = p.text,
                    translatedText = p.translatedText
                )
            }.take(limit)
        }
    }

    private fun createTempPage(docId: String, id: String, index: Int): PageEntity {
        val img = tempFolder.newFile("$id.jpg").apply { writeText("fake-image") }
        return PageEntity(
            id = id,
            documentId = docId,
            pageIndex = index,
            imagePath = img.absolutePath
        )
    }

    @Test
    fun runOcrForPageNormalizesSplitsAndPersistsNormalizedBboxes() = runTest {
        val docDao = InMemoryDocumentDao()
        val ocrDao = InMemoryOcrDao(docDao)
        val page = createTempPage("doc-1", "page-1", 0)
        docDao.upsertPage(page)

        val runner = object : OcrRunner {
            override suspend fun recognize(imageFile: File, mode: OcrMode): Result<OcrPageResult> {
                assertEquals(OcrMode.MLKIT_OFFLINE, mode)
                return Result.success(
                    OcrPageResult(
                        source = OcrSource.MLKIT,
                        blocks = listOf(
                            OcrBlock(
                                text = "Dr. Smith ran an exam-\nple test. Result was 3.14!",
                                bbox = NormalizedRect(0.1f, 0.2f, 1.3f, 0.5f) // right vượt 1f sẽ được clamp
                            ),
                            OcrBlock(text = "   ", bbox = NormalizedRect.EMPTY)
                        ),
                        imageWidth = 1000,
                        imageHeight = 1400
                    )
                )
            }
        }

        var seq = 0
        val repo = OcrRepository(
            documentDao = docDao,
            ocrDao = ocrDao,
            ocrRunner = runner,
            settingsProvider = { AppSettings(defaultOcrMode = OcrMode.MLKIT_OFFLINE) },
            idGenerator = { "gen-${++seq}" }
        )

        val content = repo.runOcrForPage("page-1").getOrThrow()
        assertEquals(OcrStatus.DONE, content.page.ocrStatus)
        assertEquals(OcrSource.MLKIT, content.page.ocrSource)
        assertEquals(1, content.paragraphs.size)

        val p = content.paragraphs[0]
        assertEquals("Dr. Smith ran an example test. Result was 3.14!", p.paragraph.text)
        assertEquals(1.0f, p.paragraph.bboxRight, 0.0001f)
        assertEquals(
            listOf("Dr. Smith ran an example test.", "Result was 3.14!"),
            p.sentences.map { it.text }
        )

        val observed = repo.observePageContent("page-1").first()
        assertEquals(1, observed.size)
        assertEquals(2, observed[0].sentences.size)
        assertEquals(OcrStatus.DONE, docDao.getPageById("page-1")?.ocrStatus)
    }

    @Test
    fun runOcrForPageFailureSetsErrorWhenEmptyButPreservesPreviousParagraphs() = runTest {
        val docDao = InMemoryDocumentDao()
        val ocrDao = InMemoryOcrDao(docDao)
        docDao.upsertPage(createTempPage("doc-1", "page-1", 0))

        var shouldFail = true
        val runner = object : OcrRunner {
            override suspend fun recognize(imageFile: File, mode: OcrMode): Result<OcrPageResult> {
                return if (shouldFail) {
                    Result.failure(IllegalStateException("Network down"))
                } else {
                    Result.success(
                        OcrPageResult(
                            source = OcrSource.MLKIT,
                            blocks = listOf(OcrBlock("Saved text. Keep me.", NormalizedRect(0f, 0f, 1f, 0.5f))),
                            imageWidth = 800,
                            imageHeight = 1200
                        )
                    )
                }
            }
        }

        val repo = OcrRepository(docDao, ocrDao, runner, { AppSettings() })

        // Lần đầu thất bại khi chưa có dữ liệu -> status = ERROR
        val firstFail = repo.runOcrForPage("page-1")
        assertTrue(firstFail.isFailure)
        assertEquals(OcrStatus.ERROR, docDao.getPageById("page-1")?.ocrStatus)

        // Lần 2 thành công bằng Offline
        shouldFail = false
        repo.runOcrForPage("page-1", modeOverride = OcrMode.MLKIT_OFFLINE).getOrThrow()
        assertEquals(OcrStatus.DONE, docDao.getPageById("page-1")?.ocrStatus)

        // Lần 3 thử lại AI Pro nhưng mất mạng -> giữ nguyên text cũ & status DONE
        shouldFail = true
        val secondFail = repo.runOcrForPage("page-1", modeOverride = OcrMode.GEMINI_PRO)
        assertTrue(secondFail.isFailure)
        assertEquals(OcrStatus.DONE, docDao.getPageById("page-1")?.ocrStatus)
        val preserved = repo.observePageContent("page-1").first()
        assertEquals(1, preserved.size)
        assertEquals("Saved text. Keep me.", preserved[0].paragraph.text)
    }

    @Test
    fun runOcrForDocumentReportsProgressSkipsDoneAndHandlesPartialFailure() = runTest {
        val docDao = InMemoryDocumentDao()
        val ocrDao = InMemoryOcrDao(docDao)
        val p1 = createTempPage("doc-1", "p1", 0).copy(ocrStatus = OcrStatus.DONE)
        val p2 = createTempPage("doc-1", "p2", 1)
        val p3 = createTempPage("doc-1", "p3", 2)
        docDao.upsertPages(listOf(p1, p2, p3))

        val runner = object : OcrRunner {
            override suspend fun recognize(imageFile: File, mode: OcrMode): Result<OcrPageResult> {
                return if (imageFile.name.startsWith("p3")) {
                    Result.failure(RuntimeException("Bad page"))
                } else {
                    Result.success(
                        OcrPageResult(
                            source = OcrSource.GEMINI,
                            blocks = listOf(OcrBlock("Hello world. Second sentence.")),
                            imageWidth = 500,
                            imageHeight = 700
                        )
                    )
                }
            }
        }

        val repo = OcrRepository(docDao, ocrDao, runner, { AppSettings(defaultOcrMode = OcrMode.GEMINI_PRO) })
        val progressEvents = mutableListOf<OcrProgress>()

        val summary = repo.runOcrForDocument(
            documentId = "doc-1",
            skipAlreadyDone = true,
            onProgress = { progressEvents.add(it) }
        ).getOrThrow()

        assertEquals(2, progressEvents.size)
        assertEquals("Trang 2", progressEvents[0].pageLabel)
        assertEquals("Trang 3", progressEvents[1].pageLabel)
        assertEquals(1, summary.processedPages)
        assertEquals(1, summary.failedPages)
        assertEquals(2, summary.totalPages)
        assertEquals(1, summary.totalParagraphs)
        assertEquals(2, summary.totalSentences)
        assertEquals("Bad page", summary.firstErrorMessage)
    }

    @Test
    fun updateParagraphTextClearsTranslationResplitsSentencesAndRejectsBlank() = runTest {
        val docDao = InMemoryDocumentDao()
        val ocrDao = InMemoryOcrDao(docDao)
        docDao.upsertPage(createTempPage("doc-1", "p1", 0))
        ocrDao.upsertParagraphs(
            listOf(
                ParagraphEntity(
                    id = "para-1",
                    pageId = "p1",
                    orderIndex = 0,
                    text = "Old text.",
                    translatedText = "Văn bản cũ."
                )
            )
        )
        ocrDao.upsertSentences(
            listOf(SentenceEntity("s-old", "para-1", 0, "Old text."))
        )

        val repo = OcrRepository(
            documentDao = docDao,
            ocrDao = ocrDao,
            ocrRunner = object : OcrRunner {
                override suspend fun recognize(imageFile: File, mode: OcrMode): Result<OcrPageResult> =
                    error("Not used")
            },
            settingsProvider = { AppSettings() }
        )

        assertTrue(repo.updateParagraphText("para-1", "   \n  ").isFailure)

        val updated = repo.updateParagraphText(
            "para-1",
            "Mr. Lee arrived\nearly.  \"Ready?\"   he asked."
        ).getOrThrow()

        assertEquals("Mr. Lee arrived early. \"Ready?\" he asked.", updated.paragraph.text)
        assertNull(updated.paragraph.translatedText)
        assertEquals(
            listOf("Mr. Lee arrived early.", "\"Ready?\" he asked."),
            updated.sentences.map { it.text }
        )

        val storedSentences = ocrDao.getSentencesForParagraph("para-1")
        assertEquals(2, storedSentences.size)
        assertEquals("Mr. Lee arrived early.", storedSentences[0].text)
    }

    @Test
    fun enqueueBackgroundOcrDeduplicatesAndBlocksDuplicateManualRuns() = runTest {
        val docDao = InMemoryDocumentDao()
        val ocrDao = InMemoryOcrDao(docDao)
        docDao.upsertPages(
            listOf(
                createTempPage("doc-1", "p1", 0),
                createTempPage("doc-1", "p2", 1)
            )
        )

        val gate = CompletableDeferred<Unit>()
        var recognizeCalls = 0
        val runner = object : OcrRunner {
            override suspend fun recognize(imageFile: File, mode: OcrMode): Result<OcrPageResult> {
                recognizeCalls++
                gate.await()
                return Result.success(
                    OcrPageResult(
                        source = OcrSource.MLKIT,
                        blocks = listOf(OcrBlock("Auto OCR text on ${imageFile.name}.")),
                        imageWidth = 500,
                        imageHeight = 700
                    )
                )
            }
        }

        val repo = OcrRepository(
            documentDao = docDao,
            ocrDao = ocrDao,
            ocrRunner = runner,
            settingsProvider = { AppSettings(defaultOcrMode = OcrMode.MLKIT_OFFLINE) },
            backgroundScope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        )

        assertTrue(repo.enqueueBackgroundOcr("doc-1", OcrMode.MLKIT_OFFLINE))
        // Gọi lần 2 trên cùng documentId -> phải trả false, không chạy trùng
        assertTrue(!repo.enqueueBackgroundOcr("doc-1", OcrMode.MLKIT_OFFLINE))
        assertTrue(repo.isDocumentOcrRunning("doc-1"))
        assertTrue(repo.activeDocumentOcr.value.containsKey("doc-1"))

        // Gọi OCR toàn bộ thủ công khi nền đang chạy -> từ chối với OcrAlreadyRunningException
        val manualDocAttempt = repo.runOcrForDocument("doc-1", OcrMode.GEMINI_PRO)
        assertTrue(manualDocAttempt.exceptionOrNull() is OcrAlreadyRunningException)

        // Mở khóa cho job nền hoàn tất
        gate.complete(Unit)
        val deadline = System.currentTimeMillis() + 5_000L
        while ((repo.isDocumentOcrRunning("doc-1") || repo.activeDocumentOcr.value.isNotEmpty()) &&
            System.currentTimeMillis() < deadline
        ) {
            kotlinx.coroutines.delay(20)
        }

        assertTrue(!repo.isDocumentOcrRunning("doc-1"))
        assertTrue(repo.activeDocumentOcr.value.isEmpty())
        assertEquals(2, recognizeCalls)
        assertEquals(OcrStatus.DONE, docDao.getPageById("p1")?.ocrStatus)
        assertEquals(OcrStatus.DONE, docDao.getPageById("p2")?.ocrStatus)

        // Kiểm tra tìm kiếm toàn văn qua repository
        val hits = repo.searchContent("auto ocr")
        assertEquals(2, hits.size)
        assertEquals(0, hits[0].pageIndex)
        assertEquals(1, hits[1].pageIndex)
    }

    @Test
    fun runOcrForPagePreventsConcurrentRunOnSamePage() = runTest {
        val docDao = InMemoryDocumentDao()
        val ocrDao = InMemoryOcrDao(docDao)
        docDao.upsertPage(createTempPage("doc-1", "p1", 0))

        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val runner = object : OcrRunner {
            override suspend fun recognize(imageFile: File, mode: OcrMode): Result<OcrPageResult> {
                entered.complete(Unit)
                gate.await()
                return Result.success(
                    OcrPageResult(
                        source = OcrSource.MLKIT,
                        blocks = listOf(OcrBlock("Done.")),
                        imageWidth = 400,
                        imageHeight = 600
                    )
                )
            }
        }
        val repo = OcrRepository(docDao, ocrDao, runner, { AppSettings() })

        val firstJob = async { repo.runOcrForPage("p1") }
        entered.await()
        val duplicateAttempt = repo.runOcrForPage("p1")
        assertTrue(duplicateAttempt.exceptionOrNull() is OcrAlreadyRunningException)
        gate.complete(Unit)
        assertTrue(firstJob.await().isSuccess)
    }

    @Test
    fun searchContentMatchesVietnameseAccentedUnaccentedAndFiltersFolderInSql() = runTest {
        val docDao = InMemoryDocumentDao()
        val ocrDao = InMemoryOcrDao(docDao)
        docDao.upsertDocument(
            DocumentEntity(
                id = "d-work",
                title = "Công văn 125",
                pdfPath = "/tmp/a.pdf",
                coverImagePath = "/tmp/a.jpg",
                pageCount = 1,
                sourceType = "SCAN",
                folderName = "Công việc",
                createdAt = 100L,
                updatedAt = 100L
            )
        )
        docDao.upsertDocument(
            DocumentEntity(
                id = "d-none",
                title = "Ghi chú lẻ",
                pdfPath = "/tmp/b.pdf",
                coverImagePath = "/tmp/b.jpg",
                pageCount = 1,
                sourceType = "SCAN",
                folderName = "",
                createdAt = 100L,
                updatedAt = 100L
            )
        )
        docDao.upsertPage(createTempPage("d-work", "pw1", 0))
        docDao.upsertPage(createTempPage("d-none", "pn1", 0))

        ocrDao.upsertParagraphsWithFts(
            listOf(
                ParagraphEntity("pw-p1", "pw1", 0, "Ban hành QUYẾT ĐỊNH phê duyệt dự án nâng cấp."),
                ParagraphEntity("pn-p1", "pn1", 0, "Ghi chú về quyết định chi tiêu nội bộ.")
            )
        )
        val repo = OcrRepository(
            documentDao = docDao,
            ocrDao = ocrDao,
            ocrRunner = object : OcrRunner {
                override suspend fun recognize(imageFile: File, mode: OcrMode): Result<OcrPageResult> =
                    error("not used")
            },
            settingsProvider = { AppSettings() }
        )

        val allHits = repo.searchContent("quyet dinh")
        assertEquals(2, allHits.size)

        val workOnly = repo.searchContent("quyết định", selectedFolder = "Công việc")
        assertEquals(listOf("d-work"), workOnly.map { it.documentId })

        val uncategorizedOnly = repo.searchContent(
            rawQuery = "quyet dinh",
            selectedFolder = com.smartscan.reader.ui.library.FOLDER_FILTER_UNCATEGORIZED
        )
        assertEquals(listOf("d-none"), uncategorizedOnly.map { it.documentId })
    }

    @Test
    fun runOcrPersistsLineLevelBboxesInLinesJsonAndManualEditClearsStaleLineBoxes() = runTest {
        val docDao = InMemoryDocumentDao()
        val ocrDao = InMemoryOcrDao(docDao)
        val page = createTempPage("doc-lines", "pg-lines", 0)
        docDao.upsertPage(page)

        val line1 = com.smartscan.reader.domain.ocr.OcrLine(
            text = "First exact line.",
            bbox = NormalizedRect(0.10f, 0.15f, 0.85f, 0.18f)
        )
        val line2 = com.smartscan.reader.domain.ocr.OcrLine(
            text = "Second exact line.",
            bbox = NormalizedRect(0.10f, 0.19f, 0.72f, 0.22f)
        )
        val runner = object : OcrRunner {
            override suspend fun recognize(imageFile: File, mode: OcrMode): Result<OcrPageResult> {
                return Result.success(
                    OcrPageResult(
                        source = "MLKIT",
                        blocks = listOf(
                            OcrBlock(
                                text = "First exact line.\nSecond exact line.",
                                bbox = NormalizedRect(0.10f, 0.15f, 0.85f, 0.22f),
                                lines = listOf(line1, line2)
                            )
                        ),
                        imageWidth = 1000,
                        imageHeight = 1400
                    )
                )
            }
        }
        val repo = OcrRepository(docDao, ocrDao, runner, { AppSettings() })
        val content = repo.runOcrForPage(page.id).getOrThrow()
        val savedPara = content.paragraphs.single().paragraph
        val decodedLines = com.smartscan.reader.domain.ocr.OcrLinesCodec.decode(savedPara.linesJson)
        assertEquals(2, decodedLines.size)
        assertEquals("First exact line.", decodedLines[0].text)
        assertEquals("Second exact line.", decodedLines[1].text)
        assertEquals(0.19f, decodedLines[1].bbox.top, 0.001f)

        // Khi người dùng sửa tay văn bản của khổ, linesJson cũ phải tự xóa về "" để Searchable PDF wrap mượt chữ mới
        val edited = repo.updateParagraphText(savedPara.id, "Manually edited paragraph text.").getOrThrow()
        assertEquals("", edited.paragraph.linesJson)
        assertEquals("", ocrDao.getParagraphById(savedPara.id)?.linesJson)
    }
}
