package com.streamlah

import kotlinx.serialization.json.*
import kotlin.test.*

class ExploreTest {
    private fun o(s: String) = Json.parseToJsonElement(s).jsonObject
    @Test fun titles() {
        val a = tmdbTitle(o("""{"id":7,"title":"A film","release_date":"2026-01-02","poster_path":"/p.jpg","vote_average":6.4}"""), "movie")!!
        assertEquals("movie/7", a.url); assertEquals(2026, a.year); assertTrue(a.isFilm); assertTrue(a.explored); assertTrue(a.poster!!.endsWith("w342/p.jpg"))
        assertEquals("tv/8", tmdbTitle(o("""{"id":8,"media_type":"tv","name":"A show","first_air_date":"","vote_average":0}"""), null)!!.let { assertNull(it.year); assertNull(it.score); it.url })
        assertNull(tmdbTitle(o("""{"id":9,"media_type":"person","name":"Someone"}"""), null))
        val b = animeTitle(o("""{"id":1,"title":{"english":null,"romaji":"Fune","native":"船"},"coverImage":{"large":"c"},"format":"TV","averageScore":78,"startDate":{"year":2025}}"""))!!
        assertEquals("Fune", b.name); assertEquals(7.8, b.score); assertEquals(2025, b.year); assertFalse(b.isFilm)
        // A manga is read, from the year it began; an anime isn't.
        val m = animeTitle(o("""{"id":105398,"type":"MANGA","title":{"english":"Solo Leveling","romaji":"Na Honjaman Level Up"},"coverImage":{"extraLarge":"x"},"format":"MANGA","averageScore":84,"seasonYear":null,"startDate":{"year":2018}}"""))!!
        assertEquals("Solo Leveling", m.name); assertEquals(2018, m.year); assertTrue(m.read); assertTrue(m.explored); assertFalse(m.isFilm); assertFalse(b.read)
        assertEquals(Exploring.Manga, Prefs().exploring(Exploring.Manga).exploring); assertEquals(Exploring.Anime, Prefs().exploring(Exploring.Anime).exploring); assertEquals(Exploring.Films, Prefs().exploring)
        assertEquals(Exploring.Shorts, Prefs().exploring(Exploring.Shorts).exploring); assertEquals(Exploring.Anime, Prefs().exploring(Exploring.Shorts).exploring(Exploring.Anime).exploring)
        // Shorts: a show's genre and no topic (they are all one); language and origin as films'.
        assertEquals(Seek(language = "ko", genre = "Comedy"), Seek(genre = "Comedy", topic = "Revenge").of(Exploring.Shorts, Prefs(exploreLanguage = "ko")))
        assertNull(Seek(genre = "Romance").of(Exploring.Shorts, Prefs()).genre)
        assertEquals(Exploring.Novels, Prefs().exploring(Exploring.Novels).exploring); assertEquals(Exploring.Anime, Prefs().exploring(Exploring.Novels).exploring(Exploring.Anime).exploring)
        assertEquals("One & two", unmarked("One<br><br> &amp; <i>two</i>"))
    }
    /** AniList's filters, as a user asked on Discord: Hentai only with what is for adults shown, and each filter asked for as AniList calls it. */
    @Test fun aniFilters() {
        assertEquals(",isAdult:false", aniLimit(Seek(), Exploring.Anime))
        assertEquals(",isAdult:false,format:OVA,genre:\"Ecchi\",tag:\"Isekai\",status:FINISHED,season:FALL,averageScore_greater:69,seasonYear:2024",
            aniLimit(Seek(genre = "Ecchi", topic = "Isekai", format = "OVA", status = "FINISHED", season = "FALL", rating = 7, year = 2024), Exploring.Anime))
        // A manga's year is the one it began in; it has no season, and light novels are left out unless a format is chosen.
        assertEquals(",isAdult:false,format_not:NOVEL,tag:\"Yuri\",startDate_like:\"2020%\"", aniLimit(Seek(topic = "Girls' love", season = "WINTER", year = 2020), Exploring.Manga))
        assertEquals(",isAdult:false,format:ONE_SHOT", aniLimit(Seek(format = "ONE_SHOT"), Exploring.Manga))
        assertEquals(",isAdult:false,format:NOVEL", aniLimit(Seek(format = "MANGA"), Exploring.Novels))
        assertEquals(",isAdult:true,genre:\"Hentai\"", aniLimit(Seek(genre = HENTAI), Exploring.Anime))
        assertFalse(HENTAI in aniGenres(false)); assertTrue(HENTAI in aniGenres(true)); assertTrue("Ecchi" in aniGenres(false))
        // Hentai goes with what is for adults turned off; a film's topic, format and season aren't an anime's.
        val chosen = Seek(genre = HENTAI, topic = "Isekai", format = "OVA", season = "FALL")
        assertNull(chosen.of(Exploring.Anime, Prefs()).genre); assertEquals(HENTAI, chosen.of(Exploring.Anime, Prefs(), adult = true).genre)
        assertNull(chosen.of(Exploring.Manga, Prefs()).season); assertNull(chosen.of(Exploring.Novels, Prefs()).format)
        assertNull(Seek(topic = "Heist").of(Exploring.Anime, Prefs()).topic); assertEquals("Heist", Seek(topic = "Heist").of(Exploring.Films, Prefs()).topic)
        assertNull(chosen.of(Exploring.Films, Prefs()).format)
    }
}
