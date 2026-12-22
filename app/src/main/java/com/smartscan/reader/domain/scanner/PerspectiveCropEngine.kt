package com.smartscan.reader.domain.scanner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Tọa độ chuẩn hóa `[0f..1f]` trong hệ tọa độ ảnh (gốc trên-trái, X sang phải, Y hướng xuống).
 */
data class NormalizedPoint(
    val x: Float,
    val y: Float
) {
    fun clamped(): NormalizedPoint = NormalizedPoint(
        x = x.coerceIn(0f, 1f),
        y = y.coerceIn(0f, 1f)
    )

    fun distanceTo(other: NormalizedPoint): Float = hypot(x - other.x, y - other.y)
}

/**
 * Tứ giác 4 góc tài liệu chuẩn hóa theo thứ tự chiều kim đồng hồ:
 * [topLeft] -> [topRight] -> [bottomRight] -> [bottomLeft].
 */
data class NormalizedQuad(
    val topLeft: NormalizedPoint,
    val topRight: NormalizedPoint,
    val bottomRight: NormalizedPoint,
    val bottomLeft: NormalizedPoint
) {
    val points: List<NormalizedPoint>
        get() = listOf(topLeft, topRight, bottomRight, bottomLeft)

    fun clamped(): NormalizedQuad = NormalizedQuad(
        topLeft = topLeft.clamped(),
        topRight = topRight.clamped(),
        bottomRight = bottomRight.clamped(),
        bottomLeft = bottomLeft.clamped()
    )

    fun isFullImage(epsilon: Float = 0.002f): Boolean {
        return abs(topLeft.x) <= epsilon && abs(topLeft.y) <= epsilon &&
            abs(topRight.x - 1f) <= epsilon && abs(topRight.y) <= epsilon &&
            abs(bottomRight.x - 1f) <= epsilon && abs(bottomRight.y - 1f) <= epsilon &&
            abs(bottomLeft.x) <= epsilon && abs(bottomLeft.y - 1f) <= epsilon
    }

    /**
     * Trả về trung điểm của cạnh `edgeIndex`:
     * 0 = Trên (TL-TR), 1 = Phải (TR-BR), 2 = Dưới (BR-BL), 3 = Trái (BL-TL).
     */
    fun edgeMidpoint(edgeIndex: Int): NormalizedPoint {
        val (a, b) = edgeEndpoints(edgeIndex)
        return NormalizedPoint((a.x + b.x) * 0.5f, (a.y + b.y) * 0.5f)
    }

    fun edgeEndpoints(edgeIndex: Int): Pair<NormalizedPoint, NormalizedPoint> = when (edgeIndex) {
        0 -> topLeft to topRight
        1 -> topRight to bottomRight
        2 -> bottomRight to bottomLeft
        3 -> bottomLeft to topLeft
        else -> error("Chỉ số cạnh không hợp lệ: $edgeIndex")
    }

    /**
     * Xoay tứ giác 90° theo cùng chiều (hoặc ngược chiều) kim đồng hồ cùng với ảnh,
     * đồng thời giữ đúng chuẩn thứ tự `[topLeft, topRight, bottomRight, bottomLeft]`.
     */
    fun rotated90(clockwise: Boolean = true): NormalizedQuad {
        val mapped = points.map { p ->
            if (clockwise) {
                NormalizedPoint(1f - p.y, p.x).clamped()
            } else {
                NormalizedPoint(p.y, 1f - p.x).clamped()
            }
        }
        return PerspectiveCropEngine.orderCornersClockwise(mapped)
    }

    companion object {
        val FULL = NormalizedQuad(
            topLeft = NormalizedPoint(0f, 0f),
            topRight = NormalizedPoint(1f, 0f),
            bottomRight = NormalizedPoint(1f, 1f),
            bottomLeft = NormalizedPoint(0f, 1f)
        )

        /** Khung mặc định an toàn khi ảnh đã sạch biên sẵn, tránh cắt mất nội dung. */
        val SAFE_DEFAULT = NormalizedQuad(
            topLeft = NormalizedPoint(0.06f, 0.06f),
            topRight = NormalizedPoint(0.94f, 0.06f),
            bottomRight = NormalizedPoint(0.94f, 0.94f),
            bottomLeft = NormalizedPoint(0.06f, 0.94f)
        )
    }
}

/**
 * Lõi hình học cắt 4 góc phối cảnh thuần Kotlin + `android.graphics.Matrix.setPolyToPoly` (0 thư viện native).
 * - Các hàm hình học & tự dò góc hoạt động trên kiểu dữ liệu chuẩn / `IntArray` để dễ unit test trên JVM.
 * - Hàm `warpPerspectiveBitmap` nắn thẳng phối cảnh sắc nét và ghi file nguyên tử.
 */
object PerspectiveCropEngine {
    const val AUTO_DETECT_SAMPLE_MAX_DIM = 320
    const val MIN_QUAD_AREA = 0.01f
    const val MIN_EDGE_LENGTH = 0.05f
    private const val CROSS_EPSILON = 1e-5f

    /**
     * Chuẩn hóa 4 đỉnh bất kỳ theo thứ tự chiều kim đồng hồ bắt đầu từ góc trên-trái (`topLeft`),
     * loại bỏ tình trạng cạnh tự cắt nhau.
     */
    fun orderCornersClockwise(points: List<NormalizedPoint>): NormalizedQuad {
        require(points.size == 4) { "Cần đúng 4 đỉnh để tạo tứ giác (nhận được ${points.size})" }
        val clamped = points.map { it.clamped() }

        val cx = clamped.sumOf { it.x.toDouble() }.toFloat() / 4f
        val cy = clamped.sumOf { it.y.toDouble() }.toFloat() / 4f

        // Trong hệ tọa độ màn hình (X sang phải, Y hướng xuống), atan2(y - cy, x - cx) tăng dần theo chiều kim đồng hồ.
        val cwSorted = clamped.sortedBy { p ->
            atan2((p.y - cy).toDouble(), (p.x - cx).toDouble())
        }

        // Xoay vòng danh sách sao cho đỉnh đầu tiên là góc trên-trái (min x + y, ưu tiên y nhỏ hơn rồi x nhỏ hơn).
        var topLeftIdx = 0
        var bestScore = Float.POSITIVE_INFINITY
        for (i in cwSorted.indices) {
            val p = cwSorted[i]
            val score = p.x + p.y
            val bestP = cwSorted[topLeftIdx]
            if (score < bestScore - 1e-5f ||
                (abs(score - bestScore) <= 1e-5f && (p.y < bestP.y || (p.y == bestP.y && p.x < bestP.x)))
            ) {
                bestScore = score
                topLeftIdx = i
            }
        }

        return NormalizedQuad(
            topLeft = cwSorted[topLeftIdx],
            topRight = cwSorted[(topLeftIdx + 1) % 4],
            bottomRight = cwSorted[(topLeftIdx + 2) % 4],
            bottomLeft = cwSorted[(topLeftIdx + 3) % 4]
        )
    }

    /**
     * Kiểm tra tứ giác có lồi thực sự (không lõm, không tự cắt, đúng chiều kim đồng hồ trong hệ ảnh Y-down)
     * và đạt diện tích / độ dài cạnh tối thiểu.
     */
    fun isConvex(
        quad: NormalizedQuad,
        minArea: Float = MIN_QUAD_AREA,
        minEdgeLength: Float = MIN_EDGE_LENGTH
    ): Boolean {
        val pts = quad.points
        if (pts.any { !it.x.isFinite() || !it.y.isFinite() }) return false
        if (pts.any { it.x < -1e-4f || it.x > 1.0001f || it.y < -1e-4f || it.y > 1.0001f }) return false

        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            if (a.distanceTo(b) < minEdgeLength) return false
            val cross = crossProduct(a, b, c)
            // Theo chiều kim đồng hồ trong hệ Y hướng xuống, tích có hướng phải dương tại mọi đỉnh.
            if (cross <= CROSS_EPSILON) return false
        }

        return polygonArea(quad) >= minArea
    }

    /**
     * Tính diện tích đa giác chuẩn hóa (theo công thức Shoelace, nằm trong `[0f..1f]`).
     */
    fun polygonArea(quad: NormalizedQuad): Float {
        val pts = quad.points
        var sum = 0.0
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            sum += a.x.toDouble() * b.y.toDouble() - b.x.toDouble() * a.y.toDouble()
        }
        return (abs(sum) * 0.5).toFloat()
    }

    /**
     * Di chuyển an toàn 1 góc (`0=TL, 1=TR, 2=BR, 3=BL`) tới [target], tự trượt dọc biên lồi
     * để tuyệt đối không tạo tứ giác lõm hay chồng chéo cạnh.
     */
    fun tryMoveCorner(
        quad: NormalizedQuad,
        cornerIndex: Int,
        target: NormalizedPoint
    ): NormalizedQuad {
        require(cornerIndex in 0..3) { "Chỉ số góc phải từ 0 đến 3" }
        val clampedTarget = target.clamped()
        val direct = replaceCorner(quad, cornerIndex, clampedTarget)
        if (isConvex(direct)) return direct

        // Nội suy nhị phân dọc đoạn nối từ vị trí cũ tới vị trí kéo để góc trượt mượt sát biên hợp lệ.
        val oldPoint = quad.points[cornerIndex]
        var lo = 0f
        var hi = 1f
        var best = quad
        repeat(6) {
            val mid = (lo + hi) * 0.5f
            val candidatePt = NormalizedPoint(
                x = oldPoint.x + (clampedTarget.x - oldPoint.x) * mid,
                y = oldPoint.y + (clampedTarget.y - oldPoint.y) * mid
            ).clamped()
            val candidate = replaceCorner(quad, cornerIndex, candidatePt)
            if (isConvex(candidate)) {
                best = candidate
                lo = mid
            } else {
                hi = mid
            }
        }
        return best
    }

    /**
     * Di chuyển song song 1 cạnh (`0=Trên, 1=Phải, 2=Dưới, 3=Trái`) theo độ lệch `(deltaX, deltaY)`
     * với kiểm soát lồi tự động.
     */
    fun tryMoveEdge(
        quad: NormalizedQuad,
        edgeIndex: Int,
        deltaX: Float,
        deltaY: Float
    ): NormalizedQuad {
        require(edgeIndex in 0..3) { "Chỉ số cạnh phải từ 0 đến 3" }
        val (iA, iB) = when (edgeIndex) {
            0 -> 0 to 1
            1 -> 1 to 2
            2 -> 2 to 3
            else -> 3 to 0
        }
        val pts = quad.points
        val pA = pts[iA]
        val pB = pts[iB]

        fun buildMoved(scale: Float): NormalizedQuad {
            val movedA = NormalizedPoint(pA.x + deltaX * scale, pA.y + deltaY * scale).clamped()
            val movedB = NormalizedPoint(pB.x + deltaX * scale, pB.y + deltaY * scale).clamped()
            val next = pts.toMutableList()
            next[iA] = movedA
            next[iB] = movedB
            return NormalizedQuad(next[0], next[1], next[2], next[3])
        }

        val direct = buildMoved(1f)
        if (isConvex(direct)) return direct

        var lo = 0f
        var hi = 1f
        var best = quad
        repeat(6) {
            val mid = (lo + hi) * 0.5f
            val candidate = buildMoved(mid)
            if (isConvex(candidate)) {
                best = candidate
                lo = mid
            } else {
                hi = mid
            }
        }
        return best
    }

    /**
     * Quy đổi tọa độ chuẩn hóa trên ảnh đã xoay `rotationQuarterTurns * 90°` CW
     * về tọa độ chuẩn hóa tương ứng trên ảnh gốc chưa xoay (để nắn thẳng 1 lượt duy nhất không giảm nét).
     */
    fun mapRotatedPointToSource(
        point: NormalizedPoint,
        rotationQuarterTurns: Int
    ): NormalizedPoint {
        val turns = ((rotationQuarterTurns % 4) + 4) % 4
        val p = point.clamped()
        return when (turns) {
            0 -> p
            1 -> NormalizedPoint(p.y, 1f - p.x).clamped()
            2 -> NormalizedPoint(1f - p.x, 1f - p.y).clamped()
            else -> NormalizedPoint(1f - p.y, p.x).clamped()
        }
    }

    /**
     * Tính kích thước hình chữ nhật đích chuẩn từ độ dài 4 cạnh (trên, dưới, trái, phải) của tứ giác
     * để tránh kéo dãn méo chữ, bảo toàn tỷ lệ hình học và giới hạn trong [maxDimension].
     */
    fun estimateOutputDimensions(
        quad: NormalizedQuad,
        srcW: Int,
        srcH: Int,
        maxDimension: Int = ImageFilterProcessor.DEFAULT_MAX_DIMENSION
    ): ImageSize {
        require(srcW > 0 && srcH > 0) { "Kích thước ảnh nguồn không hợp lệ: ${srcW}x$srcH" }
        val ordered = orderCornersClockwise(quad.points)

        val tlX = ordered.topLeft.x * srcW
        val tlY = ordered.topLeft.y * srcH
        val trX = ordered.topRight.x * srcW
        val trY = ordered.topRight.y * srcH
        val brX = ordered.bottomRight.x * srcW
        val brY = ordered.bottomRight.y * srcH
        val blX = ordered.bottomLeft.x * srcW
        val blY = ordered.bottomLeft.y * srcH

        val topWidth = hypot(trX - tlX, trY - tlY)
        val bottomWidth = hypot(brX - blX, brY - blY)
        val leftHeight = hypot(blX - tlX, blY - tlY)
        val rightHeight = hypot(brX - trX, brY - trY)

        val rawW = max(topWidth, bottomWidth).coerceAtLeast(1f)
        val rawH = max(leftHeight, rightHeight).coerceAtLeast(1f)

        val safeMax = maxDimension.coerceAtLeast(1)
        val largest = max(rawW, rawH)
        return if (largest > safeMax) {
            val scale = safeMax.toFloat() / largest
            ImageSize(
                width = (rawW * scale).roundToInt().coerceAtLeast(1),
                height = (rawH * scale).roundToInt().coerceAtLeast(1)
            )
        } else {
            ImageSize(
                width = rawW.roundToInt().coerceAtLeast(1),
                height = rawH.roundToInt().coerceAtLeast(1)
            )
        }
    }

    /**
     * Bộ ước lượng 4 góc tài liệu nhẹ thuần Kotlin trên ảnh lấy mẫu ~320 px:
     * - Kiểm tra nhanh ảnh đã sạch biên sẵn (nền giấy trắng phủ đều viền) -> fallback an toàn `0.06f..0.94f`.
     * - Tách nền/giấy bằng tương phản biên-tâm + BFS tách thành phần lớn nhất tìm 4 góc tứ giác chính xác.
     * - Nếu tương phản nền yếu, dự phòng bằng quét tia Sobel gradient 4 biên.
     * - Mọi kết quả đều qua kiểm tra lồi, diện tích và độ dài cạnh; nếu không đủ tin cậy -> fallback `0.06f..0.94f`.
     */
    fun autoDetectDocumentQuad(
        pixels: IntArray,
        width: Int,
        height: Int
    ): NormalizedQuad {
        if (width < 24 || height < 24 || pixels.size != width * height) {
            return NormalizedQuad.SAFE_DEFAULT
        }

        // Lấy mẫu gọn về <= 320 px để chạy cực nhanh (< 10 ms) và ổn định trước nhiễu hạt.
        val sampleStep = max(1, max(width, height) / AUTO_DETECT_SAMPLE_MAX_DIM)
        val sw = max(24, width / sampleStep)
        val sh = max(24, height / sampleStep)
        val count = sw * sh
        val lum = IntArray(count)
        for (sy in 0 until sh) {
            val y = min(height - 1, sy * sampleStep)
            val rowOff = y * width
            val dstOff = sy * sw
            for (sx in 0 until sw) {
                val x = min(width - 1, sx * sampleStep)
                val px = pixels[rowOff + x]
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                lum[dstOff + sx] = (r * 77 + g * 150 + b * 29) shr 8
            }
        }

        // Đánh giá viền ngoài (ring ~3%) so với vùng trung tâm (40%x40%).
        val ring = max(2, min(sw, sh) / 30)
        val borderSamples = IntArray(count)
        var borderCount = 0
        var borderSum = 0L
        var borderBrightCount = 0
        for (y in 0 until sh) {
            val row = y * sw
            val isVertBorder = y < ring || y >= sh - ring
            for (x in 0 until sw) {
                if (isVertBorder || x < ring || x >= sw - ring) {
                    val v = lum[row + x]
                    borderSamples[borderCount++] = v
                    borderSum += v
                    if (v >= 210) borderBrightCount++
                }
            }
        }
        if (borderCount == 0) return NormalizedQuad.SAFE_DEFAULT

        val cx0 = (sw * 0.30f).toInt().coerceIn(0, sw - 1)
        val cx1 = (sw * 0.70f).toInt().coerceIn(cx0 + 1, sw)
        val cy0 = (sh * 0.30f).toInt().coerceIn(0, sh - 1)
        val cy1 = (sh * 0.70f).toInt().coerceIn(cy0 + 1, sh)
        val centerSamples = IntArray((cx1 - cx0) * (cy1 - cy0))
        var centerCount = 0
        var centerSum = 0L
        for (y in cy0 until cy1) {
            val row = y * sw
            for (x in cx0 until cx1) {
                val v = lum[row + x]
                centerSamples[centerCount++] = v
                centerSum += v
            }
        }
        if (centerCount == 0) return NormalizedQuad.SAFE_DEFAULT

        val borderMean = borderSum.toFloat() / borderCount.toFloat()
        val borderBrightRatio = borderBrightCount.toFloat() / borderCount.toFloat()
        val centerMean = centerSum.toFloat() / centerCount.toFloat()

        // Ảnh đã sạch biên giấy trắng sẵn -> trả fallback an toàn 0.06..0.94 để không cắt nhầm nội dung.
        if (borderMean >= 205f && borderBrightRatio >= 0.72f && abs(centerMean - borderMean) < 35f) {
            return NormalizedQuad.SAFE_DEFAULT
        }

        // Làm mượt nhẹ 3x3 khử nhiễu hạt bàn/vân gỗ.
        val smooth = boxBlur3x3(lum, sw, sh)

        val bgLum = percentileInt(borderSamples, borderCount, 0.35f)
        val fgLum = percentileInt(centerSamples, centerCount, 0.75f)
        val contrastDelta = fgLum - bgLum

        // Nhánh 1: Giấy sáng trên nền tối/tương phản (phổ biến nhất khi chụp bàn, ảnh Zalo/Thư viện).
        if (contrastDelta >= 28f) {
            val threshold = (bgLum + contrastDelta * 0.45f).roundToInt().coerceIn(20, 240)
            val detected = detectBrightDocumentComponent(smooth, sw, sh, threshold)
            if (detected != null && isConfidentDocumentQuad(detected)) {
                return detected
            }
        }

        // Nhánh 2: Quét biên Sobel gradient 4 phía cho trường hợp nền sáng / tương phản viền trung bình.
        val sobelQuad = detectQuadBySobelScan(smooth, sw, sh)
        if (sobelQuad != null && isConfidentDocumentQuad(sobelQuad)) {
            return sobelQuad
        }

        return NormalizedQuad.SAFE_DEFAULT
    }

    /**
     * Tự động đọc ảnh lấy mẫu 320 px từ file và ước lượng 4 góc khởi tạo.
     */
    fun autoDetectDocumentQuadFromFile(file: File): NormalizedQuad {
        if (!file.exists() || file.length() == 0L) return NormalizedQuad.SAFE_DEFAULT
        return runCatching {
            val bitmap = ImageFilterProcessor.decodeSampledBitmap(
                file = file,
                maxDimension = AUTO_DETECT_SAMPLE_MAX_DIM
            )
            try {
                val w = bitmap.width
                val h = bitmap.height
                val pixels = IntArray(w * h)
                bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                autoDetectDocumentQuad(pixels, w, h)
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }.getOrDefault(NormalizedQuad.SAFE_DEFAULT)
    }

    /**
     * Nắn thẳng 4 góc phối cảnh bằng `android.graphics.Matrix.setPolyToPoly` + `Canvas`,
     * hỗ trợ xoay kèm bội số 90° trong 1 lần nội suy duy nhất, và ghi nguyên tử ra [outputFile].
     */
    fun warpPerspectiveBitmap(
        sourceFile: File,
        quad: NormalizedQuad,
        outputFile: File,
        maxDimension: Int = ImageFilterProcessor.DEFAULT_MAX_DIMENSION,
        rotationQuarterTurns: Int = 0,
        jpegQuality: Int = 95
    ): ImageSize {
        require(sourceFile.exists() && sourceFile.length() > 0L) {
            "Không tìm thấy tệp ảnh nguồn để cắt góc: ${sourceFile.name}"
        }
        val orderedQuad = orderCornersClockwise(quad.points)
        require(isConvex(orderedQuad)) {
            "Khung 4 góc không hợp lệ (bị lõm hoặc chồng chéo cạnh)."
        }

        val turns = ((rotationQuarterTurns % 4) + 4) % 4
        val srcBitmap = ImageFilterProcessor.decodeSampledBitmap(
            file = sourceFile,
            maxDimension = ImageFilterProcessor.SAFE_ORIGINAL_MAX_DIMENSION
        )
        var outBitmap: Bitmap? = null
        return try {
            val srcW = srcBitmap.width
            val srcH = srcBitmap.height
            val effW = if (turns % 2 == 1) srcH else srcW
            val effH = if (turns % 2 == 1) srcW else srcH

            val outSize = estimateOutputDimensions(
                quad = orderedQuad,
                srcW = effW,
                srcH = effH,
                maxDimension = maxDimension.coerceIn(600, ImageFilterProcessor.SAFE_ORIGINAL_MAX_DIMENSION)
            )

            // Quy đổi 4 góc từ hệ tọa độ sau xoay về trực tiếp ảnh nguồn gốc -> 1 lần warp duy nhất, không suy hao kép.
            val srcTl = mapRotatedPointToSource(orderedQuad.topLeft, turns)
            val srcTr = mapRotatedPointToSource(orderedQuad.topRight, turns)
            val srcBr = mapRotatedPointToSource(orderedQuad.bottomRight, turns)
            val srcBl = mapRotatedPointToSource(orderedQuad.bottomLeft, turns)

            val srcPoly = floatArrayOf(
                srcTl.x * srcW, srcTl.y * srcH,
                srcTr.x * srcW, srcTr.y * srcH,
                srcBr.x * srcW, srcBr.y * srcH,
                srcBl.x * srcW, srcBl.y * srcH
            )
            val dstPoly = floatArrayOf(
                0f, 0f,
                outSize.width.toFloat(), 0f,
                outSize.width.toFloat(), outSize.height.toFloat(),
                0f, outSize.height.toFloat()
            )

            val matrix = Matrix()
            val mapped = matrix.setPolyToPoly(srcPoly, 0, dstPoly, 0, 4)
            check(mapped) { "Không thể tính ma trận biến đổi phối cảnh cho khung 4 góc đã chọn." }

            val target = Bitmap.createBitmap(outSize.width, outSize.height, Bitmap.Config.ARGB_8888)
            outBitmap = target
            val canvas = Canvas(target)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(srcBitmap, matrix, paint)

            ImageFilterProcessor.writeBitmapAtomically(
                bitmap = target,
                destinationFile = outputFile,
                jpegQuality = jpegQuality
            )
            outSize
        } finally {
            outBitmap?.takeIf { !it.isRecycled }?.recycle()
            if (!srcBitmap.isRecycled) srcBitmap.recycle()
        }
    }

    private fun isConfidentDocumentQuad(quad: NormalizedQuad): Boolean {
        if (!isConvex(quad, minArea = 0.18f, minEdgeLength = 0.22f)) return false
        val area = polygonArea(quad)
        // Nếu gần như phủ kín toàn khung (> 96%), dùng khung mặc định an toàn để không cắt lệch mép giấy.
        return area in 0.18f..0.96f
    }

    private fun detectBrightDocumentComponent(
        smooth: IntArray,
        w: Int,
        h: Int,
        threshold: Int
    ): NormalizedQuad? {
        val count = w * h
        val isBg = BooleanArray(count)
        val queue = IntArray(count)
        var head = 0
        var tail = 0

        fun enqueueIfDarkBorder(x: Int, y: Int) {
            val idx = y * w + x
            if (!isBg[idx] && smooth[idx] < threshold) {
                isBg[idx] = true
                queue[tail++] = idx
            }
        }

        for (x in 0 until w) {
            enqueueIfDarkBorder(x, 0)
            enqueueIfDarkBorder(x, h - 1)
        }
        for (y in 1 until h - 1) {
            enqueueIfDarkBorder(0, y)
            enqueueIfDarkBorder(w - 1, y)
        }

        while (head < tail) {
            val curr = queue[head++]
            val cx = curr % w
            val cy = curr / w
            if (cx > 0) {
                val n = curr - 1
                if (!isBg[n] && smooth[n] < threshold) {
                    isBg[n] = true
                    queue[tail++] = n
                }
            }
            if (cx < w - 1) {
                val n = curr + 1
                if (!isBg[n] && smooth[n] < threshold) {
                    isBg[n] = true
                    queue[tail++] = n
                }
            }
            if (cy > 0) {
                val n = curr - w
                if (!isBg[n] && smooth[n] < threshold) {
                    isBg[n] = true
                    queue[tail++] = n
                }
            }
            if (cy < h - 1) {
                val n = curr + w
                if (!isBg[n] && smooth[n] < threshold) {
                    isBg[n] = true
                    queue[tail++] = n
                }
            }
        }

        // Tìm thành phần liên thông tiền cảnh lớn nhất (bỏ qua vật sáng nhỏ lạc trên bàn).
        val compVisited = BooleanArray(count)
        var bestArea = 0
        var bestTlX = 0
        var bestTlY = 0
        var bestTrX = w - 1
        var bestTrY = 0
        var bestBrX = w - 1
        var bestBrY = h - 1
        var bestBlX = 0
        var bestBlY = h - 1

        for (start in 0 until count) {
            if (isBg[start] || compVisited[start]) continue
            head = 0
            tail = 0
            compVisited[start] = true
            queue[tail++] = start

            var area = 0
            var minSum = Int.MAX_VALUE
            var maxSum = Int.MIN_VALUE
            var maxDiff = Int.MIN_VALUE
            var minDiff = Int.MAX_VALUE
            var tlX = 0
            var tlY = 0
            var trX = 0
            var trY = 0
            var brX = 0
            var brY = 0
            var blX = 0
            var blY = 0

            while (head < tail) {
                val idx = queue[head++]
                val x = idx % w
                val y = idx / w
                area++

                val s = x + y
                val d = x - y
                if (s < minSum) {
                    minSum = s; tlX = x; tlY = y
                }
                if (s > maxSum) {
                    maxSum = s; brX = x; brY = y
                }
                if (d > maxDiff) {
                    maxDiff = d; trX = x; trY = y
                }
                if (d < minDiff) {
                    minDiff = d; blX = x; blY = y
                }

                if (x > 0) {
                    val n = idx - 1
                    if (!isBg[n] && !compVisited[n]) {
                        compVisited[n] = true; queue[tail++] = n
                    }
                }
                if (x < w - 1) {
                    val n = idx + 1
                    if (!isBg[n] && !compVisited[n]) {
                        compVisited[n] = true; queue[tail++] = n
                    }
                }
                if (y > 0) {
                    val n = idx - w
                    if (!isBg[n] && !compVisited[n]) {
                        compVisited[n] = true; queue[tail++] = n
                    }
                }
                if (y < h - 1) {
                    val n = idx + w
                    if (!isBg[n] && !compVisited[n]) {
                        compVisited[n] = true; queue[tail++] = n
                    }
                }
            }

            if (area > bestArea) {
                bestArea = area
                bestTlX = tlX; bestTlY = tlY
                bestTrX = trX; bestTrY = trY
                bestBrX = brX; bestBrY = brY
                bestBlX = blX; bestBlY = blY
            }
        }

        if (bestArea < (count * 0.16f).toInt()) return null

        val denomX = (w - 1).coerceAtLeast(1).toFloat()
        val denomY = (h - 1).coerceAtLeast(1).toFloat()
        return orderCornersClockwise(
            listOf(
                NormalizedPoint(bestTlX / denomX, bestTlY / denomY),
                NormalizedPoint(bestTrX / denomX, bestTrY / denomY),
                NormalizedPoint(bestBrX / denomX, bestBrY / denomY),
                NormalizedPoint(bestBlX / denomX, bestBlY / denomY)
            )
        )
    }

    private fun detectQuadBySobelScan(
        smooth: IntArray,
        w: Int,
        h: Int
    ): NormalizedQuad? {
        val grad = IntArray(w * h)
        var gradSum = 0L
        var gradCount = 0
        for (y in 1 until h - 1) {
            val rowUp = (y - 1) * w
            val rowMid = y * w
            val rowDn = (y + 1) * w
            for (x in 1 until w - 1) {
                val gx = -smooth[rowUp + x - 1] + smooth[rowUp + x + 1] -
                    (smooth[rowMid + x - 1] shl 1) + (smooth[rowMid + x + 1] shl 1) -
                    smooth[rowDn + x - 1] + smooth[rowDn + x + 1]
                val gy = -smooth[rowUp + x - 1] - (smooth[rowUp + x] shl 1) - smooth[rowUp + x + 1] +
                    smooth[rowDn + x - 1] + (smooth[rowDn + x] shl 1) + smooth[rowDn + x + 1]
                val mag = abs(gx) + abs(gy)
                grad[rowMid + x] = mag
                gradSum += mag
                gradCount++
            }
        }
        if (gradCount == 0) return null
        val meanGrad = gradSum.toFloat() / gradCount.toFloat()
        val edgeThreshold = max(72f, meanGrad * 2.4f).roundToInt()

        val rayCount = 15
        val maxDepthX = (w * 0.30f).toInt().coerceAtLeast(4)
        val maxDepthY = (h * 0.30f).toInt().coerceAtLeast(4)
        val minDepth = 2

        val leftHits = mutableListOf<Int>()
        val rightHits = mutableListOf<Int>()
        val topHits = mutableListOf<Int>()
        val bottomHits = mutableListOf<Int>()

        for (i in 0 until rayCount) {
            val frac = 0.20f + 0.60f * (i.toFloat() / (rayCount - 1).toFloat())
            val ry = (frac * (h - 1)).roundToInt().coerceIn(2, h - 3)
            val row = ry * w
            for (x in minDepth..maxDepthX) {
                if (grad[row + x] >= edgeThreshold) {
                    leftHits.add(x)
                    break
                }
            }
            for (d in minDepth..maxDepthX) {
                val x = w - 1 - d
                if (grad[row + x] >= edgeThreshold) {
                    rightHits.add(x)
                    break
                }
            }

            val rx = (frac * (w - 1)).roundToInt().coerceIn(2, w - 3)
            for (y in minDepth..maxDepthY) {
                if (grad[y * w + rx] >= edgeThreshold) {
                    topHits.add(y)
                    break
                }
            }
            for (d in minDepth..maxDepthY) {
                val y = h - 1 - d
                if (grad[y * w + rx] >= edgeThreshold) {
                    bottomHits.add(y)
                    break
                }
            }
        }

        val minAgreement = (rayCount * 0.6f).toInt()
        if (leftHits.size < minAgreement || rightHits.size < minAgreement ||
            topHits.size < minAgreement || bottomHits.size < minAgreement
        ) {
            return null
        }

        val leftMed = medianWithConsistency(leftHits, maxSpread = max(4, (w * 0.08f).toInt())) ?: return null
        val rightMed = medianWithConsistency(rightHits, maxSpread = max(4, (w * 0.08f).toInt())) ?: return null
        val topMed = medianWithConsistency(topHits, maxSpread = max(4, (h * 0.08f).toInt())) ?: return null
        val bottomMed = medianWithConsistency(bottomHits, maxSpread = max(4, (h * 0.08f).toInt())) ?: return null

        val denomX = (w - 1).coerceAtLeast(1).toFloat()
        val denomY = (h - 1).coerceAtLeast(1).toFloat()
        val l = (leftMed / denomX).coerceIn(0f, 0.45f)
        val r = (rightMed / denomX).coerceIn(0.55f, 1f)
        val t = (topMed / denomY).coerceIn(0f, 0.45f)
        val b = (bottomMed / denomY).coerceIn(0.55f, 1f)
        return NormalizedQuad(
            topLeft = NormalizedPoint(l, t),
            topRight = NormalizedPoint(r, t),
            bottomRight = NormalizedPoint(r, b),
            bottomLeft = NormalizedPoint(l, b)
        )
    }

    private fun medianWithConsistency(values: List<Int>, maxSpread: Int): Float? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val q1 = sorted[sorted.size / 4]
        val q3 = sorted[(sorted.size * 3) / 4]
        if (q3 - q1 > maxSpread) return null
        return sorted[sorted.size / 2].toFloat()
    }

    private fun boxBlur3x3(src: IntArray, w: Int, h: Int): IntArray {
        val dst = IntArray(src.size)
        for (y in 0 until h) {
            val yUp = max(0, y - 1) * w
            val yMid = y * w
            val yDn = min(h - 1, y + 1) * w
            for (x in 0 until w) {
                val xL = max(0, x - 1)
                val xR = min(w - 1, x + 1)
                val sum = src[yUp + xL] + src[yUp + x] + src[yUp + xR] +
                    src[yMid + xL] + src[yMid + x] + src[yMid + xR] +
                    src[yDn + xL] + src[yDn + x] + src[yDn + xR]
                dst[yMid + x] = sum / 9
            }
        }
        return dst
    }

    private fun percentileInt(values: IntArray, count: Int, percentile: Float): Float {
        val copy = values.copyOf(count)
        copy.sort()
        val idx = ((count - 1) * percentile).roundToInt().coerceIn(0, count - 1)
        return copy[idx].toFloat()
    }

    private fun crossProduct(a: NormalizedPoint, b: NormalizedPoint, c: NormalizedPoint): Float {
        return (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
    }

    private fun replaceCorner(quad: NormalizedQuad, cornerIndex: Int, pt: NormalizedPoint): NormalizedQuad {
        return when (cornerIndex) {
            0 -> quad.copy(topLeft = pt)
            1 -> quad.copy(topRight = pt)
            2 -> quad.copy(bottomRight = pt)
            else -> quad.copy(bottomLeft = pt)
        }
    }
}
