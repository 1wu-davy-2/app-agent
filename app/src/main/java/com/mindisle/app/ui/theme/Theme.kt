package com.mindisle.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 扩展色：气泡、分隔线、代码块等 */
data class ExtendedColors(
    val userBubble: Color,
    val onUserBubble: Color,
    val aiBubble: Color,
    val onAiBubble: Color,
    val codeBg: Color,
    val codeBorder: Color,
    val hairline: Color,
    val surfaceElevated: Color,
    val surfaceSunken: Color,
    val muted: Color,
    val danger: Color,
    val success: Color,
)

val LocalExtendedColors = staticCompositionLocalOf {
    ExtendedColors(
        userBubble = Color.Unspecified, onUserBubble = Color.Unspecified,
        aiBubble = Color.Unspecified, onAiBubble = Color.Unspecified,
        codeBg = Color.Unspecified, codeBorder = Color.Unspecified,
        hairline = Color.Unspecified, surfaceElevated = Color.Unspecified,
        surfaceSunken = Color.Unspecified, muted = Color.Unspecified,
        danger = Color.Unspecified, success = Color.Unspecified,
    )
}

/**
 * OriginOS 等国产 ROM 的“字体大小”可把 fontScale 拉到 1.3 以上，
 * 而本应用大量固定高度的列表项 / 气泡会因此截断。
 * sp 本身仍跟随系统，这里只设置上限，保留小字号与系统缩放能力。
 */
private const val MAX_FONT_SCALE = 1.2f

/** 统一深浅色判定，供主题与系统栏图标颜色共用 */
@Composable
fun resolveMindIsleDarkTheme(themeMode: String): Boolean {
    val systemDark = isSystemInDarkTheme()
    return when (themeMode) {
        "light" -> false
        "dark" -> true
        else -> systemDark
    }
}

private val AppTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp, lineHeight = 36.sp, letterSpacing = (-0.4).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp, lineHeight = 30.sp, letterSpacing = (-0.2).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp, lineHeight = 26.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp, lineHeight = 24.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium,
        fontSize = 15.sp, lineHeight = 21.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal,
        fontSize = 15.5.sp, lineHeight = 25.sp, letterSpacing = 0.1.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal,
        fontSize = 14.sp, lineHeight = 21.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp, lineHeight = 18.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium,
        fontSize = 13.5.sp, lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium,
        fontSize = 12.sp, lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium,
        fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.3.sp,
    ),
)

@Composable
fun MindIsleTheme(
    themeMode: String = "system",
    accent: String = "violet",
    content: @Composable () -> Unit,
) {
    val dark = resolveMindIsleDarkTheme(themeMode)
    val density = LocalDensity.current
    val safeDensity = if (density.fontScale > MAX_FONT_SCALE) {
        androidx.compose.ui.unit.Density(density.density, MAX_FONT_SCALE)
    } else {
        density
    }
    val pal = accentPalette(Accent.of(accent), dark)

    val bg = if (dark) Color(0xFF131217) else Color(0xFFFBFAFD)
    val surface = if (dark) Color(0xFF1A1920) else Color(0xFFFFFFFF)
    val surfaceHigh = if (dark) Color(0xFF232229) else Color(0xFFF4F2F8)
    val sunken = if (dark) Color(0xFF0E0D11) else Color(0xFFF6F4FA)
    val onBg = if (dark) Color(0xFFE9E7EF) else Color(0xFF1B1922)
    val muted = if (dark) Color(0xFF8E8A9C) else Color(0xFF7B7689)
    val hair = if (dark) Color(0x1FFFFFFF) else Color(0x14000000)

    val scheme = if (dark) darkColorScheme(
        primary = pal.primary,
        onPrimary = pal.onPrimary,
        primaryContainer = pal.primaryContainer,
        onPrimaryContainer = pal.onPrimaryContainer,
        secondary = pal.secondary,
        tertiary = pal.tertiary,
        background = bg,
        onBackground = onBg,
        surface = surface,
        onSurface = onBg,
        surfaceVariant = surfaceHigh,
        onSurfaceVariant = muted,
        surfaceContainer = surfaceHigh,
        surfaceContainerHigh = surfaceHigh,
        surfaceContainerLow = sunken,
        outline = Color(0xFF3A3844),
        outlineVariant = Color(0xFF2A2833),
        error = Color(0xFFFF9C9C),
        onError = Color(0xFF4A0B0B),
        errorContainer = Color(0xFF5C1A1A),
        onErrorContainer = Color(0xFFFFD9D9),
    ) else lightColorScheme(
        primary = pal.primary,
        onPrimary = pal.onPrimary,
        primaryContainer = pal.primaryContainer,
        onPrimaryContainer = pal.onPrimaryContainer,
        secondary = pal.secondary,
        tertiary = pal.tertiary,
        background = bg,
        onBackground = onBg,
        surface = surface,
        onSurface = onBg,
        surfaceVariant = surfaceHigh,
        onSurfaceVariant = muted,
        surfaceContainer = surfaceHigh,
        surfaceContainerHigh = surfaceHigh,
        surfaceContainerLow = sunken,
        outline = Color(0xFFD8D4E2),
        outlineVariant = Color(0xFFE8E5EE),
        error = Color(0xFFB3261E),
        onError = Color.White,
        errorContainer = Color(0xFFF9DEDC),
        onErrorContainer = Color(0xFF410E0B),
    )

    val ext = ExtendedColors(
        userBubble = pal.userBubble,
        onUserBubble = pal.onUserBubble,
        aiBubble = pal.aiBubble,
        onAiBubble = pal.onAiBubble,
        codeBg = if (dark) Color(0xFF0C0B10) else Color(0xFFF3F1F7),
        codeBorder = if (dark) Color(0xFF2A2833) else Color(0xFFE2DEEC),
        hairline = hair,
        surfaceElevated = surfaceHigh,
        surfaceSunken = sunken,
        muted = muted,
        danger = if (dark) Color(0xFFFF8A8A) else Color(0xFFC0392B),
        success = if (dark) Color(0xFF7FD9A8) else Color(0xFF2E7D53),
    )

    CompositionLocalProvider(
        LocalExtendedColors provides ext,
        LocalDensity provides safeDensity,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = AppTypography,
            shapes = androidx.compose.material3.Shapes(
                extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
                small = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                medium = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                large = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
            ),
            content = content
        )
    }
}

/** 便捷访问 */
object AppColors {
    val ext: ExtendedColors
        @Composable get() = LocalExtendedColors.current
}
