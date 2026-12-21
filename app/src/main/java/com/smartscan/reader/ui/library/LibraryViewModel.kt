package com.smartscan.reader.ui.library

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.OcrProgress
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.domain.ai.AiDocumentNamingService
import com.smartscan.reader.domain.cloud.CloudUploadManager
import com.smartscan.reader.domain.cloud.SafStorageConnector
import com.smartscan.reader.domain.sample.SampleDocumentGenerator
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PdfImportHelper
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import com.smartscan.reader.domain.scanner.ScanResultData
import com.smartscan.reader.domain.scanner.SmartTitleGenerator
import com.smartscan.reader.domain.scanner.TitleNamingOptions
import com.smartscan.reader.domain.search.ContentSearchHit
import com.smartscan.reader.ui.common.FormatUtils
import com.smartscan.reader.ui.common.PostScanSaveCoordinator
import com.smartscan.reader.ui.common.PostScanSaveDraft
import com.smartscan.reader.ui.common.PostScanSaveRequest
import com.smartscan.reader.ui.common.PreparedPdfExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File

/** Giá trị đặc biệt cho bộ lọc thư mục "Chung" (tài liệu chưa gắn thư mục). */
const val FOLDER_FILTER_UNCATEGORIZED = "__UNCATEGORIZED__"

data class LibraryUiState(
    val documents: List<DocumentEntity> = emptyList(),
    val contentHits: List<ContentSearchHit> = emptyList(),
    val isSearchingContent: Boolean = false,
    val activeDocumentOcr: Map<String, OcrProgress> = emptyMap(),
    val totalDocumentCount: Int = 0,
    val folders: List<String> = emptyList(),
    val searchQuery: String = "",
    val selectedFolder: String? = null,
    val isGridView: Boolean = true,
    val isLoading: Boolean = true,
    val busyMessage: String? = null,
    val postScanDraft: PostScanSaveDraft? = null,
    val settings: AppSettings = AppSettings()
)

private data class ContentSearchState(
    val hits: List<ContentSearchHit> = emptyList(),
    val isSearching: Boolean = false
)

sealed interface LibraryEvent {
    data class OpenDocument(
        val documentId: String,
        val autoTitled: Boolean = false,
        val initialPageIndex: Int = 0
    ) : LibraryEvent
    data class ShowMessage(val message: String) : LibraryEvent
    data class LaunchSafCreateDocument(val prepared: PreparedPdfExport, val documentId: String) : LibraryEvent
    data class SharePreparedPdf(val prepared: PreparedPdfExport, val title: String, val documentId: String) : LibraryEvent
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class LibraryViewModel(
    private val repository: DocumentRepository,
    private val pdfImportHelper: PdfImportHelper,
    private val settingsDataStore: SettingsDataStore? = null,
    private val sampleDocumentGenerator: SampleDocumentGenerator = SampleDocumentGenerator(),
    private val smartTitleGenerator: SmartTitleGenerator = SmartTitleGenerator(),
    private val aiDocumentNamingService: AiDocumentNamingService? = null,
    private val ocrRepository: OcrRepository? = null,
    private val safStorageConnector: SafStorageConnector? = null,
    private val cloudUploadManager: CloudUploadManager? = null,
    private val postScanSaveCoordinator: PostScanSaveCoordinator? = null
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val selectedFolder = MutableStateFlow<String?>(null)
    private val isGridView = MutableStateFlow(true)
    private val busyMessage = MutableStateFlow<String?>(null)
    private val postScanDraft = MutableStateFlow<PostScanSaveDraft?>(null)
    private val settingsState = settingsDataStore?.settingsFlow ?: MutableStateFlow(AppSettings())

    private val _events = MutableSharedFlow<LibraryEvent>()
    val events: SharedFlow<LibraryEvent> = _events.asSharedFlow()

    private val activeOcrFlow: StateFlow<Map<String, OcrProgress>> =
        ocrRepository?.activeDocumentOcr ?: MutableStateFlow(emptyMap())

    private val contentSearchFlow = combine(
        searchQuery.debounce(160).distinctUntilChanged(),
        selectedFolder,
        repository.observeAllDocuments()
    ) { query, folder, _ ->
        query.trim() to folder
    }.flatMapLatest { (trimmedQuery, folder) ->
        val repo = ocrRepository
        if (repo == null || trimmedQuery.isEmpty()) {
            flowOf(ContentSearchState())
        } else {
            flow {
                emit(ContentSearchState(isSearching = true))
                val hits = runCatching {
                    repo.searchContent(rawQuery = trimmedQuery, selectedFolder = folder)
                }.getOrDefault(emptyList())
                emit(ContentSearchState(hits = hits, isSearching = false))
            }
        }
    }

    private val baseStateFlow = combine(
        repository.observeAllDocuments(),
        repository.observeFolders(),
        searchQuery,
        selectedFolder,
        isGridView
    ) { docs, folders, query, folder, grid ->
        val trimmedQuery = query.trim()
        val filtered = docs.filter { doc ->
            val matchesFolder = when (folder) {
                null -> true
                FOLDER_FILTER_UNCATEGORIZED -> doc.folderName.isBlank()
                else -> doc.folderName.equals(folder, ignoreCase = true)
            }
            val matchesQuery = trimmedQuery.isEmpty() ||
                doc.title.contains(trimmedQuery, ignoreCase = true) ||
                doc.folderName.contains(trimmedQuery, ignoreCase = true)
            matchesFolder && matchesQuery
        }
        LibraryUiState(
            documents = filtered,
            totalDocumentCount = docs.size,
            folders = folders,
            searchQuery = query,
            selectedFolder = folder,
            isGridView = grid,
            isLoading = false
        )
    }

    private val extraUiFlow = combine(
        busyMessage,
        postScanDraft,
        settingsState
    ) { busy, draft, settings ->
        Triple(busy, draft, settings)
    }

    val uiState: StateFlow<LibraryUiState> = combine(
        baseStateFlow,
        contentSearchFlow,
        activeOcrFlow,
        extraUiFlow
    ) { base, contentSearch, activeOcr, extra ->
        base.copy(
            contentHits = if (base.searchQuery.isBlank()) emptyList() else contentSearch.hits,
            isSearchingContent = if (base.searchQuery.isBlank()) false else contentSearch.isSearching,
            activeDocumentOcr = activeOcr,
            busyMessage = extra.first,
            postScanDraft = extra.second,
            settings = extra.third
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LibraryUiState()
    )

    fun updateSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun selectFolder(folder: String?) {
        selectedFolder.value = folder
    }

    fun toggleViewMode() {
        isGridView.value = !isGridView.value
    }

    fun saveScanResult(
        contentResolver: ContentResolver,
        scanResult: ScanResultData,
        initialFilter: PageFilter? = null
    ) {
        if (busyMessage.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang lưu tài liệu..."
            val settings = settingsDataStore?.getSettings()
            val targetFilter = initialFilter
                ?: when {
                    settings?.autoEnhanceTextOnImport == true -> PageFilter.SHARP_TEXT
                    else -> settings?.defaultPageFilter ?: PageFilter.ORIGINAL
                }
            val autoNameEnabled = settings?.autoNameAfterScan ?: true
            val targetFolder = selectedFolder.value
                ?.takeUnless { it == FOLDER_FILTER_UNCATEGORIZED }
                .orEmpty()

            val result = repository.saveScannedDocument(
                title = FormatUtils.formatDateTimeTitle("Scan"),
                pageStreamProviders = scanResult.pageUris.map { uri ->
                    { contentResolver.openInputStream(uri) }
                },
                pdfStreamProvider = scanResult.pdfUri?.let { pdfUri ->
                    { contentResolver.openInputStream(pdfUri) }
                },
                folderName = targetFolder,
                initialFilter = targetFilter,
                autoDeskew = settings?.autoEnhanceTextOnImport == true,
                qualityPreset = settings?.pdfQualityPreset ?: PdfQualityPreset.STANDARD,
                onProgress = { current, total ->
                    busyMessage.value = "Đang lưu trang $current/$total..."
                }
            )
            result.onSuccess { doc ->
                var finalDoc = doc
                var usedSmartTitle = false
                var suggestedTitles: List<String> = emptyList()
                var suggestedFolder = ""
                if (autoNameEnabled && doc.coverImagePath.isNotBlank()) {
                    busyMessage.value = "Đang đọc tiêu đề trang 1..."
                    val coverFile = File(doc.coverImagePath)
                    val namingOptions = TitleNamingOptions(
                        stripAccents = settings?.namingStripAccents ?: true,
                        preferDocumentDate = settings?.namingPreferDocumentDate ?: true
                    )
                    val smartResult = smartTitleGenerator.generateTitleFromImage(
                        firstPageFile = coverFile,
                        timestampMillis = doc.createdAt,
                        options = namingOptions
                    )
                    var bestTitle = smartResult.title
                    var hasUsefulTitle = smartResult.usedDetectedHeading

                    // Tầng 2: Nếu bật AI và có provider khả dụng, nâng cấp đặt tên & tóm tắt 1 dòng
                    val namingService = aiDocumentNamingService
                    if (namingService != null &&
                        settings?.namingUseAiWhenAvailable == true &&
                        settings.hasAnyTextAiProvider
                    ) {
                        busyMessage.value = "AI đang chuẩn hóa tên & tóm tắt..."
                        val aiResult = namingService.suggestNaming(
                            pageText = smartResult.extractedText,
                            firstPageImage = coverFile,
                            timestampMillis = doc.createdAt,
                            fallbackDateYyMmDd = smartResult.detectedDateYyMmDd
                        )
                        aiResult.onSuccess { rec ->
                            bestTitle = rec.title
                            hasUsefulTitle = true
                            suggestedTitles = rec.alternativeTitles
                            suggestedFolder = rec.suggestedFolder
                            repository.updateDocumentAiMetadata(
                                documentId = doc.id,
                                docCategory = rec.category,
                                aiSummary = rec.oneLineSummary
                            )
                            finalDoc = finalDoc.copy(
                                docCategory = rec.category,
                                aiSummary = rec.oneLineSummary
                            )
                        }
                    } else if (smartResult.isOfficialDocument) {
                        repository.updateDocumentAiMetadata(
                            documentId = doc.id,
                            docCategory = "OFFICIAL_DOCUMENT",
                            aiSummary = smartResult.summary
                        )
                        finalDoc = finalDoc.copy(
                            docCategory = "OFFICIAL_DOCUMENT",
                            aiSummary = smartResult.summary
                        )
                    }

                    if (hasUsefulTitle && bestTitle != doc.title) {
                        val renamed = repository.renameDocument(doc.id, bestTitle)
                        if (renamed.isSuccess) {
                            finalDoc = finalDoc.copy(title = bestTitle)
                            usedSmartTitle = true
                        }
                    }
                    if (suggestedTitles.isEmpty() && hasUsefulTitle) {
                        suggestedTitles = listOfNotNull(
                            smartResult.title.takeIf { it != finalDoc.title },
                            smartResult.summary.takeIf { it.isNotBlank() && it != finalDoc.title }
                        )
                    }
                }
                busyMessage.value = null
                val autoOcrEnabled = settings?.autoOcrAfterImport ?: true
                val startedAutoOcr = if (autoOcrEnabled) {
                    ocrRepository?.enqueueBackgroundOcr(finalDoc.id, OcrMode.MLKIT_OFFLINE) == true
                } else {
                    false
                }
                val promptSave = settings?.promptSaveDestinationAfterScan ?: true
                if (promptSave && postScanSaveCoordinator != null) {
                    postScanDraft.value = PostScanSaveDraft(
                        document = finalDoc,
                        suggestedTitles = suggestedTitles,
                        suggestedFolder = suggestedFolder,
                        autoTitled = usedSmartTitle,
                        initialQualityPreset = settings?.pdfQualityPreset ?: PdfQualityPreset.STANDARD
                    )
                } else {
                    val baseMsg = if (usedSmartTitle) {
                        "Đã tự đặt tên: \"${finalDoc.title}\""
                    } else {
                        "Đã lưu \"${finalDoc.title}\" (${finalDoc.pageCount} trang)"
                    }
                    val savedMsg = if (startedAutoOcr) "$baseMsg • Đang OCR nền..." else baseMsg
                    _events.emit(LibraryEvent.ShowMessage(savedMsg))
                    _events.emit(LibraryEvent.OpenDocument(finalDoc.id, autoTitled = usedSmartTitle))
                }
            }.onFailure { err ->
                busyMessage.value = null
                _events.emit(LibraryEvent.ShowMessage("Lỗi khi lưu bản quét: ${err.message ?: "Không rõ"}"))
            }
        }
    }

    fun createSampleDocument() {
        if (busyMessage.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang tạo tài liệu tiếng Anh mẫu..."
            val result = runCatching {
                val bundle = withContext(Dispatchers.Default) {
                    sampleDocumentGenerator.generateSampleEnglishDocument()
                }
                repository.saveScannedDocument(
                    title = bundle.title,
                    pageStreamProviders = bundle.pages.map { page ->
                        { ByteArrayInputStream(page.jpegBytes) }
                    },
                    folderName = bundle.folderName,
                    initialFilter = PageFilter.ORIGINAL,
                    onProgress = { current, total ->
                        busyMessage.value = "Đang tạo trang mẫu $current/$total..."
                    }
                ).getOrThrow()
            }
            busyMessage.value = null
            result.onSuccess { doc ->
                _events.emit(
                    LibraryEvent.ShowMessage("Đã tạo tài liệu mẫu \"${doc.title}\" (${doc.pageCount} trang)")
                )
                _events.emit(LibraryEvent.OpenDocument(doc.id))
            }.onFailure { err ->
                _events.emit(
                    LibraryEvent.ShowMessage("Không thể tạo tài liệu mẫu: ${err.message ?: "Không rõ"}")
                )
            }
        }
    }

    fun importPdf(uri: Uri) {
        if (busyMessage.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang đọc file PDF..."
            val docId = repository.newDocumentId()
            val targetFolder = selectedFolder.value
                ?.takeUnless { it == FOLDER_FILTER_UNCATEGORIZED }
                .orEmpty()
            try {
                val imported = pdfImportHelper.importPdf(
                    sourceUri = uri,
                    documentId = docId,
                    documentDir = repository.documentDirectory(docId),
                    onProgress = { current, total ->
                        busyMessage.value = "Đang chuyển trang PDF $current/$total..."
                    }
                )
                val saved = repository.saveImportedPdf(imported, folderName = targetFolder)
                busyMessage.value = null
                saved.onSuccess { doc ->
                    val settings = settingsDataStore?.getSettings()
                    val autoOcrEnabled = settings?.autoOcrAfterImport ?: true
                    val startedAutoOcr = if (autoOcrEnabled) {
                        ocrRepository?.enqueueBackgroundOcr(doc.id, OcrMode.MLKIT_OFFLINE) == true
                    } else {
                        false
                    }
                    val promptSave = settings?.promptSaveDestinationAfterScan ?: true
                    if (promptSave && postScanSaveCoordinator != null) {
                        postScanDraft.value = PostScanSaveDraft(
                            document = doc,
                            initialQualityPreset = settings?.pdfQualityPreset ?: PdfQualityPreset.STANDARD
                        )
                    } else {
                        val message = if (startedAutoOcr) {
                            "Đã nhập \"${doc.title}\" (${doc.pageCount} trang) • Đang OCR nền..."
                        } else {
                            "Đã nhập \"${doc.title}\" (${doc.pageCount} trang)"
                        }
                        _events.emit(LibraryEvent.ShowMessage(message))
                        _events.emit(LibraryEvent.OpenDocument(doc.id))
                    }
                }.onFailure { err ->
                    repository.documentDirectory(docId).deleteRecursively()
                    _events.emit(LibraryEvent.ShowMessage("Lỗi lưu PDF: ${err.message ?: "Không rõ"}"))
                }
            } catch (e: Throwable) {
                busyMessage.value = null
                repository.documentDirectory(docId).deleteRecursively()
                _events.emit(LibraryEvent.ShowMessage("Không thể nhập PDF: ${e.message ?: "Không rõ"}"))
            }
        }
    }

    fun renameDocument(documentId: String, newTitle: String) {
        viewModelScope.launch {
            repository.renameDocument(documentId, newTitle)
                .onSuccess { _events.emit(LibraryEvent.ShowMessage("Đã đổi tên tài liệu")) }
                .onFailure { _events.emit(LibraryEvent.ShowMessage(it.message ?: "Không thể đổi tên")) }
        }
    }

    fun moveDocumentToFolder(documentId: String, folderName: String) {
        viewModelScope.launch {
            repository.moveDocumentToFolder(documentId, folderName)
                .onSuccess {
                    val label = folderName.ifBlank { "Chung" }
                    _events.emit(LibraryEvent.ShowMessage("Đã chuyển vào thư mục \"$label\""))
                }
                .onFailure { _events.emit(LibraryEvent.ShowMessage(it.message ?: "Không thể chuyển thư mục")) }
        }
    }

    fun deleteDocument(documentId: String) {
        viewModelScope.launch {
            ocrRepository?.cancelBackgroundOcr(documentId)
            repository.deleteDocument(documentId)
                .onSuccess { _events.emit(LibraryEvent.ShowMessage("Đã xóa tài liệu")) }
                .onFailure { _events.emit(LibraryEvent.ShowMessage(it.message ?: "Không thể xóa tài liệu")) }
        }
    }

    fun dismissPostScanDraftAndOpen() {
        val draft = postScanDraft.value ?: return
        postScanDraft.value = null
        viewModelScope.launch {
            _events.emit(LibraryEvent.OpenDocument(draft.document.id, autoTitled = draft.autoTitled))
        }
    }

    fun confirmPostScanSave(request: PostScanSaveRequest) {
        val coordinator = postScanSaveCoordinator ?: run {
            dismissPostScanDraftAndOpen()
            return
        }
        postScanDraft.value = null
        viewModelScope.launch {
            busyMessage.value = "Đang hoàn tất lưu tài liệu..."
            val result = coordinator.execute(request) { progress ->
                busyMessage.value = progress
            }
            busyMessage.value = null
            result.onSuccess { outcome ->
                _events.emit(LibraryEvent.ShowMessage(outcome.message))
                when {
                    outcome.pendingSafCreate != null ->
                        _events.emit(LibraryEvent.LaunchSafCreateDocument(outcome.pendingSafCreate, outcome.document.id))
                    outcome.pendingShare != null ->
                        _events.emit(LibraryEvent.SharePreparedPdf(outcome.pendingShare, outcome.document.title, outcome.document.id))
                    outcome.shouldOpenViewer ->
                        _events.emit(LibraryEvent.OpenDocument(outcome.document.id, autoTitled = request.autoTitled))
                }
            }.onFailure { err ->
                _events.emit(LibraryEvent.ShowMessage(err.message ?: "Không thể hoàn tất lưu tài liệu."))
                _events.emit(LibraryEvent.OpenDocument(request.document.id, autoTitled = request.autoTitled))
            }
        }
    }

    fun saveDefaultSafTree(treeUri: Uri) {
        val connector = safStorageConnector ?: return
        val ds = settingsDataStore ?: return
        viewModelScope.launch {
            connector.takePersistableTreePermission(treeUri)
                .onSuccess { label ->
                    ds.setSafDefaultFolder(treeUri.toString(), label)
                    _events.emit(LibraryEvent.ShowMessage("Đã đặt thư mục lưu mặc định: \"$label\""))
                }
                .onFailure { err ->
                    _events.emit(LibraryEvent.ShowMessage(err.message ?: "Không thể lưu quyền thư mục."))
                }
        }
    }

    fun writePreparedPdfToSafUri(targetUri: Uri, prepared: PreparedPdfExport, openDocumentId: String?) {
        val connector = safStorageConnector ?: return
        viewModelScope.launch {
            busyMessage.value = "Đang lưu PDF ra thư mục đã chọn..."
            val res = connector.writeFileToDocumentUri(targetUri, prepared.file)
            if (prepared.isTemporary) runCatching { prepared.file.delete() }
            busyMessage.value = null
            res.onSuccess {
                _events.emit(LibraryEvent.ShowMessage("Đã lưu \"${prepared.suggestedFileName}\" thành công"))
                if (openDocumentId != null) {
                    _events.emit(LibraryEvent.OpenDocument(openDocumentId))
                }
            }.onFailure { err ->
                _events.emit(LibraryEvent.ShowMessage(err.message ?: "Không thể ghi tệp PDF."))
            }
        }
    }

    fun retryCloudUpload(documentId: String) {
        val manager = cloudUploadManager ?: return
        viewModelScope.launch {
            manager.retryDocument(documentId)
            _events.emit(LibraryEvent.ShowMessage("Đang thử tải lại tài liệu lên Cloud..."))
        }
    }

    fun notifyMessage(message: String) {
        viewModelScope.launch {
            _events.emit(LibraryEvent.ShowMessage(message))
        }
    }

    companion object {
        fun factory(
            repository: DocumentRepository,
            pdfImportHelper: PdfImportHelper,
            settingsDataStore: SettingsDataStore,
            sampleDocumentGenerator: SampleDocumentGenerator,
            smartTitleGenerator: SmartTitleGenerator = SmartTitleGenerator(),
            aiDocumentNamingService: AiDocumentNamingService? = null,
            ocrRepository: OcrRepository? = null,
            safStorageConnector: SafStorageConnector? = null,
            cloudUploadManager: CloudUploadManager? = null,
            postScanSaveCoordinator: PostScanSaveCoordinator? = null
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return LibraryViewModel(
                    repository = repository,
                    pdfImportHelper = pdfImportHelper,
                    settingsDataStore = settingsDataStore,
                    sampleDocumentGenerator = sampleDocumentGenerator,
                    smartTitleGenerator = smartTitleGenerator,
                    aiDocumentNamingService = aiDocumentNamingService,
                    ocrRepository = ocrRepository,
                    safStorageConnector = safStorageConnector,
                    cloudUploadManager = cloudUploadManager,
                    postScanSaveCoordinator = postScanSaveCoordinator
                ) as T
            }
        }
    }
}
