// SPDX-License-Identifier: AGPL-3.0-only

package app.farsofa.vr.xr

import app.farsofa.vr.input.PadState
import kotlin.math.abs

/** What a control on the bar does. */
sealed interface BarAction {
    data class ApplyPreset(val index: Int) : BarAction
    data object SavePreset : BarAction
    data class RemovePreset(val index: Int) : BarAction

    /** Puts the original presets back. Asks to be pressed twice. */
    data object ResetPresets : BarAction
    data object Smaller : BarAction
    data object Larger : BarAction
    data object Closer : BarAction
    data object Farther : BarAction
    data object ToggleCurve : BarAction
    data object ToggleBackground : BarAction
    data object ToggleFollow : BarAction

    /** A digit of the console's login passcode. */
    data class Digit(val value: Int) : BarAction
    data object Backspace : BarAction
    data object Leave : BarAction

    /** Puts the console to rest and then leaves. Asks to be pressed twice. */
    data object RestMode : BarAction

    /** Opens or silences the player's microphone. Only on the bar when the experimental option is on. */
    data object ToggleMic : BarAction
    data object Close : BarAction

    /** Switches the bar to the controller and picture options, and back. */
    data object OpenOptions : BarAction
    data object CloseOptions : BarAction

    /** Flips one of the options, by its place in [OptionsPad.OPTIONS]. */
    data class ToggleOption(val index: Int) : BarAction

    /** Taps a console button the Touch controllers have no key for. */
    data class Press(val buttons: Int) : BarAction

    /** Held controls keep stepping; everything else fires once per press. */
    val repeats: Boolean get() = this is Smaller || this is Larger || this is Closer || this is Farther
}

data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    fun contains(x: Float, y: Float): Boolean = x >= left && x < right && y >= top && y < bottom
}

data class BarItem(val action: BarAction, val row: Int, val box: Box)

/** Read-outs between the minus and plus buttons; they show a value and cannot be pressed. */
data class BarReadout(val kind: Kind, val box: Box) {
    enum class Kind { SIZE, DISTANCE }
}

/** A set of controls laid out on the bar's surface, reachable with a pointer or with gamepad focus. */
abstract class Panel {
    abstract val items: List<BarItem>

    fun itemAt(x: Float, y: Float): BarItem? = items.firstOrNull { it.box.contains(x, y) }

    fun find(action: BarAction): BarItem? = items.firstOrNull { it.action == action }

    /**
     * The control a gamepad lands on when moving from [from] by one step. [dx] moves along the row and
     * [dy] to the control closest above (-1) or below (+1); a move with nowhere to go stays put.
     */
    fun neighbour(from: BarItem, dx: Int, dy: Int): BarItem {
        if (dx != 0) {
            val row = items.filter { it.row == from.row }
            return row.getOrNull(row.indexOf(from) + dx) ?: from
        }
        val row = items.filter { it.row == from.row + dy }
        return row.minByOrNull { abs(it.box.centerX - from.box.centerX) } ?: from
    }
}

/**
 * Layout of the control bar in the pixel space of its surface. Three rows, each named at its left
 * end: where the screen sits (the player's presets, then the app's settings and close), how it is
 * adjusted, and the console buttons that the Touch controllers lack (then rest mode and disconnect, apart).
 */
class ControlBar(presets: List<ScreenPreset>, layout: ScreenLayout, showMic: Boolean = false) : Panel() {
    override val items: List<BarItem>
    val readouts: List<BarReadout>

    /** Five or six presets: the chips are widened and their names drawn smaller (see [PanelRenderer]). */
    val crowded: Boolean = presets.size >= CROWDED

    /** Index of the preset the current layout matches, or -1 when it has been changed by hand. */
    val activePreset: Int = presets.indexOfFirst { same(it.layout, layout) }

    init {
        val built = mutableListOf<BarItem>()
        val shown = mutableListOf<BarReadout>()
        fun box(span: Pair<Float, Float>, row: Int) = Box(span.first, BAR_TOPS[row], span.second, BAR_TOPS[row] + BAR_ROW)

        // Row 0: one chip per preset, a slot that saves the current screen or removes the active
        // preset, reset; then, after a gap, what belongs to the app as a whole.
        val lastSlot: BarAction = if (activePreset >= 0) BarAction.RemovePreset(activePreset) else BarAction.SavePreset
        val first = listOf<BarAction?>(BarAction.OpenOptions, null) + presets.indices.map<Int, BarAction?> { BarAction.ApplyPreset(it) } +
            listOf(lastSlot, BarAction.ResetPresets, null, BarAction.Close)
        // With five or six presets the chips get more of the row, taking it from nothing else's
        // minimum: names such as "Schreibtisch" would otherwise be cut in the narrow ones.
        val chip = if (crowded) 1.25f else 1f
        // The video settings come first: they are what the bar is opened for most often.
        val firstWeights = listOf(1.8f, 0.25f) + List(presets.size) { chip } + listOf(1.9f, 1.6f, 0.25f, 1.3f)
        split(firstWeights).forEachIndexed { index, span -> first[index]?.let { built += BarItem(it, 0, box(span, 0)) } }

        // Row 1: size and distance, each a read-out with its minus and plus, then the three choices
        // between two things: shape, background, and whether the screen follows the player.
        val groups = split(listOf(4f, 4f, 2.9f, 2.9f, 3.3f))
        fun stepper(group: Pair<Float, Float>, down: BarAction, up: BarAction, kind: BarReadout.Kind) {
            val plus = Pair(group.second - STEP_BUTTON - STEP_INSET, group.second - STEP_INSET)
            val minus = Pair(plus.first - STEP_GAP - STEP_BUTTON, plus.first - STEP_GAP)
            shown += BarReadout(kind, Box(group.first, BAR_TOPS[1], minus.first - STEP_GAP, BAR_TOPS[1] + BAR_ROW))
            val top = BAR_TOPS[1] + STEP_INSET
            val bottom = BAR_TOPS[1] + BAR_ROW - STEP_INSET
            built += BarItem(down, 1, Box(minus.first, top, minus.second, bottom))
            built += BarItem(up, 1, Box(plus.first, top, plus.second, bottom))
        }
        stepper(groups[0], BarAction.Smaller, BarAction.Larger, BarReadout.Kind.SIZE)
        stepper(groups[1], BarAction.Closer, BarAction.Farther, BarReadout.Kind.DISTANCE)
        built += BarItem(BarAction.ToggleCurve, 1, box(groups[2], 1))
        built += BarItem(BarAction.ToggleBackground, 1, box(groups[3], 1))
        built += BarItem(BarAction.ToggleFollow, 1, box(groups[4], 1))

        // Row 2: the console's buttons; the arrows need little room. Disconnect sits at the far end,
        // away from everything a player presses while playing.
        val console = listOf(
            PadState.DPAD_LEFT, PadState.DPAD_UP, PadState.DPAD_DOWN, PadState.DPAD_RIGHT,
            PadState.SHARE, PadState.TOUCHPAD, PadState.PS, PadState.OPTIONS,
        ).map<Int, BarAction?> { BarAction.Press(it) } + listOf(null) + (if (showMic) listOf(BarAction.ToggleMic) else emptyList()) +
            listOf(BarAction.RestMode, BarAction.Leave)
        // Rest mode sits next to Disconnect: both end the session, one also puts the console to sleep.
        // The microphone switch, when there is one, takes its room from the gap and the end buttons.
        val tail = if (showMic) listOf(0.1f, 2.5f, 1.6f, 1.5f) else listOf(0.5f, 2.2f, 2.0f)
        split(listOf(0.8f, 0.8f, 0.8f, 0.8f, 1.5f, 1.5f, 1.5f, 1.5f) + tail).forEachIndexed { index, span ->
            console[index]?.let { built += BarItem(it, 2, box(span, 2)) }
        }

        items = built
        readouts = shown
    }

    /** The whole of a stepper: its read-out and both of its buttons, drawn as one piece. */
    fun stepperBox(readout: BarReadout): Box {
        val up = find(if (readout.kind == BarReadout.Kind.SIZE) BarAction.Larger else BarAction.Farther)!!.box
        return Box(readout.box.left, readout.box.top, up.right + STEP_INSET, readout.box.bottom)
    }

    companion object {
        const val PADDING = 24f
        const val GAP = 16f

        /** The bar's own rows: equal heights, with the row's name in a column at the left. */
        const val BAR_ROW = 122f
        private const val BAR_ROW_GAP = 22f
        val BAR_TOPS = floatArrayOf(PADDING, PADDING + BAR_ROW + BAR_ROW_GAP, PADDING + 2 * (BAR_ROW + BAR_ROW_GAP))
        const val LABEL = 132f
        private const val STEP_BUTTON = 92f
        private const val STEP_GAP = 8f
        private const val STEP_INSET = 12f

        /** Shared by the panels that put a title at the left and the way back at the right. */
        const val HEADER = 76f
        const val BACK_WIDTH = 250f

        /** From this many presets on, the chips in the first row are widened. */
        private const val CROWDED = 5

        const val SIZE_STEP = 1.05f
        const val DISTANCE_STEP = 0.1f

        fun same(a: ScreenLayout, b: ScreenLayout): Boolean =
            abs(a.width - b.width) < 0.01f && abs(a.distance - b.distance) < 0.01f
                && a.curved == b.curved && a.passthrough == b.passthrough

        /** Cuts the bar's width to the right of the row names into spans proportional to [weights], separated by [GAP]. */
        private fun split(weights: List<Float>): List<Pair<Float, Float>> {
            val start = PADDING + LABEL
            val inner = Scene.BAR_PX_WIDTH - PADDING - start - GAP * (weights.size - 1)
            val total = weights.sum()
            var left = start
            return weights.map { weight ->
                val width = inner * weight / total
                Pair(left, left + width).also { left += width + GAP }
            }
        }

        /** The first free name of the form "[base] N" among [presets]. */
        fun nextPresetName(presets: List<ScreenPreset>, base: String): String {
            var number = 1
            while (presets.any { it.name.equals("$base $number", ignoreCase = true)}) number++
            return "$base $number"
        }

        /** Where the way back goes on the panels that have a header. */
        fun backBox(): Box = Box(Scene.BAR_PX_WIDTH - PADDING - BACK_WIDTH, PADDING, Scene.BAR_PX_WIDTH - PADDING, PADDING + HEADER)

        /** The header's room for a title, left of the way back. */
        fun headerBox(): Box = Box(PADDING, PADDING, Scene.BAR_PX_WIDTH - PADDING - BACK_WIDTH - GAP, PADDING + HEADER)
    }
}

/**
 * The options a player may want to change without leaving the game, drawn where the control bar goes:
 * a title with the way back, the options in two columns with a switch each, and a line of advice.
 */
class OptionsPad : Panel() {
    override val items: List<BarItem>

    val header = ControlBar.headerBox()
    val footer: Box

    init {
        val built = mutableListOf<BarItem>()
        val width = (Scene.BAR_PX_WIDTH - 2 * ControlBar.PADDING - ControlBar.GAP) / 2f
        val top = ControlBar.PADDING + ControlBar.HEADER + 8f
        // The options first, so that the pad opens with the gamepad on one of them and not on the way out.
        ORDER.forEachIndexed { place, option ->
            val left = ControlBar.PADDING + (place % 2) * (width + ControlBar.GAP)
            val rowTop = top + (place / 2) * (ROW + ROW_GAP)
            built += BarItem(BarAction.ToggleOption(option), 1 + place / 2, Box(left, rowTop, left + width, rowTop + ROW))
        }
        built += BarItem(BarAction.CloseOptions, 0, ControlBar.backBox())
        val used = top + ((ORDER.size + 1) / 2) * (ROW + ROW_GAP) - ROW_GAP
        footer = Box(ControlBar.PADDING, used, Scene.BAR_PX_WIDTH - ControlBar.PADDING, Scene.BAR_PX_HEIGHT - 10f)
        items = built
    }

    companion object {
        /** Triggers, lights, motion, detailed haptics, smooth motion, frame counter, sharpening, HDR, ambient light: in that order. */
        const val OPTIONS = 9
        const val SMOOTH_MOTION = 4
        const val FRAME_COUNT = 5
        const val SHARPEN = 6
        const val HDR = 7
        const val AMBIENT = 8

        /** The order they are shown in: what changes the picture first, then the controller's. */
        private val ORDER = intArrayOf(SMOOTH_MOTION, SHARPEN, HDR, AMBIENT, FRAME_COUNT, 0, 1, 2, 3)
        // Five rows have to fit above the line of advice.
        private const val ROW = 56f
        private const val ROW_GAP = 8f
    }
}

/**
 * The pad for the console's four-digit login passcode, drawn where the control bar goes: a header
 * that says what is being asked with a ring for each digit typed, the ten digits in one row, and
 * delete or disconnect below.
 */
class PinPad : Panel() {
    override val items: List<BarItem>

    /** Where the prompt and the rings for the entered digits are shown: the header, as on the other panels. */
    val prompt = ControlBar.headerBox()

    init {
        val built = mutableListOf<BarItem>()
        val inner = Scene.BAR_PX_WIDTH - 2 * ControlBar.PADDING
        val digitWidth = (inner - ControlBar.GAP * 9) / 10f
        // The bottom row sits against the panel's lower edge and the digits take what is left, so the
        // keys are as large as the bar allows.
        val bottomTop = Scene.BAR_PX_HEIGHT - ControlBar.PADDING - BOTTOM_ROW
        val top = prompt.bottom + ControlBar.GAP
        val digitsBottom = bottomTop - ControlBar.GAP
        for (index in 0 until 10) {
            val left = ControlBar.PADDING + index * (digitWidth + ControlBar.GAP)
            built += BarItem(BarAction.Digit((index + 1) % 10), 1, Box(left, top, left + digitWidth, digitsBottom))
        }
        val half = (inner - ControlBar.GAP) / 2f
        val bottom = bottomTop + BOTTOM_ROW
        built += BarItem(BarAction.Backspace, 2, Box(ControlBar.PADDING, bottomTop, ControlBar.PADDING + half, bottom))
        built += BarItem(BarAction.Leave, 2, Box(ControlBar.PADDING + half + ControlBar.GAP, bottomTop, Scene.BAR_PX_WIDTH - ControlBar.PADDING, bottom))
        items = built
    }

    companion object {
        const val LENGTH = 4
        private const val BOTTOM_ROW = 112f
    }
}
