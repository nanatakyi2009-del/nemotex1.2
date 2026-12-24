package com.nemotex.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val NemotexColorScheme = darkColorScheme(
    primary = NemotexCoral,
    onPrimary = NemotexNavyDeep,
    primaryContainer = NemotexNavySurface,
    onPrimaryContainer = NemotexMist,
    secondary = NemotexTurquoise,
    onSecondary = NemotexNavyDeep,
    secondaryContainer = NemotexNavySurface,
    onSecondaryContainer = NemotexMist,
    background = NemotexNavy,
    onBackground = NemotexMist,
    surface = NemotexNavySurface,
    onSurface = NemotexMist,
    surfaceVariant = NemotexNavySurface,
    onSurfaceVariant = NemotexSlate,
    outline = NemotexSlate,
    outlineVariant = NemotexSlate,
    error = NemotexError,
    onError = NemotexNavyDeep,
)

@Composable
fun NemotexTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NemotexColorScheme,
        typography = NemotexTypography,
        content = content,
    )
}
