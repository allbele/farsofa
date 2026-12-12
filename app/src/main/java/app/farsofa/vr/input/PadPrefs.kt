// SPDX-License-Identifier: AGPL-3.0-only

package app.farsofa.vr.input

import android.content.Context

/** What the player wants from a DualSense beyond buttons and sticks. */
class PadPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("controller", Context.MODE_PRIVATE)

    /** Adaptive triggers. */
    var triggers: Boolean
        get() = prefs.getBoolean(KEY_TRIGGERS, true)
        set(value) = prefs.edit().putBoolean(KEY_TRIGGERS, value).apply()

    /** Light bar and player lights follow the console. */
    var lights: Boolean
        get() = prefs.getBoolean(KEY_LIGHTS, true)
        set(value) = prefs.edit().putBoolean(KEY_LIGHTS, value).apply()

    /** The controller's own gyroscope and touchpad reach the game. */
    var motion: Boolean
        get() = prefs.getBoolean(KEY_MOTION, true)
        set(value) = prefs.edit().putBoolean(KEY_MOTION, value).apply()

    /** The detailed haptics of PS5 games, instead of plain rumble. Still being tuned. */
    var fineHaptics: Boolean
        get() = prefs.getBoolean(KEY_FINE_HAPTICS, false)
        set(value) = prefs.edit().putBoolean(KEY_FINE_HAPTICS, value).apply()

    /**
     * Frames are made up for a 30 fps game so it moves like more. Not a controller setting, but it
     * lives here with the other things a player may want changed. Stored as a number, as it was when
     * there were levels: 0 is off and anything above is on (the 1 and 2 of older versions read as on).
     */
    var smoothMotion: Boolean
        get() = if (app.farsofa.vr.core.Headset.older) false // not offered there; see Headset
        else if (prefs.contains(KEY_SMOOTH_LEVEL)) prefs.getInt(KEY_SMOOTH_LEVEL, 0) > 0
        else prefs.getBoolean(KEY_SMOOTH, false)
        set(value) = prefs.edit().putInt(KEY_SMOOTH_LEVEL, if (value) SMOOTH_ON_LEVEL else 0).apply()

    /** What the drawing code is told: 0 for off, [SMOOTH_ON_LEVEL] for on. */
    val smoothLevel: Int get() = if (smoothMotion) SMOOTH_ON_LEVEL else 0

    /**
     * How much the console is asked to send, in megabits per second; 0 lets the app choose (more at
     * home, less over the internet). A weak Wi-Fi does better with less; a strong one shows more detail with more.
     */
    var bitrateMbps: Int
        get() = prefs.getInt(KEY_BITRATE, 0).let { if (it in BITRATES) it else 0 }
        set(value) = prefs.edit().putInt(KEY_BITRATE, if (value in BITRATES) value else 0).apply()

    /**
     * Sharpening of the picture, 0 (none) to 3. Medium unless the player says otherwise: the stream
     * is a compressed 1080p picture stretched over a large screen, and without it looks soft. Not
     * offered where the app cannot draw the video itself.
     */
    var sharpen: Int
        get() = if (app.farsofa.vr.core.Headset.older) 0 else prefs.getInt(KEY_SHARPEN, SHARPEN_DEFAULT).coerceIn(0, 3)
        set(value) = prefs.edit().putInt(KEY_SHARPEN, value.coerceIn(0, 3)).apply()

    /** Asks the console for its HDR picture (10 bits) and fits it to the headset's screen. */
    var hdr: Boolean
        get() = !app.farsofa.vr.core.Headset.older && prefs.getBoolean(KEY_HDR, false)
        set(value) = prefs.edit().putBoolean(KEY_HDR, value).apply()

    /** A thin frame around the screen and the picture's colours glowing around it. On unless the player says otherwise. */
    var ambientLight: Boolean
        get() = !app.farsofa.vr.core.Headset.older && prefs.getBoolean(KEY_AMBIENT, true)
        set(value) = prefs.edit().putBoolean(KEY_AMBIENT, value).apply()

    /**
     * True when the app draws the video itself rather than hand the decoder's surface to the headset.
     * On the headsets that can afford it that is always: smooth motion and sharpening can then be
     * switched while playing, where they used to cost a reconnection each time.
     */
    val drawsVideo: Boolean get() = !app.farsofa.vr.core.Headset.older

    /** Experimental: the player's voice goes to the console. Off until asked for; never opens the microphone otherwise. */
    var microphone: Boolean
        get() = prefs.getBoolean(KEY_MICROPHONE, false)
        set(value) = prefs.edit().putBoolean(KEY_MICROPHONE, value).apply()

    /** A small readout of how many pictures a second are real and how many are made up. */
    var showFrameCount: Boolean
        get() = prefs.getBoolean(KEY_FRAME_COUNT, false)
        set(value) = prefs.edit().putBoolean(KEY_FRAME_COUNT, value).apply()

    /**
     * How far a stick has to leave its centre before it counts, in percent of its travel. Raised by
     * players whose stick drifts. Setting it takes effect at once.
     */
    var stickDeadzone: Int
        get() = prefs.getInt(KEY_DEADZONE, DEADZONE_DEFAULT).coerceIn(0, DEADZONE_MOST)
        set(value) {
            val percent = value.coerceIn(0, DEADZONE_MOST)
            prefs.edit().putInt(KEY_DEADZONE, percent).apply()
            GamepadInput.deadzone = percent / 100f
        }

    /** Hands the stored dead zone to the code that reads the sticks; called when a session starts. */
    fun applyDeadzone() {
        GamepadInput.deadzone = stickDeadzone / 100f
    }

    /** True when any of it needs to talk back to the controller over Bluetooth. */
    val needsLink: Boolean get() = triggers || lights || fineHaptics

    companion object {
        const val DEADZONE_DEFAULT = 4
        const val DEADZONE_MOST = 30
        const val DEADZONE_STEP = 2

        /** The choices offered for [bitrateMbps]; 0 is "automatic". */
        val BITRATES = intArrayOf(0, 8, 12, 15, 20, 30, 40, 50)

        const val SHARPEN_DEFAULT = 2

        private const val KEY_DEADZONE = "stickDeadzone"
        private const val KEY_BITRATE = "bitrateMbps"
        private const val KEY_SHARPEN = "sharpen"
        private const val KEY_HDR = "hdr"
        private const val KEY_AMBIENT = "ambientLight"
        private const val KEY_MICROPHONE = "microphone"
        private const val KEY_TRIGGERS = "triggers"
        private const val KEY_LIGHTS = "lights"
        private const val KEY_MOTION = "motion"
        private const val KEY_FINE_HAPTICS = "fineHaptics"
        private const val KEY_SMOOTH = "smoothMotion"
        private const val KEY_SMOOTH_LEVEL = "smoothLevel"
        private const val SMOOTH_ON_LEVEL = 3
        private const val KEY_FRAME_COUNT = "frameCount"
    }
}
