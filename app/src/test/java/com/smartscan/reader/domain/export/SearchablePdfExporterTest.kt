package com.smartscan.reader.domain.export

import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.repository.ParagraphWithSentences
import com.smartscan.reader.domain.ocr.MlKitOcrEngine
import com.smartscan.reader.domain.ocr.NormalizedRect
import com.smartscan.reader.domain.ocr.OcrLine
import com.smartscan.reader.domain.ocr.OcrLinesCodec
import com.smartscan.reader.domain.scanner.PdfExportOptions
import com.smartscan.reader.domain.scanner.PdfLayoutCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SearchablePdfExporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun makeExportPage(
        pageIndex: Int = 0,
        paragraphs: List<ParagraphEntity>
    ): ExportPageData {
        val page = PageEntity(
            id = "page_$pageIndex",
            documentId = "doc_1",
            pageIndex = pageIndex,
            imagePath = "/tmp/p$pageIndex.jpg",
            imageWidth = 1000,
            imageHeight = 1414
        )
        return ExportPageData(
            page = page,
            paragraphs = paragraphs.map { ParagraphWithSentences(it, emptyList()) }
        )
    }

    @Test
    fun planHiddenTextLinesMapsNormalizedBboxInsidePdfPlacementAndWrapsWords() {
        val placement = PdfLayoutCalculator.calculatePlacement(
            imageWidth = 1000,
            imageHeight = 1414,
            marginPt = 0f
        )
        val paragraph = ParagraphEntity(
            id = "p1",
            pageId = "page_0",
            orderIndex = 0,
            text = "Reading every day expands your vocabulary and improves critical thinking significantly.",
            bboxLeft = 0.1f,
            bboxTop = 0.2f,
            bboxRight = 0.9f,
            bboxBottom = 0.35f
        )

        val lines = SearchablePdfLayoutPlanner.planHiddenTextLines(
            paragraph = paragraph,
            paragraphIndex = 0,
            totalParagraphs = 1,
            placement = placement,
            measureTextWidth = { text, fontSizePt -> text.length * fontSizePt * 0.55f }
        )

        assertTrue(lines.isNotEmpty())
        val imageW = placement.drawRight - placement.drawLeft
        val imageH = placement.drawBottom - placement.drawTop
        val expectedLeft = placement.drawLeft + imageW * 0.1f
        val expectedTop = placement.drawTop + imageH * 0.2f
        val expectedBottom = placement.drawTop + imageH * 0.35f

        lines.forEach { line ->
            assertEquals(expectedLeft, line.xPt, 0.01f)
            assertTrue("Baseline ${line.baselineYPt} must be below bbox top $expectedTop", line.baselineYPt > expectedTop)
            assertTrue("Baseline ${line.baselineYPt} must not exceed bbox bottom $expectedBottom", line.baselineYPt <= expectedBottom + 0.01f)
            assertTrue(line.fontSizePt >= 4f)
            assertTrue(line.horizontalScaleX in 0.5f..1.6f)
        }
        val rejoined = lines.joinToString(" ") { it.text }
        assertEquals(paragraph.text, rejoined)
    }

    @Test
    fun planHiddenTextLinesUsesFallbackStackedBoxesWhenBboxMissing() {
        val placement = PdfLayoutCalculator.calculatePlacement(1000, 1414, 0f)
        val p1 = ParagraphEntity(id = "p1", pageId = "p0", orderIndex = 0, text = "First paragraph without bbox.")
        val p2 = ParagraphEntity(id = "p2", pageId = "p0", orderIndex = 1, text = "Second paragraph without bbox.")

        val lines1 = SearchablePdfLayoutPlanner.planHiddenTextLines(
            paragraph = p1,
            paragraphIndex = 0,
            totalParagraphs = 2,
            placement = placement,
            measureTextWidth = { text, size -> text.length * size * 0.5f }
        )
        val lines2 = SearchablePdfLayoutPlanner.planHiddenTextLines(
            paragraph = p2,
            paragraphIndex = 1,
            totalParagraphs = 2,
            placement = placement,
            measureTextWidth = { text, size -> text.length * size * 0.5f }
        )

        assertTrue(lines1.isNotEmpty())
        assertTrue(lines2.isNotEmpty())
        assertTrue("Second fallback paragraph should appear below the first", lines2.first().baselineYPt > lines1.last().baselineYPt)
    }

    @Test
    fun exportWritesAtomicallyWithSafeNameAndRejectsEmptyOrNoOcrInput() {
        val dir = tempFolder.newFolder("exports")
        val fakeBackend = object : SearchablePdfBackend {
            override fun writeSearchablePdf(pages: List<ExportPageData>, outputTempFile: File): Int {
                outputTempFile.writeText("SEARCHABLE:${pages.size}")
                return pages.size
            }
        }
        val exporter = SearchablePdfExporter(fakeBackend)

        assertTrue(exporter.export("Empty", emptyList(), dir).isFailure)
        assertTrue(exporter.export("No OCR", listOf(makeExportPage(0, emptyList())), dir).isFailure)

        val page = makeExportPage(
            0,
            listOf(ParagraphEntity("p1", "page_0", 0, "Hello world.", bboxLeft = 0.1f, bboxTop = 0.1f, bboxRight = 0.9f, bboxBottom = 0.2f))
        )
        val file = exporter.export("My Report: 2026/01?", listOf(page), dir).getOrThrow()
        assertTrue(file.exists())
        assertTrue(file.name.endsWith("_searchable.pdf"))
        assertFalse(file.name.contains(":"))
        assertFalse(file.name.contains("/"))
        assertFalse(file.name.contains("?"))
        assertEquals("SEARCHABLE:1", file.readText())
        assertFalse(File(dir, "${file.name}.tmp").exists())
    }

    @Test
    fun exportPreservesPreviousFileAndCleansTempWhenBackendFails() {
        val dir = tempFolder.newFolder("exports")
        val existingFile = File(dir, "Sample_searchable.pdf").apply { writeText("old-searchable") }
        val failingBackend = object : SearchablePdfBackend {
            override fun writeSearchablePdf(pages: List<ExportPageData>, outputTempFile: File): Int {
                outputTempFile.writeText("partial")
                throw IllegalStateException("IO error")
            }
        }
        val page = makeExportPage(
            0,
            listOf(ParagraphEntity("p1", "page_0", 0, "Hello.", bboxLeft = 0.1f, bboxTop = 0.1f, bboxRight = 0.5f, bboxBottom = 0.2f))
        )

        val res = SearchablePdfExporter(failingBackend).export("Sample", listOf(page), dir)
        assertTrue(res.isFailure)
        assertEquals("old-searchable", existingFile.readText())
        assertFalse(File(dir, "Sample_searchable.pdf.tmp").exists())
    }

    @Test
    fun planHiddenTextLinesUsesBinarySearchAndPreventsBaselineOverlapOnDenseText() {
        val placement = PdfLayoutCalculator.calculatePlacement(1000, 1414, 0f)
        val denseParagraph = ParagraphEntity(
            id = "dense",
            pageId = "page_0",
            orderIndex = 0,
            text = (1..40).joinToString(" ") { "DenseWord$it" },
            bboxLeft = 0.05f,
            bboxTop = 0.10f,
            bboxRight = 0.95f,
            bboxBottom = 0.22f
        )
        val lines = SearchablePdfLayoutPlanner.planHiddenTextLines(
            paragraph = denseParagraph,
            paragraphIndex = 0,
            totalParagraphs = 1,
            placement = placement,
            measureTextWidth = { text, size -> text.length * size * 0.55f }
        )
        assertTrue(lines.size >= 2)
        for (i in 1 until lines.size) {
            val delta = lines[i].baselineYPt - lines[i - 1].baselineYPt
            assertTrue("Expected non-overlapping baselines, got delta=$delta font=${lines[i].fontSizePt}", delta >= lines[i].fontSizePt * 0.95f)
        }
    }

    @Test
    fun planHiddenTextLinesPrioritizesExactLineLevelBboxesFromLinesJsonAndFallsBackWhenEmpty() {
        val placement = PdfLayoutCalculator.calculatePlacement(
            imageWidth = 1000,
            imageHeight = 1414,
            marginPt = 0f
        )
        val rawLines = listOf(
            OcrLine(
                text = "CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM",
                bbox = NormalizedRect(left = 0.18f, top = 0.08f, right = 0.82f, bottom = 0.11f)
            ),
            OcrLine(
                text = "Độc lập - Tự do - Hạnh phúc",
                bbox = NormalizedRect(left = 0.28f, top = 0.12f, right = 0.72f, bottom = 0.148f)
            )
        )
        val encodedLinesJson = OcrLinesCodec.encode(rawLines)
        assertTrue(encodedLinesJson.isNotBlank())
        val decodedLines = OcrLinesCodec.decode(encodedLinesJson)
        assertEquals(2, decodedLines.size)
        assertEquals("CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM", decodedLines[0].text)

        val paragraphWithLineBboxes = ParagraphEntity(
            id = "p_header",
            pageId = "page_0",
            orderIndex = 0,
            text = "CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM Độc lập - Tự do - Hạnh phúc",
            bboxLeft = 0.18f,
            bboxTop = 0.08f,
            bboxRight = 0.82f,
            bboxBottom = 0.148f,
            linesJson = encodedLinesJson
        )

        val planned = SearchablePdfLayoutPlanner.planHiddenTextLines(
            paragraph = paragraphWithLineBboxes,
            paragraphIndex = 0,
            totalParagraphs = 1,
            placement = placement,
            measureTextWidth = { text, fontSize -> text.length * fontSize * 0.52f }
        )

        assertEquals(2, planned.size)
        val imgW = placement.drawRight - placement.drawLeft
        val imgH = placement.drawBottom - placement.drawTop

        // Dòng 1 bắt đầu đúng tại left = 0.18, dòng 2 thụt vào đúng tại left = 0.28 (không bị căn chung 0.18 như cấp đoạn cũ!)
        assertEquals(placement.drawLeft + imgW * 0.18f, planned[0].xPt, 0.05f)
        assertEquals(placement.drawLeft + imgW * 0.28f, planned[1].xPt, 0.05f)
        assertEquals("CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM", planned[0].text)
        assertEquals("Độc lập - Tự do - Hạnh phúc", planned[1].text)
        assertTrue(planned[0].baselineYPt > placement.drawTop + imgH * 0.08f)
        assertTrue(planned[0].baselineYPt < placement.drawTop + imgH * 0.11f)
        assertTrue(planned[1].baselineYPt > placement.drawTop + imgH * 0.12f)
        assertTrue(planned[1].baselineYPt < placement.drawTop + imgH * 0.148f)

        // Khi linesJson rỗng hoặc hỏng -> tự động fallback mượt mà về thuật toán wrap cấp đoạn
        val legacyParagraph = paragraphWithLineBboxes.copy(linesJson = "")
        val fallbackLines = SearchablePdfLayoutPlanner.planHiddenTextLines(
            paragraph = legacyParagraph,
            paragraphIndex = 0,
            totalParagraphs = 1,
            placement = placement,
            measureTextWidth = { text, fontSize -> text.length * fontSize * 0.52f }
        )
        assertTrue(fallbackLines.isNotEmpty())
        assertEquals(placement.drawLeft + imgW * 0.18f, fallbackLines.first().xPt, 0.05f)

        val malformedParagraph = paragraphWithLineBboxes.copy(linesJson = "{invalid-json")
        val malformedFallback = SearchablePdfLayoutPlanner.planHiddenTextLines(
            paragraph = malformedParagraph,
            paragraphIndex = 0,
            totalParagraphs = 1,
            placement = placement,
            measureTextWidth = { text, fontSize -> text.length * fontSize * 0.52f }
        )
        assertEquals(fallbackLines.size, malformedFallback.size)
    }

    @Test
    fun sortLinesInBlockOrdersTopToBottomAndLeftToRightOnSameRow() {
        val unsorted = listOf(
            OcrLine("Line 2", NormalizedRect(0.10f, 0.20f, 0.80f, 0.23f)),
            OcrLine("Col B", NormalizedRect(0.55f, 0.102f, 0.90f, 0.132f)),
            OcrLine("Col A", NormalizedRect(0.10f, 0.100f, 0.45f, 0.130f))
        )
        val sorted = MlKitOcrEngine.sortLinesInBlock(unsorted)
        assertEquals(listOf("Col A", "Col B", "Line 2"), sorted.map { it.text })
    }
}
