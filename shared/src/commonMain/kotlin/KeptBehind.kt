package com.streamlah

/**
 * How much of what was played ExoPlayer keeps, for a jump back ([Prefs.keepBehind]), in µs: [most], until its memory is [full]. From
 * then on its share alone, [behindMb] to [aheadMb] of what is loaded ahead ([aheadUs]). It was kept by time only, and reckoned at a
 * megabyte a second: a 1080p's busiest minutes and all of a 4K take more, so what was played crowded out what was to come, until with
 * less than half a second left all of it was let go of at once and the picture broke up or stood still (GitHub issue 70, a few times
 * a film; at 720p never).
 */
internal fun keptBehind(most: Long, aheadUs: Long, full: Boolean, behindMb: Int, aheadMb: Int): Long =
    if (!full) most else minOf(most, aheadUs.coerceAtLeast(0) * behindMb / aheadMb.coerceAtLeast(1))

/** Seconds (and so megabytes) kept of what was played where memory is short. */
internal const val SMALL_BEHIND = 10
/**
 * Megabytes ExoPlayer reads ahead where the person chose none. Where memory is short ([small]), 144 with what was played, as CloudStream's
 * player has on every device (Media3's own size), but half of the app's memory ([heapMb]) at most: it was 24, some 20 s of a 10 Mbit/s film.
 * [behind]: [Prefs.keepBehind], counted in it. Only a large film fills it: no more than 50 s are read ahead.
 */
internal fun usualAhead(small: Boolean, heapMb: Long, behind: Int = 0): Int = if (!small) 96 else (minOf(144L, heapMb / 2).toInt() - (if (behind == 0) SMALL_BEHIND else behind.coerceAtLeast(0))).coerceAtLeast(24)
