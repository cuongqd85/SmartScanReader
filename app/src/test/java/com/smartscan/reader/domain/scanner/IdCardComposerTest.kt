package com.smartscan.reader.domain.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IdCardComposerTest {

    @Test
    fun calculateA4ActualCr80LayoutHasExactRatioSymmetryAndNoOverflow() {
        val layout = IdCardLayoutCalculator.calculateA4Layout(
            outputHeightPx = 2480,
            style = IdCardLayoutStyle.A4_VERTICAL_CR80_ACTUAL
        )

        // A4 portrait aspect ratio ~ 210 / 297
        val expectedA4Aspect = IdCardLayoutCalculator.A4_WIDTH_MM / IdCardLayoutCalculator.A4_HEIGHT_MM
        val actualA4Aspect = layout.pageWidthPx.toFloat() / layout.pageHeightPx.toFloat()
        assertEquals(expectedA4Aspect, actualA4Aspect, 0.005f)

        // Exact CR-80 physical aspect ratio (85.6 / 53.98) for both front and back slots
        val expectedCardAspect = IdCardLayoutCalculator.CR80_ASPECT_RATIO
        assertEquals(expectedCardAspect, layout.frontRect.width / layout.frontRect.height, 0.005f)
        assertEquals(expectedCardAspect, layout.backRect.width / layout.backRect.height, 0.005f)

        // Physical scale on A4: 85.6 mm / 210 mm ≈ 40.76% of A4 width
        val widthFraction = layout.frontRect.width / layout.pageWidthPx.toFloat()
        assertEquals(85.6f / 210f, widthFraction, 0.005f)

        // Horizontal symmetry (centered)
        val leftMargin = layout.frontRect.left
        val rightMargin = layout.pageWidthPx - layout.frontRect.right
        assertEquals(leftMargin, rightMargin, 0.5f)
        assertEquals(layout.frontRect.left, layout.backRect.left, 0.5f)
        assertEquals(layout.frontRect.right, layout.backRect.right, 0.5f)

        // Vertical symmetry & clear non-overlapping gap
        val topMargin = layout.frontRect.top
        val bottomMargin = layout.pageHeightPx - layout.backRect.bottom
        assertEquals(topMargin, bottomMargin, 0.5f)
        assertEquals(layout.gapPx, layout.backRect.top - layout.frontRect.bottom, 0.5f)
        assertTrue("Gap between front and back must be positive", layout.gapPx > 100f)

        // Zero margin overflow
        assertTrue(layout.frontRect.left > 0f && layout.frontRect.top > 0f)
        assertTrue(layout.frontRect.right < layout.pageWidthPx)
        assertTrue(layout.backRect.bottom < layout.pageHeightPx)
    }

    @Test
    fun calculateA4LargeCr80LayoutKeepsRatioAndFitsWithinMargins() {
        val actualLayout = IdCardLayoutCalculator.calculateA4Layout(
            outputHeightPx = 2480,
            style = IdCardLayoutStyle.A4_VERTICAL_CR80_ACTUAL
        )
        val largeLayout = IdCardLayoutCalculator.calculateA4Layout(
            outputHeightPx = 2480,
            style = IdCardLayoutStyle.A4_VERTICAL_CR80_LARGE
        )

        assertTrue(largeLayout.frontRect.width > actualLayout.frontRect.width)
        assertEquals(
            IdCardLayoutCalculator.CR80_ASPECT_RATIO,
            largeLayout.frontRect.width / largeLayout.frontRect.height,
            0.005f
        )
        assertEquals(
            largeLayout.frontRect.top,
            largeLayout.pageHeightPx - largeLayout.backRect.bottom,
            0.5f
        )
        assertTrue(largeLayout.frontRect.left > 0f)
        assertTrue(largeLayout.backRect.bottom < largeLayout.pageHeightPx)
        assertTrue(largeLayout.backRect.top > largeLayout.frontRect.bottom)
    }

    @Test
    fun calculateCardDrawRectFillsNearCr80AndFitsUncroppedImagesWithoutClipping() {
        val slot = IdCardRectPx(100f, 200f, 956f, 740f) // 856 x 540 (CR-80)

        // Nearly CR-80 image -> fills slot cleanly
        val matched = IdCardLayoutCalculator.calculateCardDrawRect(1600, 1020, slot)
        assertEquals(slot, matched)

        // Square photo -> fits inside slot centered, never overflows slot bounds
        val squareFitted = IdCardLayoutCalculator.calculateCardDrawRect(1000, 1000, slot)
        assertTrue(squareFitted.left >= slot.left)
        assertTrue(squareFitted.right <= slot.right)
        assertTrue(squareFitted.top >= slot.top)
        assertTrue(squareFitted.bottom <= slot.bottom)
        assertEquals(squareFitted.width, squareFitted.height, 0.5f)
        assertEquals(
            squareFitted.left - slot.left,
            slot.right - squareFitted.right,
            0.5f
        )
    }

    @Test
    fun supportedFiltersAndDefaultWatermarkAreProperlyConfigured() {
        assertEquals(
            listOf(PageFilter.ORIGINAL, PageFilter.SHARP_TEXT, PageFilter.MAGIC_COLOR),
            IdCardComposeOptions.SUPPORTED_FILTERS
        )
        val defaults = IdCardComposeOptions()
        assertTrue(defaults.watermarkText.contains(IdCardComposeOptions.DEFAULT_ID_WATERMARK))
    }
}
