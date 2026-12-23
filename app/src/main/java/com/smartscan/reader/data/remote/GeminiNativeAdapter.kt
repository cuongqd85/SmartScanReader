package com.smartscan.reader.data.remote

import com.smartscan.reader.domain.ai.AiDocumentNamingPayload
import com.smartscan.reader.domain.ai.AiModelInfo
import com.smartscan.reader.domain.ai.AiProviderClient
import com.smartscan.reader.domain.ai.AiProviderType
import com.smartscan.reader.domain.ai.AiRequestException
import com.smartscan.reader.domain.ai.ResolvedAiProvider
import com.smartscan.reader.domain.translate.SentenceExplanation
import com.smartscan.reader.domain.translate.WordLookupResult
import com.smartscan.reader.domain.tts.SynthesizedAudio

/**
 * Adapter 1: Google Gemini Native REST API (tái sử dụng GeminiClient hiện có).
 */
class GeminiNativeAdapter(
    private val geminiClient: GeminiClient
) : AiProviderClient {

    private fun clientFor(provider: ResolvedAiProvider): GeminiClient {
        return geminiClient.withBaseUrl(provider.effectiveBaseUrl)
    }

    private fun <T> Result<T>.mapGeminiErrors(): Result<T> = recoverCatching { err ->
        when (err) {
            is GeminiClient.GeminiRequestException -> throw AiRequestException(
                code = err.code,
                providerType = AiProviderType.GEMINI,
                message = err.message
            )
            else -> throw err
        }
    }

    override suspend fun listModels(provider: ResolvedAiProvider): Result<List<AiModelInfo>> {
        return clientFor(provider)
            .listAllModelsWithCapabilities(provider.apiKey)
            .mapGeminiErrors()
    }

    override suspend fun extractParagraphsFromImage(
        provider: ResolvedAiProvider,
        jpegBytes: ByteArray
    ): Result<List<GeminiParagraphDto>> {
        return clientFor(provider)
            .extractParagraphsFromImage(
                apiKey = provider.apiKey,
                model = provider.effectiveModel,
                jpegBytes = jpegBytes
            )
            .mapGeminiErrors()
    }

    override suspend fun translateSentence(
        provider: ResolvedAiProvider,
        sentence: String,
        paragraphContext: String
    ): Result<String> {
        return clientFor(provider)
            .translateSentence(
                apiKey = provider.apiKey,
                model = provider.effectiveModel,
                sentence = sentence,
                paragraphContext = paragraphContext
            )
            .mapGeminiErrors()
    }

    override suspend fun translateParagraph(
        provider: ResolvedAiProvider,
        paragraph: String
    ): Result<String> {
        return clientFor(provider)
            .translateParagraph(
                apiKey = provider.apiKey,
                model = provider.effectiveModel,
                paragraph = paragraph
            )
            .mapGeminiErrors()
    }

    override suspend fun explainSentenceForLearner(
        provider: ResolvedAiProvider,
        sentence: String,
        paragraphContext: String
    ): Result<SentenceExplanation> {
        return clientFor(provider)
            .explainSentenceForLearner(
                apiKey = provider.apiKey,
                model = provider.effectiveModel,
                sentence = sentence,
                paragraphContext = paragraphContext
            )
            .mapGeminiErrors()
    }

    override suspend fun lookupWordInContext(
        provider: ResolvedAiProvider,
        word: String,
        sentence: String
    ): Result<WordLookupResult> {
        return clientFor(provider)
            .lookupWordInContext(
                apiKey = provider.apiKey,
                model = provider.effectiveModel,
                word = word,
                sentence = sentence
            )
            .mapGeminiErrors()
    }

    override suspend fun generateDocumentNaming(
        provider: ResolvedAiProvider,
        pageText: String,
        jpegBytes: ByteArray?
    ): Result<AiDocumentNamingPayload> {
        return clientFor(provider)
            .generateDocumentNaming(
                apiKey = provider.apiKey,
                model = provider.effectiveModel,
                pageText = pageText,
                jpegBytes = jpegBytes
            )
            .mapGeminiErrors()
    }

    override suspend fun summarizeDocument(
        provider: ResolvedAiProvider,
        documentText: String,
        languageCode: String,
        title: String
    ): Result<String> {
        return clientFor(provider)
            .summarizeDocument(
                apiKey = provider.apiKey,
                model = provider.effectiveModel,
                documentText = documentText,
                languageCode = languageCode,
                title = title
            )
            .mapGeminiErrors()
    }

    override suspend fun analyzeImageWithPrompt(
        provider: ResolvedAiProvider,
        prompt: String,
        jpegBytes: ByteArray
    ): Result<String> {
        return clientFor(provider)
            .analyzeImageWithPrompt(
                apiKey = provider.apiKey,
                model = provider.effectiveModel,
                prompt = prompt,
                jpegBytes = jpegBytes
            )
            .mapGeminiErrors()
    }

    override suspend fun synthesizeSpeech(
        provider: ResolvedAiProvider,
        text: String,
        voiceName: String,
        customEndpoint: String
    ): Result<SynthesizedAudio> {
        val model = provider.effectiveAudioModel.ifEmpty { "gemini-2.5-flash-preview-tts" }
        return clientFor(provider)
            .synthesizeSpeech(
                apiKey = provider.apiKey,
                model = model,
                text = text,
                voiceName = voiceName,
                customEndpoint = customEndpoint
            )
            .mapGeminiErrors()
    }
}
