package eu.kanade.tachiyomi.source

/** Tsundoku's: how far apart a source's requests should be, which it keeps to itself as well. Never asked here. */
interface RateLimited {
    val minimumDelayMillis: Long
    val recommendedDelayMillis: Long get() = minimumDelayMillis
    val recommendedPermits: Int get() = 1
}
