package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** The right film of several of one name (RightFilm.kt), told by year, country and length, by the person and by others (WrongReports.kt). */
class RightFilmTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val wanted = TitleFacts(2025, setOf("MY"), 128)

    @Test fun toldApart() {
        assertEquals(Alike.Same, fitOf(wanted, TitleFacts(2025, setOf("MY"), 128), true))
        assertEquals(Alike.Same, fitOf(wanted, TitleFacts(2025), true))
        assertEquals(Alike.Unsure, fitOf(wanted, TitleFacts(), true))
        assertEquals(Alike.Other, fitOf(wanted, TitleFacts(1995, setOf("JP"), 90), true))
        // A year isn't enough where its country is another; Hong Kong's is China's, as sources write it.
        assertNotEquals(Alike.Same, fitOf(wanted, TitleFacts(2025, setOf("JP")), true))
        assertEquals(Alike.Same, fitOf(TitleFacts(2024, setOf("HK")), TitleFacts(2024, setOf("CN")), true))
        // Its number says it, whatever else.
        assertEquals(Alike.Same, fitOf(wanted.copy(imdb = "tt1"), TitleFacts(1995, imdb = "tt1"), true)); assertEquals(Alike.Other, fitOf(wanted.copy(imdb = "tt1"), TitleFacts(2025, imdb = "tt2"), true))
        // A show's page may give its latest season's year; only an earlier one is another's.
        assertNotEquals(Alike.Other, fitOf(TitleFacts(2019), TitleFacts(2024), false)); assertEquals(Alike.Other, fitOf(TitleFacts(2019), TitleFacts(2010), false))
        assertNotEquals(Alike.Other, fitOf(TitleFacts(2019), TitleFacts(2024), false, part = true))
    }

    /** Five sources: one tells nothing, one has a Japanese film of 1995, one the film, one found only once looked for, one that is dead. */
    private class Fake(real: Platform, val files: HashMap<String, String> = HashMap()) : Platform by real {
        val sent = ArrayList<Pair<String, String?>>(); var codes = emptyList<String>(); var off = false
        override suspend fun read(name: String): String? = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun download(url: String, name: String) = "p"
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            if (off) error("no internet")
            synchronized(sent) { sent += url to body }
            return Answer(200, (if ("shelf=" in url) buildJsonObject { putJsonArray("codes") { codes.forEach(::add) } }.toString() else """{"ok":true}""").encodeToByteArray())
        }
        override suspend fun engine(request: String): String {
            val o = Json.parseToJsonElement(request).jsonObject; val p = o["params"]!!.jsonObject
            fun str(k: String) = (p[k] as? JsonPrimitive)?.contentOrNull
            fun ok(r: JsonElement) = buildJsonObject { put("id", 1); put("result", r) }.toString()
            val who = str("provider")
            return when (o["method"]!!.jsonPrimitive.content) {
                "loadPlugin" -> ok(buildJsonObject { putJsonArray("providers") { addJsonObject { put("name", str("url")); put("hasMainPage", true); putJsonArray("sections") {} } } })
                "search" -> ok(buildJsonObject { putJsonArray("items") { if (who == "Late") addJsonObject { put("name", "Mother Bhumi"); put("url", "Late/m"); put("type", "Movie"); put("year", 2025) } } })
                "load" -> if (who == "Dead") """{"id":1,"error":{"message":"HTTP 500"}}""" else ok(buildJsonObject { put("name", "Mother Bhumi"); put("url", str("url")); put("type", "Movie"); put("dataUrl", "$who-film")
                    when (who) { "Japan" -> put("year", 1995); "Plain" -> {}; else -> put("year", 2025) } })
                else -> ok(JsonObject(emptyMap()))
            }
        }
    }
    private val film = Title("Mother Bhumi", "movie/1234567", TMDB, type = "Movie", year = 2025)
    private suspend fun places(f: Fake): Pair<Store, TitlePlaces> {
        val s = Store(f, scope); s.start().join()
        for (n in listOf("Plain", "Japan", "Dead", "Right", "Late")) s.toggleInstall(PluginInfo(n, n, n, tvTypes = listOf("Movie")), Repo("r", "R")).join()
        withTimeout(10_000) { while (s.sources.count { it.plugin != TMDB } < 5) delay(20) }
        val at = listOf("Plain", "Japan", "Dead", "Right").map { n -> s.sources.first { it.name == n }.let { x -> TitleAt(x, Title("Mother Bhumi", "$n/m", x.id, type = "Movie")) } }
        return s to TitlePlaces(film, at, listOf("Mother Bhumi"), at.map { it.source!!.id }.toSet(), s)
    }
    private fun fake(files: HashMap<String, String> = HashMap()) = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), files)
    private fun TitlePlaces.names() = ranked.map { it.source!!.name }
    private fun of(p: TitlePlaces, n: String) = p.all.first { it.source!!.name == n }.title

    @Test fun lookedForAndRead() = runBlocking<Unit> {
        val (s, p) = places(fake())
        p.look(); p.check()
        withTimeout(20_000) { while (p.busy || p.facts.size < 5) delay(20) }
        assertEquals(5, p.count, "the one that wasn't asked in Search isn't there")
        assertEquals(setOf("Right", "Late"), p.names().take(2).toSet()); assertEquals("Japan", p.names().last())
        assertEquals(Alike.Unsure, p.standing(of(p, "Plain")).fit); assertEquals(Alike.Unsure, p.standing(of(p, "Dead")).fit)
        // Reading them opened nothing: no episode noted, nothing in Keep watching.
        assertTrue(s.saved.history.isEmpty())
        // The person's word goes before all else, and is taken back.
        s.setPlaceMark(film, of(p, "Right"), PlaceMark.WRONG); assertEquals("Right", p.names().last()); s.setPlaceMark(film, of(p, "Right"), null)
        s.setPlaceMark(film, of(p, "Japan"), PlaceMark.RIGHT); assertEquals(Alike.Same, p.standing(of(p, "Japan")).fit)
    }

    /** From the one that isn't sure on to the right ones, past what is dead and what is another film, and back; then nothing more. */
    @Test fun nextOne() = runBlocking<Unit> {
        val (s, p) = places(fake()); val nav = Nav()
        val page = Screen.DetailsOf(of(p, "Plain")).also { it.places = p }; nav.push(page)
        val d = s.details(page.title); p.tell(page.title, d); p.begin(page.title)
        nav.push(placePlay(s, p, p.trail[0], d, null, 0)!!.also { it.fresh = true })
        fun now() = nav.stack.last() as Screen.Play
        suspend fun turn(back: Boolean = false): String { nextSource(s, nav, now(), 40_000, back); withTimeout(40_000) { while (p.turning) delay(20) }; return s.source(now().title.source)!!.name }
        s.opened(now().title, now().episodes[0]); assertNotNull(s.progress(now().title))
        val plain = now().title
        assertEquals("Right", turn()); assertEquals(2, nav.stack.size, "a page over the page")
        assertEquals("Right", s.source((nav.stack[0] as Screen.DetailsOf).title.source)!!.name, "the page beneath is the one left")
        assertNull(s.progress(plain), "one opened by mistake is in Keep watching")
        assertEquals(0L, now().startMs, "gone on from a film that may be another")
        // Late wasn't known: it is looked for only now. Both are the very film: on from where it was.
        assertEquals("Late", turn()); assertEquals(40_000L, now().startMs)
        assertEquals("Right", turn(back = true)); assertEquals("Late", turn())
        assertNull(nav.sheet); assertEquals("Late", turn()); assertEquals(tr("That was the last source"), nav.sheet?.title)
    }

    @Test fun othersReports() = runBlocking<Unit> {
        val f = fake(); val (s, p) = places(f); val right = of(p, "Right")
        // Three others: last for this film, not for another, and still there.
        f.codes = listOf(WrongReports.codeOf(film, right)); s.reports.look(film)
        assertTrue(s.reports.wrong(film, right)); assertEquals(Why.Others, p.standing(right).why); assertEquals("Right", p.names().last()); assertEquals(4, p.names().size)
        assertFalse(s.reports.wrong(film.copy(url = "movie/1"), right))
        // The person knows better.
        s.setPlaceMark(film, right, PlaceMark.RIGHT); assertEquals(Alike.Same, p.standing(right).fit)
        s.setPrefs { it.copy(orders = it.orders.copy(reports = ReportChoice(use = false))) }; assertFalse(s.reports.wrong(film, right))
        // Which film isn't told: a shelf of many.
        val asked = f.sent.map { it.first }.filter { "/v1/wrong" in it }; assertEquals(1, asked.size); assertTrue(asked[0].endsWith("?shelf=" + WrongReports.shelfOf(film))); assertEquals(2, WrongReports.shelfOf(film).length)
        // Without internet all is as without them.
        val off = fake().also { it.off = true }; val (s2, p2) = places(off); s2.reports.look(film); assertEquals(Why.NotYet, p2.standing(of(p2, "Right")).why)
    }

    @Test fun mineSentOnlyWhereChosen() = runBlocking<Unit> {
        val f = fake(); val (s, p) = places(f); val x = of(p, "Japan"); val nav = Nav()
        fun told() = synchronized(f.sent) { f.sent.filter { it.first.endsWith("/v1/wrong") }.map { it.second!! } }
        markPlace(s, nav, p, x, PlaceMark.WRONG); delay(200)
        assertTrue(told().isEmpty(), "sent without being asked"); val ask = assertNotNull(nav.sheet); assertEquals(tr("Help others too?"), ask.title)
        ask.actions.first { it.first == tr("Help others") }.second(); withTimeout(5_000) { while (told().isEmpty()) delay(20) }
        val body = told().single(); for (w in listOf("Mother", "1234567", "Japan", "movie")) assertFalse(w in body, "$w is told")
        assertEquals(setOf("shelf", "code", "device", "say"), Json.parseToJsonElement(body).jsonObject.keys)
        // Not asked twice; taken back, that is told too, as the same device.
        nav.sheet = null; markPlace(s, nav, p, of(p, "Dead"), PlaceMark.WRONG); assertNull(nav.sheet); withTimeout(5_000) { while (told().size < 2) delay(20) }
        s.setPlaceMark(film, x, null); withTimeout(5_000) { while (told().size < 3) delay(20) }
        fun of(i: Int, k: String) = Json.parseToJsonElement(told()[i]).jsonObject[k]!!.jsonPrimitive.content
        assertEquals("0", of(2, "say")); assertEquals(of(0, "device"), of(2, "device")); assertEquals(of(0, "code"), of(2, "code"))
        // What it watched long enough isn't a report.
        s.setPlaceMark(film, of(p, "Right"), PlaceMark.SETTLED); delay(150); assertEquals(3, told().size)
        assertTrue(s.reports.takeBack()); assertTrue(f.sent.last().first.endsWith("/v1/wrong/back"))
    }

    /** A title of the person's own, a book, or one Explore has no number for: never told. */
    @Test fun neverTold() = runBlocking<Unit> {
        val (s, p) = places(fake()); val x = of(p, "Right")
        assertTrue(s.reports.takes(film, x)); assertFalse(s.reports.takes(film.copy(source = "r/R", url = "u"), x)); assertFalse(s.reports.takes(film, x.copy(source = "gone")))
        s.keepServer(MediaServer("site-w", ServerKind.Website, "films.example", "https://films.example/", site = SiteMap(works = true)), null)
        assertFalse(s.reports.takes(film, x.copy(source = s.sources.first { it.server == "site-w" }.id)))
    }
}
