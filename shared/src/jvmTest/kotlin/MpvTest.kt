package com.streamlah

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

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
    /** A downloaded subtitle is read where it lies, whatever is in its path. */
    @Test fun localFiles() {
        val d = java.io.File("/tmp/sl test/Application Support").apply { mkdirs() }; val f = java.io.File(d, "text0"); f.writeText("1\n00:00:01,000 --> 00:00:02,000\nHi\n")
        kotlin.test.assertEquals(f.path, fileOf("file://" + f.path).path)
        kotlin.test.assertEquals(f.readText(), String(fileOf("file://" + f.path).readBytes()))
        kotlin.test.assertEquals("C:\\Users\\a b\\text0", fileOf("file://C:\\Users\\a b\\text0").path)
    }
}
