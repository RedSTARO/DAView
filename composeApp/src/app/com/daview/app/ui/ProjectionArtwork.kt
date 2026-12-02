@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.daview.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Original, unlettered spot-colour print for a cover without a still. Not a pretend movie poster. */
@Composable
internal fun ProjectionArtwork(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    // Fixed inks belong to the illustration only. No UI label or control relies on them.
    val ground = colors.onPrimaryFixed
    val violet = colors.onPrimaryFixedVariant
    val lilac = colors.primaryFixedDim
    val paper = colors.primaryFixed
    val gold = colors.tertiaryFixedDim
    val light = colors.tertiaryFixed
    val reel = MaterialShapes.Cookie9Sided.toPath()
    Canvas(modifier) {
        drawRect(ground)
        val scale = minOf(size.width / 420f, size.height / 252f)
        if (scale <= 0f) return@Canvas
        // The projector stays in frame. Its light and the auditorium extend to the edge
        // even on a very tall or wide crop; none of the artwork dictates the card height.
        val right = 210f + size.width / (2f * scale)
        val bottom = 126f + size.height / (2f * scale)
        withTransform({
            translate(size.width / 2 - 210f * scale, size.height / 2 - 126f * scale)
            scale(scale, scale, Offset.Zero)
        }) {
            drawCircle(violet, 172f, Offset(32f, 215f))
            drawCircle(lilac.copy(alpha = 0.26f), 186f, Offset(32f, 215f), style = Stroke(1f))
            drawCircle(lilac.copy(alpha = 0.18f), 194f, Offset(32f, 215f), style = Stroke(1f))

            val throwLength = right - 267f
            drawPath(polygon(Offset(263f, 148f), Offset(right, 148f - 0.76f * throwLength),
                Offset(right, 170f + 0.35f * throwLength), Offset(263f, 170f)), gold)
            drawPath(polygon(Offset(263f, 153f), Offset(right, 148f - 0.48f * throwLength),
                Offset(right, 170f + 0.35f * throwLength), Offset(263f, 170f)), light)
            drawRect(violet, Offset(-right, 226f), Size(2 * right, (bottom - 226f).coerceAtLeast(0f)))
            drawOval(ground, Offset(50f, 215f), Size(218f, 21f))

            // Reel arms, cast feet and the lens barrel are separate silhouettes, as on a 16 mm projector.
            drawLine(lilac, Offset(116f, 83f), Offset(150f, 151f), 12f, StrokeCap.Round)
            drawLine(lilac, Offset(209f, 76f), Offset(190f, 154f), 12f, StrokeCap.Round)
            drawPath(polygon(Offset(121f, 188f), Offset(142f, 188f), Offset(120f, 220f), Offset(105f, 220f)), lilac)
            drawPath(polygon(Offset(197f, 190f), Offset(215f, 190f), Offset(229f, 220f), Offset(214f, 220f)), lilac)
            drawRoundRect(paper, Offset(108f, 134f), Size(126f, 66f), CornerRadius(14f))
            drawRoundRect(lilac, Offset(97f, 144f), Size(49f, 49f), CornerRadius(12f))
            drawCircle(ground, 13f, Offset(121f, 168f))
            drawCircle(gold, 5f, Offset(121f, 168f))
            repeat(3) { i -> drawLine(violet, Offset(162f, 154f + i * 8), Offset(191f, 154f + i * 8), 3f, StrokeCap.Round) }
            drawRect(lilac, Offset(229f, 148f), Size(24f, 22f))
            drawPath(polygon(Offset(248f, 146f), Offset(264f, 139f), Offset(264f, 178f), Offset(248f, 172f)), paper)
            drawRoundRect(gold, Offset(261f, 139f), Size(8f, 39f), CornerRadius(3f))

            drawCircle(ground, 47f, Offset(120f, 91f))
            drawCircle(gold, 43f, Offset(120f, 91f))
            reelHoles(Offset(120f, 91f), 43f, ground)
            // A scalloped Material silhouette gives the foreground reel a different rhythm.
            val bounds = reel.getBounds()
            withTransform({
                translate(202f, 77f)
                scale(99f / bounds.width, 99f / bounds.height, Offset.Zero)
                translate(-bounds.center.x, -bounds.center.y)
            }) { drawPath(reel, paper) }
            reelHoles(Offset(202f, 77f), 46f, violet)
        }
    }
}

private fun polygon(a: Offset, b: Offset, c: Offset, d: Offset) = Path().apply {
    moveTo(a.x, a.y)
    lineTo(b.x, b.y)
    lineTo(c.x, c.y)
    lineTo(d.x, d.y)
    close()
}

private fun DrawScope.reelHoles(center: Offset, radius: Float, ink: Color) {
    repeat(5) { i ->
        val angle = i * 2 * PI / 5 - PI / 2
        drawCircle(ink, radius * 0.19f, center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (radius * 0.58f))
    }
    drawCircle(ink, radius * 0.1f, center)
}
