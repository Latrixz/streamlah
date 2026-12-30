package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** A title put on a tracker's list by hand, from Save to. */
@OptIn(ExperimentalTestApi::class)
class TrackerAddsTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Net(real: Platform, tv: Boolean = false) : Platform by real {
        override val isTv = tv
        val files = HashMap<String, String>(); val secrets = HashMap<String, String>(); val asked = java.util.Collections.synchronizedList(ArrayList<String>()); val answers = LinkedHashMap<String, String>()
        override fun now() = 1_800_000_000_000L
        override val version = "1"
        override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun fetch(url: String): String = error("offline")
        override suspend fun secret(name: String) = secrets[name]; override suspend fun keepSecret(name: String, text: String?) { if (text == null) secrets.remove(name) else secrets[name] = text }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            asked += (if (method != null) "$method " else "") + url + " " + body.orEmpty()
            val hit = answers.entries.filter { it.key in url + " " + body }.maxByOrNull { it.key.length }
            return Answer(if (hit == null) 404 else 200, (hit?.value ?: "").encodeToByteArray())
        }
    }
    private fun net(vararg on: Tracker, tv: Boolean = false) = Net(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), tv).also { n ->
        n.secrets["trackers-$MAIN"] = buildJsonObject { for (t in on) put(t.name, buildJsonObject { put("token", "T"); put("user", "42") }) }.toString()
    }
    private val heart = Title("The Dangers in My Heart", "/h", "P/S", type = "TvSeries", year = 2023)
    private fun Net.heart(year: Int = 2023, status: String? = null) {
        answers["media(search:"] = """{"data":{"Page":{"media":[{"id":151807,"idMal":52578,"format":"TV","seasonYear":$year,"title":{"english":"The Dangers in My Heart","romaji":"Boku no Kokoro no Yabai Yatsu"}}]}}}"""
        answers["mediaListEntry{status"] = """{"data":{"Media":{"episodes":12,"title":{"english":"The Dangers in My Heart"},"mediaListEntry":${if (status == null) "null" else """{"status":"$status","progress":3}"""}}}}"""
        answers["myanimelist.net/v2/anime/52578"] = """{"num_episodes":12,"title":"Boku no Kokoro no Yabai Yatsu"}"""
        answers["SaveMediaListEntry"] = """{"data":{"SaveMediaListEntry":{"id":9}}}"""
    }
    private suspend fun Trackers.found(t: Title, w: Watch, tagged: Boolean = false): Map<Tracker, OnTracker> { val out = HashMap<Tracker, OnTracker>(); find(t, w, logins.keys, tagged) { out[it.tracker] = it }; return out }
    private fun series(t: Title, ids: Map<String, String> = emptyMap()) = Watch(t.name, false, false, t.year, null, null, ids)

    @Test fun whoTakesWhat() {
        fun of(t: Title) = Tracker.entries.associateWith { takes(it, t) }
        val anime = Title("a", "1", ANILIST, type = "Anime"); assertEquals(setOf(Tracker.MangaBaka), of(anime).filterValues { it != TrackerTakes.Sure }.keys)
        assertEquals(setOf(Tracker.AniList, Tracker.Mal, Tracker.MangaBaka), of(Title("m", "1", "s", type = MangaParts.KIND)).filterValues { it != TrackerTakes.No }.keys)
        // A source's plain series may be an anime: AniList and MyAnimeList only once it is found there.
        assertEquals(setOf(Tracker.AniList, Tracker.Mal), of(heart).filterValues { it == TrackerTakes.Maybe }.keys)
        assertEquals(TrackerTakes.No, takes(Tracker.AniList, heart.copy(type = "AsianDrama"))); assertEquals(TrackerTakes.Sure, takes(Tracker.Simkl, heart.copy(type = "AsianDrama")))
        for (k in listOf("Live", "Music", "NSFW")) assertTrue(of(heart.copy(type = k)).values.all { it == TrackerTakes.No }, k)
        assertEquals(setOf(Tracker.MangaBaka), of(heart.copy(type = NovelParts.KIND)).filterValues { it != TrackerTakes.No }.keys)
    }

    /** The one asked about: a source has it as a plain series, and it is found among anime by its name and its very year, on none of the lists. */
    @Test fun plainSeriesIsFoundAmongAnime() = runBlocking<Unit> {
        val n = net(Tracker.AniList, Tracker.Mal); n.heart(); val t = Trackers(n, scope) { MAIN }.also { it.start() }
        val got = t.found(heart, series(heart))
        val a = got.getValue(Tracker.AniList); assertFalse(a.on); assertEquals(":151807", a.x?.ref); assertEquals("52578", got.getValue(Tracker.Mal).x?.ref)
        n.asked.clear(); var ok: Boolean? = null
        t.lists.add(Tracker.AniList, a.x!!, OnList.Planning) { ok = it }.join()
        assertEquals(true, ok); assertTrue(""""mediaId":151807,"status":"PLANNING"""" in n.asked.single())
        assertEquals(OnList.Planning, t.lists.all.getValue(Tracker.AniList).single().shelf)
        // Off it again at once: its entry's number is asked for first.
        n.answers["mediaListEntry{id}"] = """{"data":{"Media":{"mediaListEntry":{"id":9}}}}"""; n.answers["DeleteMediaListEntry"] = """{"data":{"DeleteMediaListEntry":{"deleted":true}}}"""
        t.lists.change(Tracker.AniList, t.lists.all.getValue(Tracker.AniList).single(), null) { ok = it }.join()
        assertEquals(true, ok); assertTrue(""""id":9""" in n.asked.last()); assertTrue(t.lists.all.getValue(Tracker.AniList).isEmpty())
        // Refused: not left on it.
        n.answers.remove("SaveMediaListEntry"); t.lists.add(Tracker.AniList, a.x!!, OnList.Watching) { ok = it }.join()
        assertEquals(false, ok); assertTrue(t.lists.all.getValue(Tracker.AniList).isEmpty())
    }
    /** Never a guess: a drama a year after the anime of its name isn't it, unless its source says it is anime; no answer isn't "not there". */
    @Test fun neverAGuess() = runBlocking<Unit> {
        val n = net(Tracker.AniList); n.heart(year = 2022); val t = Trackers(n, scope) { MAIN }.also { it.start() }
        t.found(heart, series(heart)).getValue(Tracker.AniList).let { assertNull(it.x); assertFalse(it.failed) }
        assertNotNull(t.found(heart, series(heart), tagged = true).getValue(Tracker.AniList).x)
        assertTrue(Trackers(net(Tracker.AniList), scope) { MAIN }.also { it.start() }.found(heart, series(heart)).getValue(Tracker.AniList).failed)
    }
    /** On a list there that its name here didn't tell: said so, to be changed, not added over. */
    @Test fun onItAlready() = runBlocking<Unit> {
        val n = net(Tracker.AniList); n.heart(status = "CURRENT"); val t = Trackers(n, scope) { MAIN }.also { it.start() }
        val a = t.found(heart, series(heart)).getValue(Tracker.AniList); assertTrue(a.on); assertEquals(OnList.Watching, a.x?.shelf); assertEquals(3, a.x?.seen)
        // Its lists read, it is there by the anime's other name: known by its number.
        assertTrue(t.lists.known(Tracker.AniList, Listed(Title("Boku no Kokoro", "151807", ANILIST), OnList.Watching, ref = "9:151807"), heart.name))
    }
    /** Trakt, Simkl and TMDB by its IMDb number, each its own way. */
    @Test fun westernOnes() = runBlocking<Unit> {
        val film = Title("Heat", "/f", "P/S", type = "Movie", year = 1995); val w = Watch("Heat", true, false, 1995, null, null, mapOf("imdb" to "tt0113277"))
        val n = net(Tracker.Trakt, Tracker.Simkl, Tracker.Tmdb); val t = Trackers(n, scope) { MAIN }.also { it.start() }
        n.answers["trakt.tv/search/imdb/tt0113277"] = """[{"type":"movie","movie":{"title":"Heat","ids":{"trakt":8,"tmdb":949}}}]"""
        n.answers["simkl.com/search/id"] = """[{"type":"movie","ids":{"simkl":53}}]"""; n.answers["simkl.com/movies/53"] = """{"ids":{"simkl":53,"imdb":"tt0113277"}}"""
        n.answers["themoviedb.org/3/find/tt0113277"] = """{"movie_results":[{"id":949}],"tv_results":[]}"""
        val got = t.found(film, w)
        assertEquals(mapOf(Tracker.Trakt to "movie:8", Tracker.Simkl to "movies:53", Tracker.Tmdb to "movie/949"), got.mapValues { it.value.x?.ref })
        assertEquals(listOf(OnList.Planning, OnList.Completed, OnList.Dropped), addsOn(Tracker.Simkl, "movies:53"))
        n.answers["sync/watchlist"] = "{}"; n.answers["add-to-list"] = "{}"; n.answers["account/42/watchlist"] = "{}"
        suspend fun put(k: Tracker, to: OnList): String { n.asked.clear(); assertTrue(t.put(k, got.getValue(k).x!!, to)); return n.asked.single() }
        put(Tracker.Trakt, OnList.Planning).let { assertTrue(it.startsWith("https://api.trakt.tv/sync/watchlist ")); assertTrue(""""movies":[{"ids":{"trakt":8}}]""" in it) }
        assertTrue(""""movies":[{"to":"plantowatch","ids":{"simkl":53}}]""" in put(Tracker.Simkl, OnList.Planning))
        assertTrue(""""media_type":"movie","media_id":949,"watchlist":true""" in put(Tracker.Tmdb, OnList.Planning))
        n.asked.clear(); assertFalse(t.put(Tracker.Tmdb, got.getValue(Tracker.Tmdb).x!!, OnList.Watching)); assertFalse(t.put(Tracker.Simkl, got.getValue(Tracker.Simkl).x!!, OnList.Paused)); assertTrue(n.asked.isEmpty())
        // Nothing known of it there.
        n.answers["trakt.tv/search/imdb/tt0113277"] = "[]"; t.found(film, w).getValue(Tracker.Trakt).let { assertNull(it.x); assertFalse(it.failed) }
    }

    private fun ComposeUiTest.panel(n: Net, wide: Boolean, name: String, lang: String = "en", then: ComposeUiTest.(Store, Nav) -> Unit) {
        runBlocking { Lang.use(lang) }
        try {
            val store = Store(n, scope); runBlocking { store.start().join(); store.trackers.load() }; store.setPrefs { it.copy(lookAsked = true) }; runBlocking { Lang.use(lang) }
            val nav = Nav(); nav.saveTo = heart
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide) {
                Box(if (wide) Modifier.size(960.dp, 540.dp) else Modifier.size(390.dp, 800.dp)) { nav.saveTo?.let { SaveToPanel(it, nav, Modifier) } } } }
            fun shot(s: String) = System.getenv("LOOKS")?.let { d -> File(d).mkdirs(); File(d, "tracker-add-$name-$s.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("Not on your list")).fetchSemanticsNodes().isNotEmpty() }; shot("1"); then(store, nav); shot("9")
        } finally { runBlocking { Lang.use("en") } }
    }
    /** Add, its lists in the row, one chosen, Undo, and nothing sent before Done; the ticks made meanwhile kept. On a phone, in a long language and a short one. */
    @Test fun addedAtDone() { for (lang in listOf("en", "ta", "zh", "ar")) runComposeUiTest {
        val n = net(Tracker.AniList); n.heart()
        panel(n, false, lang, lang) { s, nav ->
            val plan = tr("Plan to watch")
            onNodeWithText(tr("New collection")).performTextInput("Soon")
            onNodeWithText("AniList").performClick(); waitForIdle(); onNodeWithText(tr("Choose a list")).assertExists()
            for (l in listOf("Watching", "On hold", "Completed", "Dropped")) onNodeWithText(tr(l)).assertExists()
            System.getenv("LOOKS")?.let { d -> File(d, "tracker-add-$lang-2.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            onNodeWithText(plan).performClick(); waitForIdle(); onNodeWithText(tr("Goes to {1}", plan)).assertExists()
            onNodeWithText("AniList").performClick(); waitForIdle(); onNodeWithText(tr("Not on your list")).assertExists()
            onNodeWithText("AniList").performClick(); waitForIdle(); onNodeWithText(plan).performClick(); waitForIdle()
            assertTrue(n.asked.none { "SaveMediaListEntry" in it }, "nothing is sent before Done")
            onNodeWithText(tr("Done")).performClick(); waitUntil(timeoutMillis = 8000) { s.notice != null }
            assertEquals(tr("Added to {1} on {2}", plan, "AniList"), s.notice); assertNull(nav.saveTo)
            assertEquals(1, n.asked.count { "SaveMediaListEntry" in it }); assertTrue(s.isSaved(heart)); assertEquals(listOf("Soon"), s.saved.collections.map { it.name })
            assertEquals(OnList.Planning, s.savedWhere(heart).tracked.single().second.shelf)
            // Opened again: Change, in the row too, with the other lists and off it.
            runOnIdle { nav.saveTo = heart }; waitForIdle(); onNodeWithText(tr("Change")).performClick(); waitForIdle()
            onNodeWithText(tr("Remove from {1}", "AniList")).performClick(); waitForIdle(); onNodeWithText(tr("Comes off your list")).assertExists()
        }
    } }
    /** With a remote: OK opens the lists with the focus on the first, OK chooses it and the focus is back on the row. */
    @Test fun withARemote() = runComposeUiTest {
        val n = net(Tracker.AniList, tv = true); n.heart()
        panel(n, true, "tv") { _, _ ->
            // The panel gives its first row the focus as it opens.
            waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("AniList").requestFocus(); waitForIdle()
            onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter) }
            waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused() and hasText(tr("Plan to watch"))).fetchSemanticsNodes().isNotEmpty() }
            System.getenv("LOOKS")?.let { d -> File(d, "tracker-add-tv-2.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter) }
            waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused() and hasText("AniList")).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(tr("Goes to {1}", tr("Plan to watch"))).assertExists()
        }
    }
    /** Signed in to none, or none that takes it: Save to is as it was, and nothing is asked. */
    @Test fun noTrackers() = runComposeUiTest {
        val n = net(); val store = Store(n, scope); runBlocking { store.start().join(); store.trackers.load() }; val nav = Nav(); nav.saveTo = heart; n.asked.clear()
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides false) { Box(Modifier.size(390.dp, 800.dp)) { nav.saveTo?.let { SaveToPanel(it, nav, Modifier) } } } }
        waitForIdle(); onNodeWithText(tr("On your trackers")).assertDoesNotExist(); assertTrue(n.asked.none { "anilist" in it || "trakt" in it })
    }
}
