package com.smartscan.reader.domain.export

import com.smartscan.reader.data.local.entity.VocabEntity
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

object VocabCsvExporter {
    const val UTF8_BOM = "\uFEFF"
    const val HEADER = "Word,IPA,Meaning,Context Sentence,Review Count"
    private val FORMULA_PREFIXES = charArrayOf('=', '+', '-', '@', '\t', '\r')
    private val UNSAFE_FILENAME_REGEX = Regex("""[^A-Za-z0-9._\-]""")

    fun buildCsvContent(items: List<VocabEntity>): String {
        val sb = StringBuilder()
        sb.append(UTF8_BOM)
        sb.append(HEADER).append("\r\n")
        for (item in items) {
            sb.append(escapeCsvField(item.word)).append(',')
            sb.append(escapeCsvField(item.ipa)).append(',')
            sb.append(escapeCsvField(item.meaning)).append(',')
            sb.append(escapeCsvField(item.contextSentence)).append(',')
            sb.append(item.reviewCount).append("\r\n")
        }
        return sb.toString()
    }

    fun exportToFile(
        items: List<VocabEntity>,
        outputDir: File,
        fileName: String = "smartscan_vocab_anki.csv"
    ): Result<File> = runCatching {
        require(items.isNotEmpty()) { "Chưa có từ vựng nào để xuất file CSV." }
        if (!outputDir.exists()) {
            outputDir.mkdirs()
        }
        val safeName = sanitizeCsvFileName(fileName)
        val outFile = File(outputDir, safeName)
        val tempFile = File.createTempFile("$safeName.", ".tmp", outputDir)
        val bytes = buildCsvContent(items).toByteArray(StandardCharsets.UTF_8)
        try {
            FileOutputStream(tempFile).use { out ->
                out.write(bytes)
                out.flush()
                runCatching { out.fd.sync() }
            }
            ImageFilterProcessor.replaceFileAtomically(tempFile, outFile)
            outFile
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    internal fun sanitizeCsvFileName(rawFileName: String): String {
        val baseName = rawFileName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
        val withoutExt = if (baseName.endsWith(".csv", ignoreCase = true)) {
            baseName.dropLast(4)
        } else {
            baseName
        }
        val cleanedStem = withoutExt
            .replace(UNSAFE_FILENAME_REGEX, "_")
            .trim('_', '.')
            .ifBlank { "smartscan_vocab_anki" }
        return "$cleanedStem.csv"
    }

    internal fun escapeCsvField(raw: String): String {
        val cleaned = raw.replace("\r\n", "\n").replace("\r", "\n")
        // Chống CSV Formula Injection (Excel / LibreOffice / Google Sheets).
        val neutralized = if (cleaned.isNotEmpty() && cleaned[0] in FORMULA_PREFIXES) {
            "'$cleaned"
        } else {
            cleaned
        }
        val needsQuotes = neutralized.any { it == ',' || it == '"' || it == '\n' }
        if (!needsQuotes) return neutralized
        return "\"${neutralized.replace("\"", "\"\"")}\""
    }
}
