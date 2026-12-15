package com.streamlah

import kotlin.test.*

/** Sharper posters (Explore.coverFor): only for a title that is surely the same, and only of kinds TMDB and AniList know. */
class CoversTest {
    private data class Hit(val names: List<String?>, val year: Int?)
    private fun pick(name: String, year: Int?, vararg found: Hit) = surelyNamed(name, year, found.toList(), { it.names }) { it.year }

    @Test fun sameNameAndYear() {
        val old = Hit(listOf("Oldboy", "올드보이"), 2003); val remake = Hit(listOf("Oldboy"), 2013)
        assertEquals(old, pick("Oldboy", 2003, old, remake))
        assertEquals(remake, pick("Oldboy", 2014, old, remake))
        // Two of that name and no year to tell them apart: none, rather than the wrong one.
        assertNull(pick("Oldboy", null, old, remake))
        // Its own name in its own language, and what is only written another way.
        assertEquals(old, pick("올드보이", 2003, old, remake))
        assertEquals(Hit(listOf("Love & Death"), 2023), pick("Love and Death", null, Hit(listOf("Love & Death"), 2023)))
    }
    @Test fun onlyTheSameName() {
        // A name that only begins the same, or a remake's country after it, is another title.
        assertNull(pick("Moving", 2023, Hit(listOf("Moving Pictures"), 2023)))
        assertNull(pick("Start-Up (PH)", 2022, Hit(listOf("Start-Up"), 2020)))
        assertNull(pick("", null, Hit(listOf(""), null)))
        // A year far off: another title of that name.
        assertNull(pick("Dune", 1984, Hit(listOf("Dune"), 2021)))
        // One with no year of its own, alone of its name, is taken.
        assertEquals(Hit(listOf("Dune"), null), pick("Dune", 2021, Hit(listOf("Dune"), null)))
    }
    @Test fun kinds() {
        fun k(type: String?, source: String = "Kisskh/Kisskh Asia") = coverKind(Title("A", "u", source, type = type))
        assertEquals(CoverKind.Film, k("Movie")); assertEquals(CoverKind.Show, k("AsianDrama")); assertEquals(CoverKind.Anime, k("AnimeMovie"))
        assertEquals(CoverKind.Manga, k("Manga")); assertEquals(CoverKind.Novel, k("Novel")); assertEquals(CoverKind.Either, k(null))
        assertNull(k("NSFW")); assertNull(k("Torrent")); assertNull(k("Live")); assertNull(k("Movie", TMDB)); assertNull(k("Movie", DIRECT)); assertNull(k("Movie", LIVE))
        assertNull(coverKind(Title("A", "u", "s", type = "Movie"), own = true))
    }
}
