package com.smartscan.reader.data.remote

import com.smartscan.reader.domain.ai.AiCapability
import com.smartscan.reader.domain.ai.AiDocumentNamingPayload
import com.smartscan.reader.domain.ai.AiJsonUtils
import com.smartscan.reader.domain.ai.AiModelInfo
import com.smartscan.reader.domain.ai.AiPrompts
import com.smartscan.reader.domain.ai.AiProviderClient
import com.smartscan.reader.domain.ai.AiProviderType
import com.smartscan.reader.domain.ai.AiRequestException
import com.smartscan.reader.domain.ai.ResolvedAiProvider
import com.smartscan.reader.domain.translate.SentenceExplanation
import com.smartscan.reader.domain.translate.WordLookupResult
import com.smartscan.reader.domain.tts.SynthesizedAudio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64

/**
 * Adapter 3: Anthropic Messages API (`v1/messages`, `v1/models`).
 * Hỗ trợ Vision base64 image block và structured JSON prompt.
 */
class AnthropicAdapter(
    private val httpClient: OkHttpClient = GeminiClient.defaultHttpClient(),
    private val json: Json = AiJsonUtils.defaultJson()
) : AiProviderClient {

    override suspend fun listModels(provider: ResolvedAiProvider): Result<List<AiModelInfo>> =
        withContext(Dispatchers.IO) {
            if (provider.apiKey.isBlank()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Vui lòng nhập API Key cho Anthropic (Claude).")
                )
            }
            val url = "${normalizeRootUrl(provider.effectiveBaseUrl)}/v1/models"
            runCatching {
                val request = buildRequest(provider, url).get().build()
                httpClient.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw AiRequestException(
                            code = response.code,
                            providerType = AiProviderType.ANTHROPIC,
                            message = AiJsonUtils.mapHttpErrorMessage(
                                providerName = provider.config.displayName,
                                code = response.code,
                                model = "models",
                                detail = parseErrorMessage(body)
                            )
                        )
                    }
                    parseModelsResponse(body, json)
                }
            }.recoverCatching { err ->
                throw when (err) {
                    is AiRequestException -> err
                    is IOException -> IOException(
                        "Không thể kết nối tới Anthropic để tải danh sách model.",
                        err
                    )
                    else -> err
                }
            }
        }

    override suspend fun extractParagraphsFromImage(
        provider: ResolvedAiProvider,
        jpegBytes: ByteArray
    ): Result<List<GeminiParagraphDto>> = withContext(Dispatchers.IO) {
        if (jpegBytes.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Dữ liệu ảnh trống."))
        }
        val b64 = Base64.getEncoder().encodeToString(jpegBytes)
        val content = buildJsonArray {
            add(buildJsonObject {
                put("type", "image")
                put("source", buildJsonObject {
                    put("type", "base64")
                    put("media_type", "image/jpeg")
                    put("data", b64)
                })
            })
            add(buildJsonObject {
                put("type", "text")
                put("text", AiPrompts.OCR_PROMPT)
            })
        }
        executeMessage(provider, content, maxTokens = 4096).mapCatching { text ->
            AiJsonUtils.parseOcrPayload(text, json)
        }
    }

    override suspend fun translateSentence(
        provider: ResolvedAiProvider,
        sentence: String,
        paragraphContext: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (sentence.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Câu cần dịch đang trống."))
        }
        val content = buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", AiPrompts.translateSentencePrompt(sentence, paragraphContext))
            })
        }
        executeMessage(provider, content, maxTokens = 1024).mapCatching { text ->
            AiJsonUtils.parseTranslationPayload(text, json)
        }
    }

    override suspend fun translateParagraph(
        provider: ResolvedAiProvider,
        paragraph: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (paragraph.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Khổ văn cần dịch đang trống."))
        }
        val content = buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", AiPrompts.translateParagraphPrompt(paragraph))
            })
        }
        executeMessage(provider, content, maxTokens = 2048).mapCatching { text ->
            AiJsonUtils.parseTranslationPayload(text, json)
        }
    }

    override suspend fun explainSentenceForLearner(
        provider: ResolvedAiProvider,
        sentence: String,
        paragraphContext: String
    ): Result<SentenceExplanation> = withContext(Dispatchers.IO) {
        if (sentence.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Câu cần phân tích đang trống."))
        }
        val content = buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", AiPrompts.explainSentencePrompt(sentence, paragraphContext))
            })
        }
        executeMessage(provider, content, maxTokens = 1536).mapCatching { text ->
            AiJsonUtils.parseExplainPayload(text, json)
        }
    }

    override suspend fun lookupWordInContext(
        provider: ResolvedAiProvider,
        word: String,
        sentence: String
    ): Result<WordLookupResult> = withContext(Dispatchers.IO) {
        if (word.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Từ cần tra đang trống."))
        }
        val content = buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", AiPrompts.lookupWordPrompt(word, sentence))
            })
        }
        executeMessage(provider, content, maxTokens = 512).mapCatching { text ->
            AiJsonUtils.parseWordLookupPayload(text, fallbackWord = word.trim(), json = json)
        }
    }

    override suspend fun generateDocumentNaming(
        provider: ResolvedAiProvider,
        pageText: String,
        jpegBytes: ByteArray?
    ): Result<AiDocumentNamingPayload> = withContext(Dispatchers.IO) {
        val hasImage = jpegBytes != null && jpegBytes.isNotEmpty()
        val content = buildJsonArray {
            if (hasImage) {
                add(buildJsonObject {
                    put("type", "image")
                    put("source", buildJsonObject {
                        put("type", "base64")
                        put("media_type", "image/jpeg")
                        put("data", Base64.getEncoder().encodeToString(jpegBytes))
                    })
                })
            }
            add(buildJsonObject {
                put("type", "text")
                put("text", AiPrompts.documentNamingPrompt(pageText, hasImage))
            })
        }
        executeMessage(provider, content, maxTokens = 1024).mapCatching { text ->
            AiJsonUtils.parseDocumentNamingPayload(text, json)
        }
    }

    override suspend fun summarizeDocument(
        provider: ResolvedAiProvider,
        documentText: String,
        languageCode: String,
        title: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (documentText.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Nội dung tài liệu cần tóm tắt đang trống."))
        }
        val content = buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", AiPrompts.summarizeDocumentPrompt(documentText, languageCode, title))
            })
        }
        executeMessage(provider, content, maxTokens = 1536).mapCatching { text ->
            AiJsonUtils.parseSummaryPayload(text, json)
        }
    }

    override suspend fun synthesizeSpeech(
        provider: ResolvedAiProvider,
        text: String,
        voiceName: String,
        customEndpoint: String
    ): Result<SynthesizedAudio> {
        return Result.failure(
            UnsupportedOperationException("Anthropic (Claude) không hỗ trợ tổng hợp giọng đọc TTS.")
        )
    }

    private fun executeMessage(
        provider: ResolvedAiProvider,
        userContent: JsonElement,
        maxTokens: Int
    ): Result<String> {
        if (provider.apiKey.isBlank()) {
            return Result.failure(
                IllegalArgumentException("Chưa nhập API Key cho ${provider.config.displayName}.")
            )
        }
        val model = provider.effectiveModel
        if (model.isBlank()) {
            return Result.failure(
                IllegalArgumentException("Chưa chọn Model cho ${provider.config.displayName}.")
            )
        }
        val url = "${normalizeRootUrl(provider.effectiveBaseUrl)}/v1/messages"
        val bodyJson = buildJsonObject {
            put("model", model)
            put("max_tokens", maxTokens)
            put("system", "Respond strictly with a single valid JSON object only. Do not include markdown fences or explanations outside JSON.")
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", userContent)
                })
            })
        }
        val reqBody = bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE)

        return runCatching {
            val request = buildRequest(provider, url).post(reqBody).build()
            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw AiRequestException(
                        code = response.code,
                        providerType = AiProviderType.ANTHROPIC,
                        message = AiJsonUtils.mapHttpErrorMessage(
                            providerName = provider.config.displayName,
                            code = response.code,
                            model = model,
                            detail = parseErrorMessage(rawBody)
                        )
                    )
                }
                extractMessageText(rawBody, json)
            }
        }.recoverCatching { err ->
            throw when (err) {
                is AiRequestException -> err
                is IOException -> IOException(
                    "Không thể kết nối tới Anthropic API. Hãy kiểm tra mạng và thử lại.",
                    err
                )
                else -> err
            }
        }
    }

    private fun buildRequest(provider: ResolvedAiProvider, url: String): Request.Builder {
        val cleanUrl = url.trim()
        require(cleanUrl.startsWith("http://", ignoreCase = true) || cleanUrl.startsWith("https://", ignoreCase = true)) {
            "Base URL của ${provider.config.displayName} không hợp lệ (phải bắt đầu bằng http:// hoặc https://)."
        }
        require(provider.apiKey.none { it == '\n' || it == '\r' || it < ' ' || it.code > 0x7E }) {
            "API Key của ${provider.config.displayName} chứa ký tự không hợp lệ cho HTTP header."
        }
        val builder = try {
            Request.Builder()
                .url(cleanUrl)
                .header("x-api-key", provider.apiKey)
                .header("anthropic-version", ANTHROPIC_VERSION)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Base URL hoặc API Key của ${provider.config.displayName} không hợp lệ.", e)
        }
        provider.config.customHeaders.forEach { (k, v) ->
            val key = k.trim()
            val value = v.trim()
            if (key.isNotEmpty()) {
                try {
                    builder.header(key, value)
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException("Custom header \"$key\" không hợp lệ.", e)
                }
            }
        }
        return builder
    }

    private fun parseErrorMessage(rawBody: String): String? {
        if (rawBody.isBlank()) return null
        return runCatching {
            val root = json.parseToJsonElement(rawBody).jsonObject
            val errObj = root["error"]
            when (errObj) {
                is JsonObject -> errObj["message"]?.jsonPrimitive?.contentOrNull
                is JsonPrimitive -> errObj.contentOrNull
                else -> null
            }
        }.getOrNull()
    }

    companion object {
        const val ANTHROPIC_VERSION = "2023-06-01"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private fun normalizeRootUrl(baseUrl: String): String {
            return baseUrl.trim().trimEnd('/').removeSuffix("/v1")
        }

        internal fun extractMessageText(
            responseBody: String,
            json: Json = AiJsonUtils.defaultJson()
        ): String {
            val root = json.parseToJsonElement(responseBody).jsonObject
            val contentArray = root["content"]?.jsonArray
                ?: throw IllegalStateException("Anthropic không trả về nội dung phản hồi.")
            return contentArray.mapNotNull { block ->
                val obj = block as? JsonObject ?: return@mapNotNull null
                if (obj["type"]?.jsonPrimitive?.contentOrNull == "text") {
                    obj["text"]?.jsonPrimitive?.contentOrNull
                } else {
                    null
                }
            }.joinToString("\n").trim()
        }

        internal fun parseModelsResponse(
            responseBody: String,
            json: Json = AiJsonUtils.defaultJson()
        ): List<AiModelInfo> {
            val root = json.parseToJsonElement(responseBody).jsonObject
            val data = root["data"]?.jsonArray ?: JsonArray(emptyList())
            return data.mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (id.isEmpty()) return@mapNotNull null
                val displayName = obj["display_name"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.isNotBlank() } ?: id
                AiModelInfo(
                    id = id,
                    displayName = displayName,
                    capabilities = setOf(AiCapability.TEXT, AiCapability.VISION)
                )
            }.distinctBy { it.id }
        }
    }
}
