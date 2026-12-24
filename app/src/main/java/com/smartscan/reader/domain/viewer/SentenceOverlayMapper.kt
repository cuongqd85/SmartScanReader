package com.smartscan.reader.domain.viewer

import com.smartscan.reader.data.local.entity.SentenceEntity
import com.smartscan.reader.data.repository.ParagraphWithSentences
import com.smartscan.reader.domain.ocr.NormalizedRect
import com.smartscan.reader.domain.ocr.OcrLine
import com.smartscan.reader.domain.ocr.OcrLinesCodec
import java.util.Locale

/**
 * Biểu diễn vị trí chính xác của 1 câu trên ảnh trang scan gốc (tọa độ chuẩn hóa [0f..1f]).
 * Một câu vắt qua nhiều dòng sẽ gồm nhiều [NormalizedRect] — mỗi hình chữ nhật tương ứng 1 đoạn dòng.
 */
data class SentenceOverlayHit(
    val sentence: SentenceEntity,
    val paragraph: ParagraphWithSentences,
    val sentenceGlobalIndex: Int,
    val totalSentences: Int,
    val normalizedRects: List<NormalizedRect>
) {
    val hasTranslation: Boolean
        get() = !sentence.translatedText.isNullOrBlank()

    val hasAnalysis: Boolean
        get() = !sentence.explanationJson.isNullOrBlank()
}

/**
 * Vùng hiển thị & hit-test của 1 câu trong tọa độ pixel của khung chứa (container).
 */
data class SentenceOverlayRegion(
    val hit: SentenceOverlayHit,
    val rects: List<OverlayRect>
)

private data class LineSpan(
    val line: OcrLine,
    val start: Int,
    val end: Int
)

/**
 * Ánh xạ từng câu (`SentenceEntity`) sang tọa độ chính xác trên trang scan gốc:
 * - Ưu tiên sử dụng tọa độ cấp dòng (`ParagraphEntity.linesJson`) từ ML Kit OCR để cắt đúng từng đoạn dòng.
 * - Fallback tự động sang chia dải dọc theo tỉ lệ độ dài câu bên trong `ParagraphEntity.bbox`
 *   khi tài liệu dùng AI Vision OCR hoặc dữ liệu cũ chưa có `linesJson`.
 */
object SentenceOverlayMapper {
    private const val MIN_RECT_SPAN = 0.004f
    private const val MIN_SCALE = 1f

    fun flattenSentences(
        paragraphs: List<ParagraphWithSentences>
    ): List<Pair<SentenceEntity, ParagraphWithSentences>> {
        val result = ArrayList<Pair<SentenceEntity, ParagraphWithSentences>>()
        paragraphs.forEach { item ->
            item.sentences.forEach { sentence ->
                if (sentence.text.isNotBlank()) {
                    result += sentence to item
                }
            }
        }
        return result
    }

    fun findAdjacentSentence(
        paragraphs: List<ParagraphWithSentences>,
        currentSentenceId: String,
        delta: Int
    ): Pair<SentenceEntity, ParagraphWithSentences>? {
        val flat = flattenSentences(paragraphs)
        if (flat.isEmpty()) return null
        val currentIdx = flat.indexOfFirst { it.first.id == currentSentenceId }
        if (currentIdx < 0) return null
        val nextIdx = currentIdx + delta
        return flat.getOrNull(nextIdx)
    }

    fun findSentencePosition(
        paragraphs: List<ParagraphWithSentences>,
        sentenceId: String
    ): Pair<Int, Int>? {
        val flat = flattenSentences(paragraphs)
        val idx = flat.indexOfFirst { it.first.id == sentenceId }
        return if (idx >= 0) idx to flat.size else null
    }

    fun mapSentencesToNormalizedRects(
        paragraphs: List<ParagraphWithSentences>
    ): List<SentenceOverlayHit> {
        val flat = flattenSentences(paragraphs)
        if (flat.isEmpty()) return emptyList()
        val totalSentences = flat.size
        val globalIndexById = HashMap<String, Int>(totalSentences)
        flat.forEachIndexed { idx, (sentence, _) ->
            globalIndexById[sentence.id] = idx
        }

        val hits = ArrayList<SentenceOverlayHit>(totalSentences)
        paragraphs.forEach { item ->
            val validSentences = item.sentences.filter { it.text.isNotBlank() }
            if (validSentences.isEmpty()) return@forEach

            val decodedLines = OcrLinesCodec.decode(item.paragraph.linesJson)
                .filter { it.text.isNotBlank() && it.bbox.isValid }

            val rectsBySentenceId: Map<String, List<NormalizedRect>> = if (decodedLines.isNotEmpty()) {
                mapSentencesUsingOcrLines(validSentences, decodedLines)
            } else {
                mapSentencesUsingParagraphBbox(item, validSentences)
            }

            validSentences.forEach { sentence ->
                val rects = rectsBySentenceId[sentence.id].orEmpty().filter { it.isValid }
                if (rects.isNotEmpty()) {
                    hits += SentenceOverlayHit(
                        sentence = sentence,
                        paragraph = item,
                        sentenceGlobalIndex = globalIndexById[sentence.id] ?: 0,
                        totalSentences = totalSentences,
                        normalizedRects = rects
                    )
                }
            }
        }
        return hits
    }

    private fun mapSentencesUsingOcrLines(
        sentences: List<SentenceEntity>,
        lines: List<OcrLine>
    ): Map<String, List<NormalizedRect>> {
        val spans = ArrayList<LineSpan>(lines.size)
        val combinedBuilder = StringBuilder()
        lines.forEachIndexed { index, line ->
            val clean = line.text.replace(Regex("""\s+"""), " ").trim()
            if (clean.isEmpty()) return@forEachIndexed
            if (combinedBuilder.isNotEmpty()) combinedBuilder.append(' ')
            val start = combinedBuilder.length
            combinedBuilder.append(clean)
            val end = combinedBuilder.length
            spans += LineSpan(line = line, start = start, end = end)
        }
        val combined = combinedBuilder.toString()
        if (combined.isEmpty() || spans.isEmpty()) return emptyMap()

        val combinedLower = combined.lowercase(Locale.ROOT)
        val totalSentenceChars = sentences.sumOf { it.text.length.coerceAtLeast(1) }.coerceAtLeast(1)
        val result = LinkedHashMap<String, List<NormalizedRect>>(sentences.size)

        var cursor = 0
        var consumedSentenceChars = 0

        sentences.forEachIndexed { idx, sentence ->
            val cleanSentence = sentence.text.replace(Regex("""\s+"""), " ").trim()
            val cleanLower = cleanSentence.lowercase(Locale.ROOT)
            val remainingSentences = sentences.size - idx
            val isLast = remainingSentences == 1

            var spanStart = -1
            var spanEnd = -1

            // 1. Khớp trực tiếp (không phân biệt hoa thường) từ vị trí cursor trở đi.
            val directIdx = combinedLower.indexOf(cleanLower, startIndex = cursor)
            if (directIdx >= 0) {
                spanStart = directIdx
                spanEnd = (directIdx + cleanLower.length).coerceAtMost(combined.length)
            } else {
                // 2. Khớp theo cụm đầu & cuối câu (xử lý trường hợp TextNormalizer bỏ dấu nối gạch ngang cuối dòng).
                val words = cleanLower.split(' ').filter { it.isNotBlank() }
                if (words.isNotEmpty()) {
                    val headAnchor = words.take(3).joinToString(" ")
                    val headIdx = findWordAnchor(combinedLower, headAnchor, words.first(), cursor)
                    if (headIdx >= 0) {
                        spanStart = headIdx
                        val tailAnchor = words.takeLast(3).joinToString(" ")
                        val minTailSearch = (headIdx + (cleanLower.length / 3)).coerceAtMost(combined.length)
                        val tailIdx = findWordAnchor(combinedLower, tailAnchor, words.last(), minTailSearch)
                        spanEnd = if (tailIdx >= headIdx) {
                            (tailIdx + if (combinedLower.startsWith(tailAnchor, tailIdx)) tailAnchor.length else words.last().length)
                                .coerceAtMost(combined.length)
                        } else {
                            (headIdx + cleanLower.length).coerceAtMost(combined.length)
                        }
                    }
                }
            }

            // 3. Fallback tỉ lệ ký tự nếu OCR thay đổi ký tự mạnh
            if (spanStart < 0 || spanEnd <= spanStart) {
                spanStart = cursor.coerceAtMost((combined.length - 1).coerceAtLeast(0))
                val nextConsumed = consumedSentenceChars + sentence.text.length.coerceAtLeast(1)
                spanEnd = if (isLast) {
                    combined.length
                } else {
                    val frac = nextConsumed.toFloat() / totalSentenceChars.toFloat()
                    (combined.length * frac).toInt().coerceIn(spanStart + 1, combined.length)
                }
            } else if (isLast && spanEnd < combined.length && combined.length - spanEnd <= 4) {
                spanEnd = combined.length
            }

            consumedSentenceChars += sentence.text.length.coerceAtLeast(1)
            cursor = spanEnd.coerceAtMost(combined.length)
            while (cursor < combined.length && combined[cursor].isWhitespace()) {
                cursor++
            }

            val rects = sliceLineSpans(spans, spanStart, spanEnd)
            if (rects.isNotEmpty()) {
                result[sentence.id] = rects
            }
        }
        return result
    }

    private fun findWordAnchor(
        haystackLower: String,
        multiWordAnchor: String,
        singleWordFallback: String,
        startIndex: Int
    ): Int {
        val safeStart = startIndex.coerceIn(0, haystackLower.length)
        if (multiWordAnchor.length >= 4) {
            val found = haystackLower.indexOf(multiWordAnchor, startIndex = safeStart)
            if (found >= 0) return found
        }
        val cleanSingle = singleWordFallback.trim { !it.isLetterOrDigit() }
        if (cleanSingle.length >= 2) {
            val found = haystackLower.indexOf(cleanSingle, startIndex = safeStart)
            if (found >= 0) return found
        }
        return -1
    }

    private fun sliceLineSpans(
        spans: List<LineSpan>,
        spanStart: Int,
        spanEnd: Int
    ): List<NormalizedRect> {
        if (spanEnd <= spanStart) return emptyList()
        val rects = ArrayList<NormalizedRect>()
        for (span in spans) {
            val overlapStart = maxOf(span.start, spanStart)
            val overlapEnd = minOf(span.end, spanEnd)
            if (overlapEnd <= overlapStart) continue

            val lineLen = (span.end - span.start).coerceAtLeast(1).toFloat()
            val fracStart = ((overlapStart - span.start) / lineLen).coerceIn(0f, 1f)
            val fracEnd = ((overlapEnd - span.start) / lineLen).coerceIn(fracStart, 1f)

            val box = span.line.bbox
            val rawLeft = box.left + box.width * fracStart
            val rawRight = (box.left + box.width * fracEnd).coerceAtLeast(rawLeft + MIN_RECT_SPAN)
            val rect = NormalizedRect(
                left = rawLeft,
                top = box.top,
                right = rawRight.coerceAtMost(1f),
                bottom = box.bottom
            ).clamped()
            if (rect.width >= MIN_RECT_SPAN && rect.height >= MIN_RECT_SPAN) {
                rects += rect
            }
        }
        return rects
    }

    private fun mapSentencesUsingParagraphBbox(
        item: ParagraphWithSentences,
        sentences: List<SentenceEntity>
    ): Map<String, List<NormalizedRect>> {
        val p = item.paragraph
        if (!OverlayCoordinateCalculator.hasValidBbox(p)) return emptyMap()

        val pLeft = p.bboxLeft.coerceIn(0f, 1f)
        val pTop = p.bboxTop.coerceIn(0f, 1f)
        val pRight = p.bboxRight.coerceIn(pLeft, 1f)
        val pBottom = p.bboxBottom.coerceIn(pTop, 1f)
        val totalHeight = (pBottom - pTop).coerceAtLeast(MIN_RECT_SPAN)

        if (sentences.size == 1) {
            return mapOf(
                sentences.first().id to listOf(
                    NormalizedRect(pLeft, pTop, pRight, pBottom).clamped()
                )
            )
        }

        val totalChars = sentences.sumOf { it.text.length.coerceAtLeast(1) }.toFloat().coerceAtLeast(1f)
        val result = LinkedHashMap<String, List<NormalizedRect>>(sentences.size)
        var currentTop = pTop
        sentences.forEachIndexed { idx, sentence ->
            val weight = sentence.text.length.coerceAtLeast(1).toFloat() / totalChars
            val nextBottom = if (idx == sentences.lastIndex) {
                pBottom
            } else {
                (currentTop + totalHeight * weight).coerceIn(currentTop + MIN_RECT_SPAN, pBottom)
            }
            val rect = NormalizedRect(
                left = pLeft,
                top = currentTop,
                right = pRight,
                bottom = nextBottom
            ).clamped()
            if (rect.isValid) {
                result[sentence.id] = listOf(rect)
            }
            currentTop = nextBottom
        }
        return result
    }

    fun computeSentenceRegions(
        containerWidth: Float,
        containerHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        hits: List<SentenceOverlayHit>,
        paddingPx: Float = 0f
    ): List<SentenceOverlayRegion> {
        val imageRect = OverlayCoordinateCalculator.calculateFitRect(
            containerWidth = containerWidth,
            containerHeight = containerHeight,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            paddingPx = paddingPx
        )
        if (imageRect.width <= 0f || imageRect.height <= 0f) return emptyList()

        return hits.mapNotNull { hit ->
            val mapped = hit.normalizedRects.mapNotNull { nr ->
                val rect = OverlayCoordinateCalculator.mapNormalizedBbox(
                    imageRect = imageRect,
                    left = nr.left,
                    top = nr.top,
                    right = nr.right,
                    bottom = nr.bottom
                )
                rect.takeIf { it.width > 0f && it.height > 0f }
            }
            if (mapped.isEmpty()) null else SentenceOverlayRegion(hit = hit, rects = mapped)
        }
    }

    fun hitTestSentence(
        screenX: Float,
        screenY: Float,
        containerWidth: Float,
        containerHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        hits: List<SentenceOverlayHit>,
        transform: ZoomTransform = ZoomTransform(),
        paddingPx: Float = 0f,
        hitSlopPx: Float = 0f
    ): SentenceOverlayRegion? {
        val regions = computeSentenceRegions(
            containerWidth = containerWidth,
            containerHeight = containerHeight,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            hits = hits,
            paddingPx = paddingPx
        )
        if (regions.isEmpty()) return null

        val (ux, uy) = OverlayCoordinateCalculator.inverseTransformPoint(
            screenX = screenX,
            screenY = screenY,
            containerWidth = containerWidth,
            containerHeight = containerHeight,
            transform = transform
        )

        val exactMatches = regions.mapNotNull { region ->
            val smallestRect = region.rects
                .filter { it.contains(ux, uy, slopPx = 0f) }
                .minByOrNull { it.area }
            smallestRect?.let { region to it.area }
        }
        if (exactMatches.isNotEmpty()) {
            return exactMatches.minByOrNull { it.second }?.first
        }

        if (hitSlopPx > 0f) {
            val scaledSlop = hitSlopPx / transform.scale.coerceAtLeast(MIN_SCALE)
            val slopMatches = regions.mapNotNull { region ->
                val closestDistSq = region.rects
                    .filter { it.contains(ux, uy, slopPx = scaledSlop) }
                    .minOfOrNull { rect ->
                        val clampedX = ux.coerceIn(rect.left, rect.right)
                        val clampedY = uy.coerceIn(rect.top, rect.bottom)
                        val dx = ux - clampedX
                        val dy = uy - clampedY
                        dx * dx + dy * dy
                    }
                closestDistSq?.let { region to it }
            }
            if (slopMatches.isNotEmpty()) {
                return slopMatches.minByOrNull { it.second }?.first
            }
        }
        return null
    }
}
