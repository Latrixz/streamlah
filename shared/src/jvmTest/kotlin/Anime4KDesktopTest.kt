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
        val video = File(out, "small.mp4")
        if (!video.exists()) {
            val made = runCatching { ProcessBuilder("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=480x270:rate=24:duration=20", "-pix_fmt", "yuv420p", video.path).inheritIO().start().waitFor() }.getOrDefault(-1)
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
            for (u in listOf(Upscale.Fast, Upscale.Quality)) {
                p.upscale(Anime4K.load(u))
                p.count(1500)
                val n = p.count(4000)
                println("$u: ${n / 4f} pictures a second, shaded=${p.frameShaded}, ${p.frame?.width}×${p.frame?.height}")
                assertTrue(p.frameShaded, "$u drawn by mpv on the graphics chip")
                assertTrue(n >= 4 * 20, "$u keeps up with 24 a second: $n in 4 s")
                save("${u.name}.png")
            }
            // With a look too: mpv draws it after Anime4K.
            p.look(Prefs(volume = 0, effects = VideoEffects(look = VideoLook.Sepia)))
            p.count(1500); save("look.png"); assertTrue(p.frameShaded)
            p.upscale(emptyList())
            p.count(2000)
            assertTrue(!p.frameShaded && p.count(1500) > 0, "back on the processor")
            save("off.png")
            p.release(); delay(1000)
        }
    }
    private suspend fun MpvVideo.count(ms: Long): Int { var n = 0; var last: Any? = null; val t0 = System.currentTimeMillis(); while (System.currentTimeMillis() - t0 < ms) { delay(4); if (frame !== last) { last = frame; n++ } }; return n }
}
