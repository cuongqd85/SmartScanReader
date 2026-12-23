package com.smartscan.reader

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isNotSelected
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performTouchInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.smartscan.reader.data.local.AppDatabase
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.ReaderTheme
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.ThemeMode
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.local.entity.OcrSource
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.local.entity.SourceType
import com.smartscan.reader.data.local.entity.TranslationCacheEntity
import com.smartscan.reader.data.local.entity.VocabEntity
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.data.repository.ReviewGrade
import com.smartscan.reader.data.repository.VocabRepository
import com.smartscan.reader.domain.ai.AiProviderConfig
import com.smartscan.reader.domain.ai.AiProviderType
import com.smartscan.reader.domain.backup.BackupRestoreManager
import com.smartscan.reader.domain.branding.AppIconOption
import com.smartscan.reader.domain.cloud.CloudAccountConfig
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.export.BilingualPdfExporter
import com.smartscan.reader.domain.export.PlainTextExporter
import com.smartscan.reader.domain.export.SearchablePdfExporter
import com.smartscan.reader.domain.export.VocabCsvExporter
import com.smartscan.reader.domain.ocr.DocumentLanguage
import com.smartscan.reader.domain.ocr.DocumentLanguageDetector
import com.smartscan.reader.domain.ocr.MlKitOcrEngine
import com.smartscan.reader.domain.ocr.OcrPageResult
import com.smartscan.reader.domain.ocr.OcrRunner
import com.smartscan.reader.domain.sample.SampleDocumentGenerator
import com.smartscan.reader.domain.scanner.ImageQualityAnalyzer
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PdfImportHelper
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import com.smartscan.reader.domain.scanner.SmartTitleGenerator
import com.smartscan.reader.domain.study.EnglishLessonFilter
import com.smartscan.reader.domain.study.EnglishTextLessonImporter
import com.smartscan.reader.domain.study.VocabCsvImporter
import com.smartscan.reader.domain.tts.EnglishTtsManager
import com.smartscan.reader.domain.update.AppUpdateChecker
import com.smartscan.reader.domain.update.AppVersionComparator
import com.smartscan.reader.domain.update.UpdateCheckResult
import com.smartscan.reader.domain.viewer.OverlayCoordinateCalculator
import com.smartscan.reader.domain.viewer.ZoomTransform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SmartScanE2EInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun newTempDir(prefix: String): File {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return File(context.cacheDir, "${prefix}_${UUID.randomUUID()}").apply { mkdirs() }
    }

    private fun inMemoryDb(): AppDatabase {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    private fun countPdfPages(pdfFile: File): Int {
        ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                return renderer.pageCount
            }
        }
    }

    @Test
    fun sampleDocument_filters_rotate_reorder_and_importPdfJpeg_workEndToEnd() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempRoot = newTempDir("e2e_scan")
        val db = inMemoryDb()
        try {
            val repo = DocumentRepository(
                documentDao = db.documentDao(),
                documentsRootDir = File(tempRoot, "documents")
            )
            val bundle = SampleDocumentGenerator().generateSampleEnglishDocument()
            assertEquals(2, bundle.pages.size)

            val savedDoc = repo.saveScannedDocument(
                title = bundle.title,
                pageStreamProviders = bundle.pages.map { page -> { ByteArrayInputStream(page.jpegBytes) } },
                folderName = bundle.folderName,
                initialFilter = PageFilter.ORIGINAL
            ).getOrThrow()

            val pdfFile = File(savedDoc.pdfPath)
            assertTrue("Generated PDF should exist", pdfFile.exists() && pdfFile.length() > 0L)
            assertEquals(2, countPdfPages(pdfFile))

            val pages = repo.getPages(savedDoc.id)
            assertEquals(2, pages.size)
            val firstPage = pages[0]
            val secondPage = pages[1]
            val originalWidth = firstPage.imageWidth
            val originalHeight = firstPage.imageHeight

            // Chuyển qua lần lượt Magic Color, B&W, Grayscale
            val magic = repo.applyPageFilter(firstPage.id, PageFilter.MAGIC_COLOR, rebuildPdfNow = true).getOrThrow()
            assertEquals(PageFilter.MAGIC_COLOR.name, magic.filterType)
            assertTrue(File(magic.imagePath).exists() && File(magic.imagePath).length() > 0L)

            val bw = repo.applyPageFilter(firstPage.id, PageFilter.BW_DOCUMENT, rebuildPdfNow = true).getOrThrow()
            assertEquals(PageFilter.BW_DOCUMENT.name, bw.filterType)
            assertTrue(File(bw.imagePath).exists() && File(bw.imagePath).length() > 0L)

            val gray = repo.applyPageFilter(firstPage.id, PageFilter.GRAYSCALE, rebuildPdfNow = false).getOrThrow()
            assertEquals(PageFilter.GRAYSCALE.name, gray.filterType)

            val rotated = repo.rotatePage(firstPage.id, clockwise = true, rebuildPdfNow = true).getOrThrow()
            assertEquals(90, rotated.rotationDegrees)
            assertEquals(originalHeight, rotated.imageWidth)
            assertEquals(originalWidth, rotated.imageHeight)
            assertEquals(2, countPdfPages(File(savedDoc.pdfPath)))

            // v1.3.0: Sắp xếp lại thứ tự trang [trang 2, trang 1]
            val reordered = repo.reorderPages(savedDoc.id, listOf(secondPage.id, firstPage.id)).getOrThrow()
            assertEquals(listOf(secondPage.id, firstPage.id), reordered.map { it.id })
            assertEquals(listOf(0, 1), reordered.map { it.pageIndex })
            val docAfterReorder = repo.getDocumentById(savedDoc.id)!!
            assertEquals(secondPage.imagePath, docAfterReorder.coverImagePath)
            assertEquals(2, countPdfPages(File(docAfterReorder.pdfPath)))

            // v1.3.0: Test Import PDF lưu ảnh dạng JPEG 92% tối ưu dung lượng
            val importHelper = PdfImportHelper(context)
            val importedDocId = repo.newDocumentId()
            val importedResult = importHelper.importPdf(
                sourceUri = Uri.fromFile(pdfFile),
                documentId = importedDocId,
                documentDir = repo.documentDirectory(importedDocId)
            )
            assertEquals(2, importedResult.pages.size)
            importedResult.pages.forEach { pageData ->
                assertTrue(
                    "Imported page should be saved as JPEG: ${pageData.imagePath}",
                    pageData.imagePath.endsWith(".jpg", ignoreCase = true)
                )
                assertTrue(File(pageData.imagePath).length() > 0L)
            }
            val importedEntity = repo.saveImportedPdf(importedResult, folderName = "Imported").getOrThrow()
            assertEquals(2, importedEntity.pageCount)
            assertTrue(File(importedEntity.coverImagePath).exists())
        } finally {
            db.close()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun mlKitOcrOffline_smartTitle_fullTextSearch_overlay_and_exports() = runBlocking {
        val tempRoot = newTempDir("e2e_ocr_export")
        val db = inMemoryDb()
        val mlKitEngine = MlKitOcrEngine()
        try {
            val docRepo = DocumentRepository(
                documentDao = db.documentDao(),
                documentsRootDir = File(tempRoot, "documents")
            )
            val ocrRepo = OcrRepository(
                documentDao = db.documentDao(),
                ocrDao = db.ocrDao(),
                ocrRunner = object : OcrRunner {
                    override suspend fun recognize(imageFile: File, mode: OcrMode): Result<OcrPageResult> {
                        return mlKitEngine.recognize(imageFile)
                    }
                },
                settingsProvider = { AppSettings(defaultOcrMode = OcrMode.MLKIT_OFFLINE) }
            )
            val vocabRepo = VocabRepository(vocabDao = db.vocabDao())

            val bundle = SampleDocumentGenerator().generateSampleEnglishDocument()
            val doc = docRepo.saveScannedDocument(
                title = bundle.title,
                pageStreamProviders = bundle.pages.map { p -> { ByteArrayInputStream(p.jpegBytes) } },
                folderName = bundle.folderName
            ).getOrThrow()

            // v1.5.0+: Smart Title Generator chuẩn hóa dạng YYMMDD_<Trich yeu dung khoang trang>
            val smartTitle = SmartTitleGenerator(ocrEngine = mlKitEngine)
                .generateTitleFromImage(File(doc.coverImagePath), timestampMillis = 1_766_275_200_000L)
            val yyMmDdPrefixRegex = Regex("""^\d{6}_.+""")
            assertTrue(
                "SmartTitleGenerator v2 should detect heading with YYMMDD prefix: ${smartTitle.title}",
                smartTitle.usedDetectedHeading &&
                    (smartTitle.title.contains("Smart Reading Guide", ignoreCase = true) ||
                        smartTitle.title.contains("Daily Reading", ignoreCase = true)) &&
                    yyMmDdPrefixRegex.containsMatchIn(smartTitle.title)
            )

            val summary = ocrRepo.runOcrForDocument(doc.id, modeOverride = OcrMode.MLKIT_OFFLINE).getOrThrow()
            assertEquals(2, summary.processedPages)
            assertEquals(0, summary.failedPages)
            assertTrue("Expected >= 6 OCR paragraphs across 2 pages, got ${summary.totalParagraphs}", summary.totalParagraphs >= 6)
            assertTrue("Expected >= 6 OCR sentences across 2 pages, got ${summary.totalSentences}", summary.totalSentences >= 6)

            // v1.2.0: Full-Text Search tìm thấy nội dung trang 2 và trả về đúng pageIndex = 1
            val hits = ocrRepo.searchContent(rawQuery = "Daniel Cole", selectedFolder = null)
            assertTrue("Expected full-text search hit for 'Daniel Cole'", hits.isNotEmpty())
            assertEquals(doc.id, hits.first().documentId)
            assertEquals(1, hits.first().pageIndex)
            assertTrue(hits.first().snippet.contains("Daniel Cole", ignoreCase = true))

            val exportPages = ocrRepo.getDocumentExportPages(doc.id)
            assertEquals(2, exportPages.size)
            val page1 = exportPages.first()
            assertEquals(OcrStatus.DONE, page1.page.ocrStatus)
            assertEquals(OcrSource.MLKIT, page1.page.ocrSource)

            val allPage1Text = page1.paragraphs.joinToString("\n") { it.paragraph.text }
            assertTrue("OCR should recognize Dr. Sarah Jenkins", allPage1Text.contains("Sarah Jenkins", ignoreCase = true))
            assertTrue("OCR should recognize vocabulary", allPage1Text.contains("vocabulary", ignoreCase = true))

            val drSentence = page1.paragraphs
                .flatMap { it.sentences }
                .firstOrNull { it.text.contains("Sarah Jenkins", ignoreCase = true) }
            assertNotNull("Should have sentence containing Sarah Jenkins", drSentence)
            assertTrue(
                "Sentence splitter should keep 'Dr. Sarah Jenkins' together: ${drSentence!!.text}",
                drSentence.text.contains("Dr.") && drSentence.text.contains("1.8")
            )

            val p1ParagraphEntities = page1.paragraphs.map { it.paragraph }
            assertTrue(
                "ML Kit OCR should provide valid bounding boxes for overlay",
                OverlayCoordinateCalculator.hasAnyValidBbox(p1ParagraphEntities)
            )
            val regions = OverlayCoordinateCalculator.computeRegions(
                containerWidth = 1080f,
                containerHeight = 1600f,
                imageWidth = page1.page.imageWidth.toFloat(),
                imageHeight = page1.page.imageHeight.toFloat(),
                paragraphs = p1ParagraphEntities
            )
            assertTrue("Expected overlay regions > 0", regions.isNotEmpty())
            val targetRegion = regions.first()
            val zoom = ZoomTransform(scale = 2.0f, offsetX = 40f, offsetY = -30f)
            val (tapX, tapY) = OverlayCoordinateCalculator.forwardTransformPoint(
                pointX = targetRegion.rect.centerX,
                pointY = targetRegion.rect.centerY,
                containerWidth = 1080f,
                containerHeight = 1600f,
                transform = zoom
            )
            val hit = OverlayCoordinateCalculator.hitTestParagraph(
                screenX = tapX,
                screenY = tapY,
                containerWidth = 1080f,
                containerHeight = 1600f,
                imageWidth = page1.page.imageWidth.toFloat(),
                imageHeight = page1.page.imageHeight.toFloat(),
                paragraphs = p1ParagraphEntities,
                transform = zoom
            )
            assertEquals(targetRegion.paragraph.id, hit?.paragraph?.id)

            db.ocrDao().updateParagraphTranslation(
                page1.paragraphs.first().paragraph.id,
                "Đọc sách mỗi ngày giúp mở rộng vốn từ vựng và rèn luyện tư duy phản biện."
            )
            val enrichedExportPages = ocrRepo.getDocumentExportPages(doc.id)
            val exportsDir = File(tempRoot, "exports").apply { mkdirs() }

            val searchablePdf = SearchablePdfExporter().export(doc.title, enrichedExportPages, exportsDir).getOrThrow()
            assertTrue(searchablePdf.exists() && searchablePdf.length() > 10_000L)
            assertEquals("%PDF-", searchablePdf.readBytes().copyOfRange(0, 5).toString(StandardCharsets.US_ASCII))
            assertEquals(2, countPdfPages(searchablePdf))

            val bilingualPdf = BilingualPdfExporter().export(doc.title, enrichedExportPages, exportsDir).getOrThrow()
            assertTrue(bilingualPdf.exists() && bilingualPdf.length() > 2_000L)
            assertEquals("%PDF-", bilingualPdf.readBytes().copyOfRange(0, 5).toString(StandardCharsets.US_ASCII))
            assertTrue(countPdfPages(bilingualPdf) >= 1)

            val txtFile = PlainTextExporter.exportToFile(doc.title, enrichedExportPages, exportsDir).getOrThrow()
            val txtContent = txtFile.readText(StandardCharsets.UTF_8)
            assertTrue(txtContent.contains("mở rộng vốn từ vựng"))

            // v2.3.0: FTS4 tìm kiếm tiếng Việt không dấu ("quyet dinh" -> "QUYẾT ĐỊNH")
            val viDoc = docRepo.saveScannedDocument(
                title = "261222_QD_125_Test",
                pageStreamProviders = listOf { ByteArrayInputStream(bundle.pages.first().jpegBytes) },
                folderName = "Hành chính"
            ).getOrThrow()
            val viPage = docRepo.getPages(viDoc.id).first()
            db.ocrDao().replacePageOcrResults(
                pageId = viPage.id,
                paragraphs = listOf(
                    com.smartscan.reader.data.local.entity.ParagraphEntity(
                        id = "vi_para_1",
                        pageId = viPage.id,
                        orderIndex = 0,
                        text = "QUYẾT ĐỊNH phê duyệt dự án nâng cấp SmartScan Reader năm 2026."
                    )
                ),
                sentences = emptyList(),
                status = OcrStatus.DONE,
                source = OcrSource.MLKIT
            )
            val viHits = ocrRepo.searchContent(rawQuery = "quyet dinh", selectedFolder = "Hành chính")
            assertTrue("FTS4 should match unaccented Vietnamese query inside folder", viHits.any { it.documentId == viDoc.id })

            // v2.3.0: Split & Insert PDF
            val docForSplit = docRepo.saveScannedDocument(
                title = "Split Source",
                pageStreamProviders = bundle.pages.map { p -> { ByteArrayInputStream(p.jpegBytes) } },
                folderName = "Tài liệu"
            ).getOrThrow()
            assertEquals(2, docForSplit.pageCount)
            val splitOut = docRepo.splitDocument(
                sourceDocumentId = docForSplit.id,
                selectedPageIndices = listOf(1),
                newTitle = "Split Page 2",
                folderName = "Tài liệu",
                removeFromSource = false
            ).getOrThrow()
            assertEquals(1, splitOut.pageCount)
            assertEquals(1, countPdfPages(File(splitOut.pdfPath)))
            val inserted = docRepo.insertPagesAt(
                documentId = splitOut.id,
                insertIndex = 0,
                pageStreamProviders = listOf { ByteArrayInputStream(bundle.pages.first().jpegBytes) }
            ).getOrThrow()
            assertEquals(2, inserted.size)
            assertEquals(2, countPdfPages(File(docRepo.getDocumentById(splitOut.id)!!.pdfPath)))

            // v2.4.0: Vocab normalizedWord UNIQUE & SM-2 4-grade review
            val savedVocab = vocabRepo.saveWord(
                word = "vocabulary",
                meaning = "từ vựng",
                ipa = "/vəˈkæb.jə.ler.i/",
                contextSentence = drSentence.text,
                documentId = doc.id
            ).getOrThrow()
            assertEquals("vocabulary", savedVocab.normalizedWord)
            val sm2Good = vocabRepo.recordReview(savedVocab.id, ReviewGrade.GOOD).getOrThrow()
            assertEquals(1, sm2Good.reviewCount)
            assertEquals(3, sm2Good.intervalDays)
            val sm2Easy = vocabRepo.recordReview(savedVocab.id, ReviewGrade.EASY).getOrThrow()
            assertEquals(2, sm2Easy.reviewCount)
            assertTrue(sm2Easy.easeFactor > sm2Good.easeFactor)
            val sm2Again = vocabRepo.recordReview(savedVocab.id, ReviewGrade.AGAIN).getOrThrow()
            assertEquals(0, sm2Again.reviewCount)
            assertEquals(1, sm2Again.lapses)
            assertEquals(1, vocabRepo.count())
            val reviewed = vocabRepo.recordReview(savedVocab.id, remembered = true).getOrThrow()
            assertEquals(1, reviewed.reviewCount)

            val csvFile = VocabCsvExporter.exportToFile(vocabRepo.getAll(), exportsDir).getOrThrow()
            val csvText = csvFile.readText(StandardCharsets.UTF_8)
            assertTrue("CSV should start with UTF-8 BOM", csvText.startsWith(VocabCsvExporter.UTF8_BOM))
            assertTrue(csvText.contains("vocabulary"))
            assertTrue(csvText.contains("từ vựng"))
        } finally {
            mlKitEngine.close()
            db.close()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun backupRestore_roomForeignKeySafety_themeSettings_and_updateChecker() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sourceDb = inMemoryDb()
        val targetDb = inMemoryDb()
        val dataStore = SettingsDataStore(context)
        val originalSettings = dataStore.getSettings()
        try {
            // Seed source DB with a real parent document + vocab + translation cache
            sourceDb.documentDao().upsertDocument(
                DocumentEntity(
                    id = "source-doc-1",
                    title = "Source Backup Doc",
                    pdfPath = "/tmp/source.pdf",
                    coverImagePath = "/tmp/source.jpg",
                    pageCount = 1,
                    sourceType = SourceType.SCAN,
                    folderName = "",
                    createdAt = 5_000L,
                    updatedAt = 5_000L
                )
            )
            sourceDb.vocabDao().upsert(
                VocabEntity(
                    id = "bk-v1",
                    word = "eloquent",
                    meaning = "hùng hồn",
                    ipa = "/ˈel.ə.kwənt/",
                    contextSentence = "An eloquent speech.",
                    documentId = "source-doc-1",
                    createdAt = 10_000L,
                    reviewCount = 2,
                    nextReviewAt = 50_000L
                )
            )
            sourceDb.translationDao().upsert(
                TranslationCacheEntity(
                    hashKey = "bk-h1",
                    sourceText = "Practice makes progress.",
                    contextHash = "",
                    translatedText = "Luyện tập tạo nên tiến bộ.",
                    explanationJson = null,
                    provider = "MLKIT",
                    updatedAt = 20_000L
                )
            )

            // Seed target DB with an existing word that must NOT be overwritten
            targetDb.vocabDao().upsert(
                VocabEntity(
                    id = "local-existing",
                    word = "Eloquent",
                    meaning = "nghĩa đang dùng",
                    createdAt = 99_000L,
                    reviewCount = 4,
                    nextReviewAt = 100_000L
                )
            )
            sourceDb.vocabDao().upsert(
                VocabEntity(
                    id = "bk-v2",
                    word = "meticulous",
                    meaning = "tỉ mỉ",
                    documentId = "source-doc-1",
                    createdAt = 30_000L,
                    reviewCount = 1,
                    nextReviewAt = 60_000L
                )
            )

            val exporter = BackupRestoreManager(
                vocabDao = sourceDb.vocabDao(),
                translationDao = sourceDb.translationDao(),
                settingsProvider = {
                    AppSettings(
                        geminiApiKey = "AIza-SECRET-NOT-IN-BACKUP",
                        themeMode = ThemeMode.DARK,
                        readerTheme = ReaderTheme.SEPIA
                    )
                },
                settingsApplier = { _, _ -> false }
            )
            val zipOut = ByteArrayOutputStream()
            val exportSummary = exporter.exportToStream(zipOut, includeApiKey = false).getOrThrow()
            assertFalse(exportSummary.includesApiKey)
            assertEquals(2, exportSummary.vocabCount)
            assertEquals(1, exportSummary.translationCacheCount)

            val restorer = BackupRestoreManager(
                vocabDao = targetDb.vocabDao(),
                translationDao = targetDb.translationDao(),
                settingsProvider = { originalSettings },
                settingsApplier = { backup, restoreApiKey ->
                    BackupRestoreManager.applySettingsBackup(dataStore, backup, restoreApiKey)
                },
                documentExists = { docId -> targetDb.documentDao().getDocumentById(docId) != null }
            )
            val restoreSummary = restorer.restoreFromStream(ByteArrayInputStream(zipOut.toByteArray())).getOrThrow()
            assertEquals(1, restoreSummary.vocabAdded)
            assertEquals(1, restoreSummary.vocabSkipped)
            assertEquals(1, restoreSummary.translationCacheAdded)
            assertTrue(restoreSummary.settingsRestored)
            assertFalse(restoreSummary.apiKeyRestored)

            // Xác minh FK safety + giữ nguyên từ hiện có + áp dụng ThemeMode/ReaderTheme
            val kept = targetDb.vocabDao().findByWordIgnoreCase("eloquent")!!
            assertEquals("nghĩa đang dùng", kept.meaning)
            assertEquals(4, kept.reviewCount)

            val added = targetDb.vocabDao().getById("bk-v2")!!
            assertEquals("meticulous", added.word)
            assertNull(added.documentId)

            val updatedSettings = dataStore.getSettings()
            assertEquals(ThemeMode.DARK, updatedSettings.themeMode)
            assertEquals(ReaderTheme.SEPIA, updatedSettings.readerTheme)

            // Kiểm tra AppVersionComparator & AppUpdateChecker không crash
            assertTrue(AppVersionComparator.isNewer(latestTag = "v9.9.9", currentVersion = BuildConfig.VERSION_NAME))
            val updateResult = AppUpdateChecker().checkLatestRelease(
                currentVersion = BuildConfig.VERSION_NAME,
                supportedAbis = Build.SUPPORTED_ABIS.toList()
            )
            assertTrue(
                updateResult is UpdateCheckResult.UpToDate ||
                    updateResult is UpdateCheckResult.UpdateAvailable ||
                    updateResult is UpdateCheckResult.Error
            )
        } finally {
            dataStore.setThemeMode(originalSettings.themeMode)
            dataStore.setReaderTheme(originalSettings.readerTheme)
            sourceDb.close()
            targetDb.close()
        }
    }

    @Test
    fun ttsQueriesAndEngineDetection_workOnAndroid14() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = context.packageManager
        val intent = Intent("android.intent.action.TTS_SERVICE")
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(intent, 0)
        }
        // Xác minh <queries> hoạt động trên API 34 (không throw SecurityException)
        assertNotNull(resolved)

        val manager = EnglishTtsManager(context)
        try {
            manager.refreshEngines()
            manager.ensureInitialized()
            Thread.sleep(1500)
            assertFalse(manager.state.value.isSpeaking)
        } finally {
            manager.shutdown()
        }
    }

    @Test
    fun v140ToV170_sharpText_quality_replacePage_mergeDocuments_presets_language_backupV2() = runBlocking {
        val tempRoot = newTempDir("e2e_v170")
        val db = inMemoryDb()
        try {
            val repo = DocumentRepository(
                documentDao = db.documentDao(),
                documentsRootDir = File(tempRoot, "documents")
            )
            val bundle = SampleDocumentGenerator().generateSampleEnglishDocument()
            val docA = repo.saveScannedDocument(
                title = "261221_Sample Doc A",
                pageStreamProviders = bundle.pages.map { page -> { ByteArrayInputStream(page.jpegBytes) } },
                folderName = "Học tập",
                initialFilter = PageFilter.SHARP_TEXT,
                autoDeskew = true,
                qualityPreset = PdfQualityPreset.STANDARD
            ).getOrThrow()

            val pagesA = repo.getPages(docA.id)
            assertEquals(2, pagesA.size)
            assertEquals(PageFilter.SHARP_TEXT.name, pagesA[0].filterType)
            assertTrue("Quality score should be analyzed", pagesA[0].qualityScore in 0..100)
            val directQuality = ImageQualityAnalyzer.analyzeFile(File(pagesA[0].imagePath))
            assertNotNull(directQuality)
            assertTrue(directQuality!!.score in 0..100)

            // Test replacePage + PdfQualityPreset COMPACT vs HIGH
            val replaced = repo.replacePage(
                documentId = docA.id,
                pageId = pagesA[0].id,
                newImageStreamProvider = { ByteArrayInputStream(bundle.pages[1].jpegBytes) },
                filterOverride = PageFilter.SHARP_TEXT
            ).getOrThrow()
            assertEquals(PageFilter.SHARP_TEXT.name, replaced.filterType)
            assertTrue(File(replaced.imagePath).exists())

            val compactPdf = File(tempRoot, "compact.pdf")
            val highPdf = File(tempRoot, "high.pdf")
            repo.exportCompressedPdf(docA.id, compactPdf, PdfQualityPreset.COMPACT).getOrThrow()
            repo.exportCompressedPdf(docA.id, highPdf, PdfQualityPreset.HIGH).getOrThrow()
            assertEquals(2, countPdfPages(compactPdf))
            assertEquals(2, countPdfPages(highPdf))
            assertTrue("Compact PDF should exist", compactPdf.length() > 0L)

            // Test mergeDocuments (v1.7.0): gộp docA (2 trang) + docB (1 trang) -> 3 trang, giữ nguyên bản gốc
            val docB = repo.saveScannedDocument(
                title = "261221_Sample Doc B",
                pageStreamProviders = listOf { ByteArrayInputStream(bundle.pages[0].jpegBytes) },
                folderName = "Công việc",
                initialFilter = PageFilter.ORIGINAL
            ).getOrThrow()

            val merged = repo.mergeDocuments(
                documentIds = listOf(docA.id, docB.id),
                newTitle = "261221_Gop 2 tai lieu",
                folderName = "Tổng hợp",
                qualityPreset = PdfQualityPreset.STANDARD
            ).getOrThrow()
            assertEquals(3, merged.pageCount)
            assertEquals("Tổng hợp", merged.folderName)
            assertEquals(3, countPdfPages(File(merged.pdfPath)))
            assertEquals(2, repo.getDocumentById(docA.id)?.pageCount)
            assertEquals(1, repo.getDocumentById(docB.id)?.pageCount)

            // Test DocumentLanguageDetector (v1.7.0)
            assertEquals(
                DocumentLanguage.VI,
                DocumentLanguageDetector.detect("QUYẾT ĐỊNH Về việc phê duyệt dự án nâng cấp hạ tầng kỹ thuật năm 2026.")
            )
            assertEquals(
                DocumentLanguage.EN,
                DocumentLanguageDetector.detect("Consistent daily reading builds vocabulary naturally and strengthens comprehension.")
            )

            // Test BackupRestoreManager Schema v2 (v1.7.0) + metadata author Nguyen Hoang Cuong
            val exporter = BackupRestoreManager(
                vocabDao = db.vocabDao(),
                translationDao = db.translationDao(),
                settingsProvider = {
                    AppSettings(
                        appIconOption = AppIconOption.EMERALD_CHAMPAGNE,
                        autoEnhanceTextOnImport = true,
                        namingStripAccents = true,
                        pdfQualityPreset = PdfQualityPreset.COMPACT,
                        aiProviders = listOf(
                            AiProviderConfig(
                                id = "p-or",
                                type = AiProviderType.OPENROUTER,
                                displayName = "OpenRouter",
                                baseUrl = AiProviderType.OPENROUTER.defaultBaseUrl,
                                encryptedApiKey = "sk-or-secret-test",
                                selectedModel = "google/gemini-2.5-flash"
                            )
                        ),
                        cloudAccounts = listOf(
                            CloudAccountConfig(
                                provider = CloudProviderType.GOOGLE_DRIVE,
                                encryptedAccessToken = "oauth-secret-test",
                                defaultFolderName = "SmartScan Cloud",
                                enabled = true
                            )
                        )
                    )
                },
                settingsApplier = { _, _ -> false }
            )
            val zipOut = ByteArrayOutputStream()
            val summary = exporter.exportToStream(zipOut, includeApiKey = false).getOrThrow()
            assertEquals(BackupRestoreManager.CURRENT_SCHEMA_VERSION, summary.schemaVersion)
            assertEquals("Nguyen Hoang Cuong", summary.author)
            assertFalse(summary.includesApiKey)
            val rawZip = zipOut.toByteArray()
            val restored = exporter.restoreFromStream(ByteArrayInputStream(rawZip)).getOrThrow()
            assertEquals(BackupRestoreManager.CURRENT_SCHEMA_VERSION, restored.sourceSchemaVersion)
            assertEquals("Nguyen Hoang Cuong", restored.author)
            assertFalse(restored.apiKeyRestored)
        } finally {
            db.close()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun v180ToV200_textLessonImporter_csvImporter_and_englishLessonFilter() = runBlocking {
        val tempRoot = newTempDir("e2e_v200")
        val db = inMemoryDb()
        try {
            val importer = EnglishTextLessonImporter(
                documentDao = db.documentDao(),
                ocrDao = db.ocrDao(),
                documentsRootDir = File(tempRoot, "documents")
            )
            val longArticle = buildString {
                appendLine("# The Science of Deep Focus")
                appendLine()
                val p1 = "Dr. Sarah Jenkins at the U.S. Cognitive Lab notes that uninterrupted reading for 25 minutes strengthens memory retention dramatically. In contrast, frequent notifications cut deep comprehension nearly in half."
                val p2 = "Mr. Daniel Cole recommends building simple reading rituals: keep a paper notebook nearby, review unfamiliar expressions after each session, and revisit your saved flashcards at 1.5 day intervals."
                repeat(16) { idx ->
                    appendLine(if (idx % 2 == 0) "$p1 Section ${idx + 1}." else "$p2 Tip ${idx + 1}.")
                    appendLine()
                }
            }

            val doc = importer.importFromStream(
                inputStream = ByteArrayInputStream("\uFEFF$longArticle".toByteArray(StandardCharsets.UTF_8)),
                sourceFileName = "deep_focus_lesson.md"
            ).getOrThrow()

            assertEquals("deep focus lesson", doc.title)
            assertEquals(EnglishTextLessonImporter.DEFAULT_ENGLISH_FOLDER, doc.folderName)
            assertTrue("Long lesson should split into >= 2 pages, got ${doc.pageCount}", doc.pageCount >= 2)
            assertEquals(doc.pageCount, countPdfPages(File(doc.pdfPath)))
            assertTrue(File(doc.coverImagePath).exists())
            assertEquals("page_001.jpg", File(doc.coverImagePath).name)

            val pages = db.documentDao().getPagesByDocument(doc.id)
            assertEquals(doc.pageCount, pages.size)
            pages.forEach { page ->
                assertEquals(OcrStatus.DONE, page.ocrStatus)
                assertEquals(OcrSource.TEXT_IMPORT, page.ocrSource)
                val paras = db.ocrDao().getParagraphsForPage(page.id)
                assertTrue("Page ${page.pageIndex} should have paragraphs immediately without OCR", paras.isNotEmpty())
                assertTrue(
                    "Rendered text lesson should have valid bboxes for Overlay/Read-Along",
                    OverlayCoordinateCalculator.hasAnyValidBbox(paras)
                )
            }

            val firstPageSentences = db.ocrDao().getSentencesForPage(pages.first().id)
            assertTrue(firstPageSentences.any { it.text.contains("Dr. Sarah Jenkins") })

            val filtered = EnglishLessonFilter.filterEnglishLessons(
                documents = listOf(doc),
                leadTextByDocumentId = emptyMap()
            )
            assertEquals(listOf(doc.id), filtered.map { it.id })

            // Vocab CSV / TSV Import E2E
            val vocabRepo = VocabRepository(vocabDao = db.vocabDao())
            vocabRepo.saveWord("Resilient", "kiên cường").getOrThrow()

            val csvContent = "\uFEFFword,meaning,ipa,context\r\n" +
                "\"resilient\",\"bền bỉ\",\"/rɪˈzɪl.jənt/\",\"Duplicate word\"\r\n" +
                "\"ubiquitous\",\"có mặt khắp nơi\",\"/juːˈbɪk.wɪ.təs/\",\"Smartphones, sadly, are ubiquitous.\"\r\n" +
                "\"eloquent\",\"hùng hồn\",\"/ˈel.ə.kwənt/\",\"An eloquent speech.\"\r\n" +
                "\"empty_meaning\",\"\",\"\",\"\"\r\n"
            val parsed = VocabCsvImporter.parseStream(
                ByteArrayInputStream(csvContent.toByteArray(StandardCharsets.UTF_8)),
                fileName = "study_deck.csv"
            ).getOrThrow()
            val importResult = vocabRepo.importVocabItems(parsed.items, parsed.invalidRowCount)
            assertEquals(2, importResult.importedCount)
            assertEquals(1, importResult.skippedDuplicateCount)
            assertEquals(1, importResult.invalidRowCount)
            assertEquals(3, vocabRepo.count())
            assertEquals("kiên cường", db.vocabDao().findByWordIgnoreCase("resilient")?.meaning)
        } finally {
            db.close()
            tempRoot.deleteRecursively()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun uiFlow_v130_ocr_sepia_readAlong_fullTextSearch_reorder_vocab_settings() {
        // v1.9.0: Nếu cài mới hoàn toàn, xác minh OnboardingModeDialog -> chọn chế độ Scan tối giản (2 tab)
        // sau đó vào Cài đặt bật Add-on Học Tiếng Anh -> 3 tab (Thư viện | Học TA | Cài đặt)
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("Chào mừng đến với SmartScan").fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithText("SmartScan Reader").fetchSemanticsNodes().isNotEmpty()
        }
        if (composeRule.onAllNodesWithText("Chào mừng đến với SmartScan").fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onNodeWithText("Chỉ dùng Scan & Quản lý hồ sơ").assertIsDisplayed().performClick()
            composeRule.waitUntilAtLeastOneExists(hasText("SmartScan Reader"), timeoutMillis = 10_000)
            composeRule.onNodeWithText("Thư viện").assertIsDisplayed()
            composeRule.onNodeWithText("Cài đặt").assertIsDisplayed()
            assertTrue(
                "Học TA tab should be hidden in Scan-only mode",
                composeRule.onAllNodesWithText("Học TA").fetchSemanticsNodes().isEmpty()
            )
            composeRule.onNodeWithText("Cài đặt").performClick()
            composeRule.waitUntilAtLeastOneExists(hasText("Tiện ích mở rộng (Add-ons)"), timeoutMillis = 10_000)
            composeRule.onNodeWithContentDescription("Tiện ích Học Tiếng Anh")
                .performScrollTo()
                .assertIsOff()
                .performClick()
            composeRule.waitUntilAtLeastOneExists(hasText("Học TA"), timeoutMillis = 10_000)
            composeRule.onNodeWithContentDescription("Tiện ích Học Tiếng Anh").assertIsOn()
            composeRule.onNodeWithText("Thư viện").performClick()
            composeRule.waitUntilAtLeastOneExists(hasText("SmartScan Reader"), timeoutMillis = 10_000)
        } else {
            // Đảm bảo màn hình chính hiển thị đúng khi đã hoàn tất onboarding trước đó
            composeRule.waitUntilAtLeastOneExists(hasText("SmartScan Reader"), timeoutMillis = 15_000)
            composeRule.onNodeWithText("Thư viện").assertIsDisplayed()
            composeRule.onNodeWithText("Cài đặt").assertIsDisplayed()
            if (composeRule.onAllNodesWithText("Học TA").fetchSemanticsNodes().isEmpty()) {
                composeRule.onNodeWithText("Cài đặt").performClick()
                composeRule.waitUntilAtLeastOneExists(hasText("Tiện ích mở rộng (Add-ons)"), timeoutMillis = 10_000)
                composeRule.onNodeWithContentDescription("Tiện ích Học Tiếng Anh").performScrollTo().performClick()
                composeRule.waitUntilAtLeastOneExists(hasText("Học TA"), timeoutMillis = 10_000)
                composeRule.onNodeWithText("Thư viện").performClick()
                composeRule.waitUntilAtLeastOneExists(hasText("SmartScan Reader"), timeoutMillis = 10_000)
            }
        }
        composeRule.onNodeWithText("Học TA").assertIsDisplayed()

        // v2.0.0: Kiểm thử Trung tâm Học Tiếng Anh -> Dán đoạn văn tạo bài học tức thì mở thẳng Reader
        composeRule.onNodeWithText("Học TA").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Học Tiếng Anh"), timeoutMillis = 10_000)
        composeRule.onNodeWithText("Bài học").assertIsDisplayed()
        composeRule.onNodeWithText("Từ vựng").assertIsDisplayed()
        composeRule.onNodeWithText("Flashcard").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Thêm bài học đầu tiên").fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithText("Thêm bài học", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Thêm bài học", useUnmergedTree = true).assertExists()
        if (composeRule.onAllNodesWithText("Thêm bài học đầu tiên").fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onNodeWithText("Thêm bài học đầu tiên").performClick()
        } else {
            composeRule.onNodeWithText("Thêm bài học", useUnmergedTree = true).performClick()
        }
        composeRule.waitUntilAtLeastOneExists(hasText("Nhập từ URL bài báo tiếng Anh"), timeoutMillis = 5_000)
        composeRule.waitUntilAtLeastOneExists(hasText("Dán đoạn văn tiếng Anh"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("Dán đoạn văn tiếng Anh").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Tiêu đề bài học (tùy chọn)"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("Tiêu đề bài học (tùy chọn)").performTextInput("E2E Pasted Lesson")
        composeRule.onNodeWithText("Nội dung tiếng Anh *").performTextInput(
            "Consistent reading strengthens vocabulary every day. Dr. Sarah Jenkins recommends 20 minutes of focused practice."
        )
        composeRule.onNodeWithText("Tạo bài học").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Copy trang"), timeoutMillis = 20_000)
        composeRule.waitUntilAtLeastOneExists(hasText("Văn bản gốc", substring = true), timeoutMillis = 10_000)

        // Xác minh Overlay & Read-Along hoạt động trực tiếp trên bài học văn bản không cần OCR
        composeRule.onNodeWithText("Ảnh/PDF").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Overlay"), timeoutMillis = 10_000)
        composeRule.onNodeWithText("Overlay").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Đang tương tác"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("Nghe trực tiếp").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Chế độ Nghe trực tiếp (Read-Along)"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("Đang tương tác").performClick()
        composeRule.onNodeWithContentDescription("Quay lại").performClick()

        composeRule.waitUntilAtLeastOneExists(hasText("E2E Pasted Lesson"), timeoutMillis = 10_000)
        composeRule.onNodeWithText("Từ vựng").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Nhập CSV / TSV"), timeoutMillis = 5_000)
        composeRule.onNodeWithContentDescription("Nhập CSV/TSV").assertIsDisplayed()

        // v2.4.0: Thêm 1 từ thủ công -> kiểm tra thống kê học tập & Flashcard SM-2 4 nút (Quên / Khó / Tốt / Dễ)
        composeRule.onNodeWithContentDescription("Thêm từ vựng").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Thêm từ vựng mới"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("Từ / cụm từ tiếng Anh *").performTextInput("resilient")
        composeRule.onNodeWithText("Nghĩa tiếng Việt *").performTextInput("kiên cường")
        composeRule.onNodeWithText("Lưu từ").performClick()
        // Chờ lưu từ xong và tiến clock qua SnackbarDuration.Short (4s) để snackbar "Đã thêm từ ..." ẩn hẳn, tránh phủ lên hàng nút SM-2 phía dưới
        composeRule.waitUntilAtLeastOneExists(hasText("Đã thêm từ", substring = true), timeoutMillis = 5_000)
        composeRule.waitUntilAtLeastOneExists(hasText("Đến hạn"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("Đã thuộc").assertIsDisplayed()
        composeRule.onNodeWithText("Chuỗi ôn").assertIsDisplayed()
        composeRule.mainClock.advanceTimeBy(6_000L)
        composeRule.waitForIdle()
        composeRule.waitUntilDoesNotExist(hasText("Đã thêm từ", substring = true), timeoutMillis = 15_000)

        composeRule.onNodeWithText("Flashcard", substring = true).performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Quên"), timeoutMillis = 10_000)
        composeRule.onNodeWithText("Khó").assertIsDisplayed()
        composeRule.onNodeWithText("Tốt").assertIsDisplayed()
        composeRule.onNodeWithText("Dễ").assertIsDisplayed()
        composeRule.onNodeWithText("Tốt").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Tuyệt vời! Đã hoàn thành phiên ôn"), timeoutMillis = 15_000)

        composeRule.onNodeWithText("Thư viện").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("SmartScan Reader"), timeoutMillis = 10_000)

        // Đợi danh sách/empty state tải xong trước khi thao tác
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("Tạo tài liệu mẫu (English)").fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithText("tài liệu", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        // Tạo tài liệu mẫu từ Empty State hoặc menu góc trên
        val emptyBtnExists = composeRule
            .onAllNodesWithText("Tạo tài liệu mẫu (English)")
            .fetchSemanticsNodes()
            .isNotEmpty()
        if (emptyBtnExists) {
            composeRule.onNodeWithText("Tạo tài liệu mẫu (English)").performClick()
        } else {
            composeRule.onNodeWithContentDescription("Tùy chọn thư viện").performClick()
            composeRule.waitUntilAtLeastOneExists(hasText("Tạo tài liệu mẫu (English)"), timeoutMillis = 5_000)
            composeRule.onNodeWithText("Tạo tài liệu mẫu (English)").performClick()
        }

        // Đợi mở DocumentDetailScreen
        composeRule.waitUntilAtLeastOneExists(hasText("Ảnh/PDF"), timeoutMillis = 30_000)
        composeRule.onNodeWithText("Reader").assertIsDisplayed()
        composeRule.onNodeWithText("Overlay").assertIsDisplayed()

        // Chuyển sang Reader & chạy OCR toàn bộ 2 trang (đợi hộp thoại tiến trình đóng hoàn toàn để đảm bảo Trang 2 cũng OCR xong)
        composeRule.onNodeWithText("Reader").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("OCR toàn bộ (2 trang)"), timeoutMillis = 10_000)
        composeRule.onNodeWithText("OCR toàn bộ (2 trang)").performClick()

        // Đợi OCR hoàn tất cả 2 trang và hiển thị kết quả ML Kit Offline (kèm ngôn ngữ EN) + nút Tóm tắt v1.7.0
        composeRule.waitUntilAtLeastOneExists(hasText("ML Kit Offline", substring = true), timeoutMillis = 40_000)
        composeRule.waitUntilDoesNotExist(hasText("Đang nhận dạng chữ", substring = true), timeoutMillis = 45_000)
        composeRule.onNodeWithText("Copy trang").assertExists()
        composeRule.onNodeWithText("Tóm tắt").assertExists()

        // Kiểm tra nút chuyển trang hoạt động ngay trong ReaderPane (không cần quay về PDF)
        composeRule.onNodeWithContentDescription("Trang sau").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Tr.2/2"), timeoutMillis = 5_000)
        composeRule.onNodeWithContentDescription("Trang trước").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Tr.1/2"), timeoutMillis = 5_000)

        // Bật/tắt nhanh chế độ giấy vàng Sepia trên thanh công cụ ReaderPane (chờ DataStore emit)
        composeRule.onNodeWithText("Sepia").performScrollTo().performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Sepia") and isSelected(), timeoutMillis = 5_000)
        // Đưa về Mặc định để không ảnh hưởng kiểm tra kế tiếp
        composeRule.onNodeWithText("Sepia").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Sepia") and isNotSelected(), timeoutMillis = 5_000)

        // Quay lại Ảnh/PDF, bật Overlay -> kiểm tra chế độ Read-Along ("Nghe trực tiếp")
        composeRule.onNodeWithText("Ảnh/PDF").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Overlay"), timeoutMillis = 10_000)
        composeRule.onNodeWithText("Overlay").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Đang tương tác"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("Nghe trực tiếp").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Chế độ Nghe trực tiếp (Read-Along)"), timeoutMillis = 5_000)

        // Tắt Overlay -> quay lại Thư viện kiểm thử Full-Text Search nhảy thẳng tới Trang 2 ("Daniel Cole")
        composeRule.onNodeWithText("Đang tương tác").performClick()
        composeRule.onNodeWithContentDescription("Quay lại").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("SmartScan Reader"), timeoutMillis = 10_000)
        composeRule.onNode(hasSetTextAction()).performTextInput("Daniel Cole")
        composeRule.waitUntilAtLeastOneExists(
            hasText("Khớp trong nội dung tài liệu (", substring = true),
            timeoutMillis = 10_000
        )
        composeRule.onAllNodesWithText("Trang 2", substring = true).onFirst().performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Trang 2 / 2"), timeoutMillis = 10_000)

        // Kiểm tra menu PDF Pro (v2.3.0-v2.8.0) & sheet Sắp xếp trang 3 cột (v2.8.0): đưa Trang 2 lên đầu -> Lưu thứ tự
        composeRule.onNodeWithContentDescription("Thêm tùy chọn").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Sắp xếp thứ tự trang"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("AI Trích bảng", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("AI Quét danh thiếp", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Chèn trang vào vị trí...").assertIsDisplayed()
        composeRule.onNodeWithText("Tách trang PDF...").assertIsDisplayed()
        composeRule.onNodeWithText("Ký tên / Điền chữ / Che bảo mật...").assertIsDisplayed()
        composeRule.onNodeWithText("Sắp xếp thứ tự trang").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Sắp xếp trang"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("Chọn nhiều").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Di chuyển trang 2 lên").performClick()
        composeRule.onNodeWithText("Lưu thứ tự").performClick()
        composeRule.waitUntilAtLeastOneExists(
            hasText("Đã sắp xếp lại thứ tự trang", substring = true),
            timeoutMillis = 10_000
        )

        // Kiểm tra bảng Xuất / Chia sẻ đủ 4 định dạng + Watermark/Mật khẩu PDF + Ảnh dài Zalo (v2.5-v2.8)
        composeRule.onNodeWithContentDescription("Xuất / Chia sẻ").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Searchable PDF", substring = true), timeoutMillis = 5_000)
        composeRule.onNodeWithText("Tùy chọn trang, Watermark & Mật khẩu PDF").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Xuất ảnh JPG & Ảnh dài (Zalo)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("PDF gốc").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("PDF Song ngữ Anh – Việt").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("File văn bản (.txt)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Đóng").performScrollTo().performClick()

        // Quay lại Thư viện -> xóa từ khóa tìm kiếm -> kiểm tra chế độ Chọn nhiều (v1.7.0)
        composeRule.onNodeWithContentDescription("Quay lại").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("SmartScan Reader"), timeoutMillis = 10_000)
        composeRule.onNodeWithContentDescription("Xóa tìm kiếm").performClick()

        composeRule.waitUntilAtLeastOneExists(hasText("tài liệu", substring = true), timeoutMillis = 10_000)
        composeRule.onNodeWithContentDescription("Chọn nhiều").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Đã chọn 0"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("Gộp PDF").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Thoát chọn nhiều").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("SmartScan Reader"), timeoutMillis = 5_000)

        composeRule.onNodeWithText("Học TA").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Học Tiếng Anh"), timeoutMillis = 10_000)
        composeRule.onNodeWithText("Bài học").assertIsDisplayed()
        composeRule.onNodeWithText("Từ vựng").assertIsDisplayed()
        composeRule.onNodeWithText("Flashcard").assertIsDisplayed()

        composeRule.onNodeWithText("Cài đặt").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Tiện ích mở rộng (Add-ons)"), timeoutMillis = 10_000)
        if (BuildConfig.HAS_OFFLINE_TRANSLATE) {
            composeRule.onNodeWithText("Dịch Offline Anh – Việt (ML Kit)").performScrollTo().assertIsDisplayed()
        } else {
            composeRule.onNodeWithText("Bản Siêu nhẹ (dịch qua AI Online)").performScrollTo().assertIsDisplayed()
        }
        composeRule.onNodeWithText("Giao diện ứng dụng").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Giấy vàng Sepia").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Bảo mật & Khóa ứng dụng").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("WebDAV (NAS / Nextcloud)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Sao lưu & Khôi phục").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Định dạng: Schema v${BackupRestoreManager.CURRENT_SCHEMA_VERSION} • ${BackupRestoreManager.DEFAULT_AUTHOR}").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Cập nhật ứng dụng").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Designed & Crafted by Nguyen Hoang Cuong").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            .onFirst()
            .performScrollTo()
            .assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun incomingShare_sendImage_sendPdf_viewPdf_textShare_and_oauthCallback_doNotHang(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = context.applicationContext as SmartScanApp
        val exportsRoot = File(context.cacheDir, "exports").apply { mkdirs() }
        val tempDir = File(exportsRoot, "e2e_share_v210_${UUID.randomUUID()}").apply { mkdirs() }
        val docIdsBefore = app.container.documentRepository.observeAllDocuments().first().map { it.id }.toSet()
        val sampleDb = inMemoryDb()

        try {
            val sampleBundle = SampleDocumentGenerator().generateSampleEnglishDocument()
            val sampleImage = File(tempDir, "shared_page.jpg").apply {
                writeBytes(sampleBundle.pages.first().jpegBytes)
            }
            val sampleDocRepo = DocumentRepository(
                documentDao = sampleDb.documentDao(),
                documentsRootDir = File(tempDir, "pdf_gen")
            )
            val savedPdfDoc = sampleDocRepo.saveScannedDocument(
                title = "SharedE2EPdf",
                pageStreamProviders = listOf { ByteArrayInputStream(sampleBundle.pages.first().jpegBytes) },
                initialFilter = PageFilter.ORIGINAL
            ).getOrThrow()
            val samplePdf = File(tempDir, "shared_contract.bin").apply {
                writeBytes(File(savedPdfDoc.pdfPath).readBytes())
            }

            // Đảm bảo Activity sẵn sàng (đóng onboarding nếu có).
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithText("Chào mừng đến với SmartScan").fetchSemanticsNodes().isNotEmpty() ||
                    composeRule.onAllNodesWithText("SmartScan Reader").fetchSemanticsNodes().isNotEmpty()
            }
            if (composeRule.onAllNodesWithText("Chào mừng đến với SmartScan").fetchSemanticsNodes().isNotEmpty()) {
                composeRule.onNodeWithText("Chỉ dùng Scan & Quản lý hồ sơ").performClick()
                composeRule.waitUntilAtLeastOneExists(hasText("SmartScan Reader"), timeoutMillis = 10_000)
            }

            fun dispatchNewIntent(intent: Intent) {
                instrumentation.runOnMainSync {
                    instrumentation.callActivityOnNewIntent(composeRule.activity, intent)
                }
            }

            // 1. ACTION_SEND ảnh -> mở IncomingShareSheet, không treo BusyProgressDialog
            val sendImageIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, Uri.fromFile(sampleImage))
            }
            dispatchNewIntent(sendImageIntent)
            composeRule.waitUntilAtLeastOneExists(hasText("Nhận 1 ảnh chia sẻ"), timeoutMillis = 15_000)
            composeRule.waitUntilDoesNotExist(hasText("Đang nhận tệp chia sẻ..."), timeoutMillis = 5_000)
            composeRule.onNodeWithText("Hủy").performClick()
            composeRule.waitUntilDoesNotExist(hasText("Nhận 1 ảnh chia sẻ"), timeoutMillis = 5_000)

            // 2. Re-share cùng 1 URI ảnh trong cùng phiên singleTop -> không bị fingerprint chặn!
            dispatchNewIntent(sendImageIntent)
            composeRule.waitUntilAtLeastOneExists(hasText("Nhận 1 ảnh chia sẻ"), timeoutMillis = 15_000)
            composeRule.onNodeWithText("Hủy").performClick()
            composeRule.waitUntilDoesNotExist(hasText("Nhận 1 ảnh chia sẻ"), timeoutMillis = 5_000)

            // 3. ACTION_SEND PDF với MIME generic application/octet-stream (sniff %PDF-) -> nhập thành công
            val sendPdfOctetIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, Uri.fromFile(samplePdf))
            }
            dispatchNewIntent(sendPdfOctetIntent)
            composeRule.waitUntilAtLeastOneExists(hasText("Nhận file PDF chia sẻ"), timeoutMillis = 15_000)
            composeRule.waitUntilDoesNotExist(hasText("Đang nhận tệp chia sẻ..."), timeoutMillis = 5_000)
            composeRule.onNodeWithText("Nhập PDF").performClick()
            composeRule.waitUntil(timeoutMillis = 35_000) {
                composeRule.onAllNodesWithText("Lưu & Mở xem").fetchSemanticsNodes().isNotEmpty() ||
                    composeRule.onAllNodesWithText("Ảnh/PDF").fetchSemanticsNodes().isNotEmpty()
            }
            if (composeRule.onAllNodesWithText("Lưu & Mở xem").fetchSemanticsNodes().isNotEmpty()) {
                composeRule.onNodeWithText("Lưu & Mở xem").performScrollTo().performClick()
            }
            composeRule.waitUntilDoesNotExist(hasText("Hoàn tất & Chọn nơi lưu"), timeoutMillis = 15_000)
            composeRule.waitUntilAtLeastOneExists(hasText("Ảnh/PDF"), timeoutMillis = 20_000)
            composeRule.waitUntilDoesNotExist(hasText("Đang nhập file PDF chia sẻ..."), timeoutMillis = 10_000)
            composeRule.onNodeWithContentDescription("Quay lại").performClick()
            composeRule.waitUntilAtLeastOneExists(hasText("SmartScan Reader"), timeoutMillis = 10_000)

            // 4. ACTION_VIEW PDF -> mở IncomingShareSheet sạch rồi hủy
            val viewPdfIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.fromFile(samplePdf), "application/pdf")
            }
            dispatchNewIntent(viewPdfIntent)
            composeRule.waitUntilAtLeastOneExists(hasText("Nhận file PDF chia sẻ"), timeoutMillis = 15_000)
            composeRule.onNodeWithText("Hủy").performClick()
            composeRule.waitUntilDoesNotExist(hasText("Nhận file PDF chia sẻ"), timeoutMillis = 5_000)

            // 5. ACTION_SEND text/plain -> gợi ý tạo bài học StudyHub
            val sendTextIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Shared English Note")
                putExtra(Intent.EXTRA_TEXT, "Reading every day builds strong English vocabulary.")
            }
            dispatchNewIntent(sendTextIntent)
            composeRule.waitUntilAtLeastOneExists(hasText("Nhận văn bản chia sẻ"), timeoutMillis = 15_000)
            composeRule.onNodeWithText("Hủy").performClick()
            composeRule.waitUntilDoesNotExist(hasText("Nhận văn bản chia sẻ"), timeoutMillis = 5_000)

            // 6. OAuth 2.0 redirect callback -> không treo hộp thoại loading
            val oauthIntent = Intent(Intent.ACTION_VIEW).apply {
                data = Uri.parse("com.smartscan.reader:/oauth2redirect/gdrive?error=access_denied&error_description=cancelled")
            }
            dispatchNewIntent(oauthIntent)
            composeRule.waitUntilDoesNotExist(
                hasText("Đang hoàn tất liên kết tài khoản Cloud..."),
                timeoutMillis = 15_000
            )
            composeRule.onNodeWithText("SmartScan Reader").assertIsDisplayed()
            composeRule.waitForIdle()
        } finally {
            val currentDocIds = runCatching {
                app.container.documentRepository.observeAllDocuments().first().map { it.id }
            }.getOrDefault(emptyList())
            (currentDocIds.toSet() - docIdsBefore).forEach { docId ->
                runCatching { app.container.documentRepository.deleteDocument(docId) }
            }
            sampleDb.close()
            tempDir.deleteRecursively()
            composeRule.waitForIdle()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun documentDetail_recreate_preservesCurrentPage_and_zoomTapWorks(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context.applicationContext as SmartScanApp
        val sampleBundle = SampleDocumentGenerator().generateSampleEnglishDocument()
        val createdDoc = app.container.documentRepository.saveScannedDocument(
            title = "E2E_Recreate_${UUID.randomUUID().toString().take(6)}",
            pageStreamProviders = sampleBundle.pages.map { page -> { ByteArrayInputStream(page.jpegBytes) } },
            folderName = "",
            initialFilter = PageFilter.ORIGINAL
        ).getOrThrow()

        try {
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithText("Chào mừng đến với SmartScan").fetchSemanticsNodes().isNotEmpty() ||
                    composeRule.onAllNodesWithText("SmartScan Reader").fetchSemanticsNodes().isNotEmpty()
            }
            if (composeRule.onAllNodesWithText("Chào mừng đến với SmartScan").fetchSemanticsNodes().isNotEmpty()) {
                composeRule.onNodeWithText("Chỉ dùng Scan & Quản lý hồ sơ").performClick()
                composeRule.waitUntilAtLeastOneExists(hasText("SmartScan Reader"), timeoutMillis = 10_000)
            }

            composeRule.waitUntilAtLeastOneExists(hasText(createdDoc.title), timeoutMillis = 15_000)
            composeRule.onNodeWithText(createdDoc.title).performClick()
            composeRule.waitUntilAtLeastOneExists(hasText("Trang 1 / 2"), timeoutMillis = 15_000)

            // Chạy OCR trước để có dữ liệu bbox cho Overlay
            composeRule.onNodeWithText("Reader").performClick()
            composeRule.waitUntilAtLeastOneExists(hasText("OCR toàn bộ (2 trang)"), timeoutMillis = 10_000)
            composeRule.onNodeWithText("OCR toàn bộ (2 trang)").performClick()
            composeRule.waitUntilAtLeastOneExists(hasText("ML Kit Offline", substring = true), timeoutMillis = 40_000)
            composeRule.waitUntilDoesNotExist(hasText("Đang nhận dạng chữ", substring = true), timeoutMillis = 45_000)
            composeRule.onNodeWithText("Ảnh/PDF").performClick()
            composeRule.waitUntilAtLeastOneExists(hasText("Trang 1 / 2"), timeoutMillis = 10_000)

            // Chuyển sang trang 2 qua thumbnail "Thu nhỏ trang 2"
            composeRule.onNodeWithContentDescription("Thu nhỏ trang 2").performClick()
            composeRule.waitUntilAtLeastOneExists(hasText("Trang 2 / 2"), timeoutMillis = 10_000)

            // Double-tap phóng to rồi double-tap thu nhỏ không crash & Overlay vẫn tương tác được
            composeRule.onNodeWithContentDescription("Trang 2", useUnmergedTree = true).performTouchInput {
                doubleClick()
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("Trang 2", useUnmergedTree = true).performTouchInput {
                doubleClick()
            }
            composeRule.onNodeWithText("Overlay").performClick()
            composeRule.waitUntilAtLeastOneExists(hasText("Đang tương tác"), timeoutMillis = 5_000)
            composeRule.onNodeWithText("Đang tương tác").performClick()

            // Recreate Activity -> vẫn phải giữ nguyên Trang 2 / 2!
            composeRule.activityRule.scenario.recreate()
            composeRule.waitUntilAtLeastOneExists(hasText("Trang 2 / 2"), timeoutMillis = 15_000)
        } finally {
            runCatching { app.container.documentRepository.deleteDocument(createdDoc.id) }
        }
    }

    @Test
    fun compactPdfWriter_rendersJpegPassthroughAnd1BitBwReadableByAndroidPdfRenderer() = runBlocking {
        val tempDir = newTempDir("compact_pdf_renderer")
        try {
            val sampleBundle = SampleDocumentGenerator().generateSampleEnglishDocument()
            val jpgPage = File(tempDir, "p1_color.jpg").apply {
                writeBytes(sampleBundle.pages.first().jpegBytes)
            }
            val bwPage = File(tempDir, "p2_bw.png")
            com.smartscan.reader.domain.scanner.ImageFilterProcessor.renderFilteredPage(
                originalFile = jpgPage,
                outputFile = bwPage,
                filter = PageFilter.BW_DOCUMENT,
                maxDimension = 1800
            )
            val outPdf = File(tempDir, "compact_mixed.pdf")
            val built = com.smartscan.reader.domain.scanner.PdfBuilder().buildPdf(
                imageFiles = listOf(jpgPage, bwPage),
                outputFile = outPdf,
                qualityPreset = PdfQualityPreset.STANDARD,
                options = com.smartscan.reader.domain.scanner.PdfExportOptions(
                    showPageNumbers = true,
                    watermarkText = "CHỈ DÙNG ĐỂ ĐỐI CHIẾU"
                )
            ).getOrThrow()

            assertTrue(built.exists() && built.length() > 0L)
            ParcelFileDescriptor.open(built, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    assertEquals(2, renderer.pageCount)
                    for (idx in 0 until renderer.pageCount) {
                        renderer.openPage(idx).use { page ->
                            val bmp = android.graphics.Bitmap.createBitmap(
                                page.width.coerceAtLeast(10),
                                page.height.coerceAtLeast(10),
                                android.graphics.Bitmap.Config.ARGB_8888
                            )
                            try {
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                assertTrue(bmp.width > 0 && bmp.height > 0)
                            } finally {
                                if (!bmp.isRecycled) bmp.recycle()
                            }
                        }
                    }
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun v250ToV280_scanPro300Dpi_bwPng_perspectiveCrop_idCard_compactPdfAes_annotations_and_trashRestore() = runBlocking {
        val tempRoot = newTempDir("e2e_v250_v280")
        val db = inMemoryDb()
        try {
            val repo = DocumentRepository(
                documentDao = db.documentDao(),
                documentsRootDir = File(tempRoot, "documents")
            )

            // 1. Tạo ảnh nguồn lớn 2600x1800 -> kiểm chứng lọc 300 DPI (maxDimension = 2480) & BW_DOCUMENT lưu .png lossless
            val hiResBmp = android.graphics.Bitmap.createBitmap(
                2600,
                1800,
                android.graphics.Bitmap.Config.ARGB_8888
            )
            val hiResJpg = File(tempRoot, "hires_src.jpg")
            try {
                val canvas = android.graphics.Canvas(hiResBmp)
                canvas.drawColor(android.graphics.Color.WHITE)
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.BLACK
                    textSize = 72f
                }
                canvas.drawText("HỒ SƠ CHUẨN IN 300 DPI - QUYẾT ĐỊNH 125", 160f, 400f, paint)
                hiResJpg.outputStream().use { out ->
                    hiResBmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 94, out)
                }
            } finally {
                if (!hiResBmp.isRecycled) hiResBmp.recycle()
            }

            val doc = repo.saveScannedDocument(
                title = "261223_QD_125_ScanPro",
                pageStreamProviders = listOf { hiResJpg.inputStream() },
                folderName = "Hành chính",
                initialFilter = PageFilter.SHARP_TEXT,
                qualityPreset = PdfQualityPreset.HIGH
            ).getOrThrow()

            val p1Sharp = repo.getPages(doc.id).single()
            assertEquals("300 DPI preset HIGH must keep 2480 px longest edge", 2480, p1Sharp.imageWidth)

            val p1Bw = repo.applyPageFilter(
                pageId = p1Sharp.id,
                filter = PageFilter.BW_DOCUMENT,
                rebuildPdfNow = true,
                qualityPreset = PdfQualityPreset.HIGH
            ).getOrThrow()
            assertTrue("BW_DOCUMENT must save lossless .png", p1Bw.imagePath.endsWith(".png", ignoreCase = true))
            assertEquals(1, countPdfPages(File(doc.pdfPath)))

            // 2. Lớp chú thích không phá hủy (v2.7.0): đặt Chữ ký PNG + TextBox + RedactBox -> đổi bộ lọc & xoay 90° KHÔNG MẤT!
            val sigFile = File(tempRoot, "sig.png")
            val sigBmp = android.graphics.Bitmap.createBitmap(240, 100, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                val c = android.graphics.Canvas(sigBmp)
                val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.BLUE
                    strokeWidth = 6f
                }
                c.drawLine(15f, 75f, 220f, 25f, p)
                sigFile.outputStream().use { sigBmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                if (!sigBmp.isRecycled) sigBmp.recycle()
            }

            val annotations = listOf(
                com.smartscan.reader.domain.scanner.PageAnnotation.ImageStamp(
                    imagePath = sigFile.absolutePath,
                    normCenterX = 0.75f,
                    normCenterY = 0.80f,
                    normWidth = 0.25f,
                    aspectRatio = 2.4f
                ),
                com.smartscan.reader.domain.scanner.PageAnnotation.TextBox(
                    text = "ĐÃ ĐỐI CHIẾU BẢN GỐC",
                    normCenterX = 0.50f,
                    normCenterY = 0.20f
                ),
                com.smartscan.reader.domain.scanner.PageAnnotation.RedactBox(
                    normCenterX = 0.35f,
                    normCenterY = 0.55f,
                    normWidth = 0.30f,
                    normHeight = 0.08f
                )
            )
            val withAnns = repo.savePageAnnotations(doc.id, p1Bw.id, annotations, PdfQualityPreset.HIGH).getOrThrow()
            assertEquals(3, com.smartscan.reader.domain.scanner.PageAnnotationsCodec.decodeAnnotations(withAnns.annotationsJson).size)

            val afterFilterChange = repo.applyPageFilter(
                pageId = withAnns.id,
                filter = PageFilter.MAGIC_COLOR,
                rebuildPdfNow = true,
                qualityPreset = PdfQualityPreset.STANDARD
            ).getOrThrow()
            assertEquals(
                "Annotations must survive filter switches",
                3,
                com.smartscan.reader.domain.scanner.PageAnnotationsCodec.decodeAnnotations(afterFilterChange.annotationsJson).size
            )

            val afterRotate = repo.rotatePage(
                pageId = afterFilterChange.id,
                clockwise = true,
                rebuildPdfNow = true,
                qualityPreset = PdfQualityPreset.STANDARD
            ).getOrThrow()
            assertEquals(90, afterRotate.rotationDegrees)
            val rotatedAnns = com.smartscan.reader.domain.scanner.PageAnnotationsCodec.decodeAnnotations(afterRotate.annotationsJson)
            assertEquals("Annotations must survive 90-degree rotation", 3, rotatedAnns.size)
            assertEquals(1, countPdfPages(File(doc.pdfPath)))

            // 3. Crop 4 góc phối cảnh (Matrix.setPolyToPoly - v2.6.0)
            val quad = com.smartscan.reader.domain.scanner.NormalizedQuad(
                topLeft = com.smartscan.reader.domain.scanner.NormalizedPoint(0.05f, 0.06f),
                topRight = com.smartscan.reader.domain.scanner.NormalizedPoint(0.95f, 0.08f),
                bottomRight = com.smartscan.reader.domain.scanner.NormalizedPoint(0.93f, 0.94f),
                bottomLeft = com.smartscan.reader.domain.scanner.NormalizedPoint(0.07f, 0.92f)
            )
            val cropped = repo.cropPagePerspective(
                documentId = doc.id,
                pageId = afterRotate.id,
                quad = quad,
                qualityPreset = PdfQualityPreset.STANDARD
            ).getOrThrow()
            assertTrue(File(cropped.imagePath).exists() && cropped.imageWidth > 100 && cropped.imageHeight > 100)
            assertEquals(1, countPdfPages(File(doc.pdfPath)))

            // 4. Ghép CCCD 2 mặt chuẩn CR-80 trên A4 + Watermark bảo mật chéo (v2.6.0)
            val idCardDoc = repo.saveIdCardDocument(
                title = "261223_CCCD_2Mat",
                frontFile = hiResJpg,
                backFile = hiResJpg,
                options = com.smartscan.reader.domain.scanner.IdCardComposeOptions(
                    filter = PageFilter.MAGIC_COLOR,
                    watermarkText = "CHỈ DÙNG ĐỂ ĐỐI CHIẾU • 23/12/2026"
                ),
                folderName = "Giấy tờ"
            ).getOrThrow()
            assertEquals(1, idCardDoc.pageCount)
            assertEquals(1, countPdfPages(File(idCardDoc.pdfPath)))

            // 5. CompactPdfWriter + Mã hóa mật khẩu AES-128 (v2.7.0)
            val lockedPdf = File(tempRoot, "locked_aes128.pdf")
            repo.exportCompressedPdf(
                documentId = idCardDoc.id,
                outputFile = lockedPdf,
                qualityPreset = PdfQualityPreset.STANDARD,
                options = com.smartscan.reader.domain.scanner.PdfExportOptions(
                    watermarkText = "BẢO MẬT",
                    userPassword = "SmartScan2026!"
                )
            ).getOrThrow()
            assertTrue(lockedPdf.exists() && lockedPdf.length() > 500L)
            val lockedHeader = String(lockedPdf.readBytes(), StandardCharsets.ISO_8859_1)
            assertTrue(lockedHeader.startsWith("%PDF-1.6"))
            assertTrue(lockedHeader.contains("/Encrypt"))
            assertTrue(lockedHeader.contains("/AESV2"))
            // Android PdfRenderer không truyền mật khẩu phải ném SecurityException chứng tỏ file đã khóa thật!
            val openLockedWithoutPw = runCatching { countPdfPages(lockedPdf) }
            assertTrue(
                "Encrypted AES-128 PDF must reject passwordless PdfRenderer with SecurityException",
                openLockedWithoutPw.exceptionOrNull() is SecurityException
            )

            // 6. Thùng rác 30 ngày (Soft Delete & Restore - v2.8.0)
            assertEquals(2, repo.getDocumentCount())
            repo.moveDocumentToTrash(idCardDoc.id).getOrThrow()
            assertEquals("Active library count must drop to 1", 1, repo.getDocumentCount())
            assertEquals(1, repo.observeTrashedCount().first())
            assertTrue("Files of trashed document must remain intact on disk", File(idCardDoc.pdfPath).exists())

            repo.restoreDocumentFromTrash(idCardDoc.id).getOrThrow()
            assertEquals("Restored document must return to active library", 2, repo.getDocumentCount())
            assertEquals(0, repo.observeTrashedCount().first())
            assertEquals(1, countPdfPages(File(idCardDoc.pdfPath)))
        } finally {
            db.close()
            tempRoot.deleteRecursively()
        }
    }
}
