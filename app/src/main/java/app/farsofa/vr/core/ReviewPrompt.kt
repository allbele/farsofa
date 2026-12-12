// SPDX-License-Identifier: AGPL-3.0-only
package app.farsofa.vr.core

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import horizon.core.android.driver.coroutines.HorizonServiceConnection
import horizon.platform.rateandreview.RateAndReview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Asks for a store review through the headset's own review panel, once, after the player has had
 * a few good sessions, and only on the console list right after one of them ended by the player's
 * choice: never at launch, during play or after an error.
 *
 * The store does not tell an app whether its player already wrote a review. Its own check
 * (canLaunchRateAndReview) answers no for someone who already reviewed, someone still on the trial,
 * and anyone it asked in the last 90 days, so it is asked before each try; and once the panel was
 * opened, the app never asks again.
 */
object ReviewPrompt {
    private const val TAG = "Farsofa"
    private const val PREFS = "review"
    private const val APP_ID = "1511746702015547"
    private const val PANEL_DELAY_MS = 2500L
    private const val CHECK_TIMEOUT_MS = 10_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var connected = false

    /** The part that decides, kept free of Android so it can be tested on the computer. */
    data class State(
        val goodSessions: Int = 0,
        val due: Boolean = false,
        val done: Boolean = false,
        val tries: Int = 0,
        val lastTryAt: Long = 0L,
    ) {
        /** A session counts when the picture was up long enough and the player left by choice. */
        fun afterSession(playedMs: Long, leftByChoice: Boolean): State {
            if (done || !leftByChoice || playedMs < GOOD_SESSION_MS) return copy(due = false)
            val sessions = goodSessions + 1
            return copy(goodSessions = sessions, due = sessions >= SESSIONS_BEFORE_ASKING)
        }

        fun shouldTry(now: Long): Boolean =
            due && !done && tries < MAX_TRIES && (tries == 0 || now - lastTryAt >= DAYS_BETWEEN_TRIES * DAY_MS)

        /** The store said yes and the panel was opened: that was the one ask. */
        fun shown(now: Long) = copy(due = false, done = true, tries = tries + 1, lastTryAt = now)

        /** The store said no, or could not be reached: maybe later, a few days and a good session from now. */
        fun notNow(now: Long) = copy(due = false, tries = tries + 1, lastTryAt = now)

        companion object {
            const val GOOD_SESSION_MS = 15 * 60_000L
            const val SESSIONS_BEFORE_ASKING = 3
            const val MAX_TRIES = 4
            const val DAYS_BETWEEN_TRIES = 7L
            const val DAY_MS = 24 * 3_600_000L
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun load(context: Context): State = prefs(context).run {
        State(getInt("sessions", 0), getBoolean("due", false), getBoolean("done", false), getInt("tries", 0), getLong("last", 0L))
    }

    private fun save(context: Context, state: State) = prefs(context).edit()
        .putInt("sessions", state.goodSessions).putBoolean("due", state.due).putBoolean("done", state.done)
        .putInt("tries", state.tries).putLong("last", state.lastTryAt).apply()

    /** Called when a stream with a real console ends. */
    fun sessionEnded(context: Context, playedMs: Long, leftByChoice: Boolean) {
        val before = load(context)
        val after = before.afterSession(playedMs, leftByChoice)
        if (after != before) save(context, after)
        Diagnostics.event("review session played=${playedMs / 1000}s byChoice=$leftByChoice good=${after.goodSessions} due=${after.due}")
    }

    /** Called when the console list is back on screen. Does nothing unless a good session just ended. */
    fun maybeAsk(activity: Activity) {
        val state = load(activity)
        val now = System.currentTimeMillis()
        if (!state.shouldTry(now)) {
            if (state.due) save(activity, state.copy(due = false))
            return
        }
        // Taken now, so leaving and coming back quickly cannot ask twice.
        save(activity, state.copy(due = false))
        val context = activity.applicationContext
        scope.launch {
            val shown = try {
                if (!connected) {
                    HorizonServiceConnection.connect(APP_ID, context)
                    connected = true
                }
                // Let the list settle first; the panel should not cover the screen while it appears.
                delay(PANEL_DELAY_MS)
                if (activity.isFinishing || activity.isDestroyed) null
                else {
                    val review = RateAndReview()
                    val allowed = withTimeout(CHECK_TIMEOUT_MS) { review.canLaunchRateAndReview().canViewerRateAndReview }
                    if (allowed) review.rateAndReviewLauncher()
                    allowed
                }
            } catch (e: Throwable) {
                // An older system without the panel, no network, or a build not from the store.
                Log.w(TAG, "Review panel unavailable", e)
                Diagnostics.event("review unavailable: ${e.javaClass.simpleName} ${e.message}")
                false
            }
            when (shown) {
                null -> save(context, load(context).copy(due = true))
                true -> save(context, load(context).shown(System.currentTimeMillis()))
                false -> save(context, load(context).notNow(System.currentTimeMillis()))
            }
            Diagnostics.event("review asked shown=$shown")
        }
    }
}
