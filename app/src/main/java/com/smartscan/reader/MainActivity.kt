package com.smartscan.reader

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
import com.smartscan.reader.ui.navigation.AppNavGraph
import com.smartscan.reader.ui.theme.SmartScanReaderTheme
import com.smartscan.reader.ui.theme.resolveDarkTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appContainer = (application as SmartScanApp).container
        setContent {
            val settings by appContainer.settingsDataStore.settingsFlow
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
                AppNavGraph(container = appContainer)
            }
        }
    }
}
