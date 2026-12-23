package com.smartscan.reader.domain.security

import android.os.SystemClock
import com.smartscan.reader.data.local.SettingsDataStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class AppLockUiState(
    val isEnabled: Boolean = false,
    val timeoutSeconds: Int = SettingsDataStore.DEFAULT_APP_LOCK_TIMEOUT_SECONDS,
    val isLocked: Boolean = false,
    val isAuthenticating: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Bộ điều khiển trạng thái Khóa ứng dụng bằng Sinh trắc học / PIN hệ thống.
 * Thuần Kotlin với nguồn thời gian [clock] có thể tiêm vào để kiểm thử JVM 100% tất định.
 */
class AppLockController(
    private val clock: () -> Long = { SystemClock.elapsedRealtime() }
) {
    private val _state = MutableStateFlow(AppLockUiState())
    val state: StateFlow<AppLockUiState> = _state.asStateFlow()

    private var hasUnlockedInCurrentSession: Boolean = false
    private var lastBackgroundAtMs: Long? = null
    private var deviceCanAuthenticate: Boolean = false

    @Synchronized
    fun syncSettings(
        enabled: Boolean,
        timeoutSeconds: Int,
        canAuthenticate: Boolean,
        unlockedBySettingsToggle: Boolean = false
    ) {
        val safeTimeout = timeoutSeconds.coerceIn(
            SettingsDataStore.MIN_APP_LOCK_TIMEOUT_SECONDS,
            SettingsDataStore.MAX_APP_LOCK_TIMEOUT_SECONDS
        )
        deviceCanAuthenticate = canAuthenticate
        val effectiveEnabled = enabled && canAuthenticate

        if (!effectiveEnabled) {
            lastBackgroundAtMs = null
            _state.update {
                it.copy(
                    isEnabled = false,
                    timeoutSeconds = safeTimeout,
                    isLocked = false,
                    isAuthenticating = false,
                    errorMessage = null
                )
            }
            return
        }

        if (unlockedBySettingsToggle) {
            hasUnlockedInCurrentSession = true
            lastBackgroundAtMs = null
        }

        val shouldLockNow = if (!hasUnlockedInCurrentSession) {
            true
        } else {
            _state.value.isLocked
        }

        _state.update {
            it.copy(
                isEnabled = true,
                timeoutSeconds = safeTimeout,
                isLocked = shouldLockNow
            )
        }
    }

    @Synchronized
    fun onAppBackgrounded() {
        val current = _state.value
        if (!current.isEnabled || !deviceCanAuthenticate) return
        // Không ghi đè mốc ẩn nếu hệ thống đang mở màn hình xác thực PIN/Vân tay (API 26-29).
        if (current.isAuthenticating) return
        if (lastBackgroundAtMs == null) {
            lastBackgroundAtMs = clock()
        }
    }

    @Synchronized
    fun onAppForegrounded() {
        val current = _state.value
        if (!current.isEnabled || !deviceCanAuthenticate) {
            lastBackgroundAtMs = null
            if (current.isLocked) {
                _state.update { it.copy(isLocked = false, isAuthenticating = false, errorMessage = null) }
            }
            return
        }
        if (current.isAuthenticating) return

        if (!hasUnlockedInCurrentSession) {
            _state.update { it.copy(isLocked = true) }
            return
        }

        val bgAt = lastBackgroundAtMs ?: return
        lastBackgroundAtMs = null
        val elapsedMs = (clock() - bgAt).coerceAtLeast(0L)
        val timeoutMs = current.timeoutSeconds.coerceAtLeast(0).toLong() * 1000L
        if (elapsedMs >= timeoutMs) {
            _state.update {
                it.copy(
                    isLocked = true,
                    isAuthenticating = false,
                    errorMessage = null
                )
            }
        }
    }

    @Synchronized
    fun onAuthenticationStarted() {
        if (!_state.value.isEnabled) return
        _state.update {
            it.copy(
                isAuthenticating = true,
                errorMessage = null
            )
        }
    }

    @Synchronized
    fun onAuthenticationSucceeded() {
        hasUnlockedInCurrentSession = true
        lastBackgroundAtMs = null
        _state.update {
            it.copy(
                isLocked = false,
                isAuthenticating = false,
                errorMessage = null
            )
        }
    }

    @Synchronized
    fun onAuthenticationFailedOrCancelled(message: String? = null) {
        _state.update {
            it.copy(
                isLocked = it.isEnabled && deviceCanAuthenticate,
                isAuthenticating = false,
                errorMessage = message?.takeIf { msg -> msg.isNotBlank() }
            )
        }
    }

    @Synchronized
    fun lockNow() {
        if (!_state.value.isEnabled || !deviceCanAuthenticate) return
        lastBackgroundAtMs = null
        _state.update {
            it.copy(
                isLocked = true,
                isAuthenticating = false,
                errorMessage = null
            )
        }
    }

    companion object {
        fun formatTimeoutLabel(seconds: Int): String = when (seconds) {
            0 -> "Ngay lập tức"
            30 -> "30 giây"
            60 -> "1 phút"
            300 -> "5 phút"
            else -> if (seconds % 60 == 0) "${seconds / 60} phút" else "$seconds giây"
        }
    }
}
