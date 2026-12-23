package com.smartscan.reader.domain.scanner

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Triển khai chuẩn **PDF Standard Security Handler (V = 4, R = 4, AESV2 128-bit)**
 * theo đặc tả **ISO 32000-1:2008 §7.6.1 – §7.6.5** hoàn toàn thuần Kotlin + `javax.crypto.Cipher`
 * có sẵn trong Android SDK (0 KB thư viện ngoài).
 *
 * - Dẫn xuất khóa tệp 128-bit (16 byte) bằng MD5 50 vòng (Algorithm 2).
 * - Tính chuỗi xác thực `/O` (Algorithm 3) và `/U` (Algorithm 5) chuẩn R=4.
 * - Mã hóa từng đối tượng gián tiếp `(objNum, genNum)` bằng khóa riêng:
 *   `MD5(fileKey[16] + objNumLE[3] + genNumLE[2] + "sAlT"[4])` + `AES/CBC/PKCS5Padding`
 *   kèm `IV` ngẫu nhiên 16 byte đứng đầu mỗi payload (Algorithm 1).
 */
class PdfAes128Encryptor(
    userPassword: String,
    ownerPassword: String = userPassword,
    val permissions: Int = DEFAULT_PERMISSIONS,
    val encryptMetadata: Boolean = true,
    fileIdBytes: ByteArray? = null,
    private val secureRandom: SecureRandom = SecureRandom()
) {
    init {
        require(userPassword.isNotEmpty()) { "Mật khẩu bảo vệ PDF không được để trống." }
    }

    val fileId: ByteArray = (fileIdBytes?.takeIf { it.size == FILE_ID_LENGTH }?.copyOf())
        ?: ByteArray(FILE_ID_LENGTH).also { secureRandom.nextBytes(it) }

    val ownerValue: ByteArray = computeOwnerValue(
        userPassword = userPassword,
        ownerPassword = ownerPassword.ifEmpty { userPassword }
    )

    val fileEncryptionKey: ByteArray = computeFileEncryptionKey(
        userPassword = userPassword,
        ownerValue = ownerValue,
        permissions = permissions,
        fileId = fileId,
        encryptMetadata = encryptMetadata
    )

    val userValue: ByteArray = computeUserValue(
        fileEncryptionKey = fileEncryptionKey,
        fileId = fileId
    )

    /**
     * Mã hóa dữ liệu (stream hoặc string) thuộc về đối tượng PDF `(objectNumber, generationNumber)`
     * theo ISO 32000-1 §7.6.2 Algorithm 1 (AES-128-CBC + PKCS#5/PKCS#7 padding, 16-byte IV prefix).
     */
    fun encryptObjectBytes(
        plainBytes: ByteArray,
        objectNumber: Int,
        generationNumber: Int = 0,
        ivOverride: ByteArray? = null
    ): ByteArray {
        val objectKey = deriveObjectAesKey(fileEncryptionKey, objectNumber, generationNumber)
        val iv = if (ivOverride != null) {
            require(ivOverride.size == AES_BLOCK_SIZE) { "IV AES phải đúng 16 byte." }
            ivOverride.copyOf()
        } else {
            ByteArray(AES_BLOCK_SIZE).also { secureRandom.nextBytes(it) }
        }
        val cipher = Cipher.getInstance(AES_CBC_TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(objectKey, "AES"),
            IvParameterSpec(iv)
        )
        val cipherBytes = cipher.doFinal(plainBytes)
        val output = ByteArray(AES_BLOCK_SIZE + cipherBytes.size)
        System.arraycopy(iv, 0, output, 0, AES_BLOCK_SIZE)
        System.arraycopy(cipherBytes, 0, output, AES_BLOCK_SIZE, cipherBytes.size)
        return output
    }

    /**
     * Giải mã ngược dữ liệu (stream hoặc string) của đối tượng `(objectNumber, generationNumber)`.
     * Phục vụ xác minh toàn vẹn round-trip trong kiểm thử đơn vị.
     */
    fun decryptObjectBytes(
        encryptedBytes: ByteArray,
        objectNumber: Int,
        generationNumber: Int = 0
    ): ByteArray {
        require(encryptedBytes.size >= AES_BLOCK_SIZE * 2 && encryptedBytes.size % AES_BLOCK_SIZE == 0) {
            "Dữ liệu mã hóa AES-128 PDF không hợp lệ (${encryptedBytes.size} bytes)."
        }
        val objectKey = deriveObjectAesKey(fileEncryptionKey, objectNumber, generationNumber)
        val iv = encryptedBytes.copyOfRange(0, AES_BLOCK_SIZE)
        val cipherPayload = encryptedBytes.copyOfRange(AES_BLOCK_SIZE, encryptedBytes.size)
        val cipher = Cipher.getInstance(AES_CBC_TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(objectKey, "AES"),
            IvParameterSpec(iv)
        )
        return cipher.doFinal(cipherPayload)
    }

    /**
     * Sinh nội dung dictionary cho đối tượng gián tiếp `/Encrypt` theo chuẩn PDF 1.6 (V=4, R=4, AESV2).
     * Lưu ý theo ISO 32000-1 §7.6.1: các chuỗi `/O` và `/U` bên trong `/Encrypt` KHÔNG được mã hóa.
     */
    fun buildEncryptDictionaryBody(): String {
        val metaFlag = if (encryptMetadata) "true" else "false"
        return buildString {
            append("<<\n")
            append("/Filter /Standard\n")
            append("/V 4\n")
            append("/R 4\n")
            append("/Length 128\n")
            append("/P ").append(permissions).append('\n')
            append("/EncryptMetadata ").append(metaFlag).append('\n')
            append("/CF << /StdCF << /Type /CryptFilter /CFM /AESV2 /AuthEvent /DocOpen /Length 16 >> >>\n")
            append("/StmF /StdCF\n")
            append("/StrF /StdCF\n")
            append("/O <").append(toHex(ownerValue)).append(">\n")
            append("/U <").append(toHex(userValue)).append(">\n")
            append(">>")
        }
    }

    companion object {
        const val KEY_LENGTH_BYTES = 16 // 128-bit
        const val FILE_ID_LENGTH = 16
        const val AES_BLOCK_SIZE = 16
        private const val AES_CBC_TRANSFORMATION = "AES/CBC/PKCS5Padding"

        /**
         * Giá trị quyền `/P` chuẩn 32-bit bù 2 theo ISO 32000-1 §7.6.3.2 Table 22:
         * bit 1–2 = 0, bit 3–32 = 1 (-4 = 0xFFFFFFFC) — cho phép in ấn/sao chép bình thường sau khi mở đúng mật khẩu.
         */
        const val DEFAULT_PERMISSIONS: Int = -4

        /**
         * Chuỗi đệm mật khẩu 32 byte chuẩn ISO 32000-1 §7.6.3.3 (Algorithm 1 / Table 20).
         */
        val PASSWORD_PADDING: ByteArray = byteArrayOf(
            0x28.toByte(), 0xBF.toByte(), 0x4E.toByte(), 0x5E.toByte(),
            0x4E.toByte(), 0x75.toByte(), 0x8A.toByte(), 0x41.toByte(),
            0x64.toByte(), 0x00.toByte(), 0x4E.toByte(), 0x56.toByte(),
            0xFF.toByte(), 0xFA.toByte(), 0x01.toByte(), 0x08.toByte(),
            0x2E.toByte(), 0x2E.toByte(), 0x00.toByte(), 0xB6.toByte(),
            0xD0.toByte(), 0x68.toByte(), 0x3E.toByte(), 0x80.toByte(),
            0x2F.toByte(), 0x0C.toByte(), 0xA9.toByte(), 0xFE.toByte(),
            0x64.toByte(), 0x53.toByte(), 0x69.toByte(), 0x7A.toByte()
        )

        private val AES_SALT_SUFFIX: ByteArray = byteArrayOf(
            0x73.toByte(), // 's'
            0x41.toByte(), // 'A'
            0x6C.toByte(), // 'l'
            0x54.toByte()  // 'T'
        )

        private val HEX_CHARS = "0123456789ABCDEF".toCharArray()

        /**
         * Cắt hoặc đệm mật khẩu thành đúng 32 byte theo ISO 32000-1 §7.6.3.3.
         */
        fun padOrTruncatePassword(password: String): ByteArray {
            val raw = ByteArray(password.length) { i ->
                val code = password[i].code
                if (code <= 0xFF) code.toByte() else '?'.code.toByte()
            }
            val result = ByteArray(32)
            val copied = minOf(raw.size, 32)
            if (copied > 0) {
                System.arraycopy(raw, 0, result, 0, copied)
            }
            if (copied < 32) {
                System.arraycopy(PASSWORD_PADDING, 0, result, copied, 32 - copied)
            }
            return result
        }

        /**
         * ISO 32000-1 §7.6.3.4 Algorithm 3 (Revision 4): Tính giá trị `/O` (32 byte).
         */
        fun computeOwnerValue(userPassword: String, ownerPassword: String = userPassword): ByteArray {
            val effectiveOwner = ownerPassword.ifEmpty { userPassword }
            val paddedOwner = padOrTruncatePassword(effectiveOwner)
            val md5 = MessageDigest.getInstance("MD5")
            var digest = md5.digest(paddedOwner)
            repeat(50) {
                md5.reset()
                md5.update(digest, 0, KEY_LENGTH_BYTES)
                digest = md5.digest()
            }
            val rc4Key = digest.copyOfRange(0, KEY_LENGTH_BYTES)
            val paddedUser = padOrTruncatePassword(userPassword)
            var encrypted = rc4Transform(rc4Key, paddedUser)
            val xorKey = ByteArray(KEY_LENGTH_BYTES)
            for (i in 1..19) {
                for (j in 0 until KEY_LENGTH_BYTES) {
                    xorKey[j] = (rc4Key[j].toInt() xor i).toByte()
                }
                encrypted = rc4Transform(xorKey, encrypted)
            }
            return encrypted
        }

        /**
         * ISO 32000-1 §7.6.3.3 Algorithm 2 (Revision 4, 128-bit): Tính khóa mã hóa tệp 16 byte.
         */
        fun computeFileEncryptionKey(
            userPassword: String,
            ownerValue: ByteArray,
            permissions: Int,
            fileId: ByteArray,
            encryptMetadata: Boolean = true
        ): ByteArray {
            require(ownerValue.size == 32) { "Giá trị /O phải đúng 32 byte." }
            val paddedUser = padOrTruncatePassword(userPassword)
            val md5 = MessageDigest.getInstance("MD5")
            md5.update(paddedUser)
            md5.update(ownerValue)
            md5.update(
                byteArrayOf(
                    (permissions and 0xFF).toByte(),
                    ((permissions ushr 8) and 0xFF).toByte(),
                    ((permissions ushr 16) and 0xFF).toByte(),
                    ((permissions ushr 24) and 0xFF).toByte()
                )
            )
            md5.update(fileId)
            if (!encryptMetadata) {
                md5.update(byteArrayOf(-1, -1, -1, -1))
            }
            var digest = md5.digest()
            repeat(50) {
                md5.reset()
                md5.update(digest, 0, KEY_LENGTH_BYTES)
                digest = md5.digest()
            }
            return digest.copyOfRange(0, KEY_LENGTH_BYTES)
        }

        /**
         * ISO 32000-1 §7.6.3.4 Algorithm 5 (Revision 4): Tính giá trị `/U` (32 byte).
         */
        fun computeUserValue(fileEncryptionKey: ByteArray, fileId: ByteArray): ByteArray {
            require(fileEncryptionKey.size == KEY_LENGTH_BYTES) { "Khóa mã hóa tệp phải đúng 16 byte." }
            val md5 = MessageDigest.getInstance("MD5")
            md5.update(PASSWORD_PADDING)
            md5.update(fileId)
            var encrypted = rc4Transform(fileEncryptionKey, md5.digest())
            val xorKey = ByteArray(KEY_LENGTH_BYTES)
            for (i in 1..19) {
                for (j in 0 until KEY_LENGTH_BYTES) {
                    xorKey[j] = (fileEncryptionKey[j].toInt() xor i).toByte()
                }
                encrypted = rc4Transform(xorKey, encrypted)
            }
            val result = ByteArray(32)
            System.arraycopy(encrypted, 0, result, 0, 16)
            return result
        }

        /**
         * ISO 32000-1 §7.6.3.4 Algorithm 6: Xác thực `userPassword` và trả về khóa giải mã tệp 16 byte
         * (hoặc `null` nếu sai mật khẩu).
         */
        fun authenticateUserPassword(
            candidatePassword: String,
            ownerValue: ByteArray,
            userValue: ByteArray,
            permissions: Int,
            fileId: ByteArray,
            encryptMetadata: Boolean = true
        ): ByteArray? {
            if (ownerValue.size != 32 || userValue.size < 16) return null
            val candidateKey = computeFileEncryptionKey(
                userPassword = candidatePassword,
                ownerValue = ownerValue,
                permissions = permissions,
                fileId = fileId,
                encryptMetadata = encryptMetadata
            )
            val expectedUser = computeUserValue(candidateKey, fileId)
            var diff = 0
            for (i in 0 until 16) {
                diff = diff or (expectedUser[i].toInt() xor userValue[i].toInt())
            }
            return if (diff == 0) candidateKey else null
        }

        /**
         * ISO 32000-1 §7.6.2 Algorithm 1 (nhánh AES):
         * `MD5(fileEncryptionKey[16] + objNumLE[3] + genNumLE[2] + "sAlT"[4])` -> 16 byte AES key.
         */
        fun deriveObjectAesKey(
            fileEncryptionKey: ByteArray,
            objectNumber: Int,
            generationNumber: Int = 0
        ): ByteArray {
            require(fileEncryptionKey.size == KEY_LENGTH_BYTES) { "Khóa tệp phải đúng 16 byte." }
            require(objectNumber >= 0 && generationNumber >= 0) { "Object/Generation number không hợp lệ." }
            val md5 = MessageDigest.getInstance("MD5")
            md5.update(fileEncryptionKey)
            md5.update(
                byteArrayOf(
                    (objectNumber and 0xFF).toByte(),
                    ((objectNumber ushr 8) and 0xFF).toByte(),
                    ((objectNumber ushr 16) and 0xFF).toByte(),
                    (generationNumber and 0xFF).toByte(),
                    ((generationNumber ushr 8) and 0xFF).toByte()
                )
            )
            md5.update(AES_SALT_SUFFIX)
            return md5.digest().copyOfRange(0, KEY_LENGTH_BYTES)
        }

        /**
         * Thuật toán dòng RC4 thuần Kotlin dùng riêng cho bước tính `/O` và `/U` của PDF Revision 4.
         */
        internal fun rc4Transform(key: ByteArray, input: ByteArray): ByteArray {
            val s = IntArray(256) { it }
            var j = 0
            for (i in 0 until 256) {
                j = (j + s[i] + (key[i % key.size].toInt() and 0xFF)) and 0xFF
                val tmp = s[i]
                s[i] = s[j]
                s[j] = tmp
            }
            val out = ByteArray(input.size)
            var a = 0
            var b = 0
            for (k in input.indices) {
                a = (a + 1) and 0xFF
                b = (b + s[a]) and 0xFF
                val tmp = s[a]
                s[a] = s[b]
                s[b] = tmp
                val kByte = s[(s[a] + s[b]) and 0xFF]
                out[k] = ((input[k].toInt() and 0xFF) xor kByte).toByte()
            }
            return out
        }

        fun toHex(bytes: ByteArray): String {
            val chars = CharArray(bytes.size * 2)
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xFF
                chars[i * 2] = HEX_CHARS[v ushr 4]
                chars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
            }
            return String(chars)
        }
    }
}
