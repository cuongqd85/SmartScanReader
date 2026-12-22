package com.smartscan.reader.domain.scanner

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.smartscan.reader.data.repository.ImportedPdfResult
import com.smartscan.reader.data.repository.RenderedPageData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

class PdfImportHelper(
    private val context: Context
) {
    /**
     * Sao chép PDF từ SAF Uri vào bộ nhớ nội bộ `files/documents/<docId>/document.pdf`,
     * sau đó dùng PdfRenderer render từng trang ra ảnh JPEG chất lượng cao (92%) trong `pages/`
     * để tối ưu dung lượng (~60% nhẹ hơn PNG) mà vẫn giữ nét chữ sắc sảo cho OCR.
     */
    suspend fun importPdf(
        sourceUri: Uri,
        documentId: String,
        documentDir: File,
        maxRenderDimension: Int = DEFAULT_MAX_RENDER_DIMENSION,
        jpegQuality: Int = DEFAULT_IMPORT_JPEG_QUALITY,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): ImportedPdfResult = withContext(Dispatchers.IO) {
        val pagesDir = File(documentDir, "pages").apply { mkdirs() }
        val originalsDir = File(pagesDir, "originals").apply { mkdirs() }
        val targetPdf = File(documentDir, "document.pdf")
        val safeQuality = jpegQuality.coerceIn(70, 100)

        try {
            val resolvedTitle = resolveDisplayName(context.contentResolver, sourceUri)
                ?.removeSuffixIgnoreCase(".pdf")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "Tài liệu PDF"

            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(targetPdf).use { output ->
                    input.copyTo(output)
                    output.flush()
                }
            } ?: error("Không thể mở file PDF đã chọn")

            check(targetPdf.exists() && targetPdf.length() > 0L) {
                "File PDF đã chọn rỗng hoặc không hợp lệ"
            }

            val renderedPages = mutableListOf<RenderedPageData>()
            ParcelFileDescriptor.open(targetPdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val total = renderer.pageCount
                    check(total > 0) { "File PDF không có trang nào" }

                    for (index in 0 until total) {
                        onProgress(index + 1, total)
                        renderer.openPage(index).use { pdfPage ->
                            val scale = calculateRenderScale(
                                width = pdfPage.width,
                                height = pdfPage.height,
                                maxDimension = maxRenderDimension
                            )
                            val targetW = (pdfPage.width * scale).roundToInt().coerceAtLeast(1)
                            val targetH = (pdfPage.height * scale).roundToInt().coerceAtLeast(1)
                            val bitmap = Bitmap.createBitmap(
                                targetW,
                                targetH,
                                Bitmap.Config.ARGB_8888
                            )
                            try {
                                // Tô nền trắng trước khi render để vùng trong suốt của PDF không bị đen.
                                Canvas(bitmap).drawColor(Color.WHITE)
                                pdfPage.render(
                                    bitmap,
                                    null,
                                    null,
                                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                                )

                                val pageId = UUID.randomUUID().toString()
                                val fileName = buildPageFileName(pageId)
                                val originalFile = File(originalsDir, fileName)
                                ImageFilterProcessor.writeBitmapAtomically(
                                    bitmap = bitmap,
                                    destinationFile = originalFile,
                                    jpegQuality = safeQuality
                                )

                                // Khử nhân đôi khi import bản gốc: trỏ imagePath & originalImagePath cùng 1 file duy nhất.
                                renderedPages += RenderedPageData(
                                    pageId = pageId,
                                    pageIndex = index,
                                    imagePath = originalFile.absolutePath,
                                    originalImagePath = originalFile.absolutePath,
                                    width = targetW,
                                    height = targetH
                                )
                            } finally {
                                if (!bitmap.isRecycled) bitmap.recycle()
                            }
                        }
                    }
                }
            }

            ImportedPdfResult(
                documentId = documentId,
                title = resolvedTitle,
                pdfPath = targetPdf.absolutePath,
                pages = renderedPages
            )
        } catch (e: Throwable) {
            documentDir.deleteRecursively()
            throw e
        }
    }

    /**
     * Render các trang từ một file PDF bất kỳ ra danh sách ảnh JPEG tạm để chèn vào tài liệu đang mở.
     */
    suspend fun renderPdfToTempJpegFiles(
        sourceUri: Uri,
        tempDir: File,
        maxRenderDimension: Int = DEFAULT_MAX_RENDER_DIMENSION,
        jpegQuality: Int = DEFAULT_IMPORT_JPEG_QUALITY,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): List<File> = withContext(Dispatchers.IO) {
        if (!tempDir.exists()) tempDir.mkdirs()
        val tempPdf = File(tempDir, "source_${UUID.randomUUID().toString().take(8)}.pdf")
        val safeQuality = jpegQuality.coerceIn(70, 100)
        val renderedFiles = mutableListOf<File>()
        try {
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(tempPdf).use { output ->
                    input.copyTo(output)
                    output.flush()
                }
            } ?: error("Không thể mở file PDF đã chọn")
            check(tempPdf.exists() && tempPdf.length() > 0L) {
                "File PDF đã chọn rỗng hoặc không hợp lệ"
            }

            ParcelFileDescriptor.open(tempPdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val total = renderer.pageCount
                    check(total > 0) { "File PDF không có trang nào" }
                    for (index in 0 until total) {
                        onProgress(index + 1, total)
                        renderer.openPage(index).use { pdfPage ->
                            val scale = calculateRenderScale(pdfPage.width, pdfPage.height, maxRenderDimension)
                            val targetW = (pdfPage.width * scale).roundToInt().coerceAtLeast(1)
                            val targetH = (pdfPage.height * scale).roundToInt().coerceAtLeast(1)
                            val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(bitmap).drawColor(Color.WHITE)
                                pdfPage.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val outFile = File(tempDir, "insert_page_${index + 1}.jpg")
                                ImageFilterProcessor.writeBitmapAtomically(bitmap, outFile, jpegQuality = safeQuality)
                                renderedFiles.add(outFile)
                            } finally {
                                if (!bitmap.isRecycled) bitmap.recycle()
                            }
                        }
                    }
                }
            }
            renderedFiles
        } catch (e: Throwable) {
            renderedFiles.forEach { it.delete() }
            throw e
        } finally {
            tempPdf.delete()
        }
    }

    private fun resolveDisplayName(resolver: ContentResolver, uri: Uri): String? {
        return try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun String.removeSuffixIgnoreCase(suffix: String): String {
        return if (endsWith(suffix, ignoreCase = true)) {
            dropLast(suffix.length)
        } else {
            this
        }
    }

    companion object {
        const val DEFAULT_MAX_RENDER_DIMENSION = 1800
        const val DEFAULT_IMPORT_JPEG_QUALITY = 92
        const val IMPORT_IMAGE_EXTENSION = "jpg"

        fun buildPageFileName(pageId: String): String = "$pageId.$IMPORT_IMAGE_EXTENSION"

        fun calculateRenderScale(width: Int, height: Int, maxDimension: Int): Float {
            val longest = max(width, height).coerceAtLeast(1)
            // Phóng to các PDF chuẩn 72dpi lên độ phân giải phù hợp đọc/OCR nhưng vẫn giới hạn RAM.
            return maxDimension.toFloat() / longest.toFloat()
        }
    }
}
