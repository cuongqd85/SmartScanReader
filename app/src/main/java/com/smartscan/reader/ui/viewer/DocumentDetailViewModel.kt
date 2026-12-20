package com.smartscan.reader.ui.viewer

import android.content.ContentResolver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.ScanResultData
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DocumentDetailUiState(
    val document: DocumentEntity? = null,
    val pages: List<PageEntity> = emptyList(),
    val existingFolders: List<String> = emptyList(),
    val isLoading: Boolean = true,
    val busyMessage: String? = null
)

sealed interface DocumentDetailEvent {
    data class ShowMessage(val message: String) : DocumentDetailEvent
    data object DocumentDeleted : DocumentDetailEvent
}

class DocumentDetailViewModel(
    private val documentId: String,
    private val repository: DocumentRepository
) : ViewModel() {

    private val busyMessage = MutableStateFlow<String?>(null)
    private val _events = MutableSharedFlow<DocumentDetailEvent>()
    val events: SharedFlow<DocumentDetailEvent> = _events.asSharedFlow()

    val uiState: StateFlow<DocumentDetailUiState> = combine(
        repository.observeDocument(documentId),
        repository.observePages(documentId),
        repository.observeFolders(),
        busyMessage
    ) { doc, pages, folders, busy ->
        DocumentDetailUiState(
            document = doc,
            pages = pages,
            existingFolders = folders,
            isLoading = false,
            busyMessage = busy
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DocumentDetailUiState()
    )

    fun applyFilter(page: PageEntity, filter: PageFilter) {
        if (busyMessage.value != null || page.filterType == filter.name) return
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
        if (busyMessage.value != null) return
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
        if (busyMessage.value != null) return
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
        if (busyMessage.value != null) return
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
        if (busyMessage.value != null) return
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
        if (busyMessage.value != null) return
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
            repository: DocumentRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return DocumentDetailViewModel(documentId, repository) as T
            }
        }
    }
}
