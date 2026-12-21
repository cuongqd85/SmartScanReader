package com.smartscan.reader.data.local

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.SecureRandom
import java.security.UnrecoverableKeyException
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class SecretCipherException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

sealed interface SecretDecryptResult {
    data class Success(val value: String) : SecretDecryptResult
    data class LegacyPlaintext(val value: String) : SecretDecryptResult
    data class Failed(val reason: String, val cause: Throwable? = null) : SecretDecryptResult
}

/**
 * Giao diện mã hóa/giải mã secret cục bộ (API Key, token) trước khi ghi vào DataStore.
 * Tách interface để dùng Android Keystore trên thiết bị và fallback an toàn khi chạy JVM unit test.
 */
interface SecretCipher {
    fun encrypt(plainText: String): String
    fun decrypt(storedValue: String): String

    fun decryptDetailed(storedValue: String): SecretDecryptResult {
        val trimmed = storedValue.trim()
        if (trimmed.isEmpty()) return SecretDecryptResult.Success("")
        if (!isEncrypted(trimmed)) return SecretDecryptResult.LegacyPlaintext(trimmed)
        val decoded = decrypt(trimmed)
        return if (decoded.isEmpty()) {
            SecretDecryptResult.Failed("Không thể giải mã secret.")
        } else {
            SecretDecryptResult.Success(decoded)
        }
    }

    fun isEncrypted(value: String): Boolean = value.startsWith(ENCRYPTED_PREFIX)

    fun encryptIfNeeded(value: String): String {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return ""
        return if (isEncrypted(trimmed)) trimmed else encrypt(trimmed)
    }

    companion object {
        const val ENCRYPTED_PREFIX = "enc:v1:"
        internal const val TRANSFORMATION = "AES/GCM/NoPadding"
        internal const val GCM_TAG_BITS = 128
        internal const val IV_LENGTH_BYTES = 12
    }
}

/**
 * Triển khai mã hóa bằng Android Keystore (AES-256-GCM).
 * Khóa gốc nằm trong phần cứng/TEE của thiết bị và không bao giờ rời khỏi Keystore.
 * Không bao giờ hạ cấp âm thầm về PassThroughSecretCipher trên thiết bị Android production.
 */
class AndroidKeystoreSecretCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : SecretCipher {

    private val lock = Any()

    @Volatile
    private var cachedKey: SecretKey? = null

    override fun encrypt(plainText: String): String {
        val trimmed = plainText.trim()
        if (trimmed.isEmpty()) return ""
        if (isEncrypted(trimmed)) return trimmed

        return synchronized(lock) {
            try {
                encryptWithKey(trimmed, getOrCreateKey())
            } catch (e: KeyPermanentlyInvalidatedException) {
                logWarning("Android Keystore key bị vô hiệu hóa khi mã hóa — thử tạo khóa mới.", e)
                recreateKeyAndEncrypt(trimmed)
            } catch (e: UnrecoverableKeyException) {
                logWarning("Android Keystore không khôi phục được khóa khi mã hóa — thử tạo khóa mới.", e)
                recreateKeyAndEncrypt(trimmed)
            } catch (e: KeyStoreException) {
                logWarning("Lỗi Android Keystore khi mã hóa secret.", e)
                throw SecretCipherException("Không thể truy cập Android Keystore để mã hóa API Key.", e)
            } catch (e: GeneralSecurityException) {
                logWarning("Lỗi bảo mật khi mã hóa secret bằng Android Keystore.", e)
                throw SecretCipherException("Không thể mã hóa API Key an toàn trên thiết bị.", e)
            }
        }
    }

    private fun recreateKeyAndEncrypt(trimmed: String): String {
        return try {
            deleteKeyQuietly()
            cachedKey = null
            encryptWithKey(trimmed, getOrCreateKey())
        } catch (e: Throwable) {
            logWarning("Không thể tạo lại khóa Android Keystore sau khi bị vô hiệu hóa.", e)
            throw SecretCipherException("Không thể mã hóa API Key sau khi khởi tạo lại Keystore.", e)
        }
    }

    private fun encryptWithKey(trimmed: String, secretKey: SecretKey): String {
        val cipher = Cipher.getInstance(SecretCipher.TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + cipherBytes.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
        return SecretCipher.ENCRYPTED_PREFIX + Base64.getEncoder().withoutPadding().encodeToString(combined)
    }

    override fun decrypt(storedValue: String): String {
        return when (val result = decryptDetailed(storedValue)) {
            is SecretDecryptResult.Success -> result.value
            is SecretDecryptResult.LegacyPlaintext -> result.value
            is SecretDecryptResult.Failed -> ""
        }
    }

    override fun decryptDetailed(storedValue: String): SecretDecryptResult {
        val trimmed = storedValue.trim()
        if (trimmed.isEmpty()) return SecretDecryptResult.Success("")
        if (!isEncrypted(trimmed)) {
            // Tương thích ngược với secret plaintext cũ để migrate mượt mà ở lần đọc đầu tiên.
            return SecretDecryptResult.LegacyPlaintext(trimmed)
        }

        return synchronized(lock) {
            try {
                val payload = trimmed.removePrefix(SecretCipher.ENCRYPTED_PREFIX)
                val combined = Base64.getDecoder().decode(payload)
                if (combined.size <= SecretCipher.IV_LENGTH_BYTES) {
                    logWarning("Dữ liệu mã hóa không đủ độ dài IV.")
                    return@synchronized SecretDecryptResult.Failed("Dữ liệu secret đã lưu bị hỏng.")
                }
                val iv = combined.copyOfRange(0, SecretCipher.IV_LENGTH_BYTES)
                val cipherBytes = combined.copyOfRange(SecretCipher.IV_LENGTH_BYTES, combined.size)
                val secretKey = getOrCreateKey()
                val cipher = Cipher.getInstance(SecretCipher.TRANSFORMATION)
                val spec = GCMParameterSpec(SecretCipher.GCM_TAG_BITS, iv)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
                val plain = String(cipher.doFinal(cipherBytes), Charsets.UTF_8).trim()
                SecretDecryptResult.Success(plain)
            } catch (e: KeyPermanentlyInvalidatedException) {
                logWarning("Khóa Android Keystore đã bị vô hiệu hóa — cần nhập lại API Key/OAuth.", e)
                cachedKey = null
                SecretDecryptResult.Failed("Khóa bảo mật thiết bị đã thay đổi. Vui lòng nhập lại API Key / đăng nhập lại Cloud.", e)
            } catch (e: AEADBadTagException) {
                logWarning("Xác thực thẻ GCM thất bại khi giải mã secret (dữ liệu hỏng hoặc khác khóa).", e)
                SecretDecryptResult.Failed("Không thể xác thực dữ liệu mã hóa đã lưu.", e)
            } catch (e: KeyStoreException) {
                logWarning("Lỗi Keystore khi giải mã secret.", e)
                cachedKey = null
                SecretDecryptResult.Failed("Không thể truy cập Android Keystore.", e)
            } catch (e: IllegalArgumentException) {
                logWarning("Chuỗi Base64 của secret bị lỗi.", e)
                SecretDecryptResult.Failed("Dữ liệu secret mã hóa sai định dạng.", e)
            } catch (e: GeneralSecurityException) {
                logWarning("Lỗi bảo mật khi giải mã secret.", e)
                SecretDecryptResult.Failed("Giải mã secret thất bại.", e)
            }
        }
    }

    private fun getOrCreateKey(): SecretKey {
        cachedKey?.let { return it }
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) {
            cachedKey = existing
            return existing
        }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey().also { cachedKey = it }
    }

    private fun deleteKeyQuietly() {
        runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(keyAlias)) {
                keyStore.deleteEntry(keyAlias)
            }
        }
    }

    private fun logWarning(message: String, cause: Throwable? = null) {
        runCatching {
            if (cause != null) Log.w(TAG, message, cause) else Log.w(TAG, message)
        }
    }

    companion object {
        private const val TAG = "SecretCipher"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "smartscan_secret_master_key_v1"

        /**
         * Luôn trả về [AndroidKeystoreSecretCipher] trên Android production (khởi tạo lười, có retry).
         * Tuyệt đối KHÔNG hạ cấp âm thầm về [PassThroughSecretCipher].
         */
        fun create(keyAlias: String = DEFAULT_KEY_ALIAS): SecretCipher {
            return AndroidKeystoreSecretCipher(keyAlias)
        }
    }
}

/**
 * Fallback không mã hóa dành riêng cho môi trường JVM unit test không có AndroidKeyStore.
 */
object PassThroughSecretCipher : SecretCipher {
    override fun encrypt(plainText: String): String = plainText.trim()
    override fun decrypt(storedValue: String): String = storedValue.trim()
    override fun isEncrypted(value: String): Boolean = false
}

/**
 * Cipher AES-256-GCM trong bộ nhớ dùng cho JVM unit test kiểm chứng quy trình mã hóa/migrate.
 */
class SoftwareAesSecretCipher(
    keyBytes: ByteArray = generateRandomKey()
) : SecretCipher {
    private val key = SecretKeySpec(keyBytes, "AES")
    private val random = SecureRandom()

    override fun encrypt(plainText: String): String {
        val trimmed = plainText.trim()
        if (trimmed.isEmpty()) return ""
        if (isEncrypted(trimmed)) return trimmed

        val iv = ByteArray(SecretCipher.IV_LENGTH_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance(SecretCipher.TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(SecretCipher.GCM_TAG_BITS, iv))
        val cipherBytes = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + cipherBytes.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
        return SecretCipher.ENCRYPTED_PREFIX + Base64.getEncoder().withoutPadding().encodeToString(combined)
    }

    override fun decrypt(storedValue: String): String {
        val trimmed = storedValue.trim()
        if (trimmed.isEmpty()) return ""
        if (!isEncrypted(trimmed)) return trimmed

        return runCatching {
            val combined = Base64.getDecoder().decode(trimmed.removePrefix(SecretCipher.ENCRYPTED_PREFIX))
            if (combined.size <= SecretCipher.IV_LENGTH_BYTES) return@runCatching ""
            val iv = combined.copyOfRange(0, SecretCipher.IV_LENGTH_BYTES)
            val cipherBytes = combined.copyOfRange(SecretCipher.IV_LENGTH_BYTES, combined.size)
            val cipher = Cipher.getInstance(SecretCipher.TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(SecretCipher.GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8).trim()
        }.getOrDefault("")
    }

    companion object {
        fun generateRandomKey(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }
    }
}
