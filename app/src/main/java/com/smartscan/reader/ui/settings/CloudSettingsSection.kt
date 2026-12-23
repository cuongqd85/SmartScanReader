package com.smartscan.reader.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smartscan.reader.data.local.AppSettings
import com.smartscan.reader.domain.cloud.CloudFolder
import com.smartscan.reader.domain.cloud.CloudProviderType
import com.smartscan.reader.domain.cloud.CloudUploadTask
import com.smartscan.reader.domain.scanner.PdfQualityPreset

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloudSettingsCard(
    settings: AppSettings,
    hasBuildConfigClientId: (CloudProviderType) -> Boolean,
    isCheckingCloud: CloudProviderType?,
    onTogglePromptSaveAfterScan: (Boolean) -> Unit,
    onSelectPdfQualityPreset: (PdfQualityPreset) -> Unit,
    onPickSafFolder: () -> Unit,
    onClearSafFolder: () -> Unit,
    onSaveClientId: (CloudProviderType, String) -> Unit,
    onConnectOAuth: (CloudProviderType, String) -> Unit,
    onSaveWebDavAccount: (serverUrl: String, username: String, rawPassword: String?, defaultFolder: String) -> Unit = { _, _, _, _ -> },
    onTestConnection: (CloudProviderType) -> Unit,
    onDisconnect: (CloudProviderType) -> Unit,
    onOpenFolderPicker: (CloudProviderType) -> Unit,
    onOpenGuide: (CloudProviderType) -> Unit,
    onRetryQueue: () -> Unit,
    onClearFailedQueue: () -> Unit
) {
    val pendingCount = settings.cloudUploadQueue.count {
        it.status == CloudUploadTask.STATUS_PENDING || it.status == CloudUploadTask.STATUS_UPLOADING
    }
    val failedCount = settings.cloudUploadQueue.count { it.status == CloudUploadTask.STATUS_FAILED }

    SettingsCard(
        icon = Icons.Rounded.CloudSync,
        title = "Liên kết Cloud & Nơi lưu mặc định",
        subtitle = "Lưu 2 lớp: SAF nhanh trên máy + API trực tiếp Google Drive, OneDrive, Dropbox & WebDAV (NAS / Nextcloud / Paperless-ngx)"
    ) {
        // Công tắc hỏi nơi lưu sau khi quét
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Hỏi nơi lưu sau khi quét / nhập",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Mở hộp thoại chọn tên gợi ý AI, mức nén PDF và đích lưu bổ sung sau mỗi lần Scan/Import/Share.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.promptSaveDestinationAfterScan,
                onCheckedChange = onTogglePromptSaveAfterScan
            )
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

        // Mức nén PDF mặc định
        Text(
            text = "Mức nén PDF mặc định",
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            PdfQualityPreset.entries.forEach { preset ->
                FilterChip(
                    selected = settings.pdfQualityPreset == preset,
                    onClick = { onSelectPdfQualityPreset(preset) },
                    label = { Text(preset.displayName, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = settings.pdfQualityPreset.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

        // Lớp 1: Thư mục mặc định SAF trên máy
        Text(
            text = "Thư mục lưu mặc định trên máy (SAF)",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = if (settings.safDefaultTreeUri.isNotBlank()) {
                "Đã chọn: ${settings.safDefaultFolderLabel.ifBlank { "Thư mục đã cấp quyền" }} (tự lưu 1 chạm không hỏi lại)"
            } else {
                "Chưa chọn thư mục mặc định. Chọn 1 lần để lưu thẳng file PDF ra bộ nhớ máy/thẻ nhớ."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onPickSafFolder,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (settings.safDefaultTreeUri.isBlank()) "Chọn thư mục" else "Đổi thư mục")
            }
            if (settings.safDefaultTreeUri.isNotBlank()) {
                TextButton(onClick = onClearSafFolder) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Xóa", color = MaterialTheme.colorScheme.error)
                }
            }
        }

        // Hàng đợi tải lên nền nếu có
        if (pendingCount > 0 || failedCount > 0) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                color = if (failedCount > 0) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = buildString {
                            append("Hàng đợi Cloud: ")
                            if (pendingCount > 0) append("$pendingCount đang chờ/tải")
                            if (pendingCount > 0 && failedCount > 0) append(" • ")
                            if (failedCount > 0) append("$failedCount thất bại")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (failedCount > 0) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onRetryQueue) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Thử lại tất cả", style = MaterialTheme.typography.labelSmall)
                        }
                        if (failedCount > 0) {
                            TextButton(onClick = onClearFailedQueue) {
                                Text(
                                    "Xóa lỗi",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

        // Lớp 2: Liên kết API Trực tiếp OAuth 2.0 PKCE & WebDAV
        Text(
            text = "Liên kết Cloud & Máy chủ WebDAV trực tiếp",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(6.dp))

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CloudProviderType.entries.filter { it.usesOAuth }.forEach { provider ->
                val account = settings.cloudAccountFor(provider)
                CloudProviderAccountCard(
                    provider = provider,
                    account = account,
                    hasBuildConfigId = hasBuildConfigClientId(provider),
                    isBusy = isCheckingCloud == provider,
                    onSaveClientId = { onSaveClientId(provider, it) },
                    onConnect = { onConnectOAuth(provider, it) },
                    onTest = { onTestConnection(provider) },
                    onDisconnect = { onDisconnect(provider) },
                    onPickFolder = { onOpenFolderPicker(provider) },
                    onOpenGuide = { onOpenGuide(provider) }
                )
            }

            WebDavAccountCard(
                account = settings.cloudAccountFor(CloudProviderType.WEBDAV),
                isBusy = isCheckingCloud == CloudProviderType.WEBDAV,
                onSaveAndConnect = onSaveWebDavAccount,
                onTest = { onTestConnection(CloudProviderType.WEBDAV) },
                onDisconnect = { onDisconnect(CloudProviderType.WEBDAV) },
                onPickFolder = { onOpenFolderPicker(CloudProviderType.WEBDAV) },
                onOpenGuide = { onOpenGuide(CloudProviderType.WEBDAV) }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WebDavAccountCard(
    account: com.smartscan.reader.domain.cloud.CloudAccountConfig,
    isBusy: Boolean,
    onSaveAndConnect: (serverUrl: String, username: String, rawPassword: String?, defaultFolder: String) -> Unit,
    onTest: () -> Unit,
    onDisconnect: () -> Unit,
    onPickFolder: () -> Unit,
    onOpenGuide: () -> Unit
) {
    val provider = CloudProviderType.WEBDAV
    var serverUrlDraft by remember(account.serverUrl) { mutableStateOf(account.serverUrl) }
    var usernameDraft by remember(account.username) { mutableStateOf(account.username) }
    var passwordDraft by remember(account.isConnected) { mutableStateOf("") }
    var folderDraft by remember(account.defaultFolderName) {
        mutableStateOf(account.defaultFolderName.ifBlank { provider.defaultFolderName })
    }
    var showPassword by remember { mutableStateOf(false) }
    var isEditingConnected by remember(account.isConnected) { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (account.isConnected) Icons.Rounded.CloudDone else Icons.Rounded.Storage,
                        contentDescription = null,
                        tint = if (account.isConnected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = provider.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (account.isConnected) {
                                "Đã kết nối: ${account.accountLabel.ifBlank { account.serverUrl }}"
                            } else {
                                "Chưa cấu hình • ${provider.scopeSummary}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(onClick = onOpenGuide) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                        contentDescription = "Hướng dẫn WebDAV",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (account.isConnected) {
                Text(
                    text = "Thư mục đích: ${account.displayFolderLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (account.lastError.isNotBlank()) {
                Text(
                    text = account.lastError,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!account.isConnected || isEditingConnected) {
                OutlinedTextField(
                    value = serverUrlDraft,
                    onValueChange = { serverUrlDraft = it },
                    label = {
                        Text(
                            "URL máy chủ WebDAV (https://...)",
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    placeholder = { Text("https://cloud.example.com/remote.php/dav/files/user/") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = usernameDraft,
                        onValueChange = { usernameDraft = it },
                        label = { Text("Tài khoản", style = MaterialTheme.typography.labelSmall) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = passwordDraft,
                        onValueChange = { passwordDraft = it },
                        label = {
                            Text(
                                if (account.isConnected && account.encryptedPassword.isNotBlank()) {
                                    "Mật khẩu (bỏ trống = giữ cũ)"
                                } else {
                                    "Mật khẩu / App Password"
                                },
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        singleLine = true,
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
                        modifier = Modifier.weight(1.2f)
                    )
                }
                OutlinedTextField(
                    value = folderDraft,
                    onValueChange = { folderDraft = it },
                    label = {
                        Text(
                            "Thư mục đích (nhập '/' nếu đẩy thẳng Paperless-ngx consume)",
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!account.isConnected || isEditingConnected) {
                    Button(
                        onClick = {
                            val pwOverride = if (account.isConnected && passwordDraft.isEmpty()) {
                                null
                            } else {
                                passwordDraft
                            }
                            onSaveAndConnect(
                                serverUrlDraft.trim(),
                                usernameDraft.trim(),
                                pwOverride,
                                folderDraft.trim()
                            )
                            isEditingConnected = false
                            passwordDraft = ""
                        },
                        enabled = !isBusy && serverUrlDraft.isNotBlank()
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text("Lưu & Kiểm tra kết nối", style = MaterialTheme.typography.labelMedium)
                    }
                    if (account.isConnected) {
                        TextButton(onClick = { isEditingConnected = false }) {
                            Text("Đóng sửa", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                } else {
                    OutlinedButton(onClick = onPickFolder, enabled = !isBusy) {
                        Icon(Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Thư mục đích", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(onClick = onTest, enabled = !isBusy) {
                        if (isBusy) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Kiểm tra", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = { isEditingConnected = true }) {
                        Text("Sửa cấu hình", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = onDisconnect, enabled = !isBusy) {
                        Icon(
                            Icons.Rounded.LinkOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            "Ngắt kết nối",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CloudProviderAccountCard(
    provider: CloudProviderType,
    account: com.smartscan.reader.domain.cloud.CloudAccountConfig,
    hasBuildConfigId: Boolean,
    isBusy: Boolean,
    onSaveClientId: (String) -> Unit,
    onConnect: (String) -> Unit,
    onTest: () -> Unit,
    onDisconnect: () -> Unit,
    onPickFolder: () -> Unit,
    onOpenGuide: () -> Unit
) {
    var clientIdDraft by remember(provider, account.clientId) { mutableStateOf(account.clientId) }
    var showClientIdEditor by remember(provider) { mutableStateOf(false) }

    LaunchedEffect(account.clientId) {
        if (account.clientId != clientIdDraft) {
            clientIdDraft = account.clientId
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (account.isConnected) Icons.Rounded.CloudDone else Icons.Rounded.CloudQueue,
                        contentDescription = null,
                        tint = if (account.isConnected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = provider.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (account.isConnected) {
                                "Đã kết nối: ${account.accountLabel.ifBlank { provider.displayName }}"
                            } else {
                                "Chưa liên kết • ${provider.scopeSummary}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(onClick = onOpenGuide) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                        contentDescription = "Hướng dẫn OAuth ${provider.displayName}",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (account.isConnected) {
                Text(
                    text = "Thư mục đích: ${account.displayFolderLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (account.lastError.isNotBlank()) {
                Text(
                    text = account.lastError,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!account.isConnected || showClientIdEditor) {
                OutlinedTextField(
                    value = clientIdDraft,
                    onValueChange = { clientIdDraft = it },
                    label = {
                        Text(
                            if (hasBuildConfigId) {
                                "OAuth Client ID (tùy chọn — đã có mặc định lúc build)"
                            } else {
                                "OAuth Client ID (BYOK)"
                            },
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (account.isConnected) {
                    Text(
                        text = "Client ID mới sẽ được dùng cho lần làm mới token / kết nối lại tiếp theo.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!account.isConnected) {
                    Button(
                        onClick = { onConnect(clientIdDraft.trim()) },
                        enabled = !isBusy && (clientIdDraft.isNotBlank() || hasBuildConfigId)
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text("Kết nối", style = MaterialTheme.typography.labelMedium)
                    }
                    if (clientIdDraft.trim() != account.clientId.trim()) {
                        OutlinedButton(onClick = { onSaveClientId(clientIdDraft.trim()) }) {
                            Text("Lưu Client ID", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                } else {
                    OutlinedButton(onClick = onPickFolder, enabled = !isBusy) {
                        Icon(Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Thư mục đích", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(onClick = onTest, enabled = !isBusy) {
                        if (isBusy) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Kiểm tra", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = { showClientIdEditor = !showClientIdEditor }) {
                        Text(
                            if (showClientIdEditor) "Ẩn Client ID" else "Sửa Client ID",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    if (showClientIdEditor && clientIdDraft.trim() != account.clientId.trim()) {
                        OutlinedButton(
                            onClick = { onSaveClientId(clientIdDraft.trim()) },
                            enabled = !isBusy
                        ) {
                            Text("Lưu Client ID", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    TextButton(onClick = onDisconnect, enabled = !isBusy) {
                        Icon(
                            Icons.Rounded.LinkOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            "Ngắt kết nối",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CloudFolderPickerDialog(
    provider: CloudProviderType,
    folders: List<CloudFolder>,
    currentFolderId: String,
    isLoading: Boolean,
    errorMessage: String?,
    onSelectFolder: (CloudFolder) -> Unit,
    onCreateFolder: (String) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    var newFolderName by remember { mutableStateOf(provider.defaultFolderName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                Text("Chọn thư mục ${provider.shortLabel}", style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it },
                        label = { Text("Tạo mới / chọn nhanh") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            if (newFolderName.isNotBlank()) onCreateFolder(newFolderName.trim())
                        },
                        enabled = !isLoading && newFolderName.isNotBlank()
                    ) {
                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = "Tạo thư mục")
                    }
                }

                when {
                    isLoading -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Đang tải danh sách thư mục...")
                        }
                    }

                    !errorMessage.isNullOrBlank() -> {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    folders.isEmpty() -> {
                        Text(
                            text = "Chưa có thư mục nào. Bấm biểu tượng tạo thư mục để tạo \"${provider.defaultFolderName}\".",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(folders, key = { it.id.ifBlank { it.path } }) { folder ->
                                val selected = currentFolderId.isNotBlank() &&
                                    (folder.id == currentFolderId || folder.path == currentFolderId)
                                Surface(
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    onClick = { onSelectFolder(folder) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Folder,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = folder.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (selected) {
                                            Icon(
                                                imageVector = Icons.Rounded.CheckCircle,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onRefresh, enabled = !isLoading) {
                Text("Tải lại")
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Đóng")
            }
        }
    )
}
