package com.smartscan.reader.domain.export

import com.smartscan.reader.domain.scanner.ImageSize
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LongImageLayoutCalculatorTest {

    @Test
    fun singlePageHasNoDividerAndDoesNotUpscaleSmallImage() {
        val layout = LongImageLayoutCalculator.calculateLayout(
            pageSizes = listOf(ImageSize(800, 1100)),
            preferredWidthPx = 1440
        )
        assertEquals(800, layout.totalWidth)
        assertEquals(1100, layout.totalHeight)
        assertEquals(0, layout.dividerHeightPx)
        assertEquals(0, layout.truncatedPageCount)
        assertEquals(1, layout.pageRects.size)
        assertEquals(0, layout.pageRects[0].top)
        assertEquals(1100, layout.pageRects[0].height)
    }

    @Test
    fun multiPageStitchesVerticallyWithDividersAndPreservesAspect() {
        val pages = listOf(
            ImageSize(2000, 3000), // aspect 1.5
            ImageSize(2000, 1000), // aspect 0.5
            ImageSize(2000, 2000)  // aspect 1.0
        )
        val layout = LongImageLayoutCalculator.calculateLayout(
            pageSizes = pages,
            preferredWidthPx = 1000,
            dividerPx = 10
        )
        assertEquals(1000, layout.totalWidth)
        assertEquals(1500 + 10 + 500 + 10 + 1000, layout.totalHeight)
        assertEquals(3, layout.pageRects.size)
        assertEquals(0, layout.pageRects[0].top)
        assertEquals(1500, layout.pageRects[0].height)
        assertEquals(1510, layout.pageRects[1].top)
        assertEquals(500, layout.pageRects[1].height)
        assertEquals(2020, layout.pageRects[2].top)
        assertEquals(1000, layout.pageRects[2].height)
    }

    @Test
    fun capsAtMax15PagesAndRespectsHeightAndPixelSafetyLimitsAgainstOom() {
        val twentyTallA4Pages = List(20) { ImageSize(2480, 3508) }
        val layout = LongImageLayoutCalculator.calculateLayout(
            pageSizes = twentyTallA4Pages,
            preferredWidthPx = LongImageLayoutCalculator.preferredWidthFor(PdfQualityPreset.HIGH)
        )

        assertEquals(LongImageLayoutCalculator.MAX_PAGES_PER_LONG_IMAGE, layout.pageRects.size)
        assertEquals(5, layout.truncatedPageCount)
        assertTrue(
            "Total height (${layout.totalHeight}) must not exceed ${LongImageLayoutCalculator.MAX_TOTAL_HEIGHT_PX}",
            layout.totalHeight <= LongImageLayoutCalculator.MAX_TOTAL_HEIGHT_PX
        )
        val totalPixels = layout.totalWidth.toLong() * layout.totalHeight.toLong()
        assertTrue(
            "Total pixels ($totalPixels) must stay within safe memory ceiling",
            totalPixels <= LongImageLayoutCalculator.MAX_TOTAL_PIXELS + layout.totalWidth * 100L
        )
        // Các trang nối tiếp không chồng lấn nhau
        for (i in 1 until layout.pageRects.size) {
            val prev = layout.pageRects[i - 1]
            val curr = layout.pageRects[i]
            assertEquals(prev.top + prev.height + layout.dividerHeightPx, curr.top)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyPageListThrowsIllegalArgumentException() {
        LongImageLayoutCalculator.calculateLayout(emptyList())
    }
}
