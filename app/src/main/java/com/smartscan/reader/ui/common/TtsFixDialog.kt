package com.smartscan.reader.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.smartscan.reader.domain.tts.TtsIssueType
import com.smartscan.reader.domain.tts.TtsPlaybackState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TtsFixDialog(
    ttsState: TtsPlaybackState,
    message: String,
    onSelectEngine: (String) -> Unit,
    onDismiss: () -> Unit,
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    val title = when (ttsState.issueType) {
        TtsIssueType.NO_ENGINE -> "Chưa cài bộ đọc giọng nói (TTS)"
        TtsIssueType.MISSING_ENGLISH_DATA -> "Thiếu dữ liệu giọng tiếng Anh"
        TtsIssueType.ENGINE_INIT_FAILED -> "Không khởi tạo được TTS Engine"
        else -> "Lỗi phát âm TTS"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.VolumeOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium
                )
                ttsState.activeEngineLabel?.let { engineLabel ->
                    Text(
                        text = "Engine hiện tại: $engineLabel",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (ttsState.availableEngines.isNotEmpty()) {
                    Text(
                        text = "Chọn nhanh TTS Engine:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = ttsState.preferredEnginePackage.isBlank(),
                            onClick = { onSelectEngine("") },
                            label = { Text("Tự động") }
                        )
                        ttsState.availableEngines.forEach { engine ->
                            FilterChip(
                                selected = ttsState.preferredEnginePackage == engine.packageName,
                                onClick = { onSelectEngine(engine.packageName) },
                                label = { Text(engine.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            TtsSettingsHelper.openSystemTtsSettings(context)
                                .onFailure { onNotify(it.message ?: "Không mở được Cài đặt TTS") }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Cài đặt TTS", maxLines = 1)
                    }
                    Button(
                        onClick = {
                            val targetPkg = ttsState.preferredEnginePackage
                                .ifBlank { ttsState.activeEnginePackage.orEmpty() }
                                .ifBlank { null }
                            TtsSettingsHelper.openInstallTtsData(context, targetPkg)
                                .onFailure { onNotify(it.message ?: "Không mở được tải giọng đọc") }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Tải giọng EN", maxLines = 1)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Đóng")
            }
        }
    )
}
