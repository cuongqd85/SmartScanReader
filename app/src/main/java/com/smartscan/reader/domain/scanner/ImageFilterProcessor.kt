package com.smartscan.reader.domain.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Tham số tinh chỉnh ảnh thủ công (thuần Kotlin để dễ unit test trên JVM).
 * - [brightness]: Độ sáng (-40f .. +40f, mặc định 0f)
 * - [contrast]: Độ tương phản (0.7f .. 1.5f, mặc định 1f)
 * - [sharpnessOrThreshold]: Độ sắc nét (-1f .. +1f cho ảnh màu/xám; hoặc dịch ngưỡng đậm/nhạt cho Đen-Trắng)
 */
@Serializable
data class ImageAdjustments(
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val sharpnessOrThreshold: Float = 0f
) {
    val isNeutral: Boolean
        get() = abs(brightness) < 0.01f &&
            abs(contrast - 1f) < 0.01f &&
            abs(sharpnessOrThreshold) < 0.01f

    fun clamped(): ImageAdjustments = ImageAdjustments(
        brightness = brightness.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS),
        contrast = contrast.coerceIn(MIN_CONTRAST, MAX_CONTRAST),
        sharpnessOrThreshold = sharpnessOrThreshold.coerceIn(
            MIN_SHARPNESS_OR_THRESHOLD,
            MAX_SHARPNESS_OR_THRESHOLD
        )
    )

    companion object {
        const val MIN_BRIGHTNESS = -40f
        const val MAX_BRIGHTNESS = 40f
        const val MIN_CONTRAST = 0.7f
        const val MAX_CONTRAST = 1.5f
        const val MIN_SHARPNESS_OR_THRESHOLD = -1f
        const val MAX_SHARPNESS_OR_THRESHOLD = 1f
    }
}

/**
 * Bộ xử lý hậu kỳ ảnh tài liệu cục bộ:
 * - Phần lõi thuật toán thao tác thuần trên mảng IntArray ARGB để dễ unit test trên JVM.
 * - Các hàm làm việc với File/Bitmap xử lý EXIF, giới hạn bộ nhớ và ghi file an toàn.
 */
object ImageFilterProcessor {

    const val DEFAULT_MAX_DIMENSION = 2480
    const val SAFE_ORIGINAL_MAX_DIMENSION = 3600
    const val MAX_PARALLEL_PAGES = 2

    /**
     * Xử lý danh sách trang ảnh song song có giới hạn luồng (mặc định `Semaphore(2)`)
     * để tăng tốc lọc/kiểm tra chất lượng nhiều trang mà không gây tràn bộ nhớ (OOM).
     * Kết quả luôn giữ nguyên thứ tự gốc của `items`.
     */
    suspend fun <T, R> mapConcurrentlyBounded(
        items: List<T>,
        maxConcurrency: Int = MAX_PARALLEL_PAGES,
        transform: suspend (index: Int, item: T) -> R
    ): List<R> {
        if (items.isEmpty()) return emptyList()
        val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
        return coroutineScope {
            items.mapIndexed { index, item ->
                async {
                    semaphore.withPermit {
                        transform(index, item)
                    }
                }
            }.awaitAll()
        }
    }

    fun applyFilterPixels(
        source: IntArray,
        width: Int,
        height: Int,
        filter: PageFilter
    ): IntArray {
        require(width > 0 && height > 0) { "Kích thước ảnh phải lớn hơn 0" }
        require(source.size == width * height) { "Kích thước mảng pixel không khớp" }

        return when (filter) {
            PageFilter.ORIGINAL -> source.copyOf()
            PageFilter.SHARP_TEXT -> applySharpTextPixels(source, width, height)
            PageFilter.MAGIC_COLOR -> applyMagicColorPixels(source, width, height)
            PageFilter.GRAYSCALE -> applyGrayscalePixels(source, width, height)
            PageFilter.BW_DOCUMENT -> applyBlackAndWhitePixels(source, width, height)
        }
    }

    /**
     * Thuật toán Unsharp Mask (USM) thuần Kotlin trên kênh độ sáng (O(W*H)) có ngưỡng chống nhiễu:
     * chỉ tăng độ tương phản ở vùng biên chữ khi |lum - blur| >= threshold để không làm nổi hạt nền giấy.
     */
    fun applyUnsharpMaskLuminance(
        source: IntArray,
        width: Int,
        height: Int,
        amount: Float = 1.4f,
        threshold: Int = 7
    ): IntArray {
        require(width > 0 && height > 0) { "Kích thước ảnh phải lớn hơn 0" }
        require(source.size == width * height) { "Kích thước mảng pixel không khớp" }
        val dst = source.copyOf()
        applyUnsharpMaskLuminanceInPlace(dst, width, height, amount, threshold)
        return dst
    }

    /**
     * Unsharp Mask in-place sử dụng 2 mảng `ByteArray` (2 B/pixel thay vì 12 B/pixel `IntArray`),
     * tính Gaussian dọc trực tiếp không cấp phát mảng `blur` hay `dst` thứ ba để tránh OOM trên ảnh lớn.
     */
    internal fun applyUnsharpMaskLuminanceInPlace(
        pixels: IntArray,
        width: Int,
        height: Int,
        amount: Float = 1.4f,
        threshold: Int = 7
    ) {
        if (width < 3 || height < 3 || amount <= 0f) return

        val count = pixels.size
        val lum = ByteArray(count)
        for (i in 0 until count) {
            val px = pixels[i]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            lum[i] = ((r * 77 + g * 150 + b * 29) shr 8).toByte()
        }

        // Gaussian 3x3 tách chiều [1, 2, 1] / 4 (chỉ dùng thêm 1 mảng horiz ByteArray).
        val horiz = ByteArray(count)
        for (y in 0 until height) {
            val row = y * width
            val l0 = lum[row].toInt() and 0xFF
            val l1 = lum[row + 1].toInt() and 0xFF
            horiz[row] = ((l0 * 3 + l1) shr 2).toByte()
            for (x in 1 until width - 1) {
                val left = lum[row + x - 1].toInt() and 0xFF
                val mid = lum[row + x].toInt() and 0xFF
                val right = lum[row + x + 1].toInt() and 0xFF
                horiz[row + x] = ((left + (mid shl 1) + right) shr 2).toByte()
            }
            val lastPrev = lum[row + width - 2].toInt() and 0xFF
            val last = lum[row + width - 1].toInt() and 0xFF
            horiz[row + width - 1] = ((lastPrev + last * 3) shr 2).toByte()
        }

        val safeThreshold = threshold.coerceAtLeast(0)
        for (y in 0 until height) {
            val yUp = max(0, y - 1) * width
            val yMid = y * width
            val yDn = min(height - 1, y + 1) * width
            for (x in 0 until width) {
                val idx = yMid + x
                val blurVal = ((horiz[yUp + x].toInt() and 0xFF) +
                    ((horiz[idx].toInt() and 0xFF) shl 1) +
                    (horiz[yDn + x].toInt() and 0xFF)) shr 2
                val diff = (lum[idx].toInt() and 0xFF) - blurVal
                if (abs(diff) >= safeThreshold) {
                    val px = pixels[idx]
                    val delta = (diff * amount).roundToInt()
                    val a = (px ushr 24) and 0xFF
                    val r = (((px ushr 16) and 0xFF) + delta).coerceIn(0, 255)
                    val g = (((px ushr 8) and 0xFF) + delta).coerceIn(0, 255)
                    val b = ((px and 0xFF) + delta).coerceIn(0, 255)
                    pixels[idx] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
    }

    /**
     * Ước lượng góc nghiêng nhỏ (±maxAngle°) của văn bản bằng horizontal projection profile variance.
     * Trả về góc cần xoay ngược lại (ví dụ -2.0° nghĩa là xoay ngược chiều kim đồng hồ 2° để thẳng dòng).
     */
    fun estimateSkewAngleDegrees(
        source: IntArray,
        width: Int,
        height: Int,
        maxAngle: Float = 6f,
        stepDegrees: Float = 0.5f
    ): Float {
        if (width < 32 || height < 32 || source.size != width * height || maxAngle <= 0f || stepDegrees <= 0f) {
            return 0f
        }

        // Lấy mẫu gọn về tối đa ~240x320 để chạy cực nhanh trên CPU di động.
        val sampleStep = max(1, max(width / 240, height / 320))
        val sw = max(1, width / sampleStep)
        val sh = max(1, height / sampleStep)
        val lums = IntArray(sw * sh)
        var lumSum = 0L
        for (sy in 0 until sh) {
            val y = min(height - 1, sy * sampleStep)
            val rowOff = y * width
            for (sx in 0 until sw) {
                val x = min(width - 1, sx * sampleStep)
                val px = source[rowOff + x]
                val l = (((px ushr 16) and 0xFF) * 77 +
                    ((px ushr 8) and 0xFF) * 150 +
                    (px and 0xFF) * 29) shr 8
                lums[sy * sw + sx] = l
                lumSum += l
            }
        }

        val meanLum = lumSum.toFloat() / lums.size
        val inkThreshold = (meanLum * 0.72f).roundToInt().coerceIn(40, 200)

        // Chỉ giữ tọa độ các pixel mực chữ để vòng quét góc chạy nhanh.
        val inkX = IntArray(lums.size)
        val inkY = IntArray(lums.size)
        var inkCount = 0
        val halfW = sw * 0.5f
        val halfH = sh * 0.5f
        for (sy in 1 until sh - 1) {
            val rowOff = sy * sw
            for (sx in 1 until sw - 1) {
                if (lums[rowOff + sx] < inkThreshold) {
                    inkX[inkCount] = sx
                    inkY[inkCount] = sy
                    inkCount++
                }
            }
        }

        val minInk = max(20, (lums.size * 0.008f).toInt())
        if (inkCount < minInk) return 0f
        val maxInk = (lums.size * 0.55f).toInt()
        if (inkCount > maxInk) return 0f

        val profileBins = sh + 16
        val profile = IntArray(profileBins)
        val profileOffset = 8

        fun scoreAngle(angleDeg: Float): Double {
            profile.fill(0)
            val rad = angleDeg * (PI / 180.0)
            val sinA = sin(rad).toFloat()
            val cosA = cos(rad).toFloat()
            for (i in 0 until inkCount) {
                val dx = inkX[i] - halfW
                val dy = inkY[i] - halfH
                val ry = (-sinA * dx + cosA * dy + halfH).roundToInt() + profileOffset
                if (ry in 0 until profileBins) {
                    profile[ry]++
                }
            }
            var sumSq = 0.0
            for (b in 0 until profileBins) {
                val v = profile[b].toDouble()
                sumSq += v * v
            }
            return sumSq
        }

        val zeroScore = scoreAngle(0f)
        var bestAngle = 0f
        var bestScore = zeroScore

        val steps = (maxAngle / stepDegrees).roundToInt()
        for (k in -steps..steps) {
            if (k == 0) continue
            val candidate = k * stepDegrees
            val sc = scoreAngle(candidate)
            if (sc > bestScore) {
                bestScore = sc
                bestAngle = candidate
            }
        }

        // Chỉ xoay khi góc đủ rõ (>= 0.7°) và đỉnh profile vượt trội rõ rệt so với 0° (>= 4%).
        // Trả về góc xoay theo quy ước Android Matrix.postRotate (dương = thuận chiều kim đồng hồ).
        return if (abs(bestAngle) >= 0.7f && bestScore > zeroScore * 1.04) {
            -bestAngle
        } else {
            0f
        }
    }

    fun rotatePixels90(
        source: IntArray,
        width: Int,
        height: Int,
        clockwise: Boolean = true
    ): PixelBuffer {
        require(width > 0 && height > 0) { "Kích thước ảnh phải lớn hơn 0" }
        require(source.size == width * height) { "Kích thước mảng pixel không khớp" }

        val newWidth = height
        val newHeight = width
        val dst = IntArray(source.size)
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val pixel = source[rowOffset + x]
                if (clockwise) {
                    val nx = height - 1 - y
                    val ny = x
                    dst[ny * newWidth + nx] = pixel
                } else {
                    val nx = y
                    val ny = width - 1 - x
                    dst[ny * newWidth + nx] = pixel
                }
            }
        }
        return PixelBuffer(dst, newWidth, newHeight)
    }

    /**
     * Kiểm tra nhanh (thuần Kotlin) xem ảnh đã có nền trắng phẳng & trung tính sẵn hay chưa
     * (ví dụ ảnh xuất từ ML Kit `SCANNER_MODE_FULL`).
     * Nếu đúng, `SHARP_TEXT` bỏ qua bước chia lưới nền gắt để tránh cháy sáng/halo hoặc làm bạc hình ảnh.
     */
    fun isAlreadyCleanWhiteBackground(
        pixels: IntArray,
        width: Int,
        height: Int
    ): Boolean {
        if (width < 4 || height < 4 || pixels.size != width * height) return false

        val gridCols = if (width >= 32) 4 else 2
        val gridRows = if (height >= 32) 4 else 2
        val cellCount = gridCols * gridRows
        val cellBrightSum = DoubleArray(cellCount)
        val cellChromaSum = DoubleArray(cellCount)
        val cellBrightCount = IntArray(cellCount)
        val cellTotalCount = IntArray(cellCount)

        val step = max(1, max(width / 160, height / 160))
        var totalSamples = 0
        var cleanWhiteSamples = 0

        var y = 0
        while (y < height) {
            val rowOff = y * width
            val gy = min(gridRows - 1, (y * gridRows) / height)
            var x = 0
            while (x < width) {
                val px = pixels[rowOff + x]
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                val lum = (r * 77 + g * 150 + b * 29) shr 8
                val maxCh = max(r, max(g, b))
                val minCh = min(r, min(g, b))
                val chroma = maxCh - minCh

                val gx = min(gridCols - 1, (x * gridCols) / width)
                val cellIdx = gy * gridCols + gx
                cellTotalCount[cellIdx]++
                totalSamples++

                if (lum >= 228 && chroma <= 18) {
                    cleanWhiteSamples++
                }
                // Ghi nhận các pixel thuộc nhóm nền sáng (không phải mực chữ tối) cho mỗi ô lưới.
                if (lum >= 150) {
                    cellBrightSum[cellIdx] += lum.toDouble()
                    cellChromaSum[cellIdx] += chroma.toDouble()
                    cellBrightCount[cellIdx]++
                }
                x += step
            }
            y += step
        }

        if (totalSamples == 0) return false
        val cleanWhiteRatio = cleanWhiteSamples.toFloat() / totalSamples.toFloat()
        if (cleanWhiteRatio < 0.55f) return false

        var minCellBgLum = 255.0
        var maxCellBgLum = 0.0
        var sumCellChroma = 0.0
        var activeCells = 0

        for (i in 0 until cellCount) {
            if (cellTotalCount[i] == 0) continue
            // Nếu một ô lớn có hầu hết pixel tối (ví dụ vùng bóng nặng), không phải nền trắng đều.
            if (cellBrightCount[i] < max(1, (cellTotalCount[i] * 0.25f).toInt())) {
                return false
            }
            val avgLum = cellBrightSum[i] / cellBrightCount[i]
            val avgChroma = cellChromaSum[i] / cellBrightCount[i]
            if (avgLum < minCellBgLum) minCellBgLum = avgLum
            if (avgLum > maxCellBgLum) maxCellBgLum = avgLum
            sumCellChroma += avgChroma
            activeCells++
        }

        if (activeCells == 0) return false
        val meanCellChroma = sumCellChroma / activeCells
        val lumSpread = maxCellBgLum - minCellBgLum

        return minCellBgLum >= 226.0 && lumSpread <= 16.0 && meanCellChroma <= 14.0
    }

    /**
     * Áp dụng bộ tinh chỉnh thủ công (Độ sáng, Tương phản, Độ sắc nét / Ngưỡng Đen-Trắng)
     * thuần trên `IntArray` ARGB để xem trước nhanh (< 60 ms) và unit test trên JVM.
     */
    fun applyAdjustmentsPixels(
        source: IntArray,
        width: Int,
        height: Int,
        adjustments: ImageAdjustments,
        isBlackAndWhiteMode: Boolean = false
    ): IntArray {
        require(width > 0 && height > 0) { "Kích thước ảnh phải lớn hơn 0" }
        require(source.size == width * height) { "Kích thước mảng pixel không khớp" }

        val adj = adjustments.clamped()
        if (adj.isNeutral) return source.copyOf()

        val lut = IntArray(256) { v ->
            ((v - 128f) * adj.contrast + 128f + adj.brightness).roundToInt().coerceIn(0, 255)
        }
        val dst = IntArray(source.size)
        for (i in source.indices) {
            val px = source[i]
            val a = (px ushr 24) and 0xFF
            val r = lut[(px ushr 16) and 0xFF]
            val g = lut[(px ushr 8) and 0xFF]
            val b = lut[px and 0xFF]
            dst[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        val st = adj.sharpnessOrThreshold
        if (abs(st) >= 0.01f) {
            if (isBlackAndWhiteMode) {
                // Dịch ngưỡng Đen-Trắng có làm mượt biên 4 mức xám:
                // st > 0 -> tăng ngưỡng (nét chữ đậm/dày hơn), st < 0 -> giảm ngưỡng (nền trắng sạch hơn).
                val centerThreshold = (128f + st * 48f).coerceIn(50f, 210f)
                val halfBand = 14f
                for (i in dst.indices) {
                    val px = dst[i]
                    val a = (px ushr 24) and 0xFF
                    val lum = (((px ushr 16) and 0xFF) * 77 +
                        ((px ushr 8) and 0xFF) * 150 +
                        (px and 0xFF) * 29) shr 8
                    val level = quantizeSoftThreshold(lum.toFloat(), centerThreshold, halfBand)
                    dst[i] = (a shl 24) or (level shl 16) or (level shl 8) or level
                }
            } else if (st > 0f) {
                applyUnsharpMaskLuminanceInPlace(
                    pixels = dst,
                    width = width,
                    height = height,
                    amount = st * 1.8f,
                    threshold = 6
                )
            } else {
                applyMildLuminanceSmoothInPlace(
                    pixels = dst,
                    width = width,
                    height = height,
                    strength = (-st * 0.65f).coerceIn(0f, 0.65f)
                )
            }
        }
        return dst
    }

    private fun applyMildLuminanceSmoothInPlace(
        pixels: IntArray,
        width: Int,
        height: Int,
        strength: Float
    ) {
        if (width < 3 || height < 3 || strength <= 0f) return
        val count = pixels.size
        val lum = ByteArray(count)
        for (i in 0 until count) {
            val px = pixels[i]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            lum[i] = ((r * 77 + g * 150 + b * 29) shr 8).toByte()
        }
        val horiz = ByteArray(count)
        for (y in 0 until height) {
            val row = y * width
            val l0 = lum[row].toInt() and 0xFF
            val l1 = lum[row + 1].toInt() and 0xFF
            horiz[row] = ((l0 * 3 + l1) shr 2).toByte()
            for (x in 1 until width - 1) {
                val left = lum[row + x - 1].toInt() and 0xFF
                val mid = lum[row + x].toInt() and 0xFF
                val right = lum[row + x + 1].toInt() and 0xFF
                horiz[row + x] = ((left + (mid shl 1) + right) shr 2).toByte()
            }
            val lastPrev = lum[row + width - 2].toInt() and 0xFF
            val last = lum[row + width - 1].toInt() and 0xFF
            horiz[row + width - 1] = ((lastPrev + last * 3) shr 2).toByte()
        }
        for (y in 0 until height) {
            val yUp = max(0, y - 1) * width
            val yMid = y * width
            val yDn = min(height - 1, y + 1) * width
            for (x in 0 until width) {
                val idx = yMid + x
                val blurVal = ((horiz[yUp + x].toInt() and 0xFF) +
                    ((horiz[idx].toInt() and 0xFF) shl 1) +
                    (horiz[yDn + x].toInt() and 0xFF)) shr 2
                val diff = blurVal - (lum[idx].toInt() and 0xFF)
                val delta = (diff * strength).roundToInt()
                if (delta != 0) {
                    val px = pixels[idx]
                    val a = (px ushr 24) and 0xFF
                    val r = (((px ushr 16) and 0xFF) + delta).coerceIn(0, 255)
                    val g = (((px ushr 8) and 0xFF) + delta).coerceIn(0, 255)
                    val b = ((px and 0xFF) + delta).coerceIn(0, 255)
                    pixels[idx] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
    }

    private fun quantizeSoftThreshold(lum: Float, threshold: Float, halfBand: Float): Int {
        val low = threshold - halfBand
        val high = threshold + halfBand
        return when {
            lum <= low -> 0
            lum >= high -> 255
            else -> {
                val t = (lum - low) / (2f * halfBand)
                when {
                    t < 0.25f -> 0
                    t < 0.50f -> 85
                    t < 0.75f -> 170
                    else -> 255
                }
            }
        }
    }

    private fun applySharpTextPixels(
        source: IntArray,
        width: Int,
        height: Int
    ): IntArray {
        // Chống double-enhancement: nếu ảnh đã có nền trắng phẳng sẵn (từ ML Kit SCANNER_MODE_FULL),
        // bỏ qua chia lưới nền gắt để tránh cháy sáng/halo hoặc làm bạc hình minh họa.
        if (isAlreadyCleanWhiteBackground(source, width, height)) {
            val gentle = IntArray(source.size)
            for (i in source.indices) {
                val p = source[i]
                val a = (p ushr 24) and 0xFF
                val r = stretchLevel(((p ushr 16) and 0xFF).toFloat(), blackPoint = 8f, whitePoint = 248f)
                    .roundToInt().coerceIn(0, 255)
                val g = stretchLevel(((p ushr 8) and 0xFF).toFloat(), blackPoint = 8f, whitePoint = 248f)
                    .roundToInt().coerceIn(0, 255)
                val b = stretchLevel((p and 0xFF).toFloat(), blackPoint = 8f, whitePoint = 248f)
                    .roundToInt().coerceIn(0, 255)
                gentle[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            applyUnsharpMaskLuminanceInPlace(
                pixels = gentle,
                width = width,
                height = height,
                amount = 1.0f,
                threshold = 8
            )
            return gentle
        }

        val bg = estimateBackgroundGrid(source, width, height)
        val normalized = IntArray(source.size)
        val invBgW = if (bg.gridW > 1) (bg.gridW - 1).toFloat() / max(1, width - 1) else 0f
        val invBgH = if (bg.gridH > 1) (bg.gridH - 1).toFloat() / max(1, height - 1) else 0f

        for (y in 0 until height) {
            val gy = y * invBgH
            val rowOffset = y * width
            for (x in 0 until width) {
                val gx = x * invBgW
                val bgR = sampleGridBilinear(bg.r, bg.gridW, bg.gridH, gx, gy).coerceAtLeast(45f)
                val bgG = sampleGridBilinear(bg.g, bg.gridW, bg.gridH, gx, gy).coerceAtLeast(45f)
                val bgB = sampleGridBilinear(bg.b, bg.gridW, bg.gridH, gx, gy).coerceAtLeast(45f)

                val p = source[rowOffset + x]
                val a = (p ushr 24) and 0xFF
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF

                // Khử bóng đổ cục bộ và làm trắng nền nhẹ, giữ màu mực/con dấu trung thực.
                var nr = (r * 255f / bgR).coerceIn(0f, 255f)
                var ng = (g * 255f / bgG).coerceIn(0f, 255f)
                var nb = (b * 255f / bgB).coerceIn(0f, 255f)

                nr = stretchLevel(nr, blackPoint = 18f, whitePoint = 236f)
                ng = stretchLevel(ng, blackPoint = 18f, whitePoint = 236f)
                nb = stretchLevel(nb, blackPoint = 18f, whitePoint = 236f)

                val lum = 0.299f * nr + 0.587f * ng + 0.114f * nb
                val satBoost = 1.08f
                val fr = (lum + (nr - lum) * satBoost).roundToInt().coerceIn(0, 255)
                val fg = (lum + (ng - lum) * satBoost).roundToInt().coerceIn(0, 255)
                val fb = (lum + (nb - lum) * satBoost).roundToInt().coerceIn(0, 255)

                normalized[rowOffset + x] = (a shl 24) or (fr shl 16) or (fg shl 8) or fb
            }
        }

        // Unsharp Mask in-place có ngưỡng chống nhiễu giúp viền chữ sắc gọn mà không tăng đỉnh RAM.
        applyUnsharpMaskLuminanceInPlace(
            pixels = normalized,
            width = width,
            height = height,
            amount = 1.45f,
            threshold = 7
        )
        return normalized
    }

    private fun applyMagicColorPixels(
        source: IntArray,
        width: Int,
        height: Int
    ): IntArray {
        val bg = estimateBackgroundGrid(source, width, height)
        val dst = IntArray(source.size)
        val invBgW = if (bg.gridW > 1) (bg.gridW - 1).toFloat() / max(1, width - 1) else 0f
        val invBgH = if (bg.gridH > 1) (bg.gridH - 1).toFloat() / max(1, height - 1) else 0f

        for (y in 0 until height) {
            val gy = y * invBgH
            val rowOffset = y * width
            for (x in 0 until width) {
                val gx = x * invBgW
                val bgR = sampleGridBilinear(bg.r, bg.gridW, bg.gridH, gx, gy).coerceAtLeast(40f)
                val bgG = sampleGridBilinear(bg.g, bg.gridW, bg.gridH, gx, gy).coerceAtLeast(40f)
                val bgB = sampleGridBilinear(bg.b, bg.gridW, bg.gridH, gx, gy).coerceAtLeast(40f)

                val p = source[rowOffset + x]
                val a = (p ushr 24) and 0xFF
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF

                // Chia cho nền cục bộ để khử bóng đổ và ánh sáng đèn vàng không đều.
                var nr = (r * 255f / bgR).coerceIn(0f, 255f)
                var ng = (g * 255f / bgG).coerceIn(0f, 255f)
                var nb = (b * 255f / bgB).coerceIn(0f, 255f)

                // Kéo tương phản và làm trắng giấy nhẹ.
                nr = stretchLevel(nr, blackPoint = 20f, whitePoint = 232f)
                ng = stretchLevel(ng, blackPoint = 20f, whitePoint = 232f)
                nb = stretchLevel(nb, blackPoint = 20f, whitePoint = 232f)

                // Tăng độ rực nhẹ cho mực màu/con dấu mà không làm xám giấy trắng.
                val lum = 0.299f * nr + 0.587f * ng + 0.114f * nb
                val satBoost = 1.18f
                val fr = (lum + (nr - lum) * satBoost).roundToInt().coerceIn(0, 255)
                val fg = (lum + (ng - lum) * satBoost).roundToInt().coerceIn(0, 255)
                val fb = (lum + (nb - lum) * satBoost).roundToInt().coerceIn(0, 255)

                dst[rowOffset + x] = (a shl 24) or (fr shl 16) or (fg shl 8) or fb
            }
        }
        return dst
    }

    private fun applyGrayscalePixels(
        source: IntArray,
        width: Int,
        height: Int
    ): IntArray {
        val bg = estimateBackgroundGrid(source, width, height)
        val dst = IntArray(source.size)
        val invBgW = if (bg.gridW > 1) (bg.gridW - 1).toFloat() / max(1, width - 1) else 0f
        val invBgH = if (bg.gridH > 1) (bg.gridH - 1).toFloat() / max(1, height - 1) else 0f

        for (y in 0 until height) {
            val gy = y * invBgH
            val rowOffset = y * width
            for (x in 0 until width) {
                val gx = x * invBgW
                val bgLum = (0.299f * sampleGridBilinear(bg.r, bg.gridW, bg.gridH, gx, gy) +
                    0.587f * sampleGridBilinear(bg.g, bg.gridW, bg.gridH, gx, gy) +
                    0.114f * sampleGridBilinear(bg.b, bg.gridW, bg.gridH, gx, gy))
                    .coerceAtLeast(40f)

                val p = source[rowOffset + x]
                val a = (p ushr 24) and 0xFF
                val lum = luminance(p)
                val normalized = (lum * 255f / bgLum).coerceIn(0f, 255f)
                val stretched = stretchLevel(normalized, blackPoint = 24f, whitePoint = 228f)
                    .roundToInt()
                    .coerceIn(0, 255)

                dst[rowOffset + x] = (a shl 24) or (stretched shl 16) or (stretched shl 8) or stretched
            }
        }
        return dst
    }

    /**
     * Lọc tài liệu Trắng Đen sắc nét bằng ngưỡng thích nghi Bradley-Roth kết hợp khử bóng nền.
     * - [softAntiAlias] = true (mặc định): chuyển tiếp mềm 4 mức xám (0, 85, 170, 255) trong dải hẹp sát ngưỡng
     *   để chống răng cưa & giữ liền nét mảnh/dấu tiếng Việt (khi lưu PNG lossless không hề có nhiễu viền JPEG).
     * - [softAntiAlias] = false: nhị phân thuần 0 / 255.
     */
    fun applyBlackAndWhitePixels(
        source: IntArray,
        width: Int,
        height: Int,
        softAntiAlias: Boolean = true
    ): IntArray {
        require(width > 0 && height > 0) { "Kích thước ảnh phải lớn hơn 0" }
        require(source.size == width * height) { "Kích thước mảng pixel không khớp" }

        val bg = estimateBackgroundGrid(source, width, height)
        val invBgW = if (bg.gridW > 1) (bg.gridW - 1).toFloat() / max(1, width - 1) else 0f
        val invBgH = if (bg.gridH > 1) (bg.gridH - 1).toFloat() / max(1, height - 1) else 0f

        val normalizedLum = ByteArray(source.size)
        for (y in 0 until height) {
            val gy = y * invBgH
            val rowOffset = y * width
            for (x in 0 until width) {
                val gx = x * invBgW
                val bgLum = (0.299f * sampleGridBilinear(bg.r, bg.gridW, bg.gridH, gx, gy) +
                    0.587f * sampleGridBilinear(bg.g, bg.gridW, bg.gridH, gx, gy) +
                    0.114f * sampleGridBilinear(bg.b, bg.gridW, bg.gridH, gx, gy))
                    .coerceAtLeast(40f)
                val lum = luminance(source[rowOffset + x])
                normalizedLum[rowOffset + x] = (lum * 255f / bgLum).roundToInt().coerceIn(0, 255).toByte()
            }
        }

        // Integral image để tính ngưỡng thích nghi Bradley-Roth trong O(W*H).
        val stride = width + 1
        val integral = LongArray(stride * (height + 1))
        for (y in 0 until height) {
            var rowSum = 0L
            val srcOffset = y * width
            val prevOffset = y * stride
            val currOffset = (y + 1) * stride
            for (x in 0 until width) {
                rowSum += (normalizedLum[srcOffset + x].toInt() and 0xFF)
                integral[currOffset + x + 1] = integral[prevOffset + x + 1] + rowSum
            }
        }

        val radius = (min(width, height) / 32).coerceIn(3, 24)
        val softHalfBand = 14f
        val dst = IntArray(source.size)
        for (y in 0 until height) {
            val y1 = max(0, y - radius)
            val y2 = min(height - 1, y + radius)
            val rowOffset = y * width
            for (x in 0 until width) {
                val x1 = max(0, x - radius)
                val x2 = min(width - 1, x + radius)
                val count = ((x2 - x1 + 1) * (y2 - y1 + 1)).toLong()
                val sum = integral[(y2 + 1) * stride + (x2 + 1)] -
                    integral[y1 * stride + (x2 + 1)] -
                    integral[(y2 + 1) * stride + x1] +
                    integral[y1 * stride + x1]

                val p = source[rowOffset + x]
                val a = (p ushr 24) and 0xFF
                val lum = normalizedLum[rowOffset + x].toInt() and 0xFF

                val value = if (!softAntiAlias) {
                    val isBlack = lum < 64 || (lum < 210 && lum * count * 100L < sum * 86L)
                    if (isBlack) 0 else 255
                } else {
                    when {
                        lum < 64 -> 0
                        lum >= 210 -> 255
                        else -> {
                            val localThreshold = (sum.toFloat() / count.toFloat()) * 0.86f
                            quantizeSoftThreshold(lum.toFloat(), localThreshold, softHalfBand)
                        }
                    }
                }
                dst[rowOffset + x] = (a shl 24) or (value shl 16) or (value shl 8) or value
            }
        }
        return dst
    }

    /**
     * Tách nền chữ ký viết trên giấy trắng (mực xanh / đen / đỏ) thành ảnh ARGB nền trong suốt (`alpha = 0`)
     * bằng thuật toán ước lượng lưới nền cục bộ (`estimateBackgroundGrid`) thuần Kotlin:
     * - Khử bóng điện thoại và ánh sáng vàng không đều.
     * - Bảo toàn màu mực gốc (xanh bút bi, đen, đỏ con dấu) không để viền trắng (*white halo*).
     * - Làm mượt biên alpha chống răng cưa, lọc hạt bụi 1px đơn lẻ và tự cắt sát khung chữ ký (`autoTrim`).
     */
    fun extractSignatureFromPaperPixels(
        source: IntArray,
        width: Int,
        height: Int,
        autoTrim: Boolean = true
    ): PixelBuffer {
        require(width > 0 && height > 0) { "Kích thước ảnh chữ ký phải lớn hơn 0" }
        require(source.size == width * height) { "Kích thước mảng pixel chữ ký không khớp" }

        val bg = estimateBackgroundGrid(source, width, height)
        val invBgW = if (bg.gridW > 1) (bg.gridW - 1).toFloat() / max(1, width - 1) else 0f
        val invBgH = if (bg.gridH > 1) (bg.gridH - 1).toFloat() / max(1, height - 1) else 0f

        val alphas = IntArray(source.size)
        val outRgb = IntArray(source.size)
        val lowCut = 34f
        val highCut = 112f

        for (y in 0 until height) {
            val gy = y * invBgH
            val rowOffset = y * width
            for (x in 0 until width) {
                val gx = x * invBgW
                val bgR = sampleGridBilinear(bg.r, bg.gridW, bg.gridH, gx, gy).coerceAtLeast(45f)
                val bgG = sampleGridBilinear(bg.g, bg.gridW, bg.gridH, gx, gy).coerceAtLeast(45f)
                val bgB = sampleGridBilinear(bg.b, bg.gridW, bg.gridH, gx, gy).coerceAtLeast(45f)

                val px = source[rowOffset + x]
                val srcA = (px ushr 24) and 0xFF
                if (srcA < 16) {
                    alphas[rowOffset + x] = 0
                    continue
                }
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF

                val nr = (r * 255f / bgR).coerceIn(0f, 255f)
                val ng = (g * 255f / bgG).coerceIn(0f, 255f)
                val nb = (b * 255f / bgB).coerceIn(0f, 255f)

                val lumDarkness = 255f - (0.299f * nr + 0.587f * ng + 0.114f * nb)
                // Bắt nhạy cả bút bi xanh (hấp thụ mạnh kênh Đỏ) và bút đỏ (hấp thụ mạnh kênh Lam/Lục)
                val channelAbsorption = 255f - min(nr, min(ng, nb))
                val inkStrength = max(lumDarkness, channelAbsorption * 0.90f)

                if (inkStrength <= lowCut) {
                    alphas[rowOffset + x] = 0
                } else {
                    val alpha = if (inkStrength >= highCut) {
                        255
                    } else {
                        (((inkStrength - lowCut) / (highCut - lowCut)) * 255f)
                            .roundToInt()
                            .coerceIn(1, 255)
                    }
                    // Khử pha trộn màu trắng của nền giấy ở vùng rìa nét bút để không bị viền mờ trắng (halo)
                    val t = (alpha / 255f).coerceAtLeast(0.20f)
                    val pureR = (255f - ((255f - nr) / t) * 1.08f).roundToInt().coerceIn(0, 225)
                    val pureG = (255f - ((255f - ng) / t) * 1.08f).roundToInt().coerceIn(0, 225)
                    val pureB = (255f - ((255f - nb) / t) * 1.08f).roundToInt().coerceIn(0, 240)
                    alphas[rowOffset + x] = (alpha * srcA + 127) / 255
                    outRgb[rowOffset + x] = (pureR shl 16) or (pureG shl 8) or pureB
                }
            }
        }

        // Lọc bỏ hạt nhiễu 1px cô lập trên mặt giấy
        val cleaned = IntArray(source.size)
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        var strongInkPixels = 0

        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val idx = rowOffset + x
                val a = alphas[idx]
                if (a <= 0) continue

                var neighborCount = 0
                val y0 = max(0, y - 1)
                val y1 = min(height - 1, y + 1)
                val x0 = max(0, x - 1)
                val x1 = min(width - 1, x + 1)
                for (ny in y0..y1) {
                    val nRow = ny * width
                    for (nx in x0..x1) {
                        if (nx == x && ny == y) continue
                        if (alphas[nRow + nx] >= 36) neighborCount++
                    }
                }
                if (neighborCount == 0 && width >= 6 && height >= 6) {
                    continue
                }
                cleaned[idx] = (a shl 24) or outRgb[idx]
                if (a >= 48) {
                    strongInkPixels++
                    if (x < minX) minX = x
                    if (y < minY) minY = y
                    if (x > maxX) maxX = x
                    if (y > maxY) maxY = y
                }
            }
        }

        require(strongInkPixels > 0 && maxX >= minX && maxY >= minY) {
            "Không phát hiện nét chữ ký rõ ràng trên nền giấy. Hãy chụp chữ ký viết trên giấy trắng nơi đủ sáng."
        }

        if (!autoTrim) {
            return PixelBuffer(cleaned, width, height)
        }

        val pad = (min(width, height) * 0.03f).roundToInt().coerceIn(4, 24)
        val cropLeft = (minX - pad).coerceIn(0, width - 1)
        val cropTop = (minY - pad).coerceIn(0, height - 1)
        val cropRight = (maxX + 1 + pad).coerceIn(cropLeft + 1, width)
        val cropBottom = (maxY + 1 + pad).coerceIn(cropTop + 1, height)
        val cropW = cropRight - cropLeft
        val cropH = cropBottom - cropTop

        val trimmed = IntArray(cropW * cropH)
        for (cy in 0 until cropH) {
            val srcRow = (cropTop + cy) * width + cropLeft
            val dstRow = cy * cropW
            System.arraycopy(cleaned, srcRow, trimmed, dstRow, cropW)
        }
        return PixelBuffer(trimmed, cropW, cropH)
    }

    /**
     * Đọc file ảnh chụp chữ ký trên giấy, tách nền trong suốt và xuất ra mảng byte PNG lossless.
     */
    fun extractSignatureFromPaperFileToPngBytes(
        sourceFile: File,
        maxDimension: Int = 1600
    ): ByteArray {
        require(sourceFile.exists() && sourceFile.length() > 0L) {
            "Không tìm thấy tệp ảnh chữ ký để tách nền."
        }
        val decoded = decodeSampledBitmap(sourceFile, maxDimension = maxDimension.coerceIn(320, 2480))
        var outBitmap: Bitmap? = null
        return try {
            val w = decoded.width
            val h = decoded.height
            val pixels = IntArray(w * h)
            decoded.getPixels(pixels, 0, w, 0, 0, w, h)
            val extracted = extractSignatureFromPaperPixels(pixels, w, h, autoTrim = true)
            val bmp = Bitmap.createBitmap(extracted.width, extracted.height, Bitmap.Config.ARGB_8888)
            bmp.setPixels(extracted.pixels, 0, extracted.width, 0, 0, extracted.width, extracted.height)
            outBitmap = bmp
            val out = ByteArrayOutputStream()
            check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                "Không thể mã hóa chữ ký tách nền sang PNG."
            }
            out.toByteArray()
        } finally {
            outBitmap?.takeIf { !it.isRecycled }?.recycle()
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    fun extractSignatureFromPaperStreamToPngBytes(
        inputStreamProvider: () -> InputStream?,
        tempDir: File,
        maxDimension: Int = 1600
    ): ByteArray {
        tempDir.mkdirs()
        val tempIn = File.createTempFile("paper_sig_in_", ".jpg", tempDir)
        return try {
            inputStreamProvider()?.use { ins ->
                FileOutputStream(tempIn).use { outs ->
                    ins.copyTo(outs)
                    outs.flush()
                }
            } ?: error("Không thể đọc ảnh chữ ký đã chọn.")
            extractSignatureFromPaperFileToPngBytes(tempIn, maxDimension = maxDimension)
        } finally {
            if (tempIn.exists()) tempIn.delete()
        }
    }

    private fun stretchLevel(value: Float, blackPoint: Float, whitePoint: Float): Float {
        if (value <= blackPoint) return 0f
        if (value >= whitePoint) return 255f
        return ((value - blackPoint) * 255f / (whitePoint - blackPoint)).coerceIn(0f, 255f)
    }

    private fun luminance(argb: Int): Float {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return 0.299f * r + 0.587f * g + 0.114f * b
    }

    private data class BackgroundGrid(
        val r: FloatArray,
        val g: FloatArray,
        val b: FloatArray,
        val gridW: Int,
        val gridH: Int
    )

    private fun estimateBackgroundGrid(
        source: IntArray,
        width: Int,
        height: Int
    ): BackgroundGrid {
        val minDim = min(width, height)
        val cellSize = when {
            minDim <= 16 -> max(1, minDim / 2)
            else -> (minDim / 18).coerceIn(8, 96)
        }
        val gridW = max(1, (width + cellSize - 1) / cellSize)
        val gridH = max(1, (height + cellSize - 1) / cellSize)
        val rawR = FloatArray(gridW * gridH)
        val rawG = FloatArray(gridW * gridH)
        val rawB = FloatArray(gridW * gridH)

        val sampleLums = FloatArray(64)
        val samplePixels = IntArray(64)

        for (gy in 0 until gridH) {
            val yStart = gy * cellSize
            val yEnd = min(height, yStart + cellSize)
            val stepY = max(1, (yEnd - yStart) / 8)
            for (gx in 0 until gridW) {
                val xStart = gx * cellSize
                val xEnd = min(width, xStart + cellSize)
                val stepX = max(1, (xEnd - xStart) / 8)

                var count = 0
                var y = yStart
                while (y < yEnd && count < samplePixels.size) {
                    val rowOffset = y * width
                    var x = xStart
                    while (x < xEnd && count < samplePixels.size) {
                        val px = source[rowOffset + x]
                        samplePixels[count] = px
                        sampleLums[count] = luminance(px)
                        count++
                        x += stepX
                    }
                    y += stepY
                }

                val cellIdx = gy * gridW + gx
                if (count == 0) {
                    rawR[cellIdx] = 255f
                    rawG[cellIdx] = 255f
                    rawB[cellIdx] = 255f
                } else {
                    val targetLum = findPercentile(sampleLums, count, 0.85f)
                    var sumR = 0f
                    var sumG = 0f
                    var sumB = 0f
                    var picked = 0
                    for (i in 0 until count) {
                        if (sampleLums[i] >= targetLum) {
                            val px = samplePixels[i]
                            sumR += (px ushr 16) and 0xFF
                            sumG += (px ushr 8) and 0xFF
                            sumB += px and 0xFF
                            picked++
                        }
                    }
                    if (picked == 0) picked = 1
                    rawR[cellIdx] = sumR / picked
                    rawG[cellIdx] = sumG / picked
                    rawB[cellIdx] = sumB / picked
                }
            }
        }

        val smoothR = smoothGrid3x3(rawR, gridW, gridH)
        val smoothG = smoothGrid3x3(rawG, gridW, gridH)
        val smoothB = smoothGrid3x3(rawB, gridW, gridH)
        return BackgroundGrid(smoothR, smoothG, smoothB, gridW, gridH)
    }

    private fun findPercentile(values: FloatArray, count: Int, percentile: Float): Float {
        val copy = values.copyOf(count)
        copy.sort()
        val index = ((count - 1) * percentile).roundToInt().coerceIn(0, count - 1)
        return copy[index]
    }

    private fun smoothGrid3x3(grid: FloatArray, gridW: Int, gridH: Int): FloatArray {
        val out = FloatArray(grid.size)
        for (y in 0 until gridH) {
            for (x in 0 until gridW) {
                var sum = 0f
                var weight = 0f
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny !in 0 until gridH) continue
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx !in 0 until gridW) continue
                        val w = if (dx == 0 && dy == 0) 4f else if (dx == 0 || dy == 0) 2f else 1f
                        sum += grid[ny * gridW + nx] * w
                        weight += w
                    }
                }
                out[y * gridW + x] = if (weight > 0f) sum / weight else grid[y * gridW + x]
            }
        }
        return out
    }

    private fun sampleGridBilinear(
        grid: FloatArray,
        gridW: Int,
        gridH: Int,
        gx: Float,
        gy: Float
    ): Float {
        val x0 = gx.toInt().coerceIn(0, gridW - 1)
        val y0 = gy.toInt().coerceIn(0, gridH - 1)
        val x1 = min(gridW - 1, x0 + 1)
        val y1 = min(gridH - 1, y0 + 1)
        val fx = (gx - x0).coerceIn(0f, 1f)
        val fy = (gy - y0).coerceIn(0f, 1f)

        val v00 = grid[y0 * gridW + x0]
        val v10 = grid[y0 * gridW + x1]
        val v01 = grid[y1 * gridW + x0]
        val v11 = grid[y1 * gridW + x1]

        val top = v00 + (v10 - v00) * fx
        val bottom = v01 + (v11 - v01) * fx
        return top + (bottom - top) * fy
    }

    // --- Android Bitmap & File helpers ---

    /**
     * Chọn lũy thừa 2 lớn nhất sao cho kích thước sau subsampling vẫn >= [maxDimension]
     * (tránh tụt độ phân giải quá tay như ảnh 2800x3800 tụt về 700x950 khi maxDimension=2200).
     */
    fun calculateInSampleSize(srcW: Int, srcH: Int, maxDimension: Int): Int {
        if (srcW <= 0 || srcH <= 0 || maxDimension <= 0) return 1
        var sampleSize = 1
        while (max(srcW / (sampleSize * 2), srcH / (sampleSize * 2)) >= maxDimension) {
            sampleSize *= 2
        }
        return sampleSize
    }

    fun calculateScaledSize(srcW: Int, srcH: Int, maxDimension: Int): ImageSize {
        if (srcW <= 0 || srcH <= 0 || maxDimension <= 0) {
            return ImageSize(srcW.coerceAtLeast(1), srcH.coerceAtLeast(1))
        }
        val largest = max(srcW, srcH)
        if (largest <= maxDimension) return ImageSize(srcW, srcH)
        val ratio = maxDimension.toFloat() / largest.toFloat()
        return ImageSize(
            width = (srcW * ratio).roundToInt().coerceAtLeast(1),
            height = (srcH * ratio).roundToInt().coerceAtLeast(1)
        )
    }

    fun calculateRotatedBounds(width: Int, height: Int, angleDegrees: Float): ImageSize {
        val rad = abs(angleDegrees) * (PI / 180.0)
        val cosA = abs(cos(rad))
        val sinA = abs(sin(rad))
        val newW = (width * cosA + height * sinA).roundToInt().coerceAtLeast(width)
        val newH = (height * cosA + width * sinA).roundToInt().coerceAtLeast(height)
        return ImageSize(newW, newH)
    }

    private fun isHeifFile(file: File): Boolean {
        val ext = file.extension.lowercase()
        return ext == "heic" || ext == "heif"
    }

    fun readImageSize(file: File): ImageSize {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        if (options.outWidth > 0 && options.outHeight > 0) {
            val rotation = readExifRotation(file)
            return if (rotation == 90 || rotation == 270) {
                ImageSize(options.outHeight.coerceAtLeast(0), options.outWidth.coerceAtLeast(0))
            } else {
                ImageSize(options.outWidth.coerceAtLeast(0), options.outHeight.coerceAtLeast(0))
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && isHeifFile(file)) {
            return runCatching {
                var size = ImageSize(0, 0)
                val source = ImageDecoder.createSource(file)
                val bm = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    size = ImageSize(info.size.width, info.size.height)
                    decoder.setTargetSize(1, 1)
                }
                if (!bm.isRecycled) bm.recycle()
                size
            }.getOrDefault(ImageSize(0, 0))
        }
        return ImageSize(0, 0)
    }

    fun decodeSampledBitmap(file: File, maxDimension: Int = DEFAULT_MAX_DIMENSION): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight

        if ((srcW <= 0 || srcH <= 0) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && isHeifFile(file)) {
            return decodeWithImageDecoder(file, maxDimension)
        }
        require(srcW > 0 && srcH > 0) { "Không thể đọc kích thước ảnh: ${file.name}" }

        val sampleSize = calculateInSampleSize(srcW, srcH, maxDimension)
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val rawDecoded = BitmapFactory.decodeFile(file.absolutePath, decodeOptions)
            ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && isHeifFile(file)) {
                return decodeWithImageDecoder(file, maxDimension)
            } else {
                error("Không thể giải mã ảnh: ${file.name}")
            }

        val oriented = run {
            val exifRotation = readExifRotation(file)
            if (exifRotation == 0) {
                rawDecoded
            } else {
                val matrix = Matrix().apply { postRotate(exifRotation.toFloat()) }
                val rotated = Bitmap.createBitmap(rawDecoded, 0, 0, rawDecoded.width, rawDecoded.height, matrix, true)
                if (rotated !== rawDecoded) rawDecoded.recycle()
                rotated
            }
        }

        val targetSize = calculateScaledSize(oriented.width, oriented.height, maxDimension)
        return if (targetSize.width < oriented.width || targetSize.height < oriented.height) {
            val scaled = Bitmap.createScaledBitmap(oriented, targetSize.width, targetSize.height, true)
            if (scaled !== oriented) oriented.recycle()
            scaled
        } else {
            oriented
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeWithImageDecoder(file: File, maxDimension: Int): Bitmap {
        val source = ImageDecoder.createSource(file)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = true
            val target = calculateScaledSize(info.size.width, info.size.height, maxDimension)
            decoder.setTargetSize(target.width, target.height)
        }
    }

    fun applyFilter(bitmap: Bitmap, filter: PageFilter): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        if (filter == PageFilter.ORIGINAL) {
            return bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val filtered = applyFilterPixels(pixels, width, height, filter)
        return Bitmap.createBitmap(filtered, width, height, Bitmap.Config.ARGB_8888)
    }

    fun applyAdjustments(
        bitmap: Bitmap,
        adjustments: ImageAdjustments,
        isBlackAndWhiteMode: Boolean = false
    ): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val adj = adjustments.clamped()
        if (adj.isNeutral) {
            return bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val adjusted = applyAdjustmentsPixels(pixels, width, height, adj, isBlackAndWhiteMode)
        return Bitmap.createBitmap(adjusted, width, height, Bitmap.Config.ARGB_8888)
    }

    fun autoDeskewFileIfNeeded(
        file: File,
        jpegQuality: Int = 92,
        outputFile: File = file
    ): Float {
        if (!file.exists() || file.length() == 0L) return 0f
        val sampleBitmap = runCatching {
            decodeSampledBitmap(file, maxDimension = 900)
        }.getOrNull() ?: return 0f

        val angle = try {
            val sw = sampleBitmap.width
            val sh = sampleBitmap.height
            val pixels = IntArray(sw * sh)
            sampleBitmap.getPixels(pixels, 0, sw, 0, 0, sw, sh)
            estimateSkewAngleDegrees(pixels, sw, sh)
        } catch (_: Throwable) {
            0f
        } finally {
            if (!sampleBitmap.isRecycled) sampleBitmap.recycle()
        }
        if (angle == 0f) return 0f

        val srcBitmap = decodeSampledBitmap(file, maxDimension = SAFE_ORIGINAL_MAX_DIMENSION)
        var rotatedBitmap: Bitmap? = null
        return try {
            val width = srcBitmap.width
            val height = srcBitmap.height
            val expanded = calculateRotatedBounds(width, height, angle)
            val rotated = Bitmap.createBitmap(expanded.width, expanded.height, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(rotated)
            canvas.drawColor(Color.WHITE)
            val paint = android.graphics.Paint(
                android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG
            )
            val pivotMatrix = Matrix().apply {
                postTranslate((expanded.width - width) / 2f, (expanded.height - height) / 2f)
                postRotate(angle, expanded.width / 2f, expanded.height / 2f)
            }
            canvas.drawBitmap(srcBitmap, pivotMatrix, paint)
            rotatedBitmap = rotated
            writeBitmapAtomically(rotated, outputFile, jpegQuality)
            angle
        } catch (_: Throwable) {
            0f
        } finally {
            rotatedBitmap?.takeIf { !it.isRecycled }?.recycle()
            if (!srcBitmap.isRecycled) srcBitmap.recycle()
        }
    }

    fun renderFilteredPage(
        originalFile: File,
        outputFile: File,
        filter: PageFilter,
        jpegQuality: Int = 90,
        maxDimension: Int = DEFAULT_MAX_DIMENSION
    ): ImageSize {
        outputFile.parentFile?.mkdirs()
        if (filter == PageFilter.ORIGINAL && isSameFormat(originalFile, outputFile)) {
            val size = readImageSize(originalFile)
            copyAtomically(originalFile, outputFile)
            return size
        }

        val safeMaxDim = maxDimension.coerceIn(600, SAFE_ORIGINAL_MAX_DIMENSION)
        val srcBitmap = decodeSampledBitmap(originalFile, maxDimension = safeMaxDim)
        var filteredBitmap: Bitmap? = null
        return try {
            val target = if (filter == PageFilter.ORIGINAL) {
                srcBitmap
            } else {
                applyFilter(srcBitmap, filter).also { filteredBitmap = it }
            }
            writeBitmapAtomically(target, outputFile, jpegQuality)
            ImageSize(target.width, target.height)
        } finally {
            filteredBitmap?.takeIf { !it.isRecycled }?.recycle()
            if (!srcBitmap.isRecycled) srcBitmap.recycle()
        }
    }

    fun renderAdjustedPage(
        sourceFile: File,
        outputFile: File,
        adjustments: ImageAdjustments,
        isBlackAndWhiteMode: Boolean = false,
        jpegQuality: Int = 92,
        maxDimension: Int = DEFAULT_MAX_DIMENSION
    ): ImageSize {
        outputFile.parentFile?.mkdirs()
        val safeMaxDim = maxDimension.coerceIn(600, SAFE_ORIGINAL_MAX_DIMENSION)
        val srcBitmap = decodeSampledBitmap(sourceFile, maxDimension = safeMaxDim)
        var adjustedBitmap: Bitmap? = null
        return try {
            val target = if (adjustments.clamped().isNeutral) {
                srcBitmap
            } else {
                applyAdjustments(srcBitmap, adjustments, isBlackAndWhiteMode).also { adjustedBitmap = it }
            }
            writeBitmapAtomically(target, outputFile, jpegQuality)
            ImageSize(target.width, target.height)
        } finally {
            adjustedBitmap?.takeIf { !it.isRecycled }?.recycle()
            if (!srcBitmap.isRecycled) srcBitmap.recycle()
        }
    }

    fun rotateImageFile(
        sourceFile: File,
        destinationFile: File,
        clockwise: Boolean = true,
        jpegQuality: Int = 96
    ): ImageSize {
        // Giữ nguyên độ phân giải gốc (chỉ giới hạn nếu vượt SAFE_ORIGINAL_MAX_DIMENSION = 3600px)
        // và dùng JPEG Q=96 (hoặc PNG lossless nếu file đích là PNG) để hạn chế suy hao xoay lặp.
        val srcBitmap = decodeSampledBitmap(sourceFile, maxDimension = SAFE_ORIGINAL_MAX_DIMENSION)
        var rotatedBitmap: Bitmap? = null
        return try {
            val matrix = Matrix().apply { postRotate(if (clockwise) 90f else -90f) }
            val result = Bitmap.createBitmap(
                srcBitmap,
                0,
                0,
                srcBitmap.width,
                srcBitmap.height,
                matrix,
                true
            )
            if (result !== srcBitmap) rotatedBitmap = result
            writeBitmapAtomically(result, destinationFile, jpegQuality)
            ImageSize(result.width, result.height)
        } finally {
            rotatedBitmap?.takeIf { !it.isRecycled }?.recycle()
            if (!srcBitmap.isRecycled) srcBitmap.recycle()
        }
    }

    fun writeBitmapAtomically(bitmap: Bitmap, destinationFile: File, jpegQuality: Int = 92) {
        val parentDir = destinationFile.parentFile?.apply { mkdirs() }
        val tempFile = File.createTempFile("${destinationFile.name}.", ".tmp", parentDir)
        val isPng = destinationFile.extension.equals("png", ignoreCase = true)
        val format = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val quality = if (isPng) 100 else jpegQuality.coerceIn(50, 100)
        try {
            FileOutputStream(tempFile).use { out ->
                val ok = bitmap.compress(format, quality, out)
                check(ok) { "Không thể nén ảnh ra file ${destinationFile.name}" }
                out.flush()
                runCatching { out.fd.sync() }
            }
            replaceFileAtomically(tempFile, destinationFile)
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    private fun copyAtomically(src: File, dst: File) {
        val parentDir = dst.parentFile?.apply { mkdirs() }
        val temp = File.createTempFile("${dst.name}.", ".tmp", parentDir)
        try {
            src.inputStream().use { input ->
                FileOutputStream(temp).use { output ->
                    input.copyTo(output)
                    output.flush()
                    runCatching { output.fd.sync() }
                }
            }
            replaceFileAtomically(temp, dst)
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    /**
     * Thay thế nguyên tử kiểu POSIX: gọi thẳng `renameTo` không xóa `destinationFile` trước.
     * Chỉ fallback copy khi `renameTo` trả về `false` (ví dụ trên Windows JVM hoặc khác filesystem).
     */
    fun replaceFileAtomically(tempFile: File, destinationFile: File) {
        destinationFile.parentFile?.mkdirs()
        if (tempFile.renameTo(destinationFile)) return
        // Fallback an toàn cho hệ tệp không hỗ trợ overwrite bằng renameTo (Windows JVM / cross-volume).
        tempFile.inputStream().use { input ->
            FileOutputStream(destinationFile).use { output ->
                input.copyTo(output)
                output.flush()
                runCatching { output.fd.sync() }
            }
        }
        check(destinationFile.exists() && destinationFile.length() == tempFile.length()) {
            "Không thể lưu file nguyên tử tại ${destinationFile.absolutePath}"
        }
    }

    private fun isSameFormat(a: File, b: File): Boolean {
        return a.extension.lowercase() == b.extension.lowercase()
    }

    private fun readExifRotation(file: File): Int {
        return try {
            val exif = ExifInterface(file.absolutePath)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (_: Exception) {
            0
        }
    }
}
