package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** What Home's Keep watching goes on with has its streams found while Home is looked at ([Store.readyNext]), and a link that went with the app's last run isn't tried ([LastLinks]). */
class HomeAheadTest {
    private val scope = CoroutineScope(SupervisorJob() + java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher())
    @AfterTest fun done() { scope.cancel() }
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    private val opened = java.util.Collections.synchronizedList(ArrayList<String>())
    private var clock = 1_800_000_000_000L
    private var takes = 0L; private var none = false; private var short = false; private var tv = false; private var onData = false; private var most = Int.MAX_VALUE
    private fun title(n: String) = Title(n, n, "P")
    private fun store(): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        return Store(object : Platform by real {
            override val lowMemory get() = short
            override val isTv get() = tv
            override val engineAtOnce get() = most
            override val metered get() = onData
            override val countsData get() = onData
            override fun now() = clock
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun download(url: String, name: String) = "p"
            override suspend fun engine(request: String): String = when {
                "loadPlugin" in request -> """{"id":1,"result":{"providers":[{"name":"P","lang":"en","hasMainPage":true,"sections":[]}]}}"""
                "loadLinks" in request -> { val d = Regex("\"data\":\"([^\"]+)\"").find(request)!!.groupValues[1]; asked += d; delay(takes)
                    if (none) """{"id":1,"result":{"links":[],"subtitles":[]}}""" else """{"id":1,"result":{"links":[{"name":"S","url":"http://127.0.0.1:5000/g/$d","quality":1080,"type":"M3U8"}],"subtitles":[]}}""" }
                "\"load\"" in request -> { opened += "load"; """{"id":1,"result":{"name":"a","url":"a","type":"TvSeries","episodes":[{"name":"One","season":1,"episode":1,"data":"a-1"},{"name":"Two","season":1,"episode":2,"data":"a-2"}],"syncIds":{"imdb":"tt0409591"}}}""" }
                "\"behind\"" in request -> """{"id":1,"result":{"url":"https://far/${request.substringAfter("/g/").substringBefore('"')}.m3u8","headers":{"Referer":"https://vid/"}}}"""
                else -> """{"id":1,"result":{}}"""
            }
        }, scope).also { runBlocking { it.start().join(); if (it.sources.none { s -> s.name == "P" }) it.toggleInstall(PluginInfo("P", "P", "u", tvTypes = listOf("Movie", "TvSeries")), Repo("r", "R")).join() } }
    }
    private suspend fun <T> Store.on(f: suspend Store.() -> T) = withContext(scope.coroutineContext.minusKey(Job)) { f() }
    private suspend fun Store.watched(vararg names: String) = on { for (n in names.reversed()) { clock += 1000; val t = title(n).copy(source = sources.first().id)
        val e = Episode("One", 1, 1, "$n-1", null, null, null); opened(t, e); keepPlace(t, e) } }
    private fun Store.keepPlace(t: Title, e: Episode) = watched(t, e, 600_000, 2_400_000)
    private fun Store.of(n: String) = title(n).copy(source = sources.first().id)

    @Test fun firstTwoFoundWhileHomeIsLookedAt() = runBlocking<Unit> {
        val s = store(); s.watched("a", "b", "c")
        assertEquals(listOf("a", "b", "c"), s.on { watchingIn(prefs.mediaNow, false).map { it.first.title.name } })
        s.on { readyNext() }; assertEquals(listOf("a-1", "b-1"), asked.toList())
        // Home come back to: not asked again while they are fresh.
        s.on { readyNext() }; assertEquals(2, asked.size)
        // Pressed: at once from these, nothing more asked. The other's stays, though this one was played and its page asked.
        s.on { prepare(of("a"), "a-1", onPage = true) }; assertEquals("http://127.0.0.1:5000/g/a-1", s.on { streams(of("a"), "a-1") }.links.single().url); assertEquals(2, asked.size)
        s.on { streams(of("b"), "b-1") }; assertEquals(2, asked.size)
        // Taken once: tried again is asked anew.
        s.on { streams(of("a"), "a-1") }; assertEquals(3, asked.size)
        // Grown old: asked anew too.
        s.on { readyNext() }; val n = asked.size; clock += 11 * 60_000; s.on { streams(of("b"), "b-1") }; assertEquals(n + 1, asked.size)
    }
    /** A title come by sync, its page never opened here: the picture of the episode it was left at is found as Home is looked at, its page asked for once. */
    @Test fun episodePicturesFound() = runBlocking<Unit> {
        val s = store(); s.watched("a"); val still = "https://episodes.metahub.space/tt0409591/1/1/"
        fun left() = s.progress(s.of("a"))!!
        assertTrue(s.watchPictures(left(), false, false).all { it == null })
        // Where memory is short, not the whole row ahead; nor on counted data, with the setting off, or where the cards are posters.
        short = true; s.on { findStills() }; short = false; onData = true; s.on { findStills() }; onData = false
        s.on { setPrefs { it.copy(watchCards = WatchCards.Posters) }; findStills(); setPrefs { it.copy(watchCards = WatchCards.Wide, early = false) }; findStills(); setPrefs { it.copy(early = true) } }
        assertEquals(0, opened.size)
        s.on { findStills() }; assertEquals(1, opened.size)
        assertEquals(true, s.watchPictures(left(), false, false).firstOrNull { it != null }?.startsWith(still), "${s.watchPictures(left(), false, false)}")
        // Found: not asked again; and kept with it as it plays on, for the other devices.
        s.on { findStills(); findStill(left()) }; assertEquals(1, opened.size)
        s.watched("a"); assertEquals(true, left().ownStill?.startsWith(still))
    }
    @Test fun notMoreThanItShould() = runBlocking<Unit> {
        val s = store(); s.watched("a", "b")
        onData = true; s.on { readyNext() }; assertEquals(listOf("a-1"), asked.toList())
        onData = false; short = true; s.on { readyNext() }; assertEquals(1, asked.size)
        // Nor on a TV: a source's scripts beside a remote going along Home made it lag.
        short = false; tv = true; s.on { readyNext() }; assertEquals(1, asked.size); tv = false
        s.on { setPrefs { it.copy(early = false) }; readyNext() }; assertEquals(1, asked.size)
        // Its kept link plays by itself: only the other is looked for.
        s.on { setPrefs { it.copy(early = true) }; playedWith(of("b"), "b-1", Stream("S", "https://x/b", 1080, "M3U8", emptyMap(), false), emptyList()) }; delay(200)
        s.on { readyNext() }; assertEquals(1, asked.size)
    }
    /** Another title opened: what Home still looks for is let go, so that it doesn't hold it up. One pressed while it is looked for goes on with that. */
    @Test fun givesWay() = runBlocking<Unit> {
        val s = store(); s.watched("a", "b"); takes = 1500
        val home = scope.launch { s.readyNext() }; withTimeout(5000) { while (asked.isEmpty()) delay(10) }; home.cancel()
        val got = s.on { streams(of("a"), "a-1") }; assertEquals(1, got.links.size); assertEquals(1, asked.size)
        val again = scope.launch { s.readyNext() }; withTimeout(5000) { while (asked.size < 2) delay(10) }; again.cancel()
        s.on { prepare(of("z"), "z-1", onPage = true) }; delay(100); takes = 0
        s.on { streams(of("a"), "a-1") }; assertEquals(listOf("a-1", "a-1", "z-1", "a-1"), asked.toList())
    }
    /** The link last played with has the engine to itself till it shows: on an iPhone 15 s at most, and through an extension's own server 20 s anywhere (Eclipsia's took 7 to 11 s by itself); elsewhere the search goes on beside it at once. */
    @Test fun keptLinkHasTheEngine() = runBlocking<Unit> {
        val s = store(); s.watched("a"); val shows = CompletableDeferred<Unit>(); val a = s.of("a")
        val far = Stream("S", "https://x/a", 1080, "M3U8", emptyMap(), false); val local = far.copy(url = "http://127.0.0.1:5000/g/a")
        s.on { streamsBeside(a, "a-1", far) { shows.await() } }; assertEquals(1, asked.size)
        val own = scope.launch { s.streamsBeside(a, "a-1", local) { shows.await() } }
        delay(6_000); assertEquals(1, asked.size, "a slow one of its own server isn't searched beside"); shows.complete(Unit); own.join(); assertEquals(2, asked.size)
        most = 4; val began = System.nanoTime(); s.on { streamsBeside(a, "a-1", far) { awaitCancellation() } }; assertEquals(3, asked.size); assertTrue(System.nanoTime() - began in 14_500_000_000..20_000_000_000)
    }
    /** Eclipsia's streams come through its own server, gone when the app is closed: what the address stood for is kept, and plays when it is opened again, with nothing searched. */
    @Test fun keptLinkOutlastsTheApp() = runBlocking<Unit> {
        val local = Stream("VidBolt", "http://127.0.0.1:5000/g/a-1", 1080, "M3U8", mapOf("referer" to "http://old/", "User-Agent" to "U"), false)
        val s = store(); val a = s.of("a"); s.on { playedWith(a, "a-1", local, listOf(Subtitle("English", "https://x/en.srt"), Subtitle("Malay", "http://127.0.0.1:5000/s/ms.vtt"))) }
        withTimeout(5000) { while ("far" !in files[LastLinks.FILE].orEmpty()) delay(10) }
        assertEquals(local, s.on { lastLink(a, "a-1") }!!.links.single(), "its own while the app is open")
        clock += 60_000; val again = store(); val got = again.on { lastLinkToPlay(a, "a-1") }!!
        assertEquals("https://far/a-1.m3u8", got.links.single().url); assertEquals("VidBolt", got.links.single().name)
        assertEquals(mapOf("User-Agent" to "U", "Referer" to "https://vid/"), got.links.single().headers); assertEquals(listOf("English"), got.subtitles.map { it.lang })
        assertEquals(0, asked.size)
        // An update of the extension leaves it, by that address; anything else done with the extension doesn't.
        val key = a.source + "|a-1"
        again.lastLinks.forgetSources(listOf(a.source), updated = true).join(); assertEquals("https://far/a-1.m3u8", again.lastLinks.of(key, 24)!!.links.single().url)
        again.lastLinks.forgetSources(listOf(a.source)).join(); assertNull(again.lastLinks.of(key, 24))
    }
    /** Nor does another take over from it as soon as from any other. */
    @Test fun keptLinkGivenTime() {
        val far = Stream("S", "https://x/a", 1080, "M3U8", emptyMap(), false); val local = far.copy(url = "http://127.0.0.1:5000/g/a")
        assertEquals(RACE_LOCAL_MS, raceFrom(local, false, true)); assertEquals(RACE_LINK_MS, raceFrom(far, false, true)); assertEquals(RACE_SLOW_MS, raceFrom(far, false, true, slow = true)); assertEquals(RACE_KEPT_MS, raceFrom(far, true, false, slow = true))
        assertEquals(RACE_KEPT_MS, raceFrom(local, true, false)); assertEquals(RACE_SWITCH_MS, raceFrom(local, false, false)); assertEquals(RACE_SWITCH_MS, raceFrom(null, false, false))
    }
    /** Another title's page opened: what is still looked for early is let go at once, not once that page's details are in; its own search and what was found stay. */
    @Test fun aPageOpenedComesFirst() = runBlocking<Unit> {
        val s = store(); s.watched("a", "b"); takes = 1500
        val home = scope.launch { s.readyNext() }; withTimeout(5000) { while (asked.isEmpty()) delay(10) }; home.cancel()
        // Its own page: goes on, and Play uses it.
        s.on { opensPage(of("a")) }; s.on { streams(of("a"), "a-1") }; assertEquals(1, asked.size)
        val again = scope.launch { s.readyNext() }; withTimeout(5000) { while (asked.size < 2) delay(10) }; again.cancel()
        s.on { opensPage(of("z")) }; takes = 0; s.on { streams(of("a"), "a-1") }; assertEquals(3, asked.size)
        // Found already: kept.
        s.on { readyNext() }; val n = asked.size; s.on { opensPage(of("z")) }; s.on { streams(of("a"), "a-1") }; assertEquals(n, asked.size)
    }
    /** What Watch on a film of Explore's plays, on from where it was left; where there is something to choose, its page. */
    @Test fun watchPlaysAFilm() = runBlocking<Unit> {
        val s = store(); s.watched("a"); val t = s.of("a")
        fun page(data: String?, vararg e: Episode) = Details(t, null, null, emptyList(), null, data, e.toList(), emptyList())
        fun ep(n: Int) = Episode("E$n", 1, n, "a-$n", null, null, null)
        assertEquals(600_000, s.on { filmPlay(this, t, page("a-1")) }!!.startMs)
        assertEquals(0, s.on { filmPlay(this, t, page("other")) }!!.startMs)
        assertNotNull(s.on { filmPlay(this, t, page(null, ep(1))) }); assertNull(s.on { filmPlay(this, t, page(null, ep(1), ep(2))) }); assertNull(s.on { filmPlay(this, t, page(null)) })
    }
    /** Found nothing: asked anew at Play. */
    @Test fun nothingFound() = runBlocking<Unit> {
        val s = store(); s.watched("a"); none = true; s.on { readyNext() }; none = false
        assertEquals(1, s.on { streams(of("a"), "a-1") }.links.size); assertEquals(2, asked.size)
    }
    @Test fun aLinkOfTheLastRunIsLeft() = runBlocking<Unit> {
        fun links() = LastLinks(object : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) {
            override fun now() = clock
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text } }, scope)
        fun at(u: String) = Stream("VixSrc", u, 1080, "M3U8", emptyMap(), false)
        val l = links(); l.keep("P|own", at("http://127.0.0.1:61543/g/x"), emptyList(), "VixSrc").join(); l.keep("P|web", at("https://h/x.m3u8"), emptyList()).join()
        // This run's own server still answers.
        clock += 60_000; assertNotNull(l.of("P|own", 24)); assertNotNull(l.of("P|web", 24))
        val next = links(); assertNull(next.of("P|own", 24)); assertNotNull(next.of("P|web", 24)); assertEquals("VixSrc", next.pickOf("P|own"))
        clock += 60_000; next.keep("P|own", at("http://127.0.0.1:50000/g/y"), emptyList()).join(); assertEquals("http://127.0.0.1:50000/g/y", next.of("P|own", 24)!!.links.single().url)
    }
}
