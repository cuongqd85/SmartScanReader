package com.smartscan.reader.domain.tts

import com.smartscan.reader.data.local.AppSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AiVoiceTtsManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeSynthesizer(
        var resultFactory: (text: String) -> Result<SynthesizedAudio>
    ) : AiSpeechSynthesizer {
        var callCount = 0

        override suspend fun synthesizeSpeech(
            apiKey: String,
            model: String,
            text: String,
            voiceName: String,
            customEndpoint: String
        ): Result<SynthesizedAudio> {
            callCount++
            return resultFactory(text)
        }
    }

    private fun sampleWav(payloadSize: Int = 200): ByteArray {
        val pcm = ByteArray(payloadSize) { (it % 127).toByte() }
        return WavEncoder.pcmToWav(pcm, sampleRate = 24_000)
    }

    @Test
    fun computeCacheKeyIsDeterministicAndSensitiveToInputs() {
        val k1 = AiVoiceTtsManager.computeCacheKey(
            text = "  Hello   world! ",
            accent = TtsAccent.US,
            model = "gemini-2.5-flash-preview-tts",
            voiceName = "Kore"
        )
        val k2 = AiVoiceTtsManager.computeCacheKey(
            text = "Hello world!",
            accent = TtsAccent.US,
            model = "gemini-2.5-flash-preview-tts",
            voiceName = "Kore"
        )
        val kUk = AiVoiceTtsManager.computeCacheKey(
            text = "Hello world!",
            accent = TtsAccent.UK,
            model = "gemini-2.5-flash-preview-tts",
            voiceName = "Kore"
        )
        val kEndpoint = AiVoiceTtsManager.computeCacheKey(
            text = "Hello world!",
            accent = TtsAccent.US,
            model = "gemini-2.5-flash-preview-tts",
            voiceName = "Kore",
            customEndpoint = "https://example.com/tts"
        )

        assertEquals(64, k1.length)
        assertEquals(k1, k2)
        assertNotEquals(k1, kUk)
        assertNotEquals(k1, kEndpoint)
    }

    @Test
    fun wavEncoderWrapsPcmAndPreservesExistingWav() {
        val pcm = byteArrayOf(1, 2, 3, 4, 5, 6)
        val wav = WavEncoder.ensureWavBytes(pcm, mimeType = "audio/L16;codec=pcm;rate=16000")
        assertTrue(WavEncoder.isWavFormat(wav))
        assertEquals(44 + pcm.size, wav.size)
        val sampleRate = ByteBuffer.wrap(wav, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals(16_000, sampleRate)

        val preserved = WavEncoder.ensureWavBytes(wav, mimeType = "audio/wav")
        assertEquals(wav.size, preserved.size)
        assertEquals(16_000, ByteBuffer.wrap(preserved, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int)
    }

    @Test
    fun cacheHitWorksOfflineWithoutApiKeyAndClearCacheDeletesFiles() = runTest {
        val dir = tempFolder.newFolder("tts_audio")
        val synth = FakeSynthesizer { Result.success(SynthesizedAudio(sampleWav(256))) }
        val onlineSettings = AppSettings(
            geminiApiKey = "AIzaTEST",
            voiceProviderMode = VoiceProviderMode.AI_PREFERRED
        )
        val manager = AiVoiceTtsManager(
            cacheDir = dir,
            synthesizer = synth,
            settingsProvider = { onlineSettings }
        )

        // Lần 1: miss -> gọi API và lưu .wav
        val first = manager.getOrSynthesizeAudio("Practice daily.", TtsAccent.US).getOrThrow()
        assertFalse(first.fromCache)
        assertEquals(1, synth.callCount)
        assertTrue(first.audioFile.exists())
        assertEquals("wav", first.audioFile.extension)

        // Lần 2: dù không có API key (offline) vẫn phát lại tức thì từ cache
        val offlineSettings = AppSettings(
            geminiApiKey = "",
            voiceProviderMode = VoiceProviderMode.AI_PREFERRED
        )
        val second = manager.getOrSynthesizeAudio(
            text = "Practice daily.",
            accent = TtsAccent.US,
            settingsOverride = offlineSettings
        ).getOrThrow()
        assertTrue(second.fromCache)
        assertEquals(first.audioFile.absolutePath, second.audioFile.absolutePath)
        assertEquals(1, synth.callCount)

        // Thống kê và dọn cache
        val statsBefore = manager.getCacheStats()
        assertEquals(1, statsBefore.fileCount)
        assertEquals(44L + 256L, statsBefore.totalBytes)

        val deleted = manager.clearCache()
        assertEquals(1, deleted)
        assertEquals(0, manager.getCacheStats().fileCount)
        assertEquals(0L, manager.getCacheStats().totalBytes)
    }

    @Test
    fun missingApiKeyOrSynthFailureReturnsFailureForGracefulFallback() = runTest {
        val dir = tempFolder.newFolder("tts_fallback")
        val synth = FakeSynthesizer { Result.failure(IllegalStateException("Model has no audio")) }
        val manager = AiVoiceTtsManager(
            cacheDir = dir,
            synthesizer = synth,
            settingsProvider = { AppSettings(geminiApiKey = "") }
        )

        val noKey = manager.getOrSynthesizeAudio("New uncached sentence.", TtsAccent.US)
        assertTrue(noKey.isFailure)
        assertEquals(0, synth.callCount)

        val modelFail = manager.getOrSynthesizeAudio(
            text = "New uncached sentence.",
            accent = TtsAccent.US,
            settingsOverride = AppSettings(geminiApiKey = "AIzaTEST")
        )
        assertTrue(modelFail.isFailure)
        assertEquals(1, synth.callCount)
        assertEquals(0, manager.getCacheStats().fileCount)
    }

    @Test
    fun evictIfNeededRemovesOldestFilesFirst() {
        val dir = tempFolder.newFolder("tts_evict")
        val synth = FakeSynthesizer { Result.success(SynthesizedAudio(sampleWav())) }
        val manager = AiVoiceTtsManager(
            cacheDir = dir,
            synthesizer = synth,
            settingsProvider = { AppSettings() },
            maxCacheBytes = 250L
        )
        val oldFile = File(dir, "old.wav").apply {
            writeBytes(ByteArray(150))
            setLastModified(1_000L)
        }
        val newFile = File(dir, "new.wav").apply {
            writeBytes(ByteArray(150))
            setLastModified(2_000L)
        }

        manager.evictIfNeeded()
        assertFalse(oldFile.exists())
        assertTrue(newFile.exists())
    }
}
