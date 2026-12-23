package com.smartscan.reader.domain.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.StandardCharsets

class AiStructuredExtractorsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun aiTableExtractorParsesJsonPrependsUtf8BomAndNeutralizesFormulaInjection() {
        val rawAiJson = """
            ```json
            {
              "title": "Bảng kê hóa đơn tháng 12",
              "headers": ["STT", "Nội dung, mặt hàng", "Số tiền (VNĐ)", "Ghi chú"],
              "rows": [
                ["1", "Giấy in A4 \"Double A\"", "85,000", "=CMD|' /C calc'!A0"],
                ["2", "Mực in laser", "+120000", "  @SUM(A1:A2)"],
                ["3", "Chiết khấu\nkhách quen", "-15000", "\t=HYPERLINK(\"http://evil\")"]
              ]
            }
            ```
        """.trimIndent()

        val table = AiTableExtractor.parseTableJson(rawAiJson)
        assertEquals("Bảng kê hóa đơn tháng 12", table.title)
        assertEquals(4, table.columnCount)
        assertEquals(3, table.rows.size)

        val csv = AiTableExtractor.buildCsvContent(table)
        assertTrue("CSV must start with UTF-8 BOM for Excel", csv.startsWith(AiTableExtractor.UTF8_BOM))
        assertTrue(csv.contains("\"Nội dung, mặt hàng\""))
        assertTrue(csv.contains("\"Giấy in A4 \"\"Double A\"\"\""))
        // Mọi công thức nguy hiểm (=, +, -, @, \t, kể cả có dấu cách đầu) phải bị chèn nháy đơn ' bảo vệ
        assertTrue(csv.contains("'=CMD|' /C calc'!A0"))
        assertTrue(csv.contains("'+120000"))
        assertTrue(csv.contains("'@SUM(A1:A2)"))
        assertTrue(csv.contains("'-15000"))
        assertTrue(csv.contains("\"'=HYPERLINK(\"\"http://evil\"\")\""))
        assertTrue(csv.contains("\"Chiết khấu\nkhách quen\""))
        // Kiểm tra trực tiếp escapeCsvCell với khoảng trắng và tab đầu chuỗi (chống bypass bằng leading whitespace)
        assertEquals("'  @SUM(A1:A2)", AiTableExtractor.escapeCsvCell("  @SUM(A1:A2)"))
        assertEquals("\"'\t=HYPERLINK(\"\"http://evil\"\")\"", AiTableExtractor.escapeCsvCell("\t=HYPERLINK(\"http://evil\")"))

        val outFile = AiTableExtractor.exportToCsvFile(
            table = table,
            outputDir = tempFolder.newFolder("csv_out"),
            suggestedBaseName = "Hoa don 12"
        ).getOrThrow()
        assertTrue(outFile.exists() && outFile.name.endsWith(".csv"))
        val rawBytes = outFile.readBytes()
        // UTF-8 BOM = EF BB BF
        assertEquals(0xEF.toByte(), rawBytes[0])
        assertEquals(0xBB.toByte(), rawBytes[1])
        assertEquals(0xBF.toByte(), rawBytes[2])
        assertEquals(csv, String(rawBytes, StandardCharsets.UTF_8))

        val tsv = AiTableExtractor.buildTsvContent(table)
        assertTrue(tsv.contains("'=CMD|' /C calc'!A0"))
        assertFalse(tsv.contains("\nkhách quen"))
    }

    @Test
    fun aiTableExtractorPadsIrregularRowsAndRejectsEmptyTable() {
        val irregular = AiTableExtractor.parseTableJson(
            """{"title":"","headers":["Cột 1","Cột 2","Cột 3"],"rows":[["A"],["",""],["B","C","D","E"]]}"""
        )
        assertEquals(4, irregular.columnCount)
        assertEquals(listOf("Cột 1", "Cột 2", "Cột 3", ""), irregular.headers)
        assertEquals(2, irregular.rows.size)
        assertEquals(listOf("A", "", "", ""), irregular.rows[0])
        assertEquals(listOf("B", "C", "D", "E"), irregular.rows[1])

        val emptyFailure = runCatching {
            AiTableExtractor.parseTableJson("""{"title":"Trống","headers":[],"rows":[]}""")
        }
        assertTrue(emptyFailure.isFailure)
    }

    @Test
    fun businessCardVcardBuilderEscapesRfc6350AndFoldsUtf8MultiByteSafely() {
        val rawCardJson = """
            {
              "fullName": "Nguyễn Hoàng Cường",
              "organization": "Công ty TNHH Giải Pháp Số; Chi nhánh TP.HCM, Việt Nam",
              "title": "Giám đốc Kỹ thuật\\R&D",
              "phones": ["+84 901 234 567", "028-3812-3456"],
              "email": "cuong@example.com, contact@example.com",
              "website": "smartscan.vn",
              "address": "Tầng 12, Tòa nhà Bitexco;\nSố 2 Hải Triều, Quận 1, TP. Hồ Chí Minh, Việt Nam",
              "notes": "MST: 0312345678, Phòng Dự án"
            }
        """.trimIndent()

        val card = BusinessCardVcardBuilder.parseBusinessCardJson(rawCardJson)
        assertEquals("Nguyễn Hoàng Cường", card.fullName)
        assertEquals(2, card.phones.size)
        assertEquals(listOf("cuong@example.com", "contact@example.com"), card.emails)

        // Kiểm tra escape chuẩn RFC 6350 §3.4: \, ; \n
        assertEquals(
            "A\\\\B\\,C\\;D\\nE",
            BusinessCardVcardBuilder.escapeVcardValue("A\\B,C;D\r\nE")
        )

        val vcard = BusinessCardVcardBuilder.buildVcard(card)
        assertTrue(vcard.startsWith("BEGIN:VCARD\r\nVERSION:4.0\r\n"))
        assertTrue(vcard.endsWith("END:VCARD\r\n"))
        assertTrue(vcard.contains("FN:Nguyễn Hoàng Cường\r\n"))
        assertTrue(vcard.contains("N:Nguyễn;Hoàng Cường;;;\r\n"))
        assertTrue(vcard.contains("URL:https://smartscan.vn\r\n"))

        // Mọi dòng vật lý trong vCard sau khi fold phải <= 75 octets UTF-8 và khi unfold phải toàn vẹn tiếng Việt!
        val physicalLines = vcard.trimEnd('\r', '\n').split("\r\n")
        for (line in physicalLines) {
            val octetLen = line.toByteArray(StandardCharsets.UTF_8).size
            assertTrue("Folded vCard line exceeded 75 octets ($octetLen): $line", octetLen <= 75)
        }
        val unfolded = vcard.replace("\r\n ", "")
        assertTrue(unfolded.contains("ORG:Công ty TNHH Giải Pháp Số\\; Chi nhánh TP.HCM\\, Việt Nam"))
        assertTrue(unfolded.contains("TITLE:Giám đốc Kỹ thuật\\\\R&D"))
        assertTrue(
            unfolded.contains(
                "ADR;TYPE=work:;;Tầng 12\\, Tòa nhà Bitexco\\;\\nSố 2 Hải Triều\\, Quận 1\\, TP. Hồ Chí Minh\\, Việt Nam;;;;"
            )
        )

        val vcfFile = BusinessCardVcardBuilder.exportToVcfFile(
            card = card,
            outputDir = tempFolder.newFolder("vcf_out")
        ).getOrThrow()
        assertTrue(vcfFile.exists() && vcfFile.name.endsWith(".vcf"))
        assertEquals(vcard, vcfFile.readText(StandardCharsets.UTF_8))
    }
}
