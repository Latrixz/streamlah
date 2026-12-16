package com.streamlah

import kotlin.test.*

/** What an extension says a title is, as Watch on and another source go by it. */
class SameKindTest {
    private fun t(n: String, y: Int? = null, k: String? = null) = Title(n, "u", "s", year = y, type = k)

    /** Hotstar's mirror says "Anime" of all it finds (CloudStream's newAnimeSearchResponse): its films are still found, as Lims found on Discord. */
    @Test fun animeSaysNothingOfFilms() {
        assertTrue(same(listOf("Toy Story 2"), 1999, true, t("Toy Story 2", null, "Anime")))
        assertTrue(same(listOf("Frieren"), 2023, false, t("Frieren", 2023, "Anime")))
        // Still not one of another year, nor a show said to be one.
        assertFalse(same(listOf("Toy Story 2"), 1999, true, t("Toy Story 2", 2010, "Anime")))
        assertFalse(same(listOf("Toy Story 2"), 1999, true, t("Toy Story 2", 1999, "TvSeries")))
    }
}
