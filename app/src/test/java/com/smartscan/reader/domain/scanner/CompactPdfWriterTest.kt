package com.smartscan.reader.domain.scanner

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.Inflater

class CompactPdfWriterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    /**
     * Tạo tệp JPEG Baseline DCT (`SOF0`) hợp lệ ở mức cấu trúc marker để test JPEG Passthrough
     * và trình đọc header `parseJpegHeader` hoàn toàn thuần JVM (không phụ thuộc Skia/Android Bitmap).
     */
    private fun buildSyntheticJpegBytes(
        width: Int,
        height: Int,
        components: Int = 3,
        exifOrientation: Int? = null,
        scanPayloadSize: Int = 1024
    ): ByteArray {
        val out = ByteArrayOutputStream()
        // SOI
        out.write(0xFF)
        out.write(0xD8)

        // Optional APP1 EXIF Orientation segment (little-endian TIFF "II")
        if (exifOrientation != null) {
            val app1Payload = ByteArrayOutputStream()
            app1Payload.write("Exif\u0000\u0000".toByteArray(StandardCharsets.US_ASCII))
            // TIFF header (8 bytes): "II", 0x002A, offset to IFD0 = 8
            app1Payload.write(byteArrayOf('I'.code.toByte(), 'I'.code.toByte(), 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00))
            // IFD0: 1 entry
            app1Payload.write(byteArrayOf(0x01, 0x00))
            // Tag 0x0112 (Orientation), Type 3 (SHORT), Count 1, Value = exifOrientation
            app1Payload.write(
                byteArrayOf(
                    0x12, 0x01,
                    0x03, 0x00,
                    0x01, 0x00, 0x00, 0x00,
                    (exifOrientation and 0xFF).toByte(),
                    ((exifOrientation ushr 8) and 0xFF).toByte(),
                    0x00, 0x00
                )
            )
            // Next IFD offset = 0
            app1Payload.write(byteArrayOf(0x00, 0x00, 0x00, 0x00))
            val body = app1Payload.toByteArray()
            val segLen = body.size + 2
            out.write(0xFF)
            out.write(0xE1)
            out.write((segLen ushr 8) and 0xFF)
            out.write(segLen and 0xFF)
            out.write(body)
        }

        // SOF0 (Baseline DCT)
        val sofLen = 8 + components * 3
        out.write(0xFF)
        out.write(0xC0)
        out.write((sofLen ushr 8) and 0xFF)
        out.write(sofLen and 0xFF)
        out.write(8) // 8 bits per component
        out.write((height ushr 8) and 0xFF)
        out.write(height and 0xFF)
        out.write((width ushr 8) and 0xFF)
        out.write(width and 0xFF)
        out.write(components)
        for (c in 1..components) {
            out.write(c)
            out.write(0x11)
            out.write(0x00)
        }

        // SOS + deterministic pseudo-scan payload
        out.write(0xFF)
        out.write(0xDA)
        out.write(0x00)
        out.write(0x08)
        out.write(byteArrayOf(0x01, 0x01, 0x00, 0x00, 0x3F, 0x00))
        for (i in 0 until scanPayloadSize) {
            // Tránh 0xFF không đi kèm byte 0x00 stuffing
            out.write((i * 37 + 13) % 250)
        }

        // EOI
        out.write(0xFF)
        out.write(0xD9)
        return out.toByteArray()
    }

    private fun inflateBytes(compressed: ByteArray): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count > 0) {
                    out.write(buf, 0, count)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun indexOfSubArray(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    /**
     * Xác minh cấu trúc PDF 1.6 hợp lệ: header `%PDF-1.6`, `startxref` trỏ đúng `xref`,
     * mỗi dòng trong bảng `xref` đúng 20 byte chuẩn ISO 32000-1 §7.5.4 và trỏ chính xác tuyệt đối
     * vào byte đầu tiên của `"<objId> 0 obj\n"`, kết thúc bằng `%%EOF`.
     */
    private fun assertValidPdf16StructureAndXrefOffsets(pdfBytes: ByteArray) {
        val latin1 = String(pdfBytes, StandardCharsets.ISO_8859_1)
        assertTrue("Header must start with %PDF-1.6", latin1.startsWith("%PDF-1.6\n%"))
        assertTrue("Trailer must end with %%EOF", latin1.trimEnd().endsWith("%%EOF"))

        val startXrefMatch = Regex("""startxref\n(\d+)\n%%EOF""").find(latin1)
        assertNotNull("Missing startxref block", startXrefMatch)
        val xrefOffset = startXrefMatch!!.groupValues[1].toInt()
        assertTrue("xrefOffset out of bounds: $xrefOffset", xrefOffset in 16 until pdfBytes.size)
        assertTrue(
            "startxref ($xrefOffset) must point directly to 'xref\\n'",
            latin1.substring(xrefOffset).startsWith("xref\n")
        )

        val xrefSection = latin1.substring(xrefOffset)
        val headerLineEnd = xrefSection.indexOf('\n')
        val subHeaderEnd = xrefSection.indexOf('\n', headerLineEnd + 1)
        val subHeader = xrefSection.substring(headerLineEnd + 1, subHeaderEnd)
        val parts = subHeader.split(' ')
        assertEquals("0", parts[0])
        val totalObjects = parts[1].toInt()
        assertTrue("Expected at least 5 objects", totalObjects >= 5)

        var lineStart = subHeaderEnd + 1
        // Entry 0: free object
        val freeEntry = xrefSection.substring(lineStart, lineStart + 20)
        assertEquals("0000000000 65535 f \n", freeEntry)
        lineStart += 20

        for (objId in 1 until totalObjects) {
            val rawEntry = xrefSection.substring(lineStart, lineStart + 20)
            assertEquals("Each xref entry must be exactly 20 bytes", 20, rawEntry.length)
            assertTrue("Expected in-use entry for obj $objId: '$rawEntry'", rawEntry.endsWith(" 00000 n \n"))
            val byteOffset = rawEntry.substring(0, 10).toInt()
            val expectedObjPrefix = "$objId 0 obj\n"
            val actualAtOffset = latin1.substring(
                byteOffset,
                (byteOffset + expectedObjPrefix.length).coerceAtMost(latin1.length)
            )
            assertEquals(
                "xref offset for object $objId ($byteOffset) did not point to '$expectedObjPrefix'",
                expectedObjPrefix,
                actualAtOffset
            )
            lineStart += 20
        }
        assertTrue(
            "Trailer must follow immediately after xref table",
            xrefSection.substring(lineStart).startsWith("trailer\n<<")
        )
    }

    @Test
    fun jpegPassthroughEmbedsExactRawBytesWithoutDecodingAndBuildsExactXrefTable() {
        val rawJpeg = buildSyntheticJpegBytes(width = 1000, height = 1400, scanPayloadSize = 2048)
        val jpgFile = tempFolder.newFile("page1.jpg").apply { writeBytes(rawJpeg) }
        val outPdf = File(tempFolder.root, "passthrough.pdf")

        var decodeCalled = 0
        var encodeCalled = 0
        val strictAdapter = object : PdfRasterAdapter {
            override fun decodePixels(file: File, maxDimension: Int): DecodedRasterImage {
                decodeCalled++
                error("decodePixels should NOT be called during JPEG passthrough!")
            }

            override fun encodeJpeg(pixels: IntArray, width: Int, height: Int, quality: Int): ByteArray {
                encodeCalled++
                error("encodeJpeg should NOT be called during JPEG passthrough!")
            }
        }

        val writer = CompactPdfWriter(
            defaultMaxBitmapDimension = 1800,
            rasterAdapter = strictAdapter,
            fallbackBackend = null
        )
        val pagesWritten = writer.writePdf(
            imageFiles = listOf(jpgFile),
            outputTempFile = outPdf,
            marginPt = 0f,
            maxBitmapDimension = 1800,
            options = PdfExportOptions()
        )

        assertEquals(1, pagesWritten)
        assertEquals(0, decodeCalled)
        assertEquals(0, encodeCalled)

        val pdfBytes = outPdf.readBytes()
        assertValidPdf16StructureAndXrefOffsets(pdfBytes)

        val pdfText = String(pdfBytes, StandardCharsets.ISO_8859_1)
        assertTrue(pdfText.contains("/Subtype /Image /Width 1000 /Height 1400 /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${rawJpeg.size}"))
        assertTrue(
            "Exact original JPEG byte stream must exist verbatim inside the PDF",
            indexOfSubArray(pdfBytes, rawJpeg) > 0
        )
    }

    @Test
    fun oversizedOrRotatedJpegTriggersDecodeAndReEncodesWithPresetQuality() {
        val largeJpeg = buildSyntheticJpegBytes(width = 2400, height = 3200, scanPayloadSize = 512)
        val rotatedJpeg = buildSyntheticJpegBytes(width = 800, height = 1000, exifOrientation = 6, scanPayloadSize = 512)
        val fLarge = tempFolder.newFile("large.jpg").apply { writeBytes(largeJpeg) }
        val fRotated = tempFolder.newFile("rotated.jpg").apply { writeBytes(rotatedJpeg) }

        val recordedQualities = mutableListOf<Int>()
        val recordedMaxDims = mutableListOf<Int>()
        val fakeAdapter = object : PdfRasterAdapter {
            override fun decodePixels(file: File, maxDimension: Int): DecodedRasterImage {
                recordedMaxDims += maxDimension
                // Trả về ảnh có điểm màu để đi vào nhánh JPEG thay vì 1-bit B&W
                val w = 200
                val h = 280
                val px = IntArray(w * h) { i ->
                    val r = (40 + (i % 180))
                    val g = (80 + (i % 120))
                    val b = 220
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                return DecodedRasterImage(px, w, h)
            }

            override fun encodeJpeg(pixels: IntArray, width: Int, height: Int, quality: Int): ByteArray {
                recordedQualities += quality
                return buildSyntheticJpegBytes(width, height, scanPayloadSize = 300)
            }
        }

        val writer = CompactPdfWriter(rasterAdapter = fakeAdapter, fallbackBackend = null)

        val outCompact = File(tempFolder.root, "compact.pdf")
        writer.writePdf(listOf(fLarge), outCompact, 0f, PdfQualityPreset.COMPACT.maxBitmapDimension, PdfExportOptions())

        val outStandard = File(tempFolder.root, "standard.pdf")
        writer.writePdf(listOf(fRotated), outStandard, 0f, PdfQualityPreset.STANDARD.maxBitmapDimension, PdfExportOptions())

        val outHigh = File(tempFolder.root, "high.pdf")
        writer.writePdf(listOf(fLarge), outHigh, 0f, PdfQualityPreset.HIGH.maxBitmapDimension, PdfExportOptions())

        assertEquals(listOf(1400, 1800, 2480), recordedMaxDims)
        assertEquals(listOf(72, 82, 90), recordedQualities)
        assertValidPdf16StructureAndXrefOffsets(outCompact.readBytes())
        assertValidPdf16StructureAndXrefOffsets(outStandard.readBytes())
    }

    @Test
    fun pack1BitMonochromePacksMsbFirstPadsRowEndAnd1BitPdfIsMuchSmallerThanJpeg() {
        // 1. Kiểm tra đóng gói 10x2 pixel (mỗi hàng 10 bit -> 2 byte/hàng, 6 bit thấp của byte thứ 2 phải pad 0)
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        // Hàng 0: W B W W  B B B W  | W B (pad 000000) -> 0b1011_0001 = 0xB1, 0b1000_0000 = 0x80
        // Hàng 1: B B B B  W W W W  | B W (pad 000000) -> 0b0000_1111 = 0x0F, 0b0100_0000 = 0x40
        val sample10x2 = intArrayOf(
            white, black, white, white, black, black, black, white, white, black,
            black, black, black, black, white, white, white, white, black, white
        )
        val packed = CompactPdfWriter.pack1BitMonochrome(sample10x2, width = 10, height = 2)
        assertArrayEquals(
            byteArrayOf(0xB1.toByte(), 0x80.toByte(), 0x0F.toByte(), 0x40.toByte()),
            packed
        )

        // 2. Tạo trang văn bản BW_DOCUMENT 1200x1700 (nền trắng + các dòng chữ đen + biên xám anti-alias 85/170)
        val w = 1200
        val h = 1700
        val bwPixels = IntArray(w * h) { idx ->
            val y = idx / w
            val x = idx % w
            val isTextLine = (y in 120..1550) && (y % 42 in 0..14) && (x in 100..1080) && ((x * 7 + y) % 5 != 0)
            val isSoftEdge = !isTextLine && (y in 120..1550) && (y % 42 == 15) && (x in 100..1080) && (x % 9 == 0)
            when {
                isTextLine -> black
                isSoftEdge -> (0xFF shl 24) or (85 shl 16) or (85 shl 8) or 85
                else -> white
            }
        }
        assertTrue(CompactPdfWriter.isOneBitMonochromeCandidate(bwPixels, w, h))

        val bwPngStub = tempFolder.newFile("bw_page.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val colorFileStub = tempFolder.newFile("color_page.png").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }

        val simulatedJpegSize = 185_000 // ~185 KB điển hình của 1 trang A4 nén JPEG Q=82
        val adapter = object : PdfRasterAdapter {
            override fun decodePixels(file: File, maxDimension: Int): DecodedRasterImage {
                return if (file.name == "bw_page.png") {
                    DecodedRasterImage(bwPixels, w, h)
                } else {
                    // Trang màu có chữ ký xanh để không kích hoạt 1-bit
                    val colorPx = bwPixels.copyOf()
                    for (i in 0 until 2000) {
                        colorPx[i] = (0xFF shl 24) or (20 shl 16) or (50 shl 8) or 210
                    }
                    DecodedRasterImage(colorPx, w, h)
                }
            }

            override fun encodeJpeg(pixels: IntArray, width: Int, height: Int, quality: Int): ByteArray {
                return buildSyntheticJpegBytes(width, height, scanPayloadSize = simulatedJpegSize)
            }
        }

        val writer = CompactPdfWriter(rasterAdapter = adapter, fallbackBackend = null)
        val bwPdfFile = File(tempFolder.root, "doc_bw_1bit.pdf")
        val jpegPdfFile = File(tempFolder.root, "doc_color_jpeg.pdf")

        writer.writePdf(listOf(bwPngStub), bwPdfFile, 0f, 2480, PdfExportOptions())
        writer.writePdf(listOf(colorFileStub), jpegPdfFile, 0f, 2480, PdfExportOptions())

        val bwPdfBytes = bwPdfFile.readBytes()
        assertValidPdf16StructureAndXrefOffsets(bwPdfBytes)
        val bwPdfStr = String(bwPdfBytes, StandardCharsets.ISO_8859_1)
        assertTrue(
            "BW page must be encoded as 1-bit DeviceGray FlateDecode",
            bwPdfStr.contains("/ColorSpace /DeviceGray /BitsPerComponent 1 /Filter /FlateDecode")
        )
        assertTrue(
            "Expected 1-bit PDF (${bwPdfFile.length()} B) to be < 25% of JPEG PDF (${jpegPdfFile.length()} B)",
            bwPdfFile.length() * 4 < jpegPdfFile.length()
        )

        // Giải nén trực tiếp stream 1-bit trong PDF để chắc chắn khớp 100% mảng bit chuẩn ISO 32000-1 §8.9.3
        val marker = "/BitsPerComponent 1 /Filter /FlateDecode /Length "
        val markerPos = bwPdfStr.indexOf(marker)
        assertTrue(markerPos > 0)
        val streamStart = bwPdfStr.indexOf("stream\n", markerPos) + "stream\n".length
        val lenStr = bwPdfStr.substring(markerPos + marker.length, bwPdfStr.indexOf(" >>", markerPos)).trim()
        val streamLen = lenStr.toInt()
        val rawFlateStream = bwPdfBytes.copyOfRange(streamStart, streamStart + streamLen)
        val decompressedBits = inflateBytes(rawFlateStream)
        val expectedBits = CompactPdfWriter.pack1BitMonochrome(bwPixels, w, h)
        assertArrayEquals(expectedBits, decompressedBits)
    }

    @Test
    fun supportsLetterAutoFitMarginsPageNumbersAndWatermarkOptions() {
        val p1 = tempFolder.newFile("p1.jpg").apply {
            writeBytes(buildSyntheticJpegBytes(width = 1000, height = 2000, scanPayloadSize = 400))
        }
        val p2 = tempFolder.newFile("p2.jpg").apply {
            writeBytes(buildSyntheticJpegBytes(width = 1600, height = 1000, scanPayloadSize = 400))
        }

        // Nhánh có SMask alpha raster cho tiếng Việt có dấu
        val maskAdapter = object : PdfRasterAdapter {
            override fun decodePixels(file: File, maxDimension: Int): DecodedRasterImage =
                error("Passthrough expected")

            override fun encodeJpeg(pixels: IntArray, width: Int, height: Int, quality: Int): ByteArray =
                error("Passthrough expected")

            override fun renderWatermarkAlphaMask(
                text: String,
                refFontSizePt: Float,
                maxAlpha: Int
            ): WatermarkAlphaMask {
                val w = 80
                val h = 24
                val alpha = ByteArray(w * h) { (it % 35).toByte() }
                return WatermarkAlphaMask(w, h, alpha, 120f, 36f, refFontSizePt)
            }
        }

        val writer = CompactPdfWriter(rasterAdapter = maskAdapter, fallbackBackend = null)
        val outLetter = File(tempFolder.root, "letter_wm.pdf")
        val opts = PdfExportOptions(
            pageSizeMode = PdfPageSizeMode.LETTER,
            marginPreset = PdfMarginPreset.NORMAL,
            showPageNumbers = true,
            watermarkText = "CHỈ DÙNG ĐỂ ĐỐI CHIẾU"
        )
        val count = writer.writePdf(listOf(p1, p2), outLetter, 0f, 2480, opts)
        assertEquals(2, count)

        val bytes = outLetter.readBytes()
        assertValidPdf16StructureAndXrefOffsets(bytes)
        val text = String(bytes, StandardCharsets.ISO_8859_1)
        assertTrue("Page 1 portrait Letter MediaBox", text.contains("/MediaBox [0 0 612 792]"))
        assertTrue("Page 2 landscape Letter MediaBox", text.contains("/MediaBox [0 0 792 612]"))
        assertTrue("Shared watermark XObject with SMask", text.contains("/SMask "))
        assertTrue("Count must be 2", text.contains("/Count 2"))

        // Giải nén content stream của trang 1 để kiểm tra lệnh vẽ số trang "1 / 2" và watermark "/Wm0 Do"
        val flateStreams = Regex("""<< /Filter /FlateDecode /Length (\d+) >>\nstream\n""")
            .findAll(text)
            .toList()
        assertEquals(2, flateStreams.size)
        val firstContentStart = flateStreams[0].range.last + 1
        val firstContentLen = flateStreams[0].groupValues[1].toInt()
        val firstContentStr = String(
            inflateBytes(bytes.copyOfRange(firstContentStart, firstContentStart + firstContentLen)),
            StandardCharsets.ISO_8859_1
        )
        assertTrue(firstContentStr.contains("(1 / 2) Tj"))
        assertTrue(firstContentStr.contains("/Wm0 Do"))

        // Kiểm tra AUTO_FIT
        val outAutoFit = File(tempFolder.root, "autofit.pdf")
        writer.writePdf(
            listOf(p1),
            outAutoFit,
            0f,
            2480,
            PdfExportOptions(pageSizeMode = PdfPageSizeMode.AUTO_FIT)
        )
        val autoFitBytes = outAutoFit.readBytes()
        assertValidPdf16StructureAndXrefOffsets(autoFitBytes)
        assertTrue(String(autoFitBytes, StandardCharsets.ISO_8859_1).contains("/MediaBox [0 0 595 1190]"))
    }

    @Test
    fun fallsBackToSecondaryBackendOnlyWhenNotPasswordProtected() {
        val corrupt = tempFolder.newFile("weird.tiff").apply { writeBytes(byteArrayOf(0, 1, 2)) }
        val failingAdapter = object : PdfRasterAdapter {
            override fun decodePixels(file: File, maxDimension: Int): DecodedRasterImage {
                throw IllegalArgumentException("Unsupported format")
            }

            override fun encodeJpeg(pixels: IntArray, width: Int, height: Int, quality: Int): ByteArray =
                ByteArray(0)
        }
        var fallbackCalls = 0
        val fallback = object : PdfWriterBackend {
            override fun writePdf(imageFiles: List<File>, outputTempFile: File, marginPt: Float): Int {
                fallbackCalls++
                outputTempFile.writeText("FALLBACK_OK")
                return imageFiles.size
            }
        }
        val writer = CompactPdfWriter(rasterAdapter = failingAdapter, fallbackBackend = fallback)

        val outNormal = File(tempFolder.root, "fb_normal.pdf")
        assertEquals(1, writer.writePdf(listOf(corrupt), outNormal, 0f, 1800, PdfExportOptions()))
        assertEquals(1, fallbackCalls)
        assertEquals("FALLBACK_OK", outNormal.readText())

        // Khi người dùng bật mật khẩu PDF, tuyệt đối không được fallback âm thầm làm ra file không mật khẩu!
        val outLocked = File(tempFolder.root, "fb_locked.pdf")
        val lockedResult = runCatching {
            writer.writePdf(
                listOf(corrupt),
                outLocked,
                0f,
                1800,
                PdfExportOptions(userPassword = "SecretPassword")
            )
        }
        assertTrue(lockedResult.isFailure)
        assertEquals("Fallback must not be called when password is set", 1, fallbackCalls)
    }
}
