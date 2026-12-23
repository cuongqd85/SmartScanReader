package com.smartscan.reader.domain.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageAnnotationsTest {

    @Test
    fun codecSerializesAndDeserializesAllFourAnnotationTypesAndAdjustmentsSafely() {
        val originalList: List<PageAnnotation> = listOf(
            PageAnnotation.ImageStamp(
                id = "stamp_1",
                imagePath = "/data/user/0/com.smartscan.reader/files/signatures/sig1.png",
                normCenterX = 0.74f,
                normCenterY = 0.82f,
                normWidth = 0.28f,
                aspectRatio = 2.6f,
                rotationDeg = 90f,
                opacity = 0.95f
            ),
            PageAnnotation.TextBox(
                id = "text_1",
                text = "Nguyễn Hoàng Cường\n23/12/2026",
                normCenterX = 0.35f,
                normCenterY = 0.60f,
                normWidth = 0.40f,
                fontSizeRatio = 0.028f,
                colorArgb = PageAnnotation.DEFAULT_INK_BLUE_ARGB,
                alignment = TextBoxAlignment.CENTER,
                bold = true,
                rotationDeg = 0f,
                opacity = 1.0f
            ),
            PageAnnotation.RedactBox(
                id = "redact_1",
                normCenterX = 0.52f,
                normCenterY = 0.34f,
                normWidth = 0.38f,
                normHeight = 0.05f,
                style = RedactStyle.MOSAIC_PIXELATE,
                mosaicBlockRatio = 0.02f
            ),
            PageAnnotation.HighlightRect(
                id = "hl_1",
                normCenterX = 0.50f,
                normCenterY = 0.22f,
                normWidth = 0.60f,
                normHeight = 0.04f,
                colorArgb = PageAnnotation.HIGHLIGHT_PINK_ARGB,
                opacity = 0.40f
            )
        )

        val jsonStr = PageAnnotationsCodec.encodeAnnotations(originalList)
        assertTrue(jsonStr.isNotBlank())
        val decoded = PageAnnotationsCodec.decodeAnnotations(jsonStr)
        assertEquals(originalList, decoded)

        assertEquals("", PageAnnotationsCodec.encodeAnnotations(emptyList()))
        assertTrue(PageAnnotationsCodec.decodeAnnotations("").isEmpty())
        assertTrue(PageAnnotationsCodec.decodeAnnotations("not-valid-json").isEmpty())

        // ImageAdjustments codec
        assertEquals("", PageAnnotationsCodec.encodeAdjustments(ImageAdjustments()))
        val adj = ImageAdjustments(brightness = 18f, contrast = 1.25f, sharpnessOrThreshold = -0.35f)
        val adjJson = PageAnnotationsCodec.encodeAdjustments(adj)
        assertEquals(adj, PageAnnotationsCodec.decodeAdjustments(adjJson))
        assertEquals(ImageAdjustments(), PageAnnotationsCodec.decodeAdjustments("{broken"))
    }

    @Test
    fun rotate90CwAndCcwPreservesPhysicalPositionSizeAndRestoresExactCoordinates() {
        val stamp = PageAnnotation.ImageStamp(
            id = "s1",
            imagePath = "/sig.png",
            normCenterX = 0.80f, // góc dưới bên phải trang đứng 1000x1400
            normCenterY = 0.90f,
            normWidth = 0.30f,   // 300 px trên chiều rộng 1000 px
            aspectRatio = 2.5f,
            rotationDeg = 0f
        )
        val redact = PageAnnotation.RedactBox(
            id = "r1",
            normCenterX = 0.40f,
            normCenterY = 0.25f,
            normWidth = 0.50f,
            normHeight = 0.06f,
            style = RedactStyle.SOLID_BLACK
        )

        // 1. Xoay 90° thuận chiều kim đồng hồ trên trang 1000x1400 -> trang mới 1400x1000:
        // (0.80, 0.90) -> (1 - 0.90, 0.80) = (0.10, 0.80)
        // normWidth quy đổi theo 1000/1400 để bề rộng thực tế của chữ ký vẫn đúng 300 px (0.30 * 1000 = 300 = newNormW * 1400)!
        val stampCw = PageAnnotationTransformer.rotate90(stamp, clockwise = true, oldPageWidth = 1000, oldPageHeight = 1400)
                as PageAnnotation.ImageStamp
        assertEquals(0.10f, stampCw.normCenterX, 0.0001f)
        assertEquals(0.80f, stampCw.normCenterY, 0.0001f)
        assertEquals(300f, stampCw.normWidth * 1400f, 0.5f)
        assertEquals(90f, stampCw.rotationDeg, 0.001f)

        val redactCw = PageAnnotationTransformer.rotate90(redact, clockwise = true, oldPageWidth = 1000, oldPageHeight = 1400)
                as PageAnnotation.RedactBox
        assertEquals(0.75f, redactCw.normCenterX, 0.0001f)
        assertEquals(0.40f, redactCw.normCenterY, 0.0001f)
        // Khung che chữ ngang sau khi xoay trang 90° phải tự hoán đổi rộng <-> cao để phủ đúng dải chữ dọc!
        assertEquals(0.06f, redactCw.normWidth, 0.0001f)
        assertEquals(0.50f, redactCw.normHeight, 0.0001f)

        // 2. Xoay ngược lại 90° CCW trên trang 1400x1000 -> khôi phục y hệt trạng thái ban đầu!
        val stampBack = PageAnnotationTransformer.rotate90(stampCw, clockwise = false, oldPageWidth = 1400, oldPageHeight = 1000)
                as PageAnnotation.ImageStamp
        assertEquals(stamp.normCenterX, stampBack.normCenterX, 0.0001f)
        assertEquals(stamp.normCenterY, stampBack.normCenterY, 0.0001f)
        assertEquals(stamp.normWidth, stampBack.normWidth, 0.0001f)
        assertEquals(0f, stampBack.rotationDeg, 0.001f)

        // 3. Xoay 4 lần 90° CW liên tiếp (1000x1400 -> 1400x1000 -> 1000x1400 -> 1400x1000 -> 1000x1400)
        var list = listOf<PageAnnotation>(stamp, redact)
        var w = 1000
        var h = 1400
        repeat(4) {
            list = PageAnnotationTransformer.rotate90All(list, clockwise = true, oldPageWidth = w, oldPageHeight = h)
            val tmp = w
            w = h
            h = tmp
        }
        val finalStamp = list[0] as PageAnnotation.ImageStamp
        val finalRedact = list[1] as PageAnnotation.RedactBox
        assertEquals(stamp.normCenterX, finalStamp.normCenterX, 0.0001f)
        assertEquals(stamp.normCenterY, finalStamp.normCenterY, 0.0001f)
        assertEquals(stamp.normWidth, finalStamp.normWidth, 0.0001f)
        assertEquals(0f, finalStamp.rotationDeg, 0.001f)
        assertEquals(redact.normCenterX, finalRedact.normCenterX, 0.0001f)
        assertEquals(redact.normCenterY, finalRedact.normCenterY, 0.0001f)
        assertEquals(redact.normWidth, finalRedact.normWidth, 0.0001f)
        assertEquals(redact.normHeight, finalRedact.normHeight, 0.0001f)
    }

    @Test
    fun hitTestTopMostSelectsUpperOverlappingAnnotationAndMosaicPixelatesTargetRegionOnly() {
        val bottomHighlight = PageAnnotation.HighlightRect(
            id = "hl_bottom",
            normCenterX = 0.50f,
            normCenterY = 0.50f,
            normWidth = 0.40f,
            normHeight = 0.20f
        )
        val topStamp = PageAnnotation.ImageStamp(
            id = "stamp_top",
            imagePath = "/s.png",
            normCenterX = 0.50f,
            normCenterY = 0.50f,
            normWidth = 0.20f,
            aspectRatio = 2.0f
        )
        val stack = listOf(bottomHighlight, topStamp)

        val centerHit = PageAnnotationTransformer.hitTestTopMost(stack, 500f, 500f, 1000, 1000, slopPx = 4f)
        assertNotNull(centerHit)
        assertEquals("stamp_top", centerHit!!.id)

        val edgeHit = PageAnnotationTransformer.hitTestTopMost(stack, 330f, 500f, 1000, 1000, slopPx = 4f)
        assertNotNull(edgeHit)
        assertEquals("hl_bottom", edgeHit!!.id)

        val outsideHit = PageAnnotationTransformer.hitTestTopMost(stack, 50f, 50f, 1000, 1000, slopPx = 4f)
        assertNull(outsideHit)

        // Kiểm tra Mosaic Redaction làm đồng nhất từng ô vuông 10x10 và không chạm ra ngoài vùng che
        val pw = 60
        val ph = 40
        val pixels = IntArray(pw * ph) { i ->
            val v = (i * 53) and 0xFF
            (0xFF shl 24) or (v shl 16) or ((255 - v) shl 8) or ((v * 3) and 0xFF)
        }
        val snapshotBefore = pixels.copyOf()
        PageRenderPipeline.applyMosaicRectPixels(
            pixels = pixels,
            width = pw,
            height = ph,
            left = 10,
            top = 10,
            right = 30,
            bottom = 30,
            blockSizePx = 10
        )

        // Bên ngoài khung [10..30, 10..30] phải giữ nguyên tuyệt đối
        assertEquals(snapshotBefore[0], pixels[0])
        assertEquals(snapshotBefore[5 * pw + 5], pixels[5 * pw + 5])
        assertEquals(snapshotBefore[35 * pw + 45], pixels[35 * pw + 45])

        // Bên trong ô Mosaic đầu tiên [10..19, 10..19], mọi pixel phải mang cùng 1 màu khối duy nhất
        val firstBlockColor = pixels[10 * pw + 10]
        for (yy in 10 until 20) {
            for (xx in 10 until 20) {
                assertEquals(firstBlockColor, pixels[yy * pw + xx])
            }
        }
        // Chi tiết gốc đa dạng trong ô đã bị xóa sạch
        assertNotEquals(snapshotBefore[12 * pw + 13], snapshotBefore[14 * pw + 17])
    }

    @Test
    fun extractSignatureFromPaperPixelsRemovesShadedPaperBackgroundAndPreservesBlueInkAlpha() {
        val w = 160
        val h = 90
        // Tạo tờ giấy trắng chụp dưới đèn vàng có bóng đổ dần từ trái sang phải (lum ~ 195 -> 245)
        val paperWithSignature = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val shade = (195 + (x * 50) / w).coerceIn(190, 248)
            val bgR = shade
            val bgG = (shade - 3).coerceAtLeast(180)
            val bgB = (shade - 10).coerceAtLeast(170)
            (0xFF shl 24) or (bgR shl 16) or (bgG shl 8) or bgB
        }

        // Vẽ nét chữ ký bút bi xanh đậm ở vùng trung tâm [40..120, 30..60] (độ dày 3px)
        val blueInk = (0xFF shl 24) or (18 shl 16) or (44 shl 8) or 178
        for (x in 40..120) {
            val cy = 45 + ((x - 40) % 11) - 5
            for (dy in -1..1) {
                val y = (cy + dy).coerceIn(10, h - 10)
                paperWithSignature[y * w + x] = blueInk
            }
        }
        // Thêm 1 hạt bụi 1px cô lập ở góc (10, 10) để kiểm tra bộ lọc khử nhiễu
        paperWithSignature[10 * w + 10] = (0xFF shl 24) or (60 shl 16) or (60 shl 8) or 60

        val extractedFull = ImageFilterProcessor.extractSignatureFromPaperPixels(
            source = paperWithSignature,
            width = w,
            height = h,
            autoTrim = false
        )
        assertEquals(w, extractedFull.width)
        assertEquals(h, extractedFull.height)

        // Góc nền giấy có bóng đổ và hạt bụi 1px cô lập phải trong suốt hoàn toàn (alpha == 0)
        assertEquals(0, (extractedFull.pixels[5 * w + 5] ushr 24) and 0xFF)
        assertEquals(0, (extractedFull.pixels[80 * w + 150] ushr 24) and 0xFF)
        assertEquals("Isolated 1px dust speck should be removed", 0, (extractedFull.pixels[10 * w + 10] ushr 24) and 0xFF)

        // Nét mực xanh ở trung tâm phải có alpha đậm và giữ đúng sắc xanh (B > R + 60)
        var opaqueBlueCount = 0
        for (px in extractedFull.pixels) {
            val a = (px ushr 24) and 0xFF
            if (a >= 200) {
                val r = (px ushr 16) and 0xFF
                val b = px and 0xFF
                if (b > r + 60) {
                    opaqueBlueCount++
                }
            }
        }
        assertTrue("Expected strong transparent-background blue ink pixels, got $opaqueBlueCount", opaqueBlueCount >= 120)

        // Kiểm tra autoTrim = true cắt gọn khung chữ ký nhỏ hơn hẳn tờ giấy gốc
        val trimmed = ImageFilterProcessor.extractSignatureFromPaperPixels(
            source = paperWithSignature,
            width = w,
            height = h,
            autoTrim = true
        )
        assertTrue("Trimmed width (${trimmed.width}) should be < full width ($w)", trimmed.width < w - 40)
        assertTrue("Trimmed height (${trimmed.height}) should be < full height ($h)", trimmed.height < h - 30)
    }
}
