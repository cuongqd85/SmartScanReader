package com.smartscan.reader.domain.tts

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.data.local.entity.SentenceEntity
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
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
    val errorMessage: String? = null
)

class EnglishTtsManager(
    context: Context
) {
    private val appContext = context.applicationContext

    private val _state = MutableStateFlow(TtsPlaybackState())
    val state: StateFlow<TtsPlaybackState> = _state.asStateFlow()

    // Phát ra paragraphId khi toàn bộ các câu của một lượt speakParagraph kết thúc tự nhiên (không bị stop/error).
    private val _completedParagraphEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val completedParagraphEvents: SharedFlow<String> = _completedParagraphEvents.asSharedFlow()

    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var initializing = false
    private val utteranceMeta = mutableMapOf<String, Pair<String?, String?>>() // utteranceId -> (paragraphId, sentenceId)
    private var lastUtteranceId: String? = null
    private var activeBatchParagraphId: String? = null
    private var pendingAction: (() -> Unit)? = null

    private var candidateEngineQueue: MutableList<String?> = mutableListOf()
    private var bestFallbackPackage: String? = null
    private var currentAttemptPackage: String? = null
    private var preferredEngineApplied: String = ""

    init {
        refreshAvailableEnginesInternal()
    }

    fun getAvailableEngines(): List<TtsEngineInfo> {
        val pm = appContext.packageManager
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(intent, 0)
        }

        val defaultPkg = readSystemDefaultEngine(tts)
        val merged = linkedMapOf<String, TtsEngineInfo>()

        resolved.forEach { info ->
            val pkg = info.serviceInfo?.packageName?.trim().orEmpty()
            if (pkg.isNotEmpty()) {
                val label = runCatching {
                    info.loadLabel(pm).toString().trim()
                }.getOrNull().takeUnless { it.isNullOrBlank() } ?: pkg
                merged[pkg] = TtsEngineInfo(
                    packageName = pkg,
                    label = label,
                    isSystemDefault = pkg == defaultPkg
                )
            }
        }

        runCatching { tts?.engines.orEmpty() }.getOrDefault(emptyList()).forEach { engineInfo ->
            val pkg = engineInfo.name?.trim().orEmpty()
            if (pkg.isNotEmpty() && !merged.containsKey(pkg)) {
                merged[pkg] = TtsEngineInfo(
                    packageName = pkg,
                    label = engineInfo.label?.trim().takeUnless { it.isNullOrBlank() } ?: pkg,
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
        synchronized(this) {
            val savedPending = pendingAction
            tts?.let {
                runCatching { it.stop() }
                runCatching { it.shutdown() }
            }
            tts = null
            initializing = false
            pendingAction = savedPending
            _state.update {
                it.copy(
                    isReady = false,
                    isSpeaking = false,
                    activeParagraphId = null,
                    activeSentenceId = null,
                    errorMessage = null
                )
            }
        }
        ensureInitialized()
    }

    private fun tryNextCandidateEngine(
        engines: List<TtsEngineInfo>,
        allowFallbackToMissingData: Boolean
    ) {
        val nextPkg = synchronized(this) {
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
            initializing = true
            currentAttemptPackage = nextPkg
        }

        var createdHolder: TextToSpeech? = null
        val listener = TextToSpeech.OnInitListener { status ->
            val created = createdHolder
            if (status != TextToSpeech.SUCCESS || created == null) {
                runCatching { created?.shutdown() }
                tryNextCandidateEngine(engines, allowFallbackToMissingData = true)
                return@OnInitListener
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
                tryNextCandidateEngine(engines, allowFallbackToMissingData = true)
                return@OnInitListener
            }

            synchronized(this) {
                initializing = false
                tts = created
                currentAttemptPackage = resolvedPkg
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
                val a = pendingAction
                pendingAction = null
                a
            }
            if (!isMissing) {
                action?.invoke()
            } else {
                // Nếu vẫn có engine khác hoặc người dùng chủ động phát, xóa action để tránh gọi speak im lặng.
                // Thông báo lỗi đã hiển thị rõ nút tải dữ liệu / mở cài đặt TTS.
            }
        }

        createdHolder = try {
            if (nextPkg.isNullOrBlank()) {
                TextToSpeech(appContext, listener)
            } else {
                TextToSpeech(appContext, listener, nextPkg)
            }
        } catch (_: Throwable) {
            null
        }

        if (createdHolder == null) {
            tryNextCandidateEngine(engines, allowFallbackToMissingData = true)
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
                val isFinal = utteranceId == null || utteranceId == lastUtteranceId
                val completedParagraph = synchronized(utteranceMeta) {
                    utteranceId?.let { utteranceMeta.remove(it) }
                    if (isFinal) {
                        val pId = activeBatchParagraphId
                        activeBatchParagraphId = null
                        pId
                    } else {
                        null
                    }
                }
                if (isFinal) {
                    _state.update {
                        it.copy(
                            isSpeaking = false,
                            activeParagraphId = null,
                            activeSentenceId = null
                        )
                    }
                    if (!completedParagraph.isNullOrBlank()) {
                        _completedParagraphEvents.tryEmit(completedParagraph)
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
                    if (!interrupted) {
                        activeBatchParagraphId = null
                    }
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
            activeBatchParagraphId = null
        }
        val engineLabel = _state.value.activeEngineLabel
        val current = tts
        val availability = current?.let { evaluateEngineEnglishAvailability(it, _state.value.accent) }
        val isMissing = availability != null && availability.status != TtsEnglishStatus.AVAILABLE
        _state.update {
            it.copy(
                isSpeaking = false,
                activeParagraphId = null,
                activeSentenceId = null,
                hasEnglishVoice = !isMissing,
                issueType = if (isMissing) TtsIssueType.MISSING_ENGLISH_DATA else TtsIssueType.PLAYBACK_ERROR,
                errorMessage = if (isMissing) {
                    buildMissingVoiceMessage(engineLabel)
                } else {
                    "Không thể phát âm đoạn văn bản này. Kiểm tra Cài đặt TTS nếu lỗi lặp lại."
                }
            )
        }
    }

    private fun applyLocale(engine: TextToSpeech, accent: TtsAccent): TtsEnglishAvailability {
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
        engine: TextToSpeech,
        accent: TtsAccent
    ): TtsEnglishAvailability {
        return classifyEnglishAvailability(
            usCode = safeIsLanguageAvailable(engine, Locale.US),
            ukCode = safeIsLanguageAvailable(engine, Locale.UK),
            enCode = safeIsLanguageAvailable(engine, Locale.ENGLISH),
            preferredAccent = accent
        )
    }

    private fun safeIsLanguageAvailable(engine: TextToSpeech, locale: Locale): Int {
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
        runWhenReady { engine ->
            stopInternal(engine)
            val availability = applyPlaybackParams(engine, rateOverride, accentOverride)
            if (availability.status != TtsEnglishStatus.AVAILABLE) {
                reportMissingEnglishData(availability)
                return@runWhenReady
            }
            val uid = "txt_${UUID.randomUUID()}"
            synchronized(utteranceMeta) {
                utteranceMeta.clear()
                utteranceMeta[uid] = null to null
                activeBatchParagraphId = null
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
            val availability = applyPlaybackParams(engine, rateOverride, accentOverride)
            if (availability.status != TtsEnglishStatus.AVAILABLE) {
                reportMissingEnglishData(availability)
                return@runWhenReady
            }
            val uid = "sent_${UUID.randomUUID()}"
            synchronized(utteranceMeta) {
                utteranceMeta.clear()
                utteranceMeta[uid] = paragraphId to sentenceId
                activeBatchParagraphId = null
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
                val availability = applyPlaybackParams(engine, rateOverride, accentOverride)
                if (availability.status != TtsEnglishStatus.AVAILABLE) {
                    reportMissingEnglishData(availability)
                    return@runWhenReady
                }
                val uid = "para_${UUID.randomUUID()}"
                synchronized(utteranceMeta) {
                    utteranceMeta.clear()
                    utteranceMeta[uid] = paragraphId to null
                    activeBatchParagraphId = paragraphId
                }
                lastUtteranceId = uid
                engine.speak(cleanFallback, TextToSpeech.QUEUE_FLUSH, null, uid)
            }
            return
        }

        runWhenReady { engine ->
            stopInternal(engine)
            val availability = applyPlaybackParams(engine, rateOverride, accentOverride)
            if (availability.status != TtsEnglishStatus.AVAILABLE) {
                reportMissingEnglishData(availability)
                return@runWhenReady
            }
            synchronized(utteranceMeta) {
                utteranceMeta.clear()
                activeBatchParagraphId = paragraphId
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
            activeBatchParagraphId = null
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
            runCatching { tts?.shutdown() }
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
    ): TtsEnglishAvailability {
        val effectiveAccent = accentOverride ?: _state.value.accent
        val effectiveRate = (rateOverride ?: _state.value.speechRate)
            .coerceIn(SettingsDataStore.MIN_TTS_SPEED, SettingsDataStore.MAX_TTS_SPEED)
        val availability = applyLocale(engine, effectiveAccent)
        engine.setSpeechRate(effectiveRate)
        return availability
    }

    private fun reportMissingEnglishData(availability: TtsEnglishAvailability) {
        _state.update {
            it.copy(
                isSpeaking = false,
                activeParagraphId = null,
                activeSentenceId = null,
                hasEnglishVoice = false,
                englishAvailabilityLabel = availability.summaryLabel,
                issueType = TtsIssueType.MISSING_ENGLISH_DATA,
                errorMessage = buildMissingVoiceMessage(it.activeEngineLabel)
            )
        }
    }

    private fun stopInternal(engine: TextToSpeech) {
        synchronized(utteranceMeta) {
            utteranceMeta.clear()
            activeBatchParagraphId = null
        }
        lastUtteranceId = null
        runCatching { engine.stop() }
    }

    private fun refreshAvailableEnginesInternal(): List<TtsEngineInfo> {
        val engines = getAvailableEngines()
        _state.update { it.copy(availableEngines = engines) }
        return engines
    }

    private fun readSystemDefaultEngine(engine: TextToSpeech?): String? {
        runCatching { engine?.defaultEngine }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        return runCatching {
            Settings.Secure.getString(appContext.contentResolver, "tts_default_synth")
        }.getOrNull()?.takeIf { it.isNotBlank() }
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
