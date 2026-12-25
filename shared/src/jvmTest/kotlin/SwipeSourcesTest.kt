package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/**
 * Swipe (Shorts) goes through every Shorts source installed unless one was chosen: their rows asked for at once, starting with the
 * first to answer. A source that fails, or doesn't answer, is passed over; so is a title that has nothing to play, or whose links' server turns them away.
 */
class SwipeSourcesTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private class Fake(real: Platform) : Platform by real {
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun download(url: String, name: String) = "p"
        // Its server answers each but Drama Dead's (a CDN's 403).
        override suspend fun reach(stream: Stream) = if (stream.url == "dead") Reach.No else Reach.Yes
        override suspend fun engine(request: String): String {
            val o = Json.parseToJsonElement(request).jsonObject
            val p = o["params"]!!.jsonObject
            fun str(k: String) = (p[k] as? JsonPrimitive)?.contentOrNull
            fun ok(r: JsonElement) = buildJsonObject { put("id", 1); put("result", r) }.toString()
            return when (o["method"]!!.jsonPrimitive.content) {
                "loadPlugin" -> ok(buildJsonObject { putJsonArray("providers") { addJsonObject { put("name", str("url")); put("hasMainPage", true); putJsonArray("sections") {} } } })
                "mainPage" -> when (str("provider")) {
                    "DramaBox" -> buildJsonObject { put("id", 1); putJsonObject("error") { put("message", "HTTP 500") } }.toString()
                    "ShortMax" -> { awaitCancellation() }
                    else -> ok(buildJsonObject { putJsonArray("sections") { addJsonObject { put("name", "Popular"); put("hasNext", false); putJsonArray("items") {
                        for (n in if (str("provider") == "SlowShort") listOf("SlowA", "SlowB", "SlowC", "Quick") else listOf("Bad", "Dead", "One", "Two", "Three")) addJsonObject { put("name", "Drama $n"); put("url", "/$n"); put("type", "TvSeries") }
                    } } } })
                }
                "load" -> { val u = str("url")!!; ok(buildJsonObject { put("name", u); put("url", u); put("type", "TvSeries"); putJsonArray("episodes") {
                    for (e in 1..2) addJsonObject { put("name", "$e"); put("season", 1); put("episode", e); put("data", "$u#$e") } } }) }
                "loadLinks" -> { if ("Slow" in str("data")!!) delay(8_000); ok(buildJsonObject { putJsonArray("links") { if ("Bad" !in str("data")!!) addJsonObject { put("name", "S"); put("url", if ("Dead" in str("data")!!) "dead" else "u"); put("quality", 1080); put("type", "M3U8") } }; putJsonArray("subtitles") {} }) }
                else -> ok(JsonObject(emptyMap()))
            }
        }
    }

    @Test fun everySourcePassingOverThoseThatFail() = runBlocking {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope)
        store.start().join()
        for (n in listOf("DramaBox", "ShortMax", "ReelShort")) store.toggleInstall(PluginInfo(n, n, n, tvTypes = listOf("TvSeries")), Repo("r", "R")).join()
        withTimeout(10_000) { while (store.prefs.sourcesIn(store.homeSources, Media.Shorts).size < 3) delay(20) }
        // Every Shorts source at first.
        assertFalse(store.prefs.swipeOne)
        val f = Feed(store, !store.prefs.swipeOne)
        // ShortMax never answers and DramaBox fails: ReelShort's titles play, without waiting for the others.
        // (Polled: Feed.first waits on Compose's snapshots, which nothing applies here.)
        f.fill(0)
        withTimeout(Feed.SOURCE_MS / 2) { while (f.items.size < 3) delay(20) }
        assertEquals(setOf("Drama One", "Drama Two", "Drama Three"), f.items.map { it.title.name }.toSet(), "A title with nothing to play, or whose server turns it away, was let in")
        assertTrue(f.items.all { it.title.source.endsWith("ReelShort") })
        f.stop()
    }

    /** The first title found to play comes first, not kept waiting on slower ones tried beside it (the owner waited long for the first). */
    @Test fun quickestFirst() = runBlocking {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope)
        store.start().join()
        store.toggleInstall(PluginInfo("SlowShort", "SlowShort", "SlowShort", tvTypes = listOf("TvSeries")), Repo("r", "R")).join()
        withTimeout(10_000) { while (store.prefs.sourcesIn(store.homeSources, Media.Shorts).isEmpty()) delay(20) }
        val f = Feed(store, !store.prefs.swipeOne)
        f.fill(-Feed.AHEAD)
        // Three of its four titles take 8 seconds to find their streams: the quick one is there long before.
        withTimeout(4_000) { while (f.items.isEmpty()) delay(20) }
        assertEquals("Drama Quick", f.items.first().title.name)
        f.stop()
    }

    /** Found ahead while Home shows Swipe's button: a press opens the first title at once. Found for other sources, it isn't used. */
    @Test fun foundAheadOpensAtOnce() = runBlocking {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope)
        store.start().join()
        store.toggleInstall(PluginInfo("ReelShort", "ReelShort", "ReelShort", tvTypes = listOf("TvSeries")), Repo("r", "R")).join()
        withTimeout(10_000) { while (store.prefs.sourcesIn(store.homeSources, Media.Shorts).isEmpty()) delay(20) }
        prepareSwipe(store)
        withTimeout(Feed.SOURCE_MS / 2) { while (store.swipeAhead?.feed?.items.isNullOrEmpty()) delay(20) }
        val nav = Nav()
        startSwipe(store, nav)
        val play = nav.stack.lastOrNull() as? Screen.Play
        assertNotNull(play, "it waited")
        assertFalse(nav.swipeStarting)
        assertTrue(play.feed!!.items.first().title.name.startsWith("Drama "))
        assertNull(store.swipeAhead)
        play.feed!!.stop()
        // Another way to swipe chosen since: found again, not opened from the old. (Two Shorts sources and Home on one of them: else both ways are the same.)
        store.toggleInstall(PluginInfo("ShortMax", "ShortMax", "ShortMax", tvTypes = listOf("TvSeries")), Repo("r", "R")).join()
        withTimeout(10_000) { while (store.prefs.sourcesIn(store.homeSources, Media.Shorts).size < 2) delay(20) }
        prepareSwipe(store)
        store.setPrefs { it.copy(swipeOne = true, media = Media.Shorts) }; assertEquals("ReelShort", store.current?.name)
        val again = Nav()
        startSwipe(store, again)
        assertTrue(again.swipeStarting && again.stack.isEmpty())
    }

    /**
     * One Home for everything shows Swipe's button to all with a Shorts source: its titles are found ahead only once Swipe was used on
     * this device. Home's source changed to a film's after it keeps what was found, as Swipe goes through the same sources.
     */
    @Test fun oneHomeAheadOnlyOnceSwiped() = runBlocking {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope)
        store.start().join()
        for (n in listOf("ReelShort", "Cinema")) store.toggleInstall(PluginInfo(n, n, n, tvTypes = listOf(if (n == "Cinema") "Movie" else "TvSeries")), Repo("r", "R")).join()
        withTimeout(10_000) { while (store.homeSources.size < 2) delay(20) }
        store.setPrefs { it.copy(categories = false) }
        assertFalse(store.light)
        keepSwipeReady(store)
        assertNull(store.swipeAhead, "found ahead before Swipe was ever used")
        // Used once: from then on, found ahead.
        val nav = Nav(); startSwipe(store, nav)
        assertEquals(true, store.swipedHere)
        val keeping = launch { keepSwipeReady(store) }
        withTimeout(Feed.SOURCE_MS / 2) { while (store.swipeAhead == null) delay(20) }
        val found = store.swipeAhead
        store.choose(store.homeSources.first { it.name == "Cinema" })
        prepareSwipe(store)
        assertSame(found, store.swipeAhead, "Home's film source made it find again")
        keeping.cancel(); found!!.feed.stop()
    }

    /** One Home for everything with one source chosen to swipe through, Home's being a film source: the Shorts sources, not the films'. */
    @Test fun oneHomeSwipesShorts() = runBlocking {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope)
        store.start().join()
        for (n in listOf("ReelShort", "Cinema")) store.toggleInstall(PluginInfo(n, n, n, tvTypes = listOf(if (n == "Cinema") "Movie" else "TvSeries")), Repo("r", "R")).join()
        withTimeout(10_000) { while (store.homeSources.size < 2) delay(20) }
        val film = store.homeSources.first { it.name == "Cinema" }
        assertTrue(store.prefs.sourcesIn(store.homeSources, Media.Shorts).none { it.id == film.id })
        store.setPrefs { it.copy(categories = false, swipeOne = true) }
        store.choose(film)
        val f = Feed(store, !store.prefs.swipeOne)
        f.fill(0)
        withTimeout(Feed.SOURCE_MS / 2) { while (f.items.size < 3) delay(20) }
        assertTrue(f.items.all { it.title.source.endsWith("ReelShort") }, "swiped through ${f.items.map { it.title.source }}")
        f.stop()
    }
}
