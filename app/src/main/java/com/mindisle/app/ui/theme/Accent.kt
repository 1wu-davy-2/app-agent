package com.mindisle.app.ui.theme

import androidx.compose.ui.graphics.Color

/** 强调色方案：每种都提供 light / dark 两套可读的强调色 */
enum class Accent(val key: String, val label: String, val emoji: String) {
    VIOLET("violet", "雾紫", "🪻"),
    TEAL("teal", "潮青", "🌊"),
    AMBER("amber", "暖砂", "🌾"),
    ROSE("rose", "暮玫", "🌹"),
    MOSS("moss", "苔绿", "🌿");

    companion object {
        fun of(key: String): Accent = entries.firstOrNull { it.key == key } ?: VIOLET
    }
}

data class AccentPalette(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val tertiary: Color,
    /** 用户气泡底色 */
    val userBubble: Color,
    val onUserBubble: Color,
    /** AI 气泡底色 */
    val aiBubble: Color,
    val onAiBubble: Color,
)

fun accentPalette(accent: Accent, dark: Boolean): AccentPalette = when (accent) {
    Accent.VIOLET -> if (!dark) AccentPalette(
        primary = Color(0xFF6A5AE0),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFE7E3FF),
        onPrimaryContainer = Color(0xFF20165E),
        secondary = Color(0xFF5B8C7B),
        tertiary = Color(0xFFB0648A),
        userBubble = Color(0xFF6A5AE0),
        onUserBubble = Color(0xFFFFFFFF),
        aiBubble = Color(0xFFF3F1FA),
        onAiBubble = Color(0xFF1D1B26),
    ) else AccentPalette(
        primary = Color(0xFFB4A9FF),
        onPrimary = Color(0xFF23185F),
        primaryContainer = Color(0xFF3A2F7A),
        onPrimaryContainer = Color(0xFFE6E1FF),
        secondary = Color(0xFF8FD3BE),
        tertiary = Color(0xFFE4A0C0),
        userBubble = Color(0xFF4B3FA8),
        onUserBubble = Color(0xFFF2EFFF),
        aiBubble = Color(0xFF23212C),
        onAiBubble = Color(0xFFE8E6F0),
    )

    Accent.TEAL -> if (!dark) AccentPalette(
        primary = Color(0xFF0F8C82),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFD3F2EE),
        onPrimaryContainer = Color(0xFF00201D),
        secondary = Color(0xFF7A6BC4),
        tertiary = Color(0xFFB4703F),
        userBubble = Color(0xFF0F8C82),
        onUserBubble = Color(0xFFFFFFFF),
        aiBubble = Color(0xFFF0F5F4),
        onAiBubble = Color(0xFF171D1C),
    ) else AccentPalette(
        primary = Color(0xFF6FD8CB),
        onPrimary = Color(0xFF003731),
        primaryContainer = Color(0xFF00504A),
        onPrimaryContainer = Color(0xFFB4F2E9),
        secondary = Color(0xFFC6BFFF),
        tertiary = Color(0xFFF0B98C),
        userBubble = Color(0xFF14615B),
        onUserBubble = Color(0xFFE6FFF9),
        aiBubble = Color(0xFF1D2624),
        onAiBubble = Color(0xFFE1E9E7),
    )

    Accent.AMBER -> if (!dark) AccentPalette(
        primary = Color(0xFF9A6A16),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFBEBC8),
        onPrimaryContainer = Color(0xFF2A1C00),
        secondary = Color(0xFF5C7B8C),
        tertiary = Color(0xFF9C5A72),
        userBubble = Color(0xFF9A6A16),
        onUserBubble = Color(0xFFFFFFFF),
        aiBubble = Color(0xFFF7F3EA),
        onAiBubble = Color(0xFF1F1B13),
    ) else AccentPalette(
        primary = Color(0xFFE8C27A),
        onPrimary = Color(0xFF3E2C00),
        primaryContainer = Color(0xFF5C4413),
        onPrimaryContainer = Color(0xFFFFE1A8),
        secondary = Color(0xFFA8C4D6),
        tertiary = Color(0xFFE6A9BC),
        userBubble = Color(0xFF6B4E12),
        onUserBubble = Color(0xFFFFF3DA),
        aiBubble = Color(0xFF262219),
        onAiBubble = Color(0xFFEAE4D8),
    )

    Accent.ROSE -> if (!dark) AccentPalette(
        primary = Color(0xFFB0426A),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFD9E4),
        onPrimaryContainer = Color(0xFF3E0019),
        secondary = Color(0xFF4F7A8A),
        tertiary = Color(0xFF7B6BC0),
        userBubble = Color(0xFFB0426A),
        onUserBubble = Color(0xFFFFFFFF),
        aiBubble = Color(0xFFF9F1F4),
        onAiBubble = Color(0xFF1F171A),
    ) else AccentPalette(
        primary = Color(0xFFF5A8C0),
        onPrimary = Color(0xFF57132F),
        primaryContainer = Color(0xFF7A2B48),
        onPrimaryContainer = Color(0xFFFFD9E4),
        secondary = Color(0xFF9CC5D6),
        tertiary = Color(0xFFC9BDFF),
        userBubble = Color(0xFF7C3050),
        onUserBubble = Color(0xFFFFEAF1),
        aiBubble = Color(0xFF251F22),
        onAiBubble = Color(0xFFEDE3E6),
    )

    Accent.MOSS -> if (!dark) AccentPalette(
        primary = Color(0xFF4C6B3C),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFDCEDCC),
        onPrimaryContainer = Color(0xFF10200A),
        secondary = Color(0xFF6B5F9E),
        tertiary = Color(0xFF9C5F3E),
        userBubble = Color(0xFF4C6B3C),
        onUserBubble = Color(0xFFFFFFFF),
        aiBubble = Color(0xFFF2F4ED),
        onAiBubble = Color(0xFF1A1C16),
    ) else AccentPalette(
        primary = Color(0xFFB6D69B),
        onPrimary = Color(0xFF1E3510),
        primaryContainer = Color(0xFF354D24),
        onPrimaryContainer = Color(0xFFD2EEBB),
        secondary = Color(0xFFC9C0FF),
        tertiary = Color(0xFFEFB893),
        userBubble = Color(0xFF3D5730),
        onUserBubble = Color(0xFFEFFFE2),
        aiBubble = Color(0xFF20241C),
        onAiBubble = Color(0xFFE5E8DE),
    )
}
