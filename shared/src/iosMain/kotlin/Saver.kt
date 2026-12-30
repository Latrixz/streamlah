@file:OptIn(ExperimentalForeignApi::class)
package com.streamlah

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.*
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import okio.buffer
import platform.Foundation.*
import kotlin.concurrent.AtomicInt
import kotlin.concurrent.AtomicLong

/** Keeps a stream as files in a folder, as Java's does: the same names, so either goes on from what is there. */
internal class IosSaver {
    private val files = FileSystem.SYSTEM
    private fun size(p: Path) = files.metadataOrNull(p)?.size ?: 0L
    private fun text(p: Path) = if (files.exists(p)) files.read(p) { readUtf8() } else null
    private fun put(p: Path, t: String) = files.write(p) { writeUtf8(t) }
    private fun full(e: Throwable) = generateSequence(e) { it.cause }.any { it.message?.contains("ENOSPC") == true || it.message?.contains("No space", true) == true }

    suspend fun save(url: String, hls: Boolean, headers: Map<String, String>, dir: Path, name: String, most: Int, parallel: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): Path = withContext(Dispatchers.Default) {
        files.createDirectories(dir)
        if (hls) list(url, headers, dir, most, parallel, wants, told) else file(url, headers, dir, name, most, parallel, wants, told)
    }
    /** How many bytes keeping it would come to (see [keptBytes]), each answer asked for briefly. */
    suspend fun size(url: String, hls: Boolean, headers: Map<String, String>, most: Int, wants: (String, String) -> Boolean = { _, _ -> false }): Long = withContext(Dispatchers.Default) {
        fun brief(u: String, from: Long = 0, length: Long = -1) = request(u, headers, from, length).apply { setTimeoutInterval(10.0) }
        keptBytes(url, hls, most, { b, u -> NSURL.URLWithString(u, relativeToURL = NSURL.URLWithString(b))?.absoluteString }, { u -> val g = Net.ask(brief(u)); ok(g.code); g.url to g.text }, wants) { u ->
            // Its first byte: the answer says how many there are in all, and it is let go of before anything is read.
            var code = 0; var h = emptyMap<String, String>()
            Net.stream(brief(u, 0, 1), { c, head -> code = c; h = head; false }) { false }
            ok(code)
            if ("mpegurl" in h["content-type"].orEmpty().lowercase()) null
            else h["content-range"]?.substringAfter('/')?.toLongOrNull() ?: if (code == 200) h["content-length"]?.toLongOrNull() ?: -1 else -1
        }
    }
    /** The heights and the sounds to choose from inside a list (see [ListInside]). */
    suspend fun inside(url: String, headers: Map<String, String>): ListInside = withContext(Dispatchers.Default) {
        listInside(url) { u -> val g = Net.ask(request(u, headers).apply { setTimeoutInterval(10.0) }); ok(g.code); g.url to g.text }
    }
    /** How it comes, a little of it read (see [paceOf]). What came before a server stopped sending counts: that is how slow it is. */
    suspend fun pace(url: String, hls: Boolean, headers: Map<String, String>, most: Int, bytes: Long = PACE_BYTES): Pace? = withContext(Dispatchers.Default) {
        fun brief(u: String, from: Long = 0, length: Long = -1) = request(u, headers, from, length).apply { setTimeoutInterval(15.0) }
        paceOf(url, hls, most, limit = bytes, resolve = { b, u -> NSURL.URLWithString(u, relativeToURL = NSURL.URLWithString(b))?.absoluteString }, { u -> val g = Net.ask(brief(u)); ok(g.code); g.url to g.text }) { u, from, length, max ->
            val start = kotlin.time.TimeSource.Monotonic.markNow(); fun since() = start.elapsedNow().inWholeMilliseconds
            var code = 0; var kind = ""; var bytes = 0L; var first = -1L; var list = false; var stopped = false
            try {
                Net.stream(brief(u, from, length), { c, h -> code = c; kind = h["content-type"].orEmpty().lowercase(); list = u == url && "mpegurl" in kind; c in 200..299 && !list }) { d ->
                    if (first < 0) { first = since(); if (u == url && !hls && d.size >= 7 && d.decodeToString(0, 7) == "#EXTM3U") list = true }
                    bytes += d.size
                    (!list && bytes < max && since() - first < PACE_MS).also { if (!it) stopped = true }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (first < 0) throw e; stopped = true }
            ok(code)
            if (list) return@paceOf null
            if (u == url && kind.startsWith("text/html")) throw Exception("text/html")
            PaceRead(first.coerceAtLeast(0), since(), bytes, !stopped)
        }
    }
    private fun request(url: String, headers: Map<String, String>, from: Long = 0, length: Long = -1): NSMutableURLRequest {
        val r = Net.request(url, headers.filterKeys { !it.equals("range", true) }, seconds = 25.0)
        if (length >= 0) r.setValue("bytes=$from-${from + length - 1}", forHTTPHeaderField = "Range") else if (from > 0) r.setValue("bytes=$from-", forHTTPHeaderField = "Range")
        return r
    }
    private fun ok(code: Int) { if (code in setOf(401, 403, 404, 410, 451)) throw SaveError(tr("The server refused it ({1})", code), stale = true, code = code); if (code !in 200..299) throw NetError("HTTP $code") }
    /** Over again a few times, with waits: a connection drops more often than a server does. */
    private suspend fun <T> tries(failed: suspend (Exception) -> Unit = {}, /** Refused (403…): whether to ask again. */ again: suspend (Int) -> Boolean = { false }, f: suspend () -> T): T {
        var wait = 600L
        for (n in 0..5) {
            try { return f() } catch (e: CancellationException) { throw e } catch (e: SaveError) { if (!e.stale || n == 5 || !again(n)) throw e } catch (e: Exception) { if (full(e)) throw SaveError(tr("There is no room left"), full = true); if (n == 5) throw e; failed(e) }
            delay(wait); wait = minOf(wait * 2, 8000)
        }
        error("")
    }

    /** Over several connections where the file is long and the site allows it ([FileSpans]), as on Android and computers. */
    private suspend fun file(url: String, headers: Map<String, String>, dir: Path, name: String, most: Int, parallel: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): Path {
        files.list(dir).firstOrNull { it.name.substringAfterLast('.', "").lowercase() in videoFileEnds }?.let { return it }
        // The name it will have, told by the first answer: kept, as a later one (a range of it) may not tell it.
        val part = dir / "video.part"; val mark = dir / "size"; val named = dir / "name"; val left = dir / "spans"
        var ext = "mp4"; var list = false; var total = -1L; var idle = 0; var refused = 0; var early = 0
        // YouTube's in pieces (savePiece, as on Android and computers).
        val piece = if (hostIn(url)?.let { youTube(it) } == true) 10L shl 20 else -1L
        fun long(of: Long) = FileSpans.pieceFor(of, parallel)
        var spans = if (files.exists(part)) FileSpans.read(text(left), ::long) else null
        val busy = AtomicInt(0); val last = AtomicLong(0)
        fun keep(s: FileSpans) { val t = dir / "spans.new"; put(t, s.kept()); files.atomicMove(t, left) }
        // One connection's at a time: what another would say meanwhile is said the next time.
        fun tell(s: FileSpans) {
            if (!busy.compareAndSet(0, 1)) return
            try { val now = (NSDate().timeIntervalSince1970 * 1000).toLong(); if (now - last.value > 400) { last.value = now; keep(s); val got = s.got; told(got, s.total, got.toFloat() / s.total) } } finally { busy.value = 0 }
        }
        /** What came for [id], written where it belongs; false where the rest is another's. */
        fun take(f: okio.FileHandle, s: FileSpans, id: Int, b: ByteArray, endless: Boolean): Boolean {
            val at = s.of(id)?.from ?: return false
            val mine = s.reach(id, b.size, endless); f.write(at, b, 0, mine); s.wrote(id, mine); tell(s)
            return mine == b.size
        }
        val ready = CompletableDeferred<FileSpans>()
        try { coroutineScope {
            val others = if (piece > 0) emptyList() else (1 until parallel).map { id -> launch {
                val s = ready.await(); delay(id * 100L)
                help(s, id) { x ->
                    var wrong: Throwable? = null; val f = files.openReadWrite(part, mustExist = true)
                    try {
                        Net.stream(request(url, headers, x.from, x.left), { code, h ->
                            val range = h["content-range"].orEmpty()
                            wrong = when {
                                code == 200 -> NoRanges()
                                code != 206 -> NetError("HTTP $code")
                                range.substringAfter('/').toLongOrNull() != s.total || range.substringAfter("bytes ").substringBefore('-').trim().toLongOrNull() != x.from -> NoRanges()
                                else -> null
                            }
                            if (wrong == null) s.proven()
                            wrong == null
                        }) { b -> try { take(f, s, id, b, false) } catch (t: Throwable) { wrong = t; false } }
                    } finally { f.close() }
                    wrong?.let { throw it }
                    if ((s.of(id)?.left ?: 0) > 0) throw NetError("it stopped")
                }
            } }
            while (true) {
                val had = spans; val before = had?.got ?: size(part)
                try {
                    if (had?.done == true) break
                    val mine = had?.take(0)
                    // The others have all there is left: one of them may yet give some back.
                    if (had != null && mine == null) { delay(250); continue }
                    val have = mine?.from ?: size(part); var out: okio.BufferedSink? = null; var into: okio.FileHandle? = null; var at = 0L; var then = 0L; var wrong: Throwable? = null; var whole = false
                    // Alone, to the end in one go, as ever.
                    val endless = piece <= 0 && (had == null || had.helpers.value == 0)
                    val new = have == 0L && had == null
                    // The first bytes say whether it is a list, before any other connection is made.
                    fun begin(from: Long) {
                        if (spans == null && piece <= 0 && parallel > 1 && total - from >= 2 * long(total)) spans = FileSpans(from, total, long(total)).also { it.take(0); keep(it) }
                        spans?.let { s -> into = files.openReadWrite(part, mustExist = true); if (from > 0) s.proven(); ready.complete(s) }
                    }
                    var begun = false; var none = false
                    try {
                        Net.stream(request(url, headers, have, if (piece > 0) (if (total > 0) minOf(piece, total - have) else piece) else if (endless) -1 else mine!!.left), { code, h ->
                            try {
                                if (code == 416 && have > 0 && had == null) { total = have; whole = true; false } else {
                                    ok(code)
                                    val type = h["content-type"].orEmpty().lowercase()
                                    if (new && "mpegurl" in type) { list = true; false } else {
                                        if (new && ("text/html" in type || "application/json" in type)) throw SaveError(tr("The server answered with a page rather than a video"), stale = true)
                                        // A page in place of a part of it, as some answer who is refused.
                                        if (had != null && "text/html" in type) throw NetError("text/html")
                                        ext = fileEnd(type, url)
                                        val from = if (code == 206) have else 0
                                        total = h["content-range"]?.substringAfter('/')?.toLongOrNull() ?: h["content-length"]?.toLongOrNull()?.let { it + from } ?: -1
                                        // Another file than the one that was begun.
                                        if (!(from == 0L && had == null) && (had?.total ?: text(mark)?.toLongOrNull()) != total) {
                                            if (had != null && had.helpers.value > 0) throw NetError("another answer")
                                            files.delete(part, false); files.delete(left, false); spans = null; throw NetError("changed")
                                        }
                                        put(mark, "$total"); at = from
                                        if (from == 0L || !files.exists(named)) put(named, videoName(sourceName(url, h["content-disposition"]), name, ext))
                                        if (had != null && from != have) {
                                            // It sends the file from its start only: so be it, unless others are fetching parts of it.
                                            if (had.helpers.value > 0) throw NetError("the whole file")
                                            files.delete(left, false); spans = null
                                        }
                                        none = h["accept-ranges"]?.trim().equals("none", true)
                                        if (spans == null) out = (if (from == 0L) files.sink(part) else files.appendingSink(part)).buffer()
                                        true
                                    }
                                }
                            } catch (t: Throwable) { wrong = t; false }
                        }) { b ->
                            try {
                                if (new && at == 0L && b.size >= 7 && b.decodeToString(0, 7) == "#EXTM3U") { list = true; false }
                                else {
                                    if (!begun) { begun = true; if (spans != null || !none) begin(at) }
                                    val s = spans
                                    if (s != null) take(into!!, s, 0, b, endless)
                                    else { out!!.write(b); at += b.size; val now = (NSDate().timeIntervalSince1970 * 1000).toLong(); if (now - then > 400) { then = now; told(at, total, if (total > 0) at.toFloat() / total else 0f) }; true }
                                }
                            } catch (t: Throwable) { wrong = t; false }
                        }
                    } finally { runCatching { out?.close(); into?.close() }.onFailure { if (wrong == null) wrong = it } }
                    wrong?.let { throw it }
                    if (list) break
                    val s = spans
                    // A stretch or a piece in: the next at once.
                    if (s != null) { if ((s.of(0)?.left ?: 0) > 0) throw NetError("it stopped"); s.give(0); refused = 0; idle = 0; continue }
                    if (total < 0 && !whole) total = size(part)
                    if (size(part) >= total) break
                    if (piece > 0 && size(part) > before) { idle = 0; continue }
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    val s = spans; s?.give(0)
                    if (full(e)) throw SaveError(tr("There is no room left"), full = true)
                    val on = (s?.got ?: size(part)) > before
                    // Refused at once: some servers (4KHDHub's) refuse most requests for a link that works. Asked twice more before another stream is tried.
                    if (e is SaveError && s == null && e.code == 403 && ++early <= 2) { delay(800); continue }
                    // Refused in the middle of it: some sites do so now and then, or while others fetch from it. Asked again a few times before it is given up.
                    if (e is SaveError && (s == null || !e.stale || !on && s.helpers.value == 0 && ++refused > 4)) throw e
                    if (on) idle = 0
                    if (++idle > 6 && (s == null || s.helpers.value == 0)) throw e
                }
                delay(minOf(800L shl idle.coerceAtMost(4), 10_000))
            }
            others.forEach { it.cancel() }
        } } finally { spans?.let { s -> if (!s.done) runCatching { keep(s) } } }
        if (list) { files.delete(part, false); files.delete(mark, false); return list(url, headers, dir, most, parallel, wants, told) }
        val done = dir / (keptName(text(named)) ?: videoName(null, name, ext))
        files.atomicMove(part, done); files.delete(mark, false); files.delete(named, false); files.delete(left, false)
        told(size(done), size(done), 1f)
        return done
    }

    private suspend fun list(url: String, headers: Map<String, String>, dir: Path, most: Int, parallel: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): Path = coroutineScope {
        val p = hlsPlan(url, most, wants, { b, u -> NSURL.URLWithString(u, relativeToURL = NSURL.URLWithString(b))?.absoluteString }) { u -> tries { val g = Net.ask(request(u, headers)); ok(g.code); g.url to g.text } }
        val planned = dir / "plan"
        // What was begun with other pieces is of no use: the names and sizes tell.
        text(planned)?.let { if (it != p.sign) files.list(dir).forEach { f -> files.delete(f, false) } }; put(planned, p.sign)
        val bytes = AtomicLong(p.todo.sumOf { size(dir / it.name) }); val count = AtomicInt(p.todo.count { files.exists(dir / it.name) }); val last = AtomicLong(0)
        fun tell(n: Long) {
            val b = bytes.addAndGet(n); val c = count.incrementAndGet(); val now = (NSDate().timeIntervalSince1970 * 1000).toLong()
            if (now - last.value > 400 || c == p.todo.size) { last.value = now; told(b, b / c * p.todo.size, c.toFloat() / p.todo.size) }
        }
        told(bytes.value, -1, if (p.todo.isEmpty()) 0f else count.value.toFloat() / p.todo.size)
        val gate = PieceGate(parallel, this)
        val jobs = ArrayList<Job>()
        for (x in p.todo) if (!files.exists(dir / x.name)) { gate.acquire(); jobs += launch {
            try {
                val tmp = dir / (x.name + ".part")
                // Refused while several were asked for, as some sites do: fewer at once, and asked again, on as long as others come.
                var seen = count.value
                tries({ e -> if (tooFast(e)) gate.slower() }, { k -> val more = count.value > seen; seen = count.value; gate.slower(); parallel > 1 && (k < 3 || more) }) {
                    val g = Net.ask(request(x.url, headers, x.from, x.length)); ok(g.code)
                    var b = g.data.toBytes()
                    if (x.length >= 0 && g.code == 200) b = b.copyOfRange(x.from.toInt().coerceAtMost(b.size), (x.from + x.length).toInt().coerceAtMost(b.size))
                    if (b.isEmpty()) throw NetError("empty")
                    files.write(tmp) { write(b) }
                }
                val n = size(tmp); files.atomicMove(tmp, dir / x.name); tell(n)
            } finally { gate.release() }
        } }
        // Every piece is in before the list says so.
        jobs.joinAll()
        for ((f, t) in p.writes) put(dir / f, t)
        dir / "index.m3u8"
    }
}
