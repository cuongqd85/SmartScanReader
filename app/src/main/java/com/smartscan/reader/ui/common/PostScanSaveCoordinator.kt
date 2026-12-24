package com.smartscan.reader.ui.common

import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.domain.cloud.CloudFileNameHelper
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.cloud.CloudUploadManager
import com.smartscan.reader.domain.cloud.SafStorageConnector
import com.smartscan.reader.domain.export.SearchablePdfExporter
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import com.smartscan.reader.domain.scanner.PdfExportOptions
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class PreparedPdfExport(
    val file: File,
    val suggestedFileName: String,
    val isTemporary: Boolean
)

data class PostScanExecutionOutcome(
    val document: DocumentEntity,
    val message: String,
    val pendingSafCreate: PreparedPdfExport? = null,
    val pendingShare: PreparedPdfExport? = null,
    val shouldOpenViewer: Boolean = true
)

/**
 * Điều phối chung luồng "Hoàn tất & Chọn nơi lưu" cho cả Scan, Import PDF và Share Intent:
 * cập nhật tên/thư mục, chuẩn bị PDF theo định dạng & mức nén, rồi xuất ra SAF / Cloud / Share Sheet.
 */
class PostScanSaveCoordinator(
    private val documentRepository: DocumentRepository,
    private val ocrRepository: OcrRepository,
    private val settingsDataStore: SettingsDataStore,
    private val searchablePdfExporter: SearchablePdfExporter,
    private val safStorageConnector: SafStorageConnector? = null,
    private val cloudUploadManager: CloudUploadManager,
    private val exportsDir: File
) {
    suspend fun execute(
        request: PostScanSaveRequest,
        onProgress: (String) -> Unit = {}
    ): Result<PostScanExecutionOutcome> = try {
        Result.success(executeInternal(request, onProgress))
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Throwable) {
        Result.failure(err)
    }

    private suspend fun executeInternal(
        request: PostScanSaveRequest,
        onProgress: (String) -> Unit
    ): PostScanExecutionOutcome {
        var doc = request.document
        val rawFinalTitle = request.finalTitle.trim()
        val cleanTitle = if (rawFinalTitle.isBlank() || FormatUtils.isBareScanDatePrefix(rawFinalTitle)) {
            FormatUtils.finalizeScanTitle(rawFinalTitle.ifBlank { doc.title }, doc.createdAt)
        } else {
            rawFinalTitle
        }
        if (cleanTitle != doc.title) {
            documentRepository.renameDocument(doc.id, cleanTitle).getOrThrow()
            doc = doc.copy(title = cleanTitle)
        }
        val cleanFolder = request.finalFolder.trim()
        if (cleanFolder != doc.folderName) {
            documentRepository.moveDocumentToFolder(doc.id, cleanFolder).getOrThrow()
            doc = doc.copy(folderName = cleanFolder)
        }

        val settings = settingsDataStore.getSettings()
        val exportOptions = PdfExportOptions(userPassword = request.pdfPassword)
        return when (val dest = request.destination) {
            PostScanDestination.AppOnly -> {
                if (request.outputFormat == PostScanOutputFormat.SEARCHABLE_PDF && !exportOptions.hasPassword) {
                    onProgress("Đang tạo bản Searchable PDF...")
                    val prepared = preparePdfFile(doc, request.outputFormat, request.qualityPreset, onProgress, exportOptions)
                    try {
                        val targetPdf = File(
                            doc.pdfPath.ifBlank {
                                File(documentRepository.documentDirectory(doc.id), "document.pdf").absolutePath
                            }
                        )
                        if (prepared.file.exists() && prepared.file.absolutePath != targetPdf.absolutePath) {
                            withContext(Dispatchers.IO) {
                                ImageFilterProcessor.replaceFileAtomically(prepared.file, targetPdf)
                            }
                            doc = doc.copy(pdfPath = targetPdf.absolutePath)
                        }
                        PostScanExecutionOutcome(
                            document = doc,
                            message = "Đã lưu \"${doc.title}\" dưới dạng Searchable PDF"
                        )
                    } finally {
                        if (prepared.isTemporary) {
                            runCatching { prepared.file.delete() }
                        }
                    }
                } else if (exportOptions.hasPassword) {
                    onProgress("Đang khóa mật khẩu PDF (AES-128)...")
                    val targetPdf = File(
                        doc.pdfPath.ifBlank {
                            File(documentRepository.documentDirectory(doc.id), "document.pdf").absolutePath
                        }
                    )
                    val encrypted = documentRepository.exportCompressedPdf(
                        documentId = doc.id,
                        outputFile = targetPdf,
                        qualityPreset = request.qualityPreset,
                        options = exportOptions
                    ).getOrThrow()
                    doc = doc.copy(pdfPath = encrypted.absolutePath)
                    PostScanExecutionOutcome(
                        document = doc,
                        message = "Đã lưu \"${doc.title}\" (${doc.pageCount} trang • Đã khóa mật khẩu PDF)"
                    )
                } else {
                    if (request.qualityPreset != request.initialQualityPreset) {
                        onProgress("Đang nén lại PDF (${request.qualityPreset.shortLabel})...")
                        val rebuilt = documentRepository.rebuildDocumentPdf(doc.id, request.qualityPreset).getOrThrow()
                        doc = doc.copy(pdfPath = rebuilt.absolutePath)
                    }
                    PostScanExecutionOutcome(
                        document = doc,
                        message = "Đã lưu \"${doc.title}\" (${doc.pageCount} trang)"
                    )
                }
            }

            PostScanDestination.SafDefaultFolder -> {
                val connector = requireNotNull(safStorageConnector) {
                    "Bộ lưu trữ thiết bị (SAF) chưa sẵn sàng."
                }
                val prepared = preparePdfFile(doc, request.outputFormat, request.qualityPreset, onProgress, exportOptions)
                onProgress("Đang lưu vào thư mục máy...")
                val saved = connector.saveFileToTreeUri(
                    treeUriString = settings.safDefaultTreeUri,
                    sourceFile = prepared.file,
                    desiredFileName = prepared.suggestedFileName
                ).getOrElse { err ->
                    if (prepared.isTemporary) runCatching { prepared.file.delete() }
                    throw err
                }
                if (prepared.isTemporary) runCatching { prepared.file.delete() }
                PostScanExecutionOutcome(
                    document = doc,
                    message = "Đã lưu \"${saved.fileName}\" vào \"${saved.folderLabel}\""
                )
            }

            PostScanDestination.SafCreateDocument -> {
                val prepared = preparePdfFile(doc, request.outputFormat, request.qualityPreset, onProgress, exportOptions)
                PostScanExecutionOutcome(
                    document = doc,
                    message = "Chọn nơi lưu cho \"${prepared.suggestedFileName}\"",
                    pendingSafCreate = prepared,
                    shouldOpenViewer = false
                )
            }

            is PostScanDestination.DirectCloud -> {
                val account = settings.cloudAccountFor(dest.provider)
                require(account.isConnected) {
                    "Chưa liên kết ${dest.provider.displayName}. Vào Cài đặt → Liên kết Cloud."
                }
                val prepared = preparePdfFile(doc, request.outputFormat, request.qualityPreset, onProgress, exportOptions)
                val targetFolder = account.toTargetFolder()
                val task = cloudUploadManager.enqueueUpload(
                    documentId = doc.id,
                    documentTitle = if (request.outputFormat == PostScanOutputFormat.SEARCHABLE_PDF) {
                        "${doc.title}_searchable"
                    } else {
                        doc.title
                    },
                    filePath = prepared.file.absolutePath,
                    provider = dest.provider,
                    folder = targetFolder,
                    deleteFileAfterUpload = prepared.isTemporary
                )
                PostScanExecutionOutcome(
                    document = doc,
                    message = "Đang tải \"${task.fileName}\" lên ${dest.provider.displayName} (${task.folderName})..."
                )
            }

            PostScanDestination.ShareNow -> {
                val prepared = preparePdfFile(doc, request.outputFormat, request.qualityPreset, onProgress, exportOptions)
                PostScanExecutionOutcome(
                    document = doc,
                    message = "Đang mở bảng chia sẻ...",
                    pendingShare = prepared,
                    shouldOpenViewer = false
                )
            }
        }
    }

    suspend fun preparePdfFile(
        doc: DocumentEntity,
        outputFormat: PostScanOutputFormat,
        qualityPreset: PdfQualityPreset,
        onProgress: (String) -> Unit = {},
        pdfExportOptions: PdfExportOptions = PdfExportOptions()
    ): PreparedPdfExport = withContext(Dispatchers.IO) {
        if (!exportsDir.exists()) exportsDir.mkdirs()

        if (outputFormat == PostScanOutputFormat.SEARCHABLE_PDF) {
            var exportPages = ocrRepository.getDocumentExportPages(doc.id)
            if (exportPages.sumOf { it.paragraphs.size } == 0) {
                if (ocrRepository.isDocumentOcrRunning(doc.id)) {
                    onProgress("Đang chờ OCR nền hoàn tất...")
                    var waitedMs = 0L
                    while (ocrRepository.isDocumentOcrRunning(doc.id) && waitedMs < 30_000L) {
                        kotlinx.coroutines.delay(400L)
                        waitedMs += 400L
                    }
                    exportPages = ocrRepository.getDocumentExportPages(doc.id)
                }
                if (exportPages.sumOf { it.paragraphs.size } == 0) {
                    onProgress("Đang chạy OCR Offline để tạo Searchable PDF...")
                    ocrRepository.runOcrForDocument(
                        documentId = doc.id,
                        modeOverride = OcrMode.MLKIT_OFFLINE,
                        skipAlreadyDone = true
                    ).getOrThrow()
                    exportPages = ocrRepository.getDocumentExportPages(doc.id)
                }
            }
            onProgress("Đang xuất Searchable PDF (${qualityPreset.shortLabel})...")
            val exported = searchablePdfExporter.export(
                documentTitle = doc.title,
                pages = exportPages,
                outputDir = exportsDir,
                qualityPreset = qualityPreset,
                options = pdfExportOptions
            ).getOrThrow()
            PreparedPdfExport(
                file = exported,
                suggestedFileName = CloudFileNameHelper.buildSafePdfFileName(doc.title, suffix = "_searchable"),
                isTemporary = true
            )
        } else {
            val safeName = CloudFileNameHelper.buildSafePdfFileName(doc.title)
            val pages = documentRepository.getPages(doc.id)
            val sourcePdf = File(doc.pdfPath)
            if (pages.isNotEmpty()) {
                onProgress("Đang nén PDF (${qualityPreset.shortLabel})...")
                val compressedOut = File(exportsDir, "${doc.id}_${qualityPreset.name.lowercase()}_$safeName")
                val built = documentRepository.exportCompressedPdf(
                    documentId = doc.id,
                    outputFile = compressedOut,
                    qualityPreset = qualityPreset,
                    options = pdfExportOptions
                )
                if (built.isSuccess) {
                    return@withContext PreparedPdfExport(
                        file = built.getOrThrow(),
                        suggestedFileName = safeName,
                        isTemporary = true
                    )
                }
                if (pdfExportOptions.hasPassword) {
                    throw built.exceptionOrNull() ?: IllegalStateException("Không thể mã hóa mật khẩu cho tệp PDF.")
                }
            }
            require(sourcePdf.exists() && sourcePdf.length() > 0L) {
                "Không tìm thấy tệp PDF gốc của tài liệu."
            }
            PreparedPdfExport(
                file = sourcePdf,
                suggestedFileName = safeName,
                isTemporary = false
            )
        }
    }

    suspend fun uploadExistingOrCompressedToCloud(
        doc: DocumentEntity,
        provider: CloudProviderType,
        qualityPreset: PdfQualityPreset,
        onProgress: (String) -> Unit = {},
        pdfExportOptions: PdfExportOptions = PdfExportOptions()
    ): Result<String> = try {
        val settings = settingsDataStore.getSettings()
        val account = settings.cloudAccountFor(provider)
        require(account.isConnected) {
            "Chưa liên kết ${provider.displayName}. Hãy kết nối trong Cài đặt."
        }
        val prepared = preparePdfFile(
            doc = doc,
            outputFormat = PostScanOutputFormat.ORIGINAL_PDF,
            qualityPreset = qualityPreset,
            onProgress = onProgress,
            pdfExportOptions = pdfExportOptions
        )
        val task = cloudUploadManager.enqueueUpload(
            documentId = doc.id,
            documentTitle = doc.title,
            filePath = prepared.file.absolutePath,
            provider = provider,
            folder = account.toTargetFolder(),
            deleteFileAfterUpload = prepared.isTemporary
        )
        Result.success("Đã đưa \"${task.fileName}\" vào hàng đợi tải lên ${provider.displayName} (${task.folderName})")
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Throwable) {
        Result.failure(err)
    }
}
