package com.smartscan.reader.ui.vocab

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.dao.DocumentPageStatsRow
import com.smartscan.reader.data.local.dao.OcrDao
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.VocabEntity
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.data.repository.VocabRepository
import com.smartscan.reader.domain.export.VocabCsvExporter
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PdfImportHelper
import com.smartscan.reader.domain.scanner.ScanResultData
import com.smartscan.reader.domain.study.EnglishLessonFilter
import com.smartscan.reader.domain.study.EnglishTextLessonImporter
import com.smartscan.reader.domain.study.TextLessonPlanner
import com.smartscan.reader.domain.study.VocabCsvImporter
import com.smartscan.reader.domain.tts.EnglishTtsManager
import com.smartscan.reader.ui.common.FormatUtils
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

enum class StudyTab(val label: String) {
    LESSONS("Bài học"),
    VOCAB("Từ vựng"),
    FLASHCARD("Flashcard")
}

enum class FlashcardFilter(val label: String) {
    DUE("Cần ôn"),
    ALL("Tất cả")
}

data class VocabUiState(
    val lessons: List<DocumentEntity> = emptyList(),
    val lessonStatsByDocId: Map<String, DocumentPageStatsRow> = emptyMap(),
    val allItems: List<VocabEntity> = emptyList(),
    val filteredItems: List<VocabEntity> = emptyList(),
    val dueCount: Int = 0,
    val searchQuery: String = "",
    val activeTab: StudyTab = StudyTab.LESSONS,
    val flashcardFilter: FlashcardFilter = FlashcardFilter.DUE,
    val reviewQueue: List<VocabEntity> = emptyList(),
    val reviewedInSession: Int = 0,
    val rememberedInSession: Int = 0,
    val busyMessage: String? = null,
    val isLoading: Boolean = true
)

sealed interface VocabEvent {
    data class ShowMessage(val message: String) : VocabEvent
    data class ShareCsvFile(val filePath: String) : VocabEvent
    data class OpenDocument(val documentId: String, val openReader: Boolean) : VocabEvent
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
    private val englishTextLessonImporter: EnglishTextLessonImporter? = null
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val activeTab = MutableStateFlow(StudyTab.LESSONS)
    private val flashcardFilter = MutableStateFlow(FlashcardFilter.DUE)
    private val sessionReviewedIds = MutableStateFlow<Set<String>>(emptySet())
    private val sessionStats = MutableStateFlow(0 to 0) // (reviewed, remembered)
    private val sessionClockAnchor = MutableStateFlow(System.currentTimeMillis())
    private val busyMessage = MutableStateFlow<String?>(null)

    private val _events = Channel<VocabEvent>(Channel.BUFFERED)
    val events: Flow<VocabEvent> = _events.receiveAsFlow()

    private val lessonsFlow = combine(
        documentRepository?.observeAllDocuments() ?: flowOf(emptyList()),
        ocrDao?.observeDocumentLeadParagraphs() ?: flowOf(emptyList()),
        ocrDao?.observeDocumentPageStats() ?: flowOf(emptyList())
    ) { docs, leadRows, statsRows ->
        val leadTextMap = EnglishLessonFilter.buildLeadTextByDocument(leadRows)
        val filtered = EnglishLessonFilter.filterEnglishLessons(docs, leadTextMap)
        val statsMap = statsRows.associateBy { it.documentId }
        filtered to statsMap
    }.flowOn(Dispatchers.Default)

    private val tabAndFilterFlow = combine(
        searchQuery,
        activeTab,
        flashcardFilter,
        sessionReviewedIds,
        sessionStats
    ) { query, tab, filter, reviewedIds, stats ->
        VocabFilterState(query, tab, filter, reviewedIds, stats.first, stats.second)
    }

    val uiState: StateFlow<VocabUiState> = combine(
        vocabRepository.observeAll(),
        lessonsFlow,
        tabAndFilterFlow,
        sessionClockAnchor,
        busyMessage
    ) { allItems, lessonsPair, filterState, nowAnchor, busy ->
        val trimmedQuery = filterState.searchQuery.trim()
        val filtered = if (trimmedQuery.isEmpty()) {
            allItems
        } else {
            allItems.filter { item ->
                item.word.contains(trimmedQuery, ignoreCase = true) ||
                    item.meaning.contains(trimmedQuery, ignoreCase = true) ||
                    item.contextSentence.contains(trimmedQuery, ignoreCase = true)
            }
        }

        val dueItems = allItems.filter { it.nextReviewAt <= nowAnchor }
            .sortedBy { it.nextReviewAt }

        val baseDeck = when (filterState.flashcardFilter) {
            FlashcardFilter.DUE -> dueItems
            FlashcardFilter.ALL -> allItems.sortedBy { it.nextReviewAt }
        }
        val queue = baseDeck.filterNot { filterState.reviewedIds.contains(it.id) }

        VocabUiState(
            lessons = lessonsPair.first,
            lessonStatsByDocId = lessonsPair.second,
            allItems = allItems,
            filteredItems = filtered,
            dueCount = dueItems.size,
            searchQuery = filterState.searchQuery,
            activeTab = filterState.activeTab,
            flashcardFilter = filterState.flashcardFilter,
            reviewQueue = queue,
            reviewedInSession = filterState.reviewedCount,
            rememberedInSession = filterState.rememberedCount,
            busyMessage = busy,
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
            sessionClockAnchor.value = System.currentTimeMillis()
        }
    }

    fun setFlashcardFilter(filter: FlashcardFilter) {
        flashcardFilter.value = filter
        resetReviewSession()
    }

    fun resetReviewSession() {
        sessionClockAnchor.value = System.currentTimeMillis()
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
                sessionClockAnchor.value = System.currentTimeMillis()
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
                sessionClockAnchor.value = System.currentTimeMillis()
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
            busyMessage.value = null
            result.onSuccess { doc ->
                val startedOcr = if (settings.autoOcrAfterImport) {
                    ocrRepository?.enqueueBackgroundOcr(doc.id, OcrMode.MLKIT_OFFLINE) == true
                } else {
                    false
                }
                val suffix = if (startedOcr) " • Đang OCR nền..." else ""
                _events.send(
                    VocabEvent.ShowMessage(
                        "Đã thêm bài học \"${doc.title}\" (${doc.pageCount} trang)$suffix"
                    )
                )
                _events.send(VocabEvent.OpenDocument(doc.id, openReader = false))
            }.onFailure { err ->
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
            val result = docRepo.saveScannedDocument(
                title = FormatUtils.formatDateTimeTitle("English"),
                pageStreamProviders = imageUris.map { uri -> { contentResolver.openInputStream(uri) } },
                folderName = TextLessonPlanner.DEFAULT_ENGLISH_FOLDER,
                initialFilter = filter,
                autoDeskew = settings.autoEnhanceTextOnImport,
                qualityPreset = settings.pdfQualityPreset,
                onProgress = { cur, tot ->
                    busyMessage.value = "Đang xử lý ảnh $cur/$tot..."
                }
            )
            busyMessage.value = null
            result.onSuccess { doc ->
                val startedOcr = if (settings.autoOcrAfterImport) {
                    ocrRepository?.enqueueBackgroundOcr(doc.id, OcrMode.MLKIT_OFFLINE) == true
                } else {
                    false
                }
                val suffix = if (startedOcr) " • Đang OCR nền..." else ""
                _events.send(
                    VocabEvent.ShowMessage(
                        "Đã thêm bài học \"${doc.title}\" (${doc.pageCount} trang)$suffix"
                    )
                )
                _events.send(VocabEvent.OpenDocument(doc.id, openReader = false))
            }.onFailure { err ->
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
            val result = docRepo.saveScannedDocument(
                title = FormatUtils.formatDateTimeTitle("English"),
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
            busyMessage.value = null
            result.onSuccess { doc ->
                val startedOcr = if (settings.autoOcrAfterImport) {
                    ocrRepository?.enqueueBackgroundOcr(doc.id, OcrMode.MLKIT_OFFLINE) == true
                } else {
                    false
                }
                val suffix = if (startedOcr) " • Đang OCR nền..." else ""
                _events.send(
                    VocabEvent.ShowMessage(
                        "Đã lưu bài học \"${doc.title}\" (${doc.pageCount} trang)$suffix"
                    )
                )
                _events.send(VocabEvent.OpenDocument(doc.id, openReader = false))
            }.onFailure { err ->
                _events.send(VocabEvent.ShowMessage(err.message ?: "Không thể lưu trang sách vừa quét."))
            }
        }
    }

    fun deleteWord(item: VocabEntity) {
        viewModelScope.launch {
            vocabRepository.deleteWord(item.id)
            _events.send(VocabEvent.ShowMessage("Đã xóa \"${item.word}\""))
        }
    }

    fun answerFlashcard(item: VocabEntity, remembered: Boolean) {
        viewModelScope.launch {
            vocabRepository.recordReview(item.id, remembered)
            sessionReviewedIds.value = sessionReviewedIds.value + item.id
            val (rev, rem) = sessionStats.value
            sessionStats.value = (rev + 1) to (rem + if (remembered) 1 else 0)
        }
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

    private data class VocabFilterState(
        val searchQuery: String,
        val activeTab: StudyTab,
        val flashcardFilter: FlashcardFilter,
        val reviewedIds: Set<String>,
        val reviewedCount: Int,
        val rememberedCount: Int
    )

    companion object {
        fun factory(
            vocabRepository: VocabRepository,
            ttsManager: EnglishTtsManager,
            settingsDataStore: SettingsDataStore,
            exportsDir: File,
            documentRepository: DocumentRepository? = null,
            ocrDao: OcrDao? = null,
            ocrRepository: OcrRepository? = null,
            pdfImportHelper: PdfImportHelper? = null,
            englishTextLessonImporter: EnglishTextLessonImporter? = null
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
                    englishTextLessonImporter = englishTextLessonImporter
                ) as T
            }
        }
    }
}
