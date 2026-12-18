package com.nfcgo.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/** 可选主题色：每个用一个 seed 色生成浅色 / 深色两套配色。 */
data class ThemeColorOption(val key: String, val label: String, val seed: Color)

val THEME_COLORS = listOf(
    ThemeColorOption("default", "靛蓝", Color(0xFF4755C6)),
    ThemeColorOption("green", "翠绿", Color(0xFF2E7D4F)),
    ThemeColorOption("cyan", "青蓝", Color(0xFF0F7B8A)),
    ThemeColorOption("pink", "玫红", Color(0xFFB23A6B)),
    ThemeColorOption("amber", "琥珀", Color(0xFFB26A00)),
    ThemeColorOption("violet", "紫罗兰", Color(0xFF7B3FB5)),
)

private fun seedFor(key: String): Color =
    THEME_COLORS.firstOrNull { it.key == key }?.seed ?: THEME_COLORS.first().seed

private fun lightScheme(seed: Color): ColorScheme = lightColorScheme(
    primary = seed,
    onPrimary = Color.White,
    primaryContainer = lerp(seed, Color.White, 0.82f),
    onPrimaryContainer = lerp(seed, Color.Black, 0.62f),
    secondary = lerp(seed, Color(0xFF5B5D72), 0.55f),
    onSecondary = Color.White,
    secondaryContainer = lerp(seed, Color(0xFFE0E1F9), 0.85f),
    onSecondaryContainer = lerp(seed, Color.Black, 0.70f),
    tertiary = lerp(seed, Color(0xFF77536D), 0.40f),
    onTertiary = Color.White,
    tertiaryContainer = lerp(seed, Color(0xFFFFD7F1), 0.82f),
    onTertiaryContainer = lerp(seed, Color.Black, 0.55f),
    background = Color(0xFFFBF8FF),
    onBackground = Color(0xFF1A1B24),
    surface = Color(0xFFFBF8FF),
    onSurface = Color(0xFF1A1B24),
    surfaceVariant = Color(0xFFE3E1EE),
    onSurfaceVariant = Color(0xFF46464F),
    outline = Color(0xFF767680),
    outlineVariant = Color(0xFFC7C5D1),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private fun darkScheme(seed: Color): ColorScheme = darkColorScheme(
    primary = lerp(seed, Color.White, 0.62f),
    onPrimary = lerp(seed, Color.Black, 0.72f),
    primaryContainer = lerp(seed, Color.Black, 0.35f),
    onPrimaryContainer = lerp(seed, Color.White, 0.78f),
    secondary = lerp(seed, Color(0xFFC4C5DD), 0.70f),
    onSecondary = lerp(seed, Color.Black, 0.72f),
    secondaryContainer = lerp(seed, Color(0xFF43455A), 0.75f),
    onSecondaryContainer = lerp(seed, Color.White, 0.82f),
    tertiary = lerp(seed, Color(0xFFE6B9D9), 0.65f),
    onTertiary = lerp(seed, Color.Black, 0.65f),
    tertiaryContainer = lerp(seed, Color(0xFF5D3C51), 0.60f),
    onTertiaryContainer = lerp(seed, Color.White, 0.80f),
    background = Color(0xFF121318),
    onBackground = Color(0xFFE3E1EA),
    surface = Color(0xFF121318),
    onSurface = Color(0xFFE3E1EA),
    surfaceVariant = Color(0xFF46464F),
    onSurfaceVariant = Color(0xFFC7C5D1),
    outline = Color(0xFF90909A),
    outlineVariant = Color(0xFF46464F),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

@Composable
fun NFCGOTheme(
    themeColorKey: String = "default",
    darkMode: Int = 0,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (darkMode) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    val seed = seedFor(themeColorKey)
    MaterialTheme(
        colorScheme = if (darkTheme) darkScheme(seed) else lightScheme(seed),
        content = content,
    )
}
