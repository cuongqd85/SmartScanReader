package com.smartscan.reader.ui.session

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smartscan.reader.AppContainer
import com.smartscan.reader.BuildConfig
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.data.repository.VocabRepository
import com.smartscan.reader.domain.ai.AiDocumentNamingService
import com.smartscan.reader.domain.cloud.CloudConnectorRegistry
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.cloud.CloudUploadEvent
import com.smartscan.reader.domain.cloud.CloudUploadManager
import com.smartscan.reader.domain.cloud.OAuthPkceHelper
import com.smartscan.reader.domain.cloud.SafStorageConnector
import com.smartscan.reader.domain.onboarding.OnboardingDecision
import com.smartscan.reader.domain.onboarding.OnboardingResolver
import com.smartscan.reader.domain.scanner.NormalizedQuad
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PdfImportHelper
import com.smartscan.reader.domain.scanner.SmartTitleGenerator
import com.smartscan.reader.domain.scanner.TitleNamingOptions
import com.smartscan.reader.domain.share.IncomingShareHandler
import com.smartscan.reader.domain.share.IncomingSharePayload
import com.smartscan.reader.domain.share.SharedImageItem
import com.smartscan.reader.domain.share.SharedPdfItem
import com.smartscan.reader.domain.study.EnglishTextLessonImporter
import com.smartscan.reader.domain.study.TextLessonPlanner
import com.smartscan.reader.domain.update.AppUpdateChecker
import com.smartscan.reader.domain.update.AppUpdateDownloader
import com.smartscan.reader.domain.update.AppUpdateInfo
import com.smartscan.reader.domain.update.UpdateCheckResult
import com.smartscan.reader.domain.update.UpdateDownloadState
import com.smartscan.reader.ui.common.PostScanSaveCoordinator
import com.smartscan.reader.ui.common.PostScanSaveDraft
import com.smartscan.reader.ui.common.PostScanSaveRequest
import com.smartscan.reader.ui.common.PreparedPdfExport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

data class AppSessionUiState(
    val sharePayload: IncomingSharePayload? = null,
    val shareBusyMessage: String? = null,
    val shareBusyCancellable: Boolean = false,
    val sharePostScanDraft: PostScanSaveDraft? = null,
    val showOnboardingDialog: Boolean = false,
    val autoUpdateInfo: AppUpdateInfo? = null,
    val autoDownloadState: UpdateDownloadState = UpdateDownloadState.Idle,
    val isCloudAuthBusy: Boolean = false
)

sealed interface AppSessionEvent {
    data class ShowMessage(val message: String) : AppSessionEvent
    data class NavigateToDocument(
        val documentId: String,
        val autoTitled: Boolean = false,
        val initialPageIndex: Int = 0,
        val openReader: Boolean = false
    ) : AppSessionEvent
    data class LaunchSafCreate(val prepared: PreparedPdfExport, val documentId: String) : AppSessionEvent
    data class SharePdf(val filePath: String, val title: String, val documentId: String) : AppSessionEvent
}

/**
 * ViewModel phạm vi Activity quản lý các luồng nền sống sót qua xoay màn hình & recomposition:
 * Incoming Share Intent, Cloud OAuth 2.0 Redirect, Post-Scan Save cho Share, Onboarding & In-App Update.
 */
class AppSessionViewModel(
    private val settingsDataStore: SettingsDataStore,
    private val documentRepository: DocumentRepository,
    private val ocrRepository: OcrRepository,
    private val vocabRepository: VocabRepository,
    private val incomingShareHandler: IncomingShareHandler,
    private val pdfImportHelper: PdfImportHelper,
    private val smartTitleGenerator: SmartTitleGenerator,
    private val aiDocumentNamingService: AiDocumentNamingService?,
    private val englishTextLessonImporter: EnglishTextLessonImporter,
    private val postScanSaveCoordinator: PostScanSaveCoordinator,
    private val safStorageConnector: SafStorageConnector,
    private val cloudConnectorRegistry: CloudConnectorRegistry,
    private val cloudUploadManager: CloudUploadManager,
    private val appUpdateChecker: AppUpdateChecker,
    private val appUpdateDownloader: AppUpdateDownloader
) : ViewModel() {

    private val _uiState = MutableStateFlow(AppSessionUiState())
    val uiState: StateFlow<AppSessionUiState> = _uiState.asStateFlow()

    private val _events = Channel<AppSessionEvent>(Channel.BUFFERED)
    val events: Flow<AppSessionEvent> = _events.receiveAsFlow()

    private val busyTokenGen = AtomicLong(0L)
    @Volatile
    private var activeBusyToken: Long = 0L

    private var shareJob: Job? = null
    private var oauthJob: Job? = null
    private var autoDownloadJob: Job? = null
    private var inFlightOAuthUri: String? = null
    private var pendingShareSafCreate: Pair<PreparedPdfExport, String>? = null
    private var startupChecksLaunched = false

    init {
        viewModelScope.launch {
            cloudUploadManager.events.collect { event ->
                val msg = when (event) {
                    is CloudUploadEvent.Succeeded ->
                        "Đã tải lên ${event.provider.displayName}: ${event.remotePath}"
                    is CloudUploadEvent.Failed ->
                        "Lỗi tải lên ${event.provider.displayName}: ${event.message}"
                    is CloudUploadEvent.QueuedOffline ->
                        "Mất mạng — đã lưu hàng đợi chờ tải lên ${event.provider.displayName}"
                }
                _events.send(AppSessionEvent.ShowMessage(msg))
            }
        }
        runStartupChecksOnce()
    }

    private fun runStartupChecksOnce() {
        if (startupChecksLaunched) return
        startupChecksLaunched = true

        viewModelScope.launch(Dispatchers.IO) {
            incomingShareHandler.cleanupStaleSessions()
        }

        viewModelScope.launch {
            val settings = settingsDataStore.getSettings()
            if (!settings.hasCompletedOnboarding) {
                val vocabCount = vocabRepository.count()
                val documentCount = documentRepository.getDocumentCount()
                when (
                    val decision = OnboardingResolver.resolve(
                        hasCompletedOnboarding = settings.hasCompletedOnboarding,
                        vocabCount = vocabCount,
                        documentCount = documentCount
                    )
                ) {
                    OnboardingDecision.AlreadyCompleted -> Unit
                    is OnboardingDecision.AutoCompleteExistingUser -> {
                        settingsDataStore.completeOnboarding(decision.enableEnglishAddon)
                    }
                    OnboardingDecision.ShowOnboardingDialog -> {
                        _uiState.update { it.copy(showOnboardingDialog = true) }
                    }
                }
            }
        }

        viewModelScope.launch {
            val settings = settingsDataStore.getSettings()
            if (!settings.autoCheckUpdates) return@launch
            val now = System.currentTimeMillis()
            if (now - settings.lastUpdateCheckMs < SettingsDataStore.AUTO_UPDATE_CHECK_INTERVAL_MS) {
                return@launch
            }
            val result = appUpdateChecker.checkLatestRelease(
                currentVersion = BuildConfig.VERSION_NAME,
                supportedAbis = Build.SUPPORTED_ABIS.toList(),
                preferredEdition = BuildConfig.APP_EDITION
            )
            // Chỉ ghi nhận thời gian kiểm tra khi thành công (UpdateAvailable hoặc UpToDate).
            if (result is UpdateCheckResult.UpdateAvailable || result is UpdateCheckResult.UpToDate) {
                settingsDataStore.setLastUpdateCheckMs(System.currentTimeMillis())
            }
            if (result is UpdateCheckResult.UpdateAvailable &&
                result.info.versionTag != settings.skippedUpdateVersion
            ) {
                _uiState.update {
                    it.copy(
                        autoUpdateInfo = result.info,
                        autoDownloadState = UpdateDownloadState.Idle
                    )
                }
            }
        }
    }

    private fun beginBusy(message: String, cancellable: Boolean): Long {
        val token = busyTokenGen.incrementAndGet()
        activeBusyToken = token
        _uiState.update {
            it.copy(
                shareBusyMessage = message,
                shareBusyCancellable = cancellable
            )
        }
        return token
    }

    private fun updateBusy(token: Long, message: String) {
        if (activeBusyToken == token) {
            _uiState.update { it.copy(shareBusyMessage = message) }
        }
    }

    private fun endBusy(token: Long) {
        if (activeBusyToken == token) {
            _uiState.update {
                it.copy(
                    shareBusyMessage = null,
                    shareBusyCancellable = false
                )
            }
        }
    }

    fun handleIncomingShareIntent(intent: Intent) {
        shareJob?.cancel()
        val token = beginBusy("Đang nhận tệp chia sẻ...", cancellable = true)
        shareJob = viewModelScope.launch {
            try {
                val parsed = incomingShareHandler.handleIntent(
                    intent = intent,
                    onProgress = { msg -> updateBusy(token, msg) }
                )
                if (parsed != null) {
                    _uiState.update { it.copy(sharePayload = parsed) }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                _events.send(
                    AppSessionEvent.ShowMessage(err.message ?: "Không thể nhận nội dung chia sẻ.")
                )
            } finally {
                endBusy(token)
            }
        }
    }

    fun handleOAuthRedirect(rawUri: String) {
        if (rawUri.isBlank() || rawUri == inFlightOAuthUri) return
        inFlightOAuthUri = rawUri
        oauthJob?.cancel()
        val token = beginBusy("Đang hoàn tất liên kết tài khoản Cloud...", cancellable = false)
        oauthJob = viewModelScope.launch {
            try {
                val res = cloudConnectorRegistry.handleOAuthRedirect(rawUri)
                res.onSuccess { acc ->
                    _events.send(
                        AppSessionEvent.ShowMessage(
                            "Đã liên kết ${acc.provider.displayName} (${acc.accountLabel.ifBlank { acc.provider.shortLabel }})"
                        )
                    )
                }.onFailure { err ->
                    _events.send(
                        AppSessionEvent.ShowMessage(err.message ?: "Liên kết Cloud thất bại.")
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                _events.send(
                    AppSessionEvent.ShowMessage(err.message ?: "Liên kết Cloud thất bại.")
                )
            } finally {
                if (inFlightOAuthUri == rawUri) {
                    inFlightOAuthUri = null
                }
                endBusy(token)
            }
        }
    }

    fun cancelActiveShareOperation() {
        val job = shareJob ?: return
        shareJob = null
        job.cancel()
        _uiState.update {
            it.copy(
                shareBusyMessage = null,
                shareBusyCancellable = false
            )
        }
        _events.trySend(AppSessionEvent.ShowMessage("Đã hủy nhận tệp chia sẻ."))
    }

    fun rotateShareImage(target: SharedImageItem) {
        val payload = _uiState.value.sharePayload ?: return
        if (payload !is IncomingSharePayload.Images && payload !is IncomingSharePayload.Batch) return
        val token = beginBusy("Đang xoay ảnh...", cancellable = false)
        viewModelScope.launch {
            try {
                val rotated = incomingShareHandler.rotateSharedImage(target, clockwise = true)
                _uiState.update { current ->
                    when (val p = current.sharePayload) {
                        is IncomingSharePayload.Images -> current.copy(
                            sharePayload = p.copy(items = p.items.map { if (it.id == rotated.id) rotated else it })
                        )
                        is IncomingSharePayload.Batch -> current.copy(
                            sharePayload = p.copy(images = p.images.map { if (it.id == rotated.id) rotated else it })
                        )
                        else -> current
                    }
                }
            } finally {
                endBusy(token)
            }
        }
    }

    fun cropShareImage(
        target: SharedImageItem,
        quad: NormalizedQuad,
        rotationQuarterTurns: Int = 0
    ) {
        val payload = _uiState.value.sharePayload ?: return
        if (payload !is IncomingSharePayload.Images && payload !is IncomingSharePayload.Batch) return
        val token = beginBusy("Đang cắt 4 góc ảnh...", cancellable = false)
        viewModelScope.launch {
            try {
                incomingShareHandler.cropSharedImage(
                    item = target,
                    quad = quad,
                    rotationQuarterTurns = rotationQuarterTurns
                ).onSuccess { cropped ->
                    _uiState.update { current ->
                        when (val p = current.sharePayload) {
                            is IncomingSharePayload.Images -> current.copy(
                                sharePayload = p.copy(items = p.items.map { if (it.id == cropped.id) cropped else it })
                            )
                            is IncomingSharePayload.Batch -> current.copy(
                                sharePayload = p.copy(images = p.images.map { if (it.id == cropped.id) cropped else it })
                            )
                            else -> current
                        }
                    }
                }.onFailure { err ->
                    _events.send(
                        AppSessionEvent.ShowMessage(err.message ?: "Không thể cắt 4 góc ảnh chia sẻ.")
                    )
                }
            } finally {
                endBusy(token)
            }
        }
    }

    fun moveShareItem(from: Int, to: Int) {
        _uiState.update { current ->
            val p = current.sharePayload
            when {
                p is IncomingSharePayload.Images && from in p.items.indices && to in p.items.indices && from != to -> {
                    val mutable = p.items.toMutableList()
                    mutable.add(to, mutable.removeAt(from))
                    current.copy(sharePayload = p.copy(items = mutable))
                }
                p is IncomingSharePayload.Batch && from in p.images.indices && to in p.images.indices && from != to -> {
                    val mutable = p.images.toMutableList()
                    mutable.add(to, mutable.removeAt(from))
                    current.copy(sharePayload = p.copy(images = mutable))
                }
                else -> current
            }
        }
    }

    fun removeShareImageItem(itemId: String) {
        _uiState.update { current ->
            when (val p = current.sharePayload) {
                is IncomingSharePayload.Images -> if (p.items.size > 1) {
                    current.copy(sharePayload = p.copy(items = p.items.filterNot { it.id == itemId }))
                } else current
                is IncomingSharePayload.Batch -> {
                    val nextImages = p.images.filterNot { it.id == itemId }
                    if (nextImages.isEmpty() && p.pdfs.isEmpty()) current
                    else current.copy(sharePayload = p.copy(images = nextImages))
                }
                else -> current
            }
        }
    }

    fun removeSharePdfItem(pdfId: String) {
        _uiState.update { current ->
            val p = current.sharePayload
            if (p is IncomingSharePayload.Batch) {
                val nextPdfs = p.pdfs.filterNot { it.id == pdfId }
                if (nextPdfs.isEmpty() && p.images.isEmpty()) current
                else current.copy(sharePayload = p.copy(pdfs = nextPdfs))
            } else current
        }
    }

    fun confirmShareImagesNew(
        title: String,
        autoEnhance: Boolean,
        allowAutoTitle: Boolean = true
    ) {
        val payload = _uiState.value.sharePayload as? IncomingSharePayload.Images ?: return
        shareJob = viewModelScope.launch {
            val token = beginBusy("Đang tạo tài liệu từ ảnh chia sẻ...", cancellable = true)
            try {
                val settings = settingsDataStore.getSettings()
                val filter = if (autoEnhance) PageFilter.SHARP_TEXT else PageFilter.ORIGINAL
                val res = documentRepository.saveScannedDocument(
                    title = title,
                    pageStreamProviders = payload.items.map { item -> { item.file.inputStream() } },
                    initialFilter = filter,
                    autoDeskew = autoEnhance,
                    qualityPreset = settings.pdfQualityPreset,
                    onProgress = { cur, tot -> updateBusy(token, "Đang xử lý ảnh $cur/$tot...") }
                )
                withContext(Dispatchers.IO) {
                    incomingShareHandler.cleanupSession(payload.sessionId)
                }
                _uiState.update { it.copy(sharePayload = null) }
                res.onSuccess { doc ->
                    val named = applySmartNamingIfEnabled(
                        doc = doc,
                        settings = settings,
                        allowAutoTitle = allowAutoTitle,
                        busyToken = token
                    )
                    if (settings.autoOcrAfterImport) {
                        ocrRepository.enqueueBackgroundOcr(named.document.id, OcrMode.MLKIT_OFFLINE)
                    }
                    if (settings.promptSaveDestinationAfterScan) {
                        _uiState.update {
                            it.copy(
                                sharePostScanDraft = PostScanSaveDraft(
                                    document = named.document,
                                    suggestedTitles = named.suggestedTitles,
                                    suggestedFolder = named.suggestedFolder,
                                    autoTitled = named.autoTitled,
                                    initialQualityPreset = settings.pdfQualityPreset
                                )
                            )
                        }
                    } else {
                        val msg = if (named.autoTitled) {
                            "Đã tự đặt tên: \"${named.document.title}\""
                        } else {
                            "Đã lưu \"${named.document.title}\" (${named.document.pageCount} trang)"
                        }
                        _events.send(AppSessionEvent.ShowMessage(msg))
                        _events.send(
                            AppSessionEvent.NavigateToDocument(
                                documentId = named.document.id,
                                autoTitled = named.autoTitled
                            )
                        )
                    }
                }.onFailure { err ->
                    _events.send(
                        AppSessionEvent.ShowMessage(err.message ?: "Không thể lưu ảnh chia sẻ.")
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                endBusy(token)
            }
        }
    }

    fun confirmShareImagesAppend(documentId: String, autoEnhance: Boolean) {
        val payload = _uiState.value.sharePayload as? IncomingSharePayload.Images ?: return
        shareJob = viewModelScope.launch {
            val token = beginBusy("Đang thêm ảnh vào tài liệu...", cancellable = true)
            try {
                val settings = settingsDataStore.getSettings()
                val filter = if (autoEnhance) PageFilter.SHARP_TEXT else PageFilter.ORIGINAL
                val res = documentRepository.appendScannedPages(
                    documentId = documentId,
                    pageStreamProviders = payload.items.map { item -> { item.file.inputStream() } },
                    initialFilter = filter,
                    autoDeskew = autoEnhance,
                    qualityPreset = settings.pdfQualityPreset,
                    onProgress = { cur, tot -> updateBusy(token, "Đang thêm ảnh $cur/$tot...") }
                )
                withContext(Dispatchers.IO) {
                    incomingShareHandler.cleanupSession(payload.sessionId)
                }
                _uiState.update { it.copy(sharePayload = null) }
                res.onSuccess { pages ->
                    if (settings.autoOcrAfterImport) {
                        ocrRepository.enqueueBackgroundOcr(
                            documentId,
                            OcrMode.MLKIT_OFFLINE,
                            skipAlreadyDone = true
                        )
                    }
                    _events.send(
                        AppSessionEvent.ShowMessage(
                            "Đã thêm ${payload.items.size} trang (tổng ${pages.size} trang)"
                        )
                    )
                    _events.send(
                        AppSessionEvent.NavigateToDocument(
                            documentId = documentId,
                            initialPageIndex = (pages.size - payload.items.size).coerceAtLeast(0)
                        )
                    )
                }.onFailure { err ->
                    _events.send(
                        AppSessionEvent.ShowMessage(err.message ?: "Không thể thêm ảnh vào tài liệu.")
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                endBusy(token)
            }
        }
    }

    fun confirmSharePdf(title: String, allowAutoTitle: Boolean = false) {
        val payload = _uiState.value.sharePayload as? IncomingSharePayload.Pdf ?: return
        shareJob = viewModelScope.launch {
            val token = beginBusy("Đang nhập file PDF chia sẻ...", cancellable = true)
            val docId = documentRepository.newDocumentId()
            try {
                val settings = settingsDataStore.getSettings()
                val res = try {
                    val imported = pdfImportHelper.importPdf(
                        sourceUri = Uri.fromFile(payload.file),
                        documentId = docId,
                        documentDir = documentRepository.documentDirectory(docId),
                        maxRenderDimension = settings.pdfQualityPreset.maxBitmapDimension,
                        onProgress = { cur, tot -> updateBusy(token, "Đang chuyển trang PDF $cur/$tot...") }
                    ).copy(title = title)
                    documentRepository.saveImportedPdf(imported)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    Result.failure(err)
                }
                withContext(Dispatchers.IO) {
                    incomingShareHandler.cleanupSession(payload.sessionId)
                }
                _uiState.update { it.copy(sharePayload = null) }
                res.onSuccess { doc ->
                    val named = applySmartNamingIfEnabled(
                        doc = doc,
                        settings = settings,
                        allowAutoTitle = allowAutoTitle,
                        busyToken = token
                    )
                    if (settings.autoOcrAfterImport) {
                        ocrRepository.enqueueBackgroundOcr(named.document.id, OcrMode.MLKIT_OFFLINE)
                    }
                    if (settings.promptSaveDestinationAfterScan) {
                        _uiState.update {
                            it.copy(
                                sharePostScanDraft = PostScanSaveDraft(
                                    document = named.document,
                                    suggestedTitles = named.suggestedTitles,
                                    suggestedFolder = named.suggestedFolder,
                                    autoTitled = named.autoTitled,
                                    initialQualityPreset = settings.pdfQualityPreset
                                )
                            )
                        }
                    } else {
                        _events.send(
                            AppSessionEvent.ShowMessage(
                                "Đã nhập \"${named.document.title}\" (${named.document.pageCount} trang)"
                            )
                        )
                        _events.send(
                            AppSessionEvent.NavigateToDocument(
                                documentId = named.document.id,
                                autoTitled = named.autoTitled
                            )
                        )
                    }
                }.onFailure { err ->
                    withContext(Dispatchers.IO) {
                        documentRepository.documentDirectory(docId).deleteRecursively()
                    }
                    _events.send(
                        AppSessionEvent.ShowMessage(err.message ?: "Không thể nhập file PDF chia sẻ.")
                    )
                }
            } catch (ce: CancellationException) {
                withContext(Dispatchers.IO) {
                    documentRepository.documentDirectory(docId).deleteRecursively()
                }
                throw ce
            } finally {
                endBusy(token)
            }
        }
    }

    fun confirmShareBatch(imageTitle: String, autoEnhance: Boolean) {
        val payload = _uiState.value.sharePayload as? IncomingSharePayload.Batch ?: return
        shareJob = viewModelScope.launch {
            val token = beginBusy("Đang nhập các tệp chia sẻ...", cancellable = true)
            var lastOpenedDocId: String? = null
            var importedPdfCount = 0
            var failedCount = 0
            try {
                val settings = settingsDataStore.getSettings()
                payload.pdfs.forEachIndexed { idx, pdfItem: SharedPdfItem ->
                    updateBusy(token, "Đang nhập PDF ${idx + 1}/${payload.pdfs.size}: ${pdfItem.title}")
                    val docId = documentRepository.newDocumentId()
                    val res = try {
                        val imported = pdfImportHelper.importPdf(
                            sourceUri = Uri.fromFile(pdfItem.file),
                            documentId = docId,
                            documentDir = documentRepository.documentDirectory(docId),
                            maxRenderDimension = settings.pdfQualityPreset.maxBitmapDimension,
                            onProgress = { cur, tot ->
                                updateBusy(token, "PDF ${idx + 1}/${payload.pdfs.size} • trang $cur/$tot")
                            }
                        ).copy(title = pdfItem.title)
                        documentRepository.saveImportedPdf(imported)
                    } catch (ce: CancellationException) {
                        withContext(Dispatchers.IO) {
                            documentRepository.documentDirectory(docId).deleteRecursively()
                        }
                        throw ce
                    } catch (err: Throwable) {
                        withContext(Dispatchers.IO) {
                            documentRepository.documentDirectory(docId).deleteRecursively()
                        }
                        Result.failure(err)
                    }
                    res.onSuccess { doc ->
                        importedPdfCount++
                        lastOpenedDocId = doc.id
                        if (settings.autoOcrAfterImport) {
                            ocrRepository.enqueueBackgroundOcr(doc.id, OcrMode.MLKIT_OFFLINE)
                        }
                    }.onFailure {
                        failedCount++
                    }
                }

                var importedImageDoc: DocumentEntity? = null
                if (payload.images.isNotEmpty()) {
                    updateBusy(token, "Đang lưu ${payload.images.size} ảnh chia sẻ...")
                    val filter = if (autoEnhance) PageFilter.SHARP_TEXT else PageFilter.ORIGINAL
                    val imgRes = documentRepository.saveScannedDocument(
                        title = imageTitle,
                        pageStreamProviders = payload.images.map { item -> { item.file.inputStream() } },
                        initialFilter = filter,
                        autoDeskew = autoEnhance,
                        qualityPreset = settings.pdfQualityPreset,
                        onProgress = { cur, tot -> updateBusy(token, "Đang xử lý ảnh $cur/$tot...") }
                    )
                    imgRes.onSuccess { doc ->
                        val named = applySmartNamingIfEnabled(
                            doc = doc,
                            settings = settings,
                            allowAutoTitle = true,
                            busyToken = token
                        )
                        importedImageDoc = named.document
                        lastOpenedDocId = named.document.id
                        if (settings.autoOcrAfterImport) {
                            ocrRepository.enqueueBackgroundOcr(named.document.id, OcrMode.MLKIT_OFFLINE)
                        }
                    }.onFailure {
                        failedCount++
                    }
                }

                withContext(Dispatchers.IO) {
                    incomingShareHandler.cleanupSession(payload.sessionId)
                }
                _uiState.update { it.copy(sharePayload = null) }

                val parts = buildList {
                    if (importedPdfCount > 0) add("$importedPdfCount file PDF")
                    if (importedImageDoc != null) add("1 tài liệu ảnh (${importedImageDoc!!.pageCount} trang)")
                    if (failedCount > 0) add("$failedCount lỗi")
                }
                val summary = if (parts.isNotEmpty()) "Đã nhập: ${parts.joinToString(", ")}" else "Không nhập được tệp nào."
                _events.send(AppSessionEvent.ShowMessage(summary))
                lastOpenedDocId?.let { id ->
                    _events.send(AppSessionEvent.NavigateToDocument(documentId = id))
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                endBusy(token)
            }
        }
    }

    fun confirmShareTextLesson(title: String, content: String) {
        val payload = _uiState.value.sharePayload as? IncomingSharePayload.TextLesson ?: return
        shareJob = viewModelScope.launch {
            val token = beginBusy("Đang tạo bài học trong StudyHub...", cancellable = true)
            try {
                val res = englishTextLessonImporter.importFromText(
                    rawContent = content,
                    explicitTitle = title,
                    folderName = TextLessonPlanner.DEFAULT_ENGLISH_FOLDER,
                    onProgress = { cur, tot -> updateBusy(token, "Đang dựng trang bài học $cur/$tot...") }
                )
                withContext(Dispatchers.IO) {
                    incomingShareHandler.cleanupSession(payload.sessionId)
                }
                _uiState.update { it.copy(sharePayload = null) }
                res.onSuccess { doc ->
                    _events.send(
                        AppSessionEvent.ShowMessage(
                            "Đã tạo bài học \"${doc.title}\" (${doc.pageCount} trang) trong Học TA"
                        )
                    )
                    _events.send(
                        AppSessionEvent.NavigateToDocument(
                            documentId = doc.id,
                            openReader = true
                        )
                    )
                }.onFailure { err ->
                    _events.send(
                        AppSessionEvent.ShowMessage(err.message ?: "Không thể tạo bài học từ văn bản.")
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                endBusy(token)
            }
        }
    }

    fun dismissSharePayload() {
        val current = _uiState.value.sharePayload
        _uiState.update { it.copy(sharePayload = null) }
        val sessionId = when (current) {
            is IncomingSharePayload.Images -> current.sessionId
            is IncomingSharePayload.Pdf -> current.sessionId
            is IncomingSharePayload.Batch -> current.sessionId
            is IncomingSharePayload.TextLesson -> current.sessionId
            is IncomingSharePayload.Error, null -> ""
        }
        if (sessionId.isNotBlank()) {
            viewModelScope.launch(Dispatchers.IO) {
                incomingShareHandler.cleanupSession(sessionId)
            }
        }
    }

    fun confirmSharePostScanSave(request: PostScanSaveRequest) {
        _uiState.update { it.copy(sharePostScanDraft = null) }
        viewModelScope.launch {
            val token = beginBusy("Đang hoàn tất lưu tài liệu...", cancellable = false)
            try {
                val out = postScanSaveCoordinator.execute(request) { p -> updateBusy(token, p) }
                endBusy(token)
                out.onSuccess { outcome ->
                    _events.send(AppSessionEvent.ShowMessage(outcome.message))
                    when {
                        outcome.pendingSafCreate != null -> {
                            pendingShareSafCreate = outcome.pendingSafCreate to outcome.document.id
                            _events.send(
                                AppSessionEvent.LaunchSafCreate(
                                    prepared = outcome.pendingSafCreate,
                                    documentId = outcome.document.id
                                )
                            )
                        }
                        outcome.pendingShare != null -> {
                            _events.send(
                                AppSessionEvent.SharePdf(
                                    filePath = outcome.pendingShare.file.absolutePath,
                                    title = outcome.document.title,
                                    documentId = outcome.document.id
                                )
                            )
                        }
                        outcome.shouldOpenViewer -> {
                            _events.send(
                                AppSessionEvent.NavigateToDocument(
                                    documentId = outcome.document.id,
                                    autoTitled = request.autoTitled
                                )
                            )
                        }
                    }
                }.onFailure { err ->
                    _events.send(
                        AppSessionEvent.ShowMessage(err.message ?: "Không thể hoàn tất lưu tài liệu.")
                    )
                    _events.send(
                        AppSessionEvent.NavigateToDocument(
                            documentId = request.document.id,
                            autoTitled = request.autoTitled
                        )
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                endBusy(token)
            }
        }
    }

    fun dismissSharePostScanDraft() {
        val draft = _uiState.value.sharePostScanDraft ?: return
        _uiState.update { it.copy(sharePostScanDraft = null) }
        if (com.smartscan.reader.ui.common.FormatUtils.isBareScanDatePrefix(draft.document.title)) {
            val finalized = com.smartscan.reader.ui.common.FormatUtils.finalizeScanTitle(
                draft.document.title,
                draft.document.createdAt
            )
            viewModelScope.launch {
                documentRepository.renameDocument(draft.document.id, finalized)
                _events.send(
                    AppSessionEvent.NavigateToDocument(
                        documentId = draft.document.id,
                        autoTitled = draft.autoTitled
                    )
                )
            }
        } else {
            _events.trySend(
                AppSessionEvent.NavigateToDocument(
                    documentId = draft.document.id,
                    autoTitled = draft.autoTitled
                )
            )
        }
    }

    fun handleShareSafCreateResult(uri: Uri?) {
        val pending = pendingShareSafCreate ?: return
        pendingShareSafCreate = null
        if (uri != null) {
            viewModelScope.launch {
                val token = beginBusy("Đang lưu PDF ra thư mục đã chọn...", cancellable = false)
                try {
                    val res = safStorageConnector.writeFileToDocumentUri(uri, pending.first.file)
                    if (pending.first.isTemporary) {
                        withContext(Dispatchers.IO) { runCatching { pending.first.file.delete() } }
                    }
                    res.onSuccess {
                        _events.send(AppSessionEvent.ShowMessage("Đã lưu \"${pending.first.suggestedFileName}\""))
                    }.onFailure { err ->
                        _events.send(AppSessionEvent.ShowMessage(err.message ?: "Không thể ghi tệp PDF."))
                    }
                    _events.send(AppSessionEvent.NavigateToDocument(documentId = pending.second))
                } finally {
                    endBusy(token)
                }
            }
        } else {
            if (pending.first.isTemporary) {
                viewModelScope.launch(Dispatchers.IO) { runCatching { pending.first.file.delete() } }
            }
            _events.trySend(AppSessionEvent.NavigateToDocument(documentId = pending.second))
        }
    }

    fun handleShareSafTreeResult(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            safStorageConnector.takePersistableTreePermission(uri)
                .onSuccess { label ->
                    settingsDataStore.setSafDefaultFolder(uri.toString(), label)
                    _events.send(AppSessionEvent.ShowMessage("Đã đặt thư mục lưu mặc định: \"$label\""))
                }
                .onFailure { err ->
                    _events.send(AppSessionEvent.ShowMessage(err.message ?: "Không thể lưu quyền thư mục."))
                }
        }
    }

    fun completeOnboarding(enableEnglishAddon: Boolean) {
        _uiState.update { it.copy(showOnboardingDialog = false) }
        viewModelScope.launch {
            settingsDataStore.completeOnboarding(enableEnglishAddon)
        }
    }

    fun startAutoUpdateDownload() {
        val info = _uiState.value.autoUpdateInfo ?: return
        if (autoDownloadJob?.isActive == true) return
        autoDownloadJob = viewModelScope.launch {
            try {
                appUpdateDownloader.downloadApk(info.asset, info.versionTag).collect { st ->
                    _uiState.update { it.copy(autoDownloadState = st) }
                }
            } finally {
                autoDownloadJob = null
            }
        }
    }

    fun cancelAutoUpdateDownload() {
        val job = autoDownloadJob
        autoDownloadJob = null
        job?.cancel()
        _uiState.update { it.copy(autoDownloadState = UpdateDownloadState.Idle) }
        _events.trySend(AppSessionEvent.ShowMessage("Đã hủy tải bản cập nhật."))
    }

    fun dismissAutoUpdate() {
        if (_uiState.value.autoDownloadState is UpdateDownloadState.Downloading) return
        _uiState.update {
            it.copy(
                autoUpdateInfo = null,
                autoDownloadState = UpdateDownloadState.Idle
            )
        }
    }

    fun skipAutoUpdateVersion() {
        val tag = _uiState.value.autoUpdateInfo?.versionTag ?: return
        _uiState.update {
            it.copy(
                autoUpdateInfo = null,
                autoDownloadState = UpdateDownloadState.Idle
            )
        }
        viewModelScope.launch {
            settingsDataStore.setSkippedUpdateVersion(tag)
        }
    }

    fun postMessage(message: String) {
        _events.trySend(AppSessionEvent.ShowMessage(message))
    }

    fun hasBuildConfigCloudClientId(provider: CloudProviderType): Boolean {
        return cloudConnectorRegistry.hasBuildConfigClientId(provider)
    }

    fun startCloudOAuth(context: Context, provider: CloudProviderType, byokClientId: String) {
        if (_uiState.value.isCloudAuthBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(isCloudAuthBusy = true) }
            try {
                val res = cloudConnectorRegistry.beginOAuth(
                    provider = provider,
                    byokClientIdOverride = byokClientId.trim().takeIf { it.isNotEmpty() }
                )
                res.onSuccess { pkce ->
                    OAuthPkceHelper.openAuthorizationInBrowser(context, pkce.authorizationUrl)
                        .onSuccess {
                            _events.send(
                                AppSessionEvent.ShowMessage(
                                    "Đang mở đăng nhập ${provider.displayName}. Sau khi đồng ý sẽ tự nhớ phiên."
                                )
                            )
                        }
                        .onFailure { err ->
                            _events.send(
                                AppSessionEvent.ShowMessage(
                                    err.message ?: "Không mở được trình duyệt đăng nhập ${provider.displayName}."
                                )
                            )
                        }
                }.onFailure { err ->
                    _events.send(
                        AppSessionEvent.ShowMessage(
                            err.message ?: "Không thể khởi tạo đăng nhập ${provider.displayName}."
                        )
                    )
                }
            } finally {
                _uiState.update { it.copy(isCloudAuthBusy = false) }
            }
        }
    }

    fun saveWebDavAccount(
        serverUrl: String,
        username: String,
        rawPassword: String?,
        defaultFolder: String
    ) {
        if (_uiState.value.isCloudAuthBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(isCloudAuthBusy = true) }
            try {
                cloudConnectorRegistry.saveAndVerifyWebDavAccount(
                    serverUrl = serverUrl,
                    username = username,
                    rawPassword = rawPassword,
                    defaultFolderName = defaultFolder
                ).onSuccess { acc ->
                    _events.send(
                        AppSessionEvent.ShowMessage(
                            "Đã đăng nhập & nhớ phiên WebDAV (${acc.accountLabel}) → ${acc.displayFolderLabel}"
                        )
                    )
                }.onFailure { err ->
                    _events.send(
                        AppSessionEvent.ShowMessage(
                            err.message ?: "Không thể kết nối máy chủ WebDAV."
                        )
                    )
                }
            } finally {
                _uiState.update { it.copy(isCloudAuthBusy = false) }
            }
        }
    }

    private data class NamingOutcome(
        val document: DocumentEntity,
        val autoTitled: Boolean = false,
        val suggestedTitles: List<String> = emptyList(),
        val suggestedFolder: String = ""
    )

    private suspend fun applySmartNamingIfEnabled(
        doc: DocumentEntity,
        settings: AppSettings,
        allowAutoTitle: Boolean,
        busyToken: Long
    ): NamingOutcome {
        if (!allowAutoTitle || !settings.autoNameAfterScan || doc.coverImagePath.isBlank()) {
            return NamingOutcome(document = doc)
        }
        return try {
            updateBusy(busyToken, "Đang đọc tiêu đề trang 1...")
            val coverFile = File(doc.coverImagePath)
            val namingOptions = TitleNamingOptions(
                stripAccents = settings.namingStripAccents,
                preferDocumentDate = settings.namingPreferDocumentDate
            )
            val smartResult = smartTitleGenerator.generateTitleFromImage(
                firstPageFile = coverFile,
                timestampMillis = doc.createdAt,
                options = namingOptions
            )
            var finalDoc = doc
            var bestTitle = smartResult.title
            var hasUsefulTitle = smartResult.usedDetectedHeading
            var suggestedTitles: List<String> = emptyList()
            var suggestedFolder = ""
            var usedSmartTitle = false

            val namingService = aiDocumentNamingService
            if (namingService != null &&
                settings.namingUseAiWhenAvailable &&
                settings.hasAnyTextAiProvider
            ) {
                updateBusy(busyToken, "AI đang chuẩn hóa tên & tóm tắt...")
                namingService.suggestNaming(
                    pageText = smartResult.extractedText,
                    firstPageImage = coverFile,
                    timestampMillis = doc.createdAt,
                    fallbackDateYyMmDd = smartResult.detectedDateYyMmDd
                ).onSuccess { rec ->
                    bestTitle = rec.title
                    hasUsefulTitle = true
                    suggestedTitles = rec.alternativeTitles
                    suggestedFolder = rec.suggestedFolder
                    documentRepository.updateDocumentAiMetadata(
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
                documentRepository.updateDocumentAiMetadata(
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
                if (documentRepository.renameDocument(doc.id, bestTitle).isSuccess) {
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
            NamingOutcome(
                document = finalDoc,
                autoTitled = usedSmartTitle,
                suggestedTitles = suggestedTitles,
                suggestedFolder = suggestedFolder
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            NamingOutcome(document = doc)
        }
    }

    override fun onCleared() {
        shareJob?.cancel()
        oauthJob?.cancel()
        autoDownloadJob?.cancel()
        super.onCleared()
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return AppSessionViewModel(
                    settingsDataStore = container.settingsDataStore,
                    documentRepository = container.documentRepository,
                    ocrRepository = container.ocrRepository,
                    vocabRepository = container.vocabRepository,
                    incomingShareHandler = container.incomingShareHandler,
                    pdfImportHelper = container.pdfImportHelper,
                    smartTitleGenerator = container.smartTitleGenerator,
                    aiDocumentNamingService = container.aiDocumentNamingService,
                    englishTextLessonImporter = container.englishTextLessonImporter,
                    postScanSaveCoordinator = container.postScanSaveCoordinator,
                    safStorageConnector = container.safStorageConnector,
                    cloudConnectorRegistry = container.cloudConnectorRegistry,
                    cloudUploadManager = container.cloudUploadManager,
                    appUpdateChecker = container.appUpdateChecker,
                    appUpdateDownloader = container.appUpdateDownloader
                ) as T
            }
        }
    }
}
