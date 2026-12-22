package com.smartscan.reader.domain.ai

import com.smartscan.reader.data.local.SoftwareAesSecretCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiConfigPortabilityTest {

    private val cipher = SoftwareAesSecretCipher()

    private fun sampleProviders(): List<AiProviderConfig> = listOf(
        AiProviderConfig(
            id = "p1",
            type = AiProviderType.GEMINI,
            displayName = "Gemini Chính",
            baseUrl = AiProviderType.GEMINI.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("AIza-SECRET-111"),
            selectedModel = "gemini-3-flash-preview",
            priority = 0
        ),
        AiProviderConfig(
            id = "p2",
            type = AiProviderType.OPENROUTER,
            displayName = "OpenRouter Backup",
            baseUrl = AiProviderType.OPENROUTER.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("sk-or-v1-SECRET-222"),
            selectedModel = "google/gemini-2.5-flash",
            priority = 1,
            customHeaders = mapOf("X-Custom" to "demo")
        )
    )

    @Test
    fun roundTripsPlainJsonConfig() {
        val routing = AiTaskRouting(defaultProviderId = "p1", visionProviderId = "p2", autoFallbackEnabled = true)
        val exported = AiConfigPortability.exportToJson(
            providers = sampleProviders(),
            routing = routing,
            decryptKey = cipher::decrypt,
            password = null
        )
        assertTrue(exported.contains("AIza-SECRET-111"))
        val inspection = AiConfigPortability.inspectImportJson(exported).getOrThrow()
        assertFalse(inspection.isEncrypted)
        assertEquals(2, inspection.providerCount)

        val imported = AiConfigPortability.importFromJson(exported).getOrThrow()
        assertEquals(2, imported.providers.size)
        assertEquals("AIza-SECRET-111", imported.providers[0].apiKey)
        assertEquals("demo", imported.providers[1].customHeaders["X-Custom"])
        assertEquals("p2", imported.routing.visionProviderId)
    }

    @Test
    fun roundTripsPasswordEncryptedAes256JsonAndHidesSecrets() {
        val exported = AiConfigPortability.exportToJson(
            providers = sampleProviders(),
            routing = AiTaskRouting(defaultProviderId = "p1"),
            decryptKey = cipher::decrypt,
            password = "StrongPassword@2026"
        )
        assertFalse("Encrypted export must never expose raw API keys", exported.contains("AIza-SECRET-111"))
        assertFalse(exported.contains("sk-or-v1-SECRET-222"))
        assertTrue(exported.contains("PBKDF2WithHmacSHA256"))
        assertTrue(exported.contains("AES/GCM/NoPadding"))

        val inspection = AiConfigPortability.inspectImportJson(exported).getOrThrow()
        assertTrue(inspection.isEncrypted)

        val noPw = AiConfigPortability.importFromJson(exported, password = null)
        assertTrue(noPw.isFailure)
        assertTrue(noPw.exceptionOrNull() is PasswordRequiredException)

        val wrongPw = AiConfigPortability.importFromJson(exported, password = "WrongPassword")
        assertTrue(wrongPw.isFailure)
        assertTrue(wrongPw.exceptionOrNull() is InvalidPasswordException)
        assertTrue(wrongPw.exceptionOrNull()!!.message!!.contains("Mật khẩu"))

        val ok = AiConfigPortability.importFromJson(exported, password = "StrongPassword@2026").getOrThrow()
        assertEquals(2, ok.providers.size)
        assertEquals("AIza-SECRET-111", ok.providers[0].apiKey)
        assertEquals("sk-or-v1-SECRET-222", ok.providers[1].apiKey)
    }

    @Test
    fun mergeModeKeepsExistingKeysAndSkipsDuplicates() {
        val existing = sampleProviders()
        val importedBundle = AiConfigExportBundle(
            providers = listOf(
                PortableAiProvider(
                    id = "dup-id",
                    type = AiProviderType.GEMINI,
                    displayName = "Gemini Duplicate",
                    baseUrl = AiProviderType.GEMINI.defaultBaseUrl,
                    apiKey = "AIza-SECRET-111",
                    selectedModel = "gemini-3-flash-preview"
                ),
                PortableAiProvider(
                    id = "new-groq",
                    type = AiProviderType.GROQ,
                    displayName = "Groq Fast",
                    baseUrl = AiProviderType.GROQ.defaultBaseUrl,
                    apiKey = "gsk_NEW_KEY_333",
                    selectedModel = "llama-3.3-70b-versatile"
                )
            )
        )
        val merged = AiConfigPortability.mergeProviders(
            existing = existing,
            existingRouting = AiTaskRouting(defaultProviderId = "p1"),
            importedBundle = importedBundle,
            encryptKey = cipher::encrypt,
            decryptKey = cipher::decrypt,
            replaceExisting = false
        )
        assertEquals(3, merged.mergedProviders.size)
        assertEquals(1, merged.addedCount)
        assertEquals(1, merged.skippedDuplicateCount)
        assertEquals("p1", merged.resolvedRouting.defaultProviderId)
        val groq = merged.mergedProviders.first { it.type == AiProviderType.GROQ }
        assertTrue(cipher.isEncrypted(groq.encryptedApiKey))
        assertEquals("gsk_NEW_KEY_333", cipher.decrypt(groq.encryptedApiKey))
    }

    @Test
    fun replaceModeNormalizesUrlDeduplicatesIdsAndRejectsUnsupportedCryptoParams() {
        val bundle = AiConfigExportBundle(
            providers = listOf(
                PortableAiProvider(
                    id = "same-id",
                    type = AiProviderType.OPENAI,
                    displayName = "OpenAI A",
                    baseUrl = "https://api.openai.com/v1/",
                    apiKey = "sk-1",
                    selectedModel = "  gpt-4o-mini  "
                ),
                PortableAiProvider(
                    id = "same-id",
                    type = AiProviderType.GROQ,
                    displayName = "Groq B",
                    baseUrl = "https://api.groq.com/openai/v1///",
                    apiKey = "gsk-2",
                    selectedModel = "llama-3.3-70b-versatile"
                )
            )
        )
        val replaced = AiConfigPortability.mergeProviders(
            existing = emptyList(),
            existingRouting = AiTaskRouting(),
            importedBundle = bundle,
            encryptKey = cipher::encrypt,
            decryptKey = cipher::decrypt,
            replaceExisting = true
        )
        assertEquals(2, replaced.mergedProviders.size)
        assertEquals(2, replaced.mergedProviders.map { it.id }.toSet().size)
        assertEquals("gpt-4o-mini", replaced.mergedProviders[0].selectedModel)
        assertFalse(replaced.mergedProviders[0].baseUrl.endsWith("/"))
        assertFalse(replaced.mergedProviders[1].baseUrl.endsWith("/"))

        val tamperedEnvelope = """
            {
              "version": 1,
              "encrypted": true,
              "kdf": "WeakKdf",
              "cipher": "AES/GCM/NoPadding",
              "iterations": 120000,
              "saltBase64": "AAAA",
              "ivBase64": "AAAA",
              "ciphertextBase64": "AAAA"
            }
        """.trimIndent()
        val failKdf = AiConfigPortability.importFromJson(tamperedEnvelope, password = "pw")
        assertTrue(failKdf.isFailure)
    }
}
