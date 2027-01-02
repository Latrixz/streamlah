package com.streamlah

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A recording's HLS lists and their keys, kept beside its pieces in the video cache. Each was asked of its server three times and more at every
 * start (the app, then mpv twice, and the key), so a video all on the disk already still took two seconds to show (the owner's iPhone, Keep
 * watching). Asked once now, and not at all once kept. They are pieces of their own in the cache, so they go whenever its video does.
 *
 * The addresses in a kept list grow old (a pass in them runs out). Nothing is asked ahead for that: a piece that is refused has its list asked for
 * anew, and is had by the address it has there ([renewed]), kept under its old name. Where that can't be, the list is let go and [stale] says so.
 * A list that grows (live) is never kept.
 */
internal class KeptLists(private val shelf: VideoPieces, private val run: Long, private val keeps: () -> Boolean, private val host: MpvHost) {
    private class Had(val at: String, val bytes: ByteArray) { val text by lazy { bytes.decodeToString() } }
    /** A list that came from the disk, whose addresses may be old. */
    private inner class Old(val name: String, val owner: String, val url: String, val headers: Map<String, String>, val list: Had) {
        val places: Map<String, Int> by lazy { addresses(list).withIndex().reversed().associate { (i, u) -> u to i } }
        val lock = Mutex(); var tried: Long? = null; var fresh: List<String>? = null
    }
    private val guard = Guard()
    private val olds = LinkedHashMap<String, Old>()
    /** Lists of sizes had a moment ago: kept once one of their own lists turns out to be a recording's. */
    private val waiting = LinkedHashMap<String, Triple<String, Long, Had>>()
    private val locks = LinkedHashMap<String, Mutex>()
    /** When each was last had from its server: one had just now isn't too old, whatever its server refuses of it. */
    private val got = LinkedHashMap<String, Long>()
    private val counts = LinkedHashMap<String, IntArray>()
    /** What was waited for, in turn: a list, a key, a piece, and how long each took. */
    private val waits = LinkedHashMap<String, ArrayList<String>>()
    /** Whose kept list is of no use any more: it is gone, and what plays by it is to be opened anew. */
    val stale = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private fun nameOf(owner: String, called: String, what: String) = videoPiece(owner, "$called#$what", run)
    private fun lockOf(name: String) = guard.hold { locks.getOrPut(name) { Mutex() }.also { if (locks.size > 200) locks.remove(locks.keys.first()) } }
    private fun count(owner: String, kept: Boolean) = guard.hold { counts.getOrPut(owner) { IntArray(2) }[if (kept) 1 else 0]++; if (counts.size > 20) counts.remove(counts.keys.first()) }
    /** How many times [owner]'s lists were asked of their server and had from the disk since this was last asked. */
    fun told(owner: String): String? = guard.hold { counts.remove(owner) to waits.remove(owner) }.let { (c, w) ->
        if (c == null && w == null) null else "lists: ${c?.get(0) ?: 0} asked, ${c?.get(1) ?: 0} kept; from the server: ${w?.joinToString().orEmpty().ifEmpty { "nothing" }}"
    }
    /** [what] of [owner]'s came from its server, asked for at [since]. */
    fun waited(owner: String, what: String, since: Long) { val s = (host.now() - since) / 100; guard.hold { waits.getOrPut(owner) { ArrayList() }.let { if (it.size < 24) it += "$what ${s / 10}.${s % 10}" }; if (waits.size > 20) waits.remove(waits.keys.first()) } }
    private suspend fun load(url: String, owner: String, headers: Map<String, String>, most: Int, what: String): Pair<String, ByteArray>? { val t = host.now(); return try { host.load(url, headers, most) } finally { waited(owner, what, t) } }

    /** The list at [url], [owner]'s, and where it was had; [called] as in [VideoKeep.through]. [keep]: it may be kept. Null where it doesn't come. */
    suspend fun had(url: String, owner: String, headers: Map<String, String>, called: String = url, most: Int = MOST, keep: Boolean = true): Pair<String, ByteArray>? {
        val name = nameOf(owner, called, "list")
        // One at a time: what is asked for twice at once is asked of the server once.
        return lockOf(name).withLock {
            val asked = headers.filterKeys { !it.equals("Range", true) }
            fromDisk(name)?.let { h ->
                count(owner, true)
                guard.hold { if (olds[name]?.list?.bytes?.contentEquals(h.bytes) != true) { olds.remove(name); olds[name] = Old(name, owner, url, asked, h); if (olds.size > 24) olds.remove(olds.keys.first()) } }
                if (ENDS in h.text) above(owner)
                return@withLock h.at to h.bytes
            }
            guard.hold { waiting[name] }?.let { (_, then, h) -> if (host.now() - then < 15_000) return@withLock h.at to h.bytes }
            count(owner, false)
            val h = load(url, owner, asked, most, if (keep) "list" else "small list")?.let { Had(it.first, it.second) } ?: return@withLock null
            guard.hold { got[name] = host.now(); if (got.size > 200) got.remove(got.keys.first()) }
            if (keep && keeps() && h.text.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) {
                if (SIZES in h.text) guard.hold { waiting[name] = Triple(owner, host.now(), h); if (waiting.size > 8) waiting.remove(waiting.keys.first()) }
                else if (ENDS in h.text) { toDisk(name, h); above(owner) }
            }
            h.at to h.bytes
        }
    }

    /** One of [owner]'s lists is a recording's: so are the lists of sizes above it. */
    private fun above(owner: String) = guard.hold { waiting.filterValues { it.first == owner }.also { l -> l.keys.forEach(waiting::remove) } }.forEach { (n, w) -> toDisk(n, w.third) }

    /** The sound [owner]'s was last heard in, as mpv numbers it, in a video with the sounds [of] says; null where it was never chosen. */
    fun sound(owner: String, of: String): String? = fromDisk(nameOf(owner, of, "sound"))?.bytes?.decodeToString()?.takeIf { it.toIntOrNull() != null }
    fun sound(owner: String, of: String, id: String) { if (keeps() && sound(owner, of) != id) toDisk(nameOf(owner, of, "sound"), Had("", id.encodeToByteArray())) }

    /** The key at [url] of a recording of [owner]'s: small, and the same at each start. Null where it doesn't come, or isn't one. */
    suspend fun key(url: String, owner: String, headers: Map<String, String>, called: String = url): ByteArray? {
        val name = nameOf(owner, called, "key")
        return lockOf(name).withLock {
            fromDisk(name)?.bytes ?: load(url, owner, headers.filterKeys { !it.equals("Range", true) }, 1024, "key")?.takeIf { it.second.size == KEY }?.let { (at, b) -> if (keeps()) toDisk(name, Had(at, b)); b }
        }
    }

    /**
     * The address the piece at [url] has now, its own being refused: its list is asked for anew (once a minute at most), and the one above it where
     * that list's own address is old too. Null where it is the same, or isn't in a list that was kept. [look]: what is known of it, with nothing asked anew.
     */
    suspend fun renewed(url: String, owner: String, look: Boolean = false): String? {
        val o = guard.hold { olds.values.toList() }.lastOrNull { it.owner == owner && (!look || it.fresh != null) && SIZES !in it.list.text && url in it.places } ?: return null
        if (look) return o.fresh?.getOrNull(o.places.getValue(url))?.takeIf { it != url }
        return o.lock.withLock {
            if (guard.hold { olds[o.name] !== o }) return@withLock null
            if (o.tried.let { it == null || host.now() - it > 60_000 }) {
                o.tried = host.now(); o.fresh = fresh(o) ?: o.fresh
                if (o.fresh == null && guard.hold { got[o.name] }.let { it == null || host.now() - it > 600_000 }) { println("video cache: a kept list is too old"); forget(owner); stale.tryEmit(owner); return@withLock null }
            }
            o.fresh?.getOrNull(o.places.getValue(url))?.takeIf { it != url }
        }
    }
    /** What is kept of [owner]'s lists goes, and their keys, to be asked for anew. */
    fun forget(owner: String) {
        val of = guard.hold { waiting.keys.removeAll(waiting.filterValues { it.first == owner }.keys.toSet()); olds.values.filter { it.owner == owner }.onEach { olds.remove(it.name) } }
        for (o in of) { shelf.dropPiece(o.name); for (k in keys(o.list)) shelf.dropPiece(nameOf(owner, k, "key")) }
    }

    private suspend fun fresh(o: Old): List<String>? {
        suspend fun ask(u: String, h: Map<String, String>): Had? { count(o.owner, false); return runCatching { load(u, o.owner, h, MOST, "list anew") }.getOrNull()?.let { Had(it.first, it.second) } }
        fun same(a: Had, b: Had) = shape(a.text) == shape(b.text)
        var now = ask(o.url, o.headers)?.takeIf { ENDS in it.text && same(it, o.list) }
        if (now == null) {
            val above = guard.hold { olds.values.toList() }.lastOrNull { it.owner == o.owner && SIZES in it.list.text && o.url in it.places } ?: return null
            val sizes = ask(above.url, above.headers)?.takeIf { same(it, above.list) } ?: return null
            val u = addresses(sizes).getOrNull(above.places.getValue(o.url)) ?: return null
            now = ask(u, o.headers)?.takeIf { ENDS in it.text && same(it, o.list) } ?: return null
        }
        // Locked with the same key still: mpv has the one it was given.
        val was = keys(o.list); val are = keys(now)
        for ((a, b) in was.zip(are)) if (a != b) {
            val old = fromDisk(nameOf(o.owner, a, "key"))?.bytes ?: runCatching { host.load(a, o.headers, 1024) }.getOrNull()?.second ?: return null
            if (runCatching { host.load(b, o.headers, 1024) }.getOrNull()?.second?.contentEquals(old) != true) return null
        }
        return addresses(now).takeIf { it.size == addresses(o.list).size }
    }
    /** Every address in it, whole, in turn: its pieces, their beginnings, or the lists of a list of sizes. Not its keys. */
    private fun addresses(h: Had): List<String> = h.text.lines().map { it.trim() }.mapNotNull { l ->
        val u = if (l.startsWith("#EXT-X-MAP") || l.startsWith("#EXT-X-MEDIA:")) attributes(l)["URI"] else l.takeIf { it.isNotEmpty() && !it.startsWith("#") }
        u?.let { host.resolve(h.at, it) ?: it }
    }
    private fun keys(h: Had): List<String> = h.text.lines().filter { it.startsWith("#EXT-X-KEY") }.mapNotNull { attributes(it)["URI"] }.distinct().map { host.resolve(h.at, it) ?: it }
    /** What a list says but for its addresses: two of one shape are of the same pieces. */
    fun shape(text: String): List<String> = text.lines().map { it.trim() }.mapNotNull { l -> when {
        l.isEmpty() -> null
        !l.startsWith("#") -> "piece"
        l.startsWith("#EXTINF") || l.startsWith("#EXT-X-BYTERANGE") -> l.substringBefore(',')
        l.startsWith("#EXT-X-KEY") || l.startsWith("#EXT-X-MAP") || l.startsWith("#EXT-X-MEDIA:") || l.startsWith(SIZES) -> l.substringBefore(':') + (attributes(l) - "URI")
        else -> null
    } }

    private fun fromDisk(name: String): Had? = runCatching {
        if (!keeps()) return null
        val whole = shelf.whole(name)?.takeIf { it in 1..MOST } ?: return null
        val all = ByteArray(whole.toInt()); val room = ByteArray(256 * 1024); var n = 0
        while (n < all.size) { val got = shelf.read(name, n.toLong(), room, minOf(room.size, all.size - n)); if (got <= 0) return null; room.copyInto(all, n, 0, got); n += got }
        val a = all.indexOf(NEW); val b = (a + 1 until all.size).firstOrNull { all[it] == NEW } ?: return null
        val at = all.decodeToString(a + 1, b)
        // Had from this device's own server in a run before: it is at another port now.
        if (a < 0 || isLocal(at) && all.decodeToString(0, a) != "$run") null else Had(at, all.copyOfRange(b + 1, all.size))
    }.getOrNull()
    private fun toDisk(name: String, h: Had) {
        val all = "$run\n${h.at}\n".encodeToByteArray() + h.bytes; if (all.size > MOST) return
        runCatching { shelf.dropPiece(name); for (i in all.indices step VideoPieces.MOST) all.copyOfRange(i, minOf(i + VideoPieces.MOST, all.size)).let { shelf.put(name, all.size.toLong(), i.toLong(), it, it.size) } }
    }

    companion object {
        private const val ENDS = "#EXT-X-ENDLIST"; private const val SIZES = "#EXT-X-STREAM-INF"
        private const val MOST = 16_000_000; private const val KEY = 16; private const val NEW = '\n'.code.toByte()
    }
}
