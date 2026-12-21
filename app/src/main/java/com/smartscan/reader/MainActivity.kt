package com.smartscan.reader

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.domain.cloud.OAuthPkceHelper
import com.smartscan.reader.domain.share.IncomingShareValidator
import com.smartscan.reader.ui.navigation.AppNavGraph
import com.smartscan.reader.ui.theme.SmartScanReaderTheme
import com.smartscan.reader.ui.theme.resolveDarkTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val pendingShareIntent = MutableStateFlow<Intent?>(null)
    private val pendingOAuthRedirectUri = MutableStateFlow<String?>(null)
    private var lastHandledShareFingerprint: String? = null
    private var lastHandledOAuthUri: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            captureIncomingIntent(intent)
        }
        val appContainer = (application as SmartScanApp).container
        setContent {
            val settings by appContainer.settingsDataStore.settingsFlow
                .collectAsStateWithLifecycle(initialValue = AppSettings())
            val incomingIntent by pendingShareIntent.collectAsStateWithLifecycle()
            val oauthRedirectUri by pendingOAuthRedirectUri.collectAsStateWithLifecycle()
            val darkTheme = resolveDarkTheme(
                themeMode = settings.themeMode,
                systemInDarkTheme = isSystemInDarkTheme()
            )
            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                )
                onDispose {}
            }
            SmartScanReaderTheme(darkTheme = darkTheme) {
                AppNavGraph(
                    container = appContainer,
                    incomingShareIntent = incomingIntent,
                    onConsumeIncomingShareIntent = { pendingShareIntent.value = null },
                    oauthRedirectUri = oauthRedirectUri,
                    onConsumeOAuthRedirectUri = { pendingOAuthRedirectUri.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureIncomingIntent(intent)
    }

    private fun captureIncomingIntent(candidate: Intent?) {
        val safeIntent = candidate ?: return
        val dataStr = safeIntent.dataString
        if (safeIntent.action == Intent.ACTION_VIEW && OAuthPkceHelper.isOAuthRedirectUri(dataStr)) {
            if (!dataStr.isNullOrBlank() && dataStr != lastHandledOAuthUri) {
                lastHandledOAuthUri = dataStr
                pendingOAuthRedirectUri.value = dataStr
            }
            return
        }
        if (!IncomingShareValidator.isShareAction(safeIntent.action)) return

        val clipItems = mutableListOf<String>()
        safeIntent.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.toString()?.let { clipItems += it }
            }
        }
        val fingerprint = IncomingShareValidator.buildIntentFingerprint(
            action = safeIntent.action,
            mimeType = safeIntent.type,
            dataString = safeIntent.dataString ?: safeIntent.extras?.get(Intent.EXTRA_STREAM)?.toString(),
            clipItems = clipItems
        )
        if (fingerprint != null && fingerprint == lastHandledShareFingerprint) {
            return
        }
        lastHandledShareFingerprint = fingerprint
        pendingShareIntent.value = Intent(safeIntent)
    }
}
