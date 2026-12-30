package com.streamlah

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.random.Random
import kotlin.test.*

/** The video cache of Mac, Windows and iPhone: what mpv reads comes from the disk where it is kept, and is the server's to the byte all the same ([VideoRelay], [VideoFiles]). */
class VideoRelayTest {
    private val dir = File.createTempFile("relay", "").let { it.delete(); it.mkdirs(); it }
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val files = ConcurrentHashMap<String, ByteArray>()
    /** What the server was asked, "path range", in turn. */
    private val asked = CopyOnWriteArrayList<String>()
    private val heads = ConcurrentHashMap<String, String>()
    @Volatile private var ranges = true; @Volatile private var says = true; @Volatile private var code = 0
    private val pool = Executors.newCachedThreadPool()
    private val web = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = pool
        createContext("/") { x ->
            val path = x.requestURI.path; val r = x.requestHeaders.getFirst("Range"); asked += "$path ${r ?: "-"}"
            x.requestHeaders.getFirst("X-Pass")?.let { heads["X-Pass"] = it }
            val b = files[path]
            runCatching { when {
                code != 0 -> x.sendResponseHeaders(code, -1)
                b == null -> x.sendResponseHeaders(404, -1)
                r != null && ranges -> { val (from, to) = r.removePrefix("bytes=").split('-').let { it[0].toInt() to (it[1].toIntOrNull() ?: (b.size - 1)).coerceAtMost(b.size - 1) }
                    if (from >= b.size) x.sendResponseHeaders(416, -1) else { x.responseHeaders.add("Content-Range", "bytes $from-$to/${b.size}"); x.sendResponseHeaders(206, (to - from + 1).toLong()); x.responseBody.write(b, from, to - from + 1) } }
                else -> { x.sendResponseHeaders(200, if (says) b.size.toLong() else 0); x.responseBody.write(b) }
            } }
            x.close()
        }; start()
    }
    private val site = "http://127.0.0.1:${web.address.port}"
    @AfterTest fun over() { scope.cancel(); main.close(); web.stop(0); pool.shutdownNow(); dir.deleteRecursively() }
    private fun run(block: suspend CoroutineScope.() -> Unit) = runBlocking { withContext(main) { withTimeout(60_000) { block() } } }
    private suspend fun until(what: String, ok: () -> Boolean) { withTimeoutOrNull(8000) { while (!ok()) delay(10) } ?: fail(what) }
    private suspend fun keep(limit: Long = 500_000_000) = desktopKeep(OkHttpClient(), File(dir, "video"), scope).also { k -> k.rules.limit(limit); until("it is on") { k.rules.on } }
    private suspend fun get(url: String, range: String? = null) = withContext(Dispatchers.IO) {
        val c = URI(url).toURL().openConnection() as HttpURLConnection; range?.let { c.setRequestProperty("Range", it) }; c.setRequestProperty("X-Pass", "ticket")
        val code = c.responseCode; Triple(code, (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0), c.getHeaderField("Content-Range")) }
    private val film = Random(7).nextBytes(7_000_001)

    @Test fun keptAndTheSame() = run {
        files["/film.mp4"] = film; val k = keep(); val u = k.through("$site/film.mp4", "own", false)!!
        assertTrue(u.startsWith("http://127.0.0.1:") && u.endsWith(".mp4"))
        val (c, b, r) = get(u, "bytes=0-"); assertEquals(206, c); assertContentEquals(film, b); assertEquals("bytes 0-7000000/7000001", r)
        assertEquals("ticket", heads["X-Pass"], "asked with what mpv asks with"); assertEquals(listOf("/film.mp4 bytes=0-"), asked.toList())
        assertContentEquals(film, get(u).second); assertContentEquals(film.copyOfRange(5_000_000, 7_000_001), get(u, "bytes=5000000-").second); assertContentEquals(film.copyOfRange(10, 21), get(u, "bytes=10-20").second)
        assertEquals(1, asked.size, "the rest came from the disk")
    }
    /** A server that doesn't say how long a piece is (Kisskh's): its end is said, as mpv takes the connection's close alone for a break and asks again for ever. */
    @Test fun theEndIsSaid() = run {
        files["/piece.png"] = film.copyOf(300_001); says = false; ranges = false; val k = keep(); val u = k.through("$site/piece.png", "own", false)!!
        withContext(Dispatchers.IO) {
            val c = URI(u).toURL().openConnection() as HttpURLConnection; c.setRequestProperty("Range", "bytes=0-")
            assertEquals(200, c.responseCode); assertEquals("chunked", c.getHeaderField("Transfer-Encoding")); assertContentEquals(film.copyOf(300_001), c.inputStream.readBytes())
        }
    }
    @Test fun gapsAlone() = run {
        files["/film.mp4"] = film; val k = keep(); val u = k.through("$site/film.mp4", "own", false)!!
        get(u, "bytes=3000000-3999999"); until("it is written") { runBlocking { k.rules.used() } == 1_000_000L }; asked.clear()
        assertContentEquals(film, get(u, "bytes=0-").second)
        assertEquals(listOf("/film.mp4 bytes=0-2999999", "/film.mp4 bytes=4000000-7000000"), asked.toList())
        asked.clear(); assertContentEquals(film, get(u, "bytes=0-").second); assertTrue(asked.isEmpty())
    }
    /** Two asked for the same at once: only what neither had kept yet is, and nothing is lost of it. */
    @Test fun overlapping() {
        val shelf = VideoFiles(okio.Path.Companion.run { File(dir, "over").path.toPath() }, okio.FileSystem.SYSTEM, System::currentTimeMillis) { 1L shl 40 }
        fun put(from: Int, n: Int) = shelf.put("o|x", film.size.toLong(), from.toLong(), film.copyOfRange(from, from + n), n)
        put(1_000_000, 500_000); put(2_000_000, 100_000); put(500_000, 2_000_000); put(700_000, 100_000)
        assertEquals(2_000_000L, shelf.used()); val b = ByteArray(300_000); var at = 500_000L
        while (at < 2_500_000) { val n = shelf.read("o|x", at, b, b.size); assertTrue(n > 0); assertContentEquals(film.copyOfRange(at.toInt(), at.toInt() + n), b.copyOf(n)); at += n }
        assertEquals(0, shelf.read("o|x", 2_500_000, b, b.size)); assertEquals(0, shelf.read("o|x", 499_999, b, b.size))
    }
    /** The disk fills with other things while a film plays: what is kept shrinks, so that 2 GB stay free. */
    @Test fun roomIsLeft() {
        var free = 10_000_000_000L
        val shelf = VideoFiles(okio.Path.Companion.run { File(dir, "room").path.toPath() }, okio.FileSystem.SYSTEM, System::currentTimeMillis) { free }; shelf.most(5_000_000_000)
        fun put(i: Int) = shelf.put("o|x", film.size.toLong(), i * 1_000_000L, film.copyOfRange(i * 1_000_000, (i + 1) * 1_000_000), 1_000_000)
        for (i in 0..3) { put(i); Thread.sleep(3) }; assertEquals(4_000_000L, shelf.used())
        free = 1_999_000_000; put(4); assertEquals(3_000_000L, shelf.used(), "older ones went for it"); assertEquals(1, shelf.read("o|x", 4_000_000, ByteArray(1), 1))
        free = 1_000_000_000; put(5); assertEquals(0L, shelf.used(), "none where there is no room at all")
    }
    @Test fun manyAtOnce() = run {
        files["/film.mp4"] = film; val k = keep(); val u = k.through("$site/film.mp4", "own", false)!!
        (0 until 24).map { i -> async { val from = i * 290_000; assertContentEquals(film.copyOfRange(from, film.size), get(u, "bytes=$from-").second) } }.awaitAll()
        val from = Random(3); repeat(20) { val a = from.nextInt(film.size - 1); val b = from.nextInt(a, film.size); assertContentEquals(film.copyOfRange(a, b + 1), get(u, "bytes=$a-$b").second) }
        assertTrue(k.rules.used() <= film.size, "nothing twice")
    }
    /** An iPhone asks for a stretch at a time: the same to the byte, and each asked for once. */
    @Test fun stretchAtATime() = run {
        files["/film.mp4"] = film; val now = System::currentTimeMillis
        val shelf = VideoFiles(okio.Path.Companion.run { File(dir, "phone").path.toPath() }, okio.FileSystem.SYSTEM, now) { 1L shl 40 }
        val http = OkHttpClient(); val relay = VideoRelay(shelf, 1, { true }, JvmHost(http, dir), { url, h, onHead, onData ->
            http.newCall(okhttp3.Request.Builder().url(url).apply { h.forEach { (k, v) -> header(k, v) } }.build()).execute().use { r -> if (onHead(r.code, r.headers.associate { it.first.lowercase() to it.second })) { val b = ByteArray(9999); val s = r.body.byteStream(); while (true) { val n = s.read(b); if (n < 0 || !onData(b, n)) break } } }
        }, atOnce = 3_000_000)
        val path = relay.path("$site/film.mp4", "own", 'p')
        suspend fun all() = java.io.ByteArrayOutputStream().also { o -> withContext(Dispatchers.IO) { relay.answer("GET", path, mapOf("Range" to "bytes=0-"), "") { b, n -> o.write(b, 0, n); true } } }.toByteArray().let { it.copyOfRange(String(it, Charsets.ISO_8859_1).indexOf("\r\n\r\n") + 4, it.size) }
        assertContentEquals(film, all()); assertEquals(listOf("/film.mp4 bytes=0-2999999", "/film.mp4 bytes=3000000-5999999", "/film.mp4 bytes=6000000-7000000"), asked.toList())
        assertContentEquals(film, all()); assertEquals(3, asked.size)
    }
    /** Closed and opened again: still there, and not asked of the server; one of the device's own servers isn't. */
    @Test fun afterARestart() = run {
        files["/film.mp4"] = film; keep().let { get(it.through("$site/film.mp4", "own", false, "https://far.example/film.mp4")!!, "bytes=0-"); until("it is written") { runBlocking { it.rules.used() } == film.size.toLong() } }
        File(dir, "video/99.half").writeText("cut short"); asked.clear(); val k = keep()
        assertContentEquals(film, get(k.through("$site/film.mp4", "own", false, "https://far.example/film.mp4")!!, "bytes=0-").second); assertTrue(asked.isEmpty(), "$asked")
        assertFalse(File(dir, "video/99.half").exists()); assertEquals(film.size.toLong(), k.rules.used())
        get(k.through("$site/film.mp4", "own", false)!!, "bytes=0-10"); assertEquals(1, asked.size, "by its address here alone it is another's")
    }
    @Test fun goneWhenFinished() = run {
        files["/film.mp4"] = film; val k = keep(); k.rules.belongs("$site/film.mp4", "own"); k.rules.open("own")
        get(k.through("$site/film.mp4", "own", false)!!, "bytes=0-"); assertTrue(k.rules.used() > 0)
        k.rules.letGo("own", true); delay(200); until("it is gone") { runBlocking { k.rules.used() } == 0L }
        assertTrue(File(dir, "video").listFiles()!!.none { it.name.endsWith(".piece") })
    }
    @Test fun noMoreThanTheLimit() = run {
        files["/a.mp4"] = film; files["/b.mp4"] = film; val k = keep(9_000_000)
        assertContentEquals(film, get(k.through("$site/a.mp4", "a", false)!!, "bytes=0-").second); delay(5); assertContentEquals(film, get(k.through("$site/b.mp4", "b", false)!!, "bytes=0-").second)
        assertTrue(k.rules.used() <= 9_000_000); asked.clear(); get(k.through("$site/b.mp4", "b", false)!!, "bytes=0-"); assertTrue(asked.isEmpty(), "the older one went"); assertContentEquals(film, get(k.through("$site/a.mp4", "a", false)!!, "bytes=0-").second)
    }
    /** Another file at the address: what is kept of the old one goes, the player is told, and what comes next is the new one's alone. */
    @Test fun anotherFile() = run {
        files["/film.mp4"] = film; val k = keep(); val u = k.through("$site/film.mp4", "own", false)!!; get(u, "bytes=0-2999999")
        val told = CopyOnWriteArrayList<String>(); val listening = launch { k.others.collect { told += it } }; delay(50)
        val other = Random(9).nextBytes(6_000_000); files["/film.mp4"] = other
        runCatching { get(u, "bytes=0-") }; until("told") { told.toList() == listOf("own") }
        assertContentEquals(other, get(u, "bytes=0-").second); listening.cancel()
    }
    @Test fun lists() = run {
        files["/v/master.m3u8"] = "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"x\",URI=\"sound.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO=\"a\"\nlow.m3u8?t=1\n".toByteArray()
        files["/v/low.m3u8"] = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:4,\none.ts\n#EXTINF:4,\n/v/two.jpg\n#EXT-X-ENDLIST\n".toByteArray()
        files["/v/key.bin"] = ByteArray(16) { 1 }; files["/v/init.mp4"] = Random(1).nextBytes(900); files["/v/one.ts"] = Random(2).nextBytes(3_000_000); files["/v/two.jpg"] = Random(3).nextBytes(100_000)
        val k = keep()
        suspend fun text(u: String) = String(get(u).second)
        val master = text(k.through("$site/v/master.m3u8", "own", true)!!); assertTrue(site !in master, master)
        val low = master.lines().first { it.startsWith("http") }
        suspend fun low() = text(low).lines()
        val l = low(); assertTrue(l.none { site in it })
        fun at(tag: String) = Regex("URI=\"(.*?)\"").find(l.first { it.startsWith(tag) })!!.groupValues[1]
        val pieces = l.filter { it.startsWith("http") }; assertEquals(2, pieces.size); assertTrue(pieces[0].endsWith(".ts"))
        repeat(2) { assertContentEquals(files["/v/key.bin"], get(at("#EXT-X-KEY")).second); assertContentEquals(files["/v/init.mp4"], get(at("#EXT-X-MAP")).second); assertContentEquals(files["/v/one.ts"], get(pieces[0], "bytes=0-").second); assertContentEquals(files["/v/two.jpg"], get(pieces[1]).second) }
        fun times(p: String) = asked.count { it.startsWith("/v/$p ") }
        assertEquals(listOf(2, 1, 1, 1), listOf("key.bin", "init.mp4", "one.ts", "two.jpg").map(::times)); low(); assertEquals(2, times("low.m3u8"), "the list is asked for anew")
        // Live: passed on, none of it kept.
        files["/v/low.m3u8"] = "#EXTM3U\n#EXTINF:4,\nlive.ts\n".toByteArray(); files["/v/live.ts"] = ByteArray(80_000); val live = low().first { it.startsWith("http") }
        repeat(2) { get(live) }; assertEquals(2, times("live.ts"))
    }
    /** The timeline's pictures: from what is kept where it is, the rest from the server, and nothing more kept for them. */
    @Test fun lookedAtAlone() = run {
        files["/film.mp4"] = film; val k = keep(); val u = k.through("$site/film.mp4", "own", false, looked = true)!!
        assertContentEquals(film.copyOfRange(5_000_000, 7_000_001), get(u, "bytes=5000000-").second); delay(200); assertEquals(0L, k.rules.used())
        get(k.through("$site/film.mp4", "own", false)!!, "bytes=0-2999999"); until("it is written") { runBlocking { k.rules.used() } == 3_000_000L }; asked.clear()
        assertContentEquals(film.copyOfRange(1_000_000, 2_000_000), get(u, "bytes=1000000-1999999").second); assertTrue(asked.isEmpty(), "what is kept is used")
        assertContentEquals(film, get(u, "bytes=0-").second); assertEquals(listOf("/film.mp4 bytes=3000000-7000000"), asked.toList()); delay(200); assertEquals(3_000_000L, k.rules.used())
        files["/m.m3u8"] = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nl.m3u8\n".toByteArray(); files["/l.m3u8"] = "#EXTM3U\n#EXT-X-MAP:URI=\"i.mp4\"\n#EXTINF:4,\none.ts\n#EXT-X-ENDLIST\n".toByteArray(); files["/one.ts"] = film.copyOf(300_000); files["/i.mp4"] = film.copyOf(900)
        fun first(t: String) = t.lines().first { it.startsWith("http") }
        val low = String(get(first(String(get(k.through("$site/m.m3u8", "own", true, looked = true)!!).second))).second)
        assertContentEquals(files["/one.ts"], get(first(low)).second); get(Regex("URI=\"(.*?)\"").find(low)!!.groupValues[1]); delay(200); assertEquals(3_000_000L, k.rules.used())
    }
    @Test fun asTheServerIs() = run {
        val k = keep(); files["/film.mp4"] = film
        // No parts: passed on whole, and kept as whole.
        ranges = false; val u = k.through("$site/film.mp4", "a", false)!!; get(u, "bytes=3000000-").let { (c, b) -> assertEquals(200, c); assertContentEquals(film, b) }
        assertContentEquals(film.copyOfRange(100, 200), get(u, "bytes=100-199").second)
        // No length said: known at its end.
        says = false; files["/s.ts"] = film.copyOf(3_500_000); val s = k.through("$site/s.ts", "b", false)!!; repeat(2) { assertContentEquals(files["/s.ts"], get(s).second) }; assertEquals(1, asked.count { it.startsWith("/s.ts") })
        // Turned away: said as it is, nothing kept.
        code = 403; assertEquals(403, get(k.through("$site/x.mp4", "c", false)!!, "bytes=0-").first); code = 0
        assertEquals(404, get(k.through("$site/none.mp4", "c", false)!!).first); assertEquals(404, get(u.substringBeforeLast('/').substringBeforeLast('/') + "/guess/" + u.substringAfterLast('/')).first, "without the word, nothing")
    }
    /** Android's: asked with the app's own client for each address, and what isn't to be kept is passed on all the same, as mpv is never to ask by itself there. */
    @Test fun asTheAppAsks() = run {
        files["/film.mp4"] = film; val shelf = VideoFiles(okio.Path.Companion.run { File(dir, "app").path.toPath() }, okio.FileSystem.SYSTEM, System::currentTimeMillis) { 1L shl 40 }
        val by = CopyOnWriteArrayList<String>(); val http = OkHttpClient(); val rules = VideoCache(shelf, scope, Dispatchers.IO.limitedParallelism(1), System::currentTimeMillis)
        val k = SocketKeep(rules, shelf, 1, JvmHost(http, dir), asApp = true) { by += it; http }
        val u = k.through("$site/film.mp4", "own", false)!!
        assertContentEquals(film, get(u, "bytes=0-").second); assertEquals(0L, rules.used()); assertEquals(listOf("$site/film.mp4"), by.toList())
        rules.limit(500_000_000); until("it is on") { rules.on }
        repeat(2) { assertContentEquals(film, get(u, "bytes=0-").second) }; assertEquals(7_000_001L, rules.used()); assertEquals(2, by.size, "the second time from the disk")
    }
    @Test fun offIsOff() = run { val k = desktopKeep(OkHttpClient(), File(dir, "video"), scope); assertNull(k.through("$site/film.mp4", "own", false)); keep().rules.limit(0); assertNull(k.through("$site/film.mp4", "own", false)) }
}
