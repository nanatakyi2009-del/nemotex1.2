package com.nemotex.app.data.theme

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ThemePreferencesStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun loadPreferences(): ThemePreferences {
        val raw = prefs.getString(KEY_PREFERENCES, null) ?: return ThemePreferences()
        return runCatching { json.decodeFromString<ThemePreferences>(raw) }.getOrDefault(ThemePreferences())
    }

    fun savePreferences(preferences: ThemePreferences) {
        prefs.edit().putString(KEY_PREFERENCES, json.encodeToString(preferences)).apply()
    }

    fun loadPresets(): List<CustomThemePreset> {
        val raw = prefs.getString(KEY_PRESETS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<CustomThemePreset>>(raw) }.getOrDefault(emptyList())
    }

    fun savePresets(presets: List<CustomThemePreset>) {
        prefs.edit().putString(KEY_PRESETS, json.encodeToString(presets)).apply()
    }

    fun loadWallpapers(): List<WallpaperAsset> {
        val raw = prefs.getString(KEY_WALLPAPERS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<WallpaperAsset>>(raw) }.getOrDefault(emptyList())
    }

    fun saveWallpapers(wallpapers: List<WallpaperAsset>) {
        prefs.edit().putString(KEY_WALLPAPERS, json.encodeToString(wallpapers)).apply()
    }

    companion object {
        private const val PREFS_NAME = "nemotex_theme"
        private const val KEY_PREFERENCES = "preferences"
        private const val KEY_PRESETS = "presets"
        private const val KEY_WALLPAPERS = "wallpapers"
    }
}
