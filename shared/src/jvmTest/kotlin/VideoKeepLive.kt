package com.streamlah

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.test.*

/**
 * The video cache with mpv itself: KEPT=1, ffmpeg on the path. An MP4, an MKV, HLS of TS pieces with a key and of MP4 pieces: played, sought, left half way,
 * opened again by a player and a cache of their own (the app started anew) without a piece asked of the server, and gone once finished.
 */
class VideoKeepLive {
    private fun here() = OkHttpClient.Builder().dns { listOf(java.net.InetAddress.getByName("127.0.0.1")) }.build()
    @Test fun kept() {
        System.getenv("KEPT") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val d = File("/tmp/kept").apply { mkdirs() }; File(d, "cache").deleteRecursively()
        fun ff(vararg a: String) = ProcessBuilder(listOf("ffmpeg", "-loglevel", "error", "-y") + a).directory(d).inheritIO().start().waitFor()
        if (!File(d, "film.mp4").exists()) {
            ff("-f", "lavfi", "-i", "testsrc2=s=1280x720:r=25:d=90", "-f", "lavfi", "-i", "sine=f=440:d=90", "-c:v", "libx264", "-preset", "ultrafast", "-b:v", "3M", "-g", "50", "-pix_fmt", "yuv420p", "-c:a", "aac", "film.mp4")
            ff("-i", "film.mp4", "-c", "copy", "film.mkv")
            File(d, "k.bin").writeBytes(ByteArray(16) { it.toByte() }); File(d, "k.txt").writeText("k.bin\nk.bin\n")
            ff("-i", "film.mp4", "-c", "copy", "-hls_time", "4", "-hls_playlist_type", "vod", "-hls_key_info_file", "k.txt", "ts.m3u8")
            ff("-i", "film.mp4", "-c", "copy", "-hls_time", "4", "-hls_playlist_type", "vod", "-hls_segment_type", "fmp4", "-hls_fmp4_init_filename", "mi.mp4", "-hls_segment_filename", "m%03d.m4s", "m4.m3u8")
            File(d, "master.m3u8").writeText("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720\nts.m3u8\n")
        }
        // DASH: pieces by a pattern in a folder of their own, picture and sound apart; and parts of one file each.
        if (!File(d, "dash/list.mpd").exists()) {
            File(d, "dash").mkdirs(); File(d, "one").mkdirs()
            ff("-i", "film.mp4", "-c", "copy", "-seg_duration", "4", "-use_timeline", "0", "-f", "dash", "dash/list.mpd")
            ff("-i", "film.mp4", "-c", "copy", "-seg_duration", "4", "-single_file", "1", "-f", "dash", "one/list.mpd")
        }
        val asked = CopyOnWriteArrayList<String>()
        val web = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { x -> val r = x.requestHeaders.getFirst("Range"); asked += x.requestURI.path.trimStart('/') + if (r == "bytes=1048576-" || r == "bytes=0-0") "?" else ""; val f = File(d, x.requestURI.path.trimStart('/'))
                runCatching { if (!f.isFile) x.sendResponseHeaders(404, -1) else { val size = f.length().toInt(); val from = r?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0; val to = r?.substringAfter('-')?.toIntOrNull()?.coerceAtMost(size - 1) ?: (size - 1)
                    if (r != null) x.responseHeaders.add("Content-Range", "bytes $from-$to/${size}"); x.sendResponseHeaders(if (r != null) 206 else 200, (to - from + 1).toLong()); java.io.RandomAccessFile(f, "r").use { i -> i.seek(from.toLong()); val b = ByteArray(65_536); var left = to - from + 1; while (left > 0) { val n = i.read(b, 0, minOf(left, b.size)); x.responseBody.write(b, 0, n); left -= n } } } }; x.close() }; start() }
        val wrong = ArrayList<String>()
        // Picture and sound a whole file each, the sound at another server.
        if (!File(d, "whole/a.mp4").exists()) { File(d, "whole").mkdirs(); ff("-i", "film.mp4", "-map", "0:v", "-c", "copy", "-movflags", "+faststart", "whole/v.mp4"); ff("-i", "film.mp4", "-map", "0:a", "-c", "copy", "-movflags", "+faststart", "whole/a.mp4") }
        fun part(kind: String, of: String) = "<AdaptationSet contentType=\"$kind\" mimeType=\"$kind/mp4\"><Representation id=\"$kind\" bandwidth=\"3000000\"><BaseURL>$of</BaseURL><SegmentBase indexRange=\"0-99\"><Initialization range=\"0-99\"/></SegmentBase></Representation></AdaptationSet>"
        File(d, "whole/list.mpd").writeText("<?xml version=\"1.0\"?><MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" profiles=\"urn:mpeg:dash:profile:isoff-on-demand:2011\" type=\"static\" mediaPresentationDuration=\"PT1M30S\"><Period>${part("video", "v.mp4")}${part("audio", "http://${if (System.getenv("STRAIGHT") == null) "sound.test" else "localhost"}:${web.address.port}/whole/a.mp4")}</Period></MPD>")
        val only = System.getenv("ONLY")
        for ((file, type) in listOf("film.mp4" to "MP4", "film.mkv" to "MKV", "ts.m3u8" to "M3U8", "master.m3u8" to "M3U8", "m4.m3u8" to "M3U8", "dash/list.mpd" to "DASH", "one/list.mpd" to "DASH", "whole/list.mpd" to "DASH").filter { only == null || only in it.first }) runBlocking(Dispatchers.Main) {
            // Called by a name elsewhere, as a stream is: one of this device's own would be another's after a start. mpv can't find it by itself.
            val s = Stream("a", "http://${if (System.getenv("STRAIGHT") == null) "film.test" else "127.0.0.1"}:${web.address.port}/$file", 0, type, emptyMap(), false); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            suspend fun wait(what: String, ms: Long = 15_000, ok: suspend () -> Boolean) { if (withTimeoutOrNull(ms) { while (!ok()) delay(50); true } == null) wrong += "$file: $what" }
            suspend fun play(at: Long, then: suspend (MpvVideo, VideoKeep) -> Unit) {
                val k = desktopKeep(here(), File(d, "cache"), scope); k.rules.limit(500_000_000); wait("on") { k.rules.on }
                val p = mpvVideo(here(), File(d, "subs"), 0, false); if (System.getenv("STRAIGHT") == null) p.keeps = k; p.size(640, 360); p.look(Prefs(volume = 0)); k.rules.belongs(s.url, md5(file))
                val t0 = System.currentTimeMillis(); p.open(s, emptyList(), at, false, 0); wait("shows at $at") { p.showing }; println("$file at $at: shows after ${System.currentTimeMillis() - t0} ms, ${p.failure}")
                then(p, k); p.release(); delay(700)
            }
            asked.clear()
                // Of a list of parts of one file mpv leaves the last, without the cache too (STRAIGHT=1 plays it so).
            play(0) { p, k -> wait("read to its end") { p.bufferedMs >= p.durationMs - (if (file == "one/list.mpd") 4500 else 1500) && p.durationMs > 80_000 }; p.seekTo(60_000); wait("sought") { p.positionMs in 59_000..70_000 }; println("$file: read to ${p.bufferedMs} of ${p.durationMs}, ${asked.size} asked, ${k.rules.used()} kept") }
            asked.clear()
            play(40_000) { p, _ -> wait("goes on") { p.positionMs > 41_000 }; p.seekTo(5_000); wait("back") { p.positionMs in 4_000..12_000 }; p.ready(); val r0 = System.currentTimeMillis(); wait("previews ready", 5000) { p.ready() }; println("$file: previews ready after ${System.currentTimeMillis() - r0} ms, at ${p.positionMs}, read to ${p.bufferedMs}, waiting ${p.buffering}"); p.preview(30_000); wait("a preview", 8000) { p.previewMs >= 0 }
                val pieces = asked.filter { !it.endsWith(".m3u8") && !it.endsWith(".mpd") && it != "k.bin" && !it.endsWith("?") && File(d, it).exists() }; println("$file again: asked $asked"); if (pieces.isNotEmpty()) wrong += "$file: asked again for ${pieces.distinct().take(4)}" }
            // All of it read at once: its list says it isn't live, and its length is there.
            play(72_000) { p, _ -> wait("its length at once", 2000) { p.durationMs > 80_000 }; wait("nine tenths", 25_000) { p.positionMs > 82_000 && p.durationMs > 0 } }
            wait("gone once finished", 9000) { File(d, "cache").listFiles().orEmpty().none { it.name.endsWith(".piece") } }; scope.cancel()
        }
        web.stop(0); assertEquals(emptyList(), wrong)
    }
}
