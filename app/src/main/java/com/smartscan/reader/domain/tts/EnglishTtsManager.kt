package com.smartscan.reader.domain.tts

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.entity.SentenceEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.UUID

enum class TtsAccent(val displayName: String, val shortLabel: String, val locale: Locale) {
    US("Tiếng Anh (Mỹ - US)", "US", Locale.US),
    UK("Tiếng Anh (Anh - UK)", "UK", Locale.UK);

    companion object {
        fun fromName(name: String?): TtsAccent {
            return entries.firstOrNull { it.name == name } ?: US
        }
    }
}

data class TtsPlaybackState(
    val isReady: Boolean = false,
    val isSpeaking: Boolean = false,
    val activeParagraphId: String? = null,
    val activeSentenceId: String? = null,
    val speechRate: Float = SettingsDataStore.DEFAULT_TTS_SPEED,
    val accent: TtsAccent = TtsAccent.US,
    val errorMessage: String? = null
)

class EnglishTtsManager(
    context: Context
) {
    private val appContext = context.applicationContext

    private val _state = MutableStateFlow(TtsPlaybackState())
    val state: StateFlow<TtsPlaybackState> = _state.asStateFlow()

    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var initializing = false
    private val utteranceMeta = mutableMapOf<String, Pair<String?, String?>>() // utteranceId -> (paragraphId, sentenceId)
    private var lastUtteranceId: String? = null
    private var pendingAction: (() -> Unit)? = null

    fun ensureInitialized() {
        if (tts != null || initializing) return
        synchronized(this) {
            if (tts != null || initializing) return
            initializing = true
            var engine: TextToSpeech? = null
            engine = TextToSpeech(appContext) { status ->
                initializing = false
                if (status == TextToSpeech.SUCCESS) {
                    val created = engine
                    tts = created
                    created?.let { setupEngine(it) }
                    _state.update { it.copy(isReady = true, errorMessage = null) }
                    val action = synchronized(this) {
                        val a = pendingAction
                        pendingAction = null
                        a
                    }
                    action?.invoke()
                } else {
                    _state.update {
                        it.copy(
                            isReady = false,
                            isSpeaking = false,
                            errorMessage = "Thiết bị chưa hỗ trợ hoặc chưa cài đặt giọng đọc TTS tiếng Anh."
                        )
                    }
                }
            }
        }
    }

    private fun setupEngine(engine: TextToSpeech) {
        applyLocale(engine, _state.value.accent)
        engine.setSpeechRate(_state.value.speechRate)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val meta = utteranceId?.let { synchronized(utteranceMeta) { utteranceMeta[it] } }
                _state.update {
                    it.copy(
                        isSpeaking = true,
                        activeParagraphId = meta?.first,
                        activeSentenceId = meta?.second,
                        errorMessage = null
                    )
                }
            }

            override fun onDone(utteranceId: String?) {
                synchronized(utteranceMeta) {
                    utteranceId?.let { utteranceMeta.remove(it) }
                }
                if (utteranceId == null || utteranceId == lastUtteranceId) {
                    _state.update {
                        it.copy(
                            isSpeaking = false,
                            activeParagraphId = null,
                            activeSentenceId = null
                        )
                    }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handlePlaybackError(utteranceId)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                handlePlaybackError(utteranceId)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                synchronized(utteranceMeta) {
                    utteranceId?.let { utteranceMeta.remove(it) }
                }
                if (!interrupted) {
                    _state.update {
                        it.copy(
                            isSpeaking = false,
                            activeParagraphId = null,
                            activeSentenceId = null
                        )
                    }
                }
            }
        })
    }

    private fun handlePlaybackError(utteranceId: String?) {
        synchronized(utteranceMeta) {
            utteranceId?.let { utteranceMeta.remove(it) }
        }
        _state.update {
            it.copy(
                isSpeaking = false,
                activeParagraphId = null,
                activeSentenceId = null,
                errorMessage = "Không thể phát âm đoạn văn bản này."
            )
        }
    }

    private fun applyLocale(engine: TextToSpeech, accent: TtsAccent) {
        val result = engine.setLanguage(accent.locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            val fallback = if (accent == TtsAccent.US) Locale.UK else Locale.US
            val fallbackRes = engine.setLanguage(fallback)
            if (fallbackRes == TextToSpeech.LANG_MISSING_DATA || fallbackRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.ENGLISH)
            }
        }
    }

    fun setSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(SettingsDataStore.MIN_TTS_SPEED, SettingsDataStore.MAX_TTS_SPEED)
        _state.update { it.copy(speechRate = clamped) }
        tts?.setSpeechRate(clamped)
    }

    fun setAccent(accent: TtsAccent) {
        _state.update { it.copy(accent = accent) }
        tts?.let { applyLocale(it, accent) }
    }

    fun speakText(
        text: String,
        rateOverride: Float? = null,
        accentOverride: TtsAccent? = null
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        runWhenReady { engine ->
            stopInternal(engine)
            applyPlaybackParams(engine, rateOverride, accentOverride)
            val uid = "txt_${UUID.randomUUID()}"
            synchronized(utteranceMeta) {
                utteranceMeta.clear()
                utteranceMeta[uid] = null to null
            }
            lastUtteranceId = uid
            engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, uid)
        }
    }

    fun speakSentence(
        sentenceId: String,
        text: String,
        paragraphId: String? = null,
        rateOverride: Float? = null,
        accentOverride: TtsAccent? = null
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        runWhenReady { engine ->
            stopInternal(engine)
            applyPlaybackParams(engine, rateOverride, accentOverride)
            val uid = "sent_${UUID.randomUUID()}"
            synchronized(utteranceMeta) {
                utteranceMeta.clear()
                utteranceMeta[uid] = paragraphId to sentenceId
            }
            lastUtteranceId = uid
            engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, uid)
        }
    }

    fun speakParagraph(
        paragraphId: String,
        sentences: List<SentenceEntity>,
        fallbackText: String,
        rateOverride: Float? = null,
        accentOverride: TtsAccent? = null
    ) {
        val playableSentences = sentences.filter { it.text.isNotBlank() }
        if (playableSentences.isEmpty()) {
            val cleanFallback = fallbackText.trim()
            if (cleanFallback.isEmpty()) return
            runWhenReady { engine ->
                stopInternal(engine)
                applyPlaybackParams(engine, rateOverride, accentOverride)
                val uid = "para_${UUID.randomUUID()}"
                synchronized(utteranceMeta) {
                    utteranceMeta.clear()
                    utteranceMeta[uid] = paragraphId to null
                }
                lastUtteranceId = uid
                engine.speak(cleanFallback, TextToSpeech.QUEUE_FLUSH, null, uid)
            }
            return
        }

        runWhenReady { engine ->
            stopInternal(engine)
            applyPlaybackParams(engine, rateOverride, accentOverride)
            synchronized(utteranceMeta) {
                utteranceMeta.clear()
            }
            var finalUid: String? = null
            playableSentences.forEachIndexed { index, sentence ->
                val uid = "para_${index}_${UUID.randomUUID()}"
                synchronized(utteranceMeta) {
                    utteranceMeta[uid] = paragraphId to sentence.id
                }
                finalUid = uid
                val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                engine.speak(sentence.text.trim(), queueMode, null, uid)
            }
            lastUtteranceId = finalUid
        }
    }

    fun stop() {
        synchronized(this) {
            pendingAction = null
        }
        tts?.let { stopInternal(it) }
        _state.update {
            it.copy(
                isSpeaking = false,
                activeParagraphId = null,
                activeSentenceId = null
            )
        }
    }

    fun consumeError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun shutdown() {
        stop()
        synchronized(this) {
            tts?.shutdown()
            tts = null
            initializing = false
        }
        _state.update { it.copy(isReady = false, isSpeaking = false) }
    }

    private fun runWhenReady(block: (TextToSpeech) -> Unit) {
        val current = tts
        if (current != null && _state.value.isReady) {
            block(current)
        } else {
            synchronized(this) {
                pendingAction = {
                    tts?.let(block)
                }
            }
            ensureInitialized()
        }
    }

    private fun applyPlaybackParams(
        engine: TextToSpeech,
        rateOverride: Float?,
        accentOverride: TtsAccent?
    ) {
        val effectiveAccent = accentOverride ?: _state.value.accent
        val effectiveRate = (rateOverride ?: _state.value.speechRate)
            .coerceIn(SettingsDataStore.MIN_TTS_SPEED, SettingsDataStore.MAX_TTS_SPEED)
        applyLocale(engine, effectiveAccent)
        engine.setSpeechRate(effectiveRate)
    }

    private fun stopInternal(engine: TextToSpeech) {
        synchronized(utteranceMeta) {
            utteranceMeta.clear()
        }
        lastUtteranceId = null
        engine.stop()
    }
}
