package com.smartscan.reader.domain.export

import com.smartscan.reader.data.local.entity.PageEntity
import com.smartscan.reader.data.local.entity.ParagraphEntity
import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.repository.ParagraphWithSentences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.ceil

class BilingualPdfExporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun simpleHeightMeasurer(
        text: String,
        widthPt: Float,
        fontSizePt: Float,
        @Suppress("UNUSED_PARAMETER") isBold: Boolean
    ): Float {
        val charsPerLine = (widthPt / (fontSizePt * 0.52f)).coerceAtLeast(10f)
        val lines = ceil(text.length / charsPerLine).toInt().coerceAtLeast(1)
        return lines * fontSizePt * 1.32f
    }

    private fun makePage(pageIndex: Int, paragraphs: List<ParagraphEntity>): ExportPageData {
        return ExportPageData(
            page = PageEntity(
                id = "p_$pageIndex",
                documentId = "doc_1",
                pageIndex = pageIndex,
                imagePath = "/tmp/img_$pageIndex.jpg"
            ),
            paragraphs = paragraphs.map { ParagraphWithSentences(it, emptyList()) }
        )
    }

    @Test
    fun layoutPlannerPaginatesCleanlyAndPlacesHeaderAndParagraphPairs() {
        val pList = (1..12).map { i ->
            ParagraphEntity(
                id = "para_$i",
                pageId = "p_0",
                orderIndex = i - 1,
                text = "Paragraph $i in English. Reading every day strengthens comprehension, vocabulary, and long-term memory across academic topics.",
                translatedText = if (i % 2 == 1) {
                    "Đoạn $i bằng tiếng Việt. Việc đọc mỗi ngày giúp củng cố khả năng hiểu, từ vựng và trí nhớ dài hạn."
                } else {
                    null
                }
            )
        }
        val pages = BilingualPdfLayoutPlanner.plan(
            documentTitle = "Bilingual Study Guide",
            subtitle = "Test subtitle",
            pages = listOf(makePage(0, pList)),
            measureTextHeight = ::simpleHeightMeasurer
        )

        assertTrue("12 detailed pairs should span multiple A4 pages", pages.size >= 2)
        val firstElement = pages.first().elements.first()
        assertTrue(firstElement is BilingualPdfElement.DocumentHeader)

        val pairs = pages.flatMap { it.elements }.filterIsInstance<BilingualPdfElement.ParagraphPair>()
        assertEquals(12, pairs.size)
        assertEquals(1, pairs.first().number)
        assertNotNull(pairs.first().vietnameseText)
        assertTrue(pairs.first().vietnameseText!!.contains("tiếng Việt"))
        assertNull(pairs[1].vietnameseText)

        // Ensure Vietnamese card always sits below English text and within A4 bounds
        pages.forEach { pageLayout ->
            pageLayout.elements.forEach { el ->
                assertTrue(
                    "Element exceeds bottom margin on page ${pageLayout.pageNumber}",
                    el.topPt + el.heightPt <= BilingualPdfLayoutPlanner.PAGE_HEIGHT_PT - BilingualPdfLayoutPlanner.MARGIN_BOTTOM_PT + 1f
                )
                if (el is BilingualPdfElement.ParagraphPair) {
                    assertTrue(el.translationTopPt >= el.englishTopPt + el.englishHeightPt)
                }
            }
        }
    }

    @Test
    fun exportPassesUtf8SubtitleCountsAndWritesAtomically() {
        val dir = tempFolder.newFolder("exports")
        var capturedSubtitle = ""
        val fakeBackend = object : BilingualPdfBackend {
            override fun writeBilingualPdf(
                documentTitle: String,
                subtitle: String,
                pages: List<ExportPageData>,
                outputTempFile: File
            ): Int {
                capturedSubtitle = subtitle
                outputTempFile.writeText("BILINGUAL:$documentTitle:${pages.size}")
                return 2
            }
        }

        val exporter = BilingualPdfExporter(fakeBackend)
        assertTrue(exporter.export("Empty", emptyList(), dir).isFailure)
        assertTrue(exporter.export("NoOCR", listOf(makePage(0, emptyList())), dir).isFailure)

        val p1 = makePage(
            0,
            listOf(
                ParagraphEntity("a", "p_0", 0, "Hello world.", translatedText = "Xin chào thế giới."),
                ParagraphEntity("b", "p_0", 1, "Second paragraph.", translatedText = null)
            )
        )
        val file = exporter.export("Bài học Anh – Việt", listOf(p1), dir).getOrThrow()
        assertTrue(file.exists())
        assertTrue(file.name.endsWith("_song_ngu.pdf"))
        assertTrue(capturedSubtitle.contains("2 khổ (1 đã dịch)"))
        assertEquals("BILINGUAL:Bài học Anh – Việt:1", file.readText())
        assertFalse(File(dir, "${file.name}.tmp").exists())
    }

    @Test
    fun plainTextExporterIncludesUtf8VietnameseTranslationsAndRejectsEmpty() {
        val dir = tempFolder.newFolder("exports")
        assertTrue(PlainTextExporter.exportToFile("Empty", emptyList(), dir).isFailure)

        val page = makePage(
            0,
            listOf(
                ParagraphEntity("a", "p_0", 0, "Good morning.", translatedText = "Chào buổi sáng.")
            )
        )
        val file = PlainTextExporter.exportToFile("Morning Notes", listOf(page), dir).getOrThrow()
        val text = file.readText(Charsets.UTF_8)
        assertTrue(file.name.endsWith("_text.txt"))
        assertTrue(text.contains("Good morning."))
        assertTrue(text.contains("[VI] Chào buổi sáng."))
    }

    @Test
    fun oversizedParagraphSplitsAcrossPagesWithoutClippingTranslationAndMergesSentenceTranslations() {
        val longEng = (1..90).joinToString(" ") {
            "Sentence $it explains how long academic paragraphs must paginate cleanly across multiple printed A4 pages."
        }
        val longVi = (1..90).joinToString(" ") {
            "Câu $it giải thích cách tách đoạn văn tiếng Việt dài sang nhiều trang A4 mà không bị cắt cụt."
        }
        val page = ExportPageData(
            page = PageEntity(id = "p0", documentId = "d1", pageIndex = 0, imagePath = "/tmp/p0.jpg"),
            paragraphs = listOf(
                ParagraphWithSentences(
                    paragraph = ParagraphEntity(id = "para_long", pageId = "p0", orderIndex = 0, text = longEng, translatedText = null),
                    sentences = listOf(
                        SentenceEntity(id = "s1", paragraphId = "para_long", orderIndex = 0, text = "Part A.", translatedText = longVi.take(longVi.length / 2)),
                        SentenceEntity(id = "s2", paragraphId = "para_long", orderIndex = 1, text = "Part B.", translatedText = longVi.drop(longVi.length / 2))
                    )
                )
            )
        )

        val layouts = BilingualPdfLayoutPlanner.plan(
            documentTitle = "Long Bilingual Document",
            subtitle = "Test",
            pages = listOf(page),
            measureTextHeight = ::simpleHeightMeasurer
        )
        assertTrue("Expected multi-page split for oversized paragraph, got ${layouts.size}", layouts.size >= 3)
        val pairs = layouts.flatMap { it.elements }.filterIsInstance<BilingualPdfElement.ParagraphPair>()
        assertTrue(pairs.any { it.isContinuation })
        assertTrue(pairs.any { it.showTranslation && it.vietnameseText != null })
        val mergedVi = pairs.mapNotNull { it.vietnameseText }.joinToString(" ")
        assertTrue(mergedVi.contains("Câu 1 "))
        assertTrue(mergedVi.contains("Câu 90 "))
        layouts.forEach { pageLayout ->
            pageLayout.elements.forEach { el ->
                assertTrue(
                    "Element overflowed bottom margin on page ${pageLayout.pageNumber}",
                    el.topPt + el.heightPt <= BilingualPdfLayoutPlanner.PAGE_HEIGHT_PT - BilingualPdfLayoutPlanner.MARGIN_BOTTOM_PT + 1f
                )
            }
        }

        // PlainTextExporter cũng tự ghép SentenceEntity.translatedText khi paragraph.translatedText trống
        val plain = PlainTextExporter.buildTextContent("Long Bilingual Document", listOf(page))
        assertTrue(plain.contains("[VI] Câu 1 "))
        assertTrue(plain.contains("Câu 90 "))
    }

    @Test
    fun sectionHeaderDoesNotStayOrphanedAtBottomOfPage() {
        val fillerParagraphs = (1..7).map { i ->
            ParagraphEntity(
                id = "fill_$i",
                pageId = "p0",
                orderIndex = i - 1,
                text = "English filler paragraph number $i with enough text to occupy vertical space on page one of the PDF.",
                translatedText = "Đoạn tiếng Việt số $i chiếm chỗ trên trang thứ nhất."
            )
        }
        val page2Paragraphs = listOf(
            ParagraphEntity(
                id = "p2_1",
                pageId = "p1",
                orderIndex = 0,
                text = "First paragraph on the second scanned page with a complete sentence.",
                translatedText = "Đoạn đầu tiên của trang thứ hai."
            )
        )
        val layouts = BilingualPdfLayoutPlanner.plan(
            documentTitle = "Orphan Guard Test",
            subtitle = "Test",
            pages = listOf(makePage(0, fillerParagraphs), makePage(1, page2Paragraphs)),
            measureTextHeight = ::simpleHeightMeasurer
        )
        layouts.forEach { layout ->
            val lastEl = layout.elements.lastOrNull()
            assertFalse(
                "PageSectionLabel must not be the last orphaned element on page ${layout.pageNumber}",
                lastEl is BilingualPdfElement.PageSectionLabel
            )
        }
    }
}
