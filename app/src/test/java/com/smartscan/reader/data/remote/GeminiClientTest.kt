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
            model = "models/gemini-2.5-flash",
            jpegBytes = byteArrayOf(1, 2, 3)
        ).getOrThrow()

        assertEquals(1, result.size)
        assertEquals("Hello OCR", result[0].text)
        val req = capturedRequest!!
        assertEquals("TEST_KEY_123", req.header("x-goog-api-key"))
        assertNull(req.url.queryParameter("key"))
        assertTrue(req.url.encodedPath.endsWith("/models/gemini-2.5-flash:generateContent"))
    }

    @Test
    fun verifyApiKeyReturnsDisplayNameAndMapsHttpErrors() = runTest {
        val okClient = GeminiClient(
            httpClient = mockClient(200, """{"name":"models/gemini-2.5-flash","displayName":"Gemini 2.5 Flash"}""")
        )
        assertEquals(
            "Gemini 2.5 Flash",
            okClient.verifyApiKey("KEY", "gemini-2.5-flash").getOrThrow()
        )

        val unauthorizedClient = GeminiClient(
            httpClient = mockClient(403, """{"error":{"code":403,"message":"API key invalid"}}""")
        )
        val err403 = unauthorizedClient.verifyApiKey("BAD", "gemini-2.5-flash").exceptionOrNull()
        assertTrue(err403?.message?.contains("API Key") == true)

        val rateLimitClient = GeminiClient(
            httpClient = mockClient(429, """{"error":{"code":429,"message":"Quota exceeded"}}""")
        )
        val err429 = rateLimitClient.extractParagraphsFromImage("KEY", "gemini-2.5-flash", byteArrayOf(9)).exceptionOrNull()
        assertTrue(err429?.message?.contains("429") == true)

        val blankKeyResult = okClient.extractParagraphsFromImage("   ", "gemini-2.5-flash", byteArrayOf(1))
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
}
