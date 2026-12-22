package com.smartscan.reader.domain.study

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

data class VocabImportItem(
    val word: String,
    val meaning: String,
    val ipa: String = "",
    val contextSentence: String = ""
)

data class VocabCsvParseResult(
    val items: List<VocabImportItem>,
    val invalidRowCount: Int,
    val detectedDelimiter: Char,
    val hadHeader: Boolean
)

/**
 * Bộ phân tích file từ vựng `.csv` / `.tsv` thuần Kotlin:
 * - Hỗ trợ UTF-8 & UTF-8 BOM (`\uFEFF`).
 * - Hỗ trợ chuẩn RFC-4180 (chuỗi chứa dấu phẩy / tab / xuống dòng trong ngoặc kép `"..."`, thoát `""`).
 * - Tự nhận diện dòng header `word,meaning,ipa,context` (kể cả định dạng xuất của SmartScan
 *   `Word,IPA,Meaning,Context Sentence,Review Count`) hoặc file 2 cột kiểu Anki/Quizlet `word,meaning`.
 */
object VocabCsvImporter {
    private const val UTF8_BOM = '\uFEFF'
    private const val MAX_FILE_BYTES = 5 * 1024 * 1024 // 5 MB

    private val WORD_HEADERS = setOf(
        "word", "term", "front", "english", "vocabulary", "vocab", "tu", "từ", "tu vung", "từ vựng"
    )
    private val MEANING_HEADERS = setOf(
        "meaning", "definition", "back", "vietnamese", "translation", "nghia", "nghĩa", "dinh nghia", "định nghĩa"
    )
    private val IPA_HEADERS = setOf(
        "ipa", "pronunciation", "phonetic", "phien am", "phiên âm"
    )
    private val CONTEXT_HEADERS = setOf(
        "context", "context sentence", "contextsentence", "example", "sentence",
        "vi du", "ví dụ", "cau vi du", "câu ví dụ"
    )

    private val IPA_VALUE_REGEX = Regex("""^[/\[].+[/\]]$""")

    fun parseStream(
        inputStream: InputStream,
        fileName: String? = null
    ): Result<VocabCsvParseResult> = runCatching {
        val bytes = readStreamBounded(inputStream, MAX_FILE_BYTES)
        val raw = String(bytes, StandardCharsets.UTF_8)
        parse(raw, fileName = fileName)
    }

    fun parse(
        rawContent: String,
        fileName: String? = null
    ): VocabCsvParseResult {
        val content = if (rawContent.startsWith(UTF8_BOM)) rawContent.substring(1) else rawContent
        if (content.isBlank()) {
            return VocabCsvParseResult(
                items = emptyList(),
                invalidRowCount = 0,
                detectedDelimiter = ',',
                hadHeader = false
            )
        }

        val delimiter = detectDelimiter(content, fileName)
        val rows = parseDelimitedRows(content, delimiter)
            .filter { row -> row.any { it.isNotBlank() } }

        if (rows.isEmpty()) {
            return VocabCsvParseResult(
                items = emptyList(),
                invalidRowCount = 0,
                detectedDelimiter = delimiter,
                hadHeader = false
            )
        }

        val headerMapping = detectHeaderMapping(rows.first())
        val dataRows = if (headerMapping != null) rows.drop(1) else rows

        val items = mutableListOf<VocabImportItem>()
        var invalidRowCount = 0

        for (row in dataRows) {
            val mapped = if (headerMapping != null) {
                mapRowWithHeader(row, headerMapping)
            } else {
                mapHeaderlessRow(row)
            }
            if (mapped == null || mapped.word.isBlank() || mapped.meaning.isBlank()) {
                invalidRowCount++
            } else {
                items.add(mapped)
            }
        }

        return VocabCsvParseResult(
            items = items,
            invalidRowCount = invalidRowCount,
            detectedDelimiter = delimiter,
            hadHeader = headerMapping != null
        )
    }

    internal fun detectDelimiter(content: String, fileName: String?): Char {
        if (fileName?.trim()?.lowercase(Locale.ROOT)?.endsWith(".tsv") == true) {
            return '\t'
        }
        val firstLine = content.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        var tabs = 0
        var commas = 0
        var semicolons = 0
        var inQuotes = false
        for (ch in firstLine) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                !inQuotes && ch == '\t' -> tabs++
                !inQuotes && ch == ',' -> commas++
                !inQuotes && ch == ';' -> semicolons++
            }
        }
        return when {
            tabs > commas && tabs >= semicolons && tabs > 0 -> '\t'
            semicolons > commas && semicolons > 0 -> ';'
            else -> ','
        }
    }

    internal fun parseDelimitedRows(content: String, delimiter: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        val length = content.length

        while (i < length) {
            val ch = content[i]
            when {
                inQuotes -> {
                    if (ch == '"') {
                        if (i + 1 < length && content[i + 1] == '"') {
                            field.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        field.append(ch)
                    }
                }
                ch == '"' && field.isBlank() -> {
                    // Cho phép khoảng trắng thừa trước dấu ngoặc kép mở đầu "..."
                    field.setLength(0)
                    inQuotes = true
                }
                ch == delimiter -> {
                    currentRow.add(field.toString())
                    field.setLength(0)
                }
                ch == '\r' -> {
                    currentRow.add(field.toString())
                    field.setLength(0)
                    rows.add(currentRow.toList())
                    currentRow.clear()
                    if (i + 1 < length && content[i + 1] == '\n') {
                        i++
                    }
                }
                ch == '\n' -> {
                    currentRow.add(field.toString())
                    field.setLength(0)
                    rows.add(currentRow.toList())
                    currentRow.clear()
                }
                else -> {
                    field.append(ch)
                }
            }
            i++
        }

        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            rows.add(currentRow.toList())
        }
        return rows
    }

    private data class ColumnMapping(
        val wordIdx: Int,
        val meaningIdx: Int,
        val ipaIdx: Int = -1,
        val contextIdx: Int = -1
    )

    private fun detectHeaderMapping(firstRow: List<String>): ColumnMapping? {
        if (firstRow.size < 2) return null
        val normalized = firstRow.map { it.trim().lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ") }
        val wordIdx = normalized.indexOfFirst { it in WORD_HEADERS }
        val meaningIdx = normalized.indexOfFirst { it in MEANING_HEADERS }
        if (wordIdx < 0 || meaningIdx < 0 || wordIdx == meaningIdx) return null
        val ipaIdx = normalized.indexOfFirst { it in IPA_HEADERS }
        val contextIdx = normalized.indexOfFirst { it in CONTEXT_HEADERS }
        return ColumnMapping(
            wordIdx = wordIdx,
            meaningIdx = meaningIdx,
            ipaIdx = ipaIdx,
            contextIdx = contextIdx
        )
    }

    private fun mapRowWithHeader(row: List<String>, mapping: ColumnMapping): VocabImportItem? {
        val word = row.getOrNull(mapping.wordIdx)?.trim().orEmpty()
        val meaning = row.getOrNull(mapping.meaningIdx)?.trim().orEmpty()
        if (word.isEmpty() || meaning.isEmpty()) return null
        val ipa = if (mapping.ipaIdx >= 0) row.getOrNull(mapping.ipaIdx)?.trim().orEmpty() else ""
        val context = if (mapping.contextIdx >= 0) row.getOrNull(mapping.contextIdx)?.trim().orEmpty() else ""
        return VocabImportItem(
            word = word,
            meaning = meaning,
            ipa = ipa,
            contextSentence = context
        )
    }

    private fun mapHeaderlessRow(row: List<String>): VocabImportItem? {
        if (row.size < 2) return null
        val c0 = row[0].trim()
        val c1 = row[1].trim()
        val c2 = row.getOrNull(2)?.trim().orEmpty()
        val c3 = row.getOrNull(3)?.trim().orEmpty()
        return when {
            row.size == 2 -> VocabImportItem(word = c0, meaning = c1)
            row.size == 3 -> {
                if (looksLikeIpa(c1) && c2.isNotBlank()) {
                    VocabImportItem(word = c0, meaning = c2, ipa = c1)
                } else if (looksLikeIpa(c2)) {
                    VocabImportItem(word = c0, meaning = c1, ipa = c2)
                } else {
                    VocabImportItem(word = c0, meaning = c1, contextSentence = c2)
                }
            }
            else -> {
                // Hỗ trợ cả (word, ipa, meaning, context), (word, meaning, ipa, context),
                // và không gán nhầm cột 3 vào ipa nếu cột 3 không phải phiên âm IPA.
                when {
                    looksLikeIpa(c1) && c2.isNotBlank() ->
                        VocabImportItem(word = c0, meaning = c2, ipa = c1, contextSentence = c3)
                    looksLikeIpa(c2) ->
                        VocabImportItem(word = c0, meaning = c1, ipa = c2, contextSentence = c3)
                    else -> {
                        val combinedContext = listOf(c2, c3).filter { it.isNotBlank() }.joinToString(" — ")
                        VocabImportItem(word = c0, meaning = c1, ipa = "", contextSentence = combinedContext)
                    }
                }
            }
        }
    }

    private fun looksLikeIpa(value: String): Boolean {
        val trimmed = value.trim()
        return trimmed.length >= 3 && IPA_VALUE_REGEX.matches(trimmed)
    }

    private fun readStreamBounded(inputStream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = inputStream.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) {
                throw IllegalArgumentException(
                    "File từ vựng quá lớn (tối đa ${maxBytes / (1024 * 1024)} MB)."
                )
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
