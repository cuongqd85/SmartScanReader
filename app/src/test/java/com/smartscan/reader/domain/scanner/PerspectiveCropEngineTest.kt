package com.smartscan.reader.domain.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PerspectiveCropEngineTest {

    private fun argb(r: Int, g: Int, b: Int): Int {
        return (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }

    @Test
    fun orderCornersClockwiseNormalizesScrambledPoints() {
        val tl = NormalizedPoint(0.15f, 0.10f)
        val tr = NormalizedPoint(0.85f, 0.12f)
        val br = NormalizedPoint(0.92f, 0.88f)
        val bl = NormalizedPoint(0.08f, 0.86f)

        val ordered = PerspectiveCropEngine.orderCornersClockwise(listOf(br, tl, bl, tr))
        assertEquals(tl, ordered.topLeft)
        assertEquals(tr, ordered.topRight)
        assertEquals(br, ordered.bottomRight)
        assertEquals(bl, ordered.bottomLeft)
        assertTrue(PerspectiveCropEngine.isConvex(ordered))
    }

    @Test
    fun isConvexAcceptsValidQuadsAndRejectsConcaveSelfIntersectingOrTinyQuads() {
        val validRect = NormalizedQuad.SAFE_DEFAULT
        assertTrue(PerspectiveCropEngine.isConvex(validRect))

        val validTrapezoid = NormalizedQuad(
            topLeft = NormalizedPoint(0.22f, 0.14f),
            topRight = NormalizedPoint(0.78f, 0.14f),
            bottomRight = NormalizedPoint(0.92f, 0.88f),
            bottomLeft = NormalizedPoint(0.08f, 0.88f)
        )
        assertTrue(PerspectiveCropEngine.isConvex(validTrapezoid))

        // Concave dart: bottomRight pulled inside triangle (TL, TR, BL)
        val concave = NormalizedQuad(
            topLeft = NormalizedPoint(0.1f, 0.1f),
            topRight = NormalizedPoint(0.9f, 0.1f),
            bottomRight = NormalizedPoint(0.35f, 0.35f),
            bottomLeft = NormalizedPoint(0.1f, 0.9f)
        )
        assertFalse(PerspectiveCropEngine.isConvex(concave))

        // Self-intersecting bowtie (swapped BR & BL)
        val bowtie = NormalizedQuad(
            topLeft = NormalizedPoint(0.1f, 0.1f),
            topRight = NormalizedPoint(0.9f, 0.1f),
            bottomRight = NormalizedPoint(0.1f, 0.9f),
            bottomLeft = NormalizedPoint(0.9f, 0.9f)
        )
        assertFalse(PerspectiveCropEngine.isConvex(bowtie))

        // Counter-clockwise flipped winding
        val flipped = NormalizedQuad(
            topLeft = NormalizedPoint(0.9f, 0.1f),
            topRight = NormalizedPoint(0.1f, 0.1f),
            bottomRight = NormalizedPoint(0.1f, 0.9f),
            bottomLeft = NormalizedPoint(0.9f, 0.9f)
        )
        assertFalse(PerspectiveCropEngine.isConvex(flipped))

        // Tiny collapsed quad
        val tiny = NormalizedQuad(
            topLeft = NormalizedPoint(0.50f, 0.50f),
            topRight = NormalizedPoint(0.52f, 0.50f),
            bottomRight = NormalizedPoint(0.52f, 0.52f),
            bottomLeft = NormalizedPoint(0.50f, 0.52f)
        )
        assertFalse(PerspectiveCropEngine.isConvex(tiny))
    }

    @Test
    fun tryMoveCornerAndEdgePreventConcavity() {
        val base = NormalizedQuad.SAFE_DEFAULT
        // Dragging bottomRight all the way past topLeft must never produce a concave or flipped quad.
        val movedCorner = PerspectiveCropEngine.tryMoveCorner(
            quad = base,
            cornerIndex = 2,
            target = NormalizedPoint(0.02f, 0.02f)
        )
        assertTrue(PerspectiveCropEngine.isConvex(movedCorner))

        // Dragging top edge far downward past bottom edge stays strictly convex.
        val movedEdge = PerspectiveCropEngine.tryMoveEdge(
            quad = base,
            edgeIndex = 0,
            deltaX = 0f,
            deltaY = 0.95f
        )
        assertTrue(PerspectiveCropEngine.isConvex(movedEdge))
        assertTrue(movedEdge.topLeft.y < movedEdge.bottomLeft.y)
    }

    @Test
    fun quadRotationAndInverseSourceMappingAreConsistent() {
        val original = NormalizedQuad(
            topLeft = NormalizedPoint(0.10f, 0.20f),
            topRight = NormalizedPoint(0.80f, 0.25f),
            bottomRight = NormalizedPoint(0.85f, 0.90f),
            bottomLeft = NormalizedPoint(0.15f, 0.85f)
        )
        val after4Rotations = original.rotated90().rotated90().rotated90().rotated90()
        for (i in 0..3) {
            assertEquals(original.points[i].x, after4Rotations.points[i].x, 0.001f)
            assertEquals(original.points[i].y, after4Rotations.points[i].y, 0.001f)
        }

        // Verify mapRotatedPointToSource maps rotated top-left (0,0) at 90° CW back to original bottom-left (0,1).
        val mapped = PerspectiveCropEngine.mapRotatedPointToSource(NormalizedPoint(0f, 0f), rotationQuarterTurns = 1)
        assertEquals(0f, mapped.x, 0.001f)
        assertEquals(1f, mapped.y, 0.001f)
    }

    @Test
    fun estimateOutputDimensionsPreservesGeometryAndClampsToMaxDimension() {
        val full = NormalizedQuad.FULL
        val fullSize = PerspectiveCropEngine.estimateOutputDimensions(full, 1200, 1600, maxDimension = 2480)
        assertEquals(1200, fullSize.width)
        assertEquals(1600, fullSize.height)

        val clampedSize = PerspectiveCropEngine.estimateOutputDimensions(full, 3000, 4000, maxDimension = 2000)
        assertEquals(1500, clampedSize.width)
        assertEquals(2000, clampedSize.height)

        // Trapezoid: top edge shorter (500px), bottom edge wider (1000px), side edges ~1410px
        val trap = NormalizedQuad(
            topLeft = NormalizedPoint(0.25f, 0.15f),
            topRight = NormalizedPoint(0.75f, 0.15f),
            bottomRight = NormalizedPoint(1.0f, 0.85f),
            bottomLeft = NormalizedPoint(0.0f, 0.85f)
        )
        val trapSize = PerspectiveCropEngine.estimateOutputDimensions(trap, 1000, 2000, maxDimension = 2480)
        assertEquals(1000, trapSize.width)
        // Side length = hypot(250, 1400) ≈ 1422 px
        assertTrue("Expected height near 1422, got ${trapSize.height}", trapSize.height in 1418..1426)
    }

    @Test
    fun autoDetectDocumentQuadFindsLightPaperOnDarkBackground() {
        val w = 240
        val h = 320
        val darkDesk = argb(26, 28, 34)
        val whitePaper = argb(246, 246, 244)
        val darkInk = argb(30, 30, 30)
        val pixels = IntArray(w * h) { darkDesk }

        val left = (w * 0.15f).toInt()
        val right = (w * 0.85f).toInt()
        val top = (h * 0.12f).toInt()
        val bottom = (h * 0.88f).toInt()

        for (y in top..bottom) {
            for (x in left..right) {
                pixels[y * w + x] = whitePaper
            }
        }
        // Add synthetic black text lines inside the paper (must NOT confuse border flood-fill)
        for (lineY in (top + 25)..(bottom - 25) step 18) {
            for (dy in 0..3) {
                for (x in (left + 16)..(right - 16)) {
                    pixels[(lineY + dy) * w + x] = darkInk
                }
            }
        }
        // Add small stray bright coin on desk outside paper (must be ignored in favor of largest component)
        for (y in 4..10) {
            for (x in 4..10) {
                pixels[y * w + x] = whitePaper
            }
        }

        val detected = PerspectiveCropEngine.autoDetectDocumentQuad(pixels, w, h)
        assertTrue(PerspectiveCropEngine.isConvex(detected))
        assertEquals(0.15f, detected.topLeft.x, 0.03f)
        assertEquals(0.12f, detected.topLeft.y, 0.03f)
        assertEquals(0.85f, detected.topRight.x, 0.03f)
        assertEquals(0.12f, detected.topRight.y, 0.03f)
        assertEquals(0.85f, detected.bottomRight.x, 0.03f)
        assertEquals(0.88f, detected.bottomRight.y, 0.03f)
        assertEquals(0.15f, detected.bottomLeft.x, 0.03f)
        assertEquals(0.88f, detected.bottomLeft.y, 0.03f)
    }

    @Test
    fun autoDetectDocumentQuadDetectsPerspectiveTrapezoidOnDarkBackground() {
        val w = 240
        val h = 320
        val darkBg = argb(20, 22, 26)
        val paper = argb(242, 242, 240)
        val pixels = IntArray(w * h) { darkBg }

        val topY = (h * 0.15f).toInt()
        val botY = (h * 0.85f).toInt()
        for (y in topY..botY) {
            val t = (y - topY).toFloat() / (botY - topY).toFloat()
            val xL = (w * (0.24f - 0.14f * t)).toInt()
            val xR = (w * (0.76f + 0.14f * t)).toInt()
            for (x in xL..xR) {
                pixels[y * w + x] = paper
            }
        }

        val detected = PerspectiveCropEngine.autoDetectDocumentQuad(pixels, w, h)
        assertTrue(PerspectiveCropEngine.isConvex(detected))
        val topWidth = detected.topRight.x - detected.topLeft.x
        val bottomWidth = detected.bottomRight.x - detected.bottomLeft.x
        assertTrue("Expected trapezoid bottom wider than top ($topWidth vs $bottomWidth)", bottomWidth > topWidth + 0.15f)
        assertEquals(0.24f, detected.topLeft.x, 0.04f)
        assertEquals(0.76f, detected.topRight.x, 0.04f)
        assertEquals(0.10f, detected.bottomLeft.x, 0.04f)
        assertEquals(0.90f, detected.bottomRight.x, 0.04f)
    }

    @Test
    fun autoDetectDocumentQuadFallsBackSafelyWhenDocumentAlreadyHasCleanWhiteMargins() {
        val w = 240
        val h = 320
        val white = argb(248, 248, 248)
        val ink = argb(25, 25, 25)
        val pixels = IntArray(w * h) { white }

        // Put text near edges — must NOT crop content; must fall back to SAFE_DEFAULT (0.06..0.94)
        for (lineY in 30..280 step 20) {
            for (x in 25..215) {
                pixels[lineY * w + x] = ink
            }
        }

        val detected = PerspectiveCropEngine.autoDetectDocumentQuad(pixels, w, h)
        assertEquals(NormalizedQuad.SAFE_DEFAULT, detected)
        assertTrue(abs(detected.topLeft.x - 0.06f) < 0.001f)
        assertTrue(abs(detected.bottomRight.y - 0.94f) < 0.001f)
    }
}
