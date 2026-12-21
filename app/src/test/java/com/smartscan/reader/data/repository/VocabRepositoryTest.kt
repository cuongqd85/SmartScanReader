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

        override suspend fun findByWordIgnoreCase(word: String): VocabEntity? {
            return state.value.values.firstOrNull { it.word.equals(word, ignoreCase = true) }
        }

        override suspend fun getAll(): List<VocabEntity> = state.value.values.sortedByDescending { it.createdAt }

        override suspend fun upsert(entry: VocabEntity) {
            state.value = state.value + (entry.id to entry)
        }

        override suspend fun deleteById(id: String) {
            state.value = state.value - id
        }

        override suspend fun updateReviewProgress(id: String, reviewCount: Int, nextReviewAt: Long) {
            val current = state.value[id] ?: return
            state.value = state.value + (id to current.copy(reviewCount = reviewCount, nextReviewAt = nextReviewAt))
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
        assertEquals(1, repo.count())
        assertEquals("phù du, ngắn ngủi", updated.meaning)
        assertEquals("/ɪˈfem.ər.əl/", updated.ipa)
        assertEquals("Fame is often ephemeral.", updated.contextSentence)
        assertEquals("doc_1", updated.documentId)
    }

    @Test
    fun recordReviewUpdatesSpacedRepetitionIntervals() = runTest {
        val dao = FakeVocabDao()
        val now = 1_000_000L
        val dayMs = 24L * 60L * 60L * 1000L
        val repo = VocabRepository(
            vocabDao = dao,
            idGenerator = { "v1" },
            clock = { now }
        )

        val saved = repo.saveWord("insight", "sự thấu hiểu").getOrThrow()
        assertEquals(0, saved.reviewCount)

        // Nhớ lần 1 -> +1 ngày
        val r1 = repo.recordReview(saved.id, remembered = true).getOrThrow()
        assertEquals(1, r1.reviewCount)
        assertEquals(now + 1 * dayMs, r1.nextReviewAt)

        // Nhớ lần 2 -> +3 ngày
        val r2 = repo.recordReview(saved.id, remembered = true).getOrThrow()
        assertEquals(2, r2.reviewCount)
        assertEquals(now + 3 * dayMs, r2.nextReviewAt)

        // Quên ("Ôn lại") -> reset count = 0 và hẹn sau 10 phút
        val reset = repo.recordReview(saved.id, remembered = false).getOrThrow()
        assertEquals(0, reset.reviewCount)
        assertTrue(reset.nextReviewAt > now && reset.nextReviewAt < now + dayMs)
    }

    @Test
    fun importVocabItems_skipsDuplicatesAndBlankRows() = runTest {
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
        // Không ghi đè nghĩa cũ của từ đã tồn tại
        assertEquals("kiên cường", dao.findByWordIgnoreCase("resilient")?.meaning)
    }
}
