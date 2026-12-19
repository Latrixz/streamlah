package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/**
 * Swipe (Shorts) goes through every Shorts source installed unless one was chosen: their rows asked for at once, starting with the
 * first to answer. A source that fails, or doesn't answer, is passed over; so is a title that has nothing to play.
 */
class SwipeSourcesTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private class Fake(real: Platform) : Platform by real {
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun download(url: String, name: String) = "p"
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
                        for (n in listOf("Bad", "One", "Two", "Three")) addJsonObject { put("name", "Drama $n"); put("url", "/$n"); put("type", "TvSeries") }
                    } } } })
                }
                "load" -> { val u = str("url")!!; ok(buildJsonObject { put("name", u); put("url", u); put("type", "TvSeries"); putJsonArray("episodes") {
                    for (e in 1..2) addJsonObject { put("name", "$e"); put("season", 1); put("episode", e); put("data", "$u#$e") } } }) }
                "loadLinks" -> ok(buildJsonObject { putJsonArray("links") { if ("Bad" !in str("data")!!) addJsonObject { put("name", "S"); put("url", "u"); put("quality", 1080); put("type", "M3U8") } }; putJsonArray("subtitles") {} })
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
        assertEquals(setOf("Drama One", "Drama Two", "Drama Three"), f.items.map { it.title.name }.toSet(), "A title with nothing to play was let in")
        assertTrue(f.items.all { it.title.source.endsWith("ReelShort") })
        f.stop()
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
