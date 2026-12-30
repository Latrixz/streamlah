package com.streamlah

import kotlinx.coroutines.CancellationException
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
 * too; the lists and their keys are asked for anew each time and never kept. Asked with the headers mpv asks with.
 * The sockets are each system's (VideoDoor; Java's, SocketKeep).
 */
class VideoRelay(
    private val shelf: VideoPieces, private val run: Long,
    /** Something may be kept now ([VideoCache.on]). */ private val keeps: () -> Boolean,
    private val host: MpvHost, private val fetch: AsItComes,
    /** The most asked of a server at a time, where what isn't taken yet would fill the memory (iPhone); 0: all there is. */ private val atOnce: Long = 0,
) {
    private class Item(val url: String, val owner: String, val kind: Char, val name: String)
    private val guard = Guard()
    private val items = LinkedHashMap<String, Item>()
    /** Whose file turned out to be another. */
    val others = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** The path [url] is had by here: a file or a piece (p), a list (l), or something passed on and never kept (n: a key, a live piece).
     * For the timeline's pictures ([VideoKeep.through]) a file or a piece (q), a list (m): what is kept is used, and nothing more kept. */
    fun path(url: String, owner: String, kind: Char, called: String = url): String {
        val id = md5("$kind$owner|$called|$url")
        guard.hold { if (id !in items) { items[id] = Item(url, owner, kind, videoPiece(owner, called, run)); if (items.size > MOST) items.remove(items.keys.first()) } }
        val end = if (kind in LISTS) "m3u8" else url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase().takeIf { it in ENDS }
        return "/$id" + if (end != null) ".$end" else ""
    }

    /** Answers one request; [say]: the head, then the body's bytes, false once mpv has hung up. [home]: this relay's own address, for the lists. */
    suspend fun answer(method: String, target: String, asked: Map<String, String>, home: String, say: (ByteArray, Int) -> Boolean) {
        val out = Out(method == "HEAD", say)
        val item = guard.hold { items[target.trimStart('/').substringBefore('?').substringBefore('.')] }
        if (item == null || method != "GET" && method != "HEAD") { out.head(404, 0); return }
        val headers = asked.filterKeys { k -> OURS.none { it.equals(k, true) } }
        val range = asked.entries.firstOrNull { it.key.equals("Range", true) }?.value
        try { if (item.kind in LISTS) list(item, headers, home, out) else piece(item, headers, range, home, out) }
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
        val (at, bytes) = host.load(item.url, headers, 16_000_000) ?: run { out.head(502, 0); return }
        val text = bytes.decodeToString()
        val said = (if (text.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) listed(text, home, item.kind == 'm') { u, kind -> host.resolve(at, u)?.takeIf { it.startsWith("http", true) }?.let { path(it, item.owner, kind) } } else text).encodeToByteArray()
        if (out.head(200, said.size.toLong(), "Content-Type: application/vnd.apple.mpegurl")) out.body(said, said.size)
    }

    private suspend fun piece(item: Item, headers: Map<String, String>, range: String?, home: String, out: Out) {
        val name = item.name; val wanted = range?.let { Regex("bytes=(\\d+)-(\\d*)").matchEntire(it.trim()) }
        val from = wanted?.groupValues?.get(1)?.toLongOrNull() ?: 0L; val to = wanted?.groupValues?.get(2)?.toLongOrNull()
        val known = item.kind != 'n' && keeps() && (range == null || wanted != null); val keep = known && item.kind == 'p'
        val whole = if (known) shelf.whole(name) else null
        if (whole != null && from < whole) {
            val last = minOf(to ?: (whole - 1), whole - 1)
            val on = if (range == null) out.head(200, whole, "Accept-Ranges: bytes", KIND) else out.head(206, last - from + 1, "Accept-Ranges: bytes", KIND, "Content-Range: bytes $from-$last/$whole")
            if (on) go(item, headers, whole, from, last, out)
            return
        }
        // Nothing of it is known yet: the server's own answer, kept as it goes by.
        var length = -1L; var at = from; var taker: Taker? = null; var last = -1L; var asList = false; var first = true
        val short = atOnce > 0 && range != null && to == null
        fetch(item.url, headers + (if (range == null) emptyMap() else mapOf("Range" to if (short) "bytes=$from-${from + atOnce - 1}" else range)) + UNPACKED, { code, h ->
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
        taker?.end(length < 0 && !asList)
        out.end()
        if (last >= at && at > from) go(item, headers, length, at, last, out)
    }

    /** From [from] to [last] of a file whose length is known: what is kept from the disk, each gap from the server. */
    private suspend fun go(item: Item, headers: Map<String, String>, whole: Long, from: Long, last: Long, out: Out) {
        var at = from; val room = ByteArray(256 * 1024)
        while (at <= last) {
            val n = shelf.read(item.name, at, room, minOf(room.size.toLong(), last - at + 1).toInt())
            if (n > 0) { if (!out.body(room, n)) return; at += n; continue }
            val until = minOf(last, (shelf.next(item.name, at) ?: Long.MAX_VALUE) - 1, if (atOnce > 0) at + atOnce - 1 else Long.MAX_VALUE)
            val began = at; var hungUp = false; var other = false; var refused = false; val taker = if (item.kind == 'p') Taker(item.name, whole, at) else null
            fetch(item.url, headers + mapOf("Range" to "bytes=$at-$until") + UNPACKED, { code, h ->
                val left = h["content-length"]?.toLongOrNull() ?: -1
                val begins = if (code == 206) h["content-range"]?.substringAfter("bytes ", "")?.substringBefore('-')?.trim()?.toLongOrNull() ?: at else 0L
                val now = if (code == 200 || code == 206) wholeLength(h.mapValues { listOf(it.value) }, begins, left) else -1
                other = now >= 0 && now != whole && (code == 200 || h["content-range"].orEmpty().substringAfterLast('/').trim() != "*") || code == 416
                refused = code != 206 && code != 200 || begins != at
                !other && !refused
            }) { b, n ->
                val some = minOf(n.toLong(), until - at + 1).toInt()
                taker?.take(b, some); at += some
                hungUp = !out.body(b, some)
                !hungUp && at <= until
            }
            taker?.end(false)
            if (other) { shelf.dropPiece(item.name); others.tryEmit(item.owner); return }
            if (hungUp || refused || at == began) return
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
        }
        private fun full() {
            if (whole >= 0) { if (keeps()) shelf.put(name, whole, from, room, n); from += n; n = 0; return }
            val w = waiting ?: return
            // Too long to hold until its length is known.
            if (w.size >= 8) { waiting = null; n = 0; return }
            w += room.copyOf(n); n = 0
        }
        /** [toEnd]: it ended by itself, and what came is all of it. */
        fun end(toEnd: Boolean) {
            if (whole >= 0) { if (n >= LEAST || n > 0 && from + n == whole) full(); return }
            val w = waiting ?: return; if (!toEnd || !keeps()) return
            if (n > 0) w += room.copyOf(n)
            val all = w.sumOf { it.size.toLong() }; var at = 0L
            for (b in w) { shelf.put(name, all, at, b, b.size); at += b.size }
        }
    }

    companion object {
        private const val LISTS = "lm"
        fun kind(list: Boolean, looked: Boolean) = if (looked) (if (list) 'm' else 'q') else if (list) 'l' else 'p'
        private const val MOST = 30_000
        /** Less than this isn't worth a file of its own, but for a piece's end. */
        private const val LEAST = 64 * 1024
        private const val KIND = "Content-Type: application/octet-stream"
        private val UNPACKED = mapOf("Accept-Encoding" to "identity")
        private val OURS = setOf("Host", "Connection", "Range", "Accept-Encoding", "Icy-MetaData")
        private val ENDS = setOf("ts", "m4s", "mp4", "m4v", "m4a", "mkv", "webm", "mov", "avi", "flv", "aac", "mp3", "ac3", "ec3", "vtt", "m2ts")

        /** An HLS list with its addresses made this relay's: its pieces kept where it is a recording, passed on where it is live, its keys passed on. */
        internal fun listed(text: String, home: String, looked: Boolean = false, path: (String, Char) -> String?): String {
            val pieces = if ("#EXT-X-ENDLIST" in text || "PLAYLIST-TYPE:VOD" in text) kind(false, looked) else 'n'; val lists = kind(true, looked)
            var list = false
            return text.lines().joinToString("\n") { l ->
                val t = l.trim()
                fun mine(u: String, kind: Char) = path(u, kind)?.let { home + it } ?: u
                when {
                    t.isEmpty() -> l
                    t.startsWith("#") -> {
                        if (t.startsWith("#EXT-X-STREAM-INF")) list = true
                        val kind = when { t.startsWith("#EXT-X-MAP") -> pieces; t.startsWith("#EXT-X-MEDIA:") || t.startsWith("#EXT-X-I-FRAME-STREAM-INF") -> lists; else -> 'n' }
                        Regex("URI=\"([^\"]+)\"").replace(l) { m -> "URI=\"${mine(m.groupValues[1], kind)}\"" }
                    }
                    else -> mine(t, if (list) lists else pieces).also { list = false }
                }
            }
        }
    }
}
