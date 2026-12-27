package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** Discover's Install all: what it adds of those the filters show, across lists and apps, and how it goes. */
class InstallManyTest {
    private fun plugins(host: String, vararg names: String) = names.joinToString(",", "[", "]") { """{"internalName":"$it","name":"$it","url":"https://$host/$it.cs3","version":1,"status":${if (it == "Gone") 0 else 1},"tvTypes":["Anime"],"language":"en"}""" }
    private val web = mapOf(
        "https://dir.example/all.json" to """{"lists":[{"kind":"cloudstream","url":"https://a/repo.json"},{"kind":"cloudstream","url":"https://b/repo.json"},{"kind":"nuvio","url":"https://n/manifest.json"},{"kind":"stremio","url":"https://s/all.json"}]}""",
        "https://a/repo.json" to """{"name":"List A","pluginLists":["https://a/plugins.json"]}""", "https://a/plugins.json" to plugins("a", "One", "Two", "Bad", "Gone"),
        "https://b/repo.json" to """{"name":"List B","pluginLists":["https://b/plugins.json"]}""", "https://b/plugins.json" to plugins("b", "Two", "Three"),
        "https://n/manifest.json" to """{"name":"N","version":"1","scrapers":[{"id":"x","name":"X","filename":"x.js","supportedTypes":["tv"]},{"id":"y","name":"Y","filename":"y.js","supportedTypes":["tv"]},{"id":"z","name":"Z","filename":"z.js","supportedTypes":["tv"]}]}""",
        "https://s/all.json" to """[{"transportUrl":"https://add.example/manifest.json","manifest":{"id":"add","name":"Add","version":"1","resources":["stream"],"types":["movie"]}},{"transportUrl":"https://set.example/manifest.json","manifest":{"id":"set","name":"Set","version":"1","resources":["stream"],"types":["movie"],"behaviorHints":{"configurable":true,"configurationRequired":true}}}]""",
        "https://add.example/manifest.json" to """{"id":"add","name":"Add","version":"1","resources":["stream"],"types":["movie"]}""",
        "https://v3-cinemeta.strem.io/manifest.json" to """{"id":"c","name":"Cinemeta","version":"3","resources":["catalog","meta"],"types":["movie","series"],"catalogs":[{"type":"movie","id":"top","name":"Popular"}]}""",
    )
    private var bad = true; private var gate: CompletableDeferred<Unit>? = null
    private suspend fun store(): Store {
        // One thread, as the app's own: what is kept is changed by it alone, and two changes at once lost one.
        val scope = CoroutineScope(java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }.asCoroutineDispatcher()); val files = HashMap<String, String>()
        val p = object : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) {
            override suspend fun fetch(url: String) = web[url] ?: throw java.io.IOException("HTTP 404")
            override suspend fun follow(url: String) = url to fetch(url)
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun engine(request: String) = """{"id":1,"result":{"providers":[{"name":"P","hasMainPage":true,"sections":[]}]}}"""
            override suspend fun download(url: String, name: String): String { gate?.await(); if (bad && "Bad" in url) throw java.io.IOException("HTTP 500"); return name }
            override suspend fun delete(path: String) {}
            override suspend fun tip(path: String) = ""
        }
        val s = Store(p, scope); s.start().join()
        s.setPrefs { it.copy(directory = "https://dir.example/all.json") }; s.discovery.reset()
        withTimeout(10_000) { while (s.discovery.loading || s.discovery.offers.size < 11) delay(20) }
        return s
    }

    /** Each source once whatever lists have it; those here, down or to be set up first are left out and counted. */
    @Test fun gathers() = runBlocking<Unit> {
        val s = store(); val d = s.discovery
        val g = d.gather(d.offers, s.saved)
        assertEquals(setOf("One", "Two", "Bad", "Three", "X", "Y", "Z", "Add"), g.add.map { it.name }.toSet()); assertEquals(8, g.add.size)
        assertEquals(listOf(0, 1, 1, 1), listOf(g.had, g.twice, g.setUp, g.not))
        d.install(d.offers.first { it.name == "Two" && it.list == "https://b/repo.json" }).join(); d.install(d.offers.first { it.name == "X" }).join()
        val then = d.gather(d.offers, s.saved)
        // Two is here from B: A's isn't offered, and B's is had. X's list came with it alone on.
        assertEquals(setOf("One", "Bad", "Three", "Y", "Z", "Add"), then.add.map { it.name }.toSet()); assertEquals(2, then.had); assertEquals(1, then.twice)
        // Two, X, and Cinemeta, which came with X.
        assertEquals(3, s.extensionsOn)
    }

    /** One or several lists alone; and only the person's own narrowing brings Install all. */
    @Test fun lists() = runBlocking<Unit> {
        val s = store(); val d = s.discovery
        fun shown(l: Set<String>) = shownOf(d.offers, d.seen, Narrowing("", Purpose.All, null, true, null, true, Order.Name, false, "en", l)).map { it.name }
        assertEquals(listOf("Three", "Two"), shown(setOf("https://b/repo.json"))); assertEquals(listOf("Three", "Two", "X", "Y", "Z"), shown(setOf("https://b/repo.json", "https://n/manifest.json")))
        val f = Finding(); assertFalse(f.narrowed); f.working = false; f.mine = false; assertFalse(f.narrowed)
        f.lists = setOf("https://b/repo.json"); assertTrue(f.narrowed); f.lists = emptySet(); f.purpose = Purpose.Anime; assertTrue(f.narrowed)
    }

    /** All of them, of every app; the one that fails is counted, and comes when tried again. */
    @Test fun installsAll() = runBlocking<Unit> {
        val s = store(); val d = s.discovery; val add = d.gather(d.offers, s.saved).add.filter { it.name != "Z" }
        withTimeout(20_000) { d.many.start(add)!!.join() }
        val r = d.many.run!!
        assertTrue(r.over); assertEquals(7, r.done); assertEquals(listOf("Bad"), r.failed.map { it.name }); assertEquals(6, r.added)
        assertEquals(setOf("One", "Two", "Three"), s.saved.installed.map { it.info.internalName }.toSet())
        assertEquals(listOf("x", "y"), s.saved.nuvio.single().let { l -> l.scrapers.filter(l::on).map { it.id } }, "Z wasn't asked for")
        assertEquals(setOf("https://add.example", "https://v3-cinemeta.strem.io"), s.saved.addons.map { it.base }.toSet())
        assertTrue(add.none(d::busy))
        bad = false; d.many.again(); withTimeout(10_000) { while (d.many.run?.over != true) delay(10) }
        assertEquals(1, d.many.run!!.added); assertTrue(s.saved.installed.any { it.info.internalName == "Bad" })
        d.many.close(); assertNull(d.many.run)
    }

    /** Stopped: what isn't in yet doesn't come, nothing is left busy, and another can begin. */
    @Test fun stops() = runBlocking<Unit> {
        val s = store(); val d = s.discovery; val add = d.gather(d.offers, s.saved).add.filter { it.plugin != null }
        gate = CompletableDeferred()
        val job = d.many.start(add)!!; delay(100)
        assertFalse(d.many.run!!.over); assertNull(d.many.start(add), "one at a time"); assertTrue(add.any(d::busy))
        d.many.stop(); withTimeout(5000) { job.join() }
        assertTrue(d.many.run!!.over); assertTrue(add.none(d::busy)); assertEquals(0, s.saved.installed.size); assertEquals(emptyList(), d.many.run!!.failed)
        gate = null; bad = false; withTimeout(10_000) { d.many.start(add)!!.join() }; assertEquals(add.size, s.saved.installed.size)
    }
}
