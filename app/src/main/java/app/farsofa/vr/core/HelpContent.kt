// SPDX-License-Identifier: AGPL-3.0-only

package app.farsofa.vr.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URL
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

/** The native screen a help topic can lead to. Unknown names in the file are ignored, so old apps survive new files. */
enum class HelpOpen(val key: String) {
    ConsoleGuide("console_guide"),
    ControllerGuide("controller_guide"),
    VideoSettings("video_settings"),
    ControllerSettings("controller_settings"),
    Report("report");

    companion object {
        fun fromKey(key: String?): HelpOpen? = entries.firstOrNull { it.key == key }
    }
}

class HelpTopic(
    val id: String,
    val title: String,
    val summary: String,
    val body: List<String>,
    val steps: List<String>,
    val open: HelpOpen?,
)

/** A message for the top of the console list, shown until the player closes it. [id] is what is remembered as closed. */
class HelpNotice(val id: String, val title: String, val body: String)

class HelpContent(val version: Int, val minApp: Int, val notice: HelpNotice?, val topics: List<HelpTopic>) {
    fun topic(id: String): HelpTopic? = topics.firstOrNull { it.id == id }

    companion object {
        const val MAX_TOPICS = 40
        const val MAX_PARAGRAPHS = 12
        const val MAX_STEPS = 12
        const val MAX_TEXT = 2000
        const val MAX_DEPTH = 16
        const val MAX_NOTICE_TITLE = 120
        const val MAX_NOTICE_BODY = 400

        /**
         * Reads a help file. The file can come from the internet, so nothing in it is trusted: wrong
         * types and missing fields are skipped rather than failing, the sizes are capped, and
         * null comes back when it is not a help file at all or asks for a newer app than [appVersion].
         */
        fun parse(text: String, appVersion: Int): HelpContent? {
            // The JSON reader recurses once per level, and a file of nothing but brackets would run it
            // out of stack: an Error, which no catch for Exception stops. A help file is three levels deep.
            if (tooDeep(text)) return null
            val root = try { JSONObject(text) } catch (e: Throwable) { return null }
            val minApp = number(root.opt("min_app")) ?: 0
            if (minApp > appVersion) return null
            val topics = LinkedHashMap<String, HelpTopic>()
            val array = root.opt("topics") as? JSONArray ?: return null
            for (index in 0 until array.length()) {
                if (topics.size >= MAX_TOPICS) break
                val item = array.opt(index) as? JSONObject ?: continue
                val id = clip(item.opt("id") as? String)?.trim().orEmpty()
                val title = clip(item.opt("title") as? String)?.trim().orEmpty()
                if (id.isEmpty() || title.isEmpty() || id in topics) continue
                topics[id] = HelpTopic(
                    id, title,
                    summary = clip(item.opt("summary") as? String).orEmpty(),
                    body = strings(item.opt("body"), MAX_PARAGRAPHS),
                    steps = strings(item.opt("steps"), MAX_STEPS),
                    open = HelpOpen.fromKey(item.opt("open") as? String),
                )
            }
            if (topics.isEmpty()) return null
            return HelpContent(number(root.opt("version")) ?: 0, minApp, notice(root.opt("notice")), topics.values.toList())
        }

        /** True when brackets outside strings nest deeper than [MAX_DEPTH]. */
        private fun tooDeep(text: String): Boolean {
            var depth = 0
            var inString = false
            var escaped = false
            for (c in text) {
                if (inString) {
                    if (escaped) escaped = false
                    else if (c == '\\') escaped = true
                    else if (c == '"') inString = false
                } else when (c) {
                    '"' -> inString = true
                    '{', '[' -> if (++depth > MAX_DEPTH) return true
                    '}', ']' -> depth--
                }
            }
            return false
        }

        private fun notice(value: Any?): HelpNotice? {
            val item = value as? JSONObject ?: return null
            val id = clip(item.opt("id") as? String)?.trim().orEmpty()
            // Short on purpose: the notice sits above the console list and must not push it off the screen.
            val title = clip(item.opt("title") as? String)?.trim().orEmpty().take(MAX_NOTICE_TITLE)
            val body = clip(item.opt("body") as? String)?.trim().orEmpty().take(MAX_NOTICE_BODY)
            if (id.isEmpty() || (title.isEmpty() && body.isEmpty())) return null
            return HelpNotice(id, title, body)
        }

        /** The non-empty strings of an array, at most [limit]; anything else in it is skipped. */
        private fun strings(value: Any?, limit: Int): List<String> {
            val array = value as? JSONArray ?: return emptyList()
            val out = ArrayList<String>()
            for (index in 0 until array.length()) {
                if (out.size >= limit) break
                val text = clip(array.opt(index) as? String)?.trim()
                if (!text.isNullOrEmpty()) out += text
            }
            return out
        }

        private fun number(value: Any?): Int? = (value as? Number)?.toInt()

        /** Cuts at [MAX_TEXT] characters without leaving half of an emoji or other surrogate pair behind. */
        private fun clip(text: String?): String? {
            if (text == null || text.length <= MAX_TEXT) return text
            val end = if (Character.isHighSurrogate(text[MAX_TEXT - 1])) MAX_TEXT - 1 else MAX_TEXT
            return text.substring(0, end)
        }
    }
}

/**
 * Where the help texts come from and how they stay current without a new version of the app.
 * The files inside the app are always there; a newer copy fetched from the internet wins when it is valid.
 */
object Help {
    /** The one place that names where the files are fetched from. */
    const val BASE_URL = "https://raw.githubusercontent.com/allbele/farsofa/main/app/src/main/assets/help/"

    private val LANGUAGES = setOf("en", "pt", "es", "de", "fr", "ja")
    private const val MIN_INTERVAL_MS = 12L * 60 * 60 * 1000
    private const val TIMEOUT_MS = 6000
    private const val MAX_BYTES = 200 * 1024
    private const val MAX_REDIRECTS = 2
    private const val PREFS = "help"
    private const val KEY_LAST_TRY = "lastTry"
    private const val KEY_CLOSED_NOTICE = "closedNotice"

    @Volatile private var triedThisRun = false

    /** The file language for the system's language; English for any the app has no file for. */
    fun language(): String = Locale.getDefault().language.let { if (it in LANGUAGES) it else "en" }

    fun appVersion(context: Context): Int = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionCode
    } catch (e: Exception) { 0 }

    private fun cacheFile(context: Context, language: String) = File(File(context.filesDir, "help"), "$language.json")

    private fun embedded(context: Context, language: String, appVersion: Int): HelpContent? = try {
        context.assets.open("help/$language.json").use { HelpContent.parse(it.readBytes().toString(Charsets.UTF_8), appVersion) }
    } catch (e: Exception) { null }

    /** Cached copy, then the app's own file for the system language, then the app's English file. */
    fun load(context: Context): HelpContent {
        val app = appVersion(context)
        val language = language()
        val own = embedded(context, language, app)
        val cached = try {
            val file = cacheFile(context, language)
            if (file.isFile && file.length() <= MAX_BYTES) HelpContent.parse(file.readText(), app) else null
        } catch (e: Exception) { null }
        if (cached != null && cached.version >= (own?.version ?: 0)) return cached
        return own ?: embedded(context, "en", app) ?: HelpContent(0, 0, null, emptyList())
    }

    fun noticeClosed(context: Context, id: String): Boolean = prefs(context).getString(KEY_CLOSED_NOTICE, null) == id

    fun closeNotice(context: Context, id: String) {
        prefs(context).edit().putString(KEY_CLOSED_NOTICE, id).apply()
    }

    private fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Fetches a newer help file in the background: once per opening of the app and at most every 12
     * hours, never while a game is open (the game ties the process to the console's network), and
     * without ever telling the player. Only a file that parses is kept.
     */
    fun updateInBackground(context: Context) {
        val app = context.applicationContext
        if (triedThisRun || Lan.inSession) return
        val prefs = prefs(app)
        val now = System.currentTimeMillis()
        val last = prefs.getLong(KEY_LAST_TRY, 0L)
        if (now - last in 0 until MIN_INTERVAL_MS) return
        triedThisRun = true
        prefs.edit().putLong(KEY_LAST_TRY, now).apply()
        Thread({
            try {
                val language = language()
                val version = appVersion(app)
                val text = download(URL(BASE_URL + "$language.json"))
                val content = HelpContent.parse(text, version) ?: throw IllegalStateException("not a help file")
                val file = cacheFile(app, language)
                file.parentFile?.mkdirs()
                val temp = File(file.parentFile, "$language.tmp")
                temp.writeText(text)
                if (!temp.renameTo(file)) throw IllegalStateException("could not save")
                Diagnostics.event("help updated to version ${content.version}")
            } catch (e: Throwable) {
                Diagnostics.event("help update failed: ${(e.message ?: e.javaClass.simpleName).take(60)}")
            }
        }, "farsofa-help").apply { isDaemon = true }.start()
    }

    /** HTTPS only; a redirect is followed only to the same host, and no header is added to the request. */
    private fun download(first: URL): String {
        var url = first
        repeat(MAX_REDIRECTS + 1) {
            if (url.protocol != "https") throw IllegalStateException("not https")
            val connection = url.openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.instanceFollowRedirects = false
                val code = connection.responseCode
                if (code in 300..399) {
                    val next = URL(url, connection.getHeaderField("Location") ?: throw IllegalStateException("redirect without target"))
                    if (next.host != url.host) throw IllegalStateException("redirect to another host")
                    url = next
                    return@repeat
                }
                if (code != 200) throw IllegalStateException("status $code")
                val out = ByteArrayOutputStream()
                connection.inputStream.use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        if (out.size() > MAX_BYTES) throw IllegalStateException("too large")
                    }
                }
                return out.toByteArray().toString(Charsets.UTF_8)
            } finally {
                connection.disconnect()
            }
        }
        throw IllegalStateException("too many redirects")
    }
}
