package com.streamlah

import kotlin.test.*

/** Frames: the calendar, the seasons, what each frame needs, what the history tells, and two devices' counts put together. */
class FramesTest {
    @Test fun calendar() {
        assertEquals(0, epochDay(1970, 1, 1))
        assertEquals(20_798, epochDay(2026, 12, 11))
        for (d in listOf(-1000, 0, 59, 60, 11_016, 20_798, 30_000)) { val (y, m, dd) = civil(d); assertEquals(d, epochDay(y, m, dd)) }
        assertEquals(Triple(2024, 2, 29), civil(epochDay(2024, 2, 29)))
    }

    /** A season's tally word counts only where it could have been got: its season on between frames' coming and the server's day. */
    @Test fun seasonsHeld() {
        val today = epochDay(2026, 12, 19)
        assertFalse(seasonHeld("christmas-2026", today), "not on yet"); assertTrue(seasonHeld("christmas-2026", epochDay(2026, 12, 20)))
        assertFalse(seasonHeld("abyss-2026", today), "before frames came"); assertFalse(seasonHeld("lunar-2027", today), "next year's")
        assertFalse(seasonHeld("christmas-2025", epochDay(2030, 1, 1))); assertTrue(seasonHeld("lunar-2027", epochDay(2027, 3, 1)))
        assertFalse(seasonHeld("nosuch-2026", today)); assertFalse(seasonHeld("christmas-x", today))
        val t = FrameTally(seasons = setOf("christmas-2026", "abyss-2026", "sakura-2027"))
        assertEquals(emptySet(), factsOf(listOf(t), 0, 0, today = today).seasons)
        assertEquals(setOf("christmas-2026"), factsOf(listOf(t), 0, 0, today = epochDay(2026, 12, 24)).seasons)
    }

    @Test fun seasons() {
        fun on(y: Int, m: Int, d: Int) = seasonsOn(epochDay(y, m, d)).toSet()
        assertEquals(setOf(Season.Christmas), on(2026, 12, 20)); assertEquals(setOf(Season.Christmas), on(2026, 12, 26)); assertTrue(on(2026, 12, 27).isEmpty())
        assertEquals(setOf(Season.Lunar), on(2027, 2, 6)); assertEquals(setOf(Season.Lunar), on(2027, 2, 20)); assertTrue(Season.Lunar !in on(2027, 2, 21))
        assertEquals(setOf(Season.Songkran, Season.Sakura), on(2027, 4, 14))
        assertTrue(Season.Halloween in on(2027, 10, 31)); assertTrue(Season.Deepavali in on(2027, 10, 28))
        // Hari Raya comes twice in 2033.
        assertTrue(Season.Raya in on(2033, 1, 3)); assertTrue(Season.Raya in on(2033, 12, 23))
        // Next: from a day before it, its first day; while on, today's.
        assertEquals(epochDay(2026, 12, 20), Season.Christmas.nextFrom(epochDay(2026, 12, 11))!!.first)
        assertTrue(epochDay(2026, 12, 22) in Season.Christmas.nextFrom(epochDay(2026, 12, 22))!!)
        assertEquals(epochDay(2027, 2, 6), Season.Lunar.nextFrom(epochDay(2026, 12, 11))!!.first)
        // Every season is known for the next ten years.
        for (s in Season.entries) for (y in 2027..2036) assertTrue(s.days(y).isNotEmpty(), "$s $y")
    }

    @Test fun kinds() {
        assertEquals(32, frameKinds.size); assertEquals(30, earnableKinds.size); assertEquals(listOf("founder", "moderator"), frameKinds.filter { it.team }.map { it.id }); assertEquals(frameKinds.size, frameKinds.map { it.id }.toSet().size)
        assertEquals(listOf("bronze", "silver", "gold", "platinum", "diamond", "mythic", "legend"), ranks.map { it.id })
        assertEquals(4, frameKinds.count { it.picture })
        // Ids as the party server takes them.
        assertTrue(frameKinds.all { Regex("[a-z]{1,16}").matches(it.id) })
        assertEquals("5,000", groupedNumber(5000)); assertEquals("200", groupedNumber(200)); assertEquals("1,000,000", groupedNumber(1_000_000))
    }

    @Test fun earning() {
        val none = FrameFacts()
        assertTrue(earnedBy(none).isEmpty())
        val f = FrameFacts(hours = 214, days = 62, hosted = 3, finished = 10, friends = 3, tips = 1, seasons = setOf("christmas-2026", "christmas-2027"))
        val got = earnedBy(f).toSet()
        assertEquals(setOf("bronze", "silver", "gold", "binger", "friendly", "supporter", "christmas", "robot", "cat", "slime"), got)
        assertFalse("frostbound" in got); assertTrue("frostbound" in earnedBy(f.copy(seasons = f.seasons + "christmas-2028")))
        assertTrue("seraph" in earnedBy(f.copy(tips = 3))); assertTrue("dayone" in earnedBy(f.copy(dayOne = true)))
        assertEquals(2026, f.firstYear(Season.Christmas))
        // A team frame only as the server's list gives it.
        assertEquals(listOf("founder"), earnedBy(FrameFacts(team = "founder"))); assertEquals(listOf("moderator"), earnedBy(FrameFacts(team = "moderator"))); assertTrue(earnedBy(FrameFacts(team = "admin")).isEmpty())
        // Given by hand: any frame but a team one.
        assertEquals(listOf("sakura"), earnedBy(FrameFacts(given = setOf("sakura", "founder", "nosuch"))))
    }

    @Test fun twoDevices() {
        // Days, sources and parties: put together, none twice; time from before the larger; tips the larger.
        val a = FrameTally(days = setOf(1, 2), sources = setOf("x"), hosted = setOf("P1"), baseMs = 3_600_000L * 5, tips = 1)
        val b = FrameTally(days = setOf(2, 3), sources = setOf("x", "y"), hosted = setOf("P2"), baseMs = 3_600_000L * 3, tips = 2)
        val f = factsOf(listOf(a, b), 3_600_000L * 10, 0)
        assertEquals(3, f.days); assertEquals(2, f.sources); assertEquals(2, f.hosted); assertEquals(15, f.hours); assertEquals(2, f.tips)
        // In sync: an entry each, put together with what is here, and one taken away goes.
        val here = mapOf("main|A" to a)
        val came = talliesWith(here, tallyEntries(mapOf("main|A" to b, "main|B" to b)))
        assertEquals(setOf(1, 2, 3), came["main|A"]!!.days); assertEquals(b, came["main|B"])
        assertNull(talliesWith(came, mapOf(tallyKey("main|B") to ""))["main|B"])
    }

    @Test fun looks() {
        val a = FrameLook(frame = "gold", earned = mapOf("gold" to 5, "bronze" to 1), seen = setOf("gold"), at = 10)
        val b = FrameLook(frame = "", earned = mapOf("gold" to 3, "host" to 7), seen = setOf("host"), at = 20, opened = 9)
        val m = a.with(b)
        assertEquals("", m.frame); assertEquals(mapOf("gold" to 3L, "bronze" to 1L, "host" to 7L), m.earned); assertEquals(setOf("gold", "host"), m.seen); assertEquals(9, m.opened)
        assertEquals(m, b.with(a))
        // Only a frame got is shown.
        assertNull(FrameLook(frame = "legend").shownFrame); assertEquals("gold", a.shownFrame)
        assertTrue(a.isNew("gold")); assertFalse(m.isNew("bronze"))
        val came = looksWith(mapOf("main" to a), lookEntries(mapOf("main" to b)))
        assertEquals(m, came["main"])
    }

    @Test fun history() {
        val t = Title("A show", "u", "Src/Src", type = "TvSeries"); val film = Title("A film", "f", "Other/Other", type = "Movie")
        val at = epochDay(2026, 12, 1) * 86_400_000L + 12 * 3_600_000L
        val h = listOf(Progress(t, "d", positionMs = 1, durationMs = 45 * 60_000L, at = at, caughtUp = true), Progress(film, "d", positionMs = 1, durationMs = 0, at = at + 86_400_000L))
        val marks = mapOf(t.key to mapOf("1" to 1f, "2" to 1f, "3" to .5f), film.key to mapOf("x" to 1f))
        val got = tallyFromHistory(h, marks, 0)
        assertEquals(2, got.days.size); assertEquals(setOf("Src/Src", "Other/Other"), got.sources); assertEquals(1, got.finished.size)
        // Two and a half episodes of 45 minutes, and a film of about 100.
        assertEquals(((2.5 * 45 + 100) * 60_000).toLong(), got.baseMs)
        assertTrue(got.read); assertTrue(got.dayOne)
        // What was already counted isn't counted again.
        assertEquals(got.baseMs - 60 * 60_000L, tallyFromHistory(h, marks, 60 * 60_000L).baseMs)
        // Nothing before: no Day one.
        assertFalse(tallyFromHistory(emptyList(), emptyMap(), 0).dayOne)
    }
}
