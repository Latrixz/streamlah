package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow

/** One at a time, on whatever thread. */
expect class Guard() { fun lock(); fun unlock() }
internal inline fun <T> Guard.hold(f: () -> T): T { lock(); try { return f() } finally { unlock() } }

/** A [VideoShelf] the relay reads and fills: files of its own (VideoFiles), or on Android the cache ExoPlayer has (KeptVideo). Asked on whatever thread. */
interface VideoPieces : VideoShelf {
    /** How long the file kept as [name] is; null where that isn't known. */
    fun whole(name: String): Long?
    /** What is kept of it from [at] into [into]: how many bytes, 0 where none are kept from there. */
    fun read(name: String, at: Long, into: ByteArray, most: Int): Int
    /** Where what is kept of it goes on after [at]; null where nothing more is. */
    fun next(name: String, at: Long): Long?
    /** Keeps [n] of [bytes] as [name]'s from [from], but for what is kept already (two asked for the same); nothing where it is kept of a file of another length. */
    fun put(name: String, whole: Long, from: Long, bytes: ByteArray, n: Int)
    /** Another file is at its address now. */
    fun dropPiece(name: String)
    companion object {
        /** A stretch is no longer than this: it is put together in memory, and goes whole when room is made. */
        const val MOST = 2 * 1024 * 1024
    }
}

/** A server's answer as it comes: [onHead] with its code and headers (their names small), then [onData] (the bytes, how many); either stops it with false. Throws where it broke off. */
typealias AsItComes = suspend (url: String, headers: Map<String, String>, onHead: (Int, Map<String, String>) -> Boolean, onData: (ByteArray, Int) -> Boolean) -> Unit

/**
 * Between mpv and a video's server, on this device alone (127.0.0.1): what is kept of it ([VideoPieces]) comes from the disk, the rest
 * from the server, kept as it goes by. mpv's own cache on disk only grows and goes with the player. Of an HLS list the pieces come this way
 * too, and of a DASH list ([dashed]). A recording's HLS lists and keys are kept beside them ([KeptLists]); others are asked for anew each time. Asked with the headers mpv asks with.
 * The sockets are each system's (VideoDoor; Java's, SocketKeep).
 */
class VideoRelay(
    private val shelf: VideoPieces, private val run: Long,
    /** Something may be kept now ([VideoCache.on]). */ private val keeps: () -> Boolean,
    private val host: MpvHost, private val fetch: AsItComes,
    /** The most asked of a server at a time, where what isn't taken yet would fill the memory (iPhone); 0: all there is. */ private val atOnce: Long = 0,
) {
    private class Item(val url: String, val owner: String, val kind: Char, val name: String, val called: String = url)
    private val guard = Guard()
    private val items = LinkedHashMap<String, Item>()
    /** A server a DASH list's pieces are at: any address of its is had under this one's ([folder]), as the list has them by a pattern, not each by name. */
    private class Site(val origin: String, val owner: String, val kind: Char)
    private val sites = HashMap<String, Site>()
    /** Whose file turned out to be another. */
    val others = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** The HLS lists and keys kept with the pieces. */
    internal val lists = KeptLists(shelf, run, keeps, host)

    /** The path [url] is had by here: a file or a piece (p), a list (l), a recording's key (k), or something passed on and never kept (n: a live one's key or piece).
     * For the timeline's pictures ([VideoKeep.through]) a file or a piece (q), a list (m): what is kept is used, and nothing more kept. A DASH list: d, e for the pictures. */
    fun path(url: String, owner: String, kind: Char, called: String = url): String {
        val id = md5("$kind$owner|$called|$url")
        guard.hold { if (id !in items) { items[id] = Item(url, owner, kind, videoPiece(owner, called, run), called); if (items.size > MOST) items.remove(items.keys.first()) } }
        val end = if (kind in DASHES) "mpd" else if (kind in LISTS) "m3u8" else url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase().takeIf { it in ENDS }
        return "/$id" + if (end != null) ".$end" else ""
    }

    /** [url], whole, as a path here with its server's own path in it: what is written beside it, or after it, leads to what is there. */
    private fun folder(url: String, owner: String, kind: Char): String? {
        val origin = originOf(url) ?: return null; val id = md5("site$kind$owner|$origin")
        guard.hold { sites.getOrPut(id) { Site(origin, owner, kind) } }
        return "/$id" + url.substring(origin.length).ifEmpty { "/" }
    }
    private fun ofSite(target: String): Item? {
        val id = target.trimStart('/').substringBefore('/'); val s = guard.hold { sites[id] } ?: return null
        val url = s.origin + target.trimStart('/').substring(id.length).ifEmpty { "/" }
        return Item(url, s.owner, s.kind, videoPiece(s.owner, url, run))
    }

    /** Answers one request; [say]: the head, then the body's bytes, false once mpv has hung up. [home]: this relay's own address, for the lists. */
    suspend fun answer(method: String, target: String, asked: Map<String, String>, home: String, say: (ByteArray, Int) -> Boolean) {
        val out = Out(method == "HEAD", say)
        val item = guard.hold { items[target.trimStart('/').substringBefore('?').substringBefore('.')] } ?: ofSite(target)
        if (item == null || method != "GET" && method != "HEAD") { out.head(404, 0); return }
        val headers = asked.filterKeys { k -> OURS.none { it.equals(k, true) } }
        val range = asked.entries.firstOrNull { it.key.equals("Range", true) }?.value
        try { if (item.kind in LISTS) list(item, headers, home, out) else if (item.kind != 'k' || !key(item, headers, range, out)) piece(item, headers, range, home, out) }
        catch (e: CancellationException) { throw e }
        // Begun: broken off, as the server did, and mpv asks for the rest again.
        catch (e: Throwable) { println("video cache: ${e::class.simpleName} ${if (out.begun) "midway" else "at first"}"); if (!out.begun) out.head(502, 0) }
    }

    private class Out(val headOnly: Boolean, val say: (ByteArray, Int) -> Boolean) {
        var begun = false; private set
        /** Of no known length: in chunks, which say where it ends ([end]). By the connection's close alone mpv took each end for a broken connection and asked again for ever. */
        private var chunks = false
        fun head(code: Int, length: Long?, vararg more: String): Boolean {
            begun = true; chunks = length == null
            val word = when (code) { 200 -> "OK"; 206 -> "Partial Content"; 403 -> "Forbidden"; 404 -> "Not Found"; 416 -> "Range Not Satisfiable"; 502 -> "Bad Gateway"; else -> "Said" }
            val b = ("HTTP/1.1 $code $word\r\nConnection: close\r\n" + (if (length != null) "Content-Length: $length\r\n" else "Transfer-Encoding: chunked\r\n") + more.joinToString("") { "$it\r\n" } + "\r\n").encodeToByteArray()
            return say(b, b.size) && !headOnly
        }
        fun body(b: ByteArray, n: Int): Boolean {
            if (!chunks) return say(b, n)
            if (n <= 0) return true
            val c = (n.toString(16) + "\r\n").encodeToByteArray() + b.copyOf(n) + "\r\n".encodeToByteArray()
            return say(c, c.size)
        }
        /** All of it was said. Not where it broke off: then mpv is to ask for the rest. */
        fun end() { if (chunks && !headOnly) { val b = "0\r\n\r\n".encodeToByteArray(); say(b, b.size) } }
    }

    private suspend fun list(item: Item, headers: Map<String, String>, home: String, out: Out) {
        val (at, bytes) = (if (item.kind in DASHES) host.load(item.url, headers, 16_000_000) else lists.had(item.url, item.owner, headers, item.called, keep = item.kind == 'l')) ?: run { out.head(502, 0); return }
        val text = bytes.decodeToString()
        if (item.kind in DASHES) {
            val own = dashed(text, at, item.kind == 'e', host::resolve) { u, kind -> folder(u, item.owner, kind)?.let { home + it } }.encodeToByteArray()
            if (out.head(200, own.size.toLong(), "Content-Type: application/dash+xml")) out.body(own, own.size)
            return
        }
        val said = (if (text.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) listed(text, home, item.kind == 'm') { u, kind -> host.resolve(at, u)?.takeIf { it.startsWith("http", true) }?.let { path(it, item.owner, kind) } } else text).encodeToByteArray()
        if (out.head(200, said.size.toLong(), "Content-Type: application/vnd.apple.mpegurl")) out.body(said, said.size)
    }

    /** A recording's key, kept with it; false where it isn't to be had so, and is passed on as the server answers. */
    private suspend fun key(item: Item, headers: Map<String, String>, range: String?, out: Out): Boolean {
        if (range != null && range.trim() != "bytes=0-") return false
        val b = lists.key(item.url, item.owner, headers, item.called) ?: return false
        if (out.head(200, b.size.toLong(), KIND)) out.body(b, b.size)
        return true
    }

    /** Where a piece is asked for: its own address, or the one its list has had for it since that was refused. */
    private suspend fun now(item: Item) = (if (item.kind in PIECES_OF) lists.renewed(item.url, item.owner, look = true) else null) ?: item.url
    private suspend fun piece(item: Item, headers: Map<String, String>, range: String?, home: String, out: Out, /** Its list was asked for anew, and has it here now. */ by: String? = null) {
        val name = item.name; val wanted = range?.let { Regex("bytes=(\\d+)-(\\d*)").matchEntire(it.trim()) }
        val from = wanted?.groupValues?.get(1)?.toLongOrNull() ?: 0L; val to = wanted?.groupValues?.get(2)?.toLongOrNull()
        val known = item.kind !in PASSED && keeps() && (range == null || wanted != null); val keep = known && item.kind == 'p'
        val whole = if (known) shelf.whole(name) else null
        if (whole != null && from < whole) {
            val last = minOf(to ?: (whole - 1), whole - 1)
            val on = if (range == null) out.head(200, whole, "Accept-Ranges: bytes", KIND) else out.head(206, last - from + 1, "Accept-Ranges: bytes", KIND, "Content-Range: bytes $from-$last/$whole")
            if (on) go(item, headers, whole, from, last, out, to != null)
            return
        }
        // Nothing of it is known yet: the server's own answer, kept as it goes by.
        var length = -1L; var at = from; var taker: Taker? = null; var last = -1L; var asList = false; var first = true
        val short = atOnce > 0 && range != null && to == null; var no = 0
        val url = by ?: now(item); val asked = host.now()
        fetch(url, headers + (if (range == null) emptyMap() else mapOf("Range" to if (short) "bytes=$from-${from + atOnce - 1}" else range)) + UNPACKED, head@{ code, h ->
            // Refused, its address perhaps too old: its list is asked first ([KeptLists.renewed]).
            if (by == null && item.kind in PIECES_OF && code in REFUSED) { no = code; return@head false }
            val left = h["content-length"]?.toLongOrNull()?.takeIf { h["content-encoding"].let { e -> e == null || e == "identity" } } ?: -1
            val parts = code == 206; val begins = if (parts) h["content-range"]?.substringAfter("bytes ", "")?.substringBefore('-')?.trim()?.toLongOrNull() ?: from else 0L
            length = if (code == 200 || parts) wholeLength(h.mapValues { listOf(it.value) }, begins, left) else -1
            at = begins
            if (keep && (parts && begins == from || code == 200)) taker = Taker(name, length, begins)
            if (short && parts && length > 0) { last = length - 1; out.head(206, length - from, "Accept-Ranges: bytes", KIND, "Content-Range: bytes $from-$last/$length") }
            else out.head(code, left.takeIf { it >= 0 }, *listOfNotNull(h["accept-ranges"]?.let { "Accept-Ranges: $it" }, h["content-range"]?.let { "Content-Range: $it" }, KIND).toTypedArray())
        }) { b, n ->
            // A list under a name that doesn't say so: its pieces are its server's then, and none of it is kept.
            if (first && at == 0L && n >= 7 && b.decodeToString(0, 7) == "#EXTM3U") { asList = true; taker = null }
            first = false; taker?.take(b, n); at += n
            out.body(b, n)
        }
        lists.waited(item.owner, if (item.kind == 'q') "small piece" else "piece", asked)
        if (no != 0) { val u = lists.renewed(item.url, item.owner, item.kind == 'q'); if (u != null && u != url) piece(item, headers, range, home, out, u) else out.head(no, 0); return }
        taker?.end(length < 0 && !asList, to != null && at > to)
        out.end()
        if (last >= at && at > from) go(item, headers, length, at, last, out)
    }

    /**
     * From [from] to [last] of a file whose length is known: what is kept from the disk, each gap from the server. The answer is begun by
     * then, and mpv goes on to the next piece of a list where one breaks off, so the video jumps: a gap is asked for again where the server
     * failed for a moment, and found in the whole file where it gives no parts (a full cache leaves many a piece without its beginning or end).
     */
    private suspend fun go(item: Item, headers: Map<String, String>, whole: Long, from: Long, last: Long, out: Out, /** A stretch was asked for, to its end: a DASH file's piece, asked for as such again. */ stretch: Boolean = false) {
        var url = now(item); var at = from; val room = ByteArray(256 * 1024); var tries = 0; var renewed = false
        while (at <= last) {
            val n = shelf.read(item.name, at, room, minOf(room.size.toLong(), last - at + 1).toInt())
            if (n > 0) { if (!out.body(room, n)) return; at += n; continue }
            var until = minOf(last, (shelf.next(item.name, at) ?: Long.MAX_VALUE) - 1, if (atOnce > 0) at + atOnce - 1 else Long.MAX_VALUE)
            val began = at; val asked = host.now(); var hungUp = false; var other = false; var refused = false; var no = false; var before = 0L; var broke: Throwable? = null
            val taker = if (item.kind == 'p') Taker(item.name, whole, at) else null
            try {
                fetch(url, headers + mapOf("Range" to "bytes=$at-$until") + UNPACKED, { code, h ->
                    val left = h["content-length"]?.toLongOrNull() ?: -1
                    val begins = if (code == 206) h["content-range"]?.substringAfter("bytes ", "")?.substringBefore('-')?.trim()?.toLongOrNull() ?: at else 0L
                    val now = if (code == 200 || code == 206) wholeLength(h.mapValues { listOf(it.value) }, begins, left) else -1
                    other = now >= 0 && now != whole && (code == 200 || h["content-range"].orEmpty().substringAfterLast('/').trim() != "*") || code == 416
                    // All of it, from its start: what comes before is passed over, and what is kept further on is taken from it too, rather than all asked for again after that.
                    if (code == 200) { before = at; if (atOnce <= 0) until = last }
                    val failing = code == 429 || code >= 500; no = code in REFUSED
                    refused = !failing && (code != 206 && code != 200 || code == 206 && begins != at)
                    !other && !refused && !failing
                }) { b, n ->
                    val skip = minOf(before, n.toLong()).toInt(); before -= skip
                    if (skip == n) return@fetch true
                    val rest = if (skip > 0) b.copyOfRange(skip, n) else b
                    val some = minOf((n - skip).toLong(), until - at + 1).toInt()
                    taker?.take(rest, some); at += some
                    hungUp = !out.body(rest, some)
                    !hungUp && at <= until
                }
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { broke = e }
            taker?.end(false, stretch && at > last); lists.waited(item.owner, if (item.kind == 'q') "small part" else "part", asked)
            if (other) { shelf.dropPiece(item.name); others.tryEmit(item.owner); return }
            if (no && !renewed && item.kind in PIECES_OF) { val u = lists.renewed(item.url, item.owner, item.kind == 'q'); if (u != null && u != url) { url = u; renewed = true; continue } }
            if (hungUp || refused) return
            if (at > began) { tries = 0; continue }
            if (++tries > TRIES) { broke?.let { throw it }; return }
            delay(250L shl tries)
        }
    }

    /** Puts what goes by together into stretches, and has them kept. Of a file of no known length, nothing until it has come to its end. */
    private inner class Taker(val name: String, val whole: Long, var from: Long) {
        private var room = ByteArray(if (whole >= 0) minOf(VideoPieces.MOST.toLong(), (whole - from).coerceAtLeast(1)).toInt() else 256 * 1024); private var n = 0
        private var waiting: ArrayList<ByteArray>? = if (whole < 0 && from == 0L) ArrayList() else null
        fun take(b: ByteArray, count: Int) {
            if (whole < 0 && waiting == null) return
            var done = 0
            while (done < count) {
                if (n == room.size) { if (whole < 0 && room.size < VideoPieces.MOST) room = room.copyOf(minOf(room.size * 2, VideoPieces.MOST)) else { full(); if (whole < 0 && waiting == null) return } }
                val some = minOf(count - done, room.size - n)
                b.copyInto(room, n, done, done + some); n += some; done += some
            }
            // Its end: kept before mpv has it, which may ask for it again at once.
            if (whole >= 0 && n > 0 && from + n == whole) full()
        }
        private fun full() {
            if (whole >= 0) { if (keeps()) shelf.put(name, whole, from, room, n); from += n; n = 0; return }
            val w = waiting ?: return
            // Too long to hold until its length is known.
            if (w.size >= 8) { waiting = null; n = 0; return }
            w += room.copyOf(n); n = 0
        }
        /** [toEnd]: it ended by itself, and what came is all of it. [stretch]: all that was asked for came, and is kept however little it is (a DASH file's sound, 4 s at a time). */
        fun end(toEnd: Boolean, stretch: Boolean) {
            if (whole >= 0) { if (n >= LEAST || n > 0 && stretch || n > 0 && from + n == whole) full(); return }
            val w = waiting ?: return; if (!toEnd || !keeps()) return
            if (n > 0) w += room.copyOf(n)
            val all = w.sumOf { it.size.toLong() }; var at = 0L
            for (b in w) { shelf.put(name, all, at, b, b.size); at += b.size }
        }
    }

    companion object {
        private const val LISTS = "lmde"
        private const val DASHES = "de"
        /** Passed on, and no piece of anything. */
        private const val PASSED = "nk"
        private const val PIECES_OF = "pq"
        private val REFUSED = setOf(401, 403, 404, 410)
        fun kind(list: Boolean, looked: Boolean, dash: Boolean = false) = if (dash) (if (looked) 'e' else 'd') else if (looked) (if (list) 'm' else 'q') else if (list) 'l' else 'p'
        private const val MOST = 30_000
        /** A gap is asked for again as often, 3.5 seconds in all: mpv waits 15. */
        private const val TRIES = 3
        /** Less than this isn't worth a file of its own, but for a piece's end. */
        private const val LEAST = 64 * 1024
        private const val KIND = "Content-Type: application/octet-stream"
        private val UNPACKED = mapOf("Accept-Encoding" to "identity")
        private val OURS = setOf("Host", "Connection", "Range", "Accept-Encoding", "Icy-MetaData")
        private val ENDS = setOf("ts", "m4s", "mp4", "m4v", "m4a", "mkv", "webm", "mov", "avi", "flv", "aac", "mp3", "ac3", "ec3", "vtt", "m2ts")

        private fun originOf(url: String) = Regex("^https?://[^/?#]+", RegexOption.IGNORE_CASE).find(url)?.value
        /** Sent as it happens, so nothing of it is kept. */
        internal fun dashLive(text: String) = Regex("<(?:\\w+:)?MPD\\b[^>]*\\btype\\s*=\\s*[\"']dynamic[\"']").containsMatchIn(text)
        private val TAG = Regex("<!--[\\s\\S]*?-->|<(/?)(?:[\\w.-]+:)?([\\w.-]+)([^>\"']*(?:(?:\"[^\"]*\"|'[^']*')[^>\"']*)*)>")
        private val PIECES = Regex("(\\s(?:media|initialization|sourceURL|index)\\s*=\\s*)([\"'])([^\"']*)\\2")

        /**
         * A DASH list, had from [at], with its addresses made this relay's by [mine] (a whole address and what is done with its pieces). A piece's
         * address is mostly a pattern (seg-$Number$.m4s) beside the nearest BaseURL above it, or beside the list: each BaseURL is made whole
         * and the relay's, the list's own folder given as the first where it names none, and the patterns stay. Of several at one place
         * the first is used, as FFmpeg goes to no other. Those that are whole, or from their server's top, are made the relay's by themselves.
         */
        internal fun dashed(text: String, at: String, looked: Boolean, resolve: (String, String) -> String?, mine: (String, Char) -> String?): String {
            val kind = if (dashLive(text)) 'n' else kind(false, looked)
            class Level(val name: String, val above: String) { var base = above; var given = false }
            val levels = ArrayList<Level>(); val out = StringBuilder(); var done = 0
            fun whole(u: String, base: String) = when { u.startsWith("http://", true) || u.startsWith("https://", true) -> u; u.startsWith("//") -> base.substringBefore("//") + u; else -> null }
            var from = 0
            while (true) {
                val t = TAG.find(text, from) ?: break; from = t.range.last + 1
                val name = t.groupValues[2]; val said = t.groupValues[3]; if (name.isEmpty()) continue
                if (t.groupValues[1].isNotEmpty()) { val i = levels.indexOfLast { it.name == name }; if (i >= 0) while (levels.size > i) levels.removeAt(levels.size - 1); continue }
                val base = levels.lastOrNull()?.base ?: at; val alone = said.endsWith("/")
                if (name == "BaseURL") {
                    val end = if (alone) null else Regex("</(?:[\\w.-]+:)?BaseURL\\s*>").find(text, from)
                    val level = levels.lastOrNull() ?: continue
                    out.append(text, done, t.range.first)
                    val u = end?.let { text.substring(from, it.range.first) }.orEmpty().trim().removePrefix("<![CDATA[").removeSuffix("]]>").trim().replace("&amp;", "&")
                    val all = if (u.isEmpty() || level.given) null else whole(u, level.above) ?: resolve(level.above, u)
                    if (all != null) {
                        level.base = all; level.given = true
                        out.append(t.value).append((mine(all, kind) ?: all).replace("&", "&amp;")).append(end!!.value)
                    }
                    if (end != null) from = end.range.last + 1
                    done = from; continue
                }
                if (PIECES.containsMatchIn(said)) {
                    out.append(text, done, t.range.first)
                    out.append(PIECES.replace(t.value) { m ->
                        val u = m.groupValues[3]; val all = whole(u, base) ?: if (u.startsWith("/")) originOf(base)?.plus(u) else null
                        m.groupValues[1] + m.groupValues[2] + (all?.let { mine(it, kind) ?: it } ?: u) + m.groupValues[2]
                    }); done = from
                }
                if (!alone) levels += Level(name, base)
                if (name == "MPD" && !alone) {
                    // Its own BaseURL comes before its first Period: none there, the list's folder is.
                    val head = text.substring(from, Regex("<(?:[\\w.-]+:)?Period\\b").find(text, from)?.range?.first ?: text.length)
                    val folder = at.substringBefore('?').substringBefore('#').substringBeforeLast('/') + "/"
                    if (!Regex("<(?:[\\w.-]+:)?BaseURL\\b[^>]*>\\s*(?:<!\\[CDATA\\[)?[^<\\s]").containsMatchIn(head)) mine(folder, kind)?.let { f ->
                        out.append(text, done, from).append("<BaseURL>").append(f.replace("&", "&amp;")).append("</BaseURL>"); done = from }
                }
            }
            return out.append(text, done, text.length).toString()
        }

        /** An HLS list with its addresses made this relay's: its pieces and keys kept where it is a recording, passed on where it is live. */
        internal fun listed(text: String, home: String, looked: Boolean = false, path: (String, Char) -> String?): String {
            val pieces = if ("#EXT-X-ENDLIST" in text || "PLAYLIST-TYPE:VOD" in text) kind(false, looked) else 'n'; val lists = kind(true, looked); val key = if ("#EXT-X-ENDLIST" in text) 'k' else 'n'
            var list = false
            return text.lines().joinToString("\n") { l ->
                val t = l.trim()
                fun mine(u: String, kind: Char) = path(u, kind)?.let { home + it } ?: u
                when {
                    t.isEmpty() -> l
                    t.startsWith("#") -> {
                        if (t.startsWith("#EXT-X-STREAM-INF")) list = true
                        val kind = when { t.startsWith("#EXT-X-MAP") -> pieces; t.startsWith("#EXT-X-MEDIA:") || t.startsWith("#EXT-X-I-FRAME-STREAM-INF") -> lists; t.startsWith("#EXT-X-KEY") -> key; else -> 'n' }
                        Regex("URI=\"([^\"]+)\"").replace(l) { m -> "URI=\"${mine(m.groupValues[1], kind)}\"" }
                    }
                    else -> mine(t, if (list) lists else pieces).also { list = false }
                }
            }
        }
    }
}
