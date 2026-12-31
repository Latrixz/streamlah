package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

class TrackersTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Net(real: Platform) : Platform by real {
        val files = HashMap<String, String>(); val secrets = HashMap<String, String>(); val sent = ArrayList<String>(); var clock = 10_000_000L; var down = false
        /** Answers by what the address holds. */
        val answers = LinkedHashMap<String, (String) -> Answer>()
        override fun now() = clock
        override val version = "1"
        override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun secret(name: String) = secrets[name]; override suspend fun keepSecret(name: String, text: String?) { if (text == null) secrets.remove(name) else secrets[name] = text }
        var back: (String) -> String? = { null }
        override suspend fun signIn(name: String, url: String, back: String) = this.back(url)
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            if (down) throw java.io.IOException("down")
            sent += "${method ?: if (body == null) "GET" else "POST"} ${url.substringBefore("?client_id")} ${headers["Authorization"] ?: "-"} ${body ?: ""}"
            return answers.entries.lastOrNull { it.key in url + " " + body }?.value?.invoke(body.orEmpty()) ?: Answer(200, "{}".encodeToByteArray())
        }
        fun on(key: String, code: Int = 200, text: () -> String) { answers.remove(key); answers[key] = { Answer(code, text().encodeToByteArray()) } }
    }
    private fun net() = Net(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
    private suspend fun made(n: Net, vararg on: Tracker, who: String = MAIN): Trackers { n.secrets["trackers-$who"] = buildJsonObject { for (t in on) put(t.name, buildJsonObject { put("token", "T-${t.id}"); put("refresh", "R") }) }.toString(); return Trackers(n, scope) { who }.also { it.start() } }
    private val film = Watch("A film", true, false, 2020, null, null, mapOf("imdb" to "tt1", "tmdb" to "5"))
    private val ep = Watch("A show", false, false, 2020, 2, 7, mapOf("imdb" to "tt2"))
    private val ani = Watch("An anime", false, true, 2020, 1, 5, mapOf("mal" to "10", "anilist" to "20"))
    private fun Net.list(status: String?, at: Int, total: Int?) { on("graphql.anilist.co") { """{"data":{"Media":{"id":20,"idMal":10,"episodes":$total,"mediaListEntry":${if (status == null) "null" else """{"status":"$status","progress":$at}"""}}}}""" } }

    @Test fun trakt() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Trakt)
        t.now(ep, "start", .1f); t.owe("k1", ep, true, 1f); delay(50)
        assertTrue(n.sent[0].startsWith("POST https://api.trakt.tv/scrobble/start Bearer T-trakt")); assertTrue(""""episode":{"season":2,"number":7}""" in n.sent[0] && """"imdb":"tt2"""" in n.sent[0] && """"progress":10""" in n.sent[0])
        assertTrue("scrobble/stop" in n.sent[1] && """"progress":100""" in n.sent[1]); assertEquals(0, t.waiting)
        // Without a title it can name, nothing is said.
        t.owe("k2", ep.copy(ids = mapOf("mal" to "1")), true, 1f); delay(30); assertEquals(2, n.sent.size); assertEquals(0, t.waiting)
        // Lost on the way, it is told later, and once.
        n.down = true; t.owe("k3", film, true, 1f); delay(30); assertEquals(1, t.waiting); t.owe("k3", film, true, 1f); assertEquals(1, t.waiting)
        n.down = false; t.send(); assertEquals(1, t.waiting); n.clock += 40_000; t.send(); assertEquals(0, t.waiting); assertEquals(3, n.sent.size); assertTrue(""""movie"""" in n.sent[2])
        // A place is worth an hour, what was seen a week.
        n.down = true; t.owe("a", film, false, .5f); t.owe("b", film, true, 1f); delay(30); n.down = false; n.clock += 3_700_000; t.send(); delay(20); assertEquals(4, n.sent.size); assertEquals(0, t.waiting)
        // Kept over a start.
        n.down = true; t.owe("c", film, true, 1f); delay(50); val again = made(n, Tracker.Trakt); assertEquals(1, again.waiting); n.down = false; n.clock += 60_000; again.send(); assertEquals(0, again.waiting)
    }
    @Test fun kinds() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Trakt, Tracker.AniList); n.list(null, 0, 12)
        val both = ani.copy(ids = ani.ids + ("imdb" to "tt9"))
        suspend fun told(w: Watch): List<String> { n.sent.clear(); t.owe("k${System.nanoTime()}", w, true, 1f); delay(60); assertEquals(0, t.waiting); return listOfNotNull("trakt".takeIf { n.sent.any { "scrobble" in it } }, "anilist".takeIf { n.sent.any { "SaveMedia" in it } }) }
        assertEquals(listOf("trakt", "anilist"), told(both))
        // Anime to AniList and not to Trakt; a source that calls it a series changes nothing.
        t.choose(Tracker.Trakt, Kindof.Anime).join(); assertEquals(listOf("anilist"), told(both)); assertEquals(listOf("anilist"), told(both.copy(anime = false))); assertEquals(listOf("trakt"), told(ep)); assertEquals(listOf("trakt"), told(film))
        // A source's "series" with only an IMDb number: Trakt's genres say it is anime, so Trakt isn't told; a drama still is.
        val shown = ep.copy(ids = mapOf("imdb" to "tt5")); n.on("search/imdb/tt5") { """[{"type":"show","show":{"title":"A show","genres":["anime","action"]}}]""" }; assertEquals(emptyList(), told(shown))
        n.on("search/imdb/tt5") { """[{"type":"show","show":{"title":"A show","genres":["drama"]}}]""" }; assertEquals(emptyList(), told(shown)) // kept: asked once per title
        n.on("search/imdb/tt3") { """[{"type":"show","show":{"title":"Another","genres":["drama"]}}]""" }; assertEquals(listOf("trakt"), told(ep.copy(ids = mapOf("imdb" to "tt3"))))
        // Unsure (Trakt didn't answer): not told yet, kept for later.
        n.on("search/imdb/tt4", 503) { "" }; n.sent.clear(); t.owe("unsure", ep.copy(ids = mapOf("imdb" to "tt4")), true, 1f); delay(60); assertEquals(1, t.waiting); assertTrue(n.sent.none { "scrobble" in it })
        n.on("search/imdb/tt4") { "[]" }; n.clock += 60_000; t.send(); delay(30); assertEquals(0, t.waiting); assertTrue(n.sent.any { "scrobble" in it })
        t.choose(Tracker.Trakt, Kindof.Films).join(); assertEquals(emptyList(), told(film)); t.choose(Tracker.Trakt, Kindof.Films).join(); assertEquals(listOf("trakt"), told(film))
        // Kept over a start, and over a new token.
        assertEquals(setOf(Kindof.Anime), Trackers(n, scope) { MAIN }.also { it.start() }.logins.getValue(Tracker.Trakt).not)
        var first = true; n.answers["scrobble"] = { if (first) { first = false; Answer(401, ByteArray(0)) } else Answer(201, "{}".encodeToByteArray()) }; n.on("auth.trakt.tv/oauth/token") { """{"access_token":"NEW","refresh_token":"R2"}""" }
        told(film); assertEquals("NEW", t.logins.getValue(Tracker.Trakt).token); assertEquals(setOf(Kindof.Anime), t.logins.getValue(Tracker.Trakt).not)
    }
    @Test fun renews() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Trakt); var first = true
        n.answers["scrobble"] = { if (first) { first = false; Answer(401, ByteArray(0)) } else Answer(201, "{}".encodeToByteArray()) }
        n.on("auth.trakt.tv/oauth/token") { """{"access_token":"NEW","refresh_token":"R2","expires_in":604800}""" }
        t.owe("k", film, true, 1f); delay(50); assertEquals(0, t.waiting); assertTrue(n.sent.last().contains("Bearer NEW")); assertTrue("NEW" in n.secrets["trackers-main"]!! && "R2" in n.secrets["trackers-main"]!!)
        // A bad moment doesn't sign anyone out; a refusal does.
        n.on("scrobble", 401) { "" }; n.on("auth.trakt.tv/oauth/token", 503) { "" }; t.owe("k2", film, true, 1f); delay(50); assertTrue(t.any)
        n.on("auth.trakt.tv/oauth/token", 400) { "{}" }; n.clock += 60_000; t.send(); assertFalse(t.any); assertNull(n.secrets["trackers-main"])
    }
    @Test fun anime() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.AniList)
        suspend fun says(status: String?, at: Int, total: Int?, w: Watch = ani, watched: Boolean = true): String? { n.sent.clear(); n.list(status, at, total); if (watched) t.owe("x${n.sent.hashCode()}${System.nanoTime()}", w, true, 1f) else t.now(w, "start", .1f); delay(40); return n.sent.firstOrNull { "SaveMediaListEntry" in it }?.substringAfter("\"variables\":") }
        assertEquals("""{"mediaId":20,"status":"CURRENT","progress":5}}""", says(null, 0, 12)); assertEquals("""{"mediaId":20,"status":"COMPLETED","progress":5}}""", says("CURRENT", 4, 5)); assertEquals("""{"mediaId":20,"status":"REPEATING","progress":5}}""", says("REPEATING", 2, 12))
        // Never back, never past the end, never over what a person chose.
        assertNull(says("CURRENT", 9, 12)); assertNull(says("COMPLETED", 12, 12)); assertNull(says("CURRENT", 1, 3)); assertNull(says(null, 0, 12, ani.copy(number = 0))); assertNull(says("DROPPED", 2, 12, watched = false)); assertNull(says("COMPLETED", 12, 12, watched = false))
        assertEquals("""{"mediaId":20,"status":"CURRENT"}}""", says("PLANNING", 0, 12, watched = false)); assertEquals("""{"mediaId":20,"status":"COMPLETED"}}""", says("CURRENT", 0, 1, ani.copy(film = true, number = null)))
        // It says no in an answer that looks like yes: told again later.
        n.on("SaveMediaListEntry") { """{"errors":[{"message":"x"}]}""" }; n.list(null, 0, 12); n.on("SaveMediaListEntry") { """{"errors":[{"message":"x"}]}""" }; t.owe("e", ani, true, 1f); delay(40); assertEquals(1, t.waiting)
    }
    @Test fun mal() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Mal)
        n.on("api.myanimelist.net/v2/anime/10?") { """{"num_episodes":12,"my_list_status":{"status":"watching","num_episodes_watched":4}}""" }
        t.owe("k", ani, true, 1f); delay(50); assertEquals("PATCH https://api.myanimelist.net/v2/anime/10/my_list_status Bearer T-mal status=watching&num_watched_episodes=5", n.sent.last())
        // By its name, where that is beyond doubt; not otherwise.
        fun found(vararg m: String) = n.on("query(\$search") { """{"data":{"Page":{"media":[${m.joinToString(",")}]}}}""" }
        fun m(id: Int, name: String, year: Int, format: String = "TV") = """{"id":$id,"idMal":${id + 100},"format":"$format","seasonYear":$year,"title":{"romaji":"$name"}}"""
        n.on("v2/anime/131?") { """{"num_episodes":0}""" }
        found(m(31, "My Show 2nd Season", 2021), m(32, "My Show", 2020)); n.sent.clear(); t.owe("n", Watch("My Show Season 2 (Dub)", false, true, 2021, 1, 3, emptyMap()), true, 1f); delay(50); assertTrue(n.sent.last().startsWith("PATCH https://api.myanimelist.net/v2/anime/131/"))
        found(m(31, "Same", 2021), m(33, "Same", 2021)); n.sent.clear(); t.owe("o", Watch("Same", false, true, 2021, 1, 3, emptyMap()), true, 1f); delay(50); assertTrue(n.sent.none { "PATCH" in it }); assertEquals(0, t.waiting)
        // AniList can't be asked: it may yet be found.
        n.on("query(\$search", 500) { "" }; t.owe("p", Watch("Other", false, true, 2021, 1, 3, emptyMap()), true, 1f); delay(50); assertEquals(1, t.waiting)
    }
    /** A manga, found by its name (not its light novel), its chapters told to MyAnimeList's manga list and AniList's. */
    @Test fun manga() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Mal, Tracker.AniList)
        n.on("query(\$search") { """{"data":{"Page":{"media":[{"id":40,"idMal":140,"format":"NOVEL","title":{"romaji":"Overgeared"}},{"id":41,"idMal":141,"format":"MANGA","title":{"romaji":"Overgeared"}}]}}}""" }
        n.on("Media(id:") { """{"data":{"Media":{"chapters":null,"mediaListEntry":{"status":"CURRENT","progress":2}}}}""" }
        n.on("api.myanimelist.net/v2/manga/141?") { """{"num_chapters":0,"my_list_status":{"status":"plan_to_read","num_chapters_read":0}}""" }
        t.owe("m", Watch("Overgeared", false, false, null, null, 3, emptyMap(), manga = true), true, 1f); delay(80)
        assertTrue(n.sent.any { it == "PATCH https://api.myanimelist.net/v2/manga/141/my_list_status Bearer T-mal status=reading&num_chapters_read=3" }, n.sent.joinToString("\n"))
        assertTrue(n.sent.any { "SaveMediaListEntry" in it && "\"mediaId\":41,\"status\":\"CURRENT\",\"progress\":3" in it }, n.sent.joinToString("\n"))
        assertTrue(n.sent.none { "/v2/anime/" in it || "Simkl" in it })
    }
    /** A title's page shows where it stands on each, and marks what they count as done. */
    @Test fun standing() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Mal, Tracker.AniList, Tracker.Trakt)
        n.on("query(\$search") { """{"data":{"Page":{"media":[{"id":41,"idMal":141,"format":"MANGA","title":{"romaji":"Overgeared"}}]}}}""" }
        n.on("Media(id:") { """{"data":{"Media":{"chapters":124,"mediaListEntry":{"status":"CURRENT","progress":45}}}}""" }
        n.on("api.myanimelist.net/v2/manga/141?") { """{"num_chapters":0}""" }
        val s = t.standing(Watch("Overgeared", false, false, null, null, null, emptyMap(), manga = true))
        // MyAnimeList hasn't it on a list: only AniList's; Trakt knows no manga.
        assertEquals(listOf(Tracker.AniList), s.map { it.tracker }); assertEquals(OnList.Watching, s[0].shelf); assertEquals(45, s[0].at); assertEquals(124, s[0].total)
        assertTrue(n.sent.none { "trakt" in it || "SaveMedia" in it || "PATCH" in it })
        assertEquals(OnList.Paused, shelfOf("on_hold")); assertEquals(OnList.Watching, shelfOf("REPEATING")); assertNull(shelfOf(null))
        // Marked: those up to its place not marked yet; an anime's only where it has one season.
        fun e(n: Int?, season: Int? = null) = Episode(null, season, n, "d$n$season", null, null, null)
        val chapters = listOf(e(1), e(2), e(3), e(46), e(null))
        assertEquals(listOf(e(1), e(3)), behindTracker(chapters, mapOf(e(2).id to 1f, e(3).id to .5f), 3, true))
        assertEquals(emptyList(), behindTracker(chapters, emptyMap(), 0, true))
        assertEquals(emptyList(), behindTracker(listOf(e(1, 1), e(1, 2)), emptyMap(), 5, false))
        assertEquals(listOf(e(1, 1)), behindTracker(listOf(e(1, 1), e(2, 1)), emptyMap(), 1, false))
        // A source that numbers none (Weeb Central): by their names, the half ones below its place too.
        fun c(name: String) = Episode(name, null, null, "d$name", null, null, null)
        val named = listOf(c("Chapter 1"), c("Chapter 98.5"), c("Ch. 102"), c("Chapter 102.5"), c("Chapter 112"), c("Extra"))
        assertEquals(named.take(3), behindTracker(named, emptyMap(), 102, true))
        assertEquals(112.5, MangaParts.numberIn("Vol. 12 Chapter 112.5: The sea")); assertEquals(45.0, MangaParts.numberIn("45 - Beach")); assertNull(MangaParts.numberIn("Extra"))
        // Read so off the source's chapters, whose -1 says it has no number.
        val d = MangaParts.details(Title("Grand Blue", "/m", "mihon/wc", type = MangaParts.KIND), Json.parseToJsonElement("""{"manga":{"title":"Grand Blue"},"chapters":[{"url":"/b","name":"Chapter 2","number":-1},{"url":"/a","name":"Chapter 1.5","number":-1}]}""").jsonObject, Source("Weeb Central", "mihon"))
        assertEquals(listOf(null, 2), d.episodes.map { it.number })
    }
    /** Simkl calls a film put on its "watching" list completed: a film only begun is told by its place, and is seen once it was. */
    @Test fun simklFilmBegun() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Simkl)
        n.on("/search/id") { """[{"type":"movie","ids":{"simkl":88}}]""" }; n.on("/movies/88") { """{"ids":{"simkl":88}}""" }
        suspend fun told(f: () -> Unit): List<String> { n.sent.clear(); f(); delay(80); return n.sent.filter { "/scrobble/" in it || "/sync/" in it } }
        for (what in listOf("start", "pause")) { val s = told { t.now(film, what, .26f) }.single(); assertTrue("simkl.com/scrobble/$what" in s && """"progress":26""" in s && """"movie":{"ids":{"simkl":88}}""" in s, s) }
        val left = told { t.owe("a", film, false, .26f) }.single(); assertTrue("scrobble/stop" in left && """"progress":26""" in left, left); assertEquals(0, t.waiting)
        val seen = told { t.owe("b", film, true, 1f) }.single(); assertTrue("sync/history" in seen && """"movies"""" in seen, seen)
        // Two in twenty seconds it turns away: where it was left is told again.
        n.on("scrobble/stop", 400) { """{"error":"RATE_LIMIT"}""" }; told { t.owe("c", film, false, .3f) }; assertEquals(1, t.waiting)
        n.on("scrobble/stop") { "{}" }; n.clock += 40_000; t.send(); assertEquals(0, t.waiting)
        // An anime film is an anime there.
        n.on("/search/id") { """[{"type":"anime","ids":{"simkl":99}}]""" }; n.on("/anime/99") { """{"ids":{"simkl":99}}""" }
        assertTrue(""""anime":{"ids":{"simkl":99}}""" in told { t.now(film.copy(title = "Another", ids = mapOf("imdb" to "tt8")), "start", .1f) }.single())
        // A series goes on its watching list, as it did, and its pauses nowhere.
        n.on("/search/id") { """[{"type":"tv","ids":{"simkl":66}}]""" }
        val show = told { t.now(ep, "start", .1f) }.single(); assertTrue("sync/add-to-list" in show && """"to":"watching"""" in show, show)
        assertEquals(emptyList(), told { t.now(ep, "pause", .2f) })
    }
    /** A title's score on Simkl: found in the name of who is signed in, or by its page from Simkl's catalog without; Simkl's redirect is only a link, never asked. */
    @Test fun simklScore() = runBlocking<Unit> {
        assertEquals("mal=10", simklBy(mapOf("imdb" to "tt1", "mal" to "10", "tmdb" to "5"), false)); assertEquals("imdb=tt1", simklBy(mapOf("imdb" to "tt1", "tmdb" to "5"), true))
        assertEquals("tmdb=5&type=movie", simklBy(mapOf("tmdb" to "5"), true)); assertEquals("tmdb=5&type=show", simklBy(mapOf("tmdb" to "5"), false)); assertEquals(null, simklBy(mapOf("imdb" to "x&y"), true))
        val n = net(); val t = made(n, Tracker.Simkl)
        n.on("/search/id") { """[{"type":"movie","ids":{"simkl":88}}]""" }; n.on("/movies/88") { """{"ratings":{"simkl":{"rating":6.7,"votes":5037}}}""" }
        assertEquals(Score(Rater.Simkl, "6.7", page = "https://simkl.com/movies/88"), t.simklScore(n, "imdb=tt1", null))
        assertTrue("Bearer" in n.sent[0] && "Bearer" !in n.sent[1], n.sent.toString())
        // Too few votes: its page alone. Not known there: nothing. Not answered: a failure, asked again next time.
        n.on("/movies/88") { """{"ratings":{"simkl":{"rating":10,"votes":1}}}""" }; assertEquals(Score(Rater.Simkl, "", page = "https://simkl.com/movies/88"), t.simklScore(n, "imdb=tt1", null))
        n.on("/search/id") { "[]" }; assertEquals(null, t.simklScore(n, "imdb=tt1", null))
        n.on("/search/id", 500) { "" }; assertTrue(runCatching { t.simklScore(n, "imdb=tt1", null) }.isFailure)
        // Signed out, from its catalog: by its page there.
        val m = net(); val out = made(m); m.on("/anime/99") { """{"ratings":{"simkl":{"rating":9.2,"votes":6979}}}""" }
        val page = "https://simkl.com/anime/99/a-name"; assertEquals(Score(Rater.Simkl, "9.2", page = page), out.simklScore(m, null, page)); assertEquals(1, m.sent.size)
        assertTrue(out.simklLink("imdb=tt1").startsWith("https://api.simkl.com/redirect?to=simkl&imdb=tt1&")); assertTrue((n.sent + m.sent).none { "/redirect" in it })
    }
    @Test fun simkl() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Simkl, Tracker.AniList)
        n.on("/search/id") { """[{"type":"anime","ids":{"simkl":77}}]""" }; n.on("/anime/77") { """{"ids":{"simkl":77,"mal":10,"anilist":20}}""" }; n.list(null, 0, 12)
        // The show's number is its first season's: a second season's episode isn't written to AniList by it.
        t.owe("k", ep.copy(anime = false), true, 1f); delay(80); assertTrue(n.sent.any { "sync/history" in it && """"shows":[{"ids":{"imdb":"tt2"},"use_tmdb_seasons":true,"seasons":[{"number":2,"episodes":[{"number":7}]}]}]""" in it }, n.sent.joinToString("\n")); assertTrue(n.sent.none { "SaveMediaListEntry" in it }); assertEquals(0, t.waiting)
        n.sent.clear(); t.owe("l", ep.copy(title = "Another", season = 1), true, 1f); delay(80); assertTrue(n.sent.any { "SaveMediaListEntry" in it })
    }
    /** An anime whose source gives only anime numbers was told to AniList and never to Simkl (Psyren, on Telegram): told by those, with what Simkl missed before it. */
    @Test fun simklByAnimeNumbers() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Simkl, Tracker.AniList); n.list("CURRENT", 6, 10)
        val psyren = Watch("Psyren", false, true, 2026, 1, 7, mapOf("mal" to "10"))
        suspend fun told(f: () -> Unit): List<String> { n.sent.clear(); f(); delay(80); assertEquals(0, t.waiting); return n.sent.filter { "simkl.com" in it } }
        fun eps(all: IntRange) = """"anime":[{"ids":{"mal":10,"anilist":20},"episodes":[${all.joinToString(",") { """{"number":$it}""" }}]}]"""
        val first = told { t.owe("a", psyren, true, 1f) }.single(); assertTrue("sync/history" in first && eps(1..7) in first, first)
        assertTrue(n.sent.any { "SaveMediaListEntry" in it && """"progress":7""" in it })
        // It has the ones before: this one alone.
        fun has(shelf: OnList, seen: Int) { t.lists.all = mapOf(Tracker.Simkl to listOf(Listed(Title("PSYREN", "20", ANILIST, type = "Anime"), shelf, seen = seen, total = 10, ref = "shows:5"))) }
        has(OnList.Watching, 7); assertTrue(eps(8..8) in told { t.owe("b", psyren.copy(number = 8), true, 1f) }.single())
        // Begun: put on Watching, but never off what the person chose, nor off Completed for a second look.
        assertTrue(told { t.now(psyren, "start", .1f) }.isEmpty()); has(OnList.Completed, 10); assertTrue(told { t.now(psyren, "start", .1f) }.isEmpty())
        has(OnList.Planning, 0); assertTrue(""""anime":[{"to":"watching","ids":{"mal":10,"anilist":20}}]""" in told { t.now(psyren, "start", .1f) }.single())
        // Known by its name alone, with Simkl the only tracker.
        val m = net(); val alone = made(m, Tracker.Simkl); m.on("query(\$search") { """{"data":{"Page":{"media":[{"id":20,"idMal":10,"format":"TV","seasonYear":2026,"title":{"english":"Psyren"}}]}}}""" }
        alone.owe("c", psyren.copy(ids = emptyMap(), number = 1), true, 1f); delay(80); assertTrue(m.sent.any { "sync/history" in it && eps(1..1) in it }, m.sent.joinToString("\n"))
        // A series' own season and episode, in the form Simkl reads them in.
        val o = net(); val s = made(o, Tracker.Simkl); s.owe("d", ep, true, 1f); delay(80); assertTrue(""""seasons":[{"number":2,"episodes":[{"number":7}]}]""" in o.sent.last(), o.sent.last())
    }
    /** A show marked completed: Trakt and Simkl count each episode, and heard of the last alone. Trakt is told of none it has. */
    @Test fun wholeShow() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Simkl, Tracker.Trakt); val all = ep.copy(season = 2, number = 2, all = mapOf(1 to listOf(1, 2), 2 to listOf(1, 2)))
        n.on("search/imdb") { """[{"type":"show","show":{"genres":["drama"]}}]""" }
        n.on("shows/tt2/progress") { """{"aired":4,"completed":2,"seasons":[{"number":1,"episodes":[{"number":1,"completed":true},{"number":2,"completed":true}]},{"number":2,"episodes":[{"number":1,"completed":false},{"number":2,"completed":false}]}]}""" }
        t.owe("w", all, true, 1f); delay(80); assertEquals(0, t.waiting)
        assertTrue(n.sent.any { "simkl.com/sync/history" in it && """{"number":1,"episodes":[{"number":1},{"number":2}]},{"number":2,"episodes":[{"number":1},{"number":2}]}""" in it }, n.sent.joinToString("\n"))
        val trakt = n.sent.single { "trakt.tv/sync/history" in it }; assertTrue(""""seasons":[{"number":2,"episodes":[{"number":1},{"number":2}]}]""" in trakt, trakt); assertTrue(n.sent.none { "scrobble" in it })
        // It didn't say what it has: later, not twice.
        n.on("shows/tt2/progress", 503) { "" }; n.sent.clear(); t.owe("x", all, true, 1f); delay(80); assertEquals(1, t.waiting); assertTrue(n.sent.none { "trakt.tv/sync/history" in it })
    }
    /** What Trakt and Simkl have as watched is marked here only where they count as the source does. */
    @Test fun seenThere() {
        fun e(s: Int?, n: Int?) = Episode(null, s, n, "d$s-$n", null, null, null)
        fun d(vararg e: Episode, name: String = "A show") = Details(Title(name, "x", "s"), null, null, emptyList(), null, null, e.toList(), emptyList())
        val show = Title("A show", "x", "s"); val two = d(e(0, 1), e(2, 1), e(1, 1), e(1, 2), e(2, 2)); val order = orderOf(show, two)
        assertEquals(listOf(1 to 1, 1 to 2, 2 to 1, 2 to 2), order)
        fun x(seen: Int, s: Int?, n: Int?, total: Int? = null, shelf: OnList = OnList.Watching) = Listed(show, shelf, season = s, number = n, seen = seen, total = total)
        assertEquals(3, seenIn(order, x(3, 2, 2))); assertNull(seenIn(order, x(3, 2, 1))); assertNull(seenIn(order, x(9, 2, 1))); assertNull(seenIn(order, x(0, 1, 1)))
        assertEquals(4, seenIn(order, x(4, null, null, 4, OnList.Completed))); assertNull(seenIn(order, x(3, null, null, 3, OnList.Completed)))
        val one = orderOf(show, d(e(null, 1), e(null, 2), e(null, 3))); assertEquals(2, seenIn(one, x(2, null, 3, 10)))
        assertEquals(listOf(two.episodes[3]), unmarked(two, order, 2, mapOf(two.episodes[2].id to 1f)))
        // A later season listed alone, its episodes numbered from one with no season: not the show's first.
        assertTrue(orderOf(show.copy(name = "A show Season 2"), d(e(null, 1))).isEmpty()); assertTrue(orderOf(show, d(e(1, null))).isEmpty())
        // Completed on one is only what was watched on another that has more.
        val done = Edit(OnList.Completed, 12, 8)
        assertEquals(OnList.Watching, done.on(Tracker.Trakt, x(0, null, null, 24)).shelf); assertEquals(OnList.Watching, done.on(Tracker.Trakt, x(0, null, null)).shelf); assertEquals(OnList.Completed, done.on(Tracker.Mal, x(0, null, null, 12)).shelf)
    }
    @Test fun signsIn() = runBlocking<Unit> {
        val n = net(); val t = Trackers(n, scope) { "p1" }; t.start()
        n.on("oauth/device/code") { """{"device_code":"D","user_code":"ABCD1234","verification_url":"https://trakt.tv/activate","interval":0,"expires_in":600}""" }; var asked = 0
        n.answers["oauth/device/token"] = { if (asked++ < 2) Answer(400, ByteArray(0)) else Answer(200, """{"access_token":"A","refresh_token":"B","expires_in":604800,"created_at":10000}""".encodeToByteArray()) }
        var seen: Invite? = null; assertNull(t.byCode(Tracker.Trakt) { seen = it }); assertEquals("ABCD1234", seen!!.code); assertTrue(Tracker.Trakt in t.logins); assertNull(n.secrets["trackers-main"]); assertNotNull(n.secrets["trackers-p1"])
        n.on("oauth2/device") { """{"device_code":"D","user_code":"XY12","verification_uri":"https://simkl.com/pin","interval":0}""" }; n.on("oauth2/token", 400) { """{"error":"access_denied"}""" }; assertEquals("It was declined there", t.byCode(Tracker.Simkl) {})
        n.back = { "http://localhost/#access_token=TOK&token_type=Bearer&expires_in=31536000" }; assertNull(t.byPage(Tracker.AniList)); assertEquals("TOK", t.logins[Tracker.AniList]!!.token)
        n.on("oauth2/token") { """{"access_token":"M","refresh_token":"N","expires_in":2678400}""" }
        n.back = { u -> "http://localhost/?code=C&state=" + u.substringAfter("state=") }; assertNull(t.byPage(Tracker.Mal)); assertTrue(n.sent.last().contains("code=C") && n.sent.last().contains("code_verifier="))
        // An answer meant for another sign-in, and a page that was left.
        n.back = { "http://localhost/?code=C&state=x" }; assertNotNull(t.byPage(Tracker.Mal)); n.back = { null }; assertEquals("Not signed in", t.byPage(Tracker.AniList))
        t.signOut(Tracker.Mal).join(); assertFalse(Tracker.Mal in t.logins)
        // Another profile has its own.
        val other = Trackers(n, scope) { MAIN }; other.start(); assertFalse(other.any)
    }
    @Test fun sitting() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Trakt)
        fun did() = n.sent.map { it.substringAfter("scrobble/").substringBefore(' ') }
        val a = Viewing(t, scope, "a") { film }; a.playing(0, 1000); a.playing(950, 1000); a.playing(100, 100_000); repeat(4) { a.playing(50_000L + it, 100_000) }; a.paused(); a.paused(); a.playing(60_000, 100_000); a.finish(); a.finish(); delay(60)
        assertEquals(listOf("start", "pause", "start", "stop"), did())
        n.sent.clear(); val b = Viewing(t, scope, "b") { film }; repeat(5) { b.playing(95_000L + it, 100_000) }; b.paused(); b.finish(); delay(60); assertEquals(listOf("start", "stop"), did()); assertTrue(""""progress":100""" in n.sent.last())
        n.sent.clear(); Viewing(t, scope, "c") { film }.finish(); val d = Viewing(t, scope, "d") { null }; d.playing(10, 100); d.finish(); delay(40); assertTrue(n.sent.isEmpty())
    }
    /** TMDB: signed in on its page to a session and the account's number; a film seen leaves the watchlist, by its IMDb id too; a series' episode isn't told. */
    @Test fun tmdb() = runBlocking<Unit> {
        val n = net(); val t = Trackers(n, scope) { MAIN }; t.start()
        n.on("authentication/token/new") { """{"success":true,"request_token":"RT"}""" }
        n.back = { u -> assertTrue("themoviedb.org/authenticate/RT" in u); "http://localhost?request_token=RT&denied=true" }; assertEquals("It was declined there", t.byPage(Tracker.Tmdb))
        n.on("authentication/session/new") { """{"success":true,"session_id":"S1"}""" }; n.on("/3/account?") { """{"id":42,"username":"me"}""" }
        n.back = { "http://localhost?request_token=RT&approved=true" }; assertNull(t.byPage(Tracker.Tmdb))
        assertEquals("S1", t.logins.getValue(Tracker.Tmdb).token); assertEquals("42", t.logins.getValue(Tracker.Tmdb).user); assertTrue(n.sent.any { "session/new" in it && "\"request_token\":\"RT\"" in it })
        n.sent.clear(); t.owe("f", film, true, 1f); delay(60)
        val off = n.sent.single { "/watchlist" in it }; assertTrue("/account/42/watchlist" in off && "session_id=S1" in off && "\"media_id\":5" in off && "\"watchlist\":false" in off && " - " in off); assertEquals(0, t.waiting)
        n.sent.clear(); n.on("/find/tt9") { """{"movie_results":[{"id":99}]}""" }; t.owe("g", film.copy(ids = mapOf("imdb" to "tt9")), true, 1f); delay(60); assertTrue(n.sent.any { "\"media_id\":99" in it })
        n.sent.clear(); t.owe("h", ep, true, 1f); t.now(film, "start", 0f); delay(60); assertTrue(n.sent.none { "themoviedb" in it }); assertEquals(0, t.waiting)
        // Taken back there: signed out here.
        n.on("/watchlist", 401) { """{"status_code":3}""" }; t.owe("i", film.copy(title = "Another"), true, 1f); delay(60); assertFalse(Tracker.Tmdb in t.logins)
    }
    /** AniList closed for a time, or its guard in the way (403): still signed in, and told after. Only a sign-in it says is no good ends. */
    @Test fun aniListClosedForATime() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.AniList)
        n.on("graphql.anilist.co", 403) { """{"data":null,"errors":[{"message":"The AniList API has been temporarily disabled due to severe stability issues.","status":403}]}""" }
        t.owe("a", ani, true, 1f); delay(60); assertTrue(Tracker.AniList in t.logins); assertEquals(1, t.waiting)
        n.on("graphql.anilist.co", 403) { "<html>Attention Required! | Cloudflare</html>" }; assertNotNull(t.ask(Tracker.AniList, "https://graphql.anilist.co", "{}")); assertTrue(Tracker.AniList in t.logins)
        n.on("graphql.anilist.co", 400) { """{"data":null,"errors":[{"message":"validation","status":400}]}""" }; t.ask(Tracker.AniList, "https://graphql.anilist.co", "{}"); assertTrue(Tracker.AniList in t.logins)
        for ((code, said) in listOf(400 to "Invalid token", 401 to "Unauthorized.")) {
            val m = net(); val u = made(m, Tracker.AniList); m.on("graphql.anilist.co", code) { """{"data":null,"errors":[{"message":"$said","status":$code}]}""" }
            assertNull(u.ask(Tracker.AniList, "https://graphql.anilist.co", "{}")); assertFalse(Tracker.AniList in u.logins)
        }
    }
}
