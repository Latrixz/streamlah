package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** The stream that starts soonest takes over from one that is slow to open (Neko on Discord; the owner: always the fastest). */
class FastestTest {
    private fun s(name: String, q: Int = 1080, url: String = "https://${name.lowercase().filter { it.isLetterOrDigit() }}.cx/v.m3u8") = Stream(name, url, q, "M3U8", emptyMap(), false)
    private fun local(name: String, q: Int = 1080) = s(name, q, "http://127.0.0.1:52975/${name.hashCode()}")
    private val quick = Pace(300, 20_000_000, 5_000_000)
    private val any = RaceFor(0)

    @Test fun soonestOfThoseRead() {
        val l = listOf(s("A"), s("B"), s("C"), s("D"))
        val order = listOf(1, 2, 3)
        assertNull(soonest(l, l[0], emptyMap(), order, 2_000))
        assertEquals(2, soonest(l, l[0], mapOf(1 to Pace(1_500, 20_000_000, 5_000_000), 2 to quick), order, 2_500))
        // About as soon: the one ranked before it.
        assertEquals(1, soonest(l, l[0], mapOf(1 to Pace(400, 20_000_000, 5_000_000), 2 to quick), order, 2_500))
        // One that comes no faster than it plays would stop again and again; one slower than has been waited gains nothing.
        assertNull(soonest(l, l[0], mapOf(1 to Pace(100, 5_000_000, 5_000_000), 2 to Pace(2_400, 20_000_000, 5_000_000)), order, 2_500))
    }
    @Test fun smallOnlyLate() {
        val l = listOf(s("A"), s("B", 480), s("C", 0))
        assertNull(soonest(l, l[0], mapOf(1 to quick), listOf(1, 2), 2_500)); assertEquals(1, soonest(l, l[0], mapOf(1 to quick), listOf(1, 2), 4_000))
        assertEquals(2, soonest(l, l[0], mapOf(1 to quick, 2 to quick), listOf(1, 2), 2_500), "a size not said isn't small")
    }
    @Test fun nonePutBehindByThePerson() {
        val l = listOf(s("Main"), s("Other CAM"), s("Vidrock Hindi"), s("Vidrock English"), s("Big", 2160), s("Plain"))
        assertEquals(listOf(3, 5), racers(l, 0, emptySet(), RaceFor(1080)), "no cam, no language nobody asked for, none over the size set")
        assertEquals(listOf(5), racers(l, 0, setOf(3), RaceFor(1080)), "not one tried")
        assertEquals(listOf(2), racers(listOf(s("X Hindi"), s("Y English"), s("Z Hindi")), 0, emptySet(), RaceFor(0, sound = listOf("Hindi"))), "the language chosen for the sound")
        assertEquals(emptyList(), racers(listOf(s("RD+ A"), s("B")), 0, emptySet(), RaceFor(0, wanted = Wanted("RD+", ""))), "the person's own first")
    }
    /** A 4K remux takes longer to open than a 1080p: where it was asked for, or picked before, none smaller takes over (a user: it "skips back to some plain 1080p"). */
    @Test fun noneSmallerThanAskedFor() {
        val l = listOf(s("Remux HDR 60 GB", 2160), s("Plain", 1080), s("Unsaid", 0), s("Web 15 GB", 2160))
        assertEquals(listOf(3), racers(l, 0, emptySet(), RaceFor(2160, set = true)), "Start videos with 4K")
        assertEquals(emptyList(), racers(l, 0, emptySet(), RaceFor(1080)), "picked by hand before, larger than the app begins with")
        assertEquals(listOf(1, 2, 3), racers(l, 0, emptySet(), RaceFor(0)), "left to the app: the soonest")
        val hd = listOf(s("A"), s("B", 720), s("C", 0), s("D"))
        assertEquals(listOf(2, 3), racers(hd, 0, emptySet(), RaceFor(1080, set = true)))
        assertEquals(listOf(1, 2, 3), racers(hd, 0, emptySet(), RaceFor(1080)))
        fun by(size: FileSize) = racers(listOf(s("A 20 GB"), s("B 4 GB"), s("C 30 GB"), s("D")), 0, emptySet(), RaceFor(1080, wanted = Wanted("", "", size = size)))
        assertEquals(listOf(2), by(FileSize.Largest)); assertEquals(listOf(1), by(FileSize.Smallest)); assertEquals(listOf(1, 2, 3), by(FileSize.Auto))
    }
    /** An extension's own proxy gives all its servers one address: told apart by name, so one that fails takes none of the others with it. */
    @Test fun behindOneProxy() {
        val l = listOf(local("SweetFox • Cinezo"), local("SweetFox • Cinezo", 720), local("Vidrock • Lyra"), s("Else"))
        assertNotEquals(serverOf(l[0]), serverOf(l[2])); assertEquals(serverOf(l[0]), serverOf(l[1]))
        assertEquals(Attempt(2, false), nextAttempt(l, Attempt(0, false), Failure.Other, setOf(Attempt(0, false)), false))
        assertEquals(listOf(2, 3, 1), racers(l, 0, emptySet(), any), "another server's before its own")
        val bad = HostRecord(.1, true)
        assertEquals("Vidrock • Lyra", ranked(l.take(3), 0, host = { if (it == serverOf(l[0])) bad else null })[0].name)
    }

    private class Paces(real: Platform, val of: Map<String, Pair<Long, Pace?>>) : Platform by real {
        val read = java.util.Collections.synchronizedList(ArrayList<String>())
        override suspend fun pace(stream: Stream, most: Int, bytes: Long): Pace? { read += stream.name; val (wait, p) = of[stream.name] ?: return null; delay(wait); return p }
    }
    private fun raced(of: Map<String, Pair<Long, Pace?>>, list: () -> List<Stream>, shows: Long? = null, from: Long = RACE_SWITCH_MS): Triple<Int?, Long, List<String>> = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default); val p = Paces(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), of)
        val t = System.currentTimeMillis()
        val player = LiveSpeedTest.Paced(); val shown = object : Player by player { override val showing get() = shows != null && System.currentTimeMillis() - t >= shows }
        val to = withTimeout(12_000) { race(p, 0, emptySet(), any, from, list, shown) }
        scope.cancel(); Triple(to, System.currentTimeMillis() - t, p.read.toList())
    }
    @Test fun takesOver() {
        val l = listOf(s("Slow"), s("Dead"), s("Quick"))
        val (to, ms, read) = raced(mapOf("Dead" to (60_000L to null), "Quick" to (300L to quick)), { l })
        assertEquals(2, to); assertTrue(ms in 1_400..3_200, "$ms"); assertTrue("Slow" !in read)
    }
    @Test fun leftAloneWhereItShows() {
        val (to, ms, read) = raced(mapOf("Quick" to (10L to quick)), { listOf(s("Main"), s("Quick")) }, shows = 400)
        assertNull(to); assertTrue(ms < 1_500, "$ms"); assertEquals(emptyList(), read, "nothing read of the others")
        assertNull(raced(mapOf("Quick" to (10L to quick)), { listOf(s("Main"), s("Quick")) }, shows = 1_500).first)
    }
    /** Alone in the list at first: one found while it opens takes over. */
    @Test fun foundMeanwhile() {
        val t = System.currentTimeMillis()
        val (to, ms, _) = raced(mapOf("Late" to (200L to quick)), { if (System.currentTimeMillis() - t < 2_500) listOf(s("Main")) else listOf(s("Main"), s("Late")) })
        assertEquals(1, to); assertTrue(ms < 4_500, "$ms")
    }
    /** Many through an extension's own server, all slow, hold no place that one from a server of its own could be read in. */
    @Test fun ownServersDontHoldUpOthers() {
        val near = (1..9).map { local("Orion$it") }
        val (to, ms, read) = raced(near.associate { it.name to (60_000L to null) } + ("Quick" to (300L to quick)), { near + s("Quick") })
        assertEquals(9, to); assertTrue(ms < 3_200, "$ms"); assertEquals(3, read.count { it.startsWith("Orion") }, "several of them at once too: $read")
    }
    /** One through an extension's own server is given its time, whatever was set or its check says; not one refused, and others are passed as before. */
    @Test fun ownServersTime() {
        for (limit in listOf(0L, 1_000L, 2_000L)) for (own in listOf(null, Reach.Asking, Reach.Slow, Reach.Yes)) assertFalse(giveUp(14_900, false, own, true, limit, local = true), "$limit $own")
        assertTrue(giveUp(15_000, false, Reach.Yes, true, 1_000, local = true)); assertTrue(giveUp(15_000, false, Reach.Slow, false, 0, local = true)); assertTrue(giveUp(1_000, false, Reach.No, false, 1_000, local = true))
        assertTrue(giveUp(5_000, false, Reach.Yes, true, 1_000)); assertTrue(giveUp(8_000, false, Reach.Slow, false))
    }
}
