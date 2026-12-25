package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/**
 * Episodes' pictures found as the app finds them, against TMDB itself (with the key built in): a torrent pack by its name, and
 * dramas as a source lists them, by their names alone. LIVE_LOOKS=1 runs it.
 */
class EpisodeLooksLive {
    @Test fun found() = runBlocking<Unit> {
        System.getenv("LIVE_LOOKS") ?: return@runBlocking
        val dir = File(System.getProperty("java.io.tmpdir"), "looks-live").apply { deleteRecursively(); mkdirs() }
        val scope = CoroutineScope(Dispatchers.Default)
        val store = Store(DesktopPlatform(dir, dir, scope), scope); store.start().join()
        fun numbered(n: Int, season: Int? = null) = (1..n).map { Episode(null, season, it, "e$it", null, null, null) }

        val packName = "The.Mentalist.S01-S07.COMPLETE.1080p.WEB-DL.x265"
        val files = (1..2).flatMap { k -> (1..23).map { e -> TorrentFile("0", "$packName/Season $k/The.Mentalist.S0${k}E${"%02d".format(e)}.mkv", 1) } }
        val magnet = "magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=$packName"
        val packTitle = directTitle(magnet, null); val pack = torrentEpisodes(magnet, files)
        store.findLooks(packTitle, null, pack)
        val pl = assertNotNull(store.looks(packTitle), "the pack found nothing")
        println("PACK  ${pack.count { pl.of(it)?.picture != null }}/${pack.size} pictured; S1 E3 is \"${lookName(packTitle, pack[2], pl.of(pack[2]))}\"")
        assertEquals("Red Tide", pl.of(pack[2])?.name)

        for ((name, n, year) in listOf(Triple("Queen of Tears", 16, 2024), Triple("Story of Yanxi Palace", 70, 2018), Triple("Hidden Love", 25, 2023), Triple("Moving", 20, 2023), Triple("Crash Landing on You", 16, 2019), Triple("Queen of Tears", 16, null))) {
            val t = Title(name, "x/$name/$year", "Kisskh/Kisskh", type = "TvSeries", year = year)
            val eps = numbered(n)
            val t0 = System.currentTimeMillis()
            store.findLooks(t, Details(t, null, null, emptyList(), null, null, eps, emptyList()), eps)
            val l = store.looks(t)
            println("DRAMA %-24s %s in %d ms".format("$name ${year ?: "(no year)"}", l?.let { "${eps.count { e -> it.of(e)?.picture != null }}/$n pictured, ${eps.count { e -> it.of(e)?.name != null }} named" } ?: "nothing (no sure match)", System.currentTimeMillis() - t0))
        }
        // Anime by its MyAnimeList id, as a source gives it: each season its own, a long one a page at a time; a new one Kitsu knows by AniList's id alone; those Kitsu has no pictures of, from TMDB.
        for ((name, mal, n) in listOf(Triple("Frieren", "52991", 28), Triple("Attack on Titan Season 3 Part 2", "38524", 10), Triple("One Piece", "21", 1100), Triple("Dragon Ball Super: Beerus", "63367", 9), Triple("Blue Lock", "49596", 24), Triple("Aoashi 2nd Season", "61603", 10), Triple("Hotel Inhumans 2nd Season", "62590", 8), Triple("Overgeared", "64340", 10))) {
            val t = Title(name, "a/$mal", "Hianime/Hianime", type = "Anime")
            val eps = numbered(n, 1)
            val d = Details(t, null, null, emptyList(), null, null, eps, emptyList(), ids = mapOf("mal" to mal))
            val t0 = System.currentTimeMillis()
            store.findLooks(t, d, eps, eps.take(50))
            val l = store.looks(t)
            // Kitsu has this new one by its AniList id alone: found through AniList.
            // Kitsu has none of these: TMDB's, counted from the day each began (Aoashi's second season is TMDB's season 2).
            if (mal == "49596") assertEquals("Dream", l?.of(eps[0])?.name)
            if (mal == "61603") assertEquals("Starting Line", l?.of(eps[0])?.name)
            // TMDB has it by the name without "2nd Season".
            if (mal == "62590") assertTrue(l?.of(eps[0])?.name in setOf("Piano Lesson 1", "Piano Lesson (1)"), "Hotel Inhumans: ${l?.of(eps[0])?.name}")
            // Kitsu has only its Japanese name, and it began online five days before TMDB's first episode aired.
            if (mal == "64340") assertEquals("Legendary Class", l?.of(eps[0])?.name)
            if (mal == "63367") assertTrue(eps.count { e -> l?.of(e)?.picture != null } >= 5, "Beerus: none through AniList")
            println("ANIME %-34s %s in %d ms; E1 \"%s\"".format(name, l?.let { "${eps.count { e -> it.of(e)?.picture != null }}/$n pictured" } ?: "nothing", System.currentTimeMillis() - t0, l?.of(eps[0])?.name))
        }
        // Kept: the app opened again has them at once, before anything is asked, and its anime's Kitsu id with them.
        delay(500)
        val again = Store(object : Platform by DesktopPlatform(dir, dir, scope) { override suspend fun fetch(url: String): String = error("asked again: $url") }, scope); again.start().join()
        delay(300)
        val frieren = Title("Frieren", "a/52991", "Hianime/Hianime", type = "Anime")
        assertEquals("The Journey's End", again.looks(frieren)?.of(numbered(28, 1)[0])?.name)
        assertEquals(46, pack.count { again.looks(packTitle)?.of(it)?.picture != null })
        again.findLooks(packTitle, null, pack); again.findLooks(frieren, null, numbered(28, 1))
        println("KEPT  ${File(dir, "looks.json").length()} bytes for ${again.looks(packTitle)?.by?.size} + ${again.looks(frieren)?.by?.size} episodes; nothing asked again")
        // A season as a title of its own with no ids, its year its own: its show by name, where TMDB's season began that year.
        // Season 1 is numbered past TMDB's (its film's three parts are one there): none rather than each another's picture.
        for ((name, year, first) in listOf(Triple("Samurai Jack Season 2", 2002, "XIV"), Triple("Samurai Jack Season 4", 2003, "XL"), Triple("Samurai Jack Season 1", 2001, null))) {
            val t = Title(name, "x/$name", "AniKoto/AniKoto CS", type = "Anime", year = year)
            val eps = numbered(13)
            store.findLooks(t, Details(t, null, null, emptyList(), null, null, eps, emptyList()), eps)
            println("SEASON %-24s E1 \"%s\"".format(name, store.looks(t)?.of(eps[0])?.name))
            assertEquals(first, store.looks(t)?.of(eps[0])?.name)
        }
        // A second season listed as a title of its own takes that season's pictures, not the first's.
        val s2 = Title("Squid Game Season 2", "x/sq2", "Kisskh/Kisskh", type = "TvSeries", year = 2021)
        store.findLooks(s2, null, numbered(7))
        println("DRAMA Squid Game Season 2      ${store.looks(s2)?.let { "season ${it.unnumbered}, ${it.by.keys.map { k -> k.first }.distinct()}" } ?: "nothing (no sure match)"}")
    }

    /**
     * Long anime as KickAssAnime lists them, one run numbered 1 to the end however TMDB splits it (Naruto Shippuden, One Piece,
     * Hunter x Hunter): how many end with pictures, by the IMDb id, as many as IMDb counts. LIVE_LOOKS=1 runs it.
     */
    @Test fun longRuns() = runBlocking<Unit> {
        System.getenv("LIVE_LOOKS") ?: return@runBlocking
        val dir = File(System.getProperty("java.io.tmpdir"), "looks-long").apply { deleteRecursively(); mkdirs() }
        val scope = CoroutineScope(Dispatchers.Default)
        val store = Store(DesktopPlatform(dir, dir, scope), scope); store.start().join()
        val few = ArrayList<String>()
        for ((name, imdb, _) in listOf(
            Triple("One Piece", "tt0388629", 1201),
            Triple("Naruto", "tt0409591", 220),
            Triple("Naruto: Shippuden", "tt0988824", 501),
            Triple("Bleach", "tt0434665", 369),
            Triple("Hunter X Hunter", "tt2098220", 148),
            Triple("Fairy Tail", "tt1528406", 339),
            Triple("Dragon Ball Z", "tt0214341", 277),
            Triple("Dragon Ball Super", "tt4644488", 131),
            Triple("Boruto: Naruto Next Generations", "tt6342474", 293),
            Triple("Black Clover", "tt7441658", 181),
            Triple("Gintama", "tt0988818", 375),
            Triple("Detective Conan", "tt0131179", 1231),
            Triple("Yu-Gi-Oh!", "tt0249327", 224),
            Triple("One Punch Man", "tt4508902", 52),
            Triple("Fullmetal Alchemist: Brotherhood", "tt1355642", 68),
            Triple("Haikyuu!!", "tt3398540", 89),
            Triple("My Hero Academia", "tt5626028", 183),
            Triple("Demon Slayer: Kimetsu no Yaiba", "tt9335498", 63),
            Triple("Jujutsu Kaisen", "tt12343534", 63),
            Triple("Dr. Stone", "tt9679542", 96),
            Triple("Steins; Gate", "tt1910272", 26),
            Triple("Death Note", "tt0877057", 37),
            Triple("Code Geass: Lelouch of the Rebellion", "tt0994314", 54),
            Triple("Sword Art Online", "tt2250192", 100),
            Triple("Attack on Titan", "tt2560140", 98),
            Triple("Mob Psycho 100", "tt5897304", 37),
            Triple("Re: Zero - Starting Life in Another World", "tt5607616", 86),
            Triple("Tokyo Ghoul", "tt3741634", 12),
            Triple("Blue Exorcist", "tt1799631", 26),
            Triple("Vinland Saga", "tt10233448", 48),
            Triple("Spy x Family", "tt13706018", 51),
            Triple("Chainsaw Man", "tt13616990", 13),
            Triple("Frieren: Beyond Journey's End", "tt22248376", 39),
            Triple("Solo Leveling", "tt21209876", 26),
            Triple("Kaguya-sama: Love Is War", "tt9522300", 43))) {
            // As a source lists it: IMDb's episodes one after another, with their names (its own "Episode #1.5" left out).
            val listed = imdbRun(imdb)
            for (named in listOf(true, false)) {
                val t = Title(name, "kaa/$imdb/$named", "Kickassanime/KickAssAnime CS", type = "Anime")
                val eps = listed.mapIndexed { i, nm -> Episode(nm?.takeIf { named }, null, i + 1, "e${i + 1}", null, null, null) }
                store.findLooks(t, Details(t, null, null, emptyList(), null, null, eps, emptyList(), ids = mapOf("imdb" to imdb)), eps)
                val l = store.looks(t)
                val got = eps.count { l?.of(it)?.picture != null }
                // Right ones: of those both name, how many TMDB's episode given is named as the source's, and as the one before or after.
                val both = listed.withIndex().filter { (i, nm) -> nm != null && l?.of(eps[i])?.name != null }
                fun same(a: String, b: String) = a.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }.toSet().let { x -> b.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }.toSet().let { y -> x.isNotEmpty() && y.isNotEmpty() && x.intersect(y).size >= minOf(x.size, y.size) * 0.6 } }
                val right = both.count { (i, nm) -> same(nm!!, l!!.of(eps[i])!!.name!!) }
                val off = both.count { (i, nm) -> !same(nm!!, l!!.of(eps[i])!!.name!!) && listOfNotNull(eps.getOrNull(i - 1), eps.getOrNull(i + 1)).any { e -> l.of(e)?.name?.let { same(nm, it) } == true } }
                println("LONG %-40s %-7s %4d/%-4d pictured; named alike %d of %d, one along %d".format(name, if (named) "named" else "bare", got, eps.size, right, both.size, off))
                if (got < eps.size * 0.9) few += "$name ${if (named) "named" else "bare"} $got/${eps.size}"
            }
        }
        println("LONG fewer than 9 in 10: $few")
    }

    /** A show's episodes on IMDb one after another (its seasons in order), each its name where it has its own. */
    private fun imdbRun(imdb: String): List<String?> {
        val out = ArrayList<Pair<Pair<Int, Int>, String?>>(); var after: String? = null
        val http = java.net.http.HttpClient.newHttpClient()
        do {
            val q = "{title(id:\\\"$imdb\\\"){episodes{episodes(first:250${after?.let { ",after:\\\"$it\\\"" } ?: ""}){pageInfo{hasNextPage endCursor} edges{node{titleText{text} series{displayableEpisodeNumber{displayableSeason{text} episodeNumber{text}}}}}}}}}"
            val r = http.send(java.net.http.HttpRequest.newBuilder(java.net.URI("https://caching.graphql.imdb.com/")).header("content-type", "application/json").header("x-imdb-client-name", "imdb-web-next-localized")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"query\":\"$q\"}")).build(), java.net.http.HttpResponse.BodyHandlers.ofString()).body()
            val e = kotlinx.serialization.json.Json.parseToJsonElement(r).let { it.jsonObject["data"]!!.jsonObject["title"]!!.jsonObject["episodes"]!!.jsonObject["episodes"]!!.jsonObject }
            for (x in e["edges"]!!.jsonArray) { val n = x.jsonObject["node"]!!.jsonObject
                val d = n["series"]!!.jsonObject["displayableEpisodeNumber"]!!.jsonObject
                val season = d["displayableSeason"]!!.jsonObject["text"]!!.jsonPrimitive.content.toIntOrNull() ?: continue
                val num = d["episodeNumber"]!!.jsonObject["text"]!!.jsonPrimitive.content.toIntOrNull() ?: continue
                if (season < 1) continue
                out += (season to num) to n["titleText"]?.jsonObject?.get("text")?.jsonPrimitive?.content?.takeUnless { Regex("^Episode #").containsMatchIn(it) } }
            val page = e["pageInfo"]!!.jsonObject
            after = page["endCursor"]?.jsonPrimitive?.content?.takeIf { page["hasNextPage"]!!.jsonPrimitive.content == "true" }
        } while (after != null)
        return out.sortedWith(compareBy({ it.first.first }, { it.first.second })).map { it.second }
    }
}
