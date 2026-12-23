package com.smartscan.reader.domain.scanner

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Khổ giấy xuất PDF.
 */
enum class PdfPageSizeMode(
    val displayName: String,
    val shortLabel: String
) {
    A4("Khổ A4 chuẩn", "A4"),
    AUTO_FIT("Khít tỉ lệ ảnh (Auto-fit)", "Khít ảnh"),
    LETTER("Khổ Letter (US)", "Letter");

    companion object {
        fun fromName(name: String?): PdfPageSizeMode {
            return entries.firstOrNull { it.name == name } ?: A4
        }
    }
}

/**
 * Mức lề trắng xung quanh trang PDF (đơn vị PostScript point, 1 pt = 1/72 inch).
 */
enum class PdfMarginPreset(
    val marginPt: Float,
    val displayName: String,
    val shortLabel: String
) {
    NONE(0f, "Không lề (0 pt)", "0 pt"),
    NARROW(18f, "Lề hẹp (18 pt)", "Hẹp"),
    NORMAL(32f, "Lề vừa (32 pt)", "Vừa");

    companion object {
        fun fromName(name: String?): PdfMarginPreset {
            return entries.firstOrNull { it.name == name } ?: NONE
        }
    }
}

/**
 * Tùy chọn xuất PDF nâng cao (khổ giấy, lề, số trang và watermark bảo mật chéo).
 * Thuần Kotlin để dễ kiểm thử trên JVM.
 */
data class PdfExportOptions(
    val pageSizeMode: PdfPageSizeMode = PdfPageSizeMode.A4,
    val marginPreset: PdfMarginPreset = PdfMarginPreset.NONE,
    val showPageNumbers: Boolean = false,
    val watermarkText: String = "",
    val watermarkAngleDeg: Float = DEFAULT_WATERMARK_ANGLE_DEG,
    val watermarkAlpha: Int = DEFAULT_WATERMARK_ALPHA,
    val userPassword: String = ""
) {
    val cleanWatermarkText: String
        get() = watermarkText.trim()

    val hasWatermark: Boolean
        get() = cleanWatermarkText.isNotEmpty()

    val cleanUserPassword: String
        get() = userPassword

    val hasPassword: Boolean
        get() = cleanUserPassword.isNotEmpty()

    val isDefaultLayout: Boolean
        get() = pageSizeMode == PdfPageSizeMode.A4 &&
            marginPreset == PdfMarginPreset.NONE &&
            !showPageNumbers &&
            !hasWatermark &&
            !hasPassword

    companion object {
        const val DEFAULT_WATERMARK_ANGLE_DEG = -35f
        const val DEFAULT_WATERMARK_ALPHA = 34 // ~13% opacity: rõ nhưng không che chữ gốc

        val WATERMARK_PRESETS: List<String> = listOf(
            "CHỈ DÙNG ĐỂ ĐỐI CHIẾU",
            "BẢN SAO",
            "BẢO MẬT"
        )

        fun formatTodayDate(timestampMillis: Long = System.currentTimeMillis()): String {
            return SimpleDateFormat("dd/MM/yyyy", Locale.ROOT).format(Date(timestampMillis))
        }

        fun appendTodayDate(baseText: String, timestampMillis: Long = System.currentTimeMillis()): String {
            val today = formatTodayDate(timestampMillis)
            val cleaned = baseText.trim()
            if (cleaned.isEmpty()) return today
            if (cleaned.contains(today)) return cleaned
            return "$cleaned • $today"
        }
    }
}

data class WatermarkStampPoint(
    val xPt: Float,
    val yPt: Float,
    val angleDeg: Float,
    val fontSizePt: Float
)

data class PageNumberPlacement(
    val centerXPt: Float,
    val baselineYPt: Float,
    val fontSizePt: Float,
    val label: String
)

/**
 * Bộ tính lưới Watermark chéo & vị trí chân trang số trang thuần Kotlin (dễ unit test trên JVM).
 */
object PdfWatermarkLayout {
    const val FOOTER_RESERVED_PT = 16f

    fun computeFontSizePt(pageWidth: Int, pageHeight: Int, text: String): Float {
        val minDim = min(pageWidth, pageHeight).coerceAtLeast(100).toFloat()
        val baseSize = (minDim * 0.040f).coerceIn(13f, 26f)
        val lengthFactor = when {
            text.length <= 14 -> 1.0f
            text.length <= 24 -> 0.88f
            text.length <= 36 -> 0.76f
            else -> 0.66f
        }
        return (baseSize * lengthFactor).coerceIn(11f, 26f)
    }

    /**
     * Tính tọa độ lưới lặp chéo (staggered diagonal grid) phủ đều mặt trang mà không chồng chéo.
     */
    fun computeGridPoints(
        pageWidth: Int,
        pageHeight: Int,
        text: String,
        angleDeg: Float = PdfExportOptions.DEFAULT_WATERMARK_ANGLE_DEG
    ): List<WatermarkStampPoint> {
        val cleanText = text.trim()
        if (cleanText.isEmpty() || pageWidth <= 0 || pageHeight <= 0) return emptyList()

        val fontSize = computeFontSizePt(pageWidth, pageHeight, cleanText)
        val estimatedTextWidth = (cleanText.length.coerceAtLeast(4) * fontSize * 0.56f)
            .coerceIn(pageWidth * 0.28f, pageWidth * 0.85f)
        val stepX = (estimatedTextWidth * 1.28f).coerceAtLeast(150f)
        val stepY = (fontSize * 6.2f).coerceIn(105f, 190f)

        val rows = ceil(pageHeight / stepY).toInt().coerceIn(2, 10)
        val cols = ceil(pageWidth / stepX).toInt().coerceIn(1, 6)

        val points = mutableListOf<WatermarkStampPoint>()
        val yOffset = (pageHeight - (rows - 1) * stepY) / 2f
        val xOffset = (pageWidth - (cols - 1) * stepX) / 2f

        for (r in 0 until rows) {
            val y = yOffset + r * stepY
            val stagger = if (r % 2 == 1) stepX * 0.45f else 0f
            for (c in -1..cols) {
                val x = xOffset + c * stepX + stagger
                if (x >= -stepX * 0.35f && x <= pageWidth + stepX * 0.35f &&
                    y >= -stepY * 0.25f && y <= pageHeight + stepY * 0.25f
                ) {
                    points.add(
                        WatermarkStampPoint(
                            xPt = x,
                            yPt = y,
                            angleDeg = angleDeg,
                            fontSizePt = fontSize
                        )
                    )
                }
            }
        }
        return points
    }

    fun computePageNumberPlacement(
        pageWidth: Int,
        pageHeight: Int,
        pageNumber: Int,
        totalPages: Int
    ): PageNumberPlacement {
        val safeW = pageWidth.coerceAtLeast(100)
        val safeH = pageHeight.coerceAtLeast(100)
        val fontSize = (min(safeW, safeH) * 0.016f).coerceIn(8.5f, 11.5f)
        val baselineY = (safeH - 6f).coerceAtLeast(fontSize + 2f)
        return PageNumberPlacement(
            centerXPt = safeW / 2f,
            baselineYPt = baselineY,
            fontSizePt = fontSize,
            label = formatPageNumber(pageNumber, totalPages)
        )
    }

    fun formatPageNumber(pageNumber: Int, totalPages: Int): String {
        val safeTotal = totalPages.coerceAtLeast(1)
        val safePage = pageNumber.coerceIn(1, safeTotal)
        return "$safePage / $safeTotal"
    }

    fun reservedFooterPt(options: PdfExportOptions): Float {
        if (!options.showPageNumbers) return 0f
        return (FOOTER_RESERVED_PT - options.marginPreset.marginPt).coerceAtLeast(0f)
    }

    fun estimateAutoFitPageSize(
        imageWidth: Int,
        imageHeight: Int,
        marginPt: Float,
        reserveFooterPt: Float
    ): Pair<Int, Int> {
        val safeW = imageWidth.coerceAtLeast(1).toFloat()
        val safeH = imageHeight.coerceAtLeast(1).toFloat()
        val safeMargin = marginPt.coerceAtLeast(0f)
        val safeFooter = reserveFooterPt.coerceAtLeast(0f)
        val isLandscape = imageWidth > imageHeight
        val refContentW = if (isLandscape) {
            (PdfLayoutCalculator.A4_LONG_PT - safeMargin * 2f).coerceAtLeast(120f)
        } else {
            (PdfLayoutCalculator.A4_SHORT_PT - safeMargin * 2f).coerceAtLeast(120f)
        }
        val aspect = safeH / safeW
        var contentW = refContentW
        var contentH = contentW * aspect
        // Khống chế chiều cao tối đa hợp lý để tránh trang PDF quá dài bất thường.
        val maxContentH = 2200f
        if (contentH > maxContentH) {
            contentH = maxContentH
            contentW = (contentH / aspect).coerceAtLeast(120f)
        }
        val pageW = (contentW + safeMargin * 2f).roundToInt().coerceIn(144, 2400)
        val pageH = (contentH + safeMargin * 2f + safeFooter).roundToInt().coerceIn(144, 2400)
        return pageW to pageH
    }
}
