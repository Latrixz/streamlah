package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

class TrackerListsTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Net(real: Platform) : Platform by real {
        val files = java.util.concurrent.ConcurrentHashMap<String, String>(); /** How long the next write takes. */ @Volatile var slow = 0L; val secrets = HashMap<String, String>(); val asked = ArrayList<String>()
        val answers = LinkedHashMap<String, String>()
        var clock = 1_800_000_000_000L; override fun now() = clock
        override val version = "1"
        override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { val wait = slow; slow = 0; delay(wait); files[name] = text }
        override suspend fun secret(name: String) = secrets[name]; override suspend fun keepSecret(name: String, text: String?) { if (text == null) secrets.remove(name) else secrets[name] = text }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            asked += (if (method != null) "$method " else "") + url + " " + body.orEmpty()
            // The longest key that fits: "watched/shows" before "shows/".
            val hit = answers.entries.filter { it.key in url + " " + body }.maxByOrNull { it.key.length }
            return Answer(if (hit == null) 404 else 200, (hit?.value ?: "").encodeToByteArray())
        }
    }
    private fun net() = Net(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
    private suspend fun made(n: Net, vararg on: Tracker): Trackers {
        n.secrets["trackers-$MAIN"] = buildJsonObject { for (t in on) put(t.name, buildJsonObject { put("token", "T") }) }.toString()
        return Trackers(n, scope) { MAIN }.also { it.start() }
    }
    private suspend fun Trackers.pulled(): Map<Tracker, List<Listed>> { lists.pull(true).join(); return lists.all }

    @Test fun times() {
        assertEquals(1796386697000, isoTime("2026-12-04T12:18:17.000Z"))
        assertEquals(1510429882000, isoTime("2017-11-11T19:51:22+00:00"))
        assertEquals(1510429882000 - 8 * 3_600_000, isoTime("2017-11-11T19:51:22+08:00"))
        assertEquals(0, isoTime("yesterday"))
    }

    @Test fun trakt() = runBlocking<Unit> {
        val n = net()
        fun show(trakt: Int, tmdb: Int?, name: String) = """{"title":"$name","year":2026,"ids":{"trakt":$trakt,"tmdb":${tmdb ?: "null"}},"images":{"poster":["media.trakt.tv/shows/$trakt/poster.webp"],"fanart":["media.trakt.tv/shows/$trakt/fanart.webp"]}}"""
        n.answers["sync/playback"] = """[{"progress":59,"paused_at":"2026-12-04T12:18:17.000Z","type":"episode","episode":{"season":1,"number":1,"runtime":45},"show":${show(1, 287496, "The Road to Splendor")}},
            {"progress":10.9,"paused_at":"2026-12-01T00:12:06.000Z","type":"movie","movie":{"title":"Avatar","year":2026,"runtime":100,"ids":{"trakt":9,"tmdb":980431}}}]"""
        n.answers["sync/watched/shows"] = """[{"last_watched_at":"2026-11-30T10:36:00.000Z","show":${show(2, 279246, "The Remarried Empress")}},{"last_watched_at":"2026-11-30T02:51:00.000Z","show":${show(3, null, "Changzhou Never Quits")}},{"last_watched_at":"2026-11-01T00:00:00.000Z","show":${show(4, 5, "Gone")}}]"""
        n.answers["users/hidden/progress_watched"] = """[{"show":{"ids":{"trakt":4}}}]"""
        n.answers["shows/2/progress"] = """{"aired":10,"completed":2,"last_watched_at":"2026-11-30T10:36:00.000Z","next_episode":{"season":1,"number":3,"runtime":55}}"""
        n.answers["shows/3/progress"] = """{"aired":12,"completed":12,"last_watched_at":"2026-11-30T02:51:00.000Z","next_episode":null}"""
        n.answers["sync/watchlist"] = """[{"type":"movie","listed_at":"2026-11-28T15:08:27.000Z","movie":{"title":"Later","ids":{"trakt":7,"tmdb":77}}},{"type":"season","season":{}}]"""
        n.answers["sync/watched/movies"] = """[{"last_watched_at":"2026-12-04T12:13:00.000Z","movie":{"title":"Avengers: Doomsday","ids":{"trakt":8,"tmdb":1003596}}}]"""
        n.answers["sync/ratings/shows"] = """[{"rating":9,"type":"show","show":${show(1, 287496, "The Road to Splendor")}}]"""
        n.answers["sync/ratings/movies"] = """[{"rating":2,"type":"movie","movie":{"title":"Avengers: Doomsday","ids":{"trakt":8,"tmdb":1003596}}}]"""
        val on = made(n, Tracker.Trakt)
        val got = on.pulled().getValue(Tracker.Trakt).associateBy { it.title.name }
        // What was rated there; and a show hidden there is on no list, but kept as seen, for the next start too.
        assertEquals(9, got.getValue("The Road to Splendor").rating); assertEquals(2, got.getValue("Avengers: Doomsday").rating); assertNull(got.getValue("Avatar").rating)
        assertEquals(listOf("Gone"), on.lists.more.getValue(Tracker.Trakt).map { it.title.name })
        on.lists.saved(); assertEquals(listOf("Gone"), Trackers(n, scope) { MAIN }.also { it.start() }.lists.more.getValue(Tracker.Trakt).map { it.title.name })
        val road = got.getValue("The Road to Splendor")
        assertEquals(Title("The Road to Splendor", "tv/287496", TMDB, "https://media.trakt.tv/shows/1/poster.webp", null, "TvSeries", 2026), road.title)
        assertEquals(OnList.Watching, road.shelf); assertEquals(1 to 1, road.season to road.number); assertEquals(.59f, road.part); assertEquals(45, road.minutes)
        // Shown as Keep watching shows its own: 59% of 45 minutes.
        assertEquals(1_593_000L, road.asProgress().positionMs); assertEquals(2_700_000L, road.asProgress().durationMs); assertEquals("", road.asProgress().data)
        val empress = got.getValue("The Remarried Empress"); assertEquals(OnList.Watching, empress.shelf); assertEquals(1 to 3, empress.season to empress.number); assertNull(empress.part); assertEquals(2 to 10, empress.seen to empress.total)
        // Seen to the end; without a TMDB number it is looked for by name.
        val done = got.getValue("Changzhou Never Quits"); assertEquals(OnList.Completed, done.shelf); assertEquals(TRACKED, done.title.source)
        assertNull(got["Gone"]); assertEquals(OnList.Planning, got.getValue("Later").shelf); assertEquals(OnList.Completed, got.getValue("Avengers: Doomsday").shelf)
        assertEquals("movie/980431", got.getValue("Avatar").title.url); assertEquals(OnList.Watching, got.getValue("Avatar").shelf)
    }

    @Test fun anilist() = runBlocking<Unit> {
        val n = net()
        n.answers["Viewer"] = """{"data":{"Viewer":{"id":42}}}"""
        fun m(id: Int, name: String, more: String) = """{"id":$id,"idMal":${id + 1000},"format":"TV","title":{"english":"$name"},"coverImage":{"large":"c$id"},"seasonYear":2025,$more}"""
        n.answers["MediaListCollection"] = """{"data":{"a":{"lists":[{"entries":[
            {"status":"CURRENT","progress":4,"updatedAt":1796000000,"media":${m(1, "Airing", "\"episodes\":12,\"nextAiringEpisode\":{\"episode\":5}")}},
            {"status":"CURRENT","progress":4,"score":7,"updatedAt":1795000000,"media":${m(2, "Out", "\"episodes\":12,\"nextAiringEpisode\":null")}},
            {"status":"PLANNING","progress":0,"updatedAt":1,"media":${m(3, "Later", "\"episodes\":null")}}]}]},
            "m":{"lists":[{"entries":[{"status":"REPEATING","progress":30,"updatedAt":1796500000,"media":${m(4, "A manga", "\"chapters\":null")}}]}]}}}"""
        val got = made(n, Tracker.AniList).pulled().getValue(Tracker.AniList).associateBy { it.title.name }
        assertTrue(n.asked.any { "\"u\":42" in it })
        // Episode 5 hasn't aired: nothing to go on to.
        assertNull(got.getValue("Airing").number); assertEquals(5, got.getValue("Out").number); assertEquals(7, got.getValue("Out").rating); assertNull(got.getValue("Airing").rating); assertEquals("2", got.getValue("Out").title.url); assertEquals(ANILIST, got.getValue("Out").title.source)
        assertEquals(OnList.Planning, got.getValue("Later").shelf)
        val manga = got.getValue("A manga"); assertTrue(manga.manga); assertEquals(OnList.Watching, manga.shelf); assertEquals(31, manga.number); assertEquals(MangaParts.KIND, manga.title.type); assertEquals(TRACKED, manga.title.source)
        assertEquals(1796500000000, manga.at)
    }

    @Test fun mal() = runBlocking<Unit> {
        val n = net()
        n.answers["/animelist"] = """{"data":[{"node":{"id":5,"title":"Kimi","alternative_titles":{"en":"You"},"main_picture":{"large":"p5"},"num_episodes":12,"media_type":"tv","start_season":{"year":2024}},"list_status":{"status":"watching","num_episodes_watched":3,"score":8,"updated_at":"2026-12-01T00:00:00+00:00"}},
            {"node":{"id":6,"title":"Unknown","num_episodes":0},"list_status":{"status":"completed","num_episodes_watched":0}}],"paging":{}}"""
        n.answers["/mangalist"] = """{"data":[{"node":{"id":7,"title":"Book","num_chapters":0},"list_status":{"status":"plan_to_read","num_chapters_read":0}}],"paging":{}}"""
        n.answers["idMal_in"] = """{"data":{"p0":{"media":[{"id":500,"idMal":5}]}}}"""
        val got = made(n, Tracker.Mal).pulled().getValue(Tracker.Mal).associateBy { it.title.name }
        assertEquals(Title("You", "500", ANILIST, "p5", null, "Anime", 2024), got.getValue("You").title); assertEquals(4, got.getValue("You").number); assertEquals(8, got.getValue("You").rating)
        assertEquals("mal/6", got.getValue("Unknown").title.url); assertEquals(OnList.Completed, got.getValue("Unknown").shelf)
        assertTrue(got.getValue("Book").manga); assertEquals(OnList.Planning, got.getValue("Book").shelf)
    }

    @Test fun simkl() = runBlocking<Unit> {
        val n = net()
        n.answers["sync/all-items"] = """{"shows":[{"status":"watching","last_watched_at":"2026-12-02T00:00:00Z","next_to_watch":"S02E04","watched_episodes_count":15,"user_rating":4,"total_episodes_count":20,"show":{"title":"A show","year":2020,"poster":"ab/cd","ids":{"simkl":1,"tmdb":"11"}}}],
            "anime":[{"status":"hold","anime_type":"tv","next_to_watch":"E7","show":{"title":"An anime","ids":{"simkl":2,"anilist":"22","mal":"33"}}}],
            "movies":[{"status":"plantowatch","movie":{"title":"A film","ids":{"simkl":3,"tmdb":"44"}}}]}"""
        val got = made(n, Tracker.Simkl).pulled().getValue(Tracker.Simkl).associateBy { it.title.name }
        val s = got.getValue("A show"); assertEquals("tv/11", s.title.url); assertEquals(2 to 4, s.season to s.number); assertEquals(4, s.rating); assertEquals("https://simkl.in/posters/ab/cd_m.jpg", s.title.poster)
        val a = got.getValue("An anime"); assertEquals(ANILIST, a.title.source); assertEquals(OnList.Paused, a.shelf); assertEquals(null to 7, a.season to a.number)
        assertEquals("movie/44", got.getValue("A film").title.url); assertEquals(OnList.Planning, got.getValue("A film").shelf)
    }

    /**
     * Discord "Duplication in continue watching": AniList's copy of a manga read here, under another English name, beside it in Keep reading.
     * Left out by any of its names there, or by its number as found when the reading was told there; that number kept for the next start.
     */
    @Test fun upNextByOtherNames() = runBlocking<Unit> {
        val n = net()
        n.answers["Viewer"] = """{"data":{"Viewer":{"id":1}}}"""
        n.answers["MediaListCollection"] = """{"data":{"a":{"lists":[]},"m":{"lists":[{"entries":[
            {"id":5,"status":"CURRENT","progress":221,"updatedAt":1799500000,"media":{"id":10,"title":{"english":"Myriad Realms Gatekeeper","romaji":"Wanjie Shoumen Ren"},"synonyms":["Gatekeeper of the Boundless World"],"chapters":null}},
            {"id":6,"status":"CURRENT","progress":109,"updatedAt":1799400000,"media":{"id":11,"title":{"english":"My Virtual Immortal Path"},"chapters":null}},
            {"id":7,"status":"CURRENT","progress":3,"updatedAt":1799300000,"media":{"id":12,"title":{"english":"Another One"},"chapters":null}}]}]}}}"""
        val t = made(n, Tracker.AniList); t.pulled()
        val since = n.now() - 90 * 24 * 3_600_000L
        val mine = listOf(Title("Gatekeeper of the Boundless World", "a", "src"), Title("My Simulated Path to Immortality", "b", "src"))
        assertEquals(listOf("My Virtual Immortal Path", "Another One"), t.lists.upNext(mine, since).map { it.second.title.name })
        t.lists.linked(mapOf("anilist" to "11", "mal" to "99"), "My Simulated Path to Immortality")
        assertEquals(listOf("Another One"), t.lists.upNext(mine, since).map { it.second.title.name })
        t.lists.saved(); val again = Trackers(n, scope) { MAIN }.also { it.start() }
        assertEquals(listOf("Another One"), again.lists.upNext(mine, since).map { it.second.title.name })
    }
    /** The same title played from two sources is one card in Keep watching, the newest; another of the same name and another year, or a film of it, isn't. */
    @Test fun oncePerTitleInKeepWatching() {
        fun p(name: String, src: String, at: Long, year: Int? = null, type: String? = "TvSeries") = Progress(Title(name, "u-$src", src, type = type, year = year), "d", positionMs = 1, durationMs = 10, at = at)
        val all = listOf(p("Fool Night", "a", 9), p("Fool Night", "b", 8), p("The Gifted", "c", 7, 2017), p("The Gifted", "d", 6, 2023), p("Fool Night", "e", 5, type = "Movie"))
        assertEquals(listOf("a", "c", "d", "e"), oncePerTitle(all) { 0 }.map { it.title.source })
        // Kept in two categories (Anime, Movies): a card in each.
        assertEquals(listOf("a", "b", "c", "d", "e"), oncePerTitle(all) { it.title.source == "b" }.map { it.title.source })
        assertTrue(twins(all[0].title, all[1].title)); assertFalse(twins(all[2].title, all[3].title))
    }
    @Test fun upNext() = runBlocking<Unit> {
        val n = net()
        n.answers["Viewer"] = """{"data":{"Viewer":{"id":1}}}"""
        n.answers["MediaListCollection"] = """{"data":{"a":{"lists":[{"entries":[
            {"status":"CURRENT","progress":1,"updatedAt":1796000000,"media":{"id":1,"title":{"english":"Same Name"},"episodes":12}},
            {"status":"CURRENT","progress":1,"updatedAt":1799500000,"media":{"id":2,"title":{"english":"Mine already"},"episodes":12}},
            {"status":"CURRENT","progress":1,"updatedAt":1000000000,"media":{"id":3,"title":{"english":"Long ago"},"episodes":12}},
            {"status":"COMPLETED","progress":12,"updatedAt":1799000000,"media":{"id":4,"title":{"english":"Done"},"episodes":12}}]}]},"m":{"lists":[]}}}"""
        n.answers["sync/playback"] = """[{"progress":20,"paused_at":"2026-12-04T00:00:00Z","type":"episode","episode":{"season":1,"number":2},"show":{"title":"Same name!","ids":{"trakt":1,"tmdb":2}}}]"""
        for (k in listOf("sync/watched/shows", "users/hidden", "sync/watchlist", "sync/watched/movies")) n.answers[k] = "[]"
        val t = made(n, Tracker.Trakt, Tracker.AniList); t.pulled()
        val since = n.now() - 90 * 24 * 3_600_000L
        val next = t.lists.upNext(listOf(Title("Mine Already", "x", "src")), since)
        // A title once, the newest telling of it; none that is in the app's own; none from long ago, none finished.
        assertEquals(listOf("Same name!"), next.map { it.second.title.name }); assertEquals(Tracker.Trakt, next[0].first)
        t.lists.hide(next[0].first, next[0].second)
        assertEquals(listOf("Same Name"), t.lists.upNext(listOf(Title("Mine Already", "x", "src")), since).map { it.second.title.name })
        // In a private space the profile's lists are nowhere: not in Library, nor Keep watching, nor a title's page; back once it locks.
        var inSpace = true; t.hushed = { inSpace }
        assertTrue(t.shown.isEmpty()); assertTrue(t.lists.upNext(emptyList(), since).isEmpty()); assertTrue(t.lists.all.isNotEmpty())
        inSpace = false; assertEquals(setOf(Tracker.Trakt, Tracker.AniList), t.shown.keys); assertEquals(listOf("Same Name"), t.lists.upNext(listOf(Title("Mine Already", "x", "src")), since).map { it.second.title.name })
        // Kept for the next start, and gone with the login.
        t.lists.saved(); val again = Trackers(n, scope) { MAIN }.also { it.start() }
        assertEquals(setOf(Tracker.Trakt, Tracker.AniList), again.lists.all.keys); assertEquals(1, again.lists.hidden.size)
        again.signOut(Tracker.AniList).join(); assertEquals(setOf(Tracker.Trakt), again.lists.all.keys)
    }

    /** Against a real account: LIVE_TRACKERS=<a StreamLah data folder holding trackers-main.secret>. Reads only. */
    @Test fun live() = runBlocking<Unit> {
        val dir = System.getenv("LIVE_TRACKERS")?.let(::File) ?: return@runBlocking
        val copy = kotlin.io.path.createTempDirectory("lists").toFile(); File(dir, "trackers-main.secret").copyTo(File(copy, "trackers-main.secret"))
        val p = DesktopPlatform(copy, copy, scope)
        val t = Trackers(p, scope) { MAIN }; t.start(); t.lists.pull(true).join()
        for ((k, l) in t.lists.all) { println("== ${k.label}: ${l.size}"); for (x in l.sortedByDescending { it.at }.take(15)) println("  ${x.shelf} ${x.title.name} [${x.title.key}] ${place(x.season, x.number)} part=${x.part} ${x.seen}/${x.total} poster=${x.title.poster != null}") }
        println("failed: ${t.lists.failed}")
        println("up next: " + t.lists.upNext(emptyList(), p.now() - 90 * 24 * 3_600_000L).map { "${it.first.label}: ${it.second.title.name} ${place(it.second.season, it.second.number)}" })
        assertTrue(t.lists.failed.isEmpty())
    }
    /** TMDB's watchlist is planned, in its own order, every page; a film rated there was seen. */
    @Test fun tmdb() = runBlocking<Unit> {
        val n = net(); n.secrets["trackers-$MAIN"] = """{"Tmdb":{"token":"S","user":"42"}}"""; val t = Trackers(n, scope) { MAIN }.also { it.start() }
        n.answers["account/42/watchlist/movies?sort_by=created_at.desc&page=1"] = """{"page":1,"total_pages":2,"results":[{"id":1,"title":"Newest","poster_path":"/a.jpg","release_date":"2026-01-01"}]}"""
        n.answers["account/42/watchlist/movies?sort_by=created_at.desc&page=2"] = """{"page":2,"total_pages":2,"results":[{"id":2,"title":"Older"}]}"""
        n.answers["account/42/watchlist/tv"] = """{"total_pages":1,"results":[{"id":3,"name":"A show","first_air_date":"2025-05-05"}]}"""
        n.answers["account/42/rated/movies"] = """{"total_pages":1,"results":[{"id":4,"title":"Seen","rating":8},{"id":1,"title":"Newest"}]}"""
        val got = t.pulled().getValue(Tracker.Tmdb)
        assertEquals(listOf("Newest", "Older", "A show", "Seen"), got.map { it.title.name }); assertTrue(n.asked.all { "session_id=S" in it })
        assertEquals(listOf(OnList.Planning, OnList.Planning, OnList.Planning, OnList.Completed), got.map { it.shelf })
        assertEquals("movie/1", got[0].title.url); assertEquals("tv/3", got[2].title.url); assertEquals(2026, got[0].title.year); assertTrue(got[0].at > got[1].at)
    }
    /** Held on a tracker's shelf: moved to another of its lists, or off it, each by its own number there; put back where it refuses. */
    /** What was changed last is what is kept, though an earlier write takes longer. */
    @Test fun writesInOrder() = runBlocking<Unit> {
        val n = net(); n.answers["sync/all-items"] = """{"movies":[{"status":"plantowatch","movie":{"title":"One","ids":{"simkl":3}}},{"status":"plantowatch","movie":{"title":"Two","ids":{"simkl":4}}}]}"""
        n.answers["history/remove"] = "{}"; val t = made(n, Tracker.Simkl); t.pulled()
        fun x(name: String) = t.lists.all.getValue(Tracker.Simkl).first { it.title.name == name }
        t.lists.saved(); n.slow = 400; t.lists.change(Tracker.Simkl, x("One"), null) {}.join(); t.lists.change(Tracker.Simkl, x("Two"), null) {}.join(); t.lists.saved()
        val kept = n.files.getValue("tracked-$MAIN.json"); assertFalse("\"One\"" in kept, kept); assertFalse("\"Two\"" in kept, kept)
    }

    @Test fun moves() = runBlocking<Unit> {
        val n = net()
        n.answers["sync/all-items"] = """{"shows":[{"status":"watching","show":{"title":"A show","ids":{"simkl":1,"tmdb":"11"}}}],
            "movies":[{"status":"plantowatch","movie":{"title":"A film","ids":{"simkl":3,"tmdb":"44"}}}]}"""
        n.answers["Viewer"] = """{"data":{"Viewer":{"id":1}}}"""
        n.answers["MediaListCollection"] = """{"data":{"a":{"lists":[{"entries":[{"id":900,"status":"CURRENT","progress":3,"updatedAt":1,"media":{"id":5,"title":{"english":"Ani"},"episodes":12}}]}]},"m":{"lists":[]}}}"""
        n.answers["/animelist"] = """{"data":[{"node":{"id":6,"title":"Mal one","num_episodes":12},"list_status":{"status":"watching","num_episodes_watched":3}}],"paging":{}}"""
        n.answers["/mangalist"] = """{"data":[],"paging":{}}"""
        n.answers["sync/playback"] = """[{"id":77,"progress":10,"paused_at":"2026-12-01T00:00:00Z","type":"movie","movie":{"title":"Paused film","ids":{"trakt":9,"tmdb":980431}}}]"""
        n.answers["sync/watchlist"] = """[{"type":"show","listed_at":"2026-11-28T15:08:27.000Z","show":{"title":"Planned show","ids":{"trakt":8,"tmdb":81}}}]"""
        for (k in listOf("sync/watched/shows", "users/hidden", "sync/watched/movies")) n.answers[k] = "[]"
        val t = made(n, Tracker.Simkl, Tracker.AniList, Tracker.Mal, Tracker.Trakt); t.pulled()
        fun on(k: Tracker, name: String) = t.lists.all.getValue(k).first { it.title.name == name }
        suspend fun change(k: Tracker, name: String, to: OnList?): Boolean { var ok: Boolean? = null; n.asked.clear(); t.lists.change(k, on(k, name), to) { ok = it }.join(); return ok!! }

        // A film on Simkl has no Watching or On hold; Trakt's lists only take Completed; TMDB's none.
        assertEquals(listOf(OnList.Completed, OnList.Dropped), movesOn(Tracker.Simkl, on(Tracker.Simkl, "A film")))
        assertEquals(listOf(OnList.Planning, OnList.Paused, OnList.Completed, OnList.Dropped), movesOn(Tracker.Simkl, on(Tracker.Simkl, "A show")))
        assertEquals(listOf(OnList.Completed), movesOn(Tracker.Trakt, on(Tracker.Trakt, "Planned show")))
        assertTrue(movesOn(Tracker.Tmdb, Listed(Title("x", "movie/1", TMDB), OnList.Planning, ref = "movie/1")).isEmpty())
        assertTrue(movesOn(Tracker.Simkl, on(Tracker.Simkl, "A film").copy(ref = null)).isEmpty())

        n.answers["add-to-list"] = "{}"
        assertTrue(change(Tracker.Simkl, "A film", OnList.Completed))
        assertTrue(n.asked.single().startsWith("https://api.simkl.com/sync/add-to-list?")); assertTrue(""""movies":[{"to":"completed","ids":{"simkl":3}}]""" in n.asked.single())
        assertEquals(OnList.Completed, on(Tracker.Simkl, "A film").shelf)
        n.answers["history/remove"] = "{}"
        assertTrue(change(Tracker.Simkl, "A show", null)); assertTrue(""""shows":[{"ids":{"simkl":1}}]""" in n.asked.single())
        assertTrue(t.lists.all.getValue(Tracker.Simkl).none { it.title.name == "A show" })
        // Kept so for the next start.
        t.lists.saved(); assertEquals(listOf("A film"), Trackers(n, scope) { MAIN }.also { it.start() }.lists.all.getValue(Tracker.Simkl).map { it.title.name })

        // AniList: refused (no answer), it is put back; done, every episode with it; off it, by its entry's number.
        assertFalse(change(Tracker.AniList, "Ani", OnList.Completed)); assertEquals(OnList.Watching, on(Tracker.AniList, "Ani").shelf)
        n.answers["SaveMediaListEntry"] = """{"data":{"SaveMediaListEntry":{"id":900}}}"""
        assertTrue(change(Tracker.AniList, "Ani", OnList.Completed)); assertTrue(""""mediaId":5,"status":"COMPLETED","progress":12""" in n.asked.single())
        assertEquals(12, on(Tracker.AniList, "Ani").seen); assertNull(on(Tracker.AniList, "Ani").number)
        n.answers["DeleteMediaListEntry"] = """{"data":{"DeleteMediaListEntry":{"deleted":true}}}"""
        assertTrue(change(Tracker.AniList, "Ani", null)); assertTrue(""""id":900""" in n.asked.single())

        n.answers["anime/6/my_list_status"] = "{}"
        assertTrue(change(Tracker.Mal, "Mal one", OnList.Paused)); assertEquals("PATCH https://api.myanimelist.net/v2/anime/6/my_list_status status=on_hold", n.asked.single())
        assertTrue(change(Tracker.Mal, "Mal one", null)); assertEquals("DELETE https://api.myanimelist.net/v2/anime/6/my_list_status ", n.asked.single())

        // Trakt: a film stopped partway loses its place there and keeps its history; a planned show leaves the watchlist, or is watched.
        assertTrue(change(Tracker.Trakt, "Paused film", null)); assertEquals(listOf("DELETE https://api.trakt.tv/sync/playback/77 "), n.asked)
        n.answers["sync/history"] = "{}"
        assertTrue(change(Tracker.Trakt, "Planned show", OnList.Completed))
        n.asked.removeAll { "/progress/" in it }; assertEquals(listOf("sync/history ", "sync/watchlist/remove "), n.asked.map { it.substringAfter("api.trakt.tv/").substringBefore("{") }); assertTrue(n.asked.all { """"shows":[{"ids":{"trakt":8}}]""" in it })
        assertNull(lostWithIt(Tracker.Trakt, on(Tracker.Trakt, "Planned show")))
        assertNotNull(lostWithIt(Tracker.Simkl, on(Tracker.Simkl, "A film")))
    }
    /** A show Trakt has as watched whole is completed, whatever was left partway since; moved there, it is told of what it lacks, forgets where it was stopped, and an old answer doesn't take it back (V C, on Telegram). */
    @Test fun traktCompleted() = runBlocking<Unit> {
        val n = net(); val show = """{"title":"MobLand","year":2025,"ids":{"trakt":3,"tmdb":33}}"""
        fun stop(id: Int, e: Int) = """{"id":$id,"progress":40,"paused_at":"2026-12-30T00:00:00.000Z","type":"episode","episode":{"season":1,"number":$e},"show":$show}"""
        n.answers["sync/playback"] = "[${stop(5, 1)},${stop(6, 2)}]"; n.answers["sync/watched/shows"] = """[{"last_watched_at":"2026-12-01T00:00:00.000Z","show":$show}]"""
        for (k in listOf("users/hidden", "sync/watched/movies", "sync/watchlist")) n.answers[k] = "[]"
        fun progress(done: Int, next: String) = """{"aired":2,"completed":$done,"last_watched_at":"2026-12-01T00:00:00.000Z","next_episode":$next,"seasons":[{"number":1,"episodes":[{"number":1,"completed":true},{"number":2,"completed":${done == 2}}]}]}"""
        n.answers["shows/3/progress"] = progress(2, """{"season":2,"number":1}""")
        val t = made(n, Tracker.Trakt); fun x() = t.lists.all.getValue(Tracker.Trakt).single()
        t.pulled(); assertEquals(OnList.Completed, x().shelf)
        n.answers["shows/3/progress"] = progress(1, """{"season":1,"number":2}"""); t.pulled(); assertEquals(OnList.Watching, x().shelf); assertEquals("show:3|5,6", x().ref)
        n.answers["sync/history"] = "{}"; n.answers["DELETE https://api.trakt.tv/sync/playback"] = ""; n.asked.clear(); n.answers["sync/playback/5"] = ""; n.answers["sync/playback/6"] = ""
        var ok: Boolean? = null; t.lists.change(Tracker.Trakt, x(), OnList.Completed) { ok = it }.join(); assertEquals(true, ok)
        assertTrue(n.asked.any { "sync/history" in it && """"seasons":[{"number":1,"episodes":[{"number":2}]}]""" in it }, n.asked.joinToString("\n")); assertEquals(2, n.asked.count { it.startsWith("DELETE") })
        t.pulled(); assertEquals(OnList.Completed, x().shelf)
        // It still says so after some minutes: believed.
        n.clock += 4 * 60_000; t.pulled(); assertEquals(OnList.Watching, x().shelf)
    }
    /** The list, episodes and score set by hand on a title's page, as each tracker takes them. */
    @Test fun edits() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Simkl, Tracker.AniList, Tracker.Mal, Tracker.Trakt); for (k in listOf("sync/", "my_list_status")) n.answers[k] = "{}"
        n.answers["SaveMediaListEntry"] = """{"data":{"SaveMediaListEntry":{"id":1}}}"""
        val anime = Title("Psyren", "20", ANILIST, type = "Anime"); val show = Title("A show", "tv/3", TMDB, type = "TvSeries"); val order = listOf(1 to 1, 1 to 2, 2 to 1)
        suspend fun edit(k: Tracker, x: Listed, e: Edit, on: Boolean = true, whole: Boolean = true): List<String> { n.asked.clear(); assertTrue(t.lists.edit(k, x, on, e, order, whole), n.asked.joinToString("\n")); return n.asked.toList() }
        fun x(ref: String, seen: Int?, title: Title = anime, total: Int? = 10) = Listed(title, OnList.Watching, seen = seen, total = total, ref = ref)
        assertTrue(""""variables":{"mediaId":20,"progress":7,"scoreRaw":80}""" in edit(Tracker.AniList, x("9:20", 5), Edit(OnList.Watching, 7, 8)).single())
        assertTrue(edit(Tracker.Mal, x("10", 5), Edit(OnList.Completed, 10, null)).single().endsWith("status=completed&num_watched_episodes=10"))
        // Simkl: those missing go in, those too many come out, and one on no list is put on it.
        assertTrue(""""anime":[{"ids":{"simkl":5},"seasons":[{"number":1,"episodes":[{"number":1},{"number":2},{"number":3},{"number":4},{"number":5},{"number":6},{"number":7}]}]}]""" in edit(Tracker.Simkl, x("shows:5", 5), Edit(OnList.Watching, 7, null)).single())
        assertEquals(7, t.lists.all.getValue(Tracker.Simkl).single().seen)
        val less = edit(Tracker.Simkl, x("shows:5", 5), Edit(OnList.Paused, 4, 0)); assertTrue("history/remove" in less[0] && """"episodes":[{"number":5}]""" in less[0]); assertTrue("add-to-list" in less[1] && """"to":"hold"""" in less[1]); assertTrue("ratings/remove" in less[2]); assertEquals(3, less.size)
        assertTrue(""""status":"completed"""" in edit(Tracker.Simkl, x("shows:5", null), Edit(OnList.Completed, 10, null), on = false).single())
        // Trakt: by season, none it has told again.
        n.answers["shows/3/progress"] = """{"seasons":[{"number":1,"episodes":[{"number":1,"completed":true},{"number":2,"completed":false}]},{"number":2,"episodes":[{"number":1,"completed":true}]}]}"""
        val on = edit(Tracker.Trakt, x("show:3", 1, show, 3), Edit(OnList.Watching, 2, 9)).filter { "/progress/" !in it }
        assertEquals(listOf("history", "history/remove", "ratings"), on.map { it.substringAfter("/sync/").substringBefore(" ") }); assertTrue(""""seasons":[{"number":1,"episodes":[{"number":2}]}]""" in on[0] && """"seasons":[{"number":2,"episodes":[{"number":1}]}]""" in on[1] && """"rating":9""" in on[2])
        // Refused: as it was.
        n.answers.remove("SaveMediaListEntry"); val was = t.lists.all.getValue(Tracker.AniList).single(); assertFalse(t.lists.edit(Tracker.AniList, was, true, Edit(OnList.Dropped, 1, null), order, true)); assertEquals(was, t.lists.all.getValue(Tracker.AniList).single())
    }
}
