package com.smartscan.reader.ui.share

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.domain.scanner.ImageQualityLevel
import com.smartscan.reader.domain.share.IncomingSharePayload
import com.smartscan.reader.domain.share.SharedImageItem
import com.smartscan.reader.ui.common.FormatUtils

private enum class ShareTargetMode(val label: String) {
    NEW_DOCUMENT("Tạo tài liệu mới"),
    APPEND_EXISTING("Thêm vào tài liệu có sẵn")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun IncomingShareSheet(
    payload: IncomingSharePayload,
    existingDocuments: List<DocumentEntity>,
    defaultAutoEnhance: Boolean,
    isBusy: Boolean,
    onRotateItem: (SharedImageItem) -> Unit,
    onMoveItem: (fromIndex: Int, toIndex: Int) -> Unit,
    onRemoveItem: (String) -> Unit,
    onConfirmImagesNew: (title: String, autoEnhance: Boolean) -> Unit,
    onConfirmImagesAppend: (documentId: String, autoEnhance: Boolean) -> Unit,
    onConfirmPdf: (title: String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current

    ModalBottomSheet(
        onDismissRequest = { if (!isBusy) onDismiss() },
        sheetState = sheetState
    ) {
        when (payload) {
            is IncomingSharePayload.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Không thể nhận nội dung chia sẻ",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = payload.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                        Text("Đóng")
                    }
                }
            }

            is IncomingSharePayload.Pdf -> {
                var titleDraft by remember(payload.sessionId) { mutableStateOf(payload.title) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PictureAsPdf,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Column {
                                Text(
                                    text = "Nhận file PDF chia sẻ",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = "Dung lượng: ${FormatUtils.formatBytes(payload.file.length())}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(onClick = onDismiss, enabled = !isBusy) {
                            Icon(Icons.Rounded.Close, contentDescription = "Đóng")
                        }
                    }

                    OutlinedTextField(
                        value = titleDraft,
                        onValueChange = { titleDraft = it },
                        label = { Text("Tên tài liệu") },
                        singleLine = true,
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Hủy")
                        }
                        Button(
                            onClick = { onConfirmPdf(titleDraft.trim().ifEmpty { payload.title }) },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (isBusy) "Đang nhập..." else "Nhập PDF")
                        }
                    }
                }
            }

            is IncomingSharePayload.Images -> {
                var titleDraft by remember(payload.sessionId) {
                    mutableStateOf(
                        if (payload.items.size == 1) payload.items.first().displayName
                        else FormatUtils.formatDateTimeTitle("Share")
                    )
                }
                var autoEnhance by remember(payload.sessionId) { mutableStateOf(defaultAutoEnhance) }
                var targetMode by remember(payload.sessionId) { mutableStateOf(ShareTargetMode.NEW_DOCUMENT) }
                var selectedDocId by remember(payload.sessionId, existingDocuments) {
                    mutableStateOf(existingDocuments.firstOrNull()?.id)
                }
                var docMenuExpanded by remember { mutableStateOf(false) }

                val blurryCount = payload.items.count { it.quality?.needsAttention == true }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 24.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Nhận ${payload.items.size} ảnh chia sẻ",
                                style = MaterialTheme.typography.titleLarge
                            )
                            val sub = buildString {
                                append("Xem trước, xoay, sắp xếp hoặc xóa bớt trước khi lưu.")
                                if (payload.skippedCount > 0) {
                                    append(" (Đã bỏ qua ${payload.skippedCount} mục không hợp lệ)")
                                }
                            }
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = onDismiss, enabled = !isBusy) {
                            Icon(Icons.Rounded.Close, contentDescription = "Đóng")
                        }
                    }

                    if (blurryCount > 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Có $blurryCount ảnh mờ/thiếu sáng hoặc độ phân giải thấp.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(payload.items, key = { _, item -> item.id }) { idx, item ->
                            val q = item.quality
                            val isWarn = q?.needsAttention == true
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(
                                    1.dp,
                                    if (isWarn) {
                                        MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                    }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(item.file)
                                            .memoryCacheKey("${item.id}_r${item.rotationDegrees}_${item.file.lastModified()}")
                                            .size(160)
                                            .build(),
                                        contentDescription = item.displayName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .width(44.dp)
                                            .height(58.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Trang ${idx + 1} • ${item.displayName}",
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (q != null) {
                                            val badgeColor = when (q.level) {
                                                ImageQualityLevel.SHARP -> MaterialTheme.colorScheme.primaryContainer
                                                ImageQualityLevel.BORDERLINE -> MaterialTheme.colorScheme.tertiaryContainer
                                                ImageQualityLevel.BLURRY -> MaterialTheme.colorScheme.errorContainer
                                            }
                                            val badgeInk = when (q.level) {
                                                ImageQualityLevel.SHARP -> MaterialTheme.colorScheme.onPrimaryContainer
                                                ImageQualityLevel.BORDERLINE -> MaterialTheme.colorScheme.onTertiaryContainer
                                                ImageQualityLevel.BLURRY -> MaterialTheme.colorScheme.onErrorContainer
                                            }
                                            Spacer(modifier = Modifier.height(3.dp))
                                            Surface(
                                                color = badgeColor,
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Text(
                                                    text = "Độ nét: ${q.score}/100 • ${q.level.label}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = badgeInk,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            if (q.issues.isNotEmpty()) {
                                                Text(
                                                    text = q.issues.joinToString(", ") { it.labelVi },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.error,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                    IconButton(
                                        onClick = { onMoveItem(idx, idx - 1) },
                                        enabled = !isBusy && idx > 0,
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(Icons.Rounded.ArrowUpward, contentDescription = "Lên", modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(
                                        onClick = { onMoveItem(idx, idx + 1) },
                                        enabled = !isBusy && idx < payload.items.lastIndex,
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(Icons.Rounded.ArrowDownward, contentDescription = "Xuống", modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(
                                        onClick = { onRotateItem(item) },
                                        enabled = !isBusy,
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Rounded.RotateRight,
                                            contentDescription = "Xoay",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { onRemoveItem(item.id) },
                                        enabled = !isBusy && payload.items.size > 1,
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = "Xóa",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Công tắc tự làm nét văn bản SHARP_TEXT
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isBusy) { autoEnhance = !autoEnhance }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoFixHigh,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text(
                                    text = "Tự làm nét văn bản (SHARP_TEXT)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "Khử bóng nhẹ, làm trắng nền & tăng nét biên chữ",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = autoEnhance,
                            onCheckedChange = { autoEnhance = it },
                            enabled = !isBusy
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    if (existingDocuments.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ShareTargetMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = targetMode == mode,
                                    onClick = { targetMode = mode },
                                    label = { Text(mode.label) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    if (targetMode == ShareTargetMode.NEW_DOCUMENT || existingDocuments.isEmpty()) {
                        OutlinedTextField(
                            value = titleDraft,
                            onValueChange = { titleDraft = it },
                            label = { Text("Tên tài liệu mới") },
                            singleLine = true,
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        val selectedDoc = existingDocuments.firstOrNull { it.id == selectedDocId }
                            ?: existingDocuments.first()
                        ExposedDropdownMenuBox(
                            expanded = docMenuExpanded,
                            onExpandedChange = { if (!isBusy) docMenuExpanded = it }
                        ) {
                            OutlinedTextField(
                                value = "${selectedDoc.title} (${selectedDoc.pageCount} trang)",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Chọn tài liệu đích") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = docMenuExpanded) },
                                modifier = Modifier
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                    .fillMaxWidth()
                            )
                            ExposedDropdownMenu(
                                expanded = docMenuExpanded,
                                onDismissRequest = { docMenuExpanded = false }
                            ) {
                                existingDocuments.forEach { doc ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "${doc.title} (${doc.pageCount} trang)",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        onClick = {
                                            selectedDocId = doc.id
                                            docMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Hủy")
                        }
                        Button(
                            onClick = {
                                if (targetMode == ShareTargetMode.APPEND_EXISTING && existingDocuments.isNotEmpty()) {
                                    val targetId = selectedDocId ?: existingDocuments.first().id
                                    onConfirmImagesAppend(targetId, autoEnhance)
                                } else {
                                    onConfirmImagesNew(
                                        titleDraft.trim().ifEmpty { FormatUtils.formatDateTimeTitle("Share") },
                                        autoEnhance
                                    )
                                }
                            },
                            enabled = !isBusy && payload.items.isNotEmpty(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                when {
                                    isBusy -> "Đang lưu..."
                                    targetMode == ShareTargetMode.APPEND_EXISTING && existingDocuments.isNotEmpty() -> "Thêm trang"
                                    else -> "Tạo tài liệu"
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
