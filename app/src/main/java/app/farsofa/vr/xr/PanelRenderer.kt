// SPDX-License-Identifier: AGPL-3.0-only

package app.farsofa.vr.xr

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Surface
import androidx.core.content.res.ResourcesCompat
import app.farsofa.vr.R
import app.farsofa.vr.input.PadState
import java.util.Locale

/**
 * Draws the control bar and the resize handles onto the surfaces the compositor shows as layers.
 * Plain Canvas drawing: the app has no renderer of its own, and these panels change only on input.
 */
class PanelRenderer(private val context: Context) {
    // The typeface of the app's own screens, in the two weights the panels use. Should the font fail
    // to load, the system's stands in rather than leaving the panels without words.
    private val medium: Typeface = font(R.font.lexend_medium, "sans-serif-medium", Typeface.NORMAL)
    private val bold: Typeface = font(R.font.lexend_semibold, "sans-serif", Typeface.BOLD)

    private fun font(id: Int, fallback: String, style: Int): Typeface =
        try {
            ResourcesCompat.getFont(context, id)
        } catch (e: Exception) {
            null
        } ?: Typeface.create(fallback, style)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = medium
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val path = Path()
    private val softwareOnly = HashSet<Surface>()

    fun drawBar(
        surface: Surface,
        bar: ControlBar,
        presets: List<ScreenPreset>,
        layout: ScreenLayout,
        follow: Boolean,
        confirmingReset: Boolean,
        confirmingRest: Boolean,
        micOpen: Boolean,
        highlighted: BarItem?,
        pressed: Boolean,
        cursor: Pair<Float, Float>?,
    ) = draw(surface, Scene.BAR_PX_WIDTH, Scene.BAR_PX_HEIGHT) { canvas ->
        panel(canvas, 0f, 0f, Scene.BAR_PX_WIDTH.toFloat(), Scene.BAR_PX_HEIGHT.toFloat())

        // What each row is for, said once at its left end instead of over every button.
        val rows = intArrayOf(R.string.bar_row_screen, R.string.bar_row_adjust, R.string.bar_row_console)
        for (row in rows.indices) {
            val middle = ControlBar.BAR_TOPS[row] + ControlBar.BAR_ROW / 2f
            leftText(canvas, string(rows[row]), ControlBar.PADDING + 10f, middle, 27f, MUTED, ControlBar.LABEL - 22f)
        }

        // A stepper is one piece: its read-out and the two buttons that change it.
        for (readout in bar.readouts) {
            val whole = bar.stepperBox(readout)
            fill.color = CONTROL
            rect.set(whole.left, whole.top, whole.right, whole.bottom)
            canvas.drawRoundRect(rect, CORNER, CORNER, fill)
            val caption = string(if (readout.kind == BarReadout.Kind.SIZE) R.string.bar_size else R.string.bar_distance)
            val value = metres(if (readout.kind == BarReadout.Kind.SIZE) layout.width else layout.distance)
            val room = readout.box.right - readout.box.left - 34f
            leftText(canvas, caption, readout.box.left + 24f, readout.box.top + 40f, 24f, MUTED, room)
            leftText(canvas, value, readout.box.left + 24f, readout.box.top + 82f, 38f, TEXT, room, strong = true)
        }

        for (item in bar.items) {
            val action = item.action
            val isHighlighted = item == highlighted
            val down = isHighlighted && pressed
            when (action) {
                BarAction.ToggleCurve -> choice(
                    canvas, item.box, string(R.string.bar_shape_flat), string(R.string.bar_shape_curved), !layout.curved, isHighlighted, down,
                )
                BarAction.ToggleBackground -> choice(
                    canvas, item.box, string(R.string.bar_background_room), string(R.string.bar_background_dark), layout.passthrough, isHighlighted, down,
                )
                BarAction.ToggleMic -> choice(
                    canvas, item.box, string(R.string.mic_bar_muted), string(R.string.mic_bar_open), !micOpen, isHighlighted, down,
                )
                BarAction.ToggleFollow -> choice(
                    canvas, item.box, string(R.string.bar_position_fixed), string(R.string.bar_position_follow), !follow, isHighlighted, down,
                )
                else -> {
                    val isActive = action is BarAction.ApplyPreset && action.index == bar.activePreset
                    val quiet = action is BarAction.SavePreset || action is BarAction.RemovePreset || action == BarAction.ResetPresets
                    val confirming = (action == BarAction.ResetPresets && confirmingReset) || (action == BarAction.RestMode && confirmingRest)
                    val light = down || isActive || action == BarAction.Close
                    val background = when {
                        down -> ACCENT
                        confirming -> DANGER_DIM
                        isActive || action == BarAction.Close -> CREAM
                        isHighlighted -> CONTROL_HOVER
                        action is BarAction.Press -> CONSOLE
                        action == BarAction.Smaller || action == BarAction.Larger || action == BarAction.Closer || action == BarAction.Farther -> CONTROL_HOVER
                        // The quiet ones and disconnect have no body of their own until pointed at.
                        quiet || action == BarAction.Leave -> 0
                        else -> CONTROL
                    }
                    button(canvas, item.box, background, isHighlighted)
                    if (action == BarAction.Leave && !down) outline(canvas, item.box, if (isHighlighted) ACCENT else DANGER_LINE)
                    val ink = when {
                        light -> NIGHT
                        action == BarAction.Leave -> DANGER
                        quiet && !confirming && !isHighlighted -> MUTED
                        else -> TEXT
                    }
                    when (action) {
                        BarAction.RestMode -> label(
                            canvas, item.box, string(if (confirmingRest) R.string.bar_reset_confirm else R.string.rest_button), 27f, ink,
                        )
                        BarAction.Smaller, BarAction.Closer -> label(canvas, item.box, "−", 52f, ink)
                        BarAction.Larger, BarAction.Farther -> label(canvas, item.box, "+", 52f, ink)
                        BarAction.ResetPresets -> label(
                            canvas, item.box, string(if (confirmingReset) R.string.bar_reset_confirm else R.string.bar_reset_presets), 27f, ink,
                        )
                        is BarAction.SavePreset, is BarAction.RemovePreset -> label(canvas, item.box, title(action, presets), 27f, ink)
                        else -> label(canvas, item.box, title(action, presets), if (action is BarAction.ApplyPreset && bar.crowded) 27f else 32f, ink, strong = light)
                    }
                }
            }
        }

        if (cursor != null) cursor(canvas, cursor.first, cursor.second)
    }

    /** The passcode pad: what is being asked, how many digits are in, and the keys. */
    fun drawPin(surface: Surface, pad: PinPad, entered: Int, incorrect: Boolean, highlighted: BarItem?, pressed: Boolean, cursor: Pair<Float, Float>?) =
        draw(surface, Scene.BAR_PX_WIDTH, Scene.BAR_PX_HEIGHT) { canvas ->
            panel(canvas, 0f, 0f, Scene.BAR_PX_WIDTH.toFloat(), Scene.BAR_PX_HEIGHT.toFloat())

            val message = string(if (incorrect) R.string.stream_login_pin_incorrect else R.string.stream_login_pin_title)
            // The rings for the digits take the right end of the header.
            val room = pad.prompt.right - pad.prompt.left - 24f - PinPad.LENGTH * 64f - 40f
            leftText(canvas, message, pad.prompt.left + 12f, pad.prompt.centerY, 36f, if (incorrect) DANGER else TEXT, room, strong = true)
            // One ring per digit, filled as they are typed; the digits themselves are never shown.
            for (index in 0 until PinPad.LENGTH) {
                val x = pad.prompt.right - 40f - (PinPad.LENGTH - 1 - index) * 64f
                if (index < entered) {
                    fill.color = TEXT
                    canvas.drawCircle(x, pad.prompt.centerY, 17f, fill)
                } else {
                    stroke.color = MUTED
                    stroke.strokeWidth = 4f
                    canvas.drawCircle(x, pad.prompt.centerY, 16f, stroke)
                }
            }

            for (item in pad.items) {
                val isHighlighted = item == highlighted
                val down = isHighlighted && pressed
                val leave = item.action == BarAction.Leave
                // Disconnect is drawn as on the bar: no body, an outline in the danger line colour.
                button(canvas, item.box, if (down) ACCENT else if (isHighlighted) CONTROL_HOVER else if (leave) 0 else CONTROL, isHighlighted)
                if (leave && !down) outline(canvas, item.box, if (isHighlighted) ACCENT else DANGER_LINE)
                when (val action = item.action) {
                    is BarAction.Digit -> label(canvas, item.box, action.value.toString(), 60f, if (down) NIGHT else TEXT, strong = true)
                    BarAction.Backspace -> label(canvas, item.box, string(R.string.bar_backspace), 34f, if (down) NIGHT else TEXT)
                    else -> label(canvas, item.box, string(R.string.bar_leave), 34f, if (down) NIGHT else DANGER)
                }
            }
            if (cursor != null) cursor(canvas, cursor.first, cursor.second)
        }

    /** The options: a title and the way back, a line with a switch for each, and a word of advice. [values] says which are on. */
    fun drawOptions(
        surface: Surface, pad: OptionsPad, values: BooleanArray, sharpen: Int,
        highlighted: BarItem?, pressed: Boolean, cursor: Pair<Float, Float>?,
    ) =
        draw(surface, Scene.BAR_PX_WIDTH, Scene.BAR_PX_HEIGHT) { canvas ->
            panel(canvas, 0f, 0f, Scene.BAR_PX_WIDTH.toFloat(), Scene.BAR_PX_HEIGHT.toFloat())
            leftText(canvas, string(R.string.bar_options), pad.header.left + 12f, pad.header.centerY, 40f, TEXT, pad.header.right - pad.header.left - 24f, strong = true)

            val names = intArrayOf(
                R.string.bar_option_triggers, R.string.bar_option_lights, R.string.bar_option_motion,
                R.string.bar_option_haptics, R.string.bar_option_smooth, R.string.bar_option_count, R.string.option_sharpen, R.string.option_hdr,
                R.string.option_ambient,
            )
            val strengths = intArrayOf(R.string.option_sharpen_off, R.string.option_sharpen_low, R.string.option_sharpen_mid, R.string.option_sharpen_high)
            for (item in pad.items) {
                val action = item.action
                val isHighlighted = item == highlighted
                val down = isHighlighted && pressed
                if (action !is BarAction.ToggleOption) {
                    back(canvas, item.box, isHighlighted, down)
                    continue
                }
                val isOn = values.getOrElse(action.index) { false }
                button(canvas, item.box, if (down) ACCENT else if (isHighlighted) CONTROL_HOVER else CONTROL, isHighlighted)
                val ink = if (down) NIGHT else TEXT
                if (action.index == OptionsPad.SHARPEN) {
                    // Not a switch: sharpening steps to its next strength with each press.
                    val value = string(strengths[sharpen.coerceIn(0, 3)])
                    text.typeface = bold
                    text.textSize = 30f
                    val taken = text.measureText(value)
                    text.typeface = medium
                    rightText(canvas, value, item.box.right - 28f, item.box.centerY, 30f, if (down) NIGHT else ACCENT)
                    leftText(canvas, string(names[action.index]), item.box.left + 28f, item.box.centerY, 31f, ink, item.box.right - item.box.left - taken - 84f)
                } else {
                    switch(canvas, item.box.right - 28f, item.box.centerY, isOn)
                    leftText(canvas, string(names[action.index]), item.box.left + 28f, item.box.centerY, 31f, ink, item.box.right - item.box.left - 28f - SWITCH_WIDTH - 56f)
                }
            }
            leftText(canvas, string(R.string.bar_options_ps_hint), pad.footer.left + 12f, pad.footer.centerY, 25f, MUTED, pad.footer.right - pad.footer.left - 24f)
            if (cursor != null) cursor(canvas, cursor.first, cursor.second)
        }

    /** A single line of help shown where the bar would be. */
    fun drawHint(surface: Surface, message: String) = draw(surface, Scene.BAR_PX_WIDTH, Scene.BAR_PX_HEIGHT) { canvas ->
        text.typeface = medium
        text.textSize = fitted(message, 38f, Scene.BAR_PX_WIDTH - 120f)
        val width = (text.measureText(message) + 120f).coerceAtMost(Scene.BAR_PX_WIDTH.toFloat())
        val left = (Scene.BAR_PX_WIDTH - width) / 2f
        val top = Scene.BAR_PX_HEIGHT / 2f - 56f
        panel(canvas, left, top, left + width, top + 112f)
        label(canvas, Box(left, top, left + width, top + 112f), message, 38f, TEXT)
    }

    /**
     * What the controller's buttons do while playing, shown for a few seconds once the game is on:
     * each as the keys themselves followed by what they do, which reads at a glance where a sentence
     * of three clauses did not.
     */
    fun drawPlayHints(surface: Surface) = draw(surface, Scene.BAR_PX_WIDTH, Scene.BAR_PX_HEIGHT) { canvas ->
        val held = string(R.string.hint_held)
        val hints = listOf(
            Triple(listOf("PS"), null, string(R.string.hint_adjust)),
            Triple(listOf("PS"), held, string(R.string.hint_console_menu)),
            Triple(listOf("L1", "R1", "Options"), held, string(R.string.hint_leave)),
        )
        fun keyWidth(key: String): Float {
            text.typeface = bold
            text.textSize = 28f
            return maxOf(64f, text.measureText(key) + 34f)
        }
        fun width(hint: Triple<List<String>, String?, String>): Float {
            var total = 2 * 26f + 6f
            for (key in hint.first) total += keyWidth(key) + 10f
            text.typeface = medium
            text.textSize = 28f
            hint.second?.let { total += text.measureText(it) + 14f }
            text.textSize = 32f
            return total + text.measureText(hint.third)
        }
        val widths = hints.map { width(it) }
        val all = widths.sum() + 22f * (hints.size - 1)
        // Longer languages make the row smaller as a whole rather than cut any of it.
        val scale = minOf(1f, (Scene.BAR_PX_WIDTH - 40f) / all)
        canvas.save()
        canvas.scale(scale, scale, Scene.BAR_PX_WIDTH / 2f, Scene.BAR_PX_HEIGHT / 2f)
        var left = (Scene.BAR_PX_WIDTH - all) / 2f
        val top = Scene.BAR_PX_HEIGHT / 2f - 52f
        val middle = top + 52f
        hints.forEachIndexed { index, hint ->
            panel(canvas, left, top, left + widths[index], top + 104f, 30f)
            var x = left + 26f
            for (key in hint.first) {
                val wide = keyWidth(key)
                fill.color = CREAM
                rect.set(x, middle - 29f, x + wide, middle + 29f)
                canvas.drawRoundRect(rect, 14f, 14f, fill)
                label(canvas, Box(x, middle - 29f, x + wide, middle + 29f), key, 28f, NIGHT, strong = true, inset = 6f)
                x += wide + 10f
            }
            x += 6f
            hint.second?.let {
                text.typeface = medium
                text.textSize = 28f
                val wide = text.measureText(it)
                leftText(canvas, it, x, middle, 28f, MUTED, wide + 2f)
                x += wide + 14f
            }
            leftText(canvas, hint.third, x, middle, 32f, TEXT, left + widths[index] - x)
            left += widths[index] + 22f
        }
        canvas.restore()
    }

    /** An empty panel: nothing to say there for now. */
    fun drawNothing(surface: Surface) = draw(surface, Scene.BAR_PX_WIDTH, Scene.BAR_PX_HEIGHT) { }

    /**
     * Over the middle of the screen while the app is busy with something the player has to wait
     * for: the picture behind is dimmed, and a card says what is going on under a ring that keeps
     * turning. A line that just sat there left the player wondering whether anything was happening.
     * [timeMs] moves the ring; drawing this again every few hundredths of a second is what turns it.
     */
    fun drawBusy(surface: Surface, message: String, timeMs: Long) = draw(surface, OVERLAY_PX_WIDTH, OVERLAY_PX_HEIGHT) { canvas ->
        fill.color = BUSY_DIM
        canvas.drawRect(OVERLAY_PX_MARGIN, OVERLAY_PX_MARGIN, OVERLAY_PX_WIDTH - OVERLAY_PX_MARGIN, OVERLAY_PX_HEIGHT - OVERLAY_PX_MARGIN, fill)

        text.typeface = bold
        text.textSize = fitted(message, 44f, OVERLAY_PX_WIDTH - 2 * OVERLAY_PX_MARGIN - 200f)
        val width = (text.measureText(message) + 160f).coerceIn(520f, OVERLAY_PX_WIDTH - 2 * OVERLAY_PX_MARGIN - 40f)
        val centreX = OVERLAY_PX_WIDTH / 2f
        val centreY = OVERLAY_PX_HEIGHT / 2f
        panel(canvas, centreX - width / 2f, centreY - 140f, centreX + width / 2f, centreY + 140f)

        val ringY = centreY - 44f
        stroke.strokeWidth = 11f
        stroke.color = CONTROL_HOVER
        canvas.drawCircle(centreX, ringY, 42f, stroke)
        stroke.color = CREAM
        rect.set(centreX - 42f, ringY - 42f, centreX + 42f, ringY + 42f)
        canvas.drawArc(rect, (timeMs % 1100L) * 360f / 1100f, 100f, false, stroke)

        label(canvas, Box(centreX - width / 2f, centreY + 40f, centreX + width / 2f, centreY + 110f), message, 44f, TEXT, strong = true, inset = 60f)
    }

    /**
     * The frame around the screen with a handle at each corner. Only the pointer dot is ever drawn
     * over the picture itself; the handles sit in the margin outside it.
     */
    fun drawOverlay(surface: Surface, layout: ScreenLayout, zone: ScreenZone?, grabbing: Boolean, hit: ScreenHit?) =
        draw(surface, OVERLAY_PX_WIDTH, OVERLAY_PX_HEIGHT) { canvas ->
            val left = OVERLAY_PX_MARGIN
            val top = OVERLAY_PX_MARGIN
            val right = OVERLAY_PX_WIDTH - OVERLAY_PX_MARGIN
            val bottom = OVERLAY_PX_HEIGHT - OVERLAY_PX_MARGIN
            val moving = grabbing && zone == ScreenZone.GRIP

            stroke.color = if (moving) ACCENT else FRAME
            stroke.strokeWidth = if (moving) 5f else 3f
            canvas.drawRect(left - 4f, top - 4f, right + 4f, bottom + 4f, stroke)

            for (cornerX in intArrayOf(-1, 1)) {
                for (cornerY in intArrayOf(-1, 1)) {
                    val pointed = zone == ScreenZone.CORNER && hit != null
                        && (hit.x >= 0f) == (cornerX > 0) && (hit.y >= 0f) == (cornerY < 0)
                    val x = if (cornerX < 0) left - HANDLE_OFFSET else right + HANDLE_OFFSET
                    val y = if (cornerY < 0) top - HANDLE_OFFSET else bottom + HANDLE_OFFSET
                    path.rewind()
                    path.moveTo(x, y - cornerY * HANDLE_ARM)
                    path.lineTo(x, y)
                    path.lineTo(x - cornerX * HANDLE_ARM, y)
                    stroke.color = if (pointed) ACCENT else TEXT
                    stroke.strokeWidth = if (pointed && grabbing) 16f else if (pointed) 13f else 9f
                    stroke.strokeJoin = Paint.Join.ROUND
                    canvas.drawPath(path, stroke)
                }
            }

            // The grip: a short rounded bar below the picture, like the one under a system window.
            val gripHalf = (right - left) * Scene.GRIP_WIDTH
            val gripY = bottom + OVERLAY_PX_MARGIN * 0.55f
            stroke.color = if (zone == ScreenZone.GRIP) ACCENT else TEXT
            stroke.strokeWidth = if (moving) 20f else if (zone == ScreenZone.GRIP) 17f else 12f
            canvas.drawLine(OVERLAY_PX_WIDTH / 2f - gripHalf, gripY, OVERLAY_PX_WIDTH / 2f + gripHalf, gripY, stroke)

            if (hit != null && zone != null) {
                val scale = (right - left) / layout.width
                cursor(canvas, OVERLAY_PX_WIDTH / 2f + hit.x * scale, OVERLAY_PX_HEIGHT / 2f - hit.y * scale)
            }
        }

    private fun title(action: BarAction, presets: List<ScreenPreset>): String = when (action) {
        is BarAction.ApplyPreset -> shownName(presets.getOrNull(action.index))
        is BarAction.RemovePreset ->
            context.getString(R.string.bar_remove_preset, shownName(presets.getOrNull(action.index)))
        BarAction.SavePreset -> string(R.string.bar_save_preset)
        BarAction.Leave -> string(R.string.bar_leave)
        BarAction.RestMode -> string(R.string.rest_button)
        BarAction.ToggleMic -> string(R.string.mic_bar_open)
        BarAction.Close -> string(R.string.bar_close)
        BarAction.OpenOptions -> string(R.string.bar_options)
        is BarAction.Press -> when (action.buttons) {
            PadState.DPAD_LEFT -> "◀"
            PadState.DPAD_UP -> "▲"
            PadState.DPAD_DOWN -> "▼"
            PadState.DPAD_RIGHT -> "▶"
            PadState.SHARE -> "Create"
            PadState.TOUCHPAD -> "Touchpad"
            PadState.PS -> "PS"
            else -> "Options"
        }
        else -> ""
    }

    private fun string(id: Int): String = context.getString(id)

    /** A preset's name as the player reads it: the app's own three in the app's language. */
    private fun shownName(preset: ScreenPreset?): String =
        if (preset == null) "" else ScreenPresets.displayName(
            preset, listOf(R.string.preset_sofa, R.string.preset_cinema, R.string.preset_desk).map { string(it) },
        )

    private fun metres(value: Float): String = String.format(Locale.getDefault(), "%.1f m", value)

    private fun panel(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, corner: Float = 40f) {
        fill.color = PANEL
        rect.set(left, top, right, bottom)
        canvas.drawRoundRect(rect, corner, corner, fill)
        // A thin edge keeps the panel apart from a dark room or a dark game behind it.
        stroke.color = PANEL_EDGE
        stroke.strokeWidth = 2f
        rect.set(left + 1f, top + 1f, right - 1f, bottom - 1f)
        canvas.drawRoundRect(rect, corner, corner, stroke)
    }

    /** The body of a control, with the ring that says the pointer or the gamepad is on it. A [colour] of 0 draws no body. */
    private fun button(canvas: Canvas, box: Box, colour: Int, ringed: Boolean) {
        rect.set(box.left, box.top, box.right, box.bottom)
        if (colour != 0) {
            fill.color = colour
            canvas.drawRoundRect(rect, CORNER, CORNER, fill)
        }
        if (ringed) {
            stroke.color = ACCENT
            stroke.strokeWidth = 4f
            rect.set(box.left + 2f, box.top + 2f, box.right - 2f, box.bottom - 2f)
            canvas.drawRoundRect(rect, CORNER, CORNER, stroke)
        }
    }

    /** A thin outline around a control that has no body, so it still reads as a button. */
    private fun outline(canvas: Canvas, box: Box, colour: Int) {
        stroke.color = colour
        stroke.strokeWidth = 3f
        rect.set(box.left + 1.5f, box.top + 1.5f, box.right - 1.5f, box.bottom - 1.5f)
        canvas.drawRoundRect(rect, CORNER, CORNER, stroke)
    }

    /** The way back out of a panel: the one light button on it, as the main action is on every screen of the app. */
    private fun back(canvas: Canvas, box: Box, highlighted: Boolean, down: Boolean) {
        button(canvas, box, if (down) ACCENT else CREAM, highlighted)
        label(canvas, box, string(R.string.bar_options_back), 32f, NIGHT, strong = true)
    }

    /**
     * A choice between two things, both in view: the one in use is lit, and pressing anywhere on it
     * takes the other. Showing only the current one, as before, left the player guessing what a
     * press would change it to.
     */
    private fun choice(canvas: Canvas, box: Box, first: String, second: String, firstChosen: Boolean, highlighted: Boolean, down: Boolean) {
        button(canvas, box, CONTROL, highlighted)
        val middle = box.centerX
        for (side in 0..1) {
            val half = if (side == 0) Box(box.left + 10f, box.top + 12f, middle - 3f, box.bottom - 12f)
                else Box(middle + 3f, box.top + 12f, box.right - 10f, box.bottom - 12f)
            val chosen = (side == 0) == firstChosen
            if (chosen) {
                fill.color = if (down) ACCENT else CONTROL_HOVER
                rect.set(half.left, half.top, half.right, half.bottom)
                canvas.drawRoundRect(rect, 18f, 18f, fill)
                stroke.color = ACCENT
                stroke.strokeWidth = 3f
                canvas.drawRoundRect(rect, 18f, 18f, stroke)
            }
            label(canvas, half, if (side == 0) first else second, 30f, if (chosen && down) NIGHT else if (chosen) TEXT else MUTED, strong = chosen, inset = 14f)
        }
    }

    /** A switch with its right edge at [right]: lit with the knob to the right when on. */
    private fun switch(canvas: Canvas, right: Float, centerY: Float, on: Boolean) {
        val left = right - SWITCH_WIDTH
        fill.color = if (on) ACCENT else SWITCH_OFF
        rect.set(left, centerY - 23f, right, centerY + 23f)
        canvas.drawRoundRect(rect, 23f, 23f, fill)
        fill.color = if (on) CREAM else MUTED
        canvas.drawCircle(if (on) right - 23f else left + 23f, centerY, 17f, fill)
    }

    /**
     * The size at which [value] fits in [width], never above [size]. Words are longer in some
     * languages than in the one a button was drawn for: they shrink, down to a size still easy to
     * read, before anything is allowed to spill out of its button or lose its end.
     */
    private fun fitted(value: String, size: Float, width: Float): Float {
        text.textSize = size
        val needed = text.measureText(value)
        return if (needed <= width || needed <= 0f) size else maxOf(size * width / needed, size * SMALLEST)
    }

    private fun label(canvas: Canvas, box: Box, value: String, size: Float, color: Int, strong: Boolean = false, inset: Float = 28f) {
        text.typeface = if (strong) bold else medium
        text.textAlign = Paint.Align.CENTER
        val room = box.right - box.left - inset
        text.textSize = fitted(value, size, room)
        text.color = color
        val shown = TextUtils.ellipsize(value, text, room, TextUtils.TruncateAt.END).toString()
        canvas.drawText(shown, box.centerX, box.centerY - (text.ascent() + text.descent()) / 2f, text)
        text.typeface = medium
    }

    /** One line starting at [left] and centred on [centerY], shrunk and then cut to stay within [width]. */
    private fun leftText(canvas: Canvas, value: String, left: Float, centerY: Float, size: Float, color: Int, width: Float, strong: Boolean = false) {
        if (width <= 0f) return
        text.typeface = if (strong) bold else medium
        text.textAlign = Paint.Align.LEFT
        text.textSize = fitted(value, size, width)
        text.color = color
        val shown = TextUtils.ellipsize(value, text, width, TextUtils.TruncateAt.END).toString()
        canvas.drawText(shown, left, centerY - (text.ascent() + text.descent()) / 2f, text)
        text.textAlign = Paint.Align.CENTER
        text.typeface = medium
    }

    private fun rightText(canvas: Canvas, value: String, right: Float, centerY: Float, size: Float, color: Int) {
        text.typeface = bold
        text.textAlign = Paint.Align.RIGHT
        text.textSize = size
        text.color = color
        canvas.drawText(value, right, centerY - (text.ascent() + text.descent()) / 2f, text)
        text.textAlign = Paint.Align.CENTER
        text.typeface = medium
    }

    /** A sentence broken over as many lines as it needs, up to [lines], from [top] down. */
    private fun wrapped(canvas: Canvas, value: String, left: Float, top: Float, width: Float, size: Float, color: Int, lines: Int) {
        text.typeface = medium
        text.textAlign = Paint.Align.LEFT
        text.textSize = size
        text.color = color
        val layout = StaticLayout.Builder.obtain(value, 0, value.length, text, width.toInt().coerceAtLeast(1))
            .setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(4f, 1f).build()
        canvas.save()
        canvas.translate(left, top)
        layout.draw(canvas)
        canvas.restore()
        text.textAlign = Paint.Align.CENTER
    }

    private fun cursor(canvas: Canvas, x: Float, y: Float) {
        fill.color = Color.WHITE
        canvas.drawCircle(x, y, 9f, fill)
        stroke.color = 0x99000000.toInt()
        stroke.strokeWidth = 3f
        canvas.drawCircle(x, y, 10.5f, stroke)
    }

    private inline fun draw(surface: Surface, width: Int, height: Int, block: (Canvas) -> Unit) {
        if (!surface.isValid) return
        val canvas = lock(surface) ?: return
        try {
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            canvas.scale(canvas.width / width.toFloat(), canvas.height / height.toFloat())
            block(canvas)
        } finally {
            surface.unlockCanvasAndPost(canvas)
        }
    }

    /** Hardware canvas when the surface allows it; a surface that refuses once stays on software. */
    private fun lock(surface: Surface): Canvas? {
        if (surface !in softwareOnly) {
            try {
                return surface.lockHardwareCanvas()
            } catch (e: Exception) {
                softwareOnly += surface
            }
        }
        return try {
            surface.lockCanvas(null)
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        /** Pixel size of the handle overlay: a 1200 px wide picture area with a margin all around. */
        const val OVERLAY_PX_MARGIN = 72f
        const val OVERLAY_PX_WIDTH = 1344
        const val OVERLAY_PX_HEIGHT = 819

        private const val CORNER = 26f

        /** Text shrinks to fit its button down to this share of its drawn size, and is cut only past that. */
        private const val SMALLEST = 0.6f

        private const val HANDLE_OFFSET = 18f
        private const val HANDLE_ARM = 64f

        // The colours of the app's own screens (see ui/): night and cushion blues, cream for words
        // and for the one main button, the logo's screen blue for what is chosen or pointed at.
        private const val PANEL = 0xF512142B.toInt()
        private const val PANEL_EDGE = 0xFF2C3364.toInt()
        private const val NIGHT = 0xFF12142B.toInt()
        private const val CONTROL = 0xFF1E2448.toInt()
        private const val CONSOLE = 0xFF18305A.toInt()
        private const val CONTROL_HOVER = 0xFF2A3162.toInt()
        private const val SWITCH_OFF = 0xFF353D73.toInt()
        private const val ACCENT = 0xFF7AA2FF.toInt()
        private const val CREAM = 0xFFF3EEE4.toInt()
        private const val TEXT = 0xFFF3EEE4.toInt()
        private const val MUTED = 0xFFA9AFD0.toInt()
        private const val DANGER = 0xFFF08A66.toInt()
        private const val DANGER_LINE = 0xFF7A3A2C.toInt()
        private const val DANGER_DIM = 0xFF6A2E22.toInt()
        private const val SWITCH_WIDTH = 84f
        private const val BUSY_DIM = 0x8C05060F.toInt()
        private const val FRAME = 0x66FFFFFF
    }
}
