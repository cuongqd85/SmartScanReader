package com.smartscan.reader.domain.backup

import androidx.room.withTransaction
import com.smartscan.reader.BuildConfig
import com.smartscan.reader.data.local.AppDatabase
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.ReaderTheme
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.ThemeMode
import com.smartscan.reader.data.local.dao.TranslationDao
import com.smartscan.reader.data.local.dao.VocabDao
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.local.entity.TranslationCacheEntity
import com.smartscan.reader.data.local.entity.VocabEntity
import com.smartscan.reader.domain.ai.AiProviderConfig
import com.smartscan.reader.domain.ai.AiProviderType
import com.smartscan.reader.domain.ai.AiTaskRouting
import com.smartscan.reader.domain.ai.InvalidPasswordException
import com.smartscan.reader.domain.ai.PasswordRequiredException
import com.smartscan.reader.domain.branding.AppIconOption
import com.smartscan.reader.domain.cloud.CloudAccountConfig
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.scanner.PageAnnotation
import com.smartscan.reader.domain.scanner.PageAnnotationsCodec
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import com.smartscan.reader.domain.tts.TtsAccent
import com.smartscan.reader.domain.tts.VoiceProviderMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class BackupManifest(
    val version: Int = BackupRestoreManager.CURRENT_SCHEMA_VERSION,
    val author: String = BackupRestoreManager.DEFAULT_AUTHOR,
    val appVersionName: String = "",
    val appVersionCode: Int = 0,
    val exportedAt: Long = 0L,
    val includesApiKey: Boolean = false,
    val includesSecrets: Boolean = false,
    val secretsEncrypted: Boolean = false,
    val includesAiProviders: Boolean = false,
    val includesCloudDestinations: Boolean = false,
    val includesLibrary: Boolean = false,
    val vocabCount: Int = 0,
    val translationCacheCount: Int = 0,
    val documentCount: Int = 0,
    val pageCount: Int = 0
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
    val nextReviewAt: Long = 0L,
    val easeFactor: Float = VocabEntity.DEFAULT_EASE_FACTOR,
    val intervalDays: Int = 0,
    val lapses: Int = 0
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
    /** Mặc định null — chỉ xuất API Key dạng plaintext khi không đặt mật khẩu mã hóa. */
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
    val serverUrl: String = "",
    val username: String = "",
    val enabled: Boolean = false,
    /** Mặc định null — chỉ xuất OAuth Token / mật khẩu WebDAV dạng plaintext khi không đặt mật khẩu mã hóa. */
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val password: String? = null,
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
    val englishStudyAddonEnabled: Boolean? = null,
    val appLockTimeoutSeconds: Int = SettingsDataStore.DEFAULT_APP_LOCK_TIMEOUT_SECONDS
)

@Serializable
data class CloudTokenSecretPair(
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val password: String? = null,
    val tokenExpiresAtMs: Long = 0L,
    val enabled: Boolean = false
)

@Serializable
data class SecretsBackupPayload(
    val geminiApiKey: String? = null,
    val aiProviderApiKeys: Map<String, String> = emptyMap(),
    val cloudTokens: Map<String, CloudTokenSecretPair> = emptyMap()
)

@Serializable
data class EncryptedSecretsEnvelope(
    val version: Int = 1,
    val kdf: String = BackupRestoreManager.KDF_ALGORITHM,
    val iterations: Int = BackupRestoreManager.PBKDF2_ITERATIONS,
    val cipher: String = BackupRestoreManager.CIPHER_ALGORITHM,
    val saltBase64: String,
    val ivBase64: String,
    val ciphertextBase64: String
)

@Serializable
data class DocumentBackupItem(
    val id: String,
    val title: String,
    val pdfEntryName: String = "",
    val coverImageEntryName: String = "",
    val pageCount: Int = 0,
    val sourceType: String = "SCAN",
    val folderName: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val docCategory: String = "",
    val aiSummary: String = "",
    val cloudSyncStatus: String = "LOCAL_ONLY",
    val cloudRemotePath: String = ""
)

@Serializable
data class PageBackupItem(
    val id: String,
    val documentId: String,
    val pageIndex: Int,
    val imageEntryName: String = "",
    val originalImageEntryName: String = "",
    val ocrStatus: String = "NONE",
    val ocrSource: String = "NONE",
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    val filterType: String = "ORIGINAL",
    val rotationDegrees: Int = 0,
    val qualityScore: Int = -1,
    val qualityIssues: String = "",
    val annotationsJson: String = "",
    val adjustmentsJson: String = "",
    val annotationAssetEntries: Map<String, String> = emptyMap()
)

@Serializable
data class ParagraphBackupItem(
    val id: String,
    val pageId: String,
    val orderIndex: Int,
    val text: String,
    val translatedText: String? = null,
    val bboxLeft: Float = 0f,
    val bboxTop: Float = 0f,
    val bboxRight: Float = 0f,
    val bboxBottom: Float = 0f,
    val linesJson: String = ""
)

@Serializable
data class SentenceBackupItem(
    val id: String,
    val paragraphId: String,
    val orderIndex: Int,
    val text: String,
    val translatedText: String? = null,
    val explanationJson: String? = null
)

@Serializable
data class LibraryBackupBundle(
    val documents: List<DocumentBackupItem> = emptyList(),
    val pages: List<PageBackupItem> = emptyList(),
    val paragraphs: List<ParagraphBackupItem> = emptyList(),
    val sentences: List<SentenceBackupItem> = emptyList()
)

interface LibraryBackupPort {
    val documentsRootDir: File
    suspend fun getAllDocuments(): List<DocumentEntity>
    suspend fun getPagesForDocument(documentId: String): List<PageEntity>
    suspend fun getParagraphsForPage(pageId: String): List<ParagraphEntity>
    suspend fun getSentencesForPage(pageId: String): List<SentenceEntity>
    suspend fun documentExists(documentId: String): Boolean
    suspend fun insertRestoredDocument(
        document: DocumentEntity,
        pages: List<PageEntity>,
        paragraphs: List<ParagraphEntity>,
        sentences: List<SentenceEntity>
    )
}

class RoomLibraryBackupPort(
    private val database: AppDatabase,
    override val documentsRootDir: File
) : LibraryBackupPort {
    override suspend fun getAllDocuments(): List<DocumentEntity> =
        database.documentDao().getAllDocuments()

    override suspend fun getPagesForDocument(documentId: String): List<PageEntity> =
        database.documentDao().getPagesByDocument(documentId)

    override suspend fun getParagraphsForPage(pageId: String): List<ParagraphEntity> =
        database.ocrDao().getParagraphsForPage(pageId)

    override suspend fun getSentencesForPage(pageId: String): List<SentenceEntity> =
        database.ocrDao().getSentencesForPage(pageId)

    override suspend fun documentExists(documentId: String): Boolean =
        database.documentDao().getDocumentById(documentId) != null

    override suspend fun insertRestoredDocument(
        document: DocumentEntity,
        pages: List<PageEntity>,
        paragraphs: List<ParagraphEntity>,
        sentences: List<SentenceEntity>
    ) {
        database.withTransaction {
            database.documentDao().upsertDocument(document)
            if (pages.isNotEmpty()) database.documentDao().upsertPages(pages)
            if (paragraphs.isNotEmpty()) database.ocrDao().upsertParagraphsWithFts(paragraphs)
            if (sentences.isNotEmpty()) database.ocrDao().upsertSentences(sentences)
        }
    }
}

data class BackupInspection(
    val schemaVersion: Int,
    val author: String,
    val includesSecrets: Boolean,
    val secretsEncrypted: Boolean,
    val includesLibrary: Boolean,
    val vocabCount: Int,
    val translationCacheCount: Int,
    val documentCount: Int,
    val pageCount: Int,
    val exportedAt: Long
)

data class BackupSummary(
    val schemaVersion: Int,
    val vocabCount: Int,
    val translationCacheCount: Int,
    val aiProviderCount: Int,
    val cloudDestinationCount: Int,
    val includesApiKey: Boolean,
    val secretsEncrypted: Boolean = false,
    val includesLibrary: Boolean = false,
    val documentCount: Int = 0,
    val pageCount: Int = 0,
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
    val documentsAdded: Int = 0,
    val documentsSkipped: Int = 0,
    val pagesAdded: Int = 0,
    val warnings: List<String> = emptyList(),
    val exportedAt: Long,
    val author: String = ""
) {
    fun toDisplayMessage(): String {
        val parts = mutableListOf<String>()
        if (documentsAdded > 0 || documentsSkipped > 0) {
            parts += if (documentsSkipped > 0) {
                "$documentsAdded tài liệu mới ($pagesAdded trang, giữ nguyên $documentsSkipped tài liệu hiện có)"
            } else {
                "$documentsAdded tài liệu mới ($pagesAdded trang)"
            }
        }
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
        val base = "Đã khôi phục: ${parts.joinToString(", ")}."
        return if (warnings.isEmpty()) base else "$base Lưu ý: ${warnings.joinToString(" ")}"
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
    private val json: Json = defaultJson(),
    private val libraryBackupPort: LibraryBackupPort? = null,
    private val settingsWarningsApplier: (suspend (SettingsBackup, Boolean) -> Pair<Boolean, List<String>>)? = null
) {
    suspend fun inspectBackupStream(inputStream: InputStream): Result<BackupInspection> = withContext(Dispatchers.IO) {
        try {
            var manifestRaw: String? = null
            var hasEncryptedSecretsEntry = false
            var sawAnyEntry = false
            ZipInputStream(inputStream.buffered()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    sawAnyEntry = true
                    if (!entry.isDirectory) {
                        when (entry.name) {
                            ENTRY_MANIFEST -> manifestRaw = readBoundedUtf8(zis, MAX_ENTRY_BYTES, ENTRY_MANIFEST)
                            ENTRY_SECRETS_ENCRYPTED -> hasEncryptedSecretsEntry = true
                        }
                    }
                    zis.closeEntry()
                }
            }
            if (!sawAnyEntry) error("File đã chọn không phải file nén .zip hợp lệ hoặc đang rỗng.")
            val raw = manifestRaw ?: error("File sao lưu không hợp lệ: thiếu manifest.json.")
            val manifest = parseJsonOrFail<BackupManifest>(raw, ENTRY_MANIFEST)
            require(manifest.version in 1..CURRENT_SCHEMA_VERSION) {
                "Phiên bản file sao lưu (${manifest.version}) chưa được ứng dụng hỗ trợ."
            }
            Result.success(
                BackupInspection(
                    schemaVersion = manifest.version,
                    author = manifest.author,
                    includesSecrets = manifest.includesSecrets || manifest.includesApiKey || hasEncryptedSecretsEntry,
                    secretsEncrypted = manifest.secretsEncrypted || hasEncryptedSecretsEntry,
                    includesLibrary = manifest.includesLibrary,
                    vocabCount = manifest.vocabCount,
                    translationCacheCount = manifest.translationCacheCount,
                    documentCount = manifest.documentCount,
                    pageCount = manifest.pageCount,
                    exportedAt = manifest.exportedAt
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    suspend fun exportToStream(
        outputStream: OutputStream,
        includeApiKey: Boolean = false,
        secretsPassword: String? = null,
        includeLibrary: Boolean = false
    ): Result<BackupSummary> = withContext(Dispatchers.IO) {
        try {
            val now = clock()
            val vocabItems = vocabDao.getAll().map { it.toBackupItem() }
            val cacheItems = translationDao.getAll().map { it.toBackupItem() }
            val currentSettings = settingsProvider()

            val fullSettingsBackup = currentSettings.toBackup(
                includeSecrets = includeApiKey,
                secretDecryptor = secretDecryptor
            )
            val hasExportedSecret = includeApiKey && hasAnyPlainSecret(fullSettingsBackup)
            val cleanPassword = secretsPassword?.takeIf { it.isNotEmpty() }
            val shouldEncryptSecrets = hasExportedSecret && cleanPassword != null

            val settingsForJson = if (shouldEncryptSecrets) {
                stripSecretsFromSettings(fullSettingsBackup)
            } else {
                fullSettingsBackup
            }
            val encryptedSecretsJson = if (shouldEncryptSecrets) {
                encryptSecretsPayload(extractSecretsPayload(fullSettingsBackup), cleanPassword)
            } else {
                null
            }

            // Chuẩn bị dữ liệu thư viện đầy đủ nếu được bật
            val port = if (includeLibrary) libraryBackupPort else null
            val libraryBundle: LibraryBackupBundle?
            val filesToWrite = linkedMapOf<String, File>()
            var totalLibraryBytes = 0L

            if (port != null) {
                val docsOut = mutableListOf<DocumentBackupItem>()
                val pagesOut = mutableListOf<PageBackupItem>()
                val paragraphsOut = mutableListOf<ParagraphBackupItem>()
                val sentencesOut = mutableListOf<SentenceBackupItem>()
                val seenPaths = mutableMapOf<String, String>()

                fun registerFile(file: File, entryName: String): String {
                    if (!file.exists() || !file.isFile) return ""
                    val canonical = file.canonicalPath
                    seenPaths[canonical]?.let { return it }
                    val size = file.length()
                    require(size <= MAX_LIBRARY_ENTRY_BYTES) {
                        "Tệp \"${file.name}\" vượt giới hạn ${MAX_LIBRARY_ENTRY_BYTES / (1024 * 1024)} MB khi sao lưu."
                    }
                    totalLibraryBytes += size
                    require(totalLibraryBytes <= MAX_TOTAL_LIBRARY_BYTES) {
                        "Tổng dung lượng thư viện vượt giới hạn an toàn (${MAX_TOTAL_LIBRARY_BYTES / (1024 * 1024)} MB)."
                    }
                    require(filesToWrite.size < MAX_LIBRARY_FILES) {
                        "Số lượng tệp trong thư viện vượt giới hạn an toàn ($MAX_LIBRARY_FILES)."
                    }
                    filesToWrite[entryName] = file
                    seenPaths[canonical] = entryName
                    return entryName
                }

                val docs = port.getAllDocuments()
                docs.forEach { doc ->
                    val safeDocId = sanitizeEntrySegment(doc.id)
                    val pdfEntry = doc.pdfPath.takeIf { it.isNotBlank() }?.let { path ->
                        val pdfFile = File(path)
                        if (pdfFile.exists()) registerFile(pdfFile, "library/$safeDocId/document.pdf") else ""
                    }.orEmpty()

                    val docPages = port.getPagesForDocument(doc.id).sortedBy { it.pageIndex }
                    var coverEntry = ""
                    docPages.forEach { page ->
                        val origFile = page.originalImagePath.takeIf { it.isNotBlank() }?.let { File(it) }
                        val origEntry = if (origFile != null && origFile.exists()) {
                            val name = sanitizeEntrySegment(origFile.name)
                            registerFile(origFile, "library/$safeDocId/pages/originals/$name")
                        } else {
                            ""
                        }
                        val dispFile = page.imagePath.takeIf { it.isNotBlank() }?.let { File(it) }
                        val dispEntry = if (dispFile != null && dispFile.exists()) {
                            val name = sanitizeEntrySegment(dispFile.name)
                            registerFile(dispFile, "library/$safeDocId/pages/$name")
                        } else {
                            origEntry
                        }
                        if (doc.coverImagePath.isNotBlank() && page.imagePath == doc.coverImagePath) {
                            coverEntry = dispEntry
                        }
                        val annAssets = linkedMapOf<String, String>()
                        if (page.annotationsJson.isNotBlank()) {
                            PageAnnotationsCodec.decodeAnnotations(page.annotationsJson)
                                .filterIsInstance<PageAnnotation.ImageStamp>()
                                .forEach { stamp ->
                                    val stampFile = File(stamp.imagePath)
                                    if (stampFile.exists() && stampFile.isFile) {
                                        val safeStampName = sanitizeEntrySegment(
                                            "${stamp.id}_${stampFile.name}"
                                        )
                                        val entry = registerFile(
                                            stampFile,
                                            "library/$safeDocId/pages/annotations/$safeStampName"
                                        )
                                        if (entry.isNotBlank()) {
                                            annAssets[stamp.id] = entry
                                        }
                                    }
                                }
                        }
                        pagesOut += PageBackupItem(
                            id = page.id,
                            documentId = page.documentId,
                            pageIndex = page.pageIndex,
                            imageEntryName = dispEntry,
                            originalImageEntryName = origEntry,
                            ocrStatus = page.ocrStatus,
                            ocrSource = page.ocrSource,
                            imageWidth = page.imageWidth,
                            imageHeight = page.imageHeight,
                            filterType = page.filterType,
                            rotationDegrees = page.rotationDegrees,
                            qualityScore = page.qualityScore,
                            qualityIssues = page.qualityIssues,
                            annotationsJson = page.annotationsJson,
                            adjustmentsJson = page.adjustmentsJson,
                            annotationAssetEntries = annAssets
                        )
                        port.getParagraphsForPage(page.id).forEach { para ->
                            paragraphsOut += ParagraphBackupItem(
                                id = para.id,
                                pageId = para.pageId,
                                orderIndex = para.orderIndex,
                                text = para.text,
                                translatedText = para.translatedText,
                                bboxLeft = para.bboxLeft,
                                bboxTop = para.bboxTop,
                                bboxRight = para.bboxRight,
                                bboxBottom = para.bboxBottom,
                                linesJson = para.linesJson
                            )
                        }
                        port.getSentencesForPage(page.id).forEach { sent ->
                            sentencesOut += SentenceBackupItem(
                                id = sent.id,
                                paragraphId = sent.paragraphId,
                                orderIndex = sent.orderIndex,
                                text = sent.text,
                                translatedText = sent.translatedText,
                                explanationJson = sent.explanationJson
                            )
                        }
                    }

                    if (coverEntry.isBlank() && doc.coverImagePath.isNotBlank()) {
                        val coverFile = File(doc.coverImagePath)
                        if (coverFile.exists()) {
                            coverEntry = registerFile(
                                coverFile,
                                "library/$safeDocId/pages/${sanitizeEntrySegment(coverFile.name)}"
                            )
                        }
                    }

                    docsOut += DocumentBackupItem(
                        id = doc.id,
                        title = doc.title,
                        pdfEntryName = pdfEntry,
                        coverImageEntryName = coverEntry,
                        pageCount = docPages.size.takeIf { it > 0 } ?: doc.pageCount,
                        sourceType = doc.sourceType,
                        folderName = doc.folderName,
                        createdAt = doc.createdAt,
                        updatedAt = doc.updatedAt,
                        docCategory = doc.docCategory,
                        aiSummary = doc.aiSummary,
                        cloudSyncStatus = doc.cloudSyncStatus,
                        cloudRemotePath = doc.cloudRemotePath
                    )
                }

                libraryBundle = LibraryBackupBundle(
                    documents = docsOut,
                    pages = pagesOut,
                    paragraphs = paragraphsOut,
                    sentences = sentencesOut
                )
            } else {
                libraryBundle = null
            }

            val manifest = BackupManifest(
                version = CURRENT_SCHEMA_VERSION,
                author = DEFAULT_AUTHOR,
                appVersionName = appVersionName,
                appVersionCode = appVersionCode,
                exportedAt = now,
                includesApiKey = hasExportedSecret,
                includesSecrets = hasExportedSecret,
                secretsEncrypted = shouldEncryptSecrets,
                includesAiProviders = settingsForJson.aiProviders.isNotEmpty(),
                includesCloudDestinations = settingsForJson.cloudDestinations.isNotEmpty() ||
                    settingsForJson.safDefaultTreeUri.isNotBlank(),
                includesLibrary = libraryBundle != null,
                vocabCount = vocabItems.size,
                translationCacheCount = cacheItems.size,
                documentCount = libraryBundle?.documents?.size ?: 0,
                pageCount = libraryBundle?.pages?.size ?: 0
            )

            ZipOutputStream(outputStream.buffered()).use { zip ->
                writeZipEntry(zip, ENTRY_MANIFEST, json.encodeToString(manifest))
                writeZipEntry(zip, ENTRY_VOCAB, json.encodeToString(vocabItems))
                writeZipEntry(zip, ENTRY_TRANSLATION_CACHE, json.encodeToString(cacheItems))
                writeZipEntry(zip, ENTRY_SETTINGS, json.encodeToString(settingsForJson))
                if (encryptedSecretsJson != null) {
                    writeZipEntry(zip, ENTRY_SECRETS_ENCRYPTED, encryptedSecretsJson)
                }
                if (libraryBundle != null) {
                    writeZipEntry(zip, ENTRY_LIBRARY, json.encodeToString(libraryBundle))
                    filesToWrite.forEach { (entryName, file) ->
                        writeZipBinaryFile(zip, entryName, file)
                    }
                }
                zip.finish()
            }

            Result.success(
                BackupSummary(
                    schemaVersion = CURRENT_SCHEMA_VERSION,
                    vocabCount = vocabItems.size,
                    translationCacheCount = cacheItems.size,
                    aiProviderCount = settingsForJson.aiProviders.size,
                    cloudDestinationCount = settingsForJson.cloudDestinations.size,
                    includesApiKey = hasExportedSecret,
                    secretsEncrypted = shouldEncryptSecrets,
                    includesLibrary = libraryBundle != null,
                    documentCount = libraryBundle?.documents?.size ?: 0,
                    pageCount = libraryBundle?.pages?.size ?: 0,
                    exportedAt = now,
                    author = DEFAULT_AUTHOR
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    suspend fun restoreFromStream(
        inputStream: InputStream,
        restoreSettings: Boolean = true,
        secretsPassword: String? = null,
        restoreSecrets: Boolean = true
    ): Result<RestoreSummary> = withContext(Dispatchers.IO) {
        val stagingRoot = libraryBackupPort?.let { port ->
            val parent = port.documentsRootDir.parentFile ?: port.documentsRootDir
            File(parent, "restore_staging_${UUID.randomUUID()}")
        }
        try {
            val entries = readZipEntries(inputStream, stagingRoot)
            val manifestRaw = entries.jsonEntries[ENTRY_MANIFEST]
                ?: error("File sao lưu không hợp lệ: thiếu manifest.json.")

            val manifest = parseJsonOrFail<BackupManifest>(manifestRaw, ENTRY_MANIFEST)
            require(manifest.version in 1..CURRENT_SCHEMA_VERSION) {
                "Phiên bản file sao lưu (${manifest.version}) chưa được ứng dụng hỗ trợ."
            }

            val vocabItems = entries.jsonEntries[ENTRY_VOCAB]?.let {
                parseJsonOrFail<List<VocabBackupItem>>(it, ENTRY_VOCAB)
            }.orEmpty()

            val cacheItems = entries.jsonEntries[ENTRY_TRANSLATION_CACHE]?.let {
                parseJsonOrFail<List<TranslationCacheBackupItem>>(it, ENTRY_TRANSLATION_CACHE)
            }.orEmpty()

            var settingsBackup = entries.jsonEntries[ENTRY_SETTINGS]?.let {
                parseJsonOrFail<SettingsBackup>(it, ENTRY_SETTINGS)
            }

            val encryptedSecretsRaw = entries.jsonEntries[ENTRY_SECRETS_ENCRYPTED]
            val hasEncryptedSecrets = manifest.secretsEncrypted || !encryptedSecretsRaw.isNullOrBlank()
            var decryptedSecretsApplied = false

            // Giải mã khối secrets trước khi ghi bất kỳ dữ liệu nào vào DB (fail-fast khi sai mật khẩu).
            if (restoreSettings && restoreSecrets && hasEncryptedSecrets) {
                val encRaw = encryptedSecretsRaw
                    ?: error("File sao lưu báo có mã hóa secrets nhưng thiếu $ENTRY_SECRETS_ENCRYPTED.")
                if (secretsPassword.isNullOrEmpty()) {
                    throw PasswordRequiredException(
                        "File sao lưu này có mã hóa API Key/OAuth Token. Vui lòng nhập mật khẩu để khôi phục."
                    )
                }
                val secretsPayload = decryptSecretsPayload(encRaw, secretsPassword)
                if (settingsBackup != null) {
                    settingsBackup = mergeSecretsIntoSettings(settingsBackup, secretsPayload)
                    decryptedSecretsApplied = true
                }
            }

            val libraryBundle = entries.jsonEntries[ENTRY_LIBRARY]?.let {
                parseJsonOrFail<LibraryBackupBundle>(it, ENTRY_LIBRARY)
            }

            // 1. Khôi phục thư viện trước (gộp thông minh: không ghi đè tài liệu hiện có)
            //    để kiểm tra FK documentId cho sổ tay từ vựng có thể nhận cả tài liệu vừa khôi phục.
            var documentsAdded = 0
            var documentsSkipped = 0
            var pagesAdded = 0
            val restoredDocIds = mutableSetOf<String>()
            val warnings = mutableListOf<String>()
            val port = libraryBackupPort

            if (libraryBundle != null && port != null) {
                val pagesByDoc = libraryBundle.pages.groupBy { it.documentId }
                val paragraphsByPage = libraryBundle.paragraphs.groupBy { it.pageId }
                val sentencesByParagraph = libraryBundle.sentences.groupBy { it.paragraphId }

                libraryBundle.documents.forEach { docItem ->
                    if (docItem.id.isBlank()) {
                        documentsSkipped++
                        return@forEach
                    }
                    if (port.documentExists(docItem.id)) {
                        documentsSkipped++
                        return@forEach
                    }

                    val docDir = File(port.documentsRootDir, sanitizeEntrySegment(docItem.id))
                    val targetPdf = File(docDir, "document.pdf")
                    try {
                        val docPages = pagesByDoc[docItem.id].orEmpty().sortedBy { it.pageIndex }
                        val mappedPaths = mutableMapOf<String, String>()

                        fun materializeEntry(entryName: String): String {
                            if (entryName.isBlank()) return ""
                            mappedPaths[entryName]?.let { return it }
                            val staged = entries.stagedFiles[entryName] ?: return ""
                            if (!staged.exists()) return ""
                            val relAfterPrefix = entryName.removePrefix("library/").substringAfter('/', missingDelimiterValue = "")
                            if (relAfterPrefix.isBlank()) return ""
                            val dst = File(docDir, relAfterPrefix)
                            dst.parentFile?.mkdirs()
                            val canonicalDst = dst.canonicalPath
                            val canonicalDocDir = docDir.canonicalPath
                            require(canonicalDst.startsWith(canonicalDocDir + File.separator)) {
                                "Đường dẫn tệp khôi phục không an toàn: $entryName"
                            }
                            if (!staged.renameTo(dst)) {
                                staged.copyTo(dst, overwrite = true)
                                staged.delete()
                            }
                            mappedPaths[entryName] = dst.absolutePath
                            return dst.absolutePath
                        }

                        val pdfPath = if (docItem.pdfEntryName.isNotBlank()) {
                            materializeEntry(docItem.pdfEntryName).ifBlank { targetPdf.absolutePath }
                        } else {
                            targetPdf.absolutePath
                        }

                        val pageEntities = mutableListOf<PageEntity>()
                        val paragraphEntities = mutableListOf<ParagraphEntity>()
                        val sentenceEntities = mutableListOf<SentenceEntity>()
                        var coverPath = materializeEntry(docItem.coverImageEntryName)

                        docPages.forEach { pageItem ->
                            val origPath = materializeEntry(pageItem.originalImageEntryName)
                            val dispPath = materializeEntry(pageItem.imageEntryName).ifBlank { origPath }
                            if (coverPath.isBlank()) coverPath = dispPath

                            val restoredAnnotationsJson = if (
                                pageItem.annotationsJson.isNotBlank() &&
                                pageItem.annotationAssetEntries.isNotEmpty()
                            ) {
                                val materializedAssets = pageItem.annotationAssetEntries.mapNotNull { (annId, entryName) ->
                                    val path = materializeEntry(entryName)
                                    if (path.isNotBlank()) annId to path else null
                                }.toMap()
                                if (materializedAssets.isNotEmpty()) {
                                    val remapped = PageAnnotationsCodec.decodeAnnotations(pageItem.annotationsJson).map { ann ->
                                        if (ann is PageAnnotation.ImageStamp) {
                                            val newPath = materializedAssets[ann.id]
                                            if (!newPath.isNullOrBlank()) ann.copy(imagePath = newPath) else ann
                                        } else {
                                            ann
                                        }
                                    }
                                    PageAnnotationsCodec.encodeAnnotations(remapped)
                                } else {
                                    pageItem.annotationsJson
                                }
                            } else {
                                pageItem.annotationsJson
                            }

                            pageEntities += PageEntity(
                                id = pageItem.id,
                                documentId = docItem.id,
                                pageIndex = pageItem.pageIndex,
                                imagePath = dispPath,
                                ocrStatus = pageItem.ocrStatus,
                                ocrSource = pageItem.ocrSource,
                                imageWidth = pageItem.imageWidth,
                                imageHeight = pageItem.imageHeight,
                                originalImagePath = origPath.ifBlank { dispPath },
                                filterType = pageItem.filterType,
                                rotationDegrees = pageItem.rotationDegrees,
                                qualityScore = pageItem.qualityScore,
                                qualityIssues = pageItem.qualityIssues,
                                annotationsJson = restoredAnnotationsJson,
                                adjustmentsJson = pageItem.adjustmentsJson
                            )
                            paragraphsByPage[pageItem.id].orEmpty().sortedBy { it.orderIndex }.forEach { paraItem ->
                                paragraphEntities += ParagraphEntity(
                                    id = paraItem.id,
                                    pageId = paraItem.pageId,
                                    orderIndex = paraItem.orderIndex,
                                    text = paraItem.text,
                                    translatedText = paraItem.translatedText,
                                    bboxLeft = paraItem.bboxLeft,
                                    bboxTop = paraItem.bboxTop,
                                    bboxRight = paraItem.bboxRight,
                                    bboxBottom = paraItem.bboxBottom,
                                    linesJson = paraItem.linesJson
                                )
                                sentencesByParagraph[paraItem.id].orEmpty().sortedBy { it.orderIndex }.forEach { sentItem ->
                                    sentenceEntities += SentenceEntity(
                                        id = sentItem.id,
                                        paragraphId = sentItem.paragraphId,
                                        orderIndex = sentItem.orderIndex,
                                        text = sentItem.text,
                                        translatedText = sentItem.translatedText,
                                        explanationJson = sentItem.explanationJson
                                    )
                                }
                            }
                        }

                        val docEntity = DocumentEntity(
                            id = docItem.id,
                            title = docItem.title.trim().ifEmpty { "Tài liệu khôi phục" },
                            pdfPath = pdfPath,
                            coverImagePath = coverPath,
                            pageCount = pageEntities.size.takeIf { it > 0 } ?: docItem.pageCount,
                            sourceType = docItem.sourceType,
                            folderName = docItem.folderName,
                            createdAt = if (docItem.createdAt > 0L) docItem.createdAt else clock(),
                            updatedAt = if (docItem.updatedAt > 0L) docItem.updatedAt else clock(),
                            docCategory = docItem.docCategory,
                            aiSummary = docItem.aiSummary,
                            cloudSyncStatus = docItem.cloudSyncStatus,
                            cloudRemotePath = docItem.cloudRemotePath
                        )
                        port.insertRestoredDocument(docEntity, pageEntities, paragraphEntities, sentenceEntities)
                        restoredDocIds += docEntity.id
                        documentsAdded++
                        pagesAdded += pageEntities.size
                    } catch (err: Throwable) {
                        docDir.deleteRecursively()
                        throw err
                    }
                }
            } else if (libraryBundle != null && libraryBundle.documents.isNotEmpty()) {
                warnings += "Bản sao lưu có kèm Thư viện PDF nhưng bộ khôi phục thư viện chưa sẵn sàng."
            }

            // 2. Gộp thông minh sổ tay từ vựng: không ghi đè mất từ vựng hiện có.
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
                    val safeDocumentId = item.documentId?.takeIf { docId ->
                        docId.isNotBlank() && (docId in restoredDocIds || documentExists(docId) || port?.documentExists(docId) == true)
                    }
                    vocabDao.upsert(
                        VocabEntity(
                            id = item.id.ifBlank { UUID.randomUUID().toString() },
                            word = cleanWord,
                            normalizedWord = VocabEntity.normalizeWord(cleanWord),
                            meaning = cleanMeaning,
                            ipa = item.ipa.trim(),
                            contextSentence = item.contextSentence.trim(),
                            documentId = safeDocumentId,
                            createdAt = if (item.createdAt > 0L) item.createdAt else clock(),
                            reviewCount = item.reviewCount.coerceAtLeast(0),
                            nextReviewAt = item.nextReviewAt.coerceAtLeast(0L),
                            easeFactor = item.easeFactor.coerceIn(1.3f, 3.5f),
                            intervalDays = item.intervalDays.coerceAtLeast(0),
                            lapses = item.lapses.coerceAtLeast(0)
                        )
                    )
                    vocabAdded++
                }
            }

            // 3. Gộp thông minh cache bản dịch: giữ bản hiện có, bổ sung mục mới hoặc explanationJson còn thiếu.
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

            // 4. Khôi phục cài đặt (cùng secrets nếu được phép và có dữ liệu)
            var settingsRestored = false
            var apiKeyRestored = false
            val finalSettings = settingsBackup
            if (restoreSettings && finalSettings != null) {
                val manifestAllowsSecrets = manifest.includesSecrets || manifest.includesApiKey
                val backupHasAnySecret = hasAnyPlainSecret(finalSettings)
                val canRestoreSecrets = restoreSecrets && (decryptedSecretsApplied || (manifestAllowsSecrets && backupHasAnySecret))
                if (settingsWarningsApplier != null) {
                    val (restoredSecretFlag, applierWarnings) = settingsWarningsApplier.invoke(finalSettings, canRestoreSecrets)
                    apiKeyRestored = restoredSecretFlag
                    warnings.addAll(applierWarnings)
                } else {
                    apiKeyRestored = settingsApplier(finalSettings, canRestoreSecrets)
                }
                settingsRestored = true
            }

            Result.success(
                RestoreSummary(
                    sourceSchemaVersion = manifest.version,
                    vocabAdded = vocabAdded,
                    vocabSkipped = vocabSkipped,
                    translationCacheAdded = cacheAdded,
                    translationCacheSkipped = cacheSkipped,
                    settingsRestored = settingsRestored,
                    apiKeyRestored = apiKeyRestored,
                    documentsAdded = documentsAdded,
                    documentsSkipped = documentsSkipped,
                    pagesAdded = pagesAdded,
                    warnings = warnings,
                    exportedAt = manifest.exportedAt,
                    author = manifest.author
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        } finally {
            stagingRoot?.let { runCatching { it.deleteRecursively() } }
        }
    }

    private data class ReadBackupArchive(
        val jsonEntries: Map<String, String>,
        val stagedFiles: Map<String, File>
    )

    private fun writeZipEntry(zip: ZipOutputStream, name: String, content: String) {
        val entry = ZipEntry(name)
        zip.putNextEntry(entry)
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun writeZipBinaryFile(zip: ZipOutputStream, name: String, file: File) {
        val entry = ZipEntry(name)
        zip.putNextEntry(entry)
        file.inputStream().buffered().use { input ->
            input.copyTo(zip)
        }
        zip.closeEntry()
    }

    private fun readZipEntries(
        inputStream: InputStream,
        stagingRoot: File?
    ): ReadBackupArchive {
        val jsonEntries = linkedMapOf<String, String>()
        val stagedFiles = linkedMapOf<String, File>()
        val allowedJson = setOf(
            ENTRY_MANIFEST,
            ENTRY_VOCAB,
            ENTRY_TRANSLATION_CACHE,
            ENTRY_SETTINGS,
            ENTRY_SECRETS_ENCRYPTED,
            ENTRY_LIBRARY
        )
        var sawAnyEntry = false
        var totalBinaryBytes = 0L

        ZipInputStream(inputStream.buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                sawAnyEntry = true
                val name = entry.name
                if (!entry.isDirectory) {
                    require(isSafeZipEntryName(name)) {
                        "File sao lưu chứa đường dẫn không hợp lệ: $name"
                    }
                    when {
                        name in allowedJson -> {
                            jsonEntries[name] = readBoundedUtf8(zis, MAX_ENTRY_BYTES, name)
                        }
                        name.startsWith("library/") && stagingRoot != null -> {
                            require(stagedFiles.size < MAX_LIBRARY_FILES) {
                                "File sao lưu chứa quá nhiều tệp (giới hạn $MAX_LIBRARY_FILES)."
                            }
                            val dst = File(stagingRoot, name)
                            val canonicalRoot = stagingRoot.canonicalPath
                            val canonicalDst = dst.canonicalPath
                            require(canonicalDst.startsWith(canonicalRoot + File.separator)) {
                                "Đường dẫn giải nén vượt khỏi thư mục đích: $name"
                            }
                            dst.parentFile?.mkdirs()
                            val written = copyBoundedToFile(
                                input = zis,
                                dst = dst,
                                maxEntryBytes = MAX_LIBRARY_ENTRY_BYTES,
                                currentTotalBytes = totalBinaryBytes,
                                maxTotalBytes = MAX_TOTAL_LIBRARY_BYTES,
                                entryName = name
                            )
                            totalBinaryBytes += written
                            stagedFiles[name] = dst
                        }
                    }
                }
                zis.closeEntry()
            }
        }
        if (!sawAnyEntry) {
            error("File đã chọn không phải file nén .zip hợp lệ hoặc đang rỗng.")
        }
        return ReadBackupArchive(jsonEntries = jsonEntries, stagedFiles = stagedFiles)
    }

    private fun isSafeZipEntryName(name: String): Boolean {
        if (name.isBlank() || name.startsWith("/") || name.contains('\\') || name.contains('\u0000')) {
            return false
        }
        return name.split('/').none { it == ".." || it.isEmpty() }
    }

    private fun sanitizeEntrySegment(raw: String): String {
        val cleaned = UNSAFE_ENTRY_SEGMENT.replace(raw.trim(), "_")
        return cleaned.ifBlank { "item" }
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

    private fun copyBoundedToFile(
        input: InputStream,
        dst: File,
        maxEntryBytes: Long,
        currentTotalBytes: Long,
        maxTotalBytes: Long,
        entryName: String
    ): Long {
        val buffer = ByteArray(16 * 1024)
        var entryBytes = 0L
        FileOutputStream(dst).use { out ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                entryBytes += read
                if (entryBytes > maxEntryBytes) {
                    error("Tệp $entryName vượt quá giới hạn dung lượng đơn lẻ an toàn.")
                }
                if (currentTotalBytes + entryBytes > maxTotalBytes) {
                    error("Tổng dung lượng tệp thư viện vượt quá giới hạn an toàn.")
                }
                out.write(buffer, 0, read)
            }
            out.flush()
        }
        return entryBytes
    }

    private fun encryptSecretsPayload(payload: SecretsBackupPayload, password: String): String {
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val plainBytes = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val secretKey = deriveAesKey(password, salt, PBKDF2_ITERATIONS)
        val ciphertext = try {
            val cipher = Cipher.getInstance(CIPHER_ALGORITHM)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(plainBytes)
        } finally {
            plainBytes.fill(0)
        }
        val encoder = Base64.getEncoder().withoutPadding()
        val envelope = EncryptedSecretsEnvelope(
            version = 1,
            kdf = KDF_ALGORITHM,
            iterations = PBKDF2_ITERATIONS,
            cipher = CIPHER_ALGORITHM,
            saltBase64 = encoder.encodeToString(salt),
            ivBase64 = encoder.encodeToString(iv),
            ciphertextBase64 = encoder.encodeToString(ciphertext)
        )
        return json.encodeToString(envelope)
    }

    private fun decryptSecretsPayload(rawEnvelope: String, password: String): SecretsBackupPayload {
        val envelope = parseJsonOrFail<EncryptedSecretsEnvelope>(rawEnvelope, ENTRY_SECRETS_ENCRYPTED)
        require(envelope.kdf == KDF_ALGORITHM) { "Thuật toán dẫn xuất khóa không được hỗ trợ." }
        require(envelope.cipher == CIPHER_ALGORITHM) { "Thuật toán mã hóa không được hỗ trợ." }
        require(envelope.iterations in 10_000..1_000_000) { "Số vòng lặp PBKDF2 không hợp lệ." }
        val decoder = Base64.getDecoder()
        val salt = decoder.decode(envelope.saltBase64)
        val iv = decoder.decode(envelope.ivBase64)
        val ciphertext = decoder.decode(envelope.ciphertextBase64)
        val secretKey = deriveAesKey(password, salt, envelope.iterations)
        val plainJson = try {
            val cipher = Cipher.getInstance(CIPHER_ALGORITHM)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: AEADBadTagException) {
            throw InvalidPasswordException("Mật khẩu giải mã sao lưu không đúng hoặc dữ liệu đã bị thay đổi.")
        } catch (_: Exception) {
            throw InvalidPasswordException("Không thể giải mã khối secrets sao lưu. Vui lòng kiểm tra lại mật khẩu.")
        }
        return parseJsonOrFail(plainJson, ENTRY_SECRETS_ENCRYPTED)
    }

    private fun deriveAesKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        val keyBytes = try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
        return try {
            SecretKeySpec(keyBytes, "AES")
        } finally {
            keyBytes.fill(0)
        }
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
        const val CURRENT_SCHEMA_VERSION = 3
        const val DEFAULT_AUTHOR = "Nguyen Hoang Cuong"
        const val ENTRY_MANIFEST = "manifest.json"
        const val ENTRY_VOCAB = "vocab.json"
        const val ENTRY_TRANSLATION_CACHE = "translation_cache.json"
        const val ENTRY_SETTINGS = "settings.json"
        const val ENTRY_SECRETS_ENCRYPTED = "secrets.enc.json"
        const val ENTRY_LIBRARY = "library.json"

        const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
        const val CIPHER_ALGORITHM = "AES/GCM/NoPadding"
        const val PBKDF2_ITERATIONS = 120_000
        private const val KEY_BITS = 256
        private const val SALT_BYTES = 16
        private const val IV_BYTES = 12
        private const val GCM_TAG_BITS = 128

        private const val MAX_ENTRY_BYTES = 20 * 1024 * 1024
        private const val MAX_LIBRARY_ENTRY_BYTES = 100L * 1024L * 1024L
        private const val MAX_TOTAL_LIBRARY_BYTES = 1024L * 1024L * 1024L
        private const val MAX_LIBRARY_FILES = 10_000
        private val UNSAFE_ENTRY_SEGMENT = Regex("""[^A-Za-z0-9._\-]""")

        fun defaultJson(): Json = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
            encodeDefaults = true
        }

        fun buildBackupFileName(
            timestampMillis: Long = System.currentTimeMillis(),
            fullLibrary: Boolean = false
        ): String {
            val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val suffix = if (fullLibrary) "_Full" else ""
            return "SmartScanReader_Backup${suffix}_${formatter.format(Date(timestampMillis))}.zip"
        }

        private fun hasAnyPlainSecret(settings: SettingsBackup): Boolean {
            return !settings.geminiApiKey.isNullOrBlank() ||
                settings.aiProviders.any { !it.apiKey.isNullOrBlank() } ||
                settings.cloudDestinations.any {
                    !it.accessToken.isNullOrBlank() ||
                        !it.refreshToken.isNullOrBlank() ||
                        !it.password.isNullOrBlank()
                }
        }

        private fun extractSecretsPayload(settings: SettingsBackup): SecretsBackupPayload {
            val providerKeys = linkedMapOf<String, String>()
            settings.aiProviders.forEach { p ->
                val key = p.apiKey?.trim().orEmpty()
                if (p.id.isNotBlank() && key.isNotEmpty()) {
                    providerKeys[p.id] = key
                }
            }
            val cloudTokens = linkedMapOf<String, CloudTokenSecretPair>()
            settings.cloudDestinations.forEach { c ->
                val access = c.accessToken?.trim()?.takeIf { it.isNotEmpty() }
                val refresh = c.refreshToken?.trim()?.takeIf { it.isNotEmpty() }
                val pw = c.password?.takeIf { it.isNotEmpty() }
                if (access != null || refresh != null || pw != null) {
                    cloudTokens[c.provider] = CloudTokenSecretPair(
                        accessToken = access,
                        refreshToken = refresh,
                        password = pw,
                        tokenExpiresAtMs = c.tokenExpiresAtMs,
                        enabled = c.enabled
                    )
                }
            }
            return SecretsBackupPayload(
                geminiApiKey = settings.geminiApiKey?.trim()?.takeIf { it.isNotEmpty() },
                aiProviderApiKeys = providerKeys,
                cloudTokens = cloudTokens
            )
        }

        private fun stripSecretsFromSettings(settings: SettingsBackup): SettingsBackup {
            return settings.copy(
                geminiApiKey = null,
                aiProviders = settings.aiProviders.map { it.copy(apiKey = null) },
                cloudDestinations = settings.cloudDestinations.map {
                    it.copy(
                        accessToken = null,
                        refreshToken = null,
                        password = null,
                        tokenExpiresAtMs = 0L,
                        enabled = false
                    )
                }
            )
        }

        private fun mergeSecretsIntoSettings(
            settings: SettingsBackup,
            secrets: SecretsBackupPayload
        ): SettingsBackup {
            return settings.copy(
                geminiApiKey = secrets.geminiApiKey ?: settings.geminiApiKey,
                aiProviders = settings.aiProviders.map { p ->
                    val decrypted = secrets.aiProviderApiKeys[p.id]
                    if (!decrypted.isNullOrBlank()) p.copy(apiKey = decrypted) else p
                },
                cloudDestinations = settings.cloudDestinations.map { c ->
                    val pair = secrets.cloudTokens[c.provider]
                    if (pair != null) {
                        c.copy(
                            accessToken = pair.accessToken,
                            refreshToken = pair.refreshToken,
                            password = pair.password,
                            tokenExpiresAtMs = pair.tokenExpiresAtMs,
                            enabled = pair.enabled
                        )
                    } else {
                        c
                    }
                }
            )
        }

        fun VocabEntity.toBackupItem(): VocabBackupItem = VocabBackupItem(
            id = id,
            word = word,
            meaning = meaning,
            ipa = ipa,
            contextSentence = contextSentence,
            documentId = documentId,
            createdAt = createdAt,
            reviewCount = reviewCount.coerceAtLeast(0),
            nextReviewAt = nextReviewAt.coerceAtLeast(0L),
            easeFactor = easeFactor,
            intervalDays = intervalDays.coerceAtLeast(0),
            lapses = lapses.coerceAtLeast(0)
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
                val exportedPw = if (includeSecrets && acc.encryptedPassword.isNotBlank()) {
                    secretDecryptor(acc.encryptedPassword).takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                CloudDestinationBackupItem(
                    provider = acc.provider.name,
                    clientId = acc.clientId,
                    accountLabel = acc.accountLabel,
                    defaultFolderId = acc.defaultFolderId,
                    defaultFolderName = acc.defaultFolderName,
                    serverUrl = acc.serverUrl,
                    username = acc.username,
                    enabled = if (includeSecrets) acc.enabled else false,
                    accessToken = exportedAccess,
                    refreshToken = exportedRefresh,
                    password = exportedPw,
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
                englishStudyAddonEnabled = englishStudyAddonEnabled,
                appLockTimeoutSeconds = appLockTimeoutSeconds
            )
        }

        suspend fun applySettingsBackup(
            dataStore: SettingsDataStore,
            backup: SettingsBackup,
            restoreSecrets: Boolean,
            appIconApplier: ((AppIconOption) -> Result<Unit>)? = null,
            safPermissionValidator: ((String) -> Boolean)? = null,
            warningsOut: MutableList<String>? = null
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

            // Schema v2/v3 fields (safe defaults when restoring v1 backup)
            val restoredIcon = AppIconOption.fromName(backup.appIconOption)
            dataStore.setAppIconOption(restoredIcon)
            appIconApplier?.invoke(restoredIcon)?.onFailure { err ->
                warningsOut?.add(
                    "Không thể đổi biểu tượng ứng dụng sang ${restoredIcon.displayName}: ${err.message ?: "Lỗi"}."
                )
            }
            dataStore.setAutoEnhanceTextOnImport(backup.autoEnhanceTextOnImport)
            dataStore.setNamingStripAccents(backup.namingStripAccents)
            dataStore.setNamingPreferDocumentDate(backup.namingPreferDocumentDate)
            dataStore.setNamingUseAiWhenAvailable(backup.namingUseAiWhenAvailable)
            dataStore.setPdfQualityPreset(PdfQualityPreset.fromName(backup.pdfQualityPreset))
            dataStore.setPromptSaveDestinationAfterScan(backup.promptSaveDestinationAfterScan)
            dataStore.setAppLockTimeoutSeconds(backup.appLockTimeoutSeconds)

            if (backup.safDefaultTreeUri.isNotBlank()) {
                val hasPermission = safPermissionValidator?.invoke(backup.safDefaultTreeUri) ?: true
                if (hasPermission) {
                    dataStore.setSafDefaultFolder(backup.safDefaultTreeUri, backup.safDefaultFolderLabel)
                } else {
                    dataStore.setSafDefaultFolder("", "")
                    warningsOut?.add(
                        "Thư mục SAF mặc định cũ chưa được cấp quyền trên thiết bị này — vui lòng chọn lại trong Cài đặt."
                    )
                }
            } else if (backup.safDefaultFolderLabel.isNotBlank()) {
                dataStore.setSafDefaultFolder("", "")
            }

            // Đánh dấu hasCompletedOnboarding = true đúng theo englishStudyAddonEnabled để OnboardingResolver không ghi đè.
            backup.englishStudyAddonEnabled?.let { enabled ->
                dataStore.completeOnboarding(enabled)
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
                    val incomingPassword = item.password.orEmpty()
                    val useIncomingTokens = restoreSecrets && (
                        incomingAccess.isNotEmpty() ||
                            incomingRefresh.isNotEmpty() ||
                            incomingPassword.isNotEmpty()
                        )
                    if (useIncomingTokens) restoredAnySecret = true

                    existingByProvider[provider] = existing.copy(
                        clientId = item.clientId.ifBlank { existing.clientId },
                        serverUrl = item.serverUrl.ifBlank { existing.serverUrl },
                        username = item.username.ifBlank { existing.username },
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
                        encryptedPassword = if (useIncomingTokens && incomingPassword.isNotEmpty()) {
                            dataStore.encryptApiKey(incomingPassword)
                        } else {
                            existing.encryptedPassword
                        },
                        tokenExpiresAtMs = if (useIncomingTokens) item.tokenExpiresAtMs else existing.tokenExpiresAtMs,
                        enabled = if (useIncomingTokens) item.enabled else existing.enabled
                    )
                }
                dataStore.setCloudAccounts(existingByProvider.values.toList())
            }

            // Tránh setGeminiApiKey ghi đè sai key khi backup đã có danh sách aiProviders (setAiProviders đã tự đồng bộ).
            val legacyKey = backup.geminiApiKey?.trim().orEmpty()
            if (restoreSecrets && legacyKey.isNotEmpty() && backup.aiProviders.isEmpty()) {
                dataStore.setGeminiApiKey(legacyKey)
                restoredAnySecret = true
            }
            return restoredAnySecret
        }
    }
}
