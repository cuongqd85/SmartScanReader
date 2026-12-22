package com.smartscan.reader.domain.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SentenceSplitterTest {

    @Test
    fun case01_simpleMultipleSentences() {
        val input = "English is useful. Practice every day! Do you agree?"
        assertEquals(
            listOf(
                "English is useful.",
                "Practice every day!",
                "Do you agree?"
            ),
            SentenceSplitter.split(input)
        )
    }

    @Test
    fun case02_honorificsMrMrsMsDrProf() {
        val input = "Mr. Smith and Mrs. Smith visited Ms. Lee. Dr. Brown invited Prof. Adams to speak."
        assertEquals(
            listOf(
                "Mr. Smith and Mrs. Smith visited Ms. Lee.",
                "Dr. Brown invited Prof. Adams to speak."
            ),
            SentenceSplitter.split(input)
        )
    }

    @Test
    fun case03_latinAbbreviationsEgIeEtcVs() {
        val input = "Use tools, e.g. scissors or knives, i.e. sharp items, etc. vs. blunt sticks. Keep them safe."
        assertEquals(
            listOf(
                "Use tools, e.g. scissors or knives, i.e. sharp items, etc. vs. blunt sticks.",
                "Keep them safe."
            ),
            SentenceSplitter.split(input)
        )
    }

    @Test
    fun case04_countryAbbreviationsUsAndUk() {
        val input = "The U.S. President met officials from the U.K. Parliament. Both praised the trade deal."
        assertEquals(
            listOf(
                "The U.S. President met officials from the U.K. Parliament.",
                "Both praised the trade deal."
            ),
            SentenceSplitter.split(input)
        )
    }

    @Test
    fun case05_referenceAbbreviationsNoAndFig() {
        val input = "Please review Room No. 12 and Fig. 4 carefully. Then submit your report."
        assertEquals(
            listOf(
                "Please review Room No. 12 and Fig. 4 carefully.",
                "Then submit your report."
            ),
            SentenceSplitter.split(input)
        )
    }

    @Test
    fun case06_decimalNumbersAndVersions() {
        val input = "Pi is approximately 3.14 and the app is v0.2.0. The book costs \$19.99 today."
        assertEquals(
            listOf(
                "Pi is approximately 3.14 and the app is v0.2.0.",
                "The book costs \$19.99 today."
            ),
            SentenceSplitter.split(input)
        )
    }

    @Test
    fun case07_numberAtEndOfSentenceStillSplits() {
        val input = "His GPA reached 3.9. He graduated with top honors."
        assertEquals(
            listOf(
                "His GPA reached 3.9.",
                "He graduated with top honors."
            ),
            SentenceSplitter.split(input)
        )
    }

    @Test
    fun case08_ellipsisBeforeLowercaseDoesNotSplit() {
        val input = "He hesitated... then finally walked inside."
        assertEquals(
            listOf("He hesitated... then finally walked inside."),
            SentenceSplitter.split(input)
        )
    }

    @Test
    fun case09_ellipsisBeforeUppercaseSplits() {
        val input = "Wait... Are you completely sure? I need a moment…"
        assertEquals(
            listOf(
                "Wait...",
                "Are you completely sure?",
                "I need a moment…"
            ),
            SentenceSplitter.split(input)
        )
    }

    @Test
    fun case10_sentencesEndingWithDoubleQuotes() {
        val input = "He said, \"Reading opens doors.\" She asked, \"Really?\" \"Absolutely!\" he replied."
        assertEquals(
            listOf(
                "He said, \"Reading opens doors.\"",
                "She asked, \"Really?\"",
                "\"Absolutely!\" he replied."
            ),
            SentenceSplitter.split(input)
        )
    }

    @Test
    fun case11_sentencesEndingWithSmartQuotes() {
        val input = "“Stay curious.” That was her advice. “Why?” asked Tom."
        assertEquals(
            listOf(
                "“Stay curious.”",
                "That was her advice.",
                "“Why?” asked Tom."
            ),
            SentenceSplitter.split(input)
        )
    }

    @Test
    fun case12_singleLetterInitials() {
        val input = "J. K. Rowling and John F. Kennedy are well-known names. Both shaped history."
        assertEquals(
            listOf(
                "J. K. Rowling and John F. Kennedy are well-known names.",
                "Both shaped history."
            ),
            SentenceSplitter.split(input)
        )
    }

    @Test
    fun case13_vietnameseDiacritics() {
        val input = "Tôi đang đọc sách tiếng Anh. Bạn có hiểu đoạn này không? Rất dễ hiểu!"
        assertEquals(
            listOf(
                "Tôi đang đọc sách tiếng Anh.",
                "Bạn có hiểu đoạn này không?",
                "Rất dễ hiểu!"
            ),
            SentenceSplitter.split(input)
        )
    }

    @Test
    fun case14_trailingSentenceWithoutPunctuation() {
        val input = "First complete sentence. Heading without period"
        assertEquals(
            listOf(
                "First complete sentence.",
                "Heading without period"
            ),
            SentenceSplitter.split(input)
        )
    }

    @Test
    fun case15_emptyAndWhitespaceReturnEmptyList() {
        assertTrue(SentenceSplitter.split("").isEmpty())
        assertTrue(SentenceSplitter.split("   \n\t ").isEmpty())
    }

    @Test
    fun case16_complexRealWorldParagraphCombinedWithNormalizer() {
        val noisyOcr = "Dr. Carter explained that in the U.S., e.g. at MIT, the error\n" +
            "rate fell to 2.5% (see Fig. 3). \"Is it really that fast?\" asked\n" +
            "Prof. Nguyen. Yes... It represents a break-\nthrough for\n" +
            "modern readers!"

        val normalized = TextNormalizer.normalizeParagraph(noisyOcr)
        assertEquals(
            listOf(
                "Dr. Carter explained that in the U.S., e.g. at MIT, the error rate fell to 2.5% (see Fig. 3).",
                "\"Is it really that fast?\" asked Prof. Nguyen.",
                "Yes...",
                "It represents a breakthrough for modern readers!"
            ),
            SentenceSplitter.split(normalized)
        )
    }

    @Test
    fun case17_vietnameseAbbreviationsAndNumberedHeadingsDoNotSplit() {
        val input = "TP. Hà Nội giao TS. Nguyễn An, ThS. Trần Bình, GS. Lê Cường, PGS. Phạm Dũng, " +
            "KS. Hoàng Em, BS. Vũ Giang (VD. Q. 1, P. Bến Nghé, TX. Sơn Tây, TT. Đông Anh, STT. 1). " +
            "Kết quả đã rõ."
        assertEquals(
            listOf(
                "TP. Hà Nội giao TS. Nguyễn An, ThS. Trần Bình, GS. Lê Cường, PGS. Phạm Dũng, " +
                    "KS. Hoàng Em, BS. Vũ Giang (VD. Q. 1, P. Bến Nghé, TX. Sơn Tây, TT. Đông Anh, STT. 1).",
                "Kết quả đã rõ."
            ),
            SentenceSplitter.split(input)
        )

        val headings = "1. Mở đầu dự án. Điều 1. Phạm vi điều chỉnh. Nội dung tiếp theo."
        assertEquals(
            listOf(
                "1. Mở đầu dự án.",
                "Điều 1. Phạm vi điều chỉnh.",
                "Nội dung tiếp theo."
            ),
            SentenceSplitter.split(headings)
        )
    }
}
