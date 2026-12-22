package com.smartscan.reader.domain.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import com.smartscan.reader.domain.scanner.ImageSize
import com.smartscan.reader.domain.scanner.PdfQualityPreset
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class LongImagePageRect(
    val pageIndex: Int,
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int
)

data class LongImageLayout(
    val totalWidth: Int,
    val totalHeight: Int,
    val dividerHeightPx: Int,
    val pageRects: List<LongImagePageRect>,
    val truncatedPageCount: Int
)

data class LongImageExportResult(
    val file: File,
    val pageCount: Int,
    val truncatedPageCount: Int,
    val width: Int,
    val height: Int
)

data class GallerySaveResult(
    val savedCount: Int,
    val displayFolder: String
)

/**
 * Thuật toán thuần Kotlin tính bố cục ghép ảnh dài (`Long Image`) an toàn bộ nhớ:
 * - Tối đa 15 trang / 1 ảnh dài.
 * - Tổng chiều cao không vượt trần ~16.000 px và tổng điểm ảnh không vượt trần chống OOM (~16 MP).
 * - Có dải ngăn mảnh giữa các trang giúp đọc hóa đơn / hợp đồng rõ ràng trên Zalo.
 */
object LongImageLayoutCalculator {
    const val MAX_PAGES_PER_LONG_IMAGE = 15
    const val MAX_TOTAL_HEIGHT_PX = 16_000
    const val MAX_TOTAL_PIXELS = 16_000_000L
    const val DEFAULT_TARGET_WIDTH_PX = 1240
    const val MIN_TARGET_WIDTH_PX = 360
    const val DEFAULT_DIVIDER_PX = 10

    fun preferredWidthFor(preset: PdfQualityPreset): Int = when (preset) {
        PdfQualityPreset.COMPACT -> 1080
        PdfQualityPreset.STANDARD -> 1240
        PdfQualityPreset.HIGH -> 1440
    }

    fun calculateLayout(
        pageSizes: List<ImageSize>,
        preferredWidthPx: Int = DEFAULT_TARGET_WIDTH_PX,
        maxTotalHeightPx: Int = MAX_TOTAL_HEIGHT_PX,
        maxPages: Int = MAX_PAGES_PER_LONG_IMAGE,
        dividerPx: Int = DEFAULT_DIVIDER_PX,
        maxTotalPixels: Long = MAX_TOTAL_PIXELS
    ): LongImageLayout {
        require(pageSizes.isNotEmpty()) { "Cần ít nhất 1 trang ảnh để ghép ảnh dài." }

        val safeMaxPages = maxPages.coerceAtLeast(1)
        val effectivePages = pageSizes.take(safeMaxPages)
        val truncated = (pageSizes.size - effectivePages.size).coerceAtLeast(0)
        val safeDivider = if (effectivePages.size > 1) dividerPx.coerceIn(0, 48) else 0
        val totalDividers = max(0, effectivePages.size - 1) * safeDivider
        val safeMaxHeight = maxTotalHeightPx.coerceAtLeast(effectivePages.size * 64 + totalDividers)

        val maxNaturalWidth = effectivePages.maxOf { it.width.coerceAtLeast(1) }
        var targetWidth = min(
            preferredWidthPx.coerceIn(MIN_TARGET_WIDTH_PX, 2480),
            maxNaturalWidth.coerceAtLeast(1)
        ).coerceAtLeast(min(MIN_TARGET_WIDTH_PX, maxNaturalWidth.coerceAtLeast(1)))

        val aspectSum = effectivePages.sumOf { size ->
            size.height.coerceAtLeast(1).toDouble() / size.width.coerceAtLeast(1).toDouble()
        }

        // Giới hạn theo chiều cao tối đa: width * aspectSum + totalDividers <= safeMaxHeight
        val availableContentHeight = (safeMaxHeight - totalDividers).coerceAtLeast(effectivePages.size)
        val maxWidthByHeight = if (aspectSum > 0.0) {
            (availableContentHeight.toDouble() / aspectSum).toInt().coerceAtLeast(1)
        } else {
            targetWidth
        }
        if (targetWidth > maxWidthByHeight) {
            targetWidth = maxWidthByHeight
        }

        // Giới hạn thêm theo tổng số pixel (width * totalHeight <= maxTotalPixels) để bảo đảm không OOM.
        val safeMaxPixels = maxTotalPixels.coerceAtLeast(250_000L)
        val estimatedTotalHeight = (targetWidth * aspectSum).roundToInt() + totalDividers
        if (targetWidth.toLong() * estimatedTotalHeight.toLong() > safeMaxPixels && aspectSum > 0.0) {
            // x * (x * aspectSum + totalDividers) <= safeMaxPixels -> x <= sqrt(safeMaxPixels / aspectSum)
            val widthByPixels = sqrt(safeMaxPixels.toDouble() / aspectSum).toInt().coerceAtLeast(1)
            targetWidth = min(targetWidth, widthByPixels)
        }
        targetWidth = targetWidth.coerceAtLeast(1)

        val rects = ArrayList<LongImagePageRect>(effectivePages.size)
        var cursorY = 0
        effectivePages.forEachIndexed { idx, size ->
            val rawH = (size.height.coerceAtLeast(1).toDouble() * targetWidth / size.width.coerceAtLeast(1).toDouble())
                .roundToInt()
                .coerceAtLeast(1)
            val remainingPagesAfter = effectivePages.size - 1 - idx
            val reservedBelow = remainingPagesAfter * (1 + safeDivider)
            val maxAllowedHere = (safeMaxHeight - cursorY - reservedBelow).coerceAtLeast(1)
            val clampedH = min(rawH, maxAllowedHere)
            rects.add(
                LongImagePageRect(
                    pageIndex = idx,
                    left = 0,
                    top = cursorY,
                    width = targetWidth,
                    height = clampedH
                )
            )
            cursorY += clampedH
            if (idx < effectivePages.lastIndex) {
                cursorY += safeDivider
            }
        }

        return LongImageLayout(
            totalWidth = targetWidth,
            totalHeight = cursorY.coerceAtMost(safeMaxHeight).coerceAtLeast(1),
            dividerHeightPx = safeDivider,
            pageRects = rects,
            truncatedPageCount = truncated
        )
    }
}

/**
 * Bộ xuất ảnh JPG ra Thư viện ảnh thiết bị (`MediaStore`, `Pictures/SmartScanReader`)
 * và ghép nhiều trang thành 1 Ảnh dài (`Long Image`) tiện gửi qua Zalo.
 */
class ImageGalleryExporter(
    private val context: Context? = null
) {
    fun saveImageFileToGallery(
        sourceFile: File,
        displayBaseName: String,
        asJpeg: Boolean = true,
        jpegQuality: Int = 92
    ): Result<Uri> = runCatching {
        val appContext = requireNotNull(context) { "Thiếu Context để lưu ảnh vào Thư viện." }
        require(sourceFile.exists() && sourceFile.length() > 0L) {
            "Không tìm thấy tệp ảnh nguồn: ${sourceFile.name}"
        }

        val isSourceJpeg = sourceFile.extension.equals("jpg", ignoreCase = true) ||
            sourceFile.extension.equals("jpeg", ignoreCase = true)
        val saveAsJpg = asJpeg || isSourceJpeg
        val ext = if (saveAsJpg) "jpg" else "png"
        val mimeType = if (saveAsJpg) "image/jpeg" else "image/png"
        val fileName = ExportFileNameHelper.buildSafeFileName(
            documentTitle = displayBaseName,
            suffix = "",
            extension = ext
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, GALLERY_RELATIVE_PATH)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values)
                ?: error("Không thể tạo tệp ảnh trong Thư viện (MediaStore).")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    writeSourceImageToStream(
                        sourceFile = sourceFile,
                        saveAsJpg = saveAsJpg,
                        isSourceJpeg = isSourceJpeg,
                        jpegQuality = jpegQuality,
                        out = out
                    )
                    out.flush()
                } ?: error("Không thể mở luồng ghi vào Thư viện ảnh.")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                uri
            } catch (err: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw err
            }
        } else {
            @Suppress("DEPRECATION")
            val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val targetDir = File(picturesDir, GALLERY_SUBFOLDER).apply { mkdirs() }
            require(targetDir.exists() && targetDir.canWrite()) {
                "Không có quyền ghi vào Thư viện ảnh trên Android 8–9. Hãy dùng nút Chia sẻ ảnh."
            }
            var targetFile = File(targetDir, fileName)
            if (targetFile.exists()) {
                val uniqueName = ExportFileNameHelper.buildSafeFileName(
                    documentTitle = displayBaseName,
                    suffix = "_${System.currentTimeMillis() % 100000}",
                    extension = ext
                )
                targetFile = File(targetDir, uniqueName)
            }
            FileOutputStream(targetFile).use { out ->
                writeSourceImageToStream(
                    sourceFile = sourceFile,
                    saveAsJpg = saveAsJpg,
                    isSourceJpeg = isSourceJpeg,
                    jpegQuality = jpegQuality,
                    out = out
                )
                out.flush()
                runCatching { out.fd.sync() }
            }
            MediaScannerConnection.scanFile(
                appContext,
                arrayOf(targetFile.absolutePath),
                arrayOf(mimeType),
                null
            )
            Uri.fromFile(targetFile)
        }
    }

    fun savePagesToGallery(
        imageFiles: List<File>,
        documentTitle: String,
        singlePageNumber: Int? = null,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<GallerySaveResult> = runCatching {
        require(imageFiles.isNotEmpty()) { "Không có trang ảnh nào để lưu vào Thư viện." }
        val total = imageFiles.size
        var savedCount = 0
        imageFiles.forEachIndexed { idx, file ->
            val pageSuffix = if (singlePageNumber != null) {
                "_trang_$singlePageNumber"
            } else if (total > 1) {
                "_trang_${(idx + 1).toString().padStart(2, '0')}"
            } else {
                ""
            }
            saveImageFileToGallery(
                sourceFile = file,
                displayBaseName = "${documentTitle.trim().ifBlank { "SmartScan" }}$pageSuffix",
                asJpeg = true,
                jpegQuality = 92
            ).getOrThrow()
            savedCount++
            onProgress(savedCount, total)
        }
        GallerySaveResult(
            savedCount = savedCount,
            displayFolder = GALLERY_RELATIVE_PATH
        )
    }

    /**
     * Nối dọc danh sách trang thành 1 Ảnh dài (`Long Image`) định dạng JPG sắc nét, an toàn bộ nhớ.
     */
    fun buildLongImage(
        imageFiles: List<File>,
        outputFile: File,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<LongImageExportResult> = runCatching {
        require(imageFiles.isNotEmpty()) { "Cần ít nhất 1 trang để ghép ảnh dài." }
        val cappedFiles = imageFiles.take(LongImageLayoutCalculator.MAX_PAGES_PER_LONG_IMAGE)
        cappedFiles.forEach { file ->
            require(file.exists() && file.length() > 0L) {
                "Không tìm thấy ảnh trang: ${file.name}"
            }
        }

        val pageSizes = cappedFiles.map { file ->
            val size = ImageFilterProcessor.readImageSize(file)
            if (size.width > 0 && size.height > 0) size else ImageSize(1200, 1697)
        }
        val layout = LongImageLayoutCalculator.calculateLayout(
            pageSizes = pageSizes,
            preferredWidthPx = LongImageLayoutCalculator.preferredWidthFor(qualityPreset),
            maxPages = LongImageLayoutCalculator.MAX_PAGES_PER_LONG_IMAGE
        )
        val truncatedCount = (imageFiles.size - cappedFiles.size).coerceAtLeast(0)

        val resultBitmap = Bitmap.createBitmap(
            layout.totalWidth,
            layout.totalHeight,
            Bitmap.Config.ARGB_8888
        )
        try {
            val canvas = Canvas(resultBitmap)
            canvas.drawColor(Color.WHITE)

            val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val dividerPaint = Paint().apply {
                color = Color.rgb(226, 232, 240)
                style = Paint.Style.FILL
            }
            val dividerLinePaint = Paint().apply {
                color = Color.rgb(196, 205, 218)
                strokeWidth = 1.5f
            }

            layout.pageRects.forEachIndexed { idx, rect ->
                val pageFile = cappedFiles[idx]
                val decodeMaxDim = max(rect.width, rect.height).coerceIn(600, 2480)
                val pageBitmap = ImageFilterProcessor.decodeSampledBitmap(pageFile, maxDimension = decodeMaxDim)
                try {
                    val dst = Rect(rect.left, rect.top, rect.left + rect.width, rect.top + rect.height)
                    canvas.drawBitmap(pageBitmap, null, dst, drawPaint)
                } finally {
                    if (!pageBitmap.isRecycled) pageBitmap.recycle()
                }
                if (idx < layout.pageRects.lastIndex && layout.dividerHeightPx > 0) {
                    val divTop = (rect.top + rect.height).toFloat()
                    val divBottom = divTop + layout.dividerHeightPx
                    canvas.drawRect(0f, divTop, layout.totalWidth.toFloat(), divBottom, dividerPaint)
                    val midY = (divTop + divBottom) / 2f
                    canvas.drawLine(0f, midY, layout.totalWidth.toFloat(), midY, dividerLinePaint)
                }
                onProgress(idx + 1, layout.pageRects.size)
            }

            val jpegQuality = when (qualityPreset) {
                PdfQualityPreset.COMPACT -> 84
                PdfQualityPreset.STANDARD -> 90
                PdfQualityPreset.HIGH -> 94
            }
            ImageFilterProcessor.writeBitmapAtomically(
                bitmap = resultBitmap,
                destinationFile = outputFile,
                jpegQuality = jpegQuality
            )
            LongImageExportResult(
                file = outputFile,
                pageCount = layout.pageRects.size,
                truncatedPageCount = truncatedCount,
                width = layout.totalWidth,
                height = layout.totalHeight
            )
        } finally {
            if (!resultBitmap.isRecycled) resultBitmap.recycle()
        }
    }

    private fun writeSourceImageToStream(
        sourceFile: File,
        saveAsJpg: Boolean,
        isSourceJpeg: Boolean,
        jpegQuality: Int,
        out: java.io.OutputStream
    ) {
        if ((saveAsJpg && isSourceJpeg) || (!saveAsJpg && sourceFile.extension.equals("png", ignoreCase = true))) {
            sourceFile.inputStream().use { input -> input.copyTo(out) }
            return
        }
        val bitmap = ImageFilterProcessor.decodeSampledBitmap(
            file = sourceFile,
            maxDimension = ImageFilterProcessor.SAFE_ORIGINAL_MAX_DIMENSION
        )
        try {
            val format = if (saveAsJpg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
            val quality = if (saveAsJpg) jpegQuality.coerceIn(70, 100) else 100
            check(bitmap.compress(format, quality, out)) {
                "Không thể chuyển đổi định dạng ảnh khi lưu vào Thư viện."
            }
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    companion object {
        const val GALLERY_SUBFOLDER = "SmartScanReader"
        val GALLERY_RELATIVE_PATH: String = "${Environment.DIRECTORY_PICTURES}/$GALLERY_SUBFOLDER"
    }
}
