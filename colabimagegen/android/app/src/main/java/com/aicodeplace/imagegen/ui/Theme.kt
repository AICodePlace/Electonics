package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Dark canvases so the pictures stand out; modeScheme() tints them per mode.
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

/** Each mode has its own canvas: Sex dark purple, BDSM black, Horror very dark red, God black and gold. */
private fun modeScheme(mode: String) = when (mode) {
    "bdsm" -> Dark.copy(
        primary = Color(0xFFF43F5E), onPrimary = Color(0xFF1A0006),
        primaryContainer = Color(0xFF4C0519), onPrimaryContainer = Color(0xFFFFE4E6),
        background = Color(0xFF000000), surface = Color(0xFF000000),
        surfaceVariant = Color(0xFF1A1A1A), surfaceContainer = Color(0xFF0E0E0E),
        surfaceContainerHigh = Color(0xFF141414), surfaceContainerHighest = Color(0xFF1C1C1C),
        outline = Color(0xFF3A3A3A), outlineVariant = Color(0xFF242424),
    )
    "horror" -> Dark.copy(
        primary = Color(0xFFFB923C), onPrimary = Color(0xFF2A0A00),
        primaryContainer = Color(0xFF5C1A0A), onPrimaryContainer = Color(0xFFFFEDD5),
        background = Color(0xFF140303), surface = Color(0xFF140303),
        surfaceVariant = Color(0xFF2E0B0B), onSurfaceVariant = Color(0xFFC4A5A5),
        surfaceContainer = Color(0xFF1E0606), surfaceContainerHigh = Color(0xFF260909),
        surfaceContainerHighest = Color(0xFF300C0C),
        outline = Color(0xFF5A2020), outlineVariant = Color(0xFF3A1212),
    )
    "god" -> Dark.copy(
        primary = Color(0xFFFBBF24), onPrimary = Color(0xFF2A1A00),
        primaryContainer = Color(0xFF5C4200), onPrimaryContainer = Color(0xFFFEF3C7),
        background = Color(0xFF0F0C05), surface = Color(0xFF0F0C05),
        surfaceVariant = Color(0xFF2A2210), onSurfaceVariant = Color(0xFFCFC2A0),
        surfaceContainer = Color(0xFF18130A), surfaceContainerHigh = Color(0xFF1F190C),
        surfaceContainerHighest = Color(0xFF282010),
        outline = Color(0xFF5C4A1E), outlineVariant = Color(0xFF3A2F14),
    )
    else -> Dark.copy(
        primary = Color(0xFFE879F9), onPrimary = Color(0xFF2E0638),
        primaryContainer = Color(0xFF5B1A72), onPrimaryContainer = Color(0xFFFAE8FF),
        background = Color(0xFF1A0B26), surface = Color(0xFF1A0B26),
        surfaceVariant = Color(0xFF34184A), onSurfaceVariant = Color(0xFFC3A9D6),
        surfaceContainer = Color(0xFF231035), surfaceContainerHigh = Color(0xFF2A143E),
        surfaceContainerHighest = Color(0xFF331A4A),
        outline = Color(0xFF5E3A7A), outlineVariant = Color(0xFF3D2452),
    )
}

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
fun ImageGenTheme(mode: String = "sex", content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = modeScheme(mode), typography = AppTypography) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}
