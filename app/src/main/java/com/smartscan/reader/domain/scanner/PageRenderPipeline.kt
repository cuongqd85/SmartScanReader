package com.smartscan.reader.domain.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pipeline render trang không phá hủy (`PageRenderPipeline`):
 * - Luôn giữ `originalImagePath` sạch 100%.
 * - Mọi thao tác đổi bộ lọc (`PageFilter`), chỉnh sáng/tương phản/nét (`ImageAdjustments`),
 *   xoay trang hay thêm/sửa/xóa chú thích (`List<PageAnnotation>`) đều luôn đi theo thứ tự chuẩn:
 *   `originalImagePath` -> `filter` -> `adjustments` -> vẽ tuần tự toàn bộ `annotations`.
 */
object PageRenderPipeline {

    /**
     * Pipeline mức mảng pixel thuần Kotlin cho phần nền (`original -> filter -> adjustments`),
     * dễ dàng kiểm thử 100% trên JVM unit test.
     */
    fun renderBasePixels(
        originalPixels: IntArray,
        width: Int,
        height: Int,
        filter: PageFilter,
        adjustments: ImageAdjustments
    ): IntArray {
        val afterFilter = if (filter == PageFilter.ORIGINAL) {
            originalPixels.copyOf()
        } else {
            ImageFilterProcessor.applyFilterPixels(originalPixels, width, height, filter)
        }
        val clampedAdj = adjustments.clamped()
        return if (clampedAdj.isNeutral) {
            afterFilter
        } else {
            ImageFilterProcessor.applyAdjustmentsPixels(
                source = afterFilter,
                width = width,
                height = height,
                adjustments = clampedAdj,
                isBlackAndWhiteMode = filter == PageFilter.BW_DOCUMENT
            )
        }
    }

    /**
     * Thuật toán che mờ Mosaic (Pixelate) bảo mật thuần Kotlin trên mảng `IntArray` ARGB:
     * gộp trung bình màu từng ô vuông lớn và lượng tử hóa nhẹ để không thể khôi phục ngược số CCCD / STK / SĐT.
     */
    fun applyMosaicRectPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        blockSizePx: Int
    ) {
        if (width <= 0 || height <= 0 || pixels.size != width * height) return
        val x0 = left.coerceIn(0, width)
        val y0 = top.coerceIn(0, height)
        val x1 = right.coerceIn(x0, width)
        val y1 = bottom.coerceIn(y0, height)
        if (x1 <= x0 || y1 <= y0) return

        val safeBlock = blockSizePx.coerceAtLeast(6)
        var by = y0
        while (by < y1) {
            val byEnd = min(y1, by + safeBlock)
            var bx = x0
            while (bx < x1) {
                val bxEnd = min(x1, bx + safeBlock)
                var sumR = 0L
                var sumG = 0L
                var sumB = 0L
                var count = 0L
                for (yy in by until byEnd) {
                    val row = yy * width
                    for (xx in bx until bxEnd) {
                        val px = pixels[row + xx]
                        sumR += (px ushr 16) and 0xFF
                        sumG += (px ushr 8) and 0xFF
                        sumB += px and 0xFF
                        count++
                    }
                }
                if (count > 0L) {
                    // Lượng tử hóa bước 16 mức để triệt tiêu hoàn toàn thông tin gradient tinh vi trong từng khối.
                    val avgR = (((sumR / count).toInt() / 16) * 16 + 8).coerceIn(0, 255)
                    val avgG = (((sumG / count).toInt() / 16) * 16 + 8).coerceIn(0, 255)
                    val avgB = (((sumB / count).toInt() / 16) * 16 + 8).coerceIn(0, 255)
                    val blockColor = (0xFF shl 24) or (avgR shl 16) or (avgG shl 8) or avgB
                    for (yy in by until byEnd) {
                        val row = yy * width
                        for (xx in bx until bxEnd) {
                            pixels[row + xx] = blockColor
                        }
                    }
                }
                bx += safeBlock
            }
            by += safeBlock
        }
    }

    /**
     * Render chỉ phần nền trang (`originalFile` -> `filter` -> `adjustments`, KHÔNG vẽ `annotations`)
     * dùng cho trình chỉnh sửa chú thích trực tiếp để người dùng kéo/sửa chữ ký cũ mà không bị bóng mờ bên dưới.
     */
    fun decodeCleanFilteredAdjustedBitmap(
        originalFile: File,
        filter: PageFilter,
        adjustments: ImageAdjustments,
        maxDimension: Int
    ): Bitmap {
        val safeMaxDim = maxDimension.coerceIn(320, ImageFilterProcessor.SAFE_ORIGINAL_MAX_DIMENSION)
        val srcBitmap = ImageFilterProcessor.decodeSampledBitmap(originalFile, maxDimension = safeMaxDim)
        val clampedAdj = adjustments.clamped()
        if (filter == PageFilter.ORIGINAL && clampedAdj.isNeutral) {
            return if (srcBitmap.isMutable) {
                srcBitmap
            } else {
                srcBitmap.copy(Bitmap.Config.ARGB_8888, true).also {
                    if (!srcBitmap.isRecycled) srcBitmap.recycle()
                }
            }
        }
        try {
            val w = srcBitmap.width
            val h = srcBitmap.height
            val pixels = IntArray(w * h)
            srcBitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val basePixels = renderBasePixels(pixels, w, h, filter, clampedAdj)
            val outBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            outBitmap.setPixels(basePixels, 0, w, 0, 0, w, h)
            return outBitmap
        } finally {
            if (!srcBitmap.isRecycled) srcBitmap.recycle()
        }
    }

    /**
     * Render trọn vẹn 1 trang từ `originalFile` -> `filter` -> `adjustments` -> `annotations`
     * và ghi nguyên tử ra `outputFile`.
     */
    fun renderPageToFile(
        originalFile: File,
        outputFile: File,
        filter: PageFilter,
        adjustments: ImageAdjustments = ImageAdjustments(),
        annotations: List<PageAnnotation> = emptyList(),
        maxDimension: Int = ImageFilterProcessor.DEFAULT_MAX_DIMENSION,
        jpegQuality: Int = 92
    ): ImageSize {
        require(originalFile.exists() && originalFile.length() > 0L) {
            "Không tìm thấy ảnh trang gốc: ${originalFile.name}"
        }
        outputFile.parentFile?.mkdirs()

        val clampedAdj = adjustments.clamped()
        if (filter == PageFilter.ORIGINAL &&
            clampedAdj.isNeutral &&
            annotations.isEmpty() &&
            originalFile.extension.equals(outputFile.extension, ignoreCase = true)
        ) {
            if (originalFile.canonicalPath != outputFile.canonicalPath) {
                val temp = File.createTempFile("${outputFile.name}.", ".tmp", outputFile.parentFile)
                try {
                    originalFile.copyTo(temp, overwrite = true)
                    ImageFilterProcessor.replaceFileAtomically(temp, outputFile)
                } finally {
                    if (temp.exists()) temp.delete()
                }
            }
            return ImageFilterProcessor.readImageSize(outputFile)
        }

        val mutableBitmap = decodeCleanFilteredAdjustedBitmap(
            originalFile = originalFile,
            filter = filter,
            adjustments = clampedAdj,
            maxDimension = maxDimension
        )
        try {
            if (annotations.isNotEmpty()) {
                drawAnnotationsOnBitmap(mutableBitmap, annotations)
            }
            ImageFilterProcessor.writeBitmapAtomically(
                bitmap = mutableBitmap,
                destinationFile = outputFile,
                jpegQuality = jpegQuality
            )
            return ImageSize(mutableBitmap.width, mutableBitmap.height)
        } finally {
            if (!mutableBitmap.isRecycled) mutableBitmap.recycle()
        }
    }

    /**
     * Vẽ tuần tự toàn bộ danh sách [PageAnnotation] lên [mutableBitmap] theo đúng thứ tự lớp.
     */
    fun drawAnnotationsOnBitmap(
        mutableBitmap: Bitmap,
        annotations: List<PageAnnotation>
    ) {
        if (annotations.isEmpty()) return
        val pageW = mutableBitmap.width
        val pageH = mutableBitmap.height
        val canvas = Canvas(mutableBitmap)

        annotations.forEach { annotation ->
            when (annotation) {
                is PageAnnotation.HighlightRect -> drawHighlightRect(canvas, annotation, pageW, pageH)
                is PageAnnotation.RedactBox -> drawRedactBox(canvas, mutableBitmap, annotation, pageW, pageH)
                is PageAnnotation.TextBox -> drawTextBox(canvas, annotation, pageW, pageH)
                is PageAnnotation.ImageStamp -> drawImageStamp(canvas, annotation, pageW, pageH)
            }
        }
    }

    private fun drawHighlightRect(
        canvas: Canvas,
        ann: PageAnnotation.HighlightRect,
        pageW: Int,
        pageH: Int
    ) {
        val rect = PageAnnotationTransformer.computeUnrotatedRectPx(ann, pageW, pageH)
        val cx = (rect.left + rect.right) / 2f
        val cy = (rect.top + rect.bottom) / 2f
        val alphaInt = (ann.opacity.coerceIn(0.10f, 0.85f) * 255f).roundToInt().coerceIn(20, 220)
        val baseRgb = ann.colorArgb and 0x00FFFFFF
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = (alphaInt shl 24) or baseRgb
            style = Paint.Style.FILL
            // Chế độ DARKEN giữ nguyên 100% độ đen sắc nét của nét chữ bên dưới vùng bút dạ quang!
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DARKEN)
        }
        val corner = min(rect.width, rect.height) * 0.14f
        canvas.save()
        if (ann.rotationDeg != 0f) {
            canvas.rotate(ann.rotationDeg, cx, cy)
        }
        canvas.drawRoundRect(RectF(rect.left, rect.top, rect.right, rect.bottom), corner, corner, paint)
        canvas.restore()
    }

    private fun drawRedactBox(
        canvas: Canvas,
        mutableBitmap: Bitmap,
        ann: PageAnnotation.RedactBox,
        pageW: Int,
        pageH: Int
    ) {
        val rect = PageAnnotationTransformer.computeUnrotatedRectPx(ann, pageW, pageH)
        when (ann.style) {
            RedactStyle.MOSAIC_PIXELATE -> {
                val blockPx = (min(pageW, pageH) * ann.mosaicBlockRatio.coerceIn(0.008f, 0.06f))
                    .roundToInt()
                    .coerceAtLeast(10)
                val left = rect.left.roundToInt().coerceIn(0, pageW)
                val top = rect.top.roundToInt().coerceIn(0, pageH)
                val right = rect.right.roundToInt().coerceIn(left, pageW)
                val bottom = rect.bottom.roundToInt().coerceIn(top, pageH)
                val w = right - left
                val h = bottom - top
                if (w > 0 && h > 0) {
                    val subPixels = IntArray(w * h)
                    mutableBitmap.getPixels(subPixels, 0, w, left, top, w, h)
                    applyMosaicRectPixels(subPixels, w, h, 0, 0, w, h, blockPx)
                    mutableBitmap.setPixels(subPixels, 0, w, left, top, w, h)
                }
            }

            RedactStyle.SOLID_BLACK -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = (0xFF shl 24) or (ann.colorArgb and 0x00FFFFFF)
                    style = Paint.Style.FILL
                }
                val cx = (rect.left + rect.right) / 2f
                val cy = (rect.top + rect.bottom) / 2f
                canvas.save()
                if (ann.rotationDeg != 0f) canvas.rotate(ann.rotationDeg, cx, cy)
                canvas.drawRect(rect.left, rect.top, rect.right, rect.bottom, paint)
                canvas.restore()
            }

            RedactStyle.SOLID_WHITE -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    style = Paint.Style.FILL
                }
                val cx = (rect.left + rect.right) / 2f
                val cy = (rect.top + rect.bottom) / 2f
                canvas.save()
                if (ann.rotationDeg != 0f) canvas.rotate(ann.rotationDeg, cx, cy)
                canvas.drawRect(rect.left, rect.top, rect.right, rect.bottom, paint)
                canvas.restore()
            }
        }
    }

    private fun drawTextBox(
        canvas: Canvas,
        ann: PageAnnotation.TextBox,
        pageW: Int,
        pageH: Int
    ) {
        val cleanText = ann.text.trimEnd()
        if (cleanText.isEmpty()) return
        val minDim = min(pageW, pageH).coerceAtLeast(1).toFloat()
        val fontSizePx = (minDim * ann.fontSizeRatio.coerceIn(
            PageAnnotation.MIN_FONT_RATIO,
            PageAnnotation.MAX_FONT_RATIO
        )).coerceAtLeast(10f)
        val boxWidthPx = (ann.normWidth.coerceIn(0.06f, 0.96f) * pageW)
            .roundToInt()
            .coerceAtLeast((fontSizePx * 2f).roundToInt())

        val alphaInt = (ann.opacity.coerceIn(0.15f, 1.0f) * 255f).roundToInt().coerceIn(25, 255)
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = (alphaInt shl 24) or (ann.colorArgb and 0x00FFFFFF)
            textSize = fontSizePx
            typeface = Typeface.create(
                Typeface.SANS_SERIF,
                if (ann.bold) Typeface.BOLD else Typeface.NORMAL
            )
        }
        val layoutAlign = when (ann.alignment) {
            TextBoxAlignment.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TextBoxAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextBoxAlignment.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }
        val staticLayout = StaticLayout.Builder
            .obtain(cleanText, 0, cleanText.length, textPaint, boxWidthPx)
            .setAlignment(layoutAlign)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.08f)
            .build()

        val cx = ann.normCenterX.coerceIn(0f, 1f) * pageW
        val cy = ann.normCenterY.coerceIn(0f, 1f) * pageH
        val left = cx - boxWidthPx / 2f
        val top = cy - staticLayout.height / 2f

        canvas.save()
        if (ann.rotationDeg != 0f) {
            canvas.rotate(ann.rotationDeg, cx, cy)
        }
        canvas.translate(left, top)
        staticLayout.draw(canvas)
        canvas.restore()
    }

    private fun drawImageStamp(
        canvas: Canvas,
        ann: PageAnnotation.ImageStamp,
        pageW: Int,
        pageH: Int
    ) {
        val stampFile = File(ann.imagePath)
        if (!stampFile.exists() || stampFile.length() <= 0L) return
        val stampBitmap = BitmapFactory.decodeFile(stampFile.absolutePath) ?: return
        try {
            val actualAspect = stampBitmap.width.toFloat() / max(1, stampBitmap.height).toFloat()
            val effectiveAnn = ann.copy(aspectRatio = actualAspect)
            val rect = PageAnnotationTransformer.computeUnrotatedRectPx(effectiveAnn, pageW, pageH)
            val cx = (rect.left + rect.right) / 2f
            val cy = (rect.top + rect.bottom) / 2f
            val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                alpha = (ann.opacity.coerceIn(0.10f, 1.0f) * 255f).roundToInt().coerceIn(20, 255)
            }
            canvas.save()
            if (ann.rotationDeg != 0f) {
                canvas.rotate(ann.rotationDeg, cx, cy)
            }
            canvas.drawBitmap(
                stampBitmap,
                null,
                RectF(rect.left, rect.top, rect.right, rect.bottom),
                drawPaint
            )
            canvas.restore()
        } finally {
            if (!stampBitmap.isRecycled) stampBitmap.recycle()
        }
    }
}
