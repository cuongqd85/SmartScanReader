package com.smartscan.reader.data.remote

import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.remote.SharedHttpClient.awaitResponse
import com.smartscan.reader.domain.ai.AiDocumentNamingPayload
import com.smartscan.reader.domain.ai.AiJsonUtils
import com.smartscan.reader.domain.ai.AiPrompts
import com.smartscan.reader.domain.translate.SentenceExplanation
import com.smartscan.reader.domain.translate.WordLookupResult
import com.smartscan.reader.domain.tts.AiSpeechSynthesizer
import com.smartscan.reader.domain.tts.SynthesizedAudio
import com.smartscan.reader.domain.tts.WavEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64
import java.util.Locale

@Serializable
data class GeminiParagraphDto(
    val text: String = "",
    @SerialName("box_2d") val box2d: List<Double>? = null
)

@Serializable
data class GeminiOcrPayloadDto(
    val paragraphs: List<GeminiParagraphDto> = emptyList()
)

@Serializable
data class GeminiTranslationPayloadDto(
    val translation: String = ""
)

@Serializable
private data class GeminiGenerateRequest(
    val contents: List<GeminiContent>,
    val generationConfig: GeminiGenerationConfig
)

@Serializable
private data class GeminiContent(
    val parts: List<GeminiPart>
)

@Serializable
private data class GeminiPart(
    val text: String? = null,
    @SerialName("inline_data") val inlineData: GeminiInlineData? = null
)

@Serializable
private data class GeminiInlineData(
    @SerialName("mime_type") val mimeType: String,
    val data: String
)

@Serializable
private data class GeminiGenerationConfig(
    val temperature: Double = 0.1,
    val responseMimeType: String = "application/json",
    val responseSchema: GeminiSchema? = null
)

@Serializable
private data class GeminiSchema(
    val type: String,
    val properties: Map<String, GeminiSchema>? = null,
    val items: GeminiSchema? = null,
    val required: List<String>? = null
)

@Serializable
private data class GeminiGenerateResponse(
    val candidates: List<GeminiCandidate> = emptyList(),
    val error: GeminiApiError? = null
)

@Serializable
private data class GeminiCandidate(
    val content: GeminiResponseContent? = null,
    val finishReason: String? = null
)

@Serializable
private data class GeminiResponseContent(
    val parts: List<GeminiResponsePart> = emptyList()
)

@Serializable
private data class GeminiResponsePart(
    val text: String? = null,
    val thought: Boolean? = null,
    val inlineData: GeminiResponseInlineData? = null,
    @SerialName("inline_data") val inlineDataSnake: GeminiResponseInlineData? = null
)

@Serializable
private data class GeminiResponseInlineData(
    val mimeType: String? = null,
    @SerialName("mime_type") val mimeTypeSnake: String? = null,
    val data: String? = null
)

@Serializable
private data class GeminiAudioGenerateRequest(
    val contents: List<GeminiContent>,
    val generationConfig: GeminiAudioGenerationConfig
)

@Serializable
private data class GeminiAudioGenerationConfig(
    val responseModalities: List<String> = listOf("AUDIO"),
    val speechConfig: GeminiSpeechConfig
)

@Serializable
private data class GeminiSpeechConfig(
    val voiceConfig: GeminiVoiceConfig
)

@Serializable
private data class GeminiVoiceConfig(
    val prebuiltVoiceConfig: GeminiPrebuiltVoiceConfig
)

@Serializable
private data class GeminiPrebuiltVoiceConfig(
    val voiceName: String
)

@Serializable
data class GeminiModelInfo(
    val id: String,
    val displayName: String,
    val description: String = "",
    val inputTokenLimit: Int? = null,
    val supportedMethods: List<String> = emptyList()
)

@Serializable
data class ApiKeyVerificationResult(
    val requestedModel: String,
    val requestedModelAvailable: Boolean,
    val resolvedModel: String,
    val resolvedModelDisplayName: String,
    val availableModels: List<GeminiModelInfo>,
    val autoSwitched: Boolean
)

@Serializable
private data class GeminiModelsListResponse(
    val models: List<GeminiModelListItem> = emptyList(),
    val nextPageToken: String? = null,
    val error: GeminiApiError? = null
)

@Serializable
private data class GeminiModelListItem(
    val name: String? = null,
    val displayName: String? = null,
    val description: String? = null,
    val inputTokenLimit: Int? = null,
    val supportedGenerationMethods: List<String> = emptyList()
)

@Serializable
private data class GeminiApiError(
    val code: Int? = null,
    val message: String? = null,
    val status: String? = null
)

interface GeminiOcrApi {
    suspend fun extractParagraphsFromImage(
        apiKey: String,
        model: String,
        jpegBytes: ByteArray
    ): Result<List<GeminiParagraphDto>>

    suspend fun listAvailableModels(
        apiKey: String
    ): Result<List<GeminiModelInfo>>

    suspend fun verifyApiKey(
        apiKey: String,
        preferredModel: String
    ): Result<ApiKeyVerificationResult>
}

interface GeminiTranslationApi {
    suspend fun translateSentence(
        apiKey: String,
        model: String,
        sentence: String,
        paragraphContext: String
    ): Result<String>

    suspend fun translateParagraph(
        apiKey: String,
        model: String,
        paragraph: String
    ): Result<String>

    suspend fun explainSentenceForLearner(
        apiKey: String,
        model: String,
        sentence: String,
        paragraphContext: String
    ): Result<SentenceExplanation>

    suspend fun lookupWordInContext(
        apiKey: String,
        model: String,
        word: String,
        sentence: String
    ): Result<WordLookupResult>
}

class GeminiClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val json: Json = defaultJson()
) : GeminiOcrApi, GeminiTranslationApi, AiSpeechSynthesizer {

    override suspend fun extractParagraphsFromImage(
        apiKey: String,
        model: String,
        jpegBytes: ByteArray
    ): Result<List<GeminiParagraphDto>> = withContext(Dispatchers.IO) {
        if (jpegBytes.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Dữ liệu ảnh trống, không thể gửi OCR.")
            )
        }
        val encodedImage = Base64.getEncoder().encodeToString(jpegBytes)
        val requestPayload = GeminiGenerateRequest(
            contents = listOf(
                GeminiContent(
                    parts = listOf(
                        GeminiPart(text = AiPrompts.OCR_PROMPT),
                        GeminiPart(
                            inlineData = GeminiInlineData(
                                mimeType = "image/jpeg",
                                data = encodedImage
                            )
                        )
                    )
                )
            ),
            generationConfig = GeminiGenerationConfig(
                temperature = 0.1,
                responseMimeType = "application/json",
                responseSchema = ocrResponseSchema()
            )
        )
        executeGenerateContent(apiKey, model, requestPayload).mapCatching { body ->
            parseOcrResponse(body, json)
        }
    }

    override suspend fun translateSentence(
        apiKey: String,
        model: String,
        sentence: String,
        paragraphContext: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanSentence = sentence.trim()
        if (cleanSentence.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Câu cần dịch đang trống."))
        }
        val prompt = AiPrompts.translateSentencePrompt(cleanSentence, paragraphContext)
        val requestPayload = GeminiGenerateRequest(
            contents = listOf(GeminiContent(parts = listOf(GeminiPart(text = prompt)))),
            generationConfig = GeminiGenerationConfig(
                temperature = 0.2,
                responseMimeType = "application/json",
                responseSchema = translationResponseSchema()
            )
        )
        executeGenerateContent(apiKey, model, requestPayload).mapCatching { body ->
            parseTranslationResponse(body, json)
        }
    }

    override suspend fun translateParagraph(
        apiKey: String,
        model: String,
        paragraph: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanParagraph = paragraph.trim()
        if (cleanParagraph.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Khổ văn cần dịch đang trống."))
        }
        val prompt = AiPrompts.translateParagraphPrompt(cleanParagraph)
        val requestPayload = GeminiGenerateRequest(
            contents = listOf(GeminiContent(parts = listOf(GeminiPart(text = prompt)))),
            generationConfig = GeminiGenerationConfig(
                temperature = 0.2,
                responseMimeType = "application/json",
                responseSchema = translationResponseSchema()
            )
        )
        executeGenerateContent(apiKey, model, requestPayload).mapCatching { body ->
            parseTranslationResponse(body, json)
        }
    }

    override suspend fun explainSentenceForLearner(
        apiKey: String,
        model: String,
        sentence: String,
        paragraphContext: String
    ): Result<SentenceExplanation> = withContext(Dispatchers.IO) {
        val cleanSentence = sentence.trim()
        if (cleanSentence.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Câu cần phân tích đang trống."))
        }
        val prompt = AiPrompts.explainSentencePrompt(cleanSentence, paragraphContext)
        val requestPayload = GeminiGenerateRequest(
            contents = listOf(GeminiContent(parts = listOf(GeminiPart(text = prompt)))),
            generationConfig = GeminiGenerationConfig(
                temperature = 0.2,
                responseMimeType = "application/json",
                responseSchema = explainResponseSchema()
            )
        )
        executeGenerateContent(apiKey, model, requestPayload).mapCatching { body ->
            parseExplainResponse(body, json)
        }
    }

    override suspend fun lookupWordInContext(
        apiKey: String,
        model: String,
        word: String,
        sentence: String
    ): Result<WordLookupResult> = withContext(Dispatchers.IO) {
        val cleanWord = word.trim()
        if (cleanWord.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Từ cần tra đang trống."))
        }
        val prompt = AiPrompts.lookupWordPrompt(cleanWord, sentence)
        val requestPayload = GeminiGenerateRequest(
            contents = listOf(GeminiContent(parts = listOf(GeminiPart(text = prompt)))),
            generationConfig = GeminiGenerationConfig(
                temperature = 0.15,
                responseMimeType = "application/json",
                responseSchema = wordLookupResponseSchema()
            )
        )
        executeGenerateContent(apiKey, model, requestPayload).mapCatching { body ->
            parseWordLookupResponse(body, fallbackWord = cleanWord, json = json)
        }
    }

    suspend fun generateDocumentNaming(
        apiKey: String,
        model: String,
        pageText: String,
        jpegBytes: ByteArray? = null
    ): Result<AiDocumentNamingPayload> = withContext(Dispatchers.IO) {
        val parts = mutableListOf(
            GeminiPart(
                text = AiPrompts.documentNamingPrompt(
                    pageText = pageText,
                    hasImage = jpegBytes != null && jpegBytes.isNotEmpty()
                )
            )
        )
        if (jpegBytes != null && jpegBytes.isNotEmpty()) {
            parts.add(
                GeminiPart(
                    inlineData = GeminiInlineData(
                        mimeType = "image/jpeg",
                        data = Base64.getEncoder().encodeToString(jpegBytes)
                    )
                )
            )
        }
        val requestPayload = GeminiGenerateRequest(
            contents = listOf(GeminiContent(parts = parts)),
            generationConfig = GeminiGenerationConfig(
                temperature = 0.1,
                responseMimeType = "application/json",
                responseSchema = documentNamingSchema()
            )
        )
        executeGenerateContent(apiKey, model, requestPayload).mapCatching { body ->
            val raw = extractCandidateJsonText(
                responseBody = body,
                json = json,
                emptyErrorMessage = "Gemini không trả về gợi ý đặt tên tài liệu."
            )
            AiJsonUtils.parseDocumentNamingPayload(raw, json)
        }
    }

    suspend fun analyzeImageWithPrompt(
        apiKey: String,
        model: String,
        prompt: String,
        jpegBytes: ByteArray
    ): Result<String> = withContext(Dispatchers.IO) {
        if (jpegBytes.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Dữ liệu ảnh trống, không thể phân tích bằng AI.")
            )
        }
        val encodedImage = Base64.getEncoder().encodeToString(jpegBytes)
        val requestPayload = GeminiGenerateRequest(
            contents = listOf(
                GeminiContent(
                    parts = listOf(
                        GeminiPart(text = prompt),
                        GeminiPart(
                            inlineData = GeminiInlineData(
                                mimeType = "image/jpeg",
                                data = encodedImage
                            )
                        )
                    )
                )
            ),
            generationConfig = GeminiGenerationConfig(
                temperature = 0.1,
                responseMimeType = "application/json",
                responseSchema = null
            )
        )
        executeGenerateContent(apiKey, model, requestPayload).mapCatching { body ->
            extractCandidateJsonText(
                responseBody = body,
                json = json,
                emptyErrorMessage = "Gemini không trả về kết quả phân tích cấu trúc."
            )
        }
    }

    suspend fun summarizeDocument(
        apiKey: String,
        model: String,
        documentText: String,
        languageCode: String,
        title: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        if (documentText.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Nội dung tài liệu cần tóm tắt đang trống."))
        }
        val requestPayload = GeminiGenerateRequest(
            contents = listOf(
                GeminiContent(
                    parts = listOf(
                        GeminiPart(
                            text = AiPrompts.summarizeDocumentPrompt(
                                documentText = documentText,
                                languageCode = languageCode,
                                title = title
                            )
                        )
                    )
                )
            ),
            generationConfig = GeminiGenerationConfig(
                temperature = 0.25,
                responseMimeType = "application/json",
                responseSchema = summaryResponseSchema()
            )
        )
        executeGenerateContent(apiKey, model, requestPayload).mapCatching { body ->
            val raw = extractCandidateJsonText(
                responseBody = body,
                json = json,
                emptyErrorMessage = "Gemini không trả về bản tóm tắt tài liệu."
            )
            AiJsonUtils.parseSummaryPayload(raw, json)
        }
    }

    suspend fun listAllModelsWithCapabilities(
        apiKey: String
    ): Result<List<com.smartscan.reader.domain.ai.AiModelInfo>> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Vui lòng nhập Gemini API Key trước khi tải danh sách model.")
            )
        }
        try {
            val collected = fetchRawModelsList(cleanKey)
            Result.success(mapAllModelsWithCapabilities(collected))
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: GeminiRequestException) {
            Result.failure(err)
        } catch (err: IOException) {
            Result.failure(IOException("Không thể kết nối mạng để tải danh sách model Gemini.", err))
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    private suspend fun fetchRawModelsList(cleanKey: String): List<GeminiModelListItem> {
        val collected = mutableListOf<GeminiModelListItem>()
        var pageToken: String? = null
        var pages = 0
        do {
            val url = buildString {
                append(baseUrl.trimEnd('/'))
                append("/models?pageSize=200")
                if (!pageToken.isNullOrBlank()) {
                    append("&pageToken=")
                    append(java.net.URLEncoder.encode(pageToken, "UTF-8"))
                }
            }
            val request = buildValidatedRequest(url, cleanKey).get().build()

            httpClient.awaitResponse(request).use { response ->
                val responseBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw GeminiRequestException(
                        code = response.code,
                        message = mapHttpErrorMessage(response.code, "models", parseErrorDetail(responseBody))
                    )
                }
                val parsed = json.decodeFromString<GeminiModelsListResponse>(responseBody)
                if (parsed.error != null) {
                    throw GeminiRequestException(
                        code = parsed.error.code ?: 500,
                        message = parsed.error.message ?: "Lỗi phản hồi danh sách model từ Gemini."
                    )
                }
                collected.addAll(parsed.models)
                pageToken = parsed.nextPageToken?.takeIf { it.isNotBlank() }
            }
            pages++
        } while (pageToken != null && pages < 3)
        return collected
    }

    fun withBaseUrl(overrideBaseUrl: String): GeminiClient {
        val clean = overrideBaseUrl.trim().trimEnd('/')
        if (clean.isEmpty() || clean == baseUrl.trim().trimEnd('/')) return this
        return GeminiClient(httpClient = httpClient, baseUrl = clean, json = json)
    }

    override suspend fun listAvailableModels(
        apiKey: String
    ): Result<List<GeminiModelInfo>> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Vui lòng nhập Gemini API Key trước khi tải danh sách model.")
            )
        }

        try {
            val collected = fetchRawModelsList(cleanKey)
            Result.success(filterAndSortModels(collected))
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: GeminiRequestException) {
            Result.failure(err)
        } catch (err: IOException) {
            Result.failure(IOException("Không thể kết nối mạng để tải danh sách model Gemini.", err))
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    override suspend fun verifyApiKey(
        apiKey: String,
        preferredModel: String
    ): Result<ApiKeyVerificationResult> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Vui lòng nhập Gemini API Key trước khi kiểm tra.")
            )
        }
        val cleanPreferred = SettingsDataStore.sanitizeModelName(preferredModel)
        listAvailableModels(cleanKey).mapCatching { models ->
            if (models.isEmpty()) {
                throw IllegalStateException(
                    "API Key hợp lệ nhưng chưa có model Gemini nào hỗ trợ generateContent."
                )
            }
            val requestedMatch = models.firstOrNull { it.id == cleanPreferred }
            if (requestedMatch != null) {
                ApiKeyVerificationResult(
                    requestedModel = cleanPreferred,
                    requestedModelAvailable = true,
                    resolvedModel = requestedMatch.id,
                    resolvedModelDisplayName = requestedMatch.displayName,
                    availableModels = models,
                    autoSwitched = false
                )
            } else {
                val fallback = pickBestFlashModel(models) ?: models.first()
                ApiKeyVerificationResult(
                    requestedModel = cleanPreferred,
                    requestedModelAvailable = false,
                    resolvedModel = fallback.id,
                    resolvedModelDisplayName = fallback.displayName,
                    availableModels = models,
                    autoSwitched = true
                )
            }
        }
    }

    private suspend fun executeGenerateContent(
        apiKey: String,
        model: String,
        requestPayload: GeminiGenerateRequest
    ): Result<String> {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return Result.failure(
                IllegalArgumentException("Chưa cấu hình Gemini API Key. Hãy nhập key trong mục Cài đặt.")
            )
        }
        val cleanModel = SettingsDataStore.sanitizeModelName(model)
        val url = "${baseUrl.trimEnd('/')}/models/$cleanModel:generateContent"
        val body = json.encodeToString(requestPayload).toRequestBody(JSON_MEDIA_TYPE)

        return try {
            val request = buildValidatedRequest(url, cleanKey).post(body).build()
            httpClient.awaitResponse(request).use { response ->
                val responseBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw GeminiRequestException(
                        code = response.code,
                        message = mapHttpErrorMessage(response.code, cleanModel, parseErrorDetail(responseBody))
                    )
                }
                Result.success(responseBody)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: GeminiRequestException) {
            Result.failure(err)
        } catch (err: IOException) {
            Result.failure(IOException("Không thể kết nối tới Gemini API. Hãy kiểm tra mạng và thử lại.", err))
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    override suspend fun synthesizeSpeech(
        apiKey: String,
        model: String,
        text: String,
        voiceName: String,
        customEndpoint: String
    ): Result<SynthesizedAudio> = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Nội dung cần đọc đang trống."))
        }
        val cleanEndpoint = customEndpoint.trim()
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty() && cleanEndpoint.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Chưa cấu hình Gemini API Key cho giọng đọc AI.")
            )
        }
        val cleanModel = SettingsDataStore.sanitizeAiVoiceModel(model)
        val url = cleanEndpoint.ifEmpty {
            "${baseUrl.trimEnd('/')}/models/$cleanModel:generateContent"
        }
        val payload = GeminiAudioGenerateRequest(
            contents = listOf(
                GeminiContent(
                    parts = listOf(
                        GeminiPart(
                            text = "Read the following English text clearly and naturally:\n$cleanText"
                        )
                    )
                )
            ),
            generationConfig = GeminiAudioGenerationConfig(
                responseModalities = listOf("AUDIO"),
                speechConfig = GeminiSpeechConfig(
                    voiceConfig = GeminiVoiceConfig(
                        prebuiltVoiceConfig = GeminiPrebuiltVoiceConfig(
                            voiceName = voiceName.trim().ifEmpty { "Kore" }
                        )
                    )
                )
            )
        )
        val body = json.encodeToString(payload).toRequestBody(JSON_MEDIA_TYPE)

        try {
            val request = buildValidatedRequest(url, cleanKey).post(body).build()
            httpClient.awaitResponse(request).use { response ->
                val responseBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw GeminiRequestException(
                        code = response.code,
                        message = mapHttpErrorMessage(response.code, cleanModel, parseErrorDetail(responseBody))
                    )
                }
                Result.success(parseAudioResponse(responseBody, json))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: GeminiRequestException) {
            Result.failure(err)
        } catch (err: IOException) {
            Result.failure(IOException("Không thể kết nối mạng để tạo giọng đọc AI.", err))
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    private fun buildValidatedRequest(url: String, apiKey: String): Request.Builder {
        val cleanUrl = url.trim()
        require(cleanUrl.startsWith("http://", ignoreCase = true) || cleanUrl.startsWith("https://", ignoreCase = true)) {
            "Base URL của Gemini không hợp lệ (phải bắt đầu bằng http:// hoặc https://)."
        }
        val builder = try {
            Request.Builder().url(cleanUrl)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Base URL của Gemini không hợp lệ: $cleanUrl", e)
        }
        if (apiKey.isNotBlank()) {
            require(apiKey.none { it == '\n' || it == '\r' || it < ' ' || it.code > 0x7E }) {
                "Gemini API Key chứa ký tự không hợp lệ cho HTTP header."
            }
            try {
                builder.header("x-goog-api-key", apiKey)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("Gemini API Key chứa ký tự không hợp lệ.", e)
            }
        }
        return builder
    }

    private fun parseErrorDetail(responseBody: String): String? {
        if (responseBody.isBlank()) return null
        return runCatching {
            json.decodeFromString<GeminiGenerateResponse>(responseBody).error?.message
        }.getOrNull()
    }

    class GeminiRequestException(
        val code: Int,
        override val message: String
    ) : Exception(message)

    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val BLOCKED_FINISH_REASONS = setOf(
            "SAFETY",
            "RECITATION",
            "PROHIBITED_CONTENT",
            "MAX_TOKENS"
        )

        fun defaultJson(): Json = AiJsonUtils.defaultJson()

        fun defaultHttpClient(): OkHttpClient = SharedHttpClient.forAi()

        private fun ocrResponseSchema(): GeminiSchema = GeminiSchema(
            type = "OBJECT",
            properties = mapOf(
                "paragraphs" to GeminiSchema(
                    type = "ARRAY",
                    items = GeminiSchema(
                        type = "OBJECT",
                        properties = mapOf(
                            "text" to GeminiSchema(type = "STRING"),
                            "box_2d" to GeminiSchema(
                                type = "ARRAY",
                                items = GeminiSchema(type = "INTEGER")
                            )
                        ),
                        required = listOf("text")
                    )
                )
            ),
            required = listOf("paragraphs")
        )

        private fun translationResponseSchema(): GeminiSchema = GeminiSchema(
            type = "OBJECT",
            properties = mapOf(
                "translation" to GeminiSchema(type = "STRING")
            ),
            required = listOf("translation")
        )

        private fun summaryResponseSchema(): GeminiSchema = GeminiSchema(
            type = "OBJECT",
            properties = mapOf(
                "summary" to GeminiSchema(type = "STRING")
            ),
            required = listOf("summary")
        )

        private fun explainResponseSchema(): GeminiSchema = GeminiSchema(
            type = "OBJECT",
            properties = mapOf(
                "translation" to GeminiSchema(type = "STRING"),
                "grammar_notes" to GeminiSchema(type = "STRING"),
                "key_vocabulary" to GeminiSchema(
                    type = "ARRAY",
                    items = GeminiSchema(
                        type = "OBJECT",
                        properties = mapOf(
                            "word" to GeminiSchema(type = "STRING"),
                            "part_of_speech" to GeminiSchema(type = "STRING"),
                            "ipa" to GeminiSchema(type = "STRING"),
                            "meaning" to GeminiSchema(type = "STRING")
                        ),
                        required = listOf("word", "meaning")
                    )
                )
            ),
            required = listOf("translation", "grammar_notes", "key_vocabulary")
        )

        private fun wordLookupResponseSchema(): GeminiSchema = GeminiSchema(
            type = "OBJECT",
            properties = mapOf(
                "word" to GeminiSchema(type = "STRING"),
                "part_of_speech" to GeminiSchema(type = "STRING"),
                "ipa" to GeminiSchema(type = "STRING"),
                "meaning" to GeminiSchema(type = "STRING"),
                "usage_note" to GeminiSchema(type = "STRING")
            ),
            required = listOf("word", "meaning")
        )

        private fun documentNamingSchema(): GeminiSchema = GeminiSchema(
            type = "OBJECT",
            properties = mapOf(
                "category" to GeminiSchema(type = "STRING"),
                "doc_date_yymmdd" to GeminiSchema(type = "STRING"),
                "doc_type_code" to GeminiSchema(type = "STRING"),
                "doc_number" to GeminiSchema(type = "STRING"),
                "short_summary" to GeminiSchema(type = "STRING"),
                "alternative_titles" to GeminiSchema(
                    type = "ARRAY",
                    items = GeminiSchema(type = "STRING")
                ),
                "suggested_folder" to GeminiSchema(type = "STRING"),
                "one_line_summary" to GeminiSchema(type = "STRING")
            ),
            required = listOf("category", "short_summary", "one_line_summary")
        )

        private fun mapAllModelsWithCapabilities(
            items: List<GeminiModelListItem>
        ): List<com.smartscan.reader.domain.ai.AiModelInfo> {
            val hardExcluded = listOf("embedding", "aqa", "imagen", "veo", "robotics", "computer-use")
            return items.mapNotNull { item ->
                val rawName = item.name?.trim().orEmpty()
                val id = rawName.removePrefix("models/").trim()
                if (id.isEmpty()) return@mapNotNull null
                val lowerId = id.lowercase()
                val supportsGenerate = item.supportedGenerationMethods.any {
                    it.equals("generateContent", ignoreCase = true)
                }
                if (!supportsGenerate) return@mapNotNull null
                if (hardExcluded.any { lowerId.contains(it) }) return@mapNotNull null

                val caps = mutableSetOf<com.smartscan.reader.domain.ai.AiCapability>()
                val isTts = lowerId.contains("tts")
                val isAudio = isTts || lowerId.contains("audio") || lowerId.contains("live")
                if (isAudio) {
                    caps.add(com.smartscan.reader.domain.ai.AiCapability.AUDIO)
                }
                if (!isTts) {
                    caps.add(com.smartscan.reader.domain.ai.AiCapability.TEXT)
                    if (lowerId.startsWith("gemini-") && !lowerId.contains("text-")) {
                        caps.add(com.smartscan.reader.domain.ai.AiCapability.VISION)
                    }
                }
                com.smartscan.reader.domain.ai.AiModelInfo(
                    id = id,
                    displayName = item.displayName?.trim()?.takeIf { it.isNotBlank() } ?: id,
                    description = item.description?.trim().orEmpty(),
                    capabilities = caps,
                    inputTokenLimit = item.inputTokenLimit
                )
            }
                .distinctBy { it.id }
                .sortedWith(
                    compareByDescending<com.smartscan.reader.domain.ai.AiModelInfo> {
                        modelVersionScore(it.id)
                    }
                        .thenByDescending { modelTierScore(it.id) }
                        .thenByDescending { modelStabilityScore(it.id) }
                        .thenBy { it.id }
                )
        }

        private fun checkFinishReason(candidate: GeminiCandidate) {
            val reason = candidate.finishReason?.trim()?.uppercase(Locale.ROOT)
            if (reason != null && reason in BLOCKED_FINISH_REASONS) {
                throw GeminiRequestException(
                    code = 502,
                    message = "Gemini dừng phản hồi do $reason."
                )
            }
        }

        private fun extractCandidateJsonText(
            responseBody: String,
            json: Json,
            emptyErrorMessage: String
        ): String {
            val envelope = json.decodeFromString<GeminiGenerateResponse>(responseBody)
            if (envelope.error != null) {
                throw GeminiRequestException(
                    code = envelope.error.code ?: 500,
                    message = envelope.error.message ?: "Lỗi phản hồi từ Gemini API."
                )
            }
            val candidate = envelope.candidates.firstOrNull()
                ?: throw IllegalStateException(emptyErrorMessage)

            checkFinishReason(candidate)

            val rawText = candidate.content?.parts
                .orEmpty()
                .filter { it.thought != true }
                .mapNotNull { it.text }
                .joinToString("\n")
                .trim()

            if (rawText.isEmpty()) return ""
            return AiJsonUtils.unwrapJsonText(rawText)
        }

        internal fun parseOcrResponse(
            responseBody: String,
            json: Json = defaultJson()
        ): List<GeminiParagraphDto> {
            val unwrappedJson = extractCandidateJsonText(
                responseBody = responseBody,
                json = json,
                emptyErrorMessage = "Gemini không trả về kết quả OCR cho trang này."
            )
            return AiJsonUtils.parseOcrPayload(unwrappedJson, json)
        }

        internal fun parseTranslationResponse(
            responseBody: String,
            json: Json = defaultJson()
        ): String {
            val unwrappedJson = extractCandidateJsonText(
                responseBody = responseBody,
                json = json,
                emptyErrorMessage = "Gemini không trả về bản dịch."
            )
            return AiJsonUtils.parseTranslationPayload(unwrappedJson, json)
        }

        internal fun parseExplainResponse(
            responseBody: String,
            json: Json = defaultJson()
        ): SentenceExplanation {
            val unwrappedJson = extractCandidateJsonText(
                responseBody = responseBody,
                json = json,
                emptyErrorMessage = "Gemini không trả về kết quả phân tích câu."
            )
            return AiJsonUtils.parseExplainPayload(unwrappedJson, json)
        }

        internal fun parseWordLookupResponse(
            responseBody: String,
            fallbackWord: String,
            json: Json = defaultJson()
        ): WordLookupResult {
            val unwrappedJson = extractCandidateJsonText(
                responseBody = responseBody,
                json = json,
                emptyErrorMessage = "Gemini không trả về nghĩa của từ."
            )
            return AiJsonUtils.parseWordLookupPayload(unwrappedJson, fallbackWord, json)
        }

        internal fun parseAudioResponse(
            responseBody: String,
            json: Json = defaultJson()
        ): SynthesizedAudio {
            val envelope = json.decodeFromString<GeminiGenerateResponse>(responseBody)
            if (envelope.error != null) {
                throw GeminiRequestException(
                    code = envelope.error.code ?: 500,
                    message = envelope.error.message ?: "Lỗi tổng hợp giọng đọc từ Gemini API."
                )
            }
            val firstCandidate = envelope.candidates.firstOrNull()
            if (firstCandidate != null) {
                checkFinishReason(firstCandidate)
            }
            val inlineAudio = envelope.candidates
                .flatMap { it.content?.parts.orEmpty() }
                .firstNotNullOfOrNull { part -> part.inlineData ?: part.inlineDataSnake }
                ?: throw IllegalStateException("Model hiện tại không trả dữ liệu âm thanh (AUDIO).")

            val base64Data = inlineAudio.data?.trim().orEmpty()
            if (base64Data.isEmpty()) {
                throw IllegalStateException("Dữ liệu âm thanh từ Gemini API đang trống.")
            }
            val mimeType = (inlineAudio.mimeType ?: inlineAudio.mimeTypeSnake)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "audio/L16;rate=24000"
            val rawBytes = Base64.getMimeDecoder().decode(base64Data)
            val wavBytes = WavEncoder.ensureWavBytes(rawBytes, mimeType)
            if (wavBytes.size <= 44) {
                throw IllegalStateException("Dữ liệu âm thanh WAV không hợp lệ.")
            }
            return SynthesizedAudio(wavBytes = wavBytes, mimeType = "audio/wav")
        }

        private val EXCLUDED_MODEL_KEYWORDS = listOf(
            "embedding", "aqa", "imagen", "veo", "tts", "audio",
            "robotics", "computer-use", "deep-research", "nano-banana",
            "learnlm", "gemma", "medgemma"
        )
        private val MODEL_VERSION_REGEX = Regex("""^gemini-(\d+)(?:\.(\d+))?""")

        internal fun parseModelsListResponse(
            responseBody: String,
            json: Json = defaultJson()
        ): List<GeminiModelInfo> {
            val parsed = json.decodeFromString<GeminiModelsListResponse>(responseBody)
            if (parsed.error != null) {
                throw GeminiRequestException(
                    code = parsed.error.code ?: 500,
                    message = parsed.error.message ?: "Lỗi phản hồi danh sách model từ Gemini."
                )
            }
            return filterAndSortModels(parsed.models)
        }

        private fun filterAndSortModels(items: List<GeminiModelListItem>): List<GeminiModelInfo> {
            return items.mapNotNull { item ->
                val rawName = item.name?.trim().orEmpty()
                val id = rawName.removePrefix("models/").trim()
                val lowerId = id.lowercase()
                val supportsGenerate = item.supportedGenerationMethods.any {
                    it.equals("generateContent", ignoreCase = true)
                }
                if (!supportsGenerate || !lowerId.startsWith("gemini-")) return@mapNotNull null
                if (EXCLUDED_MODEL_KEYWORDS.any { keyword -> lowerId.contains(keyword) }) return@mapNotNull null

                GeminiModelInfo(
                    id = id,
                    displayName = item.displayName?.trim()?.takeIf { it.isNotBlank() } ?: id,
                    description = item.description?.trim().orEmpty(),
                    inputTokenLimit = item.inputTokenLimit,
                    supportedMethods = item.supportedGenerationMethods
                )
            }
                .distinctBy { it.id }
                .sortedWith(
                    compareByDescending<GeminiModelInfo> { modelVersionScore(it.id) }
                        .thenByDescending { modelTierScore(it.id) }
                        .thenByDescending { modelStabilityScore(it.id) }
                        .thenBy { it.id }
                )
        }

        internal fun pickBestFlashModel(models: List<GeminiModelInfo>): GeminiModelInfo? {
            return models.firstOrNull {
                val lower = it.id.lowercase()
                lower.contains("flash") && !lower.contains("lite") && !lower.contains("image") && !lower.contains("live")
            } ?: models.firstOrNull {
                val lower = it.id.lowercase()
                lower.contains("flash") && !lower.contains("image") && !lower.contains("live")
            } ?: models.firstOrNull()
        }

        private fun modelVersionScore(id: String): Int {
            val match = MODEL_VERSION_REGEX.find(id.lowercase()) ?: return 0
            val major = match.groupValues[1].toIntOrNull() ?: 0
            val minor = match.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
            return major * 100 + minor
        }

        private fun modelTierScore(id: String): Int {
            val lower = id.lowercase()
            return when {
                lower.contains("image") || lower.contains("live") -> 0
                lower.contains("flash") && !lower.contains("lite") -> 4
                lower.contains("pro") -> 3
                lower.contains("flash-lite") || lower.contains("lite") -> 2
                else -> 1
            }
        }

        private fun modelStabilityScore(id: String): Int {
            val lower = id.lowercase()
            return when {
                lower.contains("exp") || lower.contains("thinking") -> 0
                lower.contains("preview") && lower.contains("-0") -> 1
                lower.contains("preview") -> 2
                lower.contains("latest") -> 3
                else -> 4
            }
        }

        internal fun mapHttpErrorMessage(code: Int, model: String, detail: String?): String =
            AiJsonUtils.mapHttpErrorMessage("Gemini", code, model, detail)
    }
}
