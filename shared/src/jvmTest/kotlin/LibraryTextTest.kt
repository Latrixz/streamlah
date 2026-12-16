package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A shelf written out as text or a spreadsheet, and lists read back in (ours, Letterboxd's, IMDb's, a plain list). */
class LibraryTextTest {
    private val dune = Title("Dune, Part Two", "movie/693134", TMDB, "https://p/d.jpg", type = "Movie", year = 2024)
    private val dark = Title("Dark", "tv/70523", TMDB, type = "TvSeries", year = 2017)
    private val odd = Title("A \"quoted\" one", "{\"url\":\"https://x/1\",\n\"n\":2}", "x/Kisskh", type = "AsianDrama")
    private val solo = Title("Solo Leveling", "https://m/s", "m/MangaDex", type = MangaParts.KIND, year = 2018)

    @Test fun textKeepsFilmsAndShowsApart() {
        val text = listAsText("My list", listOf(dark, dune, odd, solo))
        val films = text.indexOf("Films (1)"); val shows = text.indexOf("Shows (2)"); val manga = text.indexOf("Manga (1)")
        assertTrue(films in 0 until shows && shows < manga, text)
        assertTrue("- Dune, Part Two (2024)" in text && "- Dark (2017)" in text, text)
        // Read back: each under its heading, films as films.
        val back = readTitleList(text)
        assertEquals(listOf("Dune, Part Two", "Dark", "A \"quoted\" one", "Solo Leveling"), back.map { it.name })
        assertEquals(listOf(true, false, false, null), back.map { it.film })
        assertEquals(2024, back[0].year)
    }

    @Test fun spreadsheetBringsTitlesBackAsTheyWere() {
        val back = readTitleList(listAsCsv(listOf(dark, dune, odd, solo)))
        assertEquals(setOf(dune, dark, odd, solo), back.mapNotNull { it.title() }.toSet())
        assertEquals(true, back.single { it.name == dune.name }.film)
    }

    @Test fun otherAppsLists() {
        val letterboxd = "Date,Name,Year,Letterboxd URI\n2024-01-02,Past Lives,2023,https://boxd.it/x\n2024-01-03,\"Crouching Tiger, Hidden Dragon\",2000,https://boxd.it/y\n"
        assertEquals(listOf(ListLine("Past Lives", 2023), ListLine("Crouching Tiger, Hidden Dragon", 2000)), readTitleList(letterboxd))
        val imdb = "﻿Const,Your Rating,Date Rated,Title,Original Title,URL,Title Type,IMDb Rating,Runtime (mins),Year\ntt1,9,2024-01-01,Dark,Dark,https://imdb/1,TV Series,8.7,60,2017\ntt2,8,2024-01-01,Parasite,Gisaengchung,https://imdb/2,Movie,8.5,132,2019\n"
        assertEquals(listOf(ListLine("Dark", 2017, false), ListLine("Parasite", 2019, true)), readTitleList(imdb))
        val plain = "Inception (2010)\n\n1917\nThe Glory\n"
        assertEquals(listOf(ListLine("Inception", 2010), ListLine("1917"), ListLine("The Glory")), readTitleList(plain))
        val numbered = "Watch these\n1. Oldboy (2003)\n2) Mother\n"
        assertEquals(listOf(ListLine("Oldboy", 2003), ListLine("Mother")), readTitleList(numbered))
    }

    @Test fun ordersOfFilmsAndShows() {
        val saved = listOf(dark, dune, odd) // newest saved first
        assertEquals(listOf(odd, dune, dark), watchSorted(saved, LibrarySort.First))
        assertEquals(listOf(dune, dark, odd), watchSorted(saved, LibrarySort.Year))
        assertEquals(listOf(odd, dark, dune), watchSorted(saved, LibrarySort.Name))
        // One of reading's orders, chosen on a shelf of manga: films and shows keep theirs.
        assertEquals(saved, watchSorted(saved, LibrarySort.Unread))
    }
}
