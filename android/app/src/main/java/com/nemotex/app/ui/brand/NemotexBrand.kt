package com.nemotex.app.ui.brand

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nemotex.app.ui.theme.NemotexCoral
import com.nemotex.app.ui.theme.NemotexTurquoise

/**
 * Pixel-art speech bubble symbol. Drawn on a 12 x 12 grid so the shape stays
 * sharp at any size and matches the application icon.
 */
@Composable
fun PixelBubble(
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val cell = this.size.width / 12f

        fun block(col: Int, row: Int, color: androidx.compose.ui.graphics.Color) {
            drawRect(
                color = color,
                topLeft = Offset(col * cell, row * cell),
                size = Size(cell, cell),
            )
        }

        // Bubble body
        for (col in 3..8) block(col, 2, NemotexTurquoise)
        for (row in 3..5) for (col in 2..9) block(col, row, NemotexTurquoise)
        for (col in 3..6) block(col, 6, NemotexTurquoise)
        // Tail
        block(3, 7, NemotexTurquoise)
        block(4, 8, NemotexTurquoise)
        // Coral dots inside the bubble
        block(4, 4, NemotexCoral)
        block(6, 4, NemotexCoral)
        block(8, 4, NemotexCoral)
    }
}

@Composable
fun NemotexWordmark(
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.displayLarge,
) {
    Text(text = "NEMOTEX", style = style, modifier = modifier)
}
