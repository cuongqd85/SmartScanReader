package com.smartscan.reader.domain.ai

import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.SoftwareAesSecretCipher
import com.smartscan.reader.data.remote.GeminiParagraphDto
import com.smartscan.reader.domain.translate.SentenceExplanation
import com.smartscan.reader.domain.translate.WordLookupResult
import com.smartscan.reader.domain.tts.SynthesizedAudio
import com.smartscan.reader.domain.tts.WavEncoder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiServiceGatewayTest {

    private class FakeClient(
        private val onTranslate: (ResolvedAiProvider, String) -> Result<String> = { p, s ->
            Result.success("${p.config.type.shortLabel}: $s")
        },
        private val onOcr: (ResolvedAiProvider) -> Result<List<GeminiParagraphDto>> = { p ->
            Result.success(listOf(GeminiParagraphDto("OCR from ${p.config.type.shortLabel}")))
        },
        private val onSpeech: (ResolvedAiProvider, String) -> Result<SynthesizedAudio> = { _, _ ->
            Result.success(SynthesizedAudio(WavEncoder.pcmToWav(ByteArray(64))))
        },
        private val onSummarize: (ResolvedAiProvider, String, String) -> Result<String> = { p, _, lang ->
            Result.success("Tóm tắt (${p.config.type.shortLabel}/$lang)")
        },
        private val onNaming: (ResolvedAiProvider, String, ByteArray?) -> Result<AiDocumentNamingPayload> = { _, _, _ ->
            Result.success(AiDocumentNamingPayload(shortSummary = "Test"))
        }
    ) : AiProviderClient {
        val calls = mutableListOf<String>()
        val speechEndpoints = mutableListOf<Pair<String, String>>()
        val namingImages = mutableListOf<Pair<String, Boolean>>()

        override suspend fun listModels(provider: ResolvedAiProvider): Result<List<AiModelInfo>> =
            Result.success(emptyList())

        override suspend fun extractParagraphsFromImage(
            provider: ResolvedAiProvider,
            jpegBytes: ByteArray
        ): Result<List<GeminiParagraphDto>> {
            calls.add("ocr:${provider.config.id}")
            return onOcr(provider)
        }

        override suspend fun translateSentence(
            provider: ResolvedAiProvider,
            sentence: String,
            paragraphContext: String
        ): Result<String> {
            calls.add("tr:${provider.config.id}")
            return onTranslate(provider, sentence)
        }

        override suspend fun translateParagraph(
            provider: ResolvedAiProvider,
            paragraph: String
        ): Result<String> = onTranslate(provider, paragraph)

        override suspend fun explainSentenceForLearner(
            provider: ResolvedAiProvider,
            sentence: String,
            paragraphContext: String
        ): Result<SentenceExplanation> = Result.success(SentenceExplanation(translation = "ok"))

        override suspend fun lookupWordInContext(
            provider: ResolvedAiProvider,
            word: String,
            sentence: String
        ): Result<WordLookupResult> = Result.success(WordLookupResult(word = word, meaning = "nghĩa"))

        override suspend fun generateDocumentNaming(
            provider: ResolvedAiProvider,
            pageText: String,
            jpegBytes: ByteArray?
        ): Result<AiDocumentNamingPayload> {
            calls.add("name:${provider.config.id}")
            namingImages.add(provider.config.id to (jpegBytes != null))
            return onNaming(provider, pageText, jpegBytes)
        }

        override suspend fun summarizeDocument(
            provider: ResolvedAiProvider,
            documentText: String,
            languageCode: String,
            title: String
        ): Result<String> {
            calls.add("sum:${provider.config.id}")
            return onSummarize(provider, documentText, languageCode)
        }

        override suspend fun synthesizeSpeech(
            provider: ResolvedAiProvider,
            text: String,
            voiceName: String,
            customEndpoint: String
        ): Result<SynthesizedAudio> {
            calls.add("tts:${provider.config.id}")
            speechEndpoints.add(provider.config.id to customEndpoint)
            return onSpeech(provider, customEndpoint)
        }
    }

    @Test
    fun autoFallbacksOn404And429ToBackupProvider() = runTest {
        val cipher = SoftwareAesSecretCipher()
        val p1 = AiProviderConfig(
            id = "g1",
            type = AiProviderType.GEMINI,
            displayName = "Gemini",
            baseUrl = AiProviderType.GEMINI.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k1"),
            selectedModel = "gemini-deprecated-model",
            priority = 0
        )
        val p2 = AiProviderConfig(
            id = "or1",
            type = AiProviderType.OPENROUTER,
            displayName = "OpenRouter",
            baseUrl = AiProviderType.OPENROUTER.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k2"),
            selectedModel = "google/gemini-2.5-flash",
            priority = 1
        )
        val p3 = AiProviderConfig(
            id = "gr1",
            type = AiProviderType.GROQ,
            displayName = "Groq",
            baseUrl = AiProviderType.GROQ.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k3"),
            selectedModel = "llama-3.3-70b-versatile",
            priority = 2
        )
        val fake = FakeClient(
            onTranslate = { provider, text ->
                when (provider.config.id) {
                    "g1" -> Result.failure(AiRequestException(404, AiProviderType.GEMINI, "Not found"))
                    "or1" -> Result.failure(AiRequestException(429, AiProviderType.OPENROUTER, "Quota"))
                    else -> Result.success("Groq dịch: $text")
                }
            }
        )
        val gateway = AiServiceGateway(
            settingsProvider = {
                AppSettings(
                    aiProviders = listOf(p1, p2, p3),
                    aiTaskRouting = AiTaskRouting(autoFallbackEnabled = true)
                )
            },
            secretCipher = cipher,
            clientFactory = { fake }
        )

        val res = gateway.translateSentence("Hello", "Hello").getOrThrow()
        assertEquals("Groq dịch: Hello", res.value)
        assertEquals("gr1", res.providerId)
        assertTrue(res.usedFallback)
        assertNotNull(res.fallbackReason)
        assertTrue(res.fallbackReason!!.contains("404"))
        assertEquals(listOf("tr:g1", "tr:or1", "tr:gr1"), fake.calls)
    }

    @Test
    fun filtersCapabilitiesAndRespectsTaskRoutingOverrides() = runTest {
        val cipher = SoftwareAesSecretCipher()
        val deepseek = AiProviderConfig(
            id = "ds1",
            type = AiProviderType.DEEPSEEK,
            displayName = "DeepSeek",
            baseUrl = AiProviderType.DEEPSEEK.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k-ds"),
            selectedModel = "deepseek-chat",
            priority = 0
        )
        val claude = AiProviderConfig(
            id = "cl1",
            type = AiProviderType.ANTHROPIC,
            displayName = "Claude",
            baseUrl = AiProviderType.ANTHROPIC.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k-cl"),
            selectedModel = "claude-3-5-sonnet-latest",
            priority = 1
        )
        val openai = AiProviderConfig(
            id = "oa1",
            type = AiProviderType.OPENAI,
            displayName = "OpenAI",
            baseUrl = AiProviderType.OPENAI.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k-oa"),
            selectedModel = "gpt-4o-mini",
            audioModel = "tts-1",
            priority = 2
        )
        val fake = FakeClient()
        val gateway = AiServiceGateway(
            settingsProvider = {
                AppSettings(
                    aiProviders = listOf(deepseek, claude, openai),
                    aiTaskRouting = AiTaskRouting(
                        visionProviderId = "cl1",
                        textProviderId = "ds1",
                        audioProviderId = "cl1" // Claude không hỗ trợ audio -> tự bỏ qua sang OpenAI
                    )
                )
            },
            secretCipher = cipher,
            clientFactory = { fake }
        )

        val ocr = gateway.extractParagraphsFromImage(byteArrayOf(1, 2)).getOrThrow()
        assertEquals("cl1", ocr.providerId)

        val tr = gateway.translateSentence("Hi", "Hi").getOrThrow()
        assertEquals("ds1", tr.providerId)

        val tts = gateway.synthesizeSpeech("Hello", "alloy").getOrThrow()
        assertEquals("oa1", tts.providerId)
        assertFalse(tts.usedFallback)
    }

    @Test
    fun disablesFallbackWhenAutoFallbackIsOffAndSupportsLegacyGeminiKey() = runTest {
        val cipher = SoftwareAesSecretCipher()
        val p1 = AiProviderConfig(
            id = "g1",
            type = AiProviderType.GEMINI,
            displayName = "Gemini",
            baseUrl = AiProviderType.GEMINI.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k1"),
            selectedModel = "old",
            priority = 0
        )
        val p2 = AiProviderConfig(
            id = "oa1",
            type = AiProviderType.OPENAI,
            displayName = "OpenAI",
            baseUrl = AiProviderType.OPENAI.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k2"),
            selectedModel = "gpt-4o-mini",
            priority = 1
        )
        val fake = FakeClient(
            onTranslate = { p, _ ->
                if (p.config.id == "g1") Result.failure(AiRequestException(404, AiProviderType.GEMINI, "gone"))
                else Result.success("ok")
            }
        )
        val noFallbackGateway = AiServiceGateway(
            settingsProvider = {
                AppSettings(
                    aiProviders = listOf(p1, p2),
                    aiTaskRouting = AiTaskRouting(autoFallbackEnabled = false)
                )
            },
            secretCipher = cipher,
            clientFactory = { fake }
        )
        val failRes = noFallbackGateway.translateSentence("Hi", "Hi")
        assertTrue(failRes.isFailure)
        assertEquals(listOf("tr:g1"), fake.calls)

        // Legacy compatibility: chỉ có AppSettings.geminiApiKey cũ
        val legacyFake = FakeClient()
        val legacyGateway = AiServiceGateway(
            settingsProvider = { AppSettings(geminiApiKey = "AIza-legacy-key", geminiModel = "gemini-3-flash-preview") },
            secretCipher = cipher,
            clientFactory = { legacyFake }
        )
        val legacyRes = legacyGateway.translateSentence("Book", "Book").getOrThrow()
        assertEquals(AiProviderType.GEMINI, legacyRes.providerType)
        assertEquals(AppSettings.LEGACY_GEMINI_PROVIDER_ID, legacyRes.providerId)
    }

    @Test
    fun summarizeDocumentParsesJsonAndFallbacksOn429() = runTest {
        assertEquals(
            "Nội dung chính:\n- Ý 1",
            AiJsonUtils.parseSummaryPayload("""```json {"summary":"Nội dung chính:\n- Ý 1"} ```""")
        )
        assertEquals(
            "Bản tóm tắt dạng văn bản thuần",
            AiJsonUtils.parseSummaryPayload("Bản tóm tắt dạng văn bản thuần")
        )
        assertTrue(AiPrompts.summarizeDocumentPrompt("Nội dung", "VI", "QĐ 125").contains("Vietnamese document"))
        assertTrue(AiPrompts.summarizeDocumentPrompt("Content", "EN", "Guide").contains("English document"))

        val cipher = SoftwareAesSecretCipher()
        val p1 = AiProviderConfig(
            id = "g1",
            type = AiProviderType.GEMINI,
            displayName = "Gemini",
            baseUrl = AiProviderType.GEMINI.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k1"),
            selectedModel = "gemini-old",
            priority = 0
        )
        val p2 = AiProviderConfig(
            id = "gr1",
            type = AiProviderType.GROQ,
            displayName = "Groq",
            baseUrl = AiProviderType.GROQ.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k2"),
            selectedModel = "llama-3.3-70b-versatile",
            priority = 1
        )
        val fake = FakeClient(
            onSummarize = { p, _, lang ->
                if (p.config.id == "g1") Result.failure(AiRequestException(429, AiProviderType.GEMINI, "Quota"))
                else Result.success("Tóm tắt bởi ${p.config.displayName} ($lang)")
            }
        )
        val gateway = AiServiceGateway(
            settingsProvider = {
                AppSettings(aiProviders = listOf(p1, p2), aiTaskRouting = AiTaskRouting(autoFallbackEnabled = true))
            },
            secretCipher = cipher,
            clientFactory = { fake }
        )

        val res = gateway.summarizeDocument("Nội dung công văn số 125...", "VI", "261221_QD_125").getOrThrow()
        assertEquals("Tóm tắt bởi Groq (VI)", res.value)
        assertTrue(res.usedFallback)
        assertEquals(listOf("sum:g1", "sum:gr1"), fake.calls)
    }

    @Test
    fun fallbacksOn402AndSerializationExceptionAndRethrowsCancellation() = runTest {
        val cipher = SoftwareAesSecretCipher()
        val p1 = AiProviderConfig(
            id = "or1",
            type = AiProviderType.OPENROUTER,
            displayName = "OpenRouter",
            baseUrl = AiProviderType.OPENROUTER.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k1"),
            selectedModel = "model-a",
            priority = 0
        )
        val p2 = AiProviderConfig(
            id = "ds1",
            type = AiProviderType.DEEPSEEK,
            displayName = "DeepSeek",
            baseUrl = AiProviderType.DEEPSEEK.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k2"),
            selectedModel = "deepseek-chat",
            priority = 1
        )
        val p3 = AiProviderConfig(
            id = "gr1",
            type = AiProviderType.GROQ,
            displayName = "Groq",
            baseUrl = AiProviderType.GROQ.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k3"),
            selectedModel = "llama-3.3-70b-versatile",
            priority = 2
        )
        val fake = FakeClient(
            onTranslate = { provider, text ->
                when (provider.config.id) {
                    "or1" -> Result.failure(AiRequestException(402, AiProviderType.OPENROUTER, "No credit"))
                    "ds1" -> Result.failure(kotlinx.serialization.SerializationException("Broken JSON"))
                    else -> Result.success("Fallback ok: $text")
                }
            }
        )
        val gateway = AiServiceGateway(
            settingsProvider = {
                AppSettings(aiProviders = listOf(p1, p2, p3), aiTaskRouting = AiTaskRouting(autoFallbackEnabled = true))
            },
            secretCipher = cipher,
            clientFactory = { fake }
        )
        val res = gateway.translateSentence("Hello", "Hello").getOrThrow()
        assertEquals("gr1", res.providerId)
        assertTrue(res.usedFallback)
        assertEquals(listOf("tr:or1", "tr:ds1", "tr:gr1"), fake.calls)

        val cancelFake = FakeClient(
            onTranslate = { _, _ -> throw kotlinx.coroutines.CancellationException("cancelled") }
        )
        val cancelGateway = AiServiceGateway(
            settingsProvider = { AppSettings(aiProviders = listOf(p1, p2)) },
            secretCipher = cipher,
            clientFactory = { cancelFake }
        )
        val cancelled = try {
            cancelGateway.translateSentence("Hi", "Hi")
            false
        } catch (_: kotlinx.coroutines.CancellationException) {
            true
        }
        assertTrue("CancellationException must be rethrown", cancelled)
    }

    @Test
    fun synthesizeSpeechScopesCustomEndpointToPrimaryAndSupportsKeylessEndpoint() = runTest {
        val cipher = SoftwareAesSecretCipher()
        val primary = AiProviderConfig(
            id = "oa1",
            type = AiProviderType.OPENAI,
            displayName = "OpenAI",
            baseUrl = AiProviderType.OPENAI.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k-oa1"),
            selectedModel = "gpt-4o-mini",
            audioModel = "tts-1",
            priority = 0
        )
        val backup = AiProviderConfig(
            id = "g2",
            type = AiProviderType.GEMINI,
            displayName = "Gemini",
            baseUrl = AiProviderType.GEMINI.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k-g2"),
            selectedModel = "gemini-2.5-flash",
            audioModel = "gemini-2.5-flash-preview-tts",
            priority = 1
        )
        val fake = FakeClient(
            onSpeech = { p, _ ->
                if (p.config.id == "oa1") {
                    Result.failure(AiRequestException(502, AiProviderType.OPENAI, "Proxy down"))
                } else {
                    Result.success(SynthesizedAudio(WavEncoder.pcmToWav(ByteArray(32))))
                }
            }
        )
        val gateway = AiServiceGateway(
            settingsProvider = {
                AppSettings(aiProviders = listOf(primary, backup), aiTaskRouting = AiTaskRouting(autoFallbackEnabled = true))
            },
            secretCipher = cipher,
            clientFactory = { fake }
        )
        val res = gateway.synthesizeSpeech(
            text = "Hello",
            voiceName = "Kore",
            customEndpoint = "https://custom-tts.local/audio"
        ).getOrThrow()
        assertEquals("g2", res.providerId)
        assertEquals(
            listOf("oa1" to "https://custom-tts.local/audio", "g2" to ""),
            fake.speechEndpoints
        )

        // Khi chưa cấu hình provider nào nhưng có customEndpoint -> vẫn chạy keyless
        val keylessFake = FakeClient()
        val keylessGateway = AiServiceGateway(
            settingsProvider = { AppSettings(aiProviders = emptyList()) },
            secretCipher = cipher,
            clientFactory = { keylessFake }
        )
        val keylessRes = keylessGateway.synthesizeSpeech(
            text = "Hello",
            voiceName = "Kore",
            customEndpoint = "http://localhost:8080/v1/audio/speech"
        ).getOrThrow()
        assertEquals("custom_tts_endpoint", keylessRes.providerId)
        assertEquals(listOf("custom_tts_endpoint" to "http://localhost:8080/v1/audio/speech"), keylessFake.speechEndpoints)
    }

    @Test
    fun generateDocumentNamingFallsBackToTextProviderWhenTextIsShortAndNoVisionProvider() = runTest {
        val cipher = SoftwareAesSecretCipher()
        val deepseek = AiProviderConfig(
            id = "ds-only",
            type = AiProviderType.DEEPSEEK,
            displayName = "DeepSeek",
            baseUrl = AiProviderType.DEEPSEEK.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("k-ds"),
            selectedModel = "deepseek-chat",
            priority = 0
        )
        val fake = FakeClient()
        val gateway = AiServiceGateway(
            settingsProvider = { AppSettings(aiProviders = listOf(deepseek)) },
            secretCipher = cipher,
            clientFactory = { fake }
        )
        val res = gateway.generateDocumentNaming(
            pageText = "QD 125 UBND", // < 40 ký tự
            jpegBytes = byteArrayOf(1, 2, 3)
        ).getOrThrow()
        assertEquals("ds-only", res.providerId)
        assertEquals(listOf("ds-only" to false), fake.namingImages)
    }
}
