package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** The sources and the size of file a person puts first (Player → Streams): Sandeep on Discord. Nothing set: as it was. */
class FirstSourcesTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun s(name: String, q: Int, gb: Double = 0.0, from: String? = null, by: String? = null, type: String = "VIDEO") =
        Stream(name + if (gb > 0) " 💾 $gb GB" else "", "https://${name.filter(Char::isLetterOrDigit)}$gb.example/$q", q, type, emptyMap(), false, from = from, by = by)
    private val kite = s("Kite 4K", 2160, 41.0, "Kite"); private val lantern = s("Lantern", 1080, 18.6, "Lantern", "N:l#x"); private val big = s("Harbour", 1080, 14.2, "Harbour", "A:h|Harbour")
    private val small = s("Harbour", 1080, 4.1, "Harbour", "A:h|Harbour"); private val north = s("Northstar", 1080, 0.0, "Northstar")
    private val all = listOf(kite, small, north, big, lantern)
    private val harbour = FirstSource("A:h|Harbour", "Harbour")
    private fun lines(l: List<Stream>) = l.map { streamLine(it.name + "  ·  ${it.quality}p", it) }
    private fun opened(l: List<Stream>, w: Wanted?) = arranged(lines(l), StreamPick.first(null, w, 1080)).flatMap { it.rows }.map { l[it] }

    @Test fun nothingSetIsAsItWas() {
        val android = object : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) { override val metered get() = false }
        assertNull(wantedOf(Prefs(), android))
        assertEquals(ranked(all, 1080), ranked(all, 1080, wanted = Wanted("", "")))
        // An add-on's own size shows, and changes nothing of what plays by itself: a remux named without it isn't put after a small one.
        val told = all.map { it.copy(bytes = 60_000_000_000) }
        assertEquals(ranked(all, 1080).map { it.url }, ranked(told, 1080).map { it.url })
        assertEquals(StreamOrder.Quality, StreamPick.first(null, null, 1080).order)
        assertEquals(arranged(lines(all), StreamPick()).map { it.rows }, arranged(lines(all), StreamPick.first(null, null, 1080)).map { it.rows })
    }

    @Test fun byFileSize() {
        val largest = Wanted("", "", size = FileSize.Largest)
        assertEquals(listOf(lantern, big, small, north, kite), ranked(all, 1080, wanted = largest)); assertEquals(listOf(lantern, big, small, north, kite), opened(all, largest))
        assertEquals(kite, ranked(all, 2160, wanted = largest).first()); assertEquals(kite, ranked(all, 0, wanted = largest).first())
        val smallest = Wanted("", "", size = FileSize.Smallest)
        assertEquals(listOf(small, big, lantern, north, kite), ranked(all, 1080, wanted = smallest)); assertEquals(listOf(small, big, lantern, north, kite), opened(all, smallest))
        // Within the quality set, the larger file of a lower one goes first; as its add-on says, where its name doesn't.
        val hd = s("Pebble", 720).copy(bytes = 20_000_000_000)
        assertEquals(hd, ranked(all + hd, 1080, wanted = largest).first()); assertEquals("20.0 GB", streamLine("Pebble", hd).face.size)
        // Not one that is still to be fetched, nor a cam.
        val cam = s("Reef HDCAM", 1080, 30.0); val torrent = s("Reef", 1080, 30.0, type = TORRENT)
        assertEquals(listOf(lantern, cam), listOf(ranked(all + cam + torrent, 1080, wanted = largest).first(), ranked(all + cam + torrent, 1080, wanted = largest).last()))
    }

    @Test fun bySource() {
        val w = Wanted("", "", listOf(harbour), FileSize.Largest)
        assertEquals(listOf(big, small, lantern, north, kite), ranked(all, 1080, wanted = w)); assertEquals(listOf(big, small, lantern, north, kite), opened(all, w))
        // A server an extension names, by its name; one of another list with the same name isn't it.
        val north1 = Wanted("", "", listOf(FirstSource(streamServerKey("Northstar"), "Northstar"), harbour))
        assertEquals(north, ranked(all, 1080, wanted = north1).first())
        val twin = s("Lantern", 1080, 2.0, "Lantern", "N:other#x")
        assertEquals(lantern, ranked(listOf(twin, lantern), 1080, wanted = Wanted("", "", listOf(FirstSource("N:l#x", "Lantern")))).first())
        // A 4K one of the source put first plays before the others' within the quality; its cam doesn't, nor what is to play last.
        assertEquals(kite, ranked(all, 1080, wanted = Wanted("", "", listOf(FirstSource(streamServerKey("Kite"), "Kite")))).first())
        val cam = s("Harbour CAM", 1080, 1.0, "Harbour", "A:h|Harbour")
        assertEquals(cam, ranked(listOf(cam, lantern), 1080, wanted = w).last()); assertEquals(small, ranked(listOf(small, lantern), 1080, wanted = Wanted("", "harbour", listOf(harbour))).last())
    }

    /** "Play Comet first" on an add-on whose streams don't say its name came to nothing. */
    @Test fun wordsSayWhatGaveIt() { val a = s("1080p WEB", 1080, 0.0, "Comet"); assertEquals(a, ranked(listOf(lantern, a), 1080, wanted = Wanted("comet", "")).first()) }

    @Test fun addonsOwnSize() {
        val got = parseStreams("""{"streams":[{"name":"A","url":"https://a/1.mkv","behaviorHints":{"videoSize":15247483648}},{"name":"B","url":"https://a/2.mkv","behaviorHints":{"videoSize":"700000000"}},{"name":"C","url":"https://a/3.mkv","behaviorHints":{"videoSize":-1}},{"name":"D","infoHash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","behaviorHints":{"videoSize":5}}]}""", "X")
        assertEquals(listOf(15247483648, 700000000, 0), got.links.map { it.bytes }); assertEquals(5, got.torrents[0].bytes)
    }

    private val waits = java.util.concurrent.ConcurrentHashMap<String, Long>(); private val none = java.util.Collections.synchronizedSet(HashSet<String>()); private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    private val fetched = java.util.Collections.synchronizedList(ArrayList<String>())
    private fun store(mobile: Boolean = false): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        return Store(object : Platform by real {
            override val metered get() = mobile
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String { fetched += url; return when {
                url == "https://slow.b/manifest.json" -> """{"id":"org.slow","name":"Slow","version":"1","types":["movie"],"resources":["stream"],"idPrefixes":["tt"]}"""
                "slow.b/stream/" in url -> { delay(20_000); "" }
                url == "https://n.b/manifest.json" -> """{"name":"One","version":"2","scrapers":[{"id":"b","name":"Lantern","filename":"b.js"},{"id":"c","name":"Kisskh","filename":"c.js"}]}"""
                url == "https://s.b/manifest.json" -> """{"id":"org.harbour","name":"Harbour","version":"1","types":["movie"],"resources":["stream"],"idPrefixes":["tt"]}"""
                url.endsWith("/manifest.json") -> """{"name":"Cinemeta","version":"3.0","types":["movie"],"resources":["catalog","meta"],"catalogs":[{"type":"movie","id":"top","name":"Popular"}]}"""
                "/meta/movie/tt1" in url -> """{"meta":{"name":"A film","moviedb_id":27205}}"""
                "/stream/" in url -> { delay(waits["s"] ?: 0); if ("s" in none) """{"streams":[]}""" else """{"streams":[{"name":"WEB","url":"https://h/s.mp4"}]}""" }
                else -> "" } }
            override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long): String { asked += id; delay(waits[id] ?: 0)
                return if (id in none) """{"streams":[]}""" else """{"streams":[{"url":"https://h/$id.m3u8","quality":"1080p"}]}""" }
        }, scope).also { s -> runBlocking { s.start().join(); s.addAddon("v3-cinemeta.strem.io").join(); s.addNuvio("n.b").join(); s.addAddon("s.b").join() } }
    }
    private fun put(s: Store, vararg names: String) = runBlocking { val all = s.firstOffers(); s.setPrefs { p -> p.copy(orders = p.orders.copy(first = names.map { n -> all.first { it.source.name == n }.source })) } }
    private suspend fun timed(s: Store): Pair<List<String>, Long> { val t = Title("A film", "movie|tt1", s.homeSources.first { it.addon != null }.id, type = "Movie"); val at = System.currentTimeMillis()
        val w = wantedOf(s.prefs, s.platform); return ranked(s.streams(t, "movie|tt1").links, 1080, wanted = w).map { it.url.substringAfterLast('/').substringBefore('.') } to System.currentTimeMillis() - at }

    /** A slow one put first is waited for and plays; the moment it answers, not after the whole wait. */
    @Test fun waitedFor() = runBlocking<Unit> {
        val s = store(); waits["s"] = 4000; put(s, "Harbour")
        val (got, ms) = timed(s); assertEquals("s", got.first()); assertTrue(ms in 3500..6500, "$ms"); s.stopScrapers()
        // Quick, it plays at once: the others aren't waited for.
        waits["s"] = 0; waits["b"] = 9000; waits["c"] = 9000
        val (now, soon) = timed(s); assertEquals(listOf("s"), now); assertTrue(soon < 2000, "$soon"); s.stopScrapers()
    }
    /** Without it, the quick scraper plays, as ever; and where it has nothing, it is known at once. */
    @Test fun nothingPutFirst() = runBlocking<Unit> {
        val s = store(); waits["s"] = 5000; val (got, ms) = timed(s); assertEquals("b", got.first { it == "b" }); assertFalse("s" in got); assertTrue(ms < 4500, "$ms"); s.stopScrapers()
        waits["s"] = 0; none += "s"; put(s, "Harbour"); val (rest, soon) = timed(s); assertTrue("b" in rest); assertTrue(soon < 4500, "$soon"); s.stopScrapers()
    }
    /** An add-on that answers at once isn't held for scrapers with nothing yet (Discord: Stremio loads slowly), unless the person put them first. */
    @Test fun addonNotHeldForScrapers() = runBlocking<Unit> {
        val s = store(); waits["b"] = 20_000; waits["c"] = 20_000
        val (got, ms) = timed(s); assertEquals("s", got.first()); assertTrue(ms < 4500, "$ms"); s.stopScrapers()
        s.setPrefs { it.copy(watchOrder = listOf(NUVIO_ID, STREMIO_ID)) }
        val (_, long) = timed(s); assertTrue(long in 7500..10_500, "$long"); s.stopScrapers()
    }
    /** Asked as its page is looked at, with scrapers on too, each add-on by itself: Play has it at once and never waits for the slowest. */
    @Test fun addonsAskedAhead() = runBlocking<Unit> {
        val s = store(); val t = Title("A film", "movie|tt1", s.homeSources.first { it.addon != null }.id, type = "Movie")
        fun asks() = fetched.count { "/stream/" in it }
        waits["s"] = 3000; waits["b"] = 20_000; waits["c"] = 20_000
        s.prepare(t, "movie|tt1", onPage = true); s.prepare(t, "movie|tt1"); delay(300); assertEquals(1, asks())
        delay(3000); val (got, ms) = timed(s); assertEquals("s", got.first()); assertTrue(ms < 4000, "$ms"); assertEquals(1, asks()); s.stopScrapers()
        // Once: tried again is asked again. Another title's lets go of it.
        waits["s"] = 0; timed(s); assertEquals(2, asks()); s.stopScrapers()
        // With add-ons alone, one that answered long before Play plays at once though another hangs.
        s.saved.nuvio.toList().forEach { l -> s.removeNuvio(l) }; s.addAddon("slow.b").join(); val n = asks()
        s.prepare(t, "movie|tt1"); delay(3000); val (_, now) = timed(s); assertTrue(now < 1500, "$now"); assertEquals(n + 2, asks()); s.stopScrapers()
        // Nothing the first time: asked once more.
        none += "s"; s.prepare(t, "movie|tt1"); delay(200); none -= "s"; val (again, _) = timed(s); assertEquals(listOf("s"), again); s.stopScrapers()
    }
    /** The best scrapers are asked as a title's page is looked at too: what they found plays at once, none is asked twice, and they are let go with the page. */
    @Test fun scrapersAskedAhead() = runBlocking<Unit> {
        val s = store(); val t = Title("A film", "movie|tt1", s.homeSources.first { it.addon != null }.id, type = "Movie"); none += "s"; waits["b"] = 2000; waits["c"] = 20_000
        assertEquals(10, s.scrapersEarly)
        s.prepare(t, "movie|tt1", onPage = true); s.prepare(t, "movie|tt1"); delay(5500); assertEquals(setOf("b", "c"), asked.toSet()); assertEquals(2, asked.size)
        val (got, ms) = timed(s); assertEquals(listOf("b"), got); assertTrue(ms < 1500, "$ms"); assertEquals(2, asked.size); assertNotNull(s.lateAsking); s.stopScrapers()
        // The page left without Play: asked anew by the next.
        asked.clear(); s.prepare(t, "movie|tt1", onPage = true); delay(300); s.leftPage("movie|tt1"); delay(3500); timed(s); assertEquals(4, asked.size); s.stopScrapers()
        // Left by pressing Play: Play has them.
        asked.clear(); s.prepare(t, "movie|tt1", onPage = true); delay(300); s.leftPage("movie|tt1"); timed(s); assertEquals(2, asked.size); s.stopScrapers()
        // Asked for early turned off: none.
        asked.clear(); s.setPrefs { it.copy(early = false) }; s.prepare(t, "movie|tt1", onPage = true); delay(300); assertTrue(asked.isEmpty())
    }
    /** A link kept from a Stremio add-on that has aged: that add-on's fresh one is waited for, though scrapers answered long before it; and only that once. */
    @Test fun agedLinksAddonFirst() = runBlocking<Unit> {
        val s = store(); waits["s"] = 5_000; val t = Title("A film", "movie|tt1", s.homeSources.first { it.addon != null }.id, type = "Movie")
        val from = s.saved.addons.first { a -> a.name == "Harbour" }; val aged = Stream("WEB", "https://h/old.mp4", 0, "VIDEO", emptyMap(), false, by = addonKey(from))
        assertTrue(withContext(scope.coroutineContext) { s.streamsBeside(t, "movie|tt1", aged) {} }.links.any { it.url == "https://h/s.mp4" })
        assertTrue(withContext(scope.coroutineContext) { s.streams(t, "movie|tt1") }.links.none { it.url == "https://h/s.mp4" }, "the quick ones play as ever")
    }
    /** One wait for all of them, not one each; what answered by then plays, by the order. */
    @Test fun oneWait() = runBlocking<Unit> {
        val s = store(); waits["s"] = 20_000; waits["b"] = 300; waits["c"] = 20_000; put(s, "Harbour", "Kisskh", "Lantern")
        val (got, ms) = timed(s); assertEquals("b", got.first()); assertTrue(ms in 7500..10_500, "$ms"); s.stopScrapers()
    }
    /** A title the person picked a stream for keeps it, and isn't made to wait; one that began by itself follows the order. */
    @Test fun thePickStays() = runBlocking<Unit> {
        val s = store(); val t = Title("A film", "movie|tt1", "x"); val st = Stream("Lantern  1080p", "u", 1080, "M3U8", emptyMap(), false)
        s.pickedFor(t, st, chosen = false); assertNotNull(s.keptPick(t)); put(s, "Harbour"); assertNull(s.keptPick(t)); assertNull(s.wantedPick(t))
        s.pickedFor(t, st, chosen = true); assertEquals("Lantern  1080p", s.keptPick(t)?.name)
        s.setPrefs { it.copy(orders = Orders()) }; assertNotNull(s.keptPick(t))
    }
    /** The server most of a source's titles played from goes first for one that hasn't played; not another source's, nor over the person's own order. */
    @Test fun usualServerFirst() = runBlocking<Unit> {
        val s = store()
        fun st(n: String) = Stream(n, "https://$n.cx/v", 1080, "M3U8", emptyMap(), false)
        val l = listOf(st("Orion"), st("MovieBox"))
        fun usual(source: String = "x"): Int = s.usualFor(Title("New", "new", source), l, RaceFor(0))
        s.pickedFor(Title("A", "a", "x"), st("MovieBox"), chosen = false); assertEquals(-1, usual())
        s.pickedFor(Title("B", "b", "x"), st("MovieBox"), chosen = false); assertEquals(1, usual()); assertEquals(-1, usual("y"))
        put(s, "Harbour"); assertEquals(-1, usual()); s.setPrefs { it.copy(orders = Orders()) }; assertEquals(1, usual())
    }
    @Test fun heldAndOffered() = runBlocking<Unit> {
        val s = store(); val web = Stream("WEB", "u", 0, "VIDEO", emptyMap(), false, from = "Harbour", by = "A:org.harbour|Harbour")
        assertEquals(listOf(FirstKind.Addon, FirstKind.Scraper, FirstKind.Scraper), s.firstOffers().map { it.kind })
        whose(s, web)[0].second(); assertEquals(listOf(harbour.copy(id = "A:org.harbour|Harbour")), s.prefs.orders.first); assertTrue(s.playsFirst(web)); assertEquals("", s.prefs.playFirst)
        whose(s, web)[1].second(); assertTrue(s.prefs.orders.first.isEmpty()); assertEquals("Harbour", s.prefs.playLast)
        whose(s, web)[0].second(); assertEquals("", s.prefs.playLast); assertEquals(1, s.prefs.orders.first.size)
        // Put first by its words, before there was a list: taken out of them too.
        s.setPrefs { it.copy(playFirst = "RD+, Harbour") }; whose(s, web)[0].second(); assertEquals("RD+", s.prefs.playFirst); assertTrue(s.prefs.orders.first.isEmpty())
        // A server that played here is offered; no address of an add-on is kept in what is synced.
        s.streamPlayed(Stream("Vid", "u", 0, "VIDEO", emptyMap(), false, from = "Vidcloud"), "Movie"); delay(200)
        assertEquals(FirstKind.Server, s.firstOffers().first { it.source.name == "Vidcloud" }.kind); assertTrue(s.firstOffers().none { it.kind == FirstKind.Addon && "http" in it.source.id })
    }
    @Test fun notOnMobileData() {
        val s = store(mobile = true); s.setPrefs { it.copy(orders = it.orders.copy(fileSize = FileSize.Largest)) }; assertNull(wantedOf(s.prefs, s.platform))
        s.setPrefs { it.copy(orders = it.orders.copy(first = listOf(harbour))) }; assertEquals(FileSize.Auto, wantedOf(s.prefs, s.platform)!!.size)
    }
}
