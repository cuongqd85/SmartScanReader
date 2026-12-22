package com.smartscan.reader.data.repository

import com.smartscan.reader.domain.scanner.BookSplitHelper
import com.smartscan.reader.domain.scanner.BookSplitOptions
import com.smartscan.reader.domain.scanner.IdCardComposeOptions
import com.smartscan.reader.domain.scanner.IdCardComposer
import com.smartscan.reader.domain.scanner.ImageAdjustments
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import com.smartscan.reader.domain.scanner.ImageSize
import com.smartscan.reader.domain.scanner.NormalizedQuad
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.scanner.PerspectiveCropEngine
import com.smartscan.reader.domain.scanner.StampBitmapRenderer
import com.smartscan.reader.domain.scanner.StampPlacement
import java.io.File

data class RenderedPageData(
    val pageId: String,
    val pageIndex: Int,
    val imagePath: String,
    val originalImagePath: String,
    val width: Int,
    val height: Int
)

data class ImportedPdfResult(
    val documentId: String,
    val title: String,
    val pdfPath: String,
    val pages: List<RenderedPageData>
)

data class StorageStats(
    val documentCount: Int,
    val totalBytes: Long,
    val exportCacheFileCount: Int = 0,
    val exportCacheBytes: Long = 0L,
    val audioCacheFileCount: Int = 0,
    val audioCacheBytes: Long = 0L
)

interface PageImageProcessor {
    fun renderFilteredPage(originalFile: File, outputFile: File, filter: PageFilter): ImageSize

    fun renderFilteredPage(
        originalFile: File,
        outputFile: File,
        filter: PageFilter,
        maxDimension: Int
    ): ImageSize = renderFilteredPage(originalFile, outputFile, filter)

    fun renderAdjustedPage(
        sourceFile: File,
        outputFile: File,
        adjustments: ImageAdjustments,
        isBlackAndWhiteMode: Boolean = false,
        maxDimension: Int = ImageFilterProcessor.DEFAULT_MAX_DIMENSION
    ): ImageSize = error("Chưa hỗ trợ tinh chỉnh ảnh thủ công trên processor này.")

    fun rotateImageFile(sourceFile: File, destinationFile: File, clockwise: Boolean): ImageSize
    fun readImageSize(file: File): ImageSize
    fun autoDeskewIfNeeded(file: File, outputFile: File = file): Float = 0f
    fun compositeStampOnPage(
        baseFile: File,
        stampFile: File,
        outputFile: File,
        placement: StampPlacement
    ): ImageSize = error("Chưa hỗ trợ đóng dấu/ký tên trên processor này.")

    fun warpPerspectiveFile(
        sourceFile: File,
        quad: NormalizedQuad,
        outputFile: File,
        maxDimension: Int = ImageFilterProcessor.DEFAULT_MAX_DIMENSION,
        rotationQuarterTurns: Int = 0
    ): ImageSize = error("Chưa hỗ trợ cắt 4 góc phối cảnh trên processor này.")

    fun splitBookSpread(
        sourceFile: File,
        firstOutFile: File,
        secondOutFile: File,
        options: BookSplitOptions = BookSplitOptions()
    ): Pair<ImageSize, ImageSize> = error("Chưa hỗ trợ tách đôi trang sách trên processor này.")

    fun composeIdCard(
        frontFile: File,
        backFile: File,
        outputFile: File,
        options: IdCardComposeOptions = IdCardComposeOptions()
    ): ImageSize = error("Chưa hỗ trợ ghép CCCD 2 mặt trên processor này.")
}

object DefaultPageImageProcessor : PageImageProcessor {
    override fun renderFilteredPage(
        originalFile: File,
        outputFile: File,
        filter: PageFilter
    ): ImageSize {
        return ImageFilterProcessor.renderFilteredPage(
            originalFile = originalFile,
            outputFile = outputFile,
            filter = filter,
            maxDimension = ImageFilterProcessor.DEFAULT_MAX_DIMENSION
        )
    }

    override fun renderFilteredPage(
        originalFile: File,
        outputFile: File,
        filter: PageFilter,
        maxDimension: Int
    ): ImageSize {
        return ImageFilterProcessor.renderFilteredPage(
            originalFile = originalFile,
            outputFile = outputFile,
            filter = filter,
            maxDimension = maxDimension
        )
    }

    override fun renderAdjustedPage(
        sourceFile: File,
        outputFile: File,
        adjustments: ImageAdjustments,
        isBlackAndWhiteMode: Boolean,
        maxDimension: Int
    ): ImageSize {
        return ImageFilterProcessor.renderAdjustedPage(
            sourceFile = sourceFile,
            outputFile = outputFile,
            adjustments = adjustments,
            isBlackAndWhiteMode = isBlackAndWhiteMode,
            maxDimension = maxDimension
        )
    }

    override fun rotateImageFile(
        sourceFile: File,
        destinationFile: File,
        clockwise: Boolean
    ): ImageSize {
        return ImageFilterProcessor.rotateImageFile(sourceFile, destinationFile, clockwise)
    }

    override fun readImageSize(file: File): ImageSize {
        return ImageFilterProcessor.readImageSize(file)
    }

    override fun autoDeskewIfNeeded(file: File, outputFile: File): Float {
        return ImageFilterProcessor.autoDeskewFileIfNeeded(file = file, outputFile = outputFile)
    }

    override fun compositeStampOnPage(
        baseFile: File,
        stampFile: File,
        outputFile: File,
        placement: StampPlacement
    ): ImageSize {
        return StampBitmapRenderer.compositeStampOnImageFile(
            baseImageFile = baseFile,
            stampFile = stampFile,
            outputFile = outputFile,
            placement = placement
        )
    }

    override fun warpPerspectiveFile(
        sourceFile: File,
        quad: NormalizedQuad,
        outputFile: File,
        maxDimension: Int,
        rotationQuarterTurns: Int
    ): ImageSize {
        return PerspectiveCropEngine.warpPerspectiveBitmap(
            sourceFile = sourceFile,
            quad = quad,
            outputFile = outputFile,
            maxDimension = maxDimension,
            rotationQuarterTurns = rotationQuarterTurns
        )
    }

    override fun splitBookSpread(
        sourceFile: File,
        firstOutFile: File,
        secondOutFile: File,
        options: BookSplitOptions
    ): Pair<ImageSize, ImageSize> {
        return BookSplitHelper.splitImageFile(
            sourceFile = sourceFile,
            firstOutFile = firstOutFile,
            secondOutFile = secondOutFile,
            options = options
        )
    }

    override fun composeIdCard(
        frontFile: File,
        backFile: File,
        outputFile: File,
        options: IdCardComposeOptions
    ): ImageSize {
        return IdCardComposer.composeToFile(
            frontFile = frontFile,
            backFile = backFile,
            outputFile = outputFile,
            options = options
        )
    }
}
