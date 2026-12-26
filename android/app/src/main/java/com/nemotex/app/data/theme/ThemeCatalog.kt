package com.nemotex.app.data.theme

import androidx.compose.ui.graphics.Color

object ThemeCatalog {
    val themes: List<ThemeDefinition> = listOf(
        nemotexDefault(),
        fantasy(),
        cyberpunk(),
        futuristic(),
        peaceful(),
        dark(),
        minimalist(),
    )

    fun byId(id: String): ThemeDefinition? = themes.firstOrNull { it.id == id }

    fun default(): ThemeDefinition = themes.first { it.id == DEFAULT_THEME_ID }

    private fun baseTokens(
        primary: Color,
        secondary: Color,
        tertiary: Color,
        background: Color,
        surface: Color,
        error: Color = Color(0xFFFF5A5F),
        shapeFamily: ShapeFamily = ShapeFamily.STANDARD,
    ): Pair<ThemeTokens, ThemeTokens> {
        val light = ThemeTokens(
            primary = primary,
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = primary.copy(alpha = 0.18f),
            onPrimaryContainer = Color(0xFF101018),
            secondary = secondary,
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = secondary.copy(alpha = 0.18f),
            onSecondaryContainer = Color(0xFF101018),
            tertiary = tertiary,
            onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = tertiary.copy(alpha = 0.18f),
            onTertiaryContainer = Color(0xFF101018),
            background = Color(0xFFF7F8FC),
            onBackground = Color(0xFF101018),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF101018),
            surfaceVariant = Color(0xFFE8ECF7),
            onSurfaceVariant = Color(0xFF44506B),
            outline = Color(0xFF9AA6C4),
            outlineVariant = Color(0xFFD6DBEA),
            error = error,
            onError = Color(0xFFFFFFFF),
            shapeFamily = shapeFamily,
        )
        val dark = ThemeTokens(
            primary = primary,
            onPrimary = Color(0xFF0B1533),
            primaryContainer = primary.copy(alpha = 0.24f),
            onPrimaryContainer = Color(0xFFE8ECF7),
            secondary = secondary,
            onSecondary = Color(0xFF0B1533),
            secondaryContainer = secondary.copy(alpha = 0.24f),
            onSecondaryContainer = Color(0xFFE8ECF7),
            tertiary = tertiary,
            onTertiary = Color(0xFF0B1533),
            tertiaryContainer = tertiary.copy(alpha = 0.24f),
            onTertiaryContainer = Color(0xFFE8ECF7),
            background = background,
            onBackground = Color(0xFFE8ECF7),
            surface = surface,
            onSurface = Color(0xFFE8ECF7),
            surfaceVariant = surface.copy(alpha = 0.85f),
            onSurfaceVariant = Color(0xFF9AA6C4),
            outline = Color(0xFF9AA6C4),
            outlineVariant = Color(0xFF44506B),
            error = error,
            onError = Color(0xFF0B1533),
            shapeFamily = shapeFamily,
        )
        return light to dark
    }

    private fun nemotexDefault(): ThemeDefinition {
        val (light, dark) = baseTokens(
            primary = Color(0xFFFF6F61),
            secondary = Color(0xFF2EC4B6),
            tertiary = Color(0xFF6A4C93),
            background = Color(0xFF0B1533),
            surface = Color(0xFF14224A),
            shapeFamily = ShapeFamily.STANDARD,
        )
        return ThemeDefinition(
            id = DEFAULT_THEME_ID,
            name = "NEMOTEX",
            category = ThemeCategory.FEATURED,
            featured = true,
            lightTokens = light,
            darkTokens = dark,
        )
    }

    private fun fantasy(): ThemeDefinition {
        val (light, dark) = baseTokens(
            primary = Color(0xFFB79CFF),
            secondary = Color(0xFF57D68D),
            tertiary = Color(0xFFF2C14E),
            background = Color(0xFF1A1033),
            surface = Color(0xFF2A1B4A),
            shapeFamily = ShapeFamily.SOFT,
        )
        return ThemeDefinition(
            id = "fantasy",
            name = "Fantasy",
            category = ThemeCategory.FANTASY,
            featured = true,
            lightTokens = light,
            darkTokens = dark,
        )
    }

    private fun cyberpunk(): ThemeDefinition {
        val (light, dark) = baseTokens(
            primary = Color(0xFFFF2DAA),
            secondary = Color(0xFF00F5FF),
            tertiary = Color(0xFFF2C14E),
            background = Color(0xFF0A0A14),
            surface = Color(0xFF151528),
            shapeFamily = ShapeFamily.SHARP,
        )
        return ThemeDefinition(
            id = "cyberpunk",
            name = "Cyberpunk",
            category = ThemeCategory.CYBERPUNK,
            featured = true,
            lightTokens = light,
            darkTokens = dark,
        )
    }

    private fun futuristic(): ThemeDefinition {
        val (light, dark) = baseTokens(
            primary = Color(0xFF4DA3FF),
            secondary = Color(0xFF7CFFCB),
            tertiary = Color(0xFFB79CFF),
            background = Color(0xFF08111F),
            surface = Color(0xFF101C33),
            shapeFamily = ShapeFamily.STANDARD,
        )
        return ThemeDefinition(
            id = "futuristic",
            name = "Futuristic",
            category = ThemeCategory.FUTURISTIC,
            lightTokens = light,
            darkTokens = dark,
        )
    }

    private fun peaceful(): ThemeDefinition {
        val (light, dark) = baseTokens(
            primary = Color(0xFF5BBFA3),
            secondary = Color(0xFF8FB8E8),
            tertiary = Color(0xFFF2C14E),
            background = Color(0xFF0F1F1C),
            surface = Color(0xFF16312C),
            shapeFamily = ShapeFamily.SOFT,
        )
        return ThemeDefinition(
            id = "peaceful",
            name = "Peaceful",
            category = ThemeCategory.PEACEFUL,
            lightTokens = light,
            darkTokens = dark,
        )
    }

    private fun dark(): ThemeDefinition {
        val (light, dark) = baseTokens(
            primary = Color(0xFF8A93A6),
            secondary = Color(0xFF6F7C93),
            tertiary = Color(0xFFB79CFF),
            background = Color(0xFF05070D),
            surface = Color(0xFF10131A),
            shapeFamily = ShapeFamily.STANDARD,
        )
        return ThemeDefinition(
            id = "dark",
            name = "Dark",
            category = ThemeCategory.DARK,
            lightTokens = light,
            darkTokens = dark,
        )
    }

    private fun minimalist(): ThemeDefinition {
        val (light, dark) = baseTokens(
            primary = Color(0xFF3A3F4B),
            secondary = Color(0xFF7A808C),
            tertiary = Color(0xFFB0B5C0),
            background = Color(0xFF111214),
            surface = Color(0xFF1B1D21),
            shapeFamily = ShapeFamily.SHARP,
        )
        return ThemeDefinition(
            id = "minimalist",
            name = "Minimalist",
            category = ThemeCategory.MINIMALIST,
            lightTokens = light,
            darkTokens = dark,
        )
    }
}
