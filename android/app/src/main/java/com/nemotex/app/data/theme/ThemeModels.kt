package com.nemotex.app.data.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

enum class AnimationIntensity {
    OFF,
    LOW,
    MEDIUM,
}

enum class ThemeCategory {
    ALL,
    FEATURED,
    FANTASY,
    CYBERPUNK,
    FUTURISTIC,
    PEACEFUL,
    DARK,
    MINIMALIST,
}

enum class ShapeFamily {
    SOFT,
    STANDARD,
    SHARP,
}

data class ThemeTokens(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val background: Color,
    val onBackground: Color,
    val surface: Color,
    val onSurface: Color,
    val surfaceVariant: Color,
    val onSurfaceVariant: Color,
    val outline: Color,
    val outlineVariant: Color,
    val error: Color,
    val onError: Color,
    val shapeFamily: ShapeFamily = ShapeFamily.STANDARD,
) {
    fun toColorScheme(dark: Boolean): ColorScheme {
        return if (dark) {
            darkColorScheme(
                primary = primary,
                onPrimary = onPrimary,
                primaryContainer = primaryContainer,
                onPrimaryContainer = onPrimaryContainer,
                secondary = secondary,
                onSecondary = onSecondary,
                secondaryContainer = secondaryContainer,
                onSecondaryContainer = onSecondaryContainer,
                tertiary = tertiary,
                onTertiary = onTertiary,
                tertiaryContainer = tertiaryContainer,
                onTertiaryContainer = onTertiaryContainer,
                background = background,
                onBackground = onBackground,
                surface = surface,
                onSurface = onSurface,
                surfaceVariant = surfaceVariant,
                onSurfaceVariant = onSurfaceVariant,
                outline = outline,
                outlineVariant = outlineVariant,
                error = error,
                onError = onError,
            )
        } else {
            lightColorScheme(
                primary = primary,
                onPrimary = onPrimary,
                primaryContainer = primaryContainer,
                onPrimaryContainer = onPrimaryContainer,
                secondary = secondary,
                onSecondary = onSecondary,
                secondaryContainer = secondaryContainer,
                onSecondaryContainer = onSecondaryContainer,
                tertiary = tertiary,
                onTertiary = onTertiary,
                tertiaryContainer = tertiaryContainer,
                onTertiaryContainer = onTertiaryContainer,
                background = background,
                onBackground = onBackground,
                surface = surface,
                onSurface = onSurface,
                surfaceVariant = surfaceVariant,
                onSurfaceVariant = onSurfaceVariant,
                outline = outline,
                outlineVariant = outlineVariant,
                error = error,
                onError = onError,
            )
        }
    }

    fun listColors(): List<Color> = listOf(
        primary,
        secondary,
        tertiary,
        primaryContainer,
        secondaryContainer,
        tertiaryContainer,
        surface,
        surfaceVariant,
        background,
    )

    fun toShapes(): Shapes {
        val radius = when (shapeFamily) {
            ShapeFamily.SOFT -> 24.dp
            ShapeFamily.STANDARD -> 16.dp
            ShapeFamily.SHARP -> 8.dp
        }
        return Shapes(
            extraSmall = RoundedCornerShape(radius / 2),
            small = RoundedCornerShape(radius / 2),
            medium = RoundedCornerShape(radius),
            large = RoundedCornerShape(radius * 1.25f),
            extraLarge = RoundedCornerShape(radius * 1.5f),
        )
    }
}

data class ThemeDefinition(
    val id: String,
    val name: String,
    val category: ThemeCategory,
    val featured: Boolean = false,
    val lightTokens: ThemeTokens,
    val darkTokens: ThemeTokens,
    val defaultAnimationIntensity: AnimationIntensity = AnimationIntensity.MEDIUM,
)

@Serializable
data class WallpaperAsset(
    val id: String,
    val fileName: String,
    val format: String,
    val width: Int,
    val height: Int,
)

@Serializable
data class CustomThemePreset(
    val id: String,
    val name: String,
    val baseThemeId: String,
    val mode: ThemeMode,
    val animationIntensity: AnimationIntensity,
    val wallpaperId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class ThemePreferences(
    val selectedThemeId: String = DEFAULT_THEME_ID,
    val selectedPresetId: String? = null,
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val animationIntensity: AnimationIntensity = AnimationIntensity.MEDIUM,
    val reducedMotionOverride: Boolean? = null,
    val wallpaperId: String? = null,
    val version: Int = 1,
)

@Serializable
data class ThemeExportManifest(
    val formatVersion: Int = 1,
    val exportedAt: Long = 0L,
    val appVersion: String? = null,
    val preset: ThemeExportPreset,
    val wallpaper: ThemeExportWallpaper? = null,
)

@Serializable
data class ThemeExportPreset(
    val name: String,
    val baseThemeId: String,
    val mode: ThemeMode,
    val animationIntensity: AnimationIntensity,
)

@Serializable
data class ThemeExportWallpaper(
    val fileName: String,
    val format: String,
    val width: Int,
    val height: Int,
    val entryName: String = "wallpaper.webp",
)

enum class ThemeImportResolution { RENAME, OVERWRITE, SKIP }

const val DEFAULT_THEME_ID = "nemotex-default"
