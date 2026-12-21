package com.smartscan.reader.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smartscan.reader.domain.branding.AppIconOption
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.tts.TtsAccent
import com.smartscan.reader.domain.tts.VoiceProviderMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
    val autoNameAfterScan: Boolean = true,
    val autoOcrAfterImport: Boolean = true,
    val autoCheckUpdates: Boolean = true,
    val lastUpdateCheckMs: Long = 0L,
    val skippedUpdateVersion: String = ""
) {
    val hasGeminiApiKey: Boolean get() = geminiApiKey.isNotBlank()
}

class SettingsDataStore(
    private val dataStore: DataStore<Preferences>
) {
    constructor(context: Context) : this(context.applicationContext.smartScanDataStore)

    val settingsFlow: Flow<AppSettings> = dataStore.data
        .catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }
        .map { prefs ->
            AppSettings(
                geminiApiKey = prefs[KEY_GEMINI_API_KEY].orEmpty().trim(),
                geminiModel = sanitizeModelName(prefs[KEY_GEMINI_MODEL]),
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
                autoNameAfterScan = prefs[KEY_AUTO_NAME_AFTER_SCAN] ?: true,
                autoOcrAfterImport = prefs[KEY_AUTO_OCR_AFTER_IMPORT] ?: true,
                autoCheckUpdates = prefs[KEY_AUTO_CHECK_UPDATES] ?: true,
                lastUpdateCheckMs = prefs[KEY_LAST_UPDATE_CHECK_MS] ?: 0L,
                skippedUpdateVersion = prefs[KEY_SKIPPED_UPDATE_VERSION].orEmpty().trim()
            )
        }

    suspend fun getSettings(): AppSettings = settingsFlow.first()

    suspend fun setGeminiApiKey(apiKey: String) {
        dataStore.edit { prefs ->
            prefs[KEY_GEMINI_API_KEY] = apiKey.trim()
        }
    }

    suspend fun setGeminiModel(model: String) {
        dataStore.edit { prefs ->
            prefs[KEY_GEMINI_MODEL] = sanitizeModelName(model)
        }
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

    suspend fun setAutoOcrAfterImport(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_AUTO_OCR_AFTER_IMPORT] = enabled
        }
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

    suspend fun setReaderFontSizeSp(sizeSp: Float) {
        dataStore.edit { prefs ->
            prefs[KEY_READER_FONT_SIZE_SP] = sizeSp.coerceIn(
                MIN_READER_FONT_SIZE_SP,
                MAX_READER_FONT_SIZE_SP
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
        const val AUTO_UPDATE_CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L

        val PRESET_GEMINI_MODELS = listOf(
            "gemini-3-flash-preview",
            "gemini-3.1-flash-lite-preview",
            "gemini-3.1-pro-preview"
        )

        val PRESET_TTS_SPEEDS = listOf(0.6f, 0.75f, 1.0f, 1.25f)

        private val KEY_GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        private val KEY_GEMINI_MODEL = stringPreferencesKey("gemini_model")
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
        private val KEY_AUTO_OCR_AFTER_IMPORT = booleanPreferencesKey("auto_ocr_after_import")
        private val KEY_AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        private val KEY_LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        private val KEY_SKIPPED_UPDATE_VERSION = stringPreferencesKey("skipped_update_version")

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
