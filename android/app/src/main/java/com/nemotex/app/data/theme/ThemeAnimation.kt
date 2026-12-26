package com.nemotex.app.data.theme

object ThemeAnimation {
    const val OFF_TRANSITION_MS = 0
    const val LOW_TRANSITION_MS = 150
    const val MEDIUM_TRANSITION_MS = 300

    const val LOW_CONTINUOUS_MS = 8000
    const val MEDIUM_CONTINUOUS_MS = 4000

    fun transitionDurationMillis(intensity: AnimationIntensity): Int = when (intensity) {
        AnimationIntensity.OFF -> OFF_TRANSITION_MS
        AnimationIntensity.LOW -> LOW_TRANSITION_MS
        AnimationIntensity.MEDIUM -> MEDIUM_TRANSITION_MS
    }

    fun continuousDurationMillis(intensity: AnimationIntensity): Int = when (intensity) {
        AnimationIntensity.OFF -> 0
        AnimationIntensity.LOW -> LOW_CONTINUOUS_MS
        AnimationIntensity.MEDIUM -> MEDIUM_CONTINUOUS_MS
    }

    fun continuousEnabled(resolvedTheme: ResolvedTheme): Boolean {
        return resolvedTheme.animationIntensity != AnimationIntensity.OFF &&
            !resolvedTheme.reducedMotion &&
            !resolvedTheme.batterySaver
    }
}

fun AnimationIntensity.transitionDurationMillis(): Int =
    ThemeAnimation.transitionDurationMillis(this)

fun AnimationIntensity.durationMillis(): Int = transitionDurationMillis()

fun AnimationIntensity.continuousDurationMillis(): Int =
    ThemeAnimation.continuousDurationMillis(this)
