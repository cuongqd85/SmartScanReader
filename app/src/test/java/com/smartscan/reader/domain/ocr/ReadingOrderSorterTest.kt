package com.smartscan.reader.domain.ocr

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingOrderSorterTest {

    @Test
    fun singleColumnOrdersTopToBottom() {
        val blocks = listOf(
            OcrBlock("P3", NormalizedRect(0.10f, 0.60f, 0.90f, 0.78f)),
            OcrBlock("P1", NormalizedRect(0.10f, 0.10f, 0.90f, 0.28f)),
            OcrBlock("P2", NormalizedRect(0.10f, 0.35f, 0.90f, 0.53f))
        )

        val sorted = ReadingOrderSorter.sort(blocks).map { it.text }
        assertEquals(listOf("P1", "P2", "P3"), sorted)
    }

    @Test
    fun pureTwoColumnReadsLeftColumnThenRightColumn() {
        val blocks = listOf(
            OcrBlock("R1", NormalizedRect(0.53f, 0.10f, 0.93f, 0.35f)),
            OcrBlock("L2", NormalizedRect(0.07f, 0.42f, 0.47f, 0.72f)),
            OcrBlock("R2", NormalizedRect(0.53f, 0.40f, 0.93f, 0.75f)),
            OcrBlock("L1", NormalizedRect(0.07f, 0.12f, 0.47f, 0.38f))
        )

        val sorted = ReadingOrderSorter.sort(blocks).map { it.text }
        assertEquals(listOf("L1", "L2", "R1", "R2"), sorted)
    }

    @Test
    fun twoColumnWithFullWidthTitleAndFooterKeepsNaturalOrder() {
        val blocks = listOf(
            OcrBlock("FOOTER", NormalizedRect(0.15f, 0.85f, 0.85f, 0.92f)),
            OcrBlock("R2", NormalizedRect(0.53f, 0.48f, 0.92f, 0.78f)),
            OcrBlock("L1", NormalizedRect(0.08f, 0.18f, 0.47f, 0.42f)),
            OcrBlock("TITLE", NormalizedRect(0.08f, 0.05f, 0.92f, 0.12f)),
            OcrBlock("R1", NormalizedRect(0.53f, 0.18f, 0.92f, 0.44f)),
            OcrBlock("L2", NormalizedRect(0.08f, 0.46f, 0.47f, 0.76f))
        )

        val sorted = ReadingOrderSorter.sort(blocks).map { it.text }
        assertEquals(listOf("TITLE", "L1", "L2", "R1", "R2", "FOOTER"), sorted)
    }

    @Test
    fun nonOverlappingNarrowBlocksStayTopToBottom() {
        val blocks = listOf(
            OcrBlock("BOTTOM_RIGHT", NormalizedRect(0.55f, 0.60f, 0.90f, 0.75f)),
            OcrBlock("TOP_LEFT", NormalizedRect(0.10f, 0.10f, 0.45f, 0.25f))
        )

        val sorted = ReadingOrderSorter.sort(blocks).map { it.text }
        assertEquals(listOf("TOP_LEFT", "BOTTOM_RIGHT"), sorted)
    }

    @Test
    fun slightlySkewedBlocksOnSameRowSortLeftToRight() {
        val blocks = listOf(
            OcrBlock("HEADER_RIGHT", NormalizedRect(0.62f, 0.048f, 0.90f, 0.088f)),
            OcrBlock("HEADER_LEFT", NormalizedRect(0.10f, 0.052f, 0.35f, 0.092f)),
            OcrBlock("BODY", NormalizedRect(0.10f, 0.16f, 0.90f, 0.50f))
        )

        val sorted = ReadingOrderSorter.sort(blocks).map { it.text }
        assertEquals(listOf("HEADER_LEFT", "HEADER_RIGHT", "BODY"), sorted)
    }

    @Test
    fun filtersBlankBlocksAndPreservesOrderWhenBboxMissing() {
        val blocks = listOf(
            OcrBlock("   ", NormalizedRect.EMPTY),
            OcrBlock("First", NormalizedRect.EMPTY),
            OcrBlock("Second", NormalizedRect.EMPTY)
        )

        val sorted = ReadingOrderSorter.sort(blocks).map { it.text }
        assertEquals(listOf("First", "Second"), sorted)
    }

    @Test
    fun missingSingleBboxDoesNotAbortSortingOfValidBlocks() {
        val blocks = listOf(
            OcrBlock("BOTTOM", NormalizedRect(0.10f, 0.70f, 0.90f, 0.85f)),
            OcrBlock("TOP", NormalizedRect(0.10f, 0.10f, 0.90f, 0.25f)),
            OcrBlock("NO_BOX", NormalizedRect.EMPTY)
        )
        val sorted = ReadingOrderSorter.sort(blocks).map { it.text }
        assertEquals(listOf("TOP", "BOTTOM", "NO_BOX"), sorted)
    }

    @Test
    fun twoSidedShortAdminHeaderDoesNotTriggerFullTwoColumnMode() {
        val blocks = listOf(
            OcrBlock("RIGHT_MOTTO", NormalizedRect(0.55f, 0.05f, 0.92f, 0.11f)),
            OcrBlock("LEFT_AGENCY", NormalizedRect(0.08f, 0.05f, 0.45f, 0.11f)),
            OcrBlock("TITLE", NormalizedRect(0.10f, 0.20f, 0.90f, 0.28f)),
            OcrBlock("BODY_RIGHT_NOTE", NormalizedRect(0.56f, 0.35f, 0.90f, 0.40f)),
            OcrBlock("BODY_LEFT_NOTE", NormalizedRect(0.10f, 0.45f, 0.46f, 0.50f))
        )
        val sorted = ReadingOrderSorter.sort(blocks).map { it.text }
        assertEquals(
            listOf("LEFT_AGENCY", "RIGHT_MOTTO", "TITLE", "BODY_RIGHT_NOTE", "BODY_LEFT_NOTE"),
            sorted
        )
    }
}
