package com.streamlah

/**
 * How much of a video is loaded before it goes on after it ran out: more each time it does so again soon. The player's own 2 seconds let one
 * from a server just slower than the film (PixelDrain's 1 MB/s after 6 GB a day) stop again every few seconds, all the way through.
 */
internal class RunsDry {
    // Asked on the player's own thread, begun anew on the screen's.
    @kotlin.concurrent.Volatile private var last = 0L; @kotlin.concurrent.Volatile private var times = 0
    /** Milliseconds to have loaded; [at]: when it ran out, the same each time this is asked of one stop. */
    fun wait(at: Long): Long {
        if (times == 0 || at != last) { times = if (times > 0 && at - last < SOON) times + 1 else 1; last = at }
        return WAITS[minOf(times, WAITS.size) - 1]
    }
    /** Another video. */
    fun anew() { times = 0; last = 0 }
    companion object { private val WAITS = longArrayOf(10_000, 20_000, 30_000); private const val SOON = 300_000L }
}
