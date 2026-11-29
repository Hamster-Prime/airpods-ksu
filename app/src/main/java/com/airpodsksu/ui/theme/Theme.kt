package com.airpodsksu.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/** Shared HyperOS / Miuix layout metrics. */
object MiuixMetrics {
    val PageHorizontal = 12.dp
    val SectionGap = 12.dp
    val CardRadius = 18.dp
    val InnerRadius = 14.dp
    val HeroRadius = 22.dp
}

/** Standard Miuix / Folme spring specs used across transitions and interactive surfaces. */
object MiuixMotion {
    fun <T> snappy() = folmeSpring<T>(damping = 0.86f, response = 0.28f)
    fun <T> smooth() = folmeSpring<T>(damping = 0.90f, response = 0.36f)
    fun <T> gentle() = folmeSpring<T>(damping = 0.94f, response = 0.42f)
    fun <T> bouncy() = folmeSpring<T>(damping = 0.78f, response = 0.32f)
}

val Colors.isLightSurface: Boolean
    get() = surface.red > 0.5f

val Colors.batteryHealthy: Color
    get() = if (isLightSurface) Color(0xFF28B463) else Color(0xFF32D74B)

val Colors.batteryWarning: Color
    get() = if (isLightSurface) Color(0xFFE59500) else Color(0xFFFFB340)

val Colors.batteryCritical: Color
    get() = if (isLightSurface) Color(0xFFE53935) else Color(0xFFFF453A)

val Colors.accentBlue: Color
    get() = if (isLightSurface) Color(0xFF0D84FF) else Color(0xFF389BFF)

val Colors.accentPurple: Color
    get() = if (isLightSurface) Color(0xFF6B5CE7) else Color(0xFF8B7CFF)

val Colors.accentTeal: Color
    get() = if (isLightSurface) Color(0xFF00A896) else Color(0xFF2DD4BF)

val Colors.warningContainer: Color
    get() = if (isLightSurface) Color(0xFFFFF3E0) else Color(0xFF332612)

val Colors.onWarningContainer: Color
    get() = if (isLightSurface) Color(0xFF8D4E00) else Color(0xFFFFCA7A)

val Colors.successContainer: Color
    get() = if (isLightSurface) Color(0xFFE8F7EE) else Color(0xFF132E1E)

val Colors.onSuccessContainer: Color
    get() = if (isLightSurface) Color(0xFF157A3F) else Color(0xFF6EE7A0)

@Composable
fun AirPodsKsuTheme(
    content: @Composable () -> Unit,
) {
    val controller = remember {
        ThemeController(colorSchemeMode = ColorSchemeMode.System)
    }
    MiuixTheme(
        controller = controller,
        content = content,
    )
}
