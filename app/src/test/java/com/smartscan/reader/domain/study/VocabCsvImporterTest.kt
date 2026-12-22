package com.smartscan.reader.domain.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets

class VocabCsvImporterTest {

    @Test
    fun parse_utf8BomAndQuotedCommasAndEscapedQuotes() {
        val csv = "\uFEFFword,meaning,ipa,context\r\n" +
            "\"resilient\",\"kiên cường, bền bỉ\",\"/rɪˈzɪl.jənt/\",\"She remained \"\"calm\"\", yet resilient.\"\r\n" +
            "eloquent,hùng hồn,/ˈel.ə.kwənt/,An eloquent speech.\r\n"

        val parsed = VocabCsvImporter.parse(csv, fileName = "vocab.csv")
        assertTrue(parsed.hadHeader)
        assertEquals(',', parsed.detectedDelimiter)
        assertEquals(0, parsed.invalidRowCount)
        assertEquals(2, parsed.items.size)

        val first = parsed.items[0]
        assertEquals("resilient", first.word)
        assertEquals("kiên cường, bền bỉ", first.meaning)
        assertEquals("/rɪˈzɪl.jənt/", first.ipa)
        assertEquals("She remained \"calm\", yet resilient.", first.contextSentence)

        val second = parsed.items[1]
        assertEquals("eloquent", second.word)
        assertEquals("hùng hồn", second.meaning)
    }

    @Test
    fun parse_supportsSmartScanExporterHeaderOrder() {
        val exportedCsv = "\uFEFFWord,IPA,Meaning,Context Sentence,Review Count\r\n" +
            "meticulous,/məˈtɪk.jə.ləs/,tỉ mỉ,\"Careful, thorough work.\",3\r\n"

        val parsed = VocabCsvImporter.parseStream(
            ByteArrayInputStream(exportedCsv.toByteArray(StandardCharsets.UTF_8)),
            fileName = "smartscan_vocab_anki.csv"
        ).getOrThrow()

        assertTrue(parsed.hadHeader)
        assertEquals(1, parsed.items.size)
        assertEquals("meticulous", parsed.items[0].word)
        assertEquals("/məˈtɪk.jə.ləs/", parsed.items[0].ipa)
        assertEquals("tỉ mỉ", parsed.items[0].meaning)
        assertEquals("Careful, thorough work.", parsed.items[0].contextSentence)
    }

    @Test
    fun parse_supportsTsvAndHeaderlessTwoColumnAnkiQuizlet() {
        val tsv = "ephemeral\tngắn ngủi\n" +
            "ubiquitous\tcó mặt khắp nơi\n" +
            "missing_meaning\t\n"

        val parsed = VocabCsvImporter.parse(tsv, fileName = "anki_deck.tsv")
        assertFalse(parsed.hadHeader)
        assertEquals('\t', parsed.detectedDelimiter)
        assertEquals(2, parsed.items.size)
        assertEquals(1, parsed.invalidRowCount)
        assertEquals("ephemeral", parsed.items[0].word)
        assertEquals("ngắn ngủi", parsed.items[0].meaning)
        assertEquals("ubiquitous", parsed.items[1].word)
        assertEquals("có mặt khắp nơi", parsed.items[1].meaning)
    }

    @Test
    fun parse_autoDetectsTabDelimiterWithoutTsvExtension() {
        val raw = "word\tmeaning\ninsight\tsự thấu hiểu\n"
        val parsed = VocabCsvImporter.parse(raw, fileName = "notes.txt")
        assertEquals('\t', parsed.detectedDelimiter)
        assertTrue(parsed.hadHeader)
        assertEquals(1, parsed.items.size)
        assertEquals("insight", parsed.items[0].word)
    }

    @Test
    fun parse_emptyContentReturnsEmptyResult() {
        val parsed = VocabCsvImporter.parse("\uFEFF   \n  \r\n")
        assertEquals(0, parsed.items.size)
        assertEquals(0, parsed.invalidRowCount)
    }

    @Test
    fun parse_supportsSemicolonDelimiter_leadingSpaceBeforeQuote_andChecksLooksLikeIpa() {
        val semicolonCsv = "word;meaning;ipa;context\r\n" +
            "  \"resilient\"; \"kiên cường; bền bỉ\";\"/rɪˈzɪl.jənt/\";\"She stayed resilient.\"\r\n"
        val parsedSemi = VocabCsvImporter.parse(semicolonCsv, fileName = "vn_excel.csv")
        assertEquals(';', parsedSemi.detectedDelimiter)
        assertTrue(parsedSemi.hadHeader)
        assertEquals(1, parsedSemi.items.size)
        assertEquals("resilient", parsedSemi.items[0].word)
        assertEquals("kiên cường; bền bỉ", parsedSemi.items[0].meaning)
        assertEquals("/rɪˈzɪl.jənt/", parsedSemi.items[0].ipa)

        // Headerless >= 4 cột: chỉ gán ipa khi cột thực sự khớp looksLikeIpa(...)
        val headerless = "insight,sự thấu hiểu,A deep insight helps teams.,Unit 2\n" +
            "eloquent,hùng hồn,/ˈel.ə.kwənt/,An eloquent speech.\n"
        val parsedHeaderless = VocabCsvImporter.parse(headerless, fileName = "raw.csv")
        assertEquals(2, parsedHeaderless.items.size)
        assertEquals("", parsedHeaderless.items[0].ipa)
        assertTrue(parsedHeaderless.items[0].contextSentence.contains("A deep insight"))
        assertEquals("/ˈel.ə.kwənt/", parsedHeaderless.items[1].ipa)
        assertEquals("An eloquent speech.", parsedHeaderless.items[1].contextSentence)
    }
}
