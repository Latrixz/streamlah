package com.streamlah

import kotlin.test.*

class RecoveryTest {
    private fun s(q: Int) = Stream("s", "u$q", q, "M3U8", emptyMap(), false)
    private fun e(n: Int, name: String?) = Episode(name, null, n, "d$n", null, null, null)

    private fun run(streams: List<Stream>, weak: Boolean, why: (Attempt) -> Failure): List<Attempt> {
        val out = mutableListOf(Attempt(0, false)); val tried = mutableSetOf<Attempt>()
        while (out.size < 50) { val a = out.last(); tried += a; out += nextAttempt(streams, a, why(a), tried, weak) ?: break }
        assertTrue(out.size < 50, "never ends"); assertEquals(out.size, out.toSet().size, "repeats"); return out
    }

    @Test fun onlyStreamGoesToSoftware() = assertEquals(listOf(Attempt(0, false), Attempt(0, true)), run(listOf(s(1080)), true) { Failure.Decode })
    @Test fun weakTriesLowerOnTheChipFirst() = assertEquals(listOf(Attempt(0, false), Attempt(1, false), Attempt(1, true)), run(listOf(s(1080), s(720)), true) { Failure.Decode }.take(3))
    @Test fun strongKeepsItsQuality() = assertEquals(Attempt(0, true), run(listOf(s(1080), s(720)), false) { Failure.Decode }[1])
    @Test fun softwareTakesAtMost1080Where() = assertEquals(listOf(Attempt(0, false), Attempt(1, true)), run(listOf(s(2160), s(1080), s(720)), false) { Failure.Decode }.take(2))
    @Test fun everyWayIsTriedOnce() = assertEquals(6, run(listOf(s(1080), s(1080), s(0)), true) { Failure.Decode }.size)
    @Test fun deadServersAreSkippedInOrder() = assertEquals(listOf(0, 1, 2), run(listOf(s(1080), s(720), s(480)), true) { Failure.Other }.map { it.stream })
    /** A server that failed: its other streams wait until every other server's have been tried. */
    @Test fun deadServersOthersWait() {
        fun at(host: String, n: Int) = Stream("s", "https://$host/v$n.m3u8", 0, "M3U8", emptyMap(), false)
        val list = listOf(at("a.cx", 1), at("a.cx", 2), at("b.dev", 1), at("a.cx", 3), at("b.dev", 2), at("c.top", 1))
        assertEquals(listOf(0, 2, 5, 1, 3, 4), run(list, false) { Failure.Other }.map { it.stream })
        // One that plays: the first of another server is the one after the first failure.
        assertEquals(Attempt(2, false), nextAttempt(list, Attempt(0, false), Failure.Other, setOf(Attempt(0, false)), false))
    }
    /** The one opening, seen as in a person's report: its server answers nothing while the next ones' do. */
    @Test fun givingUp() {
        // Nothing come of it, another known to answer: 10 s, not 90.
        assertFalse(giveUp(9_000, false, Reach.Asking, true)); assertTrue(giveUp(10_000, false, Reach.Asking, true)); assertTrue(giveUp(10_000, false, Reach.Yes, true))
        // Its own server doesn't answer, is gone, or gives a page: 8 s, whatever the others do.
        assertTrue(giveUp(8_000, false, Reach.No, false)); assertTrue(giveUp(8_000, false, Reach.Gone, false)); assertTrue(giveUp(8_000, false, Reach.Page, false)); assertFalse(giveUp(7_000, false, Reach.No, true))
        // Bytes have come (a slow proxy's playlists), or none of the others is known to answer: 90 s, as before.
        assertFalse(giveUp(60_000, true, Reach.No, true)); assertFalse(giveUp(60_000, false, Reach.Asking, false)); assertTrue(giveUp(90_000, true, Reach.Yes, true))
        // A time the person set: one not yet known about gives way by then; bytes that came still wait.
        assertFalse(giveUp(2_900, false, Reach.Asking, true, 3_000)); assertTrue(giveUp(3_000, false, Reach.Asking, true, 3_000)); assertTrue(giveUp(3_000, false, null, true, 3_000))
        // While no other is known to answer either, the next is no likelier: until its server is found slow (a resolver's links at 1 s).
        assertFalse(giveUp(1_000, false, Reach.Asking, false, 1_000)); assertFalse(giveUp(6_900, false, null, false, 1_000)); assertTrue(giveUp(REACH_SLOW_MS, false, Reach.Asking, false, 1_000))
        assertFalse(giveUp(8_000, false, Reach.Asking, false, 9_000)); assertTrue(giveUp(9_000, false, Reach.Asking, false, 9_000))
        assertFalse(giveUp(60_000, true, Reach.No, true, 1_000))
        // Its server answers: at least 5 s to start, though 1 s was set (as a person found, those played a moment later); longer where set.
        assertFalse(giveUp(1_000, false, Reach.Yes, true, 1_000)); assertFalse(giveUp(4_900, false, Reach.Yes, true, 1_000)); assertTrue(giveUp(5_000, false, Reach.Yes, true, 1_000))
        assertFalse(giveUp(10_000, false, Reach.Yes, false, 15_000)); assertTrue(giveUp(15_000, false, Reach.Yes, false, 15_000))
        // Its server down, gone or a page: passed at once, not after the 10 s set.
        assertFalse(giveUp(900, false, Reach.No, false, 10_000)); assertTrue(giveUp(1_000, false, Reach.No, false, 10_000)); assertTrue(giveUp(1_000, false, Reach.Gone, false, 5_000)); assertTrue(giveUp(1_000, false, Reach.Page, false, 10_000))
    }
    /**
     * A resolver's links, as a person on Discord found (pengu.uk's: 7 to 12 s before they answer, then playing when tapped): one with
     * nothing yet is Slow, and gives way as soon as one that didn't answer did, so a faster stream is reached no later than before.
     */
    @Test fun slowGivesWayAsBefore() {
        assertFalse(giveUp(7_000, false, Reach.Slow, false)); assertTrue(giveUp(8_000, false, Reach.Slow, false))
        assertEquals(giveUp(8_000, false, Reach.No, true), giveUp(8_000, false, Reach.Slow, true))
        assertTrue(giveUp(1_000, false, Reach.Slow, false, 10_000))
        // Bytes come: it is playing, as for any other.
        assertFalse(giveUp(60_000, true, Reach.Slow, true))
        // It waits on as long as the old check did before it calls it Slow.
        assertEquals(7_000L, REACH_SLOW_MS); assertTrue(REACH_MS > 12_000)
    }
    /** One passed over as slow whose server answered after all: tried next, once, before the rest; not one still slow, nor gone. */
    @Test fun slowThatAnsweredComesBack() {
        assertEquals(0, comeBack(setOf(0), emptySet(), mapOf(0 to Reach.Yes), now = 1))
        assertNull(comeBack(setOf(0), emptySet(), mapOf(0 to Reach.Slow), now = 1))
        assertNull(comeBack(setOf(0), emptySet(), mapOf(0 to Reach.No), now = 1))
        assertNull(comeBack(setOf(0), setOf(0), mapOf(0 to Reach.Yes), now = 1))
        assertNull(comeBack(setOf(1), emptySet(), mapOf(1 to Reach.Yes), now = 1))
        assertNull(comeBack(emptySet(), emptySet(), mapOf(0 to Reach.Yes), now = 1))
        // Given half a minute, or 90 s once bytes have come.
        assertFalse(giveUpAgain(29_000, false)); assertTrue(giveUpAgain(COMEBACK_MS, false)); assertFalse(giveUpAgain(60_000, true)); assertTrue(giveUpAgain(90_000, true))
    }
    @Test fun emptyEnds() = assertNull(nextAttempt(listOf(s(0)), Attempt(0, true), Failure.Other, setOf(Attempt(0, true)), true))

    @Test fun pages() {
        assertEquals(12, pagesOf((1..1150).toList(), 100).size)
        assertEquals(1, pagesOf((1..120).toList(), 100).size)
        assertEquals((1..1150).toList(), pagesOf((1..1150).toList(), 100).flatten())
        assertEquals(listOf(emptyList<Int>()), pagesOf(emptyList<Int>(), 100))
    }
    @Test fun ownTitles() {
        for (n in listOf("Episode 5", "episode 05", "Ep. 5", "E5", "S1E5", "S1 E05", "Season 1 Episode 5", "第5集", "第 5 集", "5", "#5", "Episode 5 -", " ", null)) assertNull(ownTitle(n, 5), "$n")
        for (n in listOf("Episode 5: Home", "5. Home", "E5 - Home", "S01E05 · Home", "第5集 Home", "Episode 5 Home")) assertEquals("Home", ownTitle(n, 5), n)
        // Not its number, or not a number at all: left alone.
        for (n in listOf("Episode 6", "100 Days", "5 Seconds", "Epilogue", "Everyone", "7. Home")) assertEquals(n, ownTitle(n, 5))
        assertEquals("Special", ownTitle("Special", null))
        assertEquals("S1 E5", Episode("Episode 5", 1, 5, "d", null, null, null).full())
        assertEquals("E5  ·  Home", Episode("5. Home", null, 5, "d", null, null, null).full())
    }
    @Test fun numbers() {
        assertTrue(numbersOnly((1..100).map { e(it, "Episode $it") }))
        assertTrue(numbersOnly((1..100).map { e(it, "第${it}集") }))
        assertFalse(numbersOnly((1..100).map { e(it, "I'm Luffy! $it") }))
        assertFalse(numbersOnly((1..12).map { e(it, null) }))
    }

    /** A link that lasts five minutes is asked for again each time; one that stops soon after it opens, or goes on stopping, isn't. */
    @Test fun renewals() {
        val r = Renewals(); assertFalse(r.any)
        assertFalse(r.may(10_000, 0)); assertFalse(r.any)
        for (i in 1..12) assertTrue(r.may(i * 300_000L, (i - 1) * 300_000L), "at ${i * 5} minutes")
        val q = Renewals()
        assertEquals(listOf(true, true, true, false), (1..4).map { q.may(it * 25_000L, (it - 1) * 25_000L) })
    }
    /** Each keeps its place with its fresh link; one the source no longer has stays; the new come after. */
    @Test fun renewedInPlace() {
        fun st(name: String, url: String, q: Int) = Stream(name, url, q, "M3U8", emptyMap(), false)
        val had = listOf(st("A", "a1", 1080), st("A", "a2", 720), st("B", "b1", 1080), st("C", "c1", 1080))
        val (links, new) = renewed(had, listOf(st("D", "d9", 1080), st("A", "a8", 720), st("A", "a9", 1080), st("C", "c1", 1080)))
        assertEquals(listOf("a9", "a8", "b1", "c1"), links.map { it.url }); assertEquals(listOf("d9"), new.map { it.url })
        val (kept, none) = renewed(had, listOf(st("A", "a9", 1080)), keep = 0)
        assertEquals(had, kept); assertTrue(none.isEmpty())
    }
}
