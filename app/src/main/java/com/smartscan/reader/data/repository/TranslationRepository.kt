package com.smartscan.reader.data.repository

import com.smartscan.reader.data.local.dao.OcrDao
import com.smartscan.reader.data.local.dao.TranslationDao
import com.smartscan.reader.data.local.entity.TranslationCacheEntity
import com.smartscan.reader.data.remote.GeminiClient
import com.smartscan.reader.domain.translate.HybridTranslationService
import com.smartscan.reader.domain.translate.SentenceExplanation
import com.smartscan.reader.domain.translate.TranslationProvider
import com.smartscan.reader.domain.translate.TranslationResult
import com.smartscan.reader.domain.translate.WordLookupResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

data class PageTranslationSummary(
    val translatedCount: Int,
    val cachedCount: Int,
    val failedCount: Int,
    val firstErrorMessage: String? = null
)

class TranslationRepository(
    private val ocrDao: OcrDao,
    private val translationDao: TranslationDao,
    private val translationService: HybridTranslationService,
    private val json: Json = GeminiClient.defaultJson(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val maxCacheEntries: Int = DEFAULT_MAX_CACHE_ENTRIES
) {

    suspend fun translateSentence(
        sentenceId: String?,
        sentence: String,
        paragraphContext: String,
        forceRefresh: Boolean = false
    ): Result<TranslationResult> = withContext(Dispatchers.IO) {
        val cleanSentence = sentence.trim()
        if (cleanSentence.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Không có nội dung câu để dịch."))
        }
        val contextHash = sha256(normalizeForHash(paragraphContext))
        val hashKey = computeCacheKey(KIND_SENTENCE, cleanSentence, contextHash)

        val cached = translationDao.getByHash(hashKey)
        val hasUsableCache = cached != null && cached.translatedText.isNotBlank()
        val shouldUpgradeOfflineCache = hasUsableCache &&
            cached.provider == TranslationProvider.MLKIT_OFFLINE &&
            translationService.hasConfiguredOnlineAi()

        if (!forceRefresh && hasUsableCache && !shouldUpgradeOfflineCache) {
            if (sentenceId != null) {
                ocrDao.updateSentenceTranslation(sentenceId, cached.translatedText)
            }
            return@withContext Result.success(
                TranslationResult(
                    translatedText = cached.translatedText,
                    provider = cached.provider,
                    fromCache = true
                )
            )
        }

        val serviceResult = try {
            translationService.translateSentence(cleanSentence, paragraphContext)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }

        if (serviceResult.isSuccess) {
            val result = serviceResult.getOrThrow()
            translationDao.upsertTranslationPreservingExplanation(
                hashKey = hashKey,
                sourceText = cleanSentence,
                contextHash = contextHash,
                translatedText = result.translatedText,
                provider = result.provider,
                updatedAt = clock()
            )
            pruneIfNeeded()
            if (sentenceId != null) {
                ocrDao.updateSentenceTranslation(sentenceId, result.translatedText)
            }
            return@withContext Result.success(result)
        }

        // Nếu đang nâng cấp bản dịch offline mà AI lỗi tạm thời (mất mạng), vẫn trả lại bản cache offline.
        if (!forceRefresh && shouldUpgradeOfflineCache && cached != null) {
            if (sentenceId != null) {
                ocrDao.updateSentenceTranslation(sentenceId, cached.translatedText)
            }
            return@withContext Result.success(
                TranslationResult(
                    translatedText = cached.translatedText,
                    provider = cached.provider,
                    fromCache = true,
                    fallbackNote = "AI tạm không khả dụng — đang dùng bản dịch Offline đã lưu."
                )
            )
        }

        serviceResult
    }

    suspend fun translateParagraph(
        paragraphId: String?,
        paragraphText: String,
        forceRefresh: Boolean = false
    ): Result<TranslationResult> = withContext(Dispatchers.IO) {
        val cleanParagraph = paragraphText.trim()
        if (cleanParagraph.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Không có nội dung khổ văn để dịch."))
        }
        val hashKey = computeCacheKey(KIND_PARAGRAPH, cleanParagraph, "")

        val cached = translationDao.getByHash(hashKey)
        val hasUsableCache = cached != null && cached.translatedText.isNotBlank()
        val shouldUpgradeOfflineCache = hasUsableCache &&
            cached.provider == TranslationProvider.MLKIT_OFFLINE &&
            translationService.hasConfiguredOnlineAi()

        if (!forceRefresh && hasUsableCache && !shouldUpgradeOfflineCache) {
            if (paragraphId != null) {
                ocrDao.updateParagraphTranslationAndFts(paragraphId, cached.translatedText)
            }
            return@withContext Result.success(
                TranslationResult(
                    translatedText = cached.translatedText,
                    provider = cached.provider,
                    fromCache = true
                )
            )
        }

        val serviceResult = try {
            translationService.translateParagraph(cleanParagraph)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }

        if (serviceResult.isSuccess) {
            val result = serviceResult.getOrThrow()
            translationDao.upsertTranslationPreservingExplanation(
                hashKey = hashKey,
                sourceText = cleanParagraph,
                contextHash = "",
                translatedText = result.translatedText,
                provider = result.provider,
                updatedAt = clock()
            )
            pruneIfNeeded()
            if (paragraphId != null) {
                ocrDao.updateParagraphTranslationAndFts(paragraphId, result.translatedText)
            }
            return@withContext Result.success(result)
        }

        if (!forceRefresh && shouldUpgradeOfflineCache && cached != null) {
            if (paragraphId != null) {
                ocrDao.updateParagraphTranslationAndFts(paragraphId, cached.translatedText)
            }
            return@withContext Result.success(
                TranslationResult(
                    translatedText = cached.translatedText,
                    provider = cached.provider,
                    fromCache = true,
                    fallbackNote = "AI tạm không khả dụng — đang dùng bản dịch Offline đã lưu."
                )
            )
        }

        serviceResult
    }

    suspend fun translatePageParagraphs(
        paragraphs: List<ParagraphWithSentences>,
        skipAlreadyTranslated: Boolean = true,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<PageTranslationSummary> = withContext(Dispatchers.IO) {
        val targets = if (skipAlreadyTranslated) {
            paragraphs.filter { it.paragraph.translatedText.isNullOrBlank() }
        } else {
            paragraphs
        }

        if (targets.isEmpty()) {
            return@withContext Result.success(
                PageTranslationSummary(translatedCount = 0, cachedCount = 0, failedCount = 0)
            )
        }

        var translated = 0
        var cached = 0
        var failed = 0
        var firstError: String? = null

        targets.forEachIndexed { idx, item ->
            currentCoroutineContext().ensureActive()
            onProgress(idx + 1, targets.size)
            translateParagraph(
                paragraphId = item.paragraph.id,
                paragraphText = item.paragraph.text,
                forceRefresh = !skipAlreadyTranslated
            ).onSuccess { res ->
                translated++
                if (res.fromCache) cached++
            }.onFailure { err ->
                failed++
                if (firstError == null) {
                    firstError = err.message ?: "Lỗi dịch khổ văn"
                }
            }
        }

        if (translated == 0 && failed > 0) {
            return@withContext Result.failure(
                IllegalStateException(firstError ?: "Không thể dịch trang này.")
            )
        }

        Result.success(
            PageTranslationSummary(
                translatedCount = translated,
                cachedCount = cached,
                failedCount = failed,
                firstErrorMessage = firstError
            )
        )
    }

    suspend fun explainSentence(
        sentenceId: String?,
        sentence: String,
        paragraphContext: String,
        forceRefresh: Boolean = false
    ): Result<SentenceExplanation> = withContext(Dispatchers.IO) {
        val cleanSentence = sentence.trim()
        if (cleanSentence.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Không có câu để phân tích."))
        }
        val contextHash = sha256(normalizeForHash(paragraphContext))
        val hashKey = computeCacheKey(KIND_SENTENCE, cleanSentence, contextHash)

        if (!forceRefresh) {
            val cached = translationDao.getByHash(hashKey)
            val cachedJson = cached?.explanationJson
            if (!cachedJson.isNullOrBlank()) {
                val parsed = parseExplanationJson(cachedJson)
                if (parsed != null) {
                    if (sentenceId != null) {
                        ocrDao.updateSentenceExplanation(sentenceId, cachedJson)
                        if (parsed.translation.isNotBlank()) {
                            ocrDao.updateSentenceTranslation(sentenceId, parsed.translation)
                        }
                    }
                    return@withContext Result.success(parsed)
                }
            }
        }

        val serviceResult = try {
            translationService.explainSentenceForLearnerWithProvider(cleanSentence, paragraphContext)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }

        serviceResult.map { (explanation, provider) ->
            val encoded = json.encodeToString(explanation)
            translationDao.upsertExplanationPreservingTranslation(
                hashKey = hashKey,
                sourceText = cleanSentence,
                contextHash = contextHash,
                translatedText = explanation.translation,
                explanationJson = encoded,
                provider = provider,
                updatedAt = clock()
            )
            pruneIfNeeded()
            if (sentenceId != null) {
                ocrDao.updateSentenceExplanation(sentenceId, encoded)
                if (explanation.translation.isNotBlank()) {
                    ocrDao.updateSentenceTranslation(sentenceId, explanation.translation)
                }
            }
            explanation
        }
    }

    suspend fun lookupWordInContext(
        word: String,
        sentence: String,
        forceRefresh: Boolean = false
    ): Result<WordLookupResult> = withContext(Dispatchers.IO) {
        val cleanWord = word.trim()
        if (cleanWord.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Từ cần tra đang trống."))
        }
        val contextHash = sha256(normalizeForHash(sentence))
        val hashKey = computeCacheKey(KIND_WORD, cleanWord.lowercase(), contextHash)

        val cached = translationDao.getByHash(hashKey)
        val cachedParsed = cached?.explanationJson?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { json.decodeFromString<WordLookupResult>(raw) }.getOrNull()
        }
        val shouldUpgradeOffline = cachedParsed != null &&
            cached.provider == TranslationProvider.MLKIT_OFFLINE &&
            translationService.hasConfiguredOnlineAi()

        if (!forceRefresh && cachedParsed != null && !shouldUpgradeOffline) {
            return@withContext Result.success(cachedParsed)
        }

        val serviceResult = try {
            translationService.lookupWordInContext(cleanWord, sentence)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }

        if (serviceResult.isSuccess) {
            val (lookup, provider) = serviceResult.getOrThrow()
            val encoded = json.encodeToString(lookup)
            translationDao.upsert(
                TranslationCacheEntity(
                    hashKey = hashKey,
                    sourceText = cleanWord,
                    contextHash = contextHash,
                    translatedText = lookup.meaning,
                    explanationJson = encoded,
                    provider = provider,
                    updatedAt = clock()
                )
            )
            pruneIfNeeded()
            return@withContext Result.success(lookup)
        }

        if (!forceRefresh && shouldUpgradeOffline && cachedParsed != null) {
            return@withContext Result.success(cachedParsed)
        }

        serviceResult.map { it.first }
    }

    private suspend fun pruneIfNeeded() {
        val limit = maxCacheEntries.coerceAtLeast(1)
        if (translationDao.count() > limit) {
            translationDao.pruneOldEntries(limit)
        }
    }

    fun parseExplanationJson(rawJson: String?): SentenceExplanation? {
        if (rawJson.isNullOrBlank()) return null
        return runCatching { json.decodeFromString<SentenceExplanation>(rawJson) }.getOrNull()
    }

    suspend fun getCacheCount(): Int = withContext(Dispatchers.IO) {
        translationDao.count()
    }

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        translationDao.deleteAll()
    }

    companion object {
        const val DEFAULT_MAX_CACHE_ENTRIES = 5_000
        private const val KIND_SENTENCE = "sentence"
        private const val KIND_PARAGRAPH = "paragraph"
        private const val KIND_WORD = "word"
        private val WHITESPACE_REGEX = Regex("""\s+""")

        fun normalizeForHash(text: String): String {
            return text.trim().replace(WHITESPACE_REGEX, " ")
        }

        fun computeCacheKey(kind: String, sourceText: String, contextHash: String): String {
            val normalized = normalizeForHash(sourceText)
            return sha256("$kind|$normalized|$contextHash")
        }

        fun sha256(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
            return buildString(bytes.size * 2) {
                for (b in bytes) {
                    val v = b.toInt() and 0xFF
                    append(HEX_CHARS[v ushr 4])
                    append(HEX_CHARS[v and 0x0F])
                }
            }
        }

        private const val HEX_CHARS = "0123456789abcdef"
    }
}
