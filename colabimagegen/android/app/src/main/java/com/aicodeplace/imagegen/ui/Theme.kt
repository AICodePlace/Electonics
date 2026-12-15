package com.aicodeplace.imagegen.ui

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Near-black canvas so the pictures stand out, violet accents.
private val Dark = darkColorScheme(
    primary = Color(0xFFA78BFA),
    onPrimary = Color(0xFF1E1B4B),
    primaryContainer = Color(0xFF3B2F7A),
    onPrimaryContainer = Color(0xFFEDE9FE),
    secondary = Color(0xFF94A3B8),
    tertiary = Color(0xFFFBBF24),
    background = Color(0xFF0B0B10),
    onBackground = Color(0xFFE8E8EF),
    surface = Color(0xFF0B0B10),
    onSurface = Color(0xFFE8E8EF),
    surfaceVariant = Color(0xFF1C1C26),
    onSurfaceVariant = Color(0xFFA1A1B5),
    surfaceContainer = Color(0xFF14141C),
    surfaceContainerHigh = Color(0xFF1A1A23),
    surfaceContainerHighest = Color(0xFF22222C),
    outline = Color(0xFF3D3D4D),
    outlineVariant = Color(0xFF282835),
    error = Color(0xFFF97066),
)

private val Light = lightColorScheme(
    primary = Color(0xFF6D28D9),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEDE9FE),
    onPrimaryContainer = Color(0xFF2E1065),
    secondary = Color(0xFF475569),
    tertiary = Color(0xFFB45309),
    background = Color(0xFFF8F7FB),
    onBackground = Color(0xFF14121C),
    surface = Color(0xFFF8F7FB),
    onSurface = Color(0xFF14121C),
    surfaceVariant = Color(0xFFE9E7F0),
    onSurfaceVariant = Color(0xFF5A5770),
    surfaceContainer = Color(0xFFF0EEF6),
    surfaceContainerHigh = Color(0xFFEAE8F1),
    surfaceContainerHighest = Color(0xFFE3E1EC),
    outline = Color(0xFFB8B5C8),
    outlineVariant = Color(0xFFD9D6E3),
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

val Ready = Color(0xFF22C55E)
val Busy = Color(0xFFF59E0B)
val Off = Color(0xFF71717A)

@Composable
fun ImageGenTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = AppTypography) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}
