package com.streamlah

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Anime upscaling on a computer: a small video played with Anime4K's shaders, mpv drawing on the graphics chip (OffscreenGl), each
 * picture read back. Where there's a Mac's mpv and ffmpeg to make the video; the pictures are left in /tmp/looks/anime4k.
 */
class Anime4KDesktopTest {
    @Test fun drawsOnTheChip() {
        val native = File("../desktopApp/native/macos")
        if (!System.getProperty("os.name").startsWith("Mac") || !File(native, "libmpv.dylib").exists()) return
        val out = File("/tmp/looks/anime4k").apply { mkdirs() }
        val video = File(out, "small-120.mp4")
        if (!video.exists()) {
            val made = runCatching { ProcessBuilder("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=480x270:rate=24:duration=120", "-pix_fmt", "yuv420p", video.path).inheritIO().start().waitFor() }.getOrDefault(-1)
            if (made != 0) return
        }
        System.setProperty("streamlah.native", native.canonicalPath)
        val p = mpvVideo(OkHttpClient(), File(out, "cache"), 0, false, previews = false)
        runBlocking(Dispatchers.Main) {
            p.size(1440, 810); p.look(Prefs(volume = 0))
            p.open(Stream("a", video.toURI().toString(), 0, "", emptyMap(), false), emptyList(), 0, false, 0)
            suspend fun save(name: String) = p.frame?.let { File(out, name).writeBytes(it.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes) }
            p.count(3000)
            assertTrue(p.showing && !p.frameShaded, "plays on the processor first")
            save("processor.png")
            for (u in listOf(Upscaling(Upscale.A), Upscaling(Upscale.A, best = true), Upscaling(Upscale.B), Upscaling(Upscale.C), Upscaling(Upscale.AA, best = true), Upscaling(Upscale.AA), Upscaling(Upscale.A, least = true), Upscaling(Upscale.A, least = true, simple = true), Upscaling(Upscale.C, least = true, simple = true))) {
                p.upscale(Anime4K.load(u))
                p.count(1200)
                val n = p.count(2500)
                println("$u: ${n / 2.5f} pictures a second, shaded=${p.frameShaded}, ${p.frame?.width}×${p.frame?.height}")
                assertTrue(p.frameShaded, "$u drawn by mpv on the graphics chip")
                assertTrue(n >= 50, "$u keeps up with 24 a second: $n in 2.5 s")
                save("${u.word()}.png")
            }
            // Before and after: the window's shape other than the video's, so that the line's three places differ.
            p.size(1440, 1000); p.upscaleBy(.5f); p.look(Prefs(volume = 0, effects = VideoEffects(look = VideoLook.Sepia)))
            p.compare(compareAt(.25f, 1440f, 1000f, p.ratio, Fit.Fit, Zoom())); p.count(1500); save("compared.png")
            // Moved as a finger does, for 4 seconds: how often a picture still comes.
            val t0 = System.currentTimeMillis(); val moving = launch { var i = 0; while (true) { p.compare(compareAt(.2f + (i++ % 200) * .003f, 1440f, 1000f, p.ratio, Fit.Fit, Zoom())); delay(16) } }
            println("line moved: ${p.count(4000) / 4f} pictures a second"); moving.cancel()
            // What is changed after it is seen at once, not after all the line's places.
            p.count(700); save("moved.png")
            p.look(Prefs(volume = 0, fit = Fit.Zoom, effects = VideoEffects(look = VideoLook.Sepia))); p.compare(compareAt(.25f, 1440f, 1000f, p.ratio, Fit.Zoom, Zoom())); p.count(1500); save("compared-filled.png")
            p.compare(null); p.upscaleBy(1f); p.look(Prefs(volume = 0)); p.size(1440, 810); p.count(800)
            // With a look too: mpv draws it after Anime4K.
            p.look(Prefs(volume = 0, effects = VideoEffects(look = VideoLook.Sepia)))
            p.count(1500); save("look.png"); assertTrue(p.frameShaded)
            p.frame!!.let { f -> val c = org.jetbrains.skia.Bitmap.makeFromImage(f).getColor(f.width / 12, f.height / 2); assertTrue((c and 255) > 20 && (c shr 8 and 255) > 40, "Red seen in sepia: ${c.toUInt().toString(16)}") }
            p.upscale(emptyList())
            p.count(2000)
            assertTrue(!p.frameShaded && p.count(1500) > 0, "back on the processor")
            save("off.png")
            p.release(); delay(1000)
        }
    }
    private suspend fun MpvVideo.count(ms: Long): Int { var n = 0; var last: Any? = null; val t0 = System.currentTimeMillis(); while (System.currentTimeMillis() - t0 < ms) { delay(4); if (frame !== last) { last = frame; n++ } }; return n }
}
