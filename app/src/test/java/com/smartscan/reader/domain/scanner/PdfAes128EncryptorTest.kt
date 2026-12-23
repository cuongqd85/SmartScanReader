package com.smartscan.reader.domain.scanner

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class PdfAes128EncryptorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0)
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    @Test
    fun passwordPaddingFollowsIso32000Table20Specification() {
        // Empty password -> exact 32-byte standard padding string
        val emptyPadded = PdfAes128Encryptor.padOrTruncatePassword("")
        assertEquals(32, emptyPadded.size)
        assertArrayEquals(PdfAes128Encryptor.PASSWORD_PADDING, emptyPadded)
        assertEquals(
            "28BF4E5E4E758A4164004E56FFFA01082E2E00B6D0683E802F0CA9FE6453697A",
            PdfAes128Encryptor.toHex(emptyPadded)
        )

        // Short password -> password bytes followed by remaining padding prefix
        val shortPadded = PdfAes128Encryptor.padOrTruncatePassword("Abc123")
        assertEquals(32, shortPadded.size)
        assertArrayEquals("Abc123".toByteArray(StandardCharsets.ISO_8859_1), shortPadded.copyOfRange(0, 6))
        assertArrayEquals(
            PdfAes128Encryptor.PASSWORD_PADDING.copyOfRange(0, 26),
            shortPadded.copyOfRange(6, 32)
        )

        // > 32 chars -> truncated cleanly at 32 bytes
        val longPass = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ_EXTRA"
        val longPadded = PdfAes128Encryptor.padOrTruncatePassword(longPass)
        assertEquals(32, longPadded.size)
        assertArrayEquals(
            longPass.substring(0, 32).toByteArray(StandardCharsets.ISO_8859_1),
            longPadded
        )
    }

    @Test
    fun keyDerivationAndObjectSaltKeyMatchIso32000Algorithm1And2ReferenceVectors() {
        val fixedFileId = hexToBytes("0102030405060708090A0B0C0D0E0F10")
        val encryptor = PdfAes128Encryptor(
            userPassword = "testpassword",
            ownerPassword = "ownerpassword",
            permissions = -4,
            encryptMetadata = true,
            fileIdBytes = fixedFileId
        )

        assertEquals(32, encryptor.ownerValue.size)
        assertEquals(16, encryptor.fileEncryptionKey.size)
        assertEquals(32, encryptor.userValue.size)
        // Last 16 bytes of /U in Revision 4 padding are 0x00
        assertArrayEquals(ByteArray(16), encryptor.userValue.copyOfRange(16, 32))

        // Authenticate user password via ISO 32000-1 Algorithm 6
        val authenticatedKey = PdfAes128Encryptor.authenticateUserPassword(
            candidatePassword = "testpassword",
            ownerValue = encryptor.ownerValue,
            userValue = encryptor.userValue,
            permissions = encryptor.permissions,
            fileId = fixedFileId,
            encryptMetadata = true
        )
        assertNotNull(authenticatedKey)
        assertArrayEquals(encryptor.fileEncryptionKey, authenticatedKey)

        // Wrong password must fail authentication
        val wrongAuth = PdfAes128Encryptor.authenticateUserPassword(
            candidatePassword = "wrongpassword",
            ownerValue = encryptor.ownerValue,
            userValue = encryptor.userValue,
            permissions = encryptor.permissions,
            fileId = fixedFileId,
            encryptMetadata = true
        )
        assertNull(wrongAuth)

        // Verify per-object AES key derivation: MD5(fileKey[16] + objNumLE[3] + genNumLE[2] + "sAlT")
        val objNum = 0x001234 // 4660 -> LE 3 bytes: 0x34, 0x12, 0x00
        val genNum = 0x0005   // 5    -> LE 2 bytes: 0x05, 0x00
        val derivedObjKey = PdfAes128Encryptor.deriveObjectAesKey(encryptor.fileEncryptionKey, objNum, genNum)

        val refMd5 = MessageDigest.getInstance("MD5")
        refMd5.update(encryptor.fileEncryptionKey)
        refMd5.update(byteArrayOf(0x34, 0x12, 0x00, 0x05, 0x00))
        refMd5.update("sAlT".toByteArray(StandardCharsets.US_ASCII))
        val expectedObjKey = refMd5.digest().copyOfRange(0, 16)
        assertArrayEquals(expectedObjKey, derivedObjKey)

        // Verify encryptMetadata = false appends 0xFFFFFFFF into MD5 input, changing the derived key
        val noMetaEncryptor = PdfAes128Encryptor(
            userPassword = "testpassword",
            ownerPassword = "ownerpassword",
            permissions = -4,
            encryptMetadata = false,
            fileIdBytes = fixedFileId
        )
        assertFalse(encryptor.fileEncryptionKey.contentEquals(noMetaEncryptor.fileEncryptionKey))
        assertNotNull(
            PdfAes128Encryptor.authenticateUserPassword(
                candidatePassword = "testpassword",
                ownerValue = noMetaEncryptor.ownerValue,
                userValue = noMetaEncryptor.userValue,
                permissions = -4,
                fileId = fixedFileId,
                encryptMetadata = false
            )
        )
    }

    @Test
    fun aesCbcObjectEncryptionPrepends16ByteIvAndDecryptsExactPlaintextAcrossSizes() {
        val encryptor = PdfAes128Encryptor(userPassword = "MrC_SmartScan_2026!")
        val payloads = listOf(
            ByteArray(0),
            byteArrayOf(0x42),
            "Exact16ByteBlock".toByteArray(StandardCharsets.UTF_8), // 16 bytes -> PKCS#5 adds full 16-byte pad block
            ByteArray(4099) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        )

        payloads.forEachIndexed { index, plain ->
            val objId = index + 3
            val encrypted = encryptor.encryptObjectBytes(plain, objectNumber = objId, generationNumber = 0)
            assertEquals("Encrypted length must be multiple of 16", 0, encrypted.size % 16)
            assertTrue("Must contain 16-byte IV + at least 1 cipher block", encrypted.size >= 32)

            val decrypted = encryptor.decryptObjectBytes(encrypted, objectNumber = objId, generationNumber = 0)
            assertArrayEquals("Mismatch for payload size ${plain.size}", plain, decrypted)

            // Decrypting with a different object number must NOT produce original non-empty plaintext
            val wrongObjAttempt = runCatching {
                encryptor.decryptObjectBytes(encrypted, objectNumber = objId + 1, generationNumber = 0)
            }.getOrNull()
            if (wrongObjAttempt != null && plain.isNotEmpty()) {
                assertFalse(plain.contentEquals(wrongObjAttempt))
            }
        }
    }

    @Test
    fun compactPdfWriterProducesStandardsCompliantEncryptedPdfAndStreamsDecryptToExactPlaintext() {
        // Tạo trang B&W 64x64 để kiểm chứng trọn luồng: 1-bit pack -> Flate -> AES-128-CBC -> PDF -> Decrypt -> Inflate
        val w = 64
        val h = 64
        val pixels = IntArray(w * h) { idx ->
            if ((idx / w) % 8 < 3 && (idx % w) in 8..55) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val imgFile = tempFolder.newFile("secret_bw.png").apply { writeBytes(byteArrayOf(9, 9, 9)) }
        val adapter = object : PdfRasterAdapter {
            override fun decodePixels(file: File, maxDimension: Int): DecodedRasterImage =
                DecodedRasterImage(pixels, w, h)

            override fun encodeJpeg(pixels: IntArray, width: Int, height: Int, quality: Int): ByteArray =
                error("Should use 1-bit path")
        }

        val password = "CCCD_Secret_Password_2026"
        val outPdf = File(tempFolder.root, "encrypted_aes128.pdf")
        val writer = CompactPdfWriter(rasterAdapter = adapter, fallbackBackend = null)
        val written = writer.writePdf(
            imageFiles = listOf(imgFile),
            outputTempFile = outPdf,
            marginPt = 0f,
            maxBitmapDimension = 1800,
            options = PdfExportOptions(
                showPageNumbers = true,
                userPassword = password
            )
        )
        assertEquals(1, written)

        val pdfBytes = outPdf.readBytes()
        val pdfStr = String(pdfBytes, StandardCharsets.ISO_8859_1)

        // 1. Kiểm tra dictionary /Encrypt đầy đủ cờ chuẩn V=4, R=4, AESV2
        assertTrue(pdfStr.contains("/Encrypt "))
        assertTrue(pdfStr.contains("/Filter /Standard"))
        assertTrue(pdfStr.contains("/V 4"))
        assertTrue(pdfStr.contains("/R 4"))
        assertTrue(pdfStr.contains("/Length 128"))
        assertTrue(pdfStr.contains("/CFM /AESV2"))
        assertTrue(pdfStr.contains("/StmF /StdCF"))
        assertTrue(pdfStr.contains("/StrF /StdCF"))

        // Plaintext của content stream & Producer KHÔNG được lộ trần trong tệp đã khóa mật khẩu
        assertFalse("Page number command must be encrypted, not plaintext!", pdfStr.contains("(1 / 1) Tj"))
        assertFalse("Producer metadata string must be encrypted!", pdfStr.contains("SmartScan Reader CompactPdfWriter"))

        // 2. Trích xuất /O, /U, /P và /ID trực tiếp từ PDF như một PDF Reader độc lập để xác thực & giải mã
        val oHex = Regex("""/O <([0-9A-F]{64})>""").find(pdfStr)!!.groupValues[1]
        val uHex = Regex("""/U <([0-9A-F]{64})>""").find(pdfStr)!!.groupValues[1]
        val pVal = Regex("""/P (-?\d+)""").find(pdfStr)!!.groupValues[1].toInt()
        val idHex = Regex("""/ID \[<([0-9A-F]{32})>""").find(pdfStr)!!.groupValues[1]

        val fileKey = PdfAes128Encryptor.authenticateUserPassword(
            candidatePassword = password,
            ownerValue = hexToBytes(oHex),
            userValue = hexToBytes(uHex),
            permissions = pVal,
            fileId = hexToBytes(idHex),
            encryptMetadata = true
        )
        assertNotNull("Independent PDF reader password authentication failed", fileKey)

        // 3. Tìm đối tượng Image 1-bit và Content stream trong PDF, giải mã AES-CBC độc lập và giải nén Flate!
        val imgObjMatch = Regex(
            """(\d+) 0 obj\n<< /Type /XObject /Subtype /Image [^\n]*/BitsPerComponent 1 /Filter /FlateDecode /Length (\d+) >>\nstream\n"""
        ).find(pdfStr)
        assertNotNull("Encrypted 1-bit image object not found", imgObjMatch)
        val imgObjNum = imgObjMatch!!.groupValues[1].toInt()
        val imgEncLen = imgObjMatch.groupValues[2].toInt()
        val imgStreamOffset = imgObjMatch.range.last + 1
        val encryptedImgStream = pdfBytes.copyOfRange(imgStreamOffset, imgStreamOffset + imgEncLen)

        val imgObjKey = PdfAes128Encryptor.deriveObjectAesKey(fileKey!!, imgObjNum, 0)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(imgObjKey, "AES"),
            IvParameterSpec(encryptedImgStream.copyOfRange(0, 16))
        )
        val decryptedFlate = cipher.doFinal(encryptedImgStream.copyOfRange(16, encryptedImgStream.size))

        val inflater = Inflater()
        val inflatedOut = ByteArrayOutputStream()
        try {
            inflater.setInput(decryptedFlate)
            val buf = ByteArray(1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n <= 0) break
                inflatedOut.write(buf, 0, n)
            }
        } finally {
            inflater.end()
        }
        val expected1Bit = CompactPdfWriter.pack1BitMonochrome(pixels, w, h)
        assertArrayEquals("Decrypted + inflated 1-bit stream must match 100% original pixels", expected1Bit, inflatedOut.toByteArray())

        // 4. Giải mã Content stream và xác minh lệnh "(1 / 1) Tj" nằm bên trong!
        val contentObjMatch = Regex("""(\d+) 0 obj\n<< /Filter /FlateDecode /Length (\d+) >>\nstream\n""").find(pdfStr)!!
        val contentObjNum = contentObjMatch.groupValues[1].toInt()
        val contentEncLen = contentObjMatch.groupValues[2].toInt()
        val contentStart = contentObjMatch.range.last + 1
        val encContent = pdfBytes.copyOfRange(contentStart, contentStart + contentEncLen)
        val contentKey = PdfAes128Encryptor.deriveObjectAesKey(fileKey, contentObjNum, 0)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(contentKey, "AES"),
            IvParameterSpec(encContent.copyOfRange(0, 16))
        )
        val decContentFlate = cipher.doFinal(encContent.copyOfRange(16, encContent.size))
        val contentInflater = Inflater()
        val contentPlainBytes = ByteArray(2048)
        val contentPlainLen = try {
            contentInflater.setInput(decContentFlate)
            contentInflater.inflate(contentPlainBytes)
        } finally {
            contentInflater.end()
        }
        val contentPlainStr = String(contentPlainBytes, 0, contentPlainLen, StandardCharsets.ISO_8859_1)
        assertTrue("Decrypted content stream must contain page number command", contentPlainStr.contains("(1 / 1) Tj"))
    }
}
