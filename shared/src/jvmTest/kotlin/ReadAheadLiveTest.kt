package com.streamlah

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A subtitle inside a video read ahead by a quiet mpv, with the real library: VIDEO=a video with a subtitle inside (its first),
 * MPV_DIR=the folder libmpv is in. Skipped otherwise.
 */
class ReadAheadLiveTest {
    @Test fun readsInside() = runBlocking<Unit> {
        val video = System.getenv("VIDEO") ?: return@runBlocking
        System.setProperty("streamlah.native", System.getenv("MPV_DIR") ?: return@runBlocking)
        val cache = kotlin.io.path.createTempDirectory("mpv").toFile()
        val v = mpvVideo(okhttp3.OkHttpClient(), cache, 64, true)
        try {
            v.open(Stream("Test", java.io.File(video).toURI().toString(), 0, "MKV", emptyMap(), false), emptyList(), 0, true, 0, emptyList())
            withTimeout(15_000) { while (v.subtitleTracks.none { it.id.startsWith("m") }) delay(100) }
            val inside = v.subtitleTracks.first { it.id.startsWith("m") }
            v.selectSubtitle(inside.id)
            withTimeout(5_000) { while (!v.readsInside()) delay(100) }
            val t0 = System.currentTimeMillis()
            val cues = v.readAhead(0, 60_000)
            println("read ahead in ${System.currentTimeMillis() - t0} ms: $cues")
            assertEquals(listOf(5_000L, 15_000L, 30_000L, 50_000L), cues!!.map { it.fromMs })
            assertTrue(cues[1].text.contains("rhythm") && cues[1].toMs == 17_500L)
            // A part of it only.
            assertEquals(listOf(15_000L), v.readAhead(10_000, 20_000)!!.map { it.fromMs })
        } finally { v.release(); cache.deleteRecursively() }
    }
}
