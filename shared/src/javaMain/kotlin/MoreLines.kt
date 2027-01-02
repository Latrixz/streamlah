package com.streamlah

import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** How [MoreLines] goes about it; a test's are smaller. */
internal class LinesPlan(
    /** Connections at once. */ val lines: Int = 8,
    /** Bytes each is asked for: with [lines], what is held in memory ahead of the player. */ val piece: Int = 2 shl 20,
    /** Bytes a second below which one connection is slow. */ val slow: Long = 2_000_000,
    /** How long it is timed for at a time, in ms spent waiting for it. Slow twice, and not faster the second time: every connection begins slowly and picks up. */ val timed: Long = 1000,
    /** Read of an answer before more are asked for: a look into a file (its head, a picture of the timeline) takes less. */ val least: Long = 512 * 1024,
    /** How long the others are tried for, in ms: where all together bring little more than the one did, the limit is each person's, and the one goes on alone. */ val judged: Long = 2500,
    /** A file with less than this to come is left as it is. */ val small: Long = 16L shl 20,
)

/**
 * A long video file read over several connections where one is slow, as some hosts hold each connection to a speed no film plays at
 * (HubCloud's "CF Storage": 0.4 MB/s each, and eight times that over eight). The first goes on as it always did and is timed; found
 * slow, what follows is asked for by others, a piece each, and given to the player in order. Where the server refuses them or sends
 * no parts of a file, or gives all of them together no more than the one had (PixelDrain's 1 MB/s for each person), the first simply goes on. A file that comes fast is never asked for twice.
 */
internal class MoreLines(client: OkHttpClient, private val plan: LinesPlan = LinesPlan()) : Interceptor {
    // Connections of their own: over HTTP/2 they would share one.
    private val others = client.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).connectionPool(pool).build()

    override fun intercept(chain: Interceptor.Chain): Response {
        val asked = chain.request(); val r = chain.proceed(asked)
        if (asked.method != "GET" || isLocal(asked.url.toString()) || r.code != 200 && r.code != 206) return r
        val type = r.header("Content-Type").orEmpty().lowercase(); val left = r.body.contentLength()
        if (left < plan.small || "mpegurl" in type || type.startsWith("text/") || r.header("Accept-Ranges")?.trim().equals("none", true)) return r
        val part = r.header("Content-Range")
        val from = if (r.code == 200) 0L else part?.substringAfter("bytes ", "")?.substringBefore('-')?.trim()?.toLongOrNull() ?: return r
        val whole = if (r.code == 200) left else part?.substringAfter('/')?.trim()?.toLongOrNull() ?: return r
        if (lately(refusing, asked.url.host) || eachPersons(asked.url.host) || eachPersons(r.request.url.host)) return r
        val body = r.body
        return r.newBuilder().body(object : ResponseBody() {
            private val read = Lines(body.source(), asked, from, from + left, whole) { chain.call().isCanceled() }.buffer()
            override fun contentLength() = left
            override fun contentType(): MediaType? = body.contentType()
            override fun source(): BufferedSource = read
        }).build()
    }

    /** Bytes of the file from [from], as they come; [failed] where they won't. */
    private class Piece(val from: Long, val size: Int) { val bytes = ByteArray(size); var n = 0; var failed = false }

    private inner class Lines(private val first: BufferedSource, private val asked: Request, private var at: Long, private val end: Long, private val whole: Long, private val canceled: () -> Boolean) : Source {
        private val host = asked.url.host
        private val lock = ReentrantLock(); private val news = lock.newCondition()
        private val pieces = ArrayDeque<Piece>(); private var next = 0L
        private val calls = HashSet<okhttp3.Call>(); private var over = false
        /** Asked at the same time at most: fewer once a server turns some away beside others it answers (PixelDrain's four for each person). Those asking now. */
        private var most = plan.lines; private var asking = 0
        /** Where the first connection is let go of for the others; [end] while there are none. */
        private var until = end
        private var alone = false; private var firstShut = false
        /** What the one brought in a second when the others were asked, and when that was; what they brought, and when its last came. */
        private var aloneSpeed = 0L; private var begunAt = 0L; private var firstSince = 0L; private var othersCame = 0L; private var othersLast = 0L; private var judging = false
        private var spent = 0L; private var came = 0L; private var before = -1L; private var read = 0L

        override fun read(sink: Buffer, byteCount: Long): Long {
            if (byteCount == 0L) return 0
            if (at >= end) return if (firstShut) -1 else first.read(sink, byteCount)
            if (at >= until && !takenOver()) { until = end; alone = true }
            return if (at < until) fromFirst(sink, byteCount) else fromOthers(sink, byteCount)
        }
        private fun fromFirst(sink: Buffer, most: Long): Long {
            val t = System.nanoTime(); val n = first.read(sink, minOf(most, until - at)); spent += System.nanoTime() - t
            if (n < 0) return n
            at += n; came += n; read += n
            if (judging) { firstSince += n; judge() }
            if (alone || until != end || end - at < plan.small / 2) return n
            val ms = spent / 1_000_000
            val known = lately(slowHosts, host) && lately(helped, host)
            if (read >= plan.least && known) begin()
            else if (ms >= plan.timed) {
                val speed = came * 1000 / ms
                if (speed < plan.slow && before >= 0 && speed < before * 13 / 10) { slowHosts[host] = System.nanoTime(); aloneSpeed = speed; judging = true; begin() }
                before = speed; spent = 0; came = 0
            }
            return n
        }
        /** The others begin a little on from here, which the first has time for until they answer. */
        private fun begin() = lock.withLock {
            // Tried first: what the first brings by itself meanwhile, and a little more.
            until = minOf(end, at + maxOf(plan.piece / 4L, if (judging) aloneSpeed * plan.judged * 5 / 4000 else 0L)); next = until; begunAt = System.nanoTime(); othersLast = begunAt; more()
        }
        /** Whether the others help. Each person's limit is shared by them all: what is watched next came at an eighth of it, and the film stopped. */
        private fun judge() {
            val now = System.nanoTime(); if ((now - begunAt) / 1_000_000 < plan.judged) return
            judging = false
            // All they were asked for can be in well before this is looked at: timed to its last byte.
            val (bytes, last) = lock.withLock { othersCame to if (pieces.all { it.n == it.size }) othersLast else now }
            val together = (bytes + firstSince) * 1000 / ((last - begunAt) / 1_000_000).coerceAtLeast(1)
            if (together >= aloneSpeed * 3 / 2) helped[host] = now
            else { refusing[host] = now; stop(); until = end; alone = true }
        }
        /** As many pieces asked for as there are lines, in order. Under [lock]. */
        private fun more() {
            while (!over && pieces.size < plan.lines && next < end) { val p = Piece(next, minOf(plan.piece.toLong(), end - next).toInt()); next += p.size; pieces += p; threads.execute { fetch(p) } }
        }
        private fun fetch(p: Piece) {
            var n = 0
            while (n <= 2) {
                val from = lock.withLock {
                    while (!over && asking >= most) news.awaitUninterruptibly()
                    if (over) return
                    asking++; p.n
                }
                var refused = false
                val call = others.newCall(asked.newBuilder().header("Range", "bytes=${p.from + from}-${p.from + p.size - 1}").build())
                try {
                    lock.withLock { if (over) return; calls += call }
                    call.execute().use { r ->
                        val said = r.header("Content-Range").orEmpty()
                        if (r.code != 206 || said.substringAfter('/').trim().toLongOrNull() != whole || said.substringAfter("bytes ", "").substringBefore('-').trim().toLongOrNull() != p.from + from) { refused = r.code == 403 || r.code == 429 || r.code == 503; call.cancel(); throw IOException("HTTP ${r.code}") }
                        val s = r.body.byteStream(); var i = from
                        while (i < p.size) { val k = s.read(p.bytes, i, minOf(64 * 1024, p.size - i)); if (k < 0) throw IOException("it stopped"); i += k; lock.withLock { p.n = i; othersCame += k; othersLast = System.nanoTime(); news.signalAll() } }
                    }
                    return
                } catch (_: Exception) {
                    // Turned away beside others that are answered: later, when one of them is done. By itself: one of its three tries.
                    if (lock.withLock { if (over) return; (refused && asking > 1).also { if (it) most = minOf(most, asking - 1) } }) continue
                    if (n < 2) try { Thread.sleep(300L shl n) } catch (_: InterruptedException) { return }
                    n++
                } finally { lock.withLock { calls -= call; asking--; news.signalAll() } }
            }
            lock.withLock { p.failed = true; news.signalAll() }
        }
        /** The first connection's stretch is in: whether the others have what follows. Where they don't, it goes on alone, and this host isn't asked so again. */
        private fun takenOver(): Boolean {
            if (firstShut) return true
            val p = lock.withLock { pieces.firstOrNull() } ?: return false
            waitFor(p, WAIT)
            if (lock.withLock { p.n > 0 }) { if (judging) { judging = false; helped[host] = System.nanoTime() }; firstShut = true; runCatching { first.close() }; return true }
            refusing[host] = System.nanoTime(); stop(); return false
        }
        /** Until a byte of [p] not taken yet is here, or none will come. */
        private fun waitFor(p: Piece, most: Long = Long.MAX_VALUE) {
            val began = System.nanoTime(); val done = (at - p.from).toInt()
            lock.withLock { while (p.n <= done && !p.failed) {
                if (canceled()) throw IOException("Canceled")
                if ((System.nanoTime() - began) / 1_000_000 > most) return
                try { news.await(200, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException("interrupted") }
            } }
        }
        private fun fromOthers(sink: Buffer, most: Long): Long {
            val p = lock.withLock { pieces.first() }
            waitFor(p)
            val done = (at - p.from).toInt(); val have = lock.withLock { p.n }
            // The player asks again from here, as where any connection breaks.
            if (have <= done) { refusing[host] = System.nanoTime(); throw IOException("a part of the file didn't come") }
            val n = minOf(most, (have - done).toLong()).toInt()
            sink.write(p.bytes, done, n); at += n
            if (done + n == p.size) lock.withLock { pieces.removeFirst(); more() }
            return n.toLong()
        }
        private fun stop() { val c = lock.withLock { over = true; pieces.clear(); news.signalAll(); calls.toList() }; c.forEach { it.cancel() } }
        override fun timeout(): Timeout = first.timeout()
        override fun close() { stop(); if (!firstShut) { firstShut = true; first.close() } }
    }

    companion object {
        /** PixelDrain: one speed for each person however many connections, and the fifth of them turned away. Never tried there. */
        internal fun eachPersons(host: String) = host.lowercase().split('.').let { "pixeldrain" in it } || host.equals("pixeldra.in", true)
        private const val WAIT = 6_000L
        private const val REMEMBERED = 600_000_000_000L
        /** Hosts whose one connection was slow, and when: gone round sooner the next time (a seek is a new request). */
        internal val slowHosts = ConcurrentHashMap<String, Long>()
        /** Those of them where several were faster, and when. */
        internal val helped = ConcurrentHashMap<String, Long>()
        /** Hosts that wouldn't have several, or where they were no faster, and when. */
        internal val refusing = ConcurrentHashMap<String, Long>()
        private fun lately(m: Map<String, Long>, host: String) = m[host]?.let { System.nanoTime() - it < REMEMBERED } == true
        /** Kept open from one piece to the next: a new connection begins slowly each time. */
        private val pool = okhttp3.ConnectionPool(16, 30, TimeUnit.SECONDS)
        private val threads = Executors.newCachedThreadPool { r -> Thread(r, "more-lines").apply { isDaemon = true } }
        /** [client], its long files read so. First of all that is done to a request, so the others are asked as the first was. */
        fun on(client: OkHttpClient, plan: LinesPlan = LinesPlan()): OkHttpClient = MoreLines(client, plan).let { m -> client.newBuilder().apply { interceptors().add(0, m) }.build() }
    }
}
/** [MoreLines]' plan for this device: less held ahead where memory is short. */
internal fun linesFor(lowMemory: Boolean) = if (lowMemory) LinesPlan(lines = 4, piece = 1 shl 20) else LinesPlan()
