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
    private val clock: () -> Long = { System.currentTimeMillis() }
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

        if (!forceRefresh) {
            val cached = translationDao.getByHash(hashKey)
            if (cached != null && cached.translatedText.isNotBlank()) {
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
        }

        translationService.translateSentence(cleanSentence, paragraphContext).onSuccess { result ->
            val existing = translationDao.getByHash(hashKey)
            translationDao.upsert(
                TranslationCacheEntity(
                    hashKey = hashKey,
                    sourceText = cleanSentence,
                    contextHash = contextHash,
                    translatedText = result.translatedText,
                    explanationJson = existing?.explanationJson,
                    provider = result.provider,
                    updatedAt = clock()
                )
            )
            if (sentenceId != null) {
                ocrDao.updateSentenceTranslation(sentenceId, result.translatedText)
            }
        }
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

        if (!forceRefresh) {
            val cached = translationDao.getByHash(hashKey)
            if (cached != null && cached.translatedText.isNotBlank()) {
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
        }

        translationService.translateParagraph(cleanParagraph).onSuccess { result ->
            translationDao.upsert(
                TranslationCacheEntity(
                    hashKey = hashKey,
                    sourceText = cleanParagraph,
                    contextHash = "",
                    translatedText = result.translatedText,
                    explanationJson = null,
                    provider = result.provider,
                    updatedAt = clock()
                )
            )
            if (paragraphId != null) {
                ocrDao.updateParagraphTranslationAndFts(paragraphId, result.translatedText)
            }
        }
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

        translationService.explainSentenceForLearner(cleanSentence, paragraphContext).onSuccess { explanation ->
            val encoded = json.encodeToString(explanation)
            val existing = translationDao.getByHash(hashKey)
            val bestTranslation = explanation.translation.ifBlank { existing?.translatedText.orEmpty() }
            translationDao.upsert(
                TranslationCacheEntity(
                    hashKey = hashKey,
                    sourceText = cleanSentence,
                    contextHash = contextHash,
                    translatedText = bestTranslation,
                    explanationJson = encoded,
                    provider = TranslationProvider.GEMINI,
                    updatedAt = clock()
                )
            )
            if (sentenceId != null) {
                ocrDao.updateSentenceExplanation(sentenceId, encoded)
                if (bestTranslation.isNotBlank()) {
                    ocrDao.updateSentenceTranslation(sentenceId, bestTranslation)
                }
            }
        }
    }

    suspend fun lookupWordInContext(
        word: String,
        sentence: String
    ): Result<WordLookupResult> = withContext(Dispatchers.IO) {
        val cleanWord = word.trim()
        if (cleanWord.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Từ cần tra đang trống."))
        }
        val contextHash = sha256(normalizeForHash(sentence))
        val hashKey = computeCacheKey(KIND_WORD, cleanWord.lowercase(), contextHash)

        val cached = translationDao.getByHash(hashKey)
        val cachedJson = cached?.explanationJson
        if (!cachedJson.isNullOrBlank()) {
            val parsed = runCatching { json.decodeFromString<WordLookupResult>(cachedJson) }.getOrNull()
            if (parsed != null) {
                return@withContext Result.success(parsed)
            }
        }

        translationService.lookupWordInContext(cleanWord, sentence).map { (lookup, provider) ->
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
            lookup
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
