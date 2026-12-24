package com.smartscan.reader.ui.common

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.smartscan.reader.domain.cloud.CloudAccountConfig
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.ui.settings.CloudOAuthGuideSheet

/**
 * Hộp thoại đăng nhập Cloud nhanh ngay trong luồng Lưu / Xuất:
 * - Đăng nhập 1 lần duy nhất, mã hóa token/mật khẩu bằng Android Keystore (AES-256-GCM) và tự làm mới phiên.
 * - Hỗ trợ cả OAuth 2.0 PKCE (Google Drive, OneDrive, Dropbox) lẫn WebDAV (NAS / Nextcloud / Paperless-ngx).
 * - Kèm tùy chọn dự phòng lưu trực tiếp qua ứng dụng Cloud hệ thống (SAF) không cần cấu hình OAuth Client ID.
 */
@Composable
fun CloudQuickLoginDialog(
    provider: CloudProviderType,
    account: CloudAccountConfig,
    hasBuildConfigClientId: Boolean,
    isBusy: Boolean = false,
    onStartOAuth: (clientId: String) -> Unit,
    onSaveWebDav: (serverUrl: String, username: String, rawPassword: String?, defaultFolder: String) -> Unit,
    onFallbackSafCloudPicker: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var showGuideSheet by remember(provider) { mutableStateOf(false) }

    if (provider == CloudProviderType.WEBDAV) {
        var serverUrl by remember(account.serverUrl) { mutableStateOf(account.serverUrl) }
        var username by remember(account.username) { mutableStateOf(account.username) }
        var password by remember { mutableStateOf("") }
        var defaultFolder by remember(account.defaultFolderName) {
            mutableStateOf(account.defaultFolderName.ifBlank { provider.defaultFolderName })
        }
        var showPassword by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { if (!isBusy) onDismiss() },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Storage,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Đăng nhập ${provider.shortLabel}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = { showGuideSheet = true }, enabled = !isBusy) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                            contentDescription = "Hướng dẫn WebDAV",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    RememberLoginNoticeBanner()

                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("URL máy chủ WebDAV") },
                        placeholder = { Text("https://cloud.example.com/remote.php/dav/files/user/") },
                        singleLine = true,
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Tài khoản") },
                        singleLine = true,
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Mật khẩu / App Password") },
                        singleLine = true,
                        enabled = !isBusy,
                        visualTransformation = if (showPassword) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = if (showPassword) "Ẩn mật khẩu" else "Hiện mật khẩu"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = defaultFolder,
                        onValueChange = { defaultFolder = it },
                        label = { Text("Thư mục lưu đích") },
                        placeholder = { Text(provider.defaultFolderName) },
                        singleLine = true,
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveWebDav(
                            serverUrl.trim(),
                            username.trim(),
                            password,
                            defaultFolder.trim()
                        )
                    },
                    enabled = !isBusy && serverUrl.isNotBlank()
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text("Đăng nhập & Nhớ phiên")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss, enabled = !isBusy) {
                    Text("Đóng")
                }
            }
        )
    } else {
        var clientIdDraft by remember(provider, account.clientId) { mutableStateOf(account.clientId) }
        val hasUsableClientId = clientIdDraft.isNotBlank() || hasBuildConfigClientId

        AlertDialog(
            onDismissRequest = { if (!isBusy) onDismiss() },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudDone,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Đăng nhập ${provider.displayName}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = { showGuideSheet = true }, enabled = !isBusy) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                            contentDescription = "Hướng dẫn lấy Client ID",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    RememberLoginNoticeBanner()

                    if (!hasBuildConfigClientId) {
                        OutlinedTextField(
                            value = clientIdDraft,
                            onValueChange = { clientIdDraft = it },
                            label = { Text("OAuth Client ID (${provider.shortLabel})") },
                            placeholder = { Text("Dán Client ID cá nhân (thiết lập 1 lần)") },
                            singleLine = true,
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(
                            onClick = { showGuideSheet = true },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Hướng dẫn lấy Client ID miễn phí")
                        }
                    } else {
                        Text(
                            text = "Bấm nút bên dưới để xác thực tài khoản ${provider.displayName} trên trình duyệt an toàn. Sau khi cấp quyền, ứng dụng sẽ tự quay lại và sẵn sàng đẩy file.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (onFallbackSafCloudPicker != null) {
                        HorizontalDivider()
                        Text(
                            text = "Muốn lưu ngay không cần cấu hình OAuth?",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                onDismiss()
                                onFallbackSafCloudPicker()
                            },
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CreateNewFolder,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Lưu qua app ${provider.shortLabel} trên máy (SAF)")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { onStartOAuth(clientIdDraft.trim()) },
                    enabled = !isBusy && hasUsableClientId
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text("Đăng nhập 1 lần")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss, enabled = !isBusy) {
                    Text("Đóng")
                }
            }
        )
    }

    if (showGuideSheet) {
        val ctx = LocalContext.current
        CloudOAuthGuideSheet(
            provider = provider,
            onDismiss = { showGuideSheet = false },
            onMessage = { msg -> Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() }
        )
    }
}

@Composable
private fun RememberLoginNoticeBanner() {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(16.dp)
            )
            Text(
                text = "Đăng nhập 1 lần — phiên & Refresh Token được mã hóa bảo mật bằng Android Keystore và tự động gia hạn, các lần sau không cần đăng nhập lại.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}
