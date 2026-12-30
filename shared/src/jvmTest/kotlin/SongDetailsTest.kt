package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** What a song is as the person says it: found by its name, over the song wherever it is, and taken back. */
class SongDetailsTest {
    private val song = Song("1", "03 - after_the_rain_FINAL (1)", OWN_SONGS, ms = 245_000, art = "own:song:1")
    private val asked = java.util.concurrent.ConcurrentLinkedQueue<String>(); private var answers: (String) -> Answer = { Answer(500, ByteArray(0)) }
    private inner class P(real: Platform) : Platform by real { override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { asked += url; return answers(url) } }
    private val finder by lazy { DetailsFinder(P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), CoroutineScope(Dispatchers.Unconfined)))) }
    private fun json(text: String) = Answer(200, text.encodeToByteArray())

    @Test fun words() {
        assertEquals("after the rain", DetailsFinder.words(song)); assertEquals("Run With Me Tom Arden", DetailsFinder.words(Song("2", "Run With Me (Official Video)", "x", "Tom Arden feat. Mira")))
        assertEquals("Mastermind", DetailsFinder.words(Song("3", "Mastermind", "x", "Unknown Artist"))); assertEquals("1999", DetailsFinder.words(Song("4", "1999", "x")))
        assertEquals(listOf("TW", "HK"), DetailsFinder.stores("晴天 周杰伦")); assertEquals(listOf("JP"), DetailsFinder.stores("前前前世 で")); assertEquals(listOf("US"), DetailsFinder.stores("After the Rain"))
    }
    /** As long as it is, first; one found at both once; only the words are sent; one that answers is enough, none is said. */
    @Test fun found() = runBlocking<Unit> {
        val apple = """{"results":[{"trackId":1,"trackName":"After the Rain (Live)","artistName":"Tom Arden","collectionName":"Live at Dusk","trackTimeMillis":281000},{"trackId":2,"trackName":"After the Rain","artistName":"Tom Arden","collectionName":"Night Weather - Single","releaseDate":"2021-05-01T00:00:00Z","trackNumber":1,"trackTimeMillis":246000,"artworkUrl100":"https://a/100x100bb.jpg"}]}"""
        val deezer = """{"data":[{"id":8,"title":"After The Rain","duration":245,"artist":{"name":"Tom Arden"},"album":{"title":"Night Weather"}},{"id":7,"title":"After the Rain","duration":192,"artist":{"name":"Piano Rooms"},"album":{"title":"Quiet Keys","cover_xl":"https://d/x.jpg"}}]}"""
        answers = { if ("itunes" in it) json(apple) else if ("/track/7" in it) json("""{"release_date":"2019-02-03","track_position":5}""") else json(deezer) }
        val l = finder.find("after the rain", song); assertEquals(3, l.size)
        l[0].let { assertEquals(listOf<Any?>("After the Rain", "Night Weather", 2021, 1, "https://a/600x600bb.jpg"), listOf(it.title, it.album, it.year, it.track, it.art)); assertTrue(it.lasts(song)) }
        assertTrue(asked.none { "FINAL" in it || "245" in it })
        val piano = l.single { it.artist == "Piano Rooms" }; finder.whole(piano).let { assertEquals(2019 to 5, it.year to it.track) }; assertSame(l[0], finder.whole(l[0]))
        answers = { if ("itunes" in it) Answer(403, ByteArray(0)) else json(deezer) }; assertEquals(2, finder.find("after the rain", song).size)
        answers = { throw Exception("no internet") }; assertFailsWith<MusicError> { finder.find("after the rain", song) }
    }
    /** Over the song in every list, its source's pages gone where it is another's; to the other device, into a backup, and back as it was. */
    @Test fun over() {
        val s = Song("9", "Old", "web", "Someone", "a1", "Album", "b1"); val d = SongDetails("New", "Another", "Album", 2020, null, "https://c", null, s)
        val now = d.over(s); assertEquals(listOf(null, "b1", "New"), listOf(now.artistId, now.albumId, now.title)); assertEquals(s, d.back(now)); assertSame(now, d.over(now)); assertTrue(SongDetails("Old", "Someone", "Album", was = s).same)
        val a = MusicSaved(liked = listOf(s, song), recent = listOf(s), lists = listOf(OwnPlaylist("x", "Mine", listOf(s)))); val b = a.saying(s.key, d)
        assertEquals(listOf("New", "New", "New"), listOf(b.liked[0], b.recent[0], b.lists[0].songs[0]).map { it.title }); assertSame(song, b.liked[1]); assertSame(b, b.detailed())
        val there = a.taking(musicChanges("p", a, b)); assertEquals(b, there)
        // A song's own entry sent as it was by a device that hadn't heard: it is still as the person said.
        assertEquals("New", there.taking(musicEntries("p", MusicSaved(liked = listOf(s)))).liked.first { it.key == s.key }.title)
        assertEquals(a, b.saying(s.key, null)); assertEquals(a, there.taking(musicChanges("p", b, a)))
        // Nothing said again at every song played.
        assertTrue(musicChanges("p", b, b.copy(recent = b.recent + b.liked[1])).keys.none { it.startsWith("SLmD") })
        assertEquals("New", a.merged(b).liked[0].title); assertEquals("Mine too", b.saying(s.key, d.copy(title = "Mine too")).merged(b).liked[0].title)
    }
}
