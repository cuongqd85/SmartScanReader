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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface KeyCheckStatus {
    data object Idle : KeyCheckStatus
    data object Checking : KeyCheckStatus
    data class Success(val message: String) : KeyCheckStatus
    data class Error(val message: String) : KeyCheckStatus
}

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val storageStats: StorageStats = StorageStats(0, 0L),
    val keyCheckStatus: KeyCheckStatus = KeyCheckStatus.Idle,
    val statusMessage: String? = null
)

class SettingsViewModel(
    private val settingsDataStore: SettingsDataStore,
    private val documentRepository: DocumentRepository,
    private val geminiApi: GeminiOcrApi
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
    }

    fun refreshStorageStats() {
        viewModelScope.launch {
            val stats = documentRepository.getStorageStats()
            _uiState.update { it.copy(storageStats = stats) }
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

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    companion object {
        fun factory(
            settingsDataStore: SettingsDataStore,
            documentRepository: DocumentRepository,
            geminiApi: GeminiOcrApi
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SettingsViewModel(settingsDataStore, documentRepository, geminiApi) as T
            }
        }
    }
}
