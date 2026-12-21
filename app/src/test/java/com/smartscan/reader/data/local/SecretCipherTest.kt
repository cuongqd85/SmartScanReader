package com.smartscan.reader.data.local

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SecretCipherTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun softwareAesCipherEncryptsAndDecryptsWithRandomIv() {
        val cipher = SoftwareAesSecretCipher()
        val secret = "AIzaSy-TEST-SECRET-KEY-987654"
        val enc1 = cipher.encrypt(secret)
        val enc2 = cipher.encrypt(secret)

        assertTrue(cipher.isEncrypted(enc1))
        assertTrue(enc1.startsWith(SecretCipher.ENCRYPTED_PREFIX))
        assertNotEquals("Each encryption must use a fresh random IV", enc1, enc2)
        assertFalse(enc1.contains("TEST-SECRET-KEY"))
        assertEquals(secret, cipher.decrypt(enc1))
        assertEquals(secret, cipher.decrypt(enc2))
    }

    @Test
    fun cipherHandlesBlankAndLegacyPlaintextAndCorruptCiphertextSafely() {
        val cipher = SoftwareAesSecretCipher()
        assertEquals("", cipher.encrypt("   "))
        assertEquals("", cipher.decrypt("   "))
        assertEquals("legacy-plain-key", cipher.decrypt("legacy-plain-key"))
        assertEquals("", cipher.decrypt("${SecretCipher.ENCRYPTED_PREFIX}not-valid-base64!!!"))

        val encrypted = cipher.encrypt("my-key")
        assertEquals(encrypted, cipher.encryptIfNeeded(encrypted))
    }

    @Test
    fun settingsDataStoreMigratesLegacyPlaintextGeminiKeyToEncryptedStorage() = runTest {
        val dsFile = File(tempFolder.newFolder("ds"), "settings.preferences_pb")
        val rawDataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { dsFile }
        )
        val legacyKey = "AIzaLEGACY_PLAINTEXT_KEY"
        rawDataStore.edit { prefs ->
            prefs[stringPreferencesKey("gemini_api_key")] = legacyKey
        }

        val cipher = SoftwareAesSecretCipher()
        val settingsDataStore = SettingsDataStore(rawDataStore, secretCipher = cipher)

        // Lần đọc đầu tiên tự động giải mã & migrate sang encrypted storage + seed danh sách AI provider
        val settings = settingsDataStore.getSettings()
        assertEquals(legacyKey, settings.geminiApiKey)
        assertEquals(1, settings.aiProviders.size)
        assertTrue(cipher.isEncrypted(settings.aiProviders.first().encryptedApiKey))
        assertFalse(settings.aiProviders.first().encryptedApiKey.contains("PLAINTEXT"))
        assertEquals(legacyKey, settingsDataStore.decryptApiKey(settings.aiProviders.first().encryptedApiKey))

        // Xác minh key thô lưu trong DataStore đã thực sự được mã hóa
        var storedRaw = ""
        rawDataStore.edit { prefs ->
            storedRaw = prefs[stringPreferencesKey("gemini_api_key")].orEmpty()
        }
        assertTrue(cipher.isEncrypted(storedRaw))
        assertFalse(storedRaw.contains("LEGACY_PLAINTEXT"))
    }
}
