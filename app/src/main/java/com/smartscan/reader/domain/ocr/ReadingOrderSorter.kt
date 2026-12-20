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

    fun sort(blocks: List<OcrBlock>): List<OcrBlock> {
        val validBlocks = blocks.filter { it.text.isNotBlank() }
        if (validBlocks.size <= 1) return validBlocks

        // Nếu không có tọa độ hợp lệ (ví dụ engine không trả bbox), giữ nguyên thứ tự gốc.
        if (validBlocks.any { !it.bbox.isValid }) {
            return validBlocks
        }

        val splitX = findTwoColumnSplitX(validBlocks) ?: return sortSingleColumn(validBlocks)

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
            return sortBand(narrow, splitX)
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

        return result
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
            if (left.isEmpty() || right.isEmpty()) continue
            if (!hasVerticalOverlapPair(left, right)) continue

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

        return if (leftCol.isNotEmpty() && rightCol.isNotEmpty() && hasVerticalOverlapPair(leftCol, rightCol)) {
            sortByTopThenLeft(leftCol) + sortByTopThenLeft(rightCol)
        } else {
            sortSingleColumn(bandBlocks)
        }
    }

    private fun hasVerticalOverlapPair(leftCol: List<OcrBlock>, rightCol: List<OcrBlock>): Boolean {
        for (l in leftCol) {
            for (r in rightCol) {
                val overlap = min(l.bbox.bottom, r.bbox.bottom) - max(l.bbox.top, r.bbox.top)
                if (overlap > 0.005f) {
                    return true
                }
            }
        }
        return false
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
