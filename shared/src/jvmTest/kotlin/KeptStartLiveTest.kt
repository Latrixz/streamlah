package com.streamlah

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A film watched a little, closed and opened again where it was, from a slow server, with the real library: what the second start still asks for, and how long it takes.
 * KEPT_HLS=<a folder with master.m3u8, its pieces beside it>, MPV_SOUND=<the folder libmpv is in>; WAIT= ms the server takes for each answer. Skipped otherwise.
 */
class KeptStartLiveTest {
    /** As the player's page does: the person's language, where the video starts in another. */
    private fun sound(v: MpvVideo) { if (v.audioTracks.size > 1 && !chose) { chose = true; v.audioTracks.last().let { if (!it.on) v.selectAudio(it.id) } } }
    private var chose = false
    @Test fun openedAgain() = runBlocking<Unit> {
        val film = File(System.getenv("KEPT_HLS") ?: return@runBlocking); System.setProperty("streamlah.native", System.getenv("MPV_SOUND") ?: return@runBlocking)
        val wait = System.getenv("WAIT")?.toLong() ?: 800; val asked = CopyOnWriteArrayList<String>(); var began = 0L; var shownAt = 0L; fun t() = System.currentTimeMillis() - began
        val pool = Executors.newCachedThreadPool(); val web = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { executor = pool; createContext("/") { x ->
            asked += "${t()} ${x.requestURI.path} ${x.requestHeaders.getFirst("Range") ?: ""}"; Thread.sleep(wait); val b = File(film, x.requestURI.path).takeIf { it.isFile }?.readBytes(); val r = x.requestHeaders.getFirst("Range")
            runCatching { if (b == null) x.sendResponseHeaders(404, -1) else if (r == null) { x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.write(b) } else {
                val (from, to) = r.removePrefix("bytes=").split('-').let { it[0].toInt() to (it[1].toIntOrNull() ?: (b.size - 1)).coerceAtMost(b.size - 1) }
                if (from >= b.size) x.sendResponseHeaders(416, -1) else { x.responseHeaders.add("Content-Range", "bytes $from-$to/${b.size}"); x.sendResponseHeaders(206, (to - from + 1).toLong()); x.responseBody.write(b, from, to - from + 1) } } }; x.close() }; start() }
        val dir = kotlin.io.path.createTempDirectory("kept").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val http = okhttp3.OkHttpClient.Builder().dns { h -> if (h == "far.example") listOf(InetAddress.getByName("127.0.0.1")) else okhttp3.Dns.SYSTEM.lookup(h) }.build()
        val url = "http://far.example:${web.address.port}/master.m3u8"; val took = ArrayList<Long>(); val other = ArrayList<String>()
        try {
            val keep = desktopKeep(http, File(dir, "video"), scope); keep.rules.limit(2_000_000_000); withTimeout(5000) { while (!keep.rules.on) delay(10) }
            for (at in listOf(100_000L, 109_000L, 125_000L)) {
                keep.rules.belongs(url, "own"); asked.clear(); chose = false; began = System.currentTimeMillis()
                val v = mpvVideo(http, File(dir, "c"), 64, true); v.keeps = keep
                try {
                    v.open(Stream("Test", url, 0, "M3U8", emptyMap(), false), emptyList(), at, true, 0, emptyList())
                    var length = 0L; withTimeout(40_000) { while (!v.showing) { if (length == 0L && v.durationMs > 0) length = t(); sound(v); delay(5) } }; sound(v)
                    took += t(); shownAt = t(); println("── from ${at / 1000} s: length at $length, shows at ${t()} ms; ${v.startNote()}"); delay(1_500); sound(v); val n = asked.count { it.substringBefore(' ').toLong() <= shownAt + 1_500 }; delay(9_000); println("  sounds ${v.audioTracks.map { it.label to it.on }}")
                    asked.toList().forEachIndexed { i, a -> if (i < n || took.size == 1) println((if (i < n) "  before " else "  after  ") + a) }
                    if (took.size > 1) other += asked.filter { "/en" in it }
                } finally { v.release(); delay(1_000) }
            }
            assertTrue(other.isEmpty(), "sound in another language is asked for: $other"); assertTrue(took[1] < wait && took[2] < wait, "opened again it waits for the server: $took")
        } finally { scope.cancel(); web.stop(0); pool.shutdownNow(); dir.deleteRecursively() }
    }
}
