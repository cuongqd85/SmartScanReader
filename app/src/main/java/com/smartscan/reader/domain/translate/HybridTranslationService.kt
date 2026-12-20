package com.smartscan.reader.domain.translate

import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.remote.GeminiTranslationApi

class HybridTranslationService(
    private val geminiApi: GeminiTranslationApi,
    private val offlineTranslator: OfflineTranslator,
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
        var geminiFailure: Throwable? = null

        if (settings.hasGeminiApiKey) {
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
            geminiFailure = online.exceptionOrNull()
        }

        val offline = offlineTranslator.translateEnToVi(cleanSentence)
        if (offline.isSuccess) {
            return Result.success(
                TranslationResult(
                    translatedText = offline.getOrThrow(),
                    provider = TranslationProvider.MLKIT_OFFLINE,
                    fromCache = false
                )
            )
        }

        return Result.failure(buildCombinedFailure(geminiFailure, offline.exceptionOrNull(), settings.hasGeminiApiKey))
    }

    suspend fun translateParagraph(paragraph: String): Result<TranslationResult> {
        val cleanParagraph = paragraph.trim()
        if (cleanParagraph.isEmpty()) {
            return Result.failure(IllegalArgumentException("Không có nội dung khổ văn để dịch."))
        }
        val settings = settingsProvider()
        var geminiFailure: Throwable? = null

        if (settings.hasGeminiApiKey) {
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
            geminiFailure = online.exceptionOrNull()
        }

        val offline = offlineTranslator.translateEnToVi(cleanParagraph)
        if (offline.isSuccess) {
            return Result.success(
                TranslationResult(
                    translatedText = offline.getOrThrow(),
                    provider = TranslationProvider.MLKIT_OFFLINE,
                    fromCache = false
                )
            )
        }

        return Result.failure(buildCombinedFailure(geminiFailure, offline.exceptionOrNull(), settings.hasGeminiApiKey))
    }

    suspend fun explainSentenceForLearner(
        sentence: String,
        paragraphContext: String
    ): Result<SentenceExplanation> {
        val settings = settingsProvider()
        if (!settings.hasGeminiApiKey) {
            return Result.failure(
                IllegalStateException(
                    "Cần cấu hình Gemini API Key trong Cài đặt để phân tích ngữ pháp & từ vựng chi tiết."
                )
            )
        }
        return geminiApi.explainSentenceForLearner(
            apiKey = settings.geminiApiKey,
            model = settings.geminiModel,
            sentence = sentence,
            paragraphContext = paragraphContext
        )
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
        var geminiFailure: Throwable? = null

        if (settings.hasGeminiApiKey) {
            val online = geminiApi.lookupWordInContext(
                apiKey = settings.geminiApiKey,
                model = settings.geminiModel,
                word = cleanWord,
                sentence = sentence
            )
            if (online.isSuccess) {
                return Result.success(online.getOrThrow() to TranslationProvider.GEMINI)
            }
            geminiFailure = online.exceptionOrNull()
        }

        val offline = offlineTranslator.translateEnToVi(cleanWord)
        if (offline.isSuccess) {
            val lookup = WordLookupResult(
                word = cleanWord,
                meaning = offline.getOrThrow(),
                usageNote = "Dịch nhanh offline (thêm Gemini API Key để xem IPA & nghĩa theo ngữ cảnh)."
            )
            return Result.success(lookup to TranslationProvider.MLKIT_OFFLINE)
        }

        return Result.failure(buildCombinedFailure(geminiFailure, offline.exceptionOrNull(), settings.hasGeminiApiKey))
    }

    private fun buildCombinedFailure(
        geminiError: Throwable?,
        offlineError: Throwable?,
        hasApiKey: Boolean
    ): Throwable {
        val msg = when {
            hasApiKey && geminiError != null && offlineError is MlKitTranslator.OfflineModelNotDownloadedException -> {
                "Không dịch được bằng Gemini (${geminiError.message ?: "lỗi mạng"}) và chưa tải gói dịch Offline trong Cài đặt."
            }
            hasApiKey && geminiError != null -> {
                geminiError.message ?: offlineError?.message ?: "Không thể dịch văn bản."
            }
            offlineError != null -> {
                offlineError.message ?: "Không thể dịch văn bản offline."
            }
            else -> "Không thể dịch văn bản. Hãy kiểm tra cài đặt Gemini hoặc gói dịch Offline."
        }
        return IllegalStateException(msg, geminiError ?: offlineError)
    }
}
