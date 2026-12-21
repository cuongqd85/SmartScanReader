package com.smartscan.reader.domain.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadowingControllerTest {

    @Test
    fun onceNeverRepeats() {
        assertFalse(ShadowingController.shouldRepeatAfterAttempt(RepeatCount.ONCE, 1))
        assertEquals(
            ShadowingNextAction.Finish,
            ShadowingController.nextAction(RepeatCount.ONCE, ShadowingPause.MEDIUM, 1)
        )
        assertNull(ShadowingController.formatStatusLabel(RepeatCount.ONCE, 1, isPausingForRepeat = true))
    }

    @Test
    fun twiceAndThriceRepeatExactNumberOfTimesWithConfiguredPause() {
        val twiceStep1 = ShadowingController.nextAction(RepeatCount.TWICE, ShadowingPause.SHORT, 1)
        assertEquals(ShadowingNextAction.PauseThenRepeat(nextIteration = 2, pauseMs = 800L), twiceStep1)
        assertEquals(
            ShadowingNextAction.Finish,
            ShadowingController.nextAction(RepeatCount.TWICE, ShadowingPause.SHORT, 2)
        )

        val thriceStep1 = ShadowingController.nextAction(RepeatCount.THRICE, ShadowingPause.LONG, 1)
        assertEquals(ShadowingNextAction.PauseThenRepeat(nextIteration = 2, pauseMs = 2500L), thriceStep1)
        val thriceStep2 = ShadowingController.nextAction(RepeatCount.THRICE, ShadowingPause.LONG, 2)
        assertEquals(ShadowingNextAction.PauseThenRepeat(nextIteration = 3, pauseMs = 2500L), thriceStep2)
        assertEquals(
            ShadowingNextAction.Finish,
            ShadowingController.nextAction(RepeatCount.THRICE, ShadowingPause.LONG, 3)
        )
    }

    @Test
    fun infiniteAlwaysRepeatsAndFormatsExpectedProgressLabel() {
        val step = ShadowingController.nextAction(RepeatCount.INFINITE, ShadowingPause.MEDIUM, 15)
        assertEquals(ShadowingNextAction.PauseThenRepeat(nextIteration = 16, pauseMs = 1500L), step)

        assertEquals(
            "Lần 2/3",
            ShadowingController.formatStatusLabel(RepeatCount.THRICE, 2, isPausingForRepeat = false)
        )
        assertEquals(
            "Lần 2/3 • Nghỉ đọc theo...",
            ShadowingController.formatStatusLabel(RepeatCount.THRICE, 2, isPausingForRepeat = true)
        )
        assertEquals(
            "Lần 4/∞ • Nghỉ đọc theo...",
            ShadowingController.formatStatusLabel(RepeatCount.INFINITE, 4, isPausingForRepeat = true)
        )
    }

    @Test
    fun cycleRepeatAndEnumParsingWorkCorrectly() {
        assertEquals(RepeatCount.TWICE, ShadowingController.cycleRepeat(RepeatCount.ONCE))
        assertEquals(RepeatCount.THRICE, ShadowingController.cycleRepeat(RepeatCount.TWICE))
        assertEquals(RepeatCount.INFINITE, ShadowingController.cycleRepeat(RepeatCount.THRICE))
        assertEquals(RepeatCount.ONCE, ShadowingController.cycleRepeat(RepeatCount.INFINITE))

        assertEquals(ShadowingPause.SHORT, ShadowingPause.fromDurationMs(800L))
        assertEquals(ShadowingPause.LONG, ShadowingPause.fromDurationMs(2500L))
        assertEquals(ShadowingPause.MEDIUM, ShadowingPause.fromDurationMs(999L))
        assertTrue(RepeatCount.INFINITE.isInfinite)
    }
}
