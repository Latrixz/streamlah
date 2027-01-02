package com.streamlah

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The planner's week: episodes' days from TMDB and AniList, and how a collection's Up next is ordered. */
class AiringTest {
    private fun o(s: String) = Json.parseToJsonElement(s).jsonObject
    private val t = Title("Queen of Tears", "https://k/1", "Kisskh", type = "TvSeries")
    private val t2 = Title("Frieren", "https://k/2", "Kisskh", type = "Anime")

    @Test fun dates() {
        assertEquals(epochDay(2026, 12, 15).toLong(), dateDay("2026-12-15"))
        assertNull(dateDay("2026-13-01")); assertNull(dateDay("")); assertNull(dateDay(null))
        // 1970-01-01 was a Thursday; 2026-12-14 a Monday.
        assertEquals(3, weekday(0)); assertEquals(0, weekday(epochDay(2026, 12, 14).toLong()))
    }

    /** TMDB says a day, no hour: only the season's episodes in the window, each its date. */
    @Test fun tmdbSeason() {
        val season = o("""{"season_number":1,"episodes":[{"episode_number":9,"air_date":"2026-12-07"},{"episode_number":10,"air_date":"2026-12-15"},{"episode_number":11,"air_date":"2026-12-16"},{"episode_number":12,"air_date":null},{"episode_number":13,"air_date":"2027-01-30"}]}""")
        val got = tmdbSeasonAiring(season, epochDay(2026, 12, 10).toLong(), epochDay(2026, 12, 20).toLong())
        assertEquals(listOf(10, 11), got.map { it.episode })
        assertEquals(epochDay(2026, 12, 15).toLong(), got[0].day); assertEquals(1, got[0].season); assertTrue(!got[0].timed)
        assertEquals(listOf(2, 1), tmdbAiringSeasons(o("""{"next_episode_to_air":{"season_number":2},"last_episode_to_air":{"season_number":1}}""")))
        assertEquals(listOf(1), tmdbAiringSeasons(o("""{"next_episode_to_air":null,"last_episode_to_air":{"season_number":1}}""")))
    }

    /** AniList says the moment. */
    @Test fun anilist() {
        val got = aniScheduleAiring(o("""{"Page":{"airingSchedules":[{"episode":7,"airingAt":1797300000},{"episode":8,"airingAt":1797904800},{"airingAt":1}]}}"""))
        assertEquals(listOf(7, 8), got.map { it.episode }); assertTrue(got.all { it.timed }); assertEquals(1797300000_000L, got[0].at)
    }

    /** The week: each day's episodes, two of a show the same day as one line, a dated one after those with an hour. */
    @Test fun week() {
        val d = epochDay(2026, 12, 15).toLong()
        val airing = mapOf(
            t.key to AiringOf(0, listOf(Aired(10, 1, d * DAY_MS), Aired(11, 1, d * DAY_MS), Aired(12, 1, (d + 3) * DAY_MS))),
            t2.key to AiringOf(0, listOf(Aired(7, null, d * DAY_MS + 3_600_000L - zoneOffsetMs(d * DAY_MS), timed = true))),
        )
        val w = week(listOf(t, t2, t), airing, d - 1, d + 5)
        assertEquals(7, w.size); assertEquals(d - 1, w.first().first)
        val today = w.single { it.first == d }.second
        assertEquals(listOf("Frieren", "Queen of Tears"), today.map { it.title.name })
        assertEquals(10, today[1].aired.episode); assertEquals(11, today[1].until)
        assertEquals(listOf(12), w.single { it.first == d + 3 }.second.map { it.aired.episode })
        assertTrue(w.single { it.first == d - 1 }.second.isEmpty())
        // Out from the start of its day; one with an hour from that moment.
        assertTrue(Aired(1, null, d * DAY_MS).out(d * DAY_MS - zoneOffsetMs(d * DAY_MS) + 60_000))
        assertTrue(!Aired(1, null, 5_000, timed = true).out(4_000))
    }

    @Test fun shows() {
        assertTrue(airs(t)); assertTrue(!airs(t.copy(type = "Movie"))); assertTrue(!airs(t.copy(type = MangaParts.KIND))); assertTrue(!airs(t.copy(type = "Live")))
    }

    /** Up next: the person's order, then the rest as they were saved (the newest last); a move keeps the whole order. */
    @Test fun upNext() {
        val t3 = t.copy(name = "Three", url = "https://k/3")
        // Saved newest first, as a collection keeps them.
        val c = OwnList("c", "K", listOf(t3, t2, t))
        assertEquals(listOf(t, t2, t3), c.planned)
        val m = c.moved(t3, -2)
        assertEquals(listOf(t3, t, t2), m.planned)
        assertEquals(m, m.moved(t3, -1))
        // One saved after the order was set goes to the end.
        val t4 = t.copy(name = "Four", url = "https://k/4")
        assertEquals(listOf(t3, t, t2, t4), m.copy(items = listOf(t4) + m.items).planned)
        assertEquals(listOf(t, t2, t3), c.moved(t, -1).planned)
    }

    /** A tracker's planner: what is being watched (the latest first), then what is planned; not manga, nor what Explore can't open. All's week: My list's and the trackers' shows, a show in both once. */
    @Test fun trackersPlan() {
        fun l(name: String, shelf: OnList, at: Long, manga: Boolean = false, source: String = ANILIST) = Listed(Title(name, "/$name", source, type = if (manga) MangaParts.KIND else "Anime"), shelf, manga, at = at)
        val all = listOf(l("Old", OnList.Watching, 1), l("Plan", OnList.Planning, 9), l("New", OnList.Watching, 5), l("Done", OnList.Completed, 7), l("Read", OnList.Watching, 8, manga = true),
            l("Lost", OnList.Watching, 6, source = TRACKED), l("Held", OnList.Paused, 3))
        assertEquals(listOf("New", "Old", "Plan"), trackerNext(all).map { it.title.name })
        val mine = listOf(Title("Frieren", "/f", "x/HiAnime", type = "Anime"), Title("new!", "/n", "x/Kisskh"))
        assertEquals(listOf("Frieren", "new!", "Old", "Plan", "Held"), withTracked(mine, listOf(all)).map { it.name })
    }

    /** Home's rows: out in the last week (the latest first, Keep watching's left out), due this week (the soonest first), out today; Keep watching's out today first, marked. */
    @Test fun homeRows() {
        val now = 20_000L * DAY_MS + 15 * 3_600_000L - zoneOffsetMs(20_000L * DAY_MS); val today = dayNow(now)
        fun at(day: Long, h: Int = 10) = day * DAY_MS + h * 3_600_000L - zoneOffsetMs(day * DAY_MS)
        val a = Title("A", "/a", "x/K"); val b = Title("B", "/b", "x/K"); val c = Title("C", "/c", "x/K"); val d = Title("D", "/d", "x/K")
        val mine = listOf(Theirs(a, "My list"), Theirs(b, "Korean dramas"), Theirs(c, "AniList"), Theirs(d, "My list"))
        val airing = mapOf(
            a.key to AiringOf(now, listOf(Aired(9, 1, at(today - 2)), Aired(10, 1, at(today)))),
            b.key to AiringOf(now, listOf(Aired(4, 2, at(today - 9)), Aired(5, 2, at(today + 2)))),
            c.key to AiringOf(now, listOf(Aired(7, null, at(today, 20), timed = true))),
            d.key to AiringOf(now, listOf(Aired(1, 1, at(today - 1)))),
        )
        assertEquals(listOf("A" to 10, "D" to 1), justOut(mine, airing, now).map { it.title.name to it.aired.episode })
        assertEquals(listOf("D"), justOut(mine, airing, now, setOf(a.key)).map { it.title.name })
        assertEquals(listOf("C" to 7, "B" to 5), comingUp(mine, airing, now).map { it.title.name to it.aired.episode })
        assertEquals(listOf("A"), outToday(mine, airing, now).map { it.title.name })
        assertEquals("S2 E5", comingUp(mine, airing, now)[1].which); assertEquals("Korean dramas", comingUp(mine, airing, now)[1].from)
        // Keep watching: A on its tenth, out today, goes first with its mark; D isn't out today.
        val kept = listOf(Progress(d, "", null, 0, 0, 2) to 0, Progress(a, "", null, 0, 0, 1, 1, 10) to 0)
        val (order, tags) = freshFirst(kept, airing, now)
        assertEquals(listOf("A", "D"), order.map { it.first.title.name }); assertEquals(mapOf(a.key to tr("New · {1}", "E10")), tags)
    }
    /** Home's new parts go after the ones they follow, for one who put Home in order before they were there: not at the end, under the source's rows. */
    @Test fun newHomePartsComeInPlace() {
        val old = Prefs(homeRows = listOf(HomePart.Watching, HomePart.Friends, HomePart.Live, HomePart.Categories, HomePart.Rows))
        assertEquals(listOf(HomePart.Banner, HomePart.Watching, HomePart.JustOut, HomePart.Coming, HomePart.ForYou, HomePart.Because, HomePart.Friends, HomePart.Live, HomePart.Categories, HomePart.Rows), old.homeOrder())
        assertEquals(HomePart.entries, Prefs().homeOrder())
    }

    /** A show without dates, by its source's own list: nothing the first time, then each episode further, once. */
    @Test fun bySourceWithoutDates() {
        fun eps(vararg n: Pair<Int, Int>) = n.map { Episode(null, it.first, it.second, "e${it.first}-${it.second}", null, null, null) }
        val now = 100 * DAY_MS
        val first = listedAiring(null, eps(1 to 1, 1 to 2), now); assertTrue(first.eps.isEmpty()); assertEquals(1 to 2, first.season to first.number)
        assertTrue(listedAiring(first, eps(1 to 1, 1 to 2), now + DAY_MS).eps.isEmpty())
        val third = listedAiring(first, eps(1 to 3, 1 to 2, 1 to 1), now + 2 * DAY_MS); assertEquals(listOf(3 to now + 2 * DAY_MS), third.eps.map { it.episode to it.at })
        // Still known the next day, not found again; fewer for a day (a site's slip) and back is nothing new; a new season is.
        val slip = listedAiring(listedAiring(third, eps(1 to 3), now + 3 * DAY_MS), eps(1 to 1), now + 4 * DAY_MS)
        assertEquals(third.eps, slip.eps); assertEquals(third.eps, listedAiring(slip, eps(1 to 3), now + 5 * DAY_MS).eps)
        assertEquals(listOf(1 to 3, 2 to 1), listedAiring(slip, eps(1 to 3, 2 to 1), now + 5 * DAY_MS).eps.map { it.season to it.episode })
        // The last one, its date known before, isn't told twice; one still to come by an old date isn't out.
        val dated = AiringOf(now, listOf(Aired(12, null, now - 1, true), Aired(13, null, now + 9 * DAY_MS, true)), 1, 11)
        assertEquals(listOf(12), listedAiring(dated, eps(1 to 12), now).eps.map { it.episode })
    }
}
