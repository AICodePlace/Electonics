package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Calm, near-neutral dark surfaces (the same palette as the web app); each mode only tints them.
private val Dark = darkColorScheme(
    primary = Color(0xFFD68CF5),
    onPrimary = Color(0xFF26072F),
    secondary = Color(0xFFA7A2B0),
    tertiary = Color(0xFFFBBF24),
    background = Color(0xFF0F0D12),
    onBackground = Color(0xFFECEBF0),
    surface = Color(0xFF0F0D12),
    onSurface = Color(0xFFECEBF0),
    error = Color(0xFFF2766B),
)

/** Sex: violet, BDSM: rose on black, PixG: cyan, PreSex: pink, AnSex: orange, HeSex: blue, Gore: blood red, God: gold. */
private fun modeScheme(mode: String) = when (mode) {
    "bdsm" -> Dark.copy(
        primary = Color(0xFFF0546F), onPrimary = Color(0xFF1D0208),
        primaryContainer = Color(0x29F0546F), onPrimaryContainer = Color(0xFFFFE1E6),
        background = Color(0xFF0B0B0C), surface = Color(0xFF0B0B0C),
        surfaceVariant = Color(0xFF1F1F22), onSurfaceVariant = Color(0xFFA3A3AB),
        surfaceContainerLowest = Color(0xFF0B0B0C), surfaceContainerLow = Color(0xFF141416),
        surfaceContainer = Color(0xFF141416), surfaceContainerHigh = Color(0xFF19191C),
        surfaceContainerHighest = Color(0xFF212125),
        outline = Color(0xFF36363B), outlineVariant = Color(0xFF27272B),
    )
    "hentai" -> Dark.copy(
        primary = Color(0xFFC58AF9), onPrimary = Color(0xFF1D0630),
        primaryContainer = Color(0x29C58AF9), onPrimaryContainer = Color(0xFFF1E2FF),
        background = Color(0xFF0D0A10), surface = Color(0xFF0D0A10),
        surfaceVariant = Color(0xFF211B27), onSurfaceVariant = Color(0xFFABA1B5),
        surfaceContainerLowest = Color(0xFF0D0A10), surfaceContainerLow = Color(0xFF15111A),
        surfaceContainer = Color(0xFF15111A), surfaceContainerHigh = Color(0xFF1B1620),
        surfaceContainerHighest = Color(0xFF231D2A),
        outline = Color(0xFF3A3142), outlineVariant = Color(0xFF2A2330),
    )
    "pixg" -> Dark.copy(
        primary = Color(0xFF22D3EE), onPrimary = Color(0xFF00262C),
        primaryContainer = Color(0x2922D3EE), onPrimaryContainer = Color(0xFFD6F8FF),
        background = Color(0xFF100B0A), surface = Color(0xFF100B0A),
        surfaceVariant = Color(0xFF241B19), onSurfaceVariant = Color(0xFFB2A39F),
        surfaceContainerLowest = Color(0xFF100B0A), surfaceContainerLow = Color(0xFF171211),
        surfaceContainer = Color(0xFF171211), surfaceContainerHigh = Color(0xFF1D1715),
        surfaceContainerHighest = Color(0xFF261E1B),
        outline = Color(0xFF3D322E), outlineVariant = Color(0xFF2C2421),
    )
    "presex" -> Dark.copy(primary = Color(0xFFFB7FA8), onPrimary = Color(0xFF2C0414),
        primaryContainer = Color(0x29FB7FA8), onPrimaryContainer = Color(0xFFFFE1EC))
    "ansex" -> Dark.copy(primary = Color(0xFFFB923C), onPrimary = Color(0xFF2B1200),
        primaryContainer = Color(0x29FB923C), onPrimaryContainer = Color(0xFFFFE6D1))
    "hesex" -> Dark.copy(primary = Color(0xFF60A5FA), onPrimary = Color(0xFF021A36),
        primaryContainer = Color(0x2960A5FA), onPrimaryContainer = Color(0xFFDCEBFF))
    "gore" -> Dark.copy(
        primary = Color(0xFFE5484D), onPrimary = Color(0xFF2A0306),
        primaryContainer = Color(0x29E5484D), onPrimaryContainer = Color(0xFFFFDCDC),
        background = Color(0xFF100B0A), surface = Color(0xFF100B0A),
        surfaceVariant = Color(0xFF241B19), onSurfaceVariant = Color(0xFFB2A39F),
        surfaceContainerLowest = Color(0xFF100B0A), surfaceContainerLow = Color(0xFF171211),
        surfaceContainer = Color(0xFF171211), surfaceContainerHigh = Color(0xFF1D1715),
        surfaceContainerHighest = Color(0xFF261E1B),
        outline = Color(0xFF3D322E), outlineVariant = Color(0xFF2C2421),
    )
    "god" -> Dark.copy(
        primary = Color(0xFFF2C14E), onPrimary = Color(0xFF2A1D00),
        primaryContainer = Color(0x29F2C14E), onPrimaryContainer = Color(0xFFFBEFCF),
        background = Color(0xFF0E0D0A), surface = Color(0xFF0E0D0A),
        surfaceVariant = Color(0xFF221F18), onSurfaceVariant = Color(0xFFACA690),
        surfaceContainerLowest = Color(0xFF0E0D0A), surfaceContainerLow = Color(0xFF16150F),
        surfaceContainer = Color(0xFF16150F), surfaceContainerHigh = Color(0xFF1C1A13),
        surfaceContainerHighest = Color(0xFF24211A),
        outline = Color(0xFF3B372B), outlineVariant = Color(0xFF2A271E),
    )
    else -> Dark.copy(
        primary = Color(0xFFD68CF5), onPrimary = Color(0xFF26072F),
        primaryContainer = Color(0x29D68CF5), onPrimaryContainer = Color(0xFFF3DCFC),
        background = Color(0xFF0F0D12), surface = Color(0xFF0F0D12),
        surfaceVariant = Color(0xFF221E28), onSurfaceVariant = Color(0xFFA7A2B0),
        surfaceContainerLowest = Color(0xFF0F0D12), surfaceContainerLow = Color(0xFF16141A),
        surfaceContainer = Color(0xFF16141A), surfaceContainerHigh = Color(0xFF1C1921),
        surfaceContainerHighest = Color(0xFF24212A),
        outline = Color(0xFF3A3542), outlineVariant = Color(0xFF2A2630),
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

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(22.dp),
)

val Ready = Color(0xFF34C77B)
val Busy = Color(0xFFF0A33A)
val Off = Color(0xFF71717A)

@Composable
fun ImageGenTheme(mode: String = "sex", content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = modeScheme(mode), typography = AppTypography, shapes = AppShapes) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}
