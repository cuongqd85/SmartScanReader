package com.smartscan.reader.domain.translate

import com.smartscan.reader.domain.ai.AiProviderType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

object TranslationProvider {
    const val GEMINI = "GEMINI"
    const val MLKIT_OFFLINE = "MLKIT_OFFLINE"

    fun fromAiProvider(type: AiProviderType): String = type.translationProviderCode

    fun displayLabel(provider: String): String {
        return when {
            provider == GEMINI -> "Gemini AI"
            provider == MLKIT_OFFLINE -> "ML Kit Offline"
            provider.startsWith("AI_") -> {
                val raw = provider.removePrefix("AI_")
                val matched = AiProviderType.entries.firstOrNull { it.name.equals(raw, true) }
                matched?.let { "${it.shortLabel} AI" } ?: raw
            }
            else -> provider
        }
    }
}

data class TranslationResult(
    val translatedText: String,
    val provider: String,
    val fromCache: Boolean,
    val fallbackNote: String? = null
) {
    val providerLabel: String
        get() = when {
            fromCache && provider == TranslationProvider.GEMINI -> "Cache • Gemini AI"
            fromCache && provider == TranslationProvider.MLKIT_OFFLINE -> "Cache • Offline"
            fromCache && provider.startsWith("AI_") -> "Cache • ${TranslationProvider.displayLabel(provider)}"
            fromCache -> "Cache"
            else -> TranslationProvider.displayLabel(provider)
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
