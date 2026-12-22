package com.smartscan.reader.domain.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PdfBuilderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun layoutCalculatorUsesA4PortraitForTallImages() {
        val placement = PdfLayoutCalculator.calculatePlacement(
            imageWidth = 1000,
            imageHeight = 2000,
            marginPt = 0f
        )
        assertEquals(PdfLayoutCalculator.A4_SHORT_PT, placement.pageWidth)
        assertEquals(PdfLayoutCalculator.A4_LONG_PT, placement.pageHeight)
        val drawW = placement.drawRight - placement.drawLeft
        val drawH = placement.drawBottom - placement.drawTop
        assertEquals(842f, drawH, 0.01f)
        assertEquals(421f, drawW, 0.01f)
        assertEquals((595f - 421f) / 2f, placement.drawLeft, 0.01f)
    }

    @Test
    fun layoutCalculatorUsesA4LandscapeForWideImagesWithMargin() {
        val placement = PdfLayoutCalculator.calculatePlacement(
            imageWidth = 1600,
            imageHeight = 900,
            marginPt = 20f
        )
        assertEquals(PdfLayoutCalculator.A4_LONG_PT, placement.pageWidth)
        assertEquals(PdfLayoutCalculator.A4_SHORT_PT, placement.pageHeight)
        assertTrue(placement.drawLeft >= 20f - 0.01f)
        assertTrue(placement.drawTop >= 20f - 0.01f)
        assertTrue(placement.drawRight <= placement.pageWidth - 20f + 0.01f)
        assertTrue(placement.drawBottom <= placement.pageHeight - 20f + 0.01f)
    }

    @Test
    fun buildPdfWritesAtomicallyAndReplacesExistingOutput() {
        val p1 = tempFolder.newFile("p1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val p2 = tempFolder.newFile("p2.jpg").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val out = File(tempFolder.root, "nested/document.pdf").apply {
            parentFile?.mkdirs()
            writeText("old-pdf")
        }

        val fakeBackend = object : PdfWriterBackend {
            override fun writePdf(imageFiles: List<File>, outputTempFile: File, marginPt: Float): Int {
                outputTempFile.writeText("PDF:${imageFiles.joinToString(",") { it.name }}")
                return imageFiles.size
            }
        }

        val result = PdfBuilder(fakeBackend).buildPdf(listOf(p1, p2), out)
        assertTrue(result.isSuccess)
        assertEquals("PDF:p1.jpg,p2.jpg", out.readText())
        assertFalse(File(out.parentFile, "${out.name}.tmp").exists())
    }

    @Test
    fun buildPdfFailsWhenImageListEmptyOrMissing() {
        val fakeBackend = object : PdfWriterBackend {
            override fun writePdf(imageFiles: List<File>, outputTempFile: File, marginPt: Float): Int = 0
        }
        val out = File(tempFolder.root, "out.pdf")
        assertTrue(PdfBuilder(fakeBackend).buildPdf(emptyList(), out).isFailure)
        assertTrue(PdfBuilder(fakeBackend).buildPdf(listOf(File(tempFolder.root, "missing.jpg")), out).isFailure)
    }

    @Test
    fun buildPdfPreservesPreviousPdfAndDeletesTempFileWhenBackendThrows() {
        val p1 = tempFolder.newFile("p1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val out = tempFolder.newFile("document.pdf").apply { writeText("original-content") }

        val failingBackend = object : PdfWriterBackend {
            override fun writePdf(imageFiles: List<File>, outputTempFile: File, marginPt: Float): Int {
                outputTempFile.writeText("partial")
                throw IllegalStateException("Disk full")
            }
        }

        val result = PdfBuilder(failingBackend).buildPdf(listOf(p1), out)
        assertTrue(result.isFailure)
        assertEquals("original-content", out.readText())
        assertFalse(File(out.parentFile, "${out.name}.tmp").exists())
    }

    @Test
    fun pdfQualityPresetValuesAndBackendDimensionPropagation() {
        assertEquals(1400, PdfQualityPreset.COMPACT.maxBitmapDimension)
        assertEquals(1800, PdfQualityPreset.STANDARD.maxBitmapDimension)
        assertEquals(2480, PdfQualityPreset.HIGH.maxBitmapDimension)
        assertEquals(PdfQualityPreset.STANDARD, PdfQualityPreset.fromName("UNKNOWN"))
        assertEquals(PdfQualityPreset.COMPACT, PdfQualityPreset.fromName("COMPACT"))

        val p1 = tempFolder.newFile("q1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val capturedDimensions = mutableListOf<Int>()
        val recordingBackend = object : PdfWriterBackend {
            override fun writePdf(imageFiles: List<File>, outputTempFile: File, marginPt: Float): Int = 0
            override fun writePdf(
                imageFiles: List<File>,
                outputTempFile: File,
                marginPt: Float,
                maxBitmapDimension: Int
            ): Int {
                capturedDimensions += maxBitmapDimension
                outputTempFile.writeText("PDF:$maxBitmapDimension")
                return imageFiles.size
            }
        }

        PdfQualityPreset.entries.forEach { preset ->
            val out = File(tempFolder.root, "out_${preset.name}.pdf")
            val res = PdfBuilder(recordingBackend).buildPdf(listOf(p1), out, qualityPreset = preset)
            assertTrue(res.isSuccess)
            assertEquals("PDF:${preset.maxBitmapDimension}", out.readText())
        }
        assertEquals(listOf(1400, 1800, 2480), capturedDimensions)
    }

    @Test
    fun layoutCalculatorSupportsAutoFitLetterMarginPresetsAndPageNumberReservation() {
        // 1. LETTER portrait & landscape
        val letterPortrait = PdfLayoutCalculator.calculatePlacement(
            imageWidth = 1000,
            imageHeight = 1400,
            options = PdfExportOptions(
                pageSizeMode = PdfPageSizeMode.LETTER,
                marginPreset = PdfMarginPreset.NARROW
            )
        )
        assertEquals(PdfLayoutCalculator.LETTER_SHORT_PT, letterPortrait.pageWidth)
        assertEquals(PdfLayoutCalculator.LETTER_LONG_PT, letterPortrait.pageHeight)
        assertTrue(letterPortrait.drawLeft >= 18f - 0.01f)
        assertTrue(letterPortrait.drawTop >= 18f - 0.01f)

        val letterLandscape = PdfLayoutCalculator.calculatePlacement(
            imageWidth = 1600,
            imageHeight = 1000,
            options = PdfExportOptions(
                pageSizeMode = PdfPageSizeMode.LETTER,
                marginPreset = PdfMarginPreset.NORMAL
            )
        )
        assertEquals(PdfLayoutCalculator.LETTER_LONG_PT, letterLandscape.pageWidth)
        assertEquals(PdfLayoutCalculator.LETTER_SHORT_PT, letterLandscape.pageHeight)
        assertTrue(letterLandscape.drawLeft >= 32f - 0.01f)

        // 2. AUTO_FIT khít tỉ lệ ảnh 1:2 (không dải trắng thừa 2 bên)
        val autoFit = PdfLayoutCalculator.calculatePlacement(
            imageWidth = 1000,
            imageHeight = 2000,
            options = PdfExportOptions(
                pageSizeMode = PdfPageSizeMode.AUTO_FIT,
                marginPreset = PdfMarginPreset.NONE
            )
        )
        val drawW = autoFit.drawRight - autoFit.drawLeft
        val drawH = autoFit.drawBottom - autoFit.drawTop
        assertEquals(autoFit.pageWidth.toFloat(), drawW, 1.5f)
        assertEquals(autoFit.pageHeight.toFloat(), drawH, 1.5f)
        assertEquals(2.0f, autoFit.pageHeight.toFloat() / autoFit.pageWidth.toFloat(), 0.02f)

        // 3. Đánh số trang khi margin = 0 pt sẽ chừa dải chân trang để không che ảnh
        val withNumbers = PdfLayoutCalculator.calculatePlacement(
            imageWidth = 1000,
            imageHeight = 1400,
            options = PdfExportOptions(
                pageSizeMode = PdfPageSizeMode.A4,
                marginPreset = PdfMarginPreset.NONE,
                showPageNumbers = true
            )
        )
        assertTrue(
            "Expected bottom space reserved for page number footer",
            withNumbers.drawBottom <= withNumbers.pageHeight - PdfWatermarkLayout.FOOTER_RESERVED_PT + 0.5f
        )
    }

    @Test
    fun watermarkLayoutGeneratesStaggeredDiagonalGridAndPageNumberFormat() {
        assertTrue(PdfWatermarkLayout.computeGridPoints(595, 842, "   ").isEmpty())

        val grid = PdfWatermarkLayout.computeGridPoints(
            pageWidth = 595,
            pageHeight = 842,
            text = "CHỈ DÙNG ĐỂ ĐỐI CHIẾU"
        )
        assertTrue("Expected multiple repeating watermark points, got ${grid.size}", grid.size >= 4)
        assertTrue(grid.all { it.angleDeg == PdfExportOptions.DEFAULT_WATERMARK_ANGLE_DEG })
        assertTrue(grid.all { it.fontSizePt in 11f..26f })

        val footer = PdfWatermarkLayout.computePageNumberPlacement(595, 842, pageNumber = 2, totalPages = 5)
        assertEquals("2 / 5", footer.label)
        assertEquals(595f / 2f, footer.centerXPt, 0.01f)
        assertTrue(footer.baselineYPt in 820f..840f)

        val stampedDate = PdfExportOptions.appendTodayDate("BẢN SAO", timestampMillis = 1_700_000_000_000L)
        assertTrue(stampedDate.startsWith("BẢN SAO • "))
        assertEquals(stampedDate, PdfExportOptions.appendTodayDate(stampedDate, timestampMillis = 1_700_000_000_000L))
    }

    @Test
    fun buildPdfPropagatesPdfExportOptionsToBackend() {
        val p1 = tempFolder.newFile("wm1.jpg").apply { writeBytes(byteArrayOf(7, 8, 9)) }
        var capturedOptions: PdfExportOptions? = null
        val backend = object : PdfWriterBackend {
            override fun writePdf(imageFiles: List<File>, outputTempFile: File, marginPt: Float): Int = 0
            override fun writePdf(
                imageFiles: List<File>,
                outputTempFile: File,
                marginPt: Float,
                maxBitmapDimension: Int,
                options: PdfExportOptions
            ): Int {
                capturedOptions = options
                outputTempFile.writeText("PDF:${options.pageSizeMode.name}:${options.cleanWatermarkText}")
                return imageFiles.size
            }
        }
        val opts = PdfExportOptions(
            pageSizeMode = PdfPageSizeMode.AUTO_FIT,
            marginPreset = PdfMarginPreset.NARROW,
            showPageNumbers = true,
            watermarkText = "BẢO MẬT"
        )
        val out = File(tempFolder.root, "wm_out.pdf")
        val res = PdfBuilder(backend).buildPdf(listOf(p1), out, options = opts)
        assertTrue(res.isSuccess)
        assertEquals(opts, capturedOptions)
        assertEquals("PDF:AUTO_FIT:BẢO MẬT", out.readText())
    }
}
