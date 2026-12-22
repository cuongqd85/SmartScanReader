package com.smartscan.reader.data.repository

import android.database.sqlite.SQLiteConstraintException
import com.smartscan.reader.data.local.dao.VocabDao
import com.smartscan.reader.data.local.entity.VocabEntity
import com.smartscan.reader.domain.study.VocabImportItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

enum class ReviewGrade(
    val quality: Int,
    val label: String
) {
    AGAIN(1, "Quên"),
    HARD(3, "Khó"),
    GOOD(4, "Tốt"),
    EASY(5, "Dễ")
}

data class Sm2ReviewResult(
    val reviewCount: Int,
    val nextReviewAt: Long,
    val easeFactor: Float,
    val intervalDays: Int,
    val lapses: Int,
    val delayMs: Long
)

data class VocabImportResult(
    val importedCount: Int,
    val skippedDuplicateCount: Int,
    val invalidRowCount: Int
)

/**
 * Bộ lập lịch ôn tập lặp lại ngắt quãng theo thuật toán SM-2 4 mức (Quên / Khó / Tốt / Dễ).
 */
object Sm2Scheduler {
    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 60L * MINUTE_MS
    const val DAY_MS = 24L * HOUR_MS
    const val DEFAULT_EASE_FACTOR = VocabEntity.DEFAULT_EASE_FACTOR
    const val MIN_EASE_FACTOR = 1.3f
    const val MAX_EASE_FACTOR = 3.5f

    fun compute(
        currentReviewCount: Int,
        easeFactor: Float = DEFAULT_EASE_FACTOR,
        intervalDays: Int = 0,
        lapses: Int = 0,
        grade: ReviewGrade,
        nowMillis: Long
    ): Sm2ReviewResult {
        val reps = currentReviewCount.coerceAtLeast(0)
        val ef = easeFactor.coerceIn(MIN_EASE_FACTOR, MAX_EASE_FACTOR)
        val prevInterval = intervalDays.coerceAtLeast(0)
        val curLapses = lapses.coerceAtLeast(0)

        return when (grade) {
            ReviewGrade.AGAIN -> {
                val delayMs = 10L * MINUTE_MS
                val nextEf = (ef - 0.20f).coerceAtLeast(MIN_EASE_FACTOR)
                Sm2ReviewResult(
                    reviewCount = 0,
                    nextReviewAt = nowMillis + delayMs,
                    easeFactor = roundEase(nextEf),
                    intervalDays = 0,
                    lapses = curLapses + 1,
                    delayMs = delayMs
                )
            }

            ReviewGrade.HARD -> {
                val newInterval = when {
                    reps == 0 -> 1
                    prevInterval <= 1 -> 2
                    else -> maxOf(prevInterval + 1, (prevInterval * 1.2f).roundToInt())
                }
                val delayMs = newInterval * DAY_MS
                val nextEf = (ef - 0.15f).coerceAtLeast(MIN_EASE_FACTOR)
                Sm2ReviewResult(
                    reviewCount = reps + 1,
                    nextReviewAt = nowMillis + delayMs,
                    easeFactor = roundEase(nextEf),
                    intervalDays = newInterval,
                    lapses = curLapses,
                    delayMs = delayMs
                )
            }

            ReviewGrade.GOOD -> {
                val newInterval = when {
                    reps == 0 -> 3
                    reps == 1 -> maxOf(6, prevInterval + 1)
                    else -> maxOf(prevInterval + 1, (maxOf(1, prevInterval) * ef).roundToInt())
                }
                val delayMs = newInterval * DAY_MS
                Sm2ReviewResult(
                    reviewCount = reps + 1,
                    nextReviewAt = nowMillis + delayMs,
                    easeFactor = roundEase(ef),
                    intervalDays = newInterval,
                    lapses = curLapses,
                    delayMs = delayMs
                )
            }

            ReviewGrade.EASY -> {
                val goodBase = when {
                    reps == 0 -> 3
                    reps == 1 -> maxOf(6, prevInterval + 1)
                    else -> maxOf(prevInterval + 1, (maxOf(1, prevInterval) * ef).roundToInt())
                }
                val newInterval = when {
                    reps == 0 -> 6
                    reps == 1 -> maxOf(10, goodBase + 2)
                    else -> maxOf(goodBase + 1, (maxOf(1, prevInterval) * ef * 1.3f).roundToInt())
                }
                val delayMs = newInterval * DAY_MS
                val nextEf = (ef + 0.15f).coerceAtMost(MAX_EASE_FACTOR)
                Sm2ReviewResult(
                    reviewCount = reps + 1,
                    nextReviewAt = nowMillis + delayMs,
                    easeFactor = roundEase(nextEf),
                    intervalDays = newInterval,
                    lapses = curLapses,
                    delayMs = delayMs
                )
            }
        }
    }

    fun formatIntervalLabel(delayMs: Long): String {
        val safeMs = delayMs.coerceAtLeast(MINUTE_MS)
        return when {
            safeMs < HOUR_MS -> "${(safeMs / MINUTE_MS).coerceAtLeast(1L)} phút"
            safeMs < DAY_MS -> "${(safeMs / HOUR_MS).coerceAtLeast(1L)} giờ"
            safeMs < 30L * DAY_MS -> "${(safeMs / DAY_MS).coerceAtLeast(1L)} ngày"
            safeMs < 365L * DAY_MS -> {
                val months = (safeMs.toDouble() / (30.0 * DAY_MS)).roundToInt().coerceAtLeast(1)
                "$months tháng"
            }
            else -> {
                val years = safeMs.toDouble() / (365.0 * DAY_MS)
                "${String.format(Locale.US, "%.1f", years)} năm"
            }
        }
    }

    fun previewLabels(entity: VocabEntity, nowMillis: Long = 0L): Map<ReviewGrade, String> {
        return ReviewGrade.entries.associateWith { grade ->
            val result = compute(
                currentReviewCount = entity.reviewCount,
                easeFactor = entity.easeFactor,
                intervalDays = entity.intervalDays,
                lapses = entity.lapses,
                grade = grade,
                nowMillis = nowMillis
            )
            formatIntervalLabel(result.delayMs)
        }
    }

    private fun roundEase(value: Float): Float {
        return ((value * 100f).roundToInt()) / 100f
    }
}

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
        try {
            val cleanWord = word.trim()
            val cleanMeaning = meaning.trim()
            if (cleanWord.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Từ vựng không được để trống."))
            }
            if (cleanMeaning.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Nghĩa của từ không được để trống."))
            }

            val normalized = VocabEntity.normalizeWord(cleanWord)
            val now = clock()
            val existing = vocabDao.findByWordIgnoreCase(cleanWord)
            val entity = if (existing != null) {
                existing.copy(
                    word = cleanWord,
                    normalizedWord = normalized,
                    meaning = cleanMeaning,
                    ipa = ipa.trim().ifEmpty { existing.ipa },
                    contextSentence = contextSentence.trim().ifEmpty { existing.contextSentence },
                    documentId = documentId ?: existing.documentId,
                    reviewCount = existing.reviewCount.coerceAtLeast(0)
                )
            } else {
                VocabEntity(
                    id = idGenerator(),
                    word = cleanWord,
                    normalizedWord = normalized,
                    meaning = cleanMeaning,
                    ipa = ipa.trim(),
                    contextSentence = contextSentence.trim(),
                    documentId = documentId,
                    createdAt = now,
                    reviewCount = 0,
                    nextReviewAt = now,
                    easeFactor = VocabEntity.DEFAULT_EASE_FACTOR,
                    intervalDays = 0,
                    lapses = 0
                )
            }
            try {
                vocabDao.upsert(entity)
                Result.success(entity)
            } catch (_: SQLiteConstraintException) {
                // Nếu luồng khác vừa chèn cùng normalizedWord, đọc lại và cập nhật gọn.
                val raced = vocabDao.findByWordIgnoreCase(cleanWord)
                    ?: return@withContext Result.failure(IllegalStateException("Không thể lưu từ vựng do xung đột dữ liệu."))
                val merged = raced.copy(
                    word = cleanWord,
                    normalizedWord = normalized,
                    meaning = cleanMeaning,
                    ipa = ipa.trim().ifEmpty { raced.ipa },
                    contextSentence = contextSentence.trim().ifEmpty { raced.contextSentence },
                    documentId = documentId ?: raced.documentId,
                    reviewCount = raced.reviewCount.coerceAtLeast(0)
                )
                vocabDao.upsert(merged)
                Result.success(merged)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    suspend fun recordReview(id: String, remembered: Boolean): Result<VocabEntity> {
        return recordReview(
            id = id,
            grade = if (remembered) ReviewGrade.GOOD else ReviewGrade.AGAIN
        )
    }

    suspend fun recordReview(id: String, grade: ReviewGrade): Result<VocabEntity> = withContext(Dispatchers.IO) {
        try {
            val existing = vocabDao.getById(id)
                ?: return@withContext Result.failure(IllegalArgumentException("Không tìm thấy từ vựng."))

            val now = clock()
            val scheduled = Sm2Scheduler.compute(
                currentReviewCount = existing.reviewCount.coerceAtLeast(0),
                easeFactor = existing.easeFactor,
                intervalDays = existing.intervalDays,
                lapses = existing.lapses,
                grade = grade,
                nowMillis = now
            )
            vocabDao.updateReviewProgress(
                id = id,
                reviewCount = scheduled.reviewCount,
                nextReviewAt = scheduled.nextReviewAt,
                easeFactor = scheduled.easeFactor,
                intervalDays = scheduled.intervalDays,
                lapses = scheduled.lapses
            )
            Result.success(
                existing.copy(
                    reviewCount = scheduled.reviewCount,
                    nextReviewAt = scheduled.nextReviewAt,
                    easeFactor = scheduled.easeFactor,
                    intervalDays = scheduled.intervalDays,
                    lapses = scheduled.lapses
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    suspend fun deleteWord(id: String) = withContext(Dispatchers.IO) {
        vocabDao.deleteById(id)
    }

    suspend fun importVocabItems(
        items: List<VocabImportItem>,
        initialInvalidRowCount: Int = 0
    ): VocabImportResult = withContext(Dispatchers.IO) {
        var invalidRows = initialInvalidRowCount.coerceAtLeast(0)
        var skippedInBatch = 0
        val seenInBatch = mutableSetOf<String>()
        val candidates = mutableListOf<VocabEntity>()
        val now = clock()

        for (item in items) {
            val cleanWord = item.word.trim()
            val cleanMeaning = item.meaning.trim()
            if (cleanWord.isEmpty() || cleanMeaning.isEmpty()) {
                invalidRows++
                continue
            }
            val key = VocabEntity.normalizeWord(cleanWord)
            if (!seenInBatch.add(key)) {
                skippedInBatch++
                continue
            }
            candidates.add(
                VocabEntity(
                    id = idGenerator(),
                    word = cleanWord,
                    normalizedWord = key,
                    meaning = cleanMeaning,
                    ipa = item.ipa.trim(),
                    contextSentence = item.contextSentence.trim(),
                    documentId = null,
                    createdAt = now + candidates.size, // giữ thứ tự ổn định
                    reviewCount = 0,
                    nextReviewAt = now,
                    easeFactor = VocabEntity.DEFAULT_EASE_FACTOR,
                    intervalDays = 0,
                    lapses = 0
                )
            )
        }

        val imported = vocabDao.insertIgnoringNormalizedDuplicates(candidates)
        val skippedDuplicates = skippedInBatch + (candidates.size - imported).coerceAtLeast(0)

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
        private const val MINUTE_MS = Sm2Scheduler.MINUTE_MS
        private const val DAY_MS = Sm2Scheduler.DAY_MS

        fun computeNextReviewSchedule(
            currentReviewCount: Int,
            remembered: Boolean,
            nowMillis: Long
        ): Pair<Int, Long> {
            val grade = if (remembered) ReviewGrade.GOOD else ReviewGrade.AGAIN
            val res = Sm2Scheduler.compute(
                currentReviewCount = currentReviewCount.coerceAtLeast(0),
                grade = grade,
                nowMillis = nowMillis
            )
            return res.reviewCount to res.nextReviewAt
        }
    }
}
