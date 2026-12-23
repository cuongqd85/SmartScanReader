package com.smartscan.reader.data.remote

import com.smartscan.reader.data.remote.SharedHttpClient.awaitResponse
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
import com.smartscan.reader.domain.tts.WavEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64

@Serializable
private data class OpenAiSpeechRequest(
    val model: String,
    val input: String,
    val voice: String = "alloy",
    @SerialName("response_format") val responseFormat: String = "wav"
)

/**
 * Adapter 2: Phủ toàn bộ nhà cung cấp tương thích chuẩn OpenAI:
 * OpenAI, OpenRouter, Groq, Mistral, DeepSeek, Ollama / Custom OpenAI-compatible.
 * Hỗ trợ Vision `image_url` base64, JSON mode (tự fallback nếu endpoint không hỗ trợ),
 * `GET /models`, và OpenAI-compatible TTS `/audio/speech`.
 */
class OpenAiCompatibleAdapter(
    private val httpClient: OkHttpClient = SharedHttpClient.forAi(),
    private val json: Json = AiJsonUtils.defaultJson()
) : AiProviderClient {

    override suspend fun listModels(provider: ResolvedAiProvider): Result<List<AiModelInfo>> =
        withContext(Dispatchers.IO) {
            if (provider.config.type.requiresApiKey && provider.apiKey.isBlank()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Vui lòng nhập API Key cho ${provider.config.displayName}.")
                )
            }
            val url = "${provider.effectiveBaseUrl}/models"
            try {
                val request = buildRequest(provider, url).get().build()
                httpClient.awaitResponse(request).use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw AiRequestException(
                            code = response.code,
                            providerType = provider.config.type,
                            message = AiJsonUtils.mapHttpErrorMessage(
                                providerName = provider.config.displayName,
                                code = response.code,
                                model = "models",
                                detail = parseErrorMessage(body)
                            )
                        )
                    }
                    Result.success(parseModelsResponse(body, provider.config.type, json))
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: AiRequestException) {
                Result.failure(err)
            } catch (err: IOException) {
                Result.failure(
                    IOException(
                        "Không thể kết nối tới ${provider.config.displayName} để tải danh sách model.",
                        err
                    )
                )
            } catch (err: Throwable) {
                Result.failure(err)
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
        val userContent = buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", AiPrompts.OCR_PROMPT)
            })
            add(buildJsonObject {
                put("type", "image_url")
                put("image_url", buildJsonObject {
                    put("url", "data:image/jpeg;base64,$b64")
                })
            })
        }
        executeChatCompletion(provider, userContent, temperature = 0.1).mapCatching { text ->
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
        val content = JsonPrimitive(AiPrompts.translateSentencePrompt(sentence, paragraphContext))
        executeChatCompletion(provider, content, temperature = 0.2).mapCatching { text ->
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
        val content = JsonPrimitive(AiPrompts.translateParagraphPrompt(paragraph))
        executeChatCompletion(provider, content, temperature = 0.2).mapCatching { text ->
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
        val content = JsonPrimitive(AiPrompts.explainSentencePrompt(sentence, paragraphContext))
        executeChatCompletion(provider, content, temperature = 0.2).mapCatching { text ->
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
        val content = JsonPrimitive(AiPrompts.lookupWordPrompt(word, sentence))
        executeChatCompletion(provider, content, temperature = 0.15).mapCatching { text ->
            AiJsonUtils.parseWordLookupPayload(text, fallbackWord = word.trim(), json = json)
        }
    }

    override suspend fun generateDocumentNaming(
        provider: ResolvedAiProvider,
        pageText: String,
        jpegBytes: ByteArray?
    ): Result<AiDocumentNamingPayload> = withContext(Dispatchers.IO) {
        val hasImage = jpegBytes != null && jpegBytes.isNotEmpty() && provider.config.type.supportsVision
        val promptText = AiPrompts.documentNamingPrompt(pageText, hasImage)
        val userContent: JsonElement = if (hasImage) {
            val b64 = Base64.getEncoder().encodeToString(jpegBytes)
            buildJsonArray {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", promptText)
                })
                add(buildJsonObject {
                    put("type", "image_url")
                    put("image_url", buildJsonObject {
                        put("url", "data:image/jpeg;base64,$b64")
                    })
                })
            }
        } else {
            JsonPrimitive(promptText)
        }
        executeChatCompletion(provider, userContent, temperature = 0.1).mapCatching { text ->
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
        val content = JsonPrimitive(AiPrompts.summarizeDocumentPrompt(documentText, languageCode, title))
        executeChatCompletion(provider, content, temperature = 0.25).mapCatching { text ->
            AiJsonUtils.parseSummaryPayload(text, json)
        }
    }

    override suspend fun analyzeImageWithPrompt(
        provider: ResolvedAiProvider,
        prompt: String,
        jpegBytes: ByteArray
    ): Result<String> = withContext(Dispatchers.IO) {
        if (jpegBytes.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Dữ liệu ảnh trống."))
        }
        val b64 = Base64.getEncoder().encodeToString(jpegBytes)
        val userContent = buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", prompt)
            })
            add(buildJsonObject {
                put("type", "image_url")
                put("image_url", buildJsonObject {
                    put("url", "data:image/jpeg;base64,$b64")
                })
            })
        }
        executeChatCompletion(provider, userContent, temperature = 0.1)
    }

    override suspend fun synthesizeSpeech(
        provider: ResolvedAiProvider,
        text: String,
        voiceName: String,
        customEndpoint: String
    ): Result<SynthesizedAudio> = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Nội dung cần đọc đang trống."))
        }
        if (provider.config.type.requiresApiKey && provider.apiKey.isBlank() && customEndpoint.isBlank()) {
            return@withContext Result.failure(
                IllegalArgumentException("Chưa cấu hình API Key cho ${provider.config.displayName}.")
            )
        }
        val audioModel = provider.effectiveAudioModel
        if (audioModel.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Chưa chọn Audio Model cho ${provider.config.displayName}.")
            )
        }
        val mappedVoice = mapVoiceName(provider.config.type, voiceName)
        val url = customEndpoint.trim().ifEmpty {
            "${provider.effectiveBaseUrl}/audio/speech"
        }
        val payload = OpenAiSpeechRequest(
            model = audioModel,
            input = cleanText,
            voice = mappedVoice,
            responseFormat = "wav"
        )
        val reqBody = json.encodeToString(payload).toRequestBody(JSON_MEDIA_TYPE)

        try {
            val request = buildRequest(provider, url).post(reqBody).build()
            httpClient.awaitResponse(request).use { response ->
                val rawBytes = response.body?.bytes() ?: ByteArray(0)
                if (!response.isSuccessful) {
                    val errText = rawBytes.toString(Charsets.UTF_8)
                    throw AiRequestException(
                        code = response.code,
                        providerType = provider.config.type,
                        message = AiJsonUtils.mapHttpErrorMessage(
                            providerName = provider.config.displayName,
                            code = response.code,
                            model = audioModel,
                            detail = parseErrorMessage(errText)
                        )
                    )
                }
                if (rawBytes.size <= 32) {
                    throw IllegalStateException("Dữ liệu âm thanh trả về trống.")
                }
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                val audio = if (contentType.contains("mpeg") || contentType.contains("mp3") || isMp3Bytes(rawBytes)) {
                    SynthesizedAudio(wavBytes = rawBytes, mimeType = "audio/mpeg")
                } else {
                    val wav = WavEncoder.ensureWavBytes(rawBytes, contentType.ifEmpty { "audio/wav" })
                    SynthesizedAudio(wavBytes = wav, mimeType = "audio/wav")
                }
                Result.success(audio)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: AiRequestException) {
            Result.failure(err)
        } catch (err: IOException) {
            Result.failure(
                IOException(
                    "Không thể kết nối mạng tới ${provider.config.displayName} TTS.",
                    err
                )
            )
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    private suspend fun executeChatCompletion(
        provider: ResolvedAiProvider,
        userContent: JsonElement,
        temperature: Double
    ): Result<String> {
        if (provider.config.type.requiresApiKey && provider.apiKey.isBlank()) {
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

        val firstAttempt = callChatCompletions(provider, model, userContent, temperature, includeJsonMode = true)
        if (firstAttempt.isSuccess) return firstAttempt

        val err = firstAttempt.exceptionOrNull()
        // Một số endpoint/model custom không hỗ trợ response_format: json_object (HTTP 400 hoặc 422) -> tự thử lại bỏ trường này.
        if (err is AiRequestException && err.code in setOf(400, 422) &&
            (err.message.contains("response_format", true) ||
                err.message.contains("json_object", true) ||
                err.message.contains("structured", true))
        ) {
            return callChatCompletions(provider, model, userContent, temperature, includeJsonMode = false)
        }
        return firstAttempt
    }

    private suspend fun callChatCompletions(
        provider: ResolvedAiProvider,
        model: String,
        userContent: JsonElement,
        temperature: Double,
        includeJsonMode: Boolean
    ): Result<String> {
        val url = "${provider.effectiveBaseUrl}/chat/completions"
        val bodyJson = buildJsonObject {
            put("model", model)
            if (!isReasoningModel(model)) {
                put("temperature", temperature)
            }
            if (includeJsonMode) {
                put("response_format", buildJsonObject {
                    put("type", "json_object")
                })
            }
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", "Always respond with a single valid JSON object only, with no extra commentary.")
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", userContent)
                })
            })
        }
        val requestBody = bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE)

        return try {
            val request = buildRequest(provider, url).post(requestBody).build()
            httpClient.awaitResponse(request).use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw AiRequestException(
                        code = response.code,
                        providerType = provider.config.type,
                        message = AiJsonUtils.mapHttpErrorMessage(
                            providerName = provider.config.displayName,
                            code = response.code,
                            model = model,
                            detail = parseErrorMessage(rawBody)
                        )
                    )
                }
                Result.success(extractMessageText(rawBody, provider.config.displayName, json))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: AiRequestException) {
            Result.failure(err)
        } catch (err: IOException) {
            Result.failure(
                IOException(
                    "Không thể kết nối tới ${provider.config.displayName}. Hãy kiểm tra mạng và thử lại.",
                    err
                )
            )
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    private fun buildRequest(provider: ResolvedAiProvider, url: String): Request.Builder {
        val cleanUrl = url.trim()
        require(cleanUrl.startsWith("http://", ignoreCase = true) || cleanUrl.startsWith("https://", ignoreCase = true)) {
            "Base URL của ${provider.config.displayName} không hợp lệ (phải bắt đầu bằng http:// hoặc https://)."
        }
        val builder = try {
            Request.Builder().url(cleanUrl)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Base URL của ${provider.config.displayName} không hợp lệ: $cleanUrl", e)
        }
        if (provider.apiKey.isNotBlank()) {
            require(provider.apiKey.none { it == '\n' || it == '\r' || it < ' ' || it.code > 0x7E }) {
                "API Key của ${provider.config.displayName} chứa ký tự không hợp lệ cho HTTP header."
            }
            builder.header("Authorization", "Bearer ${provider.apiKey}")
        }
        if (provider.config.type == AiProviderType.OPENROUTER) {
            if (provider.config.customHeaders.keys.none { it.equals("HTTP-Referer", true) }) {
                builder.header("HTTP-Referer", "https://github.com/cuongqd85/SmartScanReader")
            }
            if (provider.config.customHeaders.keys.none { it.equals("X-Title", true) }) {
                builder.header("X-Title", "SmartScan Reader")
            }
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
            val root = json.parseToJsonElement(rawBody) as? JsonObject ?: return@runCatching null
            val errObj = root["error"]
            when (errObj) {
                is JsonObject -> (errObj["message"] as? JsonPrimitive)?.contentOrNull
                is JsonPrimitive -> errObj.contentOrNull
                else -> (root["message"] as? JsonPrimitive)?.contentOrNull
            }
        }.getOrNull()
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val REASONING_MODEL_REGEX = Regex("""(?:^|/)(?:o[134](?:[-.]|$)|gpt-5(?:[-.]|$))""", RegexOption.IGNORE_CASE)

        internal fun isReasoningModel(model: String): Boolean =
            REASONING_MODEL_REGEX.containsMatchIn(model.trim())

        private fun mapVoiceName(type: AiProviderType, rawVoice: String): String {
            val lower = rawVoice.lowercase()
            return when (type) {
                AiProviderType.GROQ -> when {
                    lower.contains("puck") -> "Arista-PlayAI"
                    else -> "Celeste-PlayAI"
                }
                else -> when {
                    lower.contains("puck") -> "echo"
                    lower.contains("kore") -> "nova"
                    rawVoice.isNotBlank() -> rawVoice.lowercase()
                    else -> "alloy"
                }
            }
        }

        private fun isMp3Bytes(bytes: ByteArray): Boolean {
            if (bytes.size < 3) return false
            val isId3 = bytes[0] == 'I'.code.toByte() &&
                bytes[1] == 'D'.code.toByte() &&
                bytes[2] == '3'.code.toByte()
            val isMpegSync = (bytes[0].toInt() and 0xFF) == 0xFF &&
                (bytes[1].toInt() and 0xE0) == 0xE0
            return isId3 || isMpegSync
        }

        internal fun extractMessageText(
            responseBody: String,
            providerName: String,
            json: Json = AiJsonUtils.defaultJson()
        ): String {
            val root = json.parseToJsonElement(responseBody) as? JsonObject
                ?: throw IllegalStateException("$providerName trả về phản hồi JSON không hợp lệ.")
            val choices = root["choices"] as? JsonArray
                ?: throw IllegalStateException("$providerName không trả về choices hợp lệ.")
            val firstChoice = choices.firstOrNull() as? JsonObject
                ?: throw IllegalStateException("$providerName không trả về kết quả.")
            val messageObj = firstChoice["message"] as? JsonObject
                ?: throw IllegalStateException("$providerName trả về message không hợp lệ.")
            val contentElement = messageObj["content"]
                ?: throw IllegalStateException("$providerName trả về nội dung trống.")
            return when (contentElement) {
                is JsonPrimitive -> contentElement.contentOrNull.orEmpty()
                is JsonArray -> contentElement.mapNotNull { item ->
                    ((item as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull
                }.joinToString("\n")
                else -> ""
            }.trim()
        }

        internal fun parseModelsResponse(
            responseBody: String,
            providerType: AiProviderType,
            json: Json = AiJsonUtils.defaultJson()
        ): List<AiModelInfo> {
            val root = json.parseToJsonElement(responseBody) as? JsonObject ?: return emptyList()
            val dataArray = (root["data"] as? JsonArray)
                ?: (root["models"] as? JsonArray)
                ?: JsonArray(emptyList())
            val models = dataArray.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (id.isEmpty()) return@mapNotNull null
                val displayName = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim()
                    ?.takeIf { it.isNotBlank() } ?: id
                val description = (obj["description"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val contextLength = (obj["context_length"] as? JsonPrimitive)?.intOrNull
                val archObj = obj["architecture"] as? JsonObject
                val modality = (archObj?.get("modality") as? JsonPrimitive)?.contentOrNull.orEmpty()
                val inputModalities = (archObj?.get("input_modalities") as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase() }
                    .orEmpty()
                val caps = inferCapabilities(id, modality, inputModalities, providerType)
                if (caps.isEmpty()) return@mapNotNull null
                AiModelInfo(
                    id = id,
                    displayName = displayName,
                    description = description,
                    capabilities = caps,
                    inputTokenLimit = contextLength
                )
            }
                .distinctBy { it.id }
                .sortedWith(
                    compareByDescending<AiModelInfo> { AiCapability.VISION in it.capabilities }
                        .thenByDescending { AiCapability.TEXT in it.capabilities }
                        .thenBy { it.id.lowercase() }
                )
            return models
        }

        private fun inferCapabilities(
            modelId: String,
            modality: String,
            inputModalities: List<String>,
            providerType: AiProviderType
        ): Set<AiCapability> {
            val lower = modelId.lowercase()
            if (lower.contains("embedding") || lower.contains("moderation") || lower.contains("whisper")) {
                return emptySet()
            }
            val caps = mutableSetOf<AiCapability>()
            val isTts = lower.contains("tts") || lower.contains("speech") || lower.contains("playai-tts")
            if (isTts) {
                caps.add(AiCapability.AUDIO)
                return caps
            }
            if (lower.contains("audio")) {
                caps.add(AiCapability.AUDIO)
            }
            caps.add(AiCapability.TEXT)

            val hasMetaVision = inputModalities.contains("image") ||
                modality.contains("image->", ignoreCase = true) ||
                modality.contains("+image", ignoreCase = true)
            val hasNameVision = lower.contains("vision") ||
                lower.contains("vl") ||
                lower.contains("gpt-4o") ||
                lower.contains("gpt-4.1") ||
                lower.contains("gpt-4.5") ||
                lower.contains("gpt-5") ||
                lower.contains("gemini") ||
                lower.contains("claude-3") ||
                lower.contains("claude-4") ||
                lower.contains("claude-sonnet") ||
                lower.contains("claude-opus") ||
                lower.contains("claude-haiku") ||
                lower.contains("pixtral") ||
                lower.contains("llava") ||
                lower.contains("llama-4") ||
                lower.contains("mistral-small-3") ||
                lower.contains("scout") ||
                lower.contains("maverick")

            if (providerType.supportsVision && (hasMetaVision || hasNameVision)) {
                caps.add(AiCapability.VISION)
            }
            return caps
        }
    }
}
