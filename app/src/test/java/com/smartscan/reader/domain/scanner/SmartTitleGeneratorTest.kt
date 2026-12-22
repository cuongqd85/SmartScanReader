package com.smartscan.reader.domain.scanner

import com.smartscan.reader.domain.ocr.NormalizedRect
import com.smartscan.reader.domain.ocr.OcrBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class SmartTitleGeneratorTest {

    private fun fixedTimestamp(year: Int, month1Based: Int, day: Int, hour: Int = 9, minute: Int = 30): Long {
        return Calendar.getInstance().apply {
            set(year, month1Based - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun extractsFirstMeaningfulHeadingAndSkipsHeadersOrNoise() {
        val ts = fixedTimestamp(2026, 12, 21)
        val blocks = listOf(
            OcrBlock("Page 1 of 5", NormalizedRect(0.4f, 0.02f, 0.6f, 0.05f)),
            OcrBlock("12 / 40", NormalizedRect(0.8f, 0.03f, 0.95f, 0.06f)),
            OcrBlock("--- *** ---", NormalizedRect(0.1f, 0.07f, 0.9f, 0.09f)),
            OcrBlock("21-12-2026", NormalizedRect(0.1f, 0.09f, 0.3f, 0.11f)),
            OcrBlock("• The Power of Daily Reading\nA short subtitle below", NormalizedRect(0.1f, 0.14f, 0.9f, 0.24f)),
            OcrBlock("Body text lower on the page.", NormalizedRect(0.1f, 0.65f, 0.9f, 0.85f))
        )

        val result = SmartTitleGenerator.extractTitleResult(blocks, ts)
        assertTrue(result.usedDetectedHeading)
        assertEquals("The Power of Daily Reading (21-12-2026)", result.title)
    }

    @Test
    fun truncatesLongTitleAtWordBoundaryWithinLimit() {
        val ts = fixedTimestamp(2026, 12, 21)
        val blocks = listOf(
            OcrBlock(
                "Understanding Modern Machine Learning Architectures for Everyday Applications",
                NormalizedRect(0.1f, 0.10f, 0.9f, 0.20f)
            )
        )
        val result = SmartTitleGenerator.extractTitleResult(blocks, ts)
        assertTrue(result.usedDetectedHeading)
        val heading = result.title.removeSuffix(" (21-12-2026)")
        assertTrue(heading.length <= SmartTitleGenerator.MAX_HEADING_LENGTH)
        assertFalse(heading.endsWith(" "))
        assertEquals("Understanding Modern Machine Learning", heading)
    }

    @Test
    fun fallsBackToScanDateTimeWhenNoTextOrOnlyNoiseExists() {
        val ts = fixedTimestamp(2026, 12, 21, 14, 5)
        val emptyResult = SmartTitleGenerator.extractTitleResult(emptyList(), ts)
        assertFalse(emptyResult.usedDetectedHeading)
        assertEquals("Scan 21-12-2026 14:05", emptyResult.title)

        val noiseOnly = listOf(
            OcrBlock("123456", NormalizedRect(0.1f, 0.1f, 0.5f, 0.2f)),
            OcrBlock("https://example.com/page", NormalizedRect(0.1f, 0.2f, 0.8f, 0.25f)),
            OcrBlock("Trang 2", NormalizedRect(0.4f, 0.02f, 0.6f, 0.05f))
        )
        val noiseResult = SmartTitleGenerator.extractTitleResult(noiseOnly, ts)
        assertFalse(noiseResult.usedDetectedHeading)
        assertEquals("Scan 21-12-2026 14:05", noiseResult.title)
    }

    @Test
    fun sanitizesInvalidFilenameCharactersAndPreservesVietnamese() {
        val ts = fixedTimestamp(2026, 12, 21)
        val blocks = listOf(
            OcrBlock("Báo cáo: Kết quả/Tháng 12?", NormalizedRect(0.1f, 0.12f, 0.9f, 0.20f))
        )
        val title = SmartTitleGenerator.extractTitle(blocks, ts)
        assertFalse(title.contains(':'))
        assertFalse(title.contains('/'))
        assertFalse(title.contains('?'))
        assertEquals("Báo cáo Kết quả Tháng 12 (21-12-2026)", title)
    }

    @Test
    fun smartTitleV2ExcludesNonDocNumbersKeepsAccentedSummaryAndValidatesDates() {
        val ts = fixedTimestamp(2026, 12, 21)

        // Loại trừ Mã số, Số ĐT, Số TK, Số nhà, Số lượng khỏi số hiệu văn bản.
        val nonDocNumberBlocks = listOf(
            OcrBlock("Mã số: 0102030405", NormalizedRect(0.1f, 0.05f, 0.8f, 0.09f)),
            OcrBlock("Số ĐT: 0912345678", NormalizedRect(0.1f, 0.10f, 0.8f, 0.14f)),
            OcrBlock("Số TK: 123456789", NormalizedRect(0.1f, 0.15f, 0.8f, 0.19f)),
            OcrBlock("Số nhà: 45 Nguyễn Trãi", NormalizedRect(0.1f, 0.20f, 0.8f, 0.24f)),
            OcrBlock("Số lượng: 12 bộ", NormalizedRect(0.1f, 0.25f, 0.8f, 0.29f)),
            OcrBlock("Số liệu kinh tế quý 4", NormalizedRect(0.1f, 0.30f, 0.8f, 0.35f))
        )
        val nonDocResult = SmartTitleGenerator.extractSmartTitleV2(
            nonDocNumberBlocks,
            ts,
            TitleNamingOptions(stripAccents = false)
        )
        assertFalse(nonDocResult.isOfficialDocument)
        assertEquals("", nonDocResult.docNumber)
        assertEquals("261221_Số nhà 45 Nguyễn Trãi", nonDocResult.title)

        // Giữ nguyên "Phong cách..." và "So sánh..." (không xóa nhầm như "Phòng"/"Sở").
        val agencyLookalike = listOf(
            OcrBlock("Phong cách làm việc mới", NormalizedRect(0.1f, 0.10f, 0.8f, 0.16f)),
            OcrBlock("So sánh hiệu năng thiết bị", NormalizedRect(0.1f, 0.18f, 0.8f, 0.24f))
        )
        val lookalikeResult = SmartTitleGenerator.extractSmartTitleV2(
            agencyLookalike,
            ts,
            TitleNamingOptions(stripAccents = false)
        )
        assertEquals("261221_Phong cách làm việc mới", lookalikeResult.title)

        // Giữ đúng dấu tiếng Việt sau "Về việc" khi stripAccents = false
        val officialBlocks = listOf(
            OcrBlock("Sở Giáo dục và Đào tạo", NormalizedRect(0.1f, 0.05f, 0.5f, 0.10f)),
            OcrBlock("Số: 125/QĐ-UBND", NormalizedRect(0.1f, 0.11f, 0.5f, 0.15f)),
            OcrBlock("Ngày: 2026-11-05", NormalizedRect(0.55f, 0.11f, 0.9f, 0.15f)),
            OcrBlock("Về việc phê duyệt kế hoạch năm học", NormalizedRect(0.1f, 0.18f, 0.9f, 0.24f))
        )
        val officialAccented = SmartTitleGenerator.extractSmartTitleV2(
            officialBlocks,
            ts,
            TitleNamingOptions(stripAccents = false)
        )
        assertTrue(officialAccented.isOfficialDocument)
        assertEquals("261105_QD_125_Phê duyệt kế hoạch năm học", officialAccented.title)

        // Kiểm tra LocalDate hợp lệ & hỗ trợ ISO / English dates
        assertEquals(null, SmartTitleGenerator.extractVietnameseDateYyMmDd("Ngày 31/02/2026"))
        assertEquals("261221", SmartTitleGenerator.extractVietnameseDateYyMmDd("Issued on 2026-12-21"))
        assertEquals("261221", SmartTitleGenerator.extractVietnameseDateYyMmDd("Date: 21 Dec 2026"))
        assertEquals("261221", SmartTitleGenerator.extractVietnameseDateYyMmDd("December 21, 2026"))
    }
}
