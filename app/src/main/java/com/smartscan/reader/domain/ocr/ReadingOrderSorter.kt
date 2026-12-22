package com.smartscan.reader.domain.ocr

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Sắp xếp thứ tự đọc thông minh cho các TextBlock từ ML Kit OCR.
 * Hỗ trợ:
 * - Bố cục 1 cột (gom nhóm dòng có độ lệch Y nhỏ, sắp xếp trái -> phải trong từng dòng).
 * - Bố cục 2 cột (tách các tiêu đề/chú thích toàn trang làm mốc chia dải dọc,
 *   trong từng dải đọc trọn cột trái từ trên xuống rồi mới sang cột phải).
 */
object ReadingOrderSorter {

    private const val NARROW_MAX_WIDTH = 0.54f
    private const val GUTTER_TOLERANCE = 0.02f
    private const val MIN_COLUMN_HEIGHT_RATIO = 0.22f
    private const val MIN_OVERLAP_HEIGHT_RATIO = 0.06f

    fun sort(blocks: List<OcrBlock>): List<OcrBlock> {
        val nonBlankBlocks = blocks.filter { it.text.isNotBlank() }
        if (nonBlankBlocks.size <= 1) return nonBlankBlocks

        // Không hủy sắp xếp cả trang chỉ vì 1 block thiếu bbox:
        // sắp xếp các block có bbox hợp lệ, giữ nguyên thứ tự gốc của các block thiếu bbox ở cuối.
        val (validBlocks, invalidBlocks) = nonBlankBlocks.partition { it.bbox.isValid }
        if (validBlocks.size <= 1) {
            return validBlocks + invalidBlocks
        }

        val splitX = findTwoColumnSplitX(validBlocks)
            ?: return sortSingleColumn(validBlocks) + invalidBlocks

        // Phân tách block chắn ngang (spanning: tiêu đề lớn, tóm tắt, chân trang) và block hẹp.
        val spanning = mutableListOf<OcrBlock>()
        val narrow = mutableListOf<OcrBlock>()
        for (block in validBlocks) {
            val isWide = block.bbox.width > NARROW_MAX_WIDTH
            val straddlesGutter = block.bbox.left < splitX - GUTTER_TOLERANCE &&
                block.bbox.right > splitX + GUTTER_TOLERANCE
            if (isWide || straddlesGutter) {
                spanning.add(block)
            } else {
                narrow.add(block)
            }
        }

        val sortedSpanning = sortSingleColumn(spanning)
        if (sortedSpanning.isEmpty()) {
            return sortBand(narrow, splitX) + invalidBlocks
        }

        // Cắt trang thành các dải dọc xen kẽ giữa các block toàn chiều ngang.
        val result = mutableListOf<OcrBlock>()
        val remainingNarrow = narrow.toMutableList()

        for (spanBlock in sortedSpanning) {
            val spanTop = spanBlock.bbox.top
            val above = remainingNarrow.filter { it.bbox.centerY < spanTop }
            if (above.isNotEmpty()) {
                result.addAll(sortBand(above, splitX))
                remainingNarrow.removeAll(above.toSet())
            }
            result.add(spanBlock)
        }

        if (remainingNarrow.isNotEmpty()) {
            result.addAll(sortBand(remainingNarrow, splitX))
        }

        return result + invalidBlocks
    }

    private fun findTwoColumnSplitX(blocks: List<OcrBlock>): Float? {
        val narrow = blocks.filter { it.bbox.width <= NARROW_MAX_WIDTH }
        if (narrow.size < 2) return null

        var bestSplit: Float? = null
        var bestStraddle = Int.MAX_VALUE
        var bestMinColCount = 0
        var bestDistFromCenter = Float.MAX_VALUE

        // Quét trục X giữa trang (0.40..0.60) để tìm rãnh ngăn cách tốt nhất giữa 2 cột.
        for (step in 40..60) {
            val candidate = step / 100f
            val left = narrow.filter {
                it.bbox.right <= candidate + GUTTER_TOLERANCE && it.bbox.centerX < candidate
            }
            val right = narrow.filter {
                it.bbox.left >= candidate - GUTTER_TOLERANCE && it.bbox.centerX >= candidate
            }
            if (!isGenuineTwoColumnBand(left, right)) continue

            val straddle = narrow.count {
                it.bbox.left < candidate - GUTTER_TOLERANCE &&
                    it.bbox.right > candidate + GUTTER_TOLERANCE
            }
            val minColCount = min(left.size, right.size)
            val distFromCenter = abs(candidate - 0.50f)

            val isBetter = when {
                straddle < bestStraddle -> true
                straddle == bestStraddle && minColCount > bestMinColCount -> true
                straddle == bestStraddle && minColCount == bestMinColCount &&
                    distFromCenter < bestDistFromCenter -> true
                else -> false
            }

            if (isBetter) {
                bestSplit = candidate
                bestStraddle = straddle
                bestMinColCount = minColCount
                bestDistFromCenter = distFromCenter
            }
        }

        return bestSplit
    }

    private fun sortBand(bandBlocks: List<OcrBlock>, splitX: Float): List<OcrBlock> {
        if (bandBlocks.size <= 1) return bandBlocks

        val leftCol = bandBlocks.filter { it.bbox.centerX < splitX }
        val rightCol = bandBlocks.filter { it.bbox.centerX >= splitX }

        return if (isGenuineTwoColumnBand(leftCol, rightCol)) {
            sortByTopThenLeft(leftCol) + sortByTopThenLeft(rightCol)
        } else {
            sortSingleColumn(bandBlocks)
        }
    }

    /**
     * Chỉ coi 1 dải là bố cục 2 cột thật khi đủ mật độ hoặc chiều cao cột,
     * tránh header hành chính 2 bên (quốc hiệu / tên cơ quan ngắn ở đầu trang) làm hỏng thứ tự đọc.
     */
    private fun isGenuineTwoColumnBand(leftCol: List<OcrBlock>, rightCol: List<OcrBlock>): Boolean {
        if (leftCol.isEmpty() || rightCol.isEmpty()) return false
        val maxOverlap = maxVerticalOverlap(leftCol, rightCol)
        if (maxOverlap <= 0.005f) return false

        val hasMultiBlockColumns = leftCol.size >= 2 && rightCol.size >= 2
        val leftHeight = leftCol.sumOf { it.bbox.height.toDouble() }.toFloat()
        val rightHeight = rightCol.sumOf { it.bbox.height.toDouble() }.toFloat()
        val hasTallColumns = leftHeight >= MIN_COLUMN_HEIGHT_RATIO &&
            rightHeight >= MIN_COLUMN_HEIGHT_RATIO &&
            maxOverlap >= MIN_OVERLAP_HEIGHT_RATIO

        return hasMultiBlockColumns || hasTallColumns
    }

    private fun maxVerticalOverlap(leftCol: List<OcrBlock>, rightCol: List<OcrBlock>): Float {
        var best = 0f
        for (l in leftCol) {
            for (r in rightCol) {
                val overlap = min(l.bbox.bottom, r.bbox.bottom) - max(l.bbox.top, r.bbox.top)
                if (overlap > best) best = overlap
            }
        }
        return best
    }

    private fun sortSingleColumn(blocks: List<OcrBlock>): List<OcrBlock> {
        if (blocks.size <= 1) return blocks
        val topOrdered = sortByTopThenLeft(blocks)

        // Gom các block cùng dòng (chồng lấp Y đáng kể) một cách tất định để không vi phạm tính bắc cầu của Comparator.
        val rows = mutableListOf<MutableList<OcrBlock>>()
        for (block in topOrdered) {
            val currentRow = rows.lastOrNull()
            if (currentRow != null && belongsToSameRow(currentRow, block)) {
                currentRow.add(block)
            } else {
                rows.add(mutableListOf(block))
            }
        }

        return rows.flatMap { row ->
            row.sortedWith(compareBy<OcrBlock> { it.bbox.left }.thenBy { it.bbox.top })
        }
    }

    private fun belongsToSameRow(row: List<OcrBlock>, candidate: OcrBlock): Boolean {
        val anchor = row.first()
        val minHeight = min(anchor.bbox.height, candidate.bbox.height).coerceAtLeast(0.001f)
        val overlap = min(anchor.bbox.bottom, candidate.bbox.bottom) -
            max(anchor.bbox.top, candidate.bbox.top)
        return overlap / minHeight >= 0.45f
    }

    private fun sortByTopThenLeft(blocks: List<OcrBlock>): List<OcrBlock> {
        return blocks.sortedWith(
            compareBy<OcrBlock> { it.bbox.top }
                .thenBy { it.bbox.left }
                .thenBy { it.bbox.bottom }
        )
    }
}
