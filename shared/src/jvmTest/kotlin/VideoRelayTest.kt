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
    /** What the pieces' addresses must end in (/p/…?this), else they are refused. */
    @Volatile private var pass = "1"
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
                path.startsWith("/p/") && x.requestURI.query != pass -> x.sendResponseHeaders(403, -1)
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
    /** The same server by an outside name: what the device's own servers send isn't known again in the next run. */
    private val far = "http://far.example:${web.address.port}"
    private val web2 = OkHttpClient.Builder().dns { h -> if (h == "far.example") listOf(java.net.InetAddress.getByName("127.0.0.1")) else okhttp3.Dns.SYSTEM.lookup(h) }.build()
    private suspend fun until(what: String, ok: () -> Boolean) { withTimeoutOrNull(8000) { while (!ok()) delay(10) } ?: fail(what) }
    private suspend fun keep(limit: Long = 500_000_000) = desktopKeep(web2, File(dir, "video"), scope).also { k -> k.rules.limit(limit); until("it is on") { k.rules.on } }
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
    /** Another stream of the episode plays ([VideoCache.shown]): what was last used before it goes, the rest of it and of others stays. */
    @Test fun whatIsOlderGoes() {
        var t = 1000L
        val shelf = VideoFiles(okio.Path.Companion.run { File(dir, "older").path.toPath() }, okio.FileSystem.SYSTEM, { t }) { 1L shl 40 }; shelf.most(5_000_000_000)
        fun put(name: String, i: Int) = shelf.put(name, film.size.toLong(), i * 1_000_000L, film.copyOfRange(i * 1_000_000, (i + 1) * 1_000_000), 1_000_000)
        fun has(name: String, i: Int) = shelf.read(name, i * 1_000_000L, ByteArray(1), 1) == 1
        put("o|x", 0); put("o|x", 1); put("p|x", 0); t = 2000; assertTrue(has("o|x", 1)); put("o|y", 0)
        shelf.drop("o", 2000); assertEquals(3_000_000L, shelf.used())
        assertFalse(has("o|x", 0)); assertTrue(has("o|x", 1)); assertTrue(has("o|y", 0)); assertTrue(has("p|x", 0))
        t = 3000; shelf.drop("o", 3000); assertEquals(setOf("p"), shelf.owners().keys)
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
    /** A full cache, watched again (Sandeep, Discord): of a piece only its end is left, which goes as its beginning is kept anew. Of a server that gives no parts it is whole all the same, where it was cut off there and the video jumped on. */
    @Test fun fullAndWatchedAgain() = run {
        ranges = false; val k = keep(9_000_000); val pieces = (0..5).map { i -> Random(i).nextBytes(3_500_000).also { files["/$i.ts"] = it } }
        suspend fun watch(i: Int) = assertContentEquals(pieces[i], get(k.through("$site/$i.ts", "own", false)!!, "bytes=0-").second, "piece $i")
        repeat(2) { for (i in pieces.indices) { watch(i); assertTrue(k.rules.used() <= 9_000_000) } }
        for (i in listOf(5, 3, 4, 4, 0, 5, 1)) watch(i)
    }
    /** Only the beginning of a piece was kept: the rest is found in the whole a server without parts sends. */
    @Test fun restOfAWhole() = run {
        files["/film.mp4"] = film; val k = keep(); val u = k.through("$site/film.mp4", "own", false)!!
        get(u, "bytes=0-2999999"); get(u, "bytes=4000000-4999999"); until("it is written") { runBlocking { k.rules.used() } == 4_000_000L }
        ranges = false; asked.clear(); assertContentEquals(film, get(u, "bytes=0-").second); assertEquals(1, asked.size, "$asked")
        asked.clear(); assertContentEquals(film, get(u, "bytes=0-").second); assertTrue(asked.isEmpty(), "all of it is kept now")
    }
    /** Turned away for a moment where what is kept ends: asked again, as mpv goes on to the next piece of a list without the rest of this one. One that is gone isn't asked for again. */
    @Test fun askedAgain() = run {
        files["/film.mp4"] = film; val k = keep(); val u = k.through("$site/film.mp4", "own", false)!!
        get(u, "bytes=0-2999999"); until("it is written") { runBlocking { k.rules.used() } == 3_000_000L }
        asked.clear(); code = 503; val whole = async { get(u, "bytes=0-").second }; until("asked") { asked.isNotEmpty() }; code = 0; assertContentEquals(film, whole.await())
        until("its end is written too") { runBlocking { k.rules.used() } == film.size.toLong() }
        k.rules.clear(); get(u, "bytes=0-2999999"); until("it is written again") { runBlocking { k.rules.used() } == 3_000_000L }
        asked.clear(); code = 403; runCatching { get(u, "bytes=0-") }; assertEquals(1, asked.count { it == "/film.mp4 bytes=3000000-7000000" }, "$asked")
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
        assertEquals(listOf(1, 1, 1, 1), listOf("key.bin", "init.mp4", "one.ts", "two.jpg").map(::times)); low(); assertEquals(1, times("low.m3u8"), "a recording's list is asked for once")
        // Live: passed on, none of it kept.
        files["/v/now.m3u8"] = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"now.bin\"\n#EXTINF:4,\nlive.ts\n".toByteArray(); files["/v/live.ts"] = ByteArray(80_000); files["/v/now.bin"] = ByteArray(16)
        val now = k.through("$site/v/now.m3u8", "own", true)!!
        repeat(2) { val t = text(now); get(t.lines().first { it.startsWith("http") }); get(Regex("URI=\"(.*?)\"").find(t)!!.groupValues[1]) }; assertEquals(listOf(2, 2, 2), listOf("now.m3u8", "live.ts", "now.bin").map(::times))
    }

    /** A recording of two sizes, its addresses with a [pass] that runs out; [n]: its pieces. */
    private fun recording(p: String, n: Int = 3) {
        pass = p
        files["/r.m3u8"] = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n/p/low.m3u8?$p\n#EXT-X-STREAM-INF:BANDWIDTH=2\n/p/high.m3u8?$p\n".toByteArray()
        for (s in listOf("low", "high")) files["/p/$s.m3u8"] = ("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"/p/key?$p\"\n" + (0 until n).joinToString("") { "#EXTINF:4,\n/p/$s$it.ts?$p\n" } + "#EXT-X-ENDLIST\n").toByteArray()
        files["/p/key"] = ByteArray(16) { 5 }; for (i in 0 until n) { files["/p/low$i.ts"] = Random(i).nextBytes(200_000); files["/p/high$i.ts"] = Random(50 + i).nextBytes(300_000) }
    }
    private suspend fun lines(u: String) = String(get(u).second).lines()
    private fun List<String>.web() = filter { it.startsWith("http") }
    private suspend fun high(k: VideoKeep) = lines(lines(k.through("$far/r.m3u8", "own", true)!!).web()[1])
    private fun key(l: List<String>) = Regex("URI=\"(.*?)\"").find(l.first { it.startsWith("#EXT-X-KEY") })!!.groupValues[1]
    /** Opened again, in another run too: nothing is asked of the server, by the player nor by the app. */
    @Test fun openedFromTheDisk() = run {
        recording("1"); val k = keep(); val (at, b) = k.list("$far/r.m3u8", "own", emptyMap())!!; assertEquals("$far/r.m3u8", at); assertContentEquals(files["/r.m3u8"], b)
        high(k).let { l -> get(key(l)); l.web().forEach { get(it) } }
        assertEquals(1, asked.count { it.startsWith("/r.m3u8") }, "the app's reading and mpv's are one"); assertTrue(k.told("own")!!.startsWith("lists: 2 asked, 0 kept; from the server: list "))
        for (again in listOf(k, keep())) {
            asked.clear(); val l = high(again); assertContentEquals(files["/p/key"], get(key(l)).second)
            l.web().forEachIndexed { i, u -> assertContentEquals(files["/p/high$i.ts"], get(u).second) }
            assertContentEquals(files["/r.m3u8"], again.list("$far/r.m3u8", "own", emptyMap())!!.second); assertEquals(emptyList(), asked.toList())
            assertEquals("lists: 0 asked, 3 kept; from the server: nothing", again.told("own"))
        }
        // The sound it was heard in is known again, for the same sounds alone.
        k.sound("own", "two", "2"); keep().let { assertEquals("2", it.sound("own", "two")); assertNull(it.sound("own", "three")); assertNull(it.sound("else", "two")) }
        // Its list of sizes at another address, its own lists the same: kept too.
        files["/other.m3u8"] = files["/r.m3u8"]!!; repeat(2) { lines(lines(k.through("$far/other.m3u8", "own", true)!!).web()[1]) }; keep().let { n -> asked.clear(); lines(n.through("$far/other.m3u8", "own", true)!!); assertEquals(emptyList(), asked.toList()) }
        // They go with the video.
        k.rules.clear(); val n = keep(); asked.clear(); high(n); assertEquals(listOf("/r.m3u8 -", "/p/high.m3u8 -"), asked.toList())
    }
    /** Addresses that have run out: had by those the list has now, where the player notices nothing, and what was kept under the old ones is still used. */
    @Test fun renewedWhereRefused() = run {
        recording("1"); keep().let { k -> val l = high(k); get(key(l)); get(l.web()[0]) }
        recording("2"); val k = keep(); asked.clear(); val told = CopyOnWriteArrayList<String>(); val listening = launch { k.stale.collect { told += it } }; delay(50)
        val l = high(k).web(); assertContentEquals(files["/p/high0.ts"], get(l[0]).second); assertEquals(emptyList(), asked.toList())
        assertContentEquals(files["/p/high1.ts"], get(l[1], "bytes=0-").second); assertContentEquals(files["/p/high2.ts"], get(l[2]).second)
        // The list of its size is refused too, so the one above it is asked; once for both pieces.
        assertEquals(listOf("/p/high1.ts bytes=0-", "/p/high.m3u8 -", "/r.m3u8 -", "/p/high.m3u8 -", "/p/key -", "/p/high1.ts bytes=0-", "/p/high2.ts -"), asked.toList())
        asked.clear(); get(l[1]); get(l[2]); assertEquals(emptyList(), asked.toList(), "kept"); assertEquals(emptyList(), told.toList()); listening.cancel()
    }
    /** The list is another by now: it is said, and the next time it is asked for. A piece that is missing in a list just had says nothing. */
    @Test fun tooOldToUse() = run {
        recording("1"); keep().let { high(it) }
        recording("2", 4); val k = keep(); val told = CopyOnWriteArrayList<String>(); val listening = launch { k.stale.collect { told += it } }; delay(50)
        assertEquals(403, get(high(k).web()[1]).first); until("told") { told.toList() == listOf("own") }
        val l = high(k).web(); assertEquals(4, l.size); assertContentEquals(files["/p/high3.ts"], get(l[3]).second)
        files.remove("/p/high2.ts"); high(k); files["/p/high.m3u8"] = ByteArray(0); assertEquals(404, get(l[2]).first); delay(100); assertEquals(1, told.size); listening.cancel()
    }
    /** DASH: its pieces by a pattern, beside the list, beside a BaseURL of its own, from the server's top; its picture and sound apart; parts of one file. */
    @Test fun dash() = run {
        fun mpd(top: String, type: String = "static") = "<?xml version=\"1.0\"?>\n<!-- <BaseURL>no</BaseURL> -->\n<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" type=\"$type\">$top<Period><AdaptationSet contentType=\"video\"><SegmentTemplate media=\"seg-\$Number\$.m4s?a=1&amp;b=2\" initialization=\"/v/init.mp4\"/><Representation id=\"1\"/></AdaptationSet>" +
            "<AdaptationSet contentType=\"audio\"><Representation id=\"2\"><BaseURL>../a/sound.mp4</BaseURL><BaseURL>https://other.example/s.mp4</BaseURL><SegmentBase indexRange=\"0-9\"><Initialization range=\"0-9\"/></SegmentBase></Representation></AdaptationSet></Period></MPD>"
        files["/v/film.mpd"] = mpd("").toByteArray(); files["/v/seg-7.m4s"] = Random(2).nextBytes(3_000_000); files["/v/init.mp4"] = Random(1).nextBytes(900); files["/a/sound.mp4"] = film
        val k = keep(); fun bases(t: String) = Regex("<BaseURL>(.*?)</BaseURL>").findAll(t.substringAfter("-->")).map { it.groupValues[1] }.toList()
        suspend fun list(looked: Boolean = false) = k.through("$site/v/film.mpd", "own", false, looked = looked, dash = true)!!.let { assertTrue(it.endsWith(".mpd")); String(get(it).second) }
        val t = list(); assertTrue(site !in t && "other.example" !in t, t); assertTrue("media=\"seg-\$Number\$.m4s?a=1&amp;b=2\"" in t, t)
        val (folder, sound) = bases(t); assertTrue(folder.endsWith("/v/")); assertTrue(sound.endsWith("/a/sound.mp4")); val init = Regex("initialization=\"(.*?)\"").find(t)!!.groupValues[1]
        repeat(2) { assertContentEquals(files["/v/seg-7.m4s"], get(folder + "seg-7.m4s?a=1&b=2", "bytes=0-").second); assertContentEquals(files["/v/init.mp4"], get(init).second); assertContentEquals(film.copyOfRange(1_000_000, 2_000_000), get(sound, "bytes=1000000-1999999").second)
            // Of one file, its sound a little at a time: kept too.
            assertContentEquals(film.copyOfRange(20_000, 30_000), get(sound, "bytes=20000-29999").second) }
        assertEquals(listOf(1, 1, 2), listOf("/v/seg-7.m4s", "/v/init.mp4", "/a/sound.mp4").map { p -> asked.count { it.startsWith("$p ") } }, "the second time from the disk")
        assertEquals(404, get(folder + "seg-8.m4s").first); list(); assertEquals(2, asked.count { it.startsWith("/v/film.mpd") }, "the list is asked for anew")
        // For the timeline's pictures: what is kept is used, nothing more kept.
        val used = k.rules.used(); val pictures = bases(list(true))[1]; asked.clear(); get(pictures, "bytes=1000000-1999999"); assertTrue(asked.isEmpty()); get(pictures, "bytes=3000000-3999999"); delay(200); assertEquals(used, k.rules.used())
        // A folder of its own, written after the list's address, and whole.
        files["/v/deep/seg-7.m4s"] = ByteArray(70_000) { 5 }
        for (own in listOf("deep/", "$site/v/deep/")) { files["/v/film.mpd"] = mpd("<BaseURL>$own</BaseURL>").toByteArray(); val b = bases(list()); assertEquals(2, b.size); assertContentEquals(files["/v/deep/seg-7.m4s"], get(b[0] + "seg-7.m4s").second); assertTrue(b[1].endsWith("/v/a/sound.mp4"), b[1]) }
        // Live: passed on, none of it kept.
        files["/v/film.mpd"] = mpd("", "dynamic").toByteArray(); files["/v/seg-9.m4s"] = ByteArray(80_000); val live = bases(list())[0]; asked.clear(); repeat(2) { get(live + "seg-9.m4s") }; assertEquals(2, asked.size)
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
