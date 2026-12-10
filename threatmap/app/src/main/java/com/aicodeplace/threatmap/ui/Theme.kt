package com.aicodeplace.threatmap.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Palette {
    val Background = Color(0xFF05080F)
    val Land = Color(0xFF0F1A2C)
    val Border = Color(0xFF24395C)
    val Grid = Color(0x1F3C5A8C)
    val Panel = Color(0xE00C121E)
    val Line = Color(0xFF1D2A40)
    val Text = Color(0xFFD7E2F2)
    val Dim = Color(0xFF7D8CA5)
    val Ok = Color(0xFF22CC66)
    val Warn = Color(0xFFFFB020)
    val Bad = Color(0xFFE5484D)
    val Fresh = Color(0xFFFFD34D)

    private val categories = mapOf(
        "bruteforce" to Color(0xFFFF4D6D),
        "scan" to Color(0xFF4DABFF),
        "web" to Color(0xFFFFA94D),
        "botnet" to Color(0xFFC77DFF),
        "malware" to Color(0xFFFF6B3D),
        "phishing" to Color(0xFFFFD34D),
        "spam" to Color(0xFF69DB7C),
        "voip" to Color(0xFF3BC9DB),
        "compromised" to Color(0xFFF783AC),
        "reputation" to Color(0xFFADB5BD),
    )

    fun category(id: String): Color = categories[id] ?: Color.White
}

@Composable
fun ThreatMapTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF4DABFF),
            secondary = Color(0xFFFF4D6D),
            background = Palette.Background,
            surface = Color(0xFF0B111D),
            surfaceVariant = Color(0xFF131C2E),
            surfaceContainer = Color(0xFF0B111D),
            onSurface = Palette.Text,
            onBackground = Palette.Text,
            onSurfaceVariant = Palette.Dim,
            outline = Palette.Line,
        ),
        content = content,
    )
}
