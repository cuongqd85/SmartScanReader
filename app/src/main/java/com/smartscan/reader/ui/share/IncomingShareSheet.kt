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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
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
import com.smartscan.reader.domain.scanner.NormalizedQuad
import com.smartscan.reader.domain.share.IncomingSharePayload
import com.smartscan.reader.domain.share.SharedImageItem
import com.smartscan.reader.ui.common.FormatUtils
import com.smartscan.reader.ui.viewer.PerspectiveCropDialog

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
    onCropItem: (SharedImageItem, NormalizedQuad, Int) -> Unit = { _, _, _ -> },
    onMoveItem: (fromIndex: Int, toIndex: Int) -> Unit,
    onRemoveItem: (String) -> Unit,
    onRemovePdfItem: (String) -> Unit = {},
    onConfirmImagesNew: (title: String, autoEnhance: Boolean, allowAutoTitle: Boolean) -> Unit,
    onConfirmImagesAppend: (documentId: String, autoEnhance: Boolean) -> Unit,
    onConfirmPdf: (title: String, allowAutoTitle: Boolean) -> Unit,
    onConfirmBatch: (imageTitle: String, autoEnhance: Boolean) -> Unit = { _, _ -> },
    onConfirmTextLesson: (title: String, content: String) -> Unit = { _, _ -> },
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    var cropTargetItem by remember { mutableStateOf<SharedImageItem?>(null) }

    ModalBottomSheet(
        onDismissRequest = { if (!isBusy) onDismiss() },
        sheetState = sheetState
    ) {
        when (payload) {
            is IncomingSharePayload.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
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
                var titleEdited by remember(payload.sessionId) { mutableStateOf(false) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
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
                        onValueChange = {
                            titleDraft = it
                            titleEdited = true
                        },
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
                            onClick = {
                                onConfirmPdf(
                                    titleDraft.trim().ifEmpty { payload.title },
                                    !titleEdited
                                )
                            },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (isBusy) "Đang nhập..." else "Nhập PDF")
                        }
                    }
                }
            }

            is IncomingSharePayload.TextLesson -> {
                var titleDraft by remember(payload.sessionId) { mutableStateOf(payload.title) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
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
                                imageVector = Icons.Rounded.Description,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Column {
                                Text(
                                    text = if (payload.isFromFile) {
                                        "Nhận tệp văn bản (.txt / .md)"
                                    } else {
                                        "Nhận văn bản chia sẻ"
                                    },
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = "Tạo nhanh bài học trong StudyHub (${payload.content.length} ký tự) — mở Reader ngay",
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
                        label = { Text("Tên bài học") },
                        singleLine = true,
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = payload.content.take(400) + if (payload.content.length > 400) "..." else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 6,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(12.dp)
                        )
                    }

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
                                onConfirmTextLesson(
                                    titleDraft.trim().ifEmpty { payload.title },
                                    payload.content
                                )
                            },
                            enabled = !isBusy && payload.content.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (isBusy) "Đang tạo..." else "Tạo bài học")
                        }
                    }
                }
            }

            is IncomingSharePayload.Batch -> {
                var imageTitleDraft by remember(payload.sessionId) {
                    mutableStateOf(FormatUtils.formatDateTimeTitle("Share"))
                }
                var autoEnhance by remember(payload.sessionId) { mutableStateOf(defaultAutoEnhance) }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Nhận nhiều tệp chia sẻ",
                                style = MaterialTheme.typography.titleLarge
                            )
                            val sub = buildString {
                                if (payload.pdfs.isNotEmpty()) append("${payload.pdfs.size} file PDF")
                                if (payload.pdfs.isNotEmpty() && payload.images.isNotEmpty()) append(" • ")
                                if (payload.images.isNotEmpty()) append("${payload.images.size} ảnh")
                                if (payload.skippedCount > 0) append(" (bỏ qua ${payload.skippedCount} tệp không hỗ trợ)")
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

                    if (payload.pdfs.isNotEmpty()) {
                        Text(
                            text = "Danh sách PDF (nhập tuần tự)",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        payload.pdfs.forEach { pdf ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Rounded.PictureAsPdf,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = pdf.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = FormatUtils.formatBytes(pdf.file.length()),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = { onRemovePdfItem(pdf.id) },
                                        enabled = !isBusy && (payload.pdfs.size + payload.images.size > 1),
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = "Bỏ PDF",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (payload.images.isNotEmpty()) {
                        Text(
                            text = "Ảnh gộp thành 1 tài liệu mới (${payload.images.size} trang)",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        OutlinedTextField(
                            value = imageTitleDraft,
                            onValueChange = { imageTitleDraft = it },
                            label = { Text("Tên tài liệu ảnh") },
                            singleLine = true,
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isBusy) { autoEnhance = !autoEnhance }
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Tự làm nét văn bản (SHARP_TEXT)", style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = autoEnhance, onCheckedChange = { autoEnhance = it }, enabled = !isBusy)
                        }
                        payload.images.forEachIndexed { idx, item ->
                            SharedImageRow(
                                index = idx,
                                item = item,
                                total = payload.images.size,
                                canRemove = (payload.pdfs.size + payload.images.size) > 1,
                                isBusy = isBusy,
                                onMoveItem = onMoveItem,
                                onCropItemClick = { cropTargetItem = it },
                                onRotateItem = onRotateItem,
                                onRemoveItem = onRemoveItem
                            )
                        }
                    }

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
                                onConfirmBatch(
                                    imageTitleDraft.trim().ifEmpty { FormatUtils.formatDateTimeTitle("Share") },
                                    autoEnhance
                                )
                            },
                            enabled = !isBusy && (payload.pdfs.isNotEmpty() || payload.images.isNotEmpty()),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (isBusy) "Đang nhập..." else "Nhập tất cả")
                        }
                    }
                }
            }

            is IncomingSharePayload.Images -> {
                val initialTitle = remember(payload.sessionId) {
                    if (payload.items.size == 1) payload.items.first().displayName
                    else FormatUtils.formatDateTimeTitle("Share")
                }
                var titleDraft by remember(payload.sessionId) { mutableStateOf(initialTitle) }
                var titleEdited by remember(payload.sessionId) { mutableStateOf(false) }
                var autoEnhance by remember(payload.sessionId) { mutableStateOf(defaultAutoEnhance) }
                var targetMode by remember(payload.sessionId) { mutableStateOf(ShareTargetMode.NEW_DOCUMENT) }
                // Chỉ key theo sessionId để Room update nền không reset lựa chọn của người dùng!
                var selectedDocId by remember(payload.sessionId) {
                    mutableStateOf(existingDocuments.firstOrNull()?.id)
                }
                var docMenuExpanded by remember { mutableStateOf(false) }

                val blurryCount = payload.items.count { it.quality?.needsAttention == true }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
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
                            SharedImageRow(
                                index = idx,
                                item = item,
                                total = payload.items.size,
                                canRemove = payload.items.size > 1,
                                isBusy = isBusy,
                                onMoveItem = onMoveItem,
                                onCropItemClick = { cropTargetItem = it },
                                onRotateItem = onRotateItem,
                                onRemoveItem = onRemoveItem
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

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
                            onValueChange = {
                                titleDraft = it
                                titleEdited = true
                            },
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
                                    val targetId = existingDocuments.firstOrNull { it.id == selectedDocId }?.id
                                        ?: existingDocuments.first().id
                                    onConfirmImagesAppend(targetId, autoEnhance)
                                } else {
                                    onConfirmImagesNew(
                                        titleDraft.trim().ifEmpty { FormatUtils.formatDateTimeTitle("Share") },
                                        autoEnhance,
                                        !titleEdited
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

    cropTargetItem?.let { item ->
        if (item.file.exists() && item.file.length() > 0L) {
            PerspectiveCropDialog(
                sourceFile = item.file,
                title = "Cắt 4 góc • ${item.displayName}",
                subtitle = "Nắn thẳng ảnh trước khi gộp thành PDF",
                autoDetectOnOpen = true,
                onConfirm = { quad, rotTurns ->
                    cropTargetItem = null
                    onCropItem(item, quad, rotTurns)
                },
                onDismiss = { cropTargetItem = null }
            )
        } else {
            cropTargetItem = null
        }
    }
}

@Composable
private fun SharedImageRow(
    index: Int,
    item: SharedImageItem,
    total: Int,
    canRemove: Boolean,
    isBusy: Boolean,
    onMoveItem: (fromIndex: Int, toIndex: Int) -> Unit,
    onCropItemClick: (SharedImageItem) -> Unit,
    onRotateItem: (SharedImageItem) -> Unit,
    onRemoveItem: (String) -> Unit
) {
    val context = LocalContext.current
    val q = item.quality
    val isWarn = q?.needsAttention == true
    val cacheKey = "${item.id}_r${item.rotationDegrees}_v${item.editVersion}_${item.file.lastModified()}"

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
                    .memoryCacheKey(cacheKey)
                    .diskCacheKey(cacheKey)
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
                    text = "Trang ${index + 1} • ${item.displayName}",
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
                onClick = { onMoveItem(index, index - 1) },
                enabled = !isBusy && index > 0,
                modifier = Modifier.size(30.dp)
            ) {
                Icon(Icons.Rounded.ArrowUpward, contentDescription = "Lên", modifier = Modifier.size(16.dp))
            }
            IconButton(
                onClick = { onMoveItem(index, index + 1) },
                enabled = !isBusy && index < total - 1,
                modifier = Modifier.size(30.dp)
            ) {
                Icon(Icons.Rounded.ArrowDownward, contentDescription = "Xuống", modifier = Modifier.size(16.dp))
            }
            IconButton(
                onClick = { onCropItemClick(item) },
                enabled = !isBusy,
                modifier = Modifier.size(30.dp)
            ) {
                Icon(
                    Icons.Rounded.Crop,
                    contentDescription = "Cắt góc",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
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
                enabled = !isBusy && canRemove,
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
