package com.smartscan.reader.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartscan.reader.BuildConfig
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.ui.common.FormatUtils
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var apiKeyDraft by remember { mutableStateOf("") }
    var modelDraft by remember { mutableStateOf(SettingsDataStore.DEFAULT_GEMINI_MODEL) }
    var showApiKey by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshStorageStats()
    }

    LaunchedEffect(state.settings.geminiApiKey, state.settings.geminiModel) {
        apiKeyDraft = state.settings.geminiApiKey
        modelDraft = state.settings.geminiModel
    }

    LaunchedEffect(state.statusMessage) {
        val message = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.consumeStatusMessage()
    }

    val hasUnsavedChanges = apiKeyDraft.trim() != state.settings.geminiApiKey ||
        SettingsDataStore.sanitizeModelName(modelDraft) != state.settings.geminiModel

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            LargeTopAppBar(
                title = { Text("Cài đặt") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. OCR & Gemini API (BYOK)
            SettingsCard(
                icon = Icons.Rounded.AutoAwesome,
                title = "OCR & Gemini API (BYOK)",
                subtitle = "API Key được lưu cục bộ trên máy, không gửi đi nơi nào khác ngoài Gemini API."
            ) {
                Text(
                    text = "Chế độ OCR mặc định",
                    style = MaterialTheme.typography.titleSmall
                )
                Spacer(modifier = Modifier.height(6.dp))

                OcrMode.entries.forEach { mode ->
                    val selected = state.settings.defaultOcrMode == mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = selected,
                                onClick = { viewModel.setDefaultOcrMode(mode) },
                                role = Role.RadioButton
                            )
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = null
                        )
                        Column(modifier = Modifier.padding(start = 10.dp)) {
                            Text(
                                text = mode.displayName,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = mode.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (state.settings.defaultOcrMode == OcrMode.GEMINI_PRO && !state.settings.hasGeminiApiKey) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Bạn đang chọn AI OCR Pro nhưng chưa lưu Gemini API Key. Hãy nhập key bên dưới.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = { apiKeyDraft = it },
                    label = { Text("Gemini API Key") },
                    placeholder = { Text("AIza...") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { showApiKey = !showApiKey }) {
                                Icon(
                                    imageVector = if (showApiKey) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = if (showApiKey) "Ẩn API Key" else "Hiện API Key"
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = modelDraft,
                    onValueChange = { modelDraft = it },
                    label = { Text("Gemini Model") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SettingsDataStore.PRESET_GEMINI_MODELS.forEach { preset ->
                        FilterChip(
                            selected = SettingsDataStore.sanitizeModelName(modelDraft) == preset,
                            onClick = { modelDraft = preset },
                            label = { Text(preset, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { viewModel.saveGeminiConfig(apiKeyDraft, modelDraft) },
                        enabled = hasUnsavedChanges || apiKeyDraft.isNotBlank(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Lưu cấu hình")
                    }
                    OutlinedButton(
                        onClick = { viewModel.testGeminiConnection(apiKeyDraft, modelDraft) },
                        enabled = state.keyCheckStatus !is KeyCheckStatus.Checking && apiKeyDraft.isNotBlank(),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (state.keyCheckStatus is KeyCheckStatus.Checking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Đang thử...")
                        } else {
                            Text("Kiểm tra Key")
                        }
                    }
                }

                if (state.settings.hasGeminiApiKey) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                apiKeyDraft = ""
                                viewModel.clearGeminiApiKey()
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Xóa API Key", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                when (val status = state.keyCheckStatus) {
                    is KeyCheckStatus.Success -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        StatusBanner(
                            isError = false,
                            message = status.message
                        )
                    }
                    is KeyCheckStatus.Error -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        StatusBanner(
                            isError = true,
                            message = status.message
                        )
                    }
                    else -> Unit
                }
            }

            // 2. Reader & Tốc độ phát âm
            SettingsCard(
                icon = Icons.AutoMirrored.Rounded.MenuBook,
                title = "Hiển thị Reader & Đọc TTS",
                subtitle = "Cỡ chữ mặc định khi đọc văn bản OCR và tốc độ phát âm tiếng Anh"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Cỡ chữ Reader",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = {
                                viewModel.setReaderFontSize(state.settings.readerFontSizeSp - 1f)
                            },
                            enabled = state.settings.readerFontSizeSp > SettingsDataStore.MIN_READER_FONT_SIZE_SP
                        ) {
                            Text("A-")
                        }
                        Text(
                            text = "${state.settings.readerFontSizeSp.roundToInt()}sp",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )
                        OutlinedButton(
                            onClick = {
                                viewModel.setReaderFontSize(state.settings.readerFontSizeSp + 1f)
                            },
                            enabled = state.settings.readerFontSizeSp < SettingsDataStore.MAX_READER_FONT_SIZE_SP
                        ) {
                            Text("A+")
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                Text(
                    text = "Tốc độ phát âm mặc định (TTS - dùng ở Đợt 3)",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsDataStore.PRESET_TTS_SPEEDS.forEach { speed ->
                        FilterChip(
                            selected = kotlin.math.abs(state.settings.ttsSpeed - speed) < 0.01f,
                            onClick = { viewModel.setTtsSpeed(speed) },
                            label = { Text("${speed}x") }
                        )
                    }
                }
            }

            // 3. Bộ nhớ cục bộ
            SettingsCard(
                icon = Icons.Rounded.FolderCopy,
                title = "Bộ nhớ cục bộ",
                subtitle = "Lưu trữ trực tiếp trong bộ nhớ riêng của ứng dụng"
            ) {
                InfoRow(label = "Số thư mục tài liệu", value = "${state.storageStats.documentCount}")
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                InfoRow(
                    label = "Dung lượng đang dùng",
                    value = FormatUtils.formatBytes(state.storageStats.totalBytes)
                )
            }

            SettingsCard(
                icon = Icons.Rounded.Translate,
                title = "Dịch Offline & Phát âm TTS (Đợt 3)",
                subtitle = "Quản lý gói ngôn ngữ Anh–Việt trên máy và tích hợp nút Dịch/Nghe/Lưu từ."
            )

            SettingsCard(
                icon = Icons.Rounded.Info,
                title = "Thông tin ứng dụng",
                subtitle = "SmartScan Reader — Công cụ quét tài liệu & đọc tiếng Anh"
            ) {
                InfoRow(label = "Phiên bản", value = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun StatusBanner(
    isError: Boolean,
    message: String
) {
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val contentColor = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    Surface(
        color = containerColor,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor
            )
        }
    }
}

@Composable
private fun SettingsCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    content: (@Composable () -> Unit)? = null
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (content != null) {
                Spacer(modifier = Modifier.height(14.dp))
                content()
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
