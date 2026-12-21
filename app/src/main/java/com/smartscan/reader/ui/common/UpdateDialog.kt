package com.smartscan.reader.ui.common

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.smartscan.reader.BuildConfig
import com.smartscan.reader.domain.update.AppUpdateDownloader
import com.smartscan.reader.domain.update.AppUpdateInfo
import com.smartscan.reader.domain.update.UpdateDownloadState

@Composable
fun UpdateAvailableDialog(
    updateInfo: AppUpdateInfo,
    downloadState: UpdateDownloadState,
    onStartDownload: () -> Unit,
    onCancelDownload: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onSkipVersion: (() -> Unit)? = null,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    var canInstall by remember { mutableStateOf(AppUpdateDownloader.canRequestPackageInstalls(context)) }
    var autoLaunchedForTag by remember { mutableStateOf<String?>(null) }

    // Khi người dùng quay lại từ trang cấp quyền "Cài đặt ứng dụng không xác định"
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canInstall = AppUpdateDownloader.canRequestPackageInstalls(context)
    }

    LaunchedEffect(downloadState, canInstall) {
        if (downloadState is UpdateDownloadState.ReadyToInstall && canInstall &&
            autoLaunchedForTag != downloadState.versionTag
        ) {
            autoLaunchedForTag = downloadState.versionTag
            AppUpdateDownloader.launchApkInstaller(context, downloadState.apkFile)
                .onFailure { err ->
                    onShowMessage(err.message ?: "Không thể mở trình cài đặt APK.")
                }
        }
    }

    val isDownloading = downloadState is UpdateDownloadState.Downloading
    val primaryAbi = remember { Build.SUPPORTED_ABIS.firstOrNull().orEmpty() }

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        icon = {
            Icon(
                imageVector = Icons.Rounded.SystemUpdate,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text("Có bản cập nhật mới ${updateInfo.versionTag}")
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Phiên bản hiện tại: v${BuildConfig.VERSION_NAME} → Mới: ${updateInfo.versionTag}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = buildString {
                        append("Bản đang cài: ${BuildConfig.BUILD_TIME_LABEL}")
                        if (updateInfo.publishedAtLabel.isNotBlank()) {
                            append("\nPhát hành bản mới: ${updateInfo.publishedAtLabel} (UTC+7)")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = updateInfo.asset.name,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                        val meta = buildString {
                            if (updateInfo.asset.sizeBytes > 0L) {
                                append("Dung lượng: ${FormatUtils.formatBytes(updateInfo.asset.sizeBytes)}")
                            }
                            if (primaryAbi.isNotBlank()) {
                                if (isNotEmpty()) append(" • ")
                                append(primaryAbi)
                            }
                        }
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!updateInfo.asset.sha256Digest.isNullOrBlank()) {
                            Text(
                                text = "Có kiểm tra toàn vẹn SHA-256",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                if (updateInfo.changelog.isNotBlank()) {
                    Text(
                        text = "Điểm mới:",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = updateInfo.changelog,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                when (downloadState) {
                    is UpdateDownloadState.Downloading -> {
                        Spacer(modifier = Modifier.height(4.dp))
                        if (downloadState.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = {
                                    (downloadState.progressPercent / 100f).coerceIn(0f, 1f)
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        val progressText = if (downloadState.totalBytes > 0L) {
                            "${downloadState.progressPercent}% (${FormatUtils.formatBytes(downloadState.downloadedBytes)} / ${FormatUtils.formatBytes(downloadState.totalBytes)})"
                        } else {
                            "Đã tải ${FormatUtils.formatBytes(downloadState.downloadedBytes)}..."
                        }
                        Text(
                            text = progressText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    is UpdateDownloadState.ReadyToInstall -> {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = if (canInstall) {
                                        "Đã tải xong! Nhấn \"Cài đặt ngay\" để cập nhật đè (giữ nguyên toàn bộ tài liệu & từ vựng)."
                                    } else {
                                        "Đã tải xong! Cần cấp quyền \"Cài đặt ứng dụng không xác định\" 1 lần để Android cập nhật đè không mất dữ liệu."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }

                    is UpdateDownloadState.Error -> {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = downloadState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }

                    UpdateDownloadState.Idle -> Unit
                }
            }
        },
        confirmButton = {
            when (downloadState) {
                is UpdateDownloadState.Downloading -> {
                    Button(onClick = {}, enabled = false) {
                        Text("Đang tải ${downloadState.progressPercent}%...")
                    }
                }

                is UpdateDownloadState.ReadyToInstall -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!canInstall) {
                            OutlinedButton(
                                onClick = {
                                    AppUpdateDownloader.openUnknownAppSourcesSettings(context)
                                        .onFailure { err ->
                                            onShowMessage(err.message ?: "Không mở được cài đặt quyền.")
                                        }
                                }
                            ) {
                                Text("Cấp quyền")
                            }
                        }
                        Button(
                            onClick = {
                                canInstall = AppUpdateDownloader.canRequestPackageInstalls(context)
                                if (!canInstall) {
                                    AppUpdateDownloader.openUnknownAppSourcesSettings(context)
                                        .onFailure { err ->
                                            onShowMessage(err.message ?: "Không mở được cài đặt quyền.")
                                        }
                                } else {
                                    AppUpdateDownloader.launchApkInstaller(context, downloadState.apkFile)
                                        .onFailure { err ->
                                            onShowMessage(err.message ?: "Không mở được trình cài đặt.")
                                        }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.InstallMobile,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cài đặt ngay")
                        }
                    }
                }

                else -> {
                    Button(onClick = onStartDownload) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (downloadState is UpdateDownloadState.Error) "Thử tải lại" else "Tải & Cài đặt")
                    }
                }
            }
        },
        dismissButton = {
            if (isDownloading) {
                if (onCancelDownload != null) {
                    TextButton(onClick = onCancelDownload) {
                        Text("Hủy tải", color = MaterialTheme.colorScheme.error)
                    }
                }
            } else {
                Row {
                    if (onSkipVersion != null && downloadState !is UpdateDownloadState.ReadyToInstall) {
                        TextButton(onClick = onSkipVersion) {
                            Text("Bỏ qua bản này")
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Để sau")
                    }
                }
            }
        }
    )
}
