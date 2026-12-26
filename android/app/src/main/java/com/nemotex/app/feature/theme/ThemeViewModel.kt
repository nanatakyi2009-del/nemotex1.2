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

    fun showRenameDialog(presetId: String) {
        val current = _state.value
        val preset = current.presets.firstOrNull { it.id == presetId } ?: return
        _state.update {
            it.copy(
                showRenameDialog = true,
                renamePresetId = presetId,
                renamePresetName = preset.name,
            )
        }
    }

    fun closeRenameDialog() {
        _state.update {
            it.copy(showRenameDialog = false, renamePresetId = null, renamePresetName = "")
        }
    }

    fun onRenamePresetNameChange(value: String) {
        _state.update { it.copy(renamePresetName = value) }
    }

    fun renamePreset(presetId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) {
            _state.update { it.copy(message = "Enter a preset name") }
            return
        }
        val current = _state.value
        if (current.presets.any { it.id != presetId && it.name.equals(trimmed, ignoreCase = true) }) {
            _state.update { it.copy(message = "That preset name already exists") }
            return
        }
        val presets = current.presets.map { preset ->
            if (preset.id == presetId) preset.copy(name = trimmed, updatedAt = System.currentTimeMillis()) else preset
        }
        controller.savePresets(presets)
        _state.update {
            it.copy(
                presets = presets,
                originalPresets = presets,
                showRenameDialog = false,
                renamePresetId = null,
                renamePresetName = "",
                message = "Preset renamed",
            )
        }
    }

    fun confirmRename() {
        val current = _state.value
        val id = current.renamePresetId ?: return
        renamePreset(id, current.renamePresetName)
    }

    fun deletePreset(presetId: String) {
        val current = _state.value
        val presets = current.presets.filterNot { it.id == presetId }
        val preferences = if (current.preferences.selectedPresetId == presetId) {
            current.preferences.copy(selectedPresetId = null)
        } else {
            current.preferences
        }
        controller.savePresets(presets)
        controller.savePreferences(preferences)
        _state.update {
            it.copy(
                presets = presets,
                originalPresets = presets,
                preferences = preferences,
                originalPreferences = preferences,
                message = "Preset deleted",
            )
        }
    }

    fun applyPreset(presetId: String) {
        val preset = _state.value.presets.firstOrNull { it.id == presetId } ?: return
        val definition = ThemeCatalog.byId(preset.baseThemeId) ?: ThemeCatalog.default()
        val preferences = ThemePreferences(
            selectedThemeId = definition.id,
            selectedPresetId = preset.id,
            mode = preset.mode,
            animationIntensity = preset.animationIntensity,
            wallpaperId = preset.wallpaperId,
        )
        _state.update { it.copy(preferences = preferences) }
    }

    fun importWallpaper(uri: android.net.Uri) {
        viewModelScope.launch {
            val result = controller.wallpaperManager.importWallpaper(uri, _state.value.wallpapers.size)
            result.onSuccess { asset ->
                val wallpapers = _state.value.wallpapers + asset
                controller.saveWallpapers(wallpapers)
                _state.update { current ->
                    current.copy(
                        wallpapers = wallpapers,
                        originalWallpapers = wallpapers,
                        preferences = current.preferences.copy(wallpaperId = asset.id, selectedPresetId = null),
                        importError = null,
                        message = "Wallpaper imported",
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(importError = error.message ?: "Cannot import wallpaper") }
            }
        }
    }

    fun deleteWallpaper(wallpaperId: String) {
        val current = _state.value
        if (wallpaperId == current.preferences.wallpaperId) {
            _state.update { it.copy(message = "This wallpaper is in use") }
            return
        }
        if (current.presets.any { it.wallpaperId == wallpaperId }) {
            _state.update { it.copy(message = "This wallpaper is used by a saved preset") }
            return
        }
        val asset = current.wallpapers.firstOrNull { it.id == wallpaperId } ?: return
        controller.wallpaperManager.deleteFile(asset)
        val wallpapers = current.wallpapers.filterNot { it.id == wallpaperId }
        controller.saveWallpapers(wallpapers)
        _state.update { it.copy(wallpapers = wallpapers, originalWallpapers = wallpapers, message = "Wallpaper deleted") }
    }

    fun resetToDefault() {
        val preferences = ThemePreferences()
        controller.savePreferences(preferences)
        controller.savePresets(_state.value.presets)
        controller.saveWallpapers(_state.value.wallpapers)
        _state.update {
            it.copy(
                preferences = preferences,
                originalPreferences = preferences,
                originalPresets = it.presets,
                originalWallpapers = it.wallpapers,
                message = "Reset to default",
            )
        }
    }

    fun cancel() {
        val current = _state.value
        val original = current.originalPreferences
        val originalPresets = current.originalPresets
        val originalWallpapers = current.originalWallpapers
        controller.savePreferences(original)
        controller.savePresets(originalPresets)
        controller.saveWallpapers(originalWallpapers)
        _state.update {
            it.copy(
                preferences = original,
                presets = originalPresets,
                wallpapers = originalWallpapers,
                showPreview = false,
                showPresetDialog = false,
                showRenameDialog = false,
                showWallpaperLibrary = false,
                message = "Changes canceled",
            )
        }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null, importError = null) }
    }

    class Factory(private val controller: ThemeController) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ThemeViewModel(controller) as T
        }
    }
}
