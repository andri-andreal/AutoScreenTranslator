package com.anscreentranslator.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val AppColors = darkColorScheme(
    primary = Color(0xFF5CE1E6),
    onPrimary = Color(0xFF00363A),
    primaryContainer = Color(0xFF0E4B50),
    onPrimaryContainer = Color(0xFFA8F3F6),
    secondary = Color(0xFF8FD3E8),
    secondaryContainer = Color(0xFF1C3A44),
    onSecondaryContainer = Color(0xFFCDEAF3),
    background = Color(0xFF0F141B),
    onBackground = Color(0xFFE6EDF5),
    surface = Color(0xFF161D27),
    onSurface = Color(0xFFE6EDF5),
    surfaceVariant = Color(0xFF1F2937),
    onSurfaceVariant = Color(0xFFA6B3C4),
    outline = Color(0xFF5B6879),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF2B0000),
)

@Composable
fun TranslatorTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AppColors, content = content)
}
