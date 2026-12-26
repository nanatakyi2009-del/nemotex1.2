package com.nemotex.app.feature.theme

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nemotex.app.data.theme.ThemeCatalog
import com.nemotex.app.data.theme.ThemeCategory
import com.nemotex.app.data.theme.ThemeController
import com.nemotex.app.data.theme.ThemePreset
import com.nemotex.app.data.theme.ThemeWallpaper

@Composable
private fun CategoryRow(selected: ThemeCategory, onSelect: (ThemeCategory) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ThemeCategory.values().forEach { cat ->
            androidx.compose.material3.FilterChip(
                selected = selected == cat,
                onClick = { onSelect(cat) },
                label = { Text(cat.name.lowercase().replaceFirstChar { it.uppercase() }) },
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
    val themes = ThemeCatalog.byCategory(category)
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(themes) { def ->
            ThemeCard(
                name = def.name,
                selected = def.id == selectedThemeId,
                onClick = { onSelect(def.id) },
                onLongPress = { onPreview(def.id) },
                preview = { ThemePreview(definition = def, dark = false) },
            )
        }
    }
}

@Composable
private fun ThemeCard(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    preview: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        ),
        border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp)),
            ) {
                preview()
            }
            Text(
                text = name,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun ThemePreview(definition: com.nemotex.app.data.theme.ThemeDefinition, dark: Boolean) {
    val colors = if (dark) definition.darkColors else definition.lightColors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.background),
    ) {
        // Simple preview: background + primary accent bar
        Box(
            modifier = Modifier
                .fillMaxWidth(0.6f)
                .height(8.dp)
                .background(colors.primary)
                .align(Alignment.Center),
        )
    }
}

@Composable
private fun AppScreenPreview(definition: com.nemotex.app.data.theme.ThemeDefinition, dark: Boolean) {
    val colors = if (dark) definition.darkColors else definition.lightColors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.background)
            .padding(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .background(colors.primary, RoundedCornerShape(4.dp)),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.7f)
                .height(12.dp)
                .background(colors.onBackground.copy(alpha = 0.3f), RoundedCornerShape(4.dp)),
        )
    }
}

@Composable
private fun SettingsCard(state: ThemeViewModel.ThemeUiState, viewModel: ThemeViewModel) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Settings", style = MaterialTheme.typography.titleMedium)
            // Mode row
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.nemotex.app.data.theme.ThemeMode.values().forEach { m ->
                    FilterChip(
                        selected = state.draftMode == m,
                        onClick = { viewModel.onModeChange(m) },
                        label = { Text(m.name.lowercase().replaceFirstChar { it.uppercase() }) },
                    )
                }
            }
            // Animation intensity
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.nemotex.app.data.theme.AnimationIntensity.values().forEach { a ->
                    FilterChip(
                        selected = state.draftAnimation == a,
                        onClick = { viewModel.onAnimationChange(a) },
                        label = { Text(a.name.lowercase().replaceFirstChar { it.uppercase() }) },
                    )
                }
            }
            // Reduced motion
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Switch(
                    checked = state.draftReducedMotion,
                    onCheckedChange = viewModel::onReducedMotionChange,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Reduced motion")
            }
            // Battery saving
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Switch(
                    checked = state.draftBatterySaving,
                    onCheckedChange = viewModel::onBatterySavingChange,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Battery saving")
            }
        }
    }
}

@Composable
private fun WallpaperCard(
    state: ThemeViewModel.ThemeUiState,
    viewModel: ThemeViewModel,
    onImport: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Wallpaper", style = MaterialTheme.typography.titleMedium)
            state.wallpapers.forEach { w ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val bmp = remember(w.id) {
                        try {
                            val f = java.io.File(w.path)
                            if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
                        } catch (e: Exception) { null }
                    }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = w.name,
                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.Gray),
                        )
                    }
                    Text(w.name, modifier = Modifier.weight(1f))
                    TextButton(onClick = { viewModel.deleteWallpaper(w.id) }) { Text("Delete") }
                }
            }
            androidx.compose.material3.OutlinedButton(onClick = onImport) { Text("Import wallpaper") }
            TextButton(onClick = { viewModel.showWallpaperLibrary(true) }) { Text("Library") }
        }
    }
}

@Composable
private fun WallpaperLibraryDialog(
    state: ThemeViewModel.ThemeUiState,
    viewModel: ThemeViewModel,
    themeController: ThemeController,
    onImport: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { viewModel.showWallpaperLibrary(false) },
        title = { Text("Wallpaper library") },
        text = {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.wallpapers) { w ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val bmp = remember(w.id) {
                            try {
                                val f = java.io.File(w.path)
                                if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
                            } catch (e: Exception) { null }
                        }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = w.name,
                                modifier = Modifier
                                    .size(80.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { viewModel.selectWallpaperForDraft(w.id) },
                                contentScale = ContentScale.Crop,
                            )
                        }
                        Text(w.name, style = MaterialTheme.typography.labelSmall)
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
private fun PresetCard(
    state: ThemeViewModel.ThemeUiState,
    viewModel: ThemeViewModel,
    onImport: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Presets", style = MaterialTheme.typography.titleMedium)
            state.presets.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(p.name, modifier = Modifier.weight(1f))
                    TextButton(onClick = { viewModel.exportPreset(p.id) }) { Text("Export") }
                    TextButton(onClick = { viewModel.sharePreset(p.id) }) { Text("Share") }
                    TextButton(onClick = { viewModel.startRename(p.id, p.name) }) { Text("Rename") }
                    TextButton(onClick = { viewModel.deletePreset(p.id) }) { Text("Delete") }
                }
            }
            androidx.compose.material3.OutlinedButton(onClick = onImport) { Text("Import preset") }
        }
    }
}
