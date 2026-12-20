package com.smartscan.reader.ui.vocab

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.entity.VocabEntity
import com.smartscan.reader.data.repository.VocabRepository
import com.smartscan.reader.domain.export.VocabCsvExporter
import com.smartscan.reader.domain.tts.EnglishTtsManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

enum class VocabTab(val label: String) {
    LIST("Danh sách"),
    FLASHCARD("Ôn Flashcard")
}

enum class FlashcardFilter(val label: String) {
    DUE("Cần ôn"),
    ALL("Tất cả")
}

data class VocabUiState(
    val allItems: List<VocabEntity> = emptyList(),
    val filteredItems: List<VocabEntity> = emptyList(),
    val dueCount: Int = 0,
    val searchQuery: String = "",
    val activeTab: VocabTab = VocabTab.LIST,
    val flashcardFilter: FlashcardFilter = FlashcardFilter.DUE,
    val reviewQueue: List<VocabEntity> = emptyList(),
    val reviewedInSession: Int = 0,
    val rememberedInSession: Int = 0,
    val isLoading: Boolean = true
)

sealed interface VocabEvent {
    data class ShowMessage(val message: String) : VocabEvent
    data class ShareCsvFile(val filePath: String) : VocabEvent
}

class VocabViewModel(
    private val vocabRepository: VocabRepository,
    private val ttsManager: EnglishTtsManager,
    private val settingsDataStore: SettingsDataStore,
    private val exportsDir: File
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val activeTab = MutableStateFlow(VocabTab.LIST)
    private val flashcardFilter = MutableStateFlow(FlashcardFilter.DUE)
    private val sessionReviewedIds = MutableStateFlow<Set<String>>(emptySet())
    private val sessionStats = MutableStateFlow(0 to 0) // (reviewed, remembered)
    private val sessionClockAnchor = MutableStateFlow(System.currentTimeMillis())

    private val _events = MutableSharedFlow<VocabEvent>()
    val events: SharedFlow<VocabEvent> = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            settingsDataStore.settingsFlow.collect { settings ->
                ttsManager.setSpeechRate(settings.ttsSpeed)
                ttsManager.setAccent(settings.ttsAccent)
            }
        }
    }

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
        tabAndFilterFlow,
        sessionClockAnchor
    ) { allItems, filterState, nowAnchor ->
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
            allItems = allItems,
            filteredItems = filtered,
            dueCount = dueItems.size,
            searchQuery = filterState.searchQuery,
            activeTab = filterState.activeTab,
            flashcardFilter = filterState.flashcardFilter,
            reviewQueue = queue,
            reviewedInSession = filterState.reviewedCount,
            rememberedInSession = filterState.rememberedCount,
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

    fun selectTab(tab: VocabTab) {
        activeTab.value = tab
        if (tab == VocabTab.FLASHCARD) {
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
                _events.emit(VocabEvent.ShowMessage("Đã thêm từ \"${saved.word}\""))
            }.onFailure { err ->
                _events.emit(VocabEvent.ShowMessage(err.message ?: "Không thể lưu từ vựng."))
            }
        }
    }

    fun deleteWord(item: VocabEntity) {
        viewModelScope.launch {
            vocabRepository.deleteWord(item.id)
            _events.emit(VocabEvent.ShowMessage("Đã xóa \"${item.word}\""))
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
            VocabCsvExporter.exportToFile(
                items = items,
                outputDir = exportsDir,
                fileName = "smartscan_vocab_anki.csv"
            ).onSuccess { file ->
                _events.emit(VocabEvent.ShareCsvFile(file.absolutePath))
            }.onFailure { err ->
                _events.emit(VocabEvent.ShowMessage(err.message ?: "Không thể xuất file CSV."))
            }
        }
    }

    override fun onCleared() {
        ttsManager.stop()
        super.onCleared()
    }

    private data class VocabFilterState(
        val searchQuery: String,
        val activeTab: VocabTab,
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
            exportsDir: File
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return VocabViewModel(
                    vocabRepository = vocabRepository,
                    ttsManager = ttsManager,
                    settingsDataStore = settingsDataStore,
                    exportsDir = exportsDir
                ) as T
            }
        }
    }
}
