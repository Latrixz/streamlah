package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What counts as saved already, for a poster's ribbon: this title, or the same from another source, a manga apart from its anime. */
class SavedMarksTest {
    private val dune = Title("Dune: Part Three", "/d", "x/Kisskh", type = "Movie", year = 2026)
    private val marks = SavedMarks(setOf(dune.key), mapOf(SavedMarks.named(plainTitle(dune.name), false) to listOf(2026), SavedMarks.named("onepiece", true) to listOf(null)))

    @Test fun thisOneAndTheSameFromElsewhere() {
        assertTrue(marks.has(dune))
        assertTrue(marks.has(Title("DUNE – Part Three", "movie/1", TMDB, type = "Movie", year = 2027)), "a year apart, written otherwise")
        assertTrue(marks.has(Title("Dune: Part Three", "/x", "y/Other")), "no year known")
        assertFalse(marks.has(Title("Dune: Part Three", "/x", "y/Other", year = 2030)), "another one of that name")
        assertFalse(marks.has(Title("Dune", "/x", "y/Other", year = 2026)))
    }

    @Test fun mangaApartFromWhatPlays() {
        assertTrue(marks.has(Title("One Piece", "/m", "m/MangaDex", type = MangaParts.KIND)))
        assertFalse(marks.has(Title("One Piece", "/a", "x/Anime", type = "Anime", year = 1999)))
    }

    @Test fun plainNamesAsSameNameHadThem() {
        assertEquals("dune", plainTitle("The Dune")); assertEquals("theater", plainTitle("Theater")); assertEquals("fastandfurious", plainTitle("Fast & Furious"))
        assertTrue(sameName("The Office", "office")); assertFalse(sameName("", ""))
    }
}
