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
        assertFalse(IncomingShareValidator.isImageMimeOrName("application/pdf", "doc.pdf"))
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
