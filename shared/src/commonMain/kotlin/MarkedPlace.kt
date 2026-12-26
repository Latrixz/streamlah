package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** Less than this into an episode is not a place to come back to: a look in, or the first seconds of the opening. */
const val MARKED_PLACE_MIN_MS = 30_000L

/** Where an episode watched [mark] of its [durationMs] was left, or null to start it from the beginning (not far in, or seen to its end). */
fun markedPlace(mark: Float?, durationMs: Long): Long? {
    if (mark == null || durationMs <= 0 || mark >= FINISHED) return null
    val at = (mark.toDouble() * durationMs).toLong()
    return at.takeIf { it >= MARKED_PLACE_MIN_MS }
}

/**
 * Each episode goes on where it was left (GitHub issue 42, Wisso2278): a title keeps only its last episode's place (Keep watching),
 * so episode 7 left halfway, then 8 begun, opened 7 again from its start, from its page, the episodes in the player or after the
 * app was closed. Its mark ([Store.marks], how much of it was seen, synced and backed up as it already was) says where: once the
 * stream that opened from the start ([startedAt] 0) knows its length, it goes there. Not where it opened somewhere of its own
 * (Keep watching's place, a bookmark, a party's, the place a failed stream reached), nor in a watch party, nor in the feed (which has
 * its own), nor once seen to its end.
 */
@Composable
internal fun MarkedPlace(player: Player, title: Title, episode: Episode, opens: Int, startedAt: Long, here: Boolean, /** The player was given this opening's stream (a torrent's comes later). */ given: () -> Boolean) {
    val store = LocalStore.current
    LaunchedEffect(opens, episode.data) {
        if (!here || startedAt > 0 || store.party.active || title.type == "Live" || title.source == LIVE || title.trailer) return@LaunchedEffect
        val mark = store.marks(title)[episode.id] ?: return@LaunchedEffect
        if (mark >= FINISHED) return@LaunchedEffect
        // The length of what opened now, not the episode's before (a player says its old one until the new one shows).
        val d = snapshotFlow { if (player.showing && given()) player.durationMs else 0L }.first { it > 0 }
        val at = markedPlace(mark, d) ?: return@LaunchedEffect
        if (player.positionMs < at - 5_000) player.seekTo(at)
    }
}

/**
 * Where [player] is, kept every ten seconds while it plays, and at once as the app goes away ([Store.placeNow], [Store.leaving]):
 * closed, or put away, it lost up to ten seconds. [playing]: the episode shown, once its own stream has loaded and where it is to
 * be kept (not one of the feed only swiped past); null otherwise.
 */
@Composable
internal fun KeepsPlace(player: Player, s: Screen.Play, playing: () -> Episode?) {
    val store = LocalStore.current
    val now = rememberUpdatedState(playing)
    LaunchedEffect(Unit) { while (true) { delay(10_000); if (player.playing) now.value()?.let { store.watchedIn(s, it, player.positionMs, player.durationMs) } } }
    DisposableEffect(Unit) {
        val keep = { if (player.showing) now.value()?.let { store.watchedIn(s, it, player.positionMs, player.durationMs) }; Unit }
        store.placeNow = keep
        onDispose { if (store.placeNow === keep) store.placeNow = null }
    }
}
