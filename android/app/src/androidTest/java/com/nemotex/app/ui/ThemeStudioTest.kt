package com.nemotex.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.nemotex.app.data.theme.ThemeController
import com.nemotex.app.data.theme.ThemePreferencesStore
import com.nemotex.app.data.theme.WallpaperManager
import com.nemotex.app.feature.theme.ThemeScreen
import com.nemotex.app.ui.theme.NemotexTheme
import org.junit.Rule
import org.junit.Test

class ThemeStudioTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themeStudioRendersCategoriesAndActions() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val controller = ThemeController(
            ThemePreferencesStore(context),
            WallpaperManager(context),
            context,
        )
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
}
