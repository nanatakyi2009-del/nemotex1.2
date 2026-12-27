package com.nemotex.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.nemotex.app.data.theme.CustomThemePreset
import com.nemotex.app.data.theme.ThemeController
import com.nemotex.app.data.theme.ThemeMode
import com.nemotex.app.data.theme.ThemePreferences
import com.nemotex.app.data.theme.ThemePreferencesStore
import com.nemotex.app.data.theme.WallpaperAsset
import com.nemotex.app.data.theme.WallpaperManager
import com.nemotex.app.data.theme.AnimationIntensity
import com.nemotex.app.feature.theme.ThemeScreen
import com.nemotex.app.ui.theme.NemotexTheme
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Base64
import java.util.UUID

class ThemeStudioTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val validWebp: ByteArray = Base64.getDecoder().decode(
        "UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA",
    )

    private fun newController(): ThemeController {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.getSharedPreferences("nemotex_theme", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
        File(context.filesDir, "themes").deleteRecursively()
        return ThemeController(
            ThemePreferencesStore(context),
            WallpaperManager(context),
            context,
        )
    }

    private fun seedPresetWithWallpaper(controller: ThemeController) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val wallId = UUID.randomUUID().toString()
        val dir = File(context.filesDir, "themes/wallpapers").apply { mkdirs() }
        File(dir, "$wallId.webp").writeBytes(validWebp)
        val asset = WallpaperAsset(
            id = wallId,
            fileName = "$wallId.webp",
            format = "webp",
            width = 1,
            height = 1,
        )
        val preset = CustomThemePreset(
            id = UUID.randomUUID().toString(),
            name = "UI Preset",
            baseThemeId = "fantasy",
            mode = ThemeMode.LIGHT,
            animationIntensity = AnimationIntensity.MEDIUM,
            wallpaperId = wallId,
            createdAt = 1L,
            updatedAt = 1L,
        )
        controller.saveWallpapers(listOf(asset))
        controller.savePresets(listOf(preset))
        controller.savePreferences(ThemePreferences(selectedPresetId = preset.id, wallpaperId = wallId))
    }

    @Test
    fun themeStudioRendersCategoriesAndActions() {
        val controller = newController()
        composeRule.setContent {
            NemotexTheme {
                ThemeScreen(themeController = controller, onBack = {})
            }
        }

        composeRule.onNodeWithText("Theme Studio").assertIsDisplayed()
        composeRule.onAllNodesWithText("Featured").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("Apply").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Reset").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun themePreviewDialogCanBeCanceled() {
        val controller = newController()
        composeRule.setContent {
            NemotexTheme {
                ThemeScreen(themeController = controller, onBack = {})
            }
        }

        composeRule.onAllNodesWithText("Preview").onFirst().performClick()
        composeRule.onNodeWithText("Use this theme").assertIsDisplayed()
        composeRule.onNodeWithText("Close").performClick()
        composeRule.onNodeWithText("Use this theme").assertDoesNotExist()
    }

    @Test
    fun themePreviewDialogCanConfirmSelection() {
        val controller = newController()
        composeRule.setContent {
            NemotexTheme {
                ThemeScreen(themeController = controller, onBack = {})
            }
        }

        composeRule.onAllNodesWithText("Preview").onFirst().performClick()
        composeRule.onNodeWithText("Use this theme").performClick()
        composeRule.onNodeWithText("Use this theme").assertDoesNotExist()
    }

    @Test
    fun shareShowsPrivacyWarningAndCancelClosesIt() {
        val controller = newController()
        seedPresetWithWallpaper(controller)
        // Rebuild the controller after seeding so its state reflects stored data.
        val seeded = ThemeController(
            ThemePreferencesStore(ApplicationProvider.getApplicationContext()),
            WallpaperManager(ApplicationProvider.getApplicationContext()),
            ApplicationProvider.getApplicationContext(),
        )
        composeRule.setContent {
            NemotexTheme {
                ThemeScreen(themeController = seeded, onBack = {})
            }
        }

        composeRule.onNodeWithText("Share").performScrollTo().performClick()
        composeRule.onNodeWithText("Privacy warning").assertIsDisplayed()
        composeRule.onNodeWithText(
            "This preset includes a personal wallpaper image. Sharing or exporting it will include that image. Continue?",
        ).assertIsDisplayed()
        composeRule.onNode(hasText("Cancel") and hasAnyAncestor(isDialog())).performClick()
        composeRule.onNodeWithText("Privacy warning").assertDoesNotExist()
    }
}
