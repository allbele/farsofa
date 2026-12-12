// SPDX-License-Identifier: AGPL-3.0-only

package app.farsofa.vr.core

import android.os.Build

/** What the headset the app runs on can be asked to do. */
object Headset {
    /**
     * The Quest 2 and Quest Pro: a graphics chip about half as fast as the Quest 3's. Working out
     * frames in between costs most of a refresh there, so smooth motion is not offered; and the
     * Quest 2 shows the room in coarse black and white, so the screen starts on a dark background.
     */
    val older: Boolean = Build.MODEL.trim().lowercase().let { it == "quest 2" || it == "quest pro" || it == "quest" }

    /** The room behind the screen is in colour and sharp enough to be the background by default. */
    val roomInColour: Boolean = !Build.MODEL.trim().equals("Quest 2", ignoreCase = true) && !Build.MODEL.trim().equals("Quest", ignoreCase = true)
}
