package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import java.nio.file.Files
import kotlin.test.*

/** A song's picture from MusicBrainz, too busy to answer at first; and a file here that says it has a picture and has none. */
class MusicFactsTest {
    private class P(val real: Platform, val busy: Int) : Platform by real {
        var asked = 0
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { asked++; return if ("release%3A" in url || "release:" in url) Answer(200, (if ("Parachutes" in url) ALBUM else """{"recordings":[]}""").encodeToByteArray()) else if (asked <= busy) Answer(503, "{}".encodeToByteArray())
            else Answer(200, """{"recordings":[{"score":100,"title":"Yesterday","artist-credit":[{"name":"The Beatles"}],"releases":[{"title":"Help!","status":"Official","date":"1965-08-06","release-group":{"id":"g1","primary-type":"Album"}}]}]}""".encodeToByteArray()) }
    }
    private fun <T> with(busy: Int, f: suspend (P) -> T): T { val dir = Files.createTempDirectory("sl-facts").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try { return runBlocking { f(P(DesktopPlatform(dir, File("/tmp/none"), scope), busy)) } } finally { scope.cancel(); dir.deleteRecursively() } }
    private val song = Song("x", "Yesterday", OWN_SONGS, artist = "The Beatles")

    @Test fun busyOnce() = with(1) { p -> assertEquals("https://coverartarchive.org/release-group/g1/front-500", MusicFacts(p).fill(song)?.art); assertEquals(2, p.asked) }
    /** In a folder of its album's name, it is that album's, not the first it was ever on; in another folder, as without one. */
    @Test fun folder() { with(0) { p -> val y = Song("y", "Yellow", OWN_SONGS, artist = "Coldplay"); val f = MusicFacts(p).fill(y, "Parachutes")!!; assertEquals("Parachutes", f.album); assertTrue(f.art!!.endsWith("/g3/front-500")); assertEquals(1, p.asked) }
        with(0) { p -> assertEquals("Help!", MusicFacts(p).fill(song, "Downloads")?.album); assertEquals(2, p.asked) } }
    /** Busy all along: nothing is taken for known, and it is asked again the next time the song plays. */
    @Test fun busyAlways() = with(3) { p -> val f = MusicFacts(p); assertNull(f.fill(song)); assertEquals(3, p.asked); assertEquals("Help!", f.fill(song)?.album) }
}

private const val ALBUM = """{"recordings":[{"score":100,"title":"Yellow","artist-credit":[{"name":"Coldplay"}],"releases":[{"title":"Best of the Radio","status":"Official","date":"1999","release-group":{"id":"g2","primary-type":"Album"}},{"title":"Parachutes","status":"Official","date":"2000-07-10","release-group":{"id":"g3","primary-type":"Album"}}]}]}"""
