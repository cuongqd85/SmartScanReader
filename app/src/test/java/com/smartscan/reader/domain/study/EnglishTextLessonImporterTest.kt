package com.smartscan.reader.domain.study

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
import com.smartscan.reader.domain.scanner.PdfBuilder
import com.smartscan.reader.domain.scanner.PdfWriterBackend
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.StandardCharsets

class EnglishTextLessonImporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeDocumentDao : DocumentDao {
        val docs = mutableListOf<DocumentEntity>()
        val pages = mutableListOf<PageEntity>()

        override fun observeAllDocuments(): Flow<List<DocumentEntity>> = flowOf(docs.filter { it.deletedAt == null })
        override suspend fun getAllDocuments(): List<DocumentEntity> = docs.filter { it.deletedAt == null }
        override fun observeTrashedDocuments(): Flow<List<DocumentEntity>> = flowOf(docs.filter { it.deletedAt != null })
        override suspend fun getTrashedDocuments(): List<DocumentEntity> = docs.filter { it.deletedAt != null }
        override fun observeTrashedCount(): Flow<Int> = flowOf(docs.count { it.deletedAt != null })
        override suspend fun getExpiredTrashedDocuments(cutoffMillis: Long): List<DocumentEntity> =
            docs.filter { it.deletedAt != null && it.deletedAt <= cutoffMillis }
        override fun observeDocument(documentId: String): Flow<DocumentEntity?> =
            flowOf(docs.firstOrNull { it.id == documentId })
        override suspend fun getDocumentById(documentId: String): DocumentEntity? =
            docs.firstOrNull { it.id == documentId }
        override suspend fun count(): Int = docs.count { it.deletedAt == null }
        override fun observeFolders(): Flow<List<String>> = flowOf(emptyList())
        override suspend fun markDocumentDeleted(documentId: String, deletedAt: Long) = Unit
        override suspend fun restoreDocument(documentId: String, updatedAt: Long) = Unit
        override suspend fun upsertDocument(document: DocumentEntity) {
            docs.removeAll { it.id == document.id }
            docs.add(document)
        }
        override suspend fun updateDocumentTitle(documentId: String, title: String, updatedAt: Long) = Unit
        override suspend fun updateDocumentFolder(documentId: String, folderName: String, updatedAt: Long) = Unit
        override suspend fun updateDocumentAiMetadata(documentId: String, docCategory: String, aiSummary: String, updatedAt: Long) = Unit
        override suspend fun updateDocumentCloudSync(documentId: String, cloudSyncStatus: String, cloudRemotePath: String, updatedAt: Long) = Unit
        override suspend fun updateDocumentMeta(documentId: String, pdfPath: String, coverImagePath: String, pageCount: Int, updatedAt: Long) = Unit
        override suspend fun deleteDocumentById(documentId: String) {
            docs.removeAll { it.id == documentId }
        }
        override fun observePages(documentId: String): Flow<List<PageEntity>> = flowOf(emptyList())
        override suspend fun getPagesByDocument(documentId: String): List<PageEntity> =
            pages.filter { it.documentId == documentId }.sortedBy { it.pageIndex }
        override suspend fun getPageById(pageId: String): PageEntity? = pages.firstOrNull { it.id == pageId }
        override suspend fun upsertPage(page: PageEntity) {
            pages.removeAll { it.id == page.id }
            pages.add(page)
        }
        override suspend fun upsertPages(pages: List<PageEntity>) {
            pages.forEach { upsertPage(it) }
        }
        override suspend fun deletePageById(pageId: String) = Unit
        override suspend fun updatePageIndex(pageId: String, pageIndex: Int) = Unit
        override suspend fun decrementPageIndicesAfter(documentId: String, deletedIndex: Int) = Unit
        override suspend fun shiftPageIndicesFrom(documentId: String, fromIndex: Int, shiftBy: Int) = Unit
        override suspend fun updatePageImageAndFilter(pageId: String, imagePath: String, originalImagePath: String, filterType: String, rotationDegrees: Int, width: Int, height: Int) = Unit
        override suspend fun updatePageRenderState(pageId: String, imagePath: String, originalImagePath: String, filterType: String, rotationDegrees: Int, width: Int, height: Int, annotationsJson: String, adjustmentsJson: String) = Unit
        override suspend fun updatePageQuality(pageId: String, qualityScore: Int, qualityIssues: String) = Unit
        override suspend fun replacePageImageAndQuality(pageId: String, imagePath: String, originalImagePath: String, filterType: String, rotationDegrees: Int, width: Int, height: Int, qualityScore: Int, qualityIssues: String, ocrStatus: String, ocrSource: String, annotationsJson: String, adjustmentsJson: String) = Unit
    }

    private class FakeOcrDao : OcrDao {
        val paragraphs = mutableListOf<ParagraphEntity>()
        val sentences = mutableListOf<SentenceEntity>()

        override fun observeParagraphs(pageId: String): Flow<List<ParagraphEntity>> = flowOf(emptyList())
        override suspend fun getParagraphsForPage(pageId: String): List<ParagraphEntity> =
            paragraphs.filter { it.pageId == pageId }
        override suspend fun getParagraphsForDocument(documentId: String): List<ParagraphEntity> = emptyList()
        override suspend fun getParagraphById(paragraphId: String): ParagraphEntity? = null
        override suspend fun upsertParagraphs(paragraphs: List<ParagraphEntity>) {
            this.paragraphs.addAll(paragraphs)
        }
        override suspend fun insertParagraphFts(entries: List<ParagraphFtsEntity>) = Unit
        override suspend fun deleteParagraphFts(paragraphId: String) = Unit
        override suspend fun deleteParagraphFtsByIds(paragraphIds: List<String>) = Unit
        override suspend fun deleteParagraphsForPage(pageId: String) = Unit
        override suspend fun updateParagraphText(paragraphId: String, text: String) = Unit
        override suspend fun updateParagraphTextAndClearTranslation(paragraphId: String, text: String) = Unit
        override suspend fun updateParagraphTranslation(paragraphId: String, translatedText: String?) = Unit
        override fun observeSentences(paragraphId: String): Flow<List<SentenceEntity>> = flowOf(emptyList())
        override fun observeSentencesForPage(pageId: String): Flow<List<SentenceEntity>> = flowOf(emptyList())
        override suspend fun getSentencesForPage(pageId: String): List<SentenceEntity> = emptyList()
        override suspend fun getSentencesForDocument(documentId: String): List<SentenceEntity> = emptyList()
        override suspend fun getSentencesForParagraph(paragraphId: String): List<SentenceEntity> = emptyList()
        override suspend fun upsertSentences(sentences: List<SentenceEntity>) {
            this.sentences.addAll(sentences)
        }
        override suspend fun deleteSentencesForParagraph(paragraphId: String) = Unit
        override suspend fun updateSentenceTranslation(sentenceId: String, translatedText: String?) = Unit
        override suspend fun updateSentenceExplanation(sentenceId: String, explanationJson: String?) = Unit
        override suspend fun updatePageOcrStatus(pageId: String, status: String, source: String) = Unit
        override fun observeDocumentLeadParagraphs(): Flow<List<DocumentOcrTextRow>> = flowOf(emptyList())
        override fun observeDocumentPageStats(): Flow<List<DocumentPageStatsRow>> = flowOf(emptyList())
        override fun observeOcrSearchTrigger(): Flow<OcrSearchTrigger> = flowOf(OcrSearchTrigger(0, 0, 0))
        override suspend fun searchParagraphsFts(
            ftsQuery: String,
            selectedFolder: String?,
            uncategorizedSentinel: String,
            limit: Int
        ): List<ParagraphSearchRow> = emptyList()
        override suspend fun searchParagraphs(
            escapedQuery: String,
            selectedFolder: String?,
            uncategorizedSentinel: String,
            limit: Int
        ): List<ParagraphSearchRow> = emptyList()
    }

    private val fakeRenderer = object : LessonPageRenderer {
        override fun renderPage(
            lessonTitle: String,
            page: PlannedLessonPage,
            totalPages: Int
        ): RenderedLessonPage {
            val paras = page.paragraphs.mapIndexed { idx, text ->
                val top = 0.15f + idx * 0.12f
                RenderedLessonParagraph(
                    orderIndex = idx,
                    text = text,
                    bboxLeft = 0.08f,
                    bboxTop = top.coerceAtMost(0.85f),
                    bboxRight = 0.92f,
                    bboxBottom = (top + 0.1f).coerceAtMost(0.95f)
                )
            }
            return RenderedLessonPage(
                pageIndex = page.pageIndex,
                width = 1240,
                height = 1754,
                jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()),
                paragraphs = paras
            )
        }
    }

    private val fakePdfBuilder = PdfBuilder(
        backend = object : PdfWriterBackend {
            override fun writePdf(imageFiles: List<File>, outputTempFile: File, marginPt: Float): Int {
                outputTempFile.writeText("%PDF-1.4\nPAGES=${imageFiles.size}\n", StandardCharsets.US_ASCII)
                return imageFiles.size
            }
        }
    )

    @Test
    fun isSupportedTextFileName_acceptsTxtMdMarkdownAndRejectsOthers() {
        assertTrue(TextLessonPlanner.isSupportedTextFileName("lesson.txt"))
        assertTrue(TextLessonPlanner.isSupportedTextFileName("CHAPTER_01.MD"))
        assertTrue(TextLessonPlanner.isSupportedTextFileName("notes.markdown"))
        assertFalse(TextLessonPlanner.isSupportedTextFileName("book.pdf"))
        assertFalse(TextLessonPlanner.isSupportedTextFileName("photo.jpg"))
        assertFalse(TextLessonPlanner.isSupportedTextFileName(null))
    }

    @Test
    fun planLesson_rejectsEmptyOrWhitespaceInput() {
        assertTrue(TextLessonPlanner.planLesson("").isFailure)
        assertTrue(TextLessonPlanner.planLesson("   \n\t\r\n  ").isFailure)
        assertTrue(TextLessonPlanner.planLesson("\uFEFF   ---   ").isFailure)
    }

    @Test
    fun planLesson_autoGeneratesTitleFromFileNameOrFirstSentence_andStripsMarkdown() {
        val fromFile = TextLessonPlanner.planLesson(
            rawContent = "\uFEFF# Welcome\n\nReading daily builds strong habits. Mr. Cole agrees!",
            explicitTitle = "   ",
            sourceFileName = "Daily_Reading_Guide.md"
        ).getOrThrow()
        assertEquals("Daily Reading Guide", fromFile.title)
        assertEquals(TextLessonPlanner.DEFAULT_ENGLISH_FOLDER, fromFile.folderName)
        assertEquals("Welcome", fromFile.pages.first().paragraphs.first())

        val fromSentence = TextLessonPlanner.planLesson(
            rawContent = "**Consistent practice** pays off over time. Keep learning every single day.",
            explicitTitle = "",
            sourceFileName = null
        ).getOrThrow()
        assertEquals("Consistent practice pays off over time", fromSentence.title)
    }

    @Test
    fun planLesson_paginatesLongTextAndSplitsOversizedParagraphBySentences() {
        val sentenceA = "Dr. Sarah Jenkins explains that reading English articles daily improves comprehension and vocabulary steadily."
        val longParagraph = List(30) { sentenceA }.joinToString(" ")
        val planned = TextLessonPlanner.planLesson(
            rawContent = longParagraph,
            explicitTitle = "Long Essay",
            maxCharsPerPage = 1000
        ).getOrThrow()

        assertTrue("Expected >= 3 pages, got ${planned.pages.size}", planned.pages.size >= 3)
        planned.pages.forEachIndexed { idx, page ->
            assertEquals(idx, page.pageIndex)
            val totalLen = page.paragraphs.sumOf { it.length }
            assertTrue("Page $idx exceeded maxCharsPerPage: $totalLen", totalLen <= 1050)
        }
    }

    @Test
    fun importFromStream_stripsUtf8Bom_writesPageFilesPdfAndRoomEntitiesWithoutOcr() = runTest {
        val docDao = FakeDocumentDao()
        val ocrDao = FakeOcrDao()
        var seq = 0
        val importer = EnglishTextLessonImporter(
            documentDao = docDao,
            ocrDao = ocrDao,
            documentsRootDir = tempFolder.newFolder("docs"),
            pdfBuilder = fakePdfBuilder,
            pageRenderer = fakeRenderer,
            clock = { 1_766_275_200_000L },
            idGenerator = { "id_${++seq}" }
        )

        val content = "\uFEFF# Morning Routine\n\n" +
            "Mr. Daniel Cole wakes up at 6.30 every morning. He reads for 20 minutes.\n\n" +
            "According to the U.S. study, small habits compound over time."

        val doc = importer.importFromStream(
            inputStream = ByteArrayInputStream(content.toByteArray(StandardCharsets.UTF_8)),
            sourceFileName = "morning_routine.md"
        ).getOrThrow()

        assertEquals("morning routine", doc.title)
        assertEquals(EnglishTextLessonImporter.DEFAULT_ENGLISH_FOLDER, doc.folderName)
        assertEquals(1, doc.pageCount)
        assertTrue(File(doc.pdfPath).exists())
        assertTrue(File(doc.coverImagePath).name == "page_001.jpg")
        assertTrue(File(doc.coverImagePath).exists())

        val page = docDao.pages.single()
        assertEquals(OcrStatus.DONE, page.ocrStatus)
        assertEquals(OcrSource.TEXT_IMPORT, page.ocrSource)

        assertEquals(3, ocrDao.paragraphs.size)
        ocrDao.paragraphs.forEach { p ->
            assertTrue(p.bboxLeft in 0f..1f && p.bboxRight > p.bboxLeft)
            assertTrue(p.bboxTop in 0f..1f && p.bboxBottom > p.bboxTop)
        }
        // "Mr. Daniel Cole wakes up at 6.30 every morning." + "He reads for 20 minutes." + 1 + 1 = 4 sentences
        assertEquals(4, ocrDao.sentences.size)
    }

    @Test
    fun importFromStream_rejectsUnsupportedExtensionAndAlwaysClosesStream() = runTest {
        val importer = EnglishTextLessonImporter(
            documentDao = FakeDocumentDao(),
            ocrDao = FakeOcrDao(),
            documentsRootDir = tempFolder.newFolder("docs2"),
            pdfBuilder = fakePdfBuilder,
            pageRenderer = fakeRenderer
        )
        var closed = false
        val trackedStream = object : ByteArrayInputStream("hello".toByteArray()) {
            override fun close() {
                closed = true
                super.close()
            }
        }
        val res = importer.importFromStream(
            inputStream = trackedStream,
            sourceFileName = "notes.pdf"
        )
        assertTrue(res.isFailure)
        assertTrue("InputStream must always be closed even on validation error", closed)
    }

    @Test
    fun planLesson_paginatesManyShortPoemOrDialogueLinesByEstimatedHeight() {
        val shortLines = (1..36).joinToString("\n\n") { "Line $it: Hello there!" }
        val planned = TextLessonPlanner.planLesson(
            rawContent = shortLines,
            explicitTitle = "Short Dialogue"
        ).getOrThrow()

        assertTrue(
            "36 short spaced paragraphs (~66 height units) must split across >= 2 pages, got ${planned.pages.size}",
            planned.pages.size >= 2
        )
        assertEquals(36, planned.pages.sumOf { it.paragraphs.size })
    }

    @Test
    fun importFromText_rollsBackAtomicallyWithoutGhostDocumentWhenTransactionFails() = runTest {
        val docDao = FakeDocumentDao()
        val ocrDao = FakeOcrDao()
        val docsDir = tempFolder.newFolder("docs_tx")
        val importer = EnglishTextLessonImporter(
            documentDao = docDao,
            ocrDao = ocrDao,
            documentsRootDir = docsDir,
            pdfBuilder = fakePdfBuilder,
            pageRenderer = fakeRenderer,
            runInTransaction = { block ->
                val docSnap = docDao.docs.toList()
                val pageSnap = docDao.pages.toList()
                try {
                    block()
                    throw IllegalStateException("Simulated SQLite write failure")
                } catch (e: Throwable) {
                    docDao.docs.clear()
                    docDao.docs.addAll(docSnap)
                    docDao.pages.clear()
                    docDao.pages.addAll(pageSnap)
                    throw e
                }
            }
        )

        val result = importer.importFromText(
            rawContent = "Short lesson sentence for transaction test.",
            explicitTitle = "Atomic Lesson"
        )
        assertTrue(result.isFailure)
        assertTrue("Ghost document must not remain after rollback", docDao.docs.isEmpty())
        assertTrue("Rendered document directory must be cleaned up", docsDir.listFiles().isNullOrEmpty())
    }
}
