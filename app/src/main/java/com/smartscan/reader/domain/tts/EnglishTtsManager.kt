package com.smartscan.reader.domain.tts

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.entity.SentenceEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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

enum class TtsIssueType {
    NONE,
    NO_ENGINE,
    ENGINE_INIT_FAILED,
    MISSING_ENGLISH_DATA,
    PLAYBACK_ERROR
}

enum class TtsEnglishStatus {
    AVAILABLE,
    MISSING_DATA,
    NOT_SUPPORTED
}

data class TtsEngineInfo(
    val packageName: String,
    val label: String,
    val isSystemDefault: Boolean = false
)

data class TtsEnglishAvailability(
    val status: TtsEnglishStatus,
    val selectedLocaleTag: String?,
    val summaryLabel: String
)

data class TtsPlaybackState(
    val isReady: Boolean = false,
    val isSpeaking: Boolean = false,
    val activeParagraphId: String? = null,
    val activeSentenceId: String? = null,
    val speechRate: Float = SettingsDataStore.DEFAULT_TTS_SPEED,
    val accent: TtsAccent = TtsAccent.US,
    val preferredEnginePackage: String = "",
    val activeEnginePackage: String? = null,
    val activeEngineLabel: String? = null,
    val availableEngines: List<TtsEngineInfo> = emptyList(),
    val hasEnglishVoice: Boolean = false,
    val englishAvailabilityLabel: String? = null,
    val issueType: TtsIssueType = TtsIssueType.NONE,
    val errorMessage: String? = null,
    val shadowingRepeat: RepeatCount = RepeatCount.ONCE,
    val shadowingPause: ShadowingPause = ShadowingPause.MEDIUM,
    val currentRepeatIteration: Int = 0,
    val isShadowingPause: Boolean = false,
    val activeVoiceSource: TtsVoiceSource = TtsVoiceSource.DEVICE,
    val isSynthesizingAi: Boolean = false,
    val voiceFallbackNotice: String? = null
) {
    val shadowingStatusLabel: String?
        get() = ShadowingController.formatStatusLabel(
            repeatCount = shadowingRepeat,
            currentIteration = currentRepeatIteration,
            isPausingForRepeat = isShadowingPause
        )
}

private sealed interface ReplayRequest {
    data class Text(
        val text: String,
        val rateOverride: Float?,
        val accentOverride: TtsAccent?,
        val allowRepeat: Boolean
    ) : ReplayRequest

    data class Sentence(
        val sentenceId: String,
        val text: String,
        val paragraphId: String?,
        val rateOverride: Float?,
        val accentOverride: TtsAccent?
    ) : ReplayRequest

    data class Paragraph(
        val paragraphId: String,
        val sentences: List<SentenceEntity>,
        val fallbackText: String,
        val rateOverride: Float?,
        val accentOverride: TtsAccent?
    ) : ReplayRequest
}

interface TtsAudioFocusController {
    fun requestFocus(onFocusLost: () -> Unit): Boolean
    fun abandonFocus()
}

class AndroidTtsAudioFocusController(
    context: Context
) : TtsAudioFocusController {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var activeRequest: AudioFocusRequest? = null

    private fun audioManager(): AudioManager? {
        return runCatching {
            appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }.getOrNull()
    }

    override fun requestFocus(onFocusLost: () -> Unit): Boolean {
        val manager = audioManager() ?: return true
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS ||
                    change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                ) {
                    onFocusLost()
                }
            }
            .build()
        val granted = runCatching {
            manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }.getOrDefault(true)
        synchronized(lock) {
            if (granted) {
                activeRequest = request
            } else {
                activeRequest = null
            }
        }
        return granted
    }

    override fun abandonFocus() {
        val req = synchronized(lock) {
            val existing = activeRequest
            activeRequest = null
            existing
        } ?: return
        val manager = audioManager() ?: return
        runCatching { manager.abandonAudioFocusRequest(req) }
    }
}

interface TtsUtteranceCallbacks {
    fun onStart(utteranceId: String?)
    fun onDone(utteranceId: String?)
    fun onError(utteranceId: String?)
    fun onStop(utteranceId: String?, interrupted: Boolean)
}

interface DeviceTtsEngine {
    val defaultEngine: String?
    val engines: List<TtsEngineInfo>
    fun isLanguageAvailable(locale: Locale): Int
    fun setLanguage(locale: Locale): Int
    fun setSpeechRate(rate: Float): Int
    fun setOnUtteranceListener(listener: TtsUtteranceCallbacks)
    fun speak(text: String, queueMode: Int, utteranceId: String): Int
    fun stop(): Int
    fun shutdown()
}

private class AndroidDeviceTtsEngine(
    private val tts: TextToSpeech
) : DeviceTtsEngine {
    override val defaultEngine: String?
        get() = runCatching { tts.defaultEngine }.getOrNull()

    override val engines: List<TtsEngineInfo>
        get() = runCatching {
            tts.engines.orEmpty().mapNotNull { info ->
                val pkg = info.name?.trim().orEmpty()
                if (pkg.isEmpty()) null
                else TtsEngineInfo(
                    packageName = pkg,
                    label = info.label?.trim().takeUnless { it.isNullOrBlank() } ?: pkg
                )
            }
        }.getOrDefault(emptyList())

    override fun isLanguageAvailable(locale: Locale): Int {
        return runCatching { tts.isLanguageAvailable(locale) }
            .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
    }

    override fun setLanguage(locale: Locale): Int {
        return runCatching { tts.setLanguage(locale) }
            .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
    }

    override fun setSpeechRate(rate: Float): Int {
        return runCatching { tts.setSpeechRate(rate) }
            .getOrDefault(TextToSpeech.ERROR)
    }

    override fun setOnUtteranceListener(listener: TtsUtteranceCallbacks) {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = listener.onStart(utteranceId)
            override fun onDone(utteranceId: String?) = listener.onDone(utteranceId)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = listener.onError(utteranceId)

            override fun onError(utteranceId: String?, errorCode: Int) = listener.onError(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) =
                listener.onStop(utteranceId, interrupted)
        })
    }

    override fun speak(text: String, queueMode: Int, utteranceId: String): Int {
        return runCatching { tts.speak(text, queueMode, null, utteranceId) }
            .getOrDefault(TextToSpeech.ERROR)
    }

    override fun stop(): Int = runCatching { tts.stop() }.getOrDefault(TextToSpeech.ERROR)

    override fun shutdown() {
        runCatching { tts.shutdown() }
    }
}

fun interface DeviceTtsEngineFactory {
    fun create(
        packageName: String?,
        onInit: (status: Int, engine: DeviceTtsEngine?) -> Unit
    ): DeviceTtsEngine?
}

class EnglishTtsManager private constructor(
    private val appContext: Context?,
    private val aiVoiceManager: AiVoiceTtsManager?,
    private val settingsProvider: (suspend () -> AppSettings)?,
    private val managerScope: CoroutineScope,
    private val audioFocusController: TtsAudioFocusController,
    private val engineFactory: DeviceTtsEngineFactory,
    private val systemDefaultEngineReader: () -> String?,
    private val installedEnginesReader: () -> List<TtsEngineInfo>
) {
    constructor(
        context: Context,
        aiVoiceManager: AiVoiceTtsManager? = null,
        settingsProvider: (suspend () -> AppSettings)? = null,
        managerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    ) : this(
        appContext = context.applicationContext,
        aiVoiceManager = aiVoiceManager,
        settingsProvider = settingsProvider,
        managerScope = managerScope,
        audioFocusController = AndroidTtsAudioFocusController(context.applicationContext),
        engineFactory = DeviceTtsEngineFactory { pkg, onInit ->
            val appCtx = context.applicationContext
            var holder: DeviceTtsEngine? = null
            val listener = TextToSpeech.OnInitListener { status ->
                onInit(status, holder)
            }
            val nativeTts = try {
                if (pkg.isNullOrBlank()) TextToSpeech(appCtx, listener)
                else TextToSpeech(appCtx, listener, pkg)
            } catch (_: Throwable) {
                null
            }
            nativeTts?.let { AndroidDeviceTtsEngine(it) }.also { holder = it }
        },
        systemDefaultEngineReader = {
            try {
                Settings.Secure.getString(context.applicationContext.contentResolver, "tts_default_synth")
                    ?.takeIf { it.isNotBlank() }
            } catch (_: Throwable) {
                null
            }
        },
        installedEnginesReader = { queryAndroidTtsEngines(context.applicationContext) }
    )

    internal object TestFactory {
        fun forTesting(
            aiVoiceManager: AiVoiceTtsManager? = null,
            settingsProvider: (suspend () -> AppSettings)? = null,
            managerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            audioFocusController: TtsAudioFocusController,
            engineFactory: DeviceTtsEngineFactory,
            availableEngines: List<TtsEngineInfo> = listOf(
                TtsEngineInfo(GOOGLE_TTS_PACKAGE, "Google Speech Services", isSystemDefault = true)
            ),
            defaultEngine: String? = GOOGLE_TTS_PACKAGE
        ): EnglishTtsManager {
            return EnglishTtsManager(
                appContext = null,
                aiVoiceManager = aiVoiceManager,
                settingsProvider = settingsProvider,
                managerScope = managerScope,
                audioFocusController = audioFocusController,
                engineFactory = engineFactory,
                systemDefaultEngineReader = { defaultEngine },
                installedEnginesReader = { availableEngines }
            )
        }
    }

    private val _state = MutableStateFlow(TtsPlaybackState())
    val state: StateFlow<TtsPlaybackState> = _state.asStateFlow()

    // Phát ra paragraphId khi toàn bộ lượt speakParagraph (kể cả số lần lặp shadowing) kết thúc tự nhiên.
    private val _completedParagraphEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val completedParagraphEvents: SharedFlow<String> = _completedParagraphEvents.asSharedFlow()

    @Volatile
    private var tts: DeviceTtsEngine? = null
    @Volatile
    private var initializing = false
    @Volatile
    private var initGeneration: Long = 0L
    private val utteranceMeta = mutableMapOf<String, Pair<String?, String?>>() // utteranceId -> (paragraphId, sentenceId)
    @Volatile
    private var lastUtteranceId: String? = null
    private var activeBatchParagraphId: String? = null
    private var pendingAction: (() -> Unit)? = null

    private var candidateEngineQueue: MutableList<String?> = mutableListOf()
    private var bestFallbackPackage: String? = null
    private var currentAttemptPackage: String? = null
    private var preferredEngineApplied: String = ""

    @Volatile
    private var playbackGeneration: Long = 0L
    private var activeReplayRequest: ReplayRequest? = null
    private var currentIteration: Int = 0
    private var shadowingJob: Job? = null
    private var aiSynthesisJob: Job? = null

    init {
        refreshAvailableEnginesInternal()
    }

    fun getAvailableEngines(): List<TtsEngineInfo> {
        val defaultPkg = readSystemDefaultEngine(tts)
        val merged = linkedMapOf<String, TtsEngineInfo>()

        installedEnginesReader().forEach { info ->
            val pkg = info.packageName.trim()
            if (pkg.isNotEmpty()) {
                merged[pkg] = info.copy(
                    packageName = pkg,
                    label = info.label.trim().ifBlank { pkg },
                    isSystemDefault = pkg == defaultPkg
                )
            }
        }

        tts?.engines.orEmpty().forEach { engineInfo ->
            val pkg = engineInfo.packageName.trim()
            if (pkg.isNotEmpty() && !merged.containsKey(pkg)) {
                merged[pkg] = TtsEngineInfo(
                    packageName = pkg,
                    label = engineInfo.label.trim().ifBlank { pkg },
                    isSystemDefault = pkg == defaultPkg
                )
            }
        }

        return merged.values.sortedWith(
            compareByDescending<TtsEngineInfo> { it.packageName == GOOGLE_TTS_PACKAGE }
                .thenByDescending { it.isSystemDefault }
                .thenBy { it.label.lowercase(Locale.ROOT) }
        )
    }

    fun refreshEngines() {
        val engines = refreshAvailableEnginesInternal()
        val current = tts
        if (current != null && _state.value.isReady) {
            val availability = evaluateEngineEnglishAvailability(current, _state.value.accent)
            val activePkg = currentAttemptPackage ?: readSystemDefaultEngine(current)
            val activeLabel = resolveEngineLabel(activePkg, engines)
            _state.update {
                it.copy(
                    availableEngines = engines,
                    activeEnginePackage = activePkg,
                    activeEngineLabel = activeLabel,
                    hasEnglishVoice = availability.status == TtsEnglishStatus.AVAILABLE,
                    englishAvailabilityLabel = availability.summaryLabel,
                    issueType = if (availability.status == TtsEnglishStatus.AVAILABLE) {
                        TtsIssueType.NONE
                    } else {
                        TtsIssueType.MISSING_ENGLISH_DATA
                    }
                )
            }
        } else if (engines.isEmpty()) {
            _state.update {
                it.copy(
                    availableEngines = emptyList(),
                    hasEnglishVoice = false,
                    englishAvailabilityLabel = "Chưa phát hiện TTS Engine trên thiết bị",
                    issueType = TtsIssueType.NO_ENGINE
                )
            }
        }
    }

    fun setPreferredEngine(enginePackage: String, forceReinit: Boolean = true) {
        val cleaned = enginePackage.trim()
        val changed = cleaned != _state.value.preferredEnginePackage
        _state.update { it.copy(preferredEnginePackage = cleaned) }
        val needsReinit = changed || (tts != null && cleaned != preferredEngineApplied) ||
            (tts == null && !initializing && cleaned.isNotEmpty())
        if (forceReinit && needsReinit) {
            reinitializeWithEngineSelection()
        }
    }

    fun setShadowingRepeat(repeatCount: RepeatCount) {
        val wasPausing = _state.value.isShadowingPause
        _state.update { state ->
            state.copy(
                shadowingRepeat = repeatCount,
                currentRepeatIteration = if (repeatCount == RepeatCount.ONCE) 0 else state.currentRepeatIteration,
                isShadowingPause = if (repeatCount == RepeatCount.ONCE) false else state.isShadowingPause
            )
        }
        if (repeatCount == RepeatCount.ONCE && wasPausing) {
            // Hủy nhịp chờ nếu người dùng tắt lặp ngay lúc đang nghỉ
            stop()
        }
    }

    fun setShadowingPause(pause: ShadowingPause) {
        _state.update { it.copy(shadowingPause = pause) }
    }

    fun ensureInitialized() {
        if (tts != null || initializing) return
        synchronized(this) {
            if (tts != null || initializing) return
            val engines = refreshAvailableEnginesInternal()
            val preferred = _state.value.preferredEnginePackage
            preferredEngineApplied = preferred
            val defaultPkg = readSystemDefaultEngine(null)
            candidateEngineQueue = selectBestEngineOrder(
                available = engines,
                preferredPackage = preferred,
                defaultPackage = defaultPkg
            ).toMutableList()
            bestFallbackPackage = null
            if (engines.isEmpty() && candidateEngineQueue.isEmpty()) {
                _state.update {
                    it.copy(
                        isReady = false,
                        isSpeaking = false,
                        hasEnglishVoice = false,
                        englishAvailabilityLabel = "Chưa cài đặt TTS Engine nào",
                        issueType = TtsIssueType.NO_ENGINE,
                        errorMessage = NO_ENGINE_MESSAGE
                    )
                }
                return
            }
            tryNextCandidateEngine(engines, allowFallbackToMissingData = false)
        }
    }

    private fun reinitializeWithEngineSelection() {
        cancelActivePlaybackInternals()
        synchronized(this) {
            initGeneration++
            activeReplayRequest = null
            currentIteration = 0
            pendingAction = null
            tts?.let {
                runCatching { it.stop() }
                runCatching { it.shutdown() }
            }
            tts = null
            initializing = false
            _state.update {
                it.copy(
                    isReady = false,
                    isSpeaking = false,
                    activeParagraphId = null,
                    activeSentenceId = null,
                    currentRepeatIteration = 0,
                    isShadowingPause = false,
                    isSynthesizingAi = false,
                    errorMessage = null
                )
            }
        }
        ensureInitialized()
    }

    private fun tryNextCandidateEngine(
        engines: List<TtsEngineInfo>,
        allowFallbackToMissingData: Boolean,
        expectedInitGen: Long = initGeneration
    ) {
        val nextPkg = synchronized(this) {
            if (expectedInitGen != initGeneration) return
            if (candidateEngineQueue.isEmpty()) {
                if (allowFallbackToMissingData && bestFallbackPackage != null) {
                    val chosen = bestFallbackPackage
                    bestFallbackPackage = null
                    chosen
                } else {
                    initializing = false
                    return@synchronized SENTINEL_EXHAUSTED
                }
            } else {
                candidateEngineQueue.removeAt(0)
            }
        }

        if (nextPkg == SENTINEL_EXHAUSTED) {
            val hasInstalled = engines.isNotEmpty()
            _state.update {
                it.copy(
                    isReady = false,
                    isSpeaking = false,
                    hasEnglishVoice = false,
                    englishAvailabilityLabel = if (hasInstalled) {
                        "Không khởi tạo được TTS Engine"
                    } else {
                        "Chưa cài đặt TTS Engine"
                    },
                    issueType = if (hasInstalled) TtsIssueType.ENGINE_INIT_FAILED else TtsIssueType.NO_ENGINE,
                    errorMessage = if (hasInstalled) ENGINE_INIT_FAILED_MESSAGE else NO_ENGINE_MESSAGE
                )
            }
            return
        }

        synchronized(this) {
            if (expectedInitGen != initGeneration) return
            initializing = true
            currentAttemptPackage = nextPkg
        }

        val createdHolder = engineFactory.create(nextPkg) { status, created ->
            val staleInit = synchronized(this) { expectedInitGen != initGeneration }
            if (staleInit) {
                runCatching { created?.shutdown() }
                return@create
            }
            if (status != TextToSpeech.SUCCESS || created == null) {
                runCatching { created?.shutdown() }
                tryNextCandidateEngine(
                    engines = engines,
                    allowFallbackToMissingData = true,
                    expectedInitGen = expectedInitGen
                )
                return@create
            }

            val availability = evaluateEngineEnglishAvailability(created, _state.value.accent)
            val resolvedPkg = nextPkg ?: readSystemDefaultEngine(created)
            val hasMoreCandidates = synchronized(this) { candidateEngineQueue.isNotEmpty() }
            val userPinnedEngine = _state.value.preferredEnginePackage.isNotBlank() &&
                _state.value.preferredEnginePackage == nextPkg

            // Nếu đang ở chế độ tự chọn và engine này chưa có tiếng Anh, thử tiếp engine khác (ưu tiên Google TTS)
            if (!userPinnedEngine && availability.status != TtsEnglishStatus.AVAILABLE && hasMoreCandidates) {
                if (availability.status == TtsEnglishStatus.MISSING_DATA && bestFallbackPackage == null) {
                    bestFallbackPackage = resolvedPkg
                }
                runCatching { created.shutdown() }
                tryNextCandidateEngine(
                    engines = engines,
                    allowFallbackToMissingData = true,
                    expectedInitGen = expectedInitGen
                )
                return@create
            }

            val committed = synchronized(this) {
                if (expectedInitGen != initGeneration) {
                    false
                } else {
                    initializing = false
                    tts = created
                    currentAttemptPackage = resolvedPkg
                    true
                }
            }
            if (!committed) {
                runCatching { created.shutdown() }
                return@create
            }

            setupEngine(created)
            val refreshedEngines = refreshAvailableEnginesInternal()
            val label = resolveEngineLabel(resolvedPkg, refreshedEngines)
            val isMissing = availability.status != TtsEnglishStatus.AVAILABLE

            _state.update {
                it.copy(
                    isReady = true,
                    availableEngines = refreshedEngines,
                    activeEnginePackage = resolvedPkg,
                    activeEngineLabel = label,
                    hasEnglishVoice = !isMissing,
                    englishAvailabilityLabel = availability.summaryLabel,
                    issueType = if (isMissing) TtsIssueType.MISSING_ENGLISH_DATA else TtsIssueType.NONE,
                    errorMessage = if (isMissing) buildMissingVoiceMessage(label) else null
                )
            }

            val action = synchronized(this) {
                if (expectedInitGen != initGeneration) {
                    null
                } else {
                    val a = pendingAction
                    pendingAction = null
                    a
                }
            }
            if (!isMissing) {
                action?.invoke()
            }
        }

        if (createdHolder == null) {
            tryNextCandidateEngine(
                engines = engines,
                allowFallbackToMissingData = true,
                expectedInitGen = expectedInitGen
            )
        }
    }

    private fun setupEngine(engine: DeviceTtsEngine) {
        applyLocale(engine, _state.value.accent)
        engine.setSpeechRate(_state.value.speechRate)
        engine.setOnUtteranceListener(object : TtsUtteranceCallbacks {
            override fun onStart(utteranceId: String?) {
                val meta = utteranceId?.let { synchronized(utteranceMeta) { utteranceMeta[it] } }
                    ?: return
                _state.update {
                    it.copy(
                        isSpeaking = true,
                        activeParagraphId = meta.first,
                        activeSentenceId = meta.second,
                        activeVoiceSource = TtsVoiceSource.DEVICE,
                        isSynthesizingAi = false,
                        isShadowingPause = false,
                        currentRepeatIteration = if (it.shadowingRepeat != RepeatCount.ONCE) {
                            currentIteration.coerceAtLeast(1)
                        } else {
                            0
                        },
                        errorMessage = null
                    )
                }
            }

            override fun onDone(utteranceId: String?) {
                val gen = playbackGeneration
                val completedPair = synchronized(utteranceMeta) {
                    val isFinal = utteranceId == null || utteranceId == lastUtteranceId
                    utteranceId?.let { utteranceMeta.remove(it) }
                    if (isFinal) {
                        val pId = activeBatchParagraphId
                        activeBatchParagraphId = null
                        true to pId
                    } else {
                        false to null
                    }
                }
                if (completedPair.first) {
                    handleUtteranceCompleted(gen = gen, completedParagraphId = completedPair.second)
                }
            }

            override fun onError(utteranceId: String?) {
                handlePlaybackError(utteranceId)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                synchronized(utteranceMeta) {
                    utteranceId?.let { utteranceMeta.remove(it) }
                    if (!interrupted) {
                        activeBatchParagraphId = null
                    }
                }
                if (!interrupted && shadowingJob?.isActive != true && aiSynthesisJob?.isActive != true) {
                    audioFocusController.abandonFocus()
                    _state.update {
                        it.copy(
                            isSpeaking = false,
                            activeParagraphId = null,
                            activeSentenceId = null,
                            currentRepeatIteration = 0,
                            isShadowingPause = false,
                            isSynthesizingAi = false
                        )
                    }
                }
            }
        })
    }

    private fun handleUtteranceCompleted(gen: Long, completedParagraphId: String?) {
        if (gen != playbackGeneration) return
        val replay = activeReplayRequest
        val repeatSetting = _state.value.shadowingRepeat
        val pauseSetting = _state.value.shadowingPause
        val allowRepeat = replay != null && (replay !is ReplayRequest.Text || replay.allowRepeat)

        if (allowRepeat) {
            when (val next = ShadowingController.nextAction(repeatSetting, pauseSetting, currentIteration)) {
                is ShadowingNextAction.PauseThenRepeat -> {
                    val finishedAttempt = currentIteration.coerceAtLeast(1)
                    val activePId = when (replay) {
                        is ReplayRequest.Paragraph -> replay.paragraphId
                        is ReplayRequest.Sentence -> replay.paragraphId
                        else -> null
                    }
                    val activeSId = when (replay) {
                        is ReplayRequest.Sentence -> replay.sentenceId
                        else -> _state.value.activeSentenceId
                    }
                    _state.update {
                        it.copy(
                            isSpeaking = true,
                            activeParagraphId = activePId,
                            activeSentenceId = activeSId,
                            currentRepeatIteration = finishedAttempt,
                            isShadowingPause = true,
                            isSynthesizingAi = false
                        )
                    }
                    shadowingJob?.cancel()
                    shadowingJob = managerScope.launch {
                        delay(next.pauseMs)
                        if (gen != playbackGeneration) return@launch
                        currentIteration = next.nextIteration
                        _state.update {
                            it.copy(
                                currentRepeatIteration = currentIteration,
                                isShadowingPause = false
                            )
                        }
                        executeReplayAttempt(replay!!, gen)
                    }
                    return
                }
                ShadowingNextAction.Finish -> Unit
            }
        }

        // Kết thúc hoàn toàn
        activeReplayRequest = null
        currentIteration = 0
        audioFocusController.abandonFocus()
        _state.update {
            it.copy(
                isSpeaking = false,
                activeParagraphId = null,
                activeSentenceId = null,
                currentRepeatIteration = 0,
                isShadowingPause = false,
                isSynthesizingAi = false
            )
        }
        if (!completedParagraphId.isNullOrBlank()) {
            _completedParagraphEvents.tryEmit(completedParagraphId)
        }
    }

    private fun handlePlaybackError(utteranceId: String?, customMessage: String? = null) {
        synchronized(utteranceMeta) {
            utteranceId?.let { utteranceMeta.remove(it) }
            activeBatchParagraphId = null
            lastUtteranceId = null
        }
        activeReplayRequest = null
        currentIteration = 0
        shadowingJob?.cancel()
        audioFocusController.abandonFocus()
        val engineLabel = _state.value.activeEngineLabel
        val current = tts
        val availability = current?.let { evaluateEngineEnglishAvailability(it, _state.value.accent) }
        val isMissing = availability != null && availability.status != TtsEnglishStatus.AVAILABLE
        _state.update {
            it.copy(
                isSpeaking = false,
                activeParagraphId = null,
                activeSentenceId = null,
                currentRepeatIteration = 0,
                isShadowingPause = false,
                isSynthesizingAi = false,
                hasEnglishVoice = !isMissing,
                issueType = if (isMissing) TtsIssueType.MISSING_ENGLISH_DATA else TtsIssueType.PLAYBACK_ERROR,
                errorMessage = when {
                    isMissing -> buildMissingVoiceMessage(engineLabel)
                    !customMessage.isNullOrBlank() -> customMessage
                    else -> "Không thể phát âm đoạn văn bản này. Kiểm tra Cài đặt TTS nếu lỗi lặp lại."
                }
            )
        }
    }

    private fun applyLocale(engine: DeviceTtsEngine, accent: TtsAccent): TtsEnglishAvailability {
        val usCode = safeIsLanguageAvailable(engine, Locale.US)
        val ukCode = safeIsLanguageAvailable(engine, Locale.UK)
        val enCode = safeIsLanguageAvailable(engine, Locale.ENGLISH)
        val classified = classifyEnglishAvailability(usCode, ukCode, enCode, accent)

        val chosenLocale = when (classified.selectedLocaleTag) {
            "en-GB" -> Locale.UK
            "en-US" -> Locale.US
            "en" -> Locale.ENGLISH
            else -> accent.locale
        }
        runCatching { engine.setLanguage(chosenLocale) }
        return classified
    }

    private fun evaluateEngineEnglishAvailability(
        engine: DeviceTtsEngine,
        accent: TtsAccent
    ): TtsEnglishAvailability {
        return classifyEnglishAvailability(
            usCode = safeIsLanguageAvailable(engine, Locale.US),
            ukCode = safeIsLanguageAvailable(engine, Locale.UK),
            enCode = safeIsLanguageAvailable(engine, Locale.ENGLISH),
            preferredAccent = accent
        )
    }

    private fun safeIsLanguageAvailable(engine: DeviceTtsEngine, locale: Locale): Int {
        return runCatching { engine.isLanguageAvailable(locale) }
            .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
    }

    fun setSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(SettingsDataStore.MIN_TTS_SPEED, SettingsDataStore.MAX_TTS_SPEED)
        _state.update { it.copy(speechRate = clamped) }
        tts?.setSpeechRate(clamped)
    }

    fun setAccent(accent: TtsAccent) {
        _state.update { it.copy(accent = accent) }
        tts?.let { engine ->
            val availability = applyLocale(engine, accent)
            _state.update {
                it.copy(
                    hasEnglishVoice = availability.status == TtsEnglishStatus.AVAILABLE,
                    englishAvailabilityLabel = availability.summaryLabel
                )
            }
        }
    }

    fun speakText(
        text: String,
        rateOverride: Float? = null,
        accentOverride: TtsAccent? = null
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        startNewPlayback(
            ReplayRequest.Text(
                text = clean,
                rateOverride = rateOverride,
                accentOverride = accentOverride,
                allowRepeat = false
            )
        )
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
        startNewPlayback(
            ReplayRequest.Sentence(
                sentenceId = sentenceId,
                text = clean,
                paragraphId = paragraphId,
                rateOverride = rateOverride,
                accentOverride = accentOverride
            )
        )
    }

    fun speakParagraph(
        paragraphId: String,
        sentences: List<SentenceEntity>,
        fallbackText: String,
        rateOverride: Float? = null,
        accentOverride: TtsAccent? = null
    ) {
        val playableSentences = sentences.filter { it.text.isNotBlank() }
        val cleanFallback = fallbackText.trim()
        if (playableSentences.isEmpty() && cleanFallback.isEmpty()) return
        startNewPlayback(
            ReplayRequest.Paragraph(
                paragraphId = paragraphId,
                sentences = playableSentences,
                fallbackText = cleanFallback,
                rateOverride = rateOverride,
                accentOverride = accentOverride
            )
        )
    }

    private fun startNewPlayback(request: ReplayRequest) {
        cancelActivePlaybackInternals()
        val gen = ++playbackGeneration
        activeReplayRequest = request
        currentIteration = 1
        _state.update {
            it.copy(
                currentRepeatIteration = if (it.shadowingRepeat != RepeatCount.ONCE &&
                    (request !is ReplayRequest.Text || request.allowRepeat)
                ) {
                    1
                } else {
                    0
                },
                isShadowingPause = false,
                voiceFallbackNotice = null
            )
        }
        executeReplayAttempt(request, gen)
    }

    private fun executeReplayAttempt(request: ReplayRequest, gen: Long) {
        if (gen != playbackGeneration) return
        val aiManager = aiVoiceManager
        val loadSettings = settingsProvider
        if (aiManager != null && loadSettings != null) {
            aiSynthesisJob?.cancel()
            aiSynthesisJob = managerScope.launch {
                val settings = runCatching { loadSettings() }.getOrNull()
                if (gen != playbackGeneration) return@launch
                if (settings != null && settings.voiceProviderMode == VoiceProviderMode.AI_PREFERRED) {
                    tryAiPlaybackWithFallback(aiManager, settings, request, gen)
                } else {
                    speakWithDeviceTts(request, gen)
                }
            }
        } else {
            speakWithDeviceTts(request, gen)
        }
    }

    private suspend fun tryAiPlaybackWithFallback(
        aiManager: AiVoiceTtsManager,
        settings: AppSettings,
        request: ReplayRequest,
        gen: Long
    ) {
        when (request) {
            is ReplayRequest.Text -> {
                val accent = request.accentOverride ?: _state.value.accent
                val speed = (request.rateOverride ?: _state.value.speechRate)
                    .coerceIn(SettingsDataStore.MIN_TTS_SPEED, SettingsDataStore.MAX_TTS_SPEED)
                playSingleAiUtterance(
                    aiManager = aiManager,
                    settings = settings,
                    text = request.text,
                    accent = accent,
                    speed = speed,
                    paragraphId = null,
                    sentenceId = null,
                    gen = gen,
                    onSuccessComplete = { handleUtteranceCompleted(gen, completedParagraphId = null) },
                    onFallbackToDevice = { reason ->
                        fallbackNotice(reason)
                        speakWithDeviceTts(request, gen)
                    }
                )
            }

            is ReplayRequest.Sentence -> {
                val accent = request.accentOverride ?: _state.value.accent
                val speed = (request.rateOverride ?: _state.value.speechRate)
                    .coerceIn(SettingsDataStore.MIN_TTS_SPEED, SettingsDataStore.MAX_TTS_SPEED)
                playSingleAiUtterance(
                    aiManager = aiManager,
                    settings = settings,
                    text = request.text,
                    accent = accent,
                    speed = speed,
                    paragraphId = request.paragraphId,
                    sentenceId = request.sentenceId,
                    gen = gen,
                    onSuccessComplete = { handleUtteranceCompleted(gen, completedParagraphId = null) },
                    onFallbackToDevice = { reason ->
                        fallbackNotice(reason)
                        speakWithDeviceTts(request, gen)
                    }
                )
            }

            is ReplayRequest.Paragraph -> {
                val accent = request.accentOverride ?: _state.value.accent
                val speed = (request.rateOverride ?: _state.value.speechRate)
                    .coerceIn(SettingsDataStore.MIN_TTS_SPEED, SettingsDataStore.MAX_TTS_SPEED)
                val queue = if (request.sentences.isNotEmpty()) {
                    request.sentences.map { it.id to it.text.trim() }
                } else {
                    listOf(null to request.fallbackText)
                }
                playParagraphSequenceAi(
                    aiManager = aiManager,
                    settings = settings,
                    request = request,
                    queue = queue,
                    index = 0,
                    accent = accent,
                    speed = speed,
                    gen = gen
                )
            }
        }
    }

    private fun playParagraphSequenceAi(
        aiManager: AiVoiceTtsManager,
        settings: AppSettings,
        request: ReplayRequest.Paragraph,
        queue: List<Pair<String?, String>>,
        index: Int,
        accent: TtsAccent,
        speed: Float,
        gen: Long
    ) {
        if (gen != playbackGeneration) return
        if (index >= queue.size) {
            handleUtteranceCompleted(gen, completedParagraphId = request.paragraphId)
            return
        }
        val (sentenceId, sentenceText) = queue[index]
        aiSynthesisJob = managerScope.launch {
            playSingleAiUtterance(
                aiManager = aiManager,
                settings = settings,
                text = sentenceText,
                accent = accent,
                speed = speed,
                paragraphId = request.paragraphId,
                sentenceId = sentenceId,
                gen = gen,
                onSuccessComplete = {
                    playParagraphSequenceAi(
                        aiManager = aiManager,
                        settings = settings,
                        request = request,
                        queue = queue,
                        index = index + 1,
                        accent = accent,
                        speed = speed,
                        gen = gen
                    )
                },
                onFallbackToDevice = { reason ->
                    fallbackNotice(reason)
                    val remainingSentences = queue.drop(index).mapNotNull { (sId, text) ->
                        sId?.let { id ->
                            request.sentences.firstOrNull { it.id == id }
                                ?: SentenceEntity(
                                    id = id,
                                    paragraphId = request.paragraphId,
                                    orderIndex = index,
                                    text = text
                                )
                        }
                    }
                    val fallbackRequest = ReplayRequest.Paragraph(
                        paragraphId = request.paragraphId,
                        sentences = remainingSentences,
                        fallbackText = sentenceText,
                        rateOverride = request.rateOverride,
                        accentOverride = request.accentOverride
                    )
                    speakWithDeviceTts(fallbackRequest, gen)
                }
            )
        }
    }

    private suspend fun playSingleAiUtterance(
        aiManager: AiVoiceTtsManager,
        settings: AppSettings,
        text: String,
        accent: TtsAccent,
        speed: Float,
        paragraphId: String?,
        sentenceId: String?,
        gen: Long,
        onSuccessComplete: () -> Unit,
        onFallbackToDevice: (String) -> Unit
    ) {
        if (gen != playbackGeneration) return
        _state.update {
            it.copy(
                isSpeaking = true,
                isSynthesizingAi = true,
                activeParagraphId = paragraphId,
                activeSentenceId = sentenceId,
                activeVoiceSource = TtsVoiceSource.AI_GEMINI,
                isShadowingPause = false,
                errorMessage = null
            )
        }
        val resolvedResult = aiManager.getOrSynthesizeAudio(
            text = text,
            accent = accent,
            settingsOverride = settings
        )
        if (gen != playbackGeneration) return
        val resolved = resolvedResult.getOrElse { err ->
            _state.update { it.copy(isSynthesizingAi = false) }
            onFallbackToDevice(
                "Giọng AI chưa khả dụng (${err.message ?: "lỗi mạng/model"}) — đã chuyển sang giọng thiết bị."
            )
            return
        }

        if (!audioFocusController.requestFocus { stop() }) {
            _state.update { it.copy(isSynthesizingAi = false) }
            handlePlaybackError(
                utteranceId = null,
                customMessage = "Không thể chiếm quyền phát âm thanh (đang có cuộc gọi hoặc ứng dụng khác sử dụng)."
            )
            return
        }

        _state.update {
            it.copy(
                isSpeaking = true,
                isSynthesizingAi = false,
                activeParagraphId = paragraphId,
                activeSentenceId = sentenceId,
                activeVoiceSource = if (resolved.fromCache) TtsVoiceSource.AI_CACHE else TtsVoiceSource.AI_GEMINI,
                isShadowingPause = false,
                errorMessage = null
            )
        }

        aiManager.playAudioFile(
            file = resolved.audioFile,
            speed = speed,
            onComplete = {
                if (gen == playbackGeneration) {
                    onSuccessComplete()
                }
            },
            onError = { err ->
                if (gen == playbackGeneration) {
                    audioFocusController.abandonFocus()
                    onFallbackToDevice(
                        "Không phát được audio AI (${err.message ?: "lỗi player"}) — đã chuyển sang giọng thiết bị."
                    )
                }
            }
        )
    }

    private fun fallbackNotice(message: String) {
        _state.update {
            it.copy(
                activeVoiceSource = TtsVoiceSource.DEVICE,
                isSynthesizingAi = false,
                voiceFallbackNotice = message
            )
        }
    }

    private fun speakWithDeviceTts(request: ReplayRequest, gen: Long) {
        if (gen != playbackGeneration) return
        when (request) {
            is ReplayRequest.Text -> {
                runWhenReady { engine ->
                    if (gen != playbackGeneration) return@runWhenReady
                    stopDeviceInternal(engine)
                    val availability = applyPlaybackParams(engine, request.rateOverride, request.accentOverride)
                    if (availability.status != TtsEnglishStatus.AVAILABLE) {
                        reportMissingEnglishData(availability)
                        return@runWhenReady
                    }
                    if (!ensureAudioFocusOrReportError()) return@runWhenReady
                    val uid = "txt_${UUID.randomUUID()}"
                    synchronized(utteranceMeta) {
                        utteranceMeta.clear()
                        utteranceMeta[uid] = null to null
                        activeBatchParagraphId = null
                        lastUtteranceId = uid
                    }
                    val speakResult = engine.speak(request.text, TextToSpeech.QUEUE_FLUSH, uid)
                    if (speakResult == TextToSpeech.ERROR) {
                        handlePlaybackError(uid)
                    }
                }
            }

            is ReplayRequest.Sentence -> {
                runWhenReady { engine ->
                    if (gen != playbackGeneration) return@runWhenReady
                    stopDeviceInternal(engine)
                    val availability = applyPlaybackParams(engine, request.rateOverride, request.accentOverride)
                    if (availability.status != TtsEnglishStatus.AVAILABLE) {
                        reportMissingEnglishData(availability)
                        return@runWhenReady
                    }
                    if (!ensureAudioFocusOrReportError()) return@runWhenReady
                    val uid = "sent_${UUID.randomUUID()}"
                    synchronized(utteranceMeta) {
                        utteranceMeta.clear()
                        utteranceMeta[uid] = request.paragraphId to request.sentenceId
                        activeBatchParagraphId = null
                        lastUtteranceId = uid
                    }
                    val speakResult = engine.speak(request.text, TextToSpeech.QUEUE_FLUSH, uid)
                    if (speakResult == TextToSpeech.ERROR) {
                        handlePlaybackError(uid)
                    }
                }
            }

            is ReplayRequest.Paragraph -> {
                if (request.sentences.isEmpty()) {
                    runWhenReady { engine ->
                        if (gen != playbackGeneration) return@runWhenReady
                        stopDeviceInternal(engine)
                        val availability = applyPlaybackParams(engine, request.rateOverride, request.accentOverride)
                        if (availability.status != TtsEnglishStatus.AVAILABLE) {
                            reportMissingEnglishData(availability)
                            return@runWhenReady
                        }
                        if (!ensureAudioFocusOrReportError()) return@runWhenReady
                        val uid = "para_${UUID.randomUUID()}"
                        synchronized(utteranceMeta) {
                            utteranceMeta.clear()
                            utteranceMeta[uid] = request.paragraphId to null
                            activeBatchParagraphId = request.paragraphId
                            lastUtteranceId = uid
                        }
                        val speakResult = engine.speak(request.fallbackText, TextToSpeech.QUEUE_FLUSH, uid)
                        if (speakResult == TextToSpeech.ERROR) {
                            handlePlaybackError(uid)
                        }
                    }
                } else {
                    runWhenReady { engine ->
                        if (gen != playbackGeneration) return@runWhenReady
                        stopDeviceInternal(engine)
                        val availability = applyPlaybackParams(engine, request.rateOverride, request.accentOverride)
                        if (availability.status != TtsEnglishStatus.AVAILABLE) {
                            reportMissingEnglishData(availability)
                            return@runWhenReady
                        }
                        if (!ensureAudioFocusOrReportError()) return@runWhenReady
                        val queuedItems = request.sentences.mapIndexed { index, sentence ->
                            "para_${index}_${UUID.randomUUID()}" to sentence
                        }
                        synchronized(utteranceMeta) {
                            utteranceMeta.clear()
                            queuedItems.forEach { (uid, sentence) ->
                                utteranceMeta[uid] = request.paragraphId to sentence.id
                            }
                            activeBatchParagraphId = request.paragraphId
                            lastUtteranceId = queuedItems.last().first
                        }
                        var lastQueuedUid: String? = null
                        for ((index, pair) in queuedItems.withIndex()) {
                            val (uid, sentence) = pair
                            val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                            val speakResult = engine.speak(sentence.text.trim(), queueMode, uid)
                            if (speakResult == TextToSpeech.ERROR) {
                                if (index == 0) {
                                    handlePlaybackError(uid)
                                } else {
                                    synchronized(utteranceMeta) {
                                        utteranceMeta.remove(uid)
                                        lastUtteranceId = lastQueuedUid
                                    }
                                }
                                break
                            }
                            lastQueuedUid = uid
                        }
                    }
                }
            }
        }
    }

    private fun ensureAudioFocusOrReportError(): Boolean {
        val granted = audioFocusController.requestFocus { stop() }
        if (!granted) {
            handlePlaybackError(
                utteranceId = null,
                customMessage = "Không thể chiếm quyền phát âm thanh (đang có cuộc gọi hoặc ứng dụng khác sử dụng)."
            )
        }
        return granted
    }

    private fun cancelActivePlaybackInternals() {
        playbackGeneration++
        shadowingJob?.cancel()
        shadowingJob = null
        aiSynthesisJob?.cancel()
        aiSynthesisJob = null
        aiVoiceManager?.stopPlayback()
        synchronized(this) {
            pendingAction = null
            activeBatchParagraphId = null
        }
        tts?.let { stopDeviceInternal(it) }
        audioFocusController.abandonFocus()
    }

    fun stop() {
        cancelActivePlaybackInternals()
        activeReplayRequest = null
        currentIteration = 0
        _state.update {
            it.copy(
                isSpeaking = false,
                activeParagraphId = null,
                activeSentenceId = null,
                currentRepeatIteration = 0,
                isShadowingPause = false,
                isSynthesizingAi = false
            )
        }
    }

    fun consumeError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun consumeVoiceFallbackNotice() {
        _state.update { it.copy(voiceFallbackNotice = null) }
    }

    fun shutdown() {
        stop()
        synchronized(this) {
            initGeneration++
            runCatching { tts?.shutdown() }
            tts = null
            initializing = false
        }
        audioFocusController.abandonFocus()
        _state.update { it.copy(isReady = false, isSpeaking = false) }
        managerScope.cancel()
    }

    private fun runWhenReady(block: (DeviceTtsEngine) -> Unit) {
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
        engine: DeviceTtsEngine,
        rateOverride: Float?,
        accentOverride: TtsAccent?
    ): TtsEnglishAvailability {
        val effectiveAccent = accentOverride ?: _state.value.accent
        val effectiveRate = (rateOverride ?: _state.value.speechRate)
            .coerceIn(SettingsDataStore.MIN_TTS_SPEED, SettingsDataStore.MAX_TTS_SPEED)
        val availability = applyLocale(engine, effectiveAccent)
        engine.setSpeechRate(effectiveRate)
        return availability
    }

    private fun reportMissingEnglishData(availability: TtsEnglishAvailability) {
        activeReplayRequest = null
        currentIteration = 0
        audioFocusController.abandonFocus()
        _state.update {
            it.copy(
                isSpeaking = false,
                activeParagraphId = null,
                activeSentenceId = null,
                currentRepeatIteration = 0,
                isShadowingPause = false,
                isSynthesizingAi = false,
                hasEnglishVoice = false,
                englishAvailabilityLabel = availability.summaryLabel,
                issueType = TtsIssueType.MISSING_ENGLISH_DATA,
                errorMessage = buildMissingVoiceMessage(it.activeEngineLabel)
            )
        }
    }

    private fun stopDeviceInternal(engine: DeviceTtsEngine) {
        synchronized(utteranceMeta) {
            utteranceMeta.clear()
            activeBatchParagraphId = null
            lastUtteranceId = null
        }
        runCatching { engine.stop() }
    }

    private fun refreshAvailableEnginesInternal(): List<TtsEngineInfo> {
        val engines = getAvailableEngines()
        _state.update { it.copy(availableEngines = engines) }
        return engines
    }

    private fun readSystemDefaultEngine(engine: DeviceTtsEngine?): String? {
        runCatching { engine?.defaultEngine }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        return systemDefaultEngineReader()
    }

    private fun resolveEngineLabel(pkg: String?, engines: List<TtsEngineInfo>): String? {
        if (pkg.isNullOrBlank()) return null
        return engines.firstOrNull { it.packageName == pkg }?.label ?: pkg
    }

    companion object {
        const val GOOGLE_TTS_PACKAGE = "com.google.android.tts"
        private const val SENTINEL_EXHAUSTED = "__SENTINEL_EXHAUSTED__"

        const val NO_ENGINE_MESSAGE =
            "Chưa cài đặt bộ đọc TTS nào trên máy. Hãy cài Google Speech Services hoặc mở Cài đặt TTS hệ thống."
        const val ENGINE_INIT_FAILED_MESSAGE =
            "Không thể khởi tạo TTS Engine. Hãy thử chọn engine khác hoặc mở Cài đặt TTS hệ thống."

        private fun queryAndroidTtsEngines(appContext: Context): List<TtsEngineInfo> {
            val pm = appContext.packageManager
            val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentServices(intent, 0)
            }
            return resolved.mapNotNull { info ->
                val pkg = info.serviceInfo?.packageName?.trim().orEmpty()
                if (pkg.isEmpty()) null
                else {
                    val label = runCatching {
                        info.loadLabel(pm).toString().trim()
                    }.getOrNull().takeUnless { it.isNullOrBlank() } ?: pkg
                    TtsEngineInfo(packageName = pkg, label = label)
                }
            }
        }

        fun buildMissingVoiceMessage(engineLabel: String?): String {
            val target = engineLabel?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            return "Thiếu dữ liệu giọng nói tiếng Anh trên engine$target. Hãy bấm \"Tải dữ liệu giọng đọc\" hoặc đổi sang Google Speech Services."
        }

        /**
         * Sắp xếp thứ tự thử TTS engine: ưu tiên engine người dùng chọn, sau đó Google TTS,
         * engine mặc định hệ thống và các engine còn lại.
         */
        fun selectBestEngineOrder(
            available: List<TtsEngineInfo>,
            preferredPackage: String,
            defaultPackage: String?
        ): List<String?> {
            val ordered = linkedSetOf<String?>()
            val cleanPreferred = preferredPackage.trim()
            if (cleanPreferred.isNotEmpty()) {
                ordered.add(cleanPreferred)
            }
            if (available.any { it.packageName == GOOGLE_TTS_PACKAGE }) {
                ordered.add(GOOGLE_TTS_PACKAGE)
            }
            if (!defaultPackage.isNullOrBlank()) {
                ordered.add(defaultPackage.trim())
            } else {
                ordered.add(null)
            }
            available.forEach { info ->
                ordered.add(info.packageName)
            }
            if (ordered.isEmpty()) {
                ordered.add(null)
            }
            return ordered.toList()
        }

        /**
         * Phân loại chính xác trạng thái dữ liệu tiếng Anh dựa trên kết quả isLanguageAvailable().
         */
        fun classifyEnglishAvailability(
            usCode: Int,
            ukCode: Int,
            enCode: Int,
            preferredAccent: TtsAccent
        ): TtsEnglishAvailability {
            val ordered = if (preferredAccent == TtsAccent.UK) {
                listOf("en-GB" to ukCode, "en-US" to usCode, "en" to enCode)
            } else {
                listOf("en-US" to usCode, "en-GB" to ukCode, "en" to enCode)
            }

            ordered.firstOrNull { (_, code) -> code >= TextToSpeech.LANG_AVAILABLE }?.let { (tag, _) ->
                val label = when (tag) {
                    "en-GB" -> "Tiếng Anh (UK) sẵn sàng"
                    "en-US" -> "Tiếng Anh (US) sẵn sàng"
                    else -> "Tiếng Anh sẵn sàng"
                }
                return TtsEnglishAvailability(
                    status = TtsEnglishStatus.AVAILABLE,
                    selectedLocaleTag = tag,
                    summaryLabel = label
                )
            }

            if (ordered.any { (_, code) -> code == TextToSpeech.LANG_MISSING_DATA }) {
                return TtsEnglishAvailability(
                    status = TtsEnglishStatus.MISSING_DATA,
                    selectedLocaleTag = null,
                    summaryLabel = "Thiếu dữ liệu giọng đọc tiếng Anh"
                )
            }

            return TtsEnglishAvailability(
                status = TtsEnglishStatus.NOT_SUPPORTED,
                selectedLocaleTag = null,
                summaryLabel = "Engine này không hỗ trợ tiếng Anh"
            )
        }
    }
}
