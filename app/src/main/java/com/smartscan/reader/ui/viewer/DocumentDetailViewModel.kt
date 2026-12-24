package com.smartscan.reader.ui.viewer

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.ReaderTheme
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.OcrAlreadyRunningException
import com.smartscan.reader.data.repository.OcrProgress
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.data.repository.ParagraphWithSentences
import com.smartscan.reader.data.repository.TranslationRepository
import com.smartscan.reader.data.repository.VocabRepository
import com.smartscan.reader.domain.ai.AiServiceGateway
import com.smartscan.reader.domain.ai.AiTableExtractor
import com.smartscan.reader.domain.ai.AiVisionImagePreparer
import com.smartscan.reader.domain.ai.BusinessCardVcardBuilder
import com.smartscan.reader.domain.ai.ExtractedBusinessCard
import com.smartscan.reader.domain.ai.ExtractedTable
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.cloud.CloudUploadManager
import com.smartscan.reader.domain.cloud.SafStorageConnector
import com.smartscan.reader.domain.export.BilingualPdfExporter
import com.smartscan.reader.domain.export.ExportFileNameHelper
import com.smartscan.reader.domain.export.ExportFormat
import com.smartscan.reader.domain.export.ImageGalleryExporter
import com.smartscan.reader.domain.export.PlainTextExporter
import com.smartscan.reader.domain.export.SearchablePdfExporter
import com.smartscan.reader.domain.ocr.DocumentLanguage
import com.smartscan.reader.domain.ocr.DocumentLanguageDetector
import com.smartscan.reader.domain.scanner.BookSplitOptions
import com.smartscan.reader.domain.scanner.ImageAdjustments
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import com.smartscan.reader.domain.scanner.NormalizedQuad
import com.smartscan.reader.domain.scanner.PageAnnotation
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PdfExportOptions
import com.smartscan.reader.domain.scanner.PdfImportHelper
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import com.smartscan.reader.domain.scanner.ScanResultData
import com.smartscan.reader.domain.scanner.SignatureStore
import com.smartscan.reader.domain.scanner.StampPlacement
import com.smartscan.reader.ui.common.PostScanOutputFormat
import com.smartscan.reader.ui.common.PostScanSaveCoordinator
import com.smartscan.reader.ui.common.PreparedPdfExport
import com.smartscan.reader.domain.translate.SentenceExplanation
import com.smartscan.reader.domain.translate.VocabSuggestion
import com.smartscan.reader.domain.translate.WordLookupResult
import com.smartscan.reader.domain.tts.EnglishTtsManager
import com.smartscan.reader.domain.tts.OverlayInteractionMode
import com.smartscan.reader.domain.tts.ReadAlongController
import com.smartscan.reader.domain.tts.RepeatCount
import com.smartscan.reader.domain.tts.ShadowingPause
import com.smartscan.reader.domain.tts.TtsAccent
import com.smartscan.reader.domain.tts.TtsIssueType
import com.smartscan.reader.domain.tts.TtsPlaybackState
import com.smartscan.reader.domain.viewer.OverlayCoordinateCalculator
import com.smartscan.reader.domain.viewer.SentenceOverlayMapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SentenceSheetUiState(
    val sentence: SentenceEntity,
    val paragraphId: String,
    val paragraphText: String,
    val sentenceIndex: Int = 0,
    val totalSentences: Int = 0,
    val translatedText: String? = null,
    val translationProviderLabel: String? = null,
    val isTranslating: Boolean = false,
    val translationError: String? = null,
    val explanation: SentenceExplanation? = null,
    val isExplaining: Boolean = false,
    val explainError: String? = null,
    val selectedWord: String? = null,
    val wordLookup: WordLookupResult? = null,
    val isLookingUpWord: Boolean = false,
    val wordLookupError: String? = null
)

data class ReaderLearningState(
    val bilingualMode: Boolean = false,
    val translatingParagraphIds: Set<String> = emptySet(),
    val isTranslatingPage: Boolean = false,
    val sentenceSheet: SentenceSheetUiState? = null,
    val savedWordsLower: Set<String> = emptySet()
)

data class ReadAlongState(
    val activeParagraphId: String? = null,
    val lastSentenceId: String? = null,
    val autoNext: Boolean = true,
    val showTranslation: Boolean = true
)

data class ExtractedTableSheetState(
    val table: ExtractedTable,
    val providerLabel: String,
    val pageNumber: Int
)

data class ExtractedCardSheetState(
    val card: ExtractedBusinessCard,
    val providerLabel: String
)

data class DocumentDetailUiState(
    val document: DocumentEntity? = null,
    val pages: List<PageEntity> = emptyList(),
    val existingFolders: List<String> = emptyList(),
    val currentPageParagraphs: List<ParagraphWithSentences> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val isLoading: Boolean = true,
    val busyMessage: String? = null,
    val ocrProgress: OcrProgress? = null,
    val backgroundOcrProgress: OcrProgress? = null,
    val ttsState: TtsPlaybackState = TtsPlaybackState(),
    val learningState: ReaderLearningState = ReaderLearningState(),
    val overlayEnabled: Boolean = false,
    val overlayInteractionMode: OverlayInteractionMode = OverlayInteractionMode.DETAILS,
    val overlayParagraphId: String? = null,
    val readAlongState: ReadAlongState = ReadAlongState(),
    val ttsErrorDialogMessage: String? = null,
    val detectedLanguage: DocumentLanguage = DocumentLanguage.UNKNOWN,
    val isSummarizingDocument: Boolean = false,
    val summaryError: String? = null,
    val extractedTableSheet: ExtractedTableSheetState? = null,
    val extractedCardSheet: ExtractedCardSheetState? = null
)

sealed interface DocumentDetailEvent {
    data class ShowMessage(val message: String) : DocumentDetailEvent
    data class OpenDocument(val documentId: String) : DocumentDetailEvent
    data class JumpToPage(
        val pageIndex: Int,
        val cropPageIds: List<String> = emptyList()
    ) : DocumentDetailEvent
    data class ShareExportedFile(
        val filePath: String,
        val mimeType: String,
        val subject: String,
        val chooserTitle: String
    ) : DocumentDetailEvent
    data class LaunchSafCreateDocument(val prepared: PreparedPdfExport) : DocumentDetailEvent
    data object DocumentDeleted : DocumentDetailEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
class DocumentDetailViewModel(
    private val documentId: String,
    private val repository: DocumentRepository,
    private val ocrRepository: OcrRepository,
    private val translationRepository: TranslationRepository,
    private val vocabRepository: VocabRepository,
    private val ttsManager: EnglishTtsManager,
    private val settingsDataStore: SettingsDataStore,
    private val exportsDir: File,
    private val searchablePdfExporter: SearchablePdfExporter = SearchablePdfExporter(),
    private val bilingualPdfExporter: BilingualPdfExporter = BilingualPdfExporter(),
    private val imageGalleryExporter: ImageGalleryExporter? = null,
    private val safStorageConnector: SafStorageConnector? = null,
    private val cloudUploadManager: CloudUploadManager? = null,
    private val postScanSaveCoordinator: PostScanSaveCoordinator? = null,
    private val aiServiceGateway: AiServiceGateway? = null,
    private val pdfImportHelper: PdfImportHelper? = null,
    private val signatureStore: SignatureStore? = null,
    initialPageIndex: Int = 0
) : ViewModel() {

    private val busyMessage = MutableStateFlow<String?>(null)
    private val ocrProgress = MutableStateFlow<OcrProgress?>(null)
    private val selectedPageIndex = MutableStateFlow(initialPageIndex.coerceAtLeast(0))
    private val learningState = MutableStateFlow(ReaderLearningState())
    private val overlayEnabled = MutableStateFlow(false)
    private val overlayInteractionMode = MutableStateFlow(OverlayInteractionMode.DETAILS)
    private val overlayParagraphId = MutableStateFlow<String?>(null)
    private val readAlongState = MutableStateFlow(ReadAlongState())
    private val ttsErrorDialogMessage = MutableStateFlow<String?>(null)
    private val isSummarizingDocument = MutableStateFlow(false)
    private val summaryError = MutableStateFlow<String?>(null)
    private val extractedTableSheet = MutableStateFlow<ExtractedTableSheetState?>(null)
    private val extractedCardSheet = MutableStateFlow<ExtractedCardSheetState?>(null)
    private var readAlongManuallyStopped = false

    private var activeOcrJob: Job? = null
    private var activePageTranslateJob: Job? = null
    private var activeSentenceTranslateJob: Job? = null
    private var activeExplainJob: Job? = null
    private var activeWordLookupJob: Job? = null

    var pagePendingReplace: PageEntity? = null
    var pendingInsertIndex: Int? = null
    var pendingCropAfterInsert: Boolean = false
    var pendingSafCreate: PreparedPdfExport? = null

    private val _events = Channel<DocumentDetailEvent>(Channel.BUFFERED)
    val events: Flow<DocumentDetailEvent> = _events.receiveAsFlow()

    init {
        viewModelScope.launch {
            settingsDataStore.settingsFlow.collect { settings ->
                if (!settings.englishStudyAddonEnabled) {
                    if (overlayInteractionMode.value == OverlayInteractionMode.READ_ALONG) {
                        overlayInteractionMode.value = OverlayInteractionMode.DETAILS
                        readAlongManuallyStopped = true
                        ttsManager.stop()
                    }
                    if (ttsManager.state.value.shadowingRepeat != RepeatCount.ONCE) {
                        ttsManager.setShadowingRepeat(RepeatCount.ONCE)
                    }
                }
            }
        }
        viewModelScope.launch {
            vocabRepository.observeAll().collect { items ->
                val lowerSet = items.map { it.word.trim().lowercase() }.toSet()
                learningState.update { it.copy(savedWordsLower = lowerSet) }
            }
        }
        viewModelScope.launch {
            ttsManager.state.collect { tts ->
                if (!tts.activeSentenceId.isNullOrBlank() &&
                    tts.activeParagraphId != null &&
                    tts.activeParagraphId == readAlongState.value.activeParagraphId
                ) {
                    readAlongState.update { it.copy(lastSentenceId = tts.activeSentenceId) }
                }
                tts.voiceFallbackNotice?.let { notice ->
                    _events.send(DocumentDetailEvent.ShowMessage(notice))
                    ttsManager.consumeVoiceFallbackNotice()
                }
                val err = tts.errorMessage ?: return@collect
                if (tts.issueType == TtsIssueType.NO_ENGINE ||
                    tts.issueType == TtsIssueType.ENGINE_INIT_FAILED ||
                    tts.issueType == TtsIssueType.MISSING_ENGLISH_DATA
                ) {
                    ttsErrorDialogMessage.value = err
                } else {
                    _events.send(DocumentDetailEvent.ShowMessage(err))
                }
                ttsManager.consumeError()
            }
        }
        viewModelScope.launch {
            ttsManager.completedParagraphEvents.collect { completedParagraphId ->
                handleReadAlongParagraphCompleted(completedParagraphId)
            }
        }
    }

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

    private val overlayMetaFlow = combine(
        overlayEnabled,
        overlayInteractionMode,
        overlayParagraphId,
        readAlongState,
        ttsErrorDialogMessage
    ) { enabled, mode, pId, readAlong, ttsDialog ->
        Quint(enabled, mode, pId, readAlong, ttsDialog)
    }

    private val overlayStatusFlow = combine(
        busyMessage,
        ocrProgress,
        ttsManager.state,
        learningState,
        overlayMetaFlow
    ) { busy, progress, tts, learning, meta ->
        Quint(busy, progress, tts, learning, meta)
    }

    private val summaryUiFlow = combine(
        isSummarizingDocument,
        summaryError,
        extractedTableSheet,
        extractedCardSheet
    ) { busy, err, tableSheet, cardSheet ->
        AiExtraUiTuple(busy, err, tableSheet, cardSheet)
    }

    private data class AiExtraUiTuple(
        val isSummarizing: Boolean,
        val summaryError: String?,
        val tableSheet: ExtractedTableSheetState?,
        val cardSheet: ExtractedCardSheetState?
    )

    val uiState: StateFlow<DocumentDetailUiState> = combine(
        baseStateFlow,
        currentPageParagraphsFlow,
        overlayStatusFlow,
        ocrRepository.activeDocumentOcr,
        summaryUiFlow
    ) { base, paragraphs, status, activeOcrMap, summaryState ->
        val meta = status.fifth
        val bgProgress = activeOcrMap[documentId]?.takeIf { it.isBackground }
        val textSample = if (paragraphs.isNotEmpty()) {
            OcrRepository.buildPageText(paragraphs)
        } else {
            listOfNotNull(base.document?.title, base.document?.aiSummary).joinToString(" ")
        }
        val detectedLang = DocumentLanguageDetector.detect(textSample)
        base.copy(
            currentPageParagraphs = paragraphs,
            busyMessage = status.first,
            ocrProgress = status.second,
            backgroundOcrProgress = bgProgress,
            ttsState = status.third,
            learningState = status.fourth,
            overlayEnabled = meta.first,
            overlayInteractionMode = meta.second,
            overlayParagraphId = meta.third,
            readAlongState = meta.fourth,
            ttsErrorDialogMessage = meta.fifth,
            detectedLanguage = detectedLang,
            isSummarizingDocument = summaryState.isSummarizing,
            summaryError = summaryState.summaryError,
            extractedTableSheet = summaryState.tableSheet,
            extractedCardSheet = summaryState.cardSheet
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DocumentDetailUiState()
    )

    fun selectPage(index: Int) {
        if (index >= 0 && selectedPageIndex.value != index) {
            selectedPageIndex.value = index
            overlayParagraphId.value = null
            readAlongManuallyStopped = true
            readAlongState.update { it.copy(activeParagraphId = null, lastSentenceId = null) }
            dismissSentenceSheet()
            ttsManager.stop()
        }
    }

    fun toggleOverlayMode() {
        val currentEnabled = overlayEnabled.value
        if (currentEnabled) {
            overlayEnabled.value = false
            overlayParagraphId.value = null
            readAlongManuallyStopped = true
            ttsManager.stop()
            return
        }
        val paragraphs = uiState.value.currentPageParagraphs.map { it.paragraph }
        when {
            paragraphs.isEmpty() -> {
                notifyMessage("Trang này chưa có OCR. Hãy chạy OCR trước để bật chế độ Tương tác.")
            }
            !OverlayCoordinateCalculator.hasAnyValidBbox(paragraphs) -> {
                notifyMessage("Trang này chưa có tọa độ vùng chữ. Hãy chạy lại OCR Offline để dùng Overlay.")
            }
            else -> {
                overlayEnabled.value = true
            }
        }
    }

    fun setOverlayInteractionMode(mode: OverlayInteractionMode) {
        if (mode == OverlayInteractionMode.READ_ALONG && !uiState.value.settings.englishStudyAddonEnabled) {
            return
        }
        overlayInteractionMode.value = mode
        if (mode == OverlayInteractionMode.READ_ALONG) {
            overlayParagraphId.value = null
        }
    }

    fun handleOverlayParagraphTap(paragraphId: String) {
        if (overlayInteractionMode.value == OverlayInteractionMode.READ_ALONG) {
            val item = uiState.value.currentPageParagraphs.firstOrNull { it.paragraph.id == paragraphId }
                ?: return
            playReadAlongParagraph(item)
        } else {
            overlayParagraphId.value = paragraphId
        }
    }

    fun playReadAlongParagraph(item: ParagraphWithSentences) {
        readAlongManuallyStopped = false
        val firstSentenceId = item.sentences.firstOrNull { it.text.isNotBlank() }?.id
        readAlongState.update {
            it.copy(
                activeParagraphId = item.paragraph.id,
                lastSentenceId = firstSentenceId
            )
        }
        ttsManager.speakParagraph(
            paragraphId = item.paragraph.id,
            sentences = item.sentences,
            fallbackText = item.paragraph.text,
            rateOverride = uiState.value.settings.ttsSpeed
        )
        if (readAlongState.value.showTranslation && item.paragraph.translatedText.isNullOrBlank()) {
            translateParagraph(
                paragraphId = item.paragraph.id,
                text = item.paragraph.text,
                forceRefresh = false,
                switchToBilingual = false
            )
        }
    }

    fun toggleReadAlongPlayStop() {
        val paragraphs = uiState.value.currentPageParagraphs
        if (paragraphs.isEmpty()) return
        val currentId = readAlongState.value.activeParagraphId
        val tts = ttsManager.state.value
        if (tts.isSpeaking && currentId != null && tts.activeParagraphId == currentId) {
            readAlongManuallyStopped = true
            ttsManager.stop()
            return
        }
        val target = paragraphs.firstOrNull { it.paragraph.id == currentId }
            ?: paragraphs.firstOrNull { it.paragraph.text.isNotBlank() }
            ?: return
        playReadAlongParagraph(target)
    }

    fun readAlongNextParagraph() {
        val next = ReadAlongController.nextPlayableParagraph(
            paragraphs = uiState.value.currentPageParagraphs,
            currentParagraphId = readAlongState.value.activeParagraphId
        ) ?: return
        playReadAlongParagraph(next)
    }

    fun readAlongPreviousParagraph() {
        val prev = ReadAlongController.previousPlayableParagraph(
            paragraphs = uiState.value.currentPageParagraphs,
            currentParagraphId = readAlongState.value.activeParagraphId
        ) ?: return
        playReadAlongParagraph(prev)
    }

    fun toggleReadAlongAutoNext() {
        readAlongState.update { it.copy(autoNext = !it.autoNext) }
    }

    fun toggleReadAlongTranslation() {
        val nextShow = !readAlongState.value.showTranslation
        readAlongState.update { it.copy(showTranslation = nextShow) }
        if (nextShow) {
            val activeId = readAlongState.value.activeParagraphId ?: return
            val item = uiState.value.currentPageParagraphs.firstOrNull { it.paragraph.id == activeId }
                ?: return
            if (item.paragraph.translatedText.isNullOrBlank()) {
                translateParagraph(
                    paragraphId = item.paragraph.id,
                    text = item.paragraph.text,
                    forceRefresh = false,
                    switchToBilingual = false
                )
            }
        }
    }

    fun toggleReadAlongSpeed() {
        val nextSpeed = ReadAlongController.toggleReadAlongSpeed(uiState.value.settings.ttsSpeed)
        setTtsSpeed(nextSpeed)
    }

    fun openDetailsForReadAlongParagraph() {
        val targetId = readAlongState.value.activeParagraphId ?: return
        overlayParagraphId.value = targetId
    }

    private fun handleReadAlongParagraphCompleted(completedParagraphId: String) {
        val shouldAdvance = ReadAlongController.shouldAutoAdvance(
            autoNextEnabled = readAlongState.value.autoNext,
            isReadAlongActive = overlayEnabled.value &&
                overlayInteractionMode.value == OverlayInteractionMode.READ_ALONG,
            manuallyStopped = readAlongManuallyStopped,
            completedParagraphId = completedParagraphId,
            activeReadAlongParagraphId = readAlongState.value.activeParagraphId
        )
        if (!shouldAdvance) return
        val next = ReadAlongController.nextPlayableParagraph(
            paragraphs = uiState.value.currentPageParagraphs,
            currentParagraphId = completedParagraphId
        ) ?: return
        playReadAlongParagraph(next)
    }

    fun dismissTtsErrorDialog() {
        ttsErrorDialogMessage.value = null
    }

    fun selectTtsEngineFromDialog(enginePackage: String) {
        viewModelScope.launch {
            settingsDataStore.setPreferredTtsEngine(enginePackage)
            ttsManager.setPreferredEngine(enginePackage, forceReinit = true)
            ttsErrorDialogMessage.value = null
            notifyMessage("Đã đổi TTS Engine. Hãy thử nghe lại!")
        }
    }

    fun openOverlayParagraph(paragraphId: String) {
        overlayParagraphId.value = paragraphId
    }

    fun dismissOverlaySheet() {
        overlayParagraphId.value = null
    }

    fun openSentenceFromOverlay(
        sentence: SentenceEntity,
        paragraph: ParagraphWithSentences,
        autoExplain: Boolean
    ) {
        overlayParagraphId.value = null
        openSentenceSheet(sentence, paragraph)
        if (autoExplain && translationRepository.parseExplanationJson(sentence.explanationJson) == null) {
            explainSelectedSentence(forceRefresh = false)
        }
    }

    fun exportDocument(
        format: ExportFormat,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
        pdfExportOptions: PdfExportOptions = PdfExportOptions()
    ) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        val doc = uiState.value.document ?: return

        if (format == ExportFormat.ORIGINAL_PDF &&
            qualityPreset == PdfQualityPreset.HIGH &&
            pdfExportOptions.isDefaultLayout &&
            uiState.value.pages.isEmpty()
        ) {
            _events.trySend(
                DocumentDetailEvent.ShareExportedFile(
                    filePath = doc.pdfPath,
                    mimeType = format.mimeType,
                    subject = doc.title,
                    chooserTitle = "Chia sẻ PDF: ${doc.title}"
                )
            )
            return
        }

        viewModelScope.launch {
            busyMessage.value = when (format) {
                ExportFormat.SEARCHABLE_PDF -> "Đang tạo Searchable PDF (${qualityPreset.shortLabel})..."
                ExportFormat.BILINGUAL_PDF -> "Đang tạo PDF Song ngữ Anh – Việt..."
                ExportFormat.PLAIN_TEXT -> "Đang xuất file văn bản (.txt)..."
                ExportFormat.ORIGINAL_PDF -> when {
                    pdfExportOptions.hasPassword ->
                        "Đang mã hóa mật khẩu PDF AES-128 (${qualityPreset.shortLabel})..."
                    pdfExportOptions.hasWatermark ->
                        "Đang tạo PDF có Watermark (${qualityPreset.shortLabel})..."
                    else ->
                        "Đang tối ưu PDF (${qualityPreset.shortLabel})..."
                }
            }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    when (format) {
                        ExportFormat.ORIGINAL_PDF -> {
                            val suffix = buildString {
                                append("_").append(qualityPreset.name.lowercase())
                                if (pdfExportOptions.hasPassword) append("_locked")
                                else if (!pdfExportOptions.isDefaultLayout) append("_custom")
                            }
                            val fileName = ExportFileNameHelper.buildSafeFileName(
                                documentTitle = doc.title,
                                suffix = suffix,
                                extension = "pdf"
                            )
                            val outFile = File(exportsDir, fileName)
                            repository.exportCompressedPdf(
                                documentId = doc.id,
                                outputFile = outFile,
                                qualityPreset = qualityPreset,
                                options = pdfExportOptions
                            ).getOrElse {
                                if (!pdfExportOptions.isDefaultLayout) throw it
                                File(doc.pdfPath)
                            }
                        }
                        ExportFormat.SEARCHABLE_PDF -> {
                            val exportPages = ocrRepository.getDocumentExportPages(documentId)
                            require(exportPages.sumOf { it.paragraphs.size } > 0) {
                                "Tài liệu chưa có văn bản OCR. Hãy chạy OCR trước khi xuất ${format.displayName}."
                            }
                            searchablePdfExporter.export(
                                documentTitle = doc.title,
                                pages = exportPages,
                                outputDir = exportsDir,
                                qualityPreset = qualityPreset,
                                options = pdfExportOptions
                            ).getOrThrow()
                        }
                        ExportFormat.BILINGUAL_PDF -> {
                            val exportPages = ocrRepository.getDocumentExportPages(documentId)
                            require(exportPages.sumOf { it.paragraphs.size } > 0) {
                                "Tài liệu chưa có văn bản OCR. Hãy chạy OCR trước khi xuất ${format.displayName}."
                            }
                            bilingualPdfExporter.export(doc.title, exportPages, exportsDir).getOrThrow()
                        }
                        ExportFormat.PLAIN_TEXT -> {
                            val exportPages = ocrRepository.getDocumentExportPages(documentId)
                            require(exportPages.sumOf { it.paragraphs.size } > 0) {
                                "Tài liệu chưa có văn bản OCR. Hãy chạy OCR trước khi xuất ${format.displayName}."
                            }
                            PlainTextExporter.exportToFile(doc.title, exportPages, exportsDir).getOrThrow()
                        }
                    }
                }
            }
            busyMessage.value = null
            result.onSuccess { outFile ->
                _events.send(
                    DocumentDetailEvent.ShareExportedFile(
                        filePath = outFile.absolutePath,
                        mimeType = format.mimeType,
                        subject = "${doc.title} (${format.displayName})",
                        chooserTitle = "Chia sẻ ${format.displayName}"
                    )
                )
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        err.message ?: "Không thể xuất ${format.displayName}."
                    )
                )
            }
        }
    }

    fun savePageToGallery(page: PageEntity) {
        val exporter = imageGalleryExporter ?: run {
            notifyMessage("Bộ xuất Thư viện ảnh chưa sẵn sàng.")
            return
        }
        if (busyMessage.value != null || ocrProgress.value != null) return
        val docTitle = uiState.value.document?.title ?: "SmartScan"
        viewModelScope.launch {
            busyMessage.value = "Đang lưu trang ${page.pageIndex + 1} vào Thư viện ảnh..."
            val res = withContext(Dispatchers.IO) {
                exporter.savePagesToGallery(
                    imageFiles = listOf(File(page.imagePath)),
                    documentTitle = docTitle,
                    singlePageNumber = page.pageIndex + 1
                )
            }
            busyMessage.value = null
            res.onSuccess { saved ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        "Đã lưu trang ${page.pageIndex + 1} vào ${saved.displayFolder}"
                    )
                )
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(err.message ?: "Không thể lưu ảnh vào Thư viện.")
                )
            }
        }
    }

    fun saveAllPagesToGallery() {
        val exporter = imageGalleryExporter ?: run {
            notifyMessage("Bộ xuất Thư viện ảnh chưa sẵn sàng.")
            return
        }
        val pages = uiState.value.pages
        if (pages.isEmpty() || busyMessage.value != null || ocrProgress.value != null) return
        val docTitle = uiState.value.document?.title ?: "SmartScan"
        viewModelScope.launch {
            busyMessage.value = "Đang lưu ${pages.size} ảnh vào Thư viện..."
            val res = withContext(Dispatchers.IO) {
                exporter.savePagesToGallery(
                    imageFiles = pages.map { File(it.imagePath) },
                    documentTitle = docTitle,
                    onProgress = { cur, tot ->
                        busyMessage.value = "Đang lưu ảnh $cur/$tot vào Thư viện..."
                    }
                )
            }
            busyMessage.value = null
            res.onSuccess { saved ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        "Đã lưu ${saved.savedCount} ảnh vào ${saved.displayFolder}"
                    )
                )
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(err.message ?: "Không thể lưu các trang vào Thư viện.")
                )
            }
        }
    }

    fun exportLongImage(
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
        saveToGallery: Boolean = false
    ) {
        val exporter = imageGalleryExporter ?: ImageGalleryExporter()
        val pages = uiState.value.pages
        val doc = uiState.value.document ?: return
        if (pages.isEmpty() || busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang ghép Ảnh dài (${pages.size.coerceAtMost(15)} trang)..."
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (!exportsDir.exists()) exportsDir.mkdirs()
                    val fileName = ExportFileNameHelper.buildSafeFileName(
                        documentTitle = doc.title,
                        suffix = "_anh_dai",
                        extension = "jpg"
                    )
                    val outFile = File(exportsDir, fileName)
                    val built = exporter.buildLongImage(
                        imageFiles = pages.map { File(it.imagePath) },
                        outputFile = outFile,
                        qualityPreset = qualityPreset,
                        onProgress = { cur, tot ->
                            busyMessage.value = "Đang ghép Ảnh dài ($cur/$tot trang)..."
                        }
                    ).getOrThrow()

                    if (saveToGallery) {
                        val galleryExporter = requireNotNull(imageGalleryExporter) {
                            "Bộ lưu Thư viện ảnh chưa sẵn sàng."
                        }
                        galleryExporter.saveImageFileToGallery(
                            sourceFile = built.file,
                            displayBaseName = "${doc.title}_anh_dai",
                            asJpeg = true,
                            jpegQuality = 92
                        ).getOrThrow()
                        runCatching { built.file.delete() }
                    }
                    built
                }
            }
            busyMessage.value = null
            result.onSuccess { built ->
                val truncNote = if (built.truncatedPageCount > 0) {
                    " (giới hạn 15 trang đầu để tránh tràn bộ nhớ)"
                } else {
                    ""
                }
                if (saveToGallery) {
                    _events.send(
                        DocumentDetailEvent.ShowMessage(
                            "Đã lưu Ảnh dài (${built.pageCount} trang)$truncNote vào ${ImageGalleryExporter.GALLERY_RELATIVE_PATH}"
                        )
                    )
                } else {
                    if (built.truncatedPageCount > 0) {
                        _events.send(
                            DocumentDetailEvent.ShowMessage(
                                "Đã ghép ${built.pageCount} trang đầu thành Ảnh dài$truncNote"
                            )
                        )
                    }
                    _events.send(
                        DocumentDetailEvent.ShareExportedFile(
                            filePath = built.file.absolutePath,
                            mimeType = "image/jpeg",
                            subject = "${doc.title} (Ảnh dài)",
                            chooserTitle = "Chia sẻ Ảnh dài (Zalo / Tin nhắn)"
                        )
                    )
                }
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(err.message ?: "Không thể tạo Ảnh dài.")
                )
            }
        }
    }

    fun saveDocumentToDefaultSaf(
        qualityPreset: PdfQualityPreset,
        pdfExportOptions: PdfExportOptions = PdfExportOptions()
    ) {
        val doc = uiState.value.document ?: return
        val connector = safStorageConnector ?: return
        val coordinator = postScanSaveCoordinator ?: return
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang chuẩn bị & lưu vào thư mục máy..."
            val result = runCatching {
                val treeUri = settingsDataStore.getSettings().safDefaultTreeUri
                require(treeUri.isNotBlank()) {
                    "Chưa chọn thư mục mặc định. Hãy vào Cài đặt → Liên kết Cloud & Nơi lưu mặc định."
                }
                val prepared = coordinator.preparePdfFile(
                    doc = doc,
                    outputFormat = PostScanOutputFormat.ORIGINAL_PDF,
                    qualityPreset = qualityPreset,
                    onProgress = { msg -> busyMessage.value = msg },
                    pdfExportOptions = pdfExportOptions
                )
                val saved = connector.saveFileToTreeUri(
                    treeUriString = treeUri,
                    sourceFile = prepared.file,
                    desiredFileName = prepared.suggestedFileName
                ).getOrElse { err ->
                    if (prepared.isTemporary) runCatching { prepared.file.delete() }
                    throw err
                }
                if (prepared.isTemporary) runCatching { prepared.file.delete() }
                "Đã lưu \"${saved.fileName}\" vào \"${saved.folderLabel}\""
            }
            busyMessage.value = null
            result.onSuccess { _events.send(DocumentDetailEvent.ShowMessage(it)) }
                .onFailure { _events.send(DocumentDetailEvent.ShowMessage(it.message ?: "Không thể lưu vào thư mục máy.")) }
        }
    }

    fun prepareSafPickerExport(
        qualityPreset: PdfQualityPreset,
        pdfExportOptions: PdfExportOptions = PdfExportOptions()
    ) {
        val doc = uiState.value.document ?: return
        val coordinator = postScanSaveCoordinator ?: return
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang chuẩn bị tệp PDF..."
            val result = runCatching {
                coordinator.preparePdfFile(
                    doc = doc,
                    outputFormat = PostScanOutputFormat.ORIGINAL_PDF,
                    qualityPreset = qualityPreset,
                    onProgress = { msg -> busyMessage.value = msg },
                    pdfExportOptions = pdfExportOptions
                )
            }
            busyMessage.value = null
            result.onSuccess { prepared ->
                pendingSafCreate = prepared
                _events.send(DocumentDetailEvent.LaunchSafCreateDocument(prepared))
            }.onFailure { err ->
                _events.send(DocumentDetailEvent.ShowMessage(err.message ?: "Không thể chuẩn bị PDF."))
            }
        }
    }

    fun writePreparedPdfToSafUri(targetUri: android.net.Uri, prepared: PreparedPdfExport) {
        val connector = safStorageConnector ?: return
        viewModelScope.launch {
            busyMessage.value = "Đang lưu tệp PDF..."
            val res = connector.writeFileToDocumentUri(targetUri, prepared.file)
            if (prepared.isTemporary) runCatching { prepared.file.delete() }
            busyMessage.value = null
            res.onSuccess {
                _events.send(DocumentDetailEvent.ShowMessage("Đã lưu \"${prepared.suggestedFileName}\" thành công"))
            }.onFailure { err ->
                _events.send(DocumentDetailEvent.ShowMessage(err.message ?: "Không thể ghi tệp PDF."))
            }
        }
    }

    fun uploadDocumentToCloud(
        provider: CloudProviderType,
        qualityPreset: PdfQualityPreset,
        pdfExportOptions: PdfExportOptions = PdfExportOptions()
    ) {
        val doc = uiState.value.document ?: return
        val coordinator = postScanSaveCoordinator ?: return
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang chuẩn bị tải lên ${provider.displayName}..."
            val res = coordinator.uploadExistingOrCompressedToCloud(
                doc = doc,
                provider = provider,
                qualityPreset = qualityPreset,
                onProgress = { msg -> busyMessage.value = msg },
                pdfExportOptions = pdfExportOptions
            )
            busyMessage.value = null
            res.onSuccess { _events.send(DocumentDetailEvent.ShowMessage(it)) }
                .onFailure { _events.send(DocumentDetailEvent.ShowMessage(it.message ?: "Không thể tải lên Cloud.")) }
        }
    }

    fun setReaderFontSize(sizeSp: Float) {
        viewModelScope.launch {
            settingsDataStore.setReaderFontSizeSp(sizeSp)
        }
    }

    fun setReaderTheme(theme: ReaderTheme) {
        viewModelScope.launch {
            settingsDataStore.setReaderTheme(theme)
        }
    }

    fun toggleReaderTheme() {
        val next = if (uiState.value.settings.readerTheme == ReaderTheme.SEPIA) {
            ReaderTheme.DEFAULT
        } else {
            ReaderTheme.SEPIA
        }
        setReaderTheme(next)
    }

    fun toggleBilingualMode() {
        learningState.update { it.copy(bilingualMode = !it.bilingualMode) }
    }

    fun translateParagraph(
        paragraphId: String,
        text: String,
        forceRefresh: Boolean = false,
        switchToBilingual: Boolean = true
    ) {
        if (learningState.value.translatingParagraphIds.contains(paragraphId)) return
        learningState.update {
            it.copy(
                bilingualMode = if (switchToBilingual) true else it.bilingualMode,
                translatingParagraphIds = it.translatingParagraphIds + paragraphId
            )
        }
        viewModelScope.launch {
            try {
                translationRepository.translateParagraph(
                    paragraphId = paragraphId,
                    paragraphText = text,
                    forceRefresh = forceRefresh
                ).onFailure { err ->
                    _events.send(
                        DocumentDetailEvent.ShowMessage(err.message ?: "Không thể dịch khổ văn này.")
                    )
                }
            } finally {
                learningState.update {
                    it.copy(translatingParagraphIds = it.translatingParagraphIds - paragraphId)
                }
            }
        }
    }

    fun translateCurrentPage(forceRefresh: Boolean = false) {
        if (learningState.value.isTranslatingPage) return
        val paragraphs = uiState.value.currentPageParagraphs
        if (paragraphs.isEmpty()) return

        activePageTranslateJob?.cancel()
        learningState.update { it.copy(bilingualMode = true, isTranslatingPage = true) }
        activePageTranslateJob = viewModelScope.launch {
            try {
                translationRepository.translatePageParagraphs(
                    paragraphs = paragraphs,
                    skipAlreadyTranslated = !forceRefresh
                ).onSuccess { summary ->
                    val message = when {
                        summary.translatedCount == 0 && summary.failedCount == 0 ->
                            "Tất cả khổ văn trên trang này đã có bản dịch"
                        summary.failedCount > 0 ->
                            "Đã dịch ${summary.translatedCount} khổ (${summary.failedCount} khổ lỗi: ${summary.firstErrorMessage.orEmpty()})"
                        else ->
                            "Đã dịch xong ${summary.translatedCount} khổ trên trang này"
                    }
                    _events.send(DocumentDetailEvent.ShowMessage(message))
                }.onFailure { err ->
                    _events.send(
                        DocumentDetailEvent.ShowMessage(err.message ?: "Không thể dịch trang này.")
                    )
                }
            } catch (_: CancellationException) {
                // Hủy gọn
            } finally {
                learningState.update { it.copy(isTranslatingPage = false) }
            }
        }
    }

    fun openSentenceSheet(
        sentence: SentenceEntity,
        paragraph: ParagraphWithSentences,
        autoAnalyzeIfPossible: Boolean = true
    ) {
        activeSentenceTranslateJob?.cancel()
        activeExplainJob?.cancel()
        activeWordLookupJob?.cancel()

        val parsedExplanation = translationRepository.parseExplanationJson(sentence.explanationJson)
        val initialTranslation = sentence.translatedText?.takeIf { it.isNotBlank() }
            ?: parsedExplanation?.translation?.takeIf { it.isNotBlank() }
        val position = SentenceOverlayMapper.findSentencePosition(
            paragraphs = uiState.value.currentPageParagraphs,
            sentenceId = sentence.id
        )

        learningState.update {
            it.copy(
                sentenceSheet = SentenceSheetUiState(
                    sentence = sentence,
                    paragraphId = paragraph.paragraph.id,
                    paragraphText = paragraph.paragraph.text,
                    sentenceIndex = position?.first ?: 0,
                    totalSentences = position?.second ?: 0,
                    translatedText = initialTranslation,
                    translationProviderLabel = if (initialTranslation != null) "Đã lưu" else null,
                    isTranslating = initialTranslation == null,
                    explanation = parsedExplanation
                )
            )
        }

        if (initialTranslation == null) {
            translateSelectedSentence(forceRefresh = false)
        }
        val shouldAutoAnalyze = autoAnalyzeIfPossible &&
            parsedExplanation == null &&
            uiState.value.settings.hasAnyTextAiProvider &&
            uiState.value.detectedLanguage != DocumentLanguage.VI
        if (shouldAutoAnalyze) {
            explainSelectedSentence(forceRefresh = false)
        }
    }

    fun navigateSentenceSheet(delta: Int) {
        val currentId = learningState.value.sentenceSheet?.sentence?.id ?: return
        val next = SentenceOverlayMapper.findAdjacentSentence(
            paragraphs = uiState.value.currentPageParagraphs,
            currentSentenceId = currentId,
            delta = delta
        ) ?: return
        openSentenceSheet(next.first, next.second, autoAnalyzeIfPossible = true)
    }

    fun startReadCurrentPage() {
        val paragraphs = uiState.value.currentPageParagraphs
        val first = paragraphs.firstOrNull { it.paragraph.text.isNotBlank() } ?: return
        val allSentences = SentenceOverlayMapper.flattenSentences(paragraphs).map { it.first }
        ttsManager.speakParagraph(
            paragraphId = first.paragraph.id,
            sentences = allSentences,
            fallbackText = OcrRepository.buildPageText(paragraphs),
            rateOverride = uiState.value.settings.ttsSpeed
        )
    }

    fun dismissSentenceSheet() {
        activeSentenceTranslateJob?.cancel()
        activeExplainJob?.cancel()
        activeWordLookupJob?.cancel()
        val sheetSentenceId = learningState.value.sentenceSheet?.sentence?.id
        if (sheetSentenceId != null && ttsManager.state.value.activeSentenceId == sheetSentenceId) {
            ttsManager.stop()
        }
        learningState.update { it.copy(sentenceSheet = null) }
    }

    fun translateSelectedSentence(forceRefresh: Boolean = true) {
        val current = learningState.value.sentenceSheet ?: return
        activeSentenceTranslateJob?.cancel()
        learningState.update { state ->
            state.copy(
                sentenceSheet = state.sentenceSheet?.copy(
                    isTranslating = true,
                    translationError = null
                )
            )
        }
        activeSentenceTranslateJob = viewModelScope.launch {
            translationRepository.translateSentence(
                sentenceId = current.sentence.id,
                sentence = current.sentence.text,
                paragraphContext = current.paragraphText,
                forceRefresh = forceRefresh
            ).onSuccess { result ->
                learningState.update { state ->
                    val sheet = state.sentenceSheet
                    if (sheet?.sentence?.id != current.sentence.id) state
                    else state.copy(
                        sentenceSheet = sheet.copy(
                            translatedText = result.translatedText,
                            translationProviderLabel = result.providerLabel,
                            isTranslating = false,
                            translationError = null
                        )
                    )
                }
            }.onFailure { err ->
                learningState.update { state ->
                    val sheet = state.sentenceSheet
                    if (sheet?.sentence?.id != current.sentence.id) state
                    else state.copy(
                        sentenceSheet = sheet.copy(
                            isTranslating = false,
                            translationError = err.message ?: "Không thể dịch câu này."
                        )
                    )
                }
            }
        }
    }

    fun explainSelectedSentence(forceRefresh: Boolean = false) {
        val current = learningState.value.sentenceSheet ?: return
        if (current.isExplaining) return
        activeExplainJob?.cancel()
        learningState.update { state ->
            state.copy(
                sentenceSheet = state.sentenceSheet?.copy(
                    isExplaining = true,
                    explainError = null
                )
            )
        }
        activeExplainJob = viewModelScope.launch {
            translationRepository.explainSentence(
                sentenceId = current.sentence.id,
                sentence = current.sentence.text,
                paragraphContext = current.paragraphText,
                forceRefresh = forceRefresh
            ).onSuccess { explanation ->
                learningState.update { state ->
                    val sheet = state.sentenceSheet
                    if (sheet?.sentence?.id != current.sentence.id) state
                    else state.copy(
                        sentenceSheet = sheet.copy(
                            translatedText = sheet.translatedText
                                ?: explanation.translation.takeIf { it.isNotBlank() },
                            translationProviderLabel = sheet.translationProviderLabel ?: "Gemini AI",
                            explanation = explanation,
                            isExplaining = false,
                            explainError = null
                        )
                    )
                }
            }.onFailure { err ->
                learningState.update { state ->
                    val sheet = state.sentenceSheet
                    if (sheet?.sentence?.id != current.sentence.id) state
                    else state.copy(
                        sentenceSheet = sheet.copy(
                            isExplaining = false,
                            explainError = err.message ?: "Không thể phân tích câu này."
                        )
                    )
                }
            }
        }
    }

    fun lookupWordInSelectedSentence(rawWord: String) {
        val current = learningState.value.sentenceSheet ?: return
        val cleanWord = rawWord.trim().trim { !it.isLetterOrDigit() && it != '-' && it != '\'' }
        if (cleanWord.isEmpty()) return

        activeWordLookupJob?.cancel()
        learningState.update { state ->
            val sheet = state.sentenceSheet ?: return@update state
            state.copy(
                sentenceSheet = sheet.copy(
                    selectedWord = cleanWord,
                    wordLookup = null,
                    isLookingUpWord = true,
                    wordLookupError = null
                )
            )
        }
        activeWordLookupJob = viewModelScope.launch {
            translationRepository.lookupWordInContext(
                word = cleanWord,
                sentence = current.sentence.text
            ).onSuccess { result ->
                learningState.update { state ->
                    val sheet = state.sentenceSheet
                    if (sheet?.sentence?.id != current.sentence.id) state
                    else state.copy(
                        sentenceSheet = sheet.copy(
                            wordLookup = result,
                            isLookingUpWord = false,
                            wordLookupError = null
                        )
                    )
                }
            }.onFailure { err ->
                learningState.update { state ->
                    val sheet = state.sentenceSheet
                    if (sheet?.sentence?.id != current.sentence.id) state
                    else state.copy(
                        sentenceSheet = sheet.copy(
                            isLookingUpWord = false,
                            wordLookupError = err.message ?: "Không tra được từ \"$cleanWord\"."
                        )
                    )
                }
            }
        }
    }

    fun clearWordLookup() {
        activeWordLookupJob?.cancel()
        learningState.update { state ->
            state.copy(
                sentenceSheet = state.sentenceSheet?.copy(
                    selectedWord = null,
                    wordLookup = null,
                    isLookingUpWord = false,
                    wordLookupError = null
                )
            )
        }
    }

    fun saveVocabWord(
        word: String,
        meaning: String,
        ipa: String,
        contextSentence: String
    ) {
        viewModelScope.launch {
            vocabRepository.saveWord(
                word = word,
                meaning = meaning,
                ipa = ipa,
                contextSentence = contextSentence,
                documentId = documentId
            ).onSuccess { saved ->
                val addonUnlocked = ensureEnglishAddonEnabledForFlashcard()
                val suffix = if (addonUnlocked) " • Đã mở tab Học TA để ôn tập" else ""
                _events.send(DocumentDetailEvent.ShowMessage("Đã thêm \"${saved.word}\" vào Flashcard$suffix"))
            }.onFailure { err ->
                _events.send(DocumentDetailEvent.ShowMessage(err.message ?: "Không thể lưu từ vựng."))
            }
        }
    }

    fun saveAllSuggestedVocab(
        suggestions: List<VocabSuggestion>,
        contextSentence: String
    ) {
        val savedLower = learningState.value.savedWordsLower
        val unsaved = suggestions.filter { item ->
            item.word.isNotBlank() &&
                item.meaning.isNotBlank() &&
                !savedLower.contains(item.word.trim().lowercase())
        }
        if (unsaved.isEmpty()) {
            notifyMessage("Tất cả từ gợi ý trong câu này đã có trong Flashcard.")
            return
        }
        viewModelScope.launch {
            var added = 0
            unsaved.forEach { item ->
                val res = vocabRepository.saveWord(
                    word = item.word,
                    meaning = item.meaning,
                    ipa = item.ipa,
                    contextSentence = contextSentence,
                    documentId = documentId
                )
                if (res.isSuccess) added++
            }
            if (added > 0) {
                val addonUnlocked = ensureEnglishAddonEnabledForFlashcard()
                val suffix = if (addonUnlocked) " • Đã mở tab Học TA để ôn tập" else ""
                _events.send(DocumentDetailEvent.ShowMessage("Đã thêm $added từ mới vào Flashcard$suffix"))
            } else {
                _events.send(DocumentDetailEvent.ShowMessage("Không thể lưu danh sách từ mới vào Flashcard."))
            }
        }
    }

    private suspend fun ensureEnglishAddonEnabledForFlashcard(): Boolean {
        val current = settingsDataStore.getSettings()
        if (!current.englishStudyAddonEnabled) {
            settingsDataStore.setEnglishStudyAddonEnabled(true)
            return true
        }
        return false
    }

    fun speakSentence(sentence: SentenceEntity, paragraphId: String, slow: Boolean = false) {
        val currentTts = ttsManager.state.value
        if (!slow && currentTts.isSpeaking && currentTts.activeSentenceId == sentence.id &&
            currentTts.activeParagraphId == paragraphId
        ) {
            ttsManager.stop()
            return
        }
        val rate = if (slow) 0.75f else uiState.value.settings.ttsSpeed
        ttsManager.speakSentence(
            sentenceId = sentence.id,
            text = sentence.text,
            paragraphId = paragraphId,
            rateOverride = rate
        )
    }

    fun toggleSpeakParagraph(item: ParagraphWithSentences) {
        val currentTts = ttsManager.state.value
        if (currentTts.isSpeaking && currentTts.activeParagraphId == item.paragraph.id) {
            ttsManager.stop()
        } else {
            ttsManager.speakParagraph(
                paragraphId = item.paragraph.id,
                sentences = item.sentences,
                fallbackText = item.paragraph.text,
                rateOverride = uiState.value.settings.ttsSpeed
            )
        }
    }

    fun speakWord(word: String) {
        ttsManager.speakText(text = word, rateOverride = uiState.value.settings.ttsSpeed)
    }

    fun stopTts() {
        readAlongManuallyStopped = true
        ttsManager.stop()
    }

    fun setTtsAccent(accent: TtsAccent) {
        viewModelScope.launch {
            settingsDataStore.setTtsAccent(accent)
        }
    }

    fun setTtsSpeed(speed: Float) {
        viewModelScope.launch {
            settingsDataStore.setTtsSpeed(speed)
        }
    }

    fun setShadowingRepeat(repeatCount: RepeatCount) {
        ttsManager.setShadowingRepeat(repeatCount)
    }

    fun setShadowingPause(pause: ShadowingPause) {
        ttsManager.setShadowingPause(pause)
    }

    fun cycleShadowingRepeat() {
        val next = com.smartscan.reader.domain.tts.ShadowingController.cycleRepeat(
            ttsManager.state.value.shadowingRepeat
        )
        ttsManager.setShadowingRepeat(next)
    }

    fun runOcrForPage(page: PageEntity, mode: OcrMode) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        if (ocrRepository.isPageOcrRunning(page.id)) {
            notifyMessage("Trang ${page.pageIndex + 1} đang được OCR nền, vui lòng đợi.")
            return
        }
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
                        _events.send(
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
                        val msg = if (err is OcrAlreadyRunningException) {
                            err.message ?: "Trang này đang được OCR."
                        } else {
                            err.message ?: "Không thể nhận dạng chữ trên trang này."
                        }
                        _events.send(DocumentDetailEvent.ShowMessage(msg))
                    }
            } catch (_: CancellationException) {
                _events.trySend(DocumentDetailEvent.ShowMessage("Đã hủy OCR"))
            } finally {
                ocrProgress.value = null
                activeOcrJob = null
            }
        }
    }

    fun runOcrForAllPages(mode: OcrMode) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        if (ocrRepository.isDocumentOcrRunning(documentId)) {
            notifyMessage("Tài liệu đang được OCR nền, vui lòng đợi hoặc hủy OCR nền trước.")
            return
        }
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
                    _events.send(DocumentDetailEvent.ShowMessage(msg))
                }.onFailure { err ->
                    val msg = if (err is OcrAlreadyRunningException) {
                        err.message ?: "Tài liệu đang được OCR."
                    } else {
                        err.message ?: "Không thể OCR tài liệu."
                    }
                    _events.send(DocumentDetailEvent.ShowMessage(msg))
                }
            } catch (_: CancellationException) {
                _events.trySend(DocumentDetailEvent.ShowMessage("Đã hủy OCR tài liệu"))
            } finally {
                ocrProgress.value = null
                activeOcrJob = null
            }
        }
    }

    fun cancelActiveOcr() {
        activeOcrJob?.cancel()
    }

    fun cancelBackgroundOcr() {
        ocrRepository.cancelBackgroundOcr(documentId)
        notifyMessage("Đã hủy OCR nền")
    }

    fun updateParagraphText(paragraphId: String, newText: String) {
        viewModelScope.launch {
            ocrRepository.updateParagraphText(paragraphId, newText)
                .onSuccess { updated ->
                    _events.send(
                        DocumentDetailEvent.ShowMessage(
                            "Đã lưu chỉnh sửa (${updated.sentences.size} câu)"
                        )
                    )
                }
                .onFailure { err ->
                    _events.send(
                        DocumentDetailEvent.ShowMessage(
                            err.message ?: "Không thể lưu nội dung khổ văn."
                        )
                    )
                }
        }
    }

    fun applyManualAdjustments(page: PageEntity, adjustments: ImageAdjustments) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        val clamped = adjustments.clamped()
        if (clamped.isNeutral && page.adjustmentsJson.isBlank()) return
        viewModelScope.launch {
            busyMessage.value = "Đang áp dụng tinh chỉnh ảnh trang ${page.pageIndex + 1}..."
            val preset = settingsDataStore.getSettings().pdfQualityPreset
            repository.applyManualAdjustments(
                documentId = documentId,
                pageId = page.id,
                adjustments = clamped,
                qualityPreset = preset
            ).onSuccess {
                val msg = if (clamped.isNeutral) {
                    "Đã đặt lại độ sáng/nét trang ${page.pageIndex + 1} về mặc định"
                } else {
                    "Đã áp dụng chỉnh sáng/nét cho trang ${page.pageIndex + 1} (không làm mất chữ ký/chú thích)"
                }
                _events.send(DocumentDetailEvent.ShowMessage(msg))
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        "Không thể áp dụng tinh chỉnh ảnh: ${err.message ?: "Không rõ"}"
                    )
                )
            }
            busyMessage.value = null
        }
    }

    fun applyFilter(page: PageEntity, filter: PageFilter, reanalyzeQuality: Boolean = false) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        if (!reanalyzeQuality && page.filterType == filter.name) return
        viewModelScope.launch {
            busyMessage.value = "Đang áp dụng bộ lọc ${filter.shortLabel}..."
            val preset = settingsDataStore.getSettings().pdfQualityPreset
            repository.applyPageFilter(
                pageId = page.id,
                filter = filter,
                rebuildPdfNow = true,
                reanalyzeQuality = reanalyzeQuality,
                qualityPreset = preset
            ).onSuccess { updated ->
                if (reanalyzeQuality && updated.qualityScore >= 0) {
                    _events.send(
                        DocumentDetailEvent.ShowMessage(
                            "Đã làm nét trang ${updated.pageIndex + 1} (Điểm nét: ${updated.qualityScore}/100)"
                        )
                    )
                }
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage("Lỗi áp dụng bộ lọc: ${err.message ?: "Không rõ"}")
                )
            }
            busyMessage.value = null
        }
    }

    fun clearSummaryError() {
        summaryError.value = null
    }

    fun dismissExtractedTableSheet() {
        extractedTableSheet.value = null
    }

    fun dismissExtractedCardSheet() {
        extractedCardSheet.value = null
    }

    fun extractTableFromPage(page: PageEntity) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        val gateway = aiServiceGateway ?: run {
            notifyMessage("Dịch vụ AI chưa sẵn sàng.")
            return
        }
        if (!uiState.value.settings.hasAnyVisionAiProvider) {
            notifyMessage("Chưa cấu hình AI Vision. Hãy vào Cài đặt → Đa AI Provider để thêm API Key (Gemini / OpenRouter / OpenAI / Claude / Groq / Mistral).")
            return
        }
        viewModelScope.launch {
            busyMessage.value = "AI đang trích xuất bảng biểu trang ${page.pageIndex + 1}..."
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val jpegBytes = AiVisionImagePreparer.encodeFileToJpegBytes(File(page.imagePath))
                    gateway.extractTableFromImage(jpegBytes).getOrThrow()
                }
            }
            busyMessage.value = null
            result.onSuccess { res ->
                val fallbackNote = if (res.usedFallback) " (dự phòng)" else ""
                extractedTableSheet.value = ExtractedTableSheetState(
                    table = res.value,
                    providerLabel = "${res.providerName}$fallbackNote",
                    pageNumber = page.pageIndex + 1
                )
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        err.message ?: "Không thể trích xuất bảng biểu từ trang này."
                    )
                )
            }
        }
    }

    fun exportAndShareTableCsv(table: ExtractedTable) {
        if (busyMessage.value != null) return
        val docTitle = uiState.value.document?.title ?: "Bang_du_lieu"
        viewModelScope.launch {
            busyMessage.value = "Đang xuất file Excel (.csv)..."
            val res = withContext(Dispatchers.IO) {
                AiTableExtractor.exportToCsvFile(
                    table = table,
                    outputDir = exportsDir,
                    suggestedBaseName = table.title.ifBlank { docTitle }
                )
            }
            busyMessage.value = null
            res.onSuccess { file ->
                extractedTableSheet.value = null
                _events.send(
                    DocumentDetailEvent.ShareExportedFile(
                        filePath = file.absolutePath,
                        mimeType = "text/csv",
                        subject = "${docTitle} (Bảng CSV)",
                        chooserTitle = "Chia sẻ / Mở bằng Excel hoặc Google Sheets"
                    )
                )
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(err.message ?: "Không thể xuất file CSV.")
                )
            }
        }
    }

    fun extractBusinessCardFromPage(page: PageEntity) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        val gateway = aiServiceGateway ?: run {
            notifyMessage("Dịch vụ AI chưa sẵn sàng.")
            return
        }
        if (!uiState.value.settings.hasAnyVisionAiProvider) {
            notifyMessage("Chưa cấu hình AI Vision. Hãy vào Cài đặt → Đa AI Provider để thêm API Key (Gemini / OpenRouter / OpenAI / Claude / Groq / Mistral).")
            return
        }
        viewModelScope.launch {
            busyMessage.value = "AI đang đọc thông tin danh thiếp trang ${page.pageIndex + 1}..."
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val jpegBytes = AiVisionImagePreparer.encodeFileToJpegBytes(File(page.imagePath))
                    gateway.extractBusinessCardFromImage(jpegBytes).getOrThrow()
                }
            }
            busyMessage.value = null
            result.onSuccess { res ->
                val fallbackNote = if (res.usedFallback) " (dự phòng)" else ""
                extractedCardSheet.value = ExtractedCardSheetState(
                    card = res.value,
                    providerLabel = "${res.providerName}$fallbackNote"
                )
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        err.message ?: "Không nhận diện được thông tin danh thiếp trên trang này."
                    )
                )
            }
        }
    }

    fun shareBusinessCardVcf(card: ExtractedBusinessCard) {
        if (busyMessage.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang tạo tệp danh bạ (.vcf)..."
            val res = withContext(Dispatchers.IO) {
                BusinessCardVcardBuilder.exportToVcfFile(
                    card = card,
                    outputDir = exportsDir,
                    suggestedBaseName = card.fullName.ifBlank { card.organization }
                )
            }
            busyMessage.value = null
            res.onSuccess { file ->
                extractedCardSheet.value = null
                _events.send(
                    DocumentDetailEvent.ShareExportedFile(
                        filePath = file.absolutePath,
                        mimeType = "text/x-vcard",
                        subject = card.fullName.ifBlank { "Danh thiếp" },
                        chooserTitle = "Chia sẻ Danh thiếp (.vcf)"
                    )
                )
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(err.message ?: "Không thể xuất tệp .vcf.")
                )
            }
        }
    }

    fun summarizeDocumentWithAi() {
        if (isSummarizingDocument.value) return
        val doc = uiState.value.document ?: return
        val gateway = aiServiceGateway ?: run {
            summaryError.value = "Dịch vụ AI chưa sẵn sàng."
            return
        }
        if (!uiState.value.settings.hasAnyTextAiProvider) {
            val msg = "Chưa cấu hình AI Provider hỗ trợ tóm tắt. Hãy vào Cài đặt để thêm API Key (Gemini / OpenRouter / Groq / OpenAI...)."
            summaryError.value = msg
            notifyMessage(msg)
            return
        }
        isSummarizingDocument.value = true
        summaryError.value = null
        viewModelScope.launch {
            try {
                val fullDocText = withContext(Dispatchers.IO) {
                    val exportPages = ocrRepository.getDocumentExportPages(documentId)
                    exportPages.mapNotNull { page ->
                        OcrRepository.buildPageText(page.paragraphs)
                            .takeIf { it.isNotBlank() }
                            ?.let { text -> "[Trang ${page.page.pageIndex + 1}]\n$text" }
                    }.joinToString("\n\n")
                }.ifBlank {
                    OcrRepository.buildPageText(uiState.value.currentPageParagraphs)
                }

                if (fullDocText.isBlank()) {
                    val msg = "Tài liệu chưa có văn bản OCR. Hãy chạy OCR trước khi tóm tắt bằng AI."
                    summaryError.value = msg
                    _events.send(DocumentDetailEvent.ShowMessage(msg))
                    return@launch
                }

                val lang = DocumentLanguageDetector.detect(fullDocText)
                gateway.summarizeDocument(
                    documentText = fullDocText,
                    languageCode = lang.code,
                    title = doc.title
                ).onSuccess { res ->
                    repository.updateDocumentAiMetadata(
                        documentId = doc.id,
                        docCategory = doc.docCategory,
                        aiSummary = res.value
                    )
                    val fallbackNote = if (res.usedFallback) " (qua dự phòng)" else ""
                    _events.send(
                        DocumentDetailEvent.ShowMessage(
                            "Đã tóm tắt tài liệu bằng ${res.providerName}$fallbackNote"
                        )
                    )
                }.onFailure { err ->
                    val msg = err.message ?: "Không thể tóm tắt tài liệu bằng AI."
                    summaryError.value = msg
                    _events.send(DocumentDetailEvent.ShowMessage(msg))
                }
            } finally {
                isSummarizingDocument.value = false
            }
        }
    }

    fun autoSharpenPages(targets: List<PageEntity>) {
        if (targets.isEmpty() || busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang tự làm nét ${targets.size} trang..."
            val preset = settingsDataStore.getSettings().pdfQualityPreset
            val res = repository.applyFilterToPages(
                documentId = documentId,
                pageIds = targets.map { it.id }.toSet(),
                filter = PageFilter.SHARP_TEXT,
                reanalyzeQuality = true,
                qualityPreset = preset,
                onProgress = { cur, total ->
                    busyMessage.value = "Đang làm nét trang $cur/$total..."
                }
            )
            busyMessage.value = null
            res.onSuccess { improved ->
                _events.send(DocumentDetailEvent.ShowMessage("Đã tự làm nét $improved/${targets.size} trang"))
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage("Lỗi làm nét trang: ${err.message ?: "Không rõ"}")
                )
            }
        }
    }

    fun replacePage(
        contentResolver: ContentResolver,
        page: PageEntity,
        scanResult: ScanResultData
    ) {
        val newUri = scanResult.pageUris.firstOrNull() ?: return
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang thay thế trang ${page.pageIndex + 1}..."
            val settings = settingsDataStore.getSettings()
            val targetFilter = if (settings.autoEnhanceTextOnImport) {
                PageFilter.SHARP_TEXT
            } else {
                PageFilter.fromName(page.filterType)
            }
            repository.replacePage(
                documentId = documentId,
                pageId = page.id,
                newImageStreamProvider = { contentResolver.openInputStream(newUri) },
                filterOverride = targetFilter,
                autoDeskew = settings.autoEnhanceTextOnImport,
                qualityPreset = settings.pdfQualityPreset
            ).onSuccess { updated ->
                ocrRepository.clearPageOcr(page.id)
                val autoOcrEnabled = settings.autoOcrAfterImport
                val startedAutoOcr = if (autoOcrEnabled) {
                    ocrRepository.enqueueBackgroundOcr(documentId, OcrMode.MLKIT_OFFLINE, skipAlreadyDone = true)
                } else {
                    false
                }
                val qualityNote = if (updated.qualityScore >= 0) " • Điểm nét: ${updated.qualityScore}/100" else ""
                val ocrNote = if (startedAutoOcr) " • Đang OCR nền..." else ""
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        "Đã thay thế trang ${updated.pageIndex + 1}$qualityNote$ocrNote"
                    )
                )
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        "Không thể thay thế trang: ${err.message ?: "Không rõ"}"
                    )
                )
            }
            busyMessage.value = null
        }
    }

    fun applyFilterToAll(filter: PageFilter) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang áp dụng ${filter.shortLabel} cho các trang..."
            val preset = settingsDataStore.getSettings().pdfQualityPreset
            repository.applyFilterToAllPages(documentId, filter, qualityPreset = preset) { current, total ->
                busyMessage.value = "Đang xử lý trang $current/$total..."
            }.onSuccess {
                _events.send(
                    DocumentDetailEvent.ShowMessage("Đã áp dụng \"${filter.shortLabel}\" cho tất cả trang")
                )
            }.onFailure { err ->
                _events.send(DocumentDetailEvent.ShowMessage("Lỗi xử lý hàng loạt: ${err.message ?: "Không rõ"}"))
            }
            busyMessage.value = null
        }
    }

    fun rotatePage(page: PageEntity, clockwise: Boolean = true) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang xoay trang ${page.pageIndex + 1}..."
            val preset = settingsDataStore.getSettings().pdfQualityPreset
            repository.rotatePage(
                pageId = page.id,
                clockwise = clockwise,
                rebuildPdfNow = true,
                qualityPreset = preset
            )
                .onSuccess {
                    // Xóa OCR cũ để tránh tọa độ bounding box & Overlay bị lệch sau khi xoay 90°.
                    val hadOcr = page.ocrStatus == OcrStatus.DONE ||
                        ocrRepository.getPageParagraphs(page.id).isNotEmpty()
                    if (hadOcr) {
                        ocrRepository.clearPageOcr(page.id)
                    }
                    if (selectedPageIndex.value == page.pageIndex) {
                        overlayParagraphId.value = null
                        overlayEnabled.value = false
                        readAlongManuallyStopped = true
                        readAlongState.update { it.copy(activeParagraphId = null, lastSentenceId = null) }
                        dismissSentenceSheet()
                        ttsManager.stop()
                    }
                    if (hadOcr) {
                        _events.send(
                            DocumentDetailEvent.ShowMessage(
                                "Đã xoay trang ${page.pageIndex + 1} (đã xóa OCR cũ để tránh lệch vùng chữ)"
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _events.send(
                        DocumentDetailEvent.ShowMessage("Không thể xoay trang: ${err.message ?: "Không rõ"}")
                    )
                }
            busyMessage.value = null
        }
    }

    fun cropPagePerspective(
        page: PageEntity,
        quad: NormalizedQuad,
        rotationQuarterTurns: Int = 0
    ) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang cắt 4 góc phối cảnh trang ${page.pageIndex + 1}..."
            val settings = settingsDataStore.getSettings()
            repository.cropPagePerspective(
                documentId = documentId,
                pageId = page.id,
                quad = quad,
                rotationQuarterTurns = rotationQuarterTurns,
                qualityPreset = settings.pdfQualityPreset
            ).onSuccess {
                // Xóa OCR cũ để tránh tọa độ bounding box & Overlay bị lệch sau khi nắn phối cảnh.
                val hadOcr = page.ocrStatus == OcrStatus.DONE ||
                    ocrRepository.getPageParagraphs(page.id).isNotEmpty()
                if (hadOcr) {
                    ocrRepository.clearPageOcr(page.id)
                }
                if (selectedPageIndex.value == page.pageIndex) {
                    overlayParagraphId.value = null
                    overlayEnabled.value = false
                    readAlongManuallyStopped = true
                    readAlongState.update { it.copy(activeParagraphId = null, lastSentenceId = null) }
                    dismissSentenceSheet()
                    ttsManager.stop()
                }
                val ocrNote = if (hadOcr) " (đã xóa OCR cũ để tránh lệch vùng chữ)" else ""
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        "Đã cắt 4 góc trang ${page.pageIndex + 1} và cập nhật PDF$ocrNote"
                    )
                )
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        "Không thể cắt 4 góc trang: ${err.message ?: "Không rõ"}"
                    )
                )
            }
            busyMessage.value = null
        }
    }

    fun splitPageIntoTwo(
        page: PageEntity,
        options: BookSplitOptions
    ) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang tách đôi trang ${page.pageIndex + 1}..."
            val settings = settingsDataStore.getSettings()
            repository.splitPageIntoTwo(
                documentId = documentId,
                pageId = page.id,
                options = options,
                qualityPreset = settings.pdfQualityPreset
            ).onSuccess { allPages ->
                if (selectedPageIndex.value == page.pageIndex) {
                    overlayParagraphId.value = null
                    overlayEnabled.value = false
                    readAlongManuallyStopped = true
                    readAlongState.update { it.copy(activeParagraphId = null, lastSentenceId = null) }
                    dismissSentenceSheet()
                    ttsManager.stop()
                }
                if (settings.autoOcrAfterImport) {
                    ocrRepository.enqueueBackgroundOcr(documentId, OcrMode.MLKIT_OFFLINE, skipAlreadyDone = true)
                }
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        "Đã tách trang ${page.pageIndex + 1} thành 2 trang đơn (tổng ${allPages.size} trang)"
                    )
                )
                _events.send(DocumentDetailEvent.JumpToPage(pageIndex = page.pageIndex))
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        "Không thể tách đôi trang sách: ${err.message ?: "Không rõ"}"
                    )
                )
            }
            busyMessage.value = null
        }
    }

    fun deletePage(page: PageEntity) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang xóa trang..."
            val preset = settingsDataStore.getSettings().pdfQualityPreset
            repository.deletePage(documentId, page.id, qualityPreset = preset)
                .onSuccess {
                    _events.send(DocumentDetailEvent.ShowMessage("Đã xóa trang và cập nhật PDF"))
                }
                .onFailure { err ->
                    _events.send(
                        DocumentDetailEvent.ShowMessage(err.message ?: "Không thể xóa trang")
                    )
                }
            busyMessage.value = null
        }
    }

    fun deleteSelectedPages(pageIds: Set<String>) {
        if (pageIds.isEmpty() || busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang xóa ${pageIds.size} trang đã chọn..."
            val preset = settingsDataStore.getSettings().pdfQualityPreset
            repository.deletePages(
                documentId = documentId,
                pageIds = pageIds,
                qualityPreset = preset
            ).onSuccess { remaining ->
                val clampedIdx = selectedPageIndex.value.coerceIn(0, (remaining.size - 1).coerceAtLeast(0))
                selectedPageIndex.value = clampedIdx
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        "Đã xóa ${pageIds.size} trang (còn ${remaining.size} trang) và cập nhật PDF"
                    )
                )
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(err.message ?: "Không thể xóa các trang đã chọn.")
                )
            }
            busyMessage.value = null
        }
    }

    fun rotateSelectedPages(pageIds: Set<String>) {
        if (pageIds.isEmpty() || busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang xoay ${pageIds.size} trang đã chọn..."
            val preset = settingsDataStore.getSettings().pdfQualityPreset
            val targetPages = uiState.value.pages.filter { it.id in pageIds }
            repository.rotatePages(
                documentId = documentId,
                pageIds = pageIds,
                clockwise = true,
                qualityPreset = preset,
                onProgress = { cur, tot ->
                    busyMessage.value = "Đang xoay trang $cur/$tot..."
                }
            ).onSuccess {
                targetPages.forEach { p ->
                    if (p.ocrStatus == OcrStatus.DONE || ocrRepository.getPageParagraphs(p.id).isNotEmpty()) {
                        ocrRepository.clearPageOcr(p.id)
                    }
                }
                overlayParagraphId.value = null
                overlayEnabled.value = false
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        "Đã xoay ${pageIds.size} trang 90° và cập nhật PDF"
                    )
                )
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(err.message ?: "Không thể xoay các trang đã chọn.")
                )
            }
            busyMessage.value = null
        }
    }

    fun reorderPages(orderedPageIds: List<String>) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang sắp xếp trang và cập nhật PDF..."
            val preset = settingsDataStore.getSettings().pdfQualityPreset
            repository.reorderPages(documentId, orderedPageIds, qualityPreset = preset)
                .onSuccess {
                    _events.send(DocumentDetailEvent.ShowMessage("Đã sắp xếp lại thứ tự trang và cập nhật PDF"))
                }
                .onFailure { err ->
                    _events.send(
                        DocumentDetailEvent.ShowMessage(err.message ?: "Không thể sắp xếp lại trang")
                    )
                }
            busyMessage.value = null
        }
    }

    fun splitDocument(
        selectedPageIndices: List<Int>,
        newTitle: String,
        removeFromSource: Boolean
    ) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang tách ${selectedPageIndices.size} trang thành PDF mới..."
            val settings = settingsDataStore.getSettings()
            val result = repository.splitDocument(
                sourceDocumentId = documentId,
                selectedPageIndices = selectedPageIndices,
                newTitle = newTitle,
                removeFromSource = removeFromSource,
                qualityPreset = settings.pdfQualityPreset,
                onProgress = { cur, tot ->
                    busyMessage.value = "Đang tách trang $cur/$tot..."
                }
            )
            busyMessage.value = null
            result.onSuccess { created ->
                if (settings.autoOcrAfterImport) {
                    ocrRepository.enqueueBackgroundOcr(created.id, OcrMode.MLKIT_OFFLINE)
                }
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        "Đã tách thành \"${created.title}\" (${created.pageCount} trang)"
                    )
                )
                _events.send(DocumentDetailEvent.OpenDocument(created.id))
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage(err.message ?: "Không thể tách trang PDF.")
                )
            }
        }
    }

    fun insertImageUrisAt(
        contentResolver: ContentResolver,
        uris: List<Uri>,
        insertIndex: Int,
        openCropAfterInsert: Boolean = false
    ) {
        if (uris.isEmpty() || busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang chèn ${uris.size} ảnh..."
            val existingIds = uiState.value.pages.map { it.id }.toSet()
            val settings = settingsDataStore.getSettings()
            val targetFilter = if (settings.autoEnhanceTextOnImport) {
                PageFilter.SHARP_TEXT
            } else {
                settings.defaultPageFilter
            }
            val result = repository.insertPagesAt(
                documentId = documentId,
                insertIndex = insertIndex,
                pageStreamProviders = uris.map { uri ->
                    { contentResolver.openInputStream(uri) }
                },
                initialFilter = targetFilter,
                autoDeskew = settings.autoEnhanceTextOnImport,
                qualityPreset = settings.pdfQualityPreset,
                onProgress = { cur, tot ->
                    busyMessage.value = "Đang chèn trang $cur/$tot..."
                }
            )
            busyMessage.value = null
            result.onSuccess { allPages ->
                val insertedPages = allPages.filter { it.id !in existingIds }
                val targetIndex = insertedPages.firstOrNull()?.pageIndex
                    ?: insertIndex.coerceIn(0, (allPages.size - 1).coerceAtLeast(0))
                if (settings.autoOcrAfterImport && !openCropAfterInsert) {
                    ocrRepository.enqueueBackgroundOcr(documentId, OcrMode.MLKIT_OFFLINE, skipAlreadyDone = true)
                }
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        "Đã chèn ${uris.size} trang vào vị trí ${targetIndex + 1} (tổng ${allPages.size} trang)"
                    )
                )
                _events.send(
                    DocumentDetailEvent.JumpToPage(
                        pageIndex = targetIndex,
                        cropPageIds = if (openCropAfterInsert) insertedPages.map { it.id } else emptyList()
                    )
                )
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage("Lỗi chèn ảnh: ${err.message ?: "Không rõ"}")
                )
            }
        }
    }

    fun insertScannedPagesAt(
        contentResolver: ContentResolver,
        scanResult: ScanResultData,
        insertIndex: Int
    ) {
        if (scanResult.pageUris.isEmpty() || busyMessage.value != null || ocrProgress.value != null) return
        insertImageUrisAt(contentResolver, scanResult.pageUris, insertIndex)
    }

    fun insertPdfAt(pdfUri: Uri, insertIndex: Int) {
        val importer = pdfImportHelper ?: run {
            notifyMessage("Bộ đọc PDF chưa sẵn sàng.")
            return
        }
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang đọc file PDF cần chèn..."
            val settings = settingsDataStore.getSettings()
            val tempDir = File(exportsDir, "insert_pdf_${System.currentTimeMillis()}")
            try {
                val renderedFiles = importer.renderPdfToTempJpegFiles(
                    sourceUri = pdfUri,
                    tempDir = tempDir,
                    maxRenderDimension = settings.pdfQualityPreset.maxBitmapDimension,
                    onProgress = { cur, tot ->
                        busyMessage.value = "Đang chuyển trang PDF $cur/$tot..."
                    }
                )
                val result = repository.insertPagesAt(
                    documentId = documentId,
                    insertIndex = insertIndex,
                    pageStreamProviders = renderedFiles.map { file ->
                        { file.inputStream() }
                    },
                    initialFilter = PageFilter.ORIGINAL,
                    autoDeskew = false,
                    qualityPreset = settings.pdfQualityPreset,
                    onProgress = { cur, tot ->
                        busyMessage.value = "Đang chèn trang PDF $cur/$tot..."
                    }
                )
                result.onSuccess { allPages ->
                    if (settings.autoOcrAfterImport) {
                        ocrRepository.enqueueBackgroundOcr(documentId, OcrMode.MLKIT_OFFLINE, skipAlreadyDone = true)
                    }
                    _events.send(
                        DocumentDetailEvent.ShowMessage(
                            "Đã chèn ${renderedFiles.size} trang từ PDF (tổng ${allPages.size} trang)"
                        )
                    )
                }.onFailure { err ->
                    _events.send(
                        DocumentDetailEvent.ShowMessage("Lỗi chèn PDF: ${err.message ?: "Không rõ"}")
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                _events.send(
                    DocumentDetailEvent.ShowMessage("Không thể đọc file PDF cần chèn: ${err.message ?: "Không rõ"}")
                )
            } finally {
                withContext(Dispatchers.IO) { runCatching { tempDir.deleteRecursively() } }
                busyMessage.value = null
            }
        }
    }

    fun listSavedSignatures(): List<File> = signatureStore?.listSignatures().orEmpty()

    suspend fun saveSignaturePng(pngBytes: ByteArray): Result<File> = withContext(Dispatchers.IO) {
        val store = signatureStore
            ?: return@withContext Result.failure(IllegalStateException("Bộ lưu chữ ký chưa sẵn sàng."))
        store.saveSignaturePng(pngBytes)
    }

    fun deleteSignatureFile(file: File): Boolean = signatureStore?.deleteSignature(file) == true

    suspend fun writeTempDateStampPng(pngBytes: ByteArray): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val stampDir = File(exportsDir, "stamps").apply { mkdirs() }
            val outFile = File(stampDir, "date_stamp_${System.currentTimeMillis()}.png")
            outFile.writeBytes(pngBytes)
            outFile
        }
    }

    suspend fun extractPaperSignatureFromUri(
        contentResolver: ContentResolver,
        uri: Uri
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            ImageFilterProcessor.extractSignatureFromPaperStreamToPngBytes(
                inputStreamProvider = { contentResolver.openInputStream(uri) },
                tempDir = exportsDir
            )
        }
    }

    fun savePageAnnotations(
        page: PageEntity,
        annotations: List<PageAnnotation>
    ) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang lưu lớp chú thích trang ${page.pageIndex + 1}..."
            val preset = settingsDataStore.getSettings().pdfQualityPreset
            repository.savePageAnnotations(
                documentId = documentId,
                pageId = page.id,
                annotations = annotations,
                qualityPreset = preset
            ).onSuccess {
                val msg = if (annotations.isEmpty()) {
                    "Đã gỡ toàn bộ chú thích trên trang ${page.pageIndex + 1}"
                } else {
                    "Đã lưu ${annotations.size} chú thích lên trang ${page.pageIndex + 1} (đổi bộ lọc & xoay không mất dấu)"
                }
                _events.send(DocumentDetailEvent.ShowMessage(msg))
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage("Lỗi lưu chú thích: ${err.message ?: "Không rõ"}")
                )
            }
            busyMessage.value = null
        }
    }

    fun applyStampToPage(
        page: PageEntity,
        stampFile: File,
        placement: StampPlacement,
        deleteStampAfter: Boolean = false
    ) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang áp dụng chữ ký / con dấu lên trang ${page.pageIndex + 1}..."
            val preset = settingsDataStore.getSettings().pdfQualityPreset
            val res = repository.applyStampToPage(
                documentId = documentId,
                pageId = page.id,
                stampImageFile = stampFile,
                placement = placement,
                qualityPreset = preset
            )
            if (deleteStampAfter) {
                withContext(Dispatchers.IO) { runCatching { stampFile.delete() } }
            }
            busyMessage.value = null
            res.onSuccess {
                _events.send(
                    DocumentDetailEvent.ShowMessage(
                        "Đã áp dụng chữ ký / con dấu (bạn vẫn có thể khôi phục ảnh gốc bất cứ lúc nào)"
                    )
                )
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage("Lỗi đóng dấu/ký tên: ${err.message ?: "Không rõ"}")
                )
            }
        }
    }

    fun restoreOriginalPage(page: PageEntity) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang khôi phục trang ${page.pageIndex + 1} gốc..."
            val preset = settingsDataStore.getSettings().pdfQualityPreset
            repository.restoreOriginalPage(
                documentId = documentId,
                pageId = page.id,
                qualityPreset = preset
            ).onSuccess {
                _events.send(
                    DocumentDetailEvent.ShowMessage("Đã khôi phục trang ${page.pageIndex + 1} về bản gốc sạch!")
                )
            }.onFailure { err ->
                _events.send(
                    DocumentDetailEvent.ShowMessage("Không thể khôi phục: ${err.message ?: "Không rõ"}")
                )
            }
            busyMessage.value = null
        }
    }

    fun appendScannedPages(contentResolver: ContentResolver, scanResult: ScanResultData) {
        if (busyMessage.value != null || ocrProgress.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang thêm trang mới..."
            val settings = settingsDataStore.getSettings()
            val targetFilter = if (settings.autoEnhanceTextOnImport) {
                PageFilter.SHARP_TEXT
            } else {
                settings.defaultPageFilter
            }
            repository.appendScannedPages(
                documentId = documentId,
                pageStreamProviders = scanResult.pageUris.map { uri ->
                    { contentResolver.openInputStream(uri) }
                },
                initialFilter = targetFilter,
                autoDeskew = settings.autoEnhanceTextOnImport,
                qualityPreset = settings.pdfQualityPreset,
                onProgress = { current, total ->
                    busyMessage.value = "Đang thêm trang $current/$total..."
                }
            ).onSuccess { pages ->
                val autoOcrEnabled = settings.autoOcrAfterImport
                val startedAutoOcr = if (autoOcrEnabled) {
                    ocrRepository.enqueueBackgroundOcr(documentId, OcrMode.MLKIT_OFFLINE, skipAlreadyDone = true)
                } else {
                    false
                }
                val msg = if (startedAutoOcr) {
                    "Đã thêm trang mới (tổng ${pages.size} trang) • Đang OCR nền..."
                } else {
                    "Đã thêm trang mới (tổng ${pages.size} trang)"
                }
                _events.send(DocumentDetailEvent.ShowMessage(msg))
            }.onFailure { err ->
                _events.send(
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
            val preset = settingsDataStore.getSettings().pdfQualityPreset
            repository.rebuildDocumentPdf(documentId, qualityPreset = preset)
                .onSuccess { _events.send(DocumentDetailEvent.ShowMessage("Đã tái tạo file PDF thành công")) }
                .onFailure { err ->
                    _events.send(DocumentDetailEvent.ShowMessage("Lỗi tạo PDF: ${err.message ?: "Không rõ"}"))
                }
            busyMessage.value = null
        }
    }

    fun renameDocument(newTitle: String) {
        viewModelScope.launch {
            repository.renameDocument(documentId, newTitle)
                .onSuccess { _events.send(DocumentDetailEvent.ShowMessage("Đã đổi tên tài liệu")) }
                .onFailure { _events.send(DocumentDetailEvent.ShowMessage(it.message ?: "Không thể đổi tên")) }
        }
    }

    fun moveDocumentToFolder(folderName: String) {
        viewModelScope.launch {
            repository.moveDocumentToFolder(documentId, folderName)
                .onSuccess {
                    val label = folderName.ifBlank { "Chung" }
                    _events.send(DocumentDetailEvent.ShowMessage("Đã chuyển vào thư mục \"$label\""))
                }
                .onFailure { _events.send(DocumentDetailEvent.ShowMessage(it.message ?: "Không thể chuyển thư mục")) }
        }
    }

    fun deleteDocument() {
        viewModelScope.launch {
            ocrRepository.cancelBackgroundOcr(documentId)
            repository.moveDocumentToTrash(documentId)
                .onSuccess { _events.send(DocumentDetailEvent.DocumentDeleted) }
                .onFailure { _events.send(DocumentDetailEvent.ShowMessage(it.message ?: "Không thể chuyển vào Thùng rác")) }
        }
    }

    fun notifyMessage(message: String) {
        _events.trySend(DocumentDetailEvent.ShowMessage(message))
    }

    override fun onCleared() {
        ttsManager.stop()
        super.onCleared()
    }

    private data class Quint<A, B, C, D, E>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
        val fifth: E
    )

    companion object {
        fun factory(
            documentId: String,
            repository: DocumentRepository,
            ocrRepository: OcrRepository,
            translationRepository: TranslationRepository,
            vocabRepository: VocabRepository,
            ttsManager: EnglishTtsManager,
            settingsDataStore: SettingsDataStore,
            exportsDir: File,
            searchablePdfExporter: SearchablePdfExporter = SearchablePdfExporter(),
            bilingualPdfExporter: BilingualPdfExporter = BilingualPdfExporter(),
            imageGalleryExporter: ImageGalleryExporter? = null,
            safStorageConnector: SafStorageConnector? = null,
            cloudUploadManager: CloudUploadManager? = null,
            postScanSaveCoordinator: PostScanSaveCoordinator? = null,
            aiServiceGateway: AiServiceGateway? = null,
            pdfImportHelper: PdfImportHelper? = null,
            signatureStore: SignatureStore? = null,
            initialPageIndex: Int = 0
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return DocumentDetailViewModel(
                    documentId = documentId,
                    repository = repository,
                    ocrRepository = ocrRepository,
                    translationRepository = translationRepository,
                    vocabRepository = vocabRepository,
                    ttsManager = ttsManager,
                    settingsDataStore = settingsDataStore,
                    exportsDir = exportsDir,
                    searchablePdfExporter = searchablePdfExporter,
                    bilingualPdfExporter = bilingualPdfExporter,
                    imageGalleryExporter = imageGalleryExporter,
                    safStorageConnector = safStorageConnector,
                    cloudUploadManager = cloudUploadManager,
                    postScanSaveCoordinator = postScanSaveCoordinator,
                    aiServiceGateway = aiServiceGateway,
                    pdfImportHelper = pdfImportHelper,
                    signatureStore = signatureStore,
                    initialPageIndex = initialPageIndex
                ) as T
            }
        }
    }
}
