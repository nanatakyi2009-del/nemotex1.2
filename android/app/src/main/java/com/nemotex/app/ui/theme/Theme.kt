package com.nemotex.app.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.nemotex.app.data.theme.AnimationIntensity
import com.nemotex.app.data.theme.ResolvedTheme
import com.nemotex.app.data.theme.ThemeAnimation
import com.nemotex.app.data.theme.WallpaperManager

@Composable
fun NemotexTheme(
    resolvedTheme: ResolvedTheme? = null,
    content: @Composable () -> Unit,
) {
    val colorScheme = resolvedTheme?.colorScheme ?: run {
        androidx.compose.material3.darkColorScheme(
            primary = NemotexCoral,
            onPrimary = NemotexNavyDeep,
            primaryContainer = NemotexNavySurface,
            onPrimaryContainer = NemotexMist,
            secondary = NemotexTurquoise,
            onSecondary = NemotexNavyDeep,
            secondaryContainer = NemotexNavySurface,
            onSecondaryContainer = NemotexMist,
            background = NemotexNavy,
            onBackground = NemotexMist,
            surface = NemotexNavySurface,
            onSurface = NemotexMist,
            surfaceVariant = NemotexNavySurface,
            onSurfaceVariant = NemotexSlate,
            outline = NemotexSlate,
            outlineVariant = NemotexSlate,
            error = NemotexError,
            onError = NemotexNavyDeep,
        )
    }
    val shapes = resolvedTheme?.shapes ?: MaterialTheme.shapes
    val intensity = resolvedTheme?.animationIntensity ?: AnimationIntensity.MEDIUM
    val transitionMs = com.nemotex.app.data.theme.ThemeAnimation.transitionDurationMillis(intensity)
    val context = LocalContext.current
    val wallpaperManager = remember { WallpaperManager(context) }
    val wallpaperAsset = resolvedTheme?.wallpaper

    val bitmap by produceState<android.graphics.Bitmap?>(
        initialValue = null,
        key1 = wallpaperAsset?.id,
        key2 = wallpaperAsset?.fileName,
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            wallpaperAsset?.let { asset ->
                runCatching { wallpaperManager.loadBitmap(asset, 1280) }.getOrNull()
            }
        }
    }

    // Track app visibility to pause continuous effects.
    var isVisible by remember { mutableStateOf(true) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isVisible = true
                Lifecycle.Event.ON_PAUSE -> isVisible = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val continuousEnabled = resolvedTheme != null &&
        ThemeAnimation.continuousEnabled(resolvedTheme) && isVisible

    val wallpaperBitmap = bitmap
    val scrimColor by animateColorAsState(
        targetValue = if (wallpaperBitmap != null) Color(0x66000000) else Color.Transparent,
        animationSpec = tween(durationMillis = transitionMs.coerceAtLeast(1)),
        label = "wallpaperScrim",
    )

    MaterialTheme(
        colorScheme = colorScheme,
        typography = NemotexTypography,
        shapes = shapes,
        content = {
            Box(modifier = Modifier.fillMaxSize()) {
                if (wallpaperBitmap != null) {
                    Image(
                        bitmap = wallpaperBitmap.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(scrimColor),
                    )
                }

                if (continuousEnabled) {
                    val transition = rememberInfiniteTransition(label = "themeContinuous")
                    val phase by transition.animateFloat(
                        initialValue = 0f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(
                                durationMillis = com.nemotex.app.data.theme.ThemeAnimation.continuousDurationMillis(intensity).coerceAtLeast(1),
                                easing = LinearEasing,
                            ),
                            repeatMode = RepeatMode.Restart,
                        ),
                        label = "themePhase",
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.06f * phase),
                                        Color.Transparent,
                                    ),
                                ),
                            ),
                    )
                }

                content()
            }
        },
    )
}
