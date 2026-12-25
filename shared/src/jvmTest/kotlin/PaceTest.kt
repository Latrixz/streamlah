package com.streamlah

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.*

/** How a stream comes, as Check sources measures it, from a real server on this computer: quick, slow, slow to begin, refusing, a web page, a list. */
class PaceTest {
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val main = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val dir = File.createTempFile("pace", "").let { it.delete(); it.mkdirs(); it }
    private val sent = java.util.concurrent.atomic.AtomicLong()
    private val served = java.util.concurrent.Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = served
        fun on(path: String, f: (HttpExchange) -> Unit) = createContext(path) { x -> try { f(x) } catch (_: Exception) {} finally { x.close() } }
        fun HttpExchange.gives(kind: String, bytes: ByteArray) { responseHeaders.add("Content-Type", kind); sendResponseHeaders(200, bytes.size.toLong()); responseBody.write(bytes) }
        // Sends on until it is let go of; [wait] ms between each 64 KB.
        fun HttpExchange.runs(wait: Long) { responseHeaders.add("Content-Type", "video/mp4"); sendResponseHeaders(200, 0); val b = ByteArray(65_536); repeat(400) { responseBody.write(b); responseBody.flush(); sent.addAndGet(b.size.toLong()); if (wait > 0) Thread.sleep(wait) } }
        on("/quick.mp4") { it.runs(0) }
        on("/slow.mp4") { it.runs(400) }
        on("/late.mp4") { Thread.sleep(1200); it.runs(0) }
        on("/stops.mp4") { x -> x.sendResponseHeaders(200, 5_000_000); x.responseBody.write(ByteArray(200_000)); x.responseBody.flush() }
        on("/page.mp4") { it.gives("text/html; charset=utf-8", "<html>Gone</html>".toByteArray()) }
        on("/refused.mp4") { it.sendResponseHeaders(403, -1) }
        val pieces = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n" + (1..9).joinToString("") { "#EXTINF:4.0,\np$it.ts\n" }
        // A broadcast's: no end said, which a download refuses and this doesn't.
        on("/list/low.m3u8") { it.gives("application/vnd.apple.mpegurl", pieces.toByteArray()) }
        on("/list/top.m3u8") { it.gives("application/vnd.apple.mpegurl", "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=99000000,RESOLUTION=3840x2160\ngone.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=9000000,RESOLUTION=1280x720\nlow.m3u8\n".toByteArray()) }
        on("/list/disguised") { it.gives("application/octet-stream", pieces.toByteArray()) }
        on("/list/p") { it.gives("video/mp2t", ByteArray(500_000)) }
        start()
    }
    private val at = "127.0.0.1:${server.address.port}"
    private val other = "localhost:${server.address.port}"
    @Volatile private var links = listOf<String>()
    private fun platform(): Platform {
        val real = DesktopPlatform(dir, dir, scope)
        return object : Platform by real {
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun clockOff(url: String): Long? = 0
            override suspend fun engine(request: String): String = """{"id":1,"result":""" + when {
                "loadPlugin" in request -> """{"providers":[{"name":"Films","hasMainPage":true,"sections":[]}]}"""
                "\"mainPage\"" in request -> """{"sections":[{"name":"Popular","hasNext":false,"items":[{"name":"A film","url":"https://x.example/a","type":"Movie"}]}]}"""
                "loadLinks" in request -> """{"links":[${links.joinToString(",") { """{"name":"S","url":"$it","quality":1080,"type":"${if (".m3u8" in it) "M3U8" else "VIDEO"}"}""" }}],"subtitles":[]}"""
                "\"load\"" in request -> """{"name":"A film","url":"https://x.example/a","type":"Movie","dataUrl":"d"}"""
                else -> "{}"
            } + "}"
            override suspend fun download(url: String, name: String) = File(dir, name).apply { writeText("dex") }.path
        }
    }
    private fun stream(url: String, type: String = "VIDEO") = Stream("S", url, 1080, type, emptyMap(), false)
    @AfterTest fun end() { scope.cancel(); server.stop(0); served.shutdownNow(); dir.deleteRecursively() }

    @Test fun files() = runBlocking<Unit> {
        val p = platform()
        val quick = p.pace(stream("http://$at/quick.mp4"), 1080)!!
        assertTrue(quick.bits > 20_000_000, "${quick.bits}"); assertTrue(quick.first < 1000); assertEquals(0, quick.needs)
        delay(300); assertTrue(sent.get() < 12_000_000, "read on after enough: ${sent.get()}")
        // 64 KB each 400 ms: about 1.3 Mbps, and let go of after its few seconds.
        val t = System.currentTimeMillis(); val slow = p.pace(stream("http://$at/slow.mp4"), 1080)!!
        assertTrue(slow.bits in 900_000..1_900_000, "${slow.bits}"); assertTrue(System.currentTimeMillis() - t < 8000)
        assertTrue(p.pace(stream("http://$at/late.mp4"), 1080)!!.first >= 1200)
        // One that stops partway is measured by what came.
        assertNotNull(p.pace(stream("http://$at/stops.mp4"), 1080))
        assertFails { p.pace(stream("http://$at/page.mp4"), 1080) }; assertFails { p.pace(stream("http://$at/refused.mp4"), 1080) }
    }

    @Test fun lists() = runBlocking<Unit> {
        val p = platform()
        // The size within what is wanted, and what its pieces come to (500 KB for 4 s: 1 Mbps), not the 9 it says.
        for (s in listOf(stream("http://$at/list/top.m3u8", "M3U8"), stream("http://$at/list/low.m3u8"), stream("http://$at/list/disguised"))) {
            val got = p.pace(s, 1080)!!
            assertEquals(1_000_000, got.needs, s.url); assertTrue(got.bits > 5_000_000, "${got.bits}")
        }
    }

    @Test fun judged() {
        assertFalse(isSlow(3000, 8_000_000, 0, 1080)); assertTrue(isSlow(3000, 4_000_000, 0, 1080)); assertFalse(isSlow(3000, 4_000_000, 0, 720))
        // Barely as fast as it plays isn't enough; how fast isn't known, only when it begins.
        assertTrue(isSlow(3000, 2_100_000, 2_000_000, 1080)); assertFalse(isSlow(3000, 0, 5_000_000, 1080)); assertTrue(isSlow(13_000, 50_000_000, 0, 1080))
        assertEquals(listOf("12.3", "0.1", "5.0"), listOf(megabits(12_340_000), megabits(20_000), megabits(5_000_000)))
    }

    /** Check sources, whole: each standing, kept for the next start; a stream that doesn't come gives way to another host's. */
    @Test fun checked() = runBlocking { withContext(main) {
        val s = Store(platform(), scope); s.start().join()
        s.toggleInstall(PluginInfo("Films", "Films", "u", 1), Repo("r", "R")).join()
        val films = s.checkable.single()
        suspend fun check(vararg of: String): Store.SourceCheck { links = of.toList(); s.checkSource(films); return s.checks[films.id]!! }
        check("http://$at/quick.mp4").let { assertEquals(Store.Health.Working, it.health, it.note); assertTrue(it.start > 0 && it.bits > 0) }
        check("http://$at/slow.mp4").let { assertEquals(Store.Health.Slow, it.health, it.note); assertFalse(s.notWorking(films.id)); assertFalse(s.resting(films.id)) }
        val again = Store(platform(), scope); again.readChecks(); assertEquals(s.checks[films.id], again.checks[films.id])
        check("http://$at/refused.mp4", "http://$other/quick.mp4").let { assertEquals(Store.Health.Working, it.health, it.note) }
        check("http://$at/refused.mp4", "http://$other/page.mp4").let { assertEquals(Store.Health.Partly, it.health, it.note); assertEquals(0, it.start) }
        check().let { assertEquals(Store.Health.Partly, it.health) }
        // Torrents alone have nothing to measure here.
        check("magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa").let { assertTrue(it.start == 0L, "$it") }
    } }
}
