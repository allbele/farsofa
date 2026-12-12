// SPDX-License-Identifier: AGPL-3.0-only

package app.farsofa.vr.input

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice

/** Which of the devices the headset knows are gamepads the player connected (as opposed to the headset's own inputs). */
object PadDetect {
    /** Meta's own vendor id: the headset's Touch controllers report it. */
    const val META_VENDOR = 0x2833

    /**
     * True for a device that reports itself as a gamepad or a joystick and that the player connected.
     * Virtual devices are the system's own (a keyboard emulation, for instance). The headset's Touch
     * controllers also report joystick sources (0x65432112 in every session diary), so a gamepad has to
     * be external as well, and not Meta's: otherwise the Touch controllers would always count as one.
     */
    fun isPad(sources: Int, virtual: Boolean, external: Boolean = true, vendor: Int = 0): Boolean {
        if (virtual || !external || vendor == META_VENDOR) return false
        return sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
    }

    /** The name of the first gamepad connected right now, or null when there is none. */
    fun connectedName(context: Context): String? {
        val manager = context.getSystemService(Context.INPUT_SERVICE) as? InputManager ?: return null
        for (id in manager.inputDeviceIds) {
            val device = manager.getInputDevice(id) ?: continue
            if (isPad(device.sources, device.isVirtual, device.isExternal, device.vendorId)) return device.name
        }
        return null
    }
}
