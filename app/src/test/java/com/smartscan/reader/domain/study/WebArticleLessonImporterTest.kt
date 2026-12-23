package com.smartscan.reader.domain.study

import com.smartscan.reader.data.local.dao.DocumentDao
import com.smartscan.reader.data.local.dao.DocumentOcrTextRow
import com.smartscan.reader.data.local.dao.DocumentPageStatsRow
import com.smartscan.reader.data.local.dao.OcrDao
import com.smartscan.reader.data.local.dao.OcrSearchTrigger
import com.smartscan.reader.data.local.dao.ParagraphSearchRow
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.ParagraphFtsEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.domain.scanner.PdfBuilder
import com.smartscan.reader.domain.scanner.PdfWriterBackend
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets

class WebArticleLessonImporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class SimpleDocDao : DocumentDao {
        val docs = mutableListOf<DocumentEntity>()
        override fun observeAllDocuments(): Flow<List<DocumentEntity>> = flowOf(docs)
        override suspend fun getAllDocuments(): List<DocumentEntity> = docs
        override fun observeTrashedDocuments(): Flow<List<DocumentEntity>> = flowOf(emptyList())
        override suspend fun getTrashedDocuments(): List<DocumentEntity> = emptyList()
        override fun observeTrashedCount(): Flow<Int> = flowOf(0)
        override suspend fun getExpiredTrashedDocuments(cutoffMillis: Long): List<DocumentEntity> = emptyList()
        override fun observeDocument(documentId: String): Flow<DocumentEntity?> = flowOf(docs.firstOrNull { it.id == documentId })
        override suspend fun getDocumentById(documentId: String): DocumentEntity? = docs.firstOrNull { it.id == documentId }
        override suspend fun count(): Int = docs.size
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
        override suspend fun deleteDocumentById(documentId: String) = Unit
        override fun observePages(documentId: String): Flow<List<PageEntity>> = flowOf(emptyList())
        override suspend fun getPagesByDocument(documentId: String): List<PageEntity> = emptyList()
        override suspend fun getPageById(pageId: String): PageEntity? = null
        override suspend fun upsertPage(page: PageEntity) = Unit
        override suspend fun upsertPages(pages: List<PageEntity>) = Unit
        override suspend fun deletePageById(pageId: String) = Unit
        override suspend fun updatePageIndex(pageId: String, pageIndex: Int) = Unit
        override suspend fun decrementPageIndicesAfter(documentId: String, deletedIndex: Int) = Unit
        override suspend fun shiftPageIndicesFrom(documentId: String, fromIndex: Int, shiftBy: Int) = Unit
        override suspend fun updatePageImageAndFilter(pageId: String, imagePath: String, originalImagePath: String, filterType: String, rotationDegrees: Int, width: Int, height: Int) = Unit
        override suspend fun updatePageRenderState(pageId: String, imagePath: String, originalImagePath: String, filterType: String, rotationDegrees: Int, width: Int, height: Int, annotationsJson: String, adjustmentsJson: String) = Unit
        override suspend fun updatePageQuality(pageId: String, qualityScore: Int, qualityIssues: String) = Unit
        override suspend fun replacePageImageAndQuality(pageId: String, imagePath: String, originalImagePath: String, filterType: String, rotationDegrees: Int, width: Int, height: Int, qualityScore: Int, qualityIssues: String, ocrStatus: String, ocrSource: String, annotationsJson: String, adjustmentsJson: String) = Unit
    }

    private class SimpleOcrDao : OcrDao {
        val paragraphs = mutableListOf<ParagraphEntity>()
        override fun observeParagraphs(pageId: String): Flow<List<ParagraphEntity>> = flowOf(emptyList())
        override suspend fun getParagraphsForPage(pageId: String): List<ParagraphEntity> = emptyList()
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
        override suspend fun upsertSentences(sentences: List<SentenceEntity>) = Unit
        override suspend fun deleteSentencesForParagraph(paragraphId: String) = Unit
        override suspend fun updateSentenceTranslation(sentenceId: String, translatedText: String?) = Unit
        override suspend fun updateSentenceExplanation(sentenceId: String, explanationJson: String?) = Unit
        override suspend fun updatePageOcrStatus(pageId: String, status: String, source: String) = Unit
        override fun observeDocumentLeadParagraphs(): Flow<List<DocumentOcrTextRow>> = flowOf(emptyList())
        override fun observeDocumentPageStats(): Flow<List<DocumentPageStatsRow>> = flowOf(emptyList())
        override fun observeOcrSearchTrigger(): Flow<OcrSearchTrigger> = flowOf(OcrSearchTrigger(0, 0, 0))
        override suspend fun searchParagraphsFts(ftsQuery: String, selectedFolder: String?, uncategorizedSentinel: String, limit: Int): List<ParagraphSearchRow> = emptyList()
        override suspend fun searchParagraphs(escapedQuery: String, selectedFolder: String?, uncategorizedSentinel: String, limit: Int): List<ParagraphSearchRow> = emptyList()
    }

    @Test
    fun validateArticleUrl_acceptsHttpsAndRejectsUnsafeSchemesOrLocalhost() {
        assertEquals("https://example.com/news", HtmlArticleExtractor.validateArticleUrl("example.com/news").getOrThrow())
        assertEquals("https://bbc.com/story", HtmlArticleExtractor.validateArticleUrl("https://bbc.com/story").getOrThrow())
        assertTrue(HtmlArticleExtractor.validateArticleUrl("file:///etc/passwd").isFailure)
        assertTrue(HtmlArticleExtractor.validateArticleUrl("javascript:alert(1)").isFailure)
        assertTrue(HtmlArticleExtractor.validateArticleUrl("http://localhost:8080/admin").isFailure)
        assertTrue(HtmlArticleExtractor.validateArticleUrl("http://127.0.0.1/secret").isFailure)
    }

    @Test
    fun extract_prefersArticleTag_stripsScriptsAndNav_andDecodesEntities() {
        val html = """
            <html>
              <head>
                <meta property="og:title" content="Reading Habits &amp; Focus | Daily News" />
                <script>var secret = "ignore me";</script>
              </head>
              <body>
                <nav><p>Home Menu Subscribe Login</p></nav>
                <article>
                  <h1>Reading Habits &amp; Focus</h1>
                  <p>Dr. Sarah Jenkins explains why reading every day strengthens comprehension &mdash; even for 20 minutes.</p>
                  <p>It builds &#8220;deep focus&#8221; and long-term vocabulary naturally.</p>
                </article>
                <footer><p>Copyright 2026 All rights reserved.</p></footer>
              </body>
            </html>
        """.trimIndent()

        val extracted = HtmlArticleExtractor.extract(html, "https://example.com/reading").getOrThrow()
        assertEquals("Reading Habits & Focus", extracted.title)
        assertTrue(extracted.content.contains("Sarah Jenkins"))
        assertTrue(extracted.content.contains("deep focus"))
        assertFalse(extracted.content.contains("ignore me"))
        assertFalse(extracted.content.contains("Copyright 2026"))
        assertFalse(extracted.content.contains("Home Menu"))
    }

    @Test
    fun importFromUrl_fetchesHtmlAndCreatesLessonInEnglishFolder() = runTest {
        val docDao = SimpleDocDao()
        val ocrDao = SimpleOcrDao()
        val html = """
            <html>
              <head><title>Deep Work Tips | Study Blog</title></head>
              <body>
                <main>
                  <p>Consistent morning reading creates calm attention before notifications arrive.</p>
                  <p>Keep a notebook nearby and save useful phrases for later flashcard review.</p>
                </main>
              </body>
            </html>
        """.trimIndent()

        val fakeClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            })
            .build()

        val textImporter = EnglishTextLessonImporter(
            documentDao = docDao,
            ocrDao = ocrDao,
            documentsRootDir = tempFolder.newFolder("url_docs"),
            pdfBuilder = PdfBuilder(object : PdfWriterBackend {
                override fun writePdf(imageFiles: List<File>, outputTempFile: File, marginPt: Float): Int {
                    outputTempFile.writeText("%PDF-1.4\n", StandardCharsets.US_ASCII)
                    return imageFiles.size
                }
            }),
            pageRenderer = object : LessonPageRenderer {
                override fun renderPage(lessonTitle: String, page: PlannedLessonPage, totalPages: Int): RenderedLessonPage {
                    val paras = page.paragraphs.mapIndexed { idx, text ->
                        RenderedLessonParagraph(idx, text, 0.08f, 0.15f + idx * 0.1f, 0.92f, 0.23f + idx * 0.1f)
                    }
                    return RenderedLessonPage(page.pageIndex, 1240, 1754, byteArrayOf(1, 2, 3, 4), paras)
                }
            }
        )

        val importer = WebArticleLessonImporter(textImporter, fakeClient)
        val doc = importer.importFromUrl("https://example.com/deep-work").getOrThrow()

        assertEquals("Deep Work Tips", doc.title)
        assertEquals(TextLessonPlanner.DEFAULT_ENGLISH_FOLDER, doc.folderName)
        assertEquals(1, docDao.docs.size)
        assertEquals(2, ocrDao.paragraphs.size)
    }
}
