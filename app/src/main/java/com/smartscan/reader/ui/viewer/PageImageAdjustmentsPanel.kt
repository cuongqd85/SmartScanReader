package com.smartscan.reader.ui.viewer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smartscan.reader.domain.scanner.ImageAdjustments
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun PageImageAdjustmentsPanel(
    adjustments: ImageAdjustments,
    isBlackAndWhiteMode: Boolean,
    isBusy: Boolean,
    canApplyNeutralReset: Boolean = false,
    onAdjustmentsChange: (ImageAdjustments) -> Unit,
    onReset: () -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Chỉnh sáng / tương phản / nét",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Đóng chỉnh ảnh",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            AdjustmentSliderRow(
                label = "Độ sáng",
                valueLabel = formatSignedInt(adjustments.brightness.roundToInt()),
                value = adjustments.brightness,
                valueRange = ImageAdjustments.MIN_BRIGHTNESS..ImageAdjustments.MAX_BRIGHTNESS,
                onValueChange = { onAdjustmentsChange(adjustments.copy(brightness = it)) }
            )

            AdjustmentSliderRow(
                label = "Tương phản",
                valueLabel = String.format(Locale.US, "%.2fx", adjustments.contrast),
                value = adjustments.contrast,
                valueRange = ImageAdjustments.MIN_CONTRAST..ImageAdjustments.MAX_CONTRAST,
                onValueChange = { onAdjustmentsChange(adjustments.copy(contrast = it)) }
            )

            AdjustmentSliderRow(
                label = if (isBlackAndWhiteMode) "Ngưỡng Đen-Trắng" else "Độ sắc nét",
                valueLabel = formatSignedDecimal(adjustments.sharpnessOrThreshold),
                value = adjustments.sharpnessOrThreshold,
                valueRange = ImageAdjustments.MIN_SHARPNESS_OR_THRESHOLD..ImageAdjustments.MAX_SHARPNESS_OR_THRESHOLD,
                onValueChange = { onAdjustmentsChange(adjustments.copy(sharpnessOrThreshold = it)) }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onReset,
                    enabled = !adjustments.isNeutral && !isBusy,
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Đặt lại")
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !isBusy
                    ) {
                        Text("Hủy")
                    }
                    Button(
                        onClick = onApply,
                        enabled = (!adjustments.isNeutral || canApplyNeutralReset) && !isBusy,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Áp dụng")
                    }
                }
            }
        }
    }
}

@Composable
private fun AdjustmentSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
        )
    }
}

private fun formatSignedInt(value: Int): String = when {
    value > 0 -> "+$value"
    else -> value.toString()
}

private fun formatSignedDecimal(value: Float): String {
    val rounded = (value * 100f).roundToInt() / 100f
    return when {
        rounded > 0.005f -> String.format(Locale.US, "+%.2f", rounded)
        rounded < -0.005f -> String.format(Locale.US, "%.2f", rounded)
        else -> "0.00"
    }
}
