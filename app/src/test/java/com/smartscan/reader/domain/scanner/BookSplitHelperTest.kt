package com.smartscan.reader.domain.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookSplitHelperTest {

    @Test
    fun computeSplitPlanDefaultSplitsEvenlyLeftToRight() {
        val plan = BookSplitCalculator.computeSplitPlan(
            imageWidth = 2000,
            imageHeight = 1400,
            options = BookSplitOptions()
        )
        assertEquals(1000, plan.splitX)
        assertEquals(BookHalfCropRect(0, 0, 1000, 1400), plan.leftHalfRect)
        assertEquals(BookHalfCropRect(1000, 0, 2000, 1400), plan.rightHalfRect)
        assertEquals(plan.leftHalfRect, plan.firstPageRect)
        assertEquals(plan.rightHalfRect, plan.secondPageRect)
    }

    @Test
    fun computeSplitPlanRightToLeftReversesPageOrder() {
        val plan = BookSplitCalculator.computeSplitPlan(
            imageWidth = 2000,
            imageHeight = 1400,
            options = BookSplitOptions(
                splitRatio = 0.45f,
                readingDirection = BookReadingDirection.RIGHT_TO_LEFT
            )
        )
        assertEquals(900, plan.splitX)
        assertEquals(BookHalfCropRect(900, 0, 2000, 1400), plan.firstPageRect)
        assertEquals(BookHalfCropRect(0, 0, 900, 1400), plan.secondPageRect)
    }

    @Test
    fun computeSplitPlanPositiveGutterTrimsSpineShadowAndNegativeGutterKeepsOverlap() {
        // Positive gutter (+3%): trims 60px on each side of the center spine (total 120px dark crease removed)
        val trimmed = BookSplitCalculator.computeSplitPlan(
            imageWidth = 2000,
            imageHeight = 1200,
            options = BookSplitOptions(splitRatio = 0.50f, gutterMarginRatio = 0.03f)
        )
        assertEquals(940, trimmed.leftHalfRect.right)
        assertEquals(1060, trimmed.rightHalfRect.left)
        assertTrue(trimmed.leftHalfRect.right < trimmed.rightHalfRect.left)

        // Negative gutter (-2%): keeps 40px safety overlap past spine on each page
        val overlap = BookSplitCalculator.computeSplitPlan(
            imageWidth = 2000,
            imageHeight = 1200,
            options = BookSplitOptions(splitRatio = 0.50f, gutterMarginRatio = -0.02f)
        )
        assertEquals(1040, overlap.leftHalfRect.right)
        assertEquals(960, overlap.rightHalfRect.left)
        assertTrue(overlap.leftHalfRect.right > overlap.splitX)
        assertTrue(overlap.rightHalfRect.left < overlap.splitX)
    }

    @Test
    fun computeSplitPlanClampsOutOfRangeRatiosSafely() {
        val extremeLow = BookSplitCalculator.computeSplitPlan(
            imageWidth = 1000,
            imageHeight = 800,
            options = BookSplitOptions(splitRatio = 0.05f, gutterMarginRatio = 0.50f)
        )
        assertEquals(250, extremeLow.splitX)
        assertTrue(extremeLow.leftHalfRect.width > 0)
        assertTrue(extremeLow.rightHalfRect.width > 0)
        assertTrue(extremeLow.rightHalfRect.right == 1000)

        val extremeHigh = BookSplitCalculator.computeSplitPlan(
            imageWidth = 1000,
            imageHeight = 800,
            options = BookSplitOptions(splitRatio = 0.99f, gutterMarginRatio = -0.50f)
        )
        assertEquals(750, extremeHigh.splitX)
        assertTrue(extremeHigh.leftHalfRect.right <= 1000)
        assertTrue(extremeHigh.rightHalfRect.left >= 0)
    }
}
