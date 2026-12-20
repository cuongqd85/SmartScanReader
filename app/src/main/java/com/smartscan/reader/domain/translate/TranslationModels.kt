package com.smartscan.reader.domain.translate

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

object TranslationProvider {
    const val GEMINI = "GEMINI"
    const val MLKIT_OFFLINE = "MLKIT_OFFLINE"
}

data class TranslationResult(
    val translatedText: String,
    val provider: String,
    val fromCache: Boolean
) {
    val providerLabel: String
        get() = when {
            fromCache && provider == TranslationProvider.GEMINI -> "Cache • Gemini AI"
            fromCache && provider == TranslationProvider.MLKIT_OFFLINE -> "Cache • Offline"
            fromCache -> "Cache"
            provider == TranslationProvider.GEMINI -> "Gemini AI"
            provider == TranslationProvider.MLKIT_OFFLINE -> "ML Kit Offline"
            else -> provider
        }
}

@Serializable
data class VocabSuggestion(
    val word: String = "",
    @SerialName("part_of_speech") val partOfSpeech: String = "",
    val ipa: String = "",
    val meaning: String = ""
)

@Serializable
data class SentenceExplanation(
    val translation: String = "",
    @SerialName("grammar_notes") val grammarNotes: String = "",
    @SerialName("key_vocabulary") val keyVocabulary: List<VocabSuggestion> = emptyList()
)

@Serializable
data class WordLookupResult(
    val word: String = "",
    @SerialName("part_of_speech") val partOfSpeech: String = "",
    val ipa: String = "",
    val meaning: String = "",
    @SerialName("usage_note") val usageNote: String = ""
)

enum class OfflineModelState {
    UNKNOWN,
    NOT_DOWNLOADED,
    DOWNLOADING,
    DOWNLOADED,
    ERROR
}
