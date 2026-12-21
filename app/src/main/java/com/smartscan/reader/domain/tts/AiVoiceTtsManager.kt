package com.smartscan.reader.domain.tts

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.domain.ai.AiServiceGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

enum class VoiceProviderMode(
    val displayName: String,
    val shortLabel: String,
    val description: String
) {
    DEVICE_OFFLINE(
        displayName = "Giọng đọc thiết bị (Offline)",
        shortLabel = "Thiết bị",
        description = "Dùng TTS Engine trên máy, phản hồi tức thì, miễn phí và hoạt động hoàn toàn offline."
    ),
    AI_PREFERRED(
        displayName = "Giọng đọc AI (Ưu tiên AI, tự về Offline)",
        shortLabel = "AI + Fallback",
        description = "Ưu tiên tổng hợp giọng đọc tiếng Anh tự nhiên qua Gemini API (lưu cache cục bộ); tự động về giọng thiết bị nếu mất mạng, chưa có Key hoặc model không trả audio."
    );

    companion object {
        fun fromName(name: String?): VoiceProviderMode {
            return entries.firstOrNull { it.name == name } ?: DEVICE_OFFLINE
        }
    }
}

enum class TtsVoiceSource(val label: String) {
    DEVICE("Thiết bị"),
    AI_GEMINI("AI Gemini"),
    AI_CACHE("AI (Cache)")
}

data class AudioCacheStats(
    val fileCount: Int,
    val totalBytes: Long
)

data class SynthesizedAudio(
    val wavBytes: ByteArray,
    val mimeType: String = "audio/wav"
)

data class ResolvedAiAudio(
    val audioFile: File,
    val fromCache: Boolean
)

interface AiSpeechSynthesizer {
    suspend fun synthesizeSpeech(
        apiKey: String,
        model: String,
        text: String,
        voiceName: String,
        customEndpoint: String = ""
    ): Result<SynthesizedAudio>
}

interface WavAudioPlayer {
    fun play(
        file: File,
        speed: Float,
        onComplete: () -> Unit,
        onError: (Throwable) -> Unit
    )

    fun stop()
}

class AndroidWavAudioPlayer : WavAudioPlayer {
    private var mediaPlayer: MediaPlayer? = null

    override fun play(
        file: File,
        speed: Float,
        onComplete: () -> Unit,
        onError: (Throwable) -> Unit
    ) {
        stop()
        val player = MediaPlayer()
        mediaPlayer = player
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            player.setDataSource(file.absolutePath)
            player.setOnCompletionListener { mp ->
                if (mediaPlayer === mp) {
                    releasePlayer(mp)
                    mediaPlayer = null
                    onComplete()
                }
            }
            player.setOnErrorListener { mp, what, extra ->
                if (mediaPlayer === mp) {
                    releasePlayer(mp)
                    mediaPlayer = null
                    onError(IllegalStateException("Lỗi phát file âm thanh AI (what=$what, extra=$extra)."))
                }
                true
            }
            player.setOnPreparedListener { mp ->
                if (mediaPlayer !== mp) {
                    releasePlayer(mp)
                    return@setOnPreparedListener
                }
                runCatching {
                    val params = PlaybackParams().setSpeed(
                        speed.coerceIn(SettingsDataStore.MIN_TTS_SPEED, SettingsDataStore.MAX_TTS_SPEED)
                    )
                    mp.playbackParams = params
                }
                runCatching { mp.start() }
                    .onFailure { err ->
                        releasePlayer(mp)
                        mediaPlayer = null
                        onError(err)
                    }
            }
            player.prepareAsync()
        } catch (err: Throwable) {
            releasePlayer(player)
            if (mediaPlayer === player) {
                mediaPlayer = null
            }
            onError(err)
        }
    }

    override fun stop() {
        val current = mediaPlayer
        mediaPlayer = null
        if (current != null) {
            releasePlayer(current)
        }
    }

    private fun releasePlayer(mp: MediaPlayer) {
        runCatching {
            if (mp.isPlaying) {
                mp.stop()
            }
        }
        runCatching { mp.release() }
    }
}

/**
 * Chuẩn hóa dữ liệu audio trả về từ Gemini API thành định dạng WAV hợp lệ để phát qua MediaPlayer
 * và lưu bộ nhớ đệm cục bộ.
 */
object WavEncoder {
    private val RATE_REGEX = Regex("""rate=(\d+)""", RegexOption.IGNORE_CASE)

    fun isWavFormat(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        return bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()
    }

    fun parseSampleRate(mimeType: String, defaultRate: Int = 24_000): Int {
        val parsed = RATE_REGEX.find(mimeType)?.groupValues?.get(1)?.toIntOrNull()
        return if (parsed != null && parsed in 8_000..96_000) parsed else defaultRate
    }

    fun ensureWavBytes(
        rawBytes: ByteArray,
        mimeType: String,
        channels: Int = 1,
        bitsPerSample: Int = 16
    ): ByteArray {
        if (rawBytes.isEmpty()) return rawBytes
        if (isWavFormat(rawBytes) || mimeType.contains("wav", ignoreCase = true)) {
            return rawBytes
        }
        val sampleRate = parseSampleRate(mimeType)
        return pcmToWav(
            pcmBytes = rawBytes,
            sampleRate = sampleRate,
            channels = channels,
            bitsPerSample = bitsPerSample
        )
    }

    fun pcmToWav(
        pcmBytes: ByteArray,
        sampleRate: Int = 24_000,
        channels: Int = 1,
        bitsPerSample: Int = 16
    ): ByteArray {
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val dataSize = pcmBytes.size
        val chunkSize = 36 + dataSize

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(chunkSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM subchunk size
            putShort(1.toShort()) // AudioFormat = PCM
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        return ByteArrayOutputStream(44 + dataSize).apply {
            write(header)
            write(pcmBytes)
        }.toByteArray()
    }
}

/**
 * Quản lý tổng hợp giọng đọc tiếng Anh tự nhiên qua Gemini API kèm bộ nhớ đệm file âm thanh
 * cục bộ (cacheDir/tts_audio/<sha256>.wav) để phát lại tức thì và dùng được offline.
 */
class AiVoiceTtsManager(
    val cacheDir: File,
    private val synthesizer: AiSpeechSynthesizer,
    private val settingsProvider: suspend () -> AppSettings,
    private val audioPlayer: WavAudioPlayer = AndroidWavAudioPlayer(),
    private val maxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES,
    private val aiGateway: AiServiceGateway? = null
) {

    init {
        cacheDir.mkdirs()
    }

    fun cacheFileForKey(cacheKey: String, extension: String = "wav"): File {
        cacheDir.mkdirs()
        return File(cacheDir, "$cacheKey.$extension")
    }

    private fun findCachedAudioFile(cacheKey: String): File? {
        val wav = cacheFileForKey(cacheKey, "wav")
        if (wav.exists() && wav.length() > 44L) return wav
        val mp3 = cacheFileForKey(cacheKey, "mp3")
        if (mp3.exists() && mp3.length() > 44L) return mp3
        return null
    }

    suspend fun getOrSynthesizeAudio(
        text: String,
        accent: TtsAccent,
        settingsOverride: AppSettings? = null
    ): Result<ResolvedAiAudio> = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Nội dung cần đọc đang trống."))
        }

        val settings = settingsOverride ?: settingsProvider()
        val effectiveModel = settings.aiVoiceModel.trim().ifEmpty { SettingsDataStore.DEFAULT_AI_VOICE_MODEL }
        val customEndpoint = settings.aiVoiceEndpoint.trim()
        val voiceName = defaultVoiceForAccent(accent)

        val key = computeCacheKey(
            text = cleanText,
            accent = accent,
            model = effectiveModel,
            voiceName = voiceName,
            customEndpoint = customEndpoint
        )
        val cachedFile = findCachedAudioFile(key)
        if (cachedFile != null) {
            runCatching { cachedFile.setLastModified(System.currentTimeMillis()) }
            return@withContext Result.success(ResolvedAiAudio(audioFile = cachedFile, fromCache = true))
        }

        val canUseGateway = aiGateway != null && (settings.hasAnyAudioAiProvider || customEndpoint.isNotBlank())
        if (!canUseGateway && settings.geminiApiKey.isBlank() && customEndpoint.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Chưa cấu hình AI API Key cho giọng đọc AI.")
            )
        }

        val synthResult = if (canUseGateway) {
            aiGateway.synthesizeSpeech(
                text = cleanText,
                voiceName = voiceName,
                modelOverride = settings.aiVoiceModel.trim().takeIf {
                    it.isNotEmpty() && it != SettingsDataStore.DEFAULT_AI_VOICE_MODEL
                }.orEmpty(),
                customEndpoint = customEndpoint
            ).map { it.value }
        } else {
            synthesizer.synthesizeSpeech(
                apiKey = settings.geminiApiKey,
                model = effectiveModel,
                text = cleanText,
                voiceName = voiceName,
                customEndpoint = customEndpoint
            )
        }
        val audio = synthResult.getOrElse { err ->
            return@withContext Result.failure(err)
        }

        if (audio.wavBytes.size <= 44) {
            return@withContext Result.failure(
                IllegalStateException("Phản hồi audio từ AI không hợp lệ hoặc trống.")
            )
        }

        val targetExt = if (audio.mimeType.contains("mpeg", true) || audio.mimeType.contains("mp3", true)) {
            "mp3"
        } else {
            "wav"
        }
        val targetFile = cacheFileForKey(key, targetExt)

        runCatching {
            val tmpFile = File(cacheDir, "$key.tmp")
            tmpFile.outputStream().use { out ->
                out.write(audio.wavBytes)
                out.flush()
            }
            if (targetFile.exists()) targetFile.delete()
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
            evictIfNeeded(maxCacheBytes)
            ResolvedAiAudio(audioFile = targetFile, fromCache = false)
        }
    }

    fun playAudioFile(
        file: File,
        speed: Float,
        onComplete: () -> Unit,
        onError: (Throwable) -> Unit
    ) {
        audioPlayer.play(file = file, speed = speed, onComplete = onComplete, onError = onError)
    }

    fun stopPlayback() {
        audioPlayer.stop()
    }

    fun getCacheStats(): AudioCacheStats {
        if (!cacheDir.exists()) return AudioCacheStats(fileCount = 0, totalBytes = 0L)
        val files = cacheDir.listFiles()?.filter {
            it.isFile && (it.extension.equals("wav", ignoreCase = true) || it.extension.equals("mp3", ignoreCase = true))
        }.orEmpty()
        return AudioCacheStats(
            fileCount = files.size,
            totalBytes = files.sumOf { it.length() }
        )
    }

    fun clearCache(): Int {
        stopPlayback()
        if (!cacheDir.exists()) return 0
        val files = cacheDir.listFiles()?.filter { it.isFile }.orEmpty()
        var deleted = 0
        files.forEach { file ->
            if (file.delete()) deleted++
        }
        return deleted
    }

    internal fun evictIfNeeded(limitBytes: Long = maxCacheBytes) {
        if (!cacheDir.exists()) return
        val audioFiles = cacheDir.listFiles()
            ?.filter {
                it.isFile && (it.extension.equals("wav", ignoreCase = true) || it.extension.equals("mp3", ignoreCase = true))
            }
            ?.sortedBy { it.lastModified() }
            ?.toMutableList()
            ?: return
        var total = audioFiles.sumOf { it.length() }
        while (total > limitBytes && audioFiles.isNotEmpty()) {
            val oldest = audioFiles.removeAt(0)
            val len = oldest.length()
            if (oldest.delete()) {
                total -= len
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_CACHE_BYTES = 50L * 1024L * 1024L // 50 MB

        fun defaultVoiceForAccent(accent: TtsAccent): String {
            return when (accent) {
                TtsAccent.US -> "Kore"
                TtsAccent.UK -> "Puck"
            }
        }

        fun computeCacheKey(
            text: String,
            accent: TtsAccent,
            model: String,
            voiceName: String,
            customEndpoint: String = ""
        ): String {
            val normalizedText = text.trim().replace(Regex("""\s+"""), " ")
            val payload = listOf(
                model.trim().lowercase(),
                voiceName.trim().lowercase(),
                accent.name,
                customEndpoint.trim(),
                normalizedText
            ).joinToString("|")
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(payload.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
