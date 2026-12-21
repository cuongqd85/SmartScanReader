package com.smartscan.reader.domain.backup

import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.ReaderTheme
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupRestoreManagerTest {

    private class FakeVocabDao : VocabDao {
        val state = MutableStateFlow<Map<String, VocabEntity>>(emptyMap())

        override fun observeAll(): Flow<List<VocabEntity>> = state.map { it.values.toList() }
        override fun observeDueForReview(nowMillis: Long): Flow<List<VocabEntity>> =
            state.map { it.values.filter { v -> v.nextReviewAt <= nowMillis } }
        override fun observeByDocument(documentId: String): Flow<List<VocabEntity>> =
            state.map { it.values.filter { v -> v.documentId == documentId } }
        override suspend fun getById(id: String): VocabEntity? = state.value[id]
        override suspend fun findByWordIgnoreCase(word: String): VocabEntity? =
            state.value.values.firstOrNull { it.word.equals(word, ignoreCase = true) }
        override suspend fun getAll(): List<VocabEntity> = state.value.values.sortedByDescending { it.createdAt }
        override suspend fun upsert(entry: VocabEntity) {
            state.value = state.value + (entry.id to entry)
        }
        override suspend fun deleteById(id: String) {
            state.value = state.value - id
        }
        override suspend fun updateReviewProgress(id: String, reviewCount: Int, nextReviewAt: Long) {
            val existing = state.value[id] ?: return
            state.value = state.value + (id to existing.copy(reviewCount = reviewCount, nextReviewAt = nextReviewAt))
        }
        override suspend fun count(): Int = state.value.size
    }

    private class FakeTranslationDao : TranslationDao {
        val store = linkedMapOf<String, TranslationCacheEntity>()
        override suspend fun getAll(): List<TranslationCacheEntity> = store.values.toList()
        override suspend fun getByHash(hashKey: String): TranslationCacheEntity? = store[hashKey]
        override suspend fun upsert(entry: TranslationCacheEntity) {
            store[entry.hashKey] = entry
        }
        override suspend fun deleteAll() {
            store.clear()
        }
        override suspend fun count(): Int = store.size
    }

    private fun readZipTextEntries(bytes: ByteArray): Map<String, String> {
        val map = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                map[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
                zis.closeEntry()
            }
        }
        return map
    }

    @Test
    fun exportExcludesGeminiApiKeyByDefaultAndRoundTripsAllData() = runTest {
        val srcVocab = FakeVocabDao()
        val srcCache = FakeTranslationDao()
        srcVocab.upsert(
            VocabEntity(
                id = "v1",
                word = "resilient",
                meaning = "kiên cường",
                ipa = "/rɪˈzɪl.jənt/",
                contextSentence = "She remained resilient.",
                documentId = "doc-missing-on-target",
                createdAt = 1_000L,
                reviewCount = 3,
                nextReviewAt = 5_000L
            )
        )
        srcCache.upsert(
            TranslationCacheEntity(
                hashKey = "h1",
                sourceText = "Reading daily helps.",
                contextHash = "ctx1",
                translatedText = "Đọc sách mỗi ngày giúp ích.",
                explanationJson = """{"translation":"Đọc sách mỗi ngày giúp ích."}""",
                provider = "GEMINI",
                updatedAt = 2_000L
            )
        )
        val sourceSettings = AppSettings(
            geminiApiKey = "AIza-SUPER-SECRET-KEY-DO-NOT-EXPORT",
            geminiModel = "gemini-3-flash-preview",
            defaultOcrMode = OcrMode.GEMINI_PRO,
            defaultPageFilter = PageFilter.MAGIC_COLOR,
            themeMode = ThemeMode.DARK,
            readerTheme = ReaderTheme.SEPIA,
            ttsSpeed = 0.75f,
            ttsAccent = TtsAccent.UK,
            voiceProviderMode = VoiceProviderMode.AI_PREFERRED,
            readerFontSizeSp = 19f,
            autoNameAfterScan = false,
            autoOcrAfterImport = false,
            autoCheckUpdates = false
        )

        val exporter = BackupRestoreManager(
            vocabDao = srcVocab,
            translationDao = srcCache,
            settingsProvider = { sourceSettings },
            settingsApplier = { _, _ -> false },
            appVersionName = "1.3.0",
            appVersionCode = 8,
            clock = { 123_456L }
        )

        val out = ByteArrayOutputStream()
        val exportSummary = exporter.exportToStream(out).getOrThrow() // default includeApiKey = false
        val zipBytes = out.toByteArray()

        assertEquals(1, exportSummary.vocabCount)
        assertEquals(1, exportSummary.translationCacheCount)
        assertFalse(exportSummary.includesApiKey)

        // Xác minh file zip KHÔNG chứa API Key ở bất kỳ entry nào
        val entries = readZipTextEntries(zipBytes)
        assertTrue(entries.containsKey(BackupRestoreManager.ENTRY_MANIFEST))
        assertTrue(entries.containsKey(BackupRestoreManager.ENTRY_VOCAB))
        assertTrue(entries.containsKey(BackupRestoreManager.ENTRY_TRANSLATION_CACHE))
        assertTrue(entries.containsKey(BackupRestoreManager.ENTRY_SETTINGS))
        entries.values.forEach { content ->
            assertFalse("Backup zip must never leak API key by default", content.contains("AIza-SUPER-SECRET-KEY"))
        }

        // Khôi phục sang máy đích đang có 1 API key khác và không có document "doc-missing-on-target"
        val dstVocab = FakeVocabDao()
        val dstCache = FakeTranslationDao()
        var appliedBackup: SettingsBackup? = null
        var appliedApiKeyFlag: Boolean? = null
        val restorer = BackupRestoreManager(
            vocabDao = dstVocab,
            translationDao = dstCache,
            settingsProvider = { AppSettings(geminiApiKey = "LOCAL-KEY") },
            settingsApplier = { backup, restoreKey ->
                appliedBackup = backup
                appliedApiKeyFlag = restoreKey
                restoreKey
            },
            documentExists = { false },
            clock = { 200_000L }
        )

        val restoreSummary = restorer.restoreFromStream(ByteArrayInputStream(zipBytes)).getOrThrow()
        assertEquals(1, restoreSummary.vocabAdded)
        assertEquals(0, restoreSummary.vocabSkipped)
        assertEquals(1, restoreSummary.translationCacheAdded)
        assertEquals(0, restoreSummary.translationCacheSkipped)
        assertTrue(restoreSummary.settingsRestored)
        assertFalse(restoreSummary.apiKeyRestored)

        val restoredWord = dstVocab.getById("v1")!!
        assertEquals("resilient", restoredWord.word)
        assertEquals(3, restoredWord.reviewCount)
        assertEquals(5_000L, restoredWord.nextReviewAt)
        assertNull("Missing documentId must be nullified to satisfy Room FK", restoredWord.documentId)

        assertNotNull(dstCache.getByHash("h1"))
        assertEquals(ThemeMode.DARK.name, appliedBackup?.themeMode)
        assertEquals(ReaderTheme.SEPIA.name, appliedBackup?.readerTheme)
        assertNull(appliedBackup?.geminiApiKey)
        assertEquals(false, appliedApiKeyFlag)
    }

    @Test
    fun restoreSmartMergeDoesNotOverwriteExistingVocabAndEnrichesCacheExplanation() = runTest {
        val srcVocab = FakeVocabDao()
        val srcCache = FakeTranslationDao()
        srcVocab.upsert(
            VocabEntity(id = "v-dup-case", word = "Insight", meaning = "nghĩa từ backup", createdAt = 100L, reviewCount = 0)
        )
        srcVocab.upsert(
            VocabEntity(id = "v-new", word = "pragmatic", meaning = "thực tế", createdAt = 200L, reviewCount = 2)
        )
        srcCache.upsert(
            TranslationCacheEntity(
                hashKey = "h-enrich",
                sourceText = "Keep going.",
                contextHash = "",
                translatedText = "Bản dịch từ backup",
                explanationJson = """{"translation":"Tiếp tục nhé."}""",
                provider = "GEMINI",
                updatedAt = 300L
            )
        )
        srcCache.upsert(
            TranslationCacheEntity(
                hashKey = "h-existing",
                sourceText = "Hello",
                contextHash = "",
                translatedText = "Xin chào backup",
                explanationJson = null,
                provider = "MLKIT",
                updatedAt = 300L
            )
        )

        val exporter = BackupRestoreManager(
            vocabDao = srcVocab,
            translationDao = srcCache,
            settingsProvider = { AppSettings(geminiApiKey = "AIza-OPT-IN") },
            settingsApplier = { _, _ -> false }
        )
        val out = ByteArrayOutputStream()
        val exp = exporter.exportToStream(out, includeApiKey = true).getOrThrow()
        assertTrue(exp.includesApiKey)

        // Máy đích đã có sẵn "insight" (khác hoa/thường & id) với tiến độ ôn reviewCount = 5
        val dstVocab = FakeVocabDao()
        dstVocab.upsert(
            VocabEntity(id = "local-1", word = "insight", meaning = "nghĩa hiện có", createdAt = 900L, reviewCount = 5)
        )
        val dstCache = FakeTranslationDao()
        dstCache.upsert(
            TranslationCacheEntity(
                hashKey = "h-enrich",
                sourceText = "Keep going.",
                contextHash = "",
                translatedText = "Bản dịch hiện có",
                explanationJson = null,
                provider = "MLKIT",
                updatedAt = 100L
            )
        )
        dstCache.upsert(
            TranslationCacheEntity(
                hashKey = "h-existing",
                sourceText = "Hello",
                contextHash = "",
                translatedText = "Chào bạn (giữ nguyên)",
                explanationJson = """{"translation":"Chào bạn"}""",
                provider = "GEMINI",
                updatedAt = 500L
            )
        )

        var restoredKey: String? = null
        val restorer = BackupRestoreManager(
            vocabDao = dstVocab,
            translationDao = dstCache,
            settingsProvider = { AppSettings() },
            settingsApplier = { backup, allowKey ->
                if (allowKey) restoredKey = backup.geminiApiKey
                allowKey
            },
            documentExists = { true }
        )
        val summary = restorer.restoreFromStream(ByteArrayInputStream(out.toByteArray())).getOrThrow()

        assertEquals(1, summary.vocabAdded)
        assertEquals(1, summary.vocabSkipped)
        assertEquals(1, summary.translationCacheAdded) // enriched h-enrich
        assertEquals(1, summary.translationCacheSkipped) // kept h-existing
        assertTrue(summary.apiKeyRestored)
        assertEquals("AIza-OPT-IN", restoredKey)

        // Từ vựng hiện có không bị ghi đè!
        val keptWord = dstVocab.findByWordIgnoreCase("insight")!!
        assertEquals("local-1", keptWord.id)
        assertEquals("nghĩa hiện có", keptWord.meaning)
        assertEquals(5, keptWord.reviewCount)

        // Cache h-enrich được bổ sung explanationJson mà giữ nguyên bản dịch cũ
        val enriched = dstCache.getByHash("h-enrich")!!
        assertEquals("Bản dịch hiện có", enriched.translatedText)
        assertNotNull(enriched.explanationJson)
    }

    @Test
    fun restoreRejectsCorruptZipMissingManifestAndBadJson() = runTest {
        val manager = BackupRestoreManager(
            vocabDao = FakeVocabDao(),
            translationDao = FakeTranslationDao(),
            settingsProvider = { AppSettings() },
            settingsApplier = { _, _ -> false }
        )

        // 1. Dữ liệu rác không phải ZIP
        val notZip = manager.restoreFromStream(ByteArrayInputStream("not-a-zip".toByteArray()))
        assertTrue(notZip.isFailure)

        // 2. ZIP hợp lệ nhưng thiếu manifest.json
        val noManifestOut = ByteArrayOutputStream()
        ZipOutputStream(noManifestOut).use { zos ->
            zos.putNextEntry(ZipEntry(BackupRestoreManager.ENTRY_VOCAB))
            zos.write("[]".toByteArray())
            zos.closeEntry()
        }
        val noManifestRes = manager.restoreFromStream(ByteArrayInputStream(noManifestOut.toByteArray()))
        assertTrue(noManifestRes.isFailure)
        assertTrue(noManifestRes.exceptionOrNull()!!.message!!.contains("manifest.json"))

        // 3. Schema version không hỗ trợ
        val badVersionOut = ByteArrayOutputStream()
        ZipOutputStream(badVersionOut).use { zos ->
            zos.putNextEntry(ZipEntry(BackupRestoreManager.ENTRY_MANIFEST))
            zos.write("""{"version":99}""".toByteArray())
            zos.closeEntry()
        }
        val badVersionRes = manager.restoreFromStream(ByteArrayInputStream(badVersionOut.toByteArray()))
        assertTrue(badVersionRes.isFailure)

        // 4. vocab.json bị hỏng (không ghi bất kỳ dữ liệu nào)
        val badJsonVocab = FakeVocabDao()
        val badJsonManager = BackupRestoreManager(
            vocabDao = badJsonVocab,
            translationDao = FakeTranslationDao(),
            settingsProvider = { AppSettings() },
            settingsApplier = { _, _ -> false }
        )
        val badJsonOut = ByteArrayOutputStream()
        ZipOutputStream(badJsonOut).use { zos ->
            zos.putNextEntry(ZipEntry(BackupRestoreManager.ENTRY_MANIFEST))
            zos.write("""{"version":1}""".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry(BackupRestoreManager.ENTRY_VOCAB))
            zos.write("{corrupt-json".toByteArray())
            zos.closeEntry()
        }
        val badJsonRes = badJsonManager.restoreFromStream(ByteArrayInputStream(badJsonOut.toByteArray()))
        assertTrue(badJsonRes.isFailure)
        assertEquals(0, badJsonVocab.count())
    }

    @Test
    fun backupFileNameFollowsDatePattern() {
        val name = BackupRestoreManager.buildBackupFileName(1_767_225_600_000L) // 2026-01-01 UTC
        assertTrue(name.startsWith("SmartScanReader_Backup_"))
        assertTrue(name.endsWith(".zip"))
    }

    @Test
    fun schemaV2RoundTripsNewSettingsExcludesAllSecretsByDefaultAndSetsAuthor() = runTest {
        assertEquals(2, BackupRestoreManager.CURRENT_SCHEMA_VERSION)
        val srcVocab = FakeVocabDao()
        val srcCache = FakeTranslationDao()
        val sourceSettings = AppSettings(
            geminiApiKey = "AIza-LEGACY-SECRET",
            aiProviders = listOf(
                AiProviderConfig(
                    id = "p-or",
                    type = AiProviderType.OPENROUTER,
                    displayName = "OpenRouter",
                    baseUrl = AiProviderType.OPENROUTER.defaultBaseUrl,
                    encryptedApiKey = "ENC:sk-or-secret-999",
                    selectedModel = "google/gemini-2.5-flash",
                    enabled = true,
                    priority = 0
                )
            ),
            aiTaskRouting = AiTaskRouting(
                defaultProviderId = "p-or",
                visionProviderId = "p-or",
                autoFallbackEnabled = true
            ),
            appIconOption = AppIconOption.EMERALD_CHAMPAGNE,
            autoEnhanceTextOnImport = false,
            namingStripAccents = false,
            namingPreferDocumentDate = true,
            namingUseAiWhenAvailable = true,
            pdfQualityPreset = PdfQualityPreset.COMPACT,
            promptSaveDestinationAfterScan = false,
            safDefaultTreeUri = "content://com.android.externalstorage.documents/tree/primary%3AScans",
            safDefaultFolderLabel = "Scans",
            cloudAccounts = listOf(
                CloudAccountConfig(
                    provider = CloudProviderType.GOOGLE_DRIVE,
                    clientId = "gdrive-client-id-123",
                    encryptedAccessToken = "ENC:oauth-access-token-xyz",
                    encryptedRefreshToken = "ENC:oauth-refresh-token-xyz",
                    accountLabel = "cuong@example.com",
                    defaultFolderId = "folder-abc",
                    defaultFolderName = "SmartScan Hồ sơ",
                    enabled = true
                )
            )
        )

        val exporter = BackupRestoreManager(
            vocabDao = srcVocab,
            translationDao = srcCache,
            settingsProvider = { sourceSettings },
            settingsApplier = { _, _ -> false },
            secretDecryptor = { stored -> stored.removePrefix("ENC:") },
            clock = { 500_000L }
        )

        val safeOut = ByteArrayOutputStream()
        val safeSummary = exporter.exportToStream(safeOut, includeApiKey = false).getOrThrow()
        assertEquals(2, safeSummary.schemaVersion)
        assertEquals("Nguyen Hoang Cuong", safeSummary.author)
        assertEquals(1, safeSummary.aiProviderCount)
        assertEquals(1, safeSummary.cloudDestinationCount)
        assertFalse(safeSummary.includesApiKey)

        val safeEntries = readZipTextEntries(safeOut.toByteArray())
        val manifestJson = safeEntries.getValue(BackupRestoreManager.ENTRY_MANIFEST)
        assertTrue(manifestJson.contains("\"version\": 2"))
        assertTrue(manifestJson.contains("\"author\": \"Nguyen Hoang Cuong\""))
        safeEntries.values.forEach { content ->
            assertFalse(content.contains("AIza-LEGACY-SECRET"))
            assertFalse(content.contains("sk-or-secret-999"))
            assertFalse(content.contains("oauth-access-token-xyz"))
            assertFalse(content.contains("oauth-refresh-token-xyz"))
        }

        // Khôi phục bản không chứa secret -> vẫn khôi phục đầy đủ cấu hình v2 (icon, đặt tên, thư mục Cloud/SAF)
        var restoredSettings: SettingsBackup? = null
        var restoreSecretsFlag: Boolean? = null
        val restorer = BackupRestoreManager(
            vocabDao = FakeVocabDao(),
            translationDao = FakeTranslationDao(),
            settingsProvider = { AppSettings() },
            settingsApplier = { backup, allowSecrets ->
                restoredSettings = backup
                restoreSecretsFlag = allowSecrets
                false
            }
        )
        val safeRestore = restorer.restoreFromStream(ByteArrayInputStream(safeOut.toByteArray())).getOrThrow()
        assertEquals(2, safeRestore.sourceSchemaVersion)
        assertEquals("Nguyen Hoang Cuong", safeRestore.author)
        assertFalse(safeRestore.apiKeyRestored)
        assertEquals(false, restoreSecretsFlag)
        assertEquals(AppIconOption.EMERALD_CHAMPAGNE.name, restoredSettings?.appIconOption)
        assertEquals(false, restoredSettings?.autoEnhanceTextOnImport)
        assertEquals(false, restoredSettings?.namingStripAccents)
        assertEquals(PdfQualityPreset.COMPACT.name, restoredSettings?.pdfQualityPreset)
        assertEquals(false, restoredSettings?.promptSaveDestinationAfterScan)
        assertEquals("Scans", restoredSettings?.safDefaultFolderLabel)
        assertEquals("p-or", restoredSettings?.aiProviders?.firstOrNull()?.id)
        assertNull(restoredSettings?.aiProviders?.firstOrNull()?.apiKey)
        assertEquals("SmartScan Hồ sơ", restoredSettings?.cloudDestinations?.firstOrNull()?.defaultFolderName)
        assertNull(restoredSettings?.cloudDestinations?.firstOrNull()?.accessToken)

        // Xuất kèm secret khi người dùng chủ động bật tùy chọn
        val secretOut = ByteArrayOutputStream()
        val secretSummary = exporter.exportToStream(secretOut, includeApiKey = true).getOrThrow()
        assertTrue(secretSummary.includesApiKey)
        val secretRestore = restorer.restoreFromStream(ByteArrayInputStream(secretOut.toByteArray())).getOrThrow()
        assertTrue(secretRestore.settingsRestored)
        assertEquals(true, restoreSecretsFlag)
        assertEquals("sk-or-secret-999", restoredSettings?.aiProviders?.firstOrNull()?.apiKey)
        assertEquals("oauth-access-token-xyz", restoredSettings?.cloudDestinations?.firstOrNull()?.accessToken)
        assertEquals("oauth-refresh-token-xyz", restoredSettings?.cloudDestinations?.firstOrNull()?.refreshToken)
    }

    @Test
    fun restoreSchemaV1BackupRemainsBackwardCompatible() = runTest {
        val v1ZipOut = ByteArrayOutputStream()
        ZipOutputStream(v1ZipOut).use { zos ->
            zos.putNextEntry(ZipEntry(BackupRestoreManager.ENTRY_MANIFEST))
            zos.write(
                """{"version":1,"appVersionName":"1.3.0","appVersionCode":8,"exportedAt":1111,"includesApiKey":false,"vocabCount":1,"translationCacheCount":0}"""
                    .toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry(BackupRestoreManager.ENTRY_VOCAB))
            zos.write(
                """[{"id":"old-v1","word":"legacy","meaning":"tương thích cũ","createdAt":500}]"""
                    .toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry(BackupRestoreManager.ENTRY_SETTINGS))
            zos.write(
                """{"geminiModel":"gemini-3-flash-preview","themeMode":"DARK","readerTheme":"SEPIA","ttsSpeed":0.75}"""
                    .toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
        }

        val targetVocab = FakeVocabDao()
        var applied: SettingsBackup? = null
        val manager = BackupRestoreManager(
            vocabDao = targetVocab,
            translationDao = FakeTranslationDao(),
            settingsProvider = { AppSettings() },
            settingsApplier = { backup, _ ->
                applied = backup
                false
            }
        )

        val summary = manager.restoreFromStream(ByteArrayInputStream(v1ZipOut.toByteArray())).getOrThrow()
        assertEquals(1, summary.sourceSchemaVersion)
        assertEquals(1, summary.vocabAdded)
        assertNotNull(targetVocab.getById("old-v1"))
        assertEquals(ThemeMode.DARK.name, applied?.themeMode)
        assertEquals(ReaderTheme.SEPIA.name, applied?.readerTheme)
        assertEquals(AppIconOption.DEFAULT_MRC_STUDY.name, applied?.appIconOption)
        assertEquals(true, applied?.autoEnhanceTextOnImport)
        assertEquals(true, applied?.namingStripAccents)
        assertNull(applied?.englishStudyAddonEnabled)
        assertTrue(applied?.aiProviders?.isEmpty() == true)
    }

    @Test
    fun schemaV2RoundTripsEnglishStudyAddonFlagAndIsBackwardCompatibleWithOlderV2() = runTest {
        val vocab = FakeVocabDao()
        val cache = FakeTranslationDao()

        // 1. Round-trip khi bật Add-on (true)
        val enabledExporter = BackupRestoreManager(
            vocabDao = vocab,
            translationDao = cache,
            settingsProvider = {
                AppSettings(
                    englishStudyAddonEnabled = true,
                    hasCompletedOnboarding = true
                )
            },
            settingsApplier = { _, _ -> false }
        )
        val enabledOut = ByteArrayOutputStream()
        enabledExporter.exportToStream(enabledOut).getOrThrow()

        var restoredBackup: SettingsBackup? = null
        val restorer = BackupRestoreManager(
            vocabDao = FakeVocabDao(),
            translationDao = FakeTranslationDao(),
            settingsProvider = { AppSettings(englishStudyAddonEnabled = false) },
            settingsApplier = { backup, _ ->
                restoredBackup = backup
                false
            }
        )
        val enabledSummary = restorer.restoreFromStream(ByteArrayInputStream(enabledOut.toByteArray())).getOrThrow()
        assertEquals(2, enabledSummary.sourceSchemaVersion)
        assertEquals(true, restoredBackup?.englishStudyAddonEnabled)

        // 2. Round-trip khi tắt Add-on (false)
        val disabledExporter = BackupRestoreManager(
            vocabDao = vocab,
            translationDao = cache,
            settingsProvider = {
                AppSettings(
                    englishStudyAddonEnabled = false,
                    hasCompletedOnboarding = true
                )
            },
            settingsApplier = { _, _ -> false }
        )
        val disabledOut = ByteArrayOutputStream()
        disabledExporter.exportToStream(disabledOut).getOrThrow()
        restorer.restoreFromStream(ByteArrayInputStream(disabledOut.toByteArray())).getOrThrow()
        assertEquals(false, restoredBackup?.englishStudyAddonEnabled)

        // 3. Tương thích ngược file backup Schema v2 cũ KHÔNG có trường englishStudyAddonEnabled
        val legacyV2Out = ByteArrayOutputStream()
        ZipOutputStream(legacyV2Out).use { zos ->
            zos.putNextEntry(ZipEntry(BackupRestoreManager.ENTRY_MANIFEST))
            zos.write(
                """{"version":2,"author":"Nguyen Hoang Cuong","appVersionName":"1.8.0","appVersionCode":13,"exportedAt":9999,"vocabCount":0,"translationCacheCount":0}"""
                    .toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry(BackupRestoreManager.ENTRY_SETTINGS))
            zos.write(
                """{"geminiModel":"gemini-3-flash-preview","themeMode":"LIGHT","appIconOption":"DEFAULT_MRC_STUDY","autoEnhanceTextOnImport":true,"pdfQualityPreset":"STANDARD"}"""
                    .toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
        }
        val legacyV2Summary = restorer.restoreFromStream(ByteArrayInputStream(legacyV2Out.toByteArray())).getOrThrow()
        assertEquals(2, legacyV2Summary.sourceSchemaVersion)
        assertTrue(legacyV2Summary.settingsRestored)
        assertNull(
            "Older v2 backup missing englishStudyAddonEnabled must decode as null so current preference is preserved",
            restoredBackup?.englishStudyAddonEnabled
        )
    }
}
