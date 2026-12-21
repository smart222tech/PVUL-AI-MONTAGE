package com.pvul.montage.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val PvulBg = Color(0xFF0B0B0F)
val PvulSurface = Color(0xFF16161D)
val PvulViolet = Color(0xFF8B5CF6)
val PvulBlue = Color(0xFF3B82F6)
val PvulMuted = Color(0xFF9CA3AF)
val PvulRed = Color(0xFFEF4444)

private val PvulColors = darkColorScheme(
    primary = PvulViolet,
    onPrimary = Color.White,
    secondary = PvulBlue,
    background = PvulBg,
    onBackground = Color(0xFFF5F5F7),
    surface = PvulSurface,
    onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF22222B),
    onSurfaceVariant = PvulMuted,
    error = PvulRed
)

@Composable
fun PvulTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = PvulColors, content = content)
}
