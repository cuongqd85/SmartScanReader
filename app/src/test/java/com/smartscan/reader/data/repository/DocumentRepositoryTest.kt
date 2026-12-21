package com.smartscan.reader.data.repository

import com.smartscan.reader.data.local.dao.DocumentDao
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.SourceType
import com.smartscan.reader.domain.scanner.ImageSize
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PdfBuilder
import com.smartscan.reader.domain.scanner.PdfWriterBackend
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class DocumentRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeDocumentDao : DocumentDao {
        private val documentsFlow = MutableStateFlow<List<DocumentEntity>>(emptyList())
        private val pagesFlow = MutableStateFlow<List<PageEntity>>(emptyList())

        override fun observeAllDocuments(): Flow<List<DocumentEntity>> =
            documentsFlow.map { list -> list.sortedByDescending { it.updatedAt } }

        override fun observeDocument(documentId: String): Flow<DocumentEntity?> =
            documentsFlow.map { list -> list.firstOrNull { it.id == documentId } }

        override suspend fun getDocumentById(documentId: String): DocumentEntity? =
            documentsFlow.value.firstOrNull { it.id == documentId }

        override fun observeFolders(): Flow<List<String>> =
            documentsFlow.map { list ->
                list.map { it.folderName }.filter { it.isNotEmpty() }.distinct().sorted()
            }

        override suspend fun upsertDocument(document: DocumentEntity) {
            documentsFlow.value = documentsFlow.value.filterNot { it.id == document.id } + document
        }

        override suspend fun updateDocumentTitle(documentId: String, title: String, updatedAt: Long) {
            documentsFlow.value = documentsFlow.value.map {
                if (it.id == documentId) it.copy(title = title, updatedAt = updatedAt) else it
            }
        }

        override suspend fun updateDocumentFolder(documentId: String, folderName: String, updatedAt: Long) {
            documentsFlow.value = documentsFlow.value.map {
                if (it.id == documentId) it.copy(folderName = folderName, updatedAt = updatedAt) else it
            }
        }

        override suspend fun updateDocumentMeta(
            documentId: String,
            pdfPath: String,
            coverImagePath: String,
            pageCount: Int,
            updatedAt: Long
        ) {
            documentsFlow.value = documentsFlow.value.map {
                if (it.id == documentId) {
                    it.copy(
                        pdfPath = pdfPath,
                        coverImagePath = coverImagePath,
                        pageCount = pageCount,
                        updatedAt = updatedAt
                    )
                } else {
                    it
                }
            }
        }

        override suspend fun deleteDocumentById(documentId: String) {
            documentsFlow.value = documentsFlow.value.filterNot { it.id == documentId }
            pagesFlow.value = pagesFlow.value.filterNot { it.documentId == documentId }
        }

        override fun observePages(documentId: String): Flow<List<PageEntity>> =
            pagesFlow.map { list ->
                list.filter { it.documentId == documentId }.sortedBy { it.pageIndex }
            }

        override suspend fun getPagesByDocument(documentId: String): List<PageEntity> =
            pagesFlow.value.filter { it.documentId == documentId }.sortedBy { it.pageIndex }

        override suspend fun getPageById(pageId: String): PageEntity? =
            pagesFlow.value.firstOrNull { it.id == pageId }

        override suspend fun upsertPage(page: PageEntity) {
            pagesFlow.value = pagesFlow.value.filterNot { it.id == page.id } + page
        }

        override suspend fun upsertPages(pages: List<PageEntity>) {
            val ids = pages.map { it.id }.toSet()
            pagesFlow.value = pagesFlow.value.filterNot { it.id in ids } + pages
        }

        override suspend fun deletePageById(pageId: String) {
            pagesFlow.value = pagesFlow.value.filterNot { it.id == pageId }
        }

        override suspend fun updatePageIndex(pageId: String, pageIndex: Int) {
            pagesFlow.value = pagesFlow.value.map {
                if (it.id == pageId) it.copy(pageIndex = pageIndex) else it
            }
        }

        override suspend fun updatePageImageAndFilter(
            pageId: String,
            imagePath: String,
            originalImagePath: String,
            filterType: String,
            rotationDegrees: Int,
            width: Int,
            height: Int
        ) {
            pagesFlow.value = pagesFlow.value.map {
                if (it.id == pageId) {
                    it.copy(
                        imagePath = imagePath,
                        originalImagePath = originalImagePath,
                        filterType = filterType,
                        rotationDegrees = rotationDegrees,
                        imageWidth = width,
                        imageHeight = height
                    )
                } else {
                    it
                }
            }
        }
    }

    private class FakeImageProcessor : PageImageProcessor {
        var lastFilter: PageFilter? = null
        var rotateCalls: Int = 0

        override fun renderFilteredPage(
            originalFile: File,
            outputFile: File,
            filter: PageFilter
        ): ImageSize {
            lastFilter = filter
            outputFile.parentFile?.mkdirs()
            outputFile.writeText("${filter.name}:${originalFile.readText()}")
            return ImageSize(1000, 1400)
        }

        override fun rotateImageFile(
            sourceFile: File,
            destinationFile: File,
            clockwise: Boolean
        ): ImageSize {
            rotateCalls++
            val marker = if (clockwise) "ROT90CW" else "ROT90CCW"
            destinationFile.writeText("${sourceFile.readText()}:$marker")
            return ImageSize(1400, 1000)
        }

        override fun readImageSize(file: File): ImageSize = ImageSize(1000, 1400)
    }

    private fun createRepo(
        dao: DocumentDao = FakeDocumentDao(),
        imageProcessor: PageImageProcessor = FakeImageProcessor(),
        clockSeq: Iterator<Long> = generateSequence(1_000L) { it + 10L }.iterator(),
        idSeq: Iterator<String> = generateSequence(1) { it + 1 }.map { "id-$it" }.iterator(),
        pdfBuildCount: IntArray = intArrayOf(0)
    ): DocumentRepository {
        val pdfBackend = object : PdfWriterBackend {
            override fun writePdf(imageFiles: List<File>, outputTempFile: File, marginPt: Float): Int {
                pdfBuildCount[0]++
                outputTempFile.writeText("PDF_PAGES=${imageFiles.size}")
                return imageFiles.size
            }
        }
        return DocumentRepository(
            documentDao = dao,
            documentsRootDir = tempFolder.newFolder("docs_${System.nanoTime()}"),
            pdfBuilder = PdfBuilder(pdfBackend),
            imageProcessor = imageProcessor,
            clock = { clockSeq.next() },
            idGenerator = { idSeq.next() }
        )
    }

    @Test
    fun saveScannedDocumentPersistsFilesRoomRecordsAndCopiesPdf() = runTest {
        val dao = FakeDocumentDao()
        val pdfBuilds = intArrayOf(0)
        val repo = createRepo(dao = dao, pdfBuildCount = pdfBuilds)

        val progress = mutableListOf<Pair<Int, Int>>()
        val result = repo.saveScannedDocument(
            title = "  Hợp đồng thuê nhà  ",
            pageStreamProviders = listOf(
                { ByteArrayInputStream("img1".toByteArray()) },
                { ByteArrayInputStream("img2".toByteArray()) }
            ),
            pdfStreamProvider = { ByteArrayInputStream("scanner-pdf".toByteArray()) },
            folderName = "Công việc",
            onProgress = { c, t -> progress += c to t }
        )

        assertTrue(result.isSuccess)
        val doc = result.getOrThrow()
        assertEquals("Hợp đồng thuê nhà", doc.title)
        assertEquals("Công việc", doc.folderName)
        assertEquals(SourceType.SCAN, doc.sourceType)
        assertEquals(2, doc.pageCount)
        assertEquals(listOf(1 to 2, 2 to 2), progress)
        assertEquals("scanner-pdf", File(doc.pdfPath).readText())
        assertEquals(0, pdfBuilds[0])
        assertTrue(File(doc.coverImagePath).exists())

        val pages = repo.getPages(doc.id)
        assertEquals(2, pages.size)
        assertTrue(File(pages[0].originalImagePath).exists())
        assertTrue(File(pages[1].originalImagePath).exists())
    }

    @Test
    fun applyFilterAndRotateCreateVersionedDisplayFilesAndRebuildPdf() = runTest {
        val dao = FakeDocumentDao()
        val imgProc = FakeImageProcessor()
        val pdfBuilds = intArrayOf(0)
        val repo = createRepo(dao = dao, imageProcessor = imgProc, pdfBuildCount = pdfBuilds)

        val doc = repo.saveScannedDocument(
            title = "Bài đọc",
            pageStreamProviders = listOf({ ByteArrayInputStream("raw-page".toByteArray()) })
        ).getOrThrow()
        val page = repo.getPages(doc.id).first()
        val initialDisplayPath = page.imagePath

        val filtered = repo.applyPageFilter(page.id, PageFilter.MAGIC_COLOR).getOrThrow()
        assertEquals(PageFilter.MAGIC_COLOR.name, filtered.filterType)
        assertEquals(PageFilter.MAGIC_COLOR, imgProc.lastFilter)
        assertNotEquals(initialDisplayPath, filtered.imagePath)
        assertFalse("Old active display image should be cleaned up", File(initialDisplayPath).exists())
        assertTrue(File(filtered.imagePath).exists())
        assertEquals("raw-page", File(filtered.originalImagePath).readText())
        assertEquals("MAGIC_COLOR:raw-page", File(filtered.imagePath).readText())
        assertEquals(filtered.imagePath, repo.getDocumentById(doc.id)?.coverImagePath)

        val rotated = repo.rotatePage(page.id, clockwise = true).getOrThrow()
        assertEquals(90, rotated.rotationDegrees)
        assertEquals(1, imgProc.rotateCalls)
        assertEquals("raw-page:ROT90CW", File(rotated.originalImagePath).readText())
        assertEquals("MAGIC_COLOR:raw-page:ROT90CW", File(rotated.imagePath).readText())
        assertEquals(3, pdfBuilds[0]) // initial + filter + rotate
    }

    @Test
    fun deletePageReindexesRemainingUpdatesCoverAndBlocksDeletingLastPage() = runTest {
        val dao = FakeDocumentDao()
        val repo = createRepo(dao = dao)

        val doc = repo.saveScannedDocument(
            title = "Tài liệu 2 trang",
            pageStreamProviders = listOf(
                { ByteArrayInputStream("p1".toByteArray()) },
                { ByteArrayInputStream("p2".toByteArray()) }
            )
        ).getOrThrow()
        val pages = repo.getPages(doc.id)
        val firstPage = pages[0]
        val secondPage = pages[1]

        val remaining = repo.deletePage(doc.id, firstPage.id).getOrThrow()
        assertEquals(1, remaining.size)
        assertEquals(0, remaining[0].pageIndex)
        assertEquals(secondPage.id, remaining[0].id)
        assertFalse(File(firstPage.imagePath).exists())
        assertFalse(File(firstPage.originalImagePath).exists())

        val updatedDoc = repo.getDocumentById(doc.id)!!
        assertEquals(1, updatedDoc.pageCount)
        assertEquals(secondPage.imagePath, updatedDoc.coverImagePath)

        val deleteLast = repo.deletePage(doc.id, secondPage.id)
        assertTrue(deleteLast.isFailure)
    }

    @Test
    fun renameMoveFolderAppendPagesAndDeleteDocumentWorkProperly() = runTest {
        val dao = FakeDocumentDao()
        val repo = createRepo(dao = dao)

        val doc = repo.saveScannedDocument(
            title = "Bản nháp",
            pageStreamProviders = listOf({ ByteArrayInputStream("p1".toByteArray()) })
        ).getOrThrow()

        repo.renameDocument(doc.id, "  Giáo trình Anh văn  ").getOrThrow()
        repo.moveDocumentToFolder(doc.id, "Học tập").getOrThrow()
        assertEquals("Giáo trình Anh văn", repo.getDocumentById(doc.id)?.title)
        assertEquals(listOf("Học tập"), repo.observeFolders().first())

        val allPages = repo.appendScannedPages(
            doc.id,
            listOf({ ByteArrayInputStream("p2".toByteArray()) })
        ).getOrThrow()
        assertEquals(2, allPages.size)
        assertEquals(1, allPages[1].pageIndex)
        assertEquals(2, repo.getDocumentById(doc.id)?.pageCount)

        val stats = repo.getStorageStats()
        assertEquals(1, stats.documentCount)
        assertTrue(stats.totalBytes > 0L)

        repo.deleteDocument(doc.id).getOrThrow()
        assertNull(repo.getDocumentById(doc.id))
        assertFalse(repo.documentDirectory(doc.id).exists())
    }

    @Test
    fun reorderPagesUpdatesIndicesCoverAndRebuildsPdfOnce() = runTest {
        val dao = FakeDocumentDao()
        val pdfBuilds = intArrayOf(0)
        val repo = createRepo(dao = dao, pdfBuildCount = pdfBuilds)

        val doc = repo.saveScannedDocument(
            title = "Sách 3 trang",
            pageStreamProviders = listOf(
                { ByteArrayInputStream("page-A".toByteArray()) },
                { ByteArrayInputStream("page-B".toByteArray()) },
                { ByteArrayInputStream("page-C".toByteArray()) }
            )
        ).getOrThrow()
        val initialPages = repo.getPages(doc.id)
        val p1 = initialPages[0]
        val p2 = initialPages[1]
        val p3 = initialPages[2]
        assertEquals(1, pdfBuilds[0])

        // Đưa trang 3 lên đầu, trang 1 xuống cuối -> [p3, p2, p1]
        val reordered = repo.reorderPages(doc.id, listOf(p3.id, p2.id, p1.id)).getOrThrow()
        assertEquals(listOf(p3.id, p2.id, p1.id), reordered.map { it.id })
        assertEquals(listOf(0, 1, 2), reordered.map { it.pageIndex })
        assertEquals(2, pdfBuilds[0])

        val storedPages = repo.getPages(doc.id)
        assertEquals(listOf(p3.id, p2.id, p1.id), storedPages.map { it.id })
        assertEquals(listOf(0, 1, 2), storedPages.map { it.pageIndex })

        val updatedDoc = repo.getDocumentById(doc.id)!!
        assertEquals(p3.imagePath, updatedDoc.coverImagePath)
        assertEquals(3, updatedDoc.pageCount)

        // Thứ tự không đổi -> no-op, không build lại PDF
        val sameOrder = repo.reorderPages(doc.id, listOf(p3.id, p2.id, p1.id)).getOrThrow()
        assertEquals(listOf(p3.id, p2.id, p1.id), sameOrder.map { it.id })
        assertEquals(2, pdfBuilds[0])
    }

    @Test
    fun reorderPagesRejectsDuplicateOrMissingPageIds() = runTest {
        val dao = FakeDocumentDao()
        val pdfBuilds = intArrayOf(0)
        val repo = createRepo(dao = dao, pdfBuildCount = pdfBuilds)

        val doc = repo.saveScannedDocument(
            title = "Tài liệu lỗi reorder",
            pageStreamProviders = listOf(
                { ByteArrayInputStream("p1".toByteArray()) },
                { ByteArrayInputStream("p2".toByteArray()) }
            )
        ).getOrThrow()
        val pages = repo.getPages(doc.id)

        assertTrue(repo.reorderPages(doc.id, listOf(pages[0].id, pages[0].id)).isFailure)
        assertTrue(repo.reorderPages(doc.id, listOf(pages[0].id)).isFailure)
        assertTrue(repo.reorderPages(doc.id, listOf(pages[0].id, "unknown-id")).isFailure)
        assertEquals(1, pdfBuilds[0])
        assertEquals(listOf(pages[0].id, pages[1].id), repo.getPages(doc.id).map { it.id })
    }

    @Test
    fun reorderPagesDoesNotMutateDatabaseWhenPdfRebuildFails() = runTest {
        val dao = FakeDocumentDao()
        var failBuild = false
        val pdfBackend = object : PdfWriterBackend {
            override fun writePdf(imageFiles: List<File>, outputTempFile: File, marginPt: Float): Int {
                if (failBuild) throw IllegalStateException("disk full")
                outputTempFile.writeText("PDF=${imageFiles.size}")
                return imageFiles.size
            }
        }
        val repo = DocumentRepository(
            documentDao = dao,
            documentsRootDir = tempFolder.newFolder("docs_fail_${System.nanoTime()}"),
            pdfBuilder = PdfBuilder(pdfBackend),
            imageProcessor = FakeImageProcessor(),
            clock = { 5_000L },
            idGenerator = generateSequence(1) { it + 1 }.map { "f-$it" }.iterator()::next
        )

        val doc = repo.saveScannedDocument(
            title = "Safe reorder",
            pageStreamProviders = listOf(
                { ByteArrayInputStream("a".toByteArray()) },
                { ByteArrayInputStream("b".toByteArray()) }
            )
        ).getOrThrow()
        val pages = repo.getPages(doc.id)
        val originalCover = doc.coverImagePath

        failBuild = true
        val res = repo.reorderPages(doc.id, listOf(pages[1].id, pages[0].id))
        assertTrue(res.isFailure)
        assertEquals(listOf(pages[0].id, pages[1].id), repo.getPages(doc.id).map { it.id })
        assertEquals(originalCover, repo.getDocumentById(doc.id)?.coverImagePath)
    }
}
