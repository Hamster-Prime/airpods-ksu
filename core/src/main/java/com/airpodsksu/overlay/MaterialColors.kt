package com.airpodsksu.overlay

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build

/**
 * Material You 动态配色（取自系统壁纸取色），让弹窗/通知与 Pixel 原生界面一致。
 * Android 14+ 使用系统公开的 M3 角色色；更早版本退回到 Material 3 基线色。
 */
class MaterialColors(context: Context) {
    val isDark: Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    val surfaceContainer: Int
    val surfaceContainerHighest: Int
    val primary: Int
    val onPrimary: Int
    val secondaryContainer: Int
    val onSecondaryContainer: Int
    val onSurface: Int
    val onSurfaceVariant: Int
    val outlineVariant: Int
    val error: Int

    init {
        val res = context.resources
        fun c(light: Int, dark: Int): Int = res.getColor(if (isDark) dark else light, null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            surfaceContainer = c(android.R.color.system_surface_container_light, android.R.color.system_surface_container_dark)
            surfaceContainerHighest = c(
                android.R.color.system_surface_container_highest_light,
                android.R.color.system_surface_container_highest_dark,
            )
            primary = c(android.R.color.system_primary_light, android.R.color.system_primary_dark)
            onPrimary = c(android.R.color.system_on_primary_light, android.R.color.system_on_primary_dark)
            secondaryContainer = c(
                android.R.color.system_secondary_container_light,
                android.R.color.system_secondary_container_dark,
            )
            onSecondaryContainer = c(
                android.R.color.system_on_secondary_container_light,
                android.R.color.system_on_secondary_container_dark,
            )
            onSurface = c(android.R.color.system_on_surface_light, android.R.color.system_on_surface_dark)
            onSurfaceVariant = c(android.R.color.system_on_surface_variant_light, android.R.color.system_on_surface_variant_dark)
            outlineVariant = c(android.R.color.system_outline_variant_light, android.R.color.system_outline_variant_dark)
            error = c(android.R.color.system_error_light, android.R.color.system_error_dark)
        } else {
            surfaceContainer = if (isDark) 0xFF211F26.toInt() else 0xFFF3EDF7.toInt()
            surfaceContainerHighest = if (isDark) 0xFF36343B.toInt() else 0xFFE6E0E9.toInt()
            primary = if (isDark) 0xFFD0BCFF.toInt() else 0xFF6750A4.toInt()
            onPrimary = if (isDark) 0xFF381E72.toInt() else Color.WHITE
            secondaryContainer = if (isDark) 0xFF4A4458.toInt() else 0xFFE8DEF8.toInt()
            onSecondaryContainer = if (isDark) 0xFFE8DEF8.toInt() else 0xFF1D192B.toInt()
            onSurface = if (isDark) 0xFFE6E0E9.toInt() else 0xFF1D1B20.toInt()
            onSurfaceVariant = if (isDark) 0xFFCAC4D0.toInt() else 0xFF49454F.toInt()
            outlineVariant = if (isDark) 0xFF49454F.toInt() else 0xFFCAC4D0.toInt()
            error = if (isDark) 0xFFF2B8B5.toInt() else 0xFFB3261E.toInt()
        }
    }

    companion object {
        /** Pixel 系统字体（Google Sans）；其他设备上自动退回默认无衬线字体。 */
        val titleTypeface: Typeface by lazy { Typeface.create("google-sans", Typeface.NORMAL) }
        val bodyTypeface: Typeface by lazy {
            Typeface.create("google-sans-text", Typeface.NORMAL).takeIf { it != Typeface.DEFAULT }
                ?: Typeface.create("sans-serif", Typeface.NORMAL)
        }
        val mediumTypeface: Typeface by lazy {
            Typeface.create(Typeface.create("google-sans-text", Typeface.NORMAL), 500, false)
        }

        fun withAlpha(color: Int, alpha: Float): Int =
            Color.argb((Color.alpha(color) * alpha).toInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }
}
