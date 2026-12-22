package com.smartscan.reader.domain.export

import java.io.File
import java.nio.charset.StandardCharsets

object PlainTextExporter {
    fun buildTextContent(
        documentTitle: String,
        pages: List<ExportPageData>
    ): String {
        val hasAnyTranslation = pages.any { page ->
            page.paragraphs.any { ExportTranslationHelper.resolveParagraphTranslation(it) != null }
        }
        val sb = StringBuilder()
        sb.append(documentTitle.trim().ifBlank { "SmartScan Document" }).append("\n")
        sb.append("=".repeat(40)).append("\n\n")

        pages.forEach { exportPage ->
            if (exportPage.paragraphs.isEmpty()) return@forEach
            sb.append("--- Trang ${exportPage.page.pageIndex + 1} ---\n\n")
            exportPage.paragraphs.forEachIndexed { idx, item ->
                sb.append(item.paragraph.text.trim()).append("\n")
                val vi = ExportTranslationHelper.resolveParagraphTranslation(item)
                if (hasAnyTranslation && !vi.isNullOrEmpty()) {
                    sb.append("[VI] ").append(vi).append("\n")
                }
                if (idx < exportPage.paragraphs.lastIndex) {
                    sb.append("\n")
                }
            }
            sb.append("\n\n")
        }
        return sb.toString().trimEnd() + "\n"
    }

    fun exportToFile(
        documentTitle: String,
        pages: List<ExportPageData>,
        outputDir: File
    ): Result<File> = runCatching {
        val totalParagraphs = pages.sumOf { it.paragraphs.size }
        require(totalParagraphs > 0) {
            "Chưa có văn bản OCR nào. Hãy chạy OCR trước khi xuất file Text."
        }
        if (!outputDir.exists()) {
            outputDir.mkdirs()
        }
        val fileName = ExportFileNameHelper.buildSafeFileName(
            documentTitle = documentTitle,
            suffix = ExportFormat.PLAIN_TEXT.fileSuffix,
            extension = ExportFormat.PLAIN_TEXT.extension
        )
        val outFile = File(outputDir, fileName)
        val content = buildTextContent(documentTitle, pages)
        outFile.writeBytes(content.toByteArray(StandardCharsets.UTF_8))
        outFile
    }
}
