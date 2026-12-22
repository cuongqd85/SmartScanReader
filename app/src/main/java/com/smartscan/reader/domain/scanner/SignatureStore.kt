package com.smartscan.reader.domain.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class StampPoint(
    val x: Float,
    val y: Float
)

data class StampStroke(
    val points: List<StampPoint>,
    val colorArgb: Int = Color.rgb(16, 42, 118),
    val strokeWidthPx: Float = 8f
)

data class StampPlacement(
    val normCenterX: Float = 0.72f,
    val normCenterY: Float = 0.80f,
    val normWidth: Float = 0.30f
)

data class StampRectPx(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(1f)
    val height: Float get() = (bottom - top).coerceAtLeast(1f)
}

/**
 * Thuật toán thuần Kotlin tính vị trí & kích thước chữ ký/con dấu trên trang PDF (dễ unit test trên JVM).
 */
object StampLayoutCalculator {
    const val MIN_NORM_WIDTH = 0.08f
    const val MAX_NORM_WIDTH = 0.85f

    fun computeStampRectPx(
        placement: StampPlacement,
        stampAspectRatio: Float, // width / height
        pageWidthPx: Int,
        pageHeightPx: Int
    ): StampRectPx {
        val safePageW = pageWidthPx.coerceAtLeast(1).toFloat()
        val safePageH = pageHeightPx.coerceAtLeast(1).toFloat()
        val safeAspect = stampAspectRatio.takeIf { it.isFinite() && it > 0.05f } ?: 2.5f
        val clampedNormW = placement.normWidth.coerceIn(MIN_NORM_WIDTH, MAX_NORM_WIDTH)

        var targetW = safePageW * clampedNormW
        var targetH = targetW / safeAspect
        // Không để con dấu vượt quá 50% chiều cao trang.
        if (targetH > safePageH * 0.5f) {
            targetH = safePageH * 0.5f
            targetW = targetH * safeAspect
        }

        val cx = placement.normCenterX.coerceIn(0f, 1f) * safePageW
        val cy = placement.normCenterY.coerceIn(0f, 1f) * safePageH

        val left = (cx - targetW / 2f).coerceIn(0f, (safePageW - targetW).coerceAtLeast(0f))
        val top = (cy - targetH / 2f).coerceIn(0f, (safePageH - targetH).coerceAtLeast(0f))
        return StampRectPx(
            left = left,
            top = top,
            right = left + targetW,
            bottom = top + targetH
        )
    }
}

/**
 * Kho lưu trữ nhiều chữ ký tay PNG trong suốt để tái sử dụng trong `filesDir/signatures/`.
 */
class SignatureStore(
    val signaturesDir: File
) {
    fun listSignatures(): List<File> {
        if (!signaturesDir.exists() || !signaturesDir.isDirectory) return emptyList()
        return signaturesDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("png", ignoreCase = true) && it.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
    }

    fun saveSignaturePng(pngBytes: ByteArray): Result<File> = runCatching {
        require(pngBytes.isNotEmpty()) { "Dữ liệu chữ ký trống." }
        if (!signaturesDir.exists()) {
            signaturesDir.mkdirs()
        }
        val target = File(signaturesDir, "sig_${UUID.randomUUID().toString().take(8)}_${System.currentTimeMillis()}.png")
        val temp = File.createTempFile("${target.name}.", ".tmp", signaturesDir)
        try {
            FileOutputStream(temp).use { out ->
                out.write(pngBytes)
                out.flush()
                runCatching { out.fd.sync() }
            }
            ImageFilterProcessor.replaceFileAtomically(temp, target)
            target
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    fun deleteSignature(file: File): Boolean {
        if (!file.exists()) return false
        val canonicalDir = runCatching { signaturesDir.canonicalPath }.getOrNull() ?: return false
        val canonicalFile = runCatching { file.canonicalPath }.getOrNull() ?: return false
        if (!canonicalFile.startsWith(canonicalDir + File.separator)) return false
        return runCatching { file.delete() }.getOrDefault(false)
    }
}

/**
 * Bộ tạo ảnh PNG trong suốt cho chữ ký tay & con dấu ngày, và ghép vĩnh viễn vào ảnh trang hiển thị.
 */
object StampBitmapRenderer {

    fun formatTodayDate(timestampMillis: Long = System.currentTimeMillis()): String {
        return SimpleDateFormat("dd/MM/yyyy", Locale.ROOT).format(Date(timestampMillis))
    }

    fun renderSignatureStrokesToPng(
        strokes: List<StampStroke>,
        padWidthPx: Int,
        padHeightPx: Int
    ): ByteArray {
        require(strokes.any { it.points.isNotEmpty() }) { "Hãy vẽ chữ ký trước khi lưu." }
        val safeW = padWidthPx.coerceIn(120, 2000)
        val safeH = padHeightPx.coerceIn(80, 1200)

        val bitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.TRANSPARENT)

            var minX = safeW.toFloat()
            var minY = safeH.toFloat()
            var maxX = 0f
            var maxY = 0f
            var maxStroke = 8f

            strokes.forEach { stroke ->
                if (stroke.points.isEmpty()) return@forEach
                maxStroke = max(maxStroke, stroke.strokeWidthPx)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = stroke.colorArgb
                    style = Paint.Style.STROKE
                    strokeWidth = stroke.strokeWidthPx
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                val path = Path()
                val first = stroke.points.first()
                path.moveTo(first.x, first.y)
                minX = min(minX, first.x)
                minY = min(minY, first.y)
                maxX = max(maxX, first.x)
                maxY = max(maxY, first.y)

                if (stroke.points.size == 1) {
                    canvas.drawPoint(first.x, first.y, paint)
                } else {
                    for (i in 1 until stroke.points.size) {
                        val prev = stroke.points[i - 1]
                        val curr = stroke.points[i]
                        val midX = (prev.x + curr.x) / 2f
                        val midY = (prev.y + curr.y) / 2f
                        path.quadTo(prev.x, prev.y, midX, midY)
                        minX = min(minX, curr.x)
                        minY = min(minY, curr.y)
                        maxX = max(maxX, curr.x)
                        maxY = max(maxY, curr.y)
                    }
                    val last = stroke.points.last()
                    path.lineTo(last.x, last.y)
                    canvas.drawPath(path, paint)
                }
            }

            val pad = (maxStroke * 2f + 16f).roundToInt()
            val cropLeft = (minX.roundToInt() - pad).coerceIn(0, safeW - 1)
            val cropTop = (minY.roundToInt() - pad).coerceIn(0, safeH - 1)
            val cropRight = (maxX.roundToInt() + pad).coerceIn(cropLeft + 1, safeW)
            val cropBottom = (maxY.roundToInt() + pad).coerceIn(cropTop + 1, safeH)
            val cropped = Bitmap.createBitmap(
                bitmap,
                cropLeft,
                cropTop,
                (cropRight - cropLeft).coerceAtLeast(1),
                (cropBottom - cropTop).coerceAtLeast(1)
            )
            return try {
                val out = ByteArrayOutputStream()
                check(cropped.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    "Không thể nén chữ ký thành PNG."
                }
                out.toByteArray()
            } finally {
                if (cropped !== bitmap && !cropped.isRecycled) cropped.recycle()
            }
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    fun renderDateStampToPng(
        dateText: String = formatTodayDate(),
        label: String = "ĐÃ KÝ",
        inkColorArgb: Int = Color.rgb(186, 26, 26)
    ): ByteArray {
        val cleanLabel = label.trim().uppercase(Locale.ROOT)
        val cleanDate = dateText.trim().ifEmpty { formatTodayDate() }

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColorArgb
            textSize = 34f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColorArgb
            textSize = 42f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }

        val labelBounds = Rect()
        if (cleanLabel.isNotEmpty()) {
            labelPaint.getTextBounds(cleanLabel, 0, cleanLabel.length, labelBounds)
        }
        val dateBounds = Rect()
        datePaint.getTextBounds(cleanDate, 0, cleanDate.length, dateBounds)

        val contentW = max(labelPaint.measureText(cleanLabel), datePaint.measureText(cleanDate))
        val width = (contentW + 76f).roundToInt().coerceIn(280, 900)
        val height = if (cleanLabel.isNotEmpty()) 150 else 104

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.TRANSPARENT)

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = inkColorArgb
                style = Paint.Style.STROKE
                strokeWidth = 7f
            }
            val outerRect = RectF(10f, 10f, width - 10f, height - 10f)
            canvas.drawRoundRect(outerRect, 14f, 14f, borderPaint)

            val centerX = width / 2f
            if (cleanLabel.isNotEmpty()) {
                canvas.drawText(cleanLabel, centerX, 60f, labelPaint)
                val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = inkColorArgb
                    strokeWidth = 2.5f
                }
                canvas.drawLine(30f, 76f, width - 30f, 76f, dividerPaint)
                canvas.drawText(cleanDate, centerX, 122f, datePaint)
            } else {
                val baseY = height / 2f + dateBounds.height() / 2f
                canvas.drawText(cleanDate, centerX, baseY, datePaint)
            }

            val out = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                "Không thể tạo con dấu ngày."
            }
            return out.toByteArray()
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    fun compositeStampOnImageFile(
        baseImageFile: File,
        stampFile: File,
        outputFile: File,
        placement: StampPlacement,
        jpegQuality: Int = 92
    ): ImageSize {
        require(baseImageFile.exists() && baseImageFile.length() > 0L) {
            "Không tìm thấy ảnh trang gốc để đóng dấu/ký tên."
        }
        require(stampFile.exists() && stampFile.length() > 0L) {
            "Không tìm thấy tệp chữ ký hoặc con dấu."
        }

        val decodedBase = ImageFilterProcessor.decodeSampledBitmap(
            file = baseImageFile,
            maxDimension = ImageFilterProcessor.SAFE_ORIGINAL_MAX_DIMENSION
        )
        val mutableBase = if (decodedBase.isMutable) {
            decodedBase
        } else {
            decodedBase.copy(Bitmap.Config.ARGB_8888, true).also {
                if (!decodedBase.isRecycled) decodedBase.recycle()
            }
        }

        val stampBitmap = BitmapFactory.decodeFile(stampFile.absolutePath)
            ?: run {
                if (!mutableBase.isRecycled) mutableBase.recycle()
                error("Không thể giải mã tệp ảnh chữ ký/con dấu.")
            }

        try {
            val canvas = Canvas(mutableBase)
            val aspect = stampBitmap.width.toFloat() / stampBitmap.height.coerceAtLeast(1).toFloat()
            val rectPx = StampLayoutCalculator.computeStampRectPx(
                placement = placement,
                stampAspectRatio = aspect,
                pageWidthPx = mutableBase.width,
                pageHeightPx = mutableBase.height
            )
            val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(
                stampBitmap,
                null,
                RectF(rectPx.left, rectPx.top, rectPx.right, rectPx.bottom),
                drawPaint
            )
            ImageFilterProcessor.writeBitmapAtomically(
                bitmap = mutableBase,
                destinationFile = outputFile,
                jpegQuality = jpegQuality.coerceIn(75, 100)
            )
            return ImageSize(mutableBase.width, mutableBase.height)
        } finally {
            if (!stampBitmap.isRecycled) stampBitmap.recycle()
            if (!mutableBase.isRecycled) mutableBase.recycle()
        }
    }
}
