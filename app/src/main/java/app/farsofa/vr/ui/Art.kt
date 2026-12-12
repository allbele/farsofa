// SPDX-License-Identifier: AGPL-3.0-only

package app.farsofa.vr.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp

/** How a console's picture looks: lit when it is on, dark with a small moon at rest, outline only when out of reach. */
enum class SceneState { Ready, Standby, Absent }

/**
 * The little game scene as a console's thumbnail. It is drawn, not shipped as an image, so it stays
 * sharp at any size and adds nothing to the download.
 */
@Composable
fun ConsoleThumb(state: SceneState, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Canvas(modifier.aspectRatio(16f / 9f).clip(shape).background(Fs.deep)) {
        when (state) {
            SceneState.Ready -> drawScene()
            SceneState.Standby -> {
                drawRect(Color(0xFF141835))
                drawCircle(Fs.sand, size.width * 0.08f, Offset(size.width * 0.78f, size.height * 0.18f + size.width * 0.08f))
            }
            SceneState.Absent -> {
                val line = 2.dp.toPx()
                drawRoundRect(
                    Fs.line, Offset(line / 2, line / 2), Size(size.width - line, size.height - line),
                    CornerRadius(14.dp.toPx()), style = Stroke(line),
                )
            }
        }
    }
}

/** The scene on a 960 by 540 canvas, scaled to whatever space it is given. */
fun DrawScope.drawScene() {
    scale(size.width / 960f, size.height / 540f, Offset.Zero) { drawSceneRaw() }
}

private fun DrawScope.drawSceneRaw() {
    drawRect(Color(0xFF2545A8), Offset.Zero, Size(960f, 176f))
    drawRect(Color(0xFF476CD6), Offset(0f, 176f), Size(960f, 123f))
    drawRect(Color(0xFFEBA971), Offset(0f, 299f), Size(960f, 241f))
    drawCircle(Color(0xFFEADFC3), 68f, Offset(757f, 133f))

    val farHill = Path().apply {
        moveTo(0f, 540f); lineTo(0f, 360f)
        cubicTo(120f, 310f, 220f, 330f, 330f, 372f)
        cubicTo(440f, 414f, 560f, 420f, 700f, 360f)
        cubicTo(840f, 300f, 880f, 330f, 960f, 350f)
        lineTo(960f, 540f); close()
    }
    drawPath(farHill, Color(0xFF364BA6))
    val nearHill = Path().apply {
        moveTo(0f, 540f); lineTo(0f, 440f)
        cubicTo(140f, 400f, 260f, 450f, 400f, 462f)
        cubicTo(540f, 474f, 700f, 410f, 960f, 440f)
        lineTo(960f, 540f); close()
    }
    drawPath(nearHill, Color(0xFF2A3C88))

    for ((x, y) in listOf(60f to 330f, 300f to 285f, 540f to 310f, 780f to 265f)) {
        drawRoundRect(Color(0xFF1C255C), Offset(x, y), Size(150f, 59f), CornerRadius(14f))
        drawRoundRect(Color(0xFF57BF98), Offset(x, y), Size(150f, 18f), CornerRadius(9f))
    }
    drawCircle(Color(0xFFEAC45C), 13f, Offset(495f, 205f))
    drawCircle(Color(0xFFEAC45C), 13f, Offset(735f, 190f))

    // The runner, with a scrap of cape.
    val cape = Path().apply { moveTo(305f, 195f); lineTo(267f, 230f); lineTo(305f, 233f); close() }
    drawPath(cape, Color(0xFFB5482A))
    drawRoundRect(Color(0xFFDE623B), Offset(300f, 190f), Size(40f, 50f), CornerRadius(15f))
    drawCircle(Color(0xFFEAD0C3), 20f, Offset(323f, 176f))

    // Progress dashes in the corner, as in a game's life bar.
    for (i in 0 until 5) {
        drawRoundRect(Color(0xFFE4E0DA), Offset(38f + i * 37f, 34f), Size(31f, 12f), CornerRadius(6f), alpha = if (i == 4) 0.4f else 1f)
    }
}

/**
 * The welcome picture: the scene as a screen with a soft glow, and a person with a headset seen from
 * behind on a sofa. Simplified shapes, on a 560 by 520 canvas.
 */
@Composable
fun WelcomeIllustration(modifier: Modifier = Modifier) {
    Canvas(modifier.aspectRatio(560f / 520f)) {
        scale(size.width / 560f, size.height / 520f, Offset.Zero) {
            // The light the room sits in, then the floor.
            val cone = Path().apply { moveTo(70f, 520f); lineTo(130f, 300f); lineTo(430f, 300f); lineTo(490f, 520f); close() }
            drawPath(cone, Color(0xFF191D3D))
            drawOval(Color(0xFF1F2549), Offset(30f, 378f), Size(500f, 104f))

            // The screen's glow, then the screen itself.
            drawCircle(
                Brush.radialGradient(listOf(Color(0x597AA2FF), Color.Transparent), Offset(280f, 155f), 300f),
                300f, Offset(280f, 155f),
            )
            val frame = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(40f, 20f, 520f, 290f, CornerRadius(16f))) }
            clipPath(frame) {
                translate(40f, 20f) { scale(0.5f, 0.5f, Offset.Zero) { drawSceneRaw() } }
            }

            // The person from behind: head, headset band and strap, shoulders.
            val body = Color(0xFF4A5699)
            drawCircle(body, 34f, Offset(280f, 318f))
            drawRoundRect(Fs.cream, Offset(246f, 306f), Size(68f, 20f), CornerRadius(8f))
            drawRoundRect(Fs.cream, Offset(277f, 286f), Size(6f, 26f), CornerRadius(3f))
            val shoulders = Path().apply {
                moveTo(210f, 400f)
                cubicTo(210f, 360f, 240f, 344f, 280f, 344f)
                cubicTo(320f, 344f, 350f, 360f, 350f, 400f)
                close()
            }
            drawPath(shoulders, body)

            // The sofa: seat, three cushions, two arms.
            drawRoundRect(Color(0xFF2F3870), Offset(150f, 372f), Size(260f, 80f), CornerRadius(22f))
            val cushion = Color(0xFF3A4585)
            for (x in listOf(170f, 246f, 322f)) drawRoundRect(cushion, Offset(x, 356f), Size(72f, 44f), CornerRadius(14f))
            drawRoundRect(cushion, Offset(134f, 380f), Size(40f, 78f), CornerRadius(16f))
            drawRoundRect(cushion, Offset(386f, 380f), Size(40f, 78f), CornerRadius(16f))
        }
    }
}
