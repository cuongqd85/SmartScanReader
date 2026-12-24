package com.smartscan.reader.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smartscan.reader.domain.ai.AiProviderConfig
import com.smartscan.reader.domain.ai.AiProviderType
import com.smartscan.reader.domain.ai.AiTaskRouting
import com.smartscan.reader.domain.ai.AiTaskType
import com.smartscan.reader.domain.branding.AppIconOption
import com.smartscan.reader.domain.cloud.CloudAccountConfig
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.cloud.CloudUploadTask
import com.smartscan.reader.domain.cloud.PendingOAuthSession
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import com.smartscan.reader.domain.tts.TtsAccent
import com.smartscan.reader.domain.tts.VoiceProviderMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.smartScanDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "smartscan_settings"
)

enum class OcrMode(
    val displayName: String,
    val shortLabel: String,
    val description: String
) {
    MLKIT_OFFLINE(
        displayName = "ML Kit Offline",
        shortLabel = "Offline",
        description = "Miễn phí, chạy ngay trên máy không cần mạng, hỗ trợ nhận diện bố cục 2 cột."
    ),
    GEMINI_PRO(
        displayName = "AI OCR Pro (Gemini)",
        shortLabel = "AI Pro",
        description = "Độ chính xác cao cho sách 2 cột, tiêu đề, chữ mờ và tiếng Việt có dấu (cần Gemini API Key)."
    );

    companion object {
        fun fromName(name: String?): OcrMode {
            return entries.firstOrNull { it.name == name } ?: MLKIT_OFFLINE
        }
    }
}

enum class ThemeMode(
    val displayName: String,
    val shortLabel: String
) {
    SYSTEM(displayName = "Theo hệ thống", shortLabel = "Hệ thống"),
    LIGHT(displayName = "Giao diện sáng", shortLabel = "Sáng"),
    DARK(displayName = "Giao diện tối", shortLabel = "Tối");

    companion object {
        fun fromName(name: String?): ThemeMode {
            return entries.firstOrNull { it.name == name } ?: SYSTEM
        }
    }
}

enum class ReaderTheme(
    val displayName: String,
    val shortLabel: String
) {
    DEFAULT(displayName = "Mặc định", shortLabel = "Mặc định"),
    SEPIA(displayName = "Giấy vàng Sepia", shortLabel = "Sepia");

    companion object {
        fun fromName(name: String?): ReaderTheme {
            return entries.firstOrNull { it.name == name } ?: DEFAULT
        }
    }
}

data class AppSettings(
    val geminiApiKey: String = "",
    val geminiModel: String = SettingsDataStore.DEFAULT_GEMINI_MODEL,
    val aiProviders: List<AiProviderConfig> = emptyList(),
    val aiTaskRouting: AiTaskRouting = AiTaskRouting(),
    val defaultOcrMode: OcrMode = OcrMode.MLKIT_OFFLINE,
    val defaultPageFilter: PageFilter = PageFilter.ORIGINAL,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val readerTheme: ReaderTheme = ReaderTheme.DEFAULT,
    val appIconOption: AppIconOption = AppIconOption.DEFAULT_MRC_STUDY,
    val autoEnhanceTextOnImport: Boolean = true,
    val ttsSpeed: Float = SettingsDataStore.DEFAULT_TTS_SPEED,
    val ttsAccent: TtsAccent = TtsAccent.US,
    val preferredTtsEngine: String = "",
    val voiceProviderMode: VoiceProviderMode = VoiceProviderMode.DEVICE_OFFLINE,
    val aiVoiceModel: String = SettingsDataStore.DEFAULT_AI_VOICE_MODEL,
    val aiVoiceEndpoint: String = "",
    val readerFontSizeSp: Float = SettingsDataStore.DEFAULT_READER_FONT_SIZE_SP,
    val autoNameAfterScan: Boolean = false,
    val namingStripAccents: Boolean = true,
    val namingPreferDocumentDate: Boolean = true,
    val namingUseAiWhenAvailable: Boolean = true,
    val autoOcrAfterImport: Boolean = true,
    val pdfQualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
    val promptSaveDestinationAfterScan: Boolean = true,
    val safDefaultTreeUri: String = "",
    val safDefaultFolderLabel: String = "",
    val cloudAccounts: List<CloudAccountConfig> = emptyList(),
    val pendingOAuthSession: PendingOAuthSession? = null,
    val cloudUploadQueue: List<CloudUploadTask> = emptyList(),
    val autoCheckUpdates: Boolean = true,
    val lastUpdateCheckMs: Long = 0L,
    val skippedUpdateVersion: String = "",
    val englishStudyAddonEnabled: Boolean = false,
    val hasCompletedOnboarding: Boolean = false,
    val studyStreakCount: Int = 0,
    val studyLastDateEpochDay: Long = -1L,
    val appLockEnabled: Boolean = false,
    val appLockTimeoutSeconds: Int = SettingsDataStore.DEFAULT_APP_LOCK_TIMEOUT_SECONDS
) {
    fun cloudAccountFor(provider: CloudProviderType): CloudAccountConfig {
        return cloudAccounts.firstOrNull { it.provider == provider }
            ?: CloudAccountConfig(provider = provider)
    }

    val connectedCloudAccounts: List<CloudAccountConfig>
        get() = cloudAccounts.filter { it.isConnected }
    val hasGeminiApiKey: Boolean
        get() = if (aiProviders.isNotEmpty()) {
            aiProviders.any { it.enabled && it.type == AiProviderType.GEMINI && it.encryptedApiKey.isNotBlank() }
        } else {
            geminiApiKey.isNotBlank()
        }

    val hasAnyAiProvider: Boolean
        get() = if (aiProviders.isNotEmpty()) {
            aiProviders.any { it.enabled && it.hasCredentialOrLocal }
        } else {
            geminiApiKey.isNotBlank()
        }

    val hasAnyVisionAiProvider: Boolean
        get() = if (aiProviders.isNotEmpty()) {
            aiProviders.any { it.enabled && it.type.supportsTask(AiTaskType.VISION_OCR) && it.hasCredentialOrLocal }
        } else {
            geminiApiKey.isNotBlank()
        }

    val hasAnyTextAiProvider: Boolean
        get() = if (aiProviders.isNotEmpty()) {
            aiProviders.any { it.enabled && it.type.supportsTask(AiTaskType.TEXT_TRANSLATE_NAME) && it.hasCredentialOrLocal }
        } else {
            geminiApiKey.isNotBlank()
        }

    val hasAnyAudioAiProvider: Boolean
        get() = aiVoiceEndpoint.isNotBlank() || if (aiProviders.isNotEmpty()) {
            aiProviders.any { it.enabled && it.type.supportsTask(AiTaskType.AUDIO_TTS) && it.hasCredentialOrLocal }
        } else {
            geminiApiKey.isNotBlank()
        }

    fun effectiveProviderConfigs(): List<AiProviderConfig> {
        if (aiProviders.isNotEmpty()) return aiProviders
        if (geminiApiKey.isBlank()) return emptyList()
        return listOf(
            AiProviderConfig(
                id = LEGACY_GEMINI_PROVIDER_ID,
                type = AiProviderType.GEMINI,
                displayName = AiProviderType.GEMINI.displayName,
                baseUrl = AiProviderType.GEMINI.defaultBaseUrl,
                encryptedApiKey = geminiApiKey,
                selectedModel = geminiModel,
                audioModel = aiVoiceModel,
                enabled = true,
                priority = 0
            )
        )
    }

    companion object {
        const val LEGACY_GEMINI_PROVIDER_ID = "legacy-gemini"
    }
}

class SettingsDataStore(
    private val dataStore: DataStore<Preferences>,
    val secretCipher: SecretCipher = PassThroughSecretCipher
) {
    constructor(context: Context) : this(
        dataStore = context.applicationContext.smartScanDataStore,
        secretCipher = AndroidKeystoreSecretCipher.create()
    )

    private val settingsJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var legacyMigrationCompleted = false

    val settingsFlow: Flow<AppSettings> = dataStore.data
        .catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }
        .map { prefs ->
            val rawGeminiKey = prefs[KEY_GEMINI_API_KEY].orEmpty().trim()
            val decryptedGeminiKey = secretCipher.decrypt(rawGeminiKey)
            val providersRaw = prefs[KEY_AI_PROVIDERS].orEmpty()
            val parsedProviders = if (providersRaw.isNotBlank()) {
                runCatching {
                    settingsJson.decodeFromString<List<AiProviderConfig>>(providersRaw)
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val routingRaw = prefs[KEY_AI_TASK_ROUTING].orEmpty()
            val parsedRouting = if (routingRaw.isNotBlank()) {
                runCatching {
                    settingsJson.decodeFromString<AiTaskRouting>(routingRaw)
                }.getOrDefault(AiTaskRouting())
            } else {
                AiTaskRouting()
            }
            val cloudAccountsRaw = prefs[KEY_CLOUD_ACCOUNTS].orEmpty()
            val parsedCloudAccounts = if (cloudAccountsRaw.isNotBlank()) {
                runCatching {
                    settingsJson.decodeFromString<List<CloudAccountConfig>>(cloudAccountsRaw)
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val pendingOAuthRaw = prefs[KEY_PENDING_OAUTH].orEmpty()
            val parsedPendingOAuth = if (pendingOAuthRaw.isNotBlank()) {
                runCatching {
                    settingsJson.decodeFromString<PendingOAuthSession>(pendingOAuthRaw)
                }.getOrNull()
            } else {
                null
            }
            val cloudQueueRaw = prefs[KEY_CLOUD_UPLOAD_QUEUE].orEmpty()
            val parsedCloudQueue = if (cloudQueueRaw.isNotBlank()) {
                runCatching {
                    settingsJson.decodeFromString<List<CloudUploadTask>>(cloudQueueRaw)
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            AppSettings(
                geminiApiKey = decryptedGeminiKey,
                geminiModel = sanitizeModelName(prefs[KEY_GEMINI_MODEL]),
                aiProviders = parsedProviders,
                aiTaskRouting = parsedRouting,
                defaultOcrMode = OcrMode.fromName(prefs[KEY_DEFAULT_OCR_MODE]),
                defaultPageFilter = PageFilter.fromName(prefs[KEY_DEFAULT_PAGE_FILTER]),
                themeMode = ThemeMode.fromName(prefs[KEY_THEME_MODE]),
                readerTheme = ReaderTheme.fromName(prefs[KEY_READER_THEME]),
                appIconOption = AppIconOption.fromName(prefs[KEY_APP_ICON_OPTION]),
                autoEnhanceTextOnImport = prefs[KEY_AUTO_ENHANCE_TEXT_ON_IMPORT] ?: true,
                ttsSpeed = (prefs[KEY_TTS_SPEED] ?: DEFAULT_TTS_SPEED)
                    .coerceIn(MIN_TTS_SPEED, MAX_TTS_SPEED),
                ttsAccent = TtsAccent.fromName(prefs[KEY_TTS_ACCENT]),
                preferredTtsEngine = prefs[KEY_PREFERRED_TTS_ENGINE].orEmpty().trim(),
                voiceProviderMode = VoiceProviderMode.fromName(prefs[KEY_VOICE_PROVIDER_MODE]),
                aiVoiceModel = sanitizeAiVoiceModel(prefs[KEY_AI_VOICE_MODEL]),
                aiVoiceEndpoint = prefs[KEY_AI_VOICE_ENDPOINT].orEmpty().trim(),
                readerFontSizeSp = (prefs[KEY_READER_FONT_SIZE_SP] ?: DEFAULT_READER_FONT_SIZE_SP)
                    .coerceIn(MIN_READER_FONT_SIZE_SP, MAX_READER_FONT_SIZE_SP),
                autoNameAfterScan = prefs[KEY_AUTO_NAME_AFTER_SCAN] ?: false,
                namingStripAccents = prefs[KEY_NAMING_STRIP_ACCENTS] ?: true,
                namingPreferDocumentDate = prefs[KEY_NAMING_PREFER_DOC_DATE] ?: true,
                namingUseAiWhenAvailable = prefs[KEY_NAMING_USE_AI] ?: true,
                autoOcrAfterImport = prefs[KEY_AUTO_OCR_AFTER_IMPORT] ?: true,
                pdfQualityPreset = PdfQualityPreset.fromName(prefs[KEY_PDF_QUALITY_PRESET]),
                promptSaveDestinationAfterScan = prefs[KEY_PROMPT_SAVE_AFTER_SCAN] ?: true,
                safDefaultTreeUri = prefs[KEY_SAF_DEFAULT_TREE_URI].orEmpty().trim(),
                safDefaultFolderLabel = prefs[KEY_SAF_DEFAULT_FOLDER_LABEL].orEmpty().trim(),
                cloudAccounts = parsedCloudAccounts,
                pendingOAuthSession = parsedPendingOAuth,
                cloudUploadQueue = parsedCloudQueue,
                autoCheckUpdates = prefs[KEY_AUTO_CHECK_UPDATES] ?: true,
                lastUpdateCheckMs = prefs[KEY_LAST_UPDATE_CHECK_MS] ?: 0L,
                skippedUpdateVersion = prefs[KEY_SKIPPED_UPDATE_VERSION].orEmpty().trim(),
                englishStudyAddonEnabled = prefs[KEY_ENGLISH_STUDY_ADDON_ENABLED] ?: false,
                hasCompletedOnboarding = prefs[KEY_HAS_COMPLETED_ONBOARDING] ?: false,
                studyStreakCount = (prefs[KEY_STUDY_STREAK_COUNT] ?: 0).coerceAtLeast(0),
                studyLastDateEpochDay = prefs[KEY_STUDY_LAST_DATE_EPOCH_DAY] ?: -1L,
                appLockEnabled = prefs[KEY_APP_LOCK_ENABLED] ?: false,
                appLockTimeoutSeconds = (prefs[KEY_APP_LOCK_TIMEOUT_SECONDS] ?: DEFAULT_APP_LOCK_TIMEOUT_SECONDS)
                    .coerceIn(MIN_APP_LOCK_TIMEOUT_SECONDS, MAX_APP_LOCK_TIMEOUT_SECONDS)
            )
        }

    suspend fun getSettings(): AppSettings {
        migratePlaintextSecretsIfNeeded()
        return settingsFlow.first()
    }

    /**
     * Tự động mã hóa `gemini_api_key` plaintext cũ bằng Android Keystore ở lần đọc đầu tiên
     * và chuyển sang danh sách đa AI Provider nếu danh sách đang trống.
     */
    suspend fun migratePlaintextSecretsIfNeeded() {
        if (legacyMigrationCompleted) return
        val migratedOk = runCatching {
            dataStore.edit { prefs ->
                val rawGeminiKey = prefs[KEY_GEMINI_API_KEY].orEmpty().trim()
                var plainKey = ""
                var needsGeminiRewrite = false
                if (rawGeminiKey.isNotEmpty() && !secretCipher.isEncrypted(rawGeminiKey)) {
                    plainKey = rawGeminiKey
                    val encrypted = secretCipher.encryptIfNeeded(rawGeminiKey)
                    if (encrypted != rawGeminiKey) {
                        prefs[KEY_GEMINI_API_KEY] = encrypted
                        needsGeminiRewrite = true
                    }
                } else if (rawGeminiKey.isNotEmpty()) {
                    plainKey = secretCipher.decrypt(rawGeminiKey)
                }

                val providersRaw = prefs[KEY_AI_PROVIDERS].orEmpty()
                val existingProviders = if (providersRaw.isNotBlank()) {
                    runCatching {
                        settingsJson.decodeFromString<List<AiProviderConfig>>(providersRaw)
                    }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }

                var updatedProviders = existingProviders.map { cfg ->
                    if (cfg.encryptedApiKey.isNotBlank() && !secretCipher.isEncrypted(cfg.encryptedApiKey)) {
                        cfg.copy(encryptedApiKey = secretCipher.encryptIfNeeded(cfg.encryptedApiKey))
                    } else {
                        cfg
                    }
                }
                var providersChanged = updatedProviders != existingProviders

                if (updatedProviders.isEmpty() && plainKey.isNotBlank()) {
                    val seeded = AiProviderConfig(
                        id = AppSettings.LEGACY_GEMINI_PROVIDER_ID,
                        type = AiProviderType.GEMINI,
                        displayName = AiProviderType.GEMINI.displayName,
                        baseUrl = AiProviderType.GEMINI.defaultBaseUrl,
                        encryptedApiKey = secretCipher.encryptIfNeeded(plainKey),
                        selectedModel = sanitizeModelName(prefs[KEY_GEMINI_MODEL]),
                        audioModel = sanitizeAiVoiceModel(prefs[KEY_AI_VOICE_MODEL]),
                        enabled = true,
                        priority = 0
                    )
                    updatedProviders = listOf(seeded)
                    providersChanged = true
                }

                if (providersChanged || needsGeminiRewrite) {
                    if (providersChanged) {
                        prefs[KEY_AI_PROVIDERS] = settingsJson.encodeToString(updatedProviders)
                    }
                }

                val existingAccounts = decodeCloudAccounts(prefs[KEY_CLOUD_ACCOUNTS])
                if (existingAccounts.isNotEmpty()) {
                    val migratedAccounts = existingAccounts.map { acc ->
                        acc.copy(
                            encryptedAccessToken = secretCipher.encryptIfNeeded(acc.encryptedAccessToken),
                            encryptedRefreshToken = secretCipher.encryptIfNeeded(acc.encryptedRefreshToken),
                            encryptedPassword = secretCipher.encryptIfNeeded(acc.encryptedPassword)
                        )
                    }
                    if (migratedAccounts != existingAccounts) {
                        prefs[KEY_CLOUD_ACCOUNTS] = settingsJson.encodeToString(migratedAccounts)
                    }
                }
            }
        }
        if (migratedOk.isSuccess) {
            legacyMigrationCompleted = true
        }
    }

    suspend fun setGeminiApiKey(apiKey: String) {
        val clean = apiKey.trim()
        val encrypted = secretCipher.encryptIfNeeded(clean)
        dataStore.edit { prefs ->
            prefs[KEY_GEMINI_API_KEY] = encrypted
            val currentList = decodeProviders(prefs[KEY_AI_PROVIDERS])
            val idx = currentList.indexOfFirst {
                it.id == AppSettings.LEGACY_GEMINI_PROVIDER_ID || it.type == AiProviderType.GEMINI
            }
            val nextList = when {
                idx >= 0 && clean.isEmpty() && currentList[idx].id == AppSettings.LEGACY_GEMINI_PROVIDER_ID ->
                    currentList.filterIndexed { i, _ -> i != idx }
                idx >= 0 -> currentList.toMutableList().apply {
                    set(idx, get(idx).copy(encryptedApiKey = encrypted))
                }
                clean.isNotEmpty() -> currentList + AiProviderConfig(
                    id = AppSettings.LEGACY_GEMINI_PROVIDER_ID,
                    type = AiProviderType.GEMINI,
                    displayName = AiProviderType.GEMINI.displayName,
                    baseUrl = AiProviderType.GEMINI.defaultBaseUrl,
                    encryptedApiKey = encrypted,
                    selectedModel = sanitizeModelName(prefs[KEY_GEMINI_MODEL]),
                    audioModel = sanitizeAiVoiceModel(prefs[KEY_AI_VOICE_MODEL]),
                    enabled = true,
                    priority = (currentList.maxOfOrNull { it.priority } ?: -1) + 1
                )
                else -> currentList
            }
            prefs[KEY_AI_PROVIDERS] = settingsJson.encodeToString(nextList)
        }
    }

    suspend fun setGeminiModel(model: String) {
        val clean = sanitizeModelName(model)
        dataStore.edit { prefs ->
            prefs[KEY_GEMINI_MODEL] = clean
            val currentList = decodeProviders(prefs[KEY_AI_PROVIDERS])
            val idx = currentList.indexOfFirst {
                it.id == AppSettings.LEGACY_GEMINI_PROVIDER_ID || it.type == AiProviderType.GEMINI
            }
            if (idx >= 0) {
                val updated = currentList.toMutableList().apply {
                    set(idx, get(idx).copy(selectedModel = clean))
                }
                prefs[KEY_AI_PROVIDERS] = settingsJson.encodeToString(updated)
            }
        }
    }

    suspend fun setAiProviders(providers: List<AiProviderConfig>) {
        val secured = providers.mapIndexed { idx, cfg ->
            cfg.copy(
                encryptedApiKey = secretCipher.encryptIfNeeded(cfg.encryptedApiKey),
                priority = idx
            )
        }
        dataStore.edit { prefs ->
            prefs[KEY_AI_PROVIDERS] = settingsJson.encodeToString(secured)
            // Chỉ đồng bộ ngược KEY_GEMINI_API_KEY từ provider Gemini đang bật; ngược lại xóa rỗng tránh stale key.
            val enabledGemini = secured.firstOrNull { it.type == AiProviderType.GEMINI && it.enabled }
            if (enabledGemini != null) {
                prefs[KEY_GEMINI_API_KEY] = enabledGemini.encryptedApiKey
                if (enabledGemini.selectedModel.isNotBlank()) {
                    prefs[KEY_GEMINI_MODEL] = sanitizeModelName(enabledGemini.selectedModel)
                }
            } else {
                prefs[KEY_GEMINI_API_KEY] = ""
            }
        }
    }

    suspend fun upsertAiProvider(config: AiProviderConfig, rawApiKeyOverride: String? = null) {
        val current = getSettings().aiProviders.toMutableList()
        val encryptedKey = if (rawApiKeyOverride != null) {
            secretCipher.encryptIfNeeded(rawApiKeyOverride)
        } else {
            secretCipher.encryptIfNeeded(config.encryptedApiKey)
        }
        val secured = config.copy(encryptedApiKey = encryptedKey)
        val existingIdx = current.indexOfFirst { it.id == secured.id }
        if (existingIdx >= 0) {
            current[existingIdx] = secured
        } else {
            current.add(secured.copy(priority = current.size))
        }
        setAiProviders(current)
    }

    suspend fun deleteAiProvider(providerId: String) {
        val settings = getSettings()
        val remaining = settings.aiProviders.filterNot { it.id == providerId }
        val removedWasGemini = settings.aiProviders.any { it.id == providerId && it.type == AiProviderType.GEMINI }
        dataStore.edit { prefs ->
            prefs[KEY_AI_PROVIDERS] = settingsJson.encodeToString(
                remaining.mapIndexed { idx, cfg -> cfg.copy(priority = idx) }
            )
            if (removedWasGemini && remaining.none { it.type == AiProviderType.GEMINI }) {
                prefs[KEY_GEMINI_API_KEY] = ""
            }
            val currentRouting = settings.aiTaskRouting
            val sanitizedRouting = currentRouting.copy(
                defaultProviderId = currentRouting.defaultProviderId.takeUnless { it == providerId }.orEmpty(),
                visionProviderId = currentRouting.visionProviderId.takeUnless { it == providerId }.orEmpty(),
                textProviderId = currentRouting.textProviderId.takeUnless { it == providerId }.orEmpty(),
                audioProviderId = currentRouting.audioProviderId.takeUnless { it == providerId }.orEmpty()
            )
            prefs[KEY_AI_TASK_ROUTING] = settingsJson.encodeToString(sanitizedRouting)
        }
    }

    suspend fun setAiTaskRouting(routing: AiTaskRouting) {
        dataStore.edit { prefs ->
            prefs[KEY_AI_TASK_ROUTING] = settingsJson.encodeToString(routing)
        }
    }

    fun decryptApiKey(storedValue: String): String = secretCipher.decrypt(storedValue)

    fun encryptApiKey(plainText: String): String = secretCipher.encryptIfNeeded(plainText)

    private fun decodeProviders(raw: String?): List<AiProviderConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            settingsJson.decodeFromString<List<AiProviderConfig>>(raw)
        }.getOrDefault(emptyList())
    }

    suspend fun setDefaultOcrMode(mode: OcrMode) {
        dataStore.edit { prefs ->
            prefs[KEY_DEFAULT_OCR_MODE] = mode.name
        }
    }

    suspend fun setDefaultPageFilter(filter: PageFilter) {
        dataStore.edit { prefs ->
            prefs[KEY_DEFAULT_PAGE_FILTER] = filter.name
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.name
        }
    }

    suspend fun setReaderTheme(theme: ReaderTheme) {
        dataStore.edit { prefs ->
            prefs[KEY_READER_THEME] = theme.name
        }
    }

    suspend fun setAppIconOption(option: AppIconOption) {
        dataStore.edit { prefs ->
            prefs[KEY_APP_ICON_OPTION] = option.name
        }
    }

    suspend fun setAutoEnhanceTextOnImport(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_AUTO_ENHANCE_TEXT_ON_IMPORT] = enabled
        }
    }

    suspend fun setTtsSpeed(speed: Float) {
        dataStore.edit { prefs ->
            prefs[KEY_TTS_SPEED] = speed.coerceIn(MIN_TTS_SPEED, MAX_TTS_SPEED)
        }
    }

    suspend fun setTtsAccent(accent: TtsAccent) {
        dataStore.edit { prefs ->
            prefs[KEY_TTS_ACCENT] = accent.name
        }
    }

    suspend fun setPreferredTtsEngine(enginePackage: String) {
        dataStore.edit { prefs ->
            prefs[KEY_PREFERRED_TTS_ENGINE] = enginePackage.trim()
        }
    }

    suspend fun setVoiceProviderMode(mode: VoiceProviderMode) {
        dataStore.edit { prefs ->
            prefs[KEY_VOICE_PROVIDER_MODE] = mode.name
        }
    }

    suspend fun setAiVoiceConfig(model: String, endpoint: String) {
        dataStore.edit { prefs ->
            prefs[KEY_AI_VOICE_MODEL] = sanitizeAiVoiceModel(model)
            prefs[KEY_AI_VOICE_ENDPOINT] = endpoint.trim()
        }
    }

    suspend fun setAutoNameAfterScan(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_AUTO_NAME_AFTER_SCAN] = enabled
        }
    }

    suspend fun setNamingStripAccents(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_NAMING_STRIP_ACCENTS] = enabled
        }
    }

    suspend fun setNamingPreferDocumentDate(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_NAMING_PREFER_DOC_DATE] = enabled
        }
    }

    suspend fun setNamingUseAiWhenAvailable(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_NAMING_USE_AI] = enabled
        }
    }

    suspend fun setAutoOcrAfterImport(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_AUTO_OCR_AFTER_IMPORT] = enabled
        }
    }

    suspend fun setPdfQualityPreset(preset: PdfQualityPreset) {
        dataStore.edit { prefs ->
            prefs[KEY_PDF_QUALITY_PRESET] = preset.name
        }
    }

    suspend fun setPromptSaveDestinationAfterScan(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_PROMPT_SAVE_AFTER_SCAN] = enabled
        }
    }

    suspend fun setSafDefaultFolder(treeUri: String, folderLabel: String) {
        dataStore.edit { prefs ->
            prefs[KEY_SAF_DEFAULT_TREE_URI] = treeUri.trim()
            prefs[KEY_SAF_DEFAULT_FOLDER_LABEL] = folderLabel.trim()
        }
    }

    suspend fun setCloudAccounts(accounts: List<CloudAccountConfig>) {
        val secured = accounts.map { acc ->
            acc.copy(
                encryptedAccessToken = secretCipher.encryptIfNeeded(acc.encryptedAccessToken),
                encryptedRefreshToken = secretCipher.encryptIfNeeded(acc.encryptedRefreshToken),
                encryptedPassword = secretCipher.encryptIfNeeded(acc.encryptedPassword)
            )
        }
        dataStore.edit { prefs ->
            prefs[KEY_CLOUD_ACCOUNTS] = settingsJson.encodeToString(secured)
        }
    }

    suspend fun upsertCloudAccount(account: CloudAccountConfig) {
        val secured = account.copy(
            encryptedAccessToken = secretCipher.encryptIfNeeded(account.encryptedAccessToken),
            encryptedRefreshToken = secretCipher.encryptIfNeeded(account.encryptedRefreshToken),
            encryptedPassword = secretCipher.encryptIfNeeded(account.encryptedPassword)
        )
        dataStore.edit { prefs ->
            val current = decodeCloudAccounts(prefs[KEY_CLOUD_ACCOUNTS]).toMutableList()
            val idx = current.indexOfFirst { it.provider == secured.provider }
            if (idx >= 0) {
                current[idx] = secured
            } else {
                current.add(secured)
            }
            prefs[KEY_CLOUD_ACCOUNTS] = settingsJson.encodeToString(current)
        }
    }

    suspend fun mutateCloudAccount(
        provider: CloudProviderType,
        transform: (CloudAccountConfig) -> CloudAccountConfig
    ): CloudAccountConfig {
        lateinit var updatedSecured: CloudAccountConfig
        dataStore.edit { prefs ->
            val current = decodeCloudAccounts(prefs[KEY_CLOUD_ACCOUNTS]).toMutableList()
            val idx = current.indexOfFirst { it.provider == provider }
            val existing = if (idx >= 0) current[idx] else CloudAccountConfig(provider = provider)
            val next = transform(existing)
            updatedSecured = next.copy(
                provider = provider,
                encryptedAccessToken = secretCipher.encryptIfNeeded(next.encryptedAccessToken),
                encryptedRefreshToken = secretCipher.encryptIfNeeded(next.encryptedRefreshToken),
                encryptedPassword = secretCipher.encryptIfNeeded(next.encryptedPassword)
            )
            if (idx >= 0) {
                current[idx] = updatedSecured
            } else {
                current.add(updatedSecured)
            }
            prefs[KEY_CLOUD_ACCOUNTS] = settingsJson.encodeToString(current)
        }
        return updatedSecured
    }

    private fun decodeCloudAccounts(raw: String?): List<CloudAccountConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            settingsJson.decodeFromString<List<CloudAccountConfig>>(raw)
        }.getOrDefault(emptyList())
    }

    suspend fun setPendingOAuthSession(session: PendingOAuthSession?) {
        dataStore.edit { prefs ->
            if (session == null) {
                prefs.remove(KEY_PENDING_OAUTH)
            } else {
                prefs[KEY_PENDING_OAUTH] = settingsJson.encodeToString(session)
            }
        }
    }

    suspend fun setCloudUploadQueue(tasks: List<CloudUploadTask>) {
        dataStore.edit { prefs ->
            prefs[KEY_CLOUD_UPLOAD_QUEUE] = settingsJson.encodeToString(tasks)
        }
    }

    suspend fun mutateCloudUploadQueue(
        transform: (List<CloudUploadTask>) -> List<CloudUploadTask>
    ): List<CloudUploadTask> {
        var result: List<CloudUploadTask> = emptyList()
        dataStore.edit { prefs ->
            val raw = prefs[KEY_CLOUD_UPLOAD_QUEUE].orEmpty()
            val current = if (raw.isNotBlank()) {
                runCatching {
                    settingsJson.decodeFromString<List<CloudUploadTask>>(raw)
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            result = transform(current)
            prefs[KEY_CLOUD_UPLOAD_QUEUE] = settingsJson.encodeToString(result)
        }
        return result
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_AUTO_CHECK_UPDATES] = enabled
        }
    }

    suspend fun setLastUpdateCheckMs(timestampMs: Long) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_UPDATE_CHECK_MS] = timestampMs
        }
    }

    suspend fun setSkippedUpdateVersion(versionTag: String) {
        dataStore.edit { prefs ->
            prefs[KEY_SKIPPED_UPDATE_VERSION] = versionTag.trim()
        }
    }

    suspend fun completeOnboarding(enableEnglishAddon: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_HAS_COMPLETED_ONBOARDING] = true
            prefs[KEY_ENGLISH_STUDY_ADDON_ENABLED] = enableEnglishAddon
        }
    }

    suspend fun setEnglishStudyAddonEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_ENGLISH_STUDY_ADDON_ENABLED] = enabled
        }
    }

    suspend fun recordStudyReviewActivity(
        epochDay: Long = java.time.LocalDate.now().toEpochDay()
    ): Int {
        var nextStreak = 1
        dataStore.edit { prefs ->
            val currentCount = (prefs[KEY_STUDY_STREAK_COUNT] ?: 0).coerceAtLeast(0)
            val lastDay = prefs[KEY_STUDY_LAST_DATE_EPOCH_DAY] ?: -1L
            nextStreak = computeNextStreak(currentCount, lastDay, epochDay)
            prefs[KEY_STUDY_STREAK_COUNT] = nextStreak
            prefs[KEY_STUDY_LAST_DATE_EPOCH_DAY] = epochDay
        }
        return nextStreak
    }

    suspend fun setReaderFontSizeSp(sizeSp: Float) {
        dataStore.edit { prefs ->
            prefs[KEY_READER_FONT_SIZE_SP] = sizeSp.coerceIn(
                MIN_READER_FONT_SIZE_SP,
                MAX_READER_FONT_SIZE_SP
            )
        }
    }

    suspend fun setAppLockEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_APP_LOCK_ENABLED] = enabled
        }
    }

    suspend fun setAppLockTimeoutSeconds(timeoutSeconds: Int) {
        dataStore.edit { prefs ->
            prefs[KEY_APP_LOCK_TIMEOUT_SECONDS] = timeoutSeconds.coerceIn(
                MIN_APP_LOCK_TIMEOUT_SECONDS,
                MAX_APP_LOCK_TIMEOUT_SECONDS
            )
        }
    }

    companion object {
        const val DEFAULT_GEMINI_MODEL = "gemini-3-flash-preview"
        const val DEFAULT_AI_VOICE_MODEL = "gemini-2.5-flash-preview-tts"
        const val DEFAULT_TTS_SPEED = 1.0f
        const val MIN_TTS_SPEED = 0.6f
        const val MAX_TTS_SPEED = 1.5f
        const val DEFAULT_READER_FONT_SIZE_SP = 17f
        const val MIN_READER_FONT_SIZE_SP = 13f
        const val MAX_READER_FONT_SIZE_SP = 26f
        const val DEFAULT_APP_LOCK_TIMEOUT_SECONDS = 60
        const val MIN_APP_LOCK_TIMEOUT_SECONDS = 0
        const val MAX_APP_LOCK_TIMEOUT_SECONDS = 3600
        const val AUTO_UPDATE_CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L

        val PRESET_APP_LOCK_TIMEOUT_SECONDS = listOf(0, 30, 60, 300)

        val PRESET_GEMINI_MODELS = listOf(
            "gemini-3-flash-preview",
            "gemini-3.1-flash-lite-preview",
            "gemini-3.1-pro-preview"
        )

        val PRESET_TTS_SPEEDS = listOf(0.6f, 0.75f, 1.0f, 1.25f)

        private val KEY_GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        private val KEY_GEMINI_MODEL = stringPreferencesKey("gemini_model")
        private val KEY_AI_PROVIDERS = stringPreferencesKey("ai_providers_json")
        private val KEY_AI_TASK_ROUTING = stringPreferencesKey("ai_task_routing_json")
        private val KEY_DEFAULT_OCR_MODE = stringPreferencesKey("default_ocr_mode")
        private val KEY_DEFAULT_PAGE_FILTER = stringPreferencesKey("default_page_filter")
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_READER_THEME = stringPreferencesKey("reader_theme")
        private val KEY_APP_ICON_OPTION = stringPreferencesKey("app_icon_option")
        private val KEY_AUTO_ENHANCE_TEXT_ON_IMPORT = booleanPreferencesKey("auto_enhance_text_on_import")
        private val KEY_TTS_SPEED = floatPreferencesKey("tts_speed")
        private val KEY_TTS_ACCENT = stringPreferencesKey("tts_accent")
        private val KEY_PREFERRED_TTS_ENGINE = stringPreferencesKey("preferred_tts_engine")
        private val KEY_VOICE_PROVIDER_MODE = stringPreferencesKey("voice_provider_mode")
        private val KEY_AI_VOICE_MODEL = stringPreferencesKey("ai_voice_model")
        private val KEY_AI_VOICE_ENDPOINT = stringPreferencesKey("ai_voice_endpoint")
        private val KEY_READER_FONT_SIZE_SP = floatPreferencesKey("reader_font_size_sp")
        private val KEY_AUTO_NAME_AFTER_SCAN = booleanPreferencesKey("auto_name_after_scan")
        private val KEY_NAMING_STRIP_ACCENTS = booleanPreferencesKey("naming_strip_accents")
        private val KEY_NAMING_PREFER_DOC_DATE = booleanPreferencesKey("naming_prefer_doc_date")
        private val KEY_NAMING_USE_AI = booleanPreferencesKey("naming_use_ai")
        private val KEY_AUTO_OCR_AFTER_IMPORT = booleanPreferencesKey("auto_ocr_after_import")
        private val KEY_PDF_QUALITY_PRESET = stringPreferencesKey("pdf_quality_preset")
        private val KEY_PROMPT_SAVE_AFTER_SCAN = booleanPreferencesKey("prompt_save_destination_after_scan")
        private val KEY_SAF_DEFAULT_TREE_URI = stringPreferencesKey("saf_default_tree_uri")
        private val KEY_SAF_DEFAULT_FOLDER_LABEL = stringPreferencesKey("saf_default_folder_label")
        private val KEY_CLOUD_ACCOUNTS = stringPreferencesKey("cloud_accounts_json")
        private val KEY_PENDING_OAUTH = stringPreferencesKey("cloud_pending_oauth_json")
        private val KEY_CLOUD_UPLOAD_QUEUE = stringPreferencesKey("cloud_upload_queue_json")
        private val KEY_AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        private val KEY_LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        private val KEY_SKIPPED_UPDATE_VERSION = stringPreferencesKey("skipped_update_version")
        private val KEY_ENGLISH_STUDY_ADDON_ENABLED = booleanPreferencesKey("english_study_addon_enabled")
        private val KEY_HAS_COMPLETED_ONBOARDING = booleanPreferencesKey("has_completed_onboarding")
        private val KEY_STUDY_STREAK_COUNT = intPreferencesKey("study_streak_count")
        private val KEY_STUDY_LAST_DATE_EPOCH_DAY = longPreferencesKey("study_last_date_epoch_day")
        private val KEY_APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
        private val KEY_APP_LOCK_TIMEOUT_SECONDS = intPreferencesKey("app_lock_timeout_seconds")

        fun computeNextStreak(currentStreak: Int, lastEpochDay: Long, todayEpochDay: Long): Int {
            val safeCurrent = currentStreak.coerceAtLeast(0)
            return when {
                lastEpochDay == todayEpochDay -> maxOf(1, safeCurrent)
                lastEpochDay == todayEpochDay - 1L -> safeCurrent + 1
                lastEpochDay > todayEpochDay -> maxOf(1, safeCurrent)
                else -> 1
            }
        }

        fun resolveDisplayedStreak(
            streakCount: Int,
            lastEpochDay: Long,
            todayEpochDay: Long = java.time.LocalDate.now().toEpochDay()
        ): Int {
            val safeCount = streakCount.coerceAtLeast(0)
            if (safeCount == 0 || lastEpochDay < 0L) return 0
            return if (lastEpochDay == todayEpochDay || lastEpochDay == todayEpochDay - 1L) {
                safeCount
            } else {
                0
            }
        }

        fun sanitizeModelName(raw: String?): String {
            val cleaned = raw?.trim()?.removePrefix("models/")?.trim().orEmpty()
            return cleaned.ifEmpty { DEFAULT_GEMINI_MODEL }
        }

        fun sanitizeAiVoiceModel(raw: String?): String {
            val cleaned = raw?.trim()?.removePrefix("models/")?.trim().orEmpty()
            return cleaned.ifEmpty { DEFAULT_AI_VOICE_MODEL }
        }
    }
}
