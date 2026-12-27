package com.streamlah

import kotlinx.coroutines.*
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Keeps a stream as files in a folder. Run again, it goes on from what is there. */
internal class Saver(http: OkHttpClient, private val hook: (String) -> Interceptor?) {
    private val client = http.newBuilder().readTimeout(25, java.util.concurrent.TimeUnit.SECONDS).callTimeout(0, java.util.concurrent.TimeUnit.SECONDS).build()

    /** With what the source itself does to the requests and answers of [url]. */
    fun clientFor(url: String): OkHttpClient {
        val own = hook(url) ?: return client
        return client.newBuilder().addInterceptor { x -> try { own.intercept(x) } catch (e: IOException) { throw e } catch (t: Throwable) { throw IOException(t) } }.build()
    }
    /** Returns the file to play, named as its source names it, else [name]. [wants]: whether the sound or subtitles of a language are kept, too. */
    /** How much of a file is asked for at a time ([savePiece]); -1, the rest of it. */
    internal var pieceOf: (String) -> Long = ::savePiece
    suspend fun save(url: String, hls: Boolean, headers: Map<String, String>, dir: File, name: String, most: Int, parallel: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): File {
        withContext(Dispatchers.IO) { if (!dir.isDirectory && !dir.mkdirs()) throw SaveError(tr("The folder can't be written to")) }
        val c = withContext(Dispatchers.IO) { clientFor(url) }
        return if (hls) list(c, url, headers, dir, name, most, parallel, wants, told) else file(c, url, headers, dir, name, most, parallel, wants, told)
    }
    /** How many bytes keeping it would come to (see [keptBytes]), each answer asked for briefly. */
    suspend fun size(url: String, hls: Boolean, headers: Map<String, String>, most: Int): Long {
        val c = withContext(Dispatchers.IO) { clientFor(url) }.newBuilder().callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build()
        return keptBytes(url, hls, most, { b, u -> b.toHttpUrl().resolve(u)?.toString() }, { u -> runInterruptible(Dispatchers.IO) { ok(ask(c, u.toHttpUrl(), headers)).use { r -> r.request.url.toString() to r.body.string() } } }) { u ->
            // Its first byte: the answer says how many there are in all, and nothing more is read.
            runInterruptible(Dispatchers.IO) { ok(ask(c, u.toHttpUrl(), headers, 0, 1)).use { r ->
                if ("mpegurl" in r.header("Content-Type").orEmpty().lowercase()) null
                else r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: if (r.code == 200) r.body.contentLength() else -1
            } }
        }
    }
    /** The heights to choose from inside a list (see [heightsIn]). */
    suspend fun heights(url: String, headers: Map<String, String>): List<Int> {
        val c = withContext(Dispatchers.IO) { clientFor(url) }.newBuilder().callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build()
        return heightsIn(url) { u -> runInterruptible(Dispatchers.IO) { ok(ask(c, u.toHttpUrl(), headers)).use { r -> r.request.url.toString() to r.body.string() } } }
    }
    /** How it comes, a little of it read (see [paceOf]). What came before a server stopped sending counts: that is how slow it is. */
    suspend fun pace(url: String, hls: Boolean, headers: Map<String, String>, most: Int, bytes: Long = PACE_BYTES): Pace? {
        val c = withContext(Dispatchers.IO) { clientFor(url) }.newBuilder().callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
        return paceOf(url, hls, most, limit = bytes, resolve = { b, u -> b.toHttpUrl().resolve(u)?.toString() }, { u -> runInterruptible(Dispatchers.IO) { ok(ask(c, u.toHttpUrl(), headers)).use { r -> r.request.url.toString() to r.body.string() } } }) { u, from, length, max ->
            runInterruptible(Dispatchers.IO) {
                val start = System.nanoTime(); fun since() = (System.nanoTime() - start) / 1_000_000
                lateinit var call: Call
                ok(ask(c, u.toHttpUrl(), headers, from, length) { call = it }).use { r ->
                    val kind = r.header("Content-Type").orEmpty().lowercase()
                    if (u == url && "mpegurl" in kind) return@use null
                    if (u == url && kind.startsWith("text/html")) throw IOException("text/html")
                    val body = r.body.source(); val got = okio.Buffer(); var bytes = 0L; var first = -1L; var whole = false
                    try {
                        while (bytes < max && (first < 0 || since() - first < PACE_MS)) {
                            val n = body.read(got, 65_536); if (n < 0) { whole = true; break }
                            if (first < 0) { first = since(); if (u == url && !hls && got.size >= 7 && got.peek().readUtf8(7) == "#EXTM3U") return@use null }
                            bytes += n; got.clear()
                        }
                    } catch (e: java.io.InterruptedIOException) { if (first < 0 || Thread.interrupted()) throw e } catch (e: IOException) { if (first < 0) throw e }
                    // Let go of at once: closed alone, OkHttp reads on a while to keep the connection, more than was wanted.
                    PaceRead(first.coerceAtLeast(0), since(), bytes, whole).also { if (!whole) call.cancel() }
                }
            }
        }
    }
    /** Its first [most] bytes at most (a video's head, to see what is in it), asked for briefly; null where it can't be had. A server that sends all of it is read no further. */
    suspend fun head(url: String, headers: Map<String, String>, most: Int): ByteArray? = try {
        val c = withContext(Dispatchers.IO) { clientFor(url) }.newBuilder().callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
        runInterruptible(Dispatchers.IO) { ask(c, url.toHttpUrl(), headers, 0, most.toLong()).use { r ->
            if (!r.isSuccessful) null else {
                val from = r.body.source(); val got = okio.Buffer()
                while (got.size < most) { if (from.read(got, minOf(65_536L, most - got.size)) < 0) break }
                got.readByteArray()
            }
        } }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    private fun ask(c: OkHttpClient, url: HttpUrl, headers: Map<String, String>, from: Long = 0, length: Long = -1, made: (Call) -> Unit = {}): Response {
        val r = Request.Builder().url(url); headers.forEach { (k, v) -> if (!k.equals("range", true)) r.header(k, v) }
        if (length >= 0) r.header("Range", "bytes=$from-${from + length - 1}") else if (from > 0) r.header("Range", "bytes=$from-")
        return c.newCall(r.build()).also(made).execute()
    }
    /** [f] run off the main thread, its request let go of at once where the download is stopped: a read that waits for a server isn't woken by the thread's interruption alone. */
    private suspend fun <T> asking(f: (made: (Call) -> Unit) -> T): T = coroutineScope {
        val held = java.util.concurrent.atomic.AtomicReference<Call>(); val over = java.util.concurrent.atomic.AtomicBoolean()
        val guard = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { if (!over.get()) held.get()?.cancel() } }
        try { runInterruptible(Dispatchers.IO) { f { held.set(it) } }.also { over.set(true) } } catch (e: IOException) { currentCoroutineContext().ensureActive(); over.set(true); throw e } finally { guard.cancel() }
    }
    /** Over again a few times, with waits: a connection drops more often than a server does. */
    private suspend fun <T> tries(failed: suspend (IOException) -> Unit = {}, f: (made: (Call) -> Unit) -> T): T {
        var wait = 600L
        for (n in 0..5) {
            try { return asking(f) } catch (e: SaveError) { throw e } catch (e: IOException) {
                if (full(e)) throw SaveError(tr("There is no room left"), full = true)
                if (n == 5) throw e
                failed(e)
            }
            delay(wait); wait = minOf(wait * 2, 8000)
        }
        error("")
    }
    private fun full(e: Throwable) = generateSequence(e) { it.cause }.any { it.message?.contains("ENOSPC") == true || it.message?.contains("No space") == true }
    /** Refused for good: the links have aged, or it isn't there. */
    private fun ok(r: Response): Response { if (r.code in setOf(401, 403, 404, 410, 451)) { r.close(); throw SaveError(tr("The server refused it ({1})", r.code), stale = true) }; if (!r.isSuccessful) { r.close(); throw IOException("HTTP ${r.code}") }; return r }

    private suspend fun file(c: OkHttpClient, url: String, headers: Map<String, String>, dir: File, name: String, most: Int, parallel: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): File {
        dir.listFiles()?.firstOrNull { it.isFile && it.extension.lowercase() in videoFileEnds }?.let { return it }
        // The name it will have, told by the first answer: kept, as a later one (a range of it) may not tell it.
        val part = File(dir, "video.part"); val size = File(dir, "size"); val named = File(dir, "name")
        var ext = "mp4"; var list = false; var total = -1L; var idle = 0
        val piece = pieceOf(url)
        while (true) {
            val before = part.length()
            try {
                asking { made ->
                    val have = part.length()
                    ask(c, url.toHttpUrl(), headers, have, if (piece > 0) (if (total > 0) minOf(piece, total - have) else piece) else -1, made).use { r ->
                        if (r.code == 416 && have > 0) { total = have; return@use }
                        ok(r)
                        val type = r.header("Content-Type").orEmpty().lowercase()
                        if (have == 0L && ("mpegurl" in type || r.peekBody(7).string() == "#EXTM3U")) { list = true; return@use }
                        if (have == 0L && ("text/html" in type || "application/json" in type)) throw SaveError(tr("The server answered with a page rather than a video"), stale = true)
                        ext = fileEnd(type, url)
                        val from = if (r.code == 206) have else 0
                        total = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: r.body.contentLength().let { if (it >= 0) it + from else -1 }
                        // Another file than the one that was begun.
                        val same = from == 0L || size.takeIf { it.exists() }?.readText()?.toLongOrNull() == total
                        if (!same) { part.delete(); throw IOException("changed") }
                        size.writeText("$total")
                        if (from == 0L || !named.exists()) named.writeText(videoName(sourceName(r.request.url.toString(), r.header("Content-Disposition")) ?: sourceName(url, null), name, ext))
                        RandomAccessFile(part, "rw").use { f ->
                            if (from == 0L) f.setLength(0) else f.seek(from)
                            val b = ByteArray(128 * 1024); var at = from; var last = 0L
                            r.body.byteStream().use { s -> while (true) { val n = s.read(b); if (n < 0) break; f.write(b, 0, n); at += n; val now = System.currentTimeMillis(); if (now - last > 400) { last = now; told(at, total, if (total > 0) at.toFloat() / total else 0f) } } }
                        }
                        if (total < 0) total = part.length()
                    }
                }
                if (list) return list(c, url, headers, dir, name, most, parallel, wants, told)
                if (part.length() >= total) break
                // A piece in: the next at once.
                if (piece > 0 && part.length() > before) { idle = 0; continue }
            } catch (e: SaveError) { throw e } catch (e: IOException) { if (full(e)) throw SaveError(tr("There is no room left"), full = true); if (part.length() > before) idle = 0; if (++idle > 6) throw e }
            delay(minOf(800L shl idle.coerceAtMost(4), 10_000))
        }
        val done = File(dir, keptName(named.takeIf { it.exists() }?.readText()) ?: videoName(null, name, ext))
        done.delete(); if (!part.renameTo(done)) throw SaveError(tr("The file couldn't be kept")); size.delete(); named.delete()
        told(done.length(), done.length(), 1f)
        return done
    }

    private suspend fun list(c: OkHttpClient, url: String, headers: Map<String, String>, dir: File, name: String, most: Int, parallel: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): File = coroutineScope {
        // Kept and made one file before.
        withContext(Dispatchers.IO) { if (File(dir, "plan").exists()) null else dir.listFiles()?.firstOrNull { it.isFile && it.extension.lowercase() in videoFileEnds } }?.let { return@coroutineScope it }
        val p = hlsPlan(url, most, wants, { b, u -> b.toHttpUrl().resolve(u)?.toString() }) { u -> tries { made -> ok(ask(c, u.toHttpUrl(), headers, made = made)).use { r -> r.request.url.toString() to r.body.string() } } }
        val todo = p.todo; val index = File(dir, "index.m3u8")
        // What was begun with other pieces is of no use: the names and sizes tell.
        val planned = File(dir, "plan")
        withContext(Dispatchers.IO) { if (planned.exists() && planned.readText() != p.sign) dir.listFiles()?.forEach { it.delete() }; planned.writeText(p.sign) }
        var bytes = todo.sumOf { File(dir, it.name).length() }; var count = todo.count { File(dir, it.name).exists() }; var last = 0L
        val lock = Any()
        fun tell(n: Long) = synchronized(lock) { bytes += n; count++; val now = System.currentTimeMillis(); if (now - last > 400 || count == todo.size) { last = now; told(bytes, if (count > 0) bytes / count * todo.size else -1, count.toFloat() / todo.size) } }
        told(bytes, -1, count.toFloat() / todo.size)
        val gate = PieceGate(parallel, this)
        for (p in todo) if (!File(dir, p.name).exists()) { gate.acquire(); launch {
            try {
                val tmp = File(dir, p.name + ".part")
                tries({ e -> if (tooFast(e)) gate.slower() }) { made ->
                    ok(ask(c, p.url.toHttpUrl(), headers, p.from, p.length, made)).use { r ->
                        tmp.outputStream().use { o ->
                            if (p.length >= 0 && r.code == 200) { val s = r.body.byteStream(); s.skip(p.from); var left = p.length; val b = ByteArray(64 * 1024); while (left > 0) { val n = s.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (n < 0) break; o.write(b, 0, n); left -= n } }
                            else r.body.byteStream().copyTo(o, 128 * 1024)
                        }
                        if (tmp.length() == 0L) throw IOException("empty")
                    }
                }
                val n = tmp.length(); File(dir, p.name).delete(); if (!tmp.renameTo(File(dir, p.name))) throw SaveError(tr("The file couldn't be kept"))
                tell(n)
            } finally { gate.release() }
        } }
        // Every piece is in before the list says so.
        coroutineContext[Job]!!.children.toList().joinAll()
        withContext(Dispatchers.IO) { for ((f, t) in p.writes) File(dir, f).writeText(t); joinKept(dir, name) } ?: index
    }
}

/** Makes a list kept in [dir] one file named [name] (.ts, or .mp4 where its pieces are fMP4's), opening what is locked, its subtitles beside it (.vtt), and takes its pieces away; null, the pieces left as they are (and played as a list), where it can't be: its sound apart from its picture, a piece missing, not room for both while it is made, or pieces that aren't a video's. */
internal fun joinKept(dir: File, name: String): File? {
    val plan = hlsJoin { n -> if ('/' in n || '\\' in n) null else File(dir, n).takeIf { it.isFile }?.readText() } ?: return null
    val all = listOfNotNull(plan.init) + plan.pieces
    if (all.any { !File(dir, it.name).isFile } || plan.texts.any { (_, ps) -> ps.any { !File(dir, it).isFile } }) return null
    val keys = HashMap<String, ByteArray>()
    fun bytes(p: JoinPiece): ByteArray {
        val b = File(dir, p.name).readBytes(); val k = p.key ?: return b
        val kb = keys.getOrPut(k) { File(dir, k).readBytes() }; if (kb.size != 16) throw IOException("A key of ${kb.size} bytes")
        return javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(kb, "AES"), javax.crypto.spec.IvParameterSpec(p.iv)) }.doFinal(b)
    }
    val part = File(dir, "joined.part")
    return try {
        val first = bytes(plan.init ?: plan.pieces[0])
        fun at(i: Int) = first.getOrNull(i)?.toInt()?.and(0xFF) ?: -1
        val ext = when {
            plan.init != null -> if (first.size > 8 && String(first, 4, 4, Charsets.ISO_8859_1) in setOf("ftyp", "styp", "moov")) "mp4" else return null
            at(0) == 0x47 -> "ts"
            // Sound alone: AAC's frames, or ID3's tag before them.
            at(0) == 0xFF && at(1) and 0xF0 == 0xF0 || String(first, 0, minOf(3, first.size), Charsets.ISO_8859_1) == "ID3" -> "aac"
            else -> return null
        }
        // Room for it beside its pieces, which go once it is made.
        val size = all.sumOf { File(dir, it.name).length() }
        if (dir.usableSpace < size + 50_000_000) return null
        val out = File(dir, videoName(null, name, ext))
        part.outputStream().buffered(1 shl 20).use { o -> o.write(first); for (p in if (plan.init != null) plan.pieces else plan.pieces.drop(1)) o.write(bytes(p)) }
        out.delete(); if (!part.renameTo(out)) { part.delete(); return null }
        // Named as the video is, so other players find them beside it.
        for ((i, t) in plan.texts.withIndex()) {
            val lang = fileName(t.first, 24).ifEmpty { "text" }; val again = plan.texts.take(i).count { it.first == t.first }
            File(dir, out.nameWithoutExtension + "." + lang + (if (again > 0) ".${again + 1}" else "") + ".vtt").writeText(joinVtt(t.second.map { File(dir, it).readText() }))
        }
        for (f in dir.listFiles().orEmpty()) if (f.isFile && (f.extension == "m3u8" || f.name == "plan" || pieceName.matches(f.name))) f.delete()
        out
    } catch (e: Exception) { part.delete(); null }
}

/** [use] given the file at [path] to read where it asks, off the main thread; null where it isn't there or can't be read. */
suspend fun <T> fileAt(path: String, use: (ReadAt) -> T): T? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    runCatching { java.io.RandomAccessFile(path, "r").use { r -> use(object : ReadAt { override val size = r.length(); override fun read(at: Long, into: ByteArray, n: Int): Int { r.seek(at); return r.read(into, 0, n).coerceAtLeast(0) } }) } }.getOrNull()
}

/** YouTube's files come at about the speed they play when asked for whole, and at full speed in pieces of up to 10 MB (as yt-dlp asks them): those. -1 for others, asked for whole. */
internal fun savePiece(url: String): Long = if (hostIn(url)?.let { youTube(it) } == true) 10L shl 20 else -1L
