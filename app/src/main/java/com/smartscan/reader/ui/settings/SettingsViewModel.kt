package com.smartscan.reader.ui.settings

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smartscan.reader.BuildConfig
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.ReaderTheme
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.ThemeMode
import com.smartscan.reader.data.remote.GeminiModelInfo
import com.smartscan.reader.data.remote.GeminiOcrApi
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.StorageStats
import com.smartscan.reader.data.repository.TranslationRepository
import com.smartscan.reader.domain.ai.AiConfigPortability
import com.smartscan.reader.domain.ai.AiModelInfo
import com.smartscan.reader.domain.ai.AiProviderConfig
import com.smartscan.reader.domain.ai.AiServiceGateway
import com.smartscan.reader.domain.ai.AiTaskRouting
import com.smartscan.reader.domain.ai.ImportInspection
import com.smartscan.reader.domain.ai.InvalidPasswordException
import com.smartscan.reader.domain.ai.PasswordRequiredException
import com.smartscan.reader.domain.backup.BackupInspection
import com.smartscan.reader.domain.backup.BackupRestoreManager
import com.smartscan.reader.domain.branding.AppIconOption
import com.smartscan.reader.domain.cloud.CloudAccountConfig
import com.smartscan.reader.domain.cloud.CloudConnectorRegistry
import com.smartscan.reader.domain.cloud.CloudFolder
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.cloud.CloudUploadManager
import com.smartscan.reader.domain.cloud.OAuthPkceHelper
import com.smartscan.reader.domain.cloud.SafStorageConnector
import com.smartscan.reader.domain.sample.SampleDocumentGenerator
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import com.smartscan.reader.domain.translate.OfflineModelState
import com.smartscan.reader.domain.translate.OfflineTranslator
import com.smartscan.reader.domain.tts.AiVoiceTtsManager
import com.smartscan.reader.domain.tts.EnglishTtsManager
import com.smartscan.reader.domain.tts.TtsAccent
import com.smartscan.reader.domain.tts.TtsPlaybackState
import com.smartscan.reader.domain.tts.VoiceProviderMode
import com.smartscan.reader.domain.update.AppUpdateChecker
import com.smartscan.reader.domain.update.AppUpdateDownloader
import com.smartscan.reader.domain.update.AppUpdateInfo
import com.smartscan.reader.domain.update.UpdateCheckResult
import com.smartscan.reader.domain.update.UpdateDownloadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

sealed interface KeyCheckStatus {
    data object Idle : KeyCheckStatus
    data object Checking : KeyCheckStatus
    data class Success(val message: String, val resolvedModel: String? = null) : KeyCheckStatus
    data class Error(val message: String) : KeyCheckStatus
}

sealed interface UpdateStatusMessage {
    data object Idle : UpdateStatusMessage
    data object Checking : UpdateStatusMessage
    data class UpToDate(val message: String) : UpdateStatusMessage
    data class Error(val message: String) : UpdateStatusMessage
}

sealed interface BackupStatusMessage {
    data object Idle : BackupStatusMessage
    data object Exporting : BackupStatusMessage
    data object Restoring : BackupStatusMessage
    data class Success(val message: String) : BackupStatusMessage
    data class Error(val message: String) : BackupStatusMessage
}

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val storageStats: StorageStats = StorageStats(0, 0L),
    val translationCacheCount: Int = 0,
    val offlineModelState: OfflineModelState = OfflineModelState.UNKNOWN,
    val offlineModelError: String? = null,
    val keyCheckStatus: KeyCheckStatus = KeyCheckStatus.Idle,
    val availableModels: List<GeminiModelInfo> = emptyList(),
    val isLoadingModels: Boolean = false,
    val modelsLoadError: String? = null,
    val providerModels: List<AiModelInfo> = emptyList(),
    val isLoadingProviderModels: Boolean = false,
    val providerModelsError: String? = null,
    val providerCheckStatus: KeyCheckStatus = KeyCheckStatus.Idle,
    val portabilityMessage: String? = null,
    val portabilityIsError: Boolean = false,
    val ttsState: TtsPlaybackState = TtsPlaybackState(),
    val isCreatingSample: Boolean = false,
    val backupStatus: BackupStatusMessage = BackupStatusMessage.Idle,
    val pendingRestoreInspection: BackupInspection? = null,
    val pendingRestorePasswordError: String? = null,
    val updateStatus: UpdateStatusMessage = UpdateStatusMessage.Idle,
    val availableUpdate: AppUpdateInfo? = null,
    val updateDownloadState: UpdateDownloadState = UpdateDownloadState.Idle,
    val cloudBusyProvider: CloudProviderType? = null,
    val folderPickerProvider: CloudProviderType? = null,
    val folderPickerItems: List<CloudFolder> = emptyList(),
    val isLoadingCloudFolders: Boolean = false,
    val cloudFoldersError: String? = null,
    val statusMessage: String? = null
)

class SettingsViewModel(
    private val settingsDataStore: SettingsDataStore,
    private val documentRepository: DocumentRepository,
    private val translationRepository: TranslationRepository,
    private val offlineTranslator: OfflineTranslator,
    private val geminiApi: GeminiOcrApi,
    private val aiGateway: AiServiceGateway? = null,
    private val ttsManager: EnglishTtsManager? = null,
    private val aiVoiceManager: AiVoiceTtsManager? = null,
    private val backupRestoreManager: BackupRestoreManager? = null,
    private val updateChecker: AppUpdateChecker? = null,
    private val updateDownloader: AppUpdateDownloader? = null,
    private val safStorageConnector: SafStorageConnector? = null,
    private val cloudConnectorRegistry: CloudConnectorRegistry? = null,
    private val cloudUploadManager: CloudUploadManager? = null,
    private val exportsDir: File? = null,
    private val sampleDocumentGenerator: SampleDocumentGenerator = SampleDocumentGenerator()
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private data class PendingAiExport(
        val jsonText: String,
        val encrypted: Boolean,
        val requireEncryption: Boolean
    )

    private var downloadJob: Job? = null
    private var pendingAiExport: PendingAiExport? = null
    private var isPreparingAiExport: Boolean = false
    private var pendingRestoreUri: Uri? = null

    init {
        viewModelScope.launch {
            settingsDataStore.settingsFlow.collect { settings ->
                _uiState.update { it.copy(settings = settings) }
            }
        }
        ttsManager?.let { manager ->
            viewModelScope.launch {
                manager.state.collect { tts ->
                    _uiState.update { it.copy(ttsState = tts) }
                }
            }
        }
        refreshStorageStats()
        refreshOfflineModelStatus()
        refreshTtsStatus()
    }

    fun refreshTtsStatus() {
        val manager = ttsManager ?: return
        manager.refreshEngines()
        manager.ensureInitialized()
    }

    fun setPreferredTtsEngine(enginePackage: String) {
        viewModelScope.launch {
            settingsDataStore.setPreferredTtsEngine(enginePackage)
            ttsManager?.setPreferredEngine(enginePackage, forceReinit = true)
            _uiState.update {
                it.copy(
                    statusMessage = if (enginePackage.isBlank()) {
                        "Đã chuyển sang tự động chọn TTS Engine tốt nhất"
                    } else {
                        val label = it.ttsState.availableEngines
                            .firstOrNull { engine -> engine.packageName == enginePackage }
                            ?.label ?: enginePackage
                        "Đã chọn TTS Engine: $label"
                    }
                )
            }
        }
    }

    fun testSpeakTts() {
        ttsManager?.speakText(
            text = "Hello! SmartScan Reader text to speech is ready.",
            rateOverride = _uiState.value.settings.ttsSpeed,
            accentOverride = _uiState.value.settings.ttsAccent
        )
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
            val audioStats = withContext(Dispatchers.IO) {
                aiVoiceManager?.getCacheStats()
            }
            val cacheCount = translationRepository.getCacheCount()
            _uiState.update {
                it.copy(
                    storageStats = stats.copy(
                        exportCacheFileCount = cacheFileCount,
                        exportCacheBytes = cacheBytes,
                        audioCacheFileCount = audioStats?.fileCount ?: 0,
                        audioCacheBytes = audioStats?.totalBytes ?: 0L
                    ),
                    translationCacheCount = cacheCount
                )
            }
        }
    }

    fun clearAudioCache() {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                aiVoiceManager?.clearCache() ?: 0
            }
            refreshStorageStats()
            _uiState.update {
                it.copy(
                    statusMessage = if (deleted > 0) {
                        "Đã dọn sạch $deleted file cache giọng đọc AI"
                    } else {
                        "Cache giọng đọc AI đang trống"
                    }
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
        if (!BuildConfig.HAS_OFFLINE_TRANSLATE) {
            _uiState.update {
                it.copy(
                    offlineModelState = OfflineModelState.NOT_DOWNLOADED,
                    offlineModelError = null
                )
            }
            return
        }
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
        if (!BuildConfig.HAS_OFFLINE_TRANSLATE) {
            _uiState.update {
                it.copy(
                    offlineModelState = OfflineModelState.NOT_DOWNLOADED,
                    offlineModelError = null,
                    statusMessage = "Bản Siêu nhẹ dùng Dịch AI Online. Hãy cài bản Full Offline nếu cần dịch không mạng."
                )
            }
            return
        }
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
                    availableModels = emptyList(),
                    modelsLoadError = null,
                    statusMessage = "Đã xóa Gemini API Key"
                )
            }
        }
    }

    fun loadAvailableModels(apiKey: String) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            _uiState.update {
                it.copy(modelsLoadError = "Vui lòng nhập Gemini API Key trước khi tải danh sách model.")
            }
            return
        }
        if (_uiState.value.isLoadingModels) return

        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingModels = true, modelsLoadError = null) }
            geminiApi.listAvailableModels(cleanKey)
                .onSuccess { models ->
                    _uiState.update {
                        it.copy(
                            isLoadingModels = false,
                            availableModels = models,
                            modelsLoadError = null,
                            statusMessage = "Đã tải ${models.size} model Gemini còn hoạt động"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingModels = false,
                            modelsLoadError = err.message ?: "Không thể tải danh sách model."
                        )
                    }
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
            _uiState.update { it.copy(keyCheckStatus = KeyCheckStatus.Checking, modelsLoadError = null) }
            geminiApi.verifyApiKey(cleanKey, cleanModel)
                .onSuccess { result ->
                    settingsDataStore.setGeminiApiKey(cleanKey)
                    settingsDataStore.setGeminiModel(result.resolvedModel)
                    val message = if (result.autoSwitched) {
                        "Key hợp lệ (${result.availableModels.size} model). Model \"${result.requestedModel}\" không khả dụng nên đã tự chuyển sang \"${result.resolvedModel}\"."
                    } else {
                        "Kết nối thành công (${result.availableModels.size} model). Đang dùng: ${result.resolvedModelDisplayName} (${result.resolvedModel})"
                    }
                    _uiState.update {
                        it.copy(
                            availableModels = result.availableModels,
                            keyCheckStatus = KeyCheckStatus.Success(
                                message = message,
                                resolvedModel = result.resolvedModel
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

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            settingsDataStore.setThemeMode(mode)
        }
    }

    fun setReaderTheme(theme: ReaderTheme) {
        viewModelScope.launch {
            settingsDataStore.setReaderTheme(theme)
        }
    }

    fun syncDetectedAppIcon(detected: AppIconOption) {
        if (_uiState.value.settings.appIconOption == detected) return
        viewModelScope.launch {
            settingsDataStore.setAppIconOption(detected)
        }
    }

    fun changeAppIcon(
        target: AppIconOption,
        previous: AppIconOption,
        applyAlias: () -> Result<Unit>
    ) {
        viewModelScope.launch {
            // Lưu DataStore TRƯỚC khi đổi <activity-alias> để tránh lệch trạng thái nếu Android recreate/kill tiến trình.
            settingsDataStore.setAppIconOption(target)
            val result = applyAlias()
            if (result.isSuccess) {
                _uiState.update {
                    it.copy(
                        statusMessage = "Đã đổi biểu tượng ứng dụng sang \"${target.displayName}\". Launcher có thể mất vài giây để cập nhật."
                    )
                }
            } else {
                settingsDataStore.setAppIconOption(previous)
                _uiState.update {
                    it.copy(
                        statusMessage = result.exceptionOrNull()?.message
                            ?: "Không thể đổi biểu tượng ứng dụng."
                    )
                }
            }
        }
    }

    fun setAppIconOption(option: AppIconOption, appliedOk: Boolean, errorMessage: String? = null) {
        viewModelScope.launch {
            if (appliedOk) {
                settingsDataStore.setAppIconOption(option)
                _uiState.update {
                    it.copy(statusMessage = "Đã đổi biểu tượng ứng dụng sang \"${option.displayName}\". Launcher có thể mất vài giây để cập nhật.")
                }
            } else {
                _uiState.update {
                    it.copy(statusMessage = errorMessage ?: "Không thể đổi biểu tượng ứng dụng.")
                }
            }
        }
    }

    fun setAutoEnhanceTextOnImport(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setAutoEnhanceTextOnImport(enabled)
        }
    }

    fun setEnglishStudyAddonEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setEnglishStudyAddonEnabled(enabled)
            _uiState.update {
                it.copy(
                    statusMessage = if (enabled) {
                        "Đã bật Tiện ích Học Tiếng Anh — tab Học TA đã xuất hiện!"
                    } else {
                        "Đã tắt Tiện ích Học Tiếng Anh — giao diện tối giản 2 tab."
                    }
                )
            }
        }
    }

    fun exportBackup(
        outputStreamProvider: () -> OutputStream?,
        includeApiKey: Boolean,
        secretsPassword: String? = null,
        includeLibrary: Boolean = false
    ) {
        val manager = backupRestoreManager ?: return
        val current = _uiState.value.backupStatus
        if (current is BackupStatusMessage.Exporting || current is BackupStatusMessage.Restoring) return
        viewModelScope.launch {
            _uiState.update { it.copy(backupStatus = BackupStatusMessage.Exporting) }
            val result = withContext(Dispatchers.IO) {
                try {
                    val stream = outputStreamProvider()
                        ?: error("Không thể mở file đích để ghi bản sao lưu.")
                    stream.use { output ->
                        manager.exportToStream(
                            outputStream = output,
                            includeApiKey = includeApiKey,
                            secretsPassword = secretsPassword?.takeIf { it.isNotEmpty() },
                            includeLibrary = includeLibrary
                        ).getOrThrow()
                    }
                    .let { Result.success(it) }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    Result.failure(err)
                }
            }
            result.onSuccess { summary ->
                val keyNote = when {
                    summary.includesApiKey && summary.secretsEncrypted -> " (kèm API Key/OAuth Token đã mã hóa AES-256-GCM)"
                    summary.includesApiKey -> " (kèm API Key/OAuth Token)"
                    else -> " (không kèm API Key/Token)"
                }
                val extras = buildList {
                    if (summary.includesLibrary) add("${summary.documentCount} tài liệu (${summary.pageCount} trang)")
                    if (summary.aiProviderCount > 0) add("${summary.aiProviderCount} hãng AI")
                    if (summary.cloudDestinationCount > 0) add("${summary.cloudDestinationCount} cấu hình Cloud")
                }.joinToString(", ")
                val extraSuffix = if (extras.isNotEmpty()) ", $extras" else ""
                val msg = "Đã xuất sao lưu Schema v${summary.schemaVersion}: ${summary.vocabCount} từ vựng, ${summary.translationCacheCount} bản dịch cache$extraSuffix và cài đặt$keyNote."
                _uiState.update {
                    it.copy(
                        backupStatus = BackupStatusMessage.Success(msg),
                        statusMessage = "Đã xuất file sao lưu .zip (v${summary.schemaVersion}) thành công"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        backupStatus = BackupStatusMessage.Error(
                            err.message ?: "Không thể xuất file sao lưu."
                        )
                    )
                }
            }
        }
    }

    fun inspectAndStartRestoreBackup(
        uri: Uri,
        inputStreamProvider: (Uri) -> InputStream?
    ) {
        val manager = backupRestoreManager ?: return
        val current = _uiState.value.backupStatus
        if (current is BackupStatusMessage.Exporting || current is BackupStatusMessage.Restoring) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    backupStatus = BackupStatusMessage.Restoring,
                    pendingRestorePasswordError = null
                )
            }
            val inspectionResult = withContext(Dispatchers.IO) {
                try {
                    val stream = inputStreamProvider(uri)
                        ?: error("Không thể mở file sao lưu đã chọn.")
                    stream.use { input ->
                        manager.inspectBackupStream(input)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    Result.failure(err)
                }
            }
            inspectionResult.onSuccess { inspection ->
                if (inspection.secretsEncrypted) {
                    pendingRestoreUri = uri
                    _uiState.update {
                        it.copy(
                            backupStatus = BackupStatusMessage.Idle,
                            pendingRestoreInspection = inspection,
                            pendingRestorePasswordError = null
                        )
                    }
                } else {
                    restoreBackup(
                        inputStreamProvider = { inputStreamProvider(uri) },
                        secretsPassword = null,
                        restoreSecrets = true
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        backupStatus = BackupStatusMessage.Error(
                            err.message ?: "Không thể đọc thông tin file sao lưu."
                        )
                    )
                }
            }
        }
    }

    fun confirmEncryptedRestore(
        password: String?,
        restoreSecrets: Boolean,
        inputStreamProvider: (Uri) -> InputStream?
    ) {
        val uri = pendingRestoreUri ?: return
        if (restoreSecrets && password.isNullOrEmpty()) {
            _uiState.update {
                it.copy(pendingRestorePasswordError = "Vui lòng nhập mật khẩu hoặc chọn bỏ qua API Key/Token.")
            }
            return
        }
        restoreBackup(
            inputStreamProvider = { inputStreamProvider(uri) },
            secretsPassword = password,
            restoreSecrets = restoreSecrets,
            keepPromptOnAuthError = restoreSecrets
        )
    }

    fun cancelPendingEncryptedRestore() {
        pendingRestoreUri = null
        _uiState.update {
            it.copy(
                pendingRestoreInspection = null,
                pendingRestorePasswordError = null
            )
        }
    }

    fun restoreBackup(
        inputStreamProvider: () -> InputStream?,
        secretsPassword: String? = null,
        restoreSecrets: Boolean = true,
        keepPromptOnAuthError: Boolean = false
    ) {
        val manager = backupRestoreManager ?: return
        val current = _uiState.value.backupStatus
        if (current is BackupStatusMessage.Exporting || current is BackupStatusMessage.Restoring) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    backupStatus = BackupStatusMessage.Restoring,
                    pendingRestorePasswordError = null
                )
            }
            val result = withContext(Dispatchers.IO) {
                try {
                    val stream = inputStreamProvider()
                        ?: error("Không thể mở file sao lưu đã chọn.")
                    stream.use { input ->
                        manager.restoreFromStream(
                            inputStream = input,
                            restoreSettings = true,
                            secretsPassword = secretsPassword,
                            restoreSecrets = restoreSecrets
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    Result.failure(err)
                }
            }
            result.onSuccess { summary ->
                pendingRestoreUri = null
                refreshStorageStats()
                val msg = summary.toDisplayMessage()
                _uiState.update {
                    it.copy(
                        backupStatus = BackupStatusMessage.Success(msg),
                        pendingRestoreInspection = null,
                        pendingRestorePasswordError = null,
                        statusMessage = msg
                    )
                }
            }.onFailure { err ->
                if (keepPromptOnAuthError &&
                    (err is InvalidPasswordException || err is PasswordRequiredException)
                ) {
                    _uiState.update {
                        it.copy(
                            backupStatus = BackupStatusMessage.Idle,
                            pendingRestorePasswordError = err.message ?: "Mật khẩu giải mã không đúng."
                        )
                    }
                } else {
                    pendingRestoreUri = null
                    _uiState.update {
                        it.copy(
                            backupStatus = BackupStatusMessage.Error(
                                err.message ?: "Không thể khôi phục từ file sao lưu."
                            ),
                            pendingRestoreInspection = null,
                            pendingRestorePasswordError = null
                        )
                    }
                }
            }
        }
    }

    fun setAutoNameAfterScan(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setAutoNameAfterScan(enabled)
        }
    }

    fun setNamingStripAccents(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setNamingStripAccents(enabled)
        }
    }

    fun setNamingPreferDocumentDate(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setNamingPreferDocumentDate(enabled)
        }
    }

    fun setNamingUseAiWhenAvailable(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setNamingUseAiWhenAvailable(enabled)
        }
    }

    // region Đa AI Provider & Import/Export API
    fun decryptProviderKey(encryptedValue: String): String {
        return settingsDataStore.decryptApiKey(encryptedValue)
    }

    suspend fun decryptProviderKeyAsync(encryptedValue: String): String {
        return withContext(Dispatchers.Default) {
            settingsDataStore.decryptApiKey(encryptedValue)
        }
    }

    fun resetProviderEditorState() {
        _uiState.update {
            it.copy(
                providerModels = emptyList(),
                isLoadingProviderModels = false,
                providerModelsError = null,
                providerCheckStatus = KeyCheckStatus.Idle
            )
        }
    }

    fun saveAiProvider(config: AiProviderConfig, rawApiKey: String) {
        viewModelScope.launch {
            settingsDataStore.upsertAiProvider(config, rawApiKeyOverride = rawApiKey)
            _uiState.update {
                it.copy(
                    statusMessage = "Đã lưu ${config.displayName}" +
                        if (config.selectedModel.isNotBlank()) " (${config.selectedModel})" else ""
                )
            }
        }
    }

    fun toggleAiProviderEnabled(providerId: String, enabled: Boolean) {
        viewModelScope.launch {
            val current = _uiState.value.settings.aiProviders
            val updated = current.map { if (it.id == providerId) it.copy(enabled = enabled) else it }
            settingsDataStore.setAiProviders(updated)
        }
    }

    fun moveAiProviderPriority(providerId: String, moveUp: Boolean) {
        viewModelScope.launch {
            val sorted = _uiState.value.settings.aiProviders.sortedBy { it.priority }.toMutableList()
            val idx = sorted.indexOfFirst { it.id == providerId }
            if (idx < 0) return@launch
            val targetIdx = if (moveUp) idx - 1 else idx + 1
            if (targetIdx !in sorted.indices) return@launch
            val item = sorted.removeAt(idx)
            sorted.add(targetIdx, item)
            settingsDataStore.setAiProviders(sorted)
        }
    }

    fun deleteAiProvider(providerId: String) {
        viewModelScope.launch {
            settingsDataStore.deleteAiProvider(providerId)
            _uiState.update { it.copy(statusMessage = "Đã xóa cấu hình AI Provider") }
        }
    }

    fun updateAiTaskRouting(routing: AiTaskRouting) {
        viewModelScope.launch {
            settingsDataStore.setAiTaskRouting(routing)
        }
    }

    fun loadModelsForProvider(config: AiProviderConfig, rawApiKey: String) {
        val gateway = aiGateway ?: return
        if (config.type.requiresApiKey && rawApiKey.isBlank()) {
            _uiState.update {
                it.copy(providerModelsError = "Vui lòng nhập API Key cho ${config.displayName} trước khi tải model.")
            }
            return
        }
        if (_uiState.value.isLoadingProviderModels) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingProviderModels = true,
                    providerModelsError = null
                )
            }
            gateway.listModels(config, rawApiKeyOverride = rawApiKey.trim())
                .onSuccess { models ->
                    _uiState.update {
                        it.copy(
                            isLoadingProviderModels = false,
                            providerModels = models,
                            providerModelsError = null,
                            statusMessage = "Đã tải ${models.size} model từ ${config.displayName}"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingProviderModels = false,
                            providerModelsError = err.message ?: "Không thể tải danh sách model."
                        )
                    }
                }
        }
    }

    fun testProviderConnection(config: AiProviderConfig, rawApiKey: String) {
        val gateway = aiGateway ?: return
        if (config.type.requiresApiKey && rawApiKey.isBlank()) {
            _uiState.update {
                it.copy(providerCheckStatus = KeyCheckStatus.Error("Vui lòng nhập API Key trước khi kiểm tra."))
            }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    providerCheckStatus = KeyCheckStatus.Checking,
                    providerModelsError = null
                )
            }
            gateway.verifyProvider(config, rawApiKeyOverride = rawApiKey.trim())
                .onSuccess { res ->
                    val message = if (res.autoSwitched) {
                        "Kết nối tốt (${res.availableModels.size} model). Model \"${res.requestedModel}\" không có sẵn, gợi ý \"${res.resolvedModel}\"."
                    } else {
                        "Kết nối thành công (${res.availableModels.size} model). Sẵn sàng dùng \"${res.resolvedModel}\"."
                    }
                    _uiState.update {
                        it.copy(
                            providerModels = res.availableModels,
                            providerCheckStatus = KeyCheckStatus.Success(
                                message = message,
                                resolvedModel = res.resolvedModel
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            providerCheckStatus = KeyCheckStatus.Error(
                                err.message ?: "Không thể kết nối tới ${config.displayName}."
                            )
                        )
                    }
                }
        }
    }

    suspend fun buildExportedAiConfigJsonAsync(password: String?): Result<String> {
        val snapshot = _uiState.value.settings
        val requireEncryption = !password.isNullOrEmpty()
        return withContext(Dispatchers.Default) {
            try {
                val jsonText = AiConfigPortability.exportToJson(
                    providers = snapshot.effectiveProviderConfigs(),
                    routing = snapshot.aiTaskRouting,
                    decryptKey = { encrypted -> settingsDataStore.decryptApiKey(encrypted) },
                    password = password
                )
                if (requireEncryption && AiConfigPortability.inspectImportJson(jsonText).getOrNull()?.isEncrypted != true) {
                    Result.failure(IllegalStateException("Không thể xác minh trạng thái mã hóa gói JSON. Đã hủy xuất để bảo vệ API Key."))
                } else {
                    Result.success(jsonText)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                Result.failure(err)
            }
        }
    }

    fun prepareAiConfigExportForSaf(
        password: String?,
        onReady: (suggestedFileName: String) -> Unit
    ) {
        if (isPreparingAiExport) return
        isPreparingAiExport = true
        val requireEncryption = !password.isNullOrEmpty()
        viewModelScope.launch {
            try {
                val result = buildExportedAiConfigJsonAsync(password)
                result.onSuccess { jsonText ->
                    val isEncryptedEnvelope = AiConfigPortability.inspectImportJson(jsonText).getOrNull()?.isEncrypted == true
                    if (requireEncryption && !isEncryptedEnvelope) {
                        pendingAiExport = null
                        _uiState.update {
                            it.copy(
                                portabilityMessage = "Không thể xác minh mã hóa AES-256-GCM. Đã hủy lưu tệp để tránh lộ API Key.",
                                portabilityIsError = true,
                                statusMessage = "Đã hủy xuất cấu hình vì lỗi mã hóa."
                            )
                        }
                        return@onSuccess
                    }
                    pendingAiExport = PendingAiExport(
                        jsonText = jsonText,
                        encrypted = isEncryptedEnvelope,
                        requireEncryption = requireEncryption
                    )
                    onReady(AiConfigPortability.buildExportFileName())
                }.onFailure { err ->
                    pendingAiExport = null
                    _uiState.update {
                        it.copy(
                            portabilityMessage = err.message ?: "Không thể chuẩn bị tệp xuất cấu hình AI.",
                            portabilityIsError = true,
                            statusMessage = err.message ?: "Không thể xuất cấu hình AI."
                        )
                    }
                }
            } finally {
                isPreparingAiExport = false
            }
        }
    }

    fun clearPendingAiConfigExport() {
        pendingAiExport = null
    }

    fun writePendingAiConfigExportToStream(outputStreamProvider: () -> OutputStream?) {
        val pending = pendingAiExport
        pendingAiExport = null
        if (pending == null) {
            val msg = "Phiên xuất cấu hình AI đã hết hạn hoặc bị mất. Vui lòng thực hiện xuất lại (không ghi dữ liệu không mã hóa)."
            _uiState.update {
                it.copy(
                    portabilityMessage = msg,
                    portabilityIsError = true,
                    statusMessage = msg
                )
            }
            return
        }
        if (pending.requireEncryption &&
            (!pending.encrypted || AiConfigPortability.inspectImportJson(pending.jsonText).getOrNull()?.isEncrypted != true)
        ) {
            val msg = "Kiểm tra bảo mật thất bại: dữ liệu không ở dạng mã hóa AES-256-GCM. Đã hủy ghi tệp."
            _uiState.update {
                it.copy(
                    portabilityMessage = msg,
                    portabilityIsError = true,
                    statusMessage = msg
                )
            }
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val stream = outputStreamProvider()
                        ?: error("Không thể mở tệp đích để lưu cấu hình AI.")
                    stream.use { out ->
                        out.write(pending.jsonText.toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                    Result.success(pending.encrypted)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    Result.failure(err)
                }
            }
            result.onSuccess { encrypted ->
                val note = if (encrypted) " (đã mã hóa AES-256-GCM)" else " (JSON thuần)"
                val msg = "Đã xuất bộ cấu hình AI API$note."
                _uiState.update {
                    it.copy(
                        portabilityMessage = msg,
                        portabilityIsError = false,
                        statusMessage = msg
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        portabilityMessage = err.message ?: "Xuất cấu hình AI thất bại.",
                        portabilityIsError = true
                    )
                }
            }
        }
    }

    fun inspectAiConfigJson(rawJson: String): Result<ImportInspection> {
        return AiConfigPortability.inspectImportJson(rawJson)
    }

    suspend fun importAiConfigJson(
        rawJson: String,
        password: String?,
        replaceExisting: Boolean
    ): Result<String> {
        val current = _uiState.value.settings
        val mergeResult = withContext(Dispatchers.Default) {
            try {
                val bundle = AiConfigPortability.importFromJson(rawJson, password).getOrThrow()
                val merge = AiConfigPortability.mergeProviders(
                    existing = current.effectiveProviderConfigs(),
                    existingRouting = current.aiTaskRouting,
                    importedBundle = bundle,
                    encryptKey = { plain -> settingsDataStore.encryptApiKey(plain) },
                    decryptKey = { enc -> settingsDataStore.decryptApiKey(enc) },
                    replaceExisting = replaceExisting
                )
                Result.success(merge)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                Result.failure(err)
            }
        }
        val merge = mergeResult.getOrElse { err ->
            _uiState.update {
                it.copy(
                    portabilityMessage = err.message ?: "Không thể nhập cấu hình AI.",
                    portabilityIsError = true
                )
            }
            return Result.failure(err)
        }
        return try {
            settingsDataStore.setAiProviders(merge.mergedProviders)
            settingsDataStore.setAiTaskRouting(merge.resolvedRouting)
            val summary = buildString {
                append(if (replaceExisting) "Đã thay thế bằng " else "Đã nhập/gộp thêm ")
                append("${merge.addedCount} AI Provider")
                if (merge.skippedDuplicateCount > 0) {
                    append(" (bỏ qua ${merge.skippedDuplicateCount} trùng)")
                }
                append(".")
            }
            _uiState.update {
                it.copy(
                    portabilityMessage = summary,
                    portabilityIsError = false,
                    statusMessage = summary
                )
            }
            Result.success(summary)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            _uiState.update {
                it.copy(
                    portabilityMessage = err.message ?: "Không thể lưu cấu hình AI đã nhập.",
                    portabilityIsError = true
                )
            }
            Result.failure(err)
        }
    }
    // endregion

    fun setAutoOcrAfterImport(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setAutoOcrAfterImport(enabled)
        }
    }

    // region Cloud & SAF Storage
    fun hasBuildConfigClientId(provider: CloudProviderType): Boolean {
        return cloudConnectorRegistry?.hasBuildConfigClientId(provider) == true
    }

    fun setPromptSaveDestinationAfterScan(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setPromptSaveDestinationAfterScan(enabled)
        }
    }

    fun setPdfQualityPreset(preset: PdfQualityPreset) {
        viewModelScope.launch {
            settingsDataStore.setPdfQualityPreset(preset)
        }
    }

    fun saveDefaultSafTree(treeUri: Uri) {
        val connector = safStorageConnector ?: return
        viewModelScope.launch {
            connector.takePersistableTreePermission(treeUri)
                .onSuccess { label ->
                    settingsDataStore.setSafDefaultFolder(treeUri.toString(), label)
                    _uiState.update { it.copy(statusMessage = "Đã đặt thư mục lưu mặc định: \"$label\"") }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(statusMessage = err.message ?: "Không thể lưu quyền thư mục SAF.")
                    }
                }
        }
    }

    fun clearDefaultSafTree() {
        viewModelScope.launch {
            val current = _uiState.value.settings.safDefaultTreeUri
            safStorageConnector?.releasePersistableTreePermission(current)
            settingsDataStore.setSafDefaultFolder("", "")
            _uiState.update { it.copy(statusMessage = "Đã xóa thư mục lưu mặc định trên máy") }
        }
    }

    fun saveCloudClientId(provider: CloudProviderType, clientId: String) {
        viewModelScope.launch {
            val current = _uiState.value.settings.cloudAccountFor(provider)
            settingsDataStore.upsertCloudAccount(current.copy(clientId = clientId.trim()))
            _uiState.update { it.copy(statusMessage = "Đã lưu Client ID cho ${provider.displayName}") }
        }
    }

    fun startCloudOAuth(context: Context, provider: CloudProviderType, byokClientId: String) {
        val registry = cloudConnectorRegistry ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(cloudBusyProvider = provider) }
            registry.beginOAuth(
                provider = provider,
                byokClientIdOverride = byokClientId.takeIf { it.isNotBlank() }
            ).onSuccess { pkce ->
                _uiState.update { it.copy(cloudBusyProvider = null) }
                OAuthPkceHelper.openAuthorizationInBrowser(context, pkce.authorizationUrl)
                    .onFailure { err ->
                        _uiState.update {
                            it.copy(statusMessage = "Không mở được trình duyệt đăng nhập: ${err.message ?: "Lỗi"}")
                        }
                    }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        cloudBusyProvider = null,
                        statusMessage = err.message ?: "Không thể khởi tạo OAuth ${provider.displayName}."
                    )
                }
            }
        }
    }

    fun testCloudConnection(provider: CloudProviderType) {
        val registry = cloudConnectorRegistry ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(cloudBusyProvider = provider) }
            val result = registry.testConnection(provider)
            _uiState.update {
                it.copy(
                    cloudBusyProvider = null,
                    statusMessage = result.getOrElse { err ->
                        err.message ?: "Kiểm tra kết nối ${provider.displayName} thất bại."
                    }
                )
            }
        }
    }

    fun disconnectCloud(provider: CloudProviderType) {
        val registry = cloudConnectorRegistry ?: return
        viewModelScope.launch {
            registry.disconnect(provider)
            _uiState.update { it.copy(statusMessage = "Đã ngắt kết nối ${provider.displayName}") }
        }
    }

    fun openCloudFolderPicker(provider: CloudProviderType) {
        _uiState.update {
            it.copy(
                folderPickerProvider = provider,
                folderPickerItems = emptyList(),
                isLoadingCloudFolders = true,
                cloudFoldersError = null
            )
        }
        refreshCloudFolders(provider)
    }

    fun refreshCloudFolders(provider: CloudProviderType) {
        val registry = cloudConnectorRegistry ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingCloudFolders = true, cloudFoldersError = null) }
            registry.listFolders(provider)
                .onSuccess { list ->
                    _uiState.update {
                        it.copy(
                            isLoadingCloudFolders = false,
                            folderPickerItems = list,
                            cloudFoldersError = null
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingCloudFolders = false,
                            cloudFoldersError = err.message ?: "Không tải được danh sách thư mục."
                        )
                    }
                }
        }
    }

    fun selectCloudDefaultFolder(provider: CloudProviderType, folder: CloudFolder) {
        viewModelScope.launch {
            val current = _uiState.value.settings.cloudAccountFor(provider)
            settingsDataStore.upsertCloudAccount(
                current.copy(
                    defaultFolderId = folder.id,
                    defaultFolderName = folder.name,
                    lastError = ""
                )
            )
            _uiState.update {
                it.copy(
                    folderPickerProvider = null,
                    statusMessage = "Đã đặt thư mục đích ${provider.shortLabel}: \"${folder.name}\""
                )
            }
        }
    }

    fun createCloudFolderAndSelect(provider: CloudProviderType, folderName: String) {
        val registry = cloudConnectorRegistry ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingCloudFolders = true, cloudFoldersError = null) }
            registry.createOrEnsureFolder(provider, folderName)
                .onSuccess { folder ->
                    val current = _uiState.value.settings.cloudAccountFor(provider)
                    settingsDataStore.upsertCloudAccount(
                        current.copy(
                            defaultFolderId = folder.id,
                            defaultFolderName = folder.name,
                            lastError = ""
                        )
                    )
                    _uiState.update {
                        it.copy(
                            isLoadingCloudFolders = false,
                            folderPickerProvider = null,
                            statusMessage = "Đã tạo & chọn thư mục \"${folder.name}\" trên ${provider.shortLabel}"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingCloudFolders = false,
                            cloudFoldersError = err.message ?: "Không tạo được thư mục."
                        )
                    }
                }
        }
    }

    fun dismissCloudFolderPicker() {
        _uiState.update { it.copy(folderPickerProvider = null, cloudFoldersError = null) }
    }

    fun retryAllCloudUploads() {
        val manager = cloudUploadManager ?: return
        viewModelScope.launch {
            manager.retryAllPendingAndFailed()
            _uiState.update { it.copy(statusMessage = "Đang thử tải lại hàng đợi Cloud...") }
        }
    }

    fun clearFailedCloudUploads() {
        val manager = cloudUploadManager ?: return
        viewModelScope.launch {
            manager.clearFailedTasks()
            _uiState.update { it.copy(statusMessage = "Đã xóa các mục tải lỗi khỏi hàng đợi") }
        }
    }
    // endregion

    fun setVoiceProviderMode(mode: VoiceProviderMode) {
        viewModelScope.launch {
            settingsDataStore.setVoiceProviderMode(mode)
            _uiState.update {
                it.copy(statusMessage = "Đã chọn: ${mode.displayName}")
            }
        }
    }

    fun saveAiVoiceConfig(model: String, endpoint: String) {
        viewModelScope.launch {
            val cleanModel = SettingsDataStore.sanitizeAiVoiceModel(model)
            settingsDataStore.setAiVoiceConfig(cleanModel, endpoint)
            _uiState.update {
                it.copy(statusMessage = "Đã lưu cấu hình giọng đọc AI ($cleanModel)")
            }
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setAutoCheckUpdates(enabled)
        }
    }

    fun checkForUpdates() {
        val checker = updateChecker ?: return
        if (_uiState.value.updateStatus is UpdateStatusMessage.Checking) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    updateStatus = UpdateStatusMessage.Checking,
                    updateDownloadState = UpdateDownloadState.Idle
                )
            }
            val result = checker.checkLatestRelease(
                currentVersion = BuildConfig.VERSION_NAME,
                supportedAbis = Build.SUPPORTED_ABIS.toList(),
                preferredEdition = BuildConfig.APP_EDITION
            )
            // Chỉ ghi nhận thời gian kiểm tra sau khi thành công.
            if (result is UpdateCheckResult.UpdateAvailable || result is UpdateCheckResult.UpToDate) {
                settingsDataStore.setLastUpdateCheckMs(System.currentTimeMillis())
            }
            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    _uiState.update {
                        it.copy(
                            updateStatus = UpdateStatusMessage.Idle,
                            availableUpdate = result.info,
                            updateDownloadState = UpdateDownloadState.Idle
                        )
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    _uiState.update {
                        it.copy(
                            updateStatus = UpdateStatusMessage.UpToDate(
                                "Bạn đang dùng phiên bản mới nhất (v${result.currentVersion})."
                            ),
                            availableUpdate = null
                        )
                    }
                }
                is UpdateCheckResult.Error -> {
                    _uiState.update {
                        it.copy(updateStatus = UpdateStatusMessage.Error(result.message))
                    }
                }
            }
        }
    }

    fun startUpdateDownload() {
        val info = _uiState.value.availableUpdate ?: return
        val downloader = updateDownloader ?: return
        if (downloadJob?.isActive == true) return
        downloadJob = viewModelScope.launch {
            try {
                downloader.downloadApk(info.asset, info.versionTag).collect { state ->
                    _uiState.update { it.copy(updateDownloadState = state) }
                }
            } finally {
                downloadJob = null
            }
        }
    }

    fun cancelUpdateDownload() {
        val job = downloadJob
        downloadJob = null
        job?.cancel()
        _uiState.update {
            it.copy(
                updateDownloadState = UpdateDownloadState.Idle,
                statusMessage = "Đã hủy tải bản cập nhật."
            )
        }
    }

    fun dismissUpdateDialog() {
        if (_uiState.value.updateDownloadState is UpdateDownloadState.Downloading) return
        _uiState.update {
            it.copy(
                availableUpdate = null,
                updateDownloadState = UpdateDownloadState.Idle
            )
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

    fun showStatusMessage(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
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
            aiGateway: AiServiceGateway? = null,
            ttsManager: EnglishTtsManager? = null,
            aiVoiceManager: AiVoiceTtsManager? = null,
            backupRestoreManager: BackupRestoreManager? = null,
            updateChecker: AppUpdateChecker? = null,
            updateDownloader: AppUpdateDownloader? = null,
            safStorageConnector: SafStorageConnector? = null,
            cloudConnectorRegistry: CloudConnectorRegistry? = null,
            cloudUploadManager: CloudUploadManager? = null,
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
                    aiGateway = aiGateway,
                    ttsManager = ttsManager,
                    aiVoiceManager = aiVoiceManager,
                    backupRestoreManager = backupRestoreManager,
                    updateChecker = updateChecker,
                    updateDownloader = updateDownloader,
                    safStorageConnector = safStorageConnector,
                    cloudConnectorRegistry = cloudConnectorRegistry,
                    cloudUploadManager = cloudUploadManager,
                    exportsDir = exportsDir,
                    sampleDocumentGenerator = sampleDocumentGenerator
                ) as T
            }
        }
    }
}
