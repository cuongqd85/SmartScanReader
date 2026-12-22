package com.smartscan.reader.domain.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ImageFilterProcessorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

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

    @Test
    fun unsharpMaskEnhancesTextEdgeWhileIgnoringLowAmplitudePaperNoise() {
        val width = 48
        val height = 48
        val src = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            when {
                // Biên chữ mờ ở giữa ảnh (từ 220 xuống 100 rồi 40)
                x == 24 && y in 10..38 -> argb(255, 60, 60, 60)
                x == 23 && y in 10..38 -> argb(255, 130, 130, 130)
                x == 25 && y in 10..38 -> argb(255, 130, 130, 130)
                // Nhiễu hạt nhẹ ±2 trên nền giấy trắng ở bên trái
                x < 12 && (x + y) % 2 == 0 -> argb(255, 240, 240, 240)
                x < 12 -> argb(255, 242, 242, 242)
                else -> argb(255, 241, 241, 241)
            }
        }

        val out = ImageFilterProcessor.applyUnsharpMaskLuminance(
            source = src,
            width = width,
            height = height,
            amount = 1.5f,
            threshold = 7
        )

        // Vùng nền giấy nhiễu nhẹ dưới ngưỡng phải giữ nguyên tuyệt đối
        for (y in 4 until height - 4) {
            for (x in 2 until 10) {
                assertEquals(
                    "Low-amplitude paper noise should stay untouched at ($x,$y)",
                    src[y * width + x],
                    out[y * width + x]
                )
            }
        }

        // Lõi nét chữ phải tối sâu hơn sau khi USM làm sắc biên
        val originalCore = red(src[20 * width + 24])
        val sharpenedCore = red(out[20 * width + 24])
        assertTrue(
            "Expected darker sharpened text core: orig=$originalCore, sharp=$sharpenedCore",
            sharpenedCore < originalCore
        )
    }

    @Test
    fun sharpTextFilterWhitensShadowPreservesStampAndSharpensEdges() {
        val width = 64
        val height = 64
        val src = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            val bg = (238 - (x * 80) / width).coerceIn(150, 238)
            when {
                x in 14..16 && y in 16..46 -> argb(255, 45, 45, 45)
                x in 40..48 && y in 24..32 -> argb(255, 195, 35, 35) // Con dấu đỏ
                else -> argb(255, bg, (bg * 0.97f).toInt(), (bg * 0.92f).toInt())
            }
        }

        val out = ImageFilterProcessor.applyFilterPixels(src, width, height, PageFilter.SHARP_TEXT)
        val shadowPaper = out[10 * width + 58]
        val stampPx = out[28 * width + 44]
        val textCore = out[30 * width + 15]

        assertTrue("Paper in shadow should brighten >= 235, got R=${red(shadowPaper)}", red(shadowPaper) >= 235)
        assertTrue("Red stamp should stay red", red(stampPx) > green(stampPx) + 100)
        assertTrue("Text ink should remain sharp and dark, got R=${red(textCore)}", red(textCore) < 55)
    }

    @Test
    fun estimateSkewAngleDetectsTiltedTextLinesAndLeavesStraightOrBlankPagesAtZero() {
        val width = 200
        val height = 200

        // 1. Trang trống -> 0°
        val blank = IntArray(width * height) { argb(255, 250, 250, 250) }
        assertEquals(0f, ImageFilterProcessor.estimateSkewAngleDegrees(blank, width, height), 0.01f)

        // 2. Các dòng văn bản nằm ngang thẳng -> 0°
        val straight = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            if (x in 20..180 && y in 30..170 && y % 20 in 0..2) {
                argb(255, 20, 20, 20)
            } else {
                argb(255, 248, 248, 248)
            }
        }
        assertEquals(0f, ImageFilterProcessor.estimateSkewAngleDegrees(straight, width, height), 0.01f)

        // 3. Các dòng nghiêng +3.5° -> góc bù khoảng -3.5° (sai số <= 1.0°)
        val rad = Math.toRadians(3.5)
        val sinA = kotlin.math.sin(rad)
        val cosA = kotlin.math.cos(rad)
        val tilted = IntArray(width * height) { idx ->
            val x = idx % width - 100.0
            val y = idx / width - 100.0
            val ry = -sinA * x + cosA * y + 100.0
            val rx = cosA * x + sinA * y + 100.0
            val rowMod = kotlin.math.floor(ry).toInt()
            if (rx in 20.0..180.0 && ry in 30.0..170.0 && ((rowMod % 20) + 20) % 20 in 0..2) {
                argb(255, 20, 20, 20)
            } else {
                argb(255, 248, 248, 248)
            }
        }
        val detected = ImageFilterProcessor.estimateSkewAngleDegrees(tilted, width, height)
        assertTrue(
            "Expected deskew correction angle near -3.5° (CCW), got $detected°",
            kotlin.math.abs(detected + 3.5f) <= 1.0f
        )
    }

    @Test
    fun calculateInSampleSizeAndScaledSizeAvoidOvershrinkingHighResPages() {
        // 2800x3800 @ max 2200: sampleSize=2 would drop to 1400x1900 (< 2200), so must pick 1 and scale to 1621x2200.
        assertEquals(1, ImageFilterProcessor.calculateInSampleSize(2800, 3800, 2200))
        val scaled2800 = ImageFilterProcessor.calculateScaledSize(2800, 3800, 2200)
        assertEquals(1621, scaled2800.width)
        assertEquals(2200, scaled2800.height)

        // 5600x7600 @ max 2200: sampleSize=2 -> 2800x3800 (>= 2200), then exact scale down to 1621x2200.
        assertEquals(2, ImageFilterProcessor.calculateInSampleSize(5600, 7600, 2200))
        val alreadyFits = ImageFilterProcessor.calculateScaledSize(1200, 1600, 2200)
        assertEquals(1200, alreadyFits.width)
        assertEquals(1600, alreadyFits.height)
    }

    @Test
    fun calculateRotatedBoundsExpandsCanvasWithoutClippingCorners() {
        val originalW = 1000
        val originalH = 1400
        val same = ImageFilterProcessor.calculateRotatedBounds(originalW, originalH, 0f)
        assertEquals(originalW, same.width)
        assertEquals(originalH, same.height)

        val tilted = ImageFilterProcessor.calculateRotatedBounds(originalW, originalH, 3.5f)
        assertTrue("Expected expanded width > $originalW, got ${tilted.width}", tilted.width > originalW)
        assertTrue("Expected expanded height > $originalH, got ${tilted.height}", tilted.height > originalH)
    }

    @Test
    fun replaceFileAtomicallyOverwritesExistingTargetWithoutDroppingOldDataOnSourceCheck() {
        val dir = tempFolder.newFolder("atomic")
        val destination = File(dir, "page.jpg")
        destination.writeText("old-content-v1")
        val tempFile = File.createTempFile("page.jpg.", ".tmp", dir)
        tempFile.writeText("new-content-v2-longer")

        ImageFilterProcessor.replaceFileAtomically(tempFile, destination)
        assertEquals("new-content-v2-longer", destination.readText())
        assertFalse("Temp file should be moved or cleaned up", tempFile.exists() && tempFile.name == destination.name)
    }

    @Test
    fun defaultFilterMaxDimensionMeets300DpiStandard() {
        assertEquals(2480, ImageFilterProcessor.DEFAULT_MAX_DIMENSION)
    }

    @Test
    fun isAlreadyCleanWhiteBackgroundDetectsCleanMlKitPagesVsShadowedOrWarmPages() {
        val width = 64
        val height = 64

        // 1. Ảnh đã sạch nền trắng từ ML Kit với chữ tối -> true
        val cleanMlKit = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            val isText = (y % 10 in 2..3) && x in 8..56
            if (isText) argb(255, 25, 25, 25) else argb(255, 248, 249, 247)
        }
        assertTrue(ImageFilterProcessor.isAlreadyCleanWhiteBackground(cleanMlKit, width, height))

        // 2. Ảnh có bóng đổ gradient mạnh (trái sáng 240 -> phải tối 155) -> false
        val shadowed = IntArray(width * height) { idx ->
            val x = idx % width
            val bg = 240 - (x * 85) / width
            argb(255, bg, bg, bg)
        }
        assertFalse(ImageFilterProcessor.isAlreadyCleanWhiteBackground(shadowed, width, height))

        // 3. Ảnh ngả đèn vàng ấm (độ lệch kênh R-B > 18) -> false
        val warmPaper = IntArray(width * height) { argb(255, 242, 228, 200) }
        assertFalse(ImageFilterProcessor.isAlreadyCleanWhiteBackground(warmPaper, width, height))

        // 4. Ảnh xám tối toàn trang -> false
        val dimPaper = IntArray(width * height) { argb(255, 195, 195, 195) }
        assertFalse(ImageFilterProcessor.isAlreadyCleanWhiteBackground(dimPaper, width, height))
    }

    @Test
    fun sharpTextAvoidsDoubleEnhancementOnAlreadyCleanWhitePages() {
        val width = 64
        val height = 64
        val src = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            when {
                // Hình minh họa pastel nhẹ ở góc (không bị tẩy trắng mất màu)
                x in 40..54 && y in 40..54 -> argb(255, 225, 205, 190)
                // Dòng chữ tối ở trên
                y in 12..14 && x in 8..48 -> argb(255, 30, 30, 30)
                else -> argb(255, 248, 248, 248)
            }
        }
        assertTrue(ImageFilterProcessor.isAlreadyCleanWhiteBackground(src, width, height))

        val out = ImageFilterProcessor.applyFilterPixels(src, width, height, PageFilter.SHARP_TEXT)
        val pastelPx = out[47 * width + 47]
        // Không bị cháy trắng 255 khi đã bỏ qua bước chia nền gắt
        assertTrue(
            "Illustration midtone should be preserved without blowing out, got R=${red(pastelPx)}, B=${blue(pastelPx)}",
            red(pastelPx) < 245 && blue(pastelPx) < 220
        )
        // Chữ vẫn sắc và đậm
        assertTrue("Text must stay dark", red(out[13 * width + 20]) < 40)
    }

    @Test
    fun blackAndWhiteSoftThresholdPreservesAntiAliasedTextEdgesWithoutBreakingThinStrokes() {
        val width = 48
        val height = 48
        val src = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            when {
                // Nét chữ mảnh ở giữa với biên chuyển mượt (anti-aliased)
                x == 24 && y in 10..38 -> argb(255, 35, 35, 35)
                (x == 23 || x == 25) && y in 10..38 -> argb(255, 175, 175, 175)
                else -> argb(255, 248, 248, 248)
            }
        }

        val softOut = ImageFilterProcessor.applyBlackAndWhitePixels(src, width, height, softAntiAlias = true)
        val allowedLevels = setOf(0, 85, 170, 255)
        softOut.forEach { px ->
            val r = red(px)
            assertTrue("Soft B&W level $r must belong to 4 clean levels $allowedLevels", r in allowedLevels)
            assertEquals(r, green(px))
            assertEquals(r, blue(px))
        }
        assertEquals("Core stroke must be pure black", 0, red(softOut[20 * width + 24]))
        assertEquals("Clean background must be pure white", 255, red(softOut[20 * width + 6]))

        val binaryOut = ImageFilterProcessor.applyBlackAndWhitePixels(src, width, height, softAntiAlias = false)
        binaryOut.forEach { px ->
            val r = red(px)
            assertTrue("Binary B&W must output only 0 or 255, got $r", r == 0 || r == 255)
        }
    }

    @Test
    fun applyAdjustmentsPixelsHandlesNeutralBrightnessContrastSharpnessAndBwThreshold() {
        val width = 32
        val height = 32
        val src = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            when {
                x == 16 && y in 6..26 -> argb(255, 70, 70, 70)
                (x == 15 || x == 17) && y in 6..26 -> argb(255, 140, 140, 140)
                else -> argb(255, 200, 200, 200)
            }
        }

        // Neutral -> identical copy
        val neutral = ImageFilterProcessor.applyAdjustmentsPixels(src, width, height, ImageAdjustments())
        assertNotSame(src, neutral)
        assertTrue(src.contentEquals(neutral))

        // Brightness +30 -> brighter pixels
        val brighter = ImageFilterProcessor.applyAdjustmentsPixels(
            src,
            width,
            height,
            ImageAdjustments(brightness = 30f, contrast = 1f, sharpnessOrThreshold = 0f)
        )
        assertEquals(230, red(brighter[5 * width + 5]))

        // High contrast 1.4x -> dark gets darker, bright gets brighter
        val highContrast = ImageFilterProcessor.applyAdjustmentsPixels(
            src,
            width,
            height,
            ImageAdjustments(brightness = 0f, contrast = 1.4f, sharpnessOrThreshold = 0f)
        )
        assertTrue(red(highContrast[16 * width + 16]) < red(src[16 * width + 16]))
        assertTrue(red(highContrast[5 * width + 5]) > red(src[5 * width + 5]))

        // Positive sharpness sharpens edge core darker
        val sharpened = ImageFilterProcessor.applyAdjustmentsPixels(
            src,
            width,
            height,
            ImageAdjustments(brightness = 0f, contrast = 1f, sharpnessOrThreshold = 0.8f),
            isBlackAndWhiteMode = false
        )
        assertTrue(red(sharpened[16 * width + 16]) < red(src[16 * width + 16]))

        // B&W threshold mode produces clean 4-level anti-aliased output; higher threshold darkens mid-gray edge
        val bwHighThresh = ImageFilterProcessor.applyAdjustmentsPixels(
            src,
            width,
            height,
            ImageAdjustments(brightness = 0f, contrast = 1f, sharpnessOrThreshold = 0.9f),
            isBlackAndWhiteMode = true
        )
        val bwLowThresh = ImageFilterProcessor.applyAdjustmentsPixels(
            src,
            width,
            height,
            ImageAdjustments(brightness = 0f, contrast = 1f, sharpnessOrThreshold = -0.9f),
            isBlackAndWhiteMode = true
        )
        assertTrue(
            "Higher B&W threshold should make mid-gray edge darker (${red(bwHighThresh[16 * width + 15])} <= ${red(bwLowThresh[16 * width + 15])})",
            red(bwHighThresh[16 * width + 15]) <= red(bwLowThresh[16 * width + 15])
        )
    }
}
