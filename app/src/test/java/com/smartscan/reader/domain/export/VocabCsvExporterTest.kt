package com.smartscan.reader.domain.export

import com.smartscan.reader.data.local.entity.VocabEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VocabCsvExporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun buildCsvContentIncludesUtf8BomHeaderAndEscapesSpecialChars() {
        val items = listOf(
            VocabEntity(
                id = "1",
                word = "resilient",
                meaning = "kiên cường, bền bỉ",
                ipa = "/rɪˈzɪl.jənt/",
                contextSentence = "She said, \"Stay resilient\nunder pressure.\"",
                createdAt = 100L,
                reviewCount = 3,
                nextReviewAt = 200L
            ),
            VocabEntity(
                id = "2",
                word = "book",
                meaning = "quyển sách",
                ipa = "/bʊk/",
                contextSentence = "I read a book.",
                createdAt = 101L,
                reviewCount = 0,
                nextReviewAt = 101L
            )
        )

        val csv = VocabCsvExporter.buildCsvContent(items)
        assertTrue("CSV must start with UTF-8 BOM for Excel/Anki compatibility", csv.startsWith(VocabCsvExporter.UTF8_BOM))

        val withoutBom = csv.removePrefix(VocabCsvExporter.UTF8_BOM)
        val lines = withoutBom.split("\r\n")
        assertEquals(VocabCsvExporter.HEADER, lines[0])
        assertEquals(
            "resilient,/rɪˈzɪl.jənt/,\"kiên cường, bền bỉ\",\"She said, \"\"Stay resilient\nunder pressure.\"\"\",3",
            lines[1]
        )
        assertEquals(
            "book,/bʊk/,quyển sách,I read a book.,0",
            lines[2]
        )
    }

    @Test
    fun exportToFileWritesUtf8BomBytesAndRejectsEmptyList() {
        val dir = tempFolder.newFolder("exports")

        val emptyRes = VocabCsvExporter.exportToFile(emptyList(), dir)
        assertTrue(emptyRes.isFailure)

        val item = VocabEntity(
            id = "v1",
            word = "ubiquitous",
            meaning = "có mặt ở khắp nơi",
            ipa = "/juːˈbɪk.wɪ.təs/",
            contextSentence = "Smartphones are ubiquitous today.",
            createdAt = 100L,
            reviewCount = 2,
            nextReviewAt = 500L
        )
        val file = VocabCsvExporter.exportToFile(listOf(item), dir, "my_vocab").getOrThrow()
        assertTrue(file.exists())
        assertEquals("my_vocab.csv", file.name)

        val bytes = file.readBytes()
        // UTF-8 BOM = EF BB BF
        assertEquals(0xEF.toByte(), bytes[0])
        assertEquals(0xBB.toByte(), bytes[1])
        assertEquals(0xBF.toByte(), bytes[2])
        assertTrue(file.readText(Charsets.UTF_8).contains("có mặt ở khắp nơi"))
    }

    @Test
    fun neutralizesFormulaInjectionAndSanitizesFilename() {
        assertEquals("'=SUM(A1:A2)", VocabCsvExporter.escapeCsvField("=SUM(A1:A2)"))
        assertEquals("'+cmd|' /C calc'!A0", VocabCsvExporter.escapeCsvField("+cmd|' /C calc'!A0"))
        assertEquals("'-2+3", VocabCsvExporter.escapeCsvField("-2+3"))
        assertEquals("\"'@HYPERLINK(\"\"x\"\")\"", VocabCsvExporter.escapeCsvField("@HYPERLINK(\"x\")"))
        assertEquals("'\tfoo", VocabCsvExporter.escapeCsvField("\tfoo"))
        assertEquals("normal", VocabCsvExporter.escapeCsvField("normal"))

        assertEquals("evil.csv", VocabCsvExporter.sanitizeCsvFileName("../../etc/evil"))
        assertEquals("my_vocab.csv", VocabCsvExporter.sanitizeCsvFileName("my:vocab?.csv"))
    }
}
