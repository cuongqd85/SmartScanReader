package com.smartscan.reader

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.domain.cloud.OAuthPkceHelper
import com.smartscan.reader.domain.share.IncomingShareValidator
import com.smartscan.reader.ui.navigation.AppNavGraph
import com.smartscan.reader.ui.session.AppSessionViewModel
import com.smartscan.reader.ui.theme.SmartScanReaderTheme
import com.smartscan.reader.ui.theme.resolveDarkTheme

class MainActivity : ComponentActivity() {
    private val appContainer: AppContainer
        get() = (application as SmartScanApp).container

    private val sessionViewModel: AppSessionViewModel by viewModels {
        AppSessionViewModel.factory(appContainer)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Chỉ chống xử lý lặp khi recreate Activity (xoay màn hình); không chặn re-share qua onNewIntent.
        if (savedInstanceState == null) {
            dispatchIncomingIntent(intent)
        }
        val container = appContainer
        setContent {
            val settings by container.settingsDataStore.settingsFlow
                .collectAsStateWithLifecycle(initialValue = AppSettings())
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
                    container = container,
                    sessionViewModel = sessionViewModel
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dispatchIncomingIntent(intent)
    }

    private fun dispatchIncomingIntent(candidate: Intent?) {
        val safeIntent = candidate ?: return
        val dataStr = safeIntent.dataString
        if (safeIntent.action == Intent.ACTION_VIEW && OAuthPkceHelper.isOAuthRedirectUri(dataStr)) {
            if (!dataStr.isNullOrBlank()) {
                sessionViewModel.handleOAuthRedirect(dataStr)
            }
            return
        }
        if (!IncomingShareValidator.isShareAction(safeIntent.action)) return
        sessionViewModel.handleIncomingShareIntent(Intent(safeIntent))
    }
}
