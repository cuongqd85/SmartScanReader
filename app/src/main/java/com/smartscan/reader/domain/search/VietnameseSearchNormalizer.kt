package com.smartscan.reader.domain.search

import java.text.Normalizer
import java.util.Locale

/**
 * Chuẩn hóa chuỗi tiếng Việt phục vụ tìm kiếm toàn văn FTS4:
 * - Chuẩn hóa Unicode NFC -> thay `đ`/`Đ` -> `d` -> tách NFD -> loại bỏ toàn bộ dấu tổ hợp.
 * - Chuyển chữ thường theo `Locale.ROOT` và gộp khoảng trắng thừa.
 * Giúp cả từ khóa có dấu ("quyết định") lẫn không dấu ("quyet dinh")
 * đều khớp chính xác "QUYẾT ĐỊNH", "Quyết định" và "quyet dinh".
 */
object VietnameseSearchNormalizer {
    val WHITESPACE_REGEX = Regex("""\s+""")
    val FTS_TOKEN_REGEX = Regex("""[\p{L}\p{N}]+""")

    fun foldForSearch(raw: String): String {
        if (raw.isEmpty()) return ""
        val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC)
            .lowercase(Locale.ROOT)
            .replace('đ', 'd')
        val decomposed = Normalizer.normalize(nfc, Normalizer.Form.NFD)
        val sb = StringBuilder(decomposed.length)
        var lastWasSpace = true
        for (ch in decomposed) {
            val type = Character.getType(ch)
            if (type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt()
            ) {
                continue
            }
            if (ch.isWhitespace()) {
                if (!lastWasSpace) {
                    sb.append(' ')
                    lastWasSpace = true
                }
            } else {
                sb.append(ch)
                lastWasSpace = false
            }
        }
        return if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
            sb.substring(0, sb.length - 1)
        } else {
            sb.toString()
        }
    }

    /**
     * Trả về chuỗi truy vấn an toàn cho SQLite FTS4 `MATCH` dạng tiền tố (`quyet* dinh*`).
     * Các toán tử FTS4 (`AND`/`OR`/`NOT`/`NEAR`) đã được lowercase nên được hiểu như từ khóa thường.
     */
    fun buildFtsMatchQuery(rawQuery: String): String {
        val folded = foldForSearch(rawQuery)
        if (folded.isEmpty()) return ""
        val tokens = FTS_TOKEN_REGEX.findAll(folded)
            .map { it.value }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(16)
            .toList()
        if (tokens.isEmpty()) return ""
        return tokens.joinToString(" ") { "$it*" }
    }

    /**
     * Tìm vùng `[start, endExclusive)` trong chuỗi `source` (đã gộp khoảng trắng)
     * tương ứng với `rawQuery` theo so khớp bỏ dấu & không phân biệt hoa/thường.
     * Ví dụ: `findFoldedMatchRange("Ban hành QUYẾT ĐỊNH số 12", "quyet dinh")` -> `9..19`.
     */
    fun findFoldedMatchRange(source: String, rawQuery: String): IntRange? {
        val foldedQuery = foldForSearch(rawQuery)
        if (source.isEmpty() || foldedQuery.isEmpty()) return null

        val foldedChars = StringBuilder(source.length)
        val origStartIndices = IntArray(source.length * 2 + 1)
        val origEndIndices = IntArray(source.length * 2 + 1)
        var outLen = 0
        var lastWasSpace = true

        var i = 0
        while (i < source.length) {
            val cp = source.codePointAt(i)
            val charCount = Character.charCount(cp)
            val origEnd = i + charCount

            val chunk = source.substring(i, origEnd)
            val lower = Normalizer.normalize(chunk, Normalizer.Form.NFC)
                .lowercase(Locale.ROOT)
                .replace('đ', 'd')
            val nfd = Normalizer.normalize(lower, Normalizer.Form.NFD)

            var hasBase = false
            for (ch in nfd) {
                val type = Character.getType(ch)
                if (type == Character.NON_SPACING_MARK.toInt() ||
                    type == Character.COMBINING_SPACING_MARK.toInt() ||
                    type == Character.ENCLOSING_MARK.toInt()
                ) {
                    // Ký tự dấu tổ hợp rời (trong chuỗi NFD) thuộc về ký tự gốc ngay trước đó.
                    if (!hasBase && outLen > 0) {
                        origEndIndices[outLen - 1] = origEnd
                    }
                    continue
                }
                hasBase = true
                if (ch.isWhitespace()) {
                    if (!lastWasSpace) {
                        if (outLen < origStartIndices.size) {
                            foldedChars.append(' ')
                            origStartIndices[outLen] = i
                            origEndIndices[outLen] = origEnd
                            outLen++
                        }
                        lastWasSpace = true
                    }
                } else {
                    if (outLen < origStartIndices.size) {
                        foldedChars.append(ch)
                        origStartIndices[outLen] = i
                        origEndIndices[outLen] = origEnd
                        outLen++
                    }
                    lastWasSpace = false
                }
            }
            i = origEnd
        }

        val foldedSource = foldedChars.toString()
        val matchIdx = foldedSource.indexOf(foldedQuery)
        if (matchIdx < 0) return null
        val matchLast = matchIdx + foldedQuery.length - 1
        if (matchLast >= outLen) return null
        return origStartIndices[matchIdx] until origEndIndices[matchLast]
    }
}
