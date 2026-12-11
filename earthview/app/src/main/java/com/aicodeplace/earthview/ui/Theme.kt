package com.aicodeplace.earthview.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// A calm, photo-first palette: near-black canvas so pictures stand out, sky-blue accents.
private val Dark = darkColorScheme(
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF0B1D3A),
    primaryContainer = Color(0xFF1E3A8A),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFF94A3B8),
    background = Color(0xFF0A0D10),
    onBackground = Color(0xFFE7ECEF),
    surface = Color(0xFF0A0D10),
    onSurface = Color(0xFFE7ECEF),
    surfaceVariant = Color(0xFF1A2026),
    onSurfaceVariant = Color(0xFF9AA7B1),
    surfaceContainer = Color(0xFF12171B),
    surfaceContainerHigh = Color(0xFF181E23),
    surfaceContainerHighest = Color(0xFF1F262C),
    outline = Color(0xFF3A444C),
    outlineVariant = Color(0xFF262E35),
    error = Color(0xFFF97066),
)

private val Light = lightColorScheme(
    primary = Color(0xFF1D4ED8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF0B1D3A),
    secondary = Color(0xFF475569),
    background = Color(0xFFF7F9FA),
    onBackground = Color(0xFF111827),
    surface = Color(0xFFF7F9FA),
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFE6EBEE),
    onSurfaceVariant = Color(0xFF55636E),
    surfaceContainer = Color(0xFFEEF2F4),
    surfaceContainerHigh = Color(0xFFE8EDF0),
    surfaceContainerHighest = Color(0xFFE1E7EA),
    outline = Color(0xFFB4C0C8),
    outlineVariant = Color(0xFFD5DDE2),
    error = Color(0xFFB42318),
)

private val AppTypography = Typography().run {
    copy(
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

val SectionHeaderStyle = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.1.sp)

@Composable
fun EarthViewTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = AppTypography) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}
