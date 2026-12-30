package com.streamlah

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.*

class MoreLinesTest {
    private val film = Random(5).nextBytes(3_000_000)
    private val busy = AtomicInteger(); private val most = AtomicInteger(); private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    /** Bytes a second of each connection. */
    @Volatile private var pace = 400_000
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = java.util.concurrent.Executors.newCachedThreadPool()
        createContext("/") { x ->
            val began = System.nanoTime(); val path = x.requestURI.path; val range = x.requestHeaders.getFirst("Range"); asked += "$path ${range ?: "-"} ${x.requestHeaders.getFirst("X-Pass")}"
            val n = busy.incrementAndGet(); most.accumulateAndGet(n, ::maxOf)
            try {
                if (path == "/one" && n > 1 || path == "/breaks" && range?.substringAfter('=')?.substringBefore('-')?.toInt()?.let { it > 1_000_000 && it < 1_500_000 } == true) x.sendResponseHeaders(403, -1)
                else {
                    val r = range.takeIf { path != "/whole" }?.removePrefix("bytes=")?.split('-'); val from = r?.get(0)?.toInt() ?: 0; val to = r?.get(1)?.toIntOrNull() ?: (film.size - 1)
                    if (r != null) x.responseHeaders.set("Content-Range", "bytes $from-$to/${film.size}")
                    x.sendResponseHeaders(if (r != null) 206 else 200, (to - from + 1).toLong())
                    var at = from; while (at <= to) { val k = minOf(8_000, to - at + 1); x.responseBody.write(film, at, k); x.responseBody.flush(); at += k; if (path == "/rises") { val ms = (System.nanoTime() - began) / 1_000_000; Thread.sleep((40 / Math.pow(2.0, ms / 100.0)).toLong()) } else if (pace > 0) Thread.sleep(8_000_000L / pace) }
                }
            } catch (_: IOException) {} finally { busy.decrementAndGet(); runCatching { x.close() } }
        }
        start()
    }
    /** Not this device's own address, which is never read so. */
    private val client = MoreLines.on(OkHttpClient.Builder().dns(object : okhttp3.Dns { override fun lookup(hostname: String) = listOf(java.net.InetAddress.getByName("127.0.0.1")) }).build(), LinesPlan(lines = 6, piece = 100_000, slow = 2_000_000, timed = 150, least = 20_000, small = 400_000))
    private fun url(host: String, path: String) = "http://$host.example:${server.address.port}$path"
    private fun get(host: String, path: String, range: String? = null) = client.newCall(Request.Builder().url(url(host, path)).header("X-Pass", "p").apply { range?.let { header("Range", it) } }.build()).execute()
    @AfterTest fun end() { server.stop(0) }

    /** Slow over one: over several, whole and in order, asked with what the first was; and in less time. */
    @Test fun slowOne() {
        val t = System.nanoTime(); val got = get("slow", "/film").use { r -> assertEquals(film.size.toLong(), r.body.contentLength()); r.body.bytes() }; val ms = (System.nanoTime() - t) / 1_000_000
        assertContentEquals(film, got); assertTrue(most.get() in 5..7, "${most.get()}"); assertTrue(ms < 5_000, "$ms of 7500 ms"); assertTrue(asked.all { it.endsWith(" p") })
        // A seek there: at once, from where it is asked.
        assertContentEquals(film.copyOfRange(1_234_567, film.size), get("slow", "/film", "bytes=1234567-").use { it.body.bytes() })
        assertContentEquals(film.copyOfRange(500_000, 1_500_001), get("slow", "/film", "bytes=500000-1500000").use { it.body.bytes() })
    }
    /** Fast enough: asked for once. */
    @Test fun fastOne() { pace = 0; assertContentEquals(film, get("fast", "/film").use { it.body.bytes() }); assertEquals(1, asked.size) }
    /** Slow only as it begins, as every connection is: asked for once. */
    @Test fun rises() { assertContentEquals(film, get("rises", "/rises").use { it.body.bytes() }); assertEquals(1, asked.size) }
    /** A server that allows one connection, and one that sends no parts: the first goes on, and they aren't asked so again. */
    @Test fun refuses() { for (p in listOf("/one", "/whole")) { val h = "no${p.drop(1)}"
        assertContentEquals(film, get(h, p).use { it.body.bytes() }, p); assertEquals(1, asked.count { it.startsWith("$p -") })
        asked.clear(); pace = 1_500_000; assertContentEquals(film, get(h, p).use { it.body.bytes() }); assertEquals(1, asked.size); pace = 400_000 } }
    /** A part refused in the middle: broken off there, nothing wrong given; asked again from there, it comes. */
    @Test fun breaks() {
        val got = okio.Buffer(); val e = runCatching { get("breaks", "/breaks").use { r -> val s = r.body.source(); while (s.read(got, 8192) >= 0) Unit } }.exceptionOrNull()
        assertTrue(e is IOException, "$e"); val have = got.readByteArray(); assertContentEquals(film.copyOf(have.size), have); assertTrue(have.size > 900_000, "${have.size}")
    }
    /** Let go of in the middle: nothing more is asked for, and every connection ends. */
    @Test fun letGo() {
        get("gone", "/film").use { r -> r.body.source().readByteArray(600_000) }
        val t = System.currentTimeMillis(); while (busy.get() > 0 && System.currentTimeMillis() - t < 4000) Thread.sleep(20); assertEquals(0, busy.get())
        val n = asked.size; Thread.sleep(300); assertEquals(n, asked.size)
    }
    /** Live: FASTFILE=<a file's address>: 8 s of it by one connection, then so. */
    @Test fun live() {
        val u = System.getenv("FASTFILE") ?: return
        for (c in listOf(OkHttpClient(), MoreLines.on(OkHttpClient()), MoreLines.on(OkHttpClient()))) {
            val t = System.nanoTime(); var n = 0L; val times = ArrayList<Long>()
            c.newCall(Request.Builder().url(u).header("User-Agent", "Mozilla/5.0").build()).execute().use { r -> val s = r.body.byteStream(); val b = ByteArray(65536)
                while ((System.nanoTime() - t) / 1_000_000 < 12_000) { val k = s.read(b); if (k < 0) break; n += k; if (n / 5_000_000 > times.size) times += (System.nanoTime() - t) / 1_000_000 } }
            println("FASTFILE ${c.interceptors.size} ${n / 12_000 / 1000.0} MB/s; every 5 MB at $times ms")
        }
    }
}
