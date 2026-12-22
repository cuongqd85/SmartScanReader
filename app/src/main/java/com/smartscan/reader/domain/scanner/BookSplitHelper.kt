package com.smartscan.reader.domain.scanner

import android.graphics.Bitmap
import java.io.File
import kotlin.math.roundToInt

/**
 * Hướng đọc khi tách đôi trang sách mở ngang thành 2 trang đơn liên tiếp.
 */
enum class BookReadingDirection(
    val displayName: String,
    val shortLabel: String
) {
    LEFT_TO_RIGHT("Trái → Phải (Mặc định)", "Trái → Phải"),
    RIGHT_TO_LEFT("Phải → Trái (Sách ngược / Manga)", "Phải → Trái")
}

/**
 * Tham số tách đôi trang sách (thuần Kotlin để dễ unit test trên JVM).
 * - [splitRatio]: vị trí đường gáy sách theo chiều ngang (`0.25f..0.75f`, mặc định `0.5f`).
 * - [gutterMarginRatio]:
 *   - `> 0f`: cắt bỏ dải bóng tối ở gáy sách (`0.01f..0.08f` mỗi bên so với đường chia).
 *   - `< 0f`: chừa dư nhẹ vùng gáy (`-0.05f..-0.01f`) để không cắt sát chữ gần gáy.
 *   - `0f`: cắt sát đường chia chính xác.
 * - [autoDeskewEachHalf]: tự căn thẳng nhẹ từng nửa trang sau khi tách.
 */
data class BookSplitOptions(
    val splitRatio: Float = DEFAULT_SPLIT_RATIO,
    val readingDirection: BookReadingDirection = BookReadingDirection.LEFT_TO_RIGHT,
    val gutterMarginRatio: Float = 0f,
    val autoDeskewEachHalf: Boolean = true
) {
    fun clamped(): BookSplitOptions = copy(
        splitRatio = splitRatio.coerceIn(MIN_SPLIT_RATIO, MAX_SPLIT_RATIO),
        gutterMarginRatio = gutterMarginRatio.coerceIn(MIN_GUTTER_MARGIN_RATIO, MAX_GUTTER_MARGIN_RATIO)
    )

    companion object {
        const val MIN_SPLIT_RATIO = 0.25f
        const val MAX_SPLIT_RATIO = 0.75f
        const val DEFAULT_SPLIT_RATIO = 0.50f
        const val MIN_GUTTER_MARGIN_RATIO = -0.05f
        const val MAX_GUTTER_MARGIN_RATIO = 0.08f
    }
}

data class BookHalfCropRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(1)
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}

data class BookSplitPlan(
    val splitX: Int,
    val leftHalfRect: BookHalfCropRect,
    val rightHalfRect: BookHalfCropRect,
    val firstPageRect: BookHalfCropRect,
    val secondPageRect: BookHalfCropRect
)

/**
 * Bộ tính vùng crop Trái / Phải theo vị trí gáy sách, hướng đọc & biên gáy thuần Kotlin.
 */
object BookSplitCalculator {
    fun computeSplitPlan(
        imageWidth: Int,
        imageHeight: Int,
        options: BookSplitOptions = BookSplitOptions()
    ): BookSplitPlan {
        require(imageWidth >= 4 && imageHeight >= 4) {
            "Kích thước ảnh quá nhỏ để tách đôi (${imageWidth}x$imageHeight)"
        }
        val safe = options.clamped()
        val splitX = (imageWidth * safe.splitRatio).roundToInt().coerceIn(2, imageWidth - 2)
        val gutterPx = (imageWidth * safe.gutterMarginRatio).roundToInt()

        val leftRightEdge = (splitX - gutterPx).coerceIn(1, imageWidth)
        val rightLeftEdge = (splitX + gutterPx).coerceIn(0, imageWidth - 1)

        val leftHalf = BookHalfCropRect(
            left = 0,
            top = 0,
            right = leftRightEdge,
            bottom = imageHeight
        )
        val rightHalf = BookHalfCropRect(
            left = rightLeftEdge,
            top = 0,
            right = imageWidth,
            bottom = imageHeight
        )

        val (firstRect, secondRect) = when (safe.readingDirection) {
            BookReadingDirection.LEFT_TO_RIGHT -> leftHalf to rightHalf
            BookReadingDirection.RIGHT_TO_LEFT -> rightHalf to leftHalf
        }

        return BookSplitPlan(
            splitX = splitX,
            leftHalfRect = leftHalf,
            rightHalfRect = rightHalf,
            firstPageRect = firstRect,
            secondPageRect = secondRect
        )
    }
}

/**
 * Tách 1 ảnh đôi trang sách thành 2 file ảnh trang đơn liên tiếp,
 * hỗ trợ chừa/cắt biên gáy và tự căn thẳng (Auto-Deskew) cho từng nửa trang.
 */
object BookSplitHelper {

    fun splitImageFile(
        sourceFile: File,
        firstOutFile: File,
        secondOutFile: File,
        options: BookSplitOptions = BookSplitOptions(),
        maxDimension: Int = ImageFilterProcessor.SAFE_ORIGINAL_MAX_DIMENSION,
        jpegQuality: Int = 95
    ): Pair<ImageSize, ImageSize> {
        require(sourceFile.exists() && sourceFile.length() > 0L) {
            "Không tìm thấy ảnh trang đôi để tách: ${sourceFile.name}"
        }
        val safeOptions = options.clamped()
        val srcBitmap = ImageFilterProcessor.decodeSampledBitmap(
            file = sourceFile,
            maxDimension = maxDimension.coerceIn(800, ImageFilterProcessor.SAFE_ORIGINAL_MAX_DIMENSION)
        )
        val plan = try {
            val computed = BookSplitCalculator.computeSplitPlan(
                imageWidth = srcBitmap.width,
                imageHeight = srcBitmap.height,
                options = safeOptions
            )
            writeCroppedHalf(srcBitmap, computed.firstPageRect, firstOutFile, jpegQuality)
            writeCroppedHalf(srcBitmap, computed.secondPageRect, secondOutFile, jpegQuality)
            computed
        } finally {
            if (!srcBitmap.isRecycled) srcBitmap.recycle()
        }

        var firstSize = ImageSize(plan.firstPageRect.width, plan.firstPageRect.height)
        var secondSize = ImageSize(plan.secondPageRect.width, plan.secondPageRect.height)

        if (safeOptions.autoDeskewEachHalf) {
            val firstAngle = ImageFilterProcessor.autoDeskewFileIfNeeded(
                file = firstOutFile,
                jpegQuality = jpegQuality,
                outputFile = firstOutFile
            )
            if (firstAngle != 0f) {
                firstSize = ImageFilterProcessor.readImageSize(firstOutFile)
            }
            val secondAngle = ImageFilterProcessor.autoDeskewFileIfNeeded(
                file = secondOutFile,
                jpegQuality = jpegQuality,
                outputFile = secondOutFile
            )
            if (secondAngle != 0f) {
                secondSize = ImageFilterProcessor.readImageSize(secondOutFile)
            }
        }

        return firstSize to secondSize
    }

    private fun writeCroppedHalf(
        source: Bitmap,
        rect: BookHalfCropRect,
        destinationFile: File,
        jpegQuality: Int
    ) {
        val half = Bitmap.createBitmap(source, rect.left, rect.top, rect.width, rect.height)
        try {
            ImageFilterProcessor.writeBitmapAtomically(
                bitmap = half,
                destinationFile = destinationFile,
                jpegQuality = jpegQuality
            )
        } finally {
            if (half !== source && !half.isRecycled) half.recycle()
        }
    }
}
