package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** The Mac's real player with real streams: CHANNELS=<kind url, a line each> ./gradlew :shared:jvmTest --tests '*MpvRealLive*' says of each whether it is known as live.
 *  APART=1: one after another, half as long, for a provider that gives one connection at a time. */
class MpvRealLive {
    @Test fun channels() {
        val lines = System.getenv("CHANNELS")?.let { File(it).readLines().filter(String::isNotBlank) } ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val apart = System.getenv("APART") != null
        runBlocking(Dispatchers.IO) { coroutineScope { for ((i, l) in lines.withIndex()) launch {
            val (kind, url) = l.split(" ", limit = 2)
            val one = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
            withContext(one) {
                val p = mpvVideo(okhttp3.OkHttpClient(), File("/tmp/none/check$i"), 0, false); p.size(640, 360); p.look(Prefs(volume = 0))
                p.open(Stream("check", url, 0, kind, emptyMap(), false), emptyList(), 0, false, 360)
                val end = if (apart) 17_000 else 35_000; val from = System.currentTimeMillis(); var shown = -1L; var live = -1L; var most = 0L
                while (System.currentTimeMillis() - from < end) { delay(100); val t = System.currentTimeMillis() - from; if (p.showing && shown < 0) shown = t; if (p.live && live < 0) live = t; most = maxOf(most, p.durationMs) }
                println("REAL $kind ${url.take(60)} shown $shown live $live at ${p.positionMs} length ${p.durationMs} most $most ${p.failure ?: ""}"); p.release()
            }
        }.also { if (apart) it.join() } } }
    }

    /** A film from a server about as fast as it plays, or slower: SMOOTH=<url> [SMOOTHSECS=45] says how often it stopped to load, for how long, and how far it came. */
    @Test fun smooth() {
        val url = System.getenv("SMOOTH") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val one = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        runBlocking(one) {
            val p = mpvVideo(okhttp3.OkHttpClient(), File("/tmp/none/smooth"), 0, false, previews = false); p.size(640, 360); p.look(Prefs(volume = 0))
            p.open(Stream("smooth", url, 0, "VIDEO", emptyMap(), false), emptyList(), 0, false, 0)
            val from = System.currentTimeMillis(); val end = (System.getenv("SMOOTHSECS")?.toLong() ?: 45) * 1000
            var shown = -1L; var stops = 0; var stopped = 0L; var was = false; var last = from
            while (System.currentTimeMillis() - from < end) {
                delay(50); val now = System.currentTimeMillis()
                if (p.showing && shown < 0) shown = now - from
                if (shown >= 0) { if (p.buffering) { stopped += now - last; if (!was) stops++ }; was = p.buffering }
                last = now
            }
            println("SMOOTH shown after $shown ms, stopped $stops times, $stopped ms in all, at ${p.positionMs} of ${p.durationMs} ${p.failure ?: ""}"); p.release()
        }
    }

    /** How soon a stream shows, plays on after a seek and has its sounds: OPENS=<url> OPENSREF=<referer>. */
    @Test fun opens() {
        val url = System.getenv("OPENS") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val one = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        runBlocking(one) {
            val p = mpvVideo(okhttp3.OkHttpClient(), File("/tmp/none/opens"), 0, false, previews = false); p.size(640, 360); p.look(Prefs(volume = 0))
            val from = System.currentTimeMillis()
            p.open(Stream("opens", url, 0, "M3U8", System.getenv("OPENSREF")?.let { mapOf("Referer" to it) }.orEmpty(), false), emptyList(), 0, false, 720)
            suspend fun wait(ms: Long, ok: () -> Boolean): Long { val t = System.currentTimeMillis(); while (!ok() && System.currentTimeMillis() - t < ms) delay(20); return System.currentTimeMillis() - t }
            wait(40_000) { p.showing }; println("OPENS shown after ${System.currentTimeMillis() - from} ms, sounds ${p.audioTracks.map { it.label }} ${p.failure ?: ""}")
            wait(10_000) { p.positionMs > 1500 }
            p.seekTo(600_000); println("OPENS sought in ${wait(20_000) { p.positionMs > 601_000 }} ms, at ${p.positionMs}")
            p.audioTracks.lastOrNull()?.let { t -> p.selectAudio(t.id); delay(3000); println("OPENS sound now ${p.audioTracks.firstOrNull { it.on }?.label}, at ${p.positionMs}") }
            p.release()
        }
    }
}
