package com.streamlah

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/** What streamed video is kept in on this device, by whose it is ([videoOwner]). Asked one thing at a time, away from the main thread. */
interface VideoShelf {
    /** Something may be kept from before (asked without opening it). */
    val there: Boolean
    /** Whose video is kept, and when each was last used (ms). */
    fun owners(): Map<String, Long>
    fun drop(owners: Set<String>)
    /** Of [owner]'s, what was last used before [before] (ms). */
    fun drop(owner: String, before: Long)
    /** Bytes kept. */
    fun used(): Long
    /** Bytes kept at most: the longest unused goes where there is more. */
    fun most(bytes: Long)
    /** Bytes free on the device. */
    fun free(): Long
    /** Those finished and not deleted yet, for the next start where the app is closed before they are. */
    fun finished(): Set<String>
    fun finished(owners: Set<String>)
}

/** The choices of [Turning.videoCache], in megabytes. */
val VIDEO_CACHES = listOf(0, 250, 500, 1000, 2000, 5000)
/** Where the person chose none: the most, which a device with less room keeps less of ([videoRoom]); nothing on a television (the owner). */
const val VIDEO_CACHE_USUAL = 5000
/** Left free on the device whatever the person chose. */
internal const val VIDEO_ROOM_LEFT = 2_000_000_000L
/** An unfinished one is kept this long after it was last played, at least ([videoKeptMs]). */
internal const val VIDEO_KEPT_MS = 3L * 24 * 60 * 60 * 1000

/** How long an unfinished one is kept: as long as the link it last played with ([Prefs.reuseHours]), by which it is found again, where that is longer (the owner). */
fun Prefs.videoKeptMs(): Long = maxOf(VIDEO_KEPT_MS, if (reuseLinks) reuseHours * 3_600_000L else 0)
fun Prefs.videoCacheMb(tv: Boolean) = turning.videoCache.takeIf { it >= 0 } ?: if (tv) 0 else VIDEO_CACHE_USUAL
/**
 * What the piece at [url] is called in the cache, after its [owner]. One from a server on this device (an extension's own, as Eclipsia's; the engine's relay)
 * only for this [run] of the app: its port and paths are given anew at each, and may be another video's then.
 */
fun videoPiece(owner: String, url: String, run: Long) = owner + "|" + md5(if (isLocal(url)) "$run $url" else url)
/** What may be kept of [most] with [free] free on the device, what is kept already counted as free. */
fun videoRoom(most: Long, free: Long): Long = (free - VIDEO_ROOM_LEFT).coerceIn(0, most.coerceAtLeast(0))
/** An episode's (or a film's) own name in the cache: nothing on the disk says what was watched. */
fun videoOwner(t: Title, data: String) = md5(t.source + "|" + data)

/**
 * Streamed video kept on this device while it is being watched, so that going back far or opening it again doesn't load it again.
 * Only what the app says is an episode's or a film's ([belongs]): never live TV or a trailer.
 *
 * What is finished is deleted: as it ends, as it is left, or as the next one opens; at the next start where the app was closed
 * before that; and once marked as watched by hand. So is an episode left for another of its title, wherever it was left ([Store.opened]), and
 * what was kept of a stream once another of the same episode plays in its place ([shown]). What isn't goes [videoKeptMs] after it was last played, or as the limit is reached.
 * A private space's ([hiddenOwner]) goes whole as it locks ([forgetHidden]), finished or not; at the next start where the app was closed with it open.
 *
 * Its functions are the main thread's; the disk is read and written on [disk], which does one thing at a time.
 */
class VideoCache(private val shelf: VideoShelf, private val scope: CoroutineScope, private val disk: CoroutineDispatcher, private val now: () -> Long,
    /** A player let go of still writes its last piece for a moment. */ private val settleMs: Long = 1500) {
    /** Video may be kept now: chosen, room for it, and what was left from before looked through. Read as each piece is asked for. */
    @Volatile var on = false; private set
    private var most = 0L
    private var keptMs = VIDEO_KEPT_MS
    private var begun = false
    private val whose = LinkedHashMap<String, String>()
    private val held = HashMap<String, Int>()
    private val done = HashSet<String>()
    /** The stream an episode was last opened with, since when, and the last one that showed a picture. */
    private class Playing(var url: String, var since: Long, var shown: String? = null)
    private val streams = LinkedHashMap<String, Playing>()
    /** The open private space's. Written down with what is finished ([told]) before any of it is kept, so that a start after a crash deletes it. */
    private val hidden = HashSet<String>()
    private val salt = kotlin.random.Random.nextLong().toString() + kotlin.random.Random.nextLong()

    /** How much the person lets it keep, and how long what is unfinished ([videoKeptMs]), at the start and as it is changed; 0 deletes what is kept. */
    fun limit(bytes: Long, kept: Long = VIDEO_KEPT_MS) {
        if (begun && bytes == most && kept == keptMs) return
        most = bytes; keptMs = kept; begun = true
        if (bytes <= 0) { on = false; done.clear(); scope.launch { withContext(disk) { if (shelf.there) { shelf.drop(shelf.owners().keys); shelf.finished(emptySet()) } } } }
        else look()
    }
    /** What was finished, or left too long, goes; the rest by the room there is. */
    private fun look() = scope.launch {
        val bytes = most; val kept = keptMs; val busy = held.keys + hidden
        val room = withContext(disk) {
            val old = now() - kept
            val out = (shelf.finished() + shelf.owners().filterValues { it < old }.keys) - busy
            if (out.isNotEmpty()) shelf.drop(out)
            videoRoom(bytes, shelf.free() + shelf.used()).also { shelf.most(it) }
        }
        if (bytes == most) { on = room > 0; told() }
    }

    /** The stream at [url] is [owner]'s; null: not to be kept. */
    fun belongs(url: String, owner: String?) {
        whose.remove(url)
        if (owner != null) { whose[url] = owner; if (whose.size > 100) whose.remove(whose.keys.first()) }
    }
    fun ownerOf(url: String): String? = whose[url]
    /** [owner]'s name while a private space is open: another at each run of the app, so that the disk never says a title was watched in one. */
    fun hiddenOwner(owner: String) = md5("$salt|$owner")
    /** [belongs], for a private space's: [owner] is a [hiddenOwner]. */
    fun belongsHidden(url: String, owner: String) { if (hidden.add(owner)) told(); belongs(url, owner) }
    /** The private space locks: all that was kept of it is deleted at once, and once more as its players are done. */
    fun forgetHidden() {
        val out = hidden.toSet().ifEmpty { return }
        hidden.clear(); whose.entries.removeAll { it.value in out }
        done += out; told()
        scope.launch { withContext(disk) { if (shelf.there) shelf.drop(out) } }
        clearAway(out.filter { it !in held }.toSet())
    }

    /** A player opens [owner]'s, the stream at [url]. */
    fun open(owner: String, url: String? = null) {
        if (url != null) {
            val p = streams[owner]
            if (p == null) { streams[owner] = Playing(url, now()); if (streams.size > 100) streams.remove(streams.keys.first()) }
            else if (p.url != url) { p.url = url; p.since = now() }
        }
        held[owner] = (held[owner] ?: 0) + 1
        // Watched again: unfinished until it says it is ([finish]).
        if (done.remove(owner)) told()
        if (most > 0) look()
    }
    /**
     * [owner]'s shows its picture. Where another stream of it did before, what was kept of that one goes: it isn't gone back to. Only now, as one
     * that doesn't play gives way to the one before. Gone back into in a player that still had it, it is unfinished until it says it is.
     */
    fun shown(owner: String) {
        if (most <= 0) return
        if (done.remove(owner)) told()
        val p = streams[owner] ?: return
        val was = p.shown; p.shown = p.url
        // Open in two players: the other may have the one before.
        if (was == null || was == p.url || (held[owner] ?: 0) > 1) return
        val since = p.since
        scope.launch { withContext(disk) { shelf.drop(owner, since) } }
    }
    /** A player that opened [owner]'s has another now, or is gone. */
    fun letGo(owner: String, finished: Boolean) {
        val n = (held[owner] ?: 0) - 1
        if (n > 0) held[owner] = n else held.remove(owner)
        // Still open in a player (another quality of it): that one says.
        if (n > 0 || most <= 0) return
        if (finished && done.add(owner)) told()
        if (owner in done) clearAway(setOf(owner))
    }
    /** Finished, or marked as watched: deleted now, or once the players that have it are done with it. */
    fun finish(owners: Collection<String>) {
        if (most <= 0) return
        val fresh = owners.filter { it !in done }.ifEmpty { return }
        done += fresh; told()
        clearAway(fresh.filter { it !in held }.toSet())
    }
    fun finish(owner: String) = finish(listOf(owner))
    /** It has played to its end: nothing more is read of it. Should it be gone back into, that goes once it is left. */
    fun ended(owner: String) {
        if (most <= 0) return
        if (done.add(owner)) told()
        scope.launch { withContext(disk) { shelf.drop(setOf(owner)) } }
    }
    private fun clearAway(owners: Set<String>) {
        if (owners.isEmpty() || most <= 0) return
        scope.launch {
            // Twice: a last piece may be written as the first goes by.
            for (wait in listOf(settleMs, settleMs * 3)) {
                delay(wait)
                val out = owners.filter { it !in held && it in done }.toSet()
                if (out.isEmpty()) return@launch
                withContext(disk) { shelf.drop(out) }
            }
            if (done.removeAll(owners.filter { it !in held }.toSet())) told()
        }
    }
    private fun told() { val l = done + hidden; scope.launch { withContext(disk) { shelf.finished(l) } } }

    suspend fun used(): Long = withContext(disk) { if (shelf.there) shelf.used() else 0L }
    suspend fun clear() = withContext(disk) { if (shelf.there) shelf.drop(shelf.owners().keys) }
}
