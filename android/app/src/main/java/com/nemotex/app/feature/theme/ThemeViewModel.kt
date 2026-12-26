package com.nemotex.app.feature.theme

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.nemotex.app.data.theme.AnimationIntensity
import com.nemotex.app.data.theme.CustomThemePreset
import com.nemotex.app.data.theme.ThemeCatalog
import com.nemotex.app.data.theme.ThemeCategory
import com.nemotex.app.data.theme.ThemeController
import com.nemotex.app.data.theme.ThemeMode
import com.nemotex.app.data.theme.ThemePreferences
import com.nemotex.app.data.theme.WallpaperAsset
import com.nemotex.app.data.theme.WallpaperManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class ThemeUiState(
    val preferences: ThemePreferences,
    val originalPreferences: ThemePreferences,
    val presets: List<CustomThemePreset>,
    val originalPresets: List<CustomThemePreset>,
    val wallpapers: List<WallpaperAsset>,
    val originalWallpapers: List<WallpaperAsset>,
    val selectedCategory: ThemeCategory = ThemeCategory.FEATURED,
    val previewThemeId: String? = null,
    val showPreview: Boolean = false,
    val showWallpaperLibrary: Boolean = false,
    val showPresetDialog: Boolean = false,
    val presetNameInput: String = "",
    val showRenameDialog: Boolean = false,
    val renamePresetId: String? = null,
    val renamePresetName: String = "",
    val message: String? = null,
    val importError: String? = null,
)

class ThemeViewModel(private val controller: ThemeController) : ViewModel() {
    private val _state = MutableStateFlow(
        ThemeUiState(
            preferences = controller.preferences.value,
            originalPreferences = controller.preferences.value,
            presets = controller.presets.value,
            originalPresets = controller.presets.value,
            wallpapers = controller.wallpapers.value,
            originalWallpapers = controller.wallpapers.value,
        ),
    )
    val state: StateFlow<ThemeUiState> = _state.asStateFlow()

    init {
        controller.wallpaperManager.cleanupOrphans(
            referencedIds = setOfNotNull(
                controller.preferences.value.wallpaperId,
            ) + controller.presets.value.mapNotNull { it.wallpaperId },
            wallpapers = controller.wallpapers.value,
        )
    }

    fun selectCategory(category: ThemeCategory) {
        _state.update { it.copy(selectedCategory = category) }
    }

    fun selectTheme(themeId: String) {
        _state.update { current ->
            val updated = current.preferences.copy(
                selectedThemeId = themeId,
                selectedPresetId = null,
            )
            current.copy(preferences = updated)
        }
    }

    fun selectMode(mode: ThemeMode) {
        _state.update { current ->
            current.copy(preferences = current.preferences.copy(mode = mode, selectedPresetId = null))
        }
    }

    fun selectIntensity(intensity: AnimationIntensity) {
        _state.update { current ->
            current.copy(preferences = current.preferences.copy(animationIntensity = intensity, selectedPresetId = null))
        }
    }

    fun selectWallpaper(wallpaperId: String?) {
        _state.update { current ->
            current.copy(preferences = current.preferences.copy(wallpaperId = wallpaperId, selectedPresetId = null))
        }
    }

    fun showPreview(themeId: String) {
        _state.update { it.copy(previewThemeId = themeId, showPreview = true) }
    }

    fun closePreview() {
        _state.update { it.copy(showPreview = false) }
    }

    fun showWallpaperLibrary(show: Boolean) {
        _state.update { it.copy(showWallpaperLibrary = show, importError = null) }
    }

    fun showPresetDialog(show: Boolean) {
        _state.update { it.copy(showPresetDialog = show, presetNameInput = "") }
    }

    fun onPresetNameChange(value: String) {
        _state.update { it.copy(presetNameInput = value) }
    }

    fun apply() {
        val current = _state.value
        controller.savePreferences(current.preferences)
        controller.savePresets(current.presets)
        controller.saveWallpapers(current.wallpapers)
        _state.update {
            it.copy(
                originalPreferences = it.preferences,
                originalPresets = it.presets,
                originalWallpapers = it.wallpapers,
                message = "Theme applied",
            )
        }
    }

    fun saveAsPreset() {
        val current = _state.value
        val name = current.presetNameInput.trim()
        if (name.isEmpty()) {
            _state.update { it.copy(message = "Enter a preset name") }
            return
        }
        if (current.presets.any { it.name.equals(name, ignoreCase = true) }) {
            _state.update { it.copy(message = "That preset name already exists") }
            return
        }
        val now = System.currentTimeMillis()
        val preset = CustomThemePreset(
            id = UUID.randomUUID().toString(),
            name = name,
            baseThemeId = current.preferences.selectedThemeId,
            mode = current.preferences.mode,
            animationIntensity = current.preferences.animationIntensity,
            wallpaperId = current.preferences.wallpaperId,
            createdAt = now,
            updatedAt = now,
        )
        val presets = current.presets + preset
        val preferences = current.preferences.copy(selectedPresetId = preset.id)
        controller.savePresets(presets)
        controller.savePreferences(preferences)
        controller.saveWallpapers(current.wallpapers)
        _state.update {
            it.copy(
                presets = presets,
                originalPresets = presets,
                preferences = preferences,
                originalPreferences = preferences,
                originalWallpapers = current.wallpapers,
                showPresetDialog = false,
                presetNameInput = "",
                message = "Preset saved",
            )
        }
    }

    fun updatePreset(presetId: String) {
        val current = _state.value
        if (current.presets.none { it.id == presetId }) return
        val presets = current.presets.map { preset ->
            if (preset.id == presetId) {
                preset.copy(
                    baseThemeId = current.preferences.selectedThemeId,
                    mode = current.preferences.mode,
                    animationIntensity = current.preferences.animationIntensity,
                    wallpaperId = current.preferences.wallpaperId,
                    updatedAt = System.currentTimeMillis(),
                )
            } else {
                preset
            }
        }
        controller.savePresets(presets)
        controller.savePreferences(current.preferences)
        controller.saveWallpapers(current.wallpapers)
        _state.update {
            it.copy(
                presets = presets,
                originalPresets = presets,
                originalPreferences = it.preferences,
                originalWallpapers = current.wallpapers,
                message = "Preset updated",
            )
        }
    }

    fun updateSelectedPreset() {
        val selectedId = _state.value.preferences.selectedPresetId ?: return
        updatePreset(selectedId)
    }

   