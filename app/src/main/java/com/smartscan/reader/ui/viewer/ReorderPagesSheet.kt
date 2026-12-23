package com.smartscan.reader.ui.viewer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.smartscan.reader.data.local.entity.PageEntity
import java.io.File

/**
 * Thuật toán hình học thuần Kotlin hỗ trợ kéo-thả 3 cột & kiểm tra thao tác hàng loạt trên lưới trang.
 */
object PageOrganizerGridMath {
    data class GridCellBounds(
        val index: Int,
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int
    ) {
        val right: Int get() = left + width
        val bottom: Int get() = top + height

        fun contains(x: Float, y: Float): Boolean {
            return x >= left && x <= right && y >= top && y <= bottom
        }
    }

    fun findTargetCellIndex(
        cells: List<GridCellBounds>,
        pointerX: Float,
        pointerY: Float
    ): Int? {
        return cells.firstOrNull { it.contains(pointerX, pointerY) }?.index
    }

    fun <T> moveItem(items: List<T>, fromIndex: Int, toIndex: Int): List<T> {
        if (fromIndex !in items.indices || toIndex !in items.indices || fromIndex == toIndex) {
            return items
        }
        val mutable = items.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return mutable
    }

    fun canDeleteSelection(totalPages: Int, selectedCount: Int): Boolean {
        return totalPages > 1 && selectedCount in 1 until totalPages
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReorderPagesSheet(
    pages: List<PageEntity>,
    documentTitle: String = "Tài liệu",
    onConfirm: (List<String>) -> Unit,
    onBatchRotatePages: ((Set<String>) -> Unit)? = null,
    onBatchSplitPages: ((selectedIndices: List<Int>, newTitle: String, removeFromSource: Boolean) -> Unit)? = null,
    onBatchDeletePages: ((Set<String>) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val gridState = rememberLazyGridState()
    val pageIdsKey = remember(pages) { pages.map { it.id } }
    val workingPages = remember(pageIdsKey) {
        mutableStateListOf<PageEntity>().apply { addAll(pages) }
    }
    val originalIndexById = remember(pageIdsKey) {
        pages.mapIndexed { idx, page -> page.id to idx }.toMap()
    }
    val hasOrderChanges = workingPages.map { it.id } != pageIdsKey

    var isMultiSelectMode by remember { mutableStateOf(false) }
    var selectedPageIds by remember(pageIdsKey) { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var showBatchSplitDialog by remember { mutableStateOf(false) }

    // Trạng thái kéo-thả trực quan trên lưới 3 cột
    var draggingPageId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }

    val supportsBatchActions = onBatchRotatePages != null || onBatchSplitPages != null || onBatchDeletePages != null
    val canDeleteSelected = PageOrganizerGridMath.canDeleteSelection(
        totalPages = workingPages.size,
        selectedCount = selectedPageIds.size
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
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
                        text = "Sắp xếp trang",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (isMultiSelectMode) {
                            "Chạm chọn nhiều trang để Xoay 90°, Tách thành PDF mới hoặc Xóa hàng loạt."
                        } else {
                            "Nhấn giữ & kéo-thả trên lưới 3 cột để đổi thứ tự (Trang 1 làm ảnh bìa)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Đóng")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (supportsBatchActions) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = isMultiSelectMode,
                            onClick = {
                                isMultiSelectMode = !isMultiSelectMode
                                if (!isMultiSelectMode) {
                                    selectedPageIds = emptySet()
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Checklist,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    if (isMultiSelectMode) "Đã chọn (${selectedPageIds.size})" else "Chọn nhiều"
                                )
                            }
                        )
                        if (isMultiSelectMode) {
                            val allSelected = selectedPageIds.size == workingPages.size && workingPages.isNotEmpty()
                            TextButton(
                                onClick = {
                                    selectedPageIds = if (allSelected) {
                                        emptySet()
                                    } else {
                                        workingPages.map { it.id }.toSet()
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(if (allSelected) "Bỏ chọn" else "Chọn hết")
                            }
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }

                if (hasOrderChanges && !isMultiSelectMode) {
                    TextButton(
                        onClick = {
                            workingPages.clear()
                            workingPages.addAll(pages)
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Hoàn tác")
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = gridState,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 430.dp)
                    .pointerInput(isMultiSelectMode, pageIdsKey) {
                        if (isMultiSelectMode) return@pointerInput
                        detectDragGesturesAfterLongPress(
                            onDragStart = { startOffset ->
                                val hitItem = gridState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                                    info.containsOffset(startOffset)
                                }
                                if (hitItem != null && hitItem.index in workingPages.indices) {
                                    draggingPageId = workingPages[hitItem.index].id
                                    dragOffset = Offset.Zero
                                }
                            },
                            onDragEnd = {
                                draggingPageId = null
                                dragOffset = Offset.Zero
                            },
                            onDragCancel = {
                                draggingPageId = null
                                dragOffset = Offset.Zero
                            },
                            onDrag = { change, dragAmount ->
                                val activeId = draggingPageId ?: return@detectDragGesturesAfterLongPress
                                change.consume()
                                dragOffset += dragAmount

                                val currentIndex = workingPages.indexOfFirst { it.id == activeId }
                                if (currentIndex < 0) return@detectDragGesturesAfterLongPress
                                val currentInfo = gridState.layoutInfo.visibleItemsInfo
                                    .firstOrNull { it.index == currentIndex }
                                    ?: return@detectDragGesturesAfterLongPress

                                val centerX = currentInfo.offset.x + currentInfo.size.width / 2f + dragOffset.x
                                val centerY = currentInfo.offset.y + currentInfo.size.height / 2f + dragOffset.y

                                val cells = gridState.layoutInfo.visibleItemsInfo.map { info ->
                                    PageOrganizerGridMath.GridCellBounds(
                                        index = info.index,
                                        left = info.offset.x,
                                        top = info.offset.y,
                                        width = info.size.width,
                                        height = info.size.height
                                    )
                                }
                                val targetIndex = PageOrganizerGridMath.findTargetCellIndex(cells, centerX, centerY)
                                if (targetIndex != null &&
                                    targetIndex != currentIndex &&
                                    targetIndex in workingPages.indices
                                ) {
                                    val targetInfo = gridState.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.index == targetIndex }
                                    val moved = workingPages.removeAt(currentIndex)
                                    workingPages.add(targetIndex, moved)
                                    if (targetInfo != null) {
                                        dragOffset += Offset(
                                            x = (currentInfo.offset.x - targetInfo.offset.x).toFloat(),
                                            y = (currentInfo.offset.y - targetInfo.offset.y).toFloat()
                                        )
                                    }
                                }
                            }
                        )
                    }
            ) {
                itemsIndexed(
                    items = workingPages,
                    key = { _, page -> page.id }
                ) { index, page ->
                    val isDragging = draggingPageId == page.id
                    val isSelected = page.id in selectedPageIds
                    val originalIdx = originalIndexById[page.id] ?: index
                    var showJumpMenu by remember(page.id) { mutableStateOf(false) }

                    Surface(
                        color = when {
                            isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                            else -> MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        shape = RoundedCornerShape(12.dp),
                        shadowElevation = if (isDragging) 10.dp else 1.dp,
                        border = when {
                            isDragging -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                            isSelected -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                            index == 0 -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                            else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex(if (isDragging) 10f else 0f)
                            .graphicsLayer {
                                if (isDragging) {
                                    translationX = dragOffset.x
                                    translationY = dragOffset.y
                                    scaleX = 1.05f
                                    scaleY = 1.05f
                                }
                            }
                            .clickable(enabled = isMultiSelectMode) {
                                selectedPageIds = if (isSelected) {
                                    selectedPageIds - page.id
                                } else {
                                    selectedPageIds + page.id
                                }
                            }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.74f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            ) {
                                val thumbFile = File(page.imagePath)
                                val thumbKey = "${page.id}_r${page.rotationDegrees}_${thumbFile.lastModified()}"
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(thumbFile)
                                        .memoryCacheKey(thumbKey)
                                        .diskCacheKey(thumbKey)
                                        .size(220)
                                        .crossfade(false)
                                        .build(),
                                    contentDescription = "Ảnh thu nhỏ trang ${index + 1}",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )

                                Surface(
                                    color = if (index == 0) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f)
                                    },
                                    shape = RoundedCornerShape(bottomEnd = 8.dp),
                                    modifier = Modifier.align(Alignment.TopStart)
                                ) {
                                    Text(
                                        text = if (index == 0) "1 • Bìa" else "${index + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (index == 0) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.surface
                                        },
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }

                                if (isMultiSelectMode) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isSelected) {
                                                Icons.Rounded.CheckCircle
                                            } else {
                                                Icons.Rounded.RadioButtonUnchecked
                                            },
                                            contentDescription = if (isSelected) "Đã chọn trang ${index + 1}" else "Chọn trang ${index + 1}",
                                            tint = if (isSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier
                                                .padding(2.dp)
                                                .size(20.dp)
                                        )
                                    }
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.DragIndicator,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.surface,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .background(
                                                color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f),
                                                shape = RoundedCornerShape(4.dp)
                                            )
                                            .padding(2.dp)
                                            .size(14.dp)
                                    )
                                }

                                if (originalIdx != index && !isMultiSelectMode) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.92f),
                                        shape = RoundedCornerShape(topStart = 6.dp),
                                        modifier = Modifier.align(Alignment.BottomEnd)
                                    ) {
                                        Text(
                                            text = "từ #${originalIdx + 1}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }

                            if (!isMultiSelectMode) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(
                                        onClick = {
                                            if (index > 0) {
                                                val moved = workingPages.removeAt(index)
                                                workingPages.add(index - 1, moved)
                                            }
                                        },
                                        enabled = index > 0,
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                            contentDescription = "Di chuyển trang ${index + 1} lên",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }

                                    Box {
                                        IconButton(
                                            onClick = { showJumpMenu = true },
                                            modifier = Modifier.size(26.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.SwapVert,
                                                contentDescription = "Chuyển tới vị trí trang ${index + 1}",
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = showJumpMenu,
                                            onDismissRequest = { showJumpMenu = false }
                                        ) {
                                            workingPages.indices.forEach { targetIdx ->
                                                DropdownMenuItem(
                                                    text = { Text("Đưa tới vị trí ${targetIdx + 1}") },
                                                    enabled = targetIdx != index,
                                                    onClick = {
                                                        showJumpMenu = false
                                                        val moved = workingPages.removeAt(index)
                                                        workingPages.add(targetIdx, moved)
                                                    }
                                                )
                                            }
                                        }
                                    }

                                    IconButton(
                                        onClick = {
                                            if (index < workingPages.lastIndex) {
                                                val moved = workingPages.removeAt(index)
                                                workingPages.add(index + 1, moved)
                                            }
                                        },
                                        enabled = index < workingPages.lastIndex,
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                            contentDescription = "Di chuyển trang ${index + 1} xuống",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = "Trang ${index + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .padding(top = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (isMultiSelectMode) {
                if (selectedPageIds.size >= workingPages.size && workingPages.isNotEmpty()) {
                    Text(
                        text = "Lưu ý: Không thể xóa hết tất cả trang (cần giữ lại ít nhất 1 trang).",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (onBatchRotatePages != null) {
                        OutlinedButton(
                            onClick = { onBatchRotatePages(selectedPageIds) },
                            enabled = selectedPageIds.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.RotateRight,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Xoay", maxLines = 1)
                        }
                    }
                    if (onBatchSplitPages != null) {
                        OutlinedButton(
                            onClick = { showBatchSplitDialog = true },
                            enabled = selectedPageIds.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.CallSplit,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Tách PDF", maxLines = 1)
                        }
                    }
                    if (onBatchDeletePages != null) {
                        Button(
                            onClick = { showBatchDeleteConfirm = true },
                            enabled = canDeleteSelected,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Xóa (${selectedPageIds.size})", maxLines = 1)
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Hủy")
                    }
                    Button(
                        onClick = { onConfirm(workingPages.map { it.id }) },
                        enabled = hasOrderChanges,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Lưu thứ tự")
                    }
                }
            }
        }
    }

    if (showBatchDeleteConfirm && onBatchDeletePages != null && canDeleteSelected) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text("Xóa ${selectedPageIds.size} trang đã chọn?") },
            text = {
                Text("Các trang đã chọn sẽ bị gỡ khỏi tài liệu và tệp PDF sẽ được cập nhật lại ngay.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targets = selectedPageIds
                        showBatchDeleteConfirm = false
                        onBatchDeletePages(targets)
                    }
                ) {
                    Text("Xóa ${selectedPageIds.size} trang", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) {
                    Text("Hủy")
                }
            }
        )
    }

    if (showBatchSplitDialog && onBatchSplitPages != null && selectedPageIds.isNotEmpty()) {
        val selectedIndices = remember(selectedPageIds, pages) {
            pages.mapIndexedNotNull { idx, p -> if (p.id in selectedPageIds) idx else null }
        }
        val canRemoveSource = selectedIndices.size < pages.size
        var splitTitle by remember(selectedIndices) {
            mutableStateOf("$documentTitle (Tách ${selectedIndices.size} trang)")
        }
        var removeFromSource by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showBatchSplitDialog = false },
            title = { Text("Tách ${selectedIndices.size} trang thành PDF mới") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = splitTitle,
                        onValueChange = { splitTitle = it },
                        label = { Text("Tên tài liệu PDF mới") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (canRemoveSource) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { removeFromSource = !removeFromSource }
                        ) {
                            Checkbox(
                                checked = removeFromSource,
                                onCheckedChange = { removeFromSource = it }
                            )
                            Text(
                                text = "Đồng thời gỡ các trang đã tách khỏi tài liệu gốc",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBatchSplitDialog = false
                        onBatchSplitPages(
                            selectedIndices,
                            splitTitle.trim(),
                            removeFromSource && canRemoveSource
                        )
                    },
                    enabled = selectedIndices.isNotEmpty()
                ) {
                    Text("Tách PDF")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchSplitDialog = false }) {
                    Text("Hủy")
                }
            }
        )
    }
}

private fun LazyGridItemInfo.containsOffset(point: Offset): Boolean {
    val o: IntOffset = offset
    val s: IntSize = size
    return point.x >= o.x && point.x <= (o.x + s.width) &&
        point.y >= o.y && point.y <= (o.y + s.height)
}
