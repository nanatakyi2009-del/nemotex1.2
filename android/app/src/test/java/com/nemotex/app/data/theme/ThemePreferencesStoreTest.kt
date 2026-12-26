package com.nemotex.app.data.theme

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemePreferencesStoreTest {
    @Test
    fun savesAndLoadsPreferences() {
        val context = RuntimeEnvironment.getApplication()
        val store = ThemePreferencesStore(context)
        val preferences = ThemePreferences(
            selectedThemeId = "fantasy",
            mode = ThemeMode.DARK,
            animationIntensity = AnimationIntensity.LOW,
            wallpaperId = "wall-1",
        )
        store.savePreferences(preferences)

        val loaded = ThemePreferencesStore(context).loadPreferences()
        assertEquals("fantasy", loaded.selectedThemeId)
        assertEquals(ThemeMode.DARK, loaded.mode)
        assertEquals(AnimationIntensity.LOW, loaded.animationIntensity)
        assertEquals("wall-1", loaded.wallpaperId)
    }

    @Test
    fun invalidJsonFallsBackToDefault() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nemotex_theme", Context.MODE_PRIVATE)
            .edit()
            .putString("preferences", "{not-json")
            .apply()

        val loaded = ThemePreferencesStore(context).loadPreferences()
        assertEquals(DEFAULT_THEME_ID, loaded.selectedThemeId)
        assertEquals(ThemeMode.SYSTEM, loaded.mode)
    }

    @Test
    fun savesAndLoadsPresets() {
        val context = RuntimeEnvironment.getApplication()
        val store = ThemePreferencesStore(context)
        val preset = CustomThemePreset(
            id = "preset-1",
            name = "My theme",
            baseThemeId = "cyberpunk",
            mode = ThemeMode.LIGHT,
            animationIntensity = AnimationIntensity.MEDIUM,
            wallpaperId = null,
            createdAt = 1L,
            updatedAt = 2L,
        )
        store.savePresets(listOf(preset))

        val loaded = ThemePreferencesStore(context).loadPresets()
        assertEquals(1, loaded.size)
        assertEquals("My theme", loaded.first().name)
        assertEquals("cyberpunk", loaded.first().baseThemeId)
    }

    @Test
    fun missingWallpaperAssetFallsBackWhenLoading() {
        val context = RuntimeEnvironment.getApplication()
        val store = ThemePreferencesStore(context)
        val asset = WallpaperAsset(
            id = "missing",
            fileName = "missing.webp",
            format = "webp",
            width = 10,
            height = 10,
        )
        store.saveWallpapers(listOf(asset))

        val loaded = ThemePreferencesStore(context).loadWallpapers()
        assertEquals(1, loaded.size)
        assertNull(WallpaperManager(context).loadBitmap(loaded.first()))
    }
}