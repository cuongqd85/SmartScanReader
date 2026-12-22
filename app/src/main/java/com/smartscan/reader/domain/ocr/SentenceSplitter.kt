package com.smartscan.reader.domain.ocr

import java.util.Locale

/**
 * Bộ tách câu thông minh tối ưu cho tài liệu tiếng Anh và tiếng Việt có dấu.
 * Xử lý đúng:
 * - Các từ viết tắt tiếng Anh: Mr., Mrs., Ms., Dr., Prof., e.g., i.e., etc., vs., U.S., U.K., No., Fig., ...
 * - Các từ viết tắt tiếng Việt: TP., TS., ThS., GS., PGS., KS., BS., VD., Q., P., TX., TT., STT.
 * - Tiêu đề đánh số & điều khoản: 1. Mở đầu, Điều 1. Phạm vi, Khoản 2. Hiệu lực...
 * - Chữ cái viết tắt đơn (J. K. Rowling, John F. Kennedy)
 * - Số thập phân & phiên bản (3.14, $19.99, v0.2.0)
 * - Dấu ba chấm (... và …)
 * - Câu kết thúc trong dấu ngoặc kép/ngoặc đơn (." ?" !" .” ?” !” .) ?) !))
 */
object SentenceSplitter {

    private val NON_BREAKING_ABBREVIATIONS = setOf(
        // Danh xưng tiếng Anh
        "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "rev", "gen", "col", "lt", "sgt",
        "capt", "gov", "sen", "rep",
        // Viết tắt học thuật / tham chiếu tiếng Anh
        "e.g", "i.e", "etc", "vs", "no", "fig", "eq", "ref", "vol", "ch", "sec", "p", "pp",
        "ed", "al", "cf", "ca", "approx", "dept", "univ", "inc", "ltd", "co", "corp",
        // Tháng tiếng Anh
        "jan", "feb", "mar", "apr", "aug", "sept", "sep", "oct", "nov", "dec",
        // Quốc gia / học vị / giờ
        "u.s", "u.k", "u.n", "e.u", "ph.d", "b.a", "m.a", "a.m", "p.m",
        // Viết tắt hành chính / học hàm / địa danh tiếng Việt
        "tp", "ts", "ths", "gs", "pgs", "ks", "bs", "vd", "q", "tx", "tt", "stt"
    )

    private val NUMBERED_HEADING_PREFIXES = setOf(
        "điều", "dieu", "khoản", "khoan", "mục", "muc", "chương", "chuong",
        "phần", "phan", "bài", "bai", "đoạn", "doan",
        "section", "chapter", "article", "clause", "rule", "item", "step", "part", "fig", "no"
    )

    private val CLOSING_QUOTES_AND_BRACKETS = setOf('"', '\'', '”', '’', '»', ')', ']', '}')
    private val OPENING_QUOTES_AND_BRACKETS = setOf('"', '\'', '“', '‘', '«', '(', '[', '{')
    private val SENTENCE_END_PUNCTUATION = setOf('.', '?', '!', '…')

    fun split(paragraphText: String): List<String> {
        val text = paragraphText.trim()
        if (text.isEmpty()) return emptyList()

        val sentences = mutableListOf<String>()
        var sentenceStart = 0
        var i = 0
        val length = text.length

        while (i < length) {
            val ch = text[i]
            if (ch !in SENTENCE_END_PUNCTUATION) {
                i++
                continue
            }

            // Xác định vùng dấu câu kết thúc (hỗ trợ ... và !? / ?!).
            var punctEnd = i
            var isEllipsis = ch == '…'
            if (ch == '.') {
                while (punctEnd + 1 < length && text[punctEnd + 1] == '.') {
                    punctEnd++
                }
                if (punctEnd > i) {
                    isEllipsis = true
                }
            } else if (ch == '?' || ch == '!') {
                while (punctEnd + 1 < length && (text[punctEnd + 1] == '?' || text[punctEnd + 1] == '!')) {
                    punctEnd++
                }
            }

            // Nuốt luôn dấu ngoặc kép / ngoặc đơn đóng đi ngay sau dấu kết câu (." ?" !" .)).
            var endAfterClosers = punctEnd
            while (endAfterClosers + 1 < length && text[endAfterClosers + 1] in CLOSING_QUOTES_AND_BRACKETS) {
                endAfterClosers++
            }

            // Nếu đã chạm cuối chuỗi thì kết thúc luôn.
            if (endAfterClosers + 1 >= length) {
                i = endAfterClosers + 1
                break
            }

            // Chỉ xét tách câu nếu sau dấu câu (+ ngoặc đóng) là khoảng trắng.
            val nextRawChar = text[endAfterClosers + 1]
            if (!nextRawChar.isWhitespace()) {
                // Tránh cắt số thập phân (3.14), viết tắt giữa cụm (e.g., / U.S.), URL, ...
                i = endAfterClosers + 1
                continue
            }

            // Tìm ký tự đầu tiên không phải khoảng trắng của câu kế tiếp.
            var nextNonSpace = endAfterClosers + 1
            while (nextNonSpace < length && text[nextNonSpace].isWhitespace()) {
                nextNonSpace++
            }
            if (nextNonSpace >= length) {
                i = length
                break
            }

            // Xử lý dấu chấm đơn không phải ba chấm.
            if (ch == '.' && !isEllipsis) {
                if (isDecimalContext(text, i)) {
                    i = endAfterClosers + 1
                    continue
                }
                val tokenBeforePeriod = extractTokenBeforePeriod(text, i)
                if (isAbbreviation(tokenBeforePeriod) || isNumberedHeadingPrefix(text, sentenceStart, i, tokenBeforePeriod)) {
                    i = endAfterClosers + 1
                    continue
                }
            }

            // Kiểm tra xem câu kế tiếp có bắt đầu hợp lệ không.
            val startsNewSentence = isLikelySentenceStart(
                text = text,
                startIndex = nextNonSpace,
                afterEllipsis = isEllipsis,
                hasClosingQuote = endAfterClosers > punctEnd
            )

            if (startsNewSentence) {
                val segment = text.substring(sentenceStart, endAfterClosers + 1).trim()
                if (segment.isNotEmpty()) {
                    sentences.add(segment)
                }
                sentenceStart = nextNonSpace
                i = nextNonSpace
            } else {
                i = endAfterClosers + 1
            }
        }

        val tail = text.substring(sentenceStart).trim()
        if (tail.isNotEmpty()) {
            sentences.add(tail)
        }
        return sentences
    }

    private fun isDecimalContext(text: String, dotIndex: Int): Boolean {
        val prev = text.getOrNull(dotIndex - 1)
        val next = text.getOrNull(dotIndex + 1)
        return prev != null && next != null && prev.isDigit() && next.isDigit()
    }

    private fun extractTokenBeforePeriod(text: String, dotIndex: Int): String {
        var start = dotIndex - 1
        while (start >= 0) {
            val c = text[start]
            if (c.isLetterOrDigit() || c == '.') {
                start--
            } else {
                break
            }
        }
        return text.substring(start + 1, dotIndex)
    }

    private fun isNumberedHeadingPrefix(
        text: String,
        sentenceStart: Int,
        dotIndex: Int,
        tokenBeforePeriod: String
    ): Boolean {
        val clean = tokenBeforePeriod.trim()
        if (clean.isEmpty() || !clean.all { it.isDigit() || it == '.' }) return false
        val tokenStart = (dotIndex - tokenBeforePeriod.length).coerceAtLeast(sentenceStart)
        val prefixSlice = text.substring(sentenceStart, tokenStart).trim()
        // Trường hợp đầu khổ/câu: "1. Mở đầu", "2.3. Kết quả"
        if (prefixSlice.isEmpty()) return true
        // Trường hợp điều khoản pháp lý/hành chính: "Điều 1. Phạm vi", "Khoản 2. Hiệu lực", "Section 3. Overview"
        val prevWord = prefixSlice.takeLastWhile { it.isLetter() }.lowercase(Locale.ROOT)
        return prevWord in NUMBERED_HEADING_PREFIXES
    }

    private fun isAbbreviation(rawToken: String): Boolean {
        val token = rawToken.trim().trimStart(*OPENING_QUOTES_AND_BRACKETS.toCharArray())
        if (token.isEmpty()) return false

        val lower = token.lowercase(Locale.ROOT)
        if (lower in NON_BREAKING_ABBREVIATIONS) return true

        // Chữ cái viết tắt tên riêng đơn lẻ: J. / F. / K.
        if (token.length == 1 && token[0].isLetter() && token[0].isUpperCase()) {
            return true
        }

        // Các cụm viết tắt nối chấm như U.S.A. / Ph.D. / i.e. (không có dấu chấm cuối trong token).
        if (token.contains('.') && token.all { it.isLetter() || it == '.' }) {
            val parts = token.split('.')
            if (parts.isNotEmpty() && parts.all { it.length in 1..2 }) {
                return true
            }
        }

        return false
    }

    private fun isLikelySentenceStart(
        text: String,
        startIndex: Int,
        afterEllipsis: Boolean,
        hasClosingQuote: Boolean
    ): Boolean {
        var idx = startIndex
        while (idx < text.length && text[idx] in OPENING_QUOTES_AND_BRACKETS) {
            idx++
        }
        if (idx >= text.length) return false

        val firstContentChar = text[idx]
        if (firstContentChar.isUpperCase()) return true

        // Với chữ số sau dấu chấm/hỏi/cảm (không phải viết tắt hay số thập phân),
        // cho phép tách câu nếu không đi kèm dấu ba chấm hay lời dẫn thoại ("Yes!" 2...).
        if (firstContentChar.isDigit() && !afterEllipsis && !hasClosingQuote) {
            return true
        }

        return false
    }
}
