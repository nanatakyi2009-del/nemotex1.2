package com.nemotex.app.data.theme

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeModeResolutionTest {
    @Test
    fun systemDarkResolvesDarkPalette() {
        val context = RuntimeEnvironment.getApplication()
        val controller = ThemeController(ThemePreferencesStore(context), WallpaperManager(context), context)
        val preferences = ThemePreferences(selectedThemeId = "fantasy", mode = ThemeMode.SYSTEM)
        val resolved = controller.resolve(preferences, systemDark = true)
        assertEquals("fantasy", resolved.definition.id)
        assertTrue(resolved.isDark)
    }

    @Test
    fun systemLightResolvesLightPalette() {
        val context = RuntimeEnvironment.getApplication()
        val controller = ThemeController(ThemePreferencesStore(context), WallpaperManager(context), context)
        val preferences = ThemePreferences(selectedThemeId = "fantasy", mode = ThemeMode.SYSTEM)
        val resolved = controller.resolve(preferences, systemDark = false)
        assertEquals("fantasy", resolved.definition.id)
        assertFalse(resolved.isDark)
    }

    @Test
    fun changingModeKeepsSelectedTheme() {
        val context = RuntimeEnvironment.getApplication()
        val controller = ThemeController(ThemePreferencesStore(context), WallpaperManager(context), context)
        val dark = controller.resolve(ThemePreferences(selectedThemeId = "cyberpunk", mode = ThemeMode.DARK), false)
        val light = controller.resolve(ThemePreferences(selectedThemeId = "cyberpunk", mode = ThemeMode.LIGHT), false)
        assertEquals(dark.definition.id, light.definition.id)
        assertTrue(dark.isDark)
        assertFalse(light.isDark)
    }

    @Test
    fun invalidThemeFallsBackToDefault() {
        val context = RuntimeEnvironment.getApplication()
        val controller = ThemeController(ThemePreferencesStore(context), WallpaperManager(context), context)
        val resolved = controller.resolve(ThemePreferences(selectedThemeId = "does-not-exist"), false)
        assertEquals(DEFAULT_THEME_ID, resolved.definition.id)
    }
}