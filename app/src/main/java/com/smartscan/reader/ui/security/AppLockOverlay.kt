package com.smartscan.reader.ui.security

import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.smartscan.reader.domain.security.AppLockUiState

enum class DeviceAuthAvailability(
    val canEnableLock: Boolean,
    val message: String
) {
    AVAILABLE(
        canEnableLock = true,
        message = "Thiết bị hỗ trợ mở khóa bằng Vân tay, Khuôn mặt hoặc Mã PIN/Mật khẩu màn hình."
    ),
    NOT_ENROLLED(
        canEnableLock = false,
        message = "Thiết bị chưa cài đặt Vân tay/Khuôn mặt hoặc khóa màn hình (PIN/Hình vẽ). Hãy thiết lập trong Cài đặt Android trước khi bật."
    ),
    UNAVAILABLE(
        canEnableLock = false,
        message = "Phần cứng bảo mật sinh trắc học hoặc khóa thiết bị hiện không khả dụng."
    )
}

object BiometricAuthHelper {
    /**
     * Trên Android 11+ (API 30+): dùng `BIOMETRIC_STRONG or DEVICE_CREDENTIAL`.
     * Trên Android 8–10 (API 26–29): `androidx.biometric:1.1.0` yêu cầu `BIOMETRIC_WEAK or DEVICE_CREDENTIAL`
     * khi kết hợp với PIN/Pattern hệ thống để không báo `BIOMETRIC_ERROR_UNSUPPORTED`.
     */
    fun allowedAuthenticators(sdkInt: Int = Build.VERSION.SDK_INT): Int {
        return if (sdkInt >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        }
    }

    fun checkAvailability(context: Context): DeviceAuthAvailability {
        val manager = BiometricManager.from(context)
        return when (manager.canAuthenticate(allowedAuthenticators())) {
            BiometricManager.BIOMETRIC_SUCCESS -> DeviceAuthAvailability.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> DeviceAuthAvailability.NOT_ENROLLED
            else -> {
                // Fallback kiểm tra riêng BIOMETRIC_STRONG cho một số ROM tùy biến
                if (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
                    BiometricManager.BIOMETRIC_SUCCESS
                ) {
                    DeviceAuthAvailability.AVAILABLE
                } else {
                    DeviceAuthAvailability.UNAVAILABLE
                }
            }
        }
    }

    fun canAuthenticate(context: Context): Boolean =
        checkAvailability(context).canEnableLock

    fun showPrompt(
        activity: FragmentActivity,
        title: String = "Mở khóa SmartScan Reader",
        subtitle: String = "Xác thực bằng vân tay, khuôn mặt hoặc mã PIN thiết bị",
        onStarted: () -> Unit = {},
        onSucceeded: () -> Unit,
        onErrorOrCancelled: (String?) -> Unit
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onSucceeded()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                val userCancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_CANCELED
                val msg = if (userCancelled) {
                    "Đã hủy xác thực. Bấm Mở khóa để thử lại."
                } else {
                    errString.toString().ifBlank { "Không thể xác thực sinh trắc học." }
                }
                onErrorOrCancelled(msg)
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                // Giữ nguyên hộp thoại hệ thống để người dùng thử lại ngón tay khác.
            }
        }

        val manager = BiometricManager.from(activity)
        val preferredAuth = allowedAuthenticators()
        val effectiveAuth = if (manager.canAuthenticate(preferredAuth) == BiometricManager.BIOMETRIC_SUCCESS) {
            preferredAuth
        } else {
            BiometricManager.Authenticators.BIOMETRIC_STRONG
        }

        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(effectiveAuth)

        if ((effectiveAuth and BiometricManager.Authenticators.DEVICE_CREDENTIAL) == 0) {
            builder.setNegativeButtonText("Hủy")
        }

        runCatching {
            onStarted()
            BiometricPrompt(activity, executor, callback).authenticate(builder.build())
        }.onFailure { err ->
            onErrorOrCancelled(err.message ?: "Không thể mở hộp thoại xác thực.")
        }
    }
}

@Composable
fun AppLockOverlay(
    lockState: AppLockUiState,
    onRequestUnlock: () -> Unit,
    onBackPressedWhileLocked: () -> Unit
) {
    BackHandler(enabled = true) {
        onBackPressedWhileLocked()
    }

    LaunchedEffect(lockState.isLocked) {
        if (lockState.isLocked && !lockState.isAuthenticating) {
            onRequestUnlock()
        }
    }

    val blockerInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .clickable(
                interactionSource = blockerInteraction,
                indication = null,
                onClick = {}
            )
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = CircleShape,
                modifier = Modifier.size(88.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = "Đang khóa bảo mật",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(40.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = "SmartScan Reader đã khóa",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onBackground
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Xác thực sinh trắc học hoặc mã khóa màn hình để xem tài liệu của bạn.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            lockState.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                Spacer(modifier = Modifier.height(14.dp))
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(26.dp))

            Button(
                onClick = onRequestUnlock,
                enabled = !lockState.isAuthenticating,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (lockState.isAuthenticating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Đang chờ xác thực...")
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Fingerprint,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Mở khóa ứng dụng")
                }
            }
        }
    }
}
