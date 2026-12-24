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
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.cloud.CloudUploadManager
import com.smartscan.reader.domain.cloud.SafStorageConnector
import com.smartscan.reader.domain.sample.SampleDocumentGenerator
import com.smartscan.reader.domain.scanner.BookSplitOptions
import com.smartscan.reader.domain.scanner.IdCardComposeOptions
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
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
    val isSelectionMode: Boolean = false,
    val selectedDocumentIds: List<String> = emptyList(),
    val trashedDocuments: List<DocumentEntity> = emptyList(),
    val settings: AppSettings = AppSettings(),
    private val selectableDocumentsById: Map<String, DocumentEntity> = emptyMap()
) {
    val trashedCount: Int get() = trashedDocuments.size
    val selectedCount: Int get() = selectedDocumentIds.size
    val selectedDocuments: List<DocumentEntity>
        get() {
            if (selectedDocumentIds.isEmpty()) return emptyList()
            val byId = if (selectableDocumentsById.isNotEmpty()) {
                selectableDocumentsById
            } else {
                documents.associateBy { it.id }
            }
            return selectedDocumentIds.mapNotNull { byId[it] }
        }
}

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
    private val pdfImportHelper: PdfImportHelper? = null,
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
    private val selectionModeActive = MutableStateFlow(false)
    private val selectedDocIds = MutableStateFlow<List<String>>(emptyList())
    private val settingsState = settingsDataStore?.settingsFlow ?: MutableStateFlow(AppSettings())

    private val _events = Channel<LibraryEvent>(Channel.BUFFERED)
    val events: Flow<LibraryEvent> = _events.receiveAsFlow()

    private val activeOcrFlow: StateFlow<Map<String, OcrProgress>> =
        ocrRepository?.activeDocumentOcr ?: MutableStateFlow(emptyMap())

    private val ocrSearchTriggerFlow: Flow<com.smartscan.reader.data.local.dao.OcrSearchTrigger?> =
        ocrRepository?.observeOcrSearchTrigger() ?: flowOf(null)

    private val contentSearchFlow = combine(
        searchQuery.debounce(160).distinctUntilChanged(),
        selectedFolder,
        repository.observeAllDocuments(),
        ocrSearchTriggerFlow
    ) { query, folder, _, _ ->
        query.trim() to folder
    }.flatMapLatest { (trimmedQuery, folder) ->
        val repo = ocrRepository
        if (repo == null || trimmedQuery.isEmpty()) {
            flowOf(ContentSearchState())
        } else {
            flow {
                emit(ContentSearchState(isSearching = true))
                val hits = try {
                    repo.searchContent(rawQuery = trimmedQuery, selectedFolder = folder)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    emptyList()
                }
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
            isLoading = false,
            selectableDocumentsById = docs.associateBy { it.id }
        )
    }

    private data class SelectionUiState(
        val active: Boolean = false,
        val ids: List<String> = emptyList()
    )

    private val selectionUiFlow = combine(
        selectionModeActive,
        selectedDocIds
    ) { active, ids ->
        SelectionUiState(active = active, ids = ids)
    }

    private val extraUiFlow = combine(
        busyMessage,
        postScanDraft,
        settingsState,
        selectionUiFlow,
        repository.observeTrashedDocuments()
    ) { busy, draft, settings, selection, trashed ->
        ExtraUiTuple(busy, draft, settings, selection, trashed)
    }

    private data class ExtraUiTuple(
        val busy: String?,
        val draft: PostScanSaveDraft?,
        val settings: AppSettings,
        val selection: SelectionUiState,
        val trashed: List<DocumentEntity>
    )

    val uiState: StateFlow<LibraryUiState> = combine(
        baseStateFlow,
        contentSearchFlow,
        activeOcrFlow,
        extraUiFlow
    ) { base, contentSearch, activeOcr, extra ->
        val hitIds = if (base.searchQuery.isBlank()) emptySet() else contentSearch.hits.map { it.documentId }.toSet()
        val validIds = base.documents.map { it.id }.toSet() + hitIds
        val sanitizedIds = extra.selection.ids.filter { it in validIds }
        val hasSelectable = base.documents.isNotEmpty() || hitIds.isNotEmpty()
        base.copy(
            contentHits = if (base.searchQuery.isBlank()) emptyList() else contentSearch.hits,
            isSearchingContent = if (base.searchQuery.isBlank()) false else contentSearch.isSearching,
            activeDocumentOcr = activeOcr,
            busyMessage = extra.busy,
            postScanDraft = extra.draft,
            isSelectionMode = extra.selection.active && hasSelectable,
            selectedDocumentIds = sanitizedIds,
            trashedDocuments = extra.trashed,
            settings = extra.settings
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
            val autoNameEnabled = settings?.autoNameAfterScan ?: false
            val targetFolder = selectedFolder.value
                ?.takeUnless { it == FOLDER_FILTER_UNCATEGORIZED }
                .orEmpty()
            val promptSave = settings?.promptSaveDestinationAfterScan ?: true
            val initialTitle = if (promptSave && !autoNameEnabled) {
                FormatUtils.formatScanDatePrefix()
            } else {
                FormatUtils.finalizeScanTitle(FormatUtils.formatScanDatePrefix())
            }

            val result = repository.saveScannedDocument(
                title = initialTitle,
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
                    _events.send(LibraryEvent.ShowMessage(savedMsg))
                    _events.send(LibraryEvent.OpenDocument(finalDoc.id, autoTitled = usedSmartTitle))
                }
            }.onFailure { err ->
                busyMessage.value = null
                _events.send(LibraryEvent.ShowMessage("Lỗi khi lưu bản quét: ${err.message ?: "Không rõ"}"))
            }
        }
    }

    fun saveComposedIdCard(
        title: String,
        frontFile: File,
        backFile: File,
        options: IdCardComposeOptions,
        draftDirToClean: File? = null
    ) {
        if (busyMessage.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang ghép 2 mặt CCCD chuẩn CR-80 lên khổ A4..."
            try {
                val settings = settingsDataStore?.getSettings()
                val targetFolder = selectedFolder.value
                    ?.takeUnless { it == FOLDER_FILTER_UNCATEGORIZED }
                    .orEmpty()
                val result = repository.saveIdCardDocument(
                    title = title,
                    frontFile = frontFile,
                    backFile = backFile,
                    options = options,
                    folderName = targetFolder,
                    qualityPreset = PdfQualityPreset.HIGH
                )
                busyMessage.value = null
                result.onSuccess { doc ->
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
                            initialQualityPreset = PdfQualityPreset.HIGH
                        )
                    } else {
                        val suffix = if (startedAutoOcr) " • Đang OCR nền..." else ""
                        _events.send(
                            LibraryEvent.ShowMessage("Đã lưu \"${doc.title}\" (A4 2 mặt chuẩn CR-80)$suffix")
                        )
                        _events.send(LibraryEvent.OpenDocument(doc.id))
                    }
                }.onFailure { err ->
                    _events.send(
                        LibraryEvent.ShowMessage("Không thể ghép CCCD 2 mặt: ${err.message ?: "Không rõ"}")
                    )
                }
            } finally {
                busyMessage.value = null
                if (draftDirToClean != null) {
                    withContext(Dispatchers.IO) { runCatching { draftDirToClean.deleteRecursively() } }
                }
            }
        }
    }

    fun saveBookSpreadFiles(
        spreadFiles: List<File>,
        options: BookSplitOptions,
        draftDirToClean: File? = null
    ) {
        if (spreadFiles.isEmpty() || busyMessage.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang tách ${spreadFiles.size} tờ sách đôi thành ${spreadFiles.size * 2} trang đơn..."
            try {
                val settings = settingsDataStore?.getSettings()
                val targetFilter = when {
                    settings?.autoEnhanceTextOnImport == true -> PageFilter.SHARP_TEXT
                    else -> settings?.defaultPageFilter ?: PageFilter.ORIGINAL
                }
                val targetFolder = selectedFolder.value
                    ?.takeUnless { it == FOLDER_FILTER_UNCATEGORIZED }
                    .orEmpty()
                val qualityPreset = settings?.pdfQualityPreset ?: PdfQualityPreset.STANDARD
                val autoNameEnabled = settings?.autoNameAfterScan ?: false
                val promptSave = settings?.promptSaveDestinationAfterScan ?: true
                val initialBookTitle = if (promptSave && !autoNameEnabled) {
                    FormatUtils.formatScanDatePrefix()
                } else {
                    FormatUtils.finalizeScanTitle(FormatUtils.formatScanDatePrefix())
                }
                val result = repository.saveBookSpreadDocument(
                    title = initialBookTitle,
                    spreadFiles = spreadFiles,
                    options = options,
                    folderName = targetFolder,
                    initialFilter = targetFilter,
                    qualityPreset = qualityPreset,
                    onProgress = { cur, tot ->
                        busyMessage.value = "Đang xử lý tách trang $cur/$tot..."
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
                        if (smartResult.usedDetectedHeading && smartResult.title != doc.title) {
                            if (repository.renameDocument(doc.id, smartResult.title).isSuccess) {
                                finalDoc = finalDoc.copy(title = smartResult.title)
                                usedSmartTitle = true
                            }
                        }
                        if (smartResult.usedDetectedHeading) {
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
                            initialQualityPreset = qualityPreset
                        )
                    } else {
                        val suffix = if (startedAutoOcr) " • Đang OCR nền..." else ""
                        _events.send(
                            LibraryEvent.ShowMessage(
                                "Đã tách thành \"${finalDoc.title}\" (${finalDoc.pageCount} trang đơn)$suffix"
                            )
                        )
                        _events.send(LibraryEvent.OpenDocument(finalDoc.id, autoTitled = usedSmartTitle))
                    }
                }.onFailure { err ->
                    busyMessage.value = null
                    _events.send(
                        LibraryEvent.ShowMessage("Không thể tách trang sách: ${err.message ?: "Không rõ"}")
                    )
                }
            } finally {
                busyMessage.value = null
                if (draftDirToClean != null) {
                    withContext(Dispatchers.IO) { runCatching { draftDirToClean.deleteRecursively() } }
                }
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
                _events.send(
                    LibraryEvent.ShowMessage("Đã tạo tài liệu mẫu \"${doc.title}\" (${doc.pageCount} trang)")
                )
                _events.send(LibraryEvent.OpenDocument(doc.id))
            }.onFailure { err ->
                _events.send(
                    LibraryEvent.ShowMessage("Không thể tạo tài liệu mẫu: ${err.message ?: "Không rõ"}")
                )
            }
        }
    }

    fun importPdf(uri: Uri) {
        val helper = pdfImportHelper ?: run {
            notifyMessage("Bộ nhập PDF chưa sẵn sàng.")
            return
        }
        if (busyMessage.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang đọc file PDF..."
            val docId = repository.newDocumentId()
            val targetFolder = selectedFolder.value
                ?.takeUnless { it == FOLDER_FILTER_UNCATEGORIZED }
                .orEmpty()
            try {
                val settings = settingsDataStore?.getSettings()
                val qualityPreset = settings?.pdfQualityPreset ?: PdfQualityPreset.STANDARD
                val imported = helper.importPdf(
                    sourceUri = uri,
                    documentId = docId,
                    documentDir = repository.documentDirectory(docId),
                    maxRenderDimension = qualityPreset.maxBitmapDimension,
                    onProgress = { current, total ->
                        busyMessage.value = "Đang chuyển trang PDF $current/$total..."
                    }
                )
                val saved = repository.saveImportedPdf(imported, folderName = targetFolder)
                busyMessage.value = null
                saved.onSuccess { doc ->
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
                            initialQualityPreset = qualityPreset
                        )
                    } else {
                        val message = if (startedAutoOcr) {
                            "Đã nhập \"${doc.title}\" (${doc.pageCount} trang) • Đang OCR nền..."
                        } else {
                            "Đã nhập \"${doc.title}\" (${doc.pageCount} trang)"
                        }
                        _events.send(LibraryEvent.ShowMessage(message))
                        _events.send(LibraryEvent.OpenDocument(doc.id))
                    }
                }.onFailure { err ->
                    withContext(Dispatchers.IO) { repository.documentDirectory(docId).deleteRecursively() }
                    _events.send(LibraryEvent.ShowMessage("Lỗi lưu PDF: ${err.message ?: "Không rõ"}"))
                }
            } catch (ce: CancellationException) {
                busyMessage.value = null
                withContext(Dispatchers.IO) { repository.documentDirectory(docId).deleteRecursively() }
                throw ce
            } catch (e: Throwable) {
                busyMessage.value = null
                withContext(Dispatchers.IO) { repository.documentDirectory(docId).deleteRecursively() }
                _events.send(LibraryEvent.ShowMessage("Không thể nhập PDF: ${e.message ?: "Không rõ"}"))
            }
        }
    }

    fun renameDocument(documentId: String, newTitle: String) {
        viewModelScope.launch {
            repository.renameDocument(documentId, newTitle)
                .onSuccess { _events.send(LibraryEvent.ShowMessage("Đã đổi tên tài liệu")) }
                .onFailure { _events.send(LibraryEvent.ShowMessage(it.message ?: "Không thể đổi tên")) }
        }
    }

    fun moveDocumentToFolder(documentId: String, folderName: String) {
        viewModelScope.launch {
            repository.moveDocumentToFolder(documentId, folderName)
                .onSuccess {
                    val label = folderName.ifBlank { "Chung" }
                    _events.send(LibraryEvent.ShowMessage("Đã chuyển vào thư mục \"$label\""))
                }
                .onFailure { _events.send(LibraryEvent.ShowMessage(it.message ?: "Không thể chuyển thư mục")) }
        }
    }

    fun deleteDocument(documentId: String) {
        viewModelScope.launch {
            ocrRepository?.cancelBackgroundOcr(documentId)
            repository.moveDocumentToTrash(documentId)
                .onSuccess { _events.send(LibraryEvent.ShowMessage("Đã chuyển tài liệu vào Thùng rác (giữ 30 ngày)")) }
                .onFailure { _events.send(LibraryEvent.ShowMessage(it.message ?: "Không thể chuyển vào Thùng rác")) }
        }
    }

    fun restoreDocumentFromTrash(documentId: String) {
        viewModelScope.launch {
            repository.restoreDocumentFromTrash(documentId)
                .onSuccess { _events.send(LibraryEvent.ShowMessage("Đã khôi phục tài liệu về Thư viện")) }
                .onFailure { _events.send(LibraryEvent.ShowMessage(it.message ?: "Không thể khôi phục tài liệu")) }
        }
    }

    fun permanentlyDeleteFromTrash(documentId: String) {
        viewModelScope.launch {
            ocrRepository?.cancelBackgroundOcr(documentId)
            repository.permanentlyDeleteDocument(documentId)
                .onSuccess { _events.send(LibraryEvent.ShowMessage("Đã xóa vĩnh viễn tài liệu")) }
                .onFailure { _events.send(LibraryEvent.ShowMessage(it.message ?: "Không thể xóa vĩnh viễn")) }
        }
    }

    fun emptyTrash() {
        viewModelScope.launch {
            busyMessage.value = "Đang dọn sạch Thùng rác..."
            val res = repository.emptyTrash()
            busyMessage.value = null
            res.onSuccess { count ->
                _events.send(LibraryEvent.ShowMessage("Đã xóa vĩnh viễn $count tài liệu khỏi Thùng rác"))
            }.onFailure { err ->
                _events.send(LibraryEvent.ShowMessage(err.message ?: "Không thể dọn sạch Thùng rác"))
            }
        }
    }

    // region Multi-select & Batch Operations (v1.7.0)
    fun enterSelectionMode(initialDocumentId: String? = null) {
        selectionModeActive.value = true
        if (!initialDocumentId.isNullOrBlank()) {
            val current = selectedDocIds.value
            if (initialDocumentId !in current) {
                selectedDocIds.value = current + initialDocumentId
            }
        }
    }

    fun toggleDocumentSelection(documentId: String) {
        if (!selectionModeActive.value) {
            selectionModeActive.value = true
        }
        val current = selectedDocIds.value
        selectedDocIds.value = if (documentId in current) {
            current.filterNot { it == documentId }
        } else {
            current + documentId
        }
    }

    fun selectAllVisible() {
        selectionModeActive.value = true
        selectedDocIds.value = uiState.value.documents.map { it.id }
    }

    fun clearSelection() {
        selectionModeActive.value = false
        selectedDocIds.value = emptyList()
    }

    fun moveSelectedToFolder(folderName: String) {
        val ids = uiState.value.selectedDocumentIds
        if (ids.isEmpty()) return
        viewModelScope.launch {
            busyMessage.value = "Đang chuyển ${ids.size} tài liệu..."
            var moved = 0
            ids.forEach { id ->
                if (repository.moveDocumentToFolder(id, folderName).isSuccess) moved++
            }
            busyMessage.value = null
            clearSelection()
            val label = folderName.ifBlank { "Chung" }
            _events.send(LibraryEvent.ShowMessage("Đã chuyển $moved/${ids.size} tài liệu vào thư mục \"$label\""))
        }
    }

    fun deleteSelectedDocuments() {
        val ids = uiState.value.selectedDocumentIds
        if (ids.isEmpty()) return
        viewModelScope.launch {
            busyMessage.value = "Đang chuyển ${ids.size} tài liệu vào Thùng rác..."
            var deleted = 0
            ids.forEach { id ->
                ocrRepository?.cancelBackgroundOcr(id)
                if (repository.moveDocumentToTrash(id).isSuccess) deleted++
            }
            busyMessage.value = null
            clearSelection()
            _events.send(LibraryEvent.ShowMessage("Đã chuyển $deleted/${ids.size} tài liệu vào Thùng rác (30 ngày)"))
        }
    }

    fun mergeSelectedDocuments(newTitle: String, folderName: String) {
        val orderedIds = uiState.value.selectedDocumentIds
        if (orderedIds.size < 2) {
            notifyMessage("Chọn ít nhất 2 tài liệu để gộp thành 1 PDF mới.")
            return
        }
        viewModelScope.launch {
            val settings = settingsDataStore?.getSettings()
            busyMessage.value = "Đang gộp ${orderedIds.size} tài liệu thành PDF mới..."
            val result = repository.mergeDocuments(
                documentIds = orderedIds,
                newTitle = newTitle,
                folderName = folderName,
                qualityPreset = settings?.pdfQualityPreset ?: PdfQualityPreset.STANDARD,
                onProgress = { cur, tot ->
                    busyMessage.value = "Đang ghép trang $cur/$tot..."
                }
            )
            busyMessage.value = null
            result.onSuccess { merged ->
                clearSelection()
                val autoOcrEnabled = settings?.autoOcrAfterImport ?: true
                val startedAutoOcr = if (autoOcrEnabled) {
                    ocrRepository?.enqueueBackgroundOcr(merged.id, OcrMode.MLKIT_OFFLINE) == true
                } else {
                    false
                }
                val suffix = if (startedAutoOcr) " • Đang OCR nền..." else ""
                _events.send(
                    LibraryEvent.ShowMessage(
                        "Đã gộp thành \"${merged.title}\" (${merged.pageCount} trang)$suffix"
                    )
                )
                _events.send(LibraryEvent.OpenDocument(merged.id))
            }.onFailure { err ->
                _events.send(LibraryEvent.ShowMessage(err.message ?: "Không thể gộp các tài liệu đã chọn."))
            }
        }
    }

    fun uploadSelectedToCloud(provider: CloudProviderType, qualityPreset: PdfQualityPreset) {
        val selectedDocs = uiState.value.selectedDocuments
        if (selectedDocs.isEmpty()) return
        val coordinator = postScanSaveCoordinator ?: run {
            notifyMessage("Dịch vụ Cloud chưa sẵn sàng.")
            return
        }
        viewModelScope.launch {
            busyMessage.value = "Đang chuẩn bị đẩy ${selectedDocs.size} tài liệu lên ${provider.displayName}..."
            var queued = 0
            var firstError: String? = null
            selectedDocs.forEachIndexed { idx, doc ->
                busyMessage.value = "Đang xếp hàng ${idx + 1}/${selectedDocs.size}: ${doc.title}"
                val res = coordinator.uploadExistingOrCompressedToCloud(
                    doc = doc,
                    provider = provider,
                    qualityPreset = qualityPreset,
                    onProgress = { msg -> busyMessage.value = "(${idx + 1}/${selectedDocs.size}) $msg" }
                )
                res.onSuccess { queued++ }
                    .onFailure { err -> if (firstError == null) firstError = err.message }
            }
            busyMessage.value = null
            clearSelection()
            val message = when {
                queued > 0 && firstError == null ->
                    "Đã đưa $queued/${selectedDocs.size} tài liệu vào hàng đợi tải lên ${provider.displayName}"
                queued > 0 ->
                    "Đã xếp hàng $queued/${selectedDocs.size} tài liệu lên ${provider.displayName} (lỗi: $firstError)"
                else -> firstError ?: "Không thể đẩy tài liệu lên ${provider.displayName}."
            }
            _events.send(LibraryEvent.ShowMessage(message))
        }
    }
    // endregion

    fun dismissPostScanDraftAndOpen() {
        val draft = postScanDraft.value ?: return
        postScanDraft.value = null
        if (FormatUtils.isBareScanDatePrefix(draft.document.title)) {
            val finalized = FormatUtils.finalizeScanTitle(draft.document.title, draft.document.createdAt)
            viewModelScope.launch {
                repository.renameDocument(draft.document.id, finalized)
                _events.send(LibraryEvent.OpenDocument(draft.document.id, autoTitled = draft.autoTitled))
            }
        } else {
            _events.trySend(LibraryEvent.OpenDocument(draft.document.id, autoTitled = draft.autoTitled))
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
                _events.send(LibraryEvent.ShowMessage(outcome.message))
                when {
                    outcome.pendingSafCreate != null ->
                        _events.send(LibraryEvent.LaunchSafCreateDocument(outcome.pendingSafCreate, outcome.document.id))
                    outcome.pendingShare != null ->
                        _events.send(LibraryEvent.SharePreparedPdf(outcome.pendingShare, outcome.document.title, outcome.document.id))
                    outcome.shouldOpenViewer ->
                        _events.send(LibraryEvent.OpenDocument(outcome.document.id, autoTitled = request.autoTitled))
                }
            }.onFailure { err ->
                _events.send(LibraryEvent.ShowMessage(err.message ?: "Không thể hoàn tất lưu tài liệu."))
                _events.send(LibraryEvent.OpenDocument(request.document.id, autoTitled = request.autoTitled))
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
                    _events.send(LibraryEvent.ShowMessage("Đã đặt thư mục lưu mặc định: \"$label\""))
                }
                .onFailure { err ->
                    _events.send(LibraryEvent.ShowMessage(err.message ?: "Không thể lưu quyền thư mục."))
                }
        }
    }

    fun writePreparedPdfToSafUri(targetUri: Uri, prepared: PreparedPdfExport, openDocumentId: String?) {
        val connector = safStorageConnector ?: return
        viewModelScope.launch {
            busyMessage.value = "Đang lưu PDF ra thư mục đã chọn..."
            val res = connector.writeFileToDocumentUri(targetUri, prepared.file)
            if (prepared.isTemporary) withContext(Dispatchers.IO) { runCatching { prepared.file.delete() } }
            busyMessage.value = null
            res.onSuccess {
                _events.send(LibraryEvent.ShowMessage("Đã lưu \"${prepared.suggestedFileName}\" thành công"))
                if (openDocumentId != null) {
                    _events.send(LibraryEvent.OpenDocument(openDocumentId))
                }
            }.onFailure { err ->
                _events.send(LibraryEvent.ShowMessage(err.message ?: "Không thể ghi tệp PDF."))
            }
        }
    }

    fun retryCloudUpload(documentId: String) {
        val manager = cloudUploadManager ?: return
        viewModelScope.launch {
            manager.retryDocument(documentId)
            _events.send(LibraryEvent.ShowMessage("Đang thử tải lại tài liệu lên Cloud..."))
        }
    }

    fun notifyMessage(message: String) {
        _events.trySend(LibraryEvent.ShowMessage(message))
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
