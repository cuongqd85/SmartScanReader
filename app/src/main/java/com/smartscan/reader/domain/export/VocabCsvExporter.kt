package com.smartscan.reader.domain.export

import com.smartscan.reader.data.local.entity.VocabEntity
import java.io.File
import java.nio.charset.StandardCharsets

object VocabCsvExporter {
    const val UTF8_BOM = "\uFEFF"
    const val HEADER = "Word,IPA,Meaning,Context Sentence,Review Count"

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
        val safeName = if (fileName.endsWith(".csv", ignoreCase = true)) fileName else "$fileName.csv"
        val outFile = File(outputDir, safeName)
        val content = buildCsvContent(items)
        outFile.writeBytes(content.toByteArray(StandardCharsets.UTF_8))
        outFile
    }

    internal fun escapeCsvField(raw: String): String {
        val cleaned = raw.replace("\r\n", "\n").replace("\r", "\n")
        val needsQuotes = cleaned.any { it == ',' || it == '"' || it == '\n' }
        if (!needsQuotes) return cleaned
        return "\"${cleaned.replace("\"", "\"\"")}\""
    }
}
