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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import com.smartscan.reader.domain.ai.AiCapability
import com.smartscan.reader.domain.ai.AiModelInfo
import com.smartscan.reader.domain.ai.AiProviderConfig
import com.smartscan.reader.domain.ai.AiProviderType
import java.util.UUID

/**
 * ModalBottomSheet thêm / chỉnh sửa 1 AI Provider bất kỳ:
 * - Chọn loại provider (Gemini / OpenRouter / OpenAI / Anthropic / Groq / Mistral / DeepSeek / Custom OpenAI)
 * - Nút `? Hướng dẫn lấy Key` ngay trong editor
 * - Tải danh sách Model động (`GET /models`) có ô tìm kiếm + lọc Vision / Text / Audio
 * - Cho phép gõ tự do bất kỳ Model ID nào (không khóa cứng)
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiProviderEditorSheet(
    initialConfig: AiProviderConfig?,
    initialPlainApiKey: String,
    loadedModels: List<AiModelInfo>,
    isLoadingModels: Boolean,
    modelsError: String?,
    checkStatus: KeyCheckStatus,
    onLoadModels: (AiProviderConfig, String) -> Unit,
    onTestConnection: (AiProviderConfig, String) -> Unit,
    onOpenKeyGuide: (AiProviderType) -> Unit,
    onProviderTypeChanged: () -> Unit = {},
    onSave: (AiProviderConfig, String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isEditing = initialConfig != null

    var type by remember(initialConfig) { mutableStateOf(initialConfig?.type ?: AiProviderType.GEMINI) }
    var displayName by remember(initialConfig) { mutableStateOf(initialConfig?.displayName ?: AiProviderType.GEMINI.displayName) }
    var baseUrl by remember(initialConfig) { mutableStateOf(initialConfig?.baseUrl ?: AiProviderType.GEMINI.defaultBaseUrl) }
    var apiKey by remember(initialConfig, initialPlainApiKey) { mutableStateOf(initialPlainApiKey) }
    var modelId by remember(initialConfig) { mutableStateOf(initialConfig?.selectedModel ?: AiProviderType.GEMINI.suggestedDefaultModel) }
    var audioModelId by remember(initialConfig) { mutableStateOf(initialConfig?.audioModel ?: AiProviderType.GEMINI.suggestedAudioModel) }
    var enabled by remember(initialConfig) { mutableStateOf(initialConfig?.enabled ?: true) }
    var headersDraft by remember(initialConfig) {
        mutableStateOf(
            initialConfig?.customHeaders?.entries?.joinToString("\n") { "${it.key}: ${it.value}" }.orEmpty()
        )
    }
    var showApiKey by remember { mutableStateOf(false) }
    var showAdvancedHeaders by remember { mutableStateOf(initialConfig?.customHeaders?.isNotEmpty() == true) }
    var modelSearch by remember { mutableStateOf("") }
    var capabilityFilter by remember { mutableStateOf<AiCapability?>(null) }

    val providerId = remember(initialConfig) { initialConfig?.id ?: UUID.randomUUID().toString() }

    fun buildCandidateConfig(): AiProviderConfig {
        val parsedHeaders = headersDraft.lines()
            .mapNotNull { line ->
                val idx = line.indexOf(':')
                if (idx <= 0) null else {
                    val k = line.substring(0, idx).trim()
                    val v = line.substring(idx + 1).trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) k to v else null
                }
            }
            .toMap()
        return AiProviderConfig(
            id = providerId,
            type = type,
            displayName = displayName.trim().ifEmpty { type.displayName },
            baseUrl = baseUrl.trim().ifEmpty { type.defaultBaseUrl }.trimEnd('/'),
            encryptedApiKey = initialConfig?.encryptedApiKey.orEmpty(),
            selectedModel = modelId.trim().removePrefix("models/").trim(),
            audioModel = audioModelId.trim().removePrefix("models/").trim(),
            enabled = enabled,
            priority = initialConfig?.priority ?: 0,
            customHeaders = parsedHeaders
        )
    }

    val filteredModels = remember(loadedModels, modelSearch, capabilityFilter) {
        loadedModels.filter { it.matchesFilter(modelSearch, capabilityFilter) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isEditing) "Chỉnh sửa AI Provider" else "Thêm AI Provider",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = { onOpenKeyGuide(type) }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Hướng dẫn lấy Key")
                }
            }

            if (!isEditing) {
                Text(
                    text = "Chọn nhà cung cấp",
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AiProviderType.entries.forEach { candidateType ->
                        FilterChip(
                            selected = type == candidateType,
                            onClick = {
                                if (candidateType != type) {
                                    type = candidateType
                                    displayName = candidateType.displayName
                                    baseUrl = candidateType.defaultBaseUrl
                                    modelId = candidateType.suggestedDefaultModel
                                    audioModelId = candidateType.suggestedAudioModel
                                    onProviderTypeChanged()
                                }
                            },
                            label = {
                                Text(
                                    text = candidateType.shortLabel,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text("Tên hiển thị") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = { Text("Base URL") },
                placeholder = { Text(type.defaultBaseUrl) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = {
                    Text(if (type.requiresApiKey) "API Key" else "API Key (tùy chọn)")
                },
                placeholder = { Text(type.keyPlaceholder) },
                singleLine = true,
                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showApiKey = !showApiKey }) {
                        Icon(
                            imageVector = if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (showApiKey) "Ẩn API Key" else "Hiện API Key"
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = modelId,
                onValueChange = { modelId = it },
                label = { Text("Model ID chính (gõ tự do bất kỳ model nào)") },
                placeholder = {
                    Text(type.suggestedDefaultModel.ifEmpty { "Ví dụ: llama3.2-vision, gpt-4o-mini..." })
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (type.supportsAudio) {
                OutlinedTextField(
                    value = audioModelId,
                    onValueChange = { audioModelId = it },
                    label = { Text("Audio / TTS Model ID (tùy chọn)") },
                    placeholder = { Text(type.suggestedAudioModel.ifEmpty { "tts-1" }) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onLoadModels(buildCandidateConfig(), apiKey) },
                    enabled = !isLoadingModels && (!type.requiresApiKey || apiKey.isNotBlank()),
                    modifier = Modifier.weight(1f)
                ) {
                    if (isLoadingModels) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Đang tải...", maxLines = 1)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Tải danh sách Model", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                OutlinedButton(
                    onClick = { onTestConnection(buildCandidateConfig(), apiKey) },
                    enabled = checkStatus !is KeyCheckStatus.Checking && (!type.requiresApiKey || apiKey.isNotBlank()),
                    modifier = Modifier.weight(1f)
                ) {
                    if (checkStatus is KeyCheckStatus.Checking) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Đang thử...", maxLines = 1)
                    } else {
                        Text("Kiểm tra Key", maxLines = 1)
                    }
                }
            }

            modelsError?.let { err ->
                InlineStatusBanner(isError = true, message = err)
            }

            when (checkStatus) {
                is KeyCheckStatus.Success -> {
                    InlineStatusBanner(isError = false, message = checkStatus.message)
                    checkStatus.resolvedModel?.takeIf { it.isNotBlank() && it != modelId }?.let { suggested ->
                        TextButton(onClick = { modelId = suggested }) {
                            Text("Áp dụng model gợi ý: $suggested")
                        }
                    }
                }
                is KeyCheckStatus.Error -> InlineStatusBanner(isError = true, message = checkStatus.message)
                else -> Unit
            }

            if (loadedModels.isNotEmpty()) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text(
                    text = "Danh sách Model từ ${type.shortLabel} (${filteredModels.size}/${loadedModels.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                OutlinedTextField(
                    value = modelSearch,
                    onValueChange = { modelSearch = it },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    placeholder = { Text("Tìm model (ví dụ: flash, gpt-4o, :free...)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = capabilityFilter == null,
                        onClick = { capabilityFilter = null },
                        label = { Text("Tất cả", style = MaterialTheme.typography.labelSmall) }
                    )
                    AiCapability.entries.forEach { cap ->
                        FilterChip(
                            selected = capabilityFilter == cap,
                            onClick = {
                                capabilityFilter = if (capabilityFilter == cap) null else cap
                            },
                            label = { Text(cap.displayName, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    filteredModels.take(60).forEach { model ->
                        val isAudioOnly = model.capabilities == setOf(AiCapability.AUDIO)
                        val selected = if (isAudioOnly) {
                            audioModelId.trim() == model.id
                        } else {
                            modelId.trim() == model.id
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            onClick = {
                                if (isAudioOnly) {
                                    audioModelId = model.id
                                } else {
                                    modelId = model.id
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text(
                                    text = model.id,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    model.capabilities.forEach { cap ->
                                        Text(
                                            text = cap.displayName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    if (model.displayName != model.id) {
                                        Text(
                                            text = "• ${model.displayName}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (filteredModels.isEmpty()) {
                        Text(
                            text = "Không có model khớp bộ lọc — bạn vẫn có thể gõ trực tiếp Model ID ở ô phía trên.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Bật sử dụng provider này", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }

            TextButton(onClick = { showAdvancedHeaders = !showAdvancedHeaders }) {
                Text(if (showAdvancedHeaders) "Ẩn Custom Headers" else "Thêm Custom Headers (tùy chọn)")
            }
            if (showAdvancedHeaders) {
                OutlinedTextField(
                    value = headersDraft,
                    onValueChange = { headersDraft = it },
                    label = { Text("Custom Headers (mỗi dòng dạng Key: Value)") },
                    placeholder = { Text("X-Custom-Auth: my-token") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            val missingRequiredKey = type.requiresApiKey && apiKey.isBlank()
            if (missingRequiredKey) {
                Text(
                    text = "Vui lòng nhập API Key bắt buộc cho ${type.displayName} trước khi lưu.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Hủy")
                }
                Button(
                    onClick = {
                        onSave(buildCandidateConfig(), apiKey.trim())
                    },
                    enabled = !missingRequiredKey,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Lưu Provider")
                }
            }
        }
    }
}

@Composable
private fun InlineStatusBanner(isError: Boolean, message: String) {
    Surface(
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}
