package com.smartscan.reader.ui.vocab

import androidx.lifecycle.ViewModelStore
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.SourceType
import com.smartscan.reader.data.local.entity.VocabEntity
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.ReviewGrade
import com.smartscan.reader.data.repository.VocabRepository
import com.smartscan.reader.testutil.MainDispatcherRule
import com.smartscan.reader.testutil.TestDocumentDao
import com.smartscan.reader.testutil.TestOcrDao
import com.smartscan.reader.testutil.TestVocabDao
import com.smartscan.reader.testutil.createFakePdfBuilder
import com.smartscan.reader.testutil.createTestSettingsDataStore
import com.smartscan.reader.testutil.createTestTtsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class VocabViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun lessonFilter_sm2Answer_doubleTapGuard_and_streakTrackingWork() = runTest {
        val docDao = TestDocumentDao()
        val ocrDao = TestOcrDao(docDao)
        val vocabDao = TestVocabDao()
        val settingsStore = createTestSettingsDataStore(tempFolder.newFile("vocab_vm.preferences_pb"))
        val tts = createTestTtsManager()
        val now = 1_000_000L
        val today = 20_500L

        docDao.upsertDocument(
            DocumentEntity("lesson_a", "Deep Focus", "/a.pdf", "", 1, SourceType.IMPORT, "Tiếng Anh", now, now)
        )
        vocabDao.upsertAll(
            listOf(
                VocabEntity("w1", "resilient", meaning = "kiên cường", documentId = "lesson_a", createdAt = 1L, nextReviewAt = now - 100L),
                VocabEntity("w2", "eloquent", meaning = "hùng hồn", documentId = null, createdAt = 2L, reviewCount = 3, intervalDays = 14, nextReviewAt = now + 50_000L),
                VocabEntity("w3", "insight", meaning = "thấu hiểu", documentId = "lesson_a", createdAt = 3L, nextReviewAt = now - 50L)
            )
        )

        val vm = VocabViewModel(
            vocabRepository = VocabRepository(vocabDao, clock = { now }),
            ttsManager = tts,
            settingsDataStore = settingsStore,
            exportsDir = tempFolder.newFolder("vocab_exports"),
            documentRepository = DocumentRepository(docDao, tempFolder.newFolder("vocab_docs"), createFakePdfBuilder()),
            ocrDao = ocrDao,
            clock = { now },
            todayEpochDayProvider = { today }
        )
        val vmStore = ViewModelStore()
        vmStore.put("vocab", vm)
        val collectJob = launch { vm.uiState.collect() }
        try {
            val initial = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { !it.isLoading && it.allItems.size == 3 }
                }
            }
            assertEquals(2, initial.dueCount)
            assertEquals(1, initial.masteredCount)
            assertEquals(0, initial.streakDays)
            assertEquals(2, initial.lessonFilterOptions.size)

            vm.selectLessonFilter("lesson_a")
            val filtered = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { it.selectedLessonFilterId == "lesson_a" && it.filteredItems.size == 2 }
                }
            }
            assertEquals(2, filtered.reviewQueue.size)

            val firstCard = filtered.reviewQueue.first()
            vm.answerFlashcard(firstCard, ReviewGrade.GOOD)
            vm.answerFlashcard(firstCard, ReviewGrade.EASY) // double-tap bị chặn / không nhân đôi

            val afterAnswer = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first {
                        it.reviewedInSession == 1 && it.streakDays == 1 && !it.isAnsweringCard
                    }
                }
            }
            assertEquals(1, afterAnswer.rememberedInSession)
            assertEquals(1, afterAnswer.dueCount)
            assertEquals(3, vocabDao.getById(firstCard.id)?.intervalDays)

            vm.selectLessonFilter(VOCAB_FILTER_UNASSIGNED)
            val unassigned = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { it.selectedLessonFilterId == VOCAB_FILTER_UNASSIGNED }
                }
            }
            assertEquals(1, unassigned.filteredItems.size)
            assertEquals("eloquent", unassigned.filteredItems.first().word)

            vm.importEnglishFromUrl("https://example.com/article")
            val msgEvent = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(3_000L) { vm.events.first() }
            }
            assertTrue(msgEvent is VocabEvent.ShowMessage)
        } finally {
            collectJob.cancel()
            vmStore.clear()
            tts.shutdown()
        }
    }
}
