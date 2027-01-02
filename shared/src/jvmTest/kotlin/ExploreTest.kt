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
        assertEquals("One & two", unmarked("One<br><br> &amp; <i>two</i>" as String?))
    }
    /** Which sources an explored title is looked for in: an anime in those of films and shows too, as a user found One Piece "Not on your sources" with Eclipsia's AniList. */
    @Test fun seeksAnimeInShowsSources() {
        val anime = Title("One Piece", "21", ANILIST, type = "TvSeries", year = 1999); val show = Title("Dark", "tv/70523", TMDB, type = "TvSeries")
        val manga = Title("One Piece", "30013", ANILIST, type = "Manga"); val novel = Title("Lord of the Mysteries", "n", ANILIST, type = NovelParts.KIND)
        val shows = Source("EclipsiaAnilist", "Eclipsia", types = listOf("Movie", "TvSeries")); val animes = Source("HiAnime", "h", types = listOf("Anime", "OVA"))
        val live = Source("TV", "t", types = listOf("Live")); val mangas = Source("MangaDex", "m", types = listOf("Manga")); val untold = Source("Some", "s")
        assertTrue(seeks(anime, shows)); assertTrue(seeks(anime, animes)); assertTrue(seeks(anime, untold)); assertFalse(seeks(anime, live)); assertFalse(seeks(anime, mangas))
        assertTrue(seeks(show, shows)); assertFalse(seeks(show, animes)); assertFalse(seeks(show, live))
        assertTrue(seeks(manga, mangas)); assertFalse(seeks(manga, shows)); assertFalse(seeks(novel, mangas)); assertTrue(seeks(novel, Source("LN", "l", novel = true)))
        // A source of anime alone, its anime films with it (a website kept as Anime): Anime only, not Movies, and not asked for TMDB's films.
        val animeSite = Source("server/vivarium", "v", types = listOf("Anime", "AnimeMovie", "OVA"))
        assertEquals(listOf("Anime"), kindsOf(animeSite))
        assertFalse(seeks(Title("Dune", "movie/438631", TMDB, type = "Movie"), animeSite)); assertTrue(seeks(anime, animeSite))
        // One that has films of its own besides is a source of Movies too.
        assertEquals(listOf("Movies", "Anime"), kindsOf(Source("Mixed", "m", types = listOf("Anime", "AnimeMovie", "Movie"))))
    }
    /** A film's series, as a user asked on Discord: its collection and universes from TMDB's details, which a search names, and where a film is in one. */
    @Test fun series() {
        val five = o("""{"id":51497,"belongs_to_collection":{"id":9485,"name":"The Fast and the Furious Collection","poster_path":"/c.jpg"},"keywords":{"keywords":[{"id":7}]}}""")
        assertEquals(listOf("collection/9485"), seriesIn(five, "https://i/").map { it.id }); assertEquals("https://i/w342/c.jpg", seriesIn(five, "https://i/")[0].poster)
        // A Marvel film: its own collection, then the universe (by its keyword); a Harry Potter one is in the Wizarding World by its collection.
        assertEquals(listOf("collection/86311", "universe/mcu"), seriesIn(o("""{"belongs_to_collection":{"id":86311,"name":"The Avengers Collection"},"keywords":{"keywords":[{"id":180547}]}}"""), "").map { it.id })
        assertEquals(listOf("collection/1241", "universe/wizarding"), seriesIn(o("""{"belongs_to_collection":{"id":1241,"name":"Harry Potter Collection"}}"""), "").map { it.id })
        assertTrue(seriesIn(o("""{"id":1,"keywords":{"keywords":[]}}"""), "").isEmpty())
        // Searched: "marvel movies" and "mcu" the MCU, "dc films" both of DC's, "harry pot" the Wizarding World; "fast" or "cat" none.
        assertEquals(listOf("mcu"), universesNamed("Marvel movies").map { it.slug }); assertEquals(listOf("mcu"), universesNamed("MCU").map { it.slug })
        assertEquals(listOf("dceu", "dcu"), universesNamed("dc films").map { it.slug }); assertEquals(listOf("wizarding"), universesNamed("harry pot").map { it.slug })
        assertTrue(universesNamed("fast").isEmpty()); assertTrue(universesNamed("cat").isEmpty()); assertEquals(listOf("x-men"), universesNamed("X-Men").map { it.slug })
        // TMDB's collections by every word searched for: "fast and furious" isn't Fast Getaway; none without a poster.
        val found = listOf(FilmSeries("collection/1", "Fast Getaway Collection", "p"), FilmSeries("collection/9485", "The Fast and the Furious Collection", "p"), FilmSeries("collection/2", "Fast & Furious Fan Edits", null))
        assertEquals(listOf("collection/9485"), collectionsNamed("Fast & Furious movies", found).map { it.id })
        assertEquals(2, collectionsNamed("fast", found).size); assertTrue(collectionsNamed("the", found).isEmpty())
        // A folder of the person's named as a series is it, however it is written; a wider or another one isn't.
        for (n in listOf("The Fast and the Furious", "Fast & Furious", "Fast and Furious Saga")) assertTrue(sameSeries(n, "The Fast and the Furious Collection"), n)
        for ((a, b) in listOf("Marvel" to "Marvel Cinematic Universe", "Fast" to "The Fast and the Furious Collection", "All films" to "The Collection")) assertFalse(sameSeries(a, b), a)
        // Where a film is: by TMDB's id, else by its name and year (a source's film matched by IMDb's id).
        val films = listOf(Title("The Fast and the Furious", "movie/9799", TMDB, year = 2001), Title("Fast Five", "movie/51497", TMDB, year = 2011))
        assertEquals(2, placeIn(films, "51497", Title("x", "y", "P/S"))); assertEquals(2, placeIn(films, null, Title("Fast Five (2011)", "y", "P/S", year = 2011)))
        assertEquals(0, placeIn(films, null, Title("Fast Five", "y", "P/S", year = 1990))); assertEquals("2001–2011", yearsOf(films))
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
        // The language it was made in, by its country; films' other languages, novels and a tracker's catalog have none of it.
        assertEquals(",isAdult:false,format_not:NOVEL,countryOfOrigin:\"KR\"", aniLimit(Seek(language = "ko"), Exploring.Manga)); assertEquals(",isAdult:false,format:NOVEL", aniLimit(Seek(language = "ko"), Exploring.Novels))
        assertEquals("zh", Seek(language = "zh").of(Exploring.Anime, Prefs(exploreLanguage = "th")).language); assertNull(Seek(language = "hi").of(Exploring.Anime, Prefs()).language); assertNull(Seek(language = "ko").of(Exploring.Novels, Prefs()).on(Catalog.AniList, Exploring.Novels).language); assertEquals("ko", Seek(language = "ko").of(Exploring.Novels, Prefs()).on(Catalog.Baka, Exploring.Novels).language)
        assertNull(Seek(language = "ko").on(Catalog.Mal, Exploring.Anime).language); assertEquals("ko", Seek(language = "ko").on(Catalog.Trakt, Exploring.Films).language)
        assertEquals(",isAdult:true,genre:\"Hentai\"", aniLimit(Seek(genre = HENTAI), Exploring.Anime))
        // Inside a private space: titles for adults alone, whatever genre narrows them.
        assertEquals(",isAdult:true", aniLimit(Seek(), Exploring.Anime, adult = true))
        assertEquals(",isAdult:true,format_not:NOVEL,genre:\"Romance\"", aniLimit(Seek(genre = "Romance"), Exploring.Manga, adult = true))
        assertFalse(HENTAI in aniGenres(false)); assertTrue(HENTAI in aniGenres(true)); assertTrue("Ecchi" in aniGenres(false))
        // Hentai goes with what is for adults turned off; a film's topic, format and season aren't an anime's.
        val chosen = Seek(genre = HENTAI, topic = "Isekai", format = "OVA", season = "FALL")
        assertNull(chosen.of(Exploring.Anime, Prefs()).genre); assertEquals(HENTAI, chosen.of(Exploring.Anime, Prefs(), adult = true).genre)
        assertNull(chosen.of(Exploring.Manga, Prefs()).season); assertNull(chosen.of(Exploring.Novels, Prefs()).format)
        assertNull(Seek(topic = "Heist").of(Exploring.Anime, Prefs()).topic); assertEquals("Heist", Seek(topic = "Heist").of(Exploring.Films, Prefs()).topic)
        assertNull(chosen.of(Exploring.Films, Prefs()).format)
    }
    /** What AniList's page shows beside the story, as a user asked on Telegram: studios, when it aired, who made it, how it ranks, its other names; a manga's makers. */
    @Test fun aniFacts() {
        val anime = o("""{"type":"ANIME","format":"TV","season":"FALL","seasonYear":2023,"status":"FINISHED","startDate":{"year":2023,"month":9,"day":29},"endDate":{"year":2024,"month":3,"day":22},"source":"MANGA","countryOfOrigin":"JP","popularity":507115,"favourites":57867,
            "title":{"romaji":"Sousou no Frieren","english":"Frieren: Beyond Journey's End","native":"葬送のフリーレン"},"synonyms":["Frieren at the Funeral","Frieren: Beyond Journey's End"],
            "studios":{"edges":[{"isMain":false,"node":{"name":"Toho"}},{"isMain":true,"node":{"name":"MADHOUSE"}},{"isMain":false,"node":{"name":"Aniplex"}}]},
            "staff":{"edges":[{"role":"Original Story","node":{"name":{"full":"Kanehito Yamada"}}},{"role":"Director","node":{"name":{"full":"Keiichirou Saitou"}}},{"role":"Key Animation (ep 3)","node":{"name":{"full":"Someone"}}}]},
            "rankings":[{"rank":50,"type":"POPULAR","allTime":true},{"rank":1,"type":"RATED","allTime":false,"year":2023,"season":"FALL"},{"rank":1,"type":"RATED","allTime":true},{"rank":2,"type":"POPULAR","allTime":false,"year":2023}],
            "tags":[{"name":"Magic","rank":80,"isMediaSpoiler":false},{"name":"Time Loop","rank":90,"isMediaSpoiler":true},{"name":"Elf","rank":95,"isMediaSpoiler":false}]}""")
        val f = aniFacts(anime, false, "Frieren: Beyond Journey's End").toMap()
        assertEquals("TV", f["Format"]); assertEquals("September 29, 2023 to March 22, 2024", f["Aired"]); assertEquals("Fall 2023", f["Premiered"])
        assertEquals("MADHOUSE", f["Studios"]); assertEquals("Toho, Aniplex", f["Producers"]); assertEquals("Manga", f["Based on"])
        assertEquals("Keiichirou Saitou", f["Director"]); assertEquals("Kanehito Yamada", f["Original creator"]); assertEquals("Japan", f["Country of origin"])
        assertEquals("507,115", f["Popularity"]); assertEquals("57,867", f["Favourited by"])
        // Its two best: of all time before a year's; a season's isn't one.
        assertEquals("#1 highest rated of all time\n#2 most popular of 2023", f["Ranked"])
        // Only the themes known here, and none that tells what happens.
        assertEquals("Magic", f["Themes"])
        assertEquals("Sousou no Frieren", f["Romaji"]); assertEquals("葬送のフリーレン", f["Native title"]); assertEquals("Frieren at the Funeral", f["Also known as"])
        assertNull(f["Story & art"]); assertNull(f["Volumes"])
        // A manga still coming out: since when, its volumes and who wrote and drew it.
        val manga = o("""{"type":"MANGA","format":"MANGA","status":"RELEASING","volumes":42,"startDate":{"year":1989,"month":8,"day":25},"endDate":{"year":null},"source":"ORIGINAL","countryOfOrigin":"KR",
            "title":{"romaji":"Berserk","english":"Berserk","native":"ベルセルク"},"staff":{"edges":[{"role":"Story & Art (vols 1-41)","node":{"name":{"full":"Kentarou Miura"}}},{"role":"Translator (French)","node":{"name":{"full":"X"}}},{"role":"Director","node":{"name":{"full":"Y"}}}]}}""")
        val m = aniFacts(manga, true, "Berserk").toMap()
        assertEquals("Manga", m["Format"]); assertEquals("42", m["Volumes"]); assertEquals("Since August 25, 1989", m["Published"]); assertEquals("Original", m["Based on"])
        assertEquals("Kentarou Miura", m["Story & art"]); assertNull(m["Director"]); assertNull(m["Premiered"]); assertEquals("South Korea", m["Country of origin"]); assertNull(m["Romaji"])
        // Not yet out, with no day: its year alone.
        assertEquals("2026", aniFacts(o("""{"format":"TV","status":"NOT_YET_RELEASED","startDate":{"year":2026,"month":4}}"""), false, null).toMap()["Aired"])
    }
}
