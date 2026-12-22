package com.smartscan.reader.ui.settings

import androidx.lifecycle.ViewModelStore
import com.smartscan.reader.BuildConfig
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.ReaderTheme
import com.smartscan.reader.data.local.ThemeMode
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.TranslationRepository
import com.smartscan.reader.domain.ai.AiProviderConfig
import com.smartscan.reader.domain.ai.AiProviderType
import com.smartscan.reader.domain.translate.HybridTranslationService
import com.smartscan.reader.domain.tts.TtsAccent
import com.smartscan.reader.domain.tts.VoiceProviderMode
import com.smartscan.reader.testutil.MainDispatcherRule
import com.smartscan.reader.testutil.TestDocumentDao
import com.smartscan.reader.testutil.TestGeminiTranslationApi
import com.smartscan.reader.testutil.TestOcrDao
import com.smartscan.reader.testutil.TestOfflineTranslator
import com.smartscan.reader.testutil.TestTranslationDao
import com.smartscan.reader.testutil.createFakePdfBuilder
import com.smartscan.reader.testutil.createTestSettingsDataStore
import com.smartscan.reader.testutil.createTestTtsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun updatesSettings_providers_offlineModel_and_preparesExport() = runTest {
        val docDao = TestDocumentDao()
        val ocrDao = TestOcrDao(docDao)
        val cacheDao = TestTranslationDao()
        val settingsStore = createTestSettingsDataStore(tempFolder.newFile("settings_vm.preferences_pb"))
        val offline = TestOfflineTranslator(downloaded = false)
        val tts = createTestTtsManager()

        val docRepo = DocumentRepository(docDao, tempFolder.newFolder("s_docs"), createFakePdfBuilder())
        val transRepo = TranslationRepository(
            ocrDao = ocrDao,
            translationDao = cacheDao,
            translationService = HybridTranslationService(TestGeminiTranslationApi(), offline) { AppSettings() }
        )

        val vm = SettingsViewModel(
            settingsDataStore = settingsStore,
            documentRepository = docRepo,
            translationRepository = transRepo,
            offlineTranslator = offline,
            ttsManager = tts,
            exportsDir = tempFolder.newFolder("s_exports")
        )
        val vmStore = ViewModelStore()
        vmStore.put("settings", vm)
        try {
            vm.setThemeMode(ThemeMode.DARK)
            vm.setReaderTheme(ReaderTheme.SEPIA)
            vm.setDefaultOcrMode(OcrMode.GEMINI_PRO)
            vm.setEnglishStudyAddonEnabled(true)
            vm.setTtsSpeed(1.25f)
            vm.setTtsAccent(TtsAccent.UK)
            vm.setVoiceProviderMode(VoiceProviderMode.AI_PREFERRED)

            val updated = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first {
                        it.settings.themeMode == ThemeMode.DARK &&
                            it.settings.readerTheme == ReaderTheme.SEPIA &&
                            it.settings.defaultOcrMode == OcrMode.GEMINI_PRO &&
                            it.settings.englishStudyAddonEnabled &&
                            it.settings.ttsAccent == TtsAccent.UK &&
                            it.settings.voiceProviderMode == VoiceProviderMode.AI_PREFERRED
                    }.settings
                }
            }
            assertEquals(1.25f, updated.ttsSpeed, 0.001f)

            vm.saveAiProvider(
                config = AiProviderConfig(
                    id = "p1",
                    type = AiProviderType.OPENAI,
                    displayName = "OpenAI",
                    baseUrl = AiProviderType.OPENAI.defaultBaseUrl,
                    selectedModel = "gpt-4o-mini"
                ),
                rawApiKey = "sk-test-123"
            )
            withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { it.settings.aiProviders.size == 1 }
                }
            }

            var readyFileName: String? = null
            vm.prepareAiConfigExportForSaf(
                password = "",
                onReady = { fileName -> readyFileName = fileName }
            )
            withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    var waited = 0
                    while (readyFileName == null && waited < 100) {
                        kotlinx.coroutines.delay(25L)
                        waited++
                    }
                }
            }
            assertFalse(readyFileName.isNullOrBlank())

            vm.downloadOfflineModel()
            if (BuildConfig.HAS_OFFLINE_TRANSLATE) {
                withContext(Dispatchers.Default.limitedParallelism(1)) {
                    withTimeout(5_000L) {
                        var waited = 0
                        while (!offline.downloaded && waited < 100) {
                            kotlinx.coroutines.delay(25L)
                            waited++
                        }
                    }
                }
                assertTrue(offline.downloaded)
            } else {
                assertFalse(offline.downloaded)
                assertTrue(vm.uiState.value.statusMessage?.contains("Siêu nhẹ") == true)
            }
        } finally {
            vmStore.clear()
            tts.shutdown()
        }
    }
}
