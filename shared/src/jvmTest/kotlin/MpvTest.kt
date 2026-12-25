package com.streamlah

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.math.abs
import androidx.compose.ui.graphics.asSkiaBitmap

class MpvTest {
    /** VIDEO=<address> plays it for a while and leaves the last picture in /tmp/looks. */
    @Test fun plays() {
        val url = System.getenv("VIDEO") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
        val srt = File("/tmp/looks/t.srt").apply { writeText("1\n00:00:00,000 --> 00:10:00,000\nHello from a subtitle 中文字幕\n") }
        runBlocking(Dispatchers.Main) {
            p.size(1920, 1080); p.look(Prefs(volume = 0))
            p.open(Stream("a", url, 0, "M3U8", mapOf("X-Test" to "a,b"), false), listOf(Subtitle("English", srt.toURI().toString())), 60_000, false, 0)
            var frames = 0; var last: Any? = null; val t0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t0 < 12_000) {
                delay(8); if (p.frame !== last) { last = p.frame; frames++ }
                if (!p.showing) continue
                if (frames == 30) p.selectSubtitle("s0")
                if (frames % 60 == 0 && frames > 0) { println("t=${System.currentTimeMillis() - t0} pos=${p.positionMs}/${p.durationMs} ahead=${p.bufferedMs} playing=${p.playing} h=${p.height} heights=${p.heights} subs=${p.subtitleTracks} audio=${p.audioTracks} frames=$frames fail=${p.failure}"); frames++ }
            }
            p.frame?.let { File("/tmp/looks/video.png").writeBytes(it.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes) }
            p.seekTo(300_000); delay(4000); println("after seek ${p.positionMs}")
            assertTrue(p.positionMs > 290_000)
            p.release(); delay(1500)
        }
    }
    /** LIVEVIDEO=<address>: a live channel (as a playlist names it: HLS, perhaps at an address that doesn't say so) shows a picture and plays on. */
    @Test fun live() {
        val url = System.getenv("LIVEVIDEO") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
        runBlocking(Dispatchers.Main) {
            p.size(1280, 720); p.look(Prefs(volume = 0))
            p.open(Stream("live", url, 0, "M3U8", emptyMap(), false), emptyList(), 0, false, 0)
            val t0 = System.currentTimeMillis()
            while (!p.showing && p.failure == null && System.currentTimeMillis() - t0 < 25_000) delay(50)
            println("live: showing=${p.showing} failure=${p.failure} after ${System.currentTimeMillis() - t0} ms")
            assertTrue(p.showing, "no picture: ${p.failure}")
            val at = p.positionMs; delay(10_000)
            println("live: ${at} -> ${p.positionMs} ms, failure=${p.failure}")
            assertTrue(p.failure == null && p.positionMs > at + 5_000)
            p.release(); delay(1500)
        }
    }
    /**
     * PROXYVIDEO=<an https HLS address> [PROXYREFERER=…]: through secure DNS's relay, as a computer with secure DNS on plays it, it is read
     * as HLS, its whole length: FFmpeg turned the proxy away (httpproxy wasn't among its protocols) and mpv played the list's first piece
     * alone (AniKoto's One Piece: 11 s of 24 minutes).
     */
    @Test fun throughProxy() {
        val url = System.getenv("PROXYVIDEO") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        Proxying.relay = DnsRelay.start()
        val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
        val pieces = Regex("#EXTINF:([0-9.]+)").findAll(OkHttpClient().newCall(okhttp3.Request.Builder().url(url).apply { System.getenv("PROXYREFERER")?.let { header("Referer", it) } }.build()).execute().body!!.string()).toList()
        runBlocking(Dispatchers.Main) {
            p.size(1280, 720); p.look(Prefs(volume = 0))
            p.open(Stream("proxied", url, 0, "M3U8", System.getenv("PROXYREFERER")?.let { mapOf("Referer" to it) } ?: emptyMap(), false), emptyList(), 0, false, 0)
            val t0 = System.currentTimeMillis()
            while ((!p.showing || p.durationMs <= 0) && p.failure == null && System.currentTimeMillis() - t0 < 30_000) delay(50)
            println("proxied: ${pieces.size} pieces, showing=${p.showing} ${p.durationMs} ms, failure=${p.failure}")
            assertTrue(p.showing && pieces.size > 1 && p.durationMs > pieces.first().groupValues[1].toDouble() * 1000 * 2, "read as one piece: ${p.durationMs} ms")
            p.release(); delay(1500)
        }
        Proxying.relay = null
    }
    /**
     * READAHEAD=<an https HLS address> [READAHEADREFERER=…]: how far ahead of the moment played the player has read after a minute and a half,
     * with 800 MB of read ahead set, as a user on Discord saw Multimovies' read ahead stay empty on a computer. Its Vidrift answers each piece
     * half a second to three seconds late; on the Mac (2026-12-14) the player still read 579 s ahead in 90 s.
     */
    @Test fun readsAhead() {
        val url = System.getenv("READAHEAD") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 800, false, previews = false)
        runBlocking(Dispatchers.Main) {
            p.size(1280, 720); p.look(Prefs(volume = 0))
            p.open(Stream("ahead", url, 0, "M3U8", System.getenv("READAHEADREFERER")?.let { mapOf("Referer" to it) } ?: emptyMap(), false), emptyList(), 0, false, 0)
            val t0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t0 < 90_000 && p.failure == null) { delay(15_000); println("ahead: at ${p.positionMs / 1000} s, read to ${p.bufferedMs / 1000} s, ${(p.bufferedMs - p.positionMs) / 1000} s ahead, after ${(System.currentTimeMillis() - t0) / 1000} s") }
            val ahead = p.bufferedMs - p.positionMs
            p.release(); delay(1500)
            assertTrue(ahead > 30_000, "read only ${ahead / 1000} s ahead")
        }
    }
    /** ASSLOOKS=1:an ASS file's dialogue in the person's style, its placed sign (and the shape behind it) as the file drew it; pictures in /tmp/looks/ass-<mode>.png. */
    @Test fun assLooks() {
        System.getenv("ASSLOOKS") ?: return
        System.getenv("ASSMODE")?.let { System.setProperty("streamlah.assOverride", it) }
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        File("/tmp/looks").mkdirs()
        val video = File("/tmp/looks/grey.mp4")
        if (!video.exists()) ProcessBuilder("ffmpeg", "-y", "-f", "lavfi", "-i", "color=c=0x406080:s=1280x720:d=30", "-c:v", "libx264", "-pix_fmt", "yuv420p", video.path).inheritIO().start().waitFor()
        val ass = File("/tmp/looks/t.ass").apply { writeText("""
            [Script Info]
            ScriptType: v4.00+
            PlayResX: 1920
            PlayResY: 1080

            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: Default,Comic Sans MS,90,&H0000FFFF,&H000000FF,&H00FF0000,&H00000000,-1,0,0,0,100,100,0,0,1,6,0,2,10,10,40,1
            Style: Sign,Times New Roman,60,&H00202020,&H000000FF,&H00FFFFFF,&H00000000,-1,0,0,0,100,100,0,0,1,2,0,7,10,10,10,1

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:00.00,0:00:30.00,Sign,,0,0,0,,{\pos(700,250)\p1\c&HEEEEEE&}m 0 0 l 520 0 520 120 0 120{\p0}
            Dialogue: 1,0:00:00.00,0:00:30.00,Sign,,0,0,0,,{\pos(720,280)}Melva Labyrinth
            Dialogue: 0,0:00:00.00,0:00:30.00,Default,,0,0,0,,but that's not good enough for me.
        """.trimIndent()) }
        runBlocking(Dispatchers.Main) {
            val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
            p.size(1280, 720); p.look(Prefs(volume = 0))
            p.open(Stream("a", video.toURI().toString(), 0, "MP4", emptyMap(), false), listOf(Subtitle("English", ass.toURI().toString(), kind = "ass")), 2_000, false, 0)
            var shown = 0; val t0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t0 < 6_000) { delay(50); if (p.showing && p.subtitleTracks.isNotEmpty() && shown++ == 0) p.selectSubtitle(p.subtitleTracks.first().id) }
            p.frame?.let { File("/tmp/looks/ass-${System.getProperty("streamlah.assOverride") ?: "force"}.png").writeBytes(it.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes) }
            p.release(); delay(1500)
        }
    }
    /**
     * MOMENTS=<address> of a video that tells its time by its brightness (luma 30 at its start to 230 at its end:
     * ffmpeg's `color=gray:s=64x36:r=24,format=yuv420p,geq=lum='30+200*T/240':cb=128:cr=128,scale=1280:720`, 240 s, `-g 144`):
     * each picture made as a finger goes along the line is of the moment it is kept for, and none is black.
     */
    @Test fun previewsOfTheirMoment() {
        val url = System.getenv("MOMENTS") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
        runBlocking(Dispatchers.Main) {
            p.size(1280, 720); p.look(Prefs(volume = 0))
            p.open(Stream("a", url, 0, if (".m3u8" in url) "M3U8" else "VIDEO", emptyMap(), false), emptyList(), 0, false, 0)
            withTimeout(20_000) { while (!p.showing || p.durationMs <= 0) delay(20) }
            val d = p.durationMs; val seen = mutableMapOf<Long, Long>()
            fun look() {
                val at = p.previewMs; if (at < 0 || at in seen) return
                val m = p.previewPicture!!.asSkiaBitmap(); var sum = 0L; var n = 0
                for (y in 4 until m.height step 12) for (x in 4 until m.width step 12) { sum += (m.getColor(x, y) shr 8) and 0xFF; n++ }
                seen[at] = (((sum.toDouble() / n) * 219 / 255 + 16 - 30) / 200 * d).toLong()
            }
            for (part in (0..150).map { .4 + .55 * it / 150 } + (0..200).map { .95 - .9 * it / 200 }) { p.preview((d * part).toLong()); delay(16); look() }
            for (part in listOf(.25, .75, .1, .6, .85)) { p.preview((d * part).toLong()); repeat(25) { delay(40); look() } }
            val wrong = seen.filter { (said, really) -> abs(said - really) > 14_000 }
            println("MOMENTS ${seen.size} pictures, ${wrong.size} of another moment (said=really): $wrong")
            p.release(); delay(1000)
            assertTrue(seen.size >= 8, "few pictures: ${seen.size}")
            assertTrue(wrong.isEmpty(), "pictures of another moment: $wrong")
        }
    }
    /** READY=<address> of a video over three minutes long: with the line of time shown a while, a picture is there as soon as one is asked for. */
    @Test fun previewsReady() {
        val url = System.getenv("READY") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        for (early in listOf(false, true)) {
            val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
            runBlocking(Dispatchers.Main) {
                p.size(1280, 720); p.look(Prefs(volume = 0))
                p.open(Stream("a", url, 0, if (".m3u8" in url) "M3U8" else "VIDEO", emptyMap(), false), emptyList(), 0, false, 0)
                withTimeout(20_000) { while (!p.showing || p.durationMs <= 0) delay(20) }
                val t0 = System.currentTimeMillis(); var began = -1L; var waits = 0
                while (System.currentTimeMillis() - t0 < 6000) { if (early && began < 0 && p.ready()) began = System.currentTimeMillis() - t0; if (p.buffering) waits++; delay(50) }
                val ms = (p.durationMs * .4).toLong(); val t1 = System.currentTimeMillis(); p.preview(ms)
                withTimeout(15_000) { while (p.previewPicture == null) delay(2) }
                val first = System.currentTimeMillis() - t1; val at = p.previewMs
                withTimeout(15_000) { while (!p.previewExact) delay(2) }
                println("READY early=$early (begun after $began ms): a picture in $first ms (of $at for $ms), its own in ${System.currentTimeMillis() - t1} ms; the video waited $waits times, at ${p.positionMs}")
                p.release(); delay(1000)
                if (early) { assertTrue(began >= 0, "never begun"); assertTrue(first < 100, "the first took $first ms"); assertTrue(waits == 0, "the video waited") }
            }
        }
    }
    /** PREVIEWS=<address> asks for pictures of other moments while it plays, and leaves them in /tmp/looks. */
    @Test fun previews() {
        val url = System.getenv("PREVIEWS") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
        runBlocking(Dispatchers.Main) {
            p.size(1280, 720); p.look(Prefs(volume = 0))
            p.open(Stream("a", url, 0, if (".m3u8" in url) "M3U8" else "VIDEO", emptyMap(), false), emptyList(), 0, false, 0)
            withTimeout(20_000) { while (!p.showing || p.durationMs <= 0) delay(20) }
            for (part in listOf(.2, .5, .8)) {
                val ms = (p.durationMs * part).toLong(); val t0 = System.currentTimeMillis()
                p.preview(ms)
                withTimeout(15_000) { while (p.previewPicture == null || abs(p.previewMs - ms) > 15_000) delay(10) }
                val pic = p.previewPicture!!
                println("preview of $ms: at ${p.previewMs}, ${pic.width}x${pic.height}, in ${System.currentTimeMillis() - t0} ms; playing at ${p.positionMs}")
                File("/tmp/looks/preview-${(part * 100).toInt()}.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(pic.asSkiaBitmap()).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
            }
            // Swept along, as a mouse does: the last asked is the one shown.
            for (i in 0..40) { p.preview(p.durationMs * i / 50); delay(15) }
            val last = p.durationMs * 40 / 50
            withTimeout(15_000) { while (abs(p.previewMs - last) > 15_000) delay(10) }
            println("after a sweep: ${p.previewMs} for $last")
            // Moved steadily along it, as a mouse is: pictures keep coming on the way, each of where the mouse is then.
            val onTheWay = mutableSetOf<Long>(); val t1 = System.currentTimeMillis()
            for (i in 0 until 200) {
                val ms = p.durationMs * i / 200; p.preview(ms); delay(40)
                if (p.previewExact) onTheWay += p.previewMs
            }
            println("moving for ${System.currentTimeMillis() - t1} ms: ${onTheWay.size} pictures of where the mouse was")
            assertTrue(onTheWay.size >= 3, "the same picture all along the way")
            // Rested at each place a while: its own picture.
            val rests = (1..6).map { p.durationMs * (2 * it - 1) / 13 }
            val shown = mutableSetOf<Int>()
            for (ms in rests) {
                p.preview(ms); val t0 = System.currentTimeMillis()
                withTimeout(15_000) { while (!p.previewExact) delay(10) }
                println("rested at $ms: picture at ${p.previewMs} in ${System.currentTimeMillis() - t0} ms")
                shown += p.previewPicture!!.asSkiaBitmap().readPixels()!!.contentHashCode()
            }
            assertTrue(shown.size == rests.size, "the same pictures again and again: ${shown.size} of ${rests.size}")
            // Back to one: there at once.
            p.preview(rests[1]); delay(50); assertTrue(p.previewExact && abs(p.previewMs - rests[1]) <= 15_000, "a place gone back to is made again")
            assertTrue(p.positionMs < p.durationMs * .2, "what plays didn't move")
            p.release(); delay(1500)
        }
    }
    /**
     * STEPS=<file> with pictures that show at once far apart (ffmpeg's `-g 1500` at 25 a second: one a minute):
     * a step of 10 s forward goes there, where the nearest such picture is back where it was.
     */
    @Test fun steps() {
        val url = System.getenv("STEPS") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
        runBlocking(Dispatchers.Main) {
            p.size(640, 360); p.look(Prefs(volume = 0))
            p.open(Stream("a", url, 0, "VIDEO", emptyMap(), false), emptyList(), 0, false, 0)
            withTimeout(20_000) { while (!p.showing || p.positionMs < 3_000) delay(20) }
            suspend fun settled(): Long { delay(2500); return p.positionMs }
            val from = p.positionMs
            p.seekTo(from + 10_000); val nearest = settled()
            println("the nearest picture: +10 s from $from came to $nearest")
            val before = p.positionMs
            p.seekExactly(before + 10_000); val exact = settled()
            println("exactly: +10 s from $before came to $exact")
            assertTrue(exact - before in 10_000..13_000, "a step of 10 s went from $before to $exact")
            p.release(); delay(1500)
        }
    }
    /** A downloaded subtitle is read where it lies, whatever is in its path. */
    @Test fun localFiles() {
        val d = java.io.File("/tmp/sl test/Application Support").apply { mkdirs() }; val f = java.io.File(d, "text0"); f.writeText("1\n00:00:01,000 --> 00:00:02,000\nHi\n")
        kotlin.test.assertEquals(f.path, fileOf("file://" + f.path).path)
        kotlin.test.assertEquals(f.readText(), String(fileOf("file://" + f.path).readBytes()))
        kotlin.test.assertEquals("C:\\Users\\a b\\text0", fileOf("file://C:\\Users\\a b\\text0").path)
    }
}
