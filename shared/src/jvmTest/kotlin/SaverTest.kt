package com.streamlah

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.*

class SaverTest {
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    private val bytes = ByteArray(300_000) { (it % 251).toByte() }
    private val texts = mutableMapOf(
        "/m.m3u8" to "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"Korean\",LANGUAGE=\"ko\",DEFAULT=YES,URI=\"au/ko.m3u8\"\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"English\",LANGUAGE=\"en\",DEFAULT=NO,URI=\"au/en.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=900,RESOLUTION=1920x1080,AUDIO=\"a\"\nhi.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=500,RESOLUTION=1280x720,AUDIO=\"a\",CLOSED-CAPTIONS=NONE\nlo.m3u8\n",
        "/lo.m3u8" to "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:3\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n#EXTINF:4.0,\ns/1.ts?x=1\n#EXTINF:4.0,\n/s/2.ts\n#EXT-X-BYTERANGE:100@50\n#EXTINF:2,\nbig\n#EXT-X-BYTERANGE:70\n#EXTINF:2,\nbig\n#EXT-X-ENDLIST\n",
        "/au/ko.m3u8" to "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:4,\n1.m4s\n#EXT-X-ENDLIST\n", "/au/en.m3u8" to "#EXTM3U\n#EXTINF:4,\n1.aac\n#EXT-X-ENDLIST\n",
        "/live.m3u8" to "#EXTM3U\n#EXTINF:4,\n1.ts\n", "/drm.m3u8" to "#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://x\"\n#EXTINF:4,\n1.ts\n#EXT-X-ENDLIST\n",
    )
    @Volatile private var cut = 0
    private val busy = java.util.concurrent.atomic.AtomicInteger(); private val refusals = java.util.concurrent.atomic.AtomicInteger()
    private val mostBusy = java.util.concurrent.atomic.AtomicInteger(); private val turns = java.util.concurrent.atomic.AtomicInteger(); @Volatile private var slow = 8L
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = java.util.concurrent.Executors.newCachedThreadPool()
        createContext("/") { x ->
            val path = x.requestURI.path; val range = x.requestHeaders.getFirst("Range"); asked += path + (range?.let { " $it" } ?: "")
            val t = texts[path]
            // A site that limits how fast it is read: more than two pieces at once, it says too many.
            if ((path.startsWith("/r/") || path.startsWith("/q/")) && path.endsWith(".ts")) {
                val n = busy.incrementAndGet(); try {
                    if (n > 2) { refusals.incrementAndGet(); x.sendResponseHeaders(if (path.startsWith("/q/")) 403 else 429, -1) }
                    else { Thread.sleep(40); val b = ("G" + path).toByteArray(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.write(b) }
                } finally { busy.decrementAndGet() }
            }
            // Sites with files of several connections: /f/ok any; /f/one refuses a second one at once; /f/whole knows no parts; /f/some refuses every third.
            else if (path.startsWith("/f/")) {
                val n = busy.incrementAndGet(); mostBusy.accumulateAndGet(n, ::maxOf)
                try {
                    val no = path == "/f/one" && n > 1 || path == "/f/some" && turns.incrementAndGet() % 3 == 0 || path == "/f/late" && turns.incrementAndGet() <= 2
                    if (no) { refusals.incrementAndGet(); x.sendResponseHeaders(403, -1) } else {
                        val r = range.takeIf { path != "/f/whole" }?.removePrefix("bytes=")?.split('-')
                        val from = r?.get(0)?.toInt() ?: 0; val to = r?.get(1)?.toIntOrNull() ?: (bytes.size - 1)
                        if (r != null) x.responseHeaders.set("Content-Range", "bytes $from-$to/${bytes.size}")
                        x.sendResponseHeaders(if (r != null) 206 else 200, (to - from + 1).toLong())
                        var at = from; while (at <= to) { val k = minOf(4_000, to - at + 1); x.responseBody.write(bytes, at, k); x.responseBody.flush(); at += k; Thread.sleep(slow) }
                    }
                } catch (_: java.io.IOException) {} finally { busy.decrementAndGet() }
            }
            else if (path == "/gone.mp4") x.sendResponseHeaders(403, -1)
            else if (path == "/page") { x.responseHeaders.set("Content-Type", "text/html"); val b = "<html>".toByteArray(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.write(b) }
            else if (t != null) { if (path == "/list") x.responseHeaders.set("Content-Type", "application/vnd.apple.mpegurl"); val b = t.toByteArray(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.write(b) }
            else {
                val all = if (path == "/movie.mp4" || path == "/big") bytes else path.toByteArray()
                val (from, to) = range?.removePrefix("bytes=")?.split('-')?.let { it[0].toInt() to (it[1].toIntOrNull() ?: (all.size - 1)) } ?: (0 to all.size - 1)
                if (range != null) x.responseHeaders.set("Content-Range", "bytes $from-$to/${all.size}")
                x.sendResponseHeaders(if (range != null) 206 else 200, (to - from + 1).toLong())
                // Drops the line halfway, the first time.
                if (path == "/movie.mp4" && cut-- > 0) { x.responseBody.write(all, from, 100_000); x.responseBody.flush() } else x.responseBody.write(all, from, to - from + 1)
            }
            runCatching { x.close() }
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val dir = File.createTempFile("save", "").let { it.delete(); File(it.path) }
    private fun get(path: String, hls: Boolean, most: Int = 720, parts: Int = 3, wants: (String, String) -> Boolean = { _, _ -> false }) = runBlocking { Saver(OkHttpClient()) { null }.save(base + path, hls, mapOf("Referer" to "r"), dir, "A show S01E02", most, parts, wants) { _, _, p -> assertTrue(p in 0f..1f) } }
    @AfterTest fun end() { server.stop(0); dir.deleteRecursively() }

    /** A list whose sound is in its picture is kept as one file, named for the episode, its subtitles beside it; once made, it isn't fetched again. */
    @Test fun joined() {
        texts["/j.m3u8"] = "#EXTM3U\n#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"s\",NAME=\"English\",LANGUAGE=\"en\",URI=\"sub/en.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=500,RESOLUTION=1280x720,SUBTITLES=\"s\"\nj/720.m3u8\n"
        texts["/j/720.m3u8"] = "#EXTM3U\n#EXTINF:4,\nt1.ts\n#EXTINF:4,\nt2.ts\n#EXT-X-ENDLIST\n"; texts["/j/t1.ts"] = "G-one "; texts["/j/t2.ts"] = "G-two"
        texts["/sub/en.m3u8"] = "#EXTM3U\n#EXTINF:4,\n1.vtt\n#EXTINF:4,\n2.vtt\n#EXT-X-ENDLIST\n"
        texts["/sub/1.vtt"] = "WEBVTT\nX-TIMESTAMP-MAP=MPEGTS:900000,LOCAL:00:00:00.000\n\n00:00:01.000 --> 00:00:02.000\nHello\n"; texts["/sub/2.vtt"] = "WEBVTT\n\n00:00:05.000 --> 00:00:06.000\nAgain\n"
        val f = get("/j.m3u8", true) { t, l -> t == "SUBTITLES" && l == "en" }
        assertEquals("A show S01E02.ts", f.name); assertEquals("G-one G-two", f.readText())
        assertEquals(listOf("A show S01E02.en.vtt", "A show S01E02.ts"), dir.list()!!.sorted())
        assertEquals("WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHello\n\n00:00:05.000 --> 00:00:06.000\nAgain\n\n", File(dir, "A show S01E02.en.vtt").readText())
        asked.clear(); assertEquals(f, get("/j.m3u8", true)); assertEquals(emptyList(), asked.toList())
    }
    /** A list's sounds beside its picture: the main one, those of the languages wanted, or every one, two of one language too; one inside the picture stays named. */
    @Test fun soundsWanted() = runBlocking {
        fun media(name: String, lang: String, url: String?, on: Boolean = false) = "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"$name\",LANGUAGE=\"$lang\",DEFAULT=${if (on) "YES" else "NO"}" + (url?.let { ",URI=\"$it\"" } ?: "") + "\n"
        val end = "#EXT-X-STREAM-INF:BANDWIDTH=9,AUDIO=\"a\"\nv.m3u8\n"
        val apart = "#EXTM3U\n" + media("Korean", "ko", "ko.m3u8", true) + media("English", "en", "en.m3u8") + media("English commentary", "en", "en2.m3u8") + media("Hindi", "hi", "hi.m3u8") + end
        val within = "#EXTM3U\n" + media("Korean", "ko", null, true) + media("English", "en", "en.m3u8") + end
        suspend fun kept(top: String, vararg l: String): List<String> {
            val p = hlsPlan("http://x/m", 0, { t, s -> t == "AUDIO" && wantsSound(l.toList(), s) }, { _, u -> "http://x/$u" }) { u -> u to if (u.endsWith("/m")) top else "#EXTM3U\n#EXTINF:4,\n${u.substringAfterLast('/')}.ts\n#EXT-X-ENDLIST\n" }
            assertEquals(p.todo.size, p.writes.size - 1)
            return p.writes.getValue("index.m3u8").lines().filter { "TYPE=AUDIO" in it }.map { attributes(it).getValue("NAME") }
        }
        assertEquals(listOf("Korean"), kept(apart)); assertEquals(listOf("Korean"), kept(apart, "Tamil"))
        assertEquals(listOf("English", "Hindi"), kept(apart, "Hindi", "English"))
        assertEquals(listOf("Korean", "English", "English commentary", "Hindi"), kept(apart, ALL_SOUNDS))
        assertEquals(listOf("Korean"), kept(within)); assertEquals(listOf("Korean", "English"), kept(within, "English")); assertEquals(listOf("Korean", "English"), kept(within, ALL_SOUNDS))
    }
    /** Many parts at once, as the person may choose: where the site says too many (429), it is all kept still. */
    @Test fun slowsWhereTooFast() {
        texts["/r.m3u8"] = "#EXTM3U\n" + (1..30).joinToString("") { "#EXTINF:4,\nr/$it.ts\n" } + "#EXT-X-ENDLIST\n"
        val f = get("/r.m3u8", true, parts = 8)
        assertEquals("A show S01E02.ts", f.name); assertEquals((1..30).joinToString("") { "G/r/$it.ts" }, f.readText())
        assertTrue(refusals.get() > 0)
        assertEquals(4, downloadParts(0, true)); assertEquals(8, downloadParts(0, false)); assertEquals(16, downloadParts(16, true))
    }
    /** Each time a site says too fast, one fewer at once, never fewer than one. */
    @Test fun gateSlows() = runBlocking {
        var most = 0
        coroutineScope {
            val g = PieceGate(4, this)
            g.slower(); assertEquals(3, g.now()); repeat(5) { g.slower() }; assertEquals(1, g.now())
            yield()
            var busy = 0
            repeat(6) { g.acquire(); launch { busy++; most = maxOf(most, busy); delay(10); busy--; g.release() } }
        }
        assertEquals(1, most)
    }
    @Test fun lists() {
        val f = get("/m.m3u8", true) { _, l -> l == "en" }
        val top = f.readText(); assertTrue("1280x720" in top); assertFalse("1080" in top); assertFalse("CLOSED" in top); assertTrue("URI=\"r0.m3u8\"" in top)
        val v = File(dir, "v.m3u8").readText(); assertTrue("MEDIA-SEQUENCE:3" in v); assertTrue("URI=\"vk0\"" in v); assertTrue("\nvs0\n" in v); assertFalse("BYTERANGE" in v)
        assertEquals("/s/1.ts", File(dir, "vs0").readText()); assertContentEquals(bytes.copyOfRange(50, 150), File(dir, "vs2").readBytes()); assertContentEquals(bytes.copyOfRange(150, 220), File(dir, "vs3").readBytes())
        // Run again, nothing is fetched anew but the lists; with a piece gone, only that.
        asked.clear(); File(dir, "vs1").delete(); get("/m.m3u8", true) { _, l -> l == "en" }
        assertEquals(listOf("/s/2.ts"), asked.filter { !it.endsWith(".m3u8") })
        // Another size begins afresh.
        texts["/hi.m3u8"] = "#EXTM3U\n#EXTINF:4,\nh/1.ts\n#EXT-X-ENDLIST\n"
        get("/m.m3u8", true, 0); assertEquals("/h/1.ts", File(dir, "vs0").readText()); assertFalse(File(dir, "vs1").exists())
    }
    @Test fun files() {
        cut = 1
        val f = get("/movie.mp4", false); assertContentEquals(bytes, f.readBytes()); assertEquals("movie.mp4", f.name)
        assertTrue(asked.any { "bytes=100000-" in it }, "$asked")
        asked.clear(); get("/movie.mp4", false); assertTrue(asked.isEmpty())
    }
    // The source's own name where it gives one, else the title's.
    @Test fun named() {
        texts["/v/9f2a"] = "x"; texts["/Some Film (2020) 1080p.mkv"] = "y"
        assertEquals("A show S01E02.mp4", get("/v/9f2a", false).name); dir.deleteRecursively()
        assertEquals("Some Film (2020) 1080p.mkv", get("/Some%20Film%20(2020)%201080p.mkv?token=1", false).name)
        assertEquals("Lost S01E01.mkv", sourceName("https://x/dl/abc", "attachment; filename=\"Lost S01E01.mkv\""))
        assertEquals("Café 100.mp4", sourceName("https://x/dl", "attachment; filename*=UTF-8''Caf%C3%A9%20100%25%20.mp4"))
        assertEquals("a b.mp4", sourceName("https://x/a%3Ab.mp4", null))
        assertNull(sourceName("https://x/stream?id=4", null)); assertNull(sourceName("https://x/.mp4", null))
        assertTrue(sourceName("https://x/" + "a".repeat(300) + ".mp4", null)!!.endsWith(".mp4"))
    }
    @Test fun typed() { texts["/x"] = texts.getValue("/au/en.m3u8"); assertEquals("index.m3u8", get("/x", false).name) }
    @Test fun refused() {
        assertTrue(assertFailsWith<SaveError> { get("/gone.mp4", false) }.stale); assertTrue("page" in assertFailsWith<SaveError> { get("/page", false) }.message!!)
        assertTrue("live" in assertFailsWith<SaveError> { get("/live.m3u8", true) }.message!!); assertTrue("protected" in assertFailsWith<SaveError> { get("/drm.m3u8", true) }.message!!)
    }
    /** A file asked for in pieces (YouTube's, at full speed only so) comes whole, each piece asked for at once after the last, the last no longer than what is left. */
    @Test fun inPieces() {
        val f = runBlocking { Saver(OkHttpClient()) { null }.apply { pieceOf = { 64_000 } }.save("$base/big", false, emptyMap(), dir, "A film", 720, 3, { _, _ -> false }) { _, _, _ -> } }
        assertContentEquals(bytes, f.readBytes())
        val ranges = asked.filter { it.startsWith("/big") }.map { it.substringAfter("bytes=") }
        assertEquals(listOf("0-63999", "64000-127999", "128000-191999", "192000-255999", "256000-299999"), ranges)
        assertEquals(-1, savePiece("https://cdn.example.com/x.mp4"))
        assertEquals(10L shl 20, savePiece("https://rr3---sn-x.googlevideo.com/videoplayback?itag=137"))
    }
    private fun inSpans(path: String, parts: Int = 4) = runBlocking { spanned(path, parts) }
    private suspend fun spanned(path: String, parts: Int) = withTimeout(40_000) { Saver(OkHttpClient()) { null }.apply { spanOf = { _, _ -> 30_000 }; helpWait = 50 }.save("$base$path", false, emptyMap(), dir, "A film", 0, parts, { _, _ -> false }) { b, t, p -> assertTrue(p in 0f..1f && b <= t) } }
    /** One long file over several connections at once, whole and in order; nothing of the work left beside it. */
    @Test fun fileInParts() {
        assertContentEquals(bytes, inSpans("/f/ok").readBytes()); assertTrue(mostBusy.get() in 3..4, "${mostBusy.get()}")
        assertEquals(listOf("A film.mp4"), dir.list()!!.toList())
    }
    /** A site that refuses a second connection: the first goes on, asked for once, and it comes whole. */
    @Test fun oneWhereRefused() { assertContentEquals(bytes, inSpans("/f/one").readBytes()); assertTrue(refusals.get() > 0); assertEquals(1, asked.count { it == "/f/one" }) }
    /** A site that sends a file only from its start: one connection, nothing begun again. */
    @Test fun oneWhereWhole() { assertContentEquals(bytes, inSpans("/f/whole").readBytes()); assertEquals(1, asked.count { it == "/f/whole" }) }
    /** As many as can be chosen, on a site that allows one. */
    @Test fun manyRefused() { assertContentEquals(bytes, inSpans("/f/one", 32).readBytes()); assertEquals(1, asked.count { it == "/f/one" }) }
    /** One that refuses now and then, whichever it is. */
    @Test fun someRefused() { turns.set(0); assertContentEquals(bytes, inSpans("/f/some").readBytes()); assertTrue(refusals.get() > 0) }
    /** Refused at first, twice: asked again, and it comes. */
    @Test fun refusedAtFirst() { turns.set(0); assertContentEquals(bytes, inSpans("/f/late").readBytes()); assertEquals(2, refusals.get()) }
    /** One connection chosen is one. */
    @Test fun oneChosen() { assertContentEquals(bytes, inSpans("/f/ok", 1).readBytes()); assertEquals(1, mostBusy.get()) }
    /** Paused in the middle, it goes on with what is missing, over several or over one. */
    @Test fun partsGoOn() { for (then in listOf(4, 1)) {
        dir.deleteRecursively(); asked.clear(); slow = 30
        runBlocking { val job = launch(Dispatchers.Default) { spanned("/f/ok", 4) }; delay(700); job.cancelAndJoin() }
        val left = FileSpans.read(File(dir, "spans").readText()) { 30_000 }!!; assertTrue(left.got in 1 until bytes.size, "${left.got}")
        while (busy.get() > 0) Thread.sleep(20)
        slow = 0; assertContentEquals(bytes, inSpans("/f/ok", then).readBytes(), "$then")
    } }
    /** A list's piece refused (403) while several are asked for: fewer at once, and it is all kept. */
    @Test fun listRefused() {
        texts["/q.m3u8"] = "#EXTM3U\n" + (1..12).joinToString("") { "#EXTINF:4,\nq/$it.ts\n" } + "#EXT-X-ENDLIST\n"
        assertEquals((1..12).joinToString("") { "G/q/$it.ts" }, get("/q.m3u8", true, parts = 6).readText()); assertTrue(refusals.get() > 0)
    }
    /** Who fetches what: given out in order, taken over by the first where nobody has it, the longest shared at the end. */
    @Test fun spans() {
        val s = FileSpans(10, 100, 30)
        assertEquals(Stretch(10, 40), s.take(0)); assertEquals(Stretch(40, 70), s.take(1))
        s.give(1); assertEquals(50, s.reach(0, 50, true)); s.wrote(0, 50); assertEquals(60, s.got); assertEquals(Stretch(60, 70), s.of(0))
        assertEquals(10, s.reach(0, 50, false)); assertEquals(Stretch(70, 100), s.take(1)); s.proven(); s.wrote(0, 10); assertEquals(0, s.reach(0, 5, true)); s.give(0)
        s.wrote(1, 10); assertEquals("100\n80-100", s.kept()); assertEquals(80, FileSpans.read(s.kept()) { 30 }!!.got)
        assertNull(FileSpans.read("", { 1 })); s.wrote(1, 20); assertTrue(s.done)
        val big = FileSpans(0, 64L shl 20, 64L shl 20); big.take(0); assertNull(big.take(1)); big.proven(); assertEquals(Stretch(32L shl 20, 64L shl 20), big.take(1)); assertEquals(32L shl 20, big.of(0)!!.to)
        assertEquals(16L shl 20, FileSpans.pieceFor(1 shl 20, 16)); assertEquals(128L shl 20, FileSpans.pieceFor(60L shl 30, 4)); assertEquals(32L shl 20, FileSpans.pieceFor(60L shl 30, 16))
    }
    /** Live: FASTFILE=<a file's address> kept for 12 s over one connection, then over four; how fast each is. */
    @Test fun fastLive() = runBlocking<Unit> {
        val url = System.getenv("FASTFILE") ?: return@runBlocking
        val agent = mapOf("User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36")
        for (n in listOf(1, 4, 1, 4)) {
            dir.deleteRecursively(); var got = 0L; val t = System.currentTimeMillis()
            val e = runCatching { withTimeoutOrNull(12_000) { Saver(OkHttpClient()) { null }.save(url, false, agent, dir, "A film", 0, n, { _, _ -> false }) { b, _, _ -> got = b } } }.exceptionOrNull()
            println("FASTFILE $n: ${got * 10 / (System.currentTimeMillis() - t).coerceAtLeast(1) / 10_000.0} MB/s ${e?.message.orEmpty()}")
        }
    }
    @Test fun sizes() { val v = variants(texts.getValue("/m.m3u8")); assertEquals(1080, fit(v, 0)!!.height); assertEquals(720, fit(v, 720)!!.height); assertEquals(720, fit(v, 480)!!.height); assertEquals(1080, fit(v, 1000)!!.height) }
    @Test fun stops() = runBlocking<Unit> {
        val job = launch(Dispatchers.Default) { try { Saver(OkHttpClient()) { null }.save("$base/movie.mp4", false, emptyMap(), dir, "A film", 0, 2, { _, _ -> false }) { _, _, _ -> } } catch (e: CancellationException) { throw e } }
        delay(20); withTimeout(3000) { job.cancelAndJoin() }
    }

    /** Stopped while its server has said nothing: at once, not when the wait for an answer is over. */
    @Test fun stopsUnanswered() = runBlocking<Unit> {
        java.net.ServerSocket(0).use { mute ->
            val job = launch(Dispatchers.Default) { Saver(OkHttpClient()) { null }.save("http://127.0.0.1:${mute.localPort}/a.mp4", false, emptyMap(), dir, "A film", 0, 2, { _, _ -> false }) { _, _, _ -> } }
            delay(500); withTimeout(3000) { job.cancelAndJoin() }
        }
    }

    /** What a list has to choose from: each height, or one 0 where it is one picture's own pieces. */
    @Test fun heightsInside(): Unit = runBlocking {
        val saver = Saver(OkHttpClient()) { null }
        assertEquals(listOf(1080, 720), saver.inside("$base/m.m3u8", emptyMap()).heights); assertEquals(listOf("ko", "en"), saver.inside("$base/m.m3u8", emptyMap()).sounds)
        assertEquals(listOf(0), saver.inside("$base/lo.m3u8", emptyMap()).heights)
        assertFailsWith<SaveError> { saver.inside("$base/gone.mp4", emptyMap()).heights }
        assertEquals(listOf(1080, 1080, 720, 720), listOf(0, 1080, 720, 480).map { fitHeight(listOf(1080, 720), it) })
        assertEquals(listOf(0, 0, 0, 0), listOf(0, 1080, 720, 480).map { fitHeight(listOf(0), it) })
    }

    @Test fun sizeBeforeKeeping(): Unit = runBlocking {
        val saver = Saver(OkHttpClient()) { null }
        // A file: its first byte asked for, and its length told by the answer.
        assertEquals(300_000L, saver.size("$base/movie.mp4", false, emptyMap(), 0))
        assertEquals(listOf("/movie.mp4 bytes=0-0"), asked.toList())
        // A list at 720: its byte ranges as they say (170), its other pieces asked (7 + 7), and the sound that goes with it, its start (12) and its piece (9); no key.
        assertEquals(205L, saver.size("$base/m.m3u8", true, emptyMap(), 720))
        assertTrue(asked.none { "key.bin" in it || "/big" in it || "/au/en" in it }, asked.toString())
        // A file that is a list after all.
        texts["/list"] = texts.getValue("/lo.m3u8")
        assertEquals(184L, saver.size("$base/list", false, emptyMap(), 0))
        assertFailsWith<SaveError> { saver.size("$base/gone.mp4", false, emptyMap(), 0) }
    }
}
