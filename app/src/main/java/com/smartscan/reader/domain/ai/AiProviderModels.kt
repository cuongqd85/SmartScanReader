package com.smartscan.reader.domain.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class AiCapability(val displayName: String) {
    VISION("Vision"),
    TEXT("Text"),
    AUDIO("Audio")
}

enum class AiTaskType(val displayName: String) {
    VISION_OCR("Vision OCR"),
    TEXT_TRANSLATE_NAME("Dịch & Đặt tên"),
    AUDIO_TTS("Giọng đọc AI")
}

@Serializable
enum class AiProviderType(
    val displayName: String,
    val shortLabel: String,
    val defaultBaseUrl: String,
    val suggestedDefaultModel: String,
    val suggestedAudioModel: String = "",
    val keyGuideUrl: String,
    val keyPlaceholder: String,
    val supportsVision: Boolean,
    val supportsText: Boolean,
    val supportsAudio: Boolean,
    val requiresApiKey: Boolean = true,
    val isBeginnerRecommended: Boolean = false
) {
    GEMINI(
        displayName = "Google Gemini",
        shortLabel = "Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        suggestedDefaultModel = "gemini-3-flash-preview",
        suggestedAudioModel = "gemini-2.5-flash-preview-tts",
        keyGuideUrl = "https://aistudio.google.com/apikey",
        keyPlaceholder = "AIza...",
        supportsVision = true,
        supportsText = true,
        supportsAudio = true,
        isBeginnerRecommended = true
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        shortLabel = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        suggestedDefaultModel = "google/gemini-2.5-flash",
        keyGuideUrl = "https://openrouter.ai/keys",
        keyPlaceholder = "sk-or-v1-...",
        supportsVision = true,
        supportsText = true,
        supportsAudio = false,
        isBeginnerRecommended = true
    ),
    OPENAI(
        displayName = "OpenAI",
        shortLabel = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        suggestedDefaultModel = "gpt-4o-mini",
        suggestedAudioModel = "tts-1",
        keyGuideUrl = "https://platform.openai.com/api-keys",
        keyPlaceholder = "sk-...",
        supportsVision = true,
        supportsText = true,
        supportsAudio = true
    ),
    ANTHROPIC(
        displayName = "Anthropic (Claude)",
        shortLabel = "Claude",
        defaultBaseUrl = "https://api.anthropic.com",
        suggestedDefaultModel = "claude-3-5-sonnet-latest",
        keyGuideUrl = "https://console.anthropic.com",
        keyPlaceholder = "sk-ant-...",
        supportsVision = true,
        supportsText = true,
        supportsAudio = false
    ),
    GROQ(
        displayName = "Groq",
        shortLabel = "Groq",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        suggestedDefaultModel = "llama-3.3-70b-versatile",
        suggestedAudioModel = "playai-tts",
        keyGuideUrl = "https://console.groq.com/keys",
        keyPlaceholder = "gsk_...",
        supportsVision = true,
        supportsText = true,
        supportsAudio = true,
        isBeginnerRecommended = true
    ),
    MISTRAL(
        displayName = "Mistral AI",
        shortLabel = "Mistral",
        defaultBaseUrl = "https://api.mistral.ai/v1",
        suggestedDefaultModel = "mistral-small-latest",
        keyGuideUrl = "https://console.mistral.ai",
        keyPlaceholder = "API key Mistral...",
        supportsVision = true,
        supportsText = true,
        supportsAudio = false
    ),
    DEEPSEEK(
        displayName = "DeepSeek",
        shortLabel = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com/v1",
        suggestedDefaultModel = "deepseek-chat",
        keyGuideUrl = "https://platform.deepseek.com",
        keyPlaceholder = "sk-...",
        supportsVision = false,
        supportsText = true,
        supportsAudio = false
    ),
    CUSTOM_OPENAI(
        displayName = "Custom OpenAI-Compatible",
        shortLabel = "Custom",
        defaultBaseUrl = "http://localhost:11434/v1",
        suggestedDefaultModel = "",
        keyGuideUrl = "",
        keyPlaceholder = "Tùy chọn (để trống nếu dùng Ollama local)",
        supportsVision = true,
        supportsText = true,
        supportsAudio = true,
        requiresApiKey = false
    );

    fun supportsTask(task: AiTaskType): Boolean {
        return when (task) {
            AiTaskType.VISION_OCR -> supportsVision
            AiTaskType.TEXT_TRANSLATE_NAME -> supportsText
            AiTaskType.AUDIO_TTS -> supportsAudio
        }
    }

    val ocrSourceCode: String
        get() = when (this) {
            GEMINI -> "GEMINI"
            else -> "AI_${name}"
        }

    val translationProviderCode: String
        get() = when (this) {
            GEMINI -> "GEMINI"
            else -> "AI_${name}"
        }

    companion object {
        fun fromName(name: String?): AiProviderType {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: GEMINI
        }
    }
}

@Serializable
data class AiProviderConfig(
    val id: String,
    val type: AiProviderType,
    val displayName: String,
    val baseUrl: String,
    val encryptedApiKey: String = "",
    val selectedModel: String = "",
    val audioModel: String = "",
    val enabled: Boolean = true,
    val priority: Int = 0,
    val customHeaders: Map<String, String> = emptyMap()
) {
    val hasCredentialOrLocal: Boolean
        get() = encryptedApiKey.isNotBlank() || (!type.requiresApiKey && baseUrl.isNotBlank())

    fun effectiveModel(): String {
        return selectedModel.trim().removePrefix("models/").trim()
    }

    fun effectiveAudioModel(): String {
        return audioModel.trim().removePrefix("models/").trim()
            .ifEmpty { type.suggestedAudioModel }
    }

    fun effectiveBaseUrl(): String {
        return baseUrl.trim().ifEmpty { type.defaultBaseUrl }.trimEnd('/')
    }
}

@Serializable
data class AiModelInfo(
    val id: String,
    val displayName: String,
    val description: String = "",
    val capabilities: Set<AiCapability> = setOf(AiCapability.TEXT),
    val inputTokenLimit: Int? = null
) {
    fun matchesFilter(query: String, capability: AiCapability?): Boolean {
        if (capability != null && capability !in capabilities) return false
        val q = query.trim()
        if (q.isEmpty()) return true
        return id.contains(q, ignoreCase = true) ||
            displayName.contains(q, ignoreCase = true) ||
            description.contains(q, ignoreCase = true)
    }
}

@Serializable
data class AiProviderVerificationResult(
    val providerType: AiProviderType,
    val requestedModel: String,
    val requestedModelAvailable: Boolean,
    val resolvedModel: String,
    val resolvedModelDisplayName: String,
    val availableModels: List<AiModelInfo>,
    val autoSwitched: Boolean
)

@Serializable
data class AiTaskRouting(
    val defaultProviderId: String = "",
    val visionProviderId: String = "",
    val textProviderId: String = "",
    val audioProviderId: String = "",
    val autoFallbackEnabled: Boolean = true
) {
    fun preferredProviderIdFor(task: AiTaskType): String {
        val specific = when (task) {
            AiTaskType.VISION_OCR -> visionProviderId
            AiTaskType.TEXT_TRANSLATE_NAME -> textProviderId
            AiTaskType.AUDIO_TTS -> audioProviderId
        }
        return specific.trim().ifEmpty { defaultProviderId.trim() }
    }
}

class AiRequestException(
    val code: Int,
    val providerType: AiProviderType,
    override val message: String,
    val isRetryableFallbackError: Boolean = code in setOf(401, 402, 403, 404, 408, 429) || code in 500..599
) : Exception(message)

data class AiGatewayResult<T>(
    val value: T,
    val providerId: String,
    val providerName: String,
    val providerType: AiProviderType,
    val modelUsed: String,
    val usedFallback: Boolean = false,
    val fallbackReason: String? = null
) {
    val sourceSummaryLabel: String
        get() = if (usedFallback) {
            "$providerName ($modelUsed • dự phòng)"
        } else {
            "$providerName ($modelUsed)"
        }
}

@Serializable
data class AiDocumentNamingPayload(
    val category: String = CATEGORY_NON_DOCUMENT_RECORD,
    @SerialName("doc_date_yymmdd") val docDateYyMmDd: String = "",
    @SerialName("doc_type_code") val docTypeCode: String = "",
    @SerialName("doc_number") val docNumber: String = "",
    @SerialName("short_summary") val shortSummary: String = "",
    @SerialName("alternative_titles") val alternativeTitles: List<String> = emptyList(),
    @SerialName("suggested_folder") val suggestedFolder: String = "",
    @SerialName("one_line_summary") val oneLineSummary: String = ""
) {
    companion object {
        const val CATEGORY_OFFICIAL_DOCUMENT = "OFFICIAL_DOCUMENT"
        const val CATEGORY_NON_DOCUMENT_RECORD = "NON_DOCUMENT_RECORD"
    }
}
