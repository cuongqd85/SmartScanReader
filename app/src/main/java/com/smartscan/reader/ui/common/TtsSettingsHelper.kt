package com.smartscan.reader.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.speech.tts.TextToSpeech

object TtsSettingsHelper {
    private const val ACTION_TTS_SETTINGS = "com.android.settings.TTS_SETTINGS"

    fun openSystemTtsSettings(context: Context): Result<Unit> {
        val candidates = listOf(
            Intent(ACTION_TTS_SETTINGS),
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return Result.success(Unit)
            } catch (_: ActivityNotFoundException) {
                // Thử fallback tiếp theo
            }
        }
        return Result.failure(
            IllegalStateException("Không thể mở Cài đặt TTS trên thiết bị này.")
        )
    }

    fun openInstallTtsData(
        context: Context,
        enginePackage: String? = null
    ): Result<Unit> {
        val attempts = buildList {
            if (!enginePackage.isNullOrBlank()) {
                add(
                    Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
                        setPackage(enginePackage.trim())
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
            add(
                Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            add(
                Intent(ACTION_TTS_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
        for (intent in attempts) {
            try {
                context.startActivity(intent)
                return Result.success(Unit)
            } catch (_: ActivityNotFoundException) {
                // Thử fallback tiếp theo
            }
        }
        return Result.failure(
            IllegalStateException(
                "Không tìm thấy màn hình tải dữ liệu giọng đọc. Hãy cài Google Speech Services từ CH Play."
            )
        )
    }
}
