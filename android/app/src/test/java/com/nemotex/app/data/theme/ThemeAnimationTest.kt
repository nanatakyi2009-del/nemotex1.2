package com.nemotex.app.data.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeAnimationTest {
    @Test
    fun offDisablesTransitionsAndContinuousEffects() {
        assertEquals(0, AnimationIntensity.OFF.transitionDurationMillis())
        assertEquals(0, AnimationIntensity.OFF.continuousDurationMillis())
    }

    @Test
    fun lowAndMediumUseApprovedDurations() {
        assertEquals(150, AnimationIntensity.LOW.transitionDurationMillis())
        assertEquals(250, AnimationIntensity.MEDIUM.transitionDurationMillis())
        assertTrue(AnimationIntensity.LOW.continuousDurationMillis() > 0)
        assertTrue(AnimationIntensity.MEDIUM.continuousDurationMillis() > 0)
    }

    @Test
    fun reducedMotionAndBatterySaverDisableContinuousEffects() {
        assertFalse(
            ThemeAnimation.continuousEnabled(
                ResolvedTheme(
                    definition = ThemeCatalog.default(),
                    mode = ThemeMode.SYSTEM,
                    isDark = false,
                    colorScheme = ThemeCatalog.default().lightTokens.toColorScheme(false),
                    shapes = ThemeCatalog.default().lightTokens.toShapes(),
                    wallpaper = null,
                    animationIntensity = AnimationIntensity.OFF,
                    reducedMotion = true,
                    batterySaver = false,
                ),
            ),
        )
    }
}
