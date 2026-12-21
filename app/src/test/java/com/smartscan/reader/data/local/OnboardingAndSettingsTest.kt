package com.smartscan.reader.data.local

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.smartscan.reader.domain.ai.AiProviderConfig
import com.smartscan.reader.domain.ai.AiProviderType
import com.smartscan.reader.domain.backup.BackupRestoreManager
import com.smartscan.reader.domain.backup.SettingsBackup
import com.smartscan.reader.domain.onboarding.OnboardingDecision
import com.smartscan.reader.domain.onboarding.OnboardingResolver
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingAndSettingsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun onboardingResolverShowsDialogOnlyForBrandNewEmptyInstall() {
        assertEquals(
            OnboardingDecision.ShowOnboardingDialog,
            OnboardingResolver.resolve(
                hasCompletedOnboarding = false,
                vocabCount = 0,
                documentCount = 0
            )
        )
    }

    @Test
    fun onboardingResolverPreservesEnglishTabForUpgradingUsersWithVocabOrDocuments() {
        assertEquals(
            OnboardingDecision.AutoCompleteExistingUser(enableEnglishAddon = true),
            OnboardingResolver.resolve(
                hasCompletedOnboarding = false,
                vocabCount = 5,
                documentCount = 0
            )
        )
        assertEquals(
            OnboardingDecision.AutoCompleteExistingUser(enableEnglishAddon = true),
            OnboardingResolver.resolve(
                hasCompletedOnboarding = false,
                vocabCount = 0,
                documentCount = 2
            )
        )
        assertEquals(
            OnboardingDecision.AutoCompleteExistingUser(enableEnglishAddon = true),
            OnboardingResolver.resolve(
                hasCompletedOnboarding = false,
                vocabCount = 3,
                documentCount = 4
            )
        )
    }

    @Test
    fun onboardingResolverReturnsAlreadyCompletedWhenFlagIsTrue() {
        assertEquals(
            OnboardingDecision.AlreadyCompleted,
            OnboardingResolver.resolve(
                hasCompletedOnboarding = true,
                vocabCount = 0,
                documentCount = 0
            )
        )
        assertEquals(
            OnboardingDecision.AlreadyCompleted,
            OnboardingResolver.resolve(
                hasCompletedOnboarding = true,
                vocabCount = 10,
                documentCount = 3
            )
        )
    }

    @Test
    fun settingsDataStoreDefaultsAndOnboardingTransitionsPersistCorrectly() = runTest {
        val dataStoreFile = tempFolder.newFile("test_onboarding.preferences_pb")
        val testScope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(
            scope = testScope.backgroundScope,
            produceFile = { dataStoreFile }
        )
        val settingsStore = SettingsDataStore(dataStore = dataStore)

        val initial = settingsStore.getSettings()
        assertFalse(initial.hasCompletedOnboarding)
        assertFalse(initial.englishStudyAddonEnabled)

        settingsStore.completeOnboarding(enableEnglishAddon = false)
        val afterScanOnly = settingsStore.getSettings()
        assertTrue(afterScanOnly.hasCompletedOnboarding)
        assertFalse(afterScanOnly.englishStudyAddonEnabled)

        settingsStore.setEnglishStudyAddonEnabled(true)
        val afterEnableAddon = settingsStore.getSettings()
        assertTrue(afterEnableAddon.hasCompletedOnboarding)
        assertTrue(afterEnableAddon.englishStudyAddonEnabled)

        settingsStore.setEnglishStudyAddonEnabled(false)
        val afterDisableAddon = settingsStore.getSettings()
        assertTrue(afterDisableAddon.hasCompletedOnboarding)
        assertFalse(afterDisableAddon.englishStudyAddonEnabled)

        settingsStore.completeOnboarding(enableEnglishAddon = true)
        val afterCompleteFull = settingsStore.getSettings()
        assertTrue(afterCompleteFull.hasCompletedOnboarding)
        assertTrue(afterCompleteFull.englishStudyAddonEnabled)
    }

    @Test
    fun applySettingsBackupUpdatesAddonFlagOnlyWhenPresent() = runTest {
        val dataStoreFile = tempFolder.newFile("test_backup_addon.preferences_pb")
        val testScope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(
            scope = testScope.backgroundScope,
            produceFile = { dataStoreFile }
        )
        val settingsStore = SettingsDataStore(dataStore = dataStore)
        settingsStore.completeOnboarding(enableEnglishAddon = true)

        // Older backup without englishStudyAddonEnabled -> must preserve current true
        BackupRestoreManager.applySettingsBackup(
            dataStore = settingsStore,
            backup = SettingsBackup(englishStudyAddonEnabled = null),
            restoreSecrets = false
        )
        assertTrue(settingsStore.getSettings().englishStudyAddonEnabled)

        // Explicit false in backup -> updates to false
        BackupRestoreManager.applySettingsBackup(
            dataStore = settingsStore,
            backup = SettingsBackup(englishStudyAddonEnabled = false),
            restoreSecrets = false
        )
        assertFalse(settingsStore.getSettings().englishStudyAddonEnabled)

        // Explicit true in backup -> updates to true
        BackupRestoreManager.applySettingsBackup(
            dataStore = settingsStore,
            backup = SettingsBackup(englishStudyAddonEnabled = true),
            restoreSecrets = false
        )
        assertTrue(settingsStore.getSettings().englishStudyAddonEnabled)
    }

    @Test
    fun setAiProvidersClearsStaleGeminiKeyWhenDisabledOrRemoved() = runTest {
        val dataStoreFile = tempFolder.newFile("test_stale_gemini.preferences_pb")
        val testScope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(
            scope = testScope.backgroundScope,
            produceFile = { dataStoreFile }
        )
        val cipher = SoftwareAesSecretCipher()
        val settingsStore = SettingsDataStore(dataStore = dataStore, secretCipher = cipher)

        val geminiEnabled = AiProviderConfig(
            id = "gem-1",
            type = AiProviderType.GEMINI,
            displayName = "Gemini",
            baseUrl = AiProviderType.GEMINI.defaultBaseUrl,
            encryptedApiKey = cipher.encrypt("AIza-ACTIVE-KEY"),
            selectedModel = "gemini-2.5-flash",
            enabled = true
        )
        settingsStore.setAiProviders(listOf(geminiEnabled))
        var current = settingsStore.getSettings()
        assertEquals("AIza-ACTIVE-KEY", current.geminiApiKey)
        assertTrue(current.hasGeminiApiKey)
        assertTrue(current.hasAnyTextAiProvider)
        assertTrue(current.hasAnyVisionAiProvider)

        // Disable Gemini -> legacy KEY_GEMINI_API_KEY must be wiped immediately
        settingsStore.setAiProviders(listOf(geminiEnabled.copy(enabled = false)))
        current = settingsStore.getSettings()
        assertEquals("", current.geminiApiKey)
        assertFalse(current.hasGeminiApiKey)
        assertFalse(current.hasAnyTextAiProvider)
        assertFalse(current.hasAnyVisionAiProvider)

        // Legacy fallback ONLY applies when aiProviders is empty
        val legacyOnly = AppSettings(geminiApiKey = "AIza-LEGACY", aiProviders = emptyList())
        assertTrue(legacyOnly.hasGeminiApiKey)
        assertTrue(legacyOnly.hasAnyTextAiProvider)

        val nonEmptyDisabledWithStaleLegacy = AppSettings(
            geminiApiKey = "AIza-STALE",
            aiProviders = listOf(geminiEnabled.copy(enabled = false))
        )
        assertFalse(nonEmptyDisabledWithStaleLegacy.hasGeminiApiKey)
        assertFalse(nonEmptyDisabledWithStaleLegacy.hasAnyTextAiProvider)
    }
}
