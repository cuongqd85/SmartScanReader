package com.smartscan.reader.ui.viewer

import androidx.lifecycle.ViewModelStore
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.ReaderTheme
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.OcrSource
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.local.entity.SourceType
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.data.repository.TranslationRepository
import com.smartscan.reader.data.repository.VocabRepository
import com.smartscan.reader.domain.export.BilingualPdfBackend
import com.smartscan.reader.domain.export.BilingualPdfExporter
import com.smartscan.reader.domain.export.ExportPageData
import com.smartscan.reader.domain.ocr.OcrPageResult
import com.smartscan.reader.domain.ocr.OcrRunner
import com.smartscan.reader.domain.translate.HybridTranslationService
import com.smartscan.reader.domain.translate.VocabSuggestion
import com.smartscan.reader.domain.tts.OverlayInteractionMode
import com.smartscan.reader.testutil.MainDispatcherRule
import com.smartscan.reader.testutil.TestDocumentDao
import com.smartscan.reader.testutil.TestGeminiTranslationApi
import com.smartscan.reader.testutil.TestOcrDao
import com.smartscan.reader.testutil.TestOfflineTranslator
import com.smartscan.reader.testutil.TestTranslationDao
import com.smartscan.reader.testutil.TestVocabDao
import com.smartscan.reader.testutil.createFakePdfBuilder
import com.smartscan.reader.testutil.createTestSettingsDataStore
import com.smartscan.reader.testutil.createTestTtsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DocumentDetailViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun pageSelection_readerTheme_overlayReadAlong_and_translationWork() = runTest {
        val docDao = TestDocumentDao()
        val ocrDao = TestOcrDao(docDao)
        val vocabDao = TestVocabDao()
        val cacheDao = TestTranslationDao()
        val settingsStore = createTestSettingsDataStore(tempFolder.newFile("detail_vm.preferences_pb"))
        val tts = createTestTtsManager()

        docDao.insertDocumentWithPages(
            DocumentEntity("d1", "Lesson 1", "/d1.pdf", "", 2, SourceType.SCAN, createdAt = 1L, updatedAt = 1L),
            listOf(
                PageEntity("p1", "d1", 0, "/p1.jpg", ocrStatus = OcrStatus.DONE, ocrSource = OcrSource.MLKIT),
                PageEntity("p2", "d1", 1, "/p2.jpg", ocrStatus = OcrStatus.DONE, ocrSource = OcrSource.MLKIT)
            )
        )
        ocrDao.upsertParagraphs(
            listOf(
                ParagraphEntity("para1", "p1", 0, "Reading builds focus.", bboxLeft = 0.1f, bboxTop = 0.1f, bboxRight = 0.9f, bboxBottom = 0.25f),
                ParagraphEntity("para2", "p1", 1, "Practice every day.", bboxLeft = 0.1f, bboxTop = 0.3f, bboxRight = 0.9f, bboxBottom = 0.45f)
            )
        )
        ocrDao.upsertSentences(
            listOf(
                SentenceEntity("s1", "para1", 0, "Reading builds focus."),
                SentenceEntity("s2", "para2", 0, "Practice every day.")
            )
        )

        val vm = DocumentDetailViewModel(
            documentId = "d1",
            repository = DocumentRepository(docDao, tempFolder.newFolder("d_docs"), createFakePdfBuilder()),
            ocrRepository = OcrRepository(
                docDao,
                ocrDao,
                object : OcrRunner {
                    override suspend fun recognize(imageFile: File, mode: OcrMode): Result<OcrPageResult> =
                        Result.success(OcrPageResult("MLKIT", emptyList(), 100, 100))
                },
                { AppSettings() }
            ),
            translationRepository = TranslationRepository(
                ocrDao = ocrDao,
                translationDao = cacheDao,
                translationService = HybridTranslationService(TestGeminiTranslationApi(), TestOfflineTranslator(true)) {
                    AppSettings(geminiApiKey = "AIza-test")
                }
            ),
            vocabRepository = VocabRepository(vocabDao),
            ttsManager = tts,
            settingsDataStore = settingsStore,
            exportsDir = tempFolder.newFolder("d_exports"),
            bilingualPdfExporter = BilingualPdfExporter(
                backend = object : BilingualPdfBackend {
                    override fun writeBilingualPdf(
                        documentTitle: String,
                        subtitle: String,
                        pages: List<ExportPageData>,
                        outputTempFile: File
                    ): Int = 0
                }
            )
        )
        val vmStore = ViewModelStore()
        vmStore.put("detail", vm)
        val job = launch { vm.uiState.collect() }
        try {
            val loaded = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { !it.isLoading && it.pages.size == 2 && it.currentPageParagraphs.size == 2 }
                }
            }
            assertEquals(2, loaded.pages.size)

            vm.selectPage(1)
            vm.selectPage(0)

            vm.toggleReaderTheme()
            withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { it.settings.readerTheme == ReaderTheme.SEPIA }
                }
            }

            vm.toggleOverlayMode()
            // Khi Add-on Học Tiếng Anh chưa bật -> không vào chế độ READ_ALONG
            vm.setOverlayInteractionMode(OverlayInteractionMode.READ_ALONG)
            assertEquals(OverlayInteractionMode.DETAILS, vm.uiState.value.overlayInteractionMode)

            settingsStore.setEnglishStudyAddonEnabled(true)
            withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { it.settings.englishStudyAddonEnabled }
                }
            }
            vm.setOverlayInteractionMode(OverlayInteractionMode.READ_ALONG)
            val overlayState = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first {
                        it.overlayEnabled && it.overlayInteractionMode == OverlayInteractionMode.READ_ALONG
                    }
                }
            }
            assertTrue(overlayState.overlayEnabled)

            vm.toggleReadAlongSpeed()
            val speedState = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { kotlin.math.abs(it.settings.ttsSpeed - 0.75f) < 0.01f }
                }
            }
            assertEquals(0.75f, speedState.settings.ttsSpeed, 0.001f)

            vm.translateParagraph("para1", "Reading builds focus.")
            withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    var waited = 0
                    while (ocrDao.getParagraphById("para1")?.translatedText != "Bản dịch khổ AI" && waited < 100) {
                        kotlinx.coroutines.delay(25L)
                        waited++
                    }
                }
            }
            assertEquals("Bản dịch khổ AI", ocrDao.getParagraphById("para1")?.translatedText)

            vm.toggleOverlayMode()
            val closedOverlay = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { !it.overlayEnabled }
                }
            }
            assertFalse(closedOverlay.overlayEnabled)

            // Kiểm thử mở câu trên trang, chuyển câu trước/sau và lưu nhanh hàng loạt sang Flashcard
            val firstItem = vm.uiState.value.currentPageParagraphs.first()
            vm.openSentenceSheet(firstItem.sentences.first(), firstItem, autoAnalyzeIfPossible = false)
            val sheet1 = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { it.learningState.sentenceSheet?.sentence?.id == "s1" }
                }
            }.learningState.sentenceSheet!!
            assertEquals(0, sheet1.sentenceIndex)
            assertEquals(2, sheet1.totalSentences)

            vm.navigateSentenceSheet(1)
            val sheet2 = withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first { it.learningState.sentenceSheet?.sentence?.id == "s2" }
                }
            }.learningState.sentenceSheet!!
            assertEquals(1, sheet2.sentenceIndex)

            vm.saveAllSuggestedVocab(
                suggestions = listOf(
                    VocabSuggestion(word = "focus", meaning = "sự tập trung", ipa = "/ˈfoʊ.kəs/"),
                    VocabSuggestion(word = "practice", meaning = "luyện tập", ipa = "/ˈpræk.tɪs/")
                ),
                contextSentence = "Practice every day."
            )
            withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000L) {
                    vm.uiState.first {
                        it.learningState.savedWordsLower.contains("focus") &&
                            it.learningState.savedWordsLower.contains("practice")
                    }
                }
            }
            assertTrue(vm.uiState.value.learningState.savedWordsLower.contains("focus"))
            assertTrue(vm.uiState.value.learningState.savedWordsLower.contains("practice"))
        } finally {
            job.cancel()
            vmStore.clear()
            tts.shutdown()
        }
    }
}
