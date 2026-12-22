package com.smartscan.reader.domain.tts

import android.speech.tts.TextToSpeech
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class EnglishTtsManagerTest {

    private class FakeAudioFocusController(
        var allowFocus: Boolean = true
    ) : TtsAudioFocusController {
        var requestCount = 0
        var abandonCount = 0
        var lastOnFocusLost: (() -> Unit)? = null

        override fun requestFocus(onFocusLost: () -> Unit): Boolean {
            requestCount++
            lastOnFocusLost = onFocusLost
            return allowFocus
        }

        override fun abandonFocus() {
            abandonCount++
        }
    }

    private class FakeDeviceTtsEngine(
        override val defaultEngine: String? = EnglishTtsManager.GOOGLE_TTS_PACKAGE,
        var speakReturnCode: Int = TextToSpeech.SUCCESS
    ) : DeviceTtsEngine {
        override val engines: List<TtsEngineInfo> = listOf(
            TtsEngineInfo(EnglishTtsManager.GOOGLE_TTS_PACKAGE, "Google TTS", isSystemDefault = true)
        )
        var listener: TtsUtteranceCallbacks? = null
        var speakCalls = mutableListOf<Triple<String, Int, String>>()
        var stopCount = 0
        var shutdownCount = 0
        var onSpeakHook: ((String) -> Unit)? = null

        override fun isLanguageAvailable(locale: Locale): Int = TextToSpeech.LANG_COUNTRY_AVAILABLE
        override fun setLanguage(locale: Locale): Int = TextToSpeech.LANG_COUNTRY_AVAILABLE
        override fun setSpeechRate(rate: Float): Int = TextToSpeech.SUCCESS
        override fun setOnUtteranceListener(listener: TtsUtteranceCallbacks) {
            this.listener = listener
        }
        override fun speak(text: String, queueMode: Int, utteranceId: String): Int {
            speakCalls.add(Triple(text, queueMode, utteranceId))
            onSpeakHook?.invoke(utteranceId)
            return speakReturnCode
        }
        override fun stop(): Int {
            stopCount++
            return TextToSpeech.SUCCESS
        }
        override fun shutdown() {
            shutdownCount++
        }
    }

    @Test
    fun disablingShadowingRepeatDuringPauseStopsPlaybackCleanly() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val focus = FakeAudioFocusController()
        val fakeEngine = FakeDeviceTtsEngine()

        val manager = EnglishTtsManager.TestFactory.forTesting(
            managerScope = scope,
            audioFocusController = focus,
            engineFactory = { _, onInit ->
                onInit(TextToSpeech.SUCCESS, fakeEngine)
                fakeEngine
            }
        )

        manager.setShadowingRepeat(RepeatCount.TWICE)
        manager.setShadowingPause(ShadowingPause.LONG)
        manager.speakSentence("s1", "Practice makes progress.", "p1")
        assertEquals(1, fakeEngine.speakCalls.size)
        val firstUid = fakeEngine.speakCalls.last().third

        // Hoàn tất lần 1 -> chuyển sang trạng thái nghỉ đọc đuổi (isShadowingPause = true)
        fakeEngine.listener?.onDone(firstUid)
        assertTrue(manager.state.value.isShadowingPause)
        assertTrue(manager.state.value.isSpeaking)

        // Tắt lặp đúng lúc đang nghỉ -> PHẢI gọi stop(), hủy pause job và trả AudioFocus!
        val abandonsBefore = focus.abandonCount
        manager.setShadowingRepeat(RepeatCount.ONCE)
        assertFalse(manager.state.value.isShadowingPause)
        assertFalse(manager.state.value.isSpeaking)
        assertTrue(focus.abandonCount > abandonsBefore)

        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals("Should not replay after disabling repeat during pause", 1, fakeEngine.speakCalls.size)
        manager.shutdown()
        assertFalse(scope.isActive)
    }

    @Test
    fun speakErrorCleansStateAndAbandonsAudioFocus_andLastUtteranceIdIsAssignedBeforeSpeak() = runTest {
        val focus = FakeAudioFocusController()
        val fakeEngine = FakeDeviceTtsEngine()
        var doneInsideSpeakTriggered = false

        val manager = EnglishTtsManager.TestFactory.forTesting(
            managerScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            audioFocusController = focus,
            engineFactory = { _, onInit ->
                onInit(TextToSpeech.SUCCESS, fakeEngine)
                fakeEngine
            }
        )

        // Giả lập onDone bắn đồng bộ NGAY TRONG lời gọi speak() -> chỉ khớp nếu lastUtteranceId được gán trước speak()
        fakeEngine.onSpeakHook = { uid ->
            if (!doneInsideSpeakTriggered) {
                doneInsideSpeakTriggered = true
                fakeEngine.listener?.onStart(uid)
                fakeEngine.listener?.onDone(uid)
            }
        }
        manager.speakText("Quick sentence.")
        assertFalse("Sync onDone must match lastUtteranceId assigned before speak()", manager.state.value.isSpeaking)
        assertTrue(focus.abandonCount >= 1)

        // Giả lập TextToSpeech.ERROR -> báo lỗi sạch thay vì treo isSpeaking = true
        fakeEngine.onSpeakHook = null
        fakeEngine.speakReturnCode = TextToSpeech.ERROR
        val abandonBeforeErr = focus.abandonCount
        manager.speakText("Fail sentence.")
        assertFalse(manager.state.value.isSpeaking)
        assertEquals(TtsIssueType.PLAYBACK_ERROR, manager.state.value.issueType)
        assertNotNull(manager.state.value.errorMessage)
        assertTrue(focus.abandonCount > abandonBeforeErr)

        // Từ chối AudioFocus -> không gọi speak() và báo lỗi sạch
        focus.allowFocus = false
        val speaksBefore = fakeEngine.speakCalls.size
        manager.speakText("Denied focus.")
        assertEquals(speaksBefore, fakeEngine.speakCalls.size)
        assertFalse(manager.state.value.isSpeaking)
        assertEquals(TtsIssueType.PLAYBACK_ERROR, manager.state.value.issueType)

        manager.shutdown()
    }

    @Test
    fun initGenerationGuardDiscardsStaleOnInitAfterShutdownAndReinit() = runTest {
        val pendingCallbacks = mutableListOf<Pair<FakeDeviceTtsEngine, (Int, DeviceTtsEngine?) -> Unit>>()
        val focus = FakeAudioFocusController()
        val manager = EnglishTtsManager.TestFactory.forTesting(
            managerScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            audioFocusController = focus,
            engineFactory = { _, onInit ->
                val engine = FakeDeviceTtsEngine()
                pendingCallbacks.add(engine to onInit)
                engine
            }
        )

        manager.ensureInitialized()
        assertEquals(1, pendingCallbacks.size)
        val (firstEngine, firstCallback) = pendingCallbacks[0]

        // Reinit trước khi engine 1 gọi OnInitListener
        manager.setPreferredEngine("com.example.second", forceReinit = true)
        assertEquals(2, pendingCallbacks.size)
        val (secondEngine, secondCallback) = pendingCallbacks[1]

        // Callback trễ của engine 1 phải bị hủy ngay lập tức
        firstCallback(TextToSpeech.SUCCESS, firstEngine)
        assertEquals(1, firstEngine.shutdownCount)
        assertFalse(manager.state.value.isReady)

        // Engine 2 vẫn init bình thường
        secondCallback(TextToSpeech.SUCCESS, secondEngine)
        assertTrue(manager.state.value.isReady)

        // Shutdown hủy engine 2 & scope
        manager.shutdown()
        assertEquals(1, secondEngine.shutdownCount)
        assertFalse(manager.state.value.isReady)
    }
}
