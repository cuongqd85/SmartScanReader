package com.smartscan.reader.domain.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextNormalizerTest {

    @Test
    fun joinsHyphenatedWordsAcrossLineBreaks() {
        val raw = "This is an exam-\nple of an inter-\nnational standard."
        assertEquals(
            "This is an example of an international standard.",
            TextNormalizer.normalizeParagraph(raw)
        )
    }

    @Test
    fun joinsSoftHyphensAndRemovesZeroWidthChars() {
        val raw = "read\u00AD\ning\u200B is\uFEFF fun\u00AD."
        assertEquals("reading is fun.", TextNormalizer.normalizeParagraph(raw))
    }

    @Test
    fun preservesVietnameseHyphenatedCompoundWordsAcrossLineBreaks() {
        val raw = "Đây là phương-\npháp học mới về kinh tế-\nxã hội rất hiệu-\nquả."
        assertEquals(
            "Đây là phương-pháp học mới về kinh tế-xã hội rất hiệu-quả.",
            TextNormalizer.normalizeParagraph(raw)
        )
    }

    @Test
    fun preservesCommonEnglishHyphenatedPrefixesAcrossLineBreaks() {
        val raw = "A well-\nknown, long-\nterm, self-\ntaught and non-\nprofit approach for an exam-\nple."
        assertEquals(
            "A well-known, long-term, self-taught and non-profit approach for an example.",
            TextNormalizer.normalizeParagraph(raw)
        )
    }

    @Test
    fun preservesHyphenWhenFollowedByDigitOrSpaceBeforeHyphen() {
        val raw = "Check COVID-\n19 data and hello -\nworld."
        assertEquals("Check COVID- 19 data and hello - world.", TextNormalizer.normalizeParagraph(raw))
    }

    @Test
    fun mergesArtificialLineWrapsAndCollapsesWhitespace() {
        val raw = "  The quick   brown\n\tfox\u00A0jumps   over\r\nthe   lazy dog.  "
        assertEquals(
            "The quick brown fox jumps over the lazy dog.",
            TextNormalizer.normalizeParagraph(raw)
        )
    }

    @Test
    fun normalizeLinesToParagraphsSplitsOnBlankLines() {
        val raw = "First para-\ngraph line one\n" +
            "line two.\n\n" +
            "Second paragraph.\n\n\n   \n" +
            "Third   paragraph."

        val result = TextNormalizer.normalizeLinesToParagraphs(raw)
        assertEquals(
            listOf(
                "First paragraph line one line two.",
                "Second paragraph.",
                "Third paragraph."
            ),
            result
        )
    }

    @Test
    fun blankInputReturnsEmpty() {
        assertEquals("", TextNormalizer.normalizeParagraph("   \n\t  "))
        assertTrue(TextNormalizer.normalizeLinesToParagraphs("  \n\n  ").isEmpty())
    }
}
