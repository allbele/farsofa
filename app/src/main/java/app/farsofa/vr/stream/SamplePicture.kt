// SPDX-License-Identifier: AGPL-3.0-only

package app.farsofa.vr.stream

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.Surface
import app.farsofa.vr.core.Diagnostics
import kotlin.math.floor
import kotlin.math.sin

/**
 * A moving picture of our own, drawn where a console's video would be, so the screen and its
 * controls can be tried by someone who has no console at hand. It draws on a thread of its own and
 * must be stopped before the surface goes away.
 */
class SamplePicture(private val surface: Surface, private val caption: String) {
    @Volatile private var running = false

    /** While true nothing is drawn; the headset is off the player's head or the app is in the background. */
    @Volatile var paused = false

    private var thread: Thread? = null
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()

    fun start() {
        if (running) return
        running = true
        thread = Thread({
            val began = SystemClock.uptimeMillis()
            while (running) {
                if (!paused && surface.isValid) {
                    try {
                        val canvas = surface.lockHardwareCanvas()
                        try {
                            canvas.scale(canvas.width / WIDTH, canvas.height / HEIGHT)
                            draw(canvas, (SystemClock.uptimeMillis() - began) / 1000f)
                        } finally {
                            surface.unlockCanvasAndPost(canvas)
                        }
                    } catch (e: Exception) {
                        // The surface went away under us, or refuses a canvas: there is nothing more to draw.
                        Diagnostics.event("sample picture stopped: $e")
                        running = false
                    }
                }
                try {
                    Thread.sleep(FRAME_MS)
                } catch (e: InterruptedException) {
                    break
                }
            }
        }, "farsofa-sample").also { it.start() }
    }

    /** Returns once the thread no longer touches the surface, or after a short wait if it is held up. */
    fun stop() {
        running = false
        val worker = thread ?: return
        thread = null
        worker.interrupt()
        try {
            worker.join(STOP_WAIT_MS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun draw(canvas: Canvas, seconds: Float) {
        // Sky, a lighter band at the horizon, and the sand below.
        fill.color = SKY
        canvas.drawRect(0f, 0f, WIDTH, 352f, fill)
        fill.color = HORIZON
        canvas.drawRect(0f, 352f, WIDTH, 598f, fill)
        fill.color = SAND
        canvas.drawRect(0f, 598f, WIDTH, HEIGHT, fill)
        fill.color = MOON
        canvas.drawCircle(1515f, 267f + 6f * sin(seconds * 0.4f), 136f, fill)

        hills(canvas, 720f, 70f, 280f, seconds * 30f, FAR_HILLS)
        hills(canvas, 880f, 55f, 360f, seconds * 70f + 500f, NEAR_HILLS)

        // The runner stays in place and the world slides past: one platform every hop.
        val travelled = seconds / HOP_SECONDS
        val hop = floor(travelled).toInt()
        val within = travelled - hop
        val scroll = travelled * SPACING

        for (index in hop - 3..hop + 5) {
            val centre = RUNNER_X + index * SPACING - scroll
            val top = platformTop(index)
            fill.color = PLATFORM
            canvas.drawRoundRect(centre - 150f, top, centre + 150f, top + 118f, 28f, 28f, fill)
            fill.color = GRASS
            canvas.drawRoundRect(centre - 150f, top, centre + 150f, top + 36f, 18f, 18f, fill)

            // A coin hangs at the top of each jump until the runner reaches it.
            if (index > hop || (index == hop && within < 0.5f)) {
                val coinX = centre + SPACING / 2f
                val coinY = (top + platformTop(index + 1)) / 2f - HOP_HEIGHT - 70f + 5f * sin(seconds * 3f + index)
                fill.color = COIN
                canvas.drawCircle(coinX, coinY, 26f, fill)
                fill.color = COIN_CENTRE
                canvas.drawCircle(coinX, coinY, 12f, fill)
            }
        }

        val from = platformTop(hop)
        val to = platformTop(hop + 1)
        val feet = from + (to - from) * within - 4f * HOP_HEIGHT * within * (1f - within)
        val lean = (within - 0.5f) * 30f
        fill.color = CAPE
        path.rewind()
        path.moveTo(RUNNER_X - 30f, feet - 95f)
        path.lineTo(RUNNER_X - 105f, feet - 25f + lean)
        path.lineTo(RUNNER_X - 30f, feet - 20f)
        path.close()
        canvas.drawPath(path, fill)
        fill.color = RUNNER
        canvas.drawRoundRect(RUNNER_X - 40f, feet - 100f, RUNNER_X + 40f, feet, 30f, 30f, fill)
        fill.color = FACE
        canvas.drawCircle(RUNNER_X + 6f, feet - 128f, 40f, fill)

        // What a game would show on top: energy on the left, the coins taken on the right.
        for (pill in 0 until 6) {
            fill.color = if (pill < 4) PILL else PILL_EMPTY
            val left = 75f + pill * 75f
            canvas.drawRoundRect(left, 68f, left + 62f, 92f, 12f, 12f, fill)
        }
        fill.color = COUNTER
        canvas.drawRoundRect(1630f, 53f, 1852f, 115f, 31f, 31f, fill)
        fill.color = COIN
        canvas.drawCircle(1670f, 84f, 16f, fill)
        text.color = PILL
        text.textSize = 38f
        val taken = hop + if (within >= 0.5f) 1 else 0
        canvas.drawText(taken.toString(), 1770f, 97f, text)

        text.color = CAPTION
        text.textSize = 34f
        canvas.drawText(caption, WIDTH / 2f, HEIGHT - 44f, text)
    }

    /** A rolling line of hills from [base], drifting left as [shift] grows. */
    private fun hills(canvas: Canvas, base: Float, rise: Float, length: Float, shift: Float, colour: Int) {
        path.rewind()
        path.moveTo(0f, HEIGHT)
        var x = 0f
        while (x <= WIDTH) {
            path.lineTo(x, base - rise * sin((x + shift) / length))
            x += 40f
        }
        path.lineTo(WIDTH, HEIGHT)
        path.close()
        fill.color = colour
        canvas.drawPath(path, fill)
    }

    private fun platformTop(index: Int): Float = 660f + TOPS[Math.floorMod(index, TOPS.size)]

    private companion object {
        const val WIDTH = 1920f
        const val HEIGHT = 1080f
        const val FRAME_MS = 16L
        const val STOP_WAIT_MS = 1000L

        const val RUNNER_X = 640f
        const val SPACING = 480f
        const val HOP_SECONDS = 1.6f
        const val HOP_HEIGHT = 150f
        val TOPS = floatArrayOf(0f, -90f, -40f, -130f, -60f, 20f)

        const val SKY = 0xFF2545A8.toInt()
        const val HORIZON = 0xFF476CD6.toInt()
        const val SAND = 0xFFEBA971.toInt()
        const val MOON = 0xFFEADFC3.toInt()
        const val FAR_HILLS = 0xFF364BA6.toInt()
        const val NEAR_HILLS = 0xFF2A3C88.toInt()
        const val PLATFORM = 0xFF1C255C.toInt()
        const val GRASS = 0xFF57BF98.toInt()
        const val COIN = 0xFFEAC45C.toInt()
        const val COIN_CENTRE = 0xFFD9A63A.toInt()
        const val RUNNER = 0xFFDE623B.toInt()
        const val CAPE = 0xFFB5482A.toInt()
        const val FACE = 0xFFEAD0C3.toInt()
        const val PILL = 0xFFE4E0DA.toInt()
        const val PILL_EMPTY = 0x66E4E0DA
        const val COUNTER = 0xFF162A66.toInt()
        const val CAPTION = 0xCCFFFFFF.toInt()
    }
}
