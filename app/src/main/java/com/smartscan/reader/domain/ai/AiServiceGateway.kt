package com.smartscan.reader.domain.ai

import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.PassThroughSecretCipher
import com.smartscan.reader.data.local.SecretCipher
import com.smartscan.reader.data.remote.AnthropicAdapter
import com.smartscan.reader.data.remote.GeminiClient
import com.smartscan.reader.data.remote.GeminiNativeAdapter
import com.smartscan.reader.data.remote.GeminiParagraphDto
import com.smartscan.reader.data.remote.OpenAiCompatibleAdapter
import com.smartscan.reader.domain.translate.SentenceExplanation
import com.smartscan.reader.domain.translate.WordLookupResult
import com.smartscan.reader.domain.tts.SynthesizedAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import java.io.IOException

/**
 * Cổng điều phối đa AI Provider trung tâm:
 * - Hỗ trợ mọi model động (không khóa cứng gemini-3-flash-preview)
 * - Auto-Fallback thông minh khi provider/model chính trả 404 (model ngừng hỗ trợ), 429 (hết quota), lỗi xác thực hoặc lỗi mạng
 * - Định tuyến riêng tùy chọn cho Vision OCR / Dịch & Đặt tên / Giọng đọc AI
 * - Giữ tương thích ngược 100% với cấu hình Gemini cũ (`AppSettings.geminiApiKey`).
 */
class AiServiceGateway(
    private val settingsProvider: suspend () -> AppSettings,
    private val secretCipher: SecretCipher = PassThroughSecretCipher,
    private val clientFactory: (AiProviderType) -> AiProviderClient
) {
    private val _lastNotice = MutableStateFlow<String?>(null)
    val lastNotice: StateFlow<String?> = _lastNotice.asStateFlow()

    fun consumeLastNotice() {
        _lastNotice.value = null
    }

    suspend fun listModels(
        config: AiProviderConfig,
        rawApiKeyOverride: String? = null
    ): Result<List<AiModelInfo>> {
        val resolved = resolveSingle(config, rawApiKeyOverride)
        return clientFactory(config.type).listModels(resolved)
    }

    suspend fun verifyProvider(
        config: AiProviderConfig,
        rawApiKeyOverride: String? = null
    ): Result<AiProviderVerificationResult> {
        val resolved = resolveSingle(config, rawApiKeyOverride)
        return clientFactory(config.type).verifyProvider(resolved)
    }

    suspend fun extractParagraphsFromImage(
        jpegBytes: ByteArray
    ): Result<AiGatewayResult<List<GeminiParagraphDto>>> {
        return executeWithFallback(AiTaskType.VISION_OCR) { client, provider ->
            client.extractParagraphsFromImage(provider, jpegBytes)
        }
    }

    suspend fun translateSentence(
        sentence: String,
        paragraphContext: String
    ): Result<AiGatewayResult<String>> {
        return executeWithFallback(AiTaskType.TEXT_TRANSLATE_NAME) { client, provider ->
            client.translateSentence(provider, sentence, paragraphContext)
        }
    }

    suspend fun translateParagraph(
        paragraph: String
    ): Result<AiGatewayResult<String>> {
        return executeWithFallback(AiTaskType.TEXT_TRANSLATE_NAME) { client, provider ->
            client.translateParagraph(provider, paragraph)
        }
    }

    suspend fun explainSentenceForLearner(
        sentence: String,
        paragraphContext: String
    ): Result<AiGatewayResult<SentenceExplanation>> {
        return executeWithFallback(AiTaskType.TEXT_TRANSLATE_NAME) { client, provider ->
            client.explainSentenceForLearner(provider, sentence, paragraphContext)
        }
    }

    suspend fun lookupWordInContext(
        word: String,
        sentence: String
    ): Result<AiGatewayResult<WordLookupResult>> {
        return executeWithFallback(AiTaskType.TEXT_TRANSLATE_NAME) { client, provider ->
            client.lookupWordInContext(provider, word, sentence)
        }
    }

    suspend fun generateDocumentNaming(
        pageText: String,
        jpegBytes: ByteArray?
    ): Result<AiGatewayResult<AiDocumentNamingPayload>> {
        val settings = settingsProvider()
        val wantsVision = pageText.trim().length < 40 && jpegBytes != null && jpegBytes.isNotEmpty()
        val task = when {
            wantsVision && resolveCandidates(settings, AiTaskType.VISION_OCR).isNotEmpty() ->
                AiTaskType.VISION_OCR
            pageText.isNotBlank() ->
                AiTaskType.TEXT_TRANSLATE_NAME
            wantsVision ->
                AiTaskType.VISION_OCR
            else ->
                AiTaskType.TEXT_TRANSLATE_NAME
        }
        return executeWithFallback(task) { client, provider ->
            val imageForProvider = if (provider.config.type.supportsVision) jpegBytes else null
            client.generateDocumentNaming(provider, pageText, imageForProvider)
        }
    }

    suspend fun summarizeDocument(
        documentText: String,
        languageCode: String,
        title: String = ""
    ): Result<AiGatewayResult<String>> {
        if (documentText.isBlank()) {
            return Result.failure(IllegalArgumentException("Tài liệu chưa có nội dung chữ để tóm tắt."))
        }
        return executeWithFallback(AiTaskType.TEXT_TRANSLATE_NAME) { client, provider ->
            client.summarizeDocument(provider, documentText, languageCode, title)
        }
    }

    suspend fun extractTableFromImage(
        jpegBytes: ByteArray
    ): Result<AiGatewayResult<ExtractedTable>> {
        if (jpegBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Dữ liệu ảnh trống."))
        }
        return executeWithFallback(AiTaskType.VISION_OCR) { client, provider ->
            client.analyzeImageWithPrompt(
                provider = provider,
                prompt = AiTableExtractor.TABLE_EXTRACTION_PROMPT,
                jpegBytes = jpegBytes
            ).mapCatching { rawJson ->
                AiTableExtractor.parseTableJson(rawJson)
            }
        }
    }

    suspend fun extractBusinessCardFromImage(
        jpegBytes: ByteArray
    ): Result<AiGatewayResult<ExtractedBusinessCard>> {
        if (jpegBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Dữ liệu ảnh trống."))
        }
        return executeWithFallback(AiTaskType.VISION_OCR) { client, provider ->
            client.analyzeImageWithPrompt(
                provider = provider,
                prompt = BusinessCardVcardBuilder.BUSINESS_CARD_PROMPT,
                jpegBytes = jpegBytes
            ).mapCatching { rawJson ->
                BusinessCardVcardBuilder.parseBusinessCardJson(rawJson)
            }
        }
    }

    suspend fun synthesizeSpeech(
        text: String,
        voiceName: String,
        modelOverride: String = "",
        customEndpoint: String = ""
    ): Result<AiGatewayResult<SynthesizedAudio>> {
        val settings = settingsProvider()
        val cleanEndpoint = customEndpoint.trim()
        val resolvedCandidates = resolveCandidates(
            settings = settings,
            task = AiTaskType.AUDIO_TTS,
            allowCustomEndpointWithoutKey = cleanEndpoint.isNotBlank()
        )
        val candidates = if (resolvedCandidates.isEmpty() && cleanEndpoint.isNotBlank()) {
            listOf(buildKeylessCustomTtsProvider(cleanEndpoint, modelOverride))
        } else {
            resolvedCandidates
        }
        if (candidates.isEmpty()) {
            return Result.failure(
                IllegalStateException("Chưa cấu hình AI Provider hỗ trợ giọng đọc TTS.")
            )
        }
        val autoFallback = settings.aiTaskRouting.autoFallbackEnabled
        val errors = mutableListOf<String>()
        var firstFailure: Throwable? = null
        var firstFailureSummary: String? = null

        for ((index, rawCandidate) in candidates.withIndex()) {
            val effectiveCandidate = if (modelOverride.isNotBlank() && index == 0) {
                rawCandidate.copy(config = rawCandidate.config.copy(audioModel = modelOverride))
            } else {
                rawCandidate
            }
            // Chỉ áp dụng customEndpoint cho provider chính — không gửi API key của provider dự phòng sang endpoint tùy chỉnh.
            val endpointForCandidate = if (index == 0) cleanEndpoint else ""
            val client = clientFactory(effectiveCandidate.config.type)
            val result = try {
                client.synthesizeSpeech(
                    provider = effectiveCandidate,
                    text = text,
                    voiceName = voiceName,
                    customEndpoint = endpointForCandidate
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                Result.failure(err)
            }
            if (result.isSuccess) {
                val usedFallback = index > 0
                val fallbackReason = if (usedFallback && firstFailureSummary != null) {
                    "$firstFailureSummary → tự chuyển sang ${effectiveCandidate.config.displayName}"
                } else {
                    null
                }
                if (fallbackReason != null) {
                    _lastNotice.value = fallbackReason
                }
                return Result.success(
                    AiGatewayResult(
                        value = result.getOrThrow(),
                        providerId = effectiveCandidate.config.id,
                        providerName = effectiveCandidate.config.displayName,
                        providerType = effectiveCandidate.config.type,
                        modelUsed = effectiveCandidate.effectiveAudioModel.ifEmpty { effectiveCandidate.effectiveModel },
                        usedFallback = usedFallback,
                        fallbackReason = fallbackReason
                    )
                )
            }
            val err = result.exceptionOrNull()!!
            if (err is CancellationException) throw err
            if (firstFailure == null) {
                firstFailure = err
                firstFailureSummary = summarizeFailure(effectiveCandidate, err)
            }
            errors.add("${effectiveCandidate.config.displayName}: ${err.message ?: "lỗi"}")
            if (!autoFallback || !shouldFallbackForError(err)) {
                return Result.failure(err)
            }
        }
        return Result.failure(
            firstFailure ?: IllegalStateException("Không thể tổng hợp giọng đọc AI: ${errors.joinToString(" | ")}")
        )
    }

    private fun buildKeylessCustomTtsProvider(endpoint: String, modelOverride: String): ResolvedAiProvider {
        val looksLikeGemini = endpoint.contains("generativelanguage", ignoreCase = true) ||
            endpoint.contains(":generateContent", ignoreCase = true)
        val type = if (looksLikeGemini) AiProviderType.GEMINI else AiProviderType.CUSTOM_OPENAI
        val baseUrl = endpoint.substringBefore("/models/").substringBefore("/audio/").trimEnd('/')
        return ResolvedAiProvider(
            config = AiProviderConfig(
                id = "custom_tts_endpoint",
                type = type,
                displayName = "Custom TTS",
                baseUrl = baseUrl.ifBlank { type.defaultBaseUrl },
                audioModel = modelOverride.trim().ifEmpty { type.suggestedAudioModel },
                enabled = true
            ),
            apiKey = ""
        )
    }

    suspend fun hasCandidateFor(task: AiTaskType): Boolean {
        val settings = settingsProvider()
        return resolveCandidates(settings, task).isNotEmpty()
    }

    private suspend fun <T> executeWithFallback(
        task: AiTaskType,
        block: suspend (AiProviderClient, ResolvedAiProvider) -> Result<T>
    ): Result<AiGatewayResult<T>> {
        val settings = settingsProvider()
        val candidates = resolveCandidates(settings, task)
        if (candidates.isEmpty()) {
            return Result.failure(
                IllegalStateException(
                    "Chưa cấu hình AI Provider hỗ trợ ${task.displayName}. Hãy thêm API Key trong Cài đặt."
                )
            )
        }
        val autoFallback = settings.aiTaskRouting.autoFallbackEnabled
        val errors = mutableListOf<String>()
        var firstFailure: Throwable? = null
        var firstFailureSummary: String? = null

        for ((index, candidate) in candidates.withIndex()) {
            val client = clientFactory(candidate.config.type)
            val attempt = try {
                block(client, candidate)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                Result.failure(err)
            }
            if (attempt.isSuccess) {
                val usedFallback = index > 0
                val fallbackReason = if (usedFallback && firstFailureSummary != null) {
                    "$firstFailureSummary → đã tự chuyển sang ${candidate.config.displayName} (${candidate.effectiveModel})"
                } else {
                    null
                }
                if (fallbackReason != null) {
                    _lastNotice.value = fallbackReason
                }
                return Result.success(
                    AiGatewayResult(
                        value = attempt.getOrThrow(),
                        providerId = candidate.config.id,
                        providerName = candidate.config.displayName,
                        providerType = candidate.config.type,
                        modelUsed = candidate.effectiveModel,
                        usedFallback = usedFallback,
                        fallbackReason = fallbackReason
                    )
                )
            }
            val err = attempt.exceptionOrNull()!!
            if (err is CancellationException) throw err
            if (firstFailure == null) {
                firstFailure = err
                firstFailureSummary = summarizeFailure(candidate, err)
            }
            errors.add("${candidate.config.displayName}: ${err.message ?: "lỗi"}")
            if (!autoFallback || !shouldFallbackForError(err)) {
                return Result.failure(err)
            }
        }

        val combinedMsg = if (errors.size > 1) {
            "Tất cả AI Provider dự phòng đều thất bại: ${errors.joinToString(" • ")}"
        } else {
            firstFailure?.message ?: "Không thể gọi AI API."
        }
        return Result.failure(IllegalStateException(combinedMsg, firstFailure))
    }

    internal fun resolveCandidates(
        settings: AppSettings,
        task: AiTaskType,
        allowCustomEndpointWithoutKey: Boolean = false
    ): List<ResolvedAiProvider> {
        val baseConfigs = settings.effectiveProviderConfigs()
        val eligible = baseConfigs
            .filter { cfg ->
                cfg.enabled &&
                    cfg.type.supportsTask(task) &&
                    (cfg.hasCredentialOrLocal || (allowCustomEndpointWithoutKey && task == AiTaskType.AUDIO_TTS))
            }
            .sortedBy { it.priority }

        val preferredId = settings.aiTaskRouting.preferredProviderIdFor(task)
        val ordered = if (preferredId.isNotBlank()) {
            val preferred = eligible.firstOrNull { it.id == preferredId }
            if (preferred != null) {
                listOf(preferred) + eligible.filterNot { it.id == preferredId }
            } else {
                eligible
            }
        } else {
            eligible
        }

        return ordered.mapNotNull { cfg ->
            val plainKey = secretCipher.decrypt(cfg.encryptedApiKey)
            val hasValidAuth = plainKey.isNotBlank() ||
                (!cfg.type.requiresApiKey && cfg.effectiveBaseUrl().isNotBlank()) ||
                (allowCustomEndpointWithoutKey && task == AiTaskType.AUDIO_TTS)
            if (!hasValidAuth) null else ResolvedAiProvider(config = cfg, apiKey = plainKey)
        }
    }

    private fun resolveSingle(
        config: AiProviderConfig,
        rawApiKeyOverride: String?
    ): ResolvedAiProvider {
        val plainKey = rawApiKeyOverride?.trim()
            ?: secretCipher.decrypt(config.encryptedApiKey)
        return ResolvedAiProvider(config = config, apiKey = plainKey)
    }

    private fun summarizeFailure(provider: ResolvedAiProvider, err: Throwable): String {
        val codePart = when (err) {
            is AiRequestException -> when (err.code) {
                404 -> "model không tồn tại (404)"
                429 -> "hết quota (429)"
                401, 403 -> "lỗi xác thực (${err.code})"
                else -> "lỗi HTTP ${err.code}"
            }
            is IOException -> "lỗi mạng"
            else -> err.message?.take(48).orEmpty().ifEmpty { "lỗi xử lý" }
        }
        return "${provider.config.displayName}: $codePart"
    }

    companion object {
        fun shouldFallbackForError(err: Throwable): Boolean {
            return when (err) {
                is AiRequestException -> err.isRetryableFallbackError
                is IOException -> true
                is SerializationException -> true
                is UnsupportedOperationException -> true
                is IllegalStateException -> true
                else -> false
            }
        }

        fun createDefault(
            geminiClient: GeminiClient,
            settingsProvider: suspend () -> AppSettings,
            secretCipher: SecretCipher,
            openAiAdapter: OpenAiCompatibleAdapter = OpenAiCompatibleAdapter(),
            anthropicAdapter: AnthropicAdapter = AnthropicAdapter()
        ): AiServiceGateway {
            val geminiAdapter = GeminiNativeAdapter(geminiClient)
            return AiServiceGateway(
                settingsProvider = settingsProvider,
                secretCipher = secretCipher,
                clientFactory = { type ->
                    when (type) {
                        AiProviderType.GEMINI -> geminiAdapter
                        AiProviderType.ANTHROPIC -> anthropicAdapter
                        AiProviderType.OPENROUTER,
                        AiProviderType.OPENAI,
                        AiProviderType.GROQ,
                        AiProviderType.MISTRAL,
                        AiProviderType.DEEPSEEK,
                        AiProviderType.CUSTOM_OPENAI -> openAiAdapter
                    }
                }
            )
        }
    }
}
