package com.nemotex.app.data.theme

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ResolvedTheme(
    val definition: ThemeDefinition,
    val mode: ThemeMode,
    val isDark: Boolean,
    val colorScheme: androidx.compose.material3.ColorScheme,
    val shapes: androidx.compose.material3.Shapes,
    val wallpaper: WallpaperAsset?,
    val animationIntensity: AnimationIntensity,
    val reducedMotion: Boolean,
    val batterySaver: Boolean,
)

class ThemeController(
    private val store: ThemePreferencesStore,
    val wallpaperManager: WallpaperManager,
    private val context: Context,
) {
    private val _preferences = MutableStateFlow(store.loadPreferences())
    val preferences: StateFlow<ThemePreferences> = _preferences.asStateFlow()

    private val _presets = MutableStateFlow(store.loadPresets())
    val presets: StateFlow<List<CustomThemePreset>> = _presets.asStateFlow()

    private val _wallpapers = MutableStateFlow(store.loadWallpapers())
    val wallpapers: StateFlow<List<WallpaperAsset>> = _wallpapers.asStateFlow()

    fun savePreferences(preferences: ThemePreferences) {
        store.savePreferences(preferences)
        _preferences.value = preferences
    }

    fun savePresets(presets: List<CustomThemePreset>) {
        store.savePresets(presets)
        _presets.value = presets
    }

    fun saveWallpapers(wallpapers: List<WallpaperAsset>) {
        store.saveWallpapers(wallpapers)
        _wallpapers.value = wallpapers
    }

    fun loadWallpaperThumbnail(fileName: String, maxDimension: Int): android.graphics.Bitmap? {
        return wallpaperManager.loadWallpaperThumbnail(fileName, maxDimension)
    }

    fun isReducedMotion(): Boolean {
        return runCatching {
            val resolver = context.contentResolver
            val animatorScale = Settings.Global.getFloat(
                resolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
            val transitionScale = Settings.Global.getFloat(
                resolver,
                Settings.Global.TRANSITION_ANIMATION_SCALE,
                1f,
            )
            animatorScale == 0f || transitionScale == 0f
        }.getOrDefault(false)
    }

    fun isBatterySaver(): Boolean {
        return runCatching {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            powerManager.isPowerSaveMode
        }.getOrDefault(false)
    }

    fun resolve(preferences: ThemePreferences, systemDark: Boolean): ResolvedTheme {
        val definition = ThemeCatalog.byId(preferences.selectedThemeId) ?: ThemeCatalog.default()
        val isDark = when (preferences.mode) {
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
            ThemeMode.SYSTEM -> systemDark
        }
        val tokens = if (isDark) definition.darkTokens else definition.lightTokens
        val wallpaper = preferences.wallpaperId?.let { id ->
            _wallpapers.value.firstOrNull { it.id == id && wallpaperManager.exists(it) }
        }
        val reducedMotion = preferences.reducedMotionOverride ?: isReducedMotion()
        val batterySaver = isBatterySaver()
        val effectiveIntensity = if (reducedMotion || batterySaver) {
            AnimationIntensity.OFF
        } else {
            preferences.animationIntensity
        }
        return ResolvedTheme(
            definition = definition,
            mode = preferences.mode,
            isDark = isDark,
            colorScheme = tokens.toColorScheme(isDark),
            shapes = tokens.toShapes(),
            wallpaper = wallpaper,
            animationIntensity = effectiveIntensity,
            reducedMotion = reducedMotion,
            batterySaver = batterySaver,
        )
    }
}
