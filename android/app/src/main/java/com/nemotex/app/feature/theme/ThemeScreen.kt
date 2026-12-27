package com.nemotex.app.feature.theme

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.LaunchedEffect
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nemotex.app.data.theme.AnimationIntensity
import com.nemotex.app.data.theme.ThemeCatalog
import com.nemotex.app.data.theme.ThemeCategory
import com.nemotex.app.data.theme.ThemeController
import com.nemotex.app.data.theme.ThemeImportPreview
import com.nemotex.app.data.theme.ThemeImportResolution
import com.nemotex.app.data.theme.ThemeMode
import com.nemotex.app.ui.components.NemoScreen

@Composable
fun ThemeScreen(
    themeController: ThemeController,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel: ThemeViewModel = viewModel(factory = ThemeViewModel.Factory(themeController))
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) viewModel.importFromFile(uri)
    }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri: Uri? ->
        if (uri != null) {
            val id = viewModel.state.value.pendingExportPresetId
            if (id != null) viewModel.exportToUri(uri, id)
        }
    }

    val pendingExport = state.pendingExportPresetId
    LaunchedEffect(pendingExport) {
        if (pendingExport != null) {
            val preset = viewModel.state.value.presets.firstOrNull { it.id == pendingExport }
            val suggested = (preset?.name ?: "theme") + ".nemotextheme"
            exportLauncher.launch(suggested)
        }
    }

    val pendingShare = state.pendingShareUri
    LaunchedEffect(pendingShare) {
        if (pendingShare != null) {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, pendingShare)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share theme"))
            viewModel.clearPendingShare()
        }
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        if (uri != null) viewModel.importWallpaper(uri)
    }

    NemoScreen(title = "Theme Studio", onBack = onBack, modifier = modifier) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.message != null) {
                Text(
                    text = state.message ?: "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (state.importError != null) {
                Text(
                    text = state.importError ?: "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            CategoryRow(
                selected = state.selectedCategory,
                onSelect = viewModel::selectCategory,
            )

            ThemeGrid(
                category = state.selectedCategory,
                selectedThemeId = state.preferences.selectedThemeId,
                onSelect = viewModel::selectTheme,
                onPreview = viewModel::showPreview,
            )

            SettingsCard(state, viewModel)

            WallpaperCard(state, viewModel, onImport = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            })

            PresetCard(state, viewModel, onImport = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream")) })

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = viewModel::apply, modifier = Modifier.weight(1f)) { Text("Apply") }
                OutlinedButton(onClick = viewModel::cancel, modifier = Modifier.weight(1f)) { Text("Cancel") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = viewModel::resetToDefault, modifier = Modifier.weight(1f)) { Text("Reset") }
                OutlinedButton(onClick = { viewModel.showPresetDialog(true) }, modifier = Modifier.weight(1f)) { Text("Save preset") }
            }
        }
    }

    if (state.showPreview) {
        val themeId = state.previewThemeId
        val definition = themeId?.let { ThemeCatalog.byId(it) }
        if (definition != null) {
            AlertDialog(
                onDismissRequest = viewModel::closePreview,
                title = { Text(definition.name) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemePreview(definition = definition, dark = false)
                        ThemePreview(definition = definition, dark = true)
                        AppScreenPreview(definition = definition, dark = false)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.selectTheme(definition.id)
                        viewModel.closePreview()
                    }) { Text("Use this theme") }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::closePreview) { Text("Close") }
                },
            )
        }
    }

    if (state.showWallpaperLibrary) {
        WallpaperLibraryDialog(state, viewModel, themeController, onImport = {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        })
    }

    if (state.showPresetDialog) {
        AlertDialog(
            onDismissRequest = { viewModel.showPresetDialog(false) },
            title = { Text("Save preset") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = state.presetNameInput,
                    onValueChange = viewModel::onPresetNameChange,
                    label = { Text("Preset name") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::saveAsPreset) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.showPresetDialog(false) }) { Text("Cancel") }
            },
        )
    }

    if (state.showRenameDialog) {
        AlertDialog(
            onDismissRequest = viewModel::closeRenameDialog,
            title = { Text("Rename preset") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = state.renamePresetName,
                    onValueChange = viewModel::onRenamePresetNameChange,
                    label = { Text("Preset name") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmRename) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::closeRenameDialog) { Text("Cancel") }
            },
        )
    }

    if (state.showImportPreview) {
        val preview = state.importPreview
        if (preview != null) {
            AlertDialog(
                onDismissRequest = viewModel::cancelImport,
                title = { Text("Import theme") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Name: ${preview.presetName}")
                        Text("Base theme: ${preview.baseThemeName}")
                        if (preview.baseThemeFallback) {
                            Text(
                                "The original base theme \"${preview.originalBaseThemeId}\" is not available. The default theme ${preview.baseThemeName} will be used.",
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Text("Mode: ${preview.mode.name.lowercase().replaceFirstChar { it.uppercase() }}")
                        Text("Animation: ${preview.animationIntensity.name.lowercase().replaceFirstChar { it.uppercase() }}")
                        if (preview.hasWallpaper) {
                            Text("Includes wallpaper (${preview.wallpaperWidth}x${preview.wallpaperHeight})")
                        }
                        if (state.importDuplicate) {
                            Text("A preset with this name already exists. Choose Rename, Overwrite or Skip.", color = MaterialTheme.colorScheme.error)
                            androidx.compose.material3.OutlinedTextField(
                                value = state.importRenameInput,
                                onValueChange = viewModel::onImportRenameChange,
                                label = { Text("New name for Rename") },
                                singleLine = true,
                            )
                        }
                    }
                },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.importDuplicate) {
                            TextButton(onClick = { viewModel.confirmImport(ThemeImportResolution.SKIP) }) { Text("Skip") }
                            TextButton(onClick = { viewModel.confirmImport(ThemeImportResolution.OVERWRITE) }) { Text("Overwrite") }
                            TextButton(onClick = { viewModel.confirmImport(ThemeImportResolution.RENAME) }) { Text("Rename") }
                        } else {
                            TextButton(onClick = { viewModel.confirmImport(ThemeImportResolution.OVERWRITE) }) { Text("Import") }
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::cancelImport) { Text("Cancel") }
                },
            )
        }
    }

    if (state.showPrivacyWarning) {
        AlertDialog(
            onDismissRequest = viewModel::cancelPrivacyWarning,
            title = { Text("Privacy warning") },
            text = {
                val includesWallpaper = state.presets.firstOrNull { it.id == state.privacyWarningTargetId }
                    ?.wallpaperId
                    ?.let { id -> state.wallpapers.any { it.id == id } } == true
                Text(
                    if (includesWallpaper) {
                        "This preset includes a personal wallpaper image. Sharing or exporting it will include that image. Continue?"
                    } else {
                        "Exporting or sharing will include this preset's name and theme settings. Continue?"
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmPrivacyWarning) { Text("Continue") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelPrivacyWarning) { Text("Cancel") }
            },
        )
    }

    if (state.importInProgress) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Working") },
            text = { Text("Please wait...") },
            confirmButton = {},
        )
    }
}
