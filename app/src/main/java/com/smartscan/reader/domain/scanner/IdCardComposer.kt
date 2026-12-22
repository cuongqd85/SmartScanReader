package com.smartscan.reader.domain.scanner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import java.io.File
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Kiểu bố cục ghép 2 mặt CCCD / Thẻ nhựa lên 1 trang A4 dọc chuẩn tỉ lệ CR-80 (`85.6 × 53.98 mm`).
 */
enum class IdCardLayoutStyle(
    val displayName: String,
    val shortLabel: String,
    val cardWidthMm: Float,
    val gapMm: Float,
    val cornerRadiusMm: Float
) {
    A4_VERTICAL_CR80_ACTUAL(
        displayName = "A4 dọc • Chuẩn cỡ thật CR-80 (85.6 × 53.98 mm)",
        shortLabel = "A4 chuẩn CR-80 (1:1)",
        cardWidthMm = IdCardLayoutCalculator.CR80_WIDTH_MM,
        gapMm = 24f,
        cornerRadiusMm = 3.18f
    ),
    A4_VERTICAL_CR80_LARGE(
        displayName = "A4 dọc • Cỡ lớn dễ đọc (giữ tỉ lệ CR-80)",
        shortLabel = "A4 cỡ lớn (CR-80)",
        cardWidthMm = 136f,
        gapMm = 22f,
        cornerRadiusMm = 4.5f
    )
}

data class IdCardRectPx(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(1f)
    val height: Float get() = (bottom - top).coerceAtLeast(1f)
}

data class IdCardPageLayout(
    val pageWidthPx: Int,
    val pageHeightPx: Int,
    val frontRect: IdCardRectPx,
    val backRect: IdCardRectPx,
    val cornerRadiusPx: Float,
    val gapPx: Float
)

data class IdCardComposeOptions(
    val layoutStyle: IdCardLayoutStyle = IdCardLayoutStyle.A4_VERTICAL_CR80_ACTUAL,
    val filter: PageFilter = PageFilter.SHARP_TEXT,
    val swapFrontAndBack: Boolean = false,
    val watermarkEnabled: Boolean = false,
    val watermarkText: String = PdfExportOptions.appendTodayDate(DEFAULT_ID_WATERMARK),
    val drawSubtleBorder: Boolean = true,
    val outputHeightPx: Int = IdCardLayoutCalculator.DEFAULT_A4_HEIGHT_PX
) {
    val cleanWatermarkText: String
        get() = watermarkText.trim()

    companion object {
        const val DEFAULT_ID_WATERMARK = "CHỈ DÙNG ĐỂ ĐỐI CHIẾU"

        val SUPPORTED_FILTERS: List<PageFilter> = listOf(
            PageFilter.ORIGINAL,
            PageFilter.SHARP_TEXT,
            PageFilter.MAGIC_COLOR
        )

        val WATERMARK_PRESETS: List<String> = listOf(
            "CHỈ DÙNG ĐỂ ĐỐI CHIẾU",
            "CHỈ DÙNG LÀM THỦ TỤC",
            "BẢN SAO"
        )
    }
}

/**
 * Bộ tính tọa độ hình học chuẩn ISO/IEC 7810 ID-1 (CR-80) trên khổ giấy A4 dọc thuần Kotlin
 * (dễ unit test trên JVM: tỷ lệ CR-80 chính xác, khoảng cách đối xứng, không tràn lề).
 */
object IdCardLayoutCalculator {
    const val A4_WIDTH_MM = 210f
    const val A4_HEIGHT_MM = 297f
    const val CR80_WIDTH_MM = 85.6f
    const val CR80_HEIGHT_MM = 53.98f
    const val CR80_ASPECT_RATIO = CR80_WIDTH_MM / CR80_HEIGHT_MM
    const val DEFAULT_A4_HEIGHT_PX = ImageFilterProcessor.DEFAULT_MAX_DIMENSION // 2480 px (~212 DPI A4)

    fun calculateA4Layout(
        outputHeightPx: Int = DEFAULT_A4_HEIGHT_PX,
        style: IdCardLayoutStyle = IdCardLayoutStyle.A4_VERTICAL_CR80_ACTUAL
    ): IdCardPageLayout {
        val safeHeight = outputHeightPx.coerceIn(700, 3600)
        val pxPerMm = safeHeight.toFloat() / A4_HEIGHT_MM
        val pageWidth = (A4_WIDTH_MM * pxPerMm).roundToInt().coerceAtLeast(495)

        val cardW = (style.cardWidthMm * pxPerMm).coerceAtMost(pageWidth * 0.86f)
        val cardH = cardW / CR80_ASPECT_RATIO
        val gapPx = (style.gapMm * pxPerMm).coerceAtLeast(16f)

        val totalCardsHeight = cardH * 2f + gapPx
        val verticalMargin = ((safeHeight - totalCardsHeight) * 0.5f).coerceAtLeast(16f)
        val horizontalMargin = ((pageWidth - cardW) * 0.5f).coerceAtLeast(16f)

        val frontRect = IdCardRectPx(
            left = horizontalMargin,
            top = verticalMargin,
            right = horizontalMargin + cardW,
            bottom = verticalMargin + cardH
        )
        val backRect = IdCardRectPx(
            left = horizontalMargin,
            top = frontRect.bottom + gapPx,
            right = horizontalMargin + cardW,
            bottom = frontRect.bottom + gapPx + cardH
        )

        return IdCardPageLayout(
            pageWidthPx = pageWidth,
            pageHeightPx = safeHeight,
            frontRect = frontRect,
            backRect = backRect,
            cornerRadiusPx = (style.cornerRadiusMm * pxPerMm).coerceIn(4f, 48f),
            gapPx = gapPx
        )
    }

    /**
     * Tính khung vẽ ảnh thẻ bên trong [slotRect]:
     * - Nếu ảnh đã có tỉ lệ gần khớp CR-80 (sai lệch <= 10%), phủ khít đẹp khung bo góc.
     * - Nếu ảnh lệch tỉ lệ nhiều (chưa cắt sát), căn giữa fit-inside để tuyệt đối không cắt mất số CCCD / MRZ.
     */
    fun calculateCardDrawRect(
        imageWidth: Int,
        imageHeight: Int,
        slotRect: IdCardRectPx
    ): IdCardRectPx {
        val safeW = imageWidth.coerceAtLeast(1).toFloat()
        val safeH = imageHeight.coerceAtLeast(1).toFloat()
        val imgAspect = safeW / safeH
        val slotAspect = slotRect.width / slotRect.height
        val aspectDiff = abs(imgAspect - slotAspect) / slotAspect

        return if (aspectDiff <= 0.10f) {
            slotRect
        } else {
            val scale = min(slotRect.width / safeW, slotRect.height / safeH)
            val drawW = safeW * scale
            val drawH = safeH * scale
            val left = slotRect.left + (slotRect.width - drawW) * 0.5f
            val top = slotRect.top + (slotRect.height - drawH) * 0.5f
            IdCardRectPx(
                left = left,
                top = top,
                right = left + drawW,
                bottom = top + drawH
            )
        }
    }
}

/**
 * Ghép 2 ảnh Mặt trước & Mặt sau CCCD / Thẻ nhựa thành 1 trang A4 dọc sắc nét,
 * có viền mờ tinh tế, lọc ảnh tùy chọn và Watermark bảo mật chéo.
 */
object IdCardComposer {

    fun composeToFile(
        frontFile: File,
        backFile: File,
        outputFile: File,
        options: IdCardComposeOptions = IdCardComposeOptions(),
        jpegQuality: Int = 94
    ): ImageSize {
        require(frontFile.exists() && frontFile.length() > 0L) {
            "Chưa có ảnh Mặt trước của thẻ/CCCD."
        }
        require(backFile.exists() && backFile.length() > 0L) {
            "Chưa có ảnh Mặt sau của thẻ/CCCD."
        }

        val layout = IdCardLayoutCalculator.calculateA4Layout(
            outputHeightPx = options.outputHeightPx,
            style = options.layoutStyle
        )
        val topSource = if (options.swapFrontAndBack) backFile else frontFile
        val bottomSource = if (options.swapFrontAndBack) frontFile else backFile
        val effectiveFilter = if (options.filter in IdCardComposeOptions.SUPPORTED_FILTERS) {
            options.filter
        } else {
            PageFilter.SHARP_TEXT
        }

        val a4Bitmap = Bitmap.createBitmap(
            layout.pageWidthPx,
            layout.pageHeightPx,
            Bitmap.Config.ARGB_8888
        )
        return try {
            val canvas = Canvas(a4Bitmap)
            canvas.drawColor(Color.WHITE)

            drawCardIntoSlot(
                canvas = canvas,
                sourceFile = topSource,
                slotRect = layout.frontRect,
                cornerRadiusPx = layout.cornerRadiusPx,
                filter = effectiveFilter,
                drawSubtleBorder = options.drawSubtleBorder
            )
            drawCardIntoSlot(
                canvas = canvas,
                sourceFile = bottomSource,
                slotRect = layout.backRect,
                cornerRadiusPx = layout.cornerRadiusPx,
                filter = effectiveFilter,
                drawSubtleBorder = options.drawSubtleBorder
            )

            if (options.watermarkEnabled && options.cleanWatermarkText.isNotEmpty()) {
                drawDiagonalWatermark(
                    canvas = canvas,
                    pageWidthPx = layout.pageWidthPx,
                    pageHeightPx = layout.pageHeightPx,
                    text = options.cleanWatermarkText
                )
            }

            ImageFilterProcessor.writeBitmapAtomically(
                bitmap = a4Bitmap,
                destinationFile = outputFile,
                jpegQuality = jpegQuality
            )
            ImageSize(layout.pageWidthPx, layout.pageHeightPx)
        } finally {
            if (!a4Bitmap.isRecycled) a4Bitmap.recycle()
        }
    }

    private fun drawCardIntoSlot(
        canvas: Canvas,
        sourceFile: File,
        slotRect: IdCardRectPx,
        cornerRadiusPx: Float,
        filter: PageFilter,
        drawSubtleBorder: Boolean
    ) {
        val raw = ImageFilterProcessor.decodeSampledBitmap(sourceFile, maxDimension = 1800)
        val oriented = if (raw.height > raw.width) {
            // Tự xoay ảnh thẻ chụp dọc sang ngang để khớp khung CR-80 (85.6 × 53.98 mm).
            val rotMatrix = Matrix().apply { postRotate(90f) }
            val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, rotMatrix, true)
            if (rotated !== raw) raw.recycle()
            rotated
        } else {
            raw
        }
        val filtered = if (filter == PageFilter.ORIGINAL) {
            oriented
        } else {
            ImageFilterProcessor.applyFilter(oriented, filter).also {
                if (it !== oriented && !oriented.isRecycled) oriented.recycle()
            }
        }

        try {
            val slotRectF = RectF(slotRect.left, slotRect.top, slotRect.right, slotRect.bottom)
            val drawRect = IdCardLayoutCalculator.calculateCardDrawRect(
                imageWidth = filtered.width,
                imageHeight = filtered.height,
                slotRect = slotRect
            )
            val drawRectF = RectF(drawRect.left, drawRect.top, drawRect.right, drawRect.bottom)

            val clipPath = Path().apply {
                addRoundRect(slotRectF, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
            }
            val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

            canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(filtered, null, drawRectF, bitmapPaint)
            canvas.restore()

            if (drawSubtleBorder) {
                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = (slotRect.width * 0.0028f).coerceIn(1.8f, 3.2f)
                    color = Color.argb(108, 148, 163, 184)
                }
                canvas.drawRoundRect(slotRectF, cornerRadiusPx, cornerRadiusPx, borderPaint)
            }
        } finally {
            if (!filtered.isRecycled) filtered.recycle()
        }
    }

    private fun drawDiagonalWatermark(
        canvas: Canvas,
        pageWidthPx: Int,
        pageHeightPx: Int,
        text: String
    ) {
        // Quy đổi tọa độ từ lưới point chuẩn A4 sang pixel để giữ cùng mật độ & thẩm mỹ với PdfExportOptions.
        val scaleX = pageWidthPx.toFloat() / PdfLayoutCalculator.A4_SHORT_PT.toFloat()
        val scaleY = pageHeightPx.toFloat() / PdfLayoutCalculator.A4_LONG_PT.toFloat()
        val points = PdfWatermarkLayout.computeGridPoints(
            pageWidth = PdfLayoutCalculator.A4_SHORT_PT,
            pageHeight = PdfLayoutCalculator.A4_LONG_PT,
            text = text,
            angleDeg = PdfExportOptions.DEFAULT_WATERMARK_ANGLE_DEG
        )
        if (points.isEmpty()) return

        val fontScale = (scaleX + scaleY) * 0.5f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 71, 85, 105)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = points.first().fontSizePt * fontScale
        }
        points.forEach { pt ->
            val x = pt.xPt * scaleX
            val y = pt.yPt * scaleY
            canvas.save()
            canvas.rotate(pt.angleDeg, x, y)
            canvas.drawText(text, x, y, paint)
            canvas.restore()
        }
    }
}
