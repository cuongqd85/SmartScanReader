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
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartscan.reader.BuildConfig
import com.smartscan.reader.data.local.OcrMode
import com.smartscan.reader.data.local.SettingsDataStore
import com.smartscan.reader.domain.scanner.PageFilter
import com.smartscan.reader.domain.translate.OfflineModelState
import com.smartscan.reader.domain.tts.TtsAccent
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
        viewModel.refreshOfflineModelStatus()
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

                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Xem trước: \"Reading daily helps learners build vocabulary naturally.\"",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Serif,
                            fontSize = state.settings.readerFontSizeSp.sp,
                            lineHeight = (state.settings.readerFontSizeSp * 1.45f).sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                Text(
                    text = "Tốc độ phát âm mặc định (TTS)",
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

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Giọng đọc tiếng Anh mặc định",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TtsAccent.entries.forEach { accent ->
                        FilterChip(
                            selected = state.settings.ttsAccent == accent,
                            onClick = { viewModel.setTtsAccent(accent) },
                            label = { Text(accent.displayName) }
                        )
                    }
                }
            }

            // 2b. Chế độ màu lọc mặc định khi quét
            SettingsCard(
                icon = Icons.Rounded.AutoFixHigh,
                title = "Chế độ lọc ảnh mặc định",
                subtitle = "Áp dụng tự động cho các trang tài liệu mới quét (có thể đổi lại bất kỳ lúc nào)"
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PageFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = state.settings.defaultPageFilter == filter,
                            onClick = { viewModel.setDefaultPageFilter(filter) },
                            label = { Text(filter.displayName) }
                        )
                    }
                }
            }

            // 3. Dịch Offline Anh – Việt (ML Kit)
            SettingsCard(
                icon = Icons.Rounded.Translate,
                title = "Dịch Offline Anh – Việt (ML Kit)",
                subtitle = "Tự động dùng khi không có Gemini API Key hoặc mất kết nối mạng (~30 MB)."
            ) {
                val modelStatusLabel = when (state.offlineModelState) {
                    OfflineModelState.DOWNLOADED -> "Đã tải sẵn sàng trên máy"
                    OfflineModelState.NOT_DOWNLOADED -> "Chưa tải gói ngôn ngữ"
                    OfflineModelState.DOWNLOADING -> "Đang tải gói Anh – Việt..."
                    OfflineModelState.ERROR -> "Tải thất bại"
                    OfflineModelState.UNKNOWN -> "Đang kiểm tra..."
                }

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
                            imageVector = if (state.offlineModelState == OfflineModelState.DOWNLOADED) {
                                Icons.Rounded.CloudDone
                            } else {
                                Icons.Rounded.CloudDownload
                            },
                            contentDescription = null,
                            tint = if (state.offlineModelState == OfflineModelState.DOWNLOADED) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = modelStatusLabel,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    IconButton(
                        onClick = { viewModel.refreshOfflineModelStatus() },
                        enabled = state.offlineModelState != OfflineModelState.DOWNLOADING
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Kiểm tra lại trạng thái gói dịch"
                        )
                    }
                }

                state.offlineModelError?.let { err ->
                    Spacer(modifier = Modifier.height(8.dp))
                    StatusBanner(isError = true, message = err)
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (state.offlineModelState == OfflineModelState.DOWNLOADED) {
                    OutlinedButton(
                        onClick = { viewModel.deleteOfflineModel() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Xóa gói dịch Offline", color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    Button(
                        onClick = { viewModel.downloadOfflineModel() },
                        enabled = state.offlineModelState != OfflineModelState.DOWNLOADING,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (state.offlineModelState == OfflineModelState.DOWNLOADING) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Đang tải gói Anh – Việt...")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.CloudDownload,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Tải gói dịch Offline Anh – Việt")
                        }
                    }
                }
            }

            // 4. Bộ nhớ cục bộ & Cache dịch
            SettingsCard(
                icon = Icons.Rounded.FolderCopy,
                title = "Bộ nhớ cục bộ & Cache",
                subtitle = "Lưu trữ trực tiếp trong bộ nhớ riêng của ứng dụng"
            ) {
                InfoRow(label = "Số thư mục tài liệu", value = "${state.storageStats.documentCount}")
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                InfoRow(
                    label = "Dung lượng tài liệu",
                    value = FormatUtils.formatBytes(state.storageStats.totalBytes)
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                InfoRow(
                    label = "Bản dịch lưu trong Cache",
                    value = "${state.translationCacheCount} mục"
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                InfoRow(
                    label = "Cache xuất file PDF/CSV/TXT",
                    value = "${state.storageStats.exportCacheFileCount} file • ${FormatUtils.formatBytes(state.storageStats.exportCacheBytes)}"
                )
                if (state.translationCacheCount > 0 || state.storageStats.exportCacheFileCount > 0) {
                    Spacer(modifier = Modifier.height(10.dp))
                    if (state.translationCacheCount > 0) {
                        OutlinedButton(
                            onClick = { viewModel.clearTranslationCache() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Xóa bộ nhớ đệm bản dịch")
                        }
                    }
                    if (state.storageStats.exportCacheFileCount > 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { viewModel.clearExportCache() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Dọn cache xuất file")
                        }
                    }
                }
            }

            // 5. Dữ liệu mẫu thử nhanh
            SettingsCard(
                icon = Icons.Rounded.AutoStories,
                title = "Dữ liệu mẫu thử nhanh",
                subtitle = "Tạo tài liệu tiếng Anh mẫu (2 trang PDF sắc nét) để kiểm thử OCR, Overlay, dịch và xuất file khi không có camera."
            ) {
                OutlinedButton(
                    onClick = { viewModel.createSampleDocument() },
                    enabled = !state.isCreatingSample,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state.isCreatingSample) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Đang tạo tài liệu mẫu...")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.AutoStories,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Tạo tài liệu tiếng Anh mẫu")
                    }
                }
            }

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
