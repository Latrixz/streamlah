package dev.akash.cs3engine

import android.content.Context

/**
 * How many sites StreamPlay asks at once is picked by itself when it first starts, by the device's memory, and kept; later
 * it only ever lowers it. The engine told it its heap for the device's memory, so a computer was judged a weak phone (8 at
 * once, not 40) and stayed one. Its own pick is taken away as the engine starts, before any extension loads (MovieFox
 * carries a StreamPlay too), so it picks anew; one the person chose stays.
 */
internal object OwnPicks {
    private const val AT_ONCE = "provider_concurrency"
    /** What it picked itself; its versions before this was kept left none. */
    private const val PICKED = "provider_concurrency_auto"
    private val PICKS = setOf(8, 20)
    private const val DONE = "streamplay_picked_anew"

    fun forget(context: Context) {
        val prefs = context.getSharedPreferences("StreamPlay", Context.MODE_PRIVATE)
        val now = prefs.getInt(AT_ONCE, -1)
        if (now == -1) return
        val picked = prefs.getInt(PICKED, -1)
        val own = if (picked != -1) picked == now else {
            // Not told whose it is: taken for its own once, so one chosen after that stays.
            val engine = context.getSharedPreferences("cs3engine", Context.MODE_PRIVATE)
            val first = !engine.getBoolean(DONE, false)
            if (first) engine.edit().putBoolean(DONE, true).apply()
            first && now in PICKS
        }
        if (own) prefs.edit().remove(AT_ONCE).remove(PICKED).apply()
    }
}
