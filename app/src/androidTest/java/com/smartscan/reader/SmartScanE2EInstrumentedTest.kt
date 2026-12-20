package com.smartscan.reader

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.smartscan.reader.data.local.AppDatabase
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.entity.OcrSource
import com.smartscan.reader.data.local.entity.OcrStatus
import com.smartscan.reader.data.repository.DocumentRepository
import com.smartscan.reader.data.repository.OcrRepository
import com.smartscan.reader.data.repository.VocabRepository
import com.smartscan.reader.domain.export.BilingualPdfExporter
import com.smartscan.reader.domain.export.PlainTextExporter
import com.smartscan.reader.domain.export.SearchablePdfExporter
import com.smartscan.reader.domain.export.VocabCsvExporter
import com.smartscan.reader.domain.ocr.OcrPageResult
import com.smartscan.reader.domain.ocr.OcrRunner
import com.smartscan.reader.domain.ocr.MlKitOcrEngine
import com.smartscan.reader.domain.sample.SampleDocumentGenerator
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PdfImportHelper
import com.smartscan.reader.domain.tts.EnglishTtsManager
import com.smartscan.reader.domain.viewer.OverlayCoordinateCalculator
import com.smartscan.reader.domain.viewer.ZoomTransform
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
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
    fun sampleDocument_filters_rotate_and_importPdf_workEndToEnd() = runBlocking {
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
            val firstPage = pages.first()
            val originalWidth = firstPage.imageWidth
            val originalHeight = firstPage.imageHeight

            // Chuyển qua lần lượt Magic Color, B&W, Grayscale rồi quay lại Original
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

            // Test Import PDF bằng PdfImportHelper thực tế trên PDF vừa tạo
            val importHelper = PdfImportHelper(context)
            val importedDocId = repo.newDocumentId()
            val importedResult = importHelper.importPdf(
                sourceUri = Uri.fromFile(pdfFile),
                documentId = importedDocId,
                documentDir = repo.documentDirectory(importedDocId)
            )
            assertEquals(2, importedResult.pages.size)
            val importedEntity = repo.saveImportedPdf(importedResult, folderName = "Imported").getOrThrow()
            assertEquals(2, importedEntity.pageCount)
            assertTrue(File(importedEntity.coverImagePath).exists())
        } finally {
            db.close()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun mlKitOcrOffline_extractsParagraphs_sentences_overlay_and_exports() = runBlocking {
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

            val summary = ocrRepo.runOcrForDocument(doc.id, modeOverride = OcrMode.MLKIT_OFFLINE).getOrThrow()
            assertEquals(2, summary.processedPages)
            assertEquals(0, summary.failedPages)
            assertTrue("Expected >= 6 OCR paragraphs across 2 pages, got ${summary.totalParagraphs}", summary.totalParagraphs >= 6)
            assertTrue("Expected >= 6 OCR sentences across 2 pages, got ${summary.totalSentences}", summary.totalSentences >= 6)

            val exportPages = ocrRepo.getDocumentExportPages(doc.id)
            assertEquals(2, exportPages.size)
            val page1 = exportPages.first()
            assertEquals(OcrStatus.DONE, page1.page.ocrStatus)
            assertEquals(OcrSource.MLKIT, page1.page.ocrSource)

            val allPage1Text = page1.paragraphs.joinToString("\n") { it.paragraph.text }
            assertTrue("OCR should recognize Dr. Sarah Jenkins", allPage1Text.contains("Sarah Jenkins", ignoreCase = true))
            assertTrue("OCR should recognize vocabulary", allPage1Text.contains("vocabulary", ignoreCase = true))

            // Kiểm tra không tách câu sai ở "Dr." hoặc "1.8"
            val drSentence = page1.paragraphs
                .flatMap { it.sentences }
                .firstOrNull { it.text.contains("Sarah Jenkins", ignoreCase = true) }
            assertNotNull("Should have sentence containing Sarah Jenkins", drSentence)
            assertTrue(
                "Sentence splitter should keep 'Dr. Sarah Jenkins' together: ${drSentence!!.text}",
                drSentence.text.contains("Dr.") && drSentence.text.contains("1.8")
            )

            // Kiểm tra tọa độ Overlay hợp lệ và hit-test chính xác cả khi zoom/pan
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

            // Thêm bản dịch tiếng Việt mẫu có dấu để kiểm thử xuất PDF Song ngữ & TXT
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

            // Lưu 1 từ vào sổ tay từ vựng, cập nhật lịch ôn và xuất CSV BOM
            val savedVocab = vocabRepo.saveWord(
                word = "vocabulary",
                meaning = "từ vựng",
                ipa = "/vəˈkæb.jə.ler.i/",
                contextSentence = drSentence.text,
                documentId = doc.id
            ).getOrThrow()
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
    fun ttsManager_initializesOrReportsGracefulStatus() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = EnglishTtsManager(context)
        try {
            manager.ensureInitialized()
            Thread.sleep(1500)
            // Không crash dù máy ảo có hoặc không có TTS engine voice pack
            assertFalse(manager.state.value.isSpeaking)
        } finally {
            manager.shutdown()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun uiFlow_sampleDoc_ocr_reader_overlay_export_vocab_settings() {
        // Kiểm tra tab chính hiển thị đúng
        composeRule.waitUntilAtLeastOneExists(hasText("SmartScan Reader"), timeoutMillis = 15_000)
        composeRule.onNodeWithText("Thư viện").assertIsDisplayed()
        composeRule.onNodeWithText("Từ vựng").assertIsDisplayed()
        composeRule.onNodeWithText("Cài đặt").assertIsDisplayed()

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
        composeRule.waitUntilAtLeastOneExists(hasText("Ảnh/PDF"), timeoutMillis = 20_000)
        composeRule.onNodeWithText("Reader").assertIsDisplayed()
        composeRule.onNodeWithText("Overlay").assertIsDisplayed()

        // Chuyển sang Reader & chạy OCR Offline (ML Kit)
        composeRule.onNodeWithText("Reader").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Chạy OCR trang này"), timeoutMillis = 10_000)
        composeRule.onNodeWithText("Chạy OCR trang này").performClick()

        // Đợi OCR hoàn tất và hiển thị kết quả ML Kit Offline
        composeRule.waitUntilAtLeastOneExists(hasText("ML Kit Offline", substring = true), timeoutMillis = 30_000)
        composeRule.onNodeWithText("Copy trang").assertExists()

        // Quay lại Ảnh/PDF, bật chế độ Overlay
        composeRule.onNodeWithText("Ảnh/PDF").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Overlay"), timeoutMillis = 10_000)
        composeRule.onNodeWithText("Overlay").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Đang tương tác"), timeoutMillis = 5_000)

        // Mở bảng Xuất / Chia sẻ và xác minh đủ 4 định dạng
        composeRule.onNodeWithContentDescription("Xuất / Chia sẻ").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Searchable PDF", substring = true), timeoutMillis = 5_000)
        composeRule.onNodeWithText("PDF gốc").assertIsDisplayed()
        composeRule.onNodeWithText("PDF Song ngữ Anh – Việt").assertIsDisplayed()
        composeRule.onNodeWithText("File văn bản (.txt)").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Đóng").performClick()

        // Quay lại Thư viện -> kiểm tra Sổ tay từ vựng (thêm 1 từ + kiểm tra Flashcard) & Cài đặt
        composeRule.onNodeWithContentDescription("Quay lại").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("SmartScan Reader"), timeoutMillis = 10_000)

        composeRule.onNodeWithText("Từ vựng").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Sổ tay từ vựng"), timeoutMillis = 10_000)
        composeRule.onNodeWithText("Ôn Flashcard").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Thêm từ vựng").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Thêm từ vựng mới"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("Hủy").performClick()

        composeRule.onNodeWithText("Cài đặt").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("OCR & Gemini API (BYOK)"), timeoutMillis = 10_000)
        composeRule.onNodeWithText("Dịch Offline Anh – Việt (ML Kit)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})").performScrollTo().assertIsDisplayed()
    }
}
