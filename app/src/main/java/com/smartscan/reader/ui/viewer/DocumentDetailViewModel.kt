package com.smartscan.reader.ui.viewer

import android.content.ContentResolver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.OcrProgress
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.data.repository.ParagraphWithSentences
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.ScanResultData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DocumentDetailUiState(
    val document: DocumentEntity? = null,
    val pages: List<PageEntity> = emptyList(),
    val existingFolders: List<String> = emptyList(),
    val currentPageParagraphs: List<ParagraphWithSentences> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val isLoading: Boolean = true,
    val busyMessage: String? = null,
    val ocrProgress: OcrProgress? = null
)

sealed interface DocumentDetailEvent {
    data class ShowMessage(val message: String) : DocumentDetailEvent
    data object DocumentDeleted : DocumentDetailEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
class DocumentDetailViewModel(
    private val documentId: String,
    private val repository: DocumentRepository,
    private val ocrRepository: OcrRepository,
    private val settingsDataStore: SettingsDataStore
) : ViewModel() {

    private val busyMessage = MutableStateFlow<String?>(null)
    private val ocrProgress = MutableStateFlow<OcrProgress?>(null)
    private val selectedPageIndex = MutableStateFlow(0)
    private var activeOcrJob: Job? = null

    private val _events = MutableSharedFlow<DocumentDetailEvent>()
    val events: SharedFlow<DocumentDetailEvent> = _events.asSharedFlow()

    private val pagesFlow = repository.observePages(documentId)

    private val currentPageParagraphsFlow = combine(
        pagesFlow,
        selectedPageIndex
    ) { pages, idx ->
        if (pages.isEmpty()) null else pages[idx.coerceIn(0, pages.lastIndex)].id
    }
        .distinctUntilChanged()
        .flatMapLatest { pageId ->
            if (pageId == null) flowOf(emptyList()) else ocrRepository.observePageContent(pageId)
        }

    private val baseStateFlow = combine(
        repository.observeDocument(documentId),
        pagesFlow,
        repository.observeFolders(),
        settingsDataStore.settingsFlow
    ) { doc, pages, folders, settings ->
        DocumentDetailUiState(
            document = doc,
            pages = pages,
            existingFolders = folders,
            settings = settings,
            isLoading = false
        )
    }

    val uiState: StateFlow<DocumentDetailUiState> = combine(
        baseStateFlow,
        currentPageParagraphsFlow,
        busyMessage,
        ocrProgress
    ) { base, paragraphs, busy, progress ->
        base.copy(
            currentPageParagraphs = paragraphs,
            busyMessage = busy,
            ocrProgress = progress
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DocumentDetailUiState()
    )

    fun selectPage(index: Int) {
        if (index >= 0 && selectedPageIndex.value != index) {
            selectedPageIndex.value = index
        }
    }

    fun setReaderFontSize(sizeSp: Float) {
        viewModelScope.launch {
            settingsDataStore.setReaderFontSizeSp(sizeSp)
        }
    }

    fun runOcrForPage(page: PageEntity, mode: OcrMode) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        activeOcrJob = viewModelScope.launch {
            ocrProgress.value = OcrProgress(
                currentPage = 1,
                totalPages = 1,
                pageLabel = "Trang ${page.pageIndex + 1}",
                engineLabel = mode.shortLabel
            )
            try {
                ocrRepository.runOcrForPage(page.id, modeOverride = mode)
                    .onSuccess { content ->
                        val pCount = content.paragraphs.size
                        val sCount = content.paragraphs.sumOf { it.sentences.size }
                        _events.emit(
                            DocumentDetailEvent.ShowMessage(
                                if (pCount == 0) {
                                    "Không phát hiện chữ trên trang ${page.pageIndex + 1}"
                                } else {
                                    "OCR xong trang ${page.pageIndex + 1}: $pCount khổ, $sCount câu (${mode.shortLabel})"
                                }
                            )
                        )
                    }
                    .onFailure { err ->
                        _events.emit(
                            DocumentDetailEvent.ShowMessage(
                                err.message ?: "Không thể nhận dạng chữ trên trang này."
                            )
                        )
                    }
            } catch (_: CancellationException) {
                _events.emit(DocumentDetailEvent.ShowMessage("Đã hủy OCR"))
            } finally {
                ocrProgress.value = null
                activeOcrJob = null
            }
        }
    }

    fun runOcrForAllPages(mode: OcrMode) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        activeOcrJob = viewModelScope.launch {
            ocrProgress.value = OcrProgress(
                currentPage = 0,
                totalPages = uiState.value.pages.size.coerceAtLeast(1),
                pageLabel = "Đang chuẩn bị...",
                engineLabel = mode.shortLabel
            )
            try {
                ocrRepository.runOcrForDocument(
                    documentId = documentId,
                    modeOverride = mode,
                    onProgress = { progress -> ocrProgress.value = progress }
                ).onSuccess { summary ->
                    val msg = if (summary.failedPages > 0) {
                        "Hoàn tất ${summary.processedPages}/${summary.totalPages} trang (${summary.failedPages} trang lỗi: ${summary.firstErrorMessage.orEmpty()})"
                    } else {
                        "OCR xong ${summary.processedPages} trang: ${summary.totalParagraphs} khổ, ${summary.totalSentences} câu"
                    }
                    _events.emit(DocumentDetailEvent.ShowMessage(msg))
                }.onFailure { err ->
                    _events.emit(
                        DocumentDetailEvent.ShowMessage(
                            err.message ?: "Không thể OCR tài liệu."
                        )
                    )
                }
            } catch (_: CancellationException) {
                _events.emit(DocumentDetailEvent.ShowMessage("Đã hủy OCR tài liệu"))
            } finally {
                ocrProgress.value = null
                activeOcrJob = null
            }
        }
    }

    fun cancelActiveOcr() {
        activeOcrJob?.cancel()
    }

    fun updateParagraphText(paragraphId: String, newText: String) {
        viewModelScope.launch {
            ocrRepository.updateParagraphText(paragraphId, newText)
                .onSuccess { updated ->
                    _events.emit(
                        DocumentDetailEvent.ShowMessage(
                            "Đã lưu chỉnh sửa (${updated.sentences.size} câu)"
                        )
                    )
                }
                .onFailure { err ->
                    _events.emit(
                        DocumentDetailEvent.ShowMessage(
                            err.message ?: "Không thể lưu nội dung khổ văn."
                        )
                    )
                }
        }
    }

    fun applyFilter(page: PageEntity, filter: PageFilter) {
        if (busyMessage.value != null || ocrProgress.value != null || page.filterType == filter.name) return
        viewModelScope.launch {
            busyMessage.value = "Đang áp dụng bộ lọc ${filter.shortLabel}..."
            repository.applyPageFilter(page.id, filter, rebuildPdfNow = true)
                .onFailure { err ->
                    _events.emit(
                        DocumentDetailEvent.ShowMessage("Lỗi áp dụng bộ lọc: ${err.message ?: "Không rõ"}")
                    )
                }
            busyMessage.value = null
        }
    }

    fun applyFilterToAll(filter: PageFilter) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang áp dụng ${filter.shortLabel} cho các trang..."
            repository.applyFilterToAllPages(documentId, filter) { current, total ->
                busyMessage.value = "Đang xử lý trang $current/$total..."
            }.onSuccess {
                _events.emit(
                    DocumentDetailEvent.ShowMessage("Đã áp dụng \"${filter.shortLabel}\" cho tất cả trang")
                )
            }.onFailure { err ->
                _events.emit(DocumentDetailEvent.ShowMessage("Lỗi xử lý hàng loạt: ${err.message ?: "Không rõ"}"))
            }
            busyMessage.value = null
        }
    }

    fun rotatePage(page: PageEntity, clockwise: Boolean = true) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang xoay trang ${page.pageIndex + 1}..."
            repository.rotatePage(page.id, clockwise = clockwise, rebuildPdfNow = true)
                .onFailure { err ->
                    _events.emit(
                        DocumentDetailEvent.ShowMessage("Không thể xoay trang: ${err.message ?: "Không rõ"}")
                    )
                }
            busyMessage.value = null
        }
    }

    fun deletePage(page: PageEntity) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang xóa trang..."
            repository.deletePage(documentId, page.id)
                .onSuccess {
                    _events.emit(DocumentDetailEvent.ShowMessage("Đã xóa trang và cập nhật PDF"))
                }
                .onFailure { err ->
                    _events.emit(
                        DocumentDetailEvent.ShowMessage(err.message ?: "Không thể xóa trang")
                    )
                }
            busyMessage.value = null
        }
    }

    fun appendScannedPages(contentResolver: ContentResolver, scanResult: ScanResultData) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang thêm trang mới..."
            repository.appendScannedPages(
                documentId = documentId,
                pageStreamProviders = scanResult.pageUris.map { uri ->
                    { contentResolver.openInputStream(uri) }
                },
                onProgress = { current, total ->
                    busyMessage.value = "Đang thêm trang $current/$total..."
                }
            ).onSuccess { pages ->
                _events.emit(
                    DocumentDetailEvent.ShowMessage("Đã thêm trang mới (tổng ${pages.size} trang)")
                )
            }.onFailure { err ->
                _events.emit(
                    DocumentDetailEvent.ShowMessage("Lỗi thêm trang: ${err.message ?: "Không rõ"}")
                )
            }
            busyMessage.value = null
        }
    }

    fun rebuildPdf() {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang tái tạo file PDF..."
            repository.rebuildDocumentPdf(documentId)
                .onSuccess { _events.emit(DocumentDetailEvent.ShowMessage("Đã tái tạo file PDF thành công")) }
                .onFailure { err ->
                    _events.emit(DocumentDetailEvent.ShowMessage("Lỗi tạo PDF: ${err.message ?: "Không rõ"}"))
                }
            busyMessage.value = null
        }
    }

    fun renameDocument(newTitle: String) {
        viewModelScope.launch {
            repository.renameDocument(documentId, newTitle)
                .onSuccess { _events.emit(DocumentDetailEvent.ShowMessage("Đã đổi tên tài liệu")) }
                .onFailure { _events.emit(DocumentDetailEvent.ShowMessage(it.message ?: "Không thể đổi tên")) }
        }
    }

    fun moveDocumentToFolder(folderName: String) {
        viewModelScope.launch {
            repository.moveDocumentToFolder(documentId, folderName)
                .onSuccess {
                    val label = folderName.ifBlank { "Chung" }
                    _events.emit(DocumentDetailEvent.ShowMessage("Đã chuyển vào thư mục \"$label\""))
                }
                .onFailure { _events.emit(DocumentDetailEvent.ShowMessage(it.message ?: "Không thể chuyển thư mục")) }
        }
    }

    fun deleteDocument() {
        viewModelScope.launch {
            repository.deleteDocument(documentId)
                .onSuccess { _events.emit(DocumentDetailEvent.DocumentDeleted) }
                .onFailure { _events.emit(DocumentDetailEvent.ShowMessage(it.message ?: "Không thể xóa tài liệu")) }
        }
    }

    fun notifyMessage(message: String) {
        viewModelScope.launch {
            _events.emit(DocumentDetailEvent.ShowMessage(message))
        }
    }

    companion object {
        fun factory(
            documentId: String,
            repository: DocumentRepository,
            ocrRepository: OcrRepository,
            settingsDataStore: SettingsDataStore
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return DocumentDetailViewModel(
                    documentId = documentId,
                    repository = repository,
                    ocrRepository = ocrRepository,
                    settingsDataStore = settingsDataStore
                ) as T
            }
        }
    }
}
