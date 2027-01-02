package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** Explore's catalogs (Trakt's, Simkl's, MyAnimeList's beside the collection's, the add-ons', TMDB's and AniList's), and a person's own lists in them. Pictures: LOOKS=<folder>. */
@OptIn(ExperimentalTestApi::class)
class CatalogsTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Net(val real: Platform, override val isTv: Boolean = false) : Platform by real {
        val secrets = HashMap<String, String>(); val asked: MutableList<String> = java.util.Collections.synchronizedList(ArrayList()); val answers = LinkedHashMap<String, String>()
        var time = 1_800_000_000_000L
        /** How many times AniList says to wait before it answers. */ var waits = 0
        /** What goes wrong on the way to AniList, one a request. */ val faults = ArrayDeque<suspend () -> Unit>()
        override fun now() = time
        override fun today() = "2026-12-24"
        override val version = "1"; override val hasWindow = false; override val hasTouch get() = !isTv; override val keyed get() = isTv
        override suspend fun read(name: String): String? = null; override suspend fun write(name: String, text: String) {}
        override suspend fun secret(name: String) = secrets[name]; override suspend fun keepSecret(name: String, text: String?) { if (text == null) secrets.remove(name) else secrets[name] = text }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            asked += url + " " + body.orEmpty()
            if ("anilist" in url) faults.removeFirstOrNull()?.invoke()
            if (waits > 0 && "anilist" in url) { waits--; return Answer(429, ByteArray(0), "1") }
            val hit = answers.entries.filter { it.key in url + " " + body }.maxByOrNull { it.key.length }
            return Answer(if (hit == null) 404 else 200, (hit?.value ?: "").encodeToByteArray())
        }
        override suspend fun fetch(url: String): String { asked += url; return answers.entries.firstOrNull { (it.key.startsWith("/") || it.key.startsWith("addon.x")) && it.key in url }?.value ?: error("nothing here") }
        @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) = real.BackHandler(enabled, onBack)
    }
    private fun net(tv: Boolean = false) = Net(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), tv)
    private fun o(s: String) = Json.parseToJsonElement(s).jsonObject

    // As the services answer them (24 December 2026), cut short.
    private val simklFilm = """{"title":"Heat","url":"/movies/1/heat","poster":"12/3456","ids":{"simkl_id":1,"tmdb":"949"},"release_date":"12/15/1995","genres":["Crime","Drama"],"country":"us","original_language":"en","ratings":{"simkl":{"rating":8.4,"votes":10}},"status":"released"}"""
    private val simklShow = """{"title":"Harbour","url":"/tv/2/harbour","poster":"1/2","ids":{"simkl_id":2,"tmdb":"77"},"release_date":"10/30/2026","genres":["Science Fiction"],"country":"kr","original_language":"ko","ratings":{},"status":"ongoing"}"""
    private val simklAnime = """{"title":"Frieren","url":"/anime/3/frieren","poster":"3/4","ids":{"simkl_id":3,"anilist":"154587","tmdb":"209867"},"release_date":"09/29/2023","genres":["Fantasy","Slice of Life"],"anime_type":"tv","status":"ended","season_name_year":"Fall 2023","ratings":{"simkl":{"rating":9.1}}}"""
    private fun mal(id: Int, name: String, type: String = "tv", genres: String = "Fantasy", status: String = "currently_airing", mean: Double = 8.5) = """{"node":{"id":$id,"title":"$name","mean":$mean,"media_type":"$type","status":"$status","start_season":{"year":2026,"season":"fall"},"start_date":"2026-10-01","genres":[{"id":1,"name":"$genres"}],"main_picture":{"medium":"https://p/$id.jpg"}}}"""

    /** Nobody loses what they had: the choice made before there were several is what is on, and the old switch turned on all it went between. */
    @Test fun turnedOn() {
        assertEquals(setOf(Catalog.Nuvio, Catalog.AniList), Prefs().catalogsOn())
        assertEquals(setOf(Catalog.Tmdb, Catalog.AniList), Prefs(exploreFrom = "explore").catalogsOn()); assertEquals(setOf(Catalog.Addons), Prefs(exploreFrom = "addons").catalogsOn())
        // One alone: no switch. Simkl turned on: two, for films and for anime.
        val p = Prefs(); assertEquals(listOf(Catalog.Nuvio), p.catalogsFor(Exploring.Films, true, true)); assertEquals(listOf(Catalog.AniList), p.catalogsFor(Exploring.Anime, true, true))
        val two = p.withCatalog(Catalog.Simkl, true)
        assertEquals(listOf(Catalog.Nuvio, Catalog.Simkl), two.catalogsFor(Exploring.Films, true, true)); assertEquals(listOf(Catalog.Simkl, Catalog.AniList), two.catalogsFor(Exploring.Anime, true, true))
        // Simkl has no manga; a private space for adults has its own alone.
        assertEquals(listOf(Catalog.AniList), two.catalogsFor(Exploring.Manga, true, true)); assertEquals(listOf(Catalog.Tmdb), two.catalogsFor(Exploring.Films, true, true, adult = true))
        // Turning it on moves nobody: the collection still shows until Simkl is pressed, and films and anime are chosen apart.
        assertEquals(Catalog.Nuvio, two.catalogShown(Exploring.Films, two.catalogsFor(Exploring.Films, true, true)))
        val seen = two.showing(Exploring.Films, Catalog.Simkl); assertEquals(Catalog.Simkl, seen.catalogShown(Exploring.Films, seen.catalogsFor(Exploring.Films, true, true)))
        assertEquals(two.catalogsOn(), seen.catalogsOn())
        val both = seen.showing(Exploring.Anime, Catalog.AniList); assertEquals(Catalog.AniList, both.catalogShown(Exploring.Anime, both.catalogsFor(Exploring.Anime, true, true))); assertEquals("simkl", both.exploreFrom)
        // Turned off while shown: another in its place.
        val off = seen.withCatalog(Catalog.Simkl, false); assertEquals(Catalog.Nuvio, off.catalogShown(Exploring.Films, off.catalogsFor(Exploring.Films, true, true)))
    }
    @Test fun neverNone() {
        var p = Prefs().withCatalog(Catalog.Nuvio, false); assertTrue(Catalog.Tmdb in p.catalogsOn())
        p = p.withCatalog(Catalog.Tmdb, false); assertTrue(Catalog.Nuvio in p.catalogsOn()); p = p.withCatalog(Catalog.AniList, false); assertTrue(Catalog.AniList in p.catalogsOn())
        // Every one off in any order, there is still something to show for each.
        for (first in Catalog.entries) { var q = Prefs(); for (c in Catalog.entries.dropWhile { it != first } + Catalog.entries.takeWhile { it != first }) q = q.withCatalog(c, false)
            for (k in Exploring.entries) assertTrue(q.catalogsFor(k, true, true).isNotEmpty(), "$first $k"); assertTrue(q.catalogsOn().any { it.has(Exploring.Films) }); assertTrue(q.catalogsOn().any { it.has(Exploring.Anime) }) }
    }
    @Test fun oldSwitch() {
        val was = exploreSwitchMoved(o("""{"exploreFrom":"addons","exploreSwitch":true}"""), JsonObject(emptyMap()))
        assertFalse("exploreSwitch" in was); val p = Json { ignoreUnknownKeys = true }.decodeFromJsonElement(Prefs.serializer(), was)
        assertEquals(setOf(Catalog.Nuvio, Catalog.Addons, Catalog.Tmdb, Catalog.AniList), p.catalogsOn()); assertEquals("addons", p.exploreFrom)
        assertEquals(JsonObject(emptyMap()), exploreSwitchMoved(o("""{"exploreSwitch":false}"""), JsonObject(emptyMap())))
        // An older device's switch doesn't undo what was chosen here since.
        assertFalse("explorer" in exploreSwitchMoved(o("""{"exploreSwitch":true}"""), o("""{"explorer":{"on":["simkl","anilist"]}}""")))
    }

    @Test fun simklRead() {
        val film = simklTitle(o(simklFilm), "movies")!!; assertEquals(Title("Heat", "movie/949", TMDB, "https://simkl.in/posters/12/3456_m.jpg", null, "Movie", 1995, 8.4), film.title); assertEquals("https://simkl.com/movies/1/heat", film.page)
        val show = simklTitle(o(simklShow), "tv")!!; assertEquals("tv/77" to null, show.title.url to show.title.score)
        val anime = simklTitle(o(simklAnime), "anime")!!; assertEquals(Triple("154587", ANILIST, "Anime"), Triple(anime.title.url, anime.title.source, anime.title.type))
        assertNull(simklTitle(o("""{"title":"X","ids":{"tmdb":"1"},"genres":["Hentai"]}"""), "anime")); assertNull(simklTitle(o("""{"title":"X","ids":{"simkl_id":1}}"""), "movies"))
        assertTrue(simklFits(film, Seek(genre = "Crime", year = 1995, rating = 8), false)); assertFalse(simklFits(film, Seek(genre = "Horror"), false)); assertFalse(simklFits(film, Seek(rating = 9), false))
        assertTrue(simklFits(show, Seek(genre = "Sci-Fi", country = "KR", language = "ko"), false))
        assertTrue(simklFits(anime, Seek(genre = "Fantasy", format = "TV", status = "FINISHED", season = "FALL"), true)); assertFalse(simklFits(anime, Seek(format = "MOVIE"), true))
    }
    @Test fun traktRead() {
        val t = traktTitle(o("""{"watchers":5,"show":{"title":"Harbour","year":2026,"ids":{"trakt":1,"tmdb":77},"rating":8.1234,"images":{"poster":["media.trakt.tv/p.webp"]}}}"""), false)
        assertEquals(Title("Harbour", "tv/77", TMDB, "https://media.trakt.tv/p.webp", null, "TvSeries", 2026, 8.1), t)
        // Popular's and recommendations' come bare.
        assertEquals("movie/949", traktTitle(o("""{"title":"Heat","year":1995,"ids":{"tmdb":949}}"""), true)?.url); assertNull(traktTitle(o("""{"title":"Heat","ids":{"trakt":1}}"""), true))
        assertEquals("&genres=science-fiction&years=2020&ratings=70-100&languages=ko&countries=kr", traktFilters(Seek(genre = "Sci-Fi", year = 2020, rating = 7, language = "ko", country = "KR"))); assertEquals("", traktFilters(Seek()))
    }
    @Test fun malRead() {
        val n = o(mal(52991, "Frieren"))["node"]!!.jsonObject
        assertEquals(Triple("154587", ANILIST, 2026), malTitle(n, false, 154587)!!.let { Triple(it.url, it.source, it.year) }); assertEquals("mal/52991" to TRACKED, malTitle(n, false, null)!!.let { it.url to it.source })
        assertTrue(malFits(n, Seek(genre = "Fantasy", format = "TV", status = "RELEASING", season = "FALL", year = 2026), Exploring.Anime)); assertFalse(malFits(n, Seek(genre = "Horror"), Exploring.Anime))
        val novel = o(mal(1, "A", "light_novel"))["node"]!!.jsonObject; assertTrue(malFits(novel, Seek(), Exploring.Novels)); assertFalse(malFits(novel, Seek(), Exploring.Manga))
    }
    /** What a catalog can't be narrowed by waits for the others. */
    @Test fun narrowed() {
        val s = Seek(genre = "Crime", topic = "Isekai", format = "TV"); assertEquals(s, s.on(Catalog.Tmdb, Exploring.Films))
        assertEquals("Crime" to null, s.on(Catalog.Trakt, Exploring.Films).let { it.genre to it.topic }); assertEquals("Isekai", s.on(Catalog.Mal, Exploring.Anime).topic)
        assertFalse(Seek(genre = HENTAI).on(Catalog.Mal, Exploring.Anime).any); assertFalse(Seek(genre = HENTAI).on(Catalog.Simkl, Exploring.Anime).any)
        // Every genre and topic offered there is one it knows.
        for (g in Catalog.Trakt.genresOf(Exploring.Films)!!) assertTrue("null" !in traktFilters(Seek(genre = g)), g)
    }

    private fun films(n: Net) { for (p in listOf("today", "week", "month")) n.answers["trending/${p}_100"] = """{"movies":[$simklFilm],"tv":[$simklShow],"anime":[$simklAnime]}"""; n.answers["genre/"] = "[$simklShow]"; n.answers["movies/month_500"] = "[$simklFilm]"; n.answers["tv/month_500"] = "[$simklShow]" }
    /** Simkl's rows name it, its files are asked for once an hour, genres' only once reached. */
    @Test fun simklRows() = runBlocking {
        val n = net(); films(n); val c = Catalogs(n, scope); var rows = emptyList<ExploreRow>()
        c.rows(Catalog.Simkl, Exploring.Films, Seek()) { rows = it }
        assertTrue(rows.size > 5 && rows.all { "Simkl" in it.name }, "${rows.map { it.name }}"); assertEquals(rows.size, rows.map { it.name }.toSet().size)
        assertEquals(listOf("movie/949"), rows[0].pager.items.map { it.url }); assertEquals(listOf("tv/77"), rows[1].pager.items.map { it.url })
        assertEquals(2, n.asked.size, "${n.asked}"); assertTrue(n.asked.none { "genre" in it })
        assertEquals("https://simkl.com/movies/1/heat", c.simklPage(rows[0].pager.items[0]))
        c.rows(Catalog.Simkl, Exploring.Anime, Seek()) { rows = it }; assertEquals("154587", rows[0].pager.items[0].url); assertEquals(3, n.asked.size)
        n.time += 3_700_000; c.rows(Catalog.Simkl, Exploring.Films, Seek()) {}; assertEquals(5, n.asked.size)
        c.rows(Catalog.Simkl, Exploring.Films, Seek(year = 1995)) { rows = it }; assertEquals(1, rows.size); assertEquals("movie/949", rows[0].pager.items.single().url)
        // Nobody's email, name or account goes with it.
        assertTrue(n.asked.all { it.startsWith("https://data.simkl.in/") })
    }
    @Test fun malRows() = runBlocking {
        val n = net(); n.answers["anime/ranking"] = """{"data":[${mal(52991, "Frieren")},${mal(9, "Unmapped", "movie", "Horror")}]}"""; n.answers["anime/season"] = n.answers["anime/ranking"]!!
        n.answers["graphql.anilist.co"] = """{"data":{"p0":{"media":[{"id":154587,"idMal":52991}]}}}"""
        val c = Catalogs(n, scope); var rows = emptyList<ExploreRow>(); c.rows(Catalog.Mal, Exploring.Anime, Seek()) { rows = it }
        assertEquals(6, rows.size); assertEquals(setOf("MyAnimeList"), rows.map { it.whose }.toSet()); assertEquals(listOf(ANILIST, TRACKED), rows[0].pager.items.map { it.source })
        // AniList is asked once for all the rows.
        assertEquals(1, n.asked.count { "anilist" in it && "52991" in it }, "${n.asked}")
        // Nor again for one it hasn't (the second), looked at another time.
        c.rows(Catalog.Mal, Exploring.Anime, Seek()) {}; assertEquals(1, n.asked.count { "anilist" in it }, "${n.asked}")
        c.rows(Catalog.Mal, Exploring.Anime, Seek(genre = "Horror")) { rows = it }; assertEquals(listOf("Unmapped"), rows[0].pager.items.map { it.name })
    }
    private val aniPage = """{"data":{"r0":{"pageInfo":{"hasNextPage":false},"media":[{"id":1,"type":"ANIME","title":{"english":"Bebop"},"coverImage":{"large":"https://p/1.jpg"},"format":"TV","averageScore":86}]}}}"""
    private fun baka(id: Int, name: String, language: String, more: String = "") = """{"id":$id,"state":"active","title":"$name","native_title":"N$id","type":"novel","original_language":"$language","rating":81.8,"year":2016,"status":"completed",
        "cover":{"x350":{"x1":"https://b/$id.jpg"}},"titles":[{"language":"en","title":"$name"},{"language":"ko-Latn","title":"Latin $id"}],"source":{"anilist":{"id":null},"my_anime_list":{"id":119184}}$more}"""
    private fun bakaPage(vararg all: String) = """{"pagination":{"next":null},"data":[${all.joinToString(",")}]}"""
    private fun x(k: Exploring, n: Net, s: Seek = Seek(), c: Catalog = Catalog.own(k)) = Store(n, scope).explore.also { x -> x.load(k, s, from = c); val end = System.currentTimeMillis() + 5000; while (x.busy && System.currentTimeMillis() < end) Thread.sleep(20) }
    private val aniNovels = """{"data":{"r0":{"media":[{"id":1,"type":"MANGA","format":"NOVEL","title":{"english":"Trend"},"coverImage":{"large":"https://p/1.jpg"}}]},"r2":{"media":[{"id":2,"type":"MANGA","format":"NOVEL","title":{"english":"Known"},"coverImage":{"large":"https://p/2.jpg"}}]},"r3":{"media":[{"id":3,"type":"MANGA","format":"NOVEL","title":{"english":"Japan's"},"coverImage":{"large":"https://p/3.jpg"}}]}}}"""
    /** Novels in Explore have Korea's and China's (wissem2410, Discord: nearly all were Japanese): AniList has none, MangaBaka does. */
    @Test fun novelsOfKoreaAndChina() {
        val n = net(); n.answers["graphql.anilist.co"] = aniNovels; n.answers["original_language=ko"] = bakaPage(baka(85266, "Solo Leveling", "ko"), baka(9, "unknown title (please report on Discord)", "ko").replace("\"N9\"", "null").replace("Latin 9", "Unknown title")); n.answers["original_language=zh"] = bakaPage(baka(86109, "Legend of Immortal", "zh-Hans-CN"))
        val x = x(Exploring.Novels, n)
        assertEquals(listOf("Trending", "Popular", "From Korea", "From China", "From Japan"), x.rows.map { it.name }); assertNull(x.failed)
        val t = x.rows[2].pager.items.single(); assertEquals(Title("Solo Leveling", "85266", BAKA, "https://b/85266.jpg", null, NovelParts.KIND, 2016, 8.18), t); assertTrue(t.explored); assertEquals("MangaBaka", x.rows[2].whose)
        assertTrue("N85266" in x.namesOf(t) && "Latin 85266" in x.namesOf(t))
        // Every way it writes Chinese; nothing for adults.
        val zh = n.asked.single { "original_language=zh" in it }; for (l in listOf("zh", "zh-Hans-CN", "zh-Hant-TW")) assertTrue("original_language=$l&" in zh.replace(" ", "&"), zh); assertTrue("content_rating=safe" in zh && "porn" !in zh && "erotica" !in zh)
        // MangaBaka away: AniList's are there all the same. Manga asks nothing of it.
        val off = net(); off.answers["graphql.anilist.co"] = aniNovels; x(Exploring.Novels, off).let { assertEquals(listOf("Trending", "Popular", "From Japan"), it.rows.map { r -> r.name }); assertNull(it.failed) }
        val m = net(); m.answers["graphql.anilist.co"] = aniNovels; x(Exploring.Manga, m); assertTrue(m.asked.none { "mangabaka" in it })
    }
    /** A novel AniList hasn't has a page: its story, facts, and the names the sources are searched by. */
    @Test fun pageOfABakaNovel() = runBlocking {
        val n = net(); n.answers["/v1/series/85266"] = """{"data":${baka(85266, "Solo Leveling", "ko", ""","description":"**THE WEAKEST!**\n\nE-rank *hunter* [Jinwoo](https://x/y).","genres":["action","martial_arts","tragedy"],"tags":["Dungeon","Web Novel"],"authors":["Chugong"],"final_volume":"14","total_chapters":"270","published":{"start_date":"2016-11-04","end_date":"2017-10-27"}""")}}"""
        val x = Store(n, scope).explore; val t = Title("Solo Leveling", "85266", BAKA, null, null, NovelParts.KIND); val d = x.details(t)
        assertEquals("THE WEAKEST!\n\nE-rank hunter Jinwoo.", d.plot); assertEquals(listOf("Action", "Martial arts"), d.tags); assertEquals("Completed", d.status); assertEquals(t.key, d.title.key); assertEquals("119184", d.ids["mal"])
        val f = d.facts.toMap(); assertEquals("Chugong", f["Story"]); assertEquals("14", f["Volumes"]); assertEquals("South Korea", f["Country of origin"]); assertEquals("Dungeons", f["Themes"]); assertEquals("Novel", f["Format"])
        assertTrue("N85266" in x.namesOf(t)); assertEquals("270 chapters", x.about(t)?.seasons)
        assertEquals(tr("It isn't there any more"), runCatching { x.details(t.copy(url = "7")) }.exceptionOrNull()?.message)
    }
    /** MyAnimeList's novel that AniList hasn't opened nothing ("not found"): MangaBaka has it by the same number. */
    @Test fun malNovelOpensAtBaka() = runBlocking {
        val n = net(); n.answers["graphql.anilist.co"] = """{"data":{"p0":{"media":[]}}}"""; n.answers["/v1/source/my-anime-list/119184"] = """{"data":{"series":[${baka(85266, "Solo Leveling", "ko")}]}}"""
        val s = Store(n, scope); assertEquals("$BAKA|85266", s.catalogued(Title("Solo Leveling", "mal-manga/119184", TRACKED, null, null, NovelParts.KIND))?.key)
        assertEquals("$BAKA|5", s.catalogued(Title("Mine", "mangabaka/5", TRACKED, null, null, NovelParts.KIND))?.key)
    }
    /** Searched and browsed by filters, novels have Korea's and China's too; manga AniList's alone. */
    @Test fun novelsFoundAbroad() = runBlocking {
        val n = net(); n.answers["graphql.anilist.co"] = """{"data":{"Page":{"media":[{"id":1,"type":"MANGA","format":"NOVEL","title":{"english":"One"}},{"id":2,"type":"MANGA","format":"NOVEL","title":{"english":"Two"}}]}}}"""; n.answers["mangabaka"] = bakaPage(baka(85266, "Solo Leveling", "ko"))
        val x = Store(n, scope).explore
        assertEquals(listOf("One", "Two", "Solo Leveling"), x.find(Exploring.Novels, "solo leveling").items.map { it.name }); assertTrue("q=solo%20leveling" in n.asked.last())
        assertEquals(listOf("One", "Solo Leveling", "Two"), x.browse(Exploring.Novels, Seek(genre = "Romance"), order = FindOrder.New).items.map { it.name }); assertTrue("genre=romance" in n.asked.last() && "published_start_date_upper=2026-12-24" in n.asked.last())
        val many = n.asked.size; x.find(Exploring.Manga, "one"); assertTrue(n.asked.drop(many).none { "mangabaka" in it })
    }
    /** MangaBaka's own catalog, turned on in Settings: manga and novels, by language too, which AniList's novels aren't. */
    @Test fun bakaCatalog() {
        assertTrue(Catalog.Baka.has(Exploring.Novels) && Catalog.Baka.has(Exploring.Manga) && !Catalog.Baka.has(Exploring.Anime) && !Catalog.Baka.has(Exploring.Films)); assertFalse(Catalog.Baka in Prefs().catalogsOn())
        assertEquals("ko", Seek(language = "ko").on(Catalog.Baka, Exploring.Novels).language); assertNull(Seek(language = "ko").on(Catalog.AniList, Exploring.Novels).language)
        val n = net(); n.answers["mangabaka"] = bakaPage(baka(85266, "Solo Leveling", "ko"), baka(5, "On AniList", "ja").replace("\"anilist\":{\"id\":null}", "\"anilist\":{\"id\":77}"))
        val x = x(Exploring.Novels, n, c = Catalog.Baka); assertEquals(listOf("Trending", "Popular", "From Korea", "From China", "Best rated"), x.rows.map { it.name })
        assertEquals(listOf("$BAKA|85266", "$ANILIST|77"), x.rows[0].pager.items.map { it.key }); assertTrue(n.asked.none { "graphql" in it })
        val k = net(); k.answers.putAll(n.answers); assertEquals(listOf("Trending", "Popular", "Best rated"), x(Exploring.Novels, k, Seek(language = "ko", genre = "Romance", year = 2024, rating = 8, status = "FINISHED"), Catalog.Baka).rows.map { it.name })
        for (w in listOf("original_language=ko", "genre=romance", "published_start_date_lower=2024-01-01", "rating_lower=80", "status=completed", "type=novel")) assertTrue(k.asked.all { w in it }, w)
        assertTrue("content_rating=pornographic" in bakaQuery(Seek(genre = HENTAI), true, false)); assertTrue("content_rating=safe" !in bakaQuery(Seek(), true, true))
        for (t in bakaTopics) { assertTrue(t in animeTopics); assertTrue(bakaQuery(Seek(topic = t), true, false).let { "genre=" in it || "tag=" in it }) }
    }
    /** The switch flipped back and forth asks each service once (AniList refused the owner's, 30 a minute being all it answers); Try again and half an hour ask anew. */
    @Test fun flippedAsksOnce() {
        val n = net(); films(n); n.answers["graphql.anilist.co"] = aniPage; val x = Store(n, scope).explore; fun ani() = n.asked.count { "anilist" in it }
        fun show(c: Catalog, again: Boolean = false) { x.load(Exploring.Anime, Seek(), again, c); val end = System.currentTimeMillis() + 5000; while (x.busy && System.currentTimeMillis() < end) Thread.sleep(20) }
        show(Catalog.AniList); assertEquals("1", x.rows.first().pager.items.single().url); assertEquals(1, ani())
        repeat(5) { show(Catalog.Simkl); assertEquals("154587", x.rows.first().pager.items.single().url); show(Catalog.AniList); assertEquals("1", x.rows.first().pager.items.single().url) }
        assertEquals(1, ani()); assertNull(x.failed); assertTrue(x.lead.isNotEmpty())
        show(Catalog.AniList, again = true); assertEquals(2, ani())
        n.time += 31 * 60_000; show(Catalog.Simkl); show(Catalog.AniList); assertEquals(3, ani())
    }
    /** Told to wait, Explore says so and asks again by itself when it may. */
    @Test fun waitsAndAsksAgain() {
        val n = net(); n.answers["graphql.anilist.co"] = aniPage; n.waits = 1; val x = Store(n, scope).explore
        x.load(Exploring.Anime, Seek()); fun until(ms: Long, ok: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!ok() && System.currentTimeMillis() < end) Thread.sleep(20); assertTrue(ok()) }
        until(4000) { x.failed == tr("AniList asks to wait a minute") && !x.busy }; assertEquals(1, n.asked.count { "anilist" in it })
        until(12_000) { x.rows.isNotEmpty() }; assertNull(x.failed); assertEquals(2, n.asked.count { "anilist" in it })
    }
    /** A title of AniList's whose connection was dead is asked for once more; failing again, it says so in words, never "timeout" nor as if the page were left. */
    @Test fun asksOnceMore() = runBlocking {
        val timeout: suspend () -> Unit = { throw java.net.SocketTimeoutException("timeout") }; val slow: suspend () -> Unit = { withTimeout(1) { delay(5_000) } }
        val offline: suspend () -> Unit = { throw java.net.UnknownHostException("Unable to resolve host \"graphql.anilist.co\"") }
        val t = Title("Bebop", "1", ANILIST, type = "Anime")
        suspend fun tried(vararg f: suspend () -> Unit): Pair<Result<Details>, Int> {
            val n = net(); n.answers["graphql.anilist.co"] = """{"data":{"Media":{"id":1,"type":"ANIME","title":{"english":"Bebop"},"description":"Bounty hunters."}}}"""; n.faults += f
            val got = runCatching { Store(n, scope).explore.details(t) }; return got to n.asked.count { "anilist" in it }
        }
        for (f in listOf(timeout, slow)) {
            tried(f).let { (d, asked) -> assertEquals("Bounty hunters.", d.getOrThrow().plot); assertEquals(2, asked) }
            tried(f, f).let { (d, asked) -> val e = d.exceptionOrNull(); assertEquals(tr("AniList isn't reachable"), e?.message); assertFalse(e is CancellationException); assertEquals(2, asked) }
        }
        tried(offline).let { (d, asked) -> assertEquals(tr("There is no connection"), d.exceptionOrNull()?.message); assertEquals(1, asked) }
    }
    /** One list that fails leaves the others; all of them failing says so. */
    @Test fun someFail() = runBlocking {
        val n = net(); n.answers["movies/trending"] = """[{"watchers":1,"movie":{"title":"Heat","year":1995,"ids":{"tmdb":949},"images":{"poster":["p.webp"]}}}]"""
        val c = Catalogs(n, scope); var rows = emptyList<ExploreRow>(); c.rows(Catalog.Trakt, Exploring.Films, Seek()) { rows = it }
        assertEquals(1, rows.size); n.answers.clear(); assertFails { c.rows(Catalog.Trakt, Exploring.Films, Seek()) {} }
        Unit
    }
    @Test fun planned() {
        fun l(name: String, type: String, shelf: OnList = OnList.Planning, manga: Boolean = false, novel: Boolean = false, at: Long = 0) = Listed(Title(name, name, TMDB, null, null, type), shelf, manga, null, 0, 0, null, at = at, novel = novel)
        val all = listOf(l("Old", "Movie", at = 1), l("New", "TvSeries", at = 2), l("Seen", "Movie", OnList.Completed), l("Anime", "Anime"), l("Manga", MangaParts.KIND, manga = true), l("Novel", MangaParts.KIND, manga = true, novel = true))
        assertEquals(listOf("New", "Old"), plannedIn(all, Exploring.Films).map { it.title.name }); assertEquals(listOf("Anime"), plannedIn(all, Exploring.Anime).map { it.title.name })
        assertEquals(listOf("Manga"), plannedIn(all, Exploring.Manga).map { it.title.name }); assertEquals(listOf("Novel"), plannedIn(all, Exploring.Novels).map { it.title.name })
    }

    /** A title pressed in a catalog opens its page and never Search (the owner): an add-on's own, a tracker's by its number or its name; one nothing knows says so and stays. */
    @Test fun pressedOpensItsPage() = runBlocking {
        val n = net(); val store = Store(n, scope); val nav = Nav(); store.start().join(); val tab = nav.tab
        fun t(name: String, url: String, source: String, type: String) = Title(name, url, source, null, null, type, 2023)
        suspend fun press(t: Title): Title? { nav.stack.clear(); store.notice = null; nav.openCatalogued(store, t); withTimeoutOrNull(5000) { while (nav.stack.isEmpty() && store.notice == null) delay(10) }; return (nav.stack.lastOrNull() as? Screen.DetailsOf)?.title }
        val own = t("A film", "movie|tt1", "Cinemeta", "Movie"); assertEquals(own, press(own))
        n.answers["idMal_in:[52991]"] = """{"data":{"p0":{"media":[{"id":154587,"idMal":52991}]}}}"""
        press(t("Frieren", "mal/52991", TRACKED, "Anime"))!!.let { assertEquals(ANILIST, it.source); assertEquals("154587", it.url) }
        press(t("Berserk", "anilist-manga/30002", TRACKED, MangaParts.KIND))!!.let { assertEquals(ANILIST, it.source); assertEquals("30002", it.url) }
        assertNull(press(t("Nobody knows", "mal-manga/9", TRACKED, MangaParts.KIND))); assertEquals(tr("{1} not found", "Nobody knows"), store.notice)
        assertEquals(tab, nav.tab); assertEquals("", nav.query.text.toString())
    }

    private fun ComposeUiTest.shot(name: String) { System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) } }
    private fun ComposeUiTest.settle() = repeat(5) { Thread.sleep(80); waitForIdle() }
    /** A remote's Down until [s] has the focus, in sight. */
    private fun ComposeUiTest.downTo(s: String) {
        // A poster's name is beneath what takes the focus.
        fun on() = onAllNodesWithText(s).fetchSemanticsNodes().any { n -> val t = n.boundsInRoot; onAllNodes(isFocused()).fetchSemanticsNodes().any { val b = it.boundsInRoot; t.width > 0 && t.left >= b.left && t.left < b.right && t.top >= b.top && t.top < b.bottom + 30 } }
        waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
        for (i in 0 until 12) { if (on()) return; onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.DirectionDown) }; settle() }
        assertTrue(on(), "a remote's Down never came to $s")
    }
    private fun ComposeUiTest.has(s: String) = onAllNodesWithText(s).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.explore(tv: Boolean, lang: String, signedIn: Boolean, set: (Prefs) -> Prefs, answers: (Net) -> Unit = {}, then: ComposeUiTest.(Store, Nav) -> Unit) {
        val n = net(tv); films(n)
        for (x in listOf("movies", "shows")) for (p in listOf("trending", "popular", "watched/weekly", "anticipated")) { val k = x.dropLast(1); n.answers["$x/$p"] = (1..12).joinToString(",", "[", "]") { """{"$k":{"title":"Trakt $k $it","year":2026,"ids":{"tmdb":$it},"rating":8.0,"images":{"poster":["p.webp"]}}}""" } }
        n.answers["sync/watchlist"] = """[{"type":"movie","listed_at":"2026-11-28T15:08:27.000Z","movie":{"title":"On my watchlist","ids":{"trakt":7,"tmdb":77},"images":{"poster":["p.webp"]}}}]"""
        for (x in listOf("watched/movies", "watched/shows", "playback", "sync/collection")) n.answers[x] = "[]"
        n.answers["recommendations/movies"] = """[{"title":"Picked for me","year":2026,"ids":{"tmdb":5},"images":{"poster":["p.webp"]}}]"""; n.answers["recommendations/shows"] = "[]"
        answers(n); if (signedIn) n.secrets["trackers-$MAIN"] = """{"Trakt":{"token":"T"}}"""
        val store = Store(n, scope); val nav = Nav(); runBlocking { store.start().join(); Lang.use(lang) }; store.setPrefs { set(it.copy(lookAsked = true, graphics = Graphics.Light)) }
        val (w, h) = if (tv) 960.dp to 540.dp else 390.dp to 844.dp
        try {
            setContent { CompositionLocalProvider(LocalStore provides store, LocalNav provides nav, LocalType provides rememberType(), LocalWide provides tv) { val moves = LocalFocusManager.current
                // As the window does (Main.kt): an arrow nothing took moves the focus.
                Box(Modifier.size(w, h).background(Ink.base).onKeyEvent { e -> e.type == KeyEventType.KeyDown && when (e.key) { Key.DirectionDown -> moves.moveFocus(FocusDirection.Down); Key.DirectionUp -> moves.moveFocus(FocusDirection.Up); Key.DirectionRight -> moves.moveFocus(FocusDirection.Right); Key.DirectionLeft -> moves.moveFocus(FocusDirection.Left); else -> false } }) { if (nav.stack.isEmpty()) ExploreScreen(nav) } } }
            settle(); then(store, nav)
        } finally { runBlocking { Lang.use("en") } }
    }
    private val everything: (Prefs) -> Prefs = { p -> Catalog.entries.fold(p) { a, c -> a.withCatalog(c, true) } }

    /** Trakt's catalog for one signed in there: their plan to watch, what it recommends, then its rows; switched to Simkl with a press, on a phone and a TV. */
    @Test fun ownListsFirst() { if (TrackerIds.trakt.isEmpty()) return; for ((tv, lang) in listOf(false to "en", false to "ta", true to "en", true to "zh")) runComposeUiTest {
        explore(tv, lang, true, { everything(it).showing(Exploring.Films, Catalog.Trakt) }) { s, _ ->
            if (tv) { shot("catalogs-trakt-tv-top-$lang"); downTo("On my watchlist") }
            waitUntil(timeoutMillis = 8000) { has(tr("Your plan to watch")) && has(tr("Recommended for you")) }; assertTrue(has("On my watchlist")); shot("catalogs-trakt-${if (tv) "tv" else "phone"}-$lang")
            assertFalse(has(tr("Have a {1} account?", "Trakt")))
            // Their lists turned off in Settings: gone.
            if (!tv) { runOnIdle { s.setPrefs { it.copy(explorer = it.explorer.copy(mine = false)) } }; settle(); assertFalse(has(tr("Your plan to watch"))); assertFalse(has(tr("Recommended for you"))); assertTrue(has(tr("Trending films")))
            runOnIdle { s.setPrefs { it.copy(explorer = it.explorer.copy(mine = true)) } }; settle() }
            // Up to the head, where the category is, then Right to the switch and along it.
            if (tv) { repeat(6) { onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.DirectionUp) }; settle() }
                for (i in 0 until 6) if (onAllNodes(isFocused() and hasText("Simkl")).fetchSemanticsNodes().isEmpty()) { onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.DirectionRight) }; settle() }
                onNode(isFocused() and hasText("Simkl")).performKeyInput { pressKey(Key.Enter) }; settle(); shot("catalogs-switch-tv-$lang"); downTo("Heat")
            } else { onAllNodesWithText("Simkl")[0].performClick(); settle() }
            assertEquals("simkl", s.prefs.exploreFrom); assertTrue(has(tr("Simkl Trending Today: films")), "Simkl's rows"); assertFalse(has(tr("Your plan to watch")))
            shot("catalogs-simkl-${if (tv) "tv" else "phone"}-$lang")
        }
    } }
    /** Novels in Explore on a phone and a TV: Korea's row there with whose it is, its novel opening on a page that leads to MangaBaka. */
    @Test fun koreanNovelOpens() { for ((tv, lang) in listOf(false to "en", false to "ta", true to "en", true to "zh")) runComposeUiTest {
        fun some(l: String) = bakaPage(*(1..12).map { baka((if (l == "ko") 100 else 200) + it, "Novel $l $it", l) }.toTypedArray())
        explore(tv, lang, false, { it.copy(categories = false).exploring(Exploring.Novels) }, { n -> n.answers["graphql.anilist.co"] = aniNovels; n.answers["original_language=ko"] = some("ko"); n.answers["original_language=zh"] = some("zh")
            n.answers["/v1/series/101"] = """{"data":${baka(101, "Novel ko 1", "ko", ""","description":"The weakest hunter of all.","genres":["action","fantasy"],"tags":["Dungeon"],"authors":["Chugong"],"total_chapters":"270","published":{"start_date":"2016-11-04"}""")}}""" }) { s, nav ->
            waitUntil(timeoutMillis = 8000) { s.explore.rows.size == 5 && !s.explore.busy }; settle(); val kind = if (tv) "tv" else "phone"
            if (tv) { if (onAllNodes(isFocused()).fetchSemanticsNodes().isEmpty()) { onAllNodesWithText("Trend").onLast().performClick(); nav.stack.clear(); settle() }; downTo("Novel ko 1") }
            else { onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(tr("From Korea"))); settle() }
            assertTrue(has(tr("From Korea"))); shot("novels-abroad-$kind-$lang")
            runOnIdle { nav.openCatalogued(s, s.explore.rows[2].pager.items[0]) }; settle(); assertEquals("$BAKA|101", (nav.stack.single() as Screen.DetailsOf).title.key)
        }
    } }
    @Test fun bakaNovelsPage() { for ((tv, lang) in listOf(false to "en", false to "ta", true to "en", true to "zh")) runComposeUiTest {
        val n = net(tv); n.answers["/v1/series/101"] = """{"data":${baka(101, "Novel ko 1", "ko", ""","description":"The weakest hunter of all.","genres":["action","fantasy"],"tags":["Dungeon"],"authors":["Chugong"],"total_chapters":"270","published":{"start_date":"2016-11-04"}""")}}"""
        val store = Store(n, scope); val nav = Nav(); runBlocking { store.start().join(); Lang.use(lang) }; store.setPrefs { it.copy(lookAsked = true, graphics = Graphics.Light) }
        try {
            setContent { CompositionLocalProvider(LocalStore provides store, LocalNav provides nav, LocalType provides rememberType(), LocalWide provides tv) { Box(Modifier.size(if (tv) 960.dp else 390.dp, if (tv) 540.dp else 844.dp).background(Ink.base)) { ExploredScreen(remember { Screen.DetailsOf(Title("Novel ko 1", "101", BAKA, null, null, NovelParts.KIND)) }, nav) } } }
            waitUntil(timeoutMillis = 8000) { has("The weakest hunter of all.") }; settle(); assertTrue(has(tr("View on {1}", "MangaBaka"))); shot("baka-page-${if (tv) "tv" else "phone"}-$lang")
        } finally { runBlocking { Lang.use("en") } }
    } }
    /** Not signed in: a line to do so that opens Settings' Trackers; TMDB's catalog hasn't one. */
    @Test fun linkOffered() { if (TrackerIds.simkl.isEmpty()) return; for (tv in listOf(false, true)) runComposeUiTest {
        explore(tv, "en", false, { it.withCatalog(Catalog.Simkl, true).showing(Exploring.Films, Catalog.Simkl) }) { _, nav ->
            if (tv) downTo("Have a Simkl account?"); onNodeWithText("Have a Simkl account?").assertExists(); shot("catalogs-link-${if (tv) "tv" else "phone"}")
            if (tv) onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.Enter) } else onNodeWithText("Have a Simkl account?").performClick(); settle(); assertEquals(Part.Trackers, (nav.stack.last() as Screen.Setting).page)
        }
    } }
    /** Trailers to swipe through, in every catalog of films and shows; a filter chosen, or anime: none of them. */
    @Test fun trailersInAll() { for (c in listOf(Catalog.Tmdb, Catalog.Nuvio, Catalog.Simkl, Catalog.Trakt, Catalog.Addons)) for (tv in listOf(false, true)) { if (!c.usable) continue; runComposeUiTest {
        explore(tv, "en", false, { everything(it).showing(Exploring.Films, c) }, { n ->
            for (from in listOf("/discover/", "/trending/")) n.answers[from] = (1..12).joinToString(",", """{"total_pages":1,"results":[""", "]}") { """{"id":$it,"title":"Soon $it","release_date":"2027-02-10","poster_path":"/p.jpg","backdrop_path":"/w.jpg"}""" }
            n.answers["addon.x/manifest.json"] = """{"id":"x","name":"X","version":"1","types":["movie"],"resources":["catalog"],"catalogs":[{"type":"movie","id":"top","name":"Top"}]}"""
            n.answers["addon.x/catalog"] = (1..12).joinToString(",", """{"metas":[""", "]}") { """{"id":"tt$it","type":"movie","name":"Of X $it","poster":"p.webp"}""" }
        }) { s, nav ->
            s.setKeys { it.copy(tmdb = "k") }
            if (c == Catalog.Addons) { runBlocking { assertTrue(s.addAddon("https://addon.x").await()) }; settle() }
            try { waitUntil(timeoutMillis = 8000) { s.explore.trailers.isNotEmpty() } } catch (e: Throwable) { shot("BAD-trailers-in-${c.id}"); throw AssertionError("none in $c, tv $tv", e) }; settle()
            // The app's rail has the focus where no row takes it at once.
            if (tv && onAllNodes(isFocused()).fetchSemanticsNodes().isEmpty()) { onAllNodes(hasText(c.label) and hasClickAction()).onFirst().requestFocus(); settle() }
            // Whichever of its cards is under what had the focus.
            fun onOne() = onAllNodes(isFocused() and hasContentDescription(tr("Trailer") + ": ", substring = true)).fetchSemanticsNodes().isNotEmpty()
            if (tv) { for (i in 0 until 8) if (!onOne()) { onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.DirectionDown) }; settle() }; assertTrue(onOne(), "a remote's Down never came to them in $c") } else { onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText(tr("Trailers"))) or hasScrollToNodeAction() and hasAnyDescendant(hasScrollToNodeAction())).performScrollToNode(hasText(tr("Trailers"))); settle() }
            assertTrue(has(tr("Trailers")), "$c"); shot("trailers-in-${c.id}-${if (tv) "tv" else "phone"}")
            runOnIdle { nav.seek = Seek(genre = "Action") }; settle(); assertFalse(has(tr("Trailers")), "$c, filtered")
        }
    } } }
    /** The switch: two share the line's width; more than fit are swiped along, the one chosen in sight whichever it is. */
    @Test fun switchLine() { for (lang in listOf("en", "ta")) for (names in listOf(listOf("Nuvio", "Simkl"), Catalog.entries.map { it.label } + "MyAnimeList again")) for (c in names.indices) runComposeUiTest {
        runBlocking { Lang.use(lang) }; var got = -1
        setContent { CompositionLocalProvider(LocalType provides rememberType(), LocalStore provides Store(net(), scope)) { Box(Modifier.size(358.dp, 60.dp)) { SwitchLine(names, c) { got = it } } } }
        settle(); val b = onNodeWithText(names[c]).fetchSemanticsNode().boundsInRoot; val whole = onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue(b.left >= whole.left && b.right <= whole.right && b.width > 0, "${names[c]} isn't in sight: $b of $whole")
        if (names.size == 2) { onNodeWithText(names[1 - c]).performClick(); waitForIdle(); assertEquals(1 - c, got) }
        if (c == names.size / 2) shot("switch-${names.size}-$lang")
        runBlocking { Lang.use("en") }
    } }
}

/** The services themselves, with this build's own numbers: CATALOGS=1 ./gradlew :shared:jvmTest --tests '*CatalogsLive*' */
class CatalogsLiveTest {
    @Test fun live() { if (System.getenv("CATALOGS") == null) return; runBlocking {
        val scope = CoroutineScope(Dispatchers.Default); val c = Catalogs(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope)
        for ((from, k) in listOf(Catalog.Trakt to Exploring.Films, Catalog.Simkl to Exploring.Films, Catalog.Simkl to Exploring.Anime, Catalog.Mal to Exploring.Anime, Catalog.Mal to Exploring.Manga, Catalog.Mal to Exploring.Novels, Catalog.Baka to Exploring.Manga, Catalog.Baka to Exploring.Novels)) for (s in listOf(Seek(), Seek(genre = "Action", rating = 7))) {
            val at = System.currentTimeMillis(); var rows = emptyList<ExploreRow>(); c.rows(from, k, s) { rows = it }
            println("LIVE $from $k ${s.genre} ${System.currentTimeMillis() - at} ms: " + rows.joinToString { "${it.name} ${it.pager.items.size} (${it.pager.items.count { t -> t.explored }} opened by number, e.g. ${it.pager.items.firstOrNull()?.name})" })
            assertTrue(rows.isNotEmpty(), "$from $k")
        }
    } }
}
