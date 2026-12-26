package com.nemotex.app.data.theme

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeViewModelPresetUpdateTest {
    @Test
    fun updatingOnePresetDoesNotModifyAnother() {
        val context = RuntimeEnvironment.getApplication()
        val controller = ThemeController(
            ThemePreferencesStore(context),
            WallpaperManager(context),
            context,
        )
        val viewModel = com.nemotex.app.feature.theme.ThemeViewModel(controller)

        viewModel.onPresetNameChange("Preset A")
        viewModel.saveAsPreset()
        val presetAId = viewModel.state.value.preferences.selectedPresetId
            ?: error("Preset A was not saved")

        viewModel.onPresetNameChange("Preset B")
        viewModel.saveAsPreset()
        val presetBId = viewModel.state.value.preferences.selectedPresetId
            ?: error("Preset B was not saved")

        val beforeUpdate = viewModel.state.value.presets.first { it.id == presetBId }

        viewModel.selectTheme("fantasy")
        viewModel.selectMode(ThemeMode.DARK)
        viewModel.selectIntensity(AnimationIntensity.LOW)
        viewModel.updatePreset(presetAId)

        val presetsAfter = viewModel.state.value.presets
        val presetA = presetsAfter.first { it.id == presetAId }
        val presetB = presetsAfter.first { it.id == presetBId }

        assertEquals("fantasy", presetA.baseThemeId)
        assertEquals(ThemeMode.DARK, presetA.mode)
        assertEquals(AnimationIntensity.LOW, presetA.animationIntensity)
        assertEquals(beforeUpdate.updatedAt, presetB.updatedAt)
        assertEquals(beforeUpdate.baseThemeId, presetB.baseThemeId)
        assertEquals(beforeUpdate.mode, presetB.mode)
        assertEquals(beforeUpdate.animationIntensity, presetB.animationIntensity)
    }
}