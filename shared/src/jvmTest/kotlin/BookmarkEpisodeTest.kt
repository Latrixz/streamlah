package com.streamlah

import kotlin.test.*

/** A video's bookmark says which episode it is (issue 44: one from an episode with no number said only its time and day). */
class BookmarkEpisodeTest {
    private val show = Title("Yunchu's Vengeance (2026)", "s", "P/S", type = "TvSeries")
    private val film = Title("Delivered (2025)", "f", "P/S", type = "Movie")

    @Test fun numbersFirst() = assertEquals("S1 E5  ·  24:18", bookmarkWhere(Bookmark(show, "e5", "The Lighthouse", 1, 5, ms = 1_458_000)))

    @Test fun nameWhereNoNumber() {
        assertEquals("Episode 12 (English sub)  ·  24:18", bookmarkWhere(Bookmark(show, "e12", "Episode 12 (English sub)", null, null, ms = 1_458_000)))
        // A film's one "episode" named as the film: its moment alone.
        assertEquals("1:02:03", bookmarkWhere(Bookmark(film, "m", "Delivered (2025)", null, null, ms = 3_723_000)))
    }

    @Test fun placeWhereNeither() {
        val all = (1..16).map { Episode(null, null, null, "d$it", null, null, null) }
        val b = numberedAmong(Bookmark(show, "d7", null, null, null, ms = 1_458_000), all)
        assertEquals(7, b.number); assertEquals("E7  ·  24:18", bookmarkWhere(b))
        // A film (one), one not among them, and one already numbered or named: as they were.
        assertNull(numberedAmong(Bookmark(film, "m", null, null, null), listOf(Episode(null, null, null, "m", null, null, null))).number)
        assertNull(numberedAmong(Bookmark(show, "gone", null, null, null), all).number)
        assertEquals(3, numberedAmong(Bookmark(show, "d7", null, 1, 3), all).number)
        assertNull(numberedAmong(Bookmark(show, "d7", "Finale", null, null), all).number)
    }
}
