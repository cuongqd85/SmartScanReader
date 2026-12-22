package com.smartscan.reader.data.repository

import com.smartscan.reader.data.local.dao.VocabDao
import com.smartscan.reader.data.local.entity.VocabEntity
import com.smartscan.reader.domain.study.VocabImportItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VocabRepositoryTest {

    private class FakeVocabDao : VocabDao {
        private val state = MutableStateFlow<Map<String, VocabEntity>>(emptyMap())

        override fun observeAll(): Flow<List<VocabEntity>> = state.map { map ->
            map.values.sortedByDescending { it.createdAt }
        }

        override fun observeDueForReview(nowMillis: Long): Flow<List<VocabEntity>> = state.map { map ->
            map.values.filter { it.nextReviewAt <= nowMillis }.sortedBy { it.nextReviewAt }
        }

        override fun observeByDocument(documentId: String): Flow<List<VocabEntity>> = state.map { map ->
            map.values.filter { it.documentId == documentId }
        }

        override suspend fun getById(id: String): VocabEntity? = state.value[id]

        override suspend fun findByNormalizedWord(normalizedWord: String): VocabEntity? {
            return state.value.values.firstOrNull { it.normalizedWord == normalizedWord }
        }

        override suspend fun getAllNormalizedWords(): List<String> {
            return state.value.values.map { it.normalizedWord }
        }

        override suspend fun getAll(): List<VocabEntity> = state.value.values.sortedByDescending { it.createdAt }

        var failOnUpsert: Throwable? = null
        var upsertAllCalls: Int = 0

        override suspend fun upsert(entry: VocabEntity) {
            failOnUpsert?.let { throw it }
            state.value = state.value + (entry.id to entry)
        }

        override suspend fun upsertAll(entries: List<VocabEntity>) {
            upsertAllCalls++
            val next = state.value.toMutableMap()
            entries.forEach { next[it.id] = it }
            state.value = next
        }

        override suspend fun deleteById(id: String) {
            state.value = state.value - id
        }

        override suspend fun updateReviewProgress(
            id: String,
            reviewCount: Int,
            nextReviewAt: Long,
            easeFactor: Float,
            intervalDays: Int,
            lapses: Int
        ) {
            val current = state.value[id] ?: return
            state.value = state.value + (
                id to current.copy(
                    reviewCount = reviewCount,
                    nextReviewAt = nextReviewAt,
                    easeFactor = easeFactor,
                    intervalDays = intervalDays,
                    lapses = lapses
                )
            )
        }

        override suspend fun count(): Int = state.value.size
    }

    @Test
    fun saveWordDeduplicatesIgnoreCaseAndPreservesExistingIpa() = runTest {
        val dao = FakeVocabDao()
        var seq = 0
        val repo = VocabRepository(
            vocabDao = dao,
            idGenerator = { "id_${++seq}" },
            clock = { 10_000L }
        )

        val first = repo.saveWord(
            word = "Ephemeral",
            meaning = "ngắn ngủi",
            ipa = "/ɪˈfem.ər.əl/",
            contextSentence = "Fame is often ephemeral.",
            documentId = "doc_1"
        ).getOrThrow()

        val updated = repo.saveWord(
            word = "ephemeral",
            meaning = "phù du, ngắn ngủi",
            ipa = "",
            contextSentence = ""
        ).getOrThrow()

        assertEquals(first.id, updated.id)
        assertEquals("ephemeral", updated.normalizedWord)
        assertEquals(1, repo.count())
        assertEquals("phù du, ngắn ngủi", updated.meaning)
        assertEquals("/ɪˈfem.ər.əl/", updated.ipa)
        assertEquals("Fame is often ephemeral.", updated.contextSentence)
        assertEquals("doc_1", updated.documentId)
    }

    @Test
    fun recordReviewUpdatesSm2FourGradeIntervalsAndClampsNegativeReviewCount() = runTest {
        val dao = FakeVocabDao()
        val now = 1_000_000L
        val dayMs = Sm2Scheduler.DAY_MS
        val repo = VocabRepository(
            vocabDao = dao,
            idGenerator = { "v1" },
            clock = { now }
        )

        val saved = repo.saveWord("insight", "sự thấu hiểu").getOrThrow()
        assertEquals(0, saved.reviewCount)
        assertEquals(2.5f, saved.easeFactor, 0.001f)
        val previews = Sm2Scheduler.previewLabels(saved, now)
        assertEquals("10 phút", previews[ReviewGrade.AGAIN])
        assertEquals("1 ngày", previews[ReviewGrade.HARD])
        assertEquals("3 ngày", previews[ReviewGrade.GOOD])
        assertEquals("6 ngày", previews[ReviewGrade.EASY])

        // Nhấn GOOD lần 1 -> +3 ngày, giữ ease 2.5
        val r1 = repo.recordReview(saved.id, ReviewGrade.GOOD).getOrThrow()
        assertEquals(1, r1.reviewCount)
        assertEquals(3, r1.intervalDays)
        assertEquals(now + 3 * dayMs, r1.nextReviewAt)

        // Nhấn EASY lần 2 -> interval tăng mạnh, easeFactor tăng
        val r2 = repo.recordReview(saved.id, ReviewGrade.EASY).getOrThrow()
        assertEquals(2, r2.reviewCount)
        assertTrue(r2.intervalDays >= 10)
        assertTrue(r2.easeFactor > r1.easeFactor)

        // Nhấn HARD lần 3 -> easeFactor giảm nhẹ nhưng vẫn >= 1.3
        val r3 = repo.recordReview(saved.id, ReviewGrade.HARD).getOrThrow()
        assertEquals(3, r3.reviewCount)
        assertTrue(r3.easeFactor < r2.easeFactor && r3.easeFactor >= Sm2Scheduler.MIN_EASE_FACTOR)

        // Quên ("AGAIN") -> reset reviewCount = 0, intervalDays = 0, lapses++ và hẹn 10 phút
        val reset = repo.recordReview(saved.id, ReviewGrade.AGAIN).getOrThrow()
        assertEquals(0, reset.reviewCount)
        assertEquals(0, reset.intervalDays)
        assertEquals(1, reset.lapses)
        assertEquals(now + 10 * Sm2Scheduler.MINUTE_MS, reset.nextReviewAt)

        // DB cũ lỡ có reviewCount âm -> phải coerceAtLeast(0)
        dao.upsert(saved.copy(id = "neg", word = "negative", normalizedWord = "negative", reviewCount = -5))
        val negRes = repo.recordReview("neg", ReviewGrade.HARD).getOrThrow()
        assertEquals(1, negRes.reviewCount)
    }

    @Test
    fun saveWordWrapsDatabaseErrorInRunCatching() = runTest {
        val dao = FakeVocabDao().apply { failOnUpsert = IllegalStateException("disk full") }
        val repo = VocabRepository(vocabDao = dao, idGenerator = { "id1" }, clock = { 10L })
        val result = repo.saveWord("resilient", "kiên cường")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("disk full") == true)
    }

    @Test
    fun importVocabItems_usesBatchUpsertAndSkipsDuplicatesAndBlankRows() = runTest {
        val dao = FakeVocabDao()
        var seq = 0
        val repo = VocabRepository(
            vocabDao = dao,
            idGenerator = { "imp_${++seq}" },
            clock = { 50_000L }
        )

        repo.saveWord("Resilient", "kiên cường").getOrThrow()

        val result = repo.importVocabItems(
            items = listOf(
                VocabImportItem(word = "resilient", meaning = "bền bỉ"), // trùng DB (ignoreCase)
                VocabImportItem(word = "eloquent", meaning = "hùng hồn", ipa = "/ˈel.ə.kwənt/"),
                VocabImportItem(word = "Eloquent", meaning = "khéo nói"), // trùng trong chính batch
                VocabImportItem(word = "   ", meaning = "trống từ"),
                VocabImportItem(word = "insight", meaning = "sự thấu hiểu")
            ),
            initialInvalidRowCount = 1
        )

        assertEquals(2, result.importedCount)
        assertEquals(2, result.skippedDuplicateCount)
        assertEquals(2, result.invalidRowCount)
        assertEquals(3, repo.count())
        assertEquals(1, dao.upsertAllCalls)
        // Không ghi đè nghĩa cũ của từ đã tồn tại
        assertEquals("kiên cường", dao.findByWordIgnoreCase("resilient")?.meaning)
    }
}
