package com.aicodeplace.darkcoin

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Colours that Material has no slot for: good / careful / bad, each with a soft background. */
data class Signals(val ok: Color, val okSoft: Color, val warn: Color, val warnSoft: Color, val bad: Color, val badSoft: Color,
                   val hero: Brush, val dark: Boolean)

private val LightSignals = Signals(Color(0xFF047857), Color(0xFFECFDF5), Color(0xFFB45309), Color(0xFFFFFBEB), Color(0xFFB91C1C),
    Color(0xFFFEF2F2), Brush.linearGradient(listOf(Color(0xFF4F46E5), Color(0xFF312E81), Color(0xFF0B1533))), false)
private val DarkSignals = Signals(Color(0xFF34D399), Color(0xFF0C2A22), Color(0xFFFBBF24), Color(0xFF2B2110), Color(0xFFF87171),
    Color(0xFF2D1418), Brush.linearGradient(listOf(Color(0xFF4338CA), Color(0xFF1E1B4B), Color(0xFF070B17))), true)

val LocalSignals = staticCompositionLocalOf { LightSignals }

private val Light = lightColorScheme(
    primary = Color(0xFF4F46E5), onPrimary = Color.White, primaryContainer = Color(0xFFEEF2FF), onPrimaryContainer = Color(0xFF312E81),
    secondary = Color(0xFF0B1533), onSecondary = Color.White, secondaryContainer = Color(0xFFE0E7FF), onSecondaryContainer = Color(0xFF1E1B4B),
    background = Color(0xFFF4F6FA), onBackground = Color(0xFF0F172A), surface = Color(0xFFF4F6FA), onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFEEF1F6), onSurfaceVariant = Color(0xFF64748B), surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White, surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFF8FAFC),
    surfaceContainerHighest = Color(0xFFEEF1F6), outline = Color(0xFFD4DAE5), outlineVariant = Color(0xFFE3E7EF),
    error = Color(0xFFB91C1C), onError = Color.White, errorContainer = Color(0xFFFEF2F2), onErrorContainer = Color(0xFF991B1B),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF818CF8), onPrimary = Color(0xFF0B1020), primaryContainer = Color(0xFF1E2350), onPrimaryContainer = Color(0xFFE0E7FF),
    secondary = Color(0xFFC7D2FE), onSecondary = Color(0xFF0B1020), secondaryContainer = Color(0xFF1E2350), onSecondaryContainer = Color(0xFFE0E7FF),
    background = Color(0xFF0B1020), onBackground = Color(0xFFE6E9F2), surface = Color(0xFF0B1020), onSurface = Color(0xFFE6E9F2),
    surfaceVariant = Color(0xFF1A2339), onSurfaceVariant = Color(0xFF8B95AB), surfaceContainerLowest = Color(0xFF0E1528),
    surfaceContainerLow = Color(0xFF121A2E), surfaceContainer = Color(0xFF121A2E), surfaceContainerHigh = Color(0xFF16203A),
    surfaceContainerHighest = Color(0xFF1A2339), outline = Color(0xFF2A3552), outlineVariant = Color(0xFF222C44),
    error = Color(0xFFF87171), onError = Color(0xFF0B1020), errorContainer = Color(0xFF2D1418), onErrorContainer = Color(0xFFFECACA),
)

private val Type = Typography().let { t ->
    t.copy(
        headlineLarge = t.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** Big figures: tabular so columns of money line up. */
val Figures = TextStyle(fontFeatureSettings = "tnum")

@Composable
fun isDark(mode: ThemeMode) = when (mode) {
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
}

@Composable
fun DarkCoinTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = isDark(mode)
    CompositionLocalProvider(LocalSignals provides if (dark) DarkSignals else LightSignals) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, content = content)
    }
}
