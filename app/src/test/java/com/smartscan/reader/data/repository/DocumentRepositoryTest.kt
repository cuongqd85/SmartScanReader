package com.smartscan.reader.data.repository

import com.smartscan.reader.data.local.dao.DocumentDao
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.OcrSource
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.SourceType
import com.smartscan.reader.domain.scanner.BookReadingDirection
import com.smartscan.reader.domain.scanner.BookSplitOptions
import com.smartscan.reader.domain.scanner.IdCardComposeOptions
import com.smartscan.reader.domain.scanner.ImageAdjustments
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import com.smartscan.reader.domain.scanner.ImageQualityIssue
import com.smartscan.reader.domain.scanner.ImageQualityLevel
import com.smartscan.reader.domain.scanner.ImageQualityResult
import com.smartscan.reader.domain.scanner.ImageSize
import com.smartscan.reader.domain.scanner.NormalizedPoint
import com.smartscan.reader.domain.scanner.NormalizedQuad
import com.smartscan.reader.domain.scanner.PageAnnotation
import com.smartscan.reader.domain.scanner.PageAnnotationsCodec
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PageQualityAnalyzer
import com.smartscan.reader.domain.scanner.PageRangeParser
import com.smartscan.reader.domain.scanner.PdfBuilder
import com.smartscan.reader.domain.scanner.PdfExportOptions
import com.smartscan.reader.domain.scanner.PdfMarginPreset
import com.smartscan.reader.domain.scanner.PdfPageSizeMode
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import com.smartscan.reader.domain.scanner.PdfWriterBackend
import com.smartscan.reader.domain.scanner.RedactStyle
import com.smartscan.reader.domain.scanner.StampLayoutCalculator
import com.smartscan.reader.domain.scanner.StampPlacement
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import java.util.concurrent.atomic.AtomicInteger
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
            documentsFlow.map { list -> list.filter { it.deletedAt == null }.sortedByDescending { it.updatedAt } }

        override suspend fun getAllDocuments(): List<DocumentEntity> =
            documentsFlow.value.filter { it.deletedAt == null }.sortedByDescending { it.updatedAt }

        override fun observeTrashedDocuments(): Flow<List<DocumentEntity>> =
            documentsFlow.map { list -> list.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt } }

        override suspend fun getTrashedDocuments(): List<DocumentEntity> =
            documentsFlow.value.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt }

        override fun observeTrashedCount(): Flow<Int> =
            documentsFlow.map { list -> list.count { it.deletedAt != null } }

        override suspend fun getExpiredTrashedDocuments(cutoffMillis: Long): List<DocumentEntity> =
            documentsFlow.value.filter { it.deletedAt != null && it.deletedAt <= cutoffMillis }

        override fun observeDocument(documentId: String): Flow<DocumentEntity?> =
            documentsFlow.map { list -> list.firstOrNull { it.id == documentId } }

        override suspend fun getDocumentById(documentId: String): DocumentEntity? =
            documentsFlow.value.firstOrNull { it.id == documentId }

        override suspend fun count(): Int = documentsFlow.value.count { it.deletedAt == null }

        override fun observeFolders(): Flow<List<String>> =
            documentsFlow.map { list ->
                list.filter { it.deletedAt == null }
                    .map { it.folderName }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .sorted()
            }

        override suspend fun markDocumentDeleted(documentId: String, deletedAt: Long) {
            documentsFlow.value = documentsFlow.value.map {
                if (it.id == documentId) it.copy(deletedAt = deletedAt) else it
            }
        }

        override suspend fun restoreDocument(documentId: String, updatedAt: Long) {
            documentsFlow.value = documentsFlow.value.map {
                if (it.id == documentId) it.copy(deletedAt = null, updatedAt = updatedAt) else it
            }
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

        override suspend fun updateDocumentAiMetadata(
            documentId: String,
            docCategory: String,
            aiSummary: String,
            updatedAt: Long
        ) {
            documentsFlow.value = documentsFlow.value.map {
                if (it.id == documentId) {
                    it.copy(docCategory = docCategory, aiSummary = aiSummary, updatedAt = updatedAt)
                } else {
                    it
                }
            }
        }

        override suspend fun updateDocumentCloudSync(
            documentId: String,
            cloudSyncStatus: String,
            cloudRemotePath: String,
            updatedAt: Long
        ) {
            documentsFlow.value = documentsFlow.value.map {
                if (it.id == documentId) {
                    it.copy(
                        cloudSyncStatus = cloudSyncStatus,
                        cloudRemotePath = cloudRemotePath,
                        updatedAt = updatedAt
                    )
                } else {
                    it
                }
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

        override suspend fun decrementPageIndicesAfter(documentId: String, deletedIndex: Int) {
            pagesFlow.value = pagesFlow.value.map {
                if (it.documentId == documentId && it.pageIndex > deletedIndex) {
                    it.copy(pageIndex = it.pageIndex - 1)
                } else {
                    it
                }
            }
        }

        override suspend fun shiftPageIndicesFrom(documentId: String, fromIndex: Int, shiftBy: Int) {
            pagesFlow.value = pagesFlow.value.map {
                if (it.documentId == documentId && it.pageIndex >= fromIndex) {
                    it.copy(pageIndex = it.pageIndex + shiftBy)
                } else {
                    it
                }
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
        ) {
            pagesFlow.value = pagesFlow.value.map {
                if (it.id == pageId) {
                    it.copy(
                        imagePath = imagePath,
                        originalImagePath = originalImagePath,
                        filterType = filterType,
                        rotationDegrees = rotationDegrees,
                        imageWidth = width,
                        imageHeight = height,
                        annotationsJson = annotationsJson,
                        adjustmentsJson = adjustmentsJson
                    )
                } else {
                    it
                }
            }
        }

        override suspend fun updatePageQuality(
            pageId: String,
            qualityScore: Int,
            qualityIssues: String
        ) {
            pagesFlow.value = pagesFlow.value.map {
                if (it.id == pageId) {
                    it.copy(qualityScore = qualityScore, qualityIssues = qualityIssues)
                } else {
                    it
                }
            }
        }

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
        ) {
            pagesFlow.value = pagesFlow.value.map {
                if (it.id == pageId) {
                    it.copy(
                        imagePath = imagePath,
                        originalImagePath = originalImagePath,
                        filterType = filterType,
                        rotationDegrees = rotationDegrees,
                        imageWidth = width,
                        imageHeight = height,
                        qualityScore = qualityScore,
                        qualityIssues = qualityIssues,
                        ocrStatus = ocrStatus,
                        ocrSource = ocrSource,
                        annotationsJson = annotationsJson,
                        adjustmentsJson = adjustmentsJson
                    )
                } else {
                    it
                }
            }
        }
    }

    private class FakeImageProcessor : PageImageProcessor {
        var lastFilter: PageFilter? = null
        var lastMaxDimension: Int? = null
        var lastAdjustments: ImageAdjustments? = null
        var rotateCalls: Int = 0

        override fun renderFilteredPage(
            originalFile: File,
            outputFile: File,
            filter: PageFilter
        ): ImageSize = renderFilteredPage(originalFile, outputFile, filter, ImageFilterProcessor.DEFAULT_MAX_DIMENSION)

        override fun renderFilteredPage(
            originalFile: File,
            outputFile: File,
            filter: PageFilter,
            maxDimension: Int
        ): ImageSize {
            lastFilter = filter
            lastMaxDimension = maxDimension
            outputFile.parentFile?.mkdirs()
            outputFile.writeText("${filter.name}:${originalFile.readText()}")
            return ImageSize(1000, 1400)
        }

        override fun renderAdjustedPage(
            sourceFile: File,
            outputFile: File,
            adjustments: ImageAdjustments,
            isBlackAndWhiteMode: Boolean,
            maxDimension: Int
        ): ImageSize {
            lastAdjustments = adjustments
            lastMaxDimension = maxDimension
            outputFile.parentFile?.mkdirs()
            outputFile.writeText("ADJ(${adjustments.brightness.toInt()},${adjustments.contrast},bw=$isBlackAndWhiteMode):${sourceFile.readText()}")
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

        override fun compositeStampOnPage(
            baseFile: File,
            stampFile: File,
            outputFile: File,
            placement: StampPlacement
        ): ImageSize {
            outputFile.parentFile?.mkdirs()
            outputFile.writeText("${baseFile.readText()}+STAMP(${stampFile.readText()})")
            return ImageSize(1000, 1400)
        }

        override fun warpPerspectiveFile(
            sourceFile: File,
            quad: NormalizedQuad,
            outputFile: File,
            maxDimension: Int,
            rotationQuarterTurns: Int
        ): ImageSize {
            lastMaxDimension = maxDimension
            outputFile.parentFile?.mkdirs()
            outputFile.writeText("WARP(rot=$rotationQuarterTurns):${sourceFile.readText()}")
            return ImageSize(900, 1300)
        }

        override fun splitBookSpread(
            sourceFile: File,
            firstOutFile: File,
            secondOutFile: File,
            options: BookSplitOptions
        ): Pair<ImageSize, ImageSize> {
            firstOutFile.parentFile?.mkdirs()
            secondOutFile.parentFile?.mkdirs()
            val dirTag = options.readingDirection.name
            val srcText = sourceFile.readText()
            firstOutFile.writeText("SPLIT_1($dirTag,r=${options.splitRatio}):$srcText")
            secondOutFile.writeText("SPLIT_2($dirTag,r=${options.splitRatio}):$srcText")
            return ImageSize(800, 1200) to ImageSize(800, 1200)
        }

        override fun composeIdCard(
            frontFile: File,
            backFile: File,
            outputFile: File,
            options: IdCardComposeOptions
        ): ImageSize {
            outputFile.parentFile?.mkdirs()
            outputFile.writeText(
                "IDCARD(${options.layoutStyle.name},swap=${options.swapFrontAndBack},wm=${options.watermarkEnabled}):" +
                    "${frontFile.readText()}|${backFile.readText()}"
            )
            return ImageSize(1754, 2480)
        }
    }

    private fun createRepo(
        dao: DocumentDao = FakeDocumentDao(),
        imageProcessor: PageImageProcessor = FakeImageProcessor(),
        qualityAnalyzer: PageQualityAnalyzer = object : PageQualityAnalyzer {
            override fun analyzeFile(file: File): ImageQualityResult = ImageQualityResult(
                score = 88,
                level = ImageQualityLevel.SHARP,
                issues = emptyList(),
                laplacianVariance = 400.0,
                sobelEnergy = 85.0,
                meanLuminance = 210.0,
                originalShortEdgePx = 1080
            )
        },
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
            qualityAnalyzer = qualityAnalyzer,
            clock = { clockSeq.next() },
            idGenerator = { idSeq.next() }
        )
    }

    @Test
    fun saveScannedDocumentPersistsFilesRoomRecordsAndCopiesPdf() = runTest {
        val dao = FakeDocumentDao()
        val pdfBuilds = intArrayOf(0)
        val repo = createRepo(dao = dao, pdfBuildCount = pdfBuilds)

        val progress = java.util.Collections.synchronizedList(mutableListOf<Pair<Int, Int>>())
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
        assertEquals(listOf(1 to 2, 2 to 2), progress.toList().sortedBy { it.first })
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
        assertEquals("ORIGINAL scan must deduplicate imagePath and originalImagePath", page.originalImagePath, initialDisplayPath)

        val filtered = repo.applyPageFilter(page.id, PageFilter.MAGIC_COLOR).getOrThrow()
        assertEquals(PageFilter.MAGIC_COLOR.name, filtered.filterType)
        assertEquals(PageFilter.MAGIC_COLOR, imgProc.lastFilter)
        assertNotEquals(initialDisplayPath, filtered.imagePath)
        assertTrue("Original image file must NOT be deleted when applying a filter", File(initialDisplayPath).exists())
        assertTrue(File(filtered.imagePath).exists())
        assertEquals("raw-page", File(filtered.originalImagePath).readText())
        assertEquals("MAGIC_COLOR:raw-page", File(filtered.imagePath).readText())
        assertEquals(filtered.imagePath, repo.getDocumentById(doc.id)?.coverImagePath)

        val bw = repo.applyPageFilter(page.id, PageFilter.BW_DOCUMENT).getOrThrow()
        assertFalse("Previous non-original display file should be cleaned up", File(filtered.imagePath).exists())
        assertTrue("Original image must remain intact across filter changes", File(bw.originalImagePath).exists())

        val rotated = repo.rotatePage(page.id, clockwise = true).getOrThrow()
        assertEquals(90, rotated.rotationDegrees)
        assertEquals(1, imgProc.rotateCalls)
        assertEquals("raw-page:ROT90CW", File(rotated.originalImagePath).readText())
        assertEquals("BW_DOCUMENT:raw-page:ROT90CW", File(rotated.imagePath).readText())
        assertEquals(4, pdfBuilds[0]) // initial + magic + bw + rotate

        // Switching back to ORIGINAL points directly back to originalFile and deletes BW display file
        val backToOriginal = repo.applyPageFilter(page.id, PageFilter.ORIGINAL).getOrThrow()
        assertEquals(backToOriginal.originalImagePath, backToOriginal.imagePath)
        assertFalse(File(rotated.imagePath).exists())
        assertTrue(File(backToOriginal.originalImagePath).exists())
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

    @Test
    fun replacePageUpdatesImageCoverQualityResetsOcrAndCleansOldFiles() = runTest {
        val dao = FakeDocumentDao()
        var currentQuality = ImageQualityResult(
            score = 28,
            level = ImageQualityLevel.BLURRY,
            issues = listOf(ImageQualityIssue.BLURRY),
            laplacianVariance = 40.0,
            sobelEnergy = 12.0,
            meanLuminance = 190.0,
            originalShortEdgePx = 1080
        )
        val pdfBuilds = intArrayOf(0)
        val repo = createRepo(
            dao = dao,
            qualityAnalyzer = object : PageQualityAnalyzer {
                override fun analyzeFile(file: File): ImageQualityResult = currentQuality
            },
            pdfBuildCount = pdfBuilds
        )

        val doc = repo.saveScannedDocument(
            title = "Retake Test",
            pageStreamProviders = listOf(
                { ByteArrayInputStream("blurry-p1".toByteArray()) },
                { ByteArrayInputStream("sharp-p2".toByteArray()) }
            ),
            initialFilter = PageFilter.SHARP_TEXT
        ).getOrThrow()

        val initialPages = repo.getPages(doc.id)
        val p1 = initialPages[0]
        assertEquals(28, p1.qualityScore)
        assertEquals("BLURRY", p1.qualityIssues)

        // Đánh dấu p1 đã OCR để đảm bảo replacePage reset trạng thái OCR cũ
        dao.upsertPage(p1.copy(ocrStatus = OcrStatus.DONE, ocrSource = OcrSource.MLKIT))

        val oldDisplayFile = File(p1.imagePath)
        val oldOriginalFile = File(p1.originalImagePath)
        assertTrue(oldDisplayFile.exists())
        assertTrue(oldOriginalFile.exists())

        currentQuality = ImageQualityResult(
            score = 91,
            level = ImageQualityLevel.SHARP,
            issues = emptyList(),
            laplacianVariance = 480.0,
            sobelEnergy = 92.0,
            meanLuminance = 215.0,
            originalShortEdgePx = 1200
        )

        val replaced = repo.replacePage(
            documentId = doc.id,
            pageId = p1.id,
            newImageStreamProvider = { ByteArrayInputStream("retaken-sharp-p1".toByteArray()) },
            filterOverride = PageFilter.SHARP_TEXT
        ).getOrThrow()

        assertEquals(91, replaced.qualityScore)
        assertEquals("", replaced.qualityIssues)
        assertEquals(OcrStatus.NONE, replaced.ocrStatus)
        assertEquals(OcrSource.NONE, replaced.ocrSource)
        assertNotEquals(p1.imagePath, replaced.imagePath)
        assertTrue(File(replaced.imagePath).exists())
        assertEquals("SHARP_TEXT:retaken-sharp-p1", File(replaced.imagePath).readText())
        assertFalse(oldDisplayFile.exists())
        assertFalse(oldOriginalFile.exists())
        assertEquals(2, pdfBuilds[0])
        assertEquals(replaced.imagePath, repo.getDocumentById(doc.id)?.coverImagePath)

        // Thử làm nét lại có reanalyzeQuality = true
        currentQuality = currentQuality.copy(score = 95)
        val sharpened = repo.applyPageFilter(
            pageId = initialPages[1].id,
            filter = PageFilter.SHARP_TEXT,
            rebuildPdfNow = true,
            reanalyzeQuality = true
        ).getOrThrow()
        assertEquals(95, sharpened.qualityScore)
        assertEquals(3, pdfBuilds[0])
    }

    @Test
    fun replacePageFailsCleanlyWhenNewStreamIsNull() = runTest {
        val dao = FakeDocumentDao()
        val repo = createRepo(dao = dao)
        val doc = repo.saveScannedDocument(
            title = "Safe Replace",
            pageStreamProviders = listOf({ ByteArrayInputStream("ok-page".toByteArray()) })
        ).getOrThrow()
        val p1 = repo.getPages(doc.id).first()

        val res = repo.replacePage(
            documentId = doc.id,
            pageId = p1.id,
            newImageStreamProvider = { null }
        )
        assertTrue(res.isFailure)
        assertEquals(p1.imagePath, repo.getPages(doc.id).first().imagePath)
        assertTrue(File(p1.imagePath).exists())
    }

    @Test
    fun mergeDocumentsCopiesPagesInOrderAndKeepsOriginalsIntact() = runTest {
        val dao = FakeDocumentDao()
        val pdfBuilds = intArrayOf(0)
        val repo = createRepo(dao = dao, pdfBuildCount = pdfBuilds)

        val docA = repo.saveScannedDocument(
            title = "Công văn A",
            pageStreamProviders = listOf(
                { ByteArrayInputStream("A-p1".toByteArray()) },
                { ByteArrayInputStream("A-p2".toByteArray()) }
            ),
            folderName = "Công việc"
        ).getOrThrow()
        val docB = repo.saveScannedDocument(
            title = "Báo cáo B",
            pageStreamProviders = listOf(
                { ByteArrayInputStream("B-p1".toByteArray()) }
            ),
            folderName = "Báo cáo"
        ).getOrThrow()

        // Đánh dấu OCR DONE ở docA để xác minh bản gộp reset OCR cleanly
        val docAPages = repo.getPages(docA.id)
        dao.upsertPage(docAPages[0].copy(ocrStatus = OcrStatus.DONE, ocrSource = OcrSource.MLKIT))

        val merged = repo.mergeDocuments(
            documentIds = listOf(docB.id, docA.id, docB.id), // trùng ID phải tự dedupe giữ thứ tự [B, A]
            newTitle = "261221_Gop Bao cao va Cong van",
            folderName = "Tổng hợp"
        ).getOrThrow()

        assertEquals("261221_Gop Bao cao va Cong van", merged.title)
        assertEquals("Tổng hợp", merged.folderName)
        assertEquals(3, merged.pageCount)
        assertTrue(File(merged.pdfPath).exists())
        assertEquals("PDF_PAGES=3", File(merged.pdfPath).readText())

        val mergedPages = repo.getPages(merged.id)
        assertEquals(listOf(0, 1, 2), mergedPages.map { it.pageIndex })
        assertEquals("B-p1", File(mergedPages[0].imagePath).readText())
        assertEquals("A-p1", File(mergedPages[1].imagePath).readText())
        assertEquals("A-p2", File(mergedPages[2].imagePath).readText())
        assertEquals(OcrStatus.NONE, mergedPages[1].ocrStatus)
        assertEquals(OcrSource.NONE, mergedPages[1].ocrSource)
        assertEquals(mergedPages[0].imagePath, merged.coverImagePath)

        // Xác minh tài liệu gốc giữ nguyên 100%
        assertEquals(2, repo.getDocumentById(docA.id)?.pageCount)
        assertEquals(1, repo.getDocumentById(docB.id)?.pageCount)
        assertTrue(File(repo.getPages(docA.id)[0].imagePath).exists())
        assertTrue(File(repo.getPages(docB.id)[0].imagePath).exists())
        assertNotEquals(mergedPages[0].imagePath, repo.getPages(docB.id)[0].imagePath)
    }

    @Test
    fun mergeDocumentsValidatesInputAndCleansUpOnPdfFailure() = runTest {
        val dao = FakeDocumentDao()
        var failBuild = false
        val docsRoot = tempFolder.newFolder("docs_merge_fail_${System.nanoTime()}")
        val pdfBackend = object : PdfWriterBackend {
            override fun writePdf(imageFiles: List<File>, outputTempFile: File, marginPt: Float): Int {
                if (failBuild) throw IllegalStateException("disk full")
                outputTempFile.writeText("PDF=${imageFiles.size}")
                return imageFiles.size
            }
        }
        val repo = DocumentRepository(
            documentDao = dao,
            documentsRootDir = docsRoot,
            pdfBuilder = PdfBuilder(pdfBackend),
            imageProcessor = FakeImageProcessor(),
            clock = { 9_000L },
            idGenerator = generateSequence(1) { it + 1 }.map { "m-$it" }.iterator()::next
        )

        val d1 = repo.saveScannedDocument(
            title = "Doc 1",
            pageStreamProviders = listOf({ ByteArrayInputStream("p1".toByteArray()) })
        ).getOrThrow()
        val d2 = repo.saveScannedDocument(
            title = "Doc 2",
            pageStreamProviders = listOf({ ByteArrayInputStream("p2".toByteArray()) })
        ).getOrThrow()

        assertTrue(repo.mergeDocuments(listOf(d1.id), "Too few").isFailure)
        assertTrue(repo.mergeDocuments(listOf(d1.id, d1.id), "Duplicate only").isFailure)
        assertTrue(repo.mergeDocuments(listOf(d1.id, "missing"), "Missing doc").isFailure)

        failBuild = true
        val failRes = repo.mergeDocuments(listOf(d1.id, d2.id), "Should fail")
        assertTrue(failRes.isFailure)
        // Chỉ còn đúng 2 thư mục tài liệu gốc, không rò rỉ thư mục tạm
        assertEquals(2, docsRoot.listFiles()?.count { it.isDirectory })
    }

    @Test
    fun mapConcurrentlyBoundedCapsConcurrencyAtTwoAndPreservesOrder() = runTest {
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val items = (1..8).toList()

        val result = ImageFilterProcessor.mapConcurrentlyBounded(
            items = items,
            maxConcurrency = ImageFilterProcessor.MAX_PARALLEL_PAGES
        ) { idx, value ->
            val current = active.incrementAndGet()
            maxActive.accumulateAndGet(current, ::maxOf)
            delay(25L)
            active.decrementAndGet()
            "$idx:$value"
        }

        assertEquals(items.mapIndexed { idx, v -> "$idx:$v" }, result)
        assertTrue("Max concurrent workers must not exceed 2, was ${maxActive.get()}", maxActive.get() <= 2)
    }

    @Test
    fun saveScannedDocumentOriginalDeduplicatesDiskUsageByHalf() = runTest {
        val dao = FakeDocumentDao()
        val repo = createRepo(dao = dao)
        val largePayload = ByteArray(1024) { (it % 127).toByte() }

        val doc = repo.saveScannedDocument(
            title = "Dedup Disk Test",
            pageStreamProviders = listOf(
                { ByteArrayInputStream(largePayload) },
                { ByteArrayInputStream(largePayload) },
                { ByteArrayInputStream(largePayload) }
            ),
            initialFilter = PageFilter.ORIGINAL,
            autoDeskew = false
        ).getOrThrow()

        val pages = repo.getPages(doc.id)
        assertEquals(3, pages.size)
        pages.forEach { p ->
            assertEquals(p.originalImagePath, p.imagePath)
        }
        val docDir = repo.documentDirectory(doc.id)
        val imageFiles = docDir.walkTopDown().filter { it.isFile && it.extension == "jpg" }.toList()
        assertEquals("Must only store 1 image file per ORIGINAL page", 3, imageFiles.size)
        assertEquals(3L * largePayload.size, imageFiles.sumOf { it.length() })

        // Verify deletePage removes the single shared file without error
        repo.deletePage(doc.id, pages.first().id).getOrThrow()
        assertFalse(File(pages.first().originalImagePath).exists())
        assertEquals(2, docDir.walkTopDown().filter { it.isFile && it.extension == "jpg" }.count())
    }

    @Test
    fun pageRangeParserParsesFormatsAndRejectsInvalidInputs() {
        assertEquals(listOf(0, 1, 2, 4), PageRangeParser.parseToZeroBasedIndices("1-3, 5", 6).getOrThrow())
        assertEquals(listOf(0, 1, 3, 4), PageRangeParser.parseToZeroBasedIndices("4–5; 1-2, 2", 6).getOrThrow())
        assertEquals("1-3, 5", PageRangeParser.formatZeroBasedIndices(listOf(0, 1, 2, 4)))
        assertTrue(PageRangeParser.parseToZeroBasedIndices("", 5).isFailure)
        assertTrue(PageRangeParser.parseToZeroBasedIndices("0-2", 5).isFailure)
        assertTrue(PageRangeParser.parseToZeroBasedIndices("1-6", 5).isFailure)
        assertTrue(PageRangeParser.parseToZeroBasedIndices("4-2", 5).isFailure)
        assertTrue(PageRangeParser.parseToZeroBasedIndices("abc", 5).isFailure)
    }

    @Test
    fun insertPagesAtPlacesNewPagesBeforeMiddleAndEndAndReindexesCleanly() = runTest {
        val dao = FakeDocumentDao()
        val repo = createRepo(dao = dao)
        val doc = repo.saveScannedDocument(
            title = "Gốc",
            pageStreamProviders = listOf(
                { ByteArrayInputStream("A".toByteArray()) },
                { ByteArrayInputStream("B".toByteArray()) }
            )
        ).getOrThrow()

        // Chèn vào đầu (index 0)
        val afterStart = repo.insertPagesAt(
            documentId = doc.id,
            insertIndex = 0,
            pageStreamProviders = listOf({ ByteArrayInputStream("TOP".toByteArray()) })
        ).getOrThrow()
        assertEquals(listOf(0, 1, 2), afterStart.map { it.pageIndex })
        assertEquals(listOf("TOP", "A", "B"), afterStart.map { File(it.imagePath).readText() })
        assertEquals(afterStart.first().imagePath, repo.getDocumentById(doc.id)?.coverImagePath)

        // Chèn vào giữa (index 2 -> sau "A")
        val afterMid = repo.insertPagesAt(
            documentId = doc.id,
            insertIndex = 2,
            pageStreamProviders = listOf(
                { ByteArrayInputStream("M1".toByteArray()) },
                { ByteArrayInputStream("M2".toByteArray()) }
            )
        ).getOrThrow()
        assertEquals(listOf(0, 1, 2, 3, 4), afterMid.map { it.pageIndex })
        assertEquals(listOf("TOP", "A", "M1", "M2", "B"), afterMid.map { File(it.imagePath).readText() })
        assertEquals(5, repo.getDocumentById(doc.id)?.pageCount)
    }

    @Test
    fun splitDocumentSupportsKeepSourceAndRemoveFromSource() = runTest {
        val dao = FakeDocumentDao()
        val repo = createRepo(dao = dao)
        val doc = repo.saveScannedDocument(
            title = "Báo cáo dài",
            pageStreamProviders = listOf(
                { ByteArrayInputStream("P1".toByteArray()) },
                { ByteArrayInputStream("P2".toByteArray()) },
                { ByteArrayInputStream("P3".toByteArray()) },
                { ByteArrayInputStream("P4".toByteArray()) }
            ),
            folderName = "Công việc"
        ).getOrThrow()

        // Tách giữ nguyên bản gốc
        val keptSplit = repo.splitDocument(
            sourceDocumentId = doc.id,
            selectedPageIndices = listOf(0, 2),
            newTitle = "Bản tách giữ gốc",
            removeFromSource = false
        ).getOrThrow()
        assertEquals(2, keptSplit.pageCount)
        assertEquals("Công việc", keptSplit.folderName)
        assertEquals(listOf("P1", "P3"), repo.getPages(keptSplit.id).map { File(it.imagePath).readText() })
        assertEquals(4, repo.getDocumentById(doc.id)?.pageCount)

        // Không cho phép xóa toàn bộ trang khỏi tài liệu gốc
        assertTrue(
            repo.splitDocument(
                sourceDocumentId = doc.id,
                selectedPageIndices = listOf(0, 1, 2, 3),
                newTitle = "All",
                removeFromSource = true
            ).isFailure
        )

        // Tách và xóa khỏi bản gốc
        val movedSplit = repo.splitDocument(
            sourceDocumentId = doc.id,
            selectedPageIndices = listOf(1, 3),
            newTitle = "Bản tách cắt",
            removeFromSource = true
        ).getOrThrow()
        assertEquals(listOf("P2", "P4"), repo.getPages(movedSplit.id).map { File(it.imagePath).readText() })
        val remaining = repo.getPages(doc.id)
        assertEquals(listOf(0, 1), remaining.map { it.pageIndex })
        assertEquals(listOf("P1", "P3"), remaining.map { File(it.imagePath).readText() })
        assertEquals(2, repo.getDocumentById(doc.id)?.pageCount)
    }

    @Test
    fun stampLayoutAndApplyRestorePreserveOriginalImagePath() = runTest {
        val rect = StampLayoutCalculator.computeStampRectPx(
            placement = StampPlacement(normCenterX = 0.99f, normCenterY = 0.99f, normWidth = 0.30f),
            stampAspectRatio = 2.0f,
            pageWidthPx = 1000,
            pageHeightPx = 1400
        )
        assertEquals(300f, rect.width, 0.1f)
        assertEquals(150f, rect.height, 0.1f)
        assertTrue(rect.right <= 1000f && rect.bottom <= 1400f && rect.left >= 0f && rect.top >= 0f)

        val dao = FakeDocumentDao()
        val repo = createRepo(dao = dao)
        val doc = repo.saveScannedDocument(
            title = "Hợp đồng",
            pageStreamProviders = listOf({ ByteArrayInputStream("RAW_CONTRACT".toByteArray()) }),
            initialFilter = PageFilter.ORIGINAL
        ).getOrThrow()
        val p1 = repo.getPages(doc.id).single()
        val stampFile = tempFolder.newFile("sig.png").apply { writeText("SIG_DATA") }

        val stamped = repo.applyStampToPage(
            documentId = doc.id,
            pageId = p1.id,
            stampImageFile = stampFile,
            placement = StampPlacement(0.7f, 0.8f, 0.3f)
        ).getOrThrow()
        assertEquals(p1.originalImagePath, stamped.originalImagePath)
        assertNotEquals(stamped.originalImagePath, stamped.imagePath)
        assertEquals("RAW_CONTRACT", File(stamped.originalImagePath).readText())
        assertEquals("RAW_CONTRACT+STAMP(SIG_DATA)", File(stamped.imagePath).readText())

        val restored = repo.restoreOriginalPage(doc.id, p1.id).getOrThrow()
        assertEquals(restored.originalImagePath, restored.imagePath)
        assertEquals("RAW_CONTRACT", File(restored.imagePath).readText())
        assertFalse(File(stamped.imagePath).exists())
    }

    @Test
    fun bwDocumentSavesLosslessPngAndRespects300DpiMaxDimensionAcrossOperations() = runTest {
        val dao = FakeDocumentDao()
        val imgProc = FakeImageProcessor()
        val repo = createRepo(dao = dao, imageProcessor = imgProc)

        // 1. saveScannedDocument với BW_DOCUMENT + HIGH (2480 px) -> phải lưu .png và truyền maxDimension = 2480
        val doc = repo.saveScannedDocument(
            title = "Văn bản Đen Trắng",
            pageStreamProviders = listOf({ ByteArrayInputStream("BW_SRC".toByteArray()) }),
            initialFilter = PageFilter.BW_DOCUMENT,
            qualityPreset = PdfQualityPreset.HIGH
        ).getOrThrow()
        val p1 = repo.getPages(doc.id).single()
        assertEquals("png", File(p1.imagePath).extension)
        assertEquals(2480, imgProc.lastMaxDimension)

        // 2. rotatePage giữ nguyên đuôi .png cho BW_DOCUMENT + 2480 khi HIGH
        val rotated = repo.rotatePage(p1.id, clockwise = true, qualityPreset = PdfQualityPreset.HIGH).getOrThrow()
        assertEquals("png", File(rotated.imagePath).extension)
        assertEquals(2480, imgProc.lastMaxDimension)

        // 3. applyPageFilter sang SHARP_TEXT với STANDARD (1800 -> coerceAtLeast 2200) lưu .jpg
        val sharp = repo.applyPageFilter(p1.id, PageFilter.SHARP_TEXT, qualityPreset = PdfQualityPreset.STANDARD).getOrThrow()
        assertEquals("jpg", File(sharp.imagePath).extension)
        assertEquals(2200, imgProc.lastMaxDimension)

        // 4. applyFilterToAllPages sang BW_DOCUMENT + HIGH -> lưu .png với 2480
        repo.applyFilterToAllPages(doc.id, PageFilter.BW_DOCUMENT, qualityPreset = PdfQualityPreset.HIGH).getOrThrow()
        val bwAll = repo.getPages(doc.id).single()
        assertEquals("png", File(bwAll.imagePath).extension)
        assertEquals(2480, imgProc.lastMaxDimension)

        // 5. restoreOriginalPage khi filter đang là BW_DOCUMENT -> vẫn lưu .png
        val restoredBw = repo.restoreOriginalPage(doc.id, p1.id, qualityPreset = PdfQualityPreset.HIGH).getOrThrow()
        assertEquals("png", File(restoredBw.imagePath).extension)
        assertEquals(2480, imgProc.lastMaxDimension)

        // 6. insertPagesAt & appendScannedPages với BW_DOCUMENT -> lưu .png
        val afterInsert = repo.insertPagesAt(
            documentId = doc.id,
            insertIndex = 0,
            pageStreamProviders = listOf({ ByteArrayInputStream("INS_BW".toByteArray()) }),
            initialFilter = PageFilter.BW_DOCUMENT,
            qualityPreset = PdfQualityPreset.HIGH
        ).getOrThrow()
        assertEquals("png", File(afterInsert.first().imagePath).extension)

        val afterAppend = repo.appendScannedPages(
            documentId = doc.id,
            pageStreamProviders = listOf({ ByteArrayInputStream("APP_BW".toByteArray()) }),
            initialFilter = PageFilter.BW_DOCUMENT,
            qualityPreset = PdfQualityPreset.HIGH
        ).getOrThrow()
        assertEquals("png", File(afterAppend.last().imagePath).extension)

        // 7. replacePage với BW_DOCUMENT -> lưu .png
        val replaced = repo.replacePage(
            documentId = doc.id,
            pageId = afterAppend.last().id,
            newImageStreamProvider = { ByteArrayInputStream("REP_BW".toByteArray()) },
            filterOverride = PageFilter.BW_DOCUMENT,
            qualityPreset = PdfQualityPreset.HIGH
        ).getOrThrow()
        assertEquals("png", File(replaced.imagePath).extension)
    }

    @Test
    fun applyManualAdjustmentsPreservesOriginalAndRebuildsPdf() = runTest {
        val dao = FakeDocumentDao()
        val imgProc = FakeImageProcessor()
        val pdfBuilds = intArrayOf(0)
        val repo = createRepo(dao = dao, imageProcessor = imgProc, pdfBuildCount = pdfBuilds)

        val doc = repo.saveScannedDocument(
            title = "Manual Adj",
            pageStreamProviders = listOf({ ByteArrayInputStream("ORIG_IMG".toByteArray()) }),
            initialFilter = PageFilter.BW_DOCUMENT,
            qualityPreset = PdfQualityPreset.HIGH
        ).getOrThrow()
        val p1 = repo.getPages(doc.id).single()
        val adj = ImageAdjustments(brightness = 15f, contrast = 1.2f, sharpnessOrThreshold = 0.4f)

        val adjusted = repo.applyManualAdjustments(
            documentId = doc.id,
            pageId = p1.id,
            adjustments = adj,
            qualityPreset = PdfQualityPreset.HIGH
        ).getOrThrow()

        assertEquals(p1.originalImagePath, adjusted.originalImagePath)
        assertEquals("ORIG_IMG", File(adjusted.originalImagePath).readText())
        assertEquals("png", File(adjusted.imagePath).extension)
        assertTrue(File(adjusted.imagePath).readText().startsWith("ADJ(15,1.2,bw=true):"))
        assertEquals(2480, imgProc.lastMaxDimension)
        assertEquals(2, pdfBuilds[0])
    }

    @Test
    fun exportCompressedPdfForwardsPdfExportOptionsToBuilder() = runTest {
        val dao = FakeDocumentDao()
        var capturedOptions: PdfExportOptions? = null
        val pdfBackend = object : PdfWriterBackend {
            override fun writePdf(imageFiles: List<File>, outputTempFile: File, marginPt: Float): Int {
                outputTempFile.writeText("BASIC")
                return imageFiles.size
            }
            override fun writePdf(
                imageFiles: List<File>,
                outputTempFile: File,
                marginPt: Float,
                maxBitmapDimension: Int,
                options: PdfExportOptions
            ): Int {
                capturedOptions = options
                outputTempFile.writeText("OPT:${options.pageSizeMode.name}:${options.cleanWatermarkText}")
                return imageFiles.size
            }
        }
        val repo = DocumentRepository(
            documentDao = dao,
            documentsRootDir = tempFolder.newFolder("docs_opt_${System.nanoTime()}"),
            pdfBuilder = PdfBuilder(pdfBackend),
            imageProcessor = FakeImageProcessor()
        )
        val doc = repo.saveScannedDocument(
            title = "Watermark Doc",
            pageStreamProviders = listOf({ ByteArrayInputStream("IMG".toByteArray()) })
        ).getOrThrow()

        val opts = PdfExportOptions(
            pageSizeMode = PdfPageSizeMode.LETTER,
            marginPreset = PdfMarginPreset.NORMAL,
            showPageNumbers = true,
            watermarkText = "BẢN SAO"
        )
        val out = File(tempFolder.root, "exported_wm.pdf")
        val res = repo.exportCompressedPdf(doc.id, out, PdfQualityPreset.STANDARD, opts)
        assertTrue(res.isSuccess)
        assertEquals(opts, capturedOptions)
        assertEquals("OPT:LETTER:BẢN SAO", out.readText())
    }

    @Test
    fun splitPageIntoTwoReplacesTargetPageReindexesUpdatesCoverAndRebuildsPdf() = runTest {
        val dao = FakeDocumentDao()
        val imgProc = FakeImageProcessor()
        val pdfBuilds = intArrayOf(0)
        val repo = createRepo(dao = dao, imageProcessor = imgProc, pdfBuildCount = pdfBuilds)

        val doc = repo.saveScannedDocument(
            title = "Sách đôi",
            pageStreamProviders = listOf(
                { ByteArrayInputStream("cover".toByteArray()) },
                { ByteArrayInputStream("spread_mid".toByteArray()) },
                { ByteArrayInputStream("last".toByteArray()) }
            ),
            initialFilter = PageFilter.SHARP_TEXT
        ).getOrThrow()

        val initialPages = repo.getPages(doc.id)
        assertEquals(3, initialPages.size)
        val midPage = initialPages[1]
        val oldMidDisplay = File(midPage.imagePath)
        val oldMidOriginal = File(midPage.originalImagePath)
        assertTrue(oldMidDisplay.exists() && oldMidOriginal.exists())

        val splitRes = repo.splitPageIntoTwo(
            documentId = doc.id,
            pageId = midPage.id,
            options = BookSplitOptions(
                splitRatio = 0.48f,
                readingDirection = BookReadingDirection.LEFT_TO_RIGHT,
                gutterMarginRatio = 0.02f
            )
        ).getOrThrow()

        assertEquals(4, splitRes.size)
        assertEquals(listOf(0, 1, 2, 3), splitRes.map { it.pageIndex })
        assertEquals(initialPages[0].id, splitRes[0].id)
        assertEquals(initialPages[2].id, splitRes[3].id)
        assertTrue(File(splitRes[1].originalImagePath).readText().startsWith("SPLIT_1(LEFT_TO_RIGHT,r=0.48):spread_mid"))
        assertTrue(File(splitRes[2].originalImagePath).readText().startsWith("SPLIT_2(LEFT_TO_RIGHT,r=0.48):spread_mid"))
        assertEquals(PageFilter.SHARP_TEXT.name, splitRes[1].filterType)
        assertEquals(OcrStatus.NONE, splitRes[1].ocrStatus)
        assertEquals(OcrStatus.NONE, splitRes[2].ocrStatus)
        assertFalse("Old split page display file should be cleaned up", oldMidDisplay.exists())
        assertFalse("Old split page original file should be cleaned up", oldMidOriginal.exists())
        assertEquals(2, pdfBuilds[0])
        assertEquals("PDF_PAGES=4", File(doc.pdfPath).readText())
        assertEquals(4, repo.getDocumentById(doc.id)?.pageCount)

        // Tách luôn trang bìa (index 0) -> coverImagePath phải cập nhật sang nửa đầu mới
        val afterCoverSplit = repo.splitPageIntoTwo(
            documentId = doc.id,
            pageId = splitRes[0].id,
            options = BookSplitOptions(readingDirection = BookReadingDirection.RIGHT_TO_LEFT)
        ).getOrThrow()
        assertEquals(5, afterCoverSplit.size)
        assertEquals(listOf(0, 1, 2, 3, 4), afterCoverSplit.map { it.pageIndex })
        assertEquals(afterCoverSplit[0].imagePath, repo.getDocumentById(doc.id)?.coverImagePath)
        assertTrue(File(afterCoverSplit[0].originalImagePath).readText().contains("RIGHT_TO_LEFT"))
    }

    @Test
    fun splitPageIntoTwoRollsBackCleanlyWhenPdfRebuildFails() = runTest {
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
            documentsRootDir = tempFolder.newFolder("docs_split_fail_${System.nanoTime()}"),
            pdfBuilder = PdfBuilder(pdfBackend),
            imageProcessor = FakeImageProcessor(),
            clock = { 12_000L },
            idGenerator = generateSequence(1) { it + 1 }.map { "sp-$it" }.iterator()::next
        )
        val doc = repo.saveScannedDocument(
            title = "Safe Split",
            pageStreamProviders = listOf({ ByteArrayInputStream("double_page".toByteArray()) })
        ).getOrThrow()
        val p0 = repo.getPages(doc.id).single()

        failBuild = true
        val res = repo.splitPageIntoTwo(doc.id, p0.id, BookSplitOptions())
        assertTrue(res.isFailure)
        assertEquals(listOf(p0.id), repo.getPages(doc.id).map { it.id })
        assertTrue(File(p0.imagePath).exists())
    }

    @Test
    fun cropPagePerspectiveUpdatesOriginalDisplayResetsOcrAndPreservesBwPng() = runTest {
        val dao = FakeDocumentDao()
        val imgProc = FakeImageProcessor()
        val pdfBuilds = intArrayOf(0)
        val repo = createRepo(dao = dao, imageProcessor = imgProc, pdfBuildCount = pdfBuilds)

        val doc = repo.saveScannedDocument(
            title = "Crop Doc",
            pageStreamProviders = listOf({ ByteArrayInputStream("raw_skewed".toByteArray()) }),
            initialFilter = PageFilter.BW_DOCUMENT
        ).getOrThrow()
        val p0 = repo.getPages(doc.id).single()
        dao.upsertPage(p0.copy(ocrStatus = OcrStatus.DONE, ocrSource = OcrSource.MLKIT, rotationDegrees = 90))
        val oldDisplay = File(p0.imagePath)
        val oldOriginal = File(p0.originalImagePath)

        val cropped = repo.cropPagePerspective(
            documentId = doc.id,
            pageId = p0.id,
            quad = NormalizedQuad(
                NormalizedPoint(0.1f, 0.1f),
                NormalizedPoint(0.9f, 0.12f),
                NormalizedPoint(0.92f, 0.9f),
                NormalizedPoint(0.08f, 0.88f)
            ),
            rotationQuarterTurns = 1,
            qualityPreset = PdfQualityPreset.HIGH
        ).getOrThrow()

        assertEquals(OcrStatus.NONE, cropped.ocrStatus)
        assertEquals(OcrSource.NONE, cropped.ocrSource)
        assertEquals(0, cropped.rotationDegrees)
        assertEquals("png", File(cropped.imagePath).extension)
        assertEquals("WARP(rot=1):raw_skewed", File(cropped.originalImagePath).readText())
        assertEquals("BW_DOCUMENT:WARP(rot=1):raw_skewed", File(cropped.imagePath).readText())
        assertEquals(cropped.imagePath, repo.getDocumentById(doc.id)?.coverImagePath)
        assertFalse(oldDisplay.exists())
        assertFalse(oldOriginal.exists())
        assertEquals(2, pdfBuilds[0])
    }

    @Test
    fun saveIdCardDocumentAndSaveBookSpreadDocumentCreateExpectedPages() = runTest {
        val dao = FakeDocumentDao()
        val repo = createRepo(dao = dao)

        val front = tempFolder.newFile("front.jpg").apply { writeText("FRONT_ID") }
        val back = tempFolder.newFile("back.jpg").apply { writeText("BACK_ID") }

        val idDoc = repo.saveIdCardDocument(
            title = "261222_CCCD",
            frontFile = front,
            backFile = back,
            options = IdCardComposeOptions(watermarkEnabled = true, swapFrontAndBack = true)
        ).getOrThrow()

        assertEquals(1, idDoc.pageCount)
        val idPage = repo.getPages(idDoc.id).single()
        assertTrue(File(idPage.originalImagePath).readText().contains("IDCARD(A4_VERTICAL_CR80_ACTUAL,swap=true,wm=true):FRONT_ID|BACK_ID"))

        val s1 = tempFolder.newFile("spread1.jpg").apply { writeText("SPREAD_A") }
        val s2 = tempFolder.newFile("spread2.jpg").apply { writeText("SPREAD_B") }
        val bookDoc = repo.saveBookSpreadDocument(
            title = "Sách tách đôi",
            spreadFiles = listOf(s1, s2),
            options = BookSplitOptions(splitRatio = 0.5f, readingDirection = BookReadingDirection.LEFT_TO_RIGHT)
        ).getOrThrow()

        assertEquals(4, bookDoc.pageCount)
        val bookPages = repo.getPages(bookDoc.id)
        assertEquals(listOf(0, 1, 2, 3), bookPages.map { it.pageIndex })
        assertTrue(File(bookPages[0].originalImagePath).readText().contains("SPLIT_1"))
        assertTrue(File(bookPages[1].originalImagePath).readText().contains("SPLIT_2"))
        assertTrue(File(bookPages[2].originalImagePath).readText().contains("SPREAD_B"))
        assertTrue(File(bookPages[3].originalImagePath).readText().contains("SPREAD_B"))
    }

    @Test
    fun nonDestructiveAnnotationsAndAdjustmentsSurviveFilterChangesAnd90DegreeRotations() = runTest {
        val dao = FakeDocumentDao()
        val imgProc = FakeImageProcessor()
        val repo = createRepo(dao = dao, imageProcessor = imgProc)

        val doc = repo.saveScannedDocument(
            title = "Non-destructive Layer Doc",
            pageStreamProviders = listOf({ ByteArrayInputStream("CLEAN_ORIG".toByteArray()) }),
            initialFilter = PageFilter.ORIGINAL
        ).getOrThrow()
        val p0 = repo.getPages(doc.id).single()
        val sigFile = tempFolder.newFile("my_sig.png").apply { writeText("SIG_PNG") }

        val initialAnnotations = listOf(
            PageAnnotation.ImageStamp(
                id = "st_1",
                imagePath = sigFile.absolutePath,
                normCenterX = 0.80f,
                normCenterY = 0.90f,
                normWidth = 0.30f
            ),
            PageAnnotation.TextBox(
                id = "tb_1",
                text = "ĐÃ DUYỆT HỒ SƠ",
                normCenterX = 0.30f,
                normCenterY = 0.20f
            ),
            PageAnnotation.RedactBox(
                id = "rd_1",
                normCenterX = 0.50f,
                normCenterY = 0.50f,
                normWidth = 0.40f,
                normHeight = 0.06f,
                style = RedactStyle.MOSAIC_PIXELATE
            ),
            PageAnnotation.HighlightRect(
                id = "hl_1",
                normCenterX = 0.50f,
                normCenterY = 0.35f,
                normWidth = 0.55f,
                normHeight = 0.04f
            )
        )

        // 1. Lưu 4 chú thích không phá hủy lên trang
        val annotated = repo.savePageAnnotations(doc.id, p0.id, initialAnnotations).getOrThrow()
        assertEquals("CLEAN_ORIG", File(annotated.originalImagePath).readText())
        val savedAnns = PageAnnotationsCodec.decodeAnnotations(annotated.annotationsJson)
        assertEquals(4, savedAnns.size)
        val stagedStamp = savedAnns.filterIsInstance<PageAnnotation.ImageStamp>().single()
        assertTrue("Stamp PNG must be copied into document-owned annotations folder", File(stagedStamp.imagePath).exists())
        assertTrue(File(annotated.imagePath).readText().contains("+STAMP(SIG_PNG)+TEXT(ĐÃ DUYỆT HỒ SƠ)+REDACT(MOSAIC_PIXELATE)"))

        // 2. Đổi bộ lọc sang MAGIC_COLOR rồi BW_DOCUMENT -> KHÔNG BAO GIỜ mất chữ ký/chú thích!
        val magic = repo.applyPageFilter(p0.id, PageFilter.MAGIC_COLOR).getOrThrow()
        assertEquals(4, PageAnnotationsCodec.decodeAnnotations(magic.annotationsJson).size)
        assertEquals("CLEAN_ORIG", File(magic.originalImagePath).readText())
        assertTrue(File(magic.imagePath).readText().startsWith("MAGIC_COLOR:CLEAN_ORIG+STAMP(SIG_PNG)"))

        val bw = repo.applyPageFilter(p0.id, PageFilter.BW_DOCUMENT).getOrThrow()
        assertEquals("png", File(bw.imagePath).extension)
        assertEquals(4, PageAnnotationsCodec.decodeAnnotations(bw.annotationsJson).size)
        assertTrue(File(bw.imagePath).readText().startsWith("BW_DOCUMENT:CLEAN_ORIG+STAMP(SIG_PNG)"))

        // 3. Áp chỉnh sáng/tương phản -> vẫn giữ nguyên 100% cả filter lẫn 4 chú thích!
        val adj = ImageAdjustments(brightness = 12f, contrast = 1.15f, sharpnessOrThreshold = 0.25f)
        val adjusted = repo.applyManualAdjustments(doc.id, p0.id, adj).getOrThrow()
        assertEquals(adj, PageAnnotationsCodec.decodeAdjustments(adjusted.adjustmentsJson))
        assertEquals(4, PageAnnotationsCodec.decodeAnnotations(adjusted.annotationsJson).size)
        val adjRenderedText = File(adjusted.imagePath).readText()
        assertTrue(adjRenderedText.contains("ADJ(12,1.15,bw=true):BW_DOCUMENT:CLEAN_ORIG"))
        assertTrue(adjRenderedText.contains("+STAMP(SIG_PNG)+TEXT(ĐÃ DUYỆT HỒ SƠ)"))

        // 4. Xoay trang 90° CW -> tọa độ chữ ký & khung che tự động xoay theo, không mất bất kỳ lớp nào!
        val rotated = repo.rotatePage(p0.id, clockwise = true).getOrThrow()
        assertEquals(90, rotated.rotationDegrees)
        val rotatedAnns = PageAnnotationsCodec.decodeAnnotations(rotated.annotationsJson)
        assertEquals(4, rotatedAnns.size)
        val rotatedStamp = rotatedAnns.filterIsInstance<PageAnnotation.ImageStamp>().single()
        assertEquals(0.10f, rotatedStamp.normCenterX, 0.001f)
        assertEquals(0.80f, rotatedStamp.normCenterY, 0.001f)
        assertEquals(90f, rotatedStamp.rotationDeg, 0.001f)
        val rotatedRedact = rotatedAnns.filterIsInstance<PageAnnotation.RedactBox>().single()
        assertEquals(0.06f, rotatedRedact.normWidth, 0.001f)
        assertEquals(0.40f, rotatedRedact.normHeight, 0.001f)
        assertTrue(File(rotated.imagePath).readText().contains("CLEAN_ORIG:ROT90CW"))
        assertTrue(File(rotated.imagePath).readText().contains("+STAMP(SIG_PNG)"))

        // 5. Khôi phục trang gốc sạch -> xóa cả annotationsJson & adjustmentsJson và dọn file stamp mồ côi
        val restored = repo.restoreOriginalPage(doc.id, p0.id).getOrThrow()
        assertEquals("", restored.annotationsJson)
        assertEquals("", restored.adjustmentsJson)
        assertFalse("Orphaned staged stamp PNG should be cleaned up", File(stagedStamp.imagePath).exists())
    }

    @Test
    fun softDeleteTrash_restore_emptyTrash_and_autoPurgeAfter30DaysPreserveOrDeleteDiskFilesCorrectly() = runTest {
        val dao = FakeDocumentDao()
        var currentTimeMs = 1_000_000_000L
        val repo = DocumentRepository(
            documentDao = dao,
            documentsRootDir = tempFolder.newFolder("trash_docs"),
            pdfBuilder = PdfBuilder(object : PdfWriterBackend {
                override fun writePdf(imageFiles: List<File>, outputTempFile: File, marginPt: Float): Int {
                    outputTempFile.writeText("PDF=${imageFiles.size}")
                    return imageFiles.size
                }
            }),
            imageProcessor = FakeImageProcessor(),
            clock = { currentTimeMs }
        )

        val docA = repo.saveScannedDocument(
            title = "Hợp đồng A",
            pageStreamProviders = listOf { ByteArrayInputStream("pageA".toByteArray()) },
            folderName = "Công việc"
        ).getOrThrow()
        val docB = repo.saveScannedDocument(
            title = "Hóa đơn B",
            pageStreamProviders = listOf { ByteArrayInputStream("pageB".toByteArray()) },
            folderName = "Tài chính"
        ).getOrThrow()
        val docC = repo.saveScannedDocument(
            title = "Biên bản C",
            pageStreamProviders = listOf { ByteArrayInputStream("pageC".toByteArray()) },
            folderName = "Công việc"
        ).getOrThrow()

        assertEquals(3, repo.getDocumentCount())
        assertEquals(listOf("Công việc", "Tài chính"), repo.observeFolders().first())

        // 1. Soft Delete docB tại t0 -> ẩn khỏi thư viện chính & danh sách thư mục nhưng giữ nguyên 100% file đĩa
        val deletedAtB = currentTimeMs
        repo.moveDocumentToTrash(docB.id).getOrThrow()
        assertEquals(2, repo.getDocumentCount())
        assertEquals(listOf("Công việc"), repo.observeFolders().first())
        assertEquals(listOf(docB.id), repo.observeTrashedDocuments().first().map { it.id })
        assertEquals(1, repo.observeTrashedCount().first())
        assertTrue("Disk directory must stay intact while in Trash", repo.documentDirectory(docB.id).exists())
        assertEquals(30, DocumentRepository.computeRemainingTrashDays(deletedAtB, currentTimeMs))

        // 2. Sau 10 ngày: Soft Delete thêm docC, Khôi phục docB -> docB trở lại thư viện chính
        currentTimeMs += 10L * 24L * 60L * 60L * 1000L
        repo.moveDocumentToTrash(docC.id).getOrThrow()
        repo.restoreDocumentFromTrash(docB.id).getOrThrow()
        assertEquals(2, repo.getDocumentCount())
        assertTrue(repo.observeAllDocuments().first().any { it.id == docB.id })
        assertEquals(listOf(docC.id), repo.observeTrashedDocuments().first().map { it.id })

        // 3. Thêm 15 ngày nữa (docC mới ở Thùng rác 15 ngày < 30 ngày) -> purgeExpiredTrash không xóa docC!
        currentTimeMs += 15L * 24L * 60L * 60L * 1000L
        assertEquals(0, repo.purgeExpiredTrash().getOrThrow())
        assertTrue(repo.documentDirectory(docC.id).exists())
        assertEquals(15, DocumentRepository.computeRemainingTrashDays(docC.createdAt + 10L * 86_400_000L, currentTimeMs))

        // 4. Thêm 16 ngày nữa (docC đã quá 31 ngày > 30 ngày) -> purgeExpiredTrash tự động dọn sạch DB + file đĩa!
        currentTimeMs += 16L * 24L * 60L * 60L * 1000L
        val purgedCount = repo.purgeExpiredTrash().getOrThrow()
        assertEquals(1, purgedCount)
        assertNull(repo.getDocumentById(docC.id))
        assertFalse("Expired trash directory must be deleted from disk", repo.documentDirectory(docC.id).exists())
        assertEquals(0, repo.observeTrashedCount().first())

        // 5. Dọn sạch Thùng rác thủ công (emptyTrash)
        repo.moveDocumentToTrash(docA.id).getOrThrow()
        assertEquals(1, repo.emptyTrash().getOrThrow())
        assertNull(repo.getDocumentById(docA.id))
        assertFalse(repo.documentDirectory(docA.id).exists())
    }

    @Test
    fun batchRotatePagesAndDeletePagesBlockDeletingLastPageAndRebuildPdfOnce() = runTest {
        val dao = FakeDocumentDao()
        val pdfBuilds = intArrayOf(0)
        val repo = createRepo(dao = dao, pdfBuildCount = pdfBuilds)

        val doc = repo.saveScannedDocument(
            title = "Hồ sơ 3 trang",
            pageStreamProviders = listOf(
                { ByteArrayInputStream("p1".toByteArray()) },
                { ByteArrayInputStream("p2".toByteArray()) },
                { ByteArrayInputStream("p3".toByteArray()) }
            )
        ).getOrThrow()
        val pages = repo.getPages(doc.id)
        val buildsAfterCreate = pdfBuilds[0]

        // Xoay hàng loạt 2 trang -> chỉ rebuild PDF đúng 1 lần ở cuối
        val rotated = repo.rotatePages(
            documentId = doc.id,
            pageIds = setOf(pages[0].id, pages[2].id),
            clockwise = true
        ).getOrThrow()
        assertEquals(90, rotated[0].rotationDegrees)
        assertEquals(0, rotated[1].rotationDegrees)
        assertEquals(90, rotated[2].rotationDegrees)
        assertEquals(buildsAfterCreate + 1, pdfBuilds[0])

        // Chặn xóa sạch cả 3 trang cuối
        val rejectAll = repo.deletePages(
            documentId = doc.id,
            pageIds = pages.map { it.id }.toSet()
        )
        assertTrue("Must block deleting all pages", rejectAll.isFailure)
        assertEquals(3, repo.getPages(doc.id).size)

        // Xóa hàng loạt 2 trang -> còn lại 1 trang được đánh lại pageIndex = 0
        val remaining = repo.deletePages(
            documentId = doc.id,
            pageIds = setOf(pages[0].id, pages[1].id)
        ).getOrThrow()
        assertEquals(1, remaining.size)
        assertEquals(pages[2].id, remaining[0].id)
        assertEquals(0, remaining[0].pageIndex)
        assertEquals(1, repo.getDocumentById(doc.id)?.pageCount)
    }
}
