package com.smartscan.reader.domain.translate

import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.remote.GeminiTranslationApi
import com.smartscan.reader.domain.ai.AiServiceGateway

class HybridTranslationService(
    private val geminiApi: GeminiTranslationApi,
    private val offlineTranslator: OfflineTranslator,
    private val aiGateway: AiServiceGateway? = null,
    private val settingsProvider: suspend () -> AppSettings
) {

    suspend fun translateSentence(
        sentence: String,
        paragraphContext: String
    ): Result<TranslationResult> {
        val cleanSentence = sentence.trim()
        if (cleanSentence.isEmpty()) {
            return Result.failure(IllegalArgumentException("Không có nội dung câu để dịch."))
        }
        val settings = settingsProvider()
        var aiFailure: Throwable? = null
        val canUseAi = if (aiGateway != null) settings.hasAnyTextAiProvider else settings.hasGeminiApiKey

        if (canUseAi) {
            if (aiGateway != null) {
                val online = aiGateway.translateSentence(
                    sentence = cleanSentence,
                    paragraphContext = paragraphContext
                )
                if (online.isSuccess) {
                    val res = online.getOrThrow()
                    return Result.success(
                        TranslationResult(
                            translatedText = res.value,
                            provider = TranslationProvider.fromAiProvider(res.providerType),
                            fromCache = false,
                            fallbackNote = res.fallbackReason
                        )
                    )
                }
                aiFailure = online.exceptionOrNull()
            } else {
                val online = geminiApi.translateSentence(
                    apiKey = settings.geminiApiKey,
                    model = settings.geminiModel,
                    sentence = cleanSentence,
                    paragraphContext = paragraphContext
                )
                if (online.isSuccess) {
                    return Result.success(
                        TranslationResult(
                            translatedText = online.getOrThrow(),
                            provider = TranslationProvider.GEMINI,
                            fromCache = false
                        )
                    )
                }
                aiFailure = online.exceptionOrNull()
            }
        }

        val offline = offlineTranslator.translateEnToVi(cleanSentence)
        if (offline.isSuccess) {
            return Result.success(
                TranslationResult(
                    translatedText = offline.getOrThrow(),
                    provider = TranslationProvider.MLKIT_OFFLINE,
                    fromCache = false,
                    fallbackNote = aiFailure?.let { "AI không khả dụng → đã tự chuyển sang ML Kit Offline." }
                )
            )
        }

        return Result.failure(buildCombinedFailure(aiFailure, offline.exceptionOrNull(), canUseAi))
    }

    suspend fun translateParagraph(paragraph: String): Result<TranslationResult> {
        val cleanParagraph = paragraph.trim()
        if (cleanParagraph.isEmpty()) {
            return Result.failure(IllegalArgumentException("Không có nội dung khổ văn để dịch."))
        }
        val settings = settingsProvider()
        var aiFailure: Throwable? = null
        val canUseAi = if (aiGateway != null) settings.hasAnyTextAiProvider else settings.hasGeminiApiKey

        if (canUseAi) {
            if (aiGateway != null) {
                val online = aiGateway.translateParagraph(cleanParagraph)
                if (online.isSuccess) {
                    val res = online.getOrThrow()
                    return Result.success(
                        TranslationResult(
                            translatedText = res.value,
                            provider = TranslationProvider.fromAiProvider(res.providerType),
                            fromCache = false,
                            fallbackNote = res.fallbackReason
                        )
                    )
                }
                aiFailure = online.exceptionOrNull()
            } else {
                val online = geminiApi.translateParagraph(
                    apiKey = settings.geminiApiKey,
                    model = settings.geminiModel,
                    paragraph = cleanParagraph
                )
                if (online.isSuccess) {
                    return Result.success(
                        TranslationResult(
                            translatedText = online.getOrThrow(),
                            provider = TranslationProvider.GEMINI,
                            fromCache = false
                        )
                    )
                }
                aiFailure = online.exceptionOrNull()
            }
        }

        val offline = offlineTranslator.translateEnToVi(cleanParagraph)
        if (offline.isSuccess) {
            return Result.success(
                TranslationResult(
                    translatedText = offline.getOrThrow(),
                    provider = TranslationProvider.MLKIT_OFFLINE,
                    fromCache = false,
                    fallbackNote = aiFailure?.let { "AI không khả dụng → đã tự chuyển sang ML Kit Offline." }
                )
            )
        }

        return Result.failure(buildCombinedFailure(aiFailure, offline.exceptionOrNull(), canUseAi))
    }

    suspend fun hasConfiguredOnlineAi(): Boolean {
        val settings = settingsProvider()
        return if (aiGateway != null) settings.hasAnyTextAiProvider else settings.hasGeminiApiKey
    }

    suspend fun explainSentenceForLearner(
        sentence: String,
        paragraphContext: String
    ): Result<SentenceExplanation> {
        return explainSentenceForLearnerWithProvider(sentence, paragraphContext).map { it.first }
    }

    suspend fun explainSentenceForLearnerWithProvider(
        sentence: String,
        paragraphContext: String
    ): Result<Pair<SentenceExplanation, String>> {
        val settings = settingsProvider()
        val canUseAi = if (aiGateway != null) settings.hasAnyTextAiProvider else settings.hasGeminiApiKey
        if (!canUseAi) {
            return Result.failure(
                IllegalStateException(
                    "Cần cấu hình AI API Key (Gemini, OpenRouter, OpenAI, Claude, Groq...) trong Cài đặt để phân tích ngữ pháp & từ vựng chi tiết."
                )
            )
        }
        return if (aiGateway != null) {
            aiGateway.explainSentenceForLearner(
                sentence = sentence,
                paragraphContext = paragraphContext
            ).map { res ->
                res.value to TranslationProvider.fromAiProvider(res.providerType)
            }
        } else {
            geminiApi.explainSentenceForLearner(
                apiKey = settings.geminiApiKey,
                model = settings.geminiModel,
                sentence = sentence,
                paragraphContext = paragraphContext
            ).map { explanation ->
                explanation to TranslationProvider.GEMINI
            }
        }
    }

    suspend fun lookupWordInContext(
        word: String,
        sentence: String
    ): Result<Pair<WordLookupResult, String>> {
        val cleanWord = word.trim()
        if (cleanWord.isEmpty()) {
            return Result.failure(IllegalArgumentException("Từ cần tra đang trống."))
        }
        val settings = settingsProvider()
        var aiFailure: Throwable? = null
        val canUseAi = if (aiGateway != null) settings.hasAnyTextAiProvider else settings.hasGeminiApiKey

        if (canUseAi) {
            if (aiGateway != null) {
                val online = aiGateway.lookupWordInContext(word = cleanWord, sentence = sentence)
                if (online.isSuccess) {
                    val res = online.getOrThrow()
                    return Result.success(res.value to TranslationProvider.fromAiProvider(res.providerType))
                }
                aiFailure = online.exceptionOrNull()
            } else {
                val online = geminiApi.lookupWordInContext(
                    apiKey = settings.geminiApiKey,
                    model = settings.geminiModel,
                    word = cleanWord,
                    sentence = sentence
                )
                if (online.isSuccess) {
                    return Result.success(online.getOrThrow() to TranslationProvider.GEMINI)
                }
                aiFailure = online.exceptionOrNull()
            }
        }

        val offline = offlineTranslator.translateEnToVi(cleanWord)
        if (offline.isSuccess) {
            val lookup = WordLookupResult(
                word = cleanWord,
                meaning = offline.getOrThrow(),
                usageNote = "Dịch nhanh offline (thêm AI API Key để xem IPA & nghĩa theo ngữ cảnh)."
            )
            return Result.success(lookup to TranslationProvider.MLKIT_OFFLINE)
        }

        return Result.failure(buildCombinedFailure(aiFailure, offline.exceptionOrNull(), canUseAi))
    }

    private fun buildCombinedFailure(
        aiError: Throwable?,
        offlineError: Throwable?,
        hasApiKey: Boolean
    ): Throwable {
        val msg = when {
            hasApiKey && aiError != null && offlineError is OfflineTranslateUnavailableException -> {
                "Không dịch được bằng AI (${aiError.message ?: "lỗi mạng"}). Bản Siêu nhẹ không kèm dịch Offline — hãy kiểm tra mạng/API Key hoặc cài bản Full Offline."
            }
            hasApiKey && aiError != null && offlineError is OfflineModelNotDownloadedException -> {
                "Không dịch được bằng AI (${aiError.message ?: "lỗi mạng"}) và chưa tải gói dịch Offline trong Cài đặt."
            }
            hasApiKey && aiError != null -> {
                aiError.message ?: offlineError?.message ?: "Không thể dịch văn bản."
            }
            offlineError != null -> {
                offlineError.message ?: "Không thể dịch văn bản offline."
            }
            else -> "Không thể dịch văn bản. Hãy kiểm tra cài đặt AI Provider hoặc gói dịch Offline."
        }
        return IllegalStateException(msg, aiError ?: offlineError)
    }
}
