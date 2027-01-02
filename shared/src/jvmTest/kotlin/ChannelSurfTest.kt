package com.streamlah

import kotlin.test.*

/** Live TV's channel numbers, and going from one channel to the next (ChannelSurf.kt). */
class ChannelSurfTest {
    private fun ch(name: String, number: String? = null) = Channel(Title(name, "https://tv/$name", LIVE, null, null, "Live"), "", "f", "F", null, number)
    private val all = listOf(ch("A", "5"), ch("B"), ch("C", "103"), ch("D", "5"), ch("E", "1001"), ch("F"))
    private fun of(n: ChannelNumbers) = all.map { n.of[it.title.key] }

    @Test fun favouritesFirst() {
        val n = numbered(all, listOf(all[3], all[1]).map { it.title.key } + "gone", false)
        assertEquals(listOf<Int?>(1001, 2, 1003, 1, 1005, 1006), of(n))
        // One more favourite moves no other's number.
        val more = numbered(all, listOf(all[3], all[1], all[5]).map { it.title.key }, false)
        assertEquals(listOf<Int?>(1001, 2, 1003, 1, 1005, 3), of(more))
        assertEquals("D", n.at[1]!!.title.name); assertNull(n.at[3])
    }
    @Test fun fromTheList() {
        // The second 5 and those without one from 1001, past the one that is another's.
        assertEquals(listOf<Int?>(5, 1002, 103, 1003, 1001, 1004), of(numbered(all, listOf(all[1].title.key), true)))
    }
    @Test fun roundTheEnds() {
        assertEquals("B", beside(all, all[0].title.key, 1)!!.title.name); assertEquals("F", beside(all, all[0].title.key, -1)!!.title.name)
        assertEquals("A", beside(all, all[5].title.key, 1)!!.title.name); assertEquals("A", beside(all, "none", 1)!!.title.name); assertNull(beside(emptyList(), null, 1))
    }
    @Test fun numbersOfAPlaylist() {
        val l = parseM3u("#EXTM3U\n#EXTINF:-1 tvg-chno=\"12\",One\nhttps://tv/1.m3u8\n#EXTINF:-1,Two\nhttps://tv/2.m3u8\n#EXTINF:-1 channel-number=\"7\",Three\nhttps://tv/3.m3u8", "f", "F")
        assertEquals(listOf("12", null, "7"), l.map { it.number })
    }
    /** A favourite taken out by a slip and put back has its place again, whatever else went or came meanwhile; a new one goes to the end. */
    @Test fun backWhereItWas() {
        val was = listOf("a", "b", "c", "d")
        for (k in was) assertEquals(was, backIn(was - k, k, was))
        assertEquals(listOf("b", "d", "x"), backIn(listOf("d", "x"), "b", was)); assertEquals(listOf("b", "c", "d"), backIn(listOf("b", "d"), "c", was))
        assertEquals(was + "x", backIn(was, "x", was)); assertEquals(listOf("x"), backIn(emptyList(), "x", was))
    }
    /** A list of 30,000 numbered, and the one beside each of a hundred found: nowhere near a wait. */
    @Test fun thirtyThousand() {
        val many = List(30_000) { ch("Channel $it") }; val t = System.nanoTime()
        val n = numbered(many, many.takeLast(300).map { it.title.key }, false)
        val made = (System.nanoTime() - t) / 1_000_000; assertEquals(300, n.of[many.last().title.key]); assertEquals(1001, n.of[many[0].title.key])
        val u = System.nanoTime(); repeat(100) { beside(many, many[29_000 + it].title.key, 1) }
        val each = (System.nanoTime() - u) / 100_000 / 1000.0
        println("30,000 numbered in $made ms, one beside another in $each ms"); assertTrue(made < 3000 && each < 60)
    }
}
