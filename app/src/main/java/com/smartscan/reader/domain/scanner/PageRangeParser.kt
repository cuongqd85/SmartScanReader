package com.smartscan.reader.domain.scanner

/**
 * Phân tích chuỗi khoảng trang (1-based) như `"1-3, 5, 8"` thành danh sách chỉ số 0-based
 * đã sắp xếp và loại bỏ trùng lặp để dùng cho chức năng Tách trang PDF.
 */
object PageRangeParser {
    private val TOKEN_SPLIT_REGEX = Regex("""[,;\s]+""")
    private val SINGLE_PAGE_REGEX = Regex("""^\d+$""")
    private val RANGE_REGEX = Regex("""^(\d+)\s*[-–—]\s*(\d+)$""")
    private val NORMALIZE_RANGE_REGEX = Regex("""\s*[-–—]\s*""")

    fun parseToZeroBasedIndices(rawSpec: String, totalPages: Int): Result<List<Int>> = runCatching {
        require(totalPages > 0) { "Tài liệu không có trang nào." }
        val normalized = NORMALIZE_RANGE_REGEX.replace(rawSpec.trim(), "-")
        require(normalized.isNotEmpty()) { "Vui lòng nhập số trang hoặc khoảng trang (ví dụ: 1-3, 5)." }

        val indices = sortedSetOf<Int>()
        val tokens = TOKEN_SPLIT_REGEX.split(normalized).filter { it.isNotBlank() }
        require(tokens.isNotEmpty()) { "Vui lòng nhập số trang hoặc khoảng trang hợp lệ." }

        for (token in tokens) {
            when {
                SINGLE_PAGE_REGEX.matches(token) -> {
                    val page1Based = token.toIntOrNull()
                        ?: error("Số trang \"$token\" không hợp lệ.")
                    require(page1Based in 1..totalPages) {
                        "Trang $page1Based vượt quá phạm vi tài liệu (1–$totalPages)."
                    }
                    indices.add(page1Based - 1)
                }
                RANGE_REGEX.matches(token) -> {
                    val match = RANGE_REGEX.matchEntire(token)!!
                    val start = match.groupValues[1].toIntOrNull()
                        ?: error("Khoảng trang \"$token\" không hợp lệ.")
                    val end = match.groupValues[2].toIntOrNull()
                        ?: error("Khoảng trang \"$token\" không hợp lệ.")
                    require(start in 1..totalPages && end in 1..totalPages) {
                        "Khoảng trang \"$token\" vượt quá phạm vi tài liệu (1–$totalPages)."
                    }
                    require(start <= end) {
                        "Khoảng trang \"$token\" không hợp lệ (số đầu phải nhỏ hơn hoặc bằng số cuối)."
                    }
                    for (p in start..end) {
                        indices.add(p - 1)
                    }
                }
                else -> error("Cú pháp \"$token\" không hợp lệ. Ví dụ đúng: 1-3, 5")
            }
        }
        require(indices.isNotEmpty()) { "Chưa chọn trang nào để tách." }
        indices.toList()
    }

    /**
     * Gom danh sách chỉ số 0-based thành chuỗi ngắn gọn 1-based để đồng bộ ngược ô nhập liệu.
     */
    fun formatZeroBasedIndices(indices: Collection<Int>): String {
        val sorted = indices.distinct().sorted().map { it + 1 }
        if (sorted.isEmpty()) return ""
        val parts = mutableListOf<String>()
        var rangeStart = sorted.first()
        var rangeEnd = rangeStart
        for (i in 1 until sorted.size) {
            val next = sorted[i]
            if (next == rangeEnd + 1) {
                rangeEnd = next
            } else {
                parts.add(if (rangeStart == rangeEnd) "$rangeStart" else "$rangeStart-$rangeEnd")
                rangeStart = next
                rangeEnd = next
            }
        }
        parts.add(if (rangeStart == rangeEnd) "$rangeStart" else "$rangeStart-$rangeEnd")
        return parts.joinToString(", ")
    }
}
