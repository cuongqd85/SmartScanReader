package com.smartscan.reader.domain.ai

import com.smartscan.reader.data.remote.GeminiParagraphDto
import com.smartscan.reader.domain.translate.SentenceExplanation
import com.smartscan.reader.domain.translate.WordLookupResult
import com.smartscan.reader.domain.tts.SynthesizedAudio

/**
 * Cấu hình AI Provider đã giải mã API Key trong RAM tại thời điểm gọi mạng.
 * Tuyệt đối không ghi log hoặc lưu đối tượng này xuống ổ đĩa.
 */
data class ResolvedAiProvider(
    val config: AiProviderConfig,
    val apiKey: String
) {
    val effectiveModel: String
        get() = config.effectiveModel().ifEmpty { config.type.suggestedDefaultModel }

    val effectiveAudioModel: String
        get() = config.effectiveAudioModel()

    val effectiveBaseUrl: String
        get() = config.effectiveBaseUrl()
}

/**
 * Giao diện chuẩn cho 3 adapter: GeminiNativeAdapter, OpenAiCompatibleAdapter, AnthropicAdapter.
 */
interface AiProviderClient {
    suspend fun listModels(provider: ResolvedAiProvider): Result<List<AiModelInfo>>

    suspend fun verifyProvider(provider: ResolvedAiProvider): Result<AiProviderVerificationResult> {
        val requested = provider.effectiveModel
        return listModels(provider).mapCatching { models ->
            if (models.isEmpty()) {
                throw IllegalStateException(
                    "Kết nối ${provider.config.displayName} thành công nhưng chưa có model khả dụng."
                )
            }
            val match = if (requested.isNotBlank()) {
                models.firstOrNull { it.id.equals(requested, ignoreCase = true) }
            } else {
                null
            }
            if (match != null) {
                AiProviderVerificationResult(
                    providerType = provider.config.type,
                    requestedModel = requested,
                    requestedModelAvailable = true,
                    resolvedModel = match.id,
                    resolvedModelDisplayName = match.displayName,
                    availableModels = models,
                    autoSwitched = false
                )
            } else {
                val suggested = pickRecommendedModel(models, provider.config.type) ?: models.first()
                AiProviderVerificationResult(
                    providerType = provider.config.type,
                    requestedModel = requested,
                    requestedModelAvailable = false,
                    resolvedModel = suggested.id,
                    resolvedModelDisplayName = suggested.displayName,
                    availableModels = models,
                    autoSwitched = requested.isNotBlank()
                )
            }
        }
    }

    suspend fun extractParagraphsFromImage(
        provider: ResolvedAiProvider,
        jpegBytes: ByteArray
    ): Result<List<GeminiParagraphDto>>

    suspend fun translateSentence(
        provider: ResolvedAiProvider,
        sentence: String,
        paragraphContext: String
    ): Result<String>

    suspend fun translateParagraph(
        provider: ResolvedAiProvider,
        paragraph: String
    ): Result<String>

    suspend fun explainSentenceForLearner(
        provider: ResolvedAiProvider,
        sentence: String,
        paragraphContext: String
    ): Result<SentenceExplanation>

    suspend fun lookupWordInContext(
        provider: ResolvedAiProvider,
        word: String,
        sentence: String
    ): Result<WordLookupResult>

    suspend fun generateDocumentNaming(
        provider: ResolvedAiProvider,
        pageText: String,
        jpegBytes: ByteArray?
    ): Result<AiDocumentNamingPayload>

    suspend fun summarizeDocument(
        provider: ResolvedAiProvider,
        documentText: String,
        languageCode: String,
        title: String = ""
    ): Result<String> = Result.failure(
        UnsupportedOperationException("${provider.config.displayName} chưa hỗ trợ tóm tắt tài liệu.")
    )

    suspend fun analyzeImageWithPrompt(
        provider: ResolvedAiProvider,
        prompt: String,
        jpegBytes: ByteArray
    ): Result<String> = Result.failure(
        UnsupportedOperationException("${provider.config.displayName} chưa hỗ trợ phân tích ảnh trực tiếp.")
    )

    suspend fun synthesizeSpeech(
        provider: ResolvedAiProvider,
        text: String,
        voiceName: String,
        customEndpoint: String = ""
    ): Result<SynthesizedAudio>

    companion object {
        fun pickRecommendedModel(
            models: List<AiModelInfo>,
            providerType: AiProviderType
        ): AiModelInfo? {
            if (models.isEmpty()) return null
            if (providerType == AiProviderType.GEMINI) {
                return models.firstOrNull {
                    val lower = it.id.lowercase()
                    AiCapability.VISION in it.capabilities &&
                        lower.contains("flash") &&
                        !lower.contains("lite") &&
                        !lower.contains("image") &&
                        !lower.contains("live")
                } ?: models.firstOrNull { AiCapability.VISION in it.capabilities } ?: models.first()
            }
            return models.firstOrNull {
                providerType.supportsVision && AiCapability.VISION in it.capabilities
            } ?: models.firstOrNull {
                AiCapability.TEXT in it.capabilities
            } ?: models.first()
        }
    }
}
