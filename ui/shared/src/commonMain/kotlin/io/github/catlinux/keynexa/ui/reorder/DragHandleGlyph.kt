@file:Suppress("MagicNumber")

package io.github.catlinux.keynexa.ui.reorder

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val GlyphSize = 24.dp

/** The six dots of the handle as fractions of its box: two columns and three rows. */
private val COLUMN_X = floatArrayOf(0.375f, 0.625f)
private val ROW_Y = floatArrayOf(0.25f, 0.5f, 0.75f)
private const val DOT_RADIUS = 1f / 12f

/** The standard six-dot drag handle, drawn because the extended Material icons are not available. */
@Composable
fun DragHandleGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(GlyphSize)) {
        val radius = size.minDimension * DOT_RADIUS
        COLUMN_X.forEach { x ->
            ROW_Y.forEach { y ->
                drawCircle(color, radius, Offset(x * size.width, y * size.height))
            }
        }
    }
}
