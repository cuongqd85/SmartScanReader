package com.smartscan.reader.data.repository

import com.smartscan.reader.data.local.dao.DocumentDao
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.OcrSource
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.SourceType
import com.smartscan.reader.domain.scanner.DefaultPageQualityAnalyzer
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import com.smartscan.reader.domain.scanner.ImageQualityResult
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PageQualityAnalyzer
import com.smartscan.reader.domain.scanner.PdfBuilder
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class DocumentRepository(
    private val documentDao: DocumentDao,
    val documentsRootDir: File,
    private val pdfBuilder: PdfBuilder = PdfBuilder(),
    private val imageProcessor: PageImageProcessor = DefaultPageImageProcessor,
    private val qualityAnalyzer: PageQualityAnalyzer = DefaultPageQualityAnalyzer,
    private val clock: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    fun observeAllDocuments(): Flow<List<DocumentEntity>> = documentDao.observeAllDocuments()

    fun observeDocument(documentId: String): Flow<DocumentEntity?> =
        documentDao.observeDocument(documentId)

    fun observeFolders(): Flow<List<String>> = documentDao.observeFolders()

    fun observePages(documentId: String): Flow<List<PageEntity>> =
        documentDao.observePages(documentId)

    suspend fun getDocumentById(documentId: String): DocumentEntity? = withContext(ioDispatcher) {
        documentDao.getDocumentById(documentId)
    }

    suspend fun getDocumentCount(): Int = withContext(ioDispatcher) {
        documentDao.count()
    }

    suspend fun getPages(documentId: String): List<PageEntity> = withContext(ioDispatcher) {
        documentDao.getPagesByDocument(documentId)
    }

    fun documentDirectory(documentId: String): File = File(documentsRootDir, documentId)

    fun newDocumentId(): String = idGenerator()

    suspend fun saveScannedDocument(
        title: String,
        pageStreamProviders: List<() -> InputStream?>,
        pdfStreamProvider: (() -> InputStream?)? = null,
        folderName: String = "",
        initialFilter: PageFilter = PageFilter.ORIGINAL,
        autoDeskew: Boolean = false,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.HIGH,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<DocumentEntity> = withContext(ioDispatcher) {
        runCatching {
            require(pageStreamProviders.isNotEmpty()) { "Không có trang ảnh nào từ máy quét" }
            val documentId = idGenerator()
            val docDir = documentDirectory(documentId)
            val pagesDir = File(docDir, "pages").apply { mkdirs() }
            val originalsDir = File(pagesDir, "originals").apply { mkdirs() }
            val pdfFile = File(docDir, "document.pdf")
            val now = clock()
            val total = pageStreamProviders.size

            try {
                // Ghi ảnh gốc tuần tự theo đúng thứ tự ID/stream để tránh race trên ContentResolver,
                // sau đó xử lý lọc ảnh + căn thẳng + đo độ nét song song giới hạn 2 luồng (Semaphore(2)).
                val staged = pageStreamProviders.mapIndexed { index, openStream ->
                    val pageId = idGenerator()
                    val originalFile = File(originalsDir, "$pageId.jpg")
                    openStream()?.use { input ->
                        originalFile.outputStream().use { output ->
                            input.copyTo(output)
                            output.flush()
                        }
                    } ?: error("Không thể đọc ảnh trang ${index + 1}")
                    Triple(index, pageId, originalFile)
                }

                val completedCount = AtomicInteger(0)
                val pages = ImageFilterProcessor.mapConcurrentlyBounded(
                    items = staged,
                    maxConcurrency = ImageFilterProcessor.MAX_PARALLEL_PAGES
                ) { _, (index, pageId, originalFile) ->
                    // Phân tích trên ảnh gốc để cảnh báo chính xác ảnh mờ quang học / thiếu sáng / nhỏ.
                    val quality = qualityAnalyzer.analyzeFile(originalFile)

                    val displayFile = File(pagesDir, "${pageId}_v$now.jpg")
                    val deskewAngle = if (autoDeskew) {
                        imageProcessor.autoDeskewIfNeeded(originalFile, displayFile)
                    } else {
                        0f
                    }
                    val imageSize = when {
                        deskewAngle != 0f && initialFilter == PageFilter.ORIGINAL -> {
                            imageProcessor.readImageSize(displayFile)
                        }
                        deskewAngle != 0f -> {
                            imageProcessor.renderFilteredPage(displayFile, displayFile, initialFilter)
                        }
                        initialFilter == PageFilter.ORIGINAL -> {
                            originalFile.copyTo(displayFile, overwrite = true)
                            imageProcessor.readImageSize(displayFile)
                        }
                        else -> {
                            imageProcessor.renderFilteredPage(originalFile, displayFile, initialFilter)
                        }
                    }
                    onProgress(completedCount.incrementAndGet(), total)

                    PageEntity(
                        id = pageId,
                        documentId = documentId,
                        pageIndex = index,
                        imagePath = displayFile.absolutePath,
                        originalImagePath = originalFile.absolutePath,
                        filterType = initialFilter.name,
                        rotationDegrees = 0,
                        imageWidth = imageSize.width,
                        imageHeight = imageSize.height,
                        qualityScore = quality?.score ?: ImageQualityResult.UNANALYZED_SCORE,
                        qualityIssues = quality?.serializedIssues.orEmpty()
                    )
                }

                // Nếu giữ nguyên ảnh gốc và ML Kit đã tạo PDF sẵn (và không chọn nén nhẹ/cân bằng khác) thì sao chép thẳng cho nhanh.
                var copiedScannerPdf = false
                if (initialFilter == PageFilter.ORIGINAL &&
                    !autoDeskew &&
                    qualityPreset == PdfQualityPreset.HIGH &&
                    pdfStreamProvider != null
                ) {
                    val stream = pdfStreamProvider()
                    if (stream != null) {
                        stream.use { input ->
                            pdfFile.outputStream().use { output ->
                                input.copyTo(output)
                                output.flush()
                            }
                        }
                        copiedScannerPdf = pdfFile.exists() && pdfFile.length() > 0L
                    }
                }
                if (!copiedScannerPdf) {
                    pdfBuilder.buildPdf(
                        imageFiles = pages.map { File(it.imagePath) },
                        outputFile = pdfFile,
                        qualityPreset = qualityPreset
                    ).getOrThrow()
                }

                val cleanTitle = title.trim().ifEmpty { "Tài liệu scan" }
                val document = DocumentEntity(
                    id = documentId,
                    title = cleanTitle,
                    pdfPath = pdfFile.absolutePath,
                    coverImagePath = pages.first().imagePath,
                    pageCount = pages.size,
                    sourceType = SourceType.SCAN,
                    folderName = folderName.trim(),
                    createdAt = now,
                    updatedAt = now
                )
                documentDao.insertDocumentWithPages(document, pages)
                document
            } catch (e: Throwable) {
                docDir.deleteRecursively()
                throw e
            }
        }
    }

    suspend fun saveImportedPdf(
        imported: ImportedPdfResult,
        folderName: String = ""
    ): Result<DocumentEntity> = withContext(ioDispatcher) {
        runCatching {
            require(imported.pages.isNotEmpty()) { "File PDF không chứa trang nào" }
            val now = clock()
            val pages = imported.pages.map { data ->
                PageEntity(
                    id = data.pageId,
                    documentId = imported.documentId,
                    pageIndex = data.pageIndex,
                    imagePath = data.imagePath,
                    originalImagePath = data.originalImagePath,
                    filterType = PageFilter.ORIGINAL.name,
                    rotationDegrees = 0,
                    imageWidth = data.width,
                    imageHeight = data.height
                )
            }
            val document = DocumentEntity(
                id = imported.documentId,
                title = imported.title.trim().ifEmpty { "Tài liệu PDF" },
                pdfPath = imported.pdfPath,
                coverImagePath = pages.first().imagePath,
                pageCount = pages.size,
                sourceType = SourceType.IMPORT,
                folderName = folderName.trim(),
                createdAt = now,
                updatedAt = now
            )
            documentDao.insertDocumentWithPages(document, pages)
            document
        }
    }

    suspend fun appendScannedPages(
        documentId: String,
        pageStreamProviders: List<() -> InputStream?>,
        initialFilter: PageFilter = PageFilter.ORIGINAL,
        autoDeskew: Boolean = false,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<List<PageEntity>> = withContext(ioDispatcher) {
        runCatching {
            require(pageStreamProviders.isNotEmpty()) { "Không có trang ảnh mới để thêm" }
            val document = documentDao.getDocumentById(documentId)
                ?: error("Không tìm thấy tài liệu")
            val existingPages = documentDao.getPagesByDocument(documentId)
            val docDir = documentDirectory(documentId)
            val pagesDir = File(docDir, "pages").apply { mkdirs() }
            val originalsDir = File(pagesDir, "originals").apply { mkdirs() }
            val pdfFile = File(document.pdfPath.ifEmpty { File(docDir, "document.pdf").absolutePath })
            val now = clock()
            val startIndex = existingPages.size
            val newPages = mutableListOf<PageEntity>()

            try {
                val staged = pageStreamProviders.mapIndexed { idx, openStream ->
                    val pageId = idGenerator()
                    val originalFile = File(originalsDir, "$pageId.jpg")
                    openStream()?.use { input ->
                        originalFile.outputStream().use { output ->
                            input.copyTo(output)
                            output.flush()
                        }
                    } ?: error("Không thể đọc ảnh trang mới ${idx + 1}")
                    Triple(idx, pageId, originalFile)
                }

                val completedCount = AtomicInteger(0)
                val totalNew = staged.size
                val processedPages = ImageFilterProcessor.mapConcurrentlyBounded(
                    items = staged,
                    maxConcurrency = ImageFilterProcessor.MAX_PARALLEL_PAGES
                ) { _, (idx, pageId, originalFile) ->
                    val quality = qualityAnalyzer.analyzeFile(originalFile)

                    val displayFile = File(pagesDir, "${pageId}_v$now.jpg")
                    val deskewAngle = if (autoDeskew) {
                        imageProcessor.autoDeskewIfNeeded(originalFile, displayFile)
                    } else {
                        0f
                    }
                    val size = when {
                        deskewAngle != 0f && initialFilter == PageFilter.ORIGINAL -> {
                            imageProcessor.readImageSize(displayFile)
                        }
                        deskewAngle != 0f -> {
                            imageProcessor.renderFilteredPage(displayFile, displayFile, initialFilter)
                        }
                        initialFilter == PageFilter.ORIGINAL -> {
                            originalFile.copyTo(displayFile, overwrite = true)
                            imageProcessor.readImageSize(displayFile)
                        }
                        else -> {
                            imageProcessor.renderFilteredPage(originalFile, displayFile, initialFilter)
                        }
                    }
                    onProgress(completedCount.incrementAndGet(), totalNew)
                    PageEntity(
                        id = pageId,
                        documentId = documentId,
                        pageIndex = startIndex + idx,
                        imagePath = displayFile.absolutePath,
                        originalImagePath = originalFile.absolutePath,
                        filterType = initialFilter.name,
                        rotationDegrees = 0,
                        imageWidth = size.width,
                        imageHeight = size.height,
                        qualityScore = quality?.score ?: ImageQualityResult.UNANALYZED_SCORE,
                        qualityIssues = quality?.serializedIssues.orEmpty()
                    )
                }
                newPages.addAll(processedPages)

                val allPages = existingPages + newPages
                pdfBuilder.buildPdf(allPages.map { File(it.imagePath) }, pdfFile, qualityPreset = qualityPreset).getOrThrow()
                documentDao.upsertPages(newPages)
                documentDao.updateDocumentMeta(
                    documentId = documentId,
                    pdfPath = pdfFile.absolutePath,
                    coverImagePath = allPages.first().imagePath,
                    pageCount = allPages.size,
                    updatedAt = now
                )
                allPages
            } catch (e: Throwable) {
                newPages.forEach {
                    File(it.imagePath).delete()
                    File(it.originalImagePath).delete()
                }
                throw e
            }
        }
    }

    suspend fun applyPageFilter(
        pageId: String,
        filter: PageFilter,
        rebuildPdfNow: Boolean = true,
        reanalyzeQuality: Boolean = false
    ): Result<PageEntity> = withContext(ioDispatcher) {
        runCatching {
            val page = documentDao.getPageById(pageId) ?: error("Không tìm thấy trang tài liệu")
            val updatedPage = renderPageWithFilter(page, filter)
            val finalPage = if (reanalyzeQuality) {
                val quality = qualityAnalyzer.analyzeFile(File(updatedPage.imagePath))
                if (quality != null) {
                    documentDao.updatePageQuality(updatedPage.id, quality.score, quality.serializedIssues)
                    updatedPage.copy(
                        qualityScore = quality.score,
                        qualityIssues = quality.serializedIssues
                    )
                } else {
                    updatedPage
                }
            } else {
                updatedPage
            }
            if (rebuildPdfNow) {
                rebuildDocumentPdf(page.documentId).getOrThrow()
            }
            finalPage
        }
    }

    suspend fun replacePage(
        documentId: String,
        pageId: String,
        newImageStreamProvider: () -> InputStream?,
        filterOverride: PageFilter? = null,
        autoDeskew: Boolean = false
    ): Result<PageEntity> = withContext(ioDispatcher) {
        runCatching {
            val document = documentDao.getDocumentById(documentId)
                ?: error("Không tìm thấy tài liệu")
            val allPages = documentDao.getPagesByDocument(documentId)
            val targetIndex = allPages.indexOfFirst { it.id == pageId }
            require(targetIndex >= 0) { "Không tìm thấy trang cần thay thế" }
            val existingPage = allPages[targetIndex]

            val docDir = documentDirectory(documentId)
            val pagesDir = File(docDir, "pages").apply { mkdirs() }
            val originalsDir = File(pagesDir, "originals").apply { mkdirs() }
            val stamp = clock()
            val newOriginalFile = File(originalsDir, "${pageId}_r$stamp.jpg")
            val targetFilter = filterOverride ?: PageFilter.fromName(existingPage.filterType)
            val newDisplayFile = File(pagesDir, "${pageId}_${targetFilter.name.lowercase()}_$stamp.jpg")

            try {
                newImageStreamProvider()?.use { input ->
                    newOriginalFile.outputStream().use { output ->
                        input.copyTo(output)
                        output.flush()
                    }
                } ?: error("Không thể đọc ảnh trang thay thế")

                val quality = qualityAnalyzer.analyzeFile(newOriginalFile)
                val qualityScore = quality?.score ?: ImageQualityResult.UNANALYZED_SCORE
                val qualityIssues = quality?.serializedIssues.orEmpty()

                val deskewAngle = if (autoDeskew) {
                    imageProcessor.autoDeskewIfNeeded(newOriginalFile, newDisplayFile)
                } else {
                    0f
                }
                val size = when {
                    deskewAngle != 0f && targetFilter == PageFilter.ORIGINAL -> {
                        imageProcessor.readImageSize(newDisplayFile)
                    }
                    deskewAngle != 0f -> {
                        imageProcessor.renderFilteredPage(newDisplayFile, newDisplayFile, targetFilter)
                    }
                    targetFilter == PageFilter.ORIGINAL -> {
                        newOriginalFile.copyTo(newDisplayFile, overwrite = true)
                        imageProcessor.readImageSize(newDisplayFile)
                    }
                    else -> {
                        imageProcessor.renderFilteredPage(newOriginalFile, newDisplayFile, targetFilter)
                    }
                }

                val updatedPage = existingPage.copy(
                    imagePath = newDisplayFile.absolutePath,
                    originalImagePath = newOriginalFile.absolutePath,
                    filterType = targetFilter.name,
                    rotationDegrees = 0,
                    imageWidth = size.width,
                    imageHeight = size.height,
                    qualityScore = qualityScore,
                    qualityIssues = qualityIssues,
                    ocrStatus = OcrStatus.NONE,
                    ocrSource = OcrSource.NONE
                )

                val rebuiltPages = allPages.toMutableList().apply {
                    set(targetIndex, updatedPage)
                }
                val pdfFile = File(
                    document.pdfPath.ifEmpty { File(docDir, "document.pdf").absolutePath }
                )
                pdfBuilder.buildPdf(rebuiltPages.map { File(it.imagePath) }, pdfFile).getOrThrow()

                documentDao.replacePageImageAndQuality(
                    pageId = pageId,
                    imagePath = updatedPage.imagePath,
                    originalImagePath = updatedPage.originalImagePath,
                    filterType = updatedPage.filterType,
                    rotationDegrees = 0,
                    width = updatedPage.imageWidth,
                    height = updatedPage.imageHeight,
                    qualityScore = updatedPage.qualityScore,
                    qualityIssues = updatedPage.qualityIssues,
                    ocrStatus = OcrStatus.NONE,
                    ocrSource = OcrSource.NONE
                )
                documentDao.updateDocumentMeta(
                    documentId = documentId,
                    pdfPath = pdfFile.absolutePath,
                    coverImagePath = rebuiltPages.first().imagePath,
                    pageCount = rebuiltPages.size,
                    updatedAt = stamp
                )

                val oldDisplayFile = File(existingPage.imagePath)
                if (oldDisplayFile.absolutePath != newDisplayFile.absolutePath &&
                    oldDisplayFile.absolutePath != newOriginalFile.absolutePath
                ) {
                    oldDisplayFile.delete()
                }
                if (existingPage.originalImagePath.isNotBlank()) {
                    val oldOriginalFile = File(existingPage.originalImagePath)
                    if (oldOriginalFile.absolutePath != newOriginalFile.absolutePath &&
                        oldOriginalFile.absolutePath != newDisplayFile.absolutePath
                    ) {
                        oldOriginalFile.delete()
                    }
                }
                updatedPage
            } catch (e: Throwable) {
                newDisplayFile.delete()
                newOriginalFile.delete()
                throw e
            }
        }
    }

    suspend fun applyFilterToAllPages(
        documentId: String,
        filter: PageFilter,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<Unit> = withContext(ioDispatcher) {
        runCatching {
            val pages = documentDao.getPagesByDocument(documentId)
            require(pages.isNotEmpty()) { "Tài liệu chưa có trang nào" }
            applyFilterToPagesInternal(
                documentId = documentId,
                targetPages = pages,
                filter = filter,
                reanalyzeQuality = false,
                forceReapply = false,
                onProgress = onProgress
            )
            Unit
        }
    }

    suspend fun applyFilterToPages(
        documentId: String,
        pageIds: Set<String>,
        filter: PageFilter,
        reanalyzeQuality: Boolean = false,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<Int> = withContext(ioDispatcher) {
        runCatching {
            val pages = documentDao.getPagesByDocument(documentId)
                .filter { it.id in pageIds }
            if (pages.isEmpty()) return@runCatching 0
            applyFilterToPagesInternal(
                documentId = documentId,
                targetPages = pages,
                filter = filter,
                reanalyzeQuality = reanalyzeQuality,
                forceReapply = reanalyzeQuality,
                onProgress = onProgress
            )
        }
    }

    private suspend fun applyFilterToPagesInternal(
        documentId: String,
        targetPages: List<PageEntity>,
        filter: PageFilter,
        reanalyzeQuality: Boolean,
        forceReapply: Boolean,
        onProgress: (current: Int, total: Int) -> Unit
    ): Int {
        val total = targetPages.size
        val completedCount = AtomicInteger(0)
        val stamp = clock()
        val pagesDir = File(documentDirectory(documentId), "pages").apply { mkdirs() }

        // Render ảnh lọc + phân tích độ nét song song giới hạn 2 luồng (Semaphore(2)) để tránh OOM,
        // sau đó ghi Room tuần tự để đảm bảo không xảy ra race condition.
        val rendered = ImageFilterProcessor.mapConcurrentlyBounded(
            items = targetPages,
            maxConcurrency = ImageFilterProcessor.MAX_PARALLEL_PAGES
        ) { _, page ->
            val outcome = if (!forceReapply && page.filterType == filter.name) {
                null
            } else {
                val originalPath = page.originalImagePath.ifEmpty { page.imagePath }
                val originalFile = File(originalPath)
                require(originalFile.exists()) { "Không tìm thấy ảnh gốc của trang ${page.pageIndex + 1}" }
                val ext = if (filter == PageFilter.ORIGINAL && originalFile.extension.equals("png", true)) {
                    "png"
                } else {
                    "jpg"
                }
                val newDisplayFile = File(pagesDir, "${page.id}_${filter.name.lowercase()}_$stamp.$ext")
                val size = imageProcessor.renderFilteredPage(originalFile, newDisplayFile, filter)
                val quality = if (reanalyzeQuality) qualityAnalyzer.analyzeFile(newDisplayFile) else null
                Triple(
                    page.copy(
                        imagePath = newDisplayFile.absolutePath,
                        originalImagePath = originalPath,
                        filterType = filter.name,
                        imageWidth = size.width,
                        imageHeight = size.height,
                        qualityScore = quality?.score ?: page.qualityScore,
                        qualityIssues = quality?.serializedIssues ?: page.qualityIssues
                    ),
                    File(page.imagePath),
                    originalFile
                )
            }
            onProgress(completedCount.incrementAndGet(), total)
            outcome
        }

        var updatedCount = 0
        rendered.filterNotNull().forEach { (updatedPage, oldDisplayFile, originalFile) ->
            documentDao.updatePageImageAndFilter(
                pageId = updatedPage.id,
                imagePath = updatedPage.imagePath,
                originalImagePath = updatedPage.originalImagePath,
                filterType = updatedPage.filterType,
                rotationDegrees = updatedPage.rotationDegrees,
                width = updatedPage.imageWidth,
                height = updatedPage.imageHeight
            )
            if (reanalyzeQuality && updatedPage.qualityScore >= 0) {
                documentDao.updatePageQuality(
                    pageId = updatedPage.id,
                    qualityScore = updatedPage.qualityScore,
                    qualityIssues = updatedPage.qualityIssues
                )
            }
            if (oldDisplayFile.absolutePath != originalFile.absolutePath &&
                oldDisplayFile.absolutePath != updatedPage.imagePath
            ) {
                oldDisplayFile.delete()
            }
            updatedCount++
        }
        rebuildDocumentPdf(documentId).getOrThrow()
        return updatedCount
    }

    private suspend fun renderPageWithFilter(
        page: PageEntity,
        filter: PageFilter
    ): PageEntity {
        val originalPath = page.originalImagePath.ifEmpty { page.imagePath }
        val originalFile = File(originalPath)
        require(originalFile.exists()) { "Không tìm thấy ảnh gốc của trang ${page.pageIndex + 1}" }

        val pagesDir = File(documentDirectory(page.documentId), "pages").apply { mkdirs() }
        val ext = if (filter == PageFilter.ORIGINAL && originalFile.extension.equals("png", true)) {
            "png"
        } else {
            "jpg"
        }
        val stamp = clock()
        val newDisplayFile = File(pagesDir, "${page.id}_${filter.name.lowercase()}_$stamp.$ext")
        val size = imageProcessor.renderFilteredPage(originalFile, newDisplayFile, filter)

        val oldDisplayFile = File(page.imagePath)
        documentDao.updatePageImageAndFilter(
            pageId = page.id,
            imagePath = newDisplayFile.absolutePath,
            originalImagePath = originalPath,
            filterType = filter.name,
            rotationDegrees = page.rotationDegrees,
            width = size.width,
            height = size.height
        )
        if (page.pageIndex == 0) {
            val doc = documentDao.getDocumentById(page.documentId)
            if (doc != null) {
                documentDao.updateDocumentMeta(
                    documentId = doc.id,
                    pdfPath = doc.pdfPath,
                    coverImagePath = newDisplayFile.absolutePath,
                    pageCount = doc.pageCount,
                    updatedAt = stamp
                )
            }
        }
        if (oldDisplayFile.absolutePath != originalFile.absolutePath &&
            oldDisplayFile.absolutePath != newDisplayFile.absolutePath
        ) {
            oldDisplayFile.delete()
        }
        return page.copy(
            imagePath = newDisplayFile.absolutePath,
            originalImagePath = originalPath,
            filterType = filter.name,
            imageWidth = size.width,
            imageHeight = size.height
        )
    }

    suspend fun rotatePage(
        pageId: String,
        clockwise: Boolean = true,
        rebuildPdfNow: Boolean = true
    ): Result<PageEntity> = withContext(ioDispatcher) {
        runCatching {
            val page = documentDao.getPageById(pageId) ?: error("Không tìm thấy trang tài liệu")
            val originalPath = page.originalImagePath.ifEmpty { page.imagePath }
            val originalFile = File(originalPath)
            require(originalFile.exists()) { "Không tìm thấy ảnh gốc để xoay" }

            // Xoay ảnh gốc trước, sau đó render lại đúng bộ lọc hiện tại để không giảm chất lượng.
            imageProcessor.rotateImageFile(originalFile, originalFile, clockwise)
            val newRotation = ((page.rotationDegrees + if (clockwise) 90 else -90) % 360 + 360) % 360
            val currentFilter = PageFilter.fromName(page.filterType)
            val pagesDir = File(documentDirectory(page.documentId), "pages").apply { mkdirs() }
            val ext = if (currentFilter == PageFilter.ORIGINAL && originalFile.extension.equals("png", true)) {
                "png"
            } else {
                "jpg"
            }
            val stamp = clock()
            val newDisplayFile = File(pagesDir, "${page.id}_r${newRotation}_$stamp.$ext")
            val size = imageProcessor.renderFilteredPage(originalFile, newDisplayFile, currentFilter)

            val oldDisplayFile = File(page.imagePath)
            documentDao.updatePageImageAndFilter(
                pageId = page.id,
                imagePath = newDisplayFile.absolutePath,
                originalImagePath = originalPath,
                filterType = currentFilter.name,
                rotationDegrees = newRotation,
                width = size.width,
                height = size.height
            )
            if (page.pageIndex == 0) {
                val doc = documentDao.getDocumentById(page.documentId)
                if (doc != null) {
                    documentDao.updateDocumentMeta(
                        documentId = doc.id,
                        pdfPath = doc.pdfPath,
                        coverImagePath = newDisplayFile.absolutePath,
                        pageCount = doc.pageCount,
                        updatedAt = stamp
                    )
                }
            }
            if (oldDisplayFile.absolutePath != originalFile.absolutePath &&
                oldDisplayFile.absolutePath != newDisplayFile.absolutePath
            ) {
                oldDisplayFile.delete()
            }
            if (rebuildPdfNow) {
                rebuildDocumentPdf(page.documentId).getOrThrow()
            }
            page.copy(
                imagePath = newDisplayFile.absolutePath,
                originalImagePath = originalPath,
                rotationDegrees = newRotation,
                imageWidth = size.width,
                imageHeight = size.height
            )
        }
    }

    suspend fun deletePage(documentId: String, pageId: String): Result<List<PageEntity>> =
        withContext(ioDispatcher) {
            runCatching {
                val document = documentDao.getDocumentById(documentId)
                    ?: error("Không tìm thấy tài liệu")
                val pages = documentDao.getPagesByDocument(documentId)
                require(pages.size > 1) {
                    "Không thể xóa trang cuối cùng. Hãy xóa cả tài liệu nếu bạn muốn."
                }
                val target = pages.firstOrNull { it.id == pageId }
                    ?: error("Không tìm thấy trang cần xóa")
                val remaining = pages.filterNot { it.id == pageId }
                val pdfFile = File(
                    document.pdfPath.ifEmpty { File(documentDirectory(documentId), "document.pdf").absolutePath }
                )
                pdfBuilder.buildPdf(remaining.map { File(it.imagePath) }, pdfFile).getOrThrow()

                val reindexed = documentDao.deletePageAndReindex(
                    documentId = documentId,
                    pageId = pageId,
                    pdfPath = pdfFile.absolutePath,
                    updatedAt = clock()
                )
                File(target.imagePath).delete()
                if (target.originalImagePath.isNotEmpty()) {
                    File(target.originalImagePath).delete()
                }
                reindexed
            }
        }

    suspend fun reorderPages(
        documentId: String,
        orderedPageIds: List<String>
    ): Result<List<PageEntity>> = withContext(ioDispatcher) {
        runCatching {
            val document = documentDao.getDocumentById(documentId)
                ?: error("Không tìm thấy tài liệu")
            val currentPages = documentDao.getPagesByDocument(documentId)
            require(currentPages.isNotEmpty()) { "Tài liệu không có trang ảnh nào" }
            require(orderedPageIds.size == currentPages.size) {
                "Danh sách sắp xếp trang không đầy đủ"
            }
            val currentIds = currentPages.map { it.id }
            val orderedIdSet = orderedPageIds.toSet()
            require(orderedIdSet.size == orderedPageIds.size && orderedIdSet == currentIds.toSet()) {
                "Danh sách sắp xếp trang chứa trang bị trùng hoặc không hợp lệ"
            }
            if (orderedPageIds == currentIds) {
                return@runCatching currentPages
            }

            val pageById = currentPages.associateBy { it.id }
            val reorderedPages = orderedPageIds.mapIndexed { idx, pageId ->
                pageById.getValue(pageId).copy(pageIndex = idx)
            }
            val pdfFile = File(
                document.pdfPath.ifEmpty { File(documentDirectory(documentId), "document.pdf").absolutePath }
            )
            // Tái tạo PDF trước khi cập nhật Room để đảm bảo an toàn nếu ghi file thất bại.
            pdfBuilder.buildPdf(reorderedPages.map { File(it.imagePath) }, pdfFile).getOrThrow()

            documentDao.reorderPagesAndUpdateMeta(
                documentId = documentId,
                orderedPageIds = orderedPageIds,
                pdfPath = pdfFile.absolutePath,
                updatedAt = clock()
            )
        }
    }

    suspend fun rebuildDocumentPdf(
        documentId: String,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
    ): Result<File> = withContext(ioDispatcher) {
        runCatching {
            val document = documentDao.getDocumentById(documentId)
                ?: error("Không tìm thấy tài liệu")
            val pages = documentDao.getPagesByDocument(documentId)
            require(pages.isNotEmpty()) { "Tài liệu không có trang ảnh nào" }
            val pdfFile = File(
                document.pdfPath.ifEmpty { File(documentDirectory(documentId), "document.pdf").absolutePath }
            )
            val built = pdfBuilder.buildPdf(
                imageFiles = pages.map { File(it.imagePath) },
                outputFile = pdfFile,
                qualityPreset = qualityPreset
            ).getOrThrow()
            documentDao.updateDocumentMeta(
                documentId = documentId,
                pdfPath = built.absolutePath,
                coverImagePath = pages.first().imagePath,
                pageCount = pages.size,
                updatedAt = clock()
            )
            built
        }
    }

    suspend fun exportCompressedPdf(
        documentId: String,
        outputFile: File,
        qualityPreset: PdfQualityPreset
    ): Result<File> = withContext(ioDispatcher) {
        runCatching {
            val pages = documentDao.getPagesByDocument(documentId)
            require(pages.isNotEmpty()) { "Tài liệu không có trang ảnh nào" }
            pdfBuilder.buildPdf(
                imageFiles = pages.map { File(it.imagePath) },
                outputFile = outputFile,
                qualityPreset = qualityPreset
            ).getOrThrow()
        }
    }

    suspend fun mergeDocuments(
        documentIds: List<String>,
        newTitle: String,
        folderName: String = "",
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<DocumentEntity> = withContext(ioDispatcher) {
        runCatching {
            val distinctIds = documentIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            require(distinctIds.size >= 2) {
                "Vui lòng chọn ít nhất 2 tài liệu để gộp thành 1 PDF mới."
            }
            val cleanTitle = newTitle.trim().ifEmpty { "Tài liệu gộp (${distinctIds.size})" }
            val sourceDocs = distinctIds.map { docId ->
                documentDao.getDocumentById(docId)
                    ?: error("Không tìm thấy một trong các tài liệu đã chọn.")
            }
            val sourcePages = sourceDocs.flatMap { doc ->
                val pages = documentDao.getPagesByDocument(doc.id).sortedBy { it.pageIndex }
                require(pages.isNotEmpty()) {
                    "Tài liệu \"${doc.title}\" chưa có trang ảnh nào để gộp."
                }
                pages
            }
            require(sourcePages.isNotEmpty()) { "Không có trang nào để gộp." }

            val mergedDocId = idGenerator()
            val mergedDir = documentDirectory(mergedDocId)
            val pagesDir = File(mergedDir, "pages").apply { mkdirs() }
            val originalsDir = File(pagesDir, "originals").apply { mkdirs() }
            val pdfFile = File(mergedDir, "document.pdf")
            val now = clock()
            val total = sourcePages.size
            val preAllocated = sourcePages.mapIndexed { idx, srcPage ->
                Triple(idx, idGenerator(), srcPage)
            }

            try {
                val completed = AtomicInteger(0)
                val mergedPages = ImageFilterProcessor.mapConcurrentlyBounded(
                    items = preAllocated,
                    maxConcurrency = ImageFilterProcessor.MAX_PARALLEL_PAGES
                ) { _, (idx, newPageId, srcPage) ->
                    val srcDisplayFile = File(srcPage.imagePath)
                    require(srcDisplayFile.exists() && srcDisplayFile.length() > 0L) {
                        "Không tìm thấy tệp ảnh của trang ${srcPage.pageIndex + 1}."
                    }
                    val displayExt = srcDisplayFile.extension.lowercase().ifBlank { "jpg" }
                    val dstDisplayFile = File(pagesDir, "${newPageId}_v$now.$displayExt")
                    srcDisplayFile.copyTo(dstDisplayFile, overwrite = true)

                    val srcOriginalFile = srcPage.originalImagePath
                        .takeIf { it.isNotBlank() }
                        ?.let { File(it) }
                        ?.takeIf { it.exists() && it.length() > 0L }
                    val dstOriginalPath = if (srcOriginalFile != null) {
                        val origExt = srcOriginalFile.extension.lowercase().ifBlank { "jpg" }
                        val dstOriginalFile = File(originalsDir, "$newPageId.$origExt")
                        srcOriginalFile.copyTo(dstOriginalFile, overwrite = true)
                        dstOriginalFile.absolutePath
                    } else {
                        dstDisplayFile.absolutePath
                    }

                    onProgress(completed.incrementAndGet(), total)

                    PageEntity(
                        id = newPageId,
                        documentId = mergedDocId,
                        pageIndex = idx,
                        imagePath = dstDisplayFile.absolutePath,
                        originalImagePath = dstOriginalPath,
                        filterType = srcPage.filterType,
                        rotationDegrees = srcPage.rotationDegrees,
                        imageWidth = srcPage.imageWidth,
                        imageHeight = srcPage.imageHeight,
                        ocrStatus = OcrStatus.NONE,
                        ocrSource = OcrSource.NONE,
                        qualityScore = srcPage.qualityScore,
                        qualityIssues = srcPage.qualityIssues
                    )
                }

                pdfBuilder.buildPdf(
                    imageFiles = mergedPages.map { File(it.imagePath) },
                    outputFile = pdfFile,
                    qualityPreset = qualityPreset
                ).getOrThrow()

                val mergedDoc = DocumentEntity(
                    id = mergedDocId,
                    title = cleanTitle,
                    pdfPath = pdfFile.absolutePath,
                    coverImagePath = mergedPages.first().imagePath,
                    pageCount = mergedPages.size,
                    sourceType = if (sourceDocs.all { it.sourceType == SourceType.SCAN }) {
                        SourceType.SCAN
                    } else {
                        SourceType.IMPORT
                    },
                    folderName = folderName.trim(),
                    createdAt = now,
                    updatedAt = now
                )
                documentDao.insertDocumentWithPages(mergedDoc, mergedPages)
                mergedDoc
            } catch (e: Throwable) {
                mergedDir.deleteRecursively()
                throw e
            }
        }
    }

    suspend fun renameDocument(documentId: String, newTitle: String): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                val cleaned = newTitle.trim()
                require(cleaned.isNotEmpty()) { "Tên tài liệu không được để trống" }
                documentDao.updateDocumentTitle(documentId, cleaned, clock())
            }
        }

    suspend fun moveDocumentToFolder(documentId: String, folderName: String): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                documentDao.updateDocumentFolder(documentId, folderName.trim(), clock())
            }
        }

    suspend fun updateDocumentAiMetadata(
        documentId: String,
        docCategory: String,
        aiSummary: String
    ): Result<Unit> = withContext(ioDispatcher) {
        runCatching {
            documentDao.updateDocumentAiMetadata(
                documentId = documentId,
                docCategory = docCategory.trim(),
                aiSummary = aiSummary.trim(),
                updatedAt = clock()
            )
        }
    }

    suspend fun updateDocumentCloudSync(
        documentId: String,
        cloudSyncStatus: String,
        cloudRemotePath: String
    ): Result<Unit> = withContext(ioDispatcher) {
        runCatching {
            documentDao.updateDocumentCloudSync(
                documentId = documentId,
                cloudSyncStatus = cloudSyncStatus.trim(),
                cloudRemotePath = cloudRemotePath.trim(),
                updatedAt = clock()
            )
        }
    }

    suspend fun deleteDocument(documentId: String): Result<Unit> = withContext(ioDispatcher) {
        runCatching {
            documentDao.deleteDocumentById(documentId)
            val dir = documentDirectory(documentId)
            if (dir.exists()) {
                dir.deleteRecursively()
            }
        }
    }

    suspend fun getStorageStats(): StorageStats = withContext(ioDispatcher) {
        val totalBytes = if (documentsRootDir.exists()) {
            documentsRootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } else {
            0L
        }
        val count = if (documentsRootDir.exists()) {
            documentsRootDir.listFiles()?.count { it.isDirectory } ?: 0
        } else {
            0
        }
        StorageStats(documentCount = count, totalBytes = totalBytes)
    }
}
