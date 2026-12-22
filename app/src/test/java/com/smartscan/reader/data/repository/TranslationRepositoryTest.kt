package com.smartscan.reader.data.repository

import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.dao.DocumentOcrTextRow
import com.smartscan.reader.data.local.dao.DocumentPageStatsRow
import com.smartscan.reader.data.local.dao.OcrDao
import com.smartscan.reader.data.local.dao.OcrSearchTrigger
import com.smartscan.reader.data.local.dao.ParagraphSearchRow
import com.smartscan.reader.data.local.dao.TranslationDao
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.ParagraphFtsEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.local.entity.TranslationCacheEntity
import com.smartscan.reader.data.remote.GeminiTranslationApi
import com.smartscan.reader.domain.translate.HybridTranslationService
import com.smartscan.reader.domain.translate.OfflineModelNotDownloadedException
import com.smartscan.reader.domain.translate.OfflineTranslator
import com.smartscan.reader.domain.translate.SentenceExplanation
import com.smartscan.reader.domain.translate.TranslationProvider
import com.smartscan.reader.domain.translate.VocabSuggestion
import com.smartscan.reader.domain.translate.WordLookupResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class TranslationRepositoryTest {

    private class FakeTranslationDao : TranslationDao {
        val store = mutableMapOf<String, TranslationCacheEntity>()

        override suspend fun getAll(): List<TranslationCacheEntity> = store.values.toList()

        override suspend fun getByHash(hashKey: String): TranslationCacheEntity? = store[hashKey]

        override suspend fun upsert(entry: TranslationCacheEntity) {
            store[entry.hashKey] = entry
        }

        override suspend fun updateTranslationOnly(
            hashKey: String,
            translatedText: String,
            provider: String,
            updatedAt: Long
        ): Int {
            val existing = store[hashKey] ?: return 0
            store[hashKey] = existing.copy(
                translatedText = translatedText,
                provider = provider,
                updatedAt = updatedAt
            )
            return 1
        }

        override suspend fun updateExplanation(
            hashKey: String,
            explanationJson: String,
            translatedText: String,
            provider: String,
            updatedAt: Long
        ): Int {
            val existing = store[hashKey] ?: return 0
            store[hashKey] = existing.copy(
                explanationJson = explanationJson,
                translatedText = translatedText.ifEmpty { existing.translatedText },
                provider = provider,
                updatedAt = updatedAt
            )
            return 1
        }

        override suspend fun pruneOldEntries(maxEntries: Int) {
            val keep = store.values
                .sortedByDescending { it.updatedAt }
                .take(maxEntries)
                .map { it.hashKey }
                .toSet()
            store.keys.retainAll(keep)
        }

        override suspend fun deleteAll() {
            store.clear()
        }

        override suspend fun count(): Int = store.size
    }

    private class FakeOcrDao : OcrDao {
        val paragraphTranslations = mutableMapOf<String, String?>()
        val sentenceTranslations = mutableMapOf<String, String?>()
        val sentenceExplanations = mutableMapOf<String, String?>()

        override fun observeParagraphs(pageId: String): Flow<List<ParagraphEntity>> = flowOf(emptyList())
        override suspend fun getParagraphsForPage(pageId: String): List<ParagraphEntity> = emptyList()
        override suspend fun getParagraphsForDocument(documentId: String): List<ParagraphEntity> = emptyList()
        override suspend fun getParagraphById(paragraphId: String): ParagraphEntity? = null
        override suspend fun upsertParagraphs(paragraphs: List<ParagraphEntity>) = Unit
        override suspend fun insertParagraphFts(entries: List<ParagraphFtsEntity>) = Unit
        override suspend fun deleteParagraphFts(paragraphId: String) = Unit
        override suspend fun deleteParagraphFtsByIds(paragraphIds: List<String>) = Unit
        override suspend fun deleteParagraphsForPage(pageId: String) = Unit
        override suspend fun updateParagraphText(paragraphId: String, text: String) = Unit
        override suspend fun updateParagraphTextAndClearTranslation(paragraphId: String, text: String) = Unit
        override suspend fun updateParagraphTranslation(paragraphId: String, translatedText: String?) {
            paragraphTranslations[paragraphId] = translatedText
        }

        override fun observeSentences(paragraphId: String): Flow<List<SentenceEntity>> = flowOf(emptyList())
        override fun observeSentencesForPage(pageId: String): Flow<List<SentenceEntity>> = flowOf(emptyList())
        override suspend fun getSentencesForPage(pageId: String): List<SentenceEntity> = emptyList()
        override suspend fun getSentencesForDocument(documentId: String): List<SentenceEntity> = emptyList()
        override suspend fun getSentencesForParagraph(paragraphId: String): List<SentenceEntity> = emptyList()
        override suspend fun upsertSentences(sentences: List<SentenceEntity>) = Unit
        override suspend fun deleteSentencesForParagraph(paragraphId: String) = Unit
        override suspend fun updateSentenceTranslation(sentenceId: String, translatedText: String?) {
            sentenceTranslations[sentenceId] = translatedText
        }

        override suspend fun updateSentenceExplanation(sentenceId: String, explanationJson: String?) {
            sentenceExplanations[sentenceId] = explanationJson
        }

        override suspend fun updatePageOcrStatus(pageId: String, status: String, source: String) = Unit

        override fun observeDocumentLeadParagraphs(): Flow<List<DocumentOcrTextRow>> = flowOf(emptyList())
        override fun observeDocumentPageStats(): Flow<List<DocumentPageStatsRow>> = flowOf(emptyList())
        override fun observeOcrSearchTrigger(): Flow<OcrSearchTrigger> = flowOf(OcrSearchTrigger(0, 0, 0))

        override suspend fun searchParagraphsFts(
            ftsQuery: String,
            selectedFolder: String?,
            uncategorizedSentinel: String,
            limit: Int
        ): List<ParagraphSearchRow> = emptyList()

        override suspend fun searchParagraphs(
            escapedQuery: String,
            selectedFolder: String?,
            uncategorizedSentinel: String,
            limit: Int
        ): List<ParagraphSearchRow> = emptyList()
    }

    private class FakeGeminiTranslationApi(
        var sentenceResult: Result<String> = Result.success("Xin chào thế giới."),
        var paragraphResult: Result<String> = Result.success("Đoạn dịch AI."),
        var explainResult: Result<SentenceExplanation> = Result.success(
            SentenceExplanation(
                translation = "Cô ấy đã hoàn thành cuốn sách.",
                grammarNotes = "Thì quá khứ đơn (finished).",
                keyVocabulary = listOf(
                    VocabSuggestion("finish", "v", "/ˈfɪn.ɪʃ/", "hoàn thành")
                )
            )
        ),
        var wordResult: Result<WordLookupResult> = Result.success(
            WordLookupResult("resilient", "adj", "/rɪˈzɪl.jənt/", "kiên cường", "Thường dùng chỉ con người hoặc hệ thống")
        )
    ) : GeminiTranslationApi {
        var sentenceCalls = 0
        var paragraphCalls = 0
        var explainCalls = 0
        var wordCalls = 0

        override suspend fun translateSentence(
            apiKey: String,
            model: String,
            sentence: String,
            paragraphContext: String
        ): Result<String> {
            sentenceCalls++
            return sentenceResult
        }

        override suspend fun translateParagraph(
            apiKey: String,
            model: String,
            paragraph: String
        ): Result<String> {
            paragraphCalls++
            return paragraphResult
        }

        override suspend fun explainSentenceForLearner(
            apiKey: String,
            model: String,
            sentence: String,
            paragraphContext: String
        ): Result<SentenceExplanation> {
            explainCalls++
            return explainResult
        }

        override suspend fun lookupWordInContext(
            apiKey: String,
            model: String,
            word: String,
            sentence: String
        ): Result<WordLookupResult> {
            wordCalls++
            return wordResult
        }
    }

    private class FakeOfflineTranslator(
        var downloaded: Boolean = true,
        var translateResult: Result<String> = Result.success("Bản dịch Offline.")
    ) : OfflineTranslator {
        var calls = 0

        override suspend fun isModelDownloaded(): Boolean = downloaded
        override suspend fun downloadModel(requireWifi: Boolean): Result<Unit> {
            downloaded = true
            return Result.success(Unit)
        }

        override suspend fun deleteModel(): Result<Unit> {
            downloaded = false
            return Result.success(Unit)
        }

        override suspend fun translateEnToVi(text: String, autoDownloadIfNeeded: Boolean): Result<String> {
            calls++
            if (!downloaded && !autoDownloadIfNeeded) {
                return Result.failure(OfflineModelNotDownloadedException())
            }
            return translateResult
        }

        override fun close() = Unit
    }

    @Test
    fun translateSentenceUsesGeminiThenHitsRoomCacheOnSecondCall() = runTest {
        val ocrDao = FakeOcrDao()
        val cacheDao = FakeTranslationDao()
        val gemini = FakeGeminiTranslationApi(sentenceResult = Result.success("Đọc sách mỗi ngày giúp mở rộng vốn từ."))
        val offline = FakeOfflineTranslator()
        val service = HybridTranslationService(
            geminiApi = gemini,
            offlineTranslator = offline,
            settingsProvider = { AppSettings(geminiApiKey = "AIza-test") }
        )
        val repo = TranslationRepository(ocrDao, cacheDao, service, clock = { 1_000L })

        val first = repo.translateSentence(
            sentenceId = "s1",
            sentence = "Reading every day expands your vocabulary.",
            paragraphContext = "Reading every day expands your vocabulary. It also improves focus."
        ).getOrThrow()

        assertEquals("Đọc sách mỗi ngày giúp mở rộng vốn từ.", first.translatedText)
        assertEquals(TranslationProvider.GEMINI, first.provider)
        assertFalse(first.fromCache)
        assertEquals(1, gemini.sentenceCalls)
        assertEquals(0, offline.calls)
        assertEquals("Đọc sách mỗi ngày giúp mở rộng vốn từ.", ocrDao.sentenceTranslations["s1"])

        // Lần 2 cùng câu & ngữ cảnh (khác khoảng trắng thừa) -> phải trúng Cache!
        val second = repo.translateSentence(
            sentenceId = "s1",
            sentence = "  Reading every day   expands your vocabulary. ",
            paragraphContext = "Reading every day expands your vocabulary. It also improves focus."
        ).getOrThrow()

        assertTrue(second.fromCache)
        assertEquals(TranslationProvider.GEMINI, second.provider)
        assertEquals("Đọc sách mỗi ngày giúp mở rộng vốn từ.", second.translatedText)
        assertEquals(1, gemini.sentenceCalls)
        assertEquals(0, offline.calls)
    }

    @Test
    fun translateSentenceFallsBackToOfflineWhenNoApiKey() = runTest {
        val ocrDao = FakeOcrDao()
        val cacheDao = FakeTranslationDao()
        val gemini = FakeGeminiTranslationApi()
        val offline = FakeOfflineTranslator(
            downloaded = true,
            translateResult = Result.success("Xin chào từ ML Kit Offline")
        )
        val service = HybridTranslationService(
            geminiApi = gemini,
            offlineTranslator = offline,
            settingsProvider = { AppSettings(geminiApiKey = "") }
        )
        val repo = TranslationRepository(ocrDao, cacheDao, service)

        val result = repo.translateSentence("s2", "Hello from offline", "Hello from offline").getOrThrow()

        assertEquals("Xin chào từ ML Kit Offline", result.translatedText)
        assertEquals(TranslationProvider.MLKIT_OFFLINE, result.provider)
        assertEquals(0, gemini.sentenceCalls)
        assertEquals(1, offline.calls)
        assertEquals("Xin chào từ ML Kit Offline", ocrDao.sentenceTranslations["s2"])
    }

    @Test
    fun translateParagraphFallsBackToOfflineWhenGeminiFails() = runTest {
        val ocrDao = FakeOcrDao()
        val cacheDao = FakeTranslationDao()
        val gemini = FakeGeminiTranslationApi(
            paragraphResult = Result.failure(IOException("No internet"))
        )
        val offline = FakeOfflineTranslator(
            downloaded = true,
            translateResult = Result.success("Bản dịch dự phòng offline.")
        )
        val service = HybridTranslationService(
            geminiApi = gemini,
            offlineTranslator = offline,
            settingsProvider = { AppSettings(geminiApiKey = "AIza-valid") }
        )
        val repo = TranslationRepository(ocrDao, cacheDao, service)

        val result = repo.translateParagraph("p1", "This is a test paragraph.").getOrThrow()

        assertEquals("Bản dịch dự phòng offline.", result.translatedText)
        assertEquals(TranslationProvider.MLKIT_OFFLINE, result.provider)
        assertEquals(1, gemini.paragraphCalls)
        assertEquals(1, offline.calls)
        assertEquals("Bản dịch dự phòng offline.", ocrDao.paragraphTranslations["p1"])
    }

    @Test
    fun translateFailsWithHelpfulMessageWhenBothGeminiAndOfflineUnavailable() = runTest {
        val ocrDao = FakeOcrDao()
        val cacheDao = FakeTranslationDao()
        val gemini = FakeGeminiTranslationApi(
            sentenceResult = Result.failure(IOException("Network error"))
        )
        val offline = FakeOfflineTranslator(downloaded = false)
        val service = HybridTranslationService(
            geminiApi = gemini,
            offlineTranslator = offline,
            settingsProvider = { AppSettings(geminiApiKey = "AIza-key") }
        )
        val repo = TranslationRepository(ocrDao, cacheDao, service)

        val result = repo.translateSentence("s3", "Test sentence.", "Test sentence.")
        assertTrue(result.isFailure)
        val msg = result.exceptionOrNull()?.message.orEmpty()
        assertTrue(msg.contains("AI") && msg.contains("Offline"))
    }

    @Test
    fun explainSentenceCachesJsonAndRequiresApiKeyWhenMissing() = runTest {
        val ocrDao = FakeOcrDao()
        val cacheDao = FakeTranslationDao()
        val gemini = FakeGeminiTranslationApi()
        val offline = FakeOfflineTranslator()

        // Thiếu API key -> báo lỗi rõ ràng
        val noKeyRepo = TranslationRepository(
            ocrDao,
            cacheDao,
            HybridTranslationService(gemini, offline) { AppSettings(geminiApiKey = "") }
        )
        val noKeyResult = noKeyRepo.explainSentence("s4", "She finished the book.", "She finished the book.")
        assertTrue(noKeyResult.isFailure)
        assertTrue(noKeyResult.exceptionOrNull()?.message?.contains("AI API Key") == true)

        // Có API key -> gọi Gemini 1 lần, lưu cache + OcrDao, lần 2 hit cache
        val withKeyRepo = TranslationRepository(
            ocrDao,
            cacheDao,
            HybridTranslationService(gemini, offline) { AppSettings(geminiApiKey = "AIza-key") }
        )
        val first = withKeyRepo.explainSentence("s4", "She finished the book.", "She finished the book.").getOrThrow()
        assertEquals("Cô ấy đã hoàn thành cuốn sách.", first.translation)
        assertEquals(1, first.keyVocabulary.size)
        assertNotNull(ocrDao.sentenceExplanations["s4"])
        assertEquals("Cô ấy đã hoàn thành cuốn sách.", ocrDao.sentenceTranslations["s4"])
        assertEquals(1, gemini.explainCalls)

        val second = withKeyRepo.explainSentence("s4", "She finished the book.", "She finished the book.").getOrThrow()
        assertEquals(first, second)
        assertEquals(1, gemini.explainCalls)
    }

    @Test
    fun lookupWordFallsBackToOfflineAndCachesResult() = runTest {
        val ocrDao = FakeOcrDao()
        val cacheDao = FakeTranslationDao()
        val gemini = FakeGeminiTranslationApi()
        val offline = FakeOfflineTranslator(
            downloaded = true,
            translateResult = Result.success("kiên cường")
        )
        val repo = TranslationRepository(
            ocrDao,
            cacheDao,
            HybridTranslationService(gemini, offline) { AppSettings(geminiApiKey = "") }
        )

        val first = repo.lookupWordInContext("Resilient", "Teams must stay resilient.").getOrThrow()
        assertEquals("Resilient", first.word)
        assertEquals("kiên cường", first.meaning)
        assertTrue(first.usageNote.contains("offline", ignoreCase = true))
        assertEquals(1, offline.calls)

        // Lần 2 khác chữ hoa/thường vẫn hit cache
        val second = repo.lookupWordInContext("resilient", "Teams must stay resilient.").getOrThrow()
        assertEquals("kiên cường", second.meaning)
        assertEquals(1, offline.calls)

        // forceRefresh bỏ qua cache
        offline.translateResult = Result.success("bền bỉ")
        val refreshed = repo.lookupWordInContext("resilient", "Teams must stay resilient.", forceRefresh = true).getOrThrow()
        assertEquals("bền bỉ", refreshed.meaning)
        assertEquals(2, offline.calls)
    }

    @Test
    fun autoUpgradesOfflineCacheWhenOnlineAiConfiguredAndPreservesExplanationJsonAndProvider() = runTest {
        val ocrDao = FakeOcrDao()
        val cacheDao = FakeTranslationDao()
        var currentSettings = AppSettings(geminiApiKey = "")
        val gemini = FakeGeminiTranslationApi(
            sentenceResult = Result.success("Bản dịch AI chất lượng cao.")
        )
        val offline = FakeOfflineTranslator(
            downloaded = true,
            translateResult = Result.success("Bản dịch offline tạm.")
        )
        var now = 100L
        val repo = TranslationRepository(
            ocrDao = ocrDao,
            translationDao = cacheDao,
            translationService = HybridTranslationService(gemini, offline) { currentSettings },
            clock = { ++now },
            maxCacheEntries = 2
        )

        val offlineRes = repo.translateSentence("s10", "Knowledge grows daily.", "Knowledge grows daily.").getOrThrow()
        assertEquals(TranslationProvider.MLKIT_OFFLINE, offlineRes.provider)

        // Khi người dùng cấu hình AI Online -> tự nâng cấp cache offline!
        currentSettings = AppSettings(geminiApiKey = "AIza-online")
        val upgraded = repo.translateSentence("s10", "Knowledge grows daily.", "Knowledge grows daily.").getOrThrow()
        assertEquals(TranslationProvider.GEMINI, upgraded.provider)
        assertEquals("Bản dịch AI chất lượng cao.", upgraded.translatedText)
        assertEquals(1, gemini.sentenceCalls)

        // Giải thích câu -> lưu explanationJson -> dịch lại forceRefresh KHÔNG được xóa explanationJson
        repo.explainSentence("s10", "Knowledge grows daily.", "Knowledge grows daily.").getOrThrow()
        val key = TranslationRepository.computeCacheKey(
            "sentence",
            "Knowledge grows daily.",
            TranslationRepository.sha256("Knowledge grows daily.")
        )
        val beforeRetranslate = cacheDao.getByHash(key)!!
        assertNotNull(beforeRetranslate.explanationJson)

        gemini.sentenceResult = Result.success("Kiến thức phát triển mỗi ngày.")
        repo.translateSentence("s10", "Knowledge grows daily.", "Knowledge grows daily.", forceRefresh = true).getOrThrow()
        val afterRetranslate = cacheDao.getByHash(key)!!
        assertEquals("Kiến thức phát triển mỗi ngày.", afterRetranslate.translatedText)
        assertEquals(beforeRetranslate.explanationJson, afterRetranslate.explanationJson)

        // Nếu AI lỗi tạm thời khi đang nâng cấp cache offline -> vẫn trả bản cache offline an toàn
        val offlineKey = TranslationRepository.computeCacheKey("paragraph", "Short para.", "")
        cacheDao.upsert(
            TranslationCacheEntity(
                hashKey = offlineKey,
                sourceText = "Short para.",
                contextHash = "",
                translatedText = "Đoạn ngắn offline.",
                provider = TranslationProvider.MLKIT_OFFLINE,
                updatedAt = 1L
            )
        )
        gemini.paragraphResult = Result.failure(IOException("timeout"))
        offline.downloaded = false
        val fallback = repo.translateParagraph("p10", "Short para.").getOrThrow()
        assertTrue(fallback.fromCache)
        assertEquals("Đoạn ngắn offline.", fallback.translatedText)

        // Kiểm chứng cắt tỉa LRU (maxCacheEntries = 2)
        gemini.paragraphResult = Result.success("Đoạn A")
        repo.translateParagraph("pA", "Paragraph A").getOrThrow()
        gemini.paragraphResult = Result.success("Đoạn B")
        repo.translateParagraph("pB", "Paragraph B").getOrThrow()
        assertEquals(2, cacheDao.count())
    }
}
