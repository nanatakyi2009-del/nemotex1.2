package com.nemotex.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import com.nemotex.app.data.theme.ResolvedTheme

@Composable
fun NemotexTheme(
    resolvedTheme: ResolvedTheme? = null,
    content: @Composable () -> Unit,
) {
    val colorScheme = resolvedTheme?.colorScheme ?: run {
        // Fallback keeps the original M0 dark palette.
        androidx.compose.material3.darkColorScheme(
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
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = NemotexTypography,
        shapes = resolvedTheme?.shapes ?: MaterialTheme.shapes,
        content = content,
    )
}
