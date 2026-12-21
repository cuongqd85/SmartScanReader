package com.smartscan.reader.data.remote

import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.domain.translate.SentenceExplanation
import com.smartscan.reader.domain.translate.VocabSuggestion
import com.smartscan.reader.domain.translate.WordLookupResult
import com.smartscan.reader.domain.tts.AiSpeechSynthesizer
import com.smartscan.reader.domain.tts.SynthesizedAudio
import com.smartscan.reader.domain.tts.WavEncoder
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
import java.util.concurrent.TimeUnit

@Serializable
data class GeminiParagraphDto(
    val text: String = "",
    @SerialName("box_2d") val box2d: List<Int>? = null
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
                        GeminiPart(text = OCR_PROMPT),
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
        val prompt = buildString {
            appendLine("You are an expert English-to-Vietnamese translator for books, articles, and academic documents.")
            appendLine("Translate ONLY the target sentence into natural, accurate Vietnamese, using the surrounding paragraph purely as context to disambiguate pronouns, terms, and tone.")
            appendLine("Do not translate the rest of the paragraph. Do not add notes or quotes unless present in the sentence.")
            if (paragraphContext.isNotBlank() && paragraphContext.trim() != cleanSentence) {
                appendLine()
                appendLine("Paragraph context:")
                appendLine(paragraphContext.trim())
            }
            appendLine()
            appendLine("Target sentence to translate:")
            appendLine(cleanSentence)
        }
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
        val prompt = buildString {
            appendLine("You are an expert English-to-Vietnamese translator for books and documents.")
            appendLine("Translate the following English paragraph into smooth, natural, faithful Vietnamese.")
            appendLine("Preserve the meaning, tone, numbers, and proper nouns accurately. Return only the Vietnamese translation in JSON.")
            appendLine()
            appendLine("Paragraph:")
            appendLine(cleanParagraph)
        }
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
        val prompt = buildString {
            appendLine("You are a helpful English teacher for Vietnamese learners.")
            appendLine("Analyze the target English sentence in context and respond in Vietnamese inside the JSON schema:")
            appendLine("1. \"translation\": Natural Vietnamese translation of the target sentence.")
            appendLine("2. \"grammar_notes\": Concise Vietnamese explanation of the key grammar structures, tense, clauses, or idioms (2-4 short bullet-style sentences separated by newlines).")
            appendLine("3. \"key_vocabulary\": 2 to 5 useful words or phrases from the sentence, each with \"word\", \"part_of_speech\" (e.g. n, v, adj, phrase), \"ipa\" (e.g. /ɪɡˈzæm.pəl/), and \"meaning\" (Vietnamese meaning in this exact context).")
            if (paragraphContext.isNotBlank() && paragraphContext.trim() != cleanSentence) {
                appendLine()
                appendLine("Paragraph context:")
                appendLine(paragraphContext.trim())
            }
            appendLine()
            appendLine("Target sentence:")
            appendLine(cleanSentence)
        }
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
        val prompt = buildString {
            appendLine("You are an English-Vietnamese learner dictionary.")
            appendLine("Explain the target English word/phrase based on how it is used in the given sentence.")
            appendLine("Return JSON with:")
            appendLine("- \"word\": base form or exact phrase")
            appendLine("- \"part_of_speech\": concise label (n, v, adj, adv, prep, phrase...)")
            appendLine("- \"ipa\": standard US IPA transcription enclosed in slashes, e.g. /ˈriː.dər/")
            appendLine("- \"meaning\": clear Vietnamese meaning in this context")
            appendLine("- \"usage_note\": 1 short Vietnamese note on nuance, collocation, or tense form (optional)")
            appendLine()
            appendLine("Target word: $cleanWord")
            if (sentence.isNotBlank()) {
                appendLine("Sentence: ${sentence.trim()}")
            }
        }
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
    ): Result<com.smartscan.reader.domain.ai.AiDocumentNamingPayload> = withContext(Dispatchers.IO) {
        val parts = mutableListOf(
            GeminiPart(
                text = com.smartscan.reader.domain.ai.AiPrompts.documentNamingPrompt(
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
            com.smartscan.reader.domain.ai.AiJsonUtils.parseDocumentNamingPayload(raw, json)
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
                            text = com.smartscan.reader.domain.ai.AiPrompts.summarizeDocumentPrompt(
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
            com.smartscan.reader.domain.ai.AiJsonUtils.parseSummaryPayload(raw, json)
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
        runCatching {
            val collected = fetchRawModelsList(cleanKey)
            mapAllModelsWithCapabilities(collected)
        }.recoverCatching { err ->
            throw when (err) {
                is GeminiRequestException -> err
                is IOException -> IOException("Không thể kết nối mạng để tải danh sách model Gemini.", err)
                else -> err
            }
        }
    }

    private fun fetchRawModelsList(cleanKey: String): List<GeminiModelListItem> {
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

            httpClient.newCall(request).execute().use { response ->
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

        runCatching {
            val collected = fetchRawModelsList(cleanKey)
            filterAndSortModels(collected)
        }.recoverCatching { err ->
            throw when (err) {
                is GeminiRequestException -> err
                is IOException -> IOException("Không thể kết nối mạng để tải danh sách model Gemini.", err)
                else -> err
            }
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

    private fun executeGenerateContent(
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

        return runCatching {
            val request = buildValidatedRequest(url, cleanKey).post(body).build()
            httpClient.newCall(request).execute().use { response ->
                val responseBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw GeminiRequestException(
                        code = response.code,
                        message = mapHttpErrorMessage(response.code, cleanModel, parseErrorDetail(responseBody))
                    )
                }
                responseBody
            }
        }.recoverCatching { err ->
            throw when (err) {
                is GeminiRequestException -> err
                is IOException -> IOException("Không thể kết nối tới Gemini API. Hãy kiểm tra mạng và thử lại.", err)
                else -> err
            }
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

        runCatching {
            val request = buildValidatedRequest(url, cleanKey).post(body).build()
            httpClient.newCall(request).execute().use { response ->
                val responseBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw GeminiRequestException(
                        code = response.code,
                        message = mapHttpErrorMessage(response.code, cleanModel, parseErrorDetail(responseBody))
                    )
                }
                parseAudioResponse(responseBody, json)
            }
        }.recoverCatching { err ->
            throw when (err) {
                is GeminiRequestException -> err
                is IOException -> IOException("Không thể kết nối mạng để tạo giọng đọc AI.", err)
                else -> err
            }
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
        private val CODE_FENCE_REGEX = Regex("""^\s*```(?:json)?\s*(.*?)\s*```\s*$""", RegexOption.DOT_MATCHES_ALL)

        private const val OCR_PROMPT =
            """You are a high-precision OCR engine for scanned book pages, PDFs, and documents (especially English and Vietnamese).
Extract every readable paragraph and heading from the image in exact human reading order.
Rules:
1. For multi-column layouts, read each full column from top to bottom before moving to the next column. Read full-width titles/captions at their natural position.
2. Preserve Vietnamese diacritics, punctuation, numbers, quotations, and abbreviations accurately.
3. Join hyphenated words broken across line wraps within the same paragraph (e.g. "exam-\nple" -> "example") and merge artificial line wraps into continuous paragraph text.
4. Keep distinct headings and paragraphs as separate items in the "paragraphs" array.
5. For each paragraph, provide "box_2d" as [ymin, xmin, ymax, xmax] scaled from 0 to 1000.
6. Skip purely decorative lines or unreadable smudges. Return an empty array if there is no readable text."""

        fun defaultJson(): Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
        }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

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

            val rawText = candidate.content?.parts
                .orEmpty()
                .filter { it.thought != true }
                .mapNotNull { it.text }
                .joinToString("\n")
                .trim()

            if (rawText.isEmpty()) return ""
            return CODE_FENCE_REGEX.matchEntire(rawText)?.groupValues?.get(1)?.trim() ?: rawText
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
            if (unwrappedJson.isEmpty()) return emptyList()
            val payload = json.decodeFromString<GeminiOcrPayloadDto>(unwrappedJson)
            return payload.paragraphs.filter { it.text.isNotBlank() }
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
            if (unwrappedJson.isEmpty()) {
                throw IllegalStateException("Gemini trả về bản dịch trống.")
            }
            val translated = runCatching {
                json.decodeFromString<GeminiTranslationPayloadDto>(unwrappedJson).translation
            }.getOrElse {
                // Fallback nếu model trả plain text thay vì JSON object
                unwrappedJson
            }.trim()

            if (translated.isEmpty()) {
                throw IllegalStateException("Gemini trả về bản dịch trống.")
            }
            return translated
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
            if (unwrappedJson.isEmpty()) {
                throw IllegalStateException("Gemini trả về phân tích câu trống.")
            }
            val raw = json.decodeFromString<SentenceExplanation>(unwrappedJson)
            val cleanedVocab = raw.keyVocabulary
                .map { item ->
                    VocabSuggestion(
                        word = item.word.trim(),
                        partOfSpeech = item.partOfSpeech.trim(),
                        ipa = item.ipa.trim(),
                        meaning = item.meaning.trim()
                    )
                }
                .filter { it.word.isNotEmpty() && it.meaning.isNotEmpty() }

            val cleaned = raw.copy(
                translation = raw.translation.trim(),
                grammarNotes = raw.grammarNotes.trim(),
                keyVocabulary = cleanedVocab
            )
            if (cleaned.translation.isEmpty() && cleaned.grammarNotes.isEmpty() && cleaned.keyVocabulary.isEmpty()) {
                throw IllegalStateException("Không thể đọc nội dung phân tích từ Gemini.")
            }
            return cleaned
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
            if (unwrappedJson.isEmpty()) {
                throw IllegalStateException("Gemini trả về kết quả tra từ trống.")
            }
            val raw = json.decodeFromString<WordLookupResult>(unwrappedJson)
            val meaning = raw.meaning.trim()
            if (meaning.isEmpty()) {
                throw IllegalStateException("Không tìm thấy nghĩa cho từ \"$fallbackWord\".")
            }
            return raw.copy(
                word = raw.word.trim().ifEmpty { fallbackWord },
                partOfSpeech = raw.partOfSpeech.trim(),
                ipa = raw.ipa.trim(),
                meaning = meaning,
                usageNote = raw.usageNote.trim()
            )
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
            val rawBytes = Base64.getDecoder().decode(base64Data)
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

        internal fun mapHttpErrorMessage(code: Int, model: String, detail: String?): String {
            val hint = detail?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            return when (code) {
                400 -> "Yêu cầu hoặc API Key không hợp lệ$hint"
                401, 403 -> "Gemini API Key không đúng hoặc không có quyền truy cập model $model."
                404 -> "Model \"$model\" không tồn tại hoặc đã ngừng hỗ trợ (404). Hãy vào Cài đặt → bấm \"Tải danh sách Model\" để chọn model mới nhất."
                429 -> "Đã vượt giới hạn lượt gọi Gemini (429). Vui lòng chờ ít phút hoặc dùng chế độ Offline."
                in 500..599 -> "Máy chủ Gemini đang tạm bận ($code). Vui lòng thử lại sau."
                else -> "Lỗi gọi Gemini API ($code)$hint"
            }
        }
    }
}
