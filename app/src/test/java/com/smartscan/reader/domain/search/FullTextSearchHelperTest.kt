package com.smartscan.reader.domain.search

import com.smartscan.reader.data.local.dao.ParagraphSearchRow
import com.smartscan.reader.ui.library.FOLDER_FILTER_UNCATEGORIZED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullTextSearchHelperTest {

    @Test
    fun escapeLikePatternEscapesBackslashPercentAndUnderscore() {
        val escaped = FullTextSearchHelper.escapeLikePattern("""50%_done\now""")
        assertEquals("""50\%\_done\\now""", escaped)
    }

    @Test
    fun buildSnippetReturnsCenteredWindowWithExactMatchIndices() {
        val text = "Reading books every single morning gradually strengthens your comprehension, " +
            "expands your active vocabulary, and makes complex English grammar structures feel completely natural."
        val snippet = FullTextSearchHelper.buildSnippet(text, "active vocabulary", maxLength = 60)

        assertTrue(snippet.text.startsWith("…"))
        assertTrue(snippet.text.endsWith("…"))
        assertTrue(snippet.matchStart in 0 until snippet.matchEnd)
        assertEquals(
            "active vocabulary",
            snippet.text.substring(snippet.matchStart, snippet.matchEnd)
        )
    }

    @Test
    fun buildSnippetPreservesShortTextWithoutEllipsis() {
        val text = "Hello world from SmartScan."
        val snippet = FullTextSearchHelper.buildSnippet(text, "SMARTSCAN", maxLength = 100)

        assertEquals(text, snippet.text)
        assertEquals("SmartScan", snippet.text.substring(snippet.matchStart, snippet.matchEnd))
    }

    @Test
    fun buildHitsMatchesOriginalAndTranslationAndFiltersByFolder() {
        val rows = listOf(
            ParagraphSearchRow(
                paragraphId = "p1",
                documentId = "d1",
                documentTitle = "English Reading",
                folderName = "IELTS",
                pageIndex = 2,
                text = "Daily shadowing practice builds speaking fluency quickly.",
                translatedText = "Luyện nói đuổi mỗi ngày giúp tăng độ trôi chảy."
            ),
            ParagraphSearchRow(
                paragraphId = "p2",
                documentId = "d2",
                documentTitle = "Vietnamese Notes",
                folderName = "",
                pageIndex = 4,
                text = "Listening skills improve through repetition.",
                translatedText = "Kỹ năng nghe và shadowing tiến bộ nhờ lặp lại."
            ),
            ParagraphSearchRow(
                paragraphId = "p3",
                documentId = "d3",
                documentTitle = "Other",
                folderName = "Work",
                pageIndex = 0,
                text = "Quarterly budget summary.",
                translatedText = null
            )
        )

        val allHits = FullTextSearchHelper.buildHits(rows, "shadowing")
        assertEquals(2, allHits.size)
        assertFalse(allHits[0].matchedTranslation)
        assertEquals(2, allHits[0].pageIndex)
        assertTrue(allHits[1].matchedTranslation)
        assertEquals(4, allHits[1].pageIndex)

        val ieltsOnly = FullTextSearchHelper.buildHits(rows, "shadowing", selectedFolder = "ielts")
        assertEquals(1, ieltsOnly.size)
        assertEquals("d1", ieltsOnly[0].documentId)

        val uncategorizedOnly = FullTextSearchHelper.buildHits(
            rows,
            "shadowing",
            selectedFolder = FOLDER_FILTER_UNCATEGORIZED
        )
        assertEquals(1, uncategorizedOnly.size)
        assertEquals("d2", uncategorizedOnly[0].documentId)
    }

    @Test
    fun buildHitsReturnsEmptyForBlankQueryAndRespectsMaxHits() {
        val rows = (0 until 10).map { idx ->
            ParagraphSearchRow(
                paragraphId = "p$idx",
                documentId = "d$idx",
                documentTitle = "Doc $idx",
                folderName = "",
                pageIndex = idx,
                text = "Keyword appears here in document $idx.",
                translatedText = null
            )
        }
        assertTrue(FullTextSearchHelper.buildHits(rows, "   ").isEmpty())
        assertEquals(3, FullTextSearchHelper.buildHits(rows, "keyword", maxHits = 3).size)
    }
}
