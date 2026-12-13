package com.streamlah

import kotlinx.serialization.json.*
import kotlin.test.*

/** A Nuvio collection file (as Kaptain's Collection makes them): read into rows and folders, each search as TMDB, Trakt or an add-on is asked. */
class NuvioCollectionTest {
    /** As a file of Kaptain's has them, cut down: a spotlight on a TMDB list, a row of add-on and discover searches, studios, collections, Trakt. */
    private val file = """[
      {"id":"collection-SPOTLIGHTS","title":"Spotlight","pinToTop":true,"viewMode":"FOLLOW_LAYOUT","folders":[
        {"id":"folder-SPOTHEAD","title":"The Headliner","hideTitle":true,"tileShape":"LANDSCAPE","coverImageUrl":"https://art.kaptain.stream/spotlights/the-headliner/live/cover.png",
         "titleLogoUrl":"https://art.kaptain.stream/spotlights/the-headliner/live/logo.png","heroBackdropUrl":"https://art.kaptain.stream/spotlights/the-headliner/live/backdrop.jpg","catalogSources":[],
         "sources":[{"title":"The Headliner","name":"The Headliner","genre":"All","provider":"tmdb","mediaType":"MOVIE","tmdbSourceType":"LIST","tmdbId":"8687275","sortBy":"vote_average.desc","filters":{}}]}]},
      {"id":"collection-DISCOVER","title":"Discover","folders":[
        {"id":"folder-25429024","title":"For You","tileShape":"POSTER","coverImageUrl":"https://art.kaptain.stream/for-you.png",
         "sources":[{"type":"movie","addonId":"aio-metadata","provider":"addon","catalogId":"trakt.recommendations.movies","name":"Recommended Movies","filters":{}}],
         "catalogSources":[{"addonId":"aio-metadata","catalogId":"trakt.recommendations.movies","type":"movie"}]},
        {"id":"folder-NEW","title":"New Movies","tileShape":"POSTER","coverImageUrl":"javascript:alert(1)",
         "sources":[{"title":"New Movies","sortBy":"primary_release_date.desc","tmdbId":null,"filters":{"withGenres":"","withOriginalLanguage":"en","voteCountGte":10,"vote_count.gte":10},"provider":"tmdb","mediaType":"MOVIE","tmdbSourceType":"DISCOVER","name":"All"},
                    {"title":"New Series","sortBy":"primary_release_date.desc","filters":{"releaseDateGte":"2020-01-01","withWatchProviders":"8|9","withoutGenres":[16,99]},"provider":"tmdb","mediaType":"TV","tmdbSourceType":"DISCOVER"}]}]},
      {"id":"collection-STUDIOS","title":"Studios","folders":[
        {"id":"folder-20TH","title":"20th Century Studios","sources":[{"title":"Recent Movies","sortBy":"primary_release_date.desc","tmdbId":127928,"filters":{"withOriginalLanguage":"en"},"provider":"tmdb","mediaType":"MOVIE","tmdbSourceType":"COMPANY"},
          {"title":"Bad Boys Collection","sortBy":"original","tmdbId":14890,"filters":{},"provider":"tmdb","mediaType":"MOVIE","tmdbSourceType":"COLLECTION"},
          {"title":"AMC+","sortBy":"rank","sortHow":"asc","provider":"trakt","mediaType":"TV","traktListId":35016391,"filters":{}},
          {"title":"Something new","provider":"tmdb","tmdbSourceType":"WHATEVER","tmdbId":1}]}]},
      {"id":"collection-EMPTY","title":"Nothing in it","folders":[{"id":"f","title":"No searches","sources":[]}]}
    ]"""

    @Test fun readsTheFile() {
        val rows = parseNuvioCollection(file)!!
        // A row without a folder that can be asked anything is left out.
        assertEquals(listOf("Spotlight", "Discover", "Studios"), rows.map { it.name })
        val head = rows[0].folders.single()
        assertTrue(head.wide); assertEquals("https://art.kaptain.stream/spotlights/the-headliner/live/cover.png", head.cover)
        assertEquals(NuvioAsk("The Headliner", "movie", "/list/8687275", sort = "vote_average.desc"), head.asks.single())
        // An add-on's catalog, once though the file has it twice; a cover that isn't an address of the web isn't kept.
        val (forYou, fresh) = rows[1].folders
        assertEquals(NuvioAsk("Recommended Movies", "movie", addon = "aio-metadata", catalog = "trakt.recommendations.movies"), forYou.asks.single())
        assertFalse(forYou.wide); assertNull(fresh.cover)
        // Its own way of writing them, as TMDB has them; TMDB's own as they are; empty ones left out. A show's date is its first episode's.
        assertEquals(NuvioAsk("New Movies", "movie", "/discover/movie", mapOf("with_original_language" to "en", "vote_count.gte" to "10", "sort_by" to "primary_release_date.desc")), fresh.asks[0])
        assertEquals(mapOf("first_air_date.gte" to "2020-01-01", "with_watch_providers" to "8|9", "without_genres" to "16,99", "watch_region" to "US", "sort_by" to "first_air_date.desc"), fresh.asks[1].q)
        assertEquals("tv", fresh.asks[1].kind)
        val studio = rows[2].folders.single().asks
        assertEquals(mapOf("with_original_language" to "en", "with_companies" to "127928", "sort_by" to "primary_release_date.desc"), studio[0].q)
        assertEquals(NuvioAsk("Bad Boys Collection", "movie", "/collection/14890"), studio[1])
        assertEquals(NuvioAsk("AMC+", "tv", trakt = 35016391, sort = "rank asc"), studio[2])
        // A kind of search it doesn't know isn't kept.
        assertEquals(3, studio.size)
        assertEquals(4, rows.folders())
        // Saved as a string of JSON, or in an object: the same. Not a collection: null.
        assertEquals(rows, parseNuvioCollection(JsonPrimitive(file).toString()))
        assertEquals(rows, parseNuvioCollection("""{"collections":$file}"""))
        assertNull(parseNuvioCollection("""{"app":"StreamLah"}""")); assertNull(parseNuvioCollection("#EXTM3U")); assertNull(parseNuvioCollection("[]"))
    }

    /** As kept, synced and backed up: packed, and back as it was. A big one (as big as Kaptain's whole collection) goes in a few pieces. */
    @Test fun packs() {
        val rows = parseNuvioCollection(file)!!
        assertEquals(rows, unpackNuvio(packNuvio(rows)))
        assertNull(unpackNuvio("nuvio1:not it")); assertNull(unpackNuvio("[]")); assertNull(unpackNuvio(null))
        val big = (1..25).map { r -> NuvioRow("r$r", "Row $r", (1..37).map { f -> NuvioFolder("f$r-$f", "Folder $r $f", f % 3 == 0, "https://art.kaptain.stream/$r/$f/cover.png", "https://art.kaptain.stream/$r/$f/logo.png", "https://art.kaptain.stream/$r/$f/backdrop.jpg",
            (1..5).map { a -> NuvioAsk("Search $a", if (a % 2 == 0) "tv" else "movie", "/discover/movie", mapOf("with_genres" to "${r * 7 + a}", "with_keywords" to "${f * 131 + a}", "vote_count.gte" to "10", "sort_by" to "popularity.desc")) }) }) }
        val packed = packNuvio(big)
        assertEquals(big, unpackNuvio(packed))
        assertTrue(packed.length < FILE_MOST, "${packed.length}")
        // Each piece, sealed as sync sends it, under the server's 16 KB.
        val pieces = piecesOf(packed)
        assertTrue(pieces.size < 40, "${pieces.size}")
        for ((i, p) in pieces.withIndex()) assertTrue(buildJsonObject { put("v", seal("A".repeat(20), JsonObject(mapOf("of" to JsonPrimitive(pieces.size), "t" to JsonPrimitive(p))).toString())) }.toString().length <= 16 * 1024, "piece $i")
    }

    /** Pieces are cut by what they weigh as JSON writes them: letters of other scripts and quotes weigh more; nothing is lost or split in two. */
    @Test fun piecesWeighWhatTheyAre() {
        val text = buildString { repeat(4000) { append("中文 \"q\" ğ😀\n") } }
        val pieces = piecesOf(text)
        assertEquals(text, pieces.joinToString(""))
        for (p in pieces) { assertTrue(JsonPrimitive(p).toString().encodeToByteArray().size <= 12_000 + 2); assertFalse(p.last().isHighSurrogate()) }
        assertEquals(listOf(""), piecesOf(""))
    }

    /** Kaptain's whole collection, where a copy is given (NUVIO_FILE): every folder read, and its searches. */
    @Test fun aWholeOne() {
        val path = System.getenv("NUVIO_FILE") ?: return
        val rows = parseNuvioCollection(java.io.File(path).readText())!!
        println("${rows.size} rows, ${rows.folders()} folders, ${rows.sumOf { r -> r.folders.sumOf { it.asks.size } }} searches, packed ${packNuvio(rows).length}")
        assertTrue(rows.folders() > 100)
        assertEquals(rows, unpackNuvio(packNuvio(rows)))
    }
}
