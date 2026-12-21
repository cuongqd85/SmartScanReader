package com.smartscan.reader.domain.search

import com.smartscan.reader.data.local.dao.ParagraphSearchRow
import com.smartscan.reader.ui.library.FOLDER_FILTER_UNCATEGORIZED

data class SnippetResult(
    val text: String,
    val matchStart: Int,
    val matchEnd: Int
)

data class ContentSearchHit(
    val paragraphId: String,
    val documentId: String,
    val documentTitle: String,
    val folderName: String,
    val pageIndex: Int,
    val snippet: String,
    val matchStart: Int,
    val matchEnd: Int,
    val matchedTranslation: Boolean
)

/**
 * Hỗ trợ thoát ký tự wildcard cho SQLite LIKE, tạo đoạn trích ngữ cảnh (snippet)
 * và lọc kết quả tìm kiếm toàn văn trong thư viện.
 */
object FullTextSearchHelper {
    const val DEFAULT_MAX_HITS = 40
    const val DEFAULT_SNIPPET_LENGTH = 110

    fun escapeLikePattern(rawQuery: String): String {
        val sb = StringBuilder(rawQuery.length + 4)
        for (ch in rawQuery) {
            when (ch) {
                '\\', '%', '_' -> {
                    sb.append('\\')
                    sb.append(ch)
                }
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun buildSnippet(
        sourceText: String,
        rawQuery: String,
        maxLength: Int = DEFAULT_SNIPPET_LENGTH
    ): SnippetResult {
        val normalized = sourceText.replace(Regex("""\s+"""), " ").trim()
        val query = rawQuery.trim()
        if (normalized.isEmpty() || query.isEmpty()) {
            val truncated = normalized.take(maxLength)
            return SnippetResult(text = truncated, matchStart = -1, matchEnd = -1)
        }

        val safeMax = maxLength.coerceAtLeast(query.length + 12)
        val matchIdx = normalized.indexOf(query, ignoreCase = true)
        if (matchIdx < 0) {
            val end = normalized.length.coerceAtMost(safeMax)
            val suffix = if (end < normalized.length) "…" else ""
            return SnippetResult(
                text = normalized.substring(0, end).trimEnd() + suffix,
                matchStart = -1,
                matchEnd = -1
            )
        }

        val matchEndInSource = matchIdx + query.length
        if (normalized.length <= safeMax) {
            return SnippetResult(
                text = normalized,
                matchStart = matchIdx,
                matchEnd = matchEndInSource
            )
        }

        val contextBudget = (safeMax - query.length).coerceAtLeast(0)
        val leadBudget = contextBudget / 2
        val tailBudget = contextBudget - leadBudget

        var start = (matchIdx - leadBudget).coerceAtLeast(0)
        var end = (matchEndInSource + tailBudget).coerceAtMost(normalized.length)

        // Nếu chạm biên trái hoặc phải, mở rộng phía còn lại để tận dụng tối đa maxLength
        if (start == 0 && end < normalized.length) {
            end = safeMax.coerceAtMost(normalized.length)
        } else if (end == normalized.length && start > 0) {
            start = (normalized.length - safeMax).coerceAtLeast(0)
        }

        // Căn theo ranh giới khoảng trắng để không cắt ngang từ nếu có thể
        if (start > 0) {
            val nextSpace = normalized.indexOf(' ', startIndex = start)
            if (nextSpace in start until matchIdx) {
                start = nextSpace + 1
            }
        }
        if (end < normalized.length) {
            val prevSpace = normalized.lastIndexOf(' ', startIndex = end)
            if (prevSpace > matchEndInSource) {
                end = prevSpace
            }
        }

        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < normalized.length) "…" else ""
        val core = normalized.substring(start, end)
        val snippetText = prefix + core + suffix
        val adjustedStart = (prefix.length + (matchIdx - start)).coerceIn(0, snippetText.length)
        val adjustedEnd = (adjustedStart + query.length).coerceIn(adjustedStart, snippetText.length)

        return SnippetResult(
            text = snippetText,
            matchStart = adjustedStart,
            matchEnd = adjustedEnd
        )
    }

    fun buildHits(
        rows: List<ParagraphSearchRow>,
        rawQuery: String,
        selectedFolder: String? = null,
        maxHits: Int = DEFAULT_MAX_HITS
    ): List<ContentSearchHit> {
        val query = rawQuery.trim()
        if (query.isEmpty() || rows.isEmpty()) return emptyList()

        return rows.asSequence()
            .filter { row ->
                when (selectedFolder) {
                    null -> true
                    FOLDER_FILTER_UNCATEGORIZED -> row.folderName.isBlank()
                    else -> row.folderName.equals(selectedFolder, ignoreCase = true)
                }
            }
            .mapNotNull { row ->
                val matchesOriginal = row.text.contains(query, ignoreCase = true)
                val translation = row.translatedText?.takeIf { it.isNotBlank() }
                val matchesTranslated = translation != null && translation.contains(query, ignoreCase = true)

                val (sourceForSnippet, matchedTranslation) = when {
                    matchesOriginal -> row.text to false
                    matchesTranslated -> translation!! to true
                    else -> return@mapNotNull null
                }

                val snippet = buildSnippet(sourceForSnippet, query)
                ContentSearchHit(
                    paragraphId = row.paragraphId,
                    documentId = row.documentId,
                    documentTitle = row.documentTitle,
                    folderName = row.folderName,
                    pageIndex = row.pageIndex,
                    snippet = snippet.text,
                    matchStart = snippet.matchStart,
                    matchEnd = snippet.matchEnd,
                    matchedTranslation = matchedTranslation
                )
            }
            .take(maxHits.coerceAtLeast(1))
            .toList()
    }
}
