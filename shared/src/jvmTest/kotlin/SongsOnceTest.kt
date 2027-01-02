package com.streamlah

import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** Music's search with each song once: which are the same one, what comes first, and that what shows stays where it is. */
class SongsOnceTest {
    private fun song(src: String, id: String, title: String, by: String?, sec: Int = 200, artistId: String? = null, album: String? = null) = Song(id, title, src, by, artistId, album, ms = sec * 1000L)
    private fun same(a: Song, b: Song) = SongMatch.same(a, b).also { assertEquals(it, SongMatch.same(b, a), "$a $b"); if (it) assertTrue(SongMatch.files(a).any { f -> f in SongMatch.files(b) }, "filed apart: $a $b") }

    @Test fun whichAreTheSame() {
        val a = song("a", "1", "Paper Moonlight", "June Okada", 222)
        for (b in listOf(song("b", "1", "Paper Moonlight", "June Okada", 225), song("b", "1", "PAPER MOONLIGHT (Official Audio)", "June Okada & Dane Cole", 222), song("b", "1", "June Okada - Paper Moonlight", "June Okada", 222),
            song("b", "1", "Paper Moonlight (feat. Dane Cole)", "June Okada", 222), song("b", "1", "Paper Moonlight - Remastered 2011", "June Okada", 221), song("b", "1", "Paper Moonlight", "June Okada", 0))) assertTrue(same(a, b), "$b")
        for (b in listOf(song("b", "1", "Paper Moonlight (Live)", "June Okada", 222), song("b", "1", "Paper Moonlight (Dane Cole Remix)", "June Okada", 222), song("b", "1", "Paper Moonlight (Sped Up)", "June Okada", 222),
            song("b", "1", "Paper Moonlight", "Mira Vale", 222), song("b", "1", "Paper Moonlight", null, 222), song("b", "1", "Paper Moonlight", "June Okada", 240), song("b", "1", "Paper Moonlight (Clean)", "June Okada", 222),
            song("b", "1", "Paper Moonlight (Radio Edit)", "June Okada", 220), song("b", "1", "Paper Moon", "June Okada", 222))) assertFalse(same(a, b), "$b")
        assertTrue(same(song("a", "1", "좋은 날", "IU", 233), song("b", "1", "좋은 날 (Good Day)", "아이유 (IU)", 234)))
        assertFalse(same(a.copy(live = true), a))
    }

    private fun joined(typed: String, chosen: Boolean, vararg a: Pair<String, MusicFound>, mine: List<Song> = emptyList(), lists: Set<String> = emptySet()) = SongJoiner(typed, chosen, mine).also { j -> a.forEachIndexed { i, (id, f) -> j.add(id, id.uppercase(), i, id in lists, f) } }
    private val moon = { s: String -> song(s, "m", "Paper Moonlight", "June Okada", 222) }

    @Test fun oneLineFromTheFirstThatPlays() {
        val f = joined("paper moonlight", true, "tidal" to MusicFound(listOf(moon("tidal"))), "yt" to MusicFound(listOf(moon("yt"), moon("yt").copy(id = "again"))), "sc" to MusicFound(listOf(song("sc", "x", "Paper Moonlight (Remix)", "Dane Cole", 303), moon("sc"))), lists = setOf("tidal")).now()
        val b = f.best!!; assertEquals(listOf("yt", "sc", "tidal"), b.at.map { it.song.source }); assertEquals("yt", b.plays.source)
        assertEquals(listOf("Paper Moonlight (Remix)"), f.songs.map { it.face.title })
        // Only a catalogue has it: it plays through that one.
        assertEquals("tidal", joined("moonlight", true, "tidal" to MusicFound(listOf(moon("tidal"))), lists = setOf("tidal")).now().best!!.plays.source)
    }
    @Test fun fitFirstThenTheOrder() {
        val loose = song("a", "1", "Night Papers", "Ines Park"); val exact = song("b", "1", "Paper Moonlight", "June Okada"); val begins = song("a", "2", "Paper Moonlight Serenade", "Sol Avenue"); val live = song("b", "2", "Paper Moonlight (Live)", "June Okada", 250)
        val f = joined("paper moonlight", true, "a" to MusicFound(listOf(loose, begins)), "b" to MusicFound(listOf(live, exact))).now()
        assertEquals(exact, f.best!!.face); assertEquals(listOf(live, begins, loose), f.songs.map { it.face })
        // As good as each other: the first source's, where an order was chosen; else what more of them have.
        val one = song("a", "3", "Hello", "Somebody"); val two = song("b", "3", "Hello", "Adele", 295); val too = song("c", "3", "Hello", "Adele", 295)
        assertEquals("Somebody", joined("hello", true, "a" to MusicFound(listOf(one)), "b" to MusicFound(listOf(two)), "c" to MusicFound(listOf(too))).now().best!!.face.artist)
        assertEquals("Adele", joined("hello", false, "a" to MusicFound(listOf(one)), "b" to MusicFound(listOf(two)), "c" to MusicFound(listOf(too))).now().best!!.face.artist)
        // By whom is typed too, in either order; a karaoke one isn't it.
        for (q in listOf("june okada paper moonlight", "paper moonlight june okada", "paper moonlight okada")) assertEquals(10, SongMatch.fit(q, exact), q)
        assertTrue(SongMatch.fit("paper moonlight", song("a", "9", "Paper Moonlight (Karaoke)", "Sing It")) < 10); assertEquals(10, SongMatch.fit("paper moonlight karaoke", song("a", "9", "Paper Moonlight Karaoke", "Sing It")))
    }
    @Test fun nothingJumps() {
        val j = joined("glass", true, "b" to MusicFound((0..9).map { song("b", "$it", "Glass House $it", "B$it") }), "c" to MusicFound(emptyList())); val was = j.now()
        j.add("a", "A", -1, false, MusicFound(listOf(song("a", "x", "Glass", "Nobody"), song("a", "3", "Glass House 3", "B3"))))
        val now = j.now(was, 6); assertEquals(was.best!!.key, now.best!!.key); assertEquals(was.songs.take(6).map { it.key }, now.songs.take(6).map { it.key })
        assertEquals("Glass", now.songs[6].face.title); assertEquals(11, now.songs.size + 1)
        // One that was there has one more place, and plays from the better one; it reads as it did.
        now.songs.single { it.face.title == "Glass House 3" }.let { assertEquals("a", it.plays.source); assertEquals("b", it.face.source) }
        assertEquals(listOf("Glass"), j.now().let { listOf(it.best!!.face.title) })
    }
    @Test fun minesAreAbove() {
        val f = joined("paper moonlight", false, "a" to MusicFound(listOf(moon("a"), song("a", "2", "Paper Moonlight (Live)", "June Okada", 250))), mine = listOf(moon(OWN_SONGS))).now()
        assertNull(f.best); assertEquals(listOf("Paper Moonlight (Live)"), f.songs.map { it.face.title })
    }
    @Test fun artistsAndAlbums() {
        fun artist(s: String, id: String) = MusicItem(MusicKind.Artist, id, "June Okada", s)
        fun album(s: String, name: String, by: String?) = MusicItem(MusicKind.Album, "$name$by", name, s, by)
        val f = joined("june okada", true, "a" to MusicFound(listOf(song("a", "1", "Paper Moonlight", "June Okada", artistId = "j")), listOf(album("a", "Night Papers", "June Okada · 2024"), album("a", "Hits", null)), listOf(artist("a", "j"), artist("a", "other"))),
            "b" to MusicFound(listOf(song("b", "1", "Paper Moonlight", "June Okada", artistId = "k")), listOf(album("b", "Night Papers", "June Okada"), album("b", "Night Papers (Deluxe)", "June Okada"), album("b", "Hits", null)), listOf(artist("b", "nobody"), artist("b", "k")))).now()
        // Typed by name: they are the best match, both pages of theirs one; the two others so named stay apart.
        assertEquals(listOf("j", "k"), f.star!!.at.map { it.item.id }); assertNull(f.best); assertEquals(setOf("other", "nobody"), f.artists.map { it.at.single().item.id }.toSet())
        assertEquals(listOf(2, 1, 1, 1), f.albums.sortedByDescending { it.at.size }.map { it.at.size }); assertEquals("Night Papers", f.albums.single { it.at.size == 2 }.face.name)
    }
    /** A catalogue's song plays from the person's order once there is one; what is their own before all, unless put after. */
    @Test fun finderFollowsTheOrder() = runBlocking {
        class S(override val id: String, override val playsFirst: Int) : MusicSource { override val name = id; override suspend fun home() = emptyList<MusicShelf>(); override suspend fun search(query: String) = MusicFound(listOf(moon(id))); override suspend fun page(item: MusicItem) = error(""); override suspend fun stream(t: Song) = MusicStream(id) }
        val yt = S("yt", 1); val sc = S("sc", 2); val home = S("home", 0); var order = emptyList<String>(); var all = listOf(sc, yt); val f = SongFinder({ order }) { all }; val t = moon("tidal")
        assertEquals("yt", f.stream(t).url); order = listOf("sc", "yt"); assertEquals("sc", f.stream(t).url); order = listOf("yt", "sc"); assertEquals("yt", f.stream(t).url)
        all = listOf(sc, yt, home); order = listOf("sc"); assertEquals("home", f.stream(t).url); order = listOf("sc", "home"); assertEquals("sc", f.stream(t).url)
    }
    /** Three hundred songs of ten sources are joined in no time. */
    @Test fun quick() {
        val j = SongJoiner("love", true); for (w in 0..1) joined("love", true, "a" to MusicFound((0..99).map { song("a", "$it", "Love $it", "B$it") })).now()
        val t = System.nanoTime(); for (s in 0..9) j.add("s$s", "S$s", s, false, MusicFound((0..29).map { song("s$s", "$it", "Love Song ${it * (s % 3 + 1)} (feat. Guest $it)", "Band ${it * (s % 3 + 1)}", artistId = "$it") }, artists = (0..9).map { MusicItem(MusicKind.Artist, "$it", "Band $it", "s$s") })); j.now()
        val ms = (System.nanoTime() - t) / 1_000_000; println("joined in $ms ms"); assertTrue(ms < 2_000, "$ms ms")
    }
}
