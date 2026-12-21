package com.smartscan.reader.data.remote

import com.smartscan.reader.domain.ai.AiCapability
import com.smartscan.reader.domain.ai.AiProviderConfig
import com.smartscan.reader.domain.ai.AiProviderType
import com.smartscan.reader.domain.ai.AiRequestException
import com.smartscan.reader.domain.ai.ResolvedAiProvider
import com.smartscan.reader.domain.tts.WavEncoder
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiAdaptersTest {

    private fun mockJsonClient(
        handler: (Request) -> Pair<Int, String>
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val (code, body) = handler(req)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "OK" else "Error")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
    }

    private fun requestBodyText(req: Request): String {
        val buffer = Buffer()
        req.body?.writeTo(buffer)
        return buffer.readUtf8()
    }

    @Test
    fun openAiAdapterListsModelsWithCapabilityFilteringForOpenRouter() = runTest {
        var captured: Request? = null
        val modelsJson = """
            {
              "data": [
                {
                  "id": "google/gemini-2.5-flash",
                  "name": "Gemini 2.5 Flash",
                  "context_length": 1000000,
                  "architecture": { "modality": "text+image->text", "input_modalities": ["text", "image"] }
                },
                {
                  "id": "deepseek/deepseek-chat",
                  "name": "DeepSeek Chat",
                  "architecture": { "modality": "text->text", "input_modalities": ["text"] }
                },
                {
                  "id": "openai/tts-1",
                  "name": "OpenAI TTS-1"
                },
                {
                  "id": "text-embedding-3-small",
                  "name": "Embedding"
                }
              ]
            }
        """.trimIndent()
        val adapter = OpenAiCompatibleAdapter(
            httpClient = mockJsonClient { req ->
                captured = req
                200 to modelsJson
            }
        )
        val provider = ResolvedAiProvider(
            config = AiProviderConfig(
                id = "or1",
                type = AiProviderType.OPENROUTER,
                displayName = "OpenRouter",
                baseUrl = "https://openrouter.ai/api/v1",
                selectedModel = "google/gemini-2.5-flash"
            ),
            apiKey = "sk-or-test"
        )

        val models = adapter.listModels(provider).getOrThrow()
        assertEquals("Bearer sk-or-test", captured?.header("Authorization"))
        assertEquals("SmartScan Reader", captured?.header("X-Title"))
        assertFalse(models.any { it.id.contains("embedding") })
        val vision = models.first { it.id == "google/gemini-2.5-flash" }
        assertTrue(AiCapability.VISION in vision.capabilities)
        assertTrue(AiCapability.TEXT in vision.capabilities)
        val tts = models.first { it.id == "openai/tts-1" }
        assertTrue(AiCapability.AUDIO in tts.capabilities)
        assertTrue(models.first { it.id == "deepseek/deepseek-chat" }.matchesFilter("deep", AiCapability.TEXT))
        assertFalse(models.first { it.id == "deepseek/deepseek-chat" }.matchesFilter("", AiCapability.VISION))
    }

    @Test
    fun openAiAdapterSendsVisionImageUrlAndParsesOcrAndRetriesWithoutJsonMode() = runTest {
        val requests = mutableListOf<String>()
        var calls = 0
        val adapter = OpenAiCompatibleAdapter(
            httpClient = mockJsonClient { req ->
                requests.add(requestBodyText(req))
                calls++
                if (calls == 1) {
                    400 to """{"error":{"message":"response_format json_object is not supported"}}"""
                } else {
                    200 to """
                        {
                          "choices": [{
                            "message": {
                              "content": "```json\n{\"paragraphs\":[{\"text\":\"Hello Vision\",\"box_2d\":[10,20,300,900]}]}\n```"
                            }
                          }]
                        }
                    """.trimIndent()
                }
            }
        )
        val provider = ResolvedAiProvider(
            config = AiProviderConfig(
                id = "c1",
                type = AiProviderType.CUSTOM_OPENAI,
                displayName = "Ollama",
                baseUrl = "http://192.168.1.5:11434/v1",
                selectedModel = "llama3.2-vision"
            ),
            apiKey = ""
        )
        val res = adapter.extractParagraphsFromImage(provider, byteArrayOf(1, 2, 3)).getOrThrow()
        assertEquals(2, calls)
        assertTrue(requests[0].contains("data:image/jpeg;base64,"))
        assertTrue(requests[0].contains("response_format"))
        assertFalse(requests[1].contains("response_format"))
        assertEquals(1, res.size)
        assertEquals("Hello Vision", res[0].text)
    }

    @Test
    fun openAiAdapterSynthesizesSpeechMp3AndWav() = runTest {
        val mp3Header = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte()) + ByteArray(64)
        var capturedUrl = ""
        val mp3Client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                capturedUrl = chain.request().url.toString()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(mp3Header.toResponseBody("audio/mpeg".toMediaType()))
                    .build()
            }
            .build()
        val adapter = OpenAiCompatibleAdapter(httpClient = mp3Client)
        val provider = ResolvedAiProvider(
            config = AiProviderConfig(
                id = "oa1",
                type = AiProviderType.OPENAI,
                displayName = "OpenAI",
                baseUrl = "https://api.openai.com/v1",
                selectedModel = "gpt-4o-mini",
                audioModel = "tts-1"
            ),
            apiKey = "sk-test"
        )
        val audio = adapter.synthesizeSpeech(provider, "Hello", "Kore").getOrThrow()
        assertEquals("https://api.openai.com/v1/audio/speech", capturedUrl)
        assertEquals("audio/mpeg", audio.mimeType)
        assertTrue(audio.wavBytes.size == mp3Header.size)

        val pcmWav = WavEncoder.pcmToWav(ByteArray(64))
        val wavClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(pcmWav.toResponseBody("audio/wav".toMediaType()))
                    .build()
            }
            .build()
        val wavRes = OpenAiCompatibleAdapter(httpClient = wavClient)
            .synthesizeSpeech(provider, "Hello", "Puck").getOrThrow()
        assertEquals("audio/wav", wavRes.mimeType)
        assertTrue(WavEncoder.isWavFormat(wavRes.wavBytes))
    }

    @Test
    fun anthropicAdapterSendsVisionBlockAndParsesModelsAndNamingAndRejectsAudio() = runTest {
        val capturedHeaders = mutableMapOf<String, String?>()
        var lastBody = ""
        val adapter = AnthropicAdapter(
            httpClient = mockJsonClient { req ->
                capturedHeaders["x-api-key"] = req.header("x-api-key")
                capturedHeaders["anthropic-version"] = req.header("anthropic-version")
                when {
                    req.url.encodedPath.endsWith("/v1/models") -> {
                        200 to """{"data":[{"id":"claude-3-5-sonnet-latest","display_name":"Claude 3.5 Sonnet"}]}"""
                    }
                    req.url.encodedPath.endsWith("/v1/messages") -> {
                        lastBody = requestBodyText(req)
                        if (lastBody.contains("doc_date_yymmdd")) {
                            200 to """
                                {
                                  "content": [{
                                    "type": "text",
                                    "text": "{\"category\":\"OFFICIAL_DOCUMENT\",\"doc_date_yymmdd\":\"261215\",\"doc_type_code\":\"QD\",\"doc_number\":\"125\",\"short_summary\":\"Phe duyet du an\",\"alternative_titles\":[\"QD 125 du an\"],\"suggested_folder\":\"Quyet dinh\",\"one_line_summary\":\"Quyết định phê duyệt dự án.\"}"
                                  }]
                                }
                            """.trimIndent()
                        } else {
                            200 to """
                                {
                                  "content": [{
                                    "type": "text",
                                    "text": "{\"paragraphs\":[{\"text\":\"Claude OCR ok\",\"box_2d\":[0,0,100,900]}]}"
                                  }]
                                }
                            """.trimIndent()
                        }
                    }
                    else -> 404 to "{}"
                }
            }
        )
        val provider = ResolvedAiProvider(
            config = AiProviderConfig(
                id = "cl1",
                type = AiProviderType.ANTHROPIC,
                displayName = "Claude",
                baseUrl = "https://api.anthropic.com",
                selectedModel = "claude-3-5-sonnet-latest"
            ),
            apiKey = "sk-ant-123"
        )

        val models = adapter.listModels(provider).getOrThrow()
        assertEquals("sk-ant-123", capturedHeaders["x-api-key"])
        assertEquals(AnthropicAdapter.ANTHROPIC_VERSION, capturedHeaders["anthropic-version"])
        assertEquals("claude-3-5-sonnet-latest", models.first().id)
        assertTrue(AiCapability.VISION in models.first().capabilities)

        val ocr = adapter.extractParagraphsFromImage(provider, byteArrayOf(7, 8, 9)).getOrThrow()
        assertTrue(lastBody.contains("\"type\":\"base64\""))
        assertEquals("Claude OCR ok", ocr.first().text)

        val naming = adapter.generateDocumentNaming(provider, "Số 125/QĐ-UBND", null).getOrThrow()
        assertEquals("QD", naming.docTypeCode)
        assertEquals("125", naming.docNumber)
        assertEquals("261215", naming.docDateYyMmDd)

        val audioFail = adapter.synthesizeSpeech(provider, "Hello", "Kore")
        assertTrue(audioFail.isFailure)
        assertTrue(audioFail.exceptionOrNull() is UnsupportedOperationException)
    }

    @Test
    fun geminiNativeAdapterMapsHttpErrorsAndIncludesAudioModels() = runTest {
        val modelsJson = """
            {
              "models": [
                {
                  "name": "models/gemini-3-flash-preview",
                  "displayName": "Gemini 3 Flash Preview",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-2.5-flash-preview-tts",
                  "displayName": "Gemini 2.5 Flash TTS",
                  "supportedGenerationMethods": ["generateContent"]
                }
              ]
            }
        """.trimIndent()
        val adapter = GeminiNativeAdapter(
            GeminiClient(httpClient = mockJsonClient { 200 to modelsJson })
        )
        val provider = ResolvedAiProvider(
            config = AiProviderConfig(
                id = "g1",
                type = AiProviderType.GEMINI,
                displayName = "Google Gemini",
                baseUrl = GeminiClient.DEFAULT_BASE_URL,
                selectedModel = "gemini-3-flash-preview"
            ),
            apiKey = "AIza-ok"
        )
        val allModels = adapter.listModels(provider).getOrThrow()
        assertTrue(allModels.any { it.id == "gemini-2.5-flash-preview-tts" && AiCapability.AUDIO in it.capabilities })
        assertTrue(allModels.any { it.id == "gemini-3-flash-preview" && AiCapability.VISION in it.capabilities })

        val errorAdapter = GeminiNativeAdapter(
            GeminiClient(httpClient = mockJsonClient { 429 to """{"error":{"code":429,"message":"Quota exceeded"}}""" })
        )
        val err = errorAdapter.translateSentence(provider, "Hi", "Hi").exceptionOrNull() as AiRequestException
        assertEquals(429, err.code)
        assertTrue(err.isRetryableFallbackError)
        assertNull(errorAdapter.listModels(provider.copy(apiKey = "")).getOrNull())
    }

    @Test
    fun allAdaptersReturnFailureInsteadOfCrashingOnMalformedUrlOrControlCharHeaders() = runTest {
        val openAi = OpenAiCompatibleAdapter(httpClient = mockJsonClient { 200 to "{}" })
        val badOpenAiUrl = ResolvedAiProvider(
            config = AiProviderConfig(
                id = "bad-oa-1",
                type = AiProviderType.CUSTOM_OPENAI,
                displayName = "Bad",
                baseUrl = "ftp://not-http.example/v1",
                selectedModel = "gpt-4o-mini"
            ),
            apiKey = "sk-ok"
        )
        assertTrue(openAi.listModels(badOpenAiUrl).isFailure)
        assertTrue(openAi.translateSentence(badOpenAiUrl, "Hello", "Hello").isFailure)

        val badOpenAiKey = badOpenAiUrl.copy(
            config = badOpenAiUrl.config.copy(baseUrl = "https://api.openai.com/v1"),
            apiKey = "sk-bad\r\nInjected: yes"
        )
        assertTrue(openAi.listModels(badOpenAiKey).isFailure)

        val badOpenAiHeader = badOpenAiUrl.copy(
            config = badOpenAiUrl.config.copy(
                baseUrl = "https://api.openai.com/v1",
                customHeaders = mapOf("X-Bad\nName" to "value")
            ),
            apiKey = "sk-ok"
        )
        assertTrue(openAi.extractParagraphsFromImage(badOpenAiHeader, byteArrayOf(1)).isFailure)

        val anthropic = AnthropicAdapter(httpClient = mockJsonClient { 200 to "{}" })
        val badAnthropicUrl = ResolvedAiProvider(
            config = AiProviderConfig(
                id = "bad-an-1",
                type = AiProviderType.ANTHROPIC,
                displayName = "BadClaude",
                baseUrl = "not a url at all",
                selectedModel = "claude-3-5-sonnet-latest"
            ),
            apiKey = "sk-ant-ok"
        )
        assertTrue(anthropic.listModels(badAnthropicUrl).isFailure)
        assertTrue(anthropic.translateSentence(badAnthropicUrl, "Hello", "Hello").isFailure)

        val badAnthropicKey = badAnthropicUrl.copy(
            config = badAnthropicUrl.config.copy(baseUrl = "https://api.anthropic.com"),
            apiKey = "sk-ant\nheader"
        )
        assertTrue(anthropic.listModels(badAnthropicKey).isFailure)

        val gemini = GeminiClient(httpClient = mockJsonClient { 200 to "{}" })
        val badBaseGemini = GeminiClient(
            httpClient = mockJsonClient { 200 to "{}" },
            baseUrl = "ftp://invalid.host"
        )
        assertTrue(gemini.listAvailableModels("AIza\r\nbad").isFailure)
        assertTrue(badBaseGemini.listAvailableModels("AIza-ok").isFailure)
        assertTrue(
            gemini.synthesizeSpeech(
                apiKey = "AIza-ok",
                model = "gemini-2.5-flash-preview-tts",
                text = "Hello",
                voiceName = "Kore",
                customEndpoint = "not a url"
            ).isFailure
        )
    }
}
