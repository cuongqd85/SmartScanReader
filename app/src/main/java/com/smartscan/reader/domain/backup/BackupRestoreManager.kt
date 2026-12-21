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
import com.smartscan.reader.domain.scanner.PageFilter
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
    val appVersionName: String = "",
    val appVersionCode: Int = 0,
    val exportedAt: Long = 0L,
    val includesApiKey: Boolean = false,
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
    val autoCheckUpdates: Boolean = true
)

data class BackupSummary(
    val vocabCount: Int,
    val translationCacheCount: Int,
    val includesApiKey: Boolean,
    val exportedAt: Long
)

data class RestoreSummary(
    val vocabAdded: Int,
    val vocabSkipped: Int,
    val translationCacheAdded: Int,
    val translationCacheSkipped: Int,
    val settingsRestored: Boolean,
    val apiKeyRestored: Boolean,
    val exportedAt: Long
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
            parts += if (apiKeyRestored) "cài đặt (kèm API Key)" else "cài đặt"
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
            val effectiveIncludeApiKey = includeApiKey && currentSettings.geminiApiKey.isNotBlank()
            val settingsBackup = currentSettings.toBackup(includeApiKey = effectiveIncludeApiKey)

            val manifest = BackupManifest(
                version = CURRENT_SCHEMA_VERSION,
                appVersionName = appVersionName,
                appVersionCode = appVersionCode,
                exportedAt = now,
                includesApiKey = effectiveIncludeApiKey,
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
                vocabCount = vocabItems.size,
                translationCacheCount = cacheItems.size,
                includesApiKey = effectiveIncludeApiKey,
                exportedAt = now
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
                val canRestoreKey = manifest.includesApiKey && !settingsBackup.geminiApiKey.isNullOrBlank()
                apiKeyRestored = settingsApplier(settingsBackup, canRestoreKey)
                settingsRestored = true
            }

            RestoreSummary(
                vocabAdded = vocabAdded,
                vocabSkipped = vocabSkipped,
                translationCacheAdded = cacheAdded,
                translationCacheSkipped = cacheSkipped,
                settingsRestored = settingsRestored,
                apiKeyRestored = apiKeyRestored,
                exportedAt = manifest.exportedAt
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
        const val CURRENT_SCHEMA_VERSION = 1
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

        fun AppSettings.toBackup(includeApiKey: Boolean): SettingsBackup = SettingsBackup(
            geminiApiKey = if (includeApiKey && geminiApiKey.isNotBlank()) geminiApiKey else null,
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
            autoCheckUpdates = autoCheckUpdates
        )

        suspend fun applySettingsBackup(
            dataStore: SettingsDataStore,
            backup: SettingsBackup,
            restoreApiKey: Boolean
        ): Boolean {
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
            val key = backup.geminiApiKey?.trim().orEmpty()
            return if (restoreApiKey && key.isNotEmpty()) {
                dataStore.setGeminiApiKey(key)
                true
            } else {
                false
            }
        }
    }
}
