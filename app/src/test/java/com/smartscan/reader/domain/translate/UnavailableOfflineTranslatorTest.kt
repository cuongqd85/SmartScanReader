package com.smartscan.reader.domain.translate

import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.remote.GeminiTranslationApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class UnavailableOfflineTranslatorTest {

    private class StubGeminiTranslationApi(
        private val result: Result<String>
    ) : GeminiTranslationApi {
        var calls = 0
        override suspend fun translateSentence(
            apiKey: String,
            model: String,
            sentence: String,
            paragraphContext: String
        ): Result<String> {
            calls++
            return result
        }

        override suspend fun translateParagraph(
            apiKey: String,
            model: String,
            paragraph: String
        ): Result<String> = result

        override suspend fun explainSentenceForLearner(
            apiKey: String,
            model: String,
            sentence: String,
            paragraphContext: String
        ): Result<SentenceExplanation> = Result.failure(UnsupportedOperationException())

        override suspend fun lookupWordInContext(
            apiKey: String,
            model: String,
            word: String,
            sentence: String
        ): Result<WordLookupResult> = Result.failure(UnsupportedOperationException())
    }

    @Test
    fun reportsUnavailableWithFriendlyVietnameseGuidance() = runTest {
        val translator = UnavailableOfflineTranslator()

        assertFalse(translator.isModelDownloaded())

        val download = translator.downloadModel()
        assertTrue(download.isFailure)
        assertTrue(download.exceptionOrNull() is OfflineTranslateUnavailableException)

        val delete = translator.deleteModel()
        assertTrue(delete.isFailure)
        assertTrue(delete.exceptionOrNull() is OfflineTranslateUnavailableException)

        val translate = translator.translateEnToVi("Hello world")
        assertTrue(translate.isFailure)
        val err = translate.exceptionOrNull()
        assertTrue(err is OfflineTranslateUnavailableException)
        val msg = err?.message.orEmpty()
        assertTrue(msg.contains("Siêu nhẹ"))
        assertTrue(msg.contains("Full Offline"))

        translator.close()
    }

    @Test
    fun hybridTranslationUsesAiSmoothlyWhenOfflineIsUnavailable() = runTest {
        val gemini = StubGeminiTranslationApi(Result.success("Xin chào thế giới."))
        val service = HybridTranslationService(
            geminiApi = gemini,
            offlineTranslator = UnavailableOfflineTranslator(),
            settingsProvider = { AppSettings(geminiApiKey = "AIza-test") }
        )

        val res = service.translateSentence("Hello world.", "Hello world.").getOrThrow()
        assertEquals("Xin chào thế giới.", res.translatedText)
        assertEquals(TranslationProvider.GEMINI, res.provider)
        assertEquals(1, gemini.calls)
    }

    @Test
    fun hybridTranslationReportsClearCombinedErrorWhenAiFailsOnStandardEdition() = runTest {
        val gemini = StubGeminiTranslationApi(Result.failure(IOException("Mất mạng")))
        val service = HybridTranslationService(
            geminiApi = gemini,
            offlineTranslator = UnavailableOfflineTranslator(),
            settingsProvider = { AppSettings(geminiApiKey = "AIza-test") }
        )

        val res = service.translateSentence("Hello world.", "Hello world.")
        assertTrue(res.isFailure)
        val msg = res.exceptionOrNull()?.message.orEmpty()
        assertTrue(msg.contains("Siêu nhẹ"))
        assertTrue(msg.contains("Full Offline"))
        assertTrue(msg.contains("Mất mạng"))
    }
}
