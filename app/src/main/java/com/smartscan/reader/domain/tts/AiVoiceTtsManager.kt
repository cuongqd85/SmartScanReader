package com.smartscan.reader.domain.tts

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.domain.ai.AiProviderType
import com.smartscan.reader.domain.ai.AiServiceGateway
import com.smartscan.reader.domain.ai.AiTaskType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale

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
        description = "Ưu tiên tổng hợp giọng đọc tiếng Anh tự nhiên qua AI (lưu cache cục bộ); tự động về giọng thiết bị nếu mất mạng, chưa có Key hoặc model không trả audio."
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

data class AiAudioCacheIdentity(
    val providerId: String,
    val providerType: String,
    val effectiveAudioModel: String,
    val customEndpoint: String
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
    private val lock = Any()
    private var mediaPlayer: MediaPlayer? = null

    override fun play(
        file: File,
        speed: Float,
        onComplete: () -> Unit,
        onError: (Throwable) -> Unit
    ) {
        val player = MediaPlayer()
        val previous = synchronized(lock) {
            val old = mediaPlayer
            mediaPlayer = player
            old
        }
        if (previous != null) {
            releasePlayer(previous)
        }
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            player.setDataSource(file.absolutePath)
            player.setOnCompletionListener { mp ->
                val shouldRelease = synchronized(lock) {
                    if (mediaPlayer === mp) {
                        mediaPlayer = null
                        true
                    } else {
                        false
                    }
                }
                if (shouldRelease) {
                    releasePlayer(mp)
                    onComplete()
                }
            }
            player.setOnErrorListener { mp, what, extra ->
                val shouldRelease = synchronized(lock) {
                    if (mediaPlayer === mp) {
                        mediaPlayer = null
                        true
                    } else {
                        false
                    }
                }
                if (shouldRelease) {
                    releasePlayer(mp)
                    onError(IllegalStateException("Lỗi phát file âm thanh AI (what=$what, extra=$extra)."))
                }
                true
            }
            player.setOnPreparedListener { mp ->
                val isCurrent = synchronized(lock) { mediaPlayer === mp }
                if (!isCurrent) {
                    releasePlayer(mp)
                    return@setOnPreparedListener
                }
                runCatching {
                    val params = PlaybackParams().setSpeed(
                        speed.coerceIn(SettingsDataStore.MIN_TTS_SPEED, SettingsDataStore.MAX_TTS_SPEED)
                    )
                    mp.playbackParams = params
                }
                val startResult = synchronized(lock) {
                    if (mediaPlayer !== mp) {
                        null
                    } else {
                        runCatching { mp.start() }
                    }
                }
                when {
                    startResult == null -> releasePlayer(mp)
                    startResult.isFailure -> {
                        val released = synchronized(lock) {
                            if (mediaPlayer === mp) {
                                mediaPlayer = null
                                true
                            } else {
                                false
                            }
                        }
                        if (released) {
                            releasePlayer(mp)
                            onError(startResult.exceptionOrNull() ?: IllegalStateException("Không thể bắt đầu phát audio AI."))
                        }
                    }
                }
            }
            player.prepareAsync()
        } catch (err: Throwable) {
            synchronized(lock) {
                if (mediaPlayer === player) {
                    mediaPlayer = null
                }
            }
            releasePlayer(player)
            onError(err)
        }
    }

    override fun stop() {
        val current = synchronized(lock) {
            val existing = mediaPlayer
            mediaPlayer = null
            existing
        }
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
 * Chuẩn hóa dữ liệu audio trả về từ AI thành định dạng phát được qua MediaPlayer
 * và lưu bộ nhớ đệm cục bộ. Chỉ bọc header WAV cho raw PCM thực sự (không tin mù mimeType).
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

    fun isOggFormat(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 'O'.code.toByte() &&
            bytes[1] == 'g'.code.toByte() &&
            bytes[2] == 'g'.code.toByte() &&
            bytes[3] == 'S'.code.toByte()
    }

    fun isMp3Format(bytes: ByteArray): Boolean {
        if (bytes.size >= 3 &&
            bytes[0] == 'I'.code.toByte() &&
            bytes[1] == 'D'.code.toByte() &&
            bytes[2] == '3'.code.toByte()
        ) return true
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && (b1 and 0xE0) == 0xE0 && (b1 and 0x06) != 0x00) {
                return true
            }
        }
        return false
    }

    fun isAacAdtsFormat(bytes: ByteArray): Boolean {
        if (bytes.size < 2) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        return b0 == 0xFF && (b1 == 0xF1 || b1 == 0xF9)
    }

    fun isFlacFormat(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 'f'.code.toByte() &&
            bytes[1] == 'L'.code.toByte() &&
            bytes[2] == 'a'.code.toByte() &&
            bytes[3] == 'C'.code.toByte()
    }

    fun isMp4Container(bytes: ByteArray): Boolean {
        return bytes.size >= 8 &&
            bytes[4] == 'f'.code.toByte() &&
            bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() &&
            bytes[7] == 'p'.code.toByte()
    }

    fun isWebmFormat(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            (bytes[0].toInt() and 0xFF) == 0x1A &&
            (bytes[1].toInt() and 0xFF) == 0x45 &&
            (bytes[2].toInt() and 0xFF) == 0xDF &&
            (bytes[3].toInt() and 0xFF) == 0xA3
    }

    fun isEncodedContainer(bytes: ByteArray, mimeType: String): Boolean {
        if (isOggFormat(bytes) || isFlacFormat(bytes) || isMp4Container(bytes) ||
            isWebmFormat(bytes) || isAacAdtsFormat(bytes) || isMp3Format(bytes)
        ) {
            return true
        }
        val lowerMime = mimeType.lowercase(Locale.ROOT)
        return lowerMime.contains("ogg") ||
            lowerMime.contains("opus") ||
            lowerMime.contains("aac") ||
            lowerMime.contains("mpeg") ||
            lowerMime.contains("mp3") ||
            lowerMime.contains("mp4") ||
            lowerMime.contains("m4a") ||
            lowerMime.contains("flac") ||
            lowerMime.contains("webm")
    }

    fun isRawPcmMimeType(mimeType: String): Boolean {
        val lower = mimeType.lowercase(Locale.ROOT)
        return lower.contains("pcm") || lower.contains("l16") || lower.contains("audio/raw")
    }

    fun detectExtension(bytes: ByteArray, mimeType: String): String {
        val lowerMime = mimeType.lowercase(Locale.ROOT)
        return when {
            isWavFormat(bytes) -> "wav"
            isOggFormat(bytes) || lowerMime.contains("ogg") || lowerMime.contains("opus") -> "ogg"
            isFlacFormat(bytes) || lowerMime.contains("flac") -> "flac"
            isMp4Container(bytes) || lowerMime.contains("mp4") || lowerMime.contains("m4a") -> "m4a"
            isWebmFormat(bytes) || lowerMime.contains("webm") -> "webm"
            isAacAdtsFormat(bytes) || lowerMime.contains("aac") -> "aac"
            isMp3Format(bytes) || lowerMime.contains("mpeg") || lowerMime.contains("mp3") -> "mp3"
            else -> "wav"
        }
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
        if (isWavFormat(rawBytes)) return rawBytes
        // Không bọc WAV nếu bytes/mimeType là container nén (OGG/Opus/AAC/MP3/FLAC/M4A/WebM).
        if (isEncodedContainer(rawBytes, mimeType)) return rawBytes
        // Chỉ gọi pcmToWav khi MIME thực sự khai báo raw PCM (tránh tạo nhiễu khi header bị gắn sai "audio/wav").
        if (!isRawPcmMimeType(mimeType)) return rawBytes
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
 * Quản lý tổng hợp giọng đọc tiếng Anh tự nhiên qua AI Provider / Gemini API kèm bộ nhớ đệm
 * file âm thanh cục bộ (cacheDir/tts_audio/<sha256>.<ext>) để phát lại tức thì và dùng được offline.
 */
class AiVoiceTtsManager(
    val cacheDir: File,
    private val synthesizer: AiSpeechSynthesizer,
    private val settingsProvider: suspend () -> AppSettings,
    private val audioPlayer: WavAudioPlayer = AndroidWavAudioPlayer(),
    private val maxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES,
    private val aiGateway: AiServiceGateway? = null
) {
    private val cacheLock = Any()

    init {
        cacheDir.mkdirs()
    }

    fun cacheFileForKey(cacheKey: String, extension: String = "wav"): File {
        cacheDir.mkdirs()
        return File(cacheDir, "$cacheKey.$extension")
    }

    private fun findCachedAudioFile(cacheKey: String): File? {
        synchronized(cacheLock) {
            for (ext in SUPPORTED_CACHE_EXTENSIONS) {
                val candidate = cacheFileForKey(cacheKey, ext)
                if (candidate.exists() && candidate.length() > MIN_VALID_AUDIO_BYTES) {
                    return candidate
                }
            }
            return null
        }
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
        val identity = resolveCacheIdentity(settings, useGateway = aiGateway != null)

        val key = computeCacheKey(
            text = cleanText,
            accent = accent,
            model = identity.effectiveAudioModel,
            voiceName = voiceName,
            customEndpoint = identity.customEndpoint,
            providerId = identity.providerId,
            providerType = identity.providerType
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

        val synthResult = try {
            if (canUseGateway) {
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
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
        val audio = synthResult.getOrElse { err ->
            return@withContext Result.failure(err)
        }

        val normalizedBytes = WavEncoder.ensureWavBytes(audio.wavBytes, audio.mimeType)
        if (normalizedBytes.size <= MIN_VALID_AUDIO_BYTES) {
            return@withContext Result.failure(
                IllegalStateException("Phản hồi audio từ AI không hợp lệ hoặc trống.")
            )
        }

        val targetExt = WavEncoder.detectExtension(normalizedBytes, audio.mimeType)
        val targetFile = cacheFileForKey(key, targetExt)

        runCatching {
            cacheDir.mkdirs()
            val tmpFile = File.createTempFile("$key.", ".tmp", cacheDir)
            try {
                FileOutputStream(tmpFile).use { out ->
                    out.write(normalizedBytes)
                    out.flush()
                    runCatching { out.fd.sync() }
                }
                synchronized(cacheLock) {
                    if (targetFile.exists() && !targetFile.delete()) {
                        // Tiếp tục thử replace nguyên tử / copyTo bên dưới
                    }
                    if (!tmpFile.renameTo(targetFile)) {
                        tmpFile.copyTo(targetFile, overwrite = true)
                        tmpFile.delete()
                    }
                    evictIfNeeded(maxCacheBytes, protectedFile = targetFile)
                }
                ResolvedAiAudio(audioFile = targetFile, fromCache = false)
            } finally {
                if (tmpFile.exists()) {
                    tmpFile.delete()
                }
            }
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
        synchronized(cacheLock) {
            if (!cacheDir.exists()) return AudioCacheStats(fileCount = 0, totalBytes = 0L)
            val files = cacheDir.listFiles()?.filter {
                it.isFile && it.extension.lowercase(Locale.ROOT) in SUPPORTED_CACHE_EXTENSIONS
            }.orEmpty()
            return AudioCacheStats(
                fileCount = files.size,
                totalBytes = files.sumOf { it.length() }
            )
        }
    }

    fun clearCache(): Int {
        stopPlayback()
        synchronized(cacheLock) {
            if (!cacheDir.exists()) return 0
            val files = cacheDir.listFiles()?.filter { it.isFile }.orEmpty()
            var deleted = 0
            files.forEach { file ->
                if (file.delete()) deleted++
            }
            return deleted
        }
    }

    internal fun evictIfNeeded(
        limitBytes: Long = maxCacheBytes,
        protectedFile: File? = null
    ) {
        synchronized(cacheLock) {
            if (!cacheDir.exists()) return
            val protectedPath = protectedFile?.let { target ->
                runCatching { target.canonicalPath }.getOrElse { target.absolutePath }
            }
            val audioFiles = cacheDir.listFiles()
                ?.filter {
                    it.isFile && it.extension.lowercase(Locale.ROOT) in SUPPORTED_CACHE_EXTENSIONS
                }
                ?.sortedBy { it.lastModified() }
                ?.toMutableList()
                ?: return
            var total = audioFiles.sumOf { it.length() }
            val candidates = audioFiles.filter { file ->
                if (protectedPath == null) return@filter true
                val candidatePath = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
                candidatePath != protectedPath
            }.toMutableList()

            while (total > limitBytes && candidates.isNotEmpty()) {
                val oldest = candidates.removeAt(0)
                val len = oldest.length()
                if (oldest.delete()) {
                    total -= len
                }
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_CACHE_BYTES = 50L * 1024L * 1024L // 50 MB
        private const val MIN_VALID_AUDIO_BYTES = 44L
        private val SUPPORTED_CACHE_EXTENSIONS = setOf("wav", "mp3", "ogg", "aac", "m4a", "flac", "webm")

        fun defaultVoiceForAccent(accent: TtsAccent): String {
            return when (accent) {
                TtsAccent.US -> "Kore"
                TtsAccent.UK -> "Puck"
            }
        }

        fun resolveCacheIdentity(
            settings: AppSettings,
            useGateway: Boolean = true
        ): AiAudioCacheIdentity {
            val customEndpoint = settings.aiVoiceEndpoint.trim()
            val modelOverride = settings.aiVoiceModel.trim().takeIf {
                it.isNotEmpty() && it != SettingsDataStore.DEFAULT_AI_VOICE_MODEL
            }.orEmpty()
            val fallbackModel = settings.aiVoiceModel.trim().ifEmpty { SettingsDataStore.DEFAULT_AI_VOICE_MODEL }

            if (!useGateway) {
                return AiAudioCacheIdentity(
                    providerId = AppSettings.LEGACY_GEMINI_PROVIDER_ID,
                    providerType = AiProviderType.GEMINI.name,
                    effectiveAudioModel = fallbackModel,
                    customEndpoint = customEndpoint
                )
            }

            val eligible = settings.effectiveProviderConfigs()
                .filter { cfg ->
                    cfg.enabled &&
                        cfg.type.supportsTask(AiTaskType.AUDIO_TTS) &&
                        (cfg.hasCredentialOrLocal || customEndpoint.isNotBlank())
                }
                .sortedBy { it.priority }

            val preferredId = settings.aiTaskRouting.preferredProviderIdFor(AiTaskType.AUDIO_TTS)
            val chosen = if (preferredId.isNotBlank()) {
                eligible.firstOrNull { it.id == preferredId } ?: eligible.firstOrNull()
            } else {
                eligible.firstOrNull()
            }

            if (chosen != null) {
                val effectiveModel = modelOverride.ifEmpty {
                    chosen.audioModel.trim().ifEmpty { chosen.type.suggestedAudioModel }
                }
                return AiAudioCacheIdentity(
                    providerId = chosen.id,
                    providerType = chosen.type.name,
                    effectiveAudioModel = effectiveModel,
                    customEndpoint = customEndpoint
                )
            }

            if (customEndpoint.isNotBlank()) {
                val looksLikeGemini = customEndpoint.contains("generativelanguage", ignoreCase = true) ||
                    customEndpoint.contains(":generateContent", ignoreCase = true)
                val type = if (looksLikeGemini) AiProviderType.GEMINI else AiProviderType.CUSTOM_OPENAI
                return AiAudioCacheIdentity(
                    providerId = "custom_tts_endpoint",
                    providerType = type.name,
                    effectiveAudioModel = modelOverride.ifEmpty { type.suggestedAudioModel },
                    customEndpoint = customEndpoint
                )
            }

            return AiAudioCacheIdentity(
                providerId = AppSettings.LEGACY_GEMINI_PROVIDER_ID,
                providerType = AiProviderType.GEMINI.name,
                effectiveAudioModel = fallbackModel,
                customEndpoint = customEndpoint
            )
        }

        fun computeCacheKey(
            text: String,
            accent: TtsAccent,
            model: String,
            voiceName: String,
            customEndpoint: String = "",
            providerId: String = "",
            providerType: String = ""
        ): String {
            val normalizedText = text.trim().replace(Regex("""\s+"""), " ")
            val payload = listOf(
                providerId.trim().lowercase(Locale.ROOT),
                providerType.trim().lowercase(Locale.ROOT),
                model.trim().lowercase(Locale.ROOT),
                voiceName.trim().lowercase(Locale.ROOT),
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
