package com.nemotex.app.ui.brand

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nemotex.app.data.remote.AvatarConfigDto
import com.nemotex.app.data.remote.PetConfigDto
import com.nemotex.app.data.studio.CustomizationOptions
import com.nemotex.app.ui.theme.NemotexCoral
import com.nemotex.app.ui.theme.NemotexMist
import com.nemotex.app.ui.theme.NemotexNavyDeep
import com.nemotex.app.ui.theme.NemotexNavySurface
import com.nemotex.app.ui.theme.NemotexTurquoise

private val Plum = Color(0xFF6A4C93)
private val Gold = Color(0xFFF2C14E)
private val Lilac = Color(0xFFB79CFF)
private val Cream = Color(0xFFFFF1D6)

private fun paletteColor(name: String): Color = when (name) {
    "navy" -> NemotexNavySurface
    "coral" -> NemotexCoral
    "turquoise" -> NemotexTurquoise
    "mist" -> NemotexMist
    "plum" -> Plum
    "gold" -> Gold
    "lilac" -> Lilac
    else -> NemotexTurquoise
}

/** Draws one pixel on a 12 x 12 grid. */
private class PixelGrid(private val canvas: androidx.compose.ui.graphics.drawscope.DrawScope) {
    private val cell = canvas.size.width / 12f

    fun block(col: Int, row: Int, color: Color) {
        if (col !in 0..11 || row !in 0..11) return
        canvas.drawRect(
            color = color,
            topLeft = Offset(col * cell, row * cell),
            size = Size(cell, cell),
        )
    }

    fun fill(cols: IntRange, rows: IntRange, color: Color) {
        for (row in rows) for (col in cols) block(col, row, color)
    }
}

/**
 * Pixel-art avatar from the Phase 8 studio. Null shows the default avatar.
 * Drawn on a 12 x 12 grid so the picture stays sharp at any size.
 */
@Composable
fun PixelAvatar(
    config: AvatarConfigDto?,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
) {
    val avatar = config ?: CustomizationOptions.defaultAvatar
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(percent = 26))
            .background(paletteColor(avatar.background)),
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val grid = PixelGrid(this)
            val body = paletteColor(avatar.body)
            val dark = NemotexNavyDeep

            // Head and shoulders.
            grid.fill(3..8, 2..2, body)
            grid.fill(2..9, 3..8, body)

            // Mouth.
            grid.fill(5..6, 7..7, dark)

            // Eyes.
            when (avatar.eyes) {
                "wide" -> {
                    grid.fill(3..4, 5..6, dark)
                    grid.fill(7..8, 5..6, dark)
                }
                "sleepy" -> {
                    grid.fill(3..4, 6..6, dark)
                    grid.fill(7..8, 6..6, dark)
                }
                "happy" -> {
                    grid.block(3, 6, dark)
                    grid.block(4, 5, dark)
                    grid.block(5, 6, dark)
                    grid.block(6, 6, dark)
                    grid.block(7, 5, dark)
                    grid.block(8, 6, dark)
                }
                "star" -> {
                    grid.block(4, 4, dark)
                    grid.block(4, 6, dark)
                    grid.block(3, 5, dark)
                    grid.block(5, 5, dark)
                    grid.block(7, 4, dark)
                    grid.block(7, 6, dark)
                    grid.block(6, 5, dark)
                    grid.block(8, 5, dark)
                }
                else -> {
                    grid.block(4, 5, dark)
                    grid.block(7, 5, dark)
                }
            }

            // Accessories.
            when (avatar.accessory) {
                "hat" -> {
                    grid.fill(3..8, 2..2, Gold)
                    grid.fill(4..7, 1..1, Gold)
                }
                "glasses" -> {
                    grid.fill(3..5, 4..4, dark)
                    grid.fill(6..8, 4..4, dark)
                    grid.block(3, 5, dark)
                    grid.block(5, 5, dark)
                    grid.block(6, 5, dark)
                    grid.block(8, 5, dark)
                }
                "headphones" -> {
                    grid.fill(4..7, 1..1, dark)
                    grid.fill(1..1, 5..6, NemotexCoral)
                    grid.fill(10..10, 5..6, NemotexCoral)
                }
                "crown" -> {
                    grid.fill(4..7, 2..2, Gold)
                    grid.block(4, 1, Gold)
                    grid.block(6, 1, Gold)
                    grid.block(7, 1, Gold)
                }
            }
        }
    }
}

/**
 * Pixel-art pet from the Phase 8 studio. Draws nothing when pet is null.
 * The pet sits on a light plate so a navy pet stays visible on dark screens.
 */
@Composable
fun PixelPet(
    pet: PetConfigDto?,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
) {
    if (pet == null) return
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(percent = 24))
            .background(NemotexMist),
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val grid = PixelGrid(this)
            val body = paletteColor(pet.color)
            val dark = if (pet.color == "navy") NemotexMist else NemotexNavyDeep

            when (pet.species) {
                "dog" -> {
                    grid.fill(2..2, 4..5, body)
                    grid.fill(9..9, 4..5, body)
                    grid.fill(3..8, 4..7, body)
                    grid.fill(4..7, 8..10, body)
                    grid.fill(5..5, 5..5, dark)
                    grid.fill(7..7, 5..5, dark)
                    grid.fill(5..6, 7..7, dark)
                }
                "bunny" -> {
                    grid.fill(4..4, 1..3, body)
                    grid.fill(7..7, 1..3, body)
                    grid.fill(3..8, 4..7, body)
                    grid.fill(4..7, 8..10, body)
                    grid.fill(5..5, 5..5, dark)
                    grid.fill(7..7, 5..5, dark)
                    grid.fill(5..6, 7..7, dark)
                }
                "bot" -> {
                    grid.block(6, 1, body)
                    grid.block(6, 2, body)
                    grid.fill(2..9, 3..7, body)
                    grid.fill(4..7, 8..9, body)
                    grid.fill(4..4, 5..5, dark)
                    grid.fill(7..7, 5..5, dark)
                    grid.fill(5..6, 6..6, dark)
                }
                "dragon" -> {
                    grid.fill(3..3, 2..2, Gold)
                    grid.fill(8..8, 2..2, Gold)
                    grid.fill(1..2, 4..5, body)
                    grid.fill(9..10, 4..5, body)
                    grid.fill(3..8, 3..7, body)
                    grid.fill(4..7, 8..10, body)
                    grid.fill(5..5, 5..5, dark)
                    grid.fill(7..7, 5..5, dark)
                    grid.fill(5..6, 7..7, dark)
                }
                else -> {
                    // cat
                    grid.fill(3..4, 2..3, body)
                    grid.fill(7..8, 2..3, body)
                    grid.fill(3..8, 4..7, body)
                    grid.fill(4..7, 8..10, body)
                    grid.fill(9..9, 8..9, body)
                    grid.fill(5..5, 5..5, dark)
                    grid.fill(7..7, 5..5, dark)
                    grid.fill(5..6, 7..7, dark)
                }
            }

            when (pet.accessory) {
                "bow" -> {
                    grid.fill(8..9, 3..4, NemotexCoral)
                    grid.block(8, 4, Cream)
                }
                "scarf" -> grid.fill(3..8, 8..8, NemotexCoral)
                "sparkle" -> {
                    grid.block(2, 2, Gold)
                    grid.block(1, 2, Gold)
                    grid.block(3, 2, Gold)
                    grid.block(2, 1, Gold)
                    grid.block(2, 3, Gold)
                    grid.block(10, 8, Gold)
                }
            }
        }
    }
}
