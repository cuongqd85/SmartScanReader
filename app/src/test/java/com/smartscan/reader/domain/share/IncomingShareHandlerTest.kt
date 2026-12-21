package com.smartscan.reader.domain.share

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream

class IncomingShareHandlerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun identifiesShareActionsAndMimeTypes() {
        assertTrue(IncomingShareValidator.isShareAction(Intent.ACTION_SEND))
        assertTrue(IncomingShareValidator.isShareAction(Intent.ACTION_SEND_MULTIPLE))
        assertTrue(IncomingShareValidator.isShareAction(Intent.ACTION_VIEW))
        assertFalse(IncomingShareValidator.isShareAction(Intent.ACTION_MAIN))
        assertFalse(IncomingShareValidator.isShareAction(null))

        assertTrue(IncomingShareValidator.isPdfMimeOrName("application/pdf", null))
        assertTrue(IncomingShareValidator.isPdfMimeOrName("*/*", "BaoCao.PDF"))
        assertFalse(IncomingShareValidator.isPdfMimeOrName("image/jpeg", "photo.jpg"))

        assertTrue(IncomingShareValidator.isImageMimeOrName("image/png", null))
        assertTrue(IncomingShareValidator.isImageMimeOrName(null, "scan_01.webp"))
        assertTrue(IncomingShareValidator.isImageMimeOrName("image/heic", null))
        assertTrue(IncomingShareValidator.isImageMimeOrName("*/*", "photo.HEIF"))
        assertFalse(IncomingShareValidator.isImageMimeOrName("application/pdf", "doc.pdf"))

        assertTrue(IncomingShareValidator.isHeifMimeOrName("image/heic", null))
        assertTrue(IncomingShareValidator.isHeifMimeOrName("image/heif-sequence", null))
        assertTrue(IncomingShareValidator.isHeifMimeOrName("application/octet-stream", "IMG_1234.HEIC"))
        assertFalse(IncomingShareValidator.isHeifMimeOrName("image/jpeg", "IMG_1234.JPG"))

        assertTrue(IncomingShareValidator.isTextLessonMimeOrName("text/plain", null))
        assertTrue(IncomingShareValidator.isTextLessonMimeOrName("text/markdown", null))
        assertTrue(IncomingShareValidator.isTextLessonMimeOrName("application/octet-stream", "lesson.md"))
        assertTrue(IncomingShareValidator.isTextLessonMimeOrName("*/*", "reading.txt"))
        assertFalse(IncomingShareValidator.isTextLessonMimeOrName("application/pdf", "reading.pdf"))
    }

    @Test
    fun detectsPdfMagicBytesAndSniffsGenericMimeFiles() {
        assertTrue(IncomingShareValidator.isPdfMagicBytes("%PDF-1.7\n".toByteArray(Charsets.US_ASCII)))
        assertFalse(IncomingShareValidator.isPdfMagicBytes("%PDF".toByteArray(Charsets.US_ASCII)))
        assertFalse(IncomingShareValidator.isPdfMagicBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00)))

        val pdfFile = tempFolder.newFile("disguised.bin")
        pdfFile.writeBytes("%PDF-1.4\n1 0 obj\n<<>>\nendobj\n".toByteArray(Charsets.US_ASCII))
        assertTrue(IncomingShareValidator.sniffIsPdf(pdfFile))

        val jpegFile = tempFolder.newFile("photo.bin")
        jpegFile.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10))
        assertFalse(IncomingShareValidator.sniffIsPdf(jpegFile))

        val emptyFile = tempFolder.newFile("empty.bin")
        emptyFile.writeBytes(ByteArray(0))
        assertFalse(IncomingShareValidator.sniffIsPdf(emptyFile))
    }

    @Test
    fun resolvesImageExtensionsPreservingHeicAndHeif() {
        assertEquals("heic", IncomingShareValidator.resolveImageExtension("IMG_001.HEIC", "image/heic"))
        assertEquals("heic", IncomingShareValidator.resolveImageExtension(null, "image/heic-sequence"))
        assertEquals("heif", IncomingShareValidator.resolveImageExtension("sample.heif", "*/*"))
        assertEquals("png", IncomingShareValidator.resolveImageExtension("diagram.png", "application/octet-stream"))
        assertEquals("webp", IncomingShareValidator.resolveImageExtension(null, "image/webp"))
        assertEquals("bmp", IncomingShareValidator.resolveImageExtension("old.bmp", null))
        assertEquals("jpg", IncomingShareValidator.resolveImageExtension("scan.jpeg", "image/jpeg"))
    }

    @Test
    fun validatesCopiedFileSizeAndRejectsEmptyOrOversized() {
        assertTrue(IncomingShareValidator.validateCopiedFile(1024L).isSuccess)
        assertTrue(IncomingShareValidator.validateCopiedFile(0L).isFailure)
        assertTrue(IncomingShareValidator.validateCopiedFile(-5L).isFailure)
        assertTrue(
            IncomingShareValidator.validateCopiedFile(IncomingShareValidator.MAX_FILE_BYTES + 1L).isFailure
        )
    }

    @Test
    fun copyStreamWithLimitSavesValidFileAndDeletesRejectedFile() {
        val goodTarget = tempFolder.newFile("good.jpg")
        goodTarget.delete()
        val goodPayload = ByteArray(256) { 0x42 }
        val ok = IncomingShareValidator.copyStreamWithLimit(
            input = ByteArrayInputStream(goodPayload),
            targetFile = goodTarget,
            maxBytes = 1024L
        )
        assertTrue(ok.isSuccess)
        assertEquals(256L, ok.getOrThrow())
        assertTrue(goodTarget.exists())

        val emptyTarget = tempFolder.newFile("empty.jpg")
        emptyTarget.delete()
        val emptyRes = IncomingShareValidator.copyStreamWithLimit(
            input = ByteArrayInputStream(ByteArray(0)),
            targetFile = emptyTarget,
            maxBytes = 1024L
        )
        assertTrue(emptyRes.isFailure)
        assertFalse(emptyTarget.exists())

        val bigTarget = tempFolder.newFile("big.jpg")
        bigTarget.delete()
        val bigRes = IncomingShareValidator.copyStreamWithLimit(
            input = ByteArrayInputStream(ByteArray(2048)),
            targetFile = bigTarget,
            maxBytes = 1024L
        )
        assertTrue(bigRes.isFailure)
        assertFalse(bigTarget.exists())
    }

    @Test
    fun sanitizesDisplayTitlesCleanly() {
        assertEquals(
            "Quyet dinh 125",
            IncomingShareValidator.sanitizeDisplayTitle("content://provider/Quyet   dinh 125.pdf")
        )
        assertEquals(
            "Trang bia",
            IncomingShareValidator.sanitizeDisplayTitle("C:\\Downloads\\Trang bia.JPG")
        )
        assertEquals(
            "IMG 2026",
            IncomingShareValidator.sanitizeDisplayTitle("IMG 2026.HEIC")
        )
        assertEquals(
            "Unit 3 Reading",
            IncomingShareValidator.sanitizeDisplayTitle("Unit 3 Reading.md")
        )
        assertEquals(
            "Vocabulary Notes",
            IncomingShareValidator.sanitizeDisplayTitle("Vocabulary Notes.txt")
        )
        assertEquals(
            "Tài liệu chia sẻ",
            IncomingShareValidator.sanitizeDisplayTitle("   .pdf   ")
        )
        val longName = "A".repeat(120) + ".png"
        assertEquals(80, IncomingShareValidator.sanitizeDisplayTitle(longName).length)
    }

    @Test
    fun buildsFingerprintForDeduplicationAndIgnoresNonShare() {
        assertNull(
            IncomingShareValidator.buildIntentFingerprint(Intent.ACTION_MAIN, null, null, emptyList())
        )
        assertNull(
            IncomingShareValidator.buildIntentFingerprint(Intent.ACTION_SEND, "image/jpeg", null, emptyList())
        )
        val fp1 = IncomingShareValidator.buildIntentFingerprint(
            Intent.ACTION_SEND,
            "image/jpeg",
            "content://media/1",
            emptyList()
        )
        val fp2 = IncomingShareValidator.buildIntentFingerprint(
            Intent.ACTION_SEND,
            "image/jpeg",
            "content://media/1",
            emptyList()
        )
        val fp3 = IncomingShareValidator.buildIntentFingerprint(
            Intent.ACTION_SEND,
            "image/jpeg",
            "content://media/2",
            emptyList()
        )
        assertEquals(fp1, fp2)
        assertNotEquals(fp1, fp3)
    }
}
