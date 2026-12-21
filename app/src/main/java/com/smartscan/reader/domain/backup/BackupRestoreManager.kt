package com.smartscan.reader.domain.backup

import com.smartscan.reader.BuildConfig
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.ReaderTheme
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.ThemeMode
import com.smartscan.reader.data.local.dao.TranslationDao
import com.smartscan.reader.data.local.dao.VocabDao
import com.smartscan.reader.data.local.entity.TranslationCacheEntity
import com.smartscan.reader.data.local.entity.VocabEntity
import com.smartscan.reader.domain.ai.AiProviderConfig
import com.smartscan.reader.domain.ai.AiProviderType
import com.smartscan.reader.domain.ai.AiTaskRouting
import com.smartscan.reader.domain.branding.AppIconOption
import com.smartscan.reader.domain.cloud.CloudAccountConfig
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import com.smartscan.reader.domain.tts.TtsAccent
import com.smartscan.reader.domain.tts.VoiceProviderMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class BackupManifest(
    val version: Int = BackupRestoreManager.CURRENT_SCHEMA_VERSION,
    val author: String = BackupRestoreManager.DEFAULT_AUTHOR,
    val appVersionName: String = "",
    val appVersionCode: Int = 0,
    val exportedAt: Long = 0L,
    val includesApiKey: Boolean = false,
    val includesSecrets: Boolean = false,
    val includesAiProviders: Boolean = false,
    val includesCloudDestinations: Boolean = false,
    val vocabCount: Int = 0,
    val translationCacheCount: Int = 0
)

@Serializable
data class VocabBackupItem(
    val id: String,
    val word: String,
    val meaning: String,
    val ipa: String = "",
    val contextSentence: String = "",
    val documentId: String? = null,
    val createdAt: Long = 0L,
    val reviewCount: Int = 0,
    val nextReviewAt: Long = 0L
)

@Serializable
data class TranslationCacheBackupItem(
    val hashKey: String,
    val sourceText: String,
    val contextHash: String = "",
    val translatedText: String,
    val explanationJson: String? = null,
    val provider: String = "",
    val updatedAt: Long = 0L
)

@Serializable
data class AiProviderBackupItem(
    val id: String,
    val type: String,
    val displayName: String,
    val baseUrl: String,
    val selectedModel: String = "",
    val audioModel: String = "",
    val enabled: Boolean = true,
    val priority: Int = 0,
    val customHeaders: Map<String, String> = emptyMap(),
    /** Mặc định null — chỉ xuất API Key dạng plaintext khi người dùng bật tùy chọn rõ ràng. */
    val apiKey: String? = null
)

@Serializable
data class AiTaskRoutingBackup(
    val defaultProviderId: String = "",
    val visionProviderId: String = "",
    val textProviderId: String = "",
    val audioProviderId: String = "",
    val autoFallbackEnabled: Boolean = true
)

@Serializable
data class CloudDestinationBackupItem(
    val provider: String,
    val clientId: String = "",
    val accountLabel: String = "",
    val defaultFolderId: String = "",
    val defaultFolderName: String = "",
    val enabled: Boolean = false,
    /** Mặc định null — chỉ xuất OAuth Token khi người dùng bật tùy chọn rõ ràng. */
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val tokenExpiresAtMs: Long = 0L
)

@Serializable
data class SettingsBackup(
    val geminiApiKey: String? = null,
    val geminiModel: String = SettingsDataStore.DEFAULT_GEMINI_MODEL,
    val defaultOcrMode: String = OcrMode.MLKIT_OFFLINE.name,
    val defaultPageFilter: String = PageFilter.ORIGINAL.name,
    val themeMode: String = ThemeMode.SYSTEM.name,
    val readerTheme: String = ReaderTheme.DEFAULT.name,
    val ttsSpeed: Float = SettingsDataStore.DEFAULT_TTS_SPEED,
    val ttsAccent: String = TtsAccent.US.name,
    val preferredTtsEngine: String = "",
    val voiceProviderMode: String = VoiceProviderMode.DEVICE_OFFLINE.name,
    val aiVoiceModel: String = SettingsDataStore.DEFAULT_AI_VOICE_MODEL,
    val aiVoiceEndpoint: String = "",
    val readerFontSizeSp: Float = SettingsDataStore.DEFAULT_READER_FONT_SIZE_SP,
    val autoNameAfterScan: Boolean = true,
    val autoOcrAfterImport: Boolean = true,
    val autoCheckUpdates: Boolean = true,
    // --- Schema v2 additions (all defaulted for 100% v1 backward compatibility) ---
    val appIconOption: String = AppIconOption.DEFAULT_MRC_STUDY.name,
    val autoEnhanceTextOnImport: Boolean = true,
    val namingStripAccents: Boolean = true,
    val namingPreferDocumentDate: Boolean = true,
    val namingUseAiWhenAvailable: Boolean = true,
    val pdfQualityPreset: String = PdfQualityPreset.STANDARD.name,
    val promptSaveDestinationAfterScan: Boolean = true,
    val safDefaultTreeUri: String = "",
    val safDefaultFolderLabel: String = "",
    val aiProviders: List<AiProviderBackupItem> = emptyList(),
    val aiTaskRouting: AiTaskRoutingBackup? = null,
    val cloudDestinations: List<CloudDestinationBackupItem> = emptyList(),
    /** Tùy chọn Add-on Học Tiếng Anh (nullable để tương thích ngược v1 & v2 cũ không có trường này). */
    val englishStudyAddonEnabled: Boolean? = null
)

data class BackupSummary(
    val schemaVersion: Int,
    val vocabCount: Int,
    val translationCacheCount: Int,
    val aiProviderCount: Int,
    val cloudDestinationCount: Int,
    val includesApiKey: Boolean,
    val exportedAt: Long,
    val author: String = BackupRestoreManager.DEFAULT_AUTHOR
)

data class RestoreSummary(
    val sourceSchemaVersion: Int,
    val vocabAdded: Int,
    val vocabSkipped: Int,
    val translationCacheAdded: Int,
    val translationCacheSkipped: Int,
    val settingsRestored: Boolean,
    val apiKeyRestored: Boolean,
    val exportedAt: Long,
    val author: String = ""
) {
    fun toDisplayMessage(): String {
        val parts = mutableListOf<String>()
        if (vocabSkipped > 0) {
            parts += "$vocabAdded từ vựng mới (giữ nguyên $vocabSkipped từ hiện có)"
        } else {
            parts += "$vocabAdded từ vựng mới"
        }
        if (translationCacheSkipped > 0) {
            parts += "$translationCacheAdded bản dịch cache mới (bỏ qua $translationCacheSkipped trùng)"
        } else {
            parts += "$translationCacheAdded bản dịch cache mới"
        }
        if (settingsRestored) {
            parts += if (apiKeyRestored) {
                "cài đặt v$sourceSchemaVersion (kèm API Key/Token)"
            } else {
                "cài đặt v$sourceSchemaVersion"
            }
        }
        return "Đã khôi phục: ${parts.joinToString(", ")}."
    }
}

class BackupRestoreManager(
    private val vocabDao: VocabDao,
    private val translationDao: TranslationDao,
    private val settingsProvider: suspend () -> AppSettings,
    private val settingsApplier: suspend (SettingsBackup, Boolean) -> Boolean,
    private val documentExists: suspend (String) -> Boolean = { false },
    private val secretDecryptor: (String) -> String = { it },
    private val appVersionName: String = BuildConfig.VERSION_NAME,
    private val appVersionCode: Int = BuildConfig.VERSION_CODE,
    private val clock: () -> Long = System::currentTimeMillis,
    private val json: Json = defaultJson()
) {
    suspend fun exportToStream(
        outputStream: OutputStream,
        includeApiKey: Boolean = false
    ): Result<BackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val now = clock()
            val vocabItems = vocabDao.getAll().map { it.toBackupItem() }
            val cacheItems = translationDao.getAll().map { it.toBackupItem() }
            val currentSettings = settingsProvider()

            val settingsBackup = currentSettings.toBackup(
                includeSecrets = includeApiKey,
                secretDecryptor = secretDecryptor
            )
            val hasExportedSecret = includeApiKey && (
                !settingsBackup.geminiApiKey.isNullOrBlank() ||
                    settingsBackup.aiProviders.any { !it.apiKey.isNullOrBlank() } ||
                    settingsBackup.cloudDestinations.any {
                        !it.accessToken.isNullOrBlank() || !it.refreshToken.isNullOrBlank()
                    }
                )

            val manifest = BackupManifest(
                version = CURRENT_SCHEMA_VERSION,
                author = DEFAULT_AUTHOR,
                appVersionName = appVersionName,
                appVersionCode = appVersionCode,
                exportedAt = now,
                includesApiKey = hasExportedSecret,
                includesSecrets = hasExportedSecret,
                includesAiProviders = settingsBackup.aiProviders.isNotEmpty(),
                includesCloudDestinations = settingsBackup.cloudDestinations.isNotEmpty() ||
                    settingsBackup.safDefaultTreeUri.isNotBlank(),
                vocabCount = vocabItems.size,
                translationCacheCount = cacheItems.size
            )

            ZipOutputStream(outputStream.buffered()).use { zip ->
                writeZipEntry(zip, ENTRY_MANIFEST, json.encodeToString(manifest))
                writeZipEntry(zip, ENTRY_VOCAB, json.encodeToString(vocabItems))
                writeZipEntry(zip, ENTRY_TRANSLATION_CACHE, json.encodeToString(cacheItems))
                writeZipEntry(zip, ENTRY_SETTINGS, json.encodeToString(settingsBackup))
                zip.finish()
            }

            BackupSummary(
                schemaVersion = CURRENT_SCHEMA_VERSION,
                vocabCount = vocabItems.size,
                translationCacheCount = cacheItems.size,
                aiProviderCount = settingsBackup.aiProviders.size,
                cloudDestinationCount = settingsBackup.cloudDestinations.size,
                includesApiKey = hasExportedSecret,
                exportedAt = now,
                author = DEFAULT_AUTHOR
            )
        }
    }

    suspend fun restoreFromStream(
        inputStream: InputStream,
        restoreSettings: Boolean = true
    ): Result<RestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val entries = readZipEntries(inputStream)
            val manifestRaw = entries[ENTRY_MANIFEST]
                ?: error("File sao lưu không hợp lệ: thiếu manifest.json.")

            val manifest = parseJsonOrFail<BackupManifest>(manifestRaw, ENTRY_MANIFEST)
            require(manifest.version in 1..CURRENT_SCHEMA_VERSION) {
                "Phiên bản file sao lưu (${manifest.version}) chưa được ứng dụng hỗ trợ."
            }

            val vocabItems = entries[ENTRY_VOCAB]?.let {
                parseJsonOrFail<List<VocabBackupItem>>(it, ENTRY_VOCAB)
            }.orEmpty()

            val cacheItems = entries[ENTRY_TRANSLATION_CACHE]?.let {
                parseJsonOrFail<List<TranslationCacheBackupItem>>(it, ENTRY_TRANSLATION_CACHE)
            }.orEmpty()

            val settingsBackup = entries[ENTRY_SETTINGS]?.let {
                parseJsonOrFail<SettingsBackup>(it, ENTRY_SETTINGS)
            }

            // Gộp thông minh sổ tay từ vựng: không ghi đè mất từ vựng hiện có.
            var vocabAdded = 0
            var vocabSkipped = 0
            vocabItems.forEach { item ->
                val cleanWord = item.word.trim()
                val cleanMeaning = item.meaning.trim()
                if (cleanWord.isEmpty() || cleanMeaning.isEmpty()) {
                    vocabSkipped++
                    return@forEach
                }
                val existsById = item.id.isNotBlank() && vocabDao.getById(item.id) != null
                val existsByWord = vocabDao.findByWordIgnoreCase(cleanWord) != null
                if (existsById || existsByWord) {
                    vocabSkipped++
                } else {
                    val safeDocumentId = item.documentId
                        ?.takeIf { it.isNotBlank() && documentExists(it) }
                    vocabDao.upsert(
                        VocabEntity(
                            id = item.id.ifBlank { java.util.UUID.randomUUID().toString() },
                            word = cleanWord,
                            meaning = cleanMeaning,
                            ipa = item.ipa.trim(),
                            contextSentence = item.contextSentence.trim(),
                            documentId = safeDocumentId,
                            createdAt = if (item.createdAt > 0L) item.createdAt else clock(),
                            reviewCount = item.reviewCount.coerceAtLeast(0),
                            nextReviewAt = item.nextReviewAt.coerceAtLeast(0L)
                        )
                    )
                    vocabAdded++
                }
            }

            // Gộp thông minh cache bản dịch: giữ bản hiện có, bổ sung mục mới hoặc explanationJson còn thiếu.
            var cacheAdded = 0
            var cacheSkipped = 0
            cacheItems.forEach { item ->
                if (item.hashKey.isBlank() || item.sourceText.isBlank() || item.translatedText.isBlank()) {
                    cacheSkipped++
                    return@forEach
                }
                val existing = translationDao.getByHash(item.hashKey)
                when {
                    existing == null -> {
                        translationDao.upsert(
                            TranslationCacheEntity(
                                hashKey = item.hashKey,
                                sourceText = item.sourceText,
                                contextHash = item.contextHash,
                                translatedText = item.translatedText,
                                explanationJson = item.explanationJson,
                                provider = item.provider.ifBlank { "BACKUP" },
                                updatedAt = if (item.updatedAt > 0L) item.updatedAt else clock()
                            )
                        )
                        cacheAdded++
                    }
                    existing.explanationJson.isNullOrBlank() && !item.explanationJson.isNullOrBlank() -> {
                        translationDao.upsert(
                            existing.copy(
                                explanationJson = item.explanationJson,
                                updatedAt = maxOf(existing.updatedAt, item.updatedAt)
                            )
                        )
                        cacheAdded++
                    }
                    else -> cacheSkipped++
                }
            }

            var settingsRestored = false
            var apiKeyRestored = false
            if (restoreSettings && settingsBackup != null) {
                val manifestAllowsSecrets = manifest.includesSecrets || manifest.includesApiKey
                val backupHasAnySecret = !settingsBackup.geminiApiKey.isNullOrBlank() ||
                    settingsBackup.aiProviders.any { !it.apiKey.isNullOrBlank() } ||
                    settingsBackup.cloudDestinations.any {
                        !it.accessToken.isNullOrBlank() || !it.refreshToken.isNullOrBlank()
                    }
                val canRestoreSecrets = manifestAllowsSecrets && backupHasAnySecret
                apiKeyRestored = settingsApplier(settingsBackup, canRestoreSecrets)
                settingsRestored = true
            }

            RestoreSummary(
                sourceSchemaVersion = manifest.version,
                vocabAdded = vocabAdded,
                vocabSkipped = vocabSkipped,
                translationCacheAdded = cacheAdded,
                translationCacheSkipped = cacheSkipped,
                settingsRestored = settingsRestored,
                apiKeyRestored = apiKeyRestored,
                exportedAt = manifest.exportedAt,
                author = manifest.author
            )
        }
    }

    private fun writeZipEntry(zip: ZipOutputStream, name: String, content: String) {
        val entry = ZipEntry(name)
        zip.putNextEntry(entry)
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun readZipEntries(inputStream: InputStream): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val allowed = setOf(ENTRY_MANIFEST, ENTRY_VOCAB, ENTRY_TRANSLATION_CACHE, ENTRY_SETTINGS)
        var sawAnyEntry = false
        ZipInputStream(inputStream.buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                sawAnyEntry = true
                if (!entry.isDirectory && entry.name in allowed) {
                    result[entry.name] = readBoundedUtf8(zis, MAX_ENTRY_BYTES, entry.name)
                }
                zis.closeEntry()
            }
        }
        if (!sawAnyEntry) {
            error("File đã chọn không phải file nén .zip hợp lệ hoặc đang rỗng.")
        }
        return result
    }

    private fun readBoundedUtf8(input: InputStream, maxBytes: Int, entryName: String): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                error("File $entryName trong gói sao lưu vượt quá giới hạn dung lượng an toàn.")
            }
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private inline fun <reified T> parseJsonOrFail(raw: String, entryName: String): T {
        return runCatching { json.decodeFromString<T>(raw) }
            .getOrElse { err ->
                throw IllegalArgumentException(
                    "File sao lưu không hợp lệ hoặc bị hỏng (lỗi đọc $entryName: ${err.message ?: "JSON lỗi"})."
                )
            }
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
        const val DEFAULT_AUTHOR = "Nguyen Hoang Cuong"
        const val ENTRY_MANIFEST = "manifest.json"
        const val ENTRY_VOCAB = "vocab.json"
        const val ENTRY_TRANSLATION_CACHE = "translation_cache.json"
        const val ENTRY_SETTINGS = "settings.json"
        private const val MAX_ENTRY_BYTES = 20 * 1024 * 1024

        fun defaultJson(): Json = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
            encodeDefaults = true
        }

        fun buildBackupFileName(timestampMillis: Long = System.currentTimeMillis()): String {
            val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            return "SmartScanReader_Backup_${formatter.format(Date(timestampMillis))}.zip"
        }

        fun VocabEntity.toBackupItem(): VocabBackupItem = VocabBackupItem(
            id = id,
            word = word,
            meaning = meaning,
            ipa = ipa,
            contextSentence = contextSentence,
            documentId = documentId,
            createdAt = createdAt,
            reviewCount = reviewCount,
            nextReviewAt = nextReviewAt
        )

        fun TranslationCacheEntity.toBackupItem(): TranslationCacheBackupItem =
            TranslationCacheBackupItem(
                hashKey = hashKey,
                sourceText = sourceText,
                contextHash = contextHash,
                translatedText = translatedText,
                explanationJson = explanationJson,
                provider = provider,
                updatedAt = updatedAt
            )

        fun AppSettings.toBackup(
            includeSecrets: Boolean = false,
            secretDecryptor: (String) -> String = { it }
        ): SettingsBackup {
            val mappedProviders = aiProviders.map { cfg ->
                val exportedKey = if (includeSecrets && cfg.encryptedApiKey.isNotBlank()) {
                    secretDecryptor(cfg.encryptedApiKey).trim().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                AiProviderBackupItem(
                    id = cfg.id,
                    type = cfg.type.name,
                    displayName = cfg.displayName,
                    baseUrl = cfg.baseUrl,
                    selectedModel = cfg.selectedModel,
                    audioModel = cfg.audioModel,
                    enabled = cfg.enabled,
                    priority = cfg.priority,
                    customHeaders = cfg.customHeaders,
                    apiKey = exportedKey
                )
            }
            val mappedCloudDestinations = cloudAccounts.map { acc ->
                val exportedAccess = if (includeSecrets && acc.encryptedAccessToken.isNotBlank()) {
                    secretDecryptor(acc.encryptedAccessToken).trim().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                val exportedRefresh = if (includeSecrets && acc.encryptedRefreshToken.isNotBlank()) {
                    secretDecryptor(acc.encryptedRefreshToken).trim().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                CloudDestinationBackupItem(
                    provider = acc.provider.name,
                    clientId = acc.clientId,
                    accountLabel = acc.accountLabel,
                    defaultFolderId = acc.defaultFolderId,
                    defaultFolderName = acc.defaultFolderName,
                    enabled = if (includeSecrets) acc.enabled else false,
                    accessToken = exportedAccess,
                    refreshToken = exportedRefresh,
                    tokenExpiresAtMs = if (includeSecrets) acc.tokenExpiresAtMs else 0L
                )
            }

            return SettingsBackup(
                geminiApiKey = if (includeSecrets && geminiApiKey.isNotBlank()) geminiApiKey else null,
                geminiModel = geminiModel,
                defaultOcrMode = defaultOcrMode.name,
                defaultPageFilter = defaultPageFilter.name,
                themeMode = themeMode.name,
                readerTheme = readerTheme.name,
                ttsSpeed = ttsSpeed,
                ttsAccent = ttsAccent.name,
                preferredTtsEngine = preferredTtsEngine,
                voiceProviderMode = voiceProviderMode.name,
                aiVoiceModel = aiVoiceModel,
                aiVoiceEndpoint = aiVoiceEndpoint,
                readerFontSizeSp = readerFontSizeSp,
                autoNameAfterScan = autoNameAfterScan,
                autoOcrAfterImport = autoOcrAfterImport,
                autoCheckUpdates = autoCheckUpdates,
                appIconOption = appIconOption.name,
                autoEnhanceTextOnImport = autoEnhanceTextOnImport,
                namingStripAccents = namingStripAccents,
                namingPreferDocumentDate = namingPreferDocumentDate,
                namingUseAiWhenAvailable = namingUseAiWhenAvailable,
                pdfQualityPreset = pdfQualityPreset.name,
                promptSaveDestinationAfterScan = promptSaveDestinationAfterScan,
                safDefaultTreeUri = safDefaultTreeUri,
                safDefaultFolderLabel = safDefaultFolderLabel,
                aiProviders = mappedProviders,
                aiTaskRouting = AiTaskRoutingBackup(
                    defaultProviderId = aiTaskRouting.defaultProviderId,
                    visionProviderId = aiTaskRouting.visionProviderId,
                    textProviderId = aiTaskRouting.textProviderId,
                    audioProviderId = aiTaskRouting.audioProviderId,
                    autoFallbackEnabled = aiTaskRouting.autoFallbackEnabled
                ),
                cloudDestinations = mappedCloudDestinations,
                englishStudyAddonEnabled = englishStudyAddonEnabled
            )
        }

        suspend fun applySettingsBackup(
            dataStore: SettingsDataStore,
            backup: SettingsBackup,
            restoreSecrets: Boolean
        ): Boolean {
            val current = dataStore.getSettings()
            dataStore.setGeminiModel(backup.geminiModel)
            dataStore.setDefaultOcrMode(OcrMode.fromName(backup.defaultOcrMode))
            dataStore.setDefaultPageFilter(PageFilter.fromName(backup.defaultPageFilter))
            dataStore.setThemeMode(ThemeMode.fromName(backup.themeMode))
            dataStore.setReaderTheme(ReaderTheme.fromName(backup.readerTheme))
            dataStore.setTtsSpeed(backup.ttsSpeed)
            dataStore.setTtsAccent(TtsAccent.fromName(backup.ttsAccent))
            dataStore.setPreferredTtsEngine(backup.preferredTtsEngine)
            dataStore.setVoiceProviderMode(VoiceProviderMode.fromName(backup.voiceProviderMode))
            dataStore.setAiVoiceConfig(backup.aiVoiceModel, backup.aiVoiceEndpoint)
            dataStore.setReaderFontSizeSp(backup.readerFontSizeSp)
            dataStore.setAutoNameAfterScan(backup.autoNameAfterScan)
            dataStore.setAutoOcrAfterImport(backup.autoOcrAfterImport)
            dataStore.setAutoCheckUpdates(backup.autoCheckUpdates)

            // Schema v2 fields (with safe defaults when restoring a v1 backup)
            dataStore.setAppIconOption(AppIconOption.fromName(backup.appIconOption))
            dataStore.setAutoEnhanceTextOnImport(backup.autoEnhanceTextOnImport)
            dataStore.setNamingStripAccents(backup.namingStripAccents)
            dataStore.setNamingPreferDocumentDate(backup.namingPreferDocumentDate)
            dataStore.setNamingUseAiWhenAvailable(backup.namingUseAiWhenAvailable)
            dataStore.setPdfQualityPreset(PdfQualityPreset.fromName(backup.pdfQualityPreset))
            dataStore.setPromptSaveDestinationAfterScan(backup.promptSaveDestinationAfterScan)
            if (backup.safDefaultTreeUri.isNotBlank() || backup.safDefaultFolderLabel.isNotBlank()) {
                dataStore.setSafDefaultFolder(backup.safDefaultTreeUri, backup.safDefaultFolderLabel)
            }
            backup.englishStudyAddonEnabled?.let { enabled ->
                dataStore.setEnglishStudyAddonEnabled(enabled)
            }

            var restoredAnySecret = false

            if (backup.aiProviders.isNotEmpty()) {
                val existingById = current.aiProviders.associateBy { it.id }
                val merged = backup.aiProviders.mapIndexed { idx, item ->
                    val existing = existingById[item.id]
                    val incomingKey = item.apiKey?.trim().orEmpty()
                    val encryptedKey = when {
                        restoreSecrets && incomingKey.isNotEmpty() -> {
                            restoredAnySecret = true
                            dataStore.encryptApiKey(incomingKey)
                        }
                        else -> existing?.encryptedApiKey.orEmpty()
                    }
                    AiProviderConfig(
                        id = item.id.ifBlank { "restored-$idx" },
                        type = AiProviderType.fromName(item.type),
                        displayName = item.displayName,
                        baseUrl = item.baseUrl,
                        encryptedApiKey = encryptedKey,
                        selectedModel = item.selectedModel,
                        audioModel = item.audioModel,
                        enabled = item.enabled,
                        priority = item.priority,
                        customHeaders = item.customHeaders
                    )
                }.toMutableList()
                // Giữ lại các provider cục bộ chưa có trong bản backup (gộp thông minh)
                val restoredIds = merged.map { it.id }.toSet()
                current.aiProviders
                    .filterNot { it.id in restoredIds }
                    .forEach { merged.add(it) }
                dataStore.setAiProviders(merged.sortedBy { it.priority })
            }

            backup.aiTaskRouting?.let { routing ->
                dataStore.setAiTaskRouting(
                    AiTaskRouting(
                        defaultProviderId = routing.defaultProviderId,
                        visionProviderId = routing.visionProviderId,
                        textProviderId = routing.textProviderId,
                        audioProviderId = routing.audioProviderId,
                        autoFallbackEnabled = routing.autoFallbackEnabled
                    )
                )
            }

            if (backup.cloudDestinations.isNotEmpty()) {
                val existingByProvider = current.cloudAccounts.associateBy { it.provider }.toMutableMap()
                backup.cloudDestinations.forEach { item ->
                    val provider = CloudProviderType.fromId(item.provider) ?: return@forEach
                    val existing = existingByProvider[provider] ?: CloudAccountConfig(provider = provider)
                    val incomingAccess = item.accessToken?.trim().orEmpty()
                    val incomingRefresh = item.refreshToken?.trim().orEmpty()
                    val useIncomingTokens = restoreSecrets && (incomingAccess.isNotEmpty() || incomingRefresh.isNotEmpty())
                    if (useIncomingTokens) restoredAnySecret = true

                    existingByProvider[provider] = existing.copy(
                        clientId = item.clientId.ifBlank { existing.clientId },
                        accountLabel = if (useIncomingTokens) {
                            item.accountLabel.ifBlank { existing.accountLabel }
                        } else {
                            existing.accountLabel.ifBlank { item.accountLabel }
                        },
                        defaultFolderId = item.defaultFolderId.ifBlank { existing.defaultFolderId },
                        defaultFolderName = item.defaultFolderName.ifBlank { existing.defaultFolderName },
                        encryptedAccessToken = if (useIncomingTokens && incomingAccess.isNotEmpty()) {
                            dataStore.encryptApiKey(incomingAccess)
                        } else {
                            existing.encryptedAccessToken
                        },
                        encryptedRefreshToken = if (useIncomingTokens && incomingRefresh.isNotEmpty()) {
                            dataStore.encryptApiKey(incomingRefresh)
                        } else {
                            existing.encryptedRefreshToken
                        },
                        tokenExpiresAtMs = if (useIncomingTokens) item.tokenExpiresAtMs else existing.tokenExpiresAtMs,
                        enabled = if (useIncomingTokens) item.enabled else existing.enabled
                    )
                }
                dataStore.setCloudAccounts(existingByProvider.values.toList())
            }

            val legacyKey = backup.geminiApiKey?.trim().orEmpty()
            if (restoreSecrets && legacyKey.isNotEmpty()) {
                dataStore.setGeminiApiKey(legacyKey)
                restoredAnySecret = true
            }
            return restoredAnySecret
        }
    }
}
