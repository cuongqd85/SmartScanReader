package com.smartscan.reader.data.repository

import com.smartscan.reader.data.local.dao.DocumentDao
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.OcrSource
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.SourceType
import com.smartscan.reader.domain.scanner.BookSplitOptions
import com.smartscan.reader.domain.scanner.DefaultPageQualityAnalyzer
import com.smartscan.reader.domain.scanner.IdCardComposeOptions
import com.smartscan.reader.domain.scanner.ImageAdjustments
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import com.smartscan.reader.domain.scanner.ImageQualityResult
import com.smartscan.reader.domain.scanner.ImageSize
import com.smartscan.reader.domain.scanner.NormalizedQuad
import com.smartscan.reader.domain.scanner.PageAnnotation
import com.smartscan.reader.domain.scanner.PageAnnotationTransformer
import com.smartscan.reader.domain.scanner.PageAnnotationsCodec
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PageQualityAnalyzer
import com.smartscan.reader.domain.scanner.PdfBuilder
import com.smartscan.reader.domain.scanner.PdfExportOptions
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import com.smartscan.reader.domain.scanner.PerspectiveCropEngine
import com.smartscan.reader.domain.scanner.StampPlacement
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

    fun observeTrashedDocuments(): Flow<List<DocumentEntity>> = documentDao.observeTrashedDocuments()

    fun observeTrashedCount(): Flow<Int> = documentDao.observeTrashedCount()

    suspend fun getTrashedDocuments(): List<DocumentEntity> = withContext(ioDispatcher) {
        documentDao.getTrashedDocuments()
    }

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

    private fun displayExtensionForFilter(filter: PageFilter): String {
        return if (filter == PageFilter.BW_DOCUMENT) "png" else "jpg"
    }

    private fun filterMaxDimensionFor(qualityPreset: PdfQualityPreset): Int {
        return qualityPreset.maxBitmapDimension.coerceAtLeast(2200)
    }

    /**
     * Render trang không phá hủy từ `originalFile` -> `filter` -> `adjustments` -> `annotations`.
     * Khi `ORIGINAL` + `adjustments` trung tính + không có `annotations`, tự trỏ thẳng về `originalFile`
     * để khử nhân đôi dung lượng đĩa.
     */
    private fun renderNonDestructiveDisplayFile(
        documentId: String,
        pageId: String,
        originalFile: File,
        filter: PageFilter,
        adjustments: ImageAdjustments,
        annotations: List<PageAnnotation>,
        stamp: Long,
        qualityPreset: PdfQualityPreset,
        knownOriginalSize: ImageSize? = null
    ): Pair<File, ImageSize> {
        val clampedAdj = adjustments.clamped()
        if (filter == PageFilter.ORIGINAL && clampedAdj.isNeutral && annotations.isEmpty()) {
            val size = knownOriginalSize ?: imageProcessor.readImageSize(originalFile)
            return originalFile to size
        }
        val pagesDir = File(documentDirectory(documentId), "pages").apply { mkdirs() }
        val displayExt = displayExtensionForFilter(filter)
        val suffixTag = buildString {
            append(filter.name.lowercase())
            if (!clampedAdj.isNeutral) append("_adj")
            if (annotations.isNotEmpty()) append("_ann")
        }
        val outFile = File(pagesDir, "${pageId}_${suffixTag}_$stamp.$displayExt")
        val maxDim = filterMaxDimensionFor(qualityPreset)
        val size = imageProcessor.renderPagePipeline(
            originalFile = originalFile,
            outputFile = outFile,
            filter = filter,
            adjustments = clampedAdj,
            annotations = annotations,
            maxDimension = maxDim
        )
        return outFile to size
    }

    /**
     * Sao chép tệp PNG chữ ký / con dấu vào thư mục riêng `documents/<docId>/pages/annotations/`
     * để chữ ký không bao giờ bị mất khi dọn cache hoặc xóa mẫu chữ ký trong kho chung.
     */
    private fun stageAnnotationsForDocument(
        documentId: String,
        annotations: List<PageAnnotation>
    ): List<PageAnnotation> {
        if (annotations.isEmpty()) return emptyList()
        val annotationsDir = File(File(documentDirectory(documentId), "pages"), "annotations")
        val canonicalDir = runCatching { annotationsDir.canonicalPath }.getOrNull()
        return annotations.map { ann ->
            if (ann is PageAnnotation.ImageStamp) {
                val srcFile = File(ann.imagePath)
                if (!srcFile.exists() || srcFile.length() <= 0L) {
                    ann
                } else {
                    val srcCanonical = runCatching { srcFile.canonicalPath }.getOrNull()
                    val alreadyOwned = canonicalDir != null &&
                        srcCanonical != null &&
                        srcCanonical.startsWith(canonicalDir + File.separator)
                    if (alreadyOwned) {
                        ann
                    } else {
                        annotationsDir.mkdirs()
                        val ext = srcFile.extension.lowercase().ifBlank { "png" }
                        val ownedFile = File(annotationsDir, "${ann.id}.$ext")
                        if (srcFile.absolutePath != ownedFile.absolutePath) {
                            srcFile.copyTo(ownedFile, overwrite = true)
                        }
                        ann.copy(imagePath = ownedFile.absolutePath)
                    }
                }
            } else {
                ann
            }
        }
    }

    private suspend fun cleanupOrphanedAnnotationAssets(
        documentId: String,
        overridePageId: String? = null,
        overrideAnnotations: List<PageAnnotation>? = null
    ) {
        val annotationsDir = File(File(documentDirectory(documentId), "pages"), "annotations")
        if (!annotationsDir.exists() || !annotationsDir.isDirectory) return
        val allPages = documentDao.getPagesByDocument(documentId)
        val referencedPaths = HashSet<String>()
        allPages.forEach { p ->
            val list = if (p.id == overridePageId && overrideAnnotations != null) {
                overrideAnnotations
            } else {
                PageAnnotationsCodec.decodeAnnotations(p.annotationsJson)
            }
            list.filterIsInstance<PageAnnotation.ImageStamp>().forEach { stamp ->
                runCatching { File(stamp.imagePath).canonicalPath }.getOrNull()?.let { referencedPaths.add(it) }
            }
        }
        annotationsDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                val canonical = runCatching { file.canonicalPath }.getOrNull()
                if (canonical != null && canonical !in referencedPaths) {
                    file.delete()
                }
            }
        }
    }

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

                    // Khử nhân đôi file ảnh khi giữ bản gốc (ORIGINAL & không deskew):
                    // trỏ imagePath và originalImagePath cùng về file ảnh duy nhất để giảm ~35–45% dung lượng đĩa.
                    val filterMaxDim = filterMaxDimensionFor(qualityPreset)
                    val displayFile: File
                    val imageSize = if (!autoDeskew && initialFilter == PageFilter.ORIGINAL) {
                        displayFile = originalFile
                        imageProcessor.readImageSize(originalFile)
                    } else {
                        val displayExt = displayExtensionForFilter(initialFilter)
                        val candidateDisplay = File(pagesDir, "${pageId}_v$now.$displayExt")
                        val deskewAngle = if (autoDeskew) {
                            imageProcessor.autoDeskewIfNeeded(originalFile, candidateDisplay)
                        } else {
                            0f
                        }
                        when {
                            deskewAngle != 0f && initialFilter == PageFilter.ORIGINAL -> {
                                displayFile = candidateDisplay
                                imageProcessor.readImageSize(candidateDisplay)
                            }
                            deskewAngle != 0f -> {
                                displayFile = candidateDisplay
                                imageProcessor.renderFilteredPage(candidateDisplay, candidateDisplay, initialFilter, filterMaxDim)
                            }
                            initialFilter == PageFilter.ORIGINAL -> {
                                if (candidateDisplay.exists() && candidateDisplay.absolutePath != originalFile.absolutePath) {
                                    candidateDisplay.delete()
                                }
                                displayFile = originalFile
                                imageProcessor.readImageSize(originalFile)
                            }
                            else -> {
                                displayFile = candidateDisplay
                                imageProcessor.renderFilteredPage(originalFile, candidateDisplay, initialFilter, filterMaxDim)
                            }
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

                    val filterMaxDim = filterMaxDimensionFor(qualityPreset)
                    val displayFile: File
                    val size = if (!autoDeskew && initialFilter == PageFilter.ORIGINAL) {
                        displayFile = originalFile
                        imageProcessor.readImageSize(originalFile)
                    } else {
                        val displayExt = displayExtensionForFilter(initialFilter)
                        val candidateDisplay = File(pagesDir, "${pageId}_v$now.$displayExt")
                        val deskewAngle = if (autoDeskew) {
                            imageProcessor.autoDeskewIfNeeded(originalFile, candidateDisplay)
                        } else {
                            0f
                        }
                        when {
                            deskewAngle != 0f && initialFilter == PageFilter.ORIGINAL -> {
                                displayFile = candidateDisplay
                                imageProcessor.readImageSize(candidateDisplay)
                            }
                            deskewAngle != 0f -> {
                                displayFile = candidateDisplay
                                imageProcessor.renderFilteredPage(candidateDisplay, candidateDisplay, initialFilter, filterMaxDim)
                            }
                            initialFilter == PageFilter.ORIGINAL -> {
                                if (candidateDisplay.exists() && candidateDisplay.absolutePath != originalFile.absolutePath) {
                                    candidateDisplay.delete()
                                }
                                displayFile = originalFile
                                imageProcessor.readImageSize(originalFile)
                            }
                            else -> {
                                displayFile = candidateDisplay
                                imageProcessor.renderFilteredPage(originalFile, candidateDisplay, initialFilter, filterMaxDim)
                            }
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
                    if (it.originalImagePath.isNotEmpty() && it.originalImagePath != it.imagePath) {
                        File(it.originalImagePath).delete()
                    }
                }
                throw e
            }
        }
    }

    suspend fun applyPageFilter(
        pageId: String,
        filter: PageFilter,
        rebuildPdfNow: Boolean = true,
        reanalyzeQuality: Boolean = false,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
    ): Result<PageEntity> = withContext(ioDispatcher) {
        runCatching {
            val page = documentDao.getPageById(pageId) ?: error("Không tìm thấy trang tài liệu")
            val updatedPage = renderPageWithFilter(page, filter, qualityPreset)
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
                rebuildDocumentPdf(page.documentId, qualityPreset = qualityPreset).getOrThrow()
            }
            finalPage
        }
    }

    suspend fun replacePage(
        documentId: String,
        pageId: String,
        newImageStreamProvider: () -> InputStream?,
        filterOverride: PageFilter? = null,
        autoDeskew: Boolean = false,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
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
            val filterMaxDim = filterMaxDimensionFor(qualityPreset)
            val displayExt = displayExtensionForFilter(targetFilter)
            val candidateDisplayFile = File(pagesDir, "${pageId}_${targetFilter.name.lowercase()}_$stamp.$displayExt")
            var finalDisplayFile = newOriginalFile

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

                val size = if (!autoDeskew && targetFilter == PageFilter.ORIGINAL) {
                    finalDisplayFile = newOriginalFile
                    imageProcessor.readImageSize(newOriginalFile)
                } else {
                    val deskewAngle = if (autoDeskew) {
                        imageProcessor.autoDeskewIfNeeded(newOriginalFile, candidateDisplayFile)
                    } else {
                        0f
                    }
                    when {
                        deskewAngle != 0f && targetFilter == PageFilter.ORIGINAL -> {
                            finalDisplayFile = candidateDisplayFile
                            imageProcessor.readImageSize(candidateDisplayFile)
                        }
                        deskewAngle != 0f -> {
                            finalDisplayFile = candidateDisplayFile
                            imageProcessor.renderFilteredPage(candidateDisplayFile, candidateDisplayFile, targetFilter, filterMaxDim)
                        }
                        targetFilter == PageFilter.ORIGINAL -> {
                            if (candidateDisplayFile.exists() &&
                                candidateDisplayFile.absolutePath != newOriginalFile.absolutePath
                            ) {
                                candidateDisplayFile.delete()
                            }
                            finalDisplayFile = newOriginalFile
                            imageProcessor.readImageSize(newOriginalFile)
                        }
                        else -> {
                            finalDisplayFile = candidateDisplayFile
                            imageProcessor.renderFilteredPage(newOriginalFile, candidateDisplayFile, targetFilter, filterMaxDim)
                        }
                    }
                }

                val updatedPage = existingPage.copy(
                    imagePath = finalDisplayFile.absolutePath,
                    originalImagePath = newOriginalFile.absolutePath,
                    filterType = targetFilter.name,
                    rotationDegrees = 0,
                    imageWidth = size.width,
                    imageHeight = size.height,
                    qualityScore = qualityScore,
                    qualityIssues = qualityIssues,
                    ocrStatus = OcrStatus.NONE,
                    ocrSource = OcrSource.NONE,
                    annotationsJson = "",
                    adjustmentsJson = ""
                )

                val rebuiltPages = allPages.toMutableList().apply {
                    set(targetIndex, updatedPage)
                }
                val pdfFile = File(
                    document.pdfPath.ifEmpty { File(docDir, "document.pdf").absolutePath }
                )
                pdfBuilder.buildPdf(
                    imageFiles = rebuiltPages.map { File(it.imagePath) },
                    outputFile = pdfFile,
                    qualityPreset = qualityPreset
                ).getOrThrow()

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
                    ocrSource = OcrSource.NONE,
                    annotationsJson = "",
                    adjustmentsJson = ""
                )
                documentDao.updateDocumentMeta(
                    documentId = documentId,
                    pdfPath = pdfFile.absolutePath,
                    coverImagePath = rebuiltPages.first().imagePath,
                    pageCount = rebuiltPages.size,
                    updatedAt = stamp
                )

                val oldDisplayFile = File(existingPage.imagePath)
                if (oldDisplayFile.absolutePath != finalDisplayFile.absolutePath &&
                    oldDisplayFile.absolutePath != newOriginalFile.absolutePath
                ) {
                    oldDisplayFile.delete()
                }
                if (existingPage.originalImagePath.isNotBlank()) {
                    val oldOriginalFile = File(existingPage.originalImagePath)
                    if (oldOriginalFile.absolutePath != newOriginalFile.absolutePath &&
                        oldOriginalFile.absolutePath != finalDisplayFile.absolutePath
                    ) {
                        oldOriginalFile.delete()
                    }
                }
                updatedPage
            } catch (e: Throwable) {
                if (candidateDisplayFile.absolutePath != newOriginalFile.absolutePath) {
                    candidateDisplayFile.delete()
                }
                newOriginalFile.delete()
                throw e
            }
        }
    }

    suspend fun applyFilterToAllPages(
        documentId: String,
        filter: PageFilter,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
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
                qualityPreset = qualityPreset,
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
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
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
                qualityPreset = qualityPreset,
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
        qualityPreset: PdfQualityPreset,
        onProgress: (current: Int, total: Int) -> Unit
    ): Int {
        val total = targetPages.size
        val completedCount = AtomicInteger(0)
        val stamp = clock()

        // Render ảnh lọc + giữ nguyên adjustments & annotations song song giới hạn 2 luồng (Semaphore(2)) để tránh OOM,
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
                val adjustments = PageAnnotationsCodec.decodeAdjustments(page.adjustmentsJson)
                val annotations = PageAnnotationsCodec.decodeAnnotations(page.annotationsJson)
                val (newDisplayFile, size) = renderNonDestructiveDisplayFile(
                    documentId = documentId,
                    pageId = page.id,
                    originalFile = originalFile,
                    filter = filter,
                    adjustments = adjustments,
                    annotations = annotations,
                    stamp = stamp,
                    qualityPreset = qualityPreset
                )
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
            documentDao.updatePageRenderState(
                pageId = updatedPage.id,
                imagePath = updatedPage.imagePath,
                originalImagePath = updatedPage.originalImagePath,
                filterType = updatedPage.filterType,
                rotationDegrees = updatedPage.rotationDegrees,
                width = updatedPage.imageWidth,
                height = updatedPage.imageHeight,
                annotationsJson = updatedPage.annotationsJson,
                adjustmentsJson = updatedPage.adjustmentsJson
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
        rebuildDocumentPdf(documentId, qualityPreset = qualityPreset).getOrThrow()
        return updatedCount
    }

    private suspend fun renderPageWithFilter(
        page: PageEntity,
        filter: PageFilter,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
    ): PageEntity {
        val originalPath = page.originalImagePath.ifEmpty { page.imagePath }
        val originalFile = File(originalPath)
        require(originalFile.exists()) { "Không tìm thấy ảnh gốc của trang ${page.pageIndex + 1}" }

        val stamp = clock()
        val adjustments = PageAnnotationsCodec.decodeAdjustments(page.adjustmentsJson)
        val annotations = PageAnnotationsCodec.decodeAnnotations(page.annotationsJson)
        val (newDisplayFile, size) = renderNonDestructiveDisplayFile(
            documentId = page.documentId,
            pageId = page.id,
            originalFile = originalFile,
            filter = filter,
            adjustments = adjustments,
            annotations = annotations,
            stamp = stamp,
            qualityPreset = qualityPreset
        )

        val oldDisplayFile = File(page.imagePath)
        documentDao.updatePageRenderState(
            pageId = page.id,
            imagePath = newDisplayFile.absolutePath,
            originalImagePath = originalPath,
            filterType = filter.name,
            rotationDegrees = page.rotationDegrees,
            width = size.width,
            height = size.height,
            annotationsJson = page.annotationsJson,
            adjustmentsJson = page.adjustmentsJson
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
        rebuildPdfNow: Boolean = true,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
    ): Result<PageEntity> = withContext(ioDispatcher) {
        runCatching {
            val page = documentDao.getPageById(pageId) ?: error("Không tìm thấy trang tài liệu")
            val originalPath = page.originalImagePath.ifEmpty { page.imagePath }
            val originalFile = File(originalPath)
            require(originalFile.exists()) { "Không tìm thấy ảnh gốc để xoay" }

            val preRotateOrigSize = if (page.imageWidth > 0 && page.imageHeight > 0) {
                ImageSize(page.imageWidth, page.imageHeight)
            } else {
                imageProcessor.readImageSize(originalFile)
            }

            // Xoay ảnh gốc 90°, quy đổi toàn bộ tọa độ chú thích theo góc xoay 90° và render lại không phá hủy!
            val rotatedSize = imageProcessor.rotateImageFile(originalFile, originalFile, clockwise)
            val newRotation = ((page.rotationDegrees + if (clockwise) 90 else -90) % 360 + 360) % 360
            val currentFilter = PageFilter.fromName(page.filterType)
            val adjustments = PageAnnotationsCodec.decodeAdjustments(page.adjustmentsJson)
            val existingAnnotations = PageAnnotationsCodec.decodeAnnotations(page.annotationsJson)
            val rotatedAnnotations = PageAnnotationTransformer.rotate90All(
                annotations = existingAnnotations,
                clockwise = clockwise,
                oldPageWidth = preRotateOrigSize.width,
                oldPageHeight = preRotateOrigSize.height
            )
            val newAnnotationsJson = PageAnnotationsCodec.encodeAnnotations(rotatedAnnotations)

            val stamp = clock()
            val (newDisplayFile, size) = renderNonDestructiveDisplayFile(
                documentId = page.documentId,
                pageId = page.id,
                originalFile = originalFile,
                filter = currentFilter,
                adjustments = adjustments,
                annotations = rotatedAnnotations,
                stamp = stamp,
                qualityPreset = qualityPreset,
                knownOriginalSize = rotatedSize
            )

            val oldDisplayFile = File(page.imagePath)
            documentDao.updatePageRenderState(
                pageId = page.id,
                imagePath = newDisplayFile.absolutePath,
                originalImagePath = originalPath,
                filterType = currentFilter.name,
                rotationDegrees = newRotation,
                width = size.width,
                height = size.height,
                annotationsJson = newAnnotationsJson,
                adjustmentsJson = page.adjustmentsJson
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
                rebuildDocumentPdf(page.documentId, qualityPreset = qualityPreset).getOrThrow()
            }
            page.copy(
                imagePath = newDisplayFile.absolutePath,
                originalImagePath = originalPath,
                rotationDegrees = newRotation,
                imageWidth = size.width,
                imageHeight = size.height,
                annotationsJson = newAnnotationsJson
            )
        }
    }

    suspend fun deletePage(
        documentId: String,
        pageId: String,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
    ): Result<List<PageEntity>> =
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
                pdfBuilder.buildPdf(
                    imageFiles = remaining.map { File(it.imagePath) },
                    outputFile = pdfFile,
                    qualityPreset = qualityPreset
                ).getOrThrow()

                val reindexed = documentDao.deletePageAndReindex(
                    documentId = documentId,
                    pageId = pageId,
                    pdfPath = pdfFile.absolutePath,
                    updatedAt = clock()
                )
                File(target.imagePath).delete()
                if (target.originalImagePath.isNotEmpty() && target.originalImagePath != target.imagePath) {
                    File(target.originalImagePath).delete()
                }
                reindexed
            }
        }

    suspend fun deletePages(
        documentId: String,
        pageIds: Set<String>,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
    ): Result<List<PageEntity>> = withContext(ioDispatcher) {
        runCatching {
            require(pageIds.isNotEmpty()) { "Vui lòng chọn ít nhất 1 trang để xóa." }
            val document = documentDao.getDocumentById(documentId)
                ?: error("Không tìm thấy tài liệu")
            val pages = documentDao.getPagesByDocument(documentId).sortedBy { it.pageIndex }
            val toDelete = pages.filter { it.id in pageIds }
            require(toDelete.isNotEmpty()) { "Không tìm thấy trang cần xóa." }
            val remaining = pages.filterNot { it.id in pageIds }
            require(remaining.isNotEmpty()) {
                "Không thể xóa hết tất cả trang — cần giữ lại ít nhất 1 trang trong tài liệu."
            }

            val pdfFile = File(
                document.pdfPath.ifEmpty { File(documentDirectory(documentId), "document.pdf").absolutePath }
            )
            pdfBuilder.buildPdf(
                imageFiles = remaining.map { File(it.imagePath) },
                outputFile = pdfFile,
                qualityPreset = qualityPreset
            ).getOrThrow()

            val reindexed = documentDao.deletePagesAndReindex(
                documentId = documentId,
                pageIds = toDelete.map { it.id }.toSet(),
                pdfPath = pdfFile.absolutePath,
                updatedAt = clock()
            )
            toDelete.forEach { target ->
                File(target.imagePath).delete()
                if (target.originalImagePath.isNotEmpty() && target.originalImagePath != target.imagePath) {
                    File(target.originalImagePath).delete()
                }
            }
            cleanupOrphanedAnnotationAssets(documentId = documentId)
            reindexed
        }
    }

    suspend fun rotatePages(
        documentId: String,
        pageIds: Set<String>,
        clockwise: Boolean = true,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<List<PageEntity>> = withContext(ioDispatcher) {
        runCatching {
            require(pageIds.isNotEmpty()) { "Vui lòng chọn ít nhất 1 trang để xoay." }
            val allPages = documentDao.getPagesByDocument(documentId).sortedBy { it.pageIndex }
            val targets = allPages.filter { it.id in pageIds }
            require(targets.isNotEmpty()) { "Không tìm thấy trang đã chọn để xoay." }
            targets.forEachIndexed { idx, page ->
                onProgress(idx + 1, targets.size)
                rotatePage(
                    pageId = page.id,
                    clockwise = clockwise,
                    rebuildPdfNow = false,
                    qualityPreset = qualityPreset
                ).getOrThrow()
            }
            rebuildDocumentPdf(documentId, qualityPreset = qualityPreset).getOrThrow()
            documentDao.getPagesByDocument(documentId)
        }
    }

    suspend fun reorderPages(
        documentId: String,
        orderedPageIds: List<String>,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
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
            pdfBuilder.buildPdf(
                imageFiles = reorderedPages.map { File(it.imagePath) },
                outputFile = pdfFile,
                qualityPreset = qualityPreset
            ).getOrThrow()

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
        qualityPreset: PdfQualityPreset,
        options: PdfExportOptions = PdfExportOptions()
    ): Result<File> = withContext(ioDispatcher) {
        runCatching {
            val pages = documentDao.getPagesByDocument(documentId)
            require(pages.isNotEmpty()) { "Tài liệu không có trang ảnh nào" }
            pdfBuilder.buildPdf(
                imageFiles = pages.map { File(it.imagePath) },
                outputFile = outputFile,
                qualityPreset = qualityPreset,
                options = options
            ).getOrThrow()
        }
    }

    suspend fun applyManualAdjustments(
        documentId: String,
        pageId: String,
        adjustments: ImageAdjustments,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
    ): Result<PageEntity> = withContext(ioDispatcher) {
        runCatching {
            val page = documentDao.getPageById(pageId) ?: error("Không tìm thấy trang tài liệu")
            val clamped = adjustments.clamped()
            val newAdjustmentsJson = PageAnnotationsCodec.encodeAdjustments(clamped)
            if (clamped.isNeutral && page.adjustmentsJson.isBlank()) {
                return@runCatching page
            }

            val originalPath = page.originalImagePath.ifEmpty { page.imagePath }
            val originalFile = File(originalPath)
            require(originalFile.exists() && originalFile.length() > 0L) {
                "Không tìm thấy ảnh gốc của trang hiện tại."
            }
            val oldDisplayFile = File(page.imagePath)
            val currentFilter = PageFilter.fromName(page.filterType)
            val annotations = PageAnnotationsCodec.decodeAnnotations(page.annotationsJson)
            val stamp = clock()
            val (newDisplayFile, size) = renderNonDestructiveDisplayFile(
                documentId = documentId,
                pageId = page.id,
                originalFile = originalFile,
                filter = currentFilter,
                adjustments = clamped,
                annotations = annotations,
                stamp = stamp,
                qualityPreset = qualityPreset
            )

            try {
                documentDao.updatePageRenderState(
                    pageId = page.id,
                    imagePath = newDisplayFile.absolutePath,
                    originalImagePath = originalPath,
                    filterType = page.filterType,
                    rotationDegrees = page.rotationDegrees,
                    width = size.width,
                    height = size.height,
                    annotationsJson = page.annotationsJson,
                    adjustmentsJson = newAdjustmentsJson
                )
                if (page.pageIndex == 0) {
                    val doc = documentDao.getDocumentById(documentId)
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
                rebuildDocumentPdf(documentId, qualityPreset = qualityPreset).getOrThrow()
                if (oldDisplayFile.absolutePath != originalFile.absolutePath &&
                    oldDisplayFile.absolutePath != newDisplayFile.absolutePath
                ) {
                    oldDisplayFile.delete()
                }
                page.copy(
                    imagePath = newDisplayFile.absolutePath,
                    originalImagePath = originalPath,
                    imageWidth = size.width,
                    imageHeight = size.height,
                    adjustmentsJson = newAdjustmentsJson
                )
            } catch (e: Throwable) {
                if (newDisplayFile.exists() &&
                    newDisplayFile.absolutePath != originalFile.absolutePath &&
                    newDisplayFile.absolutePath != oldDisplayFile.absolutePath
                ) {
                    newDisplayFile.delete()
                }
                throw e
            }
        }
    }

    /**
     * Cắt 4 góc phối cảnh (`Matrix.setPolyToPoly`) cho 1 trang trong tài liệu:
     * cập nhật an toàn cả ảnh gốc đã cắt & ảnh hiển thị theo bộ lọc hiện tại, reset OCR cũ và tái tạo PDF.
     */
    suspend fun cropPagePerspective(
        documentId: String,
        pageId: String,
        quad: NormalizedQuad,
        rotationQuarterTurns: Int = 0,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
    ): Result<PageEntity> = withContext(ioDispatcher) {
        runCatching {
            val orderedQuad = PerspectiveCropEngine.orderCornersClockwise(quad.points)
            require(PerspectiveCropEngine.isConvex(orderedQuad)) {
                "Khung 4 góc không hợp lệ (bị lõm hoặc tự cắt)."
            }
            val document = documentDao.getDocumentById(documentId)
                ?: error("Không tìm thấy tài liệu")
            val allPages = documentDao.getPagesByDocument(documentId).sortedBy { it.pageIndex }
            val targetIndex = allPages.indexOfFirst { it.id == pageId }
            require(targetIndex >= 0) { "Không tìm thấy trang cần cắt góc." }
            val existingPage = allPages[targetIndex]

            val sourceOriginalPath = existingPage.originalImagePath.ifEmpty { existingPage.imagePath }
            val sourceOriginalFile = File(sourceOriginalPath)
            require(sourceOriginalFile.exists() && sourceOriginalFile.length() > 0L) {
                "Không tìm thấy ảnh gốc của trang ${existingPage.pageIndex + 1}."
            }

            val docDir = documentDirectory(documentId)
            val pagesDir = File(docDir, "pages").apply { mkdirs() }
            val originalsDir = File(pagesDir, "originals").apply { mkdirs() }
            val stamp = clock()
            val newOriginalFile = File(originalsDir, "${pageId}_crop_$stamp.jpg")
            val currentFilter = PageFilter.fromName(existingPage.filterType)
            val filterMaxDim = filterMaxDimensionFor(qualityPreset)
            val displayExt = displayExtensionForFilter(currentFilter)
            val candidateDisplayFile = File(
                pagesDir,
                "${pageId}_crop_${currentFilter.name.lowercase()}_$stamp.$displayExt"
            )
            var finalDisplayFile = newOriginalFile

            try {
                val warpedSize = imageProcessor.warpPerspectiveFile(
                    sourceFile = sourceOriginalFile,
                    quad = orderedQuad,
                    outputFile = newOriginalFile,
                    maxDimension = filterMaxDim.coerceAtLeast(ImageFilterProcessor.DEFAULT_MAX_DIMENSION),
                    rotationQuarterTurns = rotationQuarterTurns
                )
                val quality = qualityAnalyzer.analyzeFile(newOriginalFile)
                val qualityScore = quality?.score ?: ImageQualityResult.UNANALYZED_SCORE
                val qualityIssues = quality?.serializedIssues.orEmpty()

                val existingAdj = PageAnnotationsCodec.decodeAdjustments(existingPage.adjustmentsJson)
                val finalSize = if (currentFilter == PageFilter.ORIGINAL && existingAdj.isNeutral) {
                    finalDisplayFile = newOriginalFile
                    warpedSize
                } else {
                    finalDisplayFile = candidateDisplayFile
                    imageProcessor.renderPagePipeline(
                        originalFile = newOriginalFile,
                        outputFile = candidateDisplayFile,
                        filter = currentFilter,
                        adjustments = existingAdj,
                        annotations = emptyList(),
                        maxDimension = filterMaxDim
                    )
                }

                val updatedPage = existingPage.copy(
                    imagePath = finalDisplayFile.absolutePath,
                    originalImagePath = newOriginalFile.absolutePath,
                    filterType = currentFilter.name,
                    rotationDegrees = 0,
                    imageWidth = finalSize.width,
                    imageHeight = finalSize.height,
                    qualityScore = qualityScore,
                    qualityIssues = qualityIssues,
                    ocrStatus = OcrStatus.NONE,
                    ocrSource = OcrSource.NONE,
                    annotationsJson = "",
                    adjustmentsJson = existingPage.adjustmentsJson
                )

                val rebuiltPages = allPages.toMutableList().apply { set(targetIndex, updatedPage) }
                val pdfFile = File(
                    document.pdfPath.ifEmpty { File(docDir, "document.pdf").absolutePath }
                )
                pdfBuilder.buildPdf(
                    imageFiles = rebuiltPages.map { File(it.imagePath) },
                    outputFile = pdfFile,
                    qualityPreset = qualityPreset
                ).getOrThrow()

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
                    ocrSource = OcrSource.NONE,
                    annotationsJson = updatedPage.annotationsJson,
                    adjustmentsJson = updatedPage.adjustmentsJson
                )
                documentDao.updateDocumentMeta(
                    documentId = documentId,
                    pdfPath = pdfFile.absolutePath,
                    coverImagePath = rebuiltPages.first().imagePath,
                    pageCount = rebuiltPages.size,
                    updatedAt = stamp
                )

                val oldDisplayFile = File(existingPage.imagePath)
                if (oldDisplayFile.absolutePath != finalDisplayFile.absolutePath &&
                    oldDisplayFile.absolutePath != newOriginalFile.absolutePath
                ) {
                    oldDisplayFile.delete()
                }
                if (existingPage.originalImagePath.isNotBlank()) {
                    val oldOrigFile = File(existingPage.originalImagePath)
                    if (oldOrigFile.absolutePath != newOriginalFile.absolutePath &&
                        oldOrigFile.absolutePath != finalDisplayFile.absolutePath
                    ) {
                        oldOrigFile.delete()
                    }
                }
                updatedPage
            } catch (e: Throwable) {
                if (candidateDisplayFile.absolutePath != newOriginalFile.absolutePath) {
                    candidateDisplayFile.delete()
                }
                newOriginalFile.delete()
                throw e
            }
        }
    }

    /**
     * Tách 1 trang sách đôi đang xem thành 2 trang đơn liên tiếp ngay tại vị trí [pageIndex],
     * cập nhật lại toàn bộ chỉ số trang & tái tạo PDF.
     */
    suspend fun splitPageIntoTwo(
        documentId: String,
        pageId: String,
        options: BookSplitOptions = BookSplitOptions(),
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
    ): Result<List<PageEntity>> = withContext(ioDispatcher) {
        runCatching {
            val document = documentDao.getDocumentById(documentId)
                ?: error("Không tìm thấy tài liệu")
            val allPages = documentDao.getPagesByDocument(documentId).sortedBy { it.pageIndex }
            val targetIndex = allPages.indexOfFirst { it.id == pageId }
            require(targetIndex >= 0) { "Không tìm thấy trang cần tách đôi." }
            val existingPage = allPages[targetIndex]

            val sourceOriginalPath = existingPage.originalImagePath.ifEmpty { existingPage.imagePath }
            val sourceOriginalFile = File(sourceOriginalPath)
            require(sourceOriginalFile.exists() && sourceOriginalFile.length() > 0L) {
                "Không tìm thấy ảnh gốc của trang ${existingPage.pageIndex + 1}."
            }

            val docDir = documentDirectory(documentId)
            val pagesDir = File(docDir, "pages").apply { mkdirs() }
            val originalsDir = File(pagesDir, "originals").apply { mkdirs() }
            val stamp = clock()
            val currentFilter = PageFilter.fromName(existingPage.filterType)
            val filterMaxDim = filterMaxDimensionFor(qualityPreset)
            val displayExt = displayExtensionForFilter(currentFilter)

            val firstPageId = idGenerator()
            val secondPageId = idGenerator()
            val firstOriginalFile = File(originalsDir, "$firstPageId.jpg")
            val secondOriginalFile = File(originalsDir, "$secondPageId.jpg")
            val createdFiles = mutableListOf<File>(firstOriginalFile, secondOriginalFile)

            try {
                val (firstRawSize, secondRawSize) = imageProcessor.splitBookSpread(
                    sourceFile = sourceOriginalFile,
                    firstOutFile = firstOriginalFile,
                    secondOutFile = secondOriginalFile,
                    options = options.clamped()
                )

                fun buildSplitPageEntity(
                    newPageId: String,
                    newIndex: Int,
                    origFile: File,
                    rawSize: com.smartscan.reader.domain.scanner.ImageSize
                ): PageEntity {
                    val quality = qualityAnalyzer.analyzeFile(origFile)
                    val displayFile: File
                    val finalSize = if (currentFilter == PageFilter.ORIGINAL) {
                        displayFile = origFile
                        rawSize
                    } else {
                        val out = File(pagesDir, "${newPageId}_${currentFilter.name.lowercase()}_$stamp.$displayExt")
                        createdFiles.add(out)
                        displayFile = out
                        imageProcessor.renderFilteredPage(origFile, out, currentFilter, filterMaxDim)
                    }
                    return PageEntity(
                        id = newPageId,
                        documentId = documentId,
                        pageIndex = newIndex,
                        imagePath = displayFile.absolutePath,
                        originalImagePath = origFile.absolutePath,
                        filterType = currentFilter.name,
                        rotationDegrees = 0,
                        imageWidth = finalSize.width,
                        imageHeight = finalSize.height,
                        ocrStatus = OcrStatus.NONE,
                        ocrSource = OcrSource.NONE,
                        qualityScore = quality?.score ?: ImageQualityResult.UNANALYZED_SCORE,
                        qualityIssues = quality?.serializedIssues.orEmpty()
                    )
                }

                val firstPage = buildSplitPageEntity(firstPageId, targetIndex, firstOriginalFile, firstRawSize)
                val secondPage = buildSplitPageEntity(secondPageId, targetIndex + 1, secondOriginalFile, secondRawSize)

                val combinedPages = buildList {
                    addAll(allPages.take(targetIndex))
                    add(firstPage)
                    add(secondPage)
                    addAll(allPages.drop(targetIndex + 1))
                }
                val pdfFile = File(
                    document.pdfPath.ifEmpty { File(docDir, "document.pdf").absolutePath }
                )
                // Tái tạo PDF trước khi ghi Room để nếu lỗi đĩa thì không hỏng dữ liệu cũ.
                pdfBuilder.buildPdf(
                    imageFiles = combinedPages.map { File(it.imagePath) },
                    outputFile = pdfFile,
                    qualityPreset = qualityPreset
                ).getOrThrow()

                val updatedPages = documentDao.replacePageWithTwoPagesAndReindex(
                    documentId = documentId,
                    oldPageId = existingPage.id,
                    oldPageIndex = existingPage.pageIndex,
                    firstNewPage = firstPage,
                    secondNewPage = secondPage,
                    pdfPath = pdfFile.absolutePath,
                    updatedAt = stamp
                )

                val keepPaths = setOf(
                    firstPage.imagePath,
                    firstPage.originalImagePath,
                    secondPage.imagePath,
                    secondPage.originalImagePath
                )
                if (existingPage.imagePath !in keepPaths) {
                    File(existingPage.imagePath).delete()
                }
                if (existingPage.originalImagePath.isNotBlank() && existingPage.originalImagePath !in keepPaths) {
                    File(existingPage.originalImagePath).delete()
                }
                updatedPages
            } catch (e: Throwable) {
                createdFiles.forEach { if (it.exists()) it.delete() }
                throw e
            }
        }
    }

    /**
     * Lưu tài liệu mới từ danh sách ảnh trang sách đôi (mỗi ảnh đôi tự tách thành 2 trang đơn liên tiếp).
     */
    suspend fun saveBookSpreadDocument(
        title: String,
        spreadFiles: List<File>,
        options: BookSplitOptions = BookSplitOptions(),
        folderName: String = "",
        initialFilter: PageFilter = PageFilter.ORIGINAL,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<DocumentEntity> = withContext(ioDispatcher) {
        runCatching {
            require(spreadFiles.isNotEmpty()) { "Cần ít nhất 1 ảnh trang sách đôi để tách." }
            val tempDir = File(documentsRootDir, ".tmp_book_split_${clock()}_${idGenerator().take(6)}")
                .apply { mkdirs() }
            try {
                val splitSingleFiles = mutableListOf<File>()
                val totalSpreads = spreadFiles.size
                spreadFiles.forEachIndexed { idx, spread ->
                    onProgress(idx + 1, totalSpreads)
                    val firstHalf = File(tempDir, "spread_${idx}_1.jpg")
                    val secondHalf = File(tempDir, "spread_${idx}_2.jpg")
                    imageProcessor.splitBookSpread(
                        sourceFile = spread,
                        firstOutFile = firstHalf,
                        secondOutFile = secondHalf,
                        options = options.clamped()
                    )
                    splitSingleFiles.add(firstHalf)
                    splitSingleFiles.add(secondHalf)
                }

                saveScannedDocument(
                    title = title,
                    pageStreamProviders = splitSingleFiles.map { f -> { f.inputStream() } },
                    pdfStreamProvider = null,
                    folderName = folderName,
                    initialFilter = initialFilter,
                    // Mỗi nửa trang đã được auto-deskew theo options.autoDeskewEachHalf.
                    autoDeskew = false,
                    qualityPreset = qualityPreset,
                    onProgress = onProgress
                ).getOrThrow()
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }

    /**
     * Ghép Mặt trước & Mặt sau CCCD / Thẻ nhựa lên 1 trang A4 dọc chuẩn CR-80 và lưu thành tài liệu PDF 1 trang.
     */
    suspend fun saveIdCardDocument(
        title: String,
        frontFile: File,
        backFile: File,
        options: IdCardComposeOptions = IdCardComposeOptions(),
        folderName: String = "",
        qualityPreset: PdfQualityPreset = PdfQualityPreset.HIGH
    ): Result<DocumentEntity> = withContext(ioDispatcher) {
        runCatching {
            require(frontFile.exists() && frontFile.length() > 0L) { "Thiếu ảnh Mặt trước." }
            require(backFile.exists() && backFile.length() > 0L) { "Thiếu ảnh Mặt sau." }
            val tempDir = File(documentsRootDir, ".tmp_id_card_${clock()}_${idGenerator().take(6)}")
                .apply { mkdirs() }
            try {
                val composedFile = File(tempDir, "id_card_a4.jpg")
                imageProcessor.composeIdCard(
                    frontFile = frontFile,
                    backFile = backFile,
                    outputFile = composedFile,
                    options = options
                )
                saveScannedDocument(
                    title = title,
                    pageStreamProviders = listOf { composedFile.inputStream() },
                    pdfStreamProvider = null,
                    folderName = folderName,
                    // Bộ lọc + Watermark đã được vẽ hoàn chỉnh trên trang A4 ghép.
                    initialFilter = PageFilter.ORIGINAL,
                    autoDeskew = false,
                    qualityPreset = qualityPreset
                ).getOrThrow()
            } finally {
                tempDir.deleteRecursively()
            }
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
                    val srcOriginalFile = srcPage.originalImagePath
                        .takeIf { it.isNotBlank() }
                        ?.let { File(it) }
                        ?.takeIf { it.exists() && it.length() > 0L }
                    val isDeduplicatedOriginal = srcOriginalFile != null &&
                        srcOriginalFile.absolutePath == srcDisplayFile.absolutePath

                    val dstDisplayFile: File
                    val dstOriginalPath: String
                    if (isDeduplicatedOriginal) {
                        val origExt = srcOriginalFile.extension.lowercase().ifBlank { "jpg" }
                        val dstOriginalFile = File(originalsDir, "$newPageId.$origExt")
                        srcOriginalFile.copyTo(dstOriginalFile, overwrite = true)
                        dstDisplayFile = dstOriginalFile
                        dstOriginalPath = dstOriginalFile.absolutePath
                    } else {
                        val displayExt = srcDisplayFile.extension.lowercase().ifBlank { "jpg" }
                        dstDisplayFile = File(pagesDir, "${newPageId}_v$now.$displayExt")
                        srcDisplayFile.copyTo(dstDisplayFile, overwrite = true)
                        dstOriginalPath = if (srcOriginalFile != null) {
                            val origExt = srcOriginalFile.extension.lowercase().ifBlank { "jpg" }
                            val dstOriginalFile = File(originalsDir, "$newPageId.$origExt")
                            srcOriginalFile.copyTo(dstOriginalFile, overwrite = true)
                            dstOriginalFile.absolutePath
                        } else {
                            dstDisplayFile.absolutePath
                        }
                    }

                    val copiedAnnotations = stageAnnotationsForDocument(
                        documentId = mergedDocId,
                        annotations = PageAnnotationsCodec.decodeAnnotations(srcPage.annotationsJson)
                            .map { ann ->
                                if (ann is PageAnnotation.ImageStamp) {
                                    ann.copy(id = PageAnnotation.newAnnotationId("stamp"))
                                } else {
                                    ann
                                }
                            }
                    )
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
                        qualityIssues = srcPage.qualityIssues,
                        annotationsJson = PageAnnotationsCodec.encodeAnnotations(copiedAnnotations),
                        adjustmentsJson = srcPage.adjustmentsJson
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

    suspend fun insertPagesAt(
        documentId: String,
        insertIndex: Int,
        pageStreamProviders: List<() -> InputStream?>,
        initialFilter: PageFilter = PageFilter.ORIGINAL,
        autoDeskew: Boolean = false,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<List<PageEntity>> = withContext(ioDispatcher) {
        runCatching {
            require(pageStreamProviders.isNotEmpty()) { "Không có trang ảnh mới để chèn" }
            val document = documentDao.getDocumentById(documentId)
                ?: error("Không tìm thấy tài liệu")
            val existingPages = documentDao.getPagesByDocument(documentId).sortedBy { it.pageIndex }
            val safeInsertIndex = insertIndex.coerceIn(0, existingPages.size)
            val docDir = documentDirectory(documentId)
            val pagesDir = File(docDir, "pages").apply { mkdirs() }
            val originalsDir = File(pagesDir, "originals").apply { mkdirs() }
            val pdfFile = File(document.pdfPath.ifEmpty { File(docDir, "document.pdf").absolutePath })
            val now = clock()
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
                    } ?: error("Không thể đọc ảnh trang cần chèn ${idx + 1}")
                    Triple(idx, pageId, originalFile)
                }

                val completedCount = AtomicInteger(0)
                val totalNew = staged.size
                val processedPages = ImageFilterProcessor.mapConcurrentlyBounded(
                    items = staged,
                    maxConcurrency = ImageFilterProcessor.MAX_PARALLEL_PAGES
                ) { _, (idx, pageId, originalFile) ->
                    val quality = qualityAnalyzer.analyzeFile(originalFile)
                    val filterMaxDim = filterMaxDimensionFor(qualityPreset)
                    val displayFile: File
                    val size = if (!autoDeskew && initialFilter == PageFilter.ORIGINAL) {
                        displayFile = originalFile
                        imageProcessor.readImageSize(originalFile)
                    } else {
                        val displayExt = displayExtensionForFilter(initialFilter)
                        val candidateDisplay = File(pagesDir, "${pageId}_v$now.$displayExt")
                        val deskewAngle = if (autoDeskew) {
                            imageProcessor.autoDeskewIfNeeded(originalFile, candidateDisplay)
                        } else {
                            0f
                        }
                        when {
                            deskewAngle != 0f && initialFilter == PageFilter.ORIGINAL -> {
                                displayFile = candidateDisplay
                                imageProcessor.readImageSize(candidateDisplay)
                            }
                            deskewAngle != 0f -> {
                                displayFile = candidateDisplay
                                imageProcessor.renderFilteredPage(candidateDisplay, candidateDisplay, initialFilter, filterMaxDim)
                            }
                            initialFilter == PageFilter.ORIGINAL -> {
                                if (candidateDisplay.exists() && candidateDisplay.absolutePath != originalFile.absolutePath) {
                                    candidateDisplay.delete()
                                }
                                displayFile = originalFile
                                imageProcessor.readImageSize(originalFile)
                            }
                            else -> {
                                displayFile = candidateDisplay
                                imageProcessor.renderFilteredPage(originalFile, candidateDisplay, initialFilter, filterMaxDim)
                            }
                        }
                    }
                    onProgress(completedCount.incrementAndGet(), totalNew)
                    PageEntity(
                        id = pageId,
                        documentId = documentId,
                        pageIndex = safeInsertIndex + idx,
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

                val combinedPages = buildList {
                    addAll(existingPages.take(safeInsertIndex))
                    addAll(newPages)
                    addAll(existingPages.drop(safeInsertIndex))
                }
                pdfBuilder.buildPdf(
                    imageFiles = combinedPages.map { File(it.imagePath) },
                    outputFile = pdfFile,
                    qualityPreset = qualityPreset
                ).getOrThrow()

                documentDao.insertPagesAndReindex(
                    documentId = documentId,
                    insertIndex = safeInsertIndex,
                    newPages = newPages,
                    pdfPath = pdfFile.absolutePath,
                    updatedAt = now
                )
            } catch (e: Throwable) {
                newPages.forEach {
                    File(it.imagePath).delete()
                    if (it.originalImagePath.isNotEmpty() && it.originalImagePath != it.imagePath) {
                        File(it.originalImagePath).delete()
                    }
                }
                throw e
            }
        }
    }

    suspend fun splitDocument(
        sourceDocumentId: String,
        selectedPageIndices: List<Int>,
        newTitle: String,
        folderName: String = "",
        removeFromSource: Boolean = false,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<DocumentEntity> = withContext(ioDispatcher) {
        runCatching {
            val sourceDoc = documentDao.getDocumentById(sourceDocumentId)
                ?: error("Không tìm thấy tài liệu nguồn")
            val sourcePages = documentDao.getPagesByDocument(sourceDocumentId).sortedBy { it.pageIndex }
            require(sourcePages.isNotEmpty()) { "Tài liệu nguồn chưa có trang nào." }
            val distinctIndices = selectedPageIndices.distinct().sorted()
            require(distinctIndices.isNotEmpty()) { "Vui lòng chọn ít nhất 1 trang để tách." }
            require(distinctIndices.all { it in sourcePages.indices }) {
                "Danh sách trang cần tách nằm ngoài phạm vi tài liệu."
            }
            if (removeFromSource) {
                require(distinctIndices.size < sourcePages.size) {
                    "Không thể xóa hết tất cả trang khỏi tài liệu gốc. Hãy tắt tùy chọn xóa hoặc chừa lại ít nhất 1 trang."
                }
            }

            val selectedPages = distinctIndices.map { sourcePages[it] }
            val cleanTitle = newTitle.trim().ifEmpty {
                "${sourceDoc.title} (Tách ${distinctIndices.size} trang)"
            }
            val cleanFolder = folderName.trim().ifEmpty { sourceDoc.folderName }
            val newDocId = idGenerator()
            val newDocDir = documentDirectory(newDocId)
            val pagesDir = File(newDocDir, "pages").apply { mkdirs() }
            val originalsDir = File(pagesDir, "originals").apply { mkdirs() }
            val newPdfFile = File(newDocDir, "document.pdf")
            val now = clock()
            val total = selectedPages.size

            val splitDoc = try {
                val completed = AtomicInteger(0)
                val newPages = ImageFilterProcessor.mapConcurrentlyBounded(
                    items = selectedPages.mapIndexed { idx, p -> Triple(idx, idGenerator(), p) },
                    maxConcurrency = ImageFilterProcessor.MAX_PARALLEL_PAGES
                ) { _, (idx, newPageId, srcPage) ->
                    val srcDisplayFile = File(srcPage.imagePath)
                    require(srcDisplayFile.exists() && srcDisplayFile.length() > 0L) {
                        "Không tìm thấy tệp ảnh trang ${srcPage.pageIndex + 1}."
                    }
                    val srcOriginalFile = srcPage.originalImagePath
                        .takeIf { it.isNotBlank() }
                        ?.let { File(it) }
                        ?.takeIf { it.exists() && it.length() > 0L }
                    val isDeduplicated = srcOriginalFile != null &&
                        srcOriginalFile.absolutePath == srcDisplayFile.absolutePath

                    val dstDisplayFile: File
                    val dstOriginalPath: String
                    if (isDeduplicated) {
                        val origExt = srcOriginalFile.extension.lowercase().ifBlank { "jpg" }
                        val dstOrig = File(originalsDir, "$newPageId.$origExt")
                        srcOriginalFile.copyTo(dstOrig, overwrite = true)
                        dstDisplayFile = dstOrig
                        dstOriginalPath = dstOrig.absolutePath
                    } else {
                        val dispExt = srcDisplayFile.extension.lowercase().ifBlank { "jpg" }
                        dstDisplayFile = File(pagesDir, "${newPageId}_v$now.$dispExt")
                        srcDisplayFile.copyTo(dstDisplayFile, overwrite = true)
                        dstOriginalPath = if (srcOriginalFile != null) {
                            val origExt = srcOriginalFile.extension.lowercase().ifBlank { "jpg" }
                            val dstOrig = File(originalsDir, "$newPageId.$origExt")
                            srcOriginalFile.copyTo(dstOrig, overwrite = true)
                            dstOrig.absolutePath
                        } else {
                            dstDisplayFile.absolutePath
                        }
                    }

                    val copiedAnnotations = stageAnnotationsForDocument(
                        documentId = newDocId,
                        annotations = PageAnnotationsCodec.decodeAnnotations(srcPage.annotationsJson)
                            .map { ann ->
                                if (ann is PageAnnotation.ImageStamp) {
                                    ann.copy(id = PageAnnotation.newAnnotationId("stamp"))
                                } else {
                                    ann
                                }
                            }
                    )
                    onProgress(completed.incrementAndGet(), total)
                    PageEntity(
                        id = newPageId,
                        documentId = newDocId,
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
                        qualityIssues = srcPage.qualityIssues,
                        annotationsJson = PageAnnotationsCodec.encodeAnnotations(copiedAnnotations),
                        adjustmentsJson = srcPage.adjustmentsJson
                    )
                }

                pdfBuilder.buildPdf(
                    imageFiles = newPages.map { File(it.imagePath) },
                    outputFile = newPdfFile,
                    qualityPreset = qualityPreset
                ).getOrThrow()

                val createdDoc = DocumentEntity(
                    id = newDocId,
                    title = cleanTitle,
                    pdfPath = newPdfFile.absolutePath,
                    coverImagePath = newPages.first().imagePath,
                    pageCount = newPages.size,
                    sourceType = sourceDoc.sourceType,
                    folderName = cleanFolder,
                    createdAt = now,
                    updatedAt = now
                )
                documentDao.insertDocumentWithPages(createdDoc, newPages)
                createdDoc
            } catch (e: Throwable) {
                newDocDir.deleteRecursively()
                throw e
            }

            if (removeFromSource) {
                val removedIds = selectedPages.map { it.id }.toSet()
                val remainingPages = sourcePages.filterNot { it.id in removedIds }
                val sourcePdfFile = File(
                    sourceDoc.pdfPath.ifEmpty { File(documentDirectory(sourceDocumentId), "document.pdf").absolutePath }
                )
                pdfBuilder.buildPdf(
                    imageFiles = remainingPages.map { File(it.imagePath) },
                    outputFile = sourcePdfFile,
                    qualityPreset = qualityPreset
                ).getOrThrow()
                documentDao.deletePagesAndReindex(
                    documentId = sourceDocumentId,
                    pageIds = removedIds,
                    pdfPath = sourcePdfFile.absolutePath,
                    updatedAt = clock()
                )
                selectedPages.forEach { old ->
                    File(old.imagePath).delete()
                    if (old.originalImagePath.isNotBlank() && old.originalImagePath != old.imagePath) {
                        File(old.originalImagePath).delete()
                    }
                }
            }
            splitDoc
        }
    }

    /**
     * Lưu toàn bộ danh sách chú thích không phá hủy (`annotationsJson`) cho một trang,
     * tự động render lại từ `originalImagePath` -> `filter` -> `adjustments` -> `annotations` và tái tạo PDF.
     */
    suspend fun savePageAnnotations(
        documentId: String,
        pageId: String,
        annotations: List<PageAnnotation>,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
    ): Result<PageEntity> = withContext(ioDispatcher) {
        runCatching {
            val document = documentDao.getDocumentById(documentId)
                ?: error("Không tìm thấy tài liệu")
            val allPages = documentDao.getPagesByDocument(documentId).sortedBy { it.pageIndex }
            val targetIdx = allPages.indexOfFirst { it.id == pageId }
            require(targetIdx >= 0) { "Không tìm thấy trang cần cập nhật chú thích." }
            val page = allPages[targetIdx]

            val originalPath = page.originalImagePath.ifEmpty { page.imagePath }
            val originalFile = File(originalPath)
            require(originalFile.exists() && originalFile.length() > 0L) {
                "Không tìm thấy ảnh gốc của trang hiện tại."
            }
            val oldDisplayFile = File(page.imagePath)
            val stagedAnnotations = stageAnnotationsForDocument(documentId, annotations)
            val newAnnotationsJson = PageAnnotationsCodec.encodeAnnotations(stagedAnnotations)
            val currentFilter = PageFilter.fromName(page.filterType)
            val adjustments = PageAnnotationsCodec.decodeAdjustments(page.adjustmentsJson)
            val stamp = clock()

            val (newDisplayFile, newSize) = renderNonDestructiveDisplayFile(
                documentId = documentId,
                pageId = page.id,
                originalFile = originalFile,
                filter = currentFilter,
                adjustments = adjustments,
                annotations = stagedAnnotations,
                stamp = stamp,
                qualityPreset = qualityPreset
            )

            try {
                val updatedPage = page.copy(
                    imagePath = newDisplayFile.absolutePath,
                    originalImagePath = originalPath,
                    imageWidth = newSize.width,
                    imageHeight = newSize.height,
                    annotationsJson = newAnnotationsJson
                )
                val updatedPages = allPages.toMutableList().apply { set(targetIdx, updatedPage) }
                val pdfFile = File(
                    document.pdfPath.ifEmpty { File(documentDirectory(documentId), "document.pdf").absolutePath }
                )
                pdfBuilder.buildPdf(
                    imageFiles = updatedPages.map { File(it.imagePath) },
                    outputFile = pdfFile,
                    qualityPreset = qualityPreset
                ).getOrThrow()

                documentDao.updatePageRenderState(
                    pageId = page.id,
                    imagePath = updatedPage.imagePath,
                    originalImagePath = originalPath,
                    filterType = updatedPage.filterType,
                    rotationDegrees = updatedPage.rotationDegrees,
                    width = updatedPage.imageWidth,
                    height = updatedPage.imageHeight,
                    annotationsJson = newAnnotationsJson,
                    adjustmentsJson = page.adjustmentsJson
                )
                documentDao.updateDocumentMeta(
                    documentId = documentId,
                    pdfPath = pdfFile.absolutePath,
                    coverImagePath = updatedPages.first().imagePath,
                    pageCount = updatedPages.size,
                    updatedAt = stamp
                )

                if (oldDisplayFile.absolutePath != originalFile.absolutePath &&
                    oldDisplayFile.absolutePath != newDisplayFile.absolutePath
                ) {
                    oldDisplayFile.delete()
                }
                cleanupOrphanedAnnotationAssets(
                    documentId = documentId,
                    overridePageId = page.id,
                    overrideAnnotations = stagedAnnotations
                )
                updatedPage
            } catch (e: Throwable) {
                if (newDisplayFile.exists() &&
                    newDisplayFile.absolutePath != originalFile.absolutePath &&
                    newDisplayFile.absolutePath != oldDisplayFile.absolutePath
                ) {
                    newDisplayFile.delete()
                }
                throw e
            }
        }
    }

    suspend fun applyStampToPage(
        documentId: String,
        pageId: String,
        stampImageFile: File,
        placement: StampPlacement,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
    ): Result<PageEntity> = withContext(ioDispatcher) {
        runCatching {
            require(stampImageFile.exists() && stampImageFile.length() > 0L) {
                "Không tìm thấy tệp chữ ký hoặc con dấu."
            }
            val page = documentDao.getPageById(pageId)
                ?: error("Không tìm thấy trang cần đóng dấu/ký tên.")
            val stampSize = runCatching { imageProcessor.readImageSize(stampImageFile) }.getOrNull()
            val aspect = if (stampSize != null && stampSize.width > 0 && stampSize.height > 0) {
                stampSize.width.toFloat() / stampSize.height.toFloat()
            } else {
                2.4f
            }
            val existing = PageAnnotationsCodec.decodeAnnotations(page.annotationsJson)
            val newStamp = PageAnnotation.ImageStamp(
                imagePath = stampImageFile.absolutePath,
                normCenterX = placement.normCenterX,
                normCenterY = placement.normCenterY,
                normWidth = placement.normWidth,
                aspectRatio = aspect
            )
            savePageAnnotations(
                documentId = documentId,
                pageId = pageId,
                annotations = existing + newStamp,
                qualityPreset = qualityPreset
            ).getOrThrow()
        }
    }

    suspend fun restoreOriginalPage(
        documentId: String,
        pageId: String,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD
    ): Result<PageEntity> = withContext(ioDispatcher) {
        runCatching {
            val page = documentDao.getPageById(pageId)
                ?: error("Không tìm thấy trang tài liệu")
            val originalPath = page.originalImagePath.ifEmpty { page.imagePath }
            val originalFile = File(originalPath)
            require(originalFile.exists()) { "Không tìm thấy ảnh gốc để khôi phục." }
            val currentFilter = PageFilter.fromName(page.filterType)
            val stamp = clock()
            val (restoredFile, size) = renderNonDestructiveDisplayFile(
                documentId = documentId,
                pageId = page.id,
                originalFile = originalFile,
                filter = currentFilter,
                adjustments = ImageAdjustments(),
                annotations = emptyList(),
                stamp = stamp,
                qualityPreset = qualityPreset
            )
            val oldDisplay = File(page.imagePath)
            documentDao.updatePageRenderState(
                pageId = page.id,
                imagePath = restoredFile.absolutePath,
                originalImagePath = originalPath,
                filterType = currentFilter.name,
                rotationDegrees = page.rotationDegrees,
                width = size.width,
                height = size.height,
                annotationsJson = "",
                adjustmentsJson = ""
            )
            if (oldDisplay.absolutePath != originalFile.absolutePath &&
                oldDisplay.absolutePath != restoredFile.absolutePath
            ) {
                oldDisplay.delete()
            }
            cleanupOrphanedAnnotationAssets(
                documentId = documentId,
                overridePageId = page.id,
                overrideAnnotations = emptyList()
            )
            rebuildDocumentPdf(documentId, qualityPreset = qualityPreset).getOrThrow()
            page.copy(
                imagePath = restoredFile.absolutePath,
                originalImagePath = originalPath,
                imageWidth = size.width,
                imageHeight = size.height,
                annotationsJson = "",
                adjustmentsJson = ""
            )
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

    suspend fun moveDocumentToTrash(documentId: String): Result<Unit> = withContext(ioDispatcher) {
        runCatching {
            val doc = documentDao.getDocumentById(documentId)
                ?: error("Không tìm thấy tài liệu.")
            if (doc.deletedAt == null) {
                documentDao.markDocumentDeleted(documentId = documentId, deletedAt = clock())
            }
        }
    }

    suspend fun restoreDocumentFromTrash(documentId: String): Result<Unit> = withContext(ioDispatcher) {
        runCatching {
            val doc = documentDao.getDocumentById(documentId)
                ?: error("Không tìm thấy tài liệu trong Thùng rác.")
            if (doc.deletedAt != null) {
                documentDao.restoreDocument(documentId = documentId, updatedAt = clock())
            }
        }
    }

    suspend fun permanentlyDeleteDocument(documentId: String): Result<Unit> = deleteDocument(documentId)

    suspend fun emptyTrash(): Result<Int> = withContext(ioDispatcher) {
        runCatching {
            val trashed = documentDao.getTrashedDocuments()
            trashed.forEach { doc ->
                documentDao.deleteDocumentById(doc.id)
                val dir = documentDirectory(doc.id)
                if (dir.exists()) {
                    dir.deleteRecursively()
                }
            }
            trashed.size
        }
    }

    suspend fun purgeExpiredTrash(retentionMs: Long = TRASH_RETENTION_MS): Result<Int> =
        withContext(ioDispatcher) {
            runCatching {
                val safeRetention = retentionMs.coerceAtLeast(0L)
                val cutoff = clock() - safeRetention
                val expired = documentDao.getExpiredTrashedDocuments(cutoffMillis = cutoff)
                expired.forEach { doc ->
                    documentDao.deleteDocumentById(doc.id)
                    val dir = documentDirectory(doc.id)
                    if (dir.exists()) {
                        dir.deleteRecursively()
                    }
                }
                expired.size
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

    companion object {
        const val TRASH_RETENTION_DAYS = 30L
        const val TRASH_RETENTION_MS = TRASH_RETENTION_DAYS * 24L * 60L * 60L * 1000L

        fun computeRemainingTrashDays(deletedAtMs: Long, nowMs: Long = System.currentTimeMillis()): Int {
            val expiresAt = deletedAtMs + TRASH_RETENTION_MS
            val remainingMs = (expiresAt - nowMs).coerceAtLeast(0L)
            val days = (remainingMs + (24L * 60L * 60L * 1000L - 1L)) / (24L * 60L * 60L * 1000L)
            return days.toInt().coerceIn(0, TRASH_RETENTION_DAYS.toInt())
        }
    }
}
