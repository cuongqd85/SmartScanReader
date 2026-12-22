package com.smartscan.reader.data.remote

import com.smartscan.reader.domain.ocr.NormalizedRect
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiClientTest {

    private fun mockClient(
        statusCode: Int,
        bodyJson: String,
        onRequest: (Request) -> Unit = {}
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                onRequest(req)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(statusCode)
                    .message(if (statusCode in 200..299) "OK" else "Error")
                    .body(bodyJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
    }

    @Test
    fun parseOcrResponseSkipsThoughtPartsHandlesCodeFencesAndBox2d() {
        val responseJson = """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      { "thought": true, "text": "internal thinking..." },
                      {
                        "text": "```json\n{\"paragraphs\":[{\"text\":\"Chapter 1\",\"box_2d\":[50,100,120,900]},{\"text\":\"Xin chào Việt Nam.\"}]}\n```"
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val paragraphs = GeminiClient.parseOcrResponse(responseJson)
        assertEquals(2, paragraphs.size)
        assertEquals("Chapter 1", paragraphs[0].text)
        val rect = NormalizedRect.fromGeminiBox2d(paragraphs[0].box2d)
        assertEquals(0.10f, rect.left, 0.001f)
        assertEquals(0.05f, rect.top, 0.001f)
        assertEquals(0.90f, rect.right, 0.001f)
        assertEquals(0.12f, rect.bottom, 0.001f)
        assertEquals("Xin chào Việt Nam.", paragraphs[1].text)
        assertNull(paragraphs[1].box2d)
    }

    @Test
    fun extractParagraphsUsesHeaderAuthNotQueryParam() = runTest {
        var capturedRequest: Request? = null
        val okJson = """
            {
              "candidates": [{
                "content": {
                  "parts": [{
                    "text": "{\"paragraphs\":[{\"text\":\"Hello OCR\",\"box_2d\":[100,100,200,800]}]}"
                  }]
                }
              }]
            }
        """.trimIndent()

        val client = GeminiClient(
            httpClient = mockClient(200, okJson) { capturedRequest = it }
        )

        val result = client.extractParagraphsFromImage(
            apiKey = "TEST_KEY_123",
            model = "models/gemini-3-flash-preview",
            jpegBytes = byteArrayOf(1, 2, 3)
        ).getOrThrow()

        assertEquals(1, result.size)
        assertEquals("Hello OCR", result[0].text)
        val req = capturedRequest!!
        assertEquals("TEST_KEY_123", req.header("x-goog-api-key"))
        assertNull(req.url.queryParameter("key"))
        assertTrue(req.url.encodedPath.endsWith("/models/gemini-3-flash-preview:generateContent"))
    }

    @Test
    fun listAvailableModelsFiltersAndSortsNewestFlashFirst() = runTest {
        var capturedRequest: Request? = null
        val modelsJson = """
            {
              "models": [
                {
                  "name": "models/text-embedding-004",
                  "displayName": "Text Embedding",
                  "supportedGenerationMethods": ["embedContent"]
                },
                {
                  "name": "models/gemini-2.0-flash",
                  "displayName": "Gemini 2.0 Flash",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-2.5-pro",
                  "displayName": "Gemini 2.5 Pro",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-3.1-pro-preview",
                  "displayName": "Gemini 3.1 Pro Preview",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-3.1-flash-lite-preview",
                  "displayName": "Gemini 3.1 Flash-Lite Preview",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-3-flash-preview",
                  "displayName": "Gemini 3 Flash Preview",
                  "supportedGenerationMethods": ["generateContent", "countTokens"]
                },
                {
                  "name": "models/gemini-2.5-flash-preview-tts",
                  "displayName": "Gemini 2.5 Flash TTS",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemma-3-27b-it",
                  "displayName": "Gemma 3",
                  "supportedGenerationMethods": ["generateContent"]
                }
              ]
            }
        """.trimIndent()

        val client = GeminiClient(
            httpClient = mockClient(200, modelsJson) { capturedRequest = it }
        )

        val models = client.listAvailableModels("MY_KEY").getOrThrow()
        assertEquals("MY_KEY", capturedRequest?.header("x-goog-api-key"))
        assertTrue(capturedRequest!!.url.encodedPath.endsWith("/models"))
        assertFalse(models.any { it.id.contains("embedding") })
        assertFalse(models.any { it.id.contains("tts") })
        assertFalse(models.any { it.id.contains("gemma") })
        assertEquals(
            listOf(
                "gemini-3.1-pro-preview",
                "gemini-3.1-flash-lite-preview",
                "gemini-3-flash-preview",
                "gemini-2.5-pro",
                "gemini-2.0-flash"
            ),
            models.map { it.id }
        )
        // pickBestFlashModel ưu tiên dòng Flash đầy đủ (không phải lite) mới nhất
        assertEquals("gemini-3-flash-preview", GeminiClient.pickBestFlashModel(models)?.id)
    }

    @Test
    fun verifyApiKeySupportsDynamicModelsAndAutoSwitchesDeprecatedModel() = runTest {
        val modelsJson = """
            {
              "models": [
                {
                  "name": "models/gemini-3-flash-preview",
                  "displayName": "Gemini 3 Flash Preview",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-3.1-pro-preview",
                  "displayName": "Gemini 3.1 Pro Preview",
                  "supportedGenerationMethods": ["generateContent"]
                }
              ]
            }
        """.trimIndent()

        val okClient = GeminiClient(httpClient = mockClient(200, modelsJson))

        // Khi model còn hoạt động -> giữ nguyên
        val exact = okClient.verifyApiKey("KEY", "gemini-3.1-pro-preview").getOrThrow()
        assertTrue(exact.requestedModelAvailable)
        assertFalse(exact.autoSwitched)
        assertEquals("gemini-3.1-pro-preview", exact.resolvedModel)
        assertEquals(2, exact.availableModels.size)

        // Khi model cũ (gemini-2.5-flash) đã bị gỡ -> tự đề xuất/chuyển sang Flash mới nhất
        val switched = okClient.verifyApiKey("KEY", "gemini-2.5-flash").getOrThrow()
        assertFalse(switched.requestedModelAvailable)
        assertTrue(switched.autoSwitched)
        assertEquals("gemini-3-flash-preview", switched.resolvedModel)
        assertEquals("Gemini 3 Flash Preview", switched.resolvedModelDisplayName)

        val unauthorizedClient = GeminiClient(
            httpClient = mockClient(403, """{"error":{"code":403,"message":"API key invalid"}}""")
        )
        val err403 = unauthorizedClient.verifyApiKey("BAD", "gemini-3-flash-preview").exceptionOrNull()
        assertTrue(err403?.message?.contains("API Key") == true)

        val notFoundClient = GeminiClient(
            httpClient = mockClient(404, """{"error":{"code":404,"message":"Model not found"}}""")
        )
        val err404 = notFoundClient.translateSentence("KEY", "gemini-1.5-flash", "Hello", "Hello").exceptionOrNull()
        assertTrue(err404?.message?.contains("Tải danh sách Model") == true)
        assertTrue(err404?.message?.contains("404") == true)

        val rateLimitClient = GeminiClient(
            httpClient = mockClient(429, """{"error":{"code":429,"message":"Quota exceeded"}}""")
        )
        val err429 = rateLimitClient.extractParagraphsFromImage("KEY", "gemini-3-flash-preview", byteArrayOf(9)).exceptionOrNull()
        assertTrue(err429?.message?.contains("429") == true)

        val blankKeyResult = okClient.extractParagraphsFromImage("   ", "gemini-3-flash-preview", byteArrayOf(1))
        assertTrue(blankKeyResult.isFailure)
    }

    @Test
    fun parseExplainAndTranslationAndWordLookupResponses() {
        val explainJson = """
            {
              "candidates": [{
                "content": {
                  "parts": [
                    { "thought": true, "text": "analyzing grammar..." },
                    {
                      "text": "```json\n{\"translation\":\"Mặc dù trời mưa, họ vẫn tiếp tục đi bộ.\",\"grammar_notes\":\"Cấu trúc nhượng bộ Although + S + V.\",\"key_vocabulary\":[{\"word\":\"continue\",\"part_of_speech\":\"v\",\"ipa\":\"/kənˈtɪn.juː/\",\"meaning\":\"tiếp tục\"},{\"word\":\"\",\"meaning\":\"ignore me\"}]}\n```"
                    }
                  ]
                }
              }]
            }
        """.trimIndent()

        val explanation = GeminiClient.parseExplainResponse(explainJson)
        assertEquals("Mặc dù trời mưa, họ vẫn tiếp tục đi bộ.", explanation.translation)
        assertTrue(explanation.grammarNotes.contains("Although"))
        assertEquals(1, explanation.keyVocabulary.size)
        assertEquals("continue", explanation.keyVocabulary[0].word)
        assertEquals("/kənˈtɪn.juː/", explanation.keyVocabulary[0].ipa)

        val translateJson = """
            {
              "candidates": [{
                "content": {
                  "parts": [{ "text": "{\"translation\":\"Đây là một bản dịch tự nhiên.\"}" }]
                }
              }]
            }
        """.trimIndent()
        assertEquals("Đây là một bản dịch tự nhiên.", GeminiClient.parseTranslationResponse(translateJson))

        val lookupJson = """
            {
              "candidates": [{
                "content": {
                  "parts": [{ "text": "{\"word\":\"meticulous\",\"part_of_speech\":\"adj\",\"ipa\":\"/məˈtɪk.jə.ləs/\",\"meaning\":\"tỉ mỉ, kỹ lưỡng\",\"usage_note\":\"Dùng cho công việc cần độ chính xác cao\"}" }]
                }
              }]
            }
        """.trimIndent()
        val lookup = GeminiClient.parseWordLookupResponse(lookupJson, fallbackWord = "meticulous")
        assertEquals("meticulous", lookup.word)
        assertEquals("adj", lookup.partOfSpeech)
        assertEquals("/məˈtɪk.jə.ləs/", lookup.ipa)
        assertEquals("tỉ mỉ, kỹ lưỡng", lookup.meaning)
        assertTrue(lookup.usageNote.contains("chính xác"))
    }

    @Test
    fun synthesizeSpeechWrapsPcmToWavAndSupportsCustomEndpointAndErrorsWhenNoAudio() = runTest {
        val pcmBytes = ByteArray(128) { it.toByte() }
        val base64Pcm = java.util.Base64.getEncoder().encodeToString(pcmBytes)
        val audioJson = """
            {
              "candidates": [{
                "content": {
                  "parts": [{
                    "inlineData": {
                      "mimeType": "audio/L16;codec=pcm;rate=24000",
                      "data": "$base64Pcm"
                    }
                  }]
                }
              }]
            }
        """.trimIndent()

        var captured: Request? = null
        val client = GeminiClient(
            httpClient = mockClient(200, audioJson) { captured = it }
        )

        val audio = client.synthesizeSpeech(
            apiKey = "TEST_KEY_AUDIO",
            model = "models/gemini-2.5-flash-preview-tts",
            text = "Shadowing helps you speak fluently.",
            voiceName = "Kore",
            customEndpoint = ""
        ).getOrThrow()

        assertTrue(com.smartscan.reader.domain.tts.WavEncoder.isWavFormat(audio.wavBytes))
        assertEquals(44 + pcmBytes.size, audio.wavBytes.size)
        assertEquals("TEST_KEY_AUDIO", captured?.header("x-goog-api-key"))
        assertTrue(captured?.url?.encodedPath?.endsWith("/models/gemini-2.5-flash-preview-tts:generateContent") == true)

        // Custom endpoint override
        val customClient = GeminiClient(
            httpClient = mockClient(200, audioJson) { captured = it }
        )
        customClient.synthesizeSpeech(
            apiKey = "",
            model = "ignored",
            text = "Hello",
            voiceName = "Puck",
            customEndpoint = "https://proxy.example.com/v1/audio"
        ).getOrThrow()
        assertEquals("https://proxy.example.com/v1/audio", captured?.url?.toString())
        assertNull(captured?.header("x-goog-api-key"))

        // Model returning text only (no audio part) -> failure for graceful fallback
        val textOnlyClient = GeminiClient(
            httpClient = mockClient(200, """{"candidates":[{"content":{"parts":[{"text":"Not audio"}]}}]}""")
        )
        assertTrue(
            textOnlyClient.synthesizeSpeech("KEY", "gemini-3-flash-preview", "Hello", "Kore").isFailure
        )
    }

    @Test
    fun supportsFloatAndNormalizedBox2dChecksFinishReasonMimeBase64AndBrokenJson() = runTest {
        // Float box_2d (0..1 normalized) và (0..1000 decimal)
        val floatBoxJson = """
            {
              "candidates": [{
                "finishReason": "STOP",
                "content": {
                  "parts": [{
                    "text": "{\"paragraphs\":[{\"text\":\"Norm\",\"box_2d\":[0.1,0.2,0.4,0.8]},{\"text\":\"Dec\",\"box_2d\":[50.4,100.6,200.2,900.8]}]}"
                  }]
                }
              }]
            }
        """.trimIndent()
        val parsed = GeminiClient.parseOcrResponse(floatBoxJson)
        assertEquals(2, parsed.size)
        val r0 = NormalizedRect.fromGeminiBox2d(parsed[0].box2d)
        assertEquals(0.2f, r0.left, 0.01f)
        assertEquals(0.1f, r0.top, 0.01f)
        assertEquals(0.8f, r0.right, 0.01f)
        assertEquals(0.4f, r0.bottom, 0.01f)
        val r1 = NormalizedRect.fromGeminiBox2d(parsed[1].box2d)
        assertEquals(0.101f, r1.left, 0.01f)
        assertEquals(0.050f, r1.top, 0.01f)
        assertEquals(0.901f, r1.right, 0.01f)
        assertEquals(0.200f, r1.bottom, 0.01f)

        // finishReason bị chặn -> ném lỗi thay vì trả rỗng im lặng
        listOf("SAFETY", "RECITATION", "PROHIBITED_CONTENT", "MAX_TOKENS").forEach { reason ->
            val blocked = """{"candidates":[{"finishReason":"$reason","content":{"parts":[]}}]}"""
            val thrown = runCatching { GeminiClient.parseOcrResponse(blocked) }.exceptionOrNull()
            assertTrue("Expected failure for finishReason=$reason", thrown != null && thrown.message.orEmpty().contains(reason))
        }

        // Base64 có newline (MIME format) trong phản hồi audio
        val pcmBytes = ByteArray(64) { (it * 3).toByte() }
        val mimeBase64 = java.util.Base64.getMimeEncoder(16, "\n".toByteArray()).encodeToString(pcmBytes)
        val escapedMime = mimeBase64.replace("\n", "\\n")
        val audioJson = """
            {
              "candidates": [{
                "finishReason": "STOP",
                "content": {
                  "parts": [{
                    "inlineData": {
                      "mimeType": "audio/L16;codec=pcm;rate=24000",
                      "data": "$escapedMime"
                    }
                  }]
                }
              }]
            }
        """.trimIndent()
        val audioClient = GeminiClient(httpClient = mockClient(200, audioJson))
        val wav = audioClient.synthesizeSpeech("KEY", "gemini-2.5-flash-preview-tts", "Hi", "Kore").getOrThrow()
        assertEquals(44 + pcmBytes.size, wav.wavBytes.size)

        // Chuỗi JSON vỡ (bắt đầu bằng {) -> ném SerializationException để kích hoạt fallback
        val brokenTranslate = """{"candidates":[{"content":{"parts":[{"text":"{\"translation\":\"truncated"}]}}]}"""
        val ex = runCatching { GeminiClient.parseTranslationResponse(brokenTranslate) }.exceptionOrNull()
        assertTrue("Expected SerializationException, got $ex", ex is kotlinx.serialization.SerializationException)
    }
}
