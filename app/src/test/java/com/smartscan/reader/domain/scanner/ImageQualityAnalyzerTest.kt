package com.smartscan.reader.domain.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class ImageQualityAnalyzerTest {

    private fun grayArgb(v: Int): Int {
        val c = v.coerceIn(0, 255)
        return (0xFF shl 24) or (c shl 16) or (c shl 8) or c
    }

    private fun makeSharpTextPage(width: Int, height: Int, sparse: Boolean = false): IntArray {
        val pixels = IntArray(width * height) { grayArgb(245) }
        val startY = if (sparse) height / 3 else 12
        val endY = if (sparse) height / 3 + 36 else height - 12
        val startX = if (sparse) width / 4 else 12
        val endX = if (sparse) width / 2 else width - 12

        var y = startY
        while (y < endY) {
            for (dy in 0..2) {
                val py = y + dy
                if (py >= height) break
                for (x in startX until endX) {
                    // Tạo nét chữ đứng sắc nét xen kẽ khoảng trắng.
                    if ((x % 6) in 0..2) {
                        pixels[py * width + x] = grayArgb(20)
                    }
                }
            }
            y += 10
        }
        return pixels
    }

    private fun boxBlur(src: IntArray, width: Int, height: Int, radius: Int, passes: Int): IntArray {
        var current = src.copyOf()
        val next = IntArray(src.size)
        repeat(passes) {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    var sum = 0
                    var count = 0
                    for (dy in -radius..radius) {
                        val ny = (y + dy).coerceIn(0, height - 1)
                        val row = ny * width
                        for (dx in -radius..radius) {
                            val nx = (x + dx).coerceIn(0, width - 1)
                            sum += (current[row + nx] and 0xFF)
                            count++
                        }
                    }
                    next[y * width + x] = grayArgb((sum.toFloat() / count).roundToInt())
                }
            }
            current = next.copyOf()
        }
        return current
    }

    @Test
    fun sharpTextPageScoresHighWithNoIssues() {
        val w = 180
        val h = 240
        val pixels = makeSharpTextPage(w, h)
        val result = ImageQualityAnalyzer.analyzePixels(pixels, w, h, originalShortEdgePx = 1080)

        assertEquals(ImageQualityLevel.SHARP, result.level)
        assertTrue("Expected score >= 75, got ${result.score}", result.score >= 75)
        assertTrue("Expected no issues, got ${result.issues}", result.issues.isEmpty())
        assertFalse(result.needsAttention)
    }

    @Test
    fun sparseTextPageWithLargeWhiteMarginsStillScoresSharp() {
        val w = 180
        val h = 240
        val pixels = makeSharpTextPage(w, h, sparse = true)
        val result = ImageQualityAnalyzer.analyzePixels(pixels, w, h, originalShortEdgePx = 1200)

        assertEquals(ImageQualityLevel.SHARP, result.level)
        assertFalse("Sparse sharp text page must not be flagged blurry", ImageQualityIssue.BLURRY in result.issues)
    }

    @Test
    fun blurredTextPageIsDetectedAsBlurry() {
        val w = 180
        val h = 240
        val sharp = makeSharpTextPage(w, h)
        val blurred = boxBlur(sharp, w, h, radius = 3, passes = 3)
        val result = ImageQualityAnalyzer.analyzePixels(blurred, w, h, originalShortEdgePx = 1080)

        assertEquals(ImageQualityLevel.BLURRY, result.level)
        assertTrue("Expected BLURRY issue, got ${result.issues}", ImageQualityIssue.BLURRY in result.issues)
        assertTrue(result.needsAttention)
        assertTrue("Expected score < 50, got ${result.score}", result.score < 50)
    }

    @Test
    fun veryDarkPageReportsTooDark() {
        val w = 120
        val h = 160
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (y % 12 in 0..2 && x % 6 in 0..2) grayArgb(10) else grayArgb(42)
        }
        val result = ImageQualityAnalyzer.analyzePixels(pixels, w, h, originalShortEdgePx = 1000)

        assertTrue(ImageQualityIssue.TOO_DARK in result.issues)
        assertTrue(result.needsAttention)
    }

    @Test
    fun overexposedWashedOutPageReportsOverexposed() {
        val w = 120
        val h = 160
        val pixels = IntArray(w * h) { grayArgb(253) }
        val result = ImageQualityAnalyzer.analyzePixels(pixels, w, h, originalShortEdgePx = 1000)

        assertTrue(ImageQualityIssue.OVEREXPOSED in result.issues)
        assertTrue(result.needsAttention)
    }

    @Test
    fun lowResolutionPageFlagsLowResolutionEvenIfSharp() {
        val w = 180
        val h = 240
        val pixels = makeSharpTextPage(w, h)
        val result = ImageQualityAnalyzer.analyzePixels(pixels, w, h, originalShortEdgePx = 420)

        assertTrue(ImageQualityIssue.LOW_RESOLUTION in result.issues)
        assertTrue(result.needsAttention)
    }

    @Test
    fun issueSerializationAndFromPersistedWorkCleanly() {
        assertNull(ImageQualityResult.fromPersisted(-1, ""))
        val raw = ImageQualityIssue.serialize(
            listOf(ImageQualityIssue.BLURRY, ImageQualityIssue.LOW_RESOLUTION, ImageQualityIssue.BLURRY)
        )
        assertEquals("BLURRY,LOW_RESOLUTION", raw)
        val restored = ImageQualityResult.fromPersisted(32, raw)
        assertNotNull(restored)
        assertEquals(32, restored!!.score)
        assertEquals(ImageQualityLevel.BLURRY, restored.level)
        assertEquals(
            listOf(ImageQualityIssue.BLURRY, ImageQualityIssue.LOW_RESOLUTION),
            restored.issues
        )
        assertTrue(restored.summaryVi().contains("Ảnh mờ"))
    }

    @Test
    fun fromPersistedMatchesAnalyzePixelsLevelThresholds() {
        val blurryHighScore = ImageQualityResult.fromPersisted(75, "BLURRY")!!
        assertEquals(ImageQualityLevel.BLURRY, blurryHighScore.level)

        val lowResHighScore = ImageQualityResult.fromPersisted(75, "LOW_RESOLUTION")!!
        assertEquals(ImageQualityLevel.BORDERLINE, lowResHighScore.level)

        val darkHighScore = ImageQualityResult.fromPersisted(80, "TOO_DARK")!!
        assertEquals(ImageQualityLevel.BORDERLINE, darkHighScore.level)

        val scoreBelow42NoIssues = ImageQualityResult.fromPersisted(41, "")!!
        assertEquals(ImageQualityLevel.BLURRY, scoreBelow42NoIssues.level)

        val scoreBorderlineNoIssues = ImageQualityResult.fromPersisted(64, "")!!
        assertEquals(ImageQualityLevel.BORDERLINE, scoreBorderlineNoIssues.level)

        val scoreSharpNoIssues = ImageQualityResult.fromPersisted(65, "")!!
        assertEquals(ImageQualityLevel.SHARP, scoreSharpNoIssues.level)

        val clamped = ImageQualityResult.fromPersisted(150, "")!!
        assertEquals(100, clamped.score)
        assertEquals(ImageQualityLevel.SHARP, clamped.level)
    }
}
