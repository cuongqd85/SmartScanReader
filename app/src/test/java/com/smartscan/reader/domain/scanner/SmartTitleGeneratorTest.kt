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
}
