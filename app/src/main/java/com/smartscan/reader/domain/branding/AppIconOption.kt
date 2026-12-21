package com.smartscan.reader.domain.branding

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.DrawableRes
import com.smartscan.reader.R

enum class AppIconOption(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val subtitle: String,
    val aliasRelativeClassName: String,
    @DrawableRes val previewResId: Int
) {
    DEFAULT_MRC_STUDY(
        id = "mrc_study",
        displayName = "MrC PDF Study #03",
        shortLabel = "MrC Study",
        subtitle = "Biểu tượng mặc định — Cá nhân & Học tập",
        aliasRelativeClassName = ".LauncherDefault",
        previewResId = R.drawable.icon_preview_mrc_study
    ),
    OBSIDIAN_CRIMSON(
        id = "obsidian_crimson",
        displayName = "Obsidian Crimson",
        shortLabel = "Obsidian",
        subtitle = "Đen huyền bí, viền vàng & nhãn đỏ NHC",
        aliasRelativeClassName = ".LauncherObsidianCrimson",
        previewResId = R.drawable.icon_preview_obsidian_crimson
    ),
    PEARL_RUBY(
        id = "pearl_ruby",
        displayName = "Pearl Ruby",
        shortLabel = "Pearl",
        subtitle = "Trắng ngọc trai thanh lịch & điểm nhấn ruby",
        aliasRelativeClassName = ".LauncherPearlRuby",
        previewResId = R.drawable.icon_preview_pearl_ruby
    ),
    EMERALD_CHAMPAGNE(
        id = "emerald_champagne",
        displayName = "Emerald Champagne",
        shortLabel = "Emerald",
        subtitle = "Xanh ngọc lục bảo & khung vàng champagne",
        aliasRelativeClassName = ".LauncherEmeraldChampagne",
        previewResId = R.drawable.icon_preview_emerald_champagne
    ),
    SAPPHIRE_SCARLET(
        id = "sapphire_scarlet",
        displayName = "Sapphire Scarlet",
        shortLabel = "Sapphire",
        subtitle = "Xanh sapphire sâu & huy hiệu đỏ NHC",
        aliasRelativeClassName = ".LauncherSapphireScarlet",
        previewResId = R.drawable.icon_preview_sapphire_scarlet
    );

    fun componentName(packageName: String): String = "$packageName$aliasRelativeClassName"

    companion object {
        fun fromName(raw: String?): AppIconOption {
            if (raw.isNullOrBlank()) return DEFAULT_MRC_STUDY
            return entries.firstOrNull {
                it.name.equals(raw, ignoreCase = true) || it.id.equals(raw, ignoreCase = true)
            } ?: DEFAULT_MRC_STUDY
        }
    }
}

object AppIconManager {
    /**
     * Đổi biểu tượng ứng dụng bằng <activity-alias> an toàn:
     * luôn BẬT alias mới trước rồi mới TẮT các alias cũ (DONT_KILL_APP) để tránh mất icon trên Launcher.
     */
    fun applyIcon(context: Context, target: AppIconOption): Result<Unit> = runCatching {
        val pm = context.packageManager
        val pkg = context.packageName
        val targetComponent = ComponentName(pkg, target.componentName(pkg))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val updates = AppIconOption.entries.map { option ->
                val component = ComponentName(pkg, option.componentName(pkg))
                val state = if (option == target) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                }
                PackageManager.ComponentEnabledSetting(
                    component,
                    state,
                    PackageManager.DONT_KILL_APP
                )
            }
            pm.setComponentEnabledSettings(updates)
        } else {
            pm.setComponentEnabledSetting(
                targetComponent,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )

            AppIconOption.entries
                .filter { it != target }
                .forEach { other ->
                    val otherComponent = ComponentName(pkg, other.componentName(pkg))
                    val current = pm.getComponentEnabledSetting(otherComponent)
                    val shouldDisable = current != PackageManager.COMPONENT_ENABLED_STATE_DISABLED &&
                        !(current == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && other != AppIconOption.DEFAULT_MRC_STUDY)
                    if (shouldDisable) {
                        pm.setComponentEnabledSetting(
                            otherComponent,
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            PackageManager.DONT_KILL_APP
                        )
                    }
                }
        }
    }

    fun detectActiveIcon(context: Context): AppIconOption {
        val pm = context.packageManager
        val pkg = context.packageName
        AppIconOption.entries.forEach { option ->
            val state = pm.getComponentEnabledSetting(ComponentName(pkg, option.componentName(pkg)))
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return option
            }
        }
        return AppIconOption.DEFAULT_MRC_STUDY
    }
}
