package com.smartscan.reader.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.remote.GeminiOcrApi
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.StorageStats
import com.smartscan.reader.data.repository.TranslationRepository
import com.smartscan.reader.domain.sample.SampleDocumentGenerator
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.translate.OfflineModelState
import com.smartscan.reader.domain.translate.OfflineTranslator
import com.smartscan.reader.domain.tts.TtsAccent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File

sealed interface KeyCheckStatus {
    data object Idle : KeyCheckStatus
    data object Checking : KeyCheckStatus
    data class Success(val message: String) : KeyCheckStatus
    data class Error(val message: String) : KeyCheckStatus
}

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val storageStats: StorageStats = StorageStats(0, 0L),
    val translationCacheCount: Int = 0,
    val offlineModelState: OfflineModelState = OfflineModelState.UNKNOWN,
    val offlineModelError: String? = null,
    val keyCheckStatus: KeyCheckStatus = KeyCheckStatus.Idle,
    val isCreatingSample: Boolean = false,
    val statusMessage: String? = null
)

class SettingsViewModel(
    private val settingsDataStore: SettingsDataStore,
    private val documentRepository: DocumentRepository,
    private val translationRepository: TranslationRepository,
    private val offlineTranslator: OfflineTranslator,
    private val geminiApi: GeminiOcrApi,
    private val exportsDir: File? = null,
    private val sampleDocumentGenerator: SampleDocumentGenerator = SampleDocumentGenerator()
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            settingsDataStore.settingsFlow.collect { settings ->
                _uiState.update { it.copy(settings = settings) }
            }
        }
        refreshStorageStats()
        refreshOfflineModelStatus()
    }

    fun refreshStorageStats() {
        viewModelScope.launch {
            val stats = documentRepository.getStorageStats()
            val (cacheFileCount, cacheBytes) = withContext(Dispatchers.IO) {
                val dir = exportsDir
                if (dir != null && dir.exists()) {
                    val files = dir.walkTopDown().filter { it.isFile }.toList()
                    files.size to files.sumOf { it.length() }
                } else {
                    0 to 0L
                }
            }
            val cacheCount = translationRepository.getCacheCount()
            _uiState.update {
                it.copy(
                    storageStats = stats.copy(
                        exportCacheFileCount = cacheFileCount,
                        exportCacheBytes = cacheBytes
                    ),
                    translationCacheCount = cacheCount
                )
            }
        }
    }

    fun clearExportCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                exportsDir?.let { dir ->
                    if (dir.exists()) {
                        dir.listFiles()?.forEach { child -> child.deleteRecursively() }
                    }
                }
            }
            refreshStorageStats()
            _uiState.update { it.copy(statusMessage = "Đã dọn sạch bộ nhớ đệm xuất file") }
        }
    }

    fun createSampleDocument() {
        if (_uiState.value.isCreatingSample) return
        viewModelScope.launch {
            _uiState.update { it.copy(isCreatingSample = true) }
            val result = runCatching {
                val bundle = withContext(Dispatchers.Default) {
                    sampleDocumentGenerator.generateSampleEnglishDocument()
                }
                documentRepository.saveScannedDocument(
                    title = bundle.title,
                    pageStreamProviders = bundle.pages.map { page ->
                        { ByteArrayInputStream(page.jpegBytes) }
                    },
                    folderName = bundle.folderName,
                    initialFilter = PageFilter.ORIGINAL
                ).getOrThrow()
            }
            refreshStorageStats()
            result.onSuccess { doc ->
                _uiState.update {
                    it.copy(
                        isCreatingSample = false,
                        statusMessage = "Đã tạo tài liệu mẫu \"${doc.title}\" trong Thư viện!"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isCreatingSample = false,
                        statusMessage = "Không thể tạo tài liệu mẫu: ${err.message ?: "Không rõ"}"
                    )
                }
            }
        }
    }

    fun refreshOfflineModelStatus() {
        viewModelScope.launch {
            val downloaded = offlineTranslator.isModelDownloaded()
            _uiState.update {
                it.copy(
                    offlineModelState = if (downloaded) {
                        OfflineModelState.DOWNLOADED
                    } else {
                        OfflineModelState.NOT_DOWNLOADED
                    },
                    offlineModelError = null
                )
            }
        }
    }

    fun downloadOfflineModel() {
        if (_uiState.value.offlineModelState == OfflineModelState.DOWNLOADING) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    offlineModelState = OfflineModelState.DOWNLOADING,
                    offlineModelError = null
                )
            }
            offlineTranslator.downloadModel(requireWifi = false)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            offlineModelState = OfflineModelState.DOWNLOADED,
                            offlineModelError = null,
                            statusMessage = "Đã tải xong gói dịch Offline Anh–Việt!"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            offlineModelState = OfflineModelState.ERROR,
                            offlineModelError = err.message ?: "Không thể tải gói dịch Offline."
                        )
                    }
                }
        }
    }

    fun deleteOfflineModel() {
        if (_uiState.value.offlineModelState == OfflineModelState.DOWNLOADING) return
        viewModelScope.launch {
            offlineTranslator.deleteModel()
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            offlineModelState = OfflineModelState.NOT_DOWNLOADED,
                            offlineModelError = null,
                            statusMessage = "Đã xóa gói dịch Offline Anh–Việt"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            statusMessage = err.message ?: "Không thể xóa gói dịch Offline."
                        )
                    }
                }
        }
    }

    fun clearTranslationCache() {
        viewModelScope.launch {
            translationRepository.clearCache()
            val count = translationRepository.getCacheCount()
            _uiState.update {
                it.copy(
                    translationCacheCount = count,
                    statusMessage = "Đã dọn sạch bộ nhớ đệm bản dịch"
                )
            }
        }
    }

    fun saveGeminiConfig(apiKey: String, model: String) {
        viewModelScope.launch {
            val cleanModel = SettingsDataStore.sanitizeModelName(model)
            settingsDataStore.setGeminiApiKey(apiKey)
            settingsDataStore.setGeminiModel(cleanModel)
            _uiState.update {
                it.copy(
                    keyCheckStatus = KeyCheckStatus.Idle,
                    statusMessage = if (apiKey.isBlank()) {
                        "Đã xóa Gemini API Key khỏi thiết bị"
                    } else {
                        "Đã lưu cấu hình Gemini ($cleanModel)"
                    }
                )
            }
        }
    }

    fun clearGeminiApiKey() {
        viewModelScope.launch {
            settingsDataStore.setGeminiApiKey("")
            _uiState.update {
                it.copy(
                    keyCheckStatus = KeyCheckStatus.Idle,
                    statusMessage = "Đã xóa Gemini API Key"
                )
            }
        }
    }

    fun testGeminiConnection(apiKey: String, model: String) {
        val cleanKey = apiKey.trim()
        val cleanModel = SettingsDataStore.sanitizeModelName(model)
        if (cleanKey.isEmpty()) {
            _uiState.update {
                it.copy(
                    keyCheckStatus = KeyCheckStatus.Error("Vui lòng nhập Gemini API Key trước khi kiểm tra.")
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(keyCheckStatus = KeyCheckStatus.Checking) }
            geminiApi.verifyApiKey(cleanKey, cleanModel)
                .onSuccess { modelDisplayName ->
                    settingsDataStore.setGeminiApiKey(cleanKey)
                    settingsDataStore.setGeminiModel(cleanModel)
                    _uiState.update {
                        it.copy(
                            keyCheckStatus = KeyCheckStatus.Success(
                                "Kết nối thành công! Model sẵn sàng: $modelDisplayName"
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            keyCheckStatus = KeyCheckStatus.Error(
                                err.message ?: "Không thể kết nối tới Gemini API."
                            )
                        )
                    }
                }
        }
    }

    fun setDefaultOcrMode(mode: OcrMode) {
        viewModelScope.launch {
            settingsDataStore.setDefaultOcrMode(mode)
        }
    }

    fun setDefaultPageFilter(filter: PageFilter) {
        viewModelScope.launch {
            settingsDataStore.setDefaultPageFilter(filter)
        }
    }

    fun setReaderFontSize(sizeSp: Float) {
        viewModelScope.launch {
            settingsDataStore.setReaderFontSizeSp(sizeSp)
        }
    }

    fun setTtsSpeed(speed: Float) {
        viewModelScope.launch {
            settingsDataStore.setTtsSpeed(speed)
        }
    }

    fun setTtsAccent(accent: TtsAccent) {
        viewModelScope.launch {
            settingsDataStore.setTtsAccent(accent)
        }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    companion object {
        fun factory(
            settingsDataStore: SettingsDataStore,
            documentRepository: DocumentRepository,
            translationRepository: TranslationRepository,
            offlineTranslator: OfflineTranslator,
            geminiApi: GeminiOcrApi,
            exportsDir: File,
            sampleDocumentGenerator: SampleDocumentGenerator
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SettingsViewModel(
                    settingsDataStore = settingsDataStore,
                    documentRepository = documentRepository,
                    translationRepository = translationRepository,
                    offlineTranslator = offlineTranslator,
                    geminiApi = geminiApi,
                    exportsDir = exportsDir,
                    sampleDocumentGenerator = sampleDocumentGenerator
                ) as T
            }
        }
    }
}
