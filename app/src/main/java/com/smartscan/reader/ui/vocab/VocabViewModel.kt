package com.smartscan.reader.ui.vocab

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.dao.DocumentPageStatsRow
import com.smartscan.reader.data.local.dao.OcrDao
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.VocabEntity
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.data.repository.ReviewGrade
import com.smartscan.reader.data.repository.VocabRepository
import com.smartscan.reader.domain.ai.AiDocumentNamingService
import com.smartscan.reader.domain.cloud.SafStorageConnector
import com.smartscan.reader.domain.export.VocabCsvExporter
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PdfImportHelper
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import com.smartscan.reader.domain.scanner.ScanResultData
import com.smartscan.reader.domain.scanner.SmartTitleGenerator
import com.smartscan.reader.domain.scanner.TitleNamingOptions
import com.smartscan.reader.domain.study.EnglishLessonFilter
import com.smartscan.reader.domain.study.EnglishTextLessonImporter
import com.smartscan.reader.domain.study.TextLessonPlanner
import com.smartscan.reader.domain.study.VocabCsvImporter
import com.smartscan.reader.domain.study.WebArticleLessonImporter
import com.smartscan.reader.domain.tts.EnglishTtsManager
import com.smartscan.reader.ui.common.FormatUtils
import com.smartscan.reader.ui.common.PostScanSaveCoordinator
import com.smartscan.reader.ui.common.PostScanSaveDraft
import com.smartscan.reader.ui.common.PostScanSaveRequest
import com.smartscan.reader.ui.common.PreparedPdfExport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

const val VOCAB_FILTER_UNASSIGNED = "__UNASSIGNED__"

enum class StudyTab(val label: String) {
    LESSONS("Bài học"),
    VOCAB("Từ vựng"),
    FLASHCARD("Flashcard")
}

enum class FlashcardFilter(val label: String) {
    DUE("Cần ôn"),
    ALL("Tất cả")
}

data class VocabLessonFilterOption(
    val id: String,
    val label: String,
    val wordCount: Int
)

data class VocabUiState(
    val lessons: List<DocumentEntity> = emptyList(),
    val lessonStatsByDocId: Map<String, DocumentPageStatsRow> = emptyMap(),
    val allItems: List<VocabEntity> = emptyList(),
    val filteredItems: List<VocabEntity> = emptyList(),
    val lessonFilterOptions: List<VocabLessonFilterOption> = emptyList(),
    val selectedLessonFilterId: String? = null,
    val allFolders: List<String> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val dueCount: Int = 0,
    val masteredCount: Int = 0,
    val streakDays: Int = 0,
    val searchQuery: String = "",
    val activeTab: StudyTab = StudyTab.LESSONS,
    val flashcardFilter: FlashcardFilter = FlashcardFilter.DUE,
    val reviewQueue: List<VocabEntity> = emptyList(),
    val reviewedInSession: Int = 0,
    val rememberedInSession: Int = 0,
    val isAnsweringCard: Boolean = false,
    val postScanDraft: PostScanSaveDraft? = null,
    val busyMessage: String? = null,
    val isLoading: Boolean = true
)

sealed interface VocabEvent {
    data class ShowMessage(val message: String) : VocabEvent
    data class ShareCsvFile(val filePath: String) : VocabEvent
    data class OpenDocument(
        val documentId: String,
        val openReader: Boolean,
        val autoTitled: Boolean = false
    ) : VocabEvent
    data class LaunchSafCreate(val prepared: PreparedPdfExport, val openDocumentId: String?) : VocabEvent
    data class SharePdf(val filePath: String, val title: String, val documentId: String) : VocabEvent
}

class VocabViewModel(
    private val vocabRepository: VocabRepository,
    private val ttsManager: EnglishTtsManager,
    private val settingsDataStore: SettingsDataStore,
    private val exportsDir: File,
    private val documentRepository: DocumentRepository? = null,
    private val ocrDao: OcrDao? = null,
    private val ocrRepository: OcrRepository? = null,
    private val pdfImportHelper: PdfImportHelper? = null,
    private val englishTextLessonImporter: EnglishTextLessonImporter? = null,
    private val webArticleLessonImporter: WebArticleLessonImporter? = null,
    private val smartTitleGenerator: SmartTitleGenerator? = null,
    private val aiDocumentNamingService: AiDocumentNamingService? = null,
    private val postScanSaveCoordinator: PostScanSaveCoordinator? = null,
    private val safStorageConnector: SafStorageConnector? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val todayEpochDayProvider: () -> Long = { LocalDate.now().toEpochDay() }
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val activeTab = MutableStateFlow(StudyTab.LESSONS)
    private val flashcardFilter = MutableStateFlow(FlashcardFilter.DUE)
    private val selectedLessonFilterId = MutableStateFlow<String?>(null)
    private val sessionReviewedIds = MutableStateFlow<Set<String>>(emptySet())
    private val sessionStats = MutableStateFlow(0 to 0) // (reviewed, remembered)
    private val sessionClockAnchor = MutableStateFlow(clock())
    private val isAnsweringCard = MutableStateFlow(false)
    private val answeringGuard = AtomicBoolean(false)
    private val postScanDraft = MutableStateFlow<PostScanSaveDraft?>(null)
    private val busyMessage = MutableStateFlow<String?>(null)

    private val _events = Channel<VocabEvent>(Channel.BUFFERED)
    val events: Flow<VocabEvent> = _events.receiveAsFlow()

    private val allDocsFlow = documentRepository?.observeAllDocuments() ?: flowOf(emptyList())

    private val lessonsFlow = combine(
        allDocsFlow,
        ocrDao?.observeDocumentLeadParagraphs() ?: flowOf(emptyList()),
        ocrDao?.observeDocumentPageStats() ?: flowOf(emptyList())
    ) { docs, leadRows, statsRows ->
        val leadTextMap = EnglishLessonFilter.buildLeadTextByDocument(leadRows)
        val filtered = EnglishLessonFilter.filterEnglishLessons(docs, leadTextMap)
        val statsMap = statsRows.associateBy { it.documentId }
        val docTitles = docs.associate { it.id to it.title }
        val folders = docs.map { it.folderName }.filter { it.isNotBlank() }.distinct().sorted()
        LessonsSnapshot(filtered, statsMap, docTitles, folders)
    }.flowOn(Dispatchers.Default)

    private val tabAndFilterFlow = combine(
        searchQuery,
        activeTab,
        flashcardFilter,
        selectedLessonFilterId,
        sessionReviewedIds
    ) { query, tab, filter, lessonFilterId, reviewedIds ->
        VocabFilterState(query, tab, filter, lessonFilterId, reviewedIds)
    }

    private val sessionMetaFlow = combine(
        sessionStats,
        sessionClockAnchor,
        isAnsweringCard,
        postScanDraft,
        busyMessage
    ) { stats, nowAnchor, answering, draft, busy ->
        VocabSessionMeta(stats.first, stats.second, nowAnchor, answering, draft, busy)
    }

    val uiState: StateFlow<VocabUiState> = combine(
        vocabRepository.observeAll(),
        lessonsFlow,
        settingsDataStore.settingsFlow,
        tabAndFilterFlow,
        sessionMetaFlow
    ) { allItems, lessonsSnapshot, settings, filterState, meta ->
        val lessonCounts = allItems.groupingBy { it.documentId ?: VOCAB_FILTER_UNASSIGNED }.eachCount()
        val filterOptions = buildLessonFilterOptions(
            lessonCounts = lessonCounts,
            docTitlesById = lessonsSnapshot.docTitlesById
        )
        val activeLessonFilter = filterState.selectedLessonFilterId?.takeIf { id ->
            lessonCounts.containsKey(id)
        }

        val scopedByLesson = when (activeLessonFilter) {
            null -> allItems
            VOCAB_FILTER_UNASSIGNED -> allItems.filter { it.documentId.isNullOrBlank() }
            else -> allItems.filter { it.documentId == activeLessonFilter }
        }

        val trimmedQuery = filterState.searchQuery.trim()
        val filtered = if (trimmedQuery.isEmpty()) {
            scopedByLesson
        } else {
            scopedByLesson.filter { item ->
                item.word.contains(trimmedQuery, ignoreCase = true) ||
                    item.meaning.contains(trimmedQuery, ignoreCase = true) ||
                    item.contextSentence.contains(trimmedQuery, ignoreCase = true)
            }
        }

        val now = maxOf(meta.nowAnchor, clock())
        val dueItems = allItems.filter { it.nextReviewAt <= now }
            .sortedBy { it.nextReviewAt }
        val scopedDueItems = scopedByLesson.filter { it.nextReviewAt <= now }
            .sortedBy { it.nextReviewAt }

        val baseDeck = when (filterState.flashcardFilter) {
            FlashcardFilter.DUE -> scopedDueItems
            FlashcardFilter.ALL -> scopedByLesson.sortedBy { it.nextReviewAt }
        }
        val queue = baseDeck.filterNot { filterState.reviewedIds.contains(it.id) }

        val masteredCount = allItems.count { isMastered(it) }
        val displayedStreak = SettingsDataStore.resolveDisplayedStreak(
            streakCount = settings.studyStreakCount,
            lastEpochDay = settings.studyLastDateEpochDay,
            todayEpochDay = todayEpochDayProvider()
        )

        VocabUiState(
            lessons = lessonsSnapshot.lessons,
            lessonStatsByDocId = lessonsSnapshot.statsByDocId,
            allItems = allItems,
            filteredItems = filtered,
            lessonFilterOptions = filterOptions,
            selectedLessonFilterId = activeLessonFilter,
            allFolders = lessonsSnapshot.folders,
            settings = settings,
            dueCount = dueItems.size,
            masteredCount = masteredCount,
            streakDays = displayedStreak,
            searchQuery = filterState.searchQuery,
            activeTab = filterState.activeTab,
            flashcardFilter = filterState.flashcardFilter,
            reviewQueue = queue,
            reviewedInSession = meta.reviewedCount,
            rememberedInSession = meta.rememberedCount,
            isAnsweringCard = meta.isAnsweringCard,
            postScanDraft = meta.postScanDraft,
            busyMessage = meta.busyMessage,
            isLoading = false
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = VocabUiState()
    )

    fun setSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun selectTab(tab: StudyTab) {
        activeTab.value = tab
        if (tab == StudyTab.FLASHCARD) {
            sessionClockAnchor.value = clock()
        }
    }

    fun selectLessonFilter(lessonId: String?) {
        selectedLessonFilterId.value = lessonId
        sessionClockAnchor.value = clock()
        sessionReviewedIds.value = emptySet()
        sessionStats.value = 0 to 0
    }

    fun setFlashcardFilter(filter: FlashcardFilter) {
        flashcardFilter.value = filter
        resetReviewSession()
    }

    fun resetReviewSession() {
        sessionClockAnchor.value = clock()
        sessionReviewedIds.value = emptySet()
        sessionStats.value = 0 to 0
    }

    fun addManualWord(word: String, meaning: String, ipa: String, contextSentence: String) {
        viewModelScope.launch {
            vocabRepository.saveWord(
                word = word,
                meaning = meaning,
                ipa = ipa,
                contextSentence = contextSentence
            ).onSuccess { saved ->
                sessionClockAnchor.value = clock()
                _events.send(VocabEvent.ShowMessage("Đã thêm từ \"${saved.word}\""))
            }.onFailure { err ->
                _events.send(VocabEvent.ShowMessage(err.message ?: "Không thể lưu từ vựng."))
            }
        }
    }

    fun importVocabFromUri(contentResolver: ContentResolver, uri: Uri) {
        if (busyMessage.value != null) return
        viewModelScope.launch {
            val fileName = withContext(Dispatchers.IO) { resolveUriDisplayName(contentResolver, uri) }
            importVocabFromStream(
                streamProvider = { contentResolver.openInputStream(uri) },
                fileName = fileName
            )
        }
    }

    fun importVocabFromStream(
        streamProvider: () -> InputStream?,
        fileName: String? = null
    ) {
        if (busyMessage.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang nhập danh sách từ vựng..."
            val outcome = withContext(Dispatchers.IO) {
                try {
                    val stream = streamProvider()
                        ?: error("Không thể mở file từ vựng đã chọn.")
                    val parsed = stream.use { VocabCsvImporter.parseStream(it, fileName = fileName).getOrThrow() }
                    if (parsed.items.isEmpty() && parsed.invalidRowCount == 0) {
                        error("File không có dữ liệu từ vựng.")
                    }
                    Result.success(
                        vocabRepository.importVocabItems(
                            items = parsed.items,
                            initialInvalidRowCount = parsed.invalidRowCount
                        )
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    Result.failure(err)
                }
            }
            busyMessage.value = null
            outcome.onSuccess { res ->
                sessionClockAnchor.value = clock()
                val parts = mutableListOf(
                    "Đã nhập ${res.importedCount} từ mới",
                    "bỏ qua ${res.skippedDuplicateCount} từ trùng"
                )
                if (res.invalidRowCount > 0) {
                    parts.add("${res.invalidRowCount} dòng không hợp lệ")
                }
                _events.send(VocabEvent.ShowMessage(parts.joinToString(", ")))
            }.onFailure { err ->
                _events.send(VocabEvent.ShowMessage(err.message ?: "Không thể nhập file CSV/TSV."))
            }
        }
    }

    fun importEnglishTextFromUri(contentResolver: ContentResolver, uri: Uri) {
        if (busyMessage.value != null) return
        viewModelScope.launch {
            val (fileName, mimeType) = withContext(Dispatchers.IO) {
                resolveUriDisplayName(contentResolver, uri) to runCatching { contentResolver.getType(uri) }.getOrNull()
            }
            importEnglishTextFromStream(
                streamProvider = { contentResolver.openInputStream(uri) },
                fileName = fileName,
                mimeType = mimeType
            )
        }
    }

    fun importEnglishTextFromStream(
        streamProvider: () -> InputStream?,
        fileName: String?,
        mimeType: String?
    ) {
        val importer = englishTextLessonImporter ?: run {
            notifyMessage("Bộ nhập bài học chưa sẵn sàng.")
            return
        }
        if (busyMessage.value != null) return
        val hasSupportedExt = TextLessonPlanner.isSupportedTextFileName(fileName)
        val isPlainTextMime = mimeType?.startsWith("text/", ignoreCase = true) == true
        val hasOtherExtension = !fileName.isNullOrBlank() && fileName.contains('.') && !hasSupportedExt
        if (hasOtherExtension || (!hasSupportedExt && !isPlainTextMime)) {
            notifyMessage("Chỉ hỗ trợ file văn bản .txt hoặc .md.")
            return
        }

        viewModelScope.launch {
            busyMessage.value = "Đang tạo bài học từ văn bản..."
            val result = withContext(Dispatchers.IO) {
                try {
                    val stream = streamProvider() ?: error("Không thể mở file văn bản đã chọn.")
                    importer.importFromStream(
                        inputStream = stream,
                        sourceFileName = fileName?.takeIf { hasSupportedExt },
                        folderName = TextLessonPlanner.DEFAULT_ENGLISH_FOLDER,
                        onProgress = { cur, tot ->
                            busyMessage.value = "Đang dựng trang bài học $cur/$tot..."
                        }
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    Result.failure(err)
                }
            }
            busyMessage.value = null
            result.onSuccess { doc ->
                _events.send(
                    VocabEvent.ShowMessage(
                        "Đã tạo bài học \"${doc.title}\" (${doc.pageCount} trang) — sẵn sàng học ngay!"
                    )
                )
                _events.send(VocabEvent.OpenDocument(doc.id, openReader = true))
            }.onFailure { err ->
                _events.send(VocabEvent.ShowMessage(err.message ?: "Không thể nhập file văn bản."))
            }
        }
    }

    fun importEnglishPastedText(title: String, content: String) {
        val importer = englishTextLessonImporter ?: run {
            notifyMessage("Bộ nhập bài học chưa sẵn sàng.")
            return
        }
        if (busyMessage.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang dựng bài học tiếng Anh..."
            val result = importer.importFromText(
                rawContent = content,
                explicitTitle = title,
                folderName = TextLessonPlanner.DEFAULT_ENGLISH_FOLDER,
                onProgress = { cur, tot ->
                    busyMessage.value = "Đang dựng trang bài học $cur/$tot..."
                }
            )
            busyMessage.value = null
            result.onSuccess { doc ->
                _events.send(
                    VocabEvent.ShowMessage(
                        "Đã tạo bài học \"${doc.title}\" (${doc.pageCount} trang) — mở Reader học ngay!"
                    )
                )
                _events.send(VocabEvent.OpenDocument(doc.id, openReader = true))
            }.onFailure { err ->
                _events.send(VocabEvent.ShowMessage(err.message ?: "Không thể tạo bài học từ văn bản."))
            }
        }
    }

    fun importEnglishFromUrl(rawUrl: String, explicitTitle: String = "") {
        val importer = webArticleLessonImporter ?: run {
            notifyMessage("Bộ nhập bài viết từ URL chưa sẵn sàng.")
            return
        }
        if (busyMessage.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang tải bài báo từ URL..."
            val result = importer.importFromUrl(
                rawUrl = rawUrl,
                explicitTitle = explicitTitle,
                folderName = TextLessonPlanner.DEFAULT_ENGLISH_FOLDER,
                onProgress = { msg -> busyMessage.value = msg }
            )
            busyMessage.value = null
            result.onSuccess { doc ->
                _events.send(
                    VocabEvent.ShowMessage(
                        "Đã nhập bài đọc \"${doc.title}\" (${doc.pageCount} trang) — mở Reader học ngay!"
                    )
                )
                _events.send(VocabEvent.OpenDocument(doc.id, openReader = true))
            }.onFailure { err ->
                _events.send(VocabEvent.ShowMessage(err.message ?: "Không thể nhập bài đọc từ URL."))
            }
        }
    }

    fun importEnglishPdf(uri: Uri) {
        val docRepo = documentRepository
        val helper = pdfImportHelper
        if (docRepo == null || helper == null) {
            notifyMessage("Bộ nhập PDF chưa sẵn sàng.")
            return
        }
        if (busyMessage.value != null) return
        viewModelScope.launch {
            busyMessage.value = "Đang nhập PDF bài học..."
            val docId = docRepo.newDocumentId()
            val settings = settingsDataStore.getSettings()
            val result = try {
                val imported = helper.importPdf(
                    sourceUri = uri,
                    documentId = docId,
                    documentDir = docRepo.documentDirectory(docId),
                    maxRenderDimension = settings.pdfQualityPreset.maxBitmapDimension,
                    onProgress = { cur, tot ->
                        busyMessage.value = "Đang chuyển trang PDF $cur/$tot..."
                    }
                )
                docRepo.saveImportedPdf(
                    imported = imported,
                    folderName = TextLessonPlanner.DEFAULT_ENGLISH_FOLDER
                )
            } catch (ce: CancellationException) {
                withContext(Dispatchers.IO) { docRepo.documentDirectory(docId).deleteRecursively() }
                throw ce
            } catch (err: Throwable) {
                Result.failure(err)
            }
            result.onSuccess { doc ->
                finalizeStudyDocumentImport(doc, docRepo, settings, labelPrefix = "bài học")
            }.onFailure { err ->
                busyMessage.value = null
                withContext(Dispatchers.IO) { docRepo.documentDirectory(docId).deleteRecursively() }
                _events.send(VocabEvent.ShowMessage(err.message ?: "Không thể nhập file PDF."))
            }
        }
    }

    fun importEnglishImages(contentResolver: ContentResolver, imageUris: List<Uri>) {
        val docRepo = documentRepository ?: run {
            notifyMessage("Kho tài liệu chưa sẵn sàng.")
            return
        }
        if (imageUris.isEmpty() || busyMessage.value != null) return
        viewModelScope.launch {
            val settings = settingsDataStore.getSettings()
            val filter = if (settings.autoEnhanceTextOnImport) PageFilter.SHARP_TEXT else settings.defaultPageFilter
            busyMessage.value = "Đang nhập ảnh bài học..."
            val initialTitle = if (settings.promptSaveDestinationAfterScan && !settings.autoNameAfterScan) {
                FormatUtils.formatScanDatePrefix()
            } else {
                FormatUtils.finalizeScanTitle(FormatUtils.formatScanDatePrefix())
            }
            val result = docRepo.saveScannedDocument(
                title = initialTitle,
                pageStreamProviders = imageUris.map { uri -> { contentResolver.openInputStream(uri) } },
                folderName = TextLessonPlanner.DEFAULT_ENGLISH_FOLDER,
                initialFilter = filter,
                autoDeskew = settings.autoEnhanceTextOnImport,
                qualityPreset = settings.pdfQualityPreset,
                onProgress = { cur, tot ->
                    busyMessage.value = "Đang xử lý ảnh $cur/$tot..."
                }
            )
            result.onSuccess { doc ->
                finalizeStudyDocumentImport(doc, docRepo, settings, labelPrefix = "bài học")
            }.onFailure { err ->
                busyMessage.value = null
                _events.send(VocabEvent.ShowMessage(err.message ?: "Không thể nhập ảnh bài học."))
            }
        }
    }

    fun saveEnglishScanResult(contentResolver: ContentResolver, scanResult: ScanResultData) {
        val docRepo = documentRepository ?: run {
            notifyMessage("Kho tài liệu chưa sẵn sàng.")
            return
        }
        if (busyMessage.value != null) return
        viewModelScope.launch {
            val settings = settingsDataStore.getSettings()
            val filter = if (settings.autoEnhanceTextOnImport) PageFilter.SHARP_TEXT else settings.defaultPageFilter
            busyMessage.value = "Đang lưu trang sách tiếng Anh..."
            val initialTitle = if (settings.promptSaveDestinationAfterScan && !settings.autoNameAfterScan) {
                FormatUtils.formatScanDatePrefix()
            } else {
                FormatUtils.finalizeScanTitle(FormatUtils.formatScanDatePrefix())
            }
            val result = docRepo.saveScannedDocument(
                title = initialTitle,
                pageStreamProviders = scanResult.pageUris.map { uri -> { contentResolver.openInputStream(uri) } },
                pdfStreamProvider = scanResult.pdfUri?.let { uri -> { contentResolver.openInputStream(uri) } },
                folderName = TextLessonPlanner.DEFAULT_ENGLISH_FOLDER,
                initialFilter = filter,
                autoDeskew = settings.autoEnhanceTextOnImport,
                qualityPreset = settings.pdfQualityPreset,
                onProgress = { cur, tot ->
                    busyMessage.value = "Đang lưu trang $cur/$tot..."
                }
            )
            result.onSuccess { doc ->
                finalizeStudyDocumentImport(doc, docRepo, settings, labelPrefix = "bài học")
            }.onFailure { err ->
                busyMessage.value = null
                _events.send(VocabEvent.ShowMessage(err.message ?: "Không thể lưu trang sách vừa quét."))
            }
        }
    }

    private suspend fun finalizeStudyDocumentImport(
        doc: DocumentEntity,
        docRepo: DocumentRepository,
        settings: AppSettings,
        labelPrefix: String
    ) {
        var finalDoc = doc
        var usedSmartTitle = false
        var suggestedTitles: List<String> = emptyList()
        var suggestedFolder = TextLessonPlanner.DEFAULT_ENGLISH_FOLDER

        val titler = smartTitleGenerator
        if (settings.autoNameAfterScan && titler != null && doc.coverImagePath.isNotBlank()) {
            busyMessage.value = "Đang đọc tiêu đề trang 1..."
            val coverFile = File(doc.coverImagePath)
            val namingOptions = TitleNamingOptions(
                stripAccents = settings.namingStripAccents,
                preferDocumentDate = settings.namingPreferDocumentDate
            )
            val smartResult = titler.generateTitleFromImage(
                firstPageFile = coverFile,
                timestampMillis = doc.createdAt,
                options = namingOptions
            )
            var bestTitle = smartResult.title
            var hasUsefulTitle = smartResult.usedDetectedHeading

            val namingService = aiDocumentNamingService
            if (namingService != null &&
                settings.namingUseAiWhenAvailable &&
                settings.hasAnyTextAiProvider
            ) {
                busyMessage.value = "AI đang chuẩn hóa tên bài học..."
                namingService.suggestNaming(
                    pageText = smartResult.extractedText,
                    firstPageImage = coverFile,
                    timestampMillis = doc.createdAt,
                    fallbackDateYyMmDd = smartResult.detectedDateYyMmDd
                ).onSuccess { rec ->
                    bestTitle = rec.title
                    hasUsefulTitle = true
                    suggestedTitles = rec.alternativeTitles
                    if (rec.suggestedFolder.isNotBlank()) {
                        suggestedFolder = rec.suggestedFolder
                    }
                    docRepo.updateDocumentAiMetadata(
                        documentId = doc.id,
                        docCategory = rec.category,
                        aiSummary = rec.oneLineSummary
                    )
                    finalDoc = finalDoc.copy(
                        docCategory = rec.category,
                        aiSummary = rec.oneLineSummary
                    )
                }
            }

            if (hasUsefulTitle && bestTitle != doc.title) {
                val renamed = docRepo.renameDocument(doc.id, bestTitle)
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
        val startedOcr = if (settings.autoOcrAfterImport) {
            ocrRepository?.enqueueBackgroundOcr(finalDoc.id, OcrMode.MLKIT_OFFLINE) == true
        } else {
            false
        }

        if (settings.promptSaveDestinationAfterScan && postScanSaveCoordinator != null) {
            postScanDraft.value = PostScanSaveDraft(
                document = finalDoc,
                suggestedTitles = suggestedTitles,
                suggestedFolder = suggestedFolder,
                autoTitled = usedSmartTitle,
                initialQualityPreset = settings.pdfQualityPreset
            )
        } else {
            val suffix = if (startedOcr) " • Đang OCR nền..." else ""
            _events.send(
                VocabEvent.ShowMessage(
                    "Đã thêm $labelPrefix \"${finalDoc.title}\" (${finalDoc.pageCount} trang)$suffix"
                )
            )
            _events.send(
                VocabEvent.OpenDocument(finalDoc.id, openReader = false, autoTitled = usedSmartTitle)
            )
        }
    }

    fun dismissPostScanDraftAndOpen() {
        val draft = postScanDraft.value ?: return
        postScanDraft.value = null
        if (FormatUtils.isBareScanDatePrefix(draft.document.title)) {
            val finalized = FormatUtils.finalizeScanTitle(draft.document.title, draft.document.createdAt)
            viewModelScope.launch {
                documentRepository?.renameDocument(draft.document.id, finalized)
                _events.send(
                    VocabEvent.OpenDocument(draft.document.id, openReader = false, autoTitled = draft.autoTitled)
                )
            }
        } else {
            _events.trySend(
                VocabEvent.OpenDocument(draft.document.id, openReader = false, autoTitled = draft.autoTitled)
            )
        }
    }

    fun confirmPostScanSave(request: PostScanSaveRequest) {
        val coordinator = postScanSaveCoordinator ?: run {
            dismissPostScanDraftAndOpen()
            return
        }
        postScanDraft.value = null
        viewModelScope.launch {
            busyMessage.value = "Đang hoàn tất lưu bài học..."
            val outcome = coordinator.execute(request) { progress ->
                busyMessage.value = progress
            }
            busyMessage.value = null
            outcome.onSuccess { res ->
                _events.send(VocabEvent.ShowMessage(res.message))
                when {
                    res.pendingSafCreate != null -> {
                        _events.send(VocabEvent.LaunchSafCreate(res.pendingSafCreate, res.document.id))
                    }
                    res.pendingShare != null -> {
                        _events.send(
                            VocabEvent.SharePdf(
                                filePath = res.pendingShare.file.absolutePath,
                                title = res.document.title,
                                documentId = res.document.id
                            )
                        )
                    }
                    res.shouldOpenViewer -> {
                        _events.send(
                            VocabEvent.OpenDocument(
                                documentId = res.document.id,
                                openReader = false,
                                autoTitled = request.autoTitled
                            )
                        )
                    }
                }
            }.onFailure { err ->
                _events.send(VocabEvent.ShowMessage(err.message ?: "Không thể hoàn tất lưu bài học."))
            }
        }
    }

    fun saveDefaultSafTree(treeUri: Uri) {
        val connector = safStorageConnector ?: return
        viewModelScope.launch {
            connector.takePersistableTreePermission(treeUri)
                .onSuccess { label ->
                    settingsDataStore.setSafDefaultFolder(treeUri.toString(), label)
                    _events.send(VocabEvent.ShowMessage("Đã đặt thư mục lưu máy mặc định: $label"))
                }
                .onFailure { err ->
                    _events.send(VocabEvent.ShowMessage(err.message ?: "Không thể cấp quyền thư mục đã chọn."))
                }
        }
    }

    fun writePreparedPdfToSafUri(targetUri: Uri, prepared: PreparedPdfExport, openDocumentId: String?) {
        val connector = safStorageConnector ?: return
        viewModelScope.launch {
            busyMessage.value = "Đang lưu file PDF..."
            val result = connector.writeFileToDocumentUri(targetUri, prepared.file)
            if (prepared.isTemporary) {
                runCatching { prepared.file.delete() }
            }
            busyMessage.value = null
            result.onSuccess {
                _events.send(VocabEvent.ShowMessage("Đã lưu \"${prepared.suggestedFileName}\" thành công"))
                if (openDocumentId != null) {
                    _events.send(VocabEvent.OpenDocument(openDocumentId, openReader = false))
                }
            }.onFailure { err ->
                _events.send(VocabEvent.ShowMessage(err.message ?: "Không thể ghi file vào vị trí đã chọn."))
            }
        }
    }

    fun deleteWord(item: VocabEntity) {
        viewModelScope.launch {
            vocabRepository.deleteWord(item.id)
            _events.send(VocabEvent.ShowMessage("Đã xóa \"${item.word}\""))
        }
    }

    fun answerFlashcard(item: VocabEntity, grade: ReviewGrade) {
        if (!answeringGuard.compareAndSet(false, true)) return
        isAnsweringCard.value = true
        viewModelScope.launch {
            try {
                vocabRepository.recordReview(item.id, grade)
                    .onSuccess {
                        sessionClockAnchor.value = clock()
                        sessionReviewedIds.value = sessionReviewedIds.value + item.id
                        val (rev, rem) = sessionStats.value
                        val remembered = grade != ReviewGrade.AGAIN
                        sessionStats.value = (rev + 1) to (rem + if (remembered) 1 else 0)
                        runCatching {
                            settingsDataStore.recordStudyReviewActivity(todayEpochDayProvider())
                        }
                    }
                    .onFailure { err ->
                        _events.send(VocabEvent.ShowMessage(err.message ?: "Không thể cập nhật tiến độ ôn tập."))
                    }
            } finally {
                isAnsweringCard.value = false
                answeringGuard.set(false)
            }
        }
    }

    fun answerFlashcard(item: VocabEntity, remembered: Boolean) {
        answerFlashcard(item, if (remembered) ReviewGrade.GOOD else ReviewGrade.AGAIN)
    }

    fun speak(text: String) {
        ttsManager.speakText(text)
    }

    fun stopTts() {
        ttsManager.stop()
    }

    fun exportCsv() {
        viewModelScope.launch {
            val items = vocabRepository.getAll()
            val result = withContext(Dispatchers.IO) {
                VocabCsvExporter.exportToFile(
                    items = items,
                    outputDir = exportsDir,
                    fileName = "smartscan_vocab_anki.csv"
                )
            }
            result.onSuccess { file ->
                _events.send(VocabEvent.ShareCsvFile(file.absolutePath))
            }.onFailure { err ->
                _events.send(VocabEvent.ShowMessage(err.message ?: "Không thể xuất file CSV."))
            }
        }
    }

    fun notifyMessage(message: String) {
        _events.trySend(VocabEvent.ShowMessage(message))
    }

    private fun resolveUriDisplayName(resolver: ContentResolver, uri: Uri): String? {
        return try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun onCleared() {
        ttsManager.stop()
        super.onCleared()
    }

    private data class LessonsSnapshot(
        val lessons: List<DocumentEntity>,
        val statsByDocId: Map<String, DocumentPageStatsRow>,
        val docTitlesById: Map<String, String>,
        val folders: List<String>
    )

    private data class VocabFilterState(
        val searchQuery: String,
        val activeTab: StudyTab,
        val flashcardFilter: FlashcardFilter,
        val selectedLessonFilterId: String?,
        val reviewedIds: Set<String>
    )

    private data class VocabSessionMeta(
        val reviewedCount: Int,
        val rememberedCount: Int,
        val nowAnchor: Long,
        val isAnsweringCard: Boolean,
        val postScanDraft: PostScanSaveDraft?,
        val busyMessage: String?
    )

    companion object {
        const val MASTERED_MIN_REVIEW_COUNT = 3
        const val MASTERED_MIN_INTERVAL_DAYS = 14

        fun isMastered(item: VocabEntity): Boolean {
            return item.reviewCount >= MASTERED_MIN_REVIEW_COUNT ||
                item.intervalDays >= MASTERED_MIN_INTERVAL_DAYS
        }

        internal fun buildLessonFilterOptions(
            lessonCounts: Map<String, Int>,
            docTitlesById: Map<String, String>
        ): List<VocabLessonFilterOption> {
            return lessonCounts.entries
                .map { (key, count) ->
                    val label = if (key == VOCAB_FILTER_UNASSIGNED) {
                        "Từ lẻ / Nhập CSV"
                    } else {
                        docTitlesById[key]?.takeIf { it.isNotBlank() } ?: "Bài học đã xóa"
                    }
                    VocabLessonFilterOption(id = key, label = label, wordCount = count)
                }
                .sortedWith(
                    compareBy<VocabLessonFilterOption> { it.id == VOCAB_FILTER_UNASSIGNED }
                        .thenByDescending { it.wordCount }
                        .thenBy { it.label }
                )
        }

        fun factory(
            vocabRepository: VocabRepository,
            ttsManager: EnglishTtsManager,
            settingsDataStore: SettingsDataStore,
            exportsDir: File,
            documentRepository: DocumentRepository? = null,
            ocrDao: OcrDao? = null,
            ocrRepository: OcrRepository? = null,
            pdfImportHelper: PdfImportHelper? = null,
            englishTextLessonImporter: EnglishTextLessonImporter? = null,
            webArticleLessonImporter: WebArticleLessonImporter? = null,
            smartTitleGenerator: SmartTitleGenerator? = null,
            aiDocumentNamingService: AiDocumentNamingService? = null,
            postScanSaveCoordinator: PostScanSaveCoordinator? = null,
            safStorageConnector: SafStorageConnector? = null
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return VocabViewModel(
                    vocabRepository = vocabRepository,
                    ttsManager = ttsManager,
                    settingsDataStore = settingsDataStore,
                    exportsDir = exportsDir,
                    documentRepository = documentRepository,
                    ocrDao = ocrDao,
                    ocrRepository = ocrRepository,
                    pdfImportHelper = pdfImportHelper,
                    englishTextLessonImporter = englishTextLessonImporter,
                    webArticleLessonImporter = webArticleLessonImporter,
                    smartTitleGenerator = smartTitleGenerator,
                    aiDocumentNamingService = aiDocumentNamingService,
                    postScanSaveCoordinator = postScanSaveCoordinator,
                    safStorageConnector = safStorageConnector
                ) as T
            }
        }
    }
}
