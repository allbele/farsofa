// SPDX-License-Identifier: AGPL-3.0-only

package app.farsofa.vr.xr

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Where the virtual screen sits and what is behind it. Lengths are in metres. */
data class ScreenLayout(
    val width: Float = 3.2f,
    val distance: Float = 2.4f,
    val curved: Boolean = false,
    val passthrough: Boolean = true,
) {
    /** The same layout with every value pulled into the range the headset can show comfortably. */
    fun clamped(): ScreenLayout = copy(
        width = width.coerceIn(MIN_WIDTH, maxWidthAt(distance.coerceIn(MIN_DISTANCE, MAX_DISTANCE))),
        distance = distance.coerceIn(MIN_DISTANCE, MAX_DISTANCE),
    )

    /** Resizes as if a corner were dragged: [factor] above 1 grows the screen, below 1 shrinks it. */
    fun scaled(factor: Float): ScreenLayout = copy(width = width * factor).clamped()

    fun moved(deltaDistance: Float): ScreenLayout = copy(distance = distance + deltaDistance).clamped()

    fun toJson(): JSONObject = JSONObject()
        .put("width", width.toDouble())
        .put("distance", distance.toDouble())
        .put("curved", curved)
        .put("passthrough", passthrough)

    companion object {
        const val MIN_WIDTH = 0.8f
        const val MIN_DISTANCE = 0.8f
        const val MAX_DISTANCE = 8f

        /** A flat screen wider than about 2.4 times its distance runs past the edge of what the eyes can take in. */
        fun maxWidthAt(distance: Float): Float = distance * 2.4f

        fun fromJson(json: JSONObject): ScreenLayout = ScreenLayout(
            width = json.optDouble("width", 3.2).toFloat(),
            distance = json.optDouble("distance", 2.4).toFloat(),
            curved = json.optBoolean("curved", false),
            passthrough = json.optBoolean("passthrough", true),
        ).clamped()
    }
}

data class ScreenPreset(val name: String, val layout: ScreenLayout)

/** Pure list operations for presets, kept apart from storage so they can be tested on their own. */
object ScreenPresets {
    const val MAX_PRESETS = 6

    /**
     * The three presets the app starts with. They are stored under these English names, which act as
     * their stable ids: the name shown is worked out when drawing (see [displayName]), so changing the
     * headset's language changes them too, and presets saved by earlier versions keep working as they are.
     */
    val defaults = listOf(
        ScreenPreset("Sofa", ScreenLayout(width = 3.2f, distance = 2.4f)),
        ScreenPreset("Cinema", ScreenLayout(width = 7f, distance = 4.5f, curved = true, passthrough = false)),
        ScreenPreset("Desk", ScreenLayout(width = 1.4f, distance = 1f)),
    )

    /**
     * What to show for [preset]: when it is still an untouched default (the English name and the
     * default's own layout), the matching entry of [translated], given in the order of [defaults]; any
     * other preset keeps its name. Both must match so that a player's own "Desk" with another size is
     * never renamed behind their back, while one they renamed or reshaped stays exactly theirs. Needs
     * no Context: the caller supplies the translated names.
     */
    fun displayName(preset: ScreenPreset, translated: List<String>): String {
        val index = defaults.indexOfFirst { it.name == preset.name && ControlBar.same(it.layout, preset.layout) }
        return translated.getOrNull(index) ?: preset.name
    }

    /** Saves [layout] under [name], replacing a preset with the same name; the oldest goes when the list is full. */
    fun save(presets: List<ScreenPreset>, name: String, layout: ScreenLayout): List<ScreenPreset> {
        val trimmed = name.trim().take(24)
        if (trimmed.isEmpty()) return presets
        val preset = ScreenPreset(trimmed, layout.clamped())
        val index = presets.indexOfFirst { it.name.equals(trimmed, ignoreCase = true) }
        if (index >= 0) return presets.toMutableList().also { it[index] = preset }
        return (presets + preset).takeLast(MAX_PRESETS)
    }

    fun remove(presets: List<ScreenPreset>, name: String): List<ScreenPreset> =
        presets.filterNot { it.name.equals(name.trim(), ignoreCase = true) }

    fun encode(presets: List<ScreenPreset>): String = JSONArray().apply {
        presets.forEach { put(it.layout.toJson().put("name", it.name)) }
    }.toString()

    fun decode(text: String?): List<ScreenPreset>? = try {
        if (text == null) null else JSONArray(text).let { array ->
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                ScreenPreset(item.getString("name"), ScreenLayout.fromJson(item))
            }
        }
    } catch (e: Exception) {
        null
    }
}

/** Remembers the last screen layout and the player's presets between sessions. */
class ScreenLayoutStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("screen", Context.MODE_PRIVATE)

    var current: ScreenLayout
        get() = try {
            prefs.getString(KEY_CURRENT, null)?.let { ScreenLayout.fromJson(JSONObject(it)) } ?: first
        } catch (e: Exception) {
            first
        }
        set(value) = prefs.edit().putString(KEY_CURRENT, value.clamped().toJson().toString()).apply()

    /** The screen as it opens the very first time. */
    private val first: ScreenLayout get() = ScreenLayout(passthrough = app.farsofa.vr.core.Headset.roomInColour)

    var presets: List<ScreenPreset>
        get() = ScreenPresets.decode(prefs.getString(KEY_PRESETS, null)) ?: ScreenPresets.defaults
        set(value) = prefs.edit().putString(KEY_PRESETS, ScreenPresets.encode(value)).apply()

    /** Whether the screen keeps its place around the player as they walk, instead of staying put in the room. */
    var follow: Boolean
        get() = prefs.getBoolean(KEY_FOLLOW, false)
        set(value) = prefs.edit().putBoolean(KEY_FOLLOW, value).apply()

    private companion object {
        const val KEY_FOLLOW = "follow"
        const val KEY_CURRENT = "current"
        const val KEY_PRESETS = "presets"
    }
}
