package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What counts as saved already, for a poster's ribbon: this title, or the same from another source, each kind apart. */
class SavedMarksTest {
    private val dune = Title("Dune: Part Three", "/d", "x/Kisskh", type = "Movie", year = 2026)
    private val primal = Title("Primal", "tv/1", TMDB, type = "TvSeries", year = 2019)
    private val marks = SavedMarks(setOf(dune.key), mapOf(
        SavedMarks.named(plainTitle(dune.name), SavedMarks.kind(dune)) to listOf(2026),
        SavedMarks.named(plainTitle(primal.name), SavedMarks.kind(primal)) to listOf(2019),
        SavedMarks.named("onepiece", "r") to listOf(null),
    ))

    @Test fun thisOneAndTheSameFromElsewhere() {
        assertTrue(marks.has(dune))
        assertTrue(marks.has(Title("DUNE – Part Three", "movie/1", TMDB, type = "Movie", year = 2027)), "a year apart, written otherwise")
        assertTrue(marks.has(Title("Dune: Part Three", "/x", "y/Other")), "no year or kind known")
        assertFalse(marks.has(Title("Dune: Part Three", "/x", "y/Other", year = 2030)), "another one of that name")
        assertFalse(marks.has(Title("Dune", "/x", "y/Other", year = 2026)))
    }

    /** As reported on Discord: Primal the series of 2019 saved, and the film of 2019 (and of any year a source doesn't say) wore its ribbon. */
    @Test fun filmsApartFromSeries() {
        assertTrue(marks.has(primal))
        assertTrue(marks.has(Title("Primal", "/p", "x/CineStream", type = "Anime")), "the series from a source with no year")
        assertTrue(marks.has(Title("Primal", "/q", "y/Other")), "no kind said: it may be the saved one")
        assertFalse(marks.has(Title("Primal", "movie/2", TMDB, type = "Movie", year = 2019)), "the film of the same name and year")
        assertFalse(marks.has(Title("Primal", "/f", "x/CineStream", type = "Movie")), "a film with no year")
        assertFalse(marks.has(Title("Primal", "/l", "x/Live", type = "Live")), "a channel of that name")
    }

    @Test fun mangaApartFromWhatPlays() {
        assertTrue(marks.has(Title("One Piece", "/m", "m/MangaDex", type = MangaParts.KIND)))
        assertFalse(marks.has(Title("One Piece", "/a", "x/Anime", type = "Anime", year = 1999)))
        assertFalse(marks.has(Title("One Piece", "/u", "y/Other")), "not even one whose kind isn't said")
    }

    /**
     * As reported on Discord (Dusht): Wu Dong Qian Kun the manhua saved from MangaRead.org, and the novel's page from Wuxia World
     * said In Library, saved from MangaRead.org. A tracker's manga list, which holds novels too, marks both.
     */
    @Test fun novelsApartFromManga() {
        val wu = Title("Wu Dong Qian Kun", "/w", "m/MangaRead.org", type = MangaParts.KIND)
        val saved = SavedMarks(emptySet(), mapOf(SavedMarks.named(plainTitle(wu.name), SavedMarks.kind(wu)) to listOf(null)))
        val novel = Title("Wu Dong Qian Kun", "/n", "n/Wuxia World", type = NovelParts.KIND)
        assertFalse(saved.has(novel)); assertTrue(saved.has(wu.copy(url = "/other", source = "m/Other")))
        val tracked = SavedMarks(emptySet(), mapOf(SavedMarks.named(plainTitle(wu.name), SavedMarks.TRACKED_READ) to listOf(null)))
        assertTrue(tracked.has(novel)); assertTrue(tracked.has(wu))
        assertFalse(tracked.has(Title("Wu Dong Qian Kun", "/a", "x/Anime", type = "Anime")))
    }

    @Test fun plainNamesAsSameNameHadThem() {
        assertEquals("dune", plainTitle("The Dune")); assertEquals("theater", plainTitle("Theater")); assertEquals("fastandfurious", plainTitle("Fast & Furious"))
        assertTrue(sameName("The Office", "office")); assertFalse(sameName("", ""))
    }
}
