package com.smartscan.reader.data.local

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Giao diện mã hóa/giải mã secret cục bộ (API Key, token) trước khi ghi vào DataStore.
 * Tách interface để dùng Android Keystore trên thiết bị và fallback an toàn khi chạy JVM unit test.
 */
interface SecretCipher {
    fun encrypt(plainText: String): String
    fun decrypt(storedValue: String): String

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
 */
class AndroidKeystoreSecretCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : SecretCipher {

    private val lock = Any()

    override fun encrypt(plainText: String): String {
        val trimmed = plainText.trim()
        if (trimmed.isEmpty()) return ""
        if (isEncrypted(trimmed)) return trimmed

        return synchronized(lock) {
            val secretKey = getOrCreateKey()
            val cipher = Cipher.getInstance(SecretCipher.TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + cipherBytes.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
            SecretCipher.ENCRYPTED_PREFIX + Base64.getEncoder().withoutPadding().encodeToString(combined)
        }
    }

    override fun decrypt(storedValue: String): String {
        val trimmed = storedValue.trim()
        if (trimmed.isEmpty()) return ""
        if (!isEncrypted(trimmed)) {
            // Tương thích ngược với secret plaintext cũ để migrate mượt mà ở lần đọc đầu tiên.
            return trimmed
        }

        return synchronized(lock) {
            runCatching {
                val payload = trimmed.removePrefix(SecretCipher.ENCRYPTED_PREFIX)
                val combined = Base64.getDecoder().decode(payload)
                if (combined.size <= SecretCipher.IV_LENGTH_BYTES) return@runCatching ""
                val iv = combined.copyOfRange(0, SecretCipher.IV_LENGTH_BYTES)
                val cipherBytes = combined.copyOfRange(SecretCipher.IV_LENGTH_BYTES, combined.size)
                val secretKey = getOrCreateKey()
                val cipher = Cipher.getInstance(SecretCipher.TRANSFORMATION)
                val spec = GCMParameterSpec(SecretCipher.GCM_TAG_BITS, iv)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
                String(cipher.doFinal(cipherBytes), Charsets.UTF_8).trim()
            }.getOrDefault("")
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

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
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "smartscan_secret_master_key_v1"

        /**
         * Tạo cipher Android Keystore trên thiết bị Android thật; fallback an toàn nếu môi trường
         * JVM unit test không có AndroidKeyStore provider.
         */
        fun createOrFallback(keyAlias: String = DEFAULT_KEY_ALIAS): SecretCipher {
            return runCatching {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
                ks.load(null)
                AndroidKeystoreSecretCipher(keyAlias)
            }.getOrElse {
                PassThroughSecretCipher
            }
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
