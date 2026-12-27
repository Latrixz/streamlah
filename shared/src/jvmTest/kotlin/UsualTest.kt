package com.streamlah

import kotlin.test.*

/** The server a source plays from most goes first for a title that hasn't played yet (asked for on Discord). */
class UsualTest {
    private fun s(name: String, q: Int = 1080, torrent: Boolean = false) = Stream(name, "https://${name.hashCode()}.cx/v", q, if (torrent) TORRENT else "M3U8", emptyMap(), false)
    private val any = RaceFor(0)
    @Test fun namesRead() {
        assertEquals(listOf("moviebox", "server 2"), serverParts("MovieBox • Server 2 [1080p]"))
        assertEquals(listOf("cinejoy"), serverParts("Cinejoy 720p")); assertEquals(listOf("vidbolt", "orion"), serverParts("VidBolt • Orion · 4K"))
        assertEquals(listOf("cno"), serverParts("Cno - S01E05 - 1080p")); assertEquals(emptyList(), serverParts("1080p"))
    }
    @Test fun mostPlayedFirst() {
        val l = listOf(s("VidBolt • Orion"), s("Cinejoy"), s("MovieBox • Server 1"), s("MovieBox • Server 2"))
        assertEquals(2, usualIn(l, listOf("Cinejoy 1080p", "MovieBox • Server 1", "MovieBox • Server 1 720p"), any))
        assertEquals(3, usualIn(l, listOf("MovieBox • Server 2", "Cinejoy", "MovieBox • Server 2"), any), "its own server of several")
        assertEquals(2, usualIn(l, listOf("MovieBox • A", "MovieBox • B"), any), "another of its servers")
        assertEquals(1, usualIn(l, listOf("Cinejoy", "MovieBox • Server 1", "Cinejoy", "MovieBox • Server 1"), any), "of as many, the one of late")
        assertEquals(-1, usualIn(l, listOf("VidBolt • Orion", "VidBolt • Orion"), any), "first already")
        assertEquals(-1, usualIn(l, listOf("Cinejoy"), any), "once is chance"); assertEquals(-1, usualIn(l, listOf("Gone", "Gone"), any)); assertEquals(-1, usualIn(emptyList(), listOf("Cinejoy", "Cinejoy"), any))
    }
    @Test fun neverBeforeWhatWasAskedFor() {
        val often = listOf("Cinejoy", "Cinejoy", "Cinejoy")
        assertEquals(-1, usualIn(listOf(s("VidBolt"), s("Cinejoy", 480)), often, any), "a smaller picture")
        assertEquals(-1, usualIn(listOf(s("VidBolt"), s("Cinejoy", 2160)), often, RaceFor(1080)), "over the size set")
        assertEquals(-1, usualIn(listOf(s("VidBolt"), s("Cinejoy Hindi")), listOf("Cinejoy Hindi", "Cinejoy Hindi"), any), "a language nobody asked for")
        assertEquals(-1, usualIn(listOf(s("VidBolt"), s("Cinejoy")), often, RaceFor(0, wanted = Wanted("VidBolt", ""))), "the person's own words")
        val bad = RaceFor(0, host = { if (it == serverOf(s("Cinejoy"))) HostRecord(.1, true) else null })
        assertEquals(-1, usualIn(listOf(s("VidBolt"), s("Cinejoy")), often, bad), "one that has failed every time")
        assertEquals(-1, usualIn(listOf(s("Ready", torrent = true), s("Cinejoy")), often, any), "a torrent the person's order put first")
        assertEquals(-1, usualIn(listOf(s("SweetFox • Cinezo"), s("SweetFox • Lyra")), listOf("SweetFox • A", "SweetFox • B"), any), "the source's own name tells nothing")
    }
}
