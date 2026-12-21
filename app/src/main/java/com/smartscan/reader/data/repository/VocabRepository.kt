package com.smartscan.reader.data.repository

import com.smartscan.reader.data.local.dao.VocabDao
import com.smartscan.reader.data.local.entity.VocabEntity
import com.smartscan.reader.domain.study.VocabImportItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

data class VocabImportResult(
    val importedCount: Int,
    val skippedDuplicateCount: Int,
    val invalidRowCount: Int
)

class VocabRepository(
    private val vocabDao: VocabDao,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val clock: () -> Long = { System.currentTimeMillis() }
) {

    fun observeAll(): Flow<List<VocabEntity>> = vocabDao.observeAll()

    fun observeDueForReview(nowMillis: Long = clock()): Flow<List<VocabEntity>> {
        return vocabDao.observeDueForReview(nowMillis)
    }

    suspend fun getAll(): List<VocabEntity> = withContext(Dispatchers.IO) {
        vocabDao.getAll()
    }

    suspend fun saveWord(
        word: String,
        meaning: String,
        ipa: String = "",
        contextSentence: String = "",
        documentId: String? = null
    ): Result<VocabEntity> = withContext(Dispatchers.IO) {
        val cleanWord = word.trim()
        val cleanMeaning = meaning.trim()
        if (cleanWord.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Từ vựng không được để trống."))
        }
        if (cleanMeaning.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Nghĩa của từ không được để trống."))
        }

        val now = clock()
        val existing = vocabDao.findByWordIgnoreCase(cleanWord)
        val entity = if (existing != null) {
            existing.copy(
                word = cleanWord,
                meaning = cleanMeaning,
                ipa = ipa.trim().ifEmpty { existing.ipa },
                contextSentence = contextSentence.trim().ifEmpty { existing.contextSentence },
                documentId = documentId ?: existing.documentId
            )
        } else {
            VocabEntity(
                id = idGenerator(),
                word = cleanWord,
                meaning = cleanMeaning,
                ipa = ipa.trim(),
                contextSentence = contextSentence.trim(),
                documentId = documentId,
                createdAt = now,
                reviewCount = 0,
                nextReviewAt = now
            )
        }
        vocabDao.upsert(entity)
        Result.success(entity)
    }

    suspend fun recordReview(id: String, remembered: Boolean): Result<VocabEntity> = withContext(Dispatchers.IO) {
        val existing = vocabDao.getById(id)
            ?: return@withContext Result.failure(IllegalArgumentException("Không tìm thấy từ vựng."))

        val now = clock()
        val (newCount, nextReviewAt) = computeNextReviewSchedule(
            currentReviewCount = existing.reviewCount,
            remembered = remembered,
            nowMillis = now
        )
        vocabDao.updateReviewProgress(
            id = id,
            reviewCount = newCount,
            nextReviewAt = nextReviewAt
        )
        Result.success(
            existing.copy(
                reviewCount = newCount,
                nextReviewAt = nextReviewAt
            )
        )
    }

    suspend fun deleteWord(id: String) = withContext(Dispatchers.IO) {
        vocabDao.deleteById(id)
    }

    suspend fun importVocabItems(
        items: List<VocabImportItem>,
        initialInvalidRowCount: Int = 0
    ): VocabImportResult = withContext(Dispatchers.IO) {
        val existingWordsLower = vocabDao.getAll()
            .map { it.word.trim().lowercase(Locale.ROOT) }
            .toMutableSet()
        var imported = 0
        var skippedDuplicates = 0
        var invalidRows = initialInvalidRowCount.coerceAtLeast(0)
        val now = clock()

        for (item in items) {
            val cleanWord = item.word.trim()
            val cleanMeaning = item.meaning.trim()
            if (cleanWord.isEmpty() || cleanMeaning.isEmpty()) {
                invalidRows++
                continue
            }
            val key = cleanWord.lowercase(Locale.ROOT)
            if (key in existingWordsLower) {
                skippedDuplicates++
                continue
            }
            val entity = VocabEntity(
                id = idGenerator(),
                word = cleanWord,
                meaning = cleanMeaning,
                ipa = item.ipa.trim(),
                contextSentence = item.contextSentence.trim(),
                documentId = null,
                createdAt = now + imported, // giữ thứ tự ổn định
                reviewCount = 0,
                nextReviewAt = now
            )
            vocabDao.upsert(entity)
            existingWordsLower.add(key)
            imported++
        }

        VocabImportResult(
            importedCount = imported,
            skippedDuplicateCount = skippedDuplicates,
            invalidRowCount = invalidRows
        )
    }

    suspend fun count(): Int = withContext(Dispatchers.IO) {
        vocabDao.count()
    }

    companion object {
        private const val MINUTE_MS = 60_000L
        private const val DAY_MS = 24L * 60L * 60L * 1000L
        private val REVIEW_INTERVAL_DAYS = listOf(1L, 3L, 7L, 14L, 30L)

        fun computeNextReviewSchedule(
            currentReviewCount: Int,
            remembered: Boolean,
            nowMillis: Long
        ): Pair<Int, Long> {
            return if (remembered) {
                val newCount = currentReviewCount + 1
                val intervalDays = REVIEW_INTERVAL_DAYS.getOrElse(newCount - 1) { REVIEW_INTERVAL_DAYS.last() }
                newCount to (nowMillis + intervalDays * DAY_MS)
            } else {
                0 to (nowMillis + 10L * MINUTE_MS)
            }
        }
    }
}
