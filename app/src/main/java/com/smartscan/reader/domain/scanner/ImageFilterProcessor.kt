package com.smartscan.reader.domain.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Bộ xử lý hậu kỳ ảnh tài liệu cục bộ:
 * - Phần lõi thuật toán thao tác thuần trên mảng IntArray ARGB để dễ unit test trên JVM.
 * - Các hàm làm việc với File/Bitmap xử lý EXIF, giới hạn bộ nhớ và ghi file an toàn.
 */
object ImageFilterProcessor {

    private const val DEFAULT_MAX_DIMENSION = 2200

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
            PageFilter.MAGIC_COLOR -> applyMagicColorPixels(source, width, height)
            PageFilter.GRAYSCALE -> applyGrayscalePixels(source, width, height)
            PageFilter.BW_DOCUMENT -> applyBlackAndWhitePixels(source, width, height)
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

    private fun applyBlackAndWhitePixels(
        source: IntArray,
        width: Int,
        height: Int
    ): IntArray {
        val bg = estimateBackgroundGrid(source, width, height)
        val invBgW = if (bg.gridW > 1) (bg.gridW - 1).toFloat() / max(1, width - 1) else 0f
        val invBgH = if (bg.gridH > 1) (bg.gridH - 1).toFloat() / max(1, height - 1) else 0f

        val normalizedLum = IntArray(source.size)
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
                normalizedLum[rowOffset + x] = (lum * 255f / bgLum).roundToInt().coerceIn(0, 255)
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
                rowSum += normalizedLum[srcOffset + x]
                integral[currOffset + x + 1] = integral[prevOffset + x + 1] + rowSum
            }
        }

        val radius = (min(width, height) / 32).coerceIn(3, 24)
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
                val lum = normalizedLum[rowOffset + x]

                val isBlack = lum < 64 || (lum < 210 && lum * count * 100L < sum * 86L)
                val value = if (isBlack) 0 else 255
                dst[rowOffset + x] = (a shl 24) or (value shl 16) or (value shl 8) or value
            }
        }
        return dst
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

                // Chọn nhóm pixel sáng nhất (top ~15%) để đại diện màu nền giấy, bỏ qua nét chữ.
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

        // Làm mượt 3x3 trên lưới nền để loại bỏ ranh giới ô.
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

    fun readImageSize(file: File): ImageSize {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        val rotation = readExifRotation(file)
        return if (rotation == 90 || rotation == 270) {
            ImageSize(options.outHeight.coerceAtLeast(0), options.outWidth.coerceAtLeast(0))
        } else {
            ImageSize(options.outWidth.coerceAtLeast(0), options.outHeight.coerceAtLeast(0))
        }
    }

    fun decodeSampledBitmap(file: File, maxDimension: Int = DEFAULT_MAX_DIMENSION): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        require(srcW > 0 && srcH > 0) { "Không thể đọc kích thước ảnh: ${file.name}" }

        var sampleSize = 1
        while (max(srcW / sampleSize, srcH / sampleSize) > maxDimension) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOptions)
            ?: error("Không thể giải mã ảnh: ${file.name}")

        val exifRotation = readExifRotation(file)
        if (exifRotation == 0) return decoded

        val matrix = Matrix().apply { postRotate(exifRotation.toFloat()) }
        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (rotated !== decoded) decoded.recycle()
        return rotated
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

    fun renderFilteredPage(
        originalFile: File,
        outputFile: File,
        filter: PageFilter,
        jpegQuality: Int = 90
    ): ImageSize {
        outputFile.parentFile?.mkdirs()
        if (filter == PageFilter.ORIGINAL && isSameFormat(originalFile, outputFile)) {
            val size = readImageSize(originalFile)
            copyAtomically(originalFile, outputFile)
            return size
        }

        val srcBitmap = decodeSampledBitmap(originalFile)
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

    fun rotateImageFile(
        sourceFile: File,
        destinationFile: File,
        clockwise: Boolean = true,
        jpegQuality: Int = 92
    ): ImageSize {
        val srcBitmap = decodeSampledBitmap(sourceFile)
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
        destinationFile.parentFile?.mkdirs()
        val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.tmp")
        val isPng = destinationFile.extension.equals("png", ignoreCase = true)
        val format = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val quality = if (isPng) 100 else jpegQuality.coerceIn(50, 100)
        try {
            FileOutputStream(tempFile).use { out ->
                val ok = bitmap.compress(format, quality, out)
                check(ok) { "Không thể nén ảnh ra file ${destinationFile.name}" }
                out.flush()
            }
            if (destinationFile.exists()) {
                destinationFile.delete()
            }
            check(tempFile.renameTo(destinationFile)) {
                "Không thể ghi đè file ${destinationFile.name}"
            }
        } catch (e: Throwable) {
            tempFile.delete()
            throw e
        }
    }

    private fun copyAtomically(src: File, dst: File) {
        dst.parentFile?.mkdirs()
        val temp = File(dst.parentFile, "${dst.name}.tmp")
        try {
            src.inputStream().use { input ->
                temp.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (dst.exists()) dst.delete()
            check(temp.renameTo(dst)) { "Không thể lưu file ${dst.name}" }
        } catch (e: Throwable) {
            temp.delete()
            throw e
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
