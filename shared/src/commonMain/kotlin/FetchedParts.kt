package com.streamlah

import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/*
 * Parts of the app that most never use, so its installer doesn't carry them (people said Streamlah TV was as big as the whole app):
 * downloaded once, when what needs them is turned on or first used. Android's; the computers and the iPhone carry theirs.
 */

/** One such part, a program (the torrent engine). */
interface FetchedPart {
    val here: Boolean
    val megabytes: Int
    /** How much of it is in (0 to 1) while it downloads, else null. */
    val progress: Float?
    /** Downloaded where it isn't here, one download for all who ask at once: what went wrong, or null. It goes on where who asked has left. */
    suspend fun get(): String?
}

/** The sounds behind a novel ([NatureSound]), each a file of its own. */
interface SoundFiles {
    fun here(key: String): Boolean
    /** Downloaded where it isn't here; false where it didn't come. */
    suspend fun get(key: String): Boolean
    suspend fun bytes(key: String): ByteArray
}

/**
 * What the person has on is fetched before it is asked for: as it is turned on, as it comes by sync, and as the app starts after an
 * update from a version that still carried it. Tried again, less and less often, until there is a connection.
 */
internal fun CoroutineScope.fetchParts(platform: Platform, prefs: () -> Prefs) {
    platform.torrentPack?.let { p -> launch { snapshotFlow { prefs().torrents }.distinctUntilChanged().collectLatest { on -> if (on) persist { p.here || p.get() == null } } } }
    platform.soundFiles?.let { f -> launch {
        snapshotFlow { prefs().ambience.let { a -> if (a.on && !Lite.on) a.mix.keys.toSet() else emptySet() } }.distinctUntilChanged()
            .collectLatest { all -> persist { coroutineScope { all.map { s -> f.here(s.key) || f.get(s.key) }.all { it } } } }
    } }
}

private suspend fun persist(done: suspend () -> Boolean) {
    var wait = 30_000L
    while (!done()) { delay(wait); wait = (wait * 2).coerceAtMost(15 * 60_000L) }
}
