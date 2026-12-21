package com.smartscan.reader.domain.scanner

import android.graphics.Bitmap
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class ImageQualityLevel(val label: String) {
    SHARP("Sắc nét"),
    BORDERLINE("Tạm được"),
    BLURRY("Mờ / Kém nét")
}

enum class ImageQualityIssue(val labelVi: String) {
    BLURRY("Ảnh mờ hoặc rung tay"),
    TOO_DARK("Ảnh quá tối / thiếu sáng"),
    OVEREXPOSED("Ảnh bị chói lóa / cháy sáng"),
    LOW_RESOLUTION("Độ phân giải thấp (< 600 px)");

    companion object {
        fun parseSerialized(raw: String?): List<ImageQualityIssue> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw.split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .mapNotNull { code -> entries.firstOrNull { it.name == code } }
                .distinct()
        }

        fun serialize(issues: List<ImageQualityIssue>): String {
            return issues.distinct().joinToString(",") { it.name }
        }
    }
}

data class ImageQualityResult(
    val score: Int,
    val level: ImageQualityLevel,
    val issues: List<ImageQualityIssue>,
    val laplacianVariance: Double,
    val sobelEnergy: Double,
    val meanLuminance: Double,
    val originalShortEdgePx: Int
) {
    val serializedIssues: String
        get() = ImageQualityIssue.serialize(issues)

    val needsAttention: Boolean
        get() = level == ImageQualityLevel.BLURRY ||
            ImageQualityIssue.TOO_DARK in issues ||
            ImageQualityIssue.OVEREXPOSED in issues ||
            ImageQualityIssue.LOW_RESOLUTION in issues

    fun summaryVi(): String {
        if (issues.isEmpty()) {
            return when (level) {
                ImageQualityLevel.SHARP -> "Ảnh rõ nét ($score/100)"
                ImageQualityLevel.BORDERLINE -> "Độ nét trung bình ($score/100)"
                ImageQualityLevel.BLURRY -> "Ảnh hơi mờ ($score/100)"
            }
        }
        return issues.joinToString(" • ") { it.labelVi }
    }

    companion object {
        const val UNANALYZED_SCORE = -1
        const val MIN_RECOMMENDED_SHORT_EDGE_PX = 600

        fun fromPersisted(score: Int, rawIssues: String): ImageQualityResult? {
            if (score < 0) return null
            val clampedScore = score.coerceIn(0, 100)
            val parsedIssues = ImageQualityIssue.parseSerialized(rawIssues)
            val level = when {
                ImageQualityIssue.BLURRY in parsedIssues || clampedScore < 42 -> ImageQualityLevel.BLURRY
                clampedScore < 65 || parsedIssues.isNotEmpty() -> ImageQualityLevel.BORDERLINE
                else -> ImageQualityLevel.SHARP
            }
            return ImageQualityResult(
                score = clampedScore,
                level = level,
                issues = parsedIssues,
                laplacianVariance = 0.0,
                sobelEnergy = 0.0,
                meanLuminance = 0.0,
                originalShortEdgePx = 0
            )
        }
    }
}

interface PageQualityAnalyzer {
    fun analyzeFile(file: File): ImageQualityResult?
}

object DefaultPageQualityAnalyzer : PageQualityAnalyzer {
    override fun analyzeFile(file: File): ImageQualityResult? {
        return ImageQualityAnalyzer.analyzeFile(file)
    }
}

/**
 * Đánh giá độ sắc nét cục bộ 100% offline (< 30 ms/trang trên ảnh ~700px):
 * - Đo Laplacian Variance + Sobel trên top 25% ô có nhiều nét chữ nhất (tránh báo nhầm trang lề rộng/ít chữ).
 * - Kiểm tra độ sáng / chói lóa (TOO_DARK, OVEREXPOSED).
 * - Kiểm tra độ phân giải thấp (< 600 px cạnh ngắn).
 */
object ImageQualityAnalyzer {

    private const val SAMPLE_MAX_DIMENSION = 700
    private const val GRID_COLS = 6
    private const val GRID_ROWS = 8

    fun analyzeFile(file: File): ImageQualityResult? {
        if (!file.exists() || file.length() == 0L) return null
        return runCatching {
            val origSize = ImageFilterProcessor.readImageSize(file)
            val shortEdge = min(origSize.width, origSize.height)
            val bitmap: Bitmap = ImageFilterProcessor.decodeSampledBitmap(file, maxDimension = SAMPLE_MAX_DIMENSION)
            try {
                val w = bitmap.width
                val h = bitmap.height
                val pixels = IntArray(w * h)
                bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                analyzePixels(
                    pixels = pixels,
                    width = w,
                    height = h,
                    originalShortEdgePx = if (shortEdge > 0) shortEdge else min(w, h)
                )
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }.getOrNull()
    }

    fun analyzePixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        originalShortEdgePx: Int = min(width, height)
    ): ImageQualityResult {
        require(width > 0 && height > 0) { "Kích thước ảnh phải lớn hơn 0" }
        require(pixels.size == width * height) { "Kích thước mảng pixel không khớp" }

        val total = pixels.size
        val lum = IntArray(total)
        var lumSum = 0L
        var overexposedPixels = 0
        for (i in 0 until total) {
            val px = pixels[i]
            val l = (((px ushr 16) and 0xFF) * 77 +
                ((px ushr 8) and 0xFF) * 150 +
                (px and 0xFF) * 29) shr 8
            lum[i] = l
            lumSum += l
            if (l >= 248) overexposedPixels++
        }
        val meanLum = lumSum.toDouble() / total
        val overexposedRatio = overexposedPixels.toDouble() / total

        if (width < 3 || height < 3) {
            val issues = buildList {
                if (originalShortEdgePx < ImageQualityResult.MIN_RECOMMENDED_SHORT_EDGE_PX) {
                    add(ImageQualityIssue.LOW_RESOLUTION)
                }
                if (meanLum < 78.0) add(ImageQualityIssue.TOO_DARK)
            }
            return ImageQualityResult(
                score = 0,
                level = ImageQualityLevel.BLURRY,
                issues = issues,
                laplacianVariance = 0.0,
                sobelEnergy = 0.0,
                meanLuminance = meanLum,
                originalShortEdgePx = originalShortEdgePx
            )
        }

        val cols = if (width >= 36) GRID_COLS else 1
        val rows = if (height >= 36) GRID_ROWS else 1
        val tileW = max(1, (width - 2 + cols - 1) / cols)
        val tileH = max(1, (height - 2 + rows - 1) / rows)
        val tileCount = cols * rows

        val tileLapSum = DoubleArray(tileCount)
        val tileLapSqSum = DoubleArray(tileCount)
        val tileSobelSum = DoubleArray(tileCount)
        val tileSamples = IntArray(tileCount)

        for (y in 1 until height - 1) {
            val rowOff = y * width
            val ty = min(rows - 1, (y - 1) / tileH)
            for (x in 1 until width - 1) {
                val tx = min(cols - 1, (x - 1) / tileW)
                val tIdx = ty * cols + tx

                val idx = rowOff + x
                val c = lum[idx]
                val l = lum[idx - 1]
                val r = lum[idx + 1]
                val u = lum[idx - width]
                val d = lum[idx + width]

                val lap = (4 * c - l - r - u - d).toDouble()
                tileLapSum[tIdx] += lap
                tileLapSqSum[tIdx] += lap * lap

                val tl = lum[idx - width - 1]
                val tr = lum[idx - width + 1]
                val bl = lum[idx + width - 1]
                val br = lum[idx + width + 1]
                val gx = (tr + 2 * r + br) - (tl + 2 * l + bl)
                val gy = (bl + 2 * d + br) - (tl + 2 * u + tr)
                tileSobelSum[tIdx] += (abs(gx) + abs(gy)).toDouble()
                tileSamples[tIdx]++
            }
        }

        class TileStats(val lapVar: Double, val sobelMean: Double)

        val validTiles = ArrayList<TileStats>(tileCount)
        for (i in 0 until tileCount) {
            val n = tileSamples[i]
            if (n <= 0) continue
            val meanLap = tileLapSum[i] / n
            val lapVar = max(0.0, (tileLapSqSum[i] / n) - (meanLap * meanLap))
            val sobelMean = tileSobelSum[i] / n
            validTiles.add(TileStats(lapVar = lapVar, sobelMean = sobelMean))
        }

        // Lấy top 25% ô có mật độ cạnh chữ cao nhất để không bị đánh tụt điểm bởi lề trắng/khoảng trống.
        validTiles.sortByDescending { it.sobelMean }
        val topCount = max(1, (validTiles.size * 0.25).roundToInt()).coerceAtMost(validTiles.size)
        var topLapVar = 0.0
        var topSobelMean = 0.0
        for (i in 0 until topCount) {
            topLapVar += validTiles[i].lapVar
            topSobelMean += validTiles[i].sobelMean
        }
        topLapVar /= topCount
        topSobelMean /= topCount

        val issues = mutableListOf<ImageQualityIssue>()
        val isTooDark = meanLum < 78.0
        val isOverexposed = (overexposedRatio > 0.96 && topSobelMean < 24.0) ||
            (meanLum > 246.0 && topSobelMean < 28.0) ||
            (overexposedRatio > 0.55 && meanLum > 238.0 && topSobelMean < 42.0)
        val isLowRes = originalShortEdgePx < ImageQualityResult.MIN_RECOMMENDED_SHORT_EDGE_PX

        // Chấm điểm 0..100 từ năng lượng biên chữ (Laplacian Variance & Sobel) + độ sáng + độ phân giải.
        val lapScore = (topLapVar / 280.0).coerceIn(0.0, 1.0) * 58.0
        val sobelScore = (topSobelMean / 70.0).coerceIn(0.0, 1.0) * 27.0
        val exposureScore = when {
            isTooDark -> (meanLum / 78.0).coerceIn(0.0, 1.0) * 6.0
            isOverexposed -> 3.0
            meanLum < 105.0 -> 10.0
            else -> 15.0
        }

        var score = (lapScore + sobelScore + exposureScore).roundToInt()
        if (isLowRes) {
            issues += ImageQualityIssue.LOW_RESOLUTION
            score -= 22
        }
        if (isTooDark) {
            issues += ImageQualityIssue.TOO_DARK
            score -= 18
        }
        if (isOverexposed) {
            issues += ImageQualityIssue.OVEREXPOSED
            score -= 18
        }

        val isSharpnessBlurry = topLapVar < 110.0 || (topLapVar < 180.0 && topSobelMean < 26.0)
        if (isSharpnessBlurry && !isOverexposed) {
            issues.add(0, ImageQualityIssue.BLURRY)
        }

        val clampedScore = score.coerceIn(0, 100)
        val level = when {
            ImageQualityIssue.BLURRY in issues || clampedScore < 42 -> ImageQualityLevel.BLURRY
            clampedScore < 65 || issues.isNotEmpty() -> ImageQualityLevel.BORDERLINE
            else -> ImageQualityLevel.SHARP
        }

        return ImageQualityResult(
            score = clampedScore,
            level = level,
            issues = issues.distinct(),
            laplacianVariance = topLapVar,
            sobelEnergy = topSobelMean,
            meanLuminance = meanLum,
            originalShortEdgePx = originalShortEdgePx
        )
    }
}
