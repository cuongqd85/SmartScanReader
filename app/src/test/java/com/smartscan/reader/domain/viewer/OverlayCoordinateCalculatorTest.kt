package com.smartscan.reader.domain.viewer

import com.smartscan.reader.data.local.entity.ParagraphEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayCoordinateCalculatorTest {

    private fun makeParagraph(
        id: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        translated: String? = null
    ) = ParagraphEntity(
        id = id,
        pageId = "page1",
        orderIndex = 0,
        text = "Sample text for $id.",
        translatedText = translated,
        bboxLeft = left,
        bboxTop = top,
        bboxRight = right,
        bboxBottom = bottom
    )

    @Test
    fun hasValidBboxRejectsEmptyDegenerateAndNonFiniteCoords() {
        assertFalse(hasValid(0f, 0f, 0f, 0f))
        assertFalse(hasValid(0.5f, 0.2f, 0.5f, 0.8f))
        assertFalse(hasValid(0.6f, 0.2f, 0.4f, 0.8f))
        assertFalse(hasValid(0.1f, 0.2f, 0.1005f, 0.8f))
        assertFalse(hasValid(Float.NaN, 0.1f, 0.5f, 0.5f))
        assertFalse(hasValid(0.1f, Float.POSITIVE_INFINITY, 0.5f, 0.5f))
        assertTrue(hasValid(0.1f, 0.2f, 0.9f, 0.4f))
    }

    private fun hasValid(l: Float, t: Float, r: Float, b: Float): Boolean =
        OverlayCoordinateCalculator.hasValidBbox(makeParagraph("p", l, t, r, b))

    @Test
    fun calculateFitRectCentersPortraitImageWithPadding() {
        // Container 1000x2000, image 500x500 (square), padding 50px => avail 900x1900 => draw 900x900
        val rect = OverlayCoordinateCalculator.calculateFitRect(
            containerWidth = 1000f,
            containerHeight = 2000f,
            imageWidth = 500f,
            imageHeight = 500f,
            paddingPx = 50f
        )
        assertEquals(50f, rect.left, 0.01f)
        assertEquals(950f, rect.right, 0.01f)
        assertEquals(550f, rect.top, 0.01f)
        assertEquals(1450f, rect.bottom, 0.01f)
    }

    @Test
    fun calculateFitRectReturnsEmptyRectForInvalidDimensions() {
        val rect = OverlayCoordinateCalculator.calculateFitRect(0f, 1000f, 500f, 800f)
        assertEquals(0f, rect.width, 0.001f)
        assertEquals(0f, rect.height, 0.001f)
    }

    @Test
    fun computeRegionsMapsNormalizedBboxAndTracksTranslationStatus() {
        val paragraphs = listOf(
            makeParagraph("p1", 0.1f, 0.1f, 0.9f, 0.3f, translated = "Xin chào"),
            makeParagraph("p2", 0f, 0f, 0f, 0f), // invalid, should be skipped
            makeParagraph("p3", -0.2f, 0.5f, 1.4f, 0.8f, translated = null) // clamped to 0..1
        )
        val regions = OverlayCoordinateCalculator.computeRegions(
            containerWidth = 1000f,
            containerHeight = 1000f,
            imageWidth = 1000f,
            imageHeight = 1000f,
            paragraphs = paragraphs,
            paddingPx = 0f
        )
        assertEquals(2, regions.size)

        val r1 = regions[0]
        assertEquals("p1", r1.paragraph.id)
        assertEquals(0, r1.paragraphIndex)
        assertTrue(r1.hasTranslation)
        assertEquals(100f, r1.rect.left, 0.01f)
        assertEquals(100f, r1.rect.top, 0.01f)
        assertEquals(900f, r1.rect.right, 0.01f)
        assertEquals(300f, r1.rect.bottom, 0.01f)

        val r3 = regions[1]
        assertEquals("p3", r3.paragraph.id)
        assertEquals(2, r3.paragraphIndex)
        assertFalse(r3.hasTranslation)
        assertEquals(0f, r3.rect.left, 0.01f)
        assertEquals(1000f, r3.rect.right, 0.01f)
        assertEquals(500f, r3.rect.top, 0.01f)
        assertEquals(800f, r3.rect.bottom, 0.01f)
    }

    @Test
    fun forwardAndInverseTransformAreExactInversesUnderZoomAndPan() {
        val transform = ZoomTransform(scale = 2.5f, offsetX = -180f, offsetY = 240f)
        val pointX = 320f
        val pointY = 410f

        val (sx, sy) = OverlayCoordinateCalculator.forwardTransformPoint(
            pointX = pointX,
            pointY = pointY,
            containerWidth = 1080f,
            containerHeight = 1920f,
            transform = transform
        )
        val (rx, ry) = OverlayCoordinateCalculator.inverseTransformPoint(
            screenX = sx,
            screenY = sy,
            containerWidth = 1080f,
            containerHeight = 1920f,
            transform = transform
        )
        assertEquals(pointX, rx, 0.01f)
        assertEquals(pointY, ry, 0.01f)
    }

    @Test
    fun hitTestParagraphTracksPointsAccuratelyAfterZoomAndPan() {
        val p1 = makeParagraph("p1", 0.1f, 0.1f, 0.9f, 0.25f)
        val p2 = makeParagraph("p2", 0.1f, 0.6f, 0.9f, 0.8f)
        val paragraphs = listOf(p1, p2)
        val containerW = 1000f
        val containerH = 1000f
        val transform = ZoomTransform(scale = 2.0f, offsetX = 120f, offsetY = -200f)

        // Center of p2 in untransformed coords = (500, 700)
        val (screenX, screenY) = OverlayCoordinateCalculator.forwardTransformPoint(
            pointX = 500f,
            pointY = 700f,
            containerWidth = containerW,
            containerHeight = containerH,
            transform = transform
        )

        val hit = OverlayCoordinateCalculator.hitTestParagraph(
            screenX = screenX,
            screenY = screenY,
            containerWidth = containerW,
            containerHeight = containerH,
            imageWidth = 1000f,
            imageHeight = 1000f,
            paragraphs = paragraphs,
            transform = transform
        )
        assertNotNull(hit)
        assertEquals("p2", hit!!.paragraph.id)

        // Tapping outside both boxes returns null
        val (missX, missY) = OverlayCoordinateCalculator.forwardTransformPoint(
            pointX = 500f,
            pointY = 450f,
            containerWidth = containerW,
            containerHeight = containerH,
            transform = transform
        )
        val miss = OverlayCoordinateCalculator.hitTestParagraph(
            screenX = missX,
            screenY = missY,
            containerWidth = containerW,
            containerHeight = containerH,
            imageWidth = 1000f,
            imageHeight = 1000f,
            paragraphs = paragraphs,
            transform = transform
        )
        assertNull(miss)
    }

    @Test
    fun hitTestPrefersSmallerNestedRegionWhenOverlapping() {
        val outer = makeParagraph("outer", 0.1f, 0.1f, 0.9f, 0.9f)
        val inner = makeParagraph("inner", 0.3f, 0.3f, 0.6f, 0.5f)
        val hit = OverlayCoordinateCalculator.hitTestParagraph(
            screenX = 450f,
            screenY = 400f,
            containerWidth = 1000f,
            containerHeight = 1000f,
            imageWidth = 1000f,
            imageHeight = 1000f,
            paragraphs = listOf(outer, inner)
        )
        assertNotNull(hit)
        assertEquals("inner", hit!!.paragraph.id)
    }

    @Test
    fun clampOffsetResetsToZeroAtBaseScaleAndBoundsPanWhenZoomed() {
        val (x1, y1) = OverlayCoordinateCalculator.clampOffset(150f, -200f, 1000f, 2000f, 1.0f)
        assertEquals(0f, x1, 0.01f)
        assertEquals(0f, y1, 0.01f)

        // At scale 2.0: maxOffsetX = 500, maxOffsetY = 1000
        val (x2, y2) = OverlayCoordinateCalculator.clampOffset(800f, -1500f, 1000f, 2000f, 2.0f)
        assertEquals(500f, x2, 0.01f)
        assertEquals(-1000f, y2, 0.01f)
    }
}
