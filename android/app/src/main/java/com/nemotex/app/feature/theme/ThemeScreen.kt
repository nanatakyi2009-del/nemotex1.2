package com.nemotex.app.feature.theme

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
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

            PresetCard(state, viewModel)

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
}

@Composable
private fun CategoryRow(selected: ThemeCategory, onSelect: (ThemeCategory) -> Unit) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ThemeCategory.values().forEach { category ->
            FilterChip(
                selected = selected == category,
                onClick = { onSelect(category) },
                label = { Text(category.name.lowercase().replaceFirstChar { it.uppercase() }) },
            )
        }
    }
}

@Composable
private fun ThemeGrid(
    category: ThemeCategory,
    selectedThemeId: String,
    onSelect: (String) -> Unit,
    onPreview: (String) -> Unit,
) {
    val themes = remember(category) {
        ThemeCatalog.themes.filter { theme ->
            category == ThemeCategory.FEATURED && theme.featured ||
                category == ThemeCategory.ALL ||
                theme.category == category
        }.distinctBy { it.id }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.height(360.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        userScrollEnabled = true,
    ) {
        items(themes, key = { it.id }) { theme ->
            ThemeCard(
                theme = theme,
                selected = theme.id == selectedThemeId,
                onClick = { onSelect(theme.id) },
                onPreview = { onPreview(theme.id) },
            )
        }
    }
}

@Composable
private fun ThemeCard(
    theme: com.nemotex.app.data.theme.ThemeDefinition,
    selected: Boolean,
    onClick: () -> Unit,
    onPreview: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (selected) {
            androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemePreview(theme, dark = true)
            Text(theme.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                theme.category.name.lowercase().replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onPreview) { Text("Preview") }
        }
    }
}

@Composable
private fun ThemePreview(
    definition: com.nemotex.app.data.theme.ThemeDefinition,
    dark: Boolean,
) {
    val tokens = if (dark) definition.darkTokens else definition.lightTokens
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1.6f)
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.linearGradient(
                    listOf(tokens.background, tokens.surface, tokens.primary),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            tokens.listColors().forEach { color ->
                Box(modifier = Modifier.size(18.dp).clip(RoundedCornerShape(9.dp)).background(color))
            }
        }
    }
}

@Composable
private fun AppScreenPreview(
    definition: com.nemotex.app.data.theme.ThemeDefinition,
    dark: Boolean,
) {
    val tokens = if (dark) definition.darkTokens else definition.lightTokens
    Surface(
        color = tokens.background,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().height(180.dp),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Chats", color = tokens.onBackground, style = MaterialTheme.typography.titleSmall)
            Surface(color = tokens.surface, shape = RoundedCornerShape(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(tokens.primary),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Alice", color = tokens.onSurface, style = MaterialTheme.typography.bodyMedium)
                        Text("Hey there", color = tokens.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(color = tokens.surfaceVariant, shape = RoundedCornerShape(12.dp)) {
                    Text("Hi!", color = tokens.onSurfaceVariant, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                }
                Surface(color = tokens.primary, shape = RoundedCornerShape(12.dp)) {
                    Text("Hello", color = tokens.onPrimary, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
            Surface(color = tokens.surface, shape = RoundedCornerShape(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Notifications", color = tokens.onSurface, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(tokens.primary),
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(state: ThemeUiState, viewModel: ThemeViewModel) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Appearance mode", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.values().forEach { mode ->
                    FilterChip(
                        selected = state.preferences.mode == mode,
                        onClick = { viewModel.selectMode(mode) },
                        label = { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) },
                    )
                }
            }
            Text("Animation", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AnimationIntensity.values().forEach { intensity ->
                    FilterChip(
                        selected = state.preferences.animationIntensity == intensity,
                        onClick = { viewModel.selectIntensity(intensity) },
                        label = { Text(intensity.name.lowercase().replaceFirstChar { it.uppercase() }) },
                    )
                }
            }
            Text(
                "Selected theme: ${ThemeCatalog.byId(state.preferences.selectedThemeId)?.name ?: state.preferences.selectedThemeId}",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun WallpaperCard(state: ThemeUiState, viewModel: ThemeViewModel, onImport: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Wallpaper", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { viewModel.showWallpaperLibrary(true) }) { Text("Library") }
                OutlinedButton(onClick = onImport) { Text("Import") }
                OutlinedButton(onClick = { viewModel.selectWallpaper(null) }) { Text("None") }
            }
            state.preferences.wallpaperId?.let { id ->
                Text("Selected wallpaper: $id", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun WallpaperLibraryDialog(
    state: ThemeUiState,
    viewModel: ThemeViewModel,
    themeController: ThemeController,
    onImport: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { viewModel.showWallpaperLibrary(false) },
        title = { Text("Wallpaper library") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.wallpapers.isEmpty()) {
                    Text("No imported wallpapers")
                }
                state.wallpapers.forEach { wallpaper ->
                    val thumbnail = remember(wallpaper.fileName) {
                        themeController.wallpaperManager.loadBitmap(wallpaper, 96)?.asImageBitmap()
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (thumbnail != null) {
                            Image(
                                bitmap = thumbnail,
                                contentDescription = "Wallpaper thumbnail",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(wallpaper.format.uppercase(), style = MaterialTheme.typography.bodyMedium)
                            Text("${wallpaper.width} x ${wallpaper.height}", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { viewModel.selectWallpaper(wallpaper.id) }) { Text("Use") }
                        TextButton(onClick = { viewModel.deleteWallpaper(wallpaper.id) }) { Text("Delete") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onImport) { Text("Import") }
        },
        dismissButton = {
            TextButton(onClick = { viewModel.showWallpaperLibrary(false) }) { Text("Close") }
        },
    )
}

@Composable
private fun PresetCard(state: ThemeUiState, viewModel: ThemeViewModel) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Custom presets", style = MaterialTheme.typography.titleMedium)
            if (state.presets.isEmpty()) {
                Text("No saved presets", style = MaterialTheme.typography.bodySmall)
            }
            state.presets.forEach { preset ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(preset.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { viewModel.applyPreset(preset.id) }) { Text("Apply") }
                    TextButton(onClick = { viewModel.showRenameDialog(preset.id) }) { Text("Rename") }
                    TextButton(onClick = { viewModel.updateSelectedPreset() }) { Text("Update") }
                    TextButton(onClick = { viewModel.deletePreset(preset.id) }) { Text("Delete") }
                }
            }
            if (state.preferences.selectedPresetId != null) {
                Text("Selected preset: ${state.preferences.selectedPresetId}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun com.nemotex.app.data.theme.ThemeTokens.listColors(): List<Color> {
    return listOf(primary, secondary, tertiary, background, surface, surfaceVariant)
}
