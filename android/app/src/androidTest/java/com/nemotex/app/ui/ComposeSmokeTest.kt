package com.nemotex.app.ui

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.nemotex.app.ui.theme.NemotexTheme
import org.junit.Rule
import org.junit.Test

/**
 * Small on-device test that proves the Compose UI test runner works.
 * Feature UI tests come in later milestones.
 */
class ComposeSmokeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themeRendersContent() {
        composeRule.setContent {
            NemotexTheme {
                Text(text = "NEMOTEX")
            }
        }

        composeRule.onNodeWithText("NEMOTEX").assertIsDisplayed()
    }
}
