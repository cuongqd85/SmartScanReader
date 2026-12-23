package com.smartscan.reader.domain.scanner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.Deflater
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Thông tin header JPEG trích xuất thuần Kotlin để phục vụ JPEG Passthrough (`/Filter /DCTDecode`)
 * mà không cần giải mã thành Bitmap.
 */
data class JpegHeaderInfo(
    val width: Int,
    val height: Int,
    val numComponents: Int,
    val bitsPerComponent: Int,
    val exifOrientation: Int = 1
) {
    val isPdfDctCompatible: Boolean
        get() = width > 0 &&
            height > 0 &&
            bitsPerComponent == 8 &&
            (numComponents == 1 || numComponents == 3) &&
            exifOrientation <= 1
}

/**
 * Ảnh đã giải mã ra mảng pixel ARGB để phân tích 1-bit B&W hoặc nén lại JPEG.
 */
data class DecodedRasterImage(
    val pixels: IntArray,
    val width: Int,
    val height: Int
)

/**
 * Mặt nạ alpha 8-bit cho nhãn Watermark tiếng Việt Unicode dùng chung toàn bộ tài liệu PDF (`/SMask`).
 */
data class WatermarkAlphaMask(
    val widthPx: Int,
    val heightPx: Int,
    val alphaBytes: ByteArray,
    val widthPtAtRefFont: Float,
    val heightPtAtRefFont: Float,
    val refFontSizePt: Float
)

/**
 * Giao diện cầu nối xử lý raster ảnh cho [CompactPdfWriter]:
 * mặc định dùng Android `Bitmap`/`Canvas`, đồng thời cho phép kiểm thử toàn diện 100% trên JVM.
 */
interface PdfRasterAdapter {
    fun decodePixels(file: File, maxDimension: Int): DecodedRasterImage
    fun encodeJpeg(pixels: IntArray, width: Int, height: Int, quality: Int): ByteArray
    fun renderWatermarkAlphaMask(
        text: String,
        refFontSizePt: Float,
        maxAlpha: Int
    ): WatermarkAlphaMask? = null
}

object AndroidPdfRasterAdapter : PdfRasterAdapter {
    override fun decodePixels(file: File, maxDimension: Int): DecodedRasterImage {
        val bitmap = ImageFilterProcessor.decodeSampledBitmap(file = file, maxDimension = maxDimension)
        try {
            val w = bitmap.width
            val h = bitmap.height
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            return DecodedRasterImage(pixels = pixels, width = w, height = h)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    override fun encodeJpeg(pixels: IntArray, width: Int, height: Int, quality: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        try {
            val out = ByteArrayOutputStream(max(4096, width * height / 6))
            val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(40, 100), out)
            check(ok) { "Không thể nén ảnh trang sang JPEG." }
            return out.toByteArray()
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    override fun renderWatermarkAlphaMask(
        text: String,
        refFontSizePt: Float,
        maxAlpha: Int
    ): WatermarkAlphaMask? = runCatching {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        // Render ở mật độ 2x để chữ Watermark sắc mịn khi phóng to trên PDF.
        val scale = 2.0f
        val safeRefPt = refFontSizePt.coerceIn(10f, 30f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.LEFT
            textSize = safeRefPt * scale
        }
        val bounds = Rect()
        paint.getTextBounds(clean, 0, clean.length, bounds)
        val measuredW = paint.measureText(clean).coerceAtLeast(bounds.width().toFloat())
        val padPx = (8f * scale).roundToInt().coerceAtLeast(8)
        val bmpW = (measuredW.roundToInt() + padPx * 2).coerceIn(32, 1600)
        val fontMetrics = paint.fontMetrics
        val textH = (fontMetrics.descent - fontMetrics.ascent).coerceAtLeast(safeRefPt * scale)
        val bmpH = (textH.roundToInt() + padPx * 2).coerceIn(20, 320)

        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.TRANSPARENT)
            val baselineY = padPx - fontMetrics.ascent
            canvas.drawText(clean, padPx.toFloat(), baselineY, paint)

            val pixels = IntArray(bmpW * bmpH)
            bitmap.getPixels(pixels, 0, bmpW, 0, 0, bmpW, bmpH)
            val clampedMaxAlpha = maxAlpha.coerceIn(14, 140)
            val alphaBytes = ByteArray(pixels.size) { idx ->
                val rawAlpha = (pixels[idx] ushr 24) and 0xFF
                ((rawAlpha * clampedMaxAlpha + 127) / 255).coerceIn(0, 255).toByte()
            }
            WatermarkAlphaMask(
                widthPx = bmpW,
                heightPx = bmpH,
                alphaBytes = alphaBytes,
                widthPtAtRefFont = bmpW / scale,
                heightPtAtRefFont = bmpH / scale,
                refFontSizePt = safeRefPt
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }.getOrNull()
}

/**
 * Trình ghi PDF chuẩn **PDF 1.6 (ISO 32000-1)** thuần Kotlin siêu nhẹ (0 KB thư viện ngoài):
 * - **JPEG Passthrough (`/Filter /DCTDecode`):** Nhúng thẳng byte JPEG gốc không giải mã/nén lại khi `<= maxBitmapDimension`.
 * - **Nén 1-bit Thực Sự (`/BitsPerComponent 1 /Filter /FlateDecode`):** Đóng gói 8 pixel/byte MSB-first + `Deflater(BEST_COMPRESSION)` cho trang `BW_DOCUMENT`, giảm 60–80% dung lượng và giữ chữ sắc nét tuyệt đối.
 * - **Hỗ trợ đầy đủ `PdfExportOptions`:** Khổ `A4`/`AUTO_FIT`/`LETTER`, lề trắng, số trang vector và Watermark bảo mật chéo.
 * - **Mã hóa mật khẩu AES-128 (`PdfAes128Encryptor`, V=4, R=4, `AESV2`):** Hỗ trợ đặt mật khẩu mở file chuẩn ISO 32000-1 §7.6.3.
 */
class CompactPdfWriter(
    private val defaultMaxBitmapDimension: Int = PdfQualityPreset.HIGH.maxBitmapDimension,
    private val rasterAdapter: PdfRasterAdapter = AndroidPdfRasterAdapter,
    private val fallbackBackend: PdfWriterBackend? = AndroidPdfWriterBackend(defaultMaxBitmapDimension),
    private val secureRandom: SecureRandom = SecureRandom()
) : PdfWriterBackend {

    override fun writePdf(
        imageFiles: List<File>,
        outputTempFile: File,
        marginPt: Float
    ): Int = writePdf(
        imageFiles = imageFiles,
        outputTempFile = outputTempFile,
        marginPt = marginPt,
        maxBitmapDimension = defaultMaxBitmapDimension,
        options = PdfExportOptions()
    )

    override fun writePdf(
        imageFiles: List<File>,
        outputTempFile: File,
        marginPt: Float,
        maxBitmapDimension: Int
    ): Int = writePdf(
        imageFiles = imageFiles,
        outputTempFile = outputTempFile,
        marginPt = marginPt,
        maxBitmapDimension = maxBitmapDimension,
        options = PdfExportOptions()
    )

    override fun writePdf(
        imageFiles: List<File>,
        outputTempFile: File,
        marginPt: Float,
        maxBitmapDimension: Int,
        options: PdfExportOptions
    ): Int {
        require(imageFiles.isNotEmpty()) { "Cần ít nhất 1 trang ảnh để tạo file PDF." }
        return try {
            writeCompactPdfInternal(
                imageFiles = imageFiles,
                outputTempFile = outputTempFile,
                marginPt = marginPt,
                maxBitmapDimension = maxBitmapDimension,
                options = options
            )
        } catch (err: Throwable) {
            // Không bao giờ hạ cấp âm thầm làm mất mật khẩu nếu người dùng bật mã hóa PDF.
            val fallback = fallbackBackend
            if (!options.hasPassword && fallback != null) {
                runCatching { outputTempFile.delete() }
                fallback.writePdf(
                    imageFiles = imageFiles,
                    outputTempFile = outputTempFile,
                    marginPt = marginPt,
                    maxBitmapDimension = maxBitmapDimension,
                    options = options
                )
            } else {
                throw err
            }
        }
    }

    private fun writeCompactPdfInternal(
        imageFiles: List<File>,
        outputTempFile: File,
        marginPt: Float,
        maxBitmapDimension: Int,
        options: PdfExportOptions
    ): Int {
        val safeMaxDim = maxBitmapDimension.coerceIn(320, 4096)
        val jpegQuality = jpegQualityForMaxDimension(safeMaxDim)
        val effectiveMargin = if (options.marginPreset != PdfMarginPreset.NONE) {
            options.marginPreset.marginPt
        } else {
            marginPt.coerceAtLeast(0f)
        }
        val reserveFooterPt = if (options.showPageNumbers) {
            (PdfWatermarkLayout.FOOTER_RESERVED_PT - effectiveMargin).coerceAtLeast(0f)
        } else {
            0f
        }

        val fileId = ByteArray(16).also { secureRandom.nextBytes(it) }
        val encryptor = if (options.hasPassword) {
            PdfAes128Encryptor(
                userPassword = options.cleanUserPassword,
                fileIdBytes = fileId,
                secureRandom = secureRandom
            )
        } else {
            null
        }

        var nextObj = 1
        fun allocateObj(): Int = nextObj++

        val catalogObj = allocateObj() // 1
        val pagesObj = allocateObj()   // 2
        val offsets = HashMap<Int, Long>(imageFiles.size * 3 + 8)

        outputTempFile.parentFile?.mkdirs()
        FileOutputStream(outputTempFile).use { fos ->
            val out = CountingOutputStream(BufferedOutputStream(fos, 32 * 1024))

            // PDF 1.6 Header + 4-byte high-bit binary marker comment (ISO 32000-1 §7.5.2)
            out.writeAscii("%PDF-1.6\n%")
            out.write(byteArrayOf(0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte()))
            out.writeAscii("\n")

            var sharedFontObj: Int? = null
            var sharedWmImgObj: Int? = null
            var sharedWmMaskInfo: WatermarkAlphaMask? = null
            var sharedWmGsObj: Int? = null

            if (options.showPageNumbers) {
                val fObj = allocateObj()
                sharedFontObj = fObj
                writeIndirectObject(
                    out = out,
                    offsets = offsets,
                    objNum = fObj,
                    body = "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"
                )
            }

            if (options.hasWatermark) {
                val wmText = options.cleanWatermarkText
                val refFontPt = 18f
                val alphaMask = rasterAdapter.renderWatermarkAlphaMask(
                    text = wmText,
                    refFontSizePt = refFontPt,
                    maxAlpha = options.watermarkAlpha
                )
                if (alphaMask != null) {
                    val smaskObj = allocateObj()
                    val compressedAlpha = deflateBytes(alphaMask.alphaBytes)
                    val finalAlphaStream = encryptor?.encryptObjectBytes(compressedAlpha, smaskObj)
                        ?: compressedAlpha
                    writeStreamObject(
                        out = out,
                        offsets = offsets,
                        objNum = smaskObj,
                        dictEntries = "/Type /XObject /Subtype /Image " +
                            "/Width ${alphaMask.widthPx} /Height ${alphaMask.heightPx} " +
                            "/ColorSpace /DeviceGray /BitsPerComponent 8 /Filter /FlateDecode",
                        streamPayload = finalAlphaStream
                    )

                    // Ảnh màu đồng nhất slate-gray rgb(88, 96, 112) nén Deflate cực nhỏ (~45 byte)
                    val rgbRaw = ByteArray(alphaMask.widthPx * alphaMask.heightPx * 3)
                    var p = 0
                    while (p < rgbRaw.size) {
                        rgbRaw[p] = 88
                        rgbRaw[p + 1] = 96
                        rgbRaw[p + 2] = 112
                        p += 3
                    }
                    val wmObj = allocateObj()
                    val compressedRgb = deflateBytes(rgbRaw)
                    val finalRgbStream = encryptor?.encryptObjectBytes(compressedRgb, wmObj)
                        ?: compressedRgb
                    writeStreamObject(
                        out = out,
                        offsets = offsets,
                        objNum = wmObj,
                        dictEntries = "/Type /XObject /Subtype /Image " +
                            "/Width ${alphaMask.widthPx} /Height ${alphaMask.heightPx} " +
                            "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode " +
                            "/SMask $smaskObj 0 R",
                        streamPayload = finalRgbStream
                    )
                    sharedWmImgObj = wmObj
                    sharedWmMaskInfo = alphaMask
                } else {
                    // Fallback vector PDF text (dùng trên JVM unit test hoặc môi trường không có Android Canvas)
                    if (sharedFontObj == null) {
                        val fObj = allocateObj()
                        sharedFontObj = fObj
                        writeIndirectObject(
                            out = out,
                            offsets = offsets,
                            objNum = fObj,
                            body = "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"
                        )
                    }
                    val gsObj = allocateObj()
                    sharedWmGsObj = gsObj
                    val alphaNorm = (options.watermarkAlpha.coerceIn(14, 140) / 255f)
                    writeIndirectObject(
                        out = out,
                        offsets = offsets,
                        objNum = gsObj,
                        body = "<< /Type /ExtGState /ca ${fmt(alphaNorm)} /CA ${fmt(alphaNorm)} >>"
                    )
                }
            }

            val pageObjNumbers = IntArray(imageFiles.size)
            val totalPages = imageFiles.size

            imageFiles.forEachIndexed { pageIdx, imageFile ->
                val preparedImage = prepareImageXObjectData(
                    imageFile = imageFile,
                    maxDimension = safeMaxDim,
                    jpegQuality = jpegQuality
                )
                val placement = PdfLayoutCalculator.calculatePlacement(
                    imageWidth = preparedImage.width,
                    imageHeight = preparedImage.height,
                    pageSizeMode = options.pageSizeMode,
                    marginPt = effectiveMargin,
                    reserveFooterPt = reserveFooterPt
                )

                val imgObj = allocateObj()
                val contentObj = allocateObj()
                val pageObj = allocateObj()
                pageObjNumbers[pageIdx] = pageObj

                val finalImagePayload = encryptor?.encryptObjectBytes(preparedImage.encodedStream, imgObj)
                    ?: preparedImage.encodedStream
                writeStreamObject(
                    out = out,
                    offsets = offsets,
                    objNum = imgObj,
                    dictEntries = "/Type /XObject /Subtype /Image " +
                        "/Width ${preparedImage.width} /Height ${preparedImage.height} " +
                        "/ColorSpace ${preparedImage.pdfColorSpace} " +
                        "/BitsPerComponent ${preparedImage.bitsPerComponent} " +
                        "/Filter ${preparedImage.pdfFilter}",
                    streamPayload = finalImagePayload
                )

                val contentCommands = buildPageContentStream(
                    placement = placement,
                    pageNumber = pageIdx + 1,
                    totalPages = totalPages,
                    options = options,
                    watermarkMask = sharedWmMaskInfo,
                    useVectorWatermarkFallback = options.hasWatermark && sharedWmImgObj == null
                )
                val rawContentBytes = contentCommands.toByteArray(StandardCharsets.ISO_8859_1)
                val compressedContent = deflateBytes(rawContentBytes)
                val finalContentPayload = encryptor?.encryptObjectBytes(compressedContent, contentObj)
                    ?: compressedContent
                writeStreamObject(
                    out = out,
                    offsets = offsets,
                    objNum = contentObj,
                    dictEntries = "/Filter /FlateDecode",
                    streamPayload = finalContentPayload
                )

                val resourcesDict = buildString {
                    append("<< ")
                    append("/XObject << /Im0 $imgObj 0 R")
                    if (sharedWmImgObj != null) {
                        append(" /Wm0 $sharedWmImgObj 0 R")
                    }
                    append(" >>")
                    if (sharedFontObj != null) {
                        append(" /Font << /F1 $sharedFontObj 0 R >>")
                    }
                    if (sharedWmGsObj != null) {
                        append(" /ExtGState << /GS1 $sharedWmGsObj 0 R >>")
                    }
                    append(" >>")
                }

                writeIndirectObject(
                    out = out,
                    offsets = offsets,
                    objNum = pageObj,
                    body = "<< /Type /Page /Parent $pagesObj 0 R " +
                        "/MediaBox [0 0 ${placement.pageWidth} ${placement.pageHeight}] " +
                        "/Resources $resourcesDict " +
                        "/Contents $contentObj 0 R >>"
                )
            }

            val kidsRefs = pageObjNumbers.joinToString(" ") { "$it 0 R" }
            writeIndirectObject(
                out = out,
                offsets = offsets,
                objNum = pagesObj,
                body = "<< /Type /Pages /Kids [$kidsRefs] /Count $totalPages >>"
            )

            writeIndirectObject(
                out = out,
                offsets = offsets,
                objNum = catalogObj,
                body = "<< /Type /Catalog /Pages $pagesObj 0 R >>"
            )

            val infoObj = allocateObj()
            val creationDateStr = formatPdfDate(System.currentTimeMillis())
            val producerText = "SmartScan Reader CompactPdfWriter 2.7"
            val infoBody = if (encryptor != null) {
                val encProducer = PdfAes128Encryptor.toHex(
                    encryptor.encryptObjectBytes(producerText.toByteArray(StandardCharsets.ISO_8859_1), infoObj)
                )
                val encDate = PdfAes128Encryptor.toHex(
                    encryptor.encryptObjectBytes(creationDateStr.toByteArray(StandardCharsets.ISO_8859_1), infoObj)
                )
                "<< /Producer <$encProducer> /CreationDate <$encDate> >>"
            } else {
                "<< /Producer (${escapePdfLiteralString(producerText)}) /CreationDate (${escapePdfLiteralString(creationDateStr)}) >>"
            }
            writeIndirectObject(
                out = out,
                offsets = offsets,
                objNum = infoObj,
                body = infoBody
            )

            val encryptObj = if (encryptor != null) {
                val eObj = allocateObj()
                writeIndirectObject(
                    out = out,
                    offsets = offsets,
                    objNum = eObj,
                    body = encryptor.buildEncryptDictionaryBody()
                )
                eObj
            } else {
                null
            }

            val totalObjectSlots = nextObj // 0 .. nextObj - 1
            val xrefOffset = out.bytesWritten
            out.writeAscii("xref\n0 $totalObjectSlots\n")
            // Mỗi dòng trong bảng xref BẮT BUỘC đúng 20 byte theo ISO 32000-1 §7.5.4 ("0000000000 65535 f \n")
            out.writeAscii("0000000000 65535 f \n")
            for (objId in 1 until totalObjectSlots) {
                val objOffset = offsets[objId]
                    ?: error("Thiếu byte offset cho PDF object #$objId")
                val entry = String.format(Locale.US, "%010d 00000 n \n", objOffset)
                out.writeAscii(entry)
            }

            val idHex = PdfAes128Encryptor.toHex(fileId)
            val trailerDict = buildString {
                append("trailer\n<<\n")
                append("/Size ").append(totalObjectSlots).append('\n')
                append("/Root ").append(catalogObj).append(" 0 R\n")
                append("/Info ").append(infoObj).append(" 0 R\n")
                if (encryptObj != null) {
                    append("/Encrypt ").append(encryptObj).append(" 0 R\n")
                }
                append("/ID [<").append(idHex).append("> <").append(idHex).append(">]\n")
                append(">>\n")
                append("startxref\n")
                append(xrefOffset).append('\n')
                append("%%EOF\n")
            }
            out.writeAscii(trailerDict)
            out.flush()
            runCatching { fos.fd.sync() }
        }
        return imageFiles.size
    }

    private data class PreparedPdfImage(
        val width: Int,
        val height: Int,
        val pdfColorSpace: String,
        val bitsPerComponent: Int,
        val pdfFilter: String,
        val encodedStream: ByteArray
    )

    private fun prepareImageXObjectData(
        imageFile: File,
        maxDimension: Int,
        jpegQuality: Int
    ): PreparedPdfImage {
        val ext = imageFile.extension.lowercase(Locale.ROOT)
        val isJpegExt = ext == "jpg" || ext == "jpeg"
        if (isJpegExt) {
            val header = parseJpegHeader(imageFile)
            if (header != null &&
                header.isPdfDctCompatible &&
                max(header.width, header.height) <= maxDimension
            ) {
                // JPEG Passthrough 100%: nhúng nguyên vẹn luồng byte JPEG vào /XObject không re-encode!
                val rawJpegBytes = imageFile.readBytes()
                val colorSpace = if (header.numComponents == 1) "/DeviceGray" else "/DeviceRGB"
                return PreparedPdfImage(
                    width = header.width,
                    height = header.height,
                    pdfColorSpace = colorSpace,
                    bitsPerComponent = 8,
                    pdfFilter = "/DCTDecode",
                    encodedStream = rawJpegBytes
                )
            }
        }

        // Giải mã pixel đã giới hạn theo maxDimension (hỗ trợ resize hoặc nén 1-bit B&W).
        val decoded = rasterAdapter.decodePixels(imageFile, maxDimension)
        require(decoded.width > 0 && decoded.height > 0 && decoded.pixels.size == decoded.width * decoded.height) {
            "Ảnh giải mã không hợp lệ: ${imageFile.name}"
        }

        if (isOneBitMonochromeCandidate(decoded.pixels, decoded.width, decoded.height)) {
            val packed1Bit = pack1BitMonochrome(decoded.pixels, decoded.width, decoded.height)
            val compressed1Bit = deflateBytes(packed1Bit)
            return PreparedPdfImage(
                width = decoded.width,
                height = decoded.height,
                pdfColorSpace = "/DeviceGray",
                bitsPerComponent = 1,
                pdfFilter = "/FlateDecode",
                encodedStream = compressed1Bit
            )
        }

        val reEncodedJpeg = rasterAdapter.encodeJpeg(
            pixels = decoded.pixels,
            width = decoded.width,
            height = decoded.height,
            quality = jpegQuality
        )
        return PreparedPdfImage(
            width = decoded.width,
            height = decoded.height,
            pdfColorSpace = "/DeviceRGB",
            bitsPerComponent = 8,
            pdfFilter = "/DCTDecode",
            encodedStream = reEncodedJpeg
        )
    }

    private fun buildPageContentStream(
        placement: PdfPagePlacement,
        pageNumber: Int,
        totalPages: Int,
        options: PdfExportOptions,
        watermarkMask: WatermarkAlphaMask?,
        useVectorWatermarkFallback: Boolean
    ): String {
        val pageW = placement.pageWidth
        val pageH = placement.pageHeight
        val drawW = (placement.drawRight - placement.drawLeft).coerceAtLeast(1f)
        val drawH = (placement.drawBottom - placement.drawTop).coerceAtLeast(1f)
        val pdfImgX = placement.drawLeft
        val pdfImgY = pageH.toFloat() - placement.drawBottom

        return buildString(512) {
            // 1. Phủ nền trang trắng sạch
            append("q 1 1 1 rg 0 0 ").append(pageW).append(' ').append(pageH).append(" re f Q\n")
            // 2. Vẽ ảnh trang chính /Im0
            append("q ")
                .append(fmt(drawW)).append(" 0 0 ").append(fmt(drawH)).append(' ')
                .append(fmt(pdfImgX)).append(' ').append(fmt(pdfImgY))
                .append(" cm /Im0 Do Q\n")

            // 3. Vẽ Watermark bảo mật chéo (-35°) nếu bật
            if (options.hasWatermark) {
                val points = PdfWatermarkLayout.computeGridPoints(
                    pageWidth = pageW,
                    pageHeight = pageH,
                    text = options.cleanWatermarkText,
                    angleDeg = options.watermarkAngleDeg
                )
                if (points.isNotEmpty()) {
                    if (watermarkMask != null) {
                        points.forEach { pt ->
                            val scaleFactor = pt.fontSizePt / watermarkMask.refFontSizePt.coerceAtLeast(1f)
                            val wmW = watermarkMask.widthPtAtRefFont * scaleFactor
                            val wmH = watermarkMask.heightPtAtRefFont * scaleFactor
                            val cx = pt.xPt
                            val cy = pageH.toFloat() - pt.yPt
                            // Góc Canvas Android (Y hướng xuống) quy đổi sang PDF User Space (Y hướng lên): theta = -angleDeg
                            val theta = -pt.angleDeg * (PI / 180.0)
                            val cosT = cos(theta).toFloat()
                            val sinT = sin(theta).toFloat()
                            val a = wmW * cosT
                            val b = wmW * sinT
                            val c = -wmH * sinT
                            val d = wmH * cosT
                            val e = cx - 0.5f * a - 0.5f * c
                            val f = cy - 0.5f * b - 0.5f * d
                            append("q ")
                                .append(fmt(a)).append(' ').append(fmt(b)).append(' ')
                                .append(fmt(c)).append(' ').append(fmt(d)).append(' ')
                                .append(fmt(e)).append(' ').append(fmt(f))
                                .append(" cm /Wm0 Do Q\n")
                        }
                    } else if (useVectorWatermarkFallback) {
                        val safeAsciiText = escapePdfLiteralString(toWinAnsiFallback(options.cleanWatermarkText))
                        append("q /GS1 gs 0.345 0.376 0.439 rg\n")
                        points.forEach { pt ->
                            val theta = -pt.angleDeg * (PI / 180.0)
                            val cosT = cos(theta).toFloat()
                            val sinT = sin(theta).toFloat()
                            val estHalfW = options.cleanWatermarkText.length * pt.fontSizePt * 0.26f
                            val cx = pt.xPt - estHalfW * cosT
                            val cy = (pageH.toFloat() - pt.yPt) - estHalfW * sinT
                            append("BT /F1 ").append(fmt(pt.fontSizePt)).append(" Tf ")
                                .append(fmt(cosT)).append(' ').append(fmt(sinT)).append(' ')
                                .append(fmt(-sinT)).append(' ').append(fmt(cosT)).append(' ')
                                .append(fmt(cx)).append(' ').append(fmt(cy)).append(" Tm (")
                                .append(safeAsciiText).append(") Tj ET\n")
                        }
                        append("Q\n")
                    }
                }
            }

            // 4. Vẽ số trang chân trang vector sắc nét (VD: "1 / 5")
            if (options.showPageNumbers) {
                val footer = PdfWatermarkLayout.computePageNumberPlacement(
                    pageWidth = pageW,
                    pageHeight = pageH,
                    pageNumber = pageNumber,
                    totalPages = totalPages
                )
                val approxWidth = estimateHelveticaTextWidth(footer.label, footer.fontSizePt)
                val textX = (footer.centerXPt - approxWidth / 2f).coerceAtLeast(4f)
                val textY = (pageH.toFloat() - footer.baselineYPt).coerceAtLeast(4f)
                append("q 0.278 0.333 0.412 rg BT /F1 ")
                    .append(fmt(footer.fontSizePt)).append(" Tf ")
                    .append(fmt(textX)).append(' ').append(fmt(textY))
                    .append(" Td (").append(escapePdfLiteralString(footer.label)).append(") Tj ET Q\n")
            }
        }
    }

    private fun writeIndirectObject(
        out: CountingOutputStream,
        offsets: MutableMap<Int, Long>,
        objNum: Int,
        body: String
    ) {
        offsets[objNum] = out.bytesWritten
        out.writeAscii("$objNum 0 obj\n")
        out.writeAscii(body)
        out.writeAscii("\nendobj\n")
    }

    private fun writeStreamObject(
        out: CountingOutputStream,
        offsets: MutableMap<Int, Long>,
        objNum: Int,
        dictEntries: String,
        streamPayload: ByteArray
    ) {
        offsets[objNum] = out.bytesWritten
        out.writeAscii("$objNum 0 obj\n<< $dictEntries /Length ${streamPayload.size} >>\nstream\n")
        out.write(streamPayload)
        out.writeAscii("\nendstream\nendobj\n")
    }

    private class CountingOutputStream(
        private val delegate: OutputStream
    ) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten += 1L
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len.toLong()
        }

        fun writeAscii(text: String) {
            val bytes = text.toByteArray(StandardCharsets.ISO_8859_1)
            write(bytes, 0, bytes.size)
        }

        override fun flush() = delegate.flush()
        override fun close() = delegate.close()
    }

    companion object {
        const val QUALITY_COMPACT = 72
        const val QUALITY_STANDARD = 82
        const val QUALITY_HIGH = 90

        fun jpegQualityForMaxDimension(maxDimension: Int): Int = when {
            maxDimension <= PdfQualityPreset.COMPACT.maxBitmapDimension -> QUALITY_COMPACT
            maxDimension <= PdfQualityPreset.STANDARD.maxBitmapDimension -> QUALITY_STANDARD
            else -> QUALITY_HIGH
        }

        /**
         * Kiểm tra nhanh xem mảng pixel ARGB có phải là trang tài liệu đen-trắng (`BW_DOCUMENT`)
         * không chứa chữ ký màu / highlight màu hay không.
         */
        fun isOneBitMonochromeCandidate(
            pixels: IntArray,
            width: Int,
            height: Int
        ): Boolean {
            if (width <= 0 || height <= 0 || pixels.size != width * height) return false
            val total = pixels.size
            val step = max(1, total / 65_536)
            var sampled = 0
            var extremeBwCount = 0
            var chromaticCount = 0

            var idx = 0
            while (idx < total) {
                val px = pixels[idx]
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                val maxCh = max(r, max(g, b))
                val minCh = min(r, min(g, b))
                if (maxCh - minCh > 18) {
                    chromaticCount++
                    if (chromaticCount > max(2, sampled / 500)) {
                        // Có chi tiết màu thực sự (chữ ký mực xanh/đỏ, dấu đỏ, highlight vàng...) -> giữ màu JPEG!
                        return false
                    }
                }
                val lum = (r * 77 + g * 150 + b * 29) shr 8
                if (lum <= 90 || lum >= 165) {
                    extremeBwCount++
                }
                sampled++
                idx += step
            }
            if (sampled == 0 || chromaticCount > 0) return false
            return (extremeBwCount.toFloat() / sampled.toFloat()) >= 0.92f
        }

        /**
         * Đóng gói mảng pixel ARGB thành dữ liệu nhị phân 1-bit `/DeviceGray /BitsPerComponent 1`
         * theo chuẩn **ISO 32000-1 §8.9.3**:
         * - 8 pixel / byte theo thứ tự **MSB-first** (bit 7 là pixel bên trái nhất).
         * - Mỗi hàng bắt đầu ở ranh giới byte mới (pad bit `0` ở các bit thừa cuối hàng nếu `width % 8 != 0`).
         * - Bit `0` = Đen (`0.0`), Bit `1` = Trắng (`1.0`).
         */
        fun pack1BitMonochrome(
            pixels: IntArray,
            width: Int,
            height: Int,
            threshold: Int = 140
        ): ByteArray {
            require(width > 0 && height > 0 && pixels.size == width * height) {
                "Kích thước mảng pixel 1-bit không hợp lệ (${width}x$height, size=${pixels.size})."
            }
            val rowBytes = (width + 7) ushr 3
            val packed = ByteArray(rowBytes * height)
            val clampedThreshold = threshold.coerceIn(1, 254)

            for (y in 0 until height) {
                val srcRowOffset = y * width
                val dstRowOffset = y * rowBytes
                var currentByte = 0
                var bitMask = 0x80
                var dstIdx = dstRowOffset

                for (x in 0 until width) {
                    val px = pixels[srcRowOffset + x]
                    val r = (px ushr 16) and 0xFF
                    val g = (px ushr 8) and 0xFF
                    val b = px and 0xFF
                    val lum = (r * 77 + g * 150 + b * 29) shr 8
                    if (lum >= clampedThreshold) {
                        currentByte = currentByte or bitMask
                    }
                    bitMask = bitMask ushr 1
                    if (bitMask == 0) {
                        packed[dstIdx++] = currentByte.toByte()
                        currentByte = 0
                        bitMask = 0x80
                    }
                }
                if (bitMask != 0x80) {
                    packed[dstIdx] = currentByte.toByte()
                }
            }
            return packed
        }

        /**
         * Nén mảng byte bằng zlib (`Deflater.BEST_COMPRESSION`, RFC 1950) tương thích chuẩn PDF `/FlateDecode`.
         */
        fun deflateBytes(raw: ByteArray, level: Int = Deflater.BEST_COMPRESSION): ByteArray {
            val deflater = Deflater(level)
            try {
                deflater.setInput(raw)
                deflater.finish()
                val out = ByteArrayOutputStream(min(raw.size, max(64, raw.size / 4)))
                val buffer = ByteArray(8192)
                while (!deflater.finished()) {
                    val count = deflater.deflate(buffer)
                    if (count > 0) {
                        out.write(buffer, 0, count)
                    } else if (deflater.needsInput()) {
                        break
                    }
                }
                return out.toByteArray()
            } finally {
                deflater.end()
            }
        }

        /**
         * Trình đọc header JPEG thuần Kotlin (không gọi Android BitmapFactory):
         * trích xuất `width`, `height`, `numComponents`, `bitsPerComponent` từ `SOF0`/`SOF1`/`SOF2`
         * và kiểm tra `EXIF Orientation` trong `APP1` để chỉ passthrough khi ảnh đã đúng chiều.
         */
        fun parseJpegHeader(file: File): JpegHeaderInfo? {
            if (!file.exists() || !file.isFile || file.length() < 12L) return null
            return runCatching {
                val maxInspect = min(file.length(), 256L * 1024L).toInt()
                val head = ByteArray(maxInspect)
                file.inputStream().use { ins ->
                    var off = 0
                    while (off < maxInspect) {
                        val r = ins.read(head, off, maxInspect - off)
                        if (r <= 0) break
                        off += r
                    }
                    parseJpegHeaderBytes(head, off)
                }
            }.getOrNull()
        }

        fun parseJpegHeaderBytes(bytes: ByteArray, limit: Int = bytes.size): JpegHeaderInfo? {
            val end = min(limit, bytes.size)
            if (end < 4) return null
            if ((bytes[0].toInt() and 0xFF) != 0xFF || (bytes[1].toInt() and 0xFF) != 0xD8) {
                return null
            }
            var pos = 2
            var exifOrientation = 1

            while (pos + 1 < end) {
                if ((bytes[pos].toInt() and 0xFF) != 0xFF) {
                    pos++
                    continue
                }
                while (pos < end && (bytes[pos].toInt() and 0xFF) == 0xFF) {
                    pos++
                }
                if (pos >= end) break
                val marker = bytes[pos].toInt() and 0xFF
                pos++

                // Standalone markers without payload
                if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) {
                    continue
                }
                // EOI or SOS (start of compressed scan data before SOF -> invalid)
                if (marker == 0xD9 || marker == 0xDA) {
                    break
                }
                if (pos + 1 >= end) break
                val segLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
                if (segLen < 2 || pos + segLen > end) break

                when (marker) {
                    0xE1 -> { // APP1 (EXIF)
                        val parsedOri = parseExifOrientationInApp1(bytes, pos + 2, segLen - 2)
                        if (parsedOri != null) exifOrientation = parsedOri
                    }
                    0xC0, 0xC1, 0xC2 -> { // SOF0 (Baseline DCT), SOF1 (Extended Sequential), SOF2 (Progressive DCT)
                        if (segLen >= 8) {
                            val precision = bytes[pos + 2].toInt() and 0xFF
                            val height = ((bytes[pos + 3].toInt() and 0xFF) shl 8) or (bytes[pos + 4].toInt() and 0xFF)
                            val width = ((bytes[pos + 5].toInt() and 0xFF) shl 8) or (bytes[pos + 6].toInt() and 0xFF)
                            val components = bytes[pos + 7].toInt() and 0xFF
                            return JpegHeaderInfo(
                                width = width,
                                height = height,
                                numComponents = components,
                                bitsPerComponent = precision,
                                exifOrientation = exifOrientation
                            )
                        }
                    }
                    in 0xC3..0xCF -> {
                        // Lossless / Arithmetic / Differential JPEG encodings not supported by standard PDF /DCTDecode
                        if (marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                            return null
                        }
                    }
                }
                pos += segLen
            }
            return null
        }

        private fun parseExifOrientationInApp1(bytes: ByteArray, offset: Int, length: Int): Int? {
            if (length < 14 || offset + length > bytes.size) return null
            // Check "Exif\0\0"
            if (bytes[offset] != 'E'.code.toByte() ||
                bytes[offset + 1] != 'x'.code.toByte() ||
                bytes[offset + 2] != 'i'.code.toByte() ||
                bytes[offset + 3] != 'f'.code.toByte() ||
                bytes[offset + 4].toInt() != 0 ||
                bytes[offset + 5].toInt() != 0
            ) {
                return null
            }
            val tiffStart = offset + 6
            val tiffEnd = offset + length
            val littleEndian = when {
                bytes[tiffStart] == 'I'.code.toByte() && bytes[tiffStart + 1] == 'I'.code.toByte() -> true
                bytes[tiffStart] == 'M'.code.toByte() && bytes[tiffStart + 1] == 'M'.code.toByte() -> false
                else -> return null
            }
            fun readU16(idx: Int): Int {
                if (idx + 1 >= tiffEnd) return -1
                val b0 = bytes[idx].toInt() and 0xFF
                val b1 = bytes[idx + 1].toInt() and 0xFF
                return if (littleEndian) (b1 shl 8) or b0 else (b0 shl 8) or b1
            }
            fun readU32(idx: Int): Int {
                if (idx + 3 >= tiffEnd) return -1
                val b0 = bytes[idx].toInt() and 0xFF
                val b1 = bytes[idx + 1].toInt() and 0xFF
                val b2 = bytes[idx + 2].toInt() and 0xFF
                val b3 = bytes[idx + 3].toInt() and 0xFF
                return if (littleEndian) {
                    (b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0
                } else {
                    (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
                }
            }
            if (readU16(tiffStart + 2) != 0x002A) return null
            val ifd0Rel = readU32(tiffStart + 4)
            if (ifd0Rel < 8) return null
            val ifd0 = tiffStart + ifd0Rel
            val entryCount = readU16(ifd0)
            if (entryCount <= 0 || entryCount > 256) return null
            for (i in 0 until entryCount) {
                val entryPos = ifd0 + 2 + i * 12
                if (entryPos + 11 >= tiffEnd) break
                val tag = readU16(entryPos)
                if (tag == 0x0112) { // Orientation tag
                    val value = readU16(entryPos + 8)
                    return if (value in 1..8) value else 1
                }
            }
            return 1
        }

        private fun fmt(value: Float): String {
            return String.format(Locale.US, "%.3f", value)
                .trimEnd('0')
                .trimEnd('.')
                .ifEmpty { "0" }
        }

        private fun estimateHelveticaTextWidth(text: String, fontSizePt: Float): Float {
            var units = 0f
            for (ch in text) {
                units += when (ch) {
                    ' ' -> 0.278f
                    '/' -> 0.278f
                    in '0'..'9' -> 0.556f
                    else -> 0.52f
                }
            }
            return units * fontSizePt
        }

        private fun escapePdfLiteralString(raw: String): String {
            val sb = StringBuilder(raw.length + 8)
            for (ch in raw) {
                when (ch) {
                    '\\' -> sb.append("\\\\")
                    '(' -> sb.append("\\(")
                    ')' -> sb.append("\\)")
                    '\r' -> sb.append("\\r")
                    '\n' -> sb.append("\\n")
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        private fun toWinAnsiFallback(text: String): String {
            val normalized = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
            val sb = StringBuilder(text.length)
            for (ch in normalized) {
                val type = Character.getType(ch)
                if (type == Character.NON_SPACING_MARK.toInt()) continue
                when (ch) {
                    'Đ' -> sb.append('D')
                    'đ' -> sb.append('d')
                    '•' -> sb.append('-')
                    else -> if (ch.code in 0x20..0x7E) sb.append(ch) else sb.append(' ')
                }
            }
            return sb.toString()
        }

        private fun formatPdfDate(timestampMillis: Long): String {
            val sdf = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            return "D:${sdf.format(Date(timestampMillis))}Z"
        }
    }
}
