package com.smartscan.reader.domain.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class PortableAiProvider(
    val id: String,
    val type: AiProviderType,
    val displayName: String,
    val baseUrl: String,
    val apiKey: String = "",
    val selectedModel: String = "",
    val audioModel: String = "",
    val enabled: Boolean = true,
    val priority: Int = 0,
    val customHeaders: Map<String, String> = emptyMap()
)

@Serializable
data class AiConfigExportBundle(
    val schemaVersion: Int = AiConfigPortability.CURRENT_SCHEMA_VERSION,
    val exportedAt: Long = 0L,
    val encrypted: Boolean = false,
    val providers: List<PortableAiProvider> = emptyList(),
    val routing: AiTaskRouting = AiTaskRouting()
)

@Serializable
data class AiConfigExportEnvelope(
    val schemaVersion: Int = AiConfigPortability.CURRENT_SCHEMA_VERSION,
    val encrypted: Boolean = true,
    val kdf: String = AiConfigPortability.KDF_ALGORITHM,
    val iterations: Int = AiConfigPortability.PBKDF2_ITERATIONS,
    val cipher: String = AiConfigPortability.CIPHER_ALGORITHM,
    val saltBase64: String,
    val ivBase64: String,
    val ciphertextBase64: String
)

data class ImportInspection(
    val isEncrypted: Boolean,
    val providerCount: Int? = null
)

data class ProviderMergeResult(
    val mergedProviders: List<AiProviderConfig>,
    val addedCount: Int,
    val skippedDuplicateCount: Int,
    val resolvedRouting: AiTaskRouting
)

class PasswordRequiredException(message: String) : IllegalArgumentException(message)
class InvalidPasswordException(message: String) : IllegalArgumentException(message)

/**
 * Import / Export riêng biệt bộ cấu hình đa AI Provider dạng JSON (file SAF hoặc copy/paste).
 * Hỗ trợ tùy chọn mã hóa AES-256-GCM với khóa dẫn xuất PBKDF2WithHmacSHA256.
 */
object AiConfigPortability {
    const val CURRENT_SCHEMA_VERSION = 1
    const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    const val CIPHER_ALGORITHM = "AES/GCM/NoPadding"
    const val PBKDF2_ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    fun buildExportFileName(timestampMillis: Long = System.currentTimeMillis()): String {
        val formatter = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        return "SmartScan_AI_Keys_${formatter.format(java.util.Date(timestampMillis))}.json"
    }

    fun exportToJson(
        providers: List<AiProviderConfig>,
        routing: AiTaskRouting,
        decryptKey: (String) -> String,
        password: String? = null,
        exportedAt: Long = System.currentTimeMillis()
    ): String {
        val portableProviders = providers.map { cfg ->
            PortableAiProvider(
                id = cfg.id,
                type = cfg.type,
                displayName = cfg.displayName,
                baseUrl = cfg.baseUrl,
                apiKey = decryptKey(cfg.encryptedApiKey),
                selectedModel = cfg.selectedModel,
                audioModel = cfg.audioModel,
                enabled = cfg.enabled,
                priority = cfg.priority,
                customHeaders = cfg.customHeaders
            )
        }
        val bundle = AiConfigExportBundle(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            exportedAt = exportedAt,
            encrypted = false,
            providers = portableProviders,
            routing = routing
        )
        val plainJson = json.encodeToString(bundle)
        val cleanPassword = password?.takeIf { it.isNotEmpty() } ?: return plainJson
        return encryptBundleJson(plainJson, cleanPassword)
    }

    fun inspectImportJson(rawJson: String): Result<ImportInspection> = runCatching {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "Dữ liệu JSON đang trống." }
        val element = runCatching { json.parseToJsonElement(trimmed).jsonObject }
            .getOrElse { throw IllegalArgumentException("Định dạng JSON không hợp lệ.") }
        val isEncrypted = element["encrypted"]?.jsonPrimitive?.booleanOrNull == true
        if (isEncrypted) {
            ImportInspection(isEncrypted = true, providerCount = null)
        } else {
            val bundle = runCatching { json.decodeFromString<AiConfigExportBundle>(trimmed) }
                .getOrElse { throw IllegalArgumentException("Cấu trúc JSON cấu hình AI không đúng.") }
            require(bundle.schemaVersion in 1..CURRENT_SCHEMA_VERSION) {
                "Phiên bản cấu hình AI (${bundle.schemaVersion}) chưa được hỗ trợ."
            }
            ImportInspection(isEncrypted = false, providerCount = bundle.providers.size)
        }
    }

    fun importFromJson(
        rawJson: String,
        password: String? = null
    ): Result<AiConfigExportBundle> = runCatching {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "Dữ liệu JSON đang trống." }
        val rootObj = runCatching { json.parseToJsonElement(trimmed).jsonObject }
            .getOrElse { throw IllegalArgumentException("Định dạng JSON không hợp lệ.") }
        val isEncrypted = rootObj["encrypted"]?.jsonPrimitive?.booleanOrNull == true

        val plainBundleJson = if (isEncrypted) {
            if (password.isNullOrEmpty()) {
                throw PasswordRequiredException(
                    "Bản cấu hình này đã được mã hóa. Vui lòng nhập mật khẩu để giải mã."
                )
            }
            val envelope = runCatching { json.decodeFromString<AiConfigExportEnvelope>(trimmed) }
                .getOrElse { throw IllegalArgumentException("Gói cấu hình mã hóa bị hỏng hoặc thiếu trường dữ liệu.") }
            require(envelope.schemaVersion in 1..CURRENT_SCHEMA_VERSION) {
                "Phiên bản cấu hình AI (${envelope.schemaVersion}) chưa được hỗ trợ."
            }
            decryptEnvelopeJson(envelope, password)
        } else {
            trimmed
        }

        val bundle = runCatching { json.decodeFromString<AiConfigExportBundle>(plainBundleJson) }
            .getOrElse { throw IllegalArgumentException("Nội dung cấu hình AI bị lỗi JSON.") }
        require(bundle.schemaVersion in 1..CURRENT_SCHEMA_VERSION) {
            "Phiên bản cấu hình AI (${bundle.schemaVersion}) chưa được hỗ trợ."
        }
        bundle
    }

    fun mergeProviders(
        existing: List<AiProviderConfig>,
        existingRouting: AiTaskRouting,
        importedBundle: AiConfigExportBundle,
        encryptKey: (String) -> String,
        decryptKey: (String) -> String,
        replaceExisting: Boolean = false
    ): ProviderMergeResult {
        if (replaceExisting) {
            val usedIds = mutableSetOf<String>()
            val replaced = importedBundle.providers.mapIndexed { idx, p ->
                val safeId = if (p.id.isNotBlank() && p.id !in usedIds) p.id else UUID.randomUUID().toString()
                usedIds.add(safeId)
                AiProviderConfig(
                    id = safeId,
                    type = p.type,
                    displayName = p.displayName.trim().ifEmpty { p.type.displayName },
                    baseUrl = p.baseUrl.trim().ifEmpty { p.type.defaultBaseUrl }.trimEnd('/'),
                    encryptedApiKey = encryptKey(p.apiKey.trim()),
                    selectedModel = p.selectedModel.trim(),
                    audioModel = p.audioModel.trim(),
                    enabled = p.enabled,
                    priority = idx,
                    customHeaders = p.customHeaders
                )
            }
            return ProviderMergeResult(
                mergedProviders = replaced,
                addedCount = replaced.size,
                skippedDuplicateCount = 0,
                resolvedRouting = sanitizeRouting(importedBundle.routing, replaced)
            )
        }

        val merged = existing.toMutableList()
        val usedIds = merged.map { it.id }.toMutableSet()
        val existingSignatures = merged.map {
            signatureOf(it.type, it.effectiveBaseUrl(), decryptKey(it.encryptedApiKey), it.effectiveModel())
        }.toMutableSet()
        var added = 0
        var skipped = 0
        var nextPriority = (merged.maxOfOrNull { it.priority } ?: -1) + 1

        for (p in importedBundle.providers) {
            val cleanBaseUrl = p.baseUrl.trim().ifEmpty { p.type.defaultBaseUrl }.trimEnd('/')
            val cleanKey = p.apiKey.trim()
            val cleanModel = p.selectedModel.trim()
            val sig = signatureOf(p.type, cleanBaseUrl, cleanKey, cleanModel)
            if (sig in existingSignatures) {
                skipped++
                continue
            }
            val safeId = if (p.id.isNotBlank() && p.id !in usedIds) p.id else UUID.randomUUID().toString()
            usedIds.add(safeId)
            existingSignatures.add(sig)
            merged.add(
                AiProviderConfig(
                    id = safeId,
                    type = p.type,
                    displayName = p.displayName.trim().ifEmpty { p.type.displayName },
                    baseUrl = cleanBaseUrl,
                    encryptedApiKey = encryptKey(cleanKey),
                    selectedModel = cleanModel,
                    audioModel = p.audioModel.trim(),
                    enabled = p.enabled,
                    priority = nextPriority++,
                    customHeaders = p.customHeaders
                )
            )
            added++
        }

        val routing = if (existing.isEmpty()) {
            sanitizeRouting(importedBundle.routing, merged)
        } else {
            sanitizeRouting(existingRouting, merged)
        }

        return ProviderMergeResult(
            mergedProviders = merged,
            addedCount = added,
            skippedDuplicateCount = skipped,
            resolvedRouting = routing
        )
    }

    private fun signatureOf(
        type: AiProviderType,
        baseUrl: String,
        plainKey: String,
        model: String
    ): String {
        return "${type.name}|${baseUrl.trim().trimEnd('/').lowercase()}|${plainKey.trim()}|${model.trim().lowercase()}"
    }

    private fun sanitizeRouting(routing: AiTaskRouting, providers: List<AiProviderConfig>): AiTaskRouting {
        val ids = providers.map { it.id }.toSet()
        return routing.copy(
            defaultProviderId = routing.defaultProviderId.takeIf { it in ids }.orEmpty(),
            visionProviderId = routing.visionProviderId.takeIf { it in ids }.orEmpty(),
            textProviderId = routing.textProviderId.takeIf { it in ids }.orEmpty(),
            audioProviderId = routing.audioProviderId.takeIf { it in ids }.orEmpty()
        )
    }

    private fun encryptBundleJson(plainJson: String, password: String): String {
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val plainBytes = plainJson.toByteArray(Charsets.UTF_8)
        val secretKey = deriveAesKey(password, salt, PBKDF2_ITERATIONS)
        val ciphertext = try {
            val cipher = Cipher.getInstance(CIPHER_ALGORITHM)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(plainBytes)
        } finally {
            plainBytes.fill(0)
        }

        val encoder = Base64.getEncoder().withoutPadding()
        val envelope = AiConfigExportEnvelope(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            encrypted = true,
            kdf = KDF_ALGORITHM,
            iterations = PBKDF2_ITERATIONS,
            cipher = CIPHER_ALGORITHM,
            saltBase64 = encoder.encodeToString(salt),
            ivBase64 = encoder.encodeToString(iv),
            ciphertextBase64 = encoder.encodeToString(ciphertext)
        )
        return json.encodeToString(envelope)
    }

    private fun decryptEnvelopeJson(envelope: AiConfigExportEnvelope, password: String): String {
        require(envelope.kdf == KDF_ALGORITHM) {
            "Thuật toán dẫn xuất khóa (${envelope.kdf}) không được hỗ trợ."
        }
        require(envelope.cipher == CIPHER_ALGORITHM) {
            "Thuật toán mã hóa (${envelope.cipher}) không được hỗ trợ."
        }
        val decoder = Base64.getMimeDecoder()
        val salt = decoder.decode(envelope.saltBase64)
        val iv = decoder.decode(envelope.ivBase64)
        val ciphertext = decoder.decode(envelope.ciphertextBase64)
        require(envelope.iterations in 10_000..1_000_000) {
            "Số vòng lặp PBKDF2 không hợp lệ."
        }
        val secretKey = deriveAesKey(password, salt, envelope.iterations)
        return try {
            val cipher = Cipher.getInstance(CIPHER_ALGORITHM)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: AEADBadTagException) {
            throw InvalidPasswordException("Mật khẩu giải mã không đúng hoặc dữ liệu đã bị thay đổi.")
        } catch (_: Exception) {
            throw InvalidPasswordException("Không thể giải mã cấu hình AI. Vui lòng kiểm tra lại mật khẩu.")
        }
    }

    private fun deriveAesKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        val keyBytes = try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
        return try {
            SecretKeySpec(keyBytes, "AES")
        } finally {
            keyBytes.fill(0)
        }
    }
}
