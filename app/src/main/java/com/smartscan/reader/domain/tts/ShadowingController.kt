package com.smartscan.reader.domain.tts

enum class RepeatCount(val count: Int, val label: String) {
    ONCE(1, "1x"),
    TWICE(2, "2x"),
    THRICE(3, "3x"),
    INFINITE(0, "∞");

    val isInfinite: Boolean get() = this == INFINITE

    fun formatAttempt(attempt: Int): String {
        return if (isInfinite) "Lần $attempt/∞" else "Lần $attempt/$count"
    }

    companion object {
        fun fromName(name: String?): RepeatCount {
            return entries.firstOrNull { it.name == name } ?: ONCE
        }
    }
}

enum class ShadowingPause(val durationMs: Long, val label: String) {
    SHORT(800L, "0.8s"),
    MEDIUM(1500L, "1.5s"),
    LONG(2500L, "2.5s");

    companion object {
        fun fromDurationMs(ms: Long?): ShadowingPause {
            return entries.firstOrNull { it.durationMs == ms } ?: MEDIUM
        }
    }
}

sealed interface ShadowingNextAction {
    data object Finish : ShadowingNextAction
    data class PauseThenRepeat(val nextIteration: Int, val pauseMs: Long) : ShadowingNextAction
}

/**
 * Logic thuần Kotlin điều khiển số lần lặp (A-B Repeat / Shadowing), khoảng nghỉ đọc đuổi
 * và nhãn tiến trình hiển thị trên UI.
 */
object ShadowingController {

    fun shouldRepeatAfterAttempt(repeatCount: RepeatCount, completedIteration: Int): Boolean {
        if (completedIteration <= 0) return false
        return when (repeatCount) {
            RepeatCount.ONCE -> false
            RepeatCount.INFINITE -> true
            RepeatCount.TWICE, RepeatCount.THRICE -> completedIteration < repeatCount.count
        }
    }

    fun nextAction(
        repeatCount: RepeatCount,
        pause: ShadowingPause,
        completedIteration: Int
    ): ShadowingNextAction {
        return if (shouldRepeatAfterAttempt(repeatCount, completedIteration)) {
            ShadowingNextAction.PauseThenRepeat(
                nextIteration = completedIteration + 1,
                pauseMs = pause.durationMs
            )
        } else {
            ShadowingNextAction.Finish
        }
    }

    fun formatStatusLabel(
        repeatCount: RepeatCount,
        currentIteration: Int,
        isPausingForRepeat: Boolean
    ): String? {
        if (repeatCount == RepeatCount.ONCE || currentIteration <= 0) return null
        val attemptLabel = repeatCount.formatAttempt(currentIteration)
        return if (isPausingForRepeat) {
            "$attemptLabel • Nghỉ đọc theo..."
        } else {
            attemptLabel
        }
    }

    fun cycleRepeat(current: RepeatCount): RepeatCount {
        val values = RepeatCount.entries
        return values[(values.indexOf(current) + 1) % values.size]
    }
}
