package com.nemotex.app.feature.theme

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.nemotex.app.data.theme.AnimationIntensity
import com.nemotex.app.data.theme.CustomThemePreset
import com.nemotex.app.data.theme.ThemeCatalog
import com.nemotex.app.data.theme.ThemeCategory
import com.nemotex.app.data.theme.ThemeController
import com.nemotex.app.data.theme.ThemeExporter
import com.nemotex.app.data.theme.ThemeImportPreview
import com.nemotex.app.data.theme.ThemeImportResolution
import com.nemotex.app.data.theme.ThemeImportResult
import com.nemotex.app.data.theme.ThemeImporter
import com.nemotex.app.data.theme.ThemeMode
import com.nemotex.app.data.theme.ThemePreferences
import com.nemotex.app.data.theme.WallpaperAsset
import com.nemotex.app.data.theme.WallpaperManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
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
    val showImportPreview: Boolean = false,
    val importPreview: ThemeImportPreview? = null,
    val importDuplicate: Boolean = false,
    val importExistingPresetName: String? = null,
    val importRenameInput: String = "",
    val importInProgress: Boolean = false,
    val showPrivacyWarning: Boolean = false,
    val privacyWarningAction: String? = null,
    val privacyWarningTargetId: String? = null,
    val pendingShareUri: Uri? = null,
    val pendingExportPresetId: String? = null,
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

    fun importFromFile(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(importInProgress = true, importError = null) }
            val result = withContext(Dispatchers.IO) {
                controller.context.contentResolver.openInputStream(uri)?.use { input ->
                    ThemeImporter(controller.context).parse(input)
                } ?: ThemeImportResult.Error("Cannot read file")
            }
            when (result) {
                is ThemeImportResult.Preview -> {
                    val preview = result.preview
                    val duplicate = _state.value.presets.any {
                        it.name.equals(preview.presetName, ignoreCase = true)
                    }
                    _state.update {
                        it.copy(
                            showImportPreview = true,
                            importPreview = preview,
                            importDuplicate = duplicate,
                            importExistingPresetName = if (duplicate) preview.presetName else null,
                            importRenameInput = preview.presetName,
                            importInProgress = false,
                            importError = null,
                        )
                    }
                }
                is ThemeImportResult.Error -> {
                    _state.update {
                        it.copy(importInProgress = false, importError = result.message)
                    }
                }
            }
        }
    }

    fun cancelImport() {
        _state.update {
            it.copy(
                showImportPreview = false,
                importPreview = null,
                importDuplicate = false,
                importExistingPresetName = null,
                importRenameInput = "",
                importInProgress = false,
            )
        }
    }

    fun onImportRenameChange(value: String) {
        _state.update { it.copy(importRenameInput = value) }
    }

    fun confirmImport(resolution: ThemeImportResolution) {
        val preview = _state.value.importPreview ?: return
        val current = _state.value
        viewModelScope.launch {
            _state.update { it.copy(importInProgress = true) }
            val result = withContext(Dispatchers.IO) {
                commitImport(preview, resolution, current.importRenameInput)
            }
            result.onSuccess { newPreset ->
                _state.update { state ->
                    val presets = if (newPreset == null) {
                        state.presets
                    } else {
                        state.presets + newPreset
                    }
                    val wallpapers = if (newPreset != null && preview.hasWallpaper) {
                        controller.wallpapers.value
                    } else {
                        state.wallpapers
                    }
                    state.copy(
                        presets = presets,
                        originalPresets = presets,
                        wallpapers = wallpapers,
                        originalWallpapers = wallpapers,
                        showImportPreview = false,
                        importPreview = null,
                        importDuplicate = false,
                        importExistingPresetName = null,
                        importRenameInput = "",
                        importInProgress = false,
                        importError = null,
                        message = if (newPreset == null) "Import skipped" else "Theme imported",
                    )
                }
                if (newPreset != null) {
                    controller.savePresets(_state.value.presets)
                    controller.saveWallpapers(_state.value.wallpapers)
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(importInProgress = false, importError = error.message ?: "Import failed")
                }
            }
        }
    }

    private fun commitImport(
        preview: ThemeImportPreview,
        resolution: ThemeImportResolution,
        renameInput: String,
    ): Result<CustomThemePreset?> {
        val current = _state.value
        val duplicateExisting = current.presets.firstOrNull {
            it.name.equals(preview.presetName, ignoreCase = true)
        }

        if (duplicateExisting != null && resolution == ThemeImportResolution.SKIP) {
            return Result.success(null)
        }

        val finalName = when {
            duplicateExisting != null && resolution == ThemeImportResolution.RENAME -> {
                val trimmed = renameInput.trim()
                if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Enter a preset name"))
                if (trimmed.length > 64) return Result.failure(IllegalArgumentException("Preset name is too long"))
                if (current.presets.any { it.id != duplicateExisting.id && it.name.equals(trimmed, ignoreCase = true) }) {
                    return Result.failure(IllegalArgumentException("That preset name already exists"))
                }
                trimmed
            }
            duplicateExisting != null && resolution == ThemeImportResolution.OVERWRITE -> preview.presetName
            else -> preview.presetName
        }

        val originalPresets = current.presets
        val originalWallpapers = current.wallpapers
        controller.savePresets(originalPresets)
        controller.saveWallpapers(originalWallpapers)

        val createdFiles = mutableListOf<java.io.File>()
        return try {
            val wallpaperAsset: WallpaperAsset? = if (preview.hasWallpaper && preview.wallpaperBytes != null) {
                if (current.wallpapers.size >= WallpaperManager.MAX_WALLPAPERS) {
                    throw IllegalStateException("Wallpaper limit reached")
                }
                val bytes = preview.wallpaperBytes
                val id = UUID.randomUUID().toString()
                val fileName = "$id.webp"
                val dir = java.io.File(controller.context.filesDir, "themes/wallpapers").also { it.mkdirs() }
                val target = java.io.File(dir, fileName)
                val temp = java.io.File.createTempFile("import-", ".tmp", dir)
                createdFiles.add(temp)
                java.io.FileOutputStream(temp).use { it.write(bytes) }
                if (!temp.renameTo(target)) throw IllegalStateException("Cannot save wallpaper")
                createdFiles.remove(temp)
                createdFiles.add(target)
                WallpaperAsset(
                    id = id,
                    fileName = fileName,
                    format = "webp",
                    width = preview.wallpaperWidth,
                    height = preview.wallpaperHeight,
                )
            } else {
                null
            }

            val presetsAfterOverwrite = if (duplicateExisting != null && resolution == ThemeImportResolution.OVERWRITE) {
                val oldAsset = current.wallpapers.firstOrNull { it.id == duplicateExisting.wallpaperId }
                if (oldAsset != null) {
                    val stillReferenced = current.preferences.wallpaperId == oldAsset.id ||
                        current.presets.any { it.id != duplicateExisting.id && it.wallpaperId == oldAsset.id }
                    if (!stillReferenced) {
                        controller.wallpaperManager.deleteFile(oldAsset)
                    }
                }
                current.presets.filterNot { it.id == duplicateExisting.id }
            } else {
                current.presets
            }

            val now = System.currentTimeMillis()
            val newPreset = CustomThemePreset(
                id = UUID.randomUUID().toString(),
                name = finalName,
                baseThemeId = preview.baseThemeId,
                mode = preview.mode,
                animationIntensity = preview.animationIntensity,
                wallpaperId = wallpaperAsset?.id,
                createdAt = now,
                updatedAt = now,
            )

            val newPresets = presetsAfterOverwrite + newPreset
            val newWallpapers = if (wallpaperAsset != null) current.wallpapers + wallpaperAsset else current.wallpapers

            controller.savePresets(newPresets)
            controller.saveWallpapers(newWallpapers)

            _state.update { it.copy(presets = newPresets, wallpapers = newWallpapers) }

            Result.success(newPreset)
        } catch (e: Throwable) {
            for (f in createdFiles) runCatching { f.delete() }
            runCatching { controller.savePresets(originalPresets) }
            runCatching { controller.saveWallpapers(originalWallpapers) }
            _state.update { it.copy(presets = originalPresets, wallpapers = originalWallpapers) }
            Result.failure(e)
        }
    }

    fun requestExport(presetId: String) {
        val preset = _state.value.presets.firstOrNull { it.id == presetId } ?: return
        val hasWallpaper = preset.wallpaperId != null &&
            _state.value.wallpapers.any { it.id == preset.wallpaperId }
        if (hasWallpaper) {
            _state.update {
                it.copy(
                    showPrivacyWarning = true,
                    privacyWarningAction = "export",
                    privacyWarningTargetId = presetId,
                )
            }
        } else {
            _state.update { it.copy(pendingExportPresetId = presetId) }
        }
    }

    fun requestShare(presetId: String) {
        val preset = _state.value.presets.firstOrNull { it.id == presetId } ?: return
        val hasWallpaper = preset.wallpaperId != null &&
            _state.value.wallpapers.any { it.id == preset.wallpaperId }
        if (hasWallpaper) {
            _state.update {
                it.copy(
                    showPrivacyWarning = true,
                    privacyWarningAction = "share",
                    privacyWarningTargetId = presetId,
                )
            }
        } else {
            doShare(presetId)
        }
    }

    fun confirmPrivacyWarning() {
        val action = _state.value.privacyWarningAction
        val targetId = _state.value.privacyWarningTargetId
        _state.update {
            it.copy(showPrivacyWarning = false, privacyWarningAction = null, privacyWarningTargetId = null)
        }
        when (action) {
            "export" -> if (targetId != null) _state.update { it.copy(pendingExportPresetId = targetId) }
            "share" -> if (targetId != null) doShare(targetId)
        }
    }

    fun cancelPrivacyWarning() {
        _state.update {
            it.copy(showPrivacyWarning = false, privacyWarningAction = null, privacyWarningTargetId = null)
        }
    }

    private fun doShare(presetId: String) {
        viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) {
                val preset = _state.value.presets.firstOrNull { it.id == presetId } ?: return@withContext null
                val wallpaper = preset.wallpaperId?.let { id ->
                    _state.value.wallpapers.firstOrNull { it.id == id }
                }
                val includeWallpaper = wallpaper != null
                val dir = java.io.File(controller.context.cacheDir, "themes").also { it.mkdirs() }
                val file = java.io.File(dir, "share-${UUID.randomUUID()}.nemotextheme")
                val exporter = ThemeExporter(controller.context)
                val result = exporter.export(preset, wallpaper, includeWallpaper, file)
                if (result.isFailure) {
                    runCatching { file.delete() }
                    return@withContext null
                }
                FileProvider.getUriForFile(
                    controller.context,
                    "${controller.context.packageName}.files",
                    file,
                )
            }
            if (uri != null) {
                _state.update { it.copy(pendingShareUri = uri) }
            } else {
                _state.update { it.copy(message = "Could not prepare share file") }
            }
        }
    }

    fun clearPendingShare() {
        _state.update { it.copy(pendingShareUri = null) }
    }

    fun exportToUri(uri: Uri, presetId: String) {
        viewModelScope.launch {
            _state.update { it.copy(importInProgress = true) }
            val ok = withContext(Dispatchers.IO) {
                val preset = _state.value.presets.firstOrNull { it.id == presetId } ?: return@withContext false
                val wallpaper = preset.wallpaperId?.let { id ->
                    _state.value.wallpapers.firstOrNull { it.id == id }
                }
                val includeWallpaper = wallpaper != null
                val exporter = ThemeExporter(controller.context)
                val dir = java.io.File(controller.context.cacheDir, "themes").also { it.mkdirs() }
                val temp = java.io.File(dir, "export-${UUID.randomUUID()}.nemotextheme")
                val exportResult = exporter.export(preset, wallpaper, includeWallpaper, temp)
                if (exportResult.isFailure) {
                    temp.delete()
                    return@withContext false
                }
                val copied = runCatching {
                    controller.context.contentResolver.openOutputStream(uri)?.use { out ->
                        temp.inputStream().use { input -> input.copyTo(out) }
                    } ?: false
                    temp.delete()
                    true
                }.getOrDefault(false)
                if (!copied) temp.delete()
                copied
            }
            _state.update {
                it.copy(
                    importInProgress = false,
                    pendingExportPresetId = null,
                    message = if (ok) "Theme exported" else "Export failed",
                )
            }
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
