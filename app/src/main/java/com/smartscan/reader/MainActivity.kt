package com.smartscan.reader

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.domain.cloud.OAuthPkceHelper
import com.smartscan.reader.domain.share.IncomingShareValidator
import com.smartscan.reader.ui.navigation.AppNavGraph
import com.smartscan.reader.ui.security.AppLockOverlay
import com.smartscan.reader.ui.security.BiometricAuthHelper
import com.smartscan.reader.ui.session.AppSessionViewModel
import com.smartscan.reader.ui.theme.SmartScanReaderTheme
import com.smartscan.reader.ui.theme.resolveDarkTheme

class MainActivity : FragmentActivity() {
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
        val lockController = container.appLockController
        setContent {
            val loadedSettings by container.settingsDataStore.settingsFlow
                .collectAsStateWithLifecycle(initialValue = null)
            val settings = loadedSettings ?: AppSettings()
            val lockState by lockController.state.collectAsStateWithLifecycle()

            LaunchedEffect(loadedSettings?.appLockEnabled, loadedSettings?.appLockTimeoutSeconds) {
                val realSettings = loadedSettings ?: return@LaunchedEffect
                val canAuth = BiometricAuthHelper.canAuthenticate(this@MainActivity)
                lockController.syncSettings(
                    enabled = realSettings.appLockEnabled,
                    timeoutSeconds = realSettings.appLockTimeoutSeconds,
                    canAuthenticate = canAuth
                )
            }

            DisposableEffect(settings.appLockEnabled) {
                if (settings.appLockEnabled) {
                    window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                onDispose {}
            }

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
                Box(modifier = Modifier.fillMaxSize()) {
                    AppNavGraph(
                        container = container,
                        sessionViewModel = sessionViewModel
                    )
                    if (lockState.isLocked) {
                        AppLockOverlay(
                            lockState = lockState,
                            onRequestUnlock = { triggerBiometricUnlock() },
                            onBackPressedWhileLocked = { moveTaskToBack(true) }
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        appContainer.appLockController.onAppForegrounded()
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            appContainer.appLockController.onAppBackgrounded()
        }
        super.onStop()
    }

    private fun triggerBiometricUnlock() {
        val lockController = appContainer.appLockController
        if (!BiometricAuthHelper.canAuthenticate(this)) {
            lockController.syncSettings(
                enabled = false,
                timeoutSeconds = lockController.state.value.timeoutSeconds,
                canAuthenticate = false
            )
            return
        }
        BiometricAuthHelper.showPrompt(
            activity = this,
            onStarted = { lockController.onAuthenticationStarted() },
            onSucceeded = { lockController.onAuthenticationSucceeded() },
            onErrorOrCancelled = { msg -> lockController.onAuthenticationFailedOrCancelled(msg) }
        )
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
