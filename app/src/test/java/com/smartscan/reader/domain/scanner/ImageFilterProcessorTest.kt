package com.smartscan.reader.domain.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageFilterProcessorTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int {
        return ((a and 0xFF) shl 24) or
            ((r and 0xFF) shl 16) or
            ((g and 0xFF) shl 8) or
            (b and 0xFF)
    }

    private fun red(px: Int) = (px ushr 16) and 0xFF
    private fun green(px: Int) = (px ushr 8) and 0xFF
    private fun blue(px: Int) = px and 0xFF
    private fun alpha(px: Int) = (px ushr 24) and 0xFF

    @Test
    fun originalFilterReturnsIdenticalCopyWithoutMutatingSource() {
        val src = intArrayOf(
            argb(255, 10, 20, 30),
            argb(255, 200, 150, 100),
            argb(255, 255, 255, 255),
            argb(255, 0, 0, 0)
        )
        val result = ImageFilterProcessor.applyFilterPixels(src, 2, 2, PageFilter.ORIGINAL)
        assertNotSame(src, result)
        assertTrue(src.contentEquals(result))
    }

    @Test
    fun magicColorRemovesUnevenShadowAndKeepsPaperBrightAndInkDark() {
        val width = 48
        val height = 48
        val src = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            // Nền giấy sáng bên trái (240) và đổ bóng mạnh bên phải (125).
            val bg = (240 - (x * 115) / width).coerceIn(120, 240)
            // Vẽ nét chữ tối ở vùng bóng đổ và vùng sáng.
            val isInk = (x in 10..12 && y in 16..32) || (x in 34..36 && y in 16..32)
            if (isInk) {
                argb(255, (bg * 0.15f).toInt(), (bg * 0.15f).toInt(), (bg * 0.15f).toInt())
            } else {
                // Hơi ngả vàng do đèn trong nhà
                argb(255, bg, (bg * 0.96f).toInt(), (bg * 0.88f).toInt())
            }
        }

        val out = ImageFilterProcessor.applyFilterPixels(src, width, height, PageFilter.MAGIC_COLOR)
        // Vùng nền giấy trong bóng đổ phải được làm trắng đều trở lại.
        val shadowPaper = out[8 * width + 42]
        assertTrue("Expected bright paper in shadow, got R=${red(shadowPaper)}", red(shadowPaper) >= 240)
        assertTrue("Expected neutral white paper, got B=${blue(shadowPaper)}", blue(shadowPaper) >= 240)

        // Vùng chữ ở cả hai bên vẫn phải tối rõ rệt.
        val shadowInk = out[24 * width + 35]
        assertTrue("Expected dark ink in shadow, got R=${red(shadowInk)}", red(shadowInk) < 60)
        assertEquals(255, alpha(shadowInk))
    }

    @Test
    fun magicColorPreservesColoredStampContrast() {
        val width = 40
        val height = 40
        val src = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            if (x in 16..23 && y in 16..23) {
                argb(255, 200, 40, 40) // Con dấu đỏ trên nền giấy
            } else {
                argb(255, 225, 225, 220)
            }
        }

        val out = ImageFilterProcessor.applyFilterPixels(src, width, height, PageFilter.MAGIC_COLOR)
        val stampPx = out[20 * width + 20]
        assertTrue(
            "Red stamp should stay strongly red: r=${red(stampPx)}, g=${green(stampPx)}, b=${blue(stampPx)}",
            red(stampPx) > green(stampPx) + 120 && red(stampPx) > blue(stampPx) + 120
        )
    }

    @Test
    fun grayscaleProducesEqualRgbChannelsWithBalancedPaper() {
        val width = 32
        val height = 32
        val src = IntArray(width * height) { idx ->
            val x = idx % width
            if (x == 16) argb(255, 20, 60, 180) else argb(255, 190, 185, 170)
        }

        val out = ImageFilterProcessor.applyFilterPixels(src, width, height, PageFilter.GRAYSCALE)
        for (px in out) {
            assertEquals(red(px), green(px))
            assertEquals(green(px), blue(px))
        }
        val paper = red(out[10 * width + 5])
        val ink = red(out[10 * width + 16])
        assertTrue("Paper should be bright ($paper)", paper >= 230)
        assertTrue("Ink should be darker than paper ($ink)", ink < 140)
    }

    @Test
    fun blackAndWhiteDocumentOutputsPureBlackOrWhiteAndRemovesShadows() {
        val width = 48
        val height = 48
        val src = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            val bg = 235 - (y * 100) / height
            val isTextLine = y in 30..32 && x in 8..40
            if (isTextLine) argb(255, 20, 20, 20) else argb(255, bg, bg, bg)
        }

        val out = ImageFilterProcessor.applyFilterPixels(src, width, height, PageFilter.BW_DOCUMENT)
        out.forEach { px ->
            val r = red(px)
            assertTrue("Expected pure 0 or 255, got $r", r == 0 || r == 255)
            assertEquals(r, green(px))
            assertEquals(r, blue(px))
        }
        assertEquals("Text pixel in shadowed zone should be black", 0, red(out[31 * width + 24]))
        assertEquals("Background pixel in shadowed zone should be white", 255, red(out[42 * width + 24]))
    }

    @Test
    fun rotatePixels90ClockwiseAndCounterClockwiseRestoreOriginal() {
        val src = intArrayOf(
            argb(255, 1, 0, 0), argb(255, 2, 0, 0), argb(255, 3, 0, 0),
            argb(255, 4, 0, 0), argb(255, 5, 0, 0), argb(255, 6, 0, 0)
        )
        val cw = ImageFilterProcessor.rotatePixels90(src, width = 3, height = 2, clockwise = true)
        assertEquals(2, cw.width)
        assertEquals(3, cw.height)
        // [4, 1; 5, 2; 6, 3]
        assertEquals(4, red(cw.pixels[0]))
        assertEquals(1, red(cw.pixels[1]))
        assertEquals(5, red(cw.pixels[2]))
        assertEquals(2, red(cw.pixels[3]))
        assertEquals(6, red(cw.pixels[4]))
        assertEquals(3, red(cw.pixels[5]))

        val restored = ImageFilterProcessor.rotatePixels90(
            cw.pixels,
            cw.width,
            cw.height,
            clockwise = false
        )
        assertEquals(3, restored.width)
        assertEquals(2, restored.height)
        assertTrue(src.contentEquals(restored.pixels))
    }

    @Test(expected = IllegalArgumentException::class)
    fun mismatchedPixelArrayThrowsException() {
        ImageFilterProcessor.applyFilterPixels(IntArray(3), 2, 2, PageFilter.MAGIC_COLOR)
    }
}
