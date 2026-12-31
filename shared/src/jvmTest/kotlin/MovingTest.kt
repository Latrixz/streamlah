package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** A title moved to another source with all that was done with it, and back (Moving.kt). */
class MovingTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private fun ep(n: Int?, name: String? = null, season: Int? = null, at: String = "new") = Episode(name ?: n?.let { "Chapter $it" }, season, n, "$at/${season ?: 0}/${n ?: name}", null, null, null)
    private fun page(t: Title, episodes: List<Episode>, film: String? = null) = Details(t, null, null, emptyList(), null, film, episodes, emptyList())
    private val old = Title("Blue Harbour", "old/blue", "Old/Nest", "p", type = "Manga"); private val new = Title("Blue Harbour", "new/blue", "New/Ink", "q", type = "Manga")

    /** Sources: each answers for its own titles, how far each goes, and which are silent. */
    private class Fake(real: Platform, val files: HashMap<String, String> = HashMap()) : Platform by real {
        /** By source: what it has of a name, and up to which episode. */
        val has = HashMap<String, List<Triple<String, Int?, Int>>>(); val dead = HashSet<String>()
        override suspend fun read(name: String): String? = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun download(url: String, name: String) = "p"
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer = Answer(200, "{}".encodeToByteArray())
        override suspend fun engine(request: String): String {
            val o = Json.parseToJsonElement(request).jsonObject; val p = o["params"]!!.jsonObject
            fun str(k: String) = (p[k] as? JsonPrimitive)?.contentOrNull
            fun ok(r: JsonElement) = buildJsonObject { put("id", 1); put("result", r) }.toString()
            val who = str("provider") ?: ""
            if (who in dead) return """{"id":1,"error":{"message":"HTTP 500"}}"""
            return when (o["method"]!!.jsonPrimitive.content) {
                "loadPlugin" -> ok(buildJsonObject { putJsonArray("providers") { addJsonObject { put("name", str("url")); put("hasMainPage", true); putJsonArray("sections") {} } } })
                "search" -> ok(buildJsonObject { putJsonArray("items") { has[who].orEmpty().forEachIndexed { i, (n, year, _) -> addJsonObject { put("name", n); put("url", "$who/$i"); put("type", "TvSeries"); year?.let { put("year", it) } } } } })
                "load" -> { val (n, year, upTo) = has[who]!![str("url")!!.substringAfterLast('/').toInt()]
                    ok(buildJsonObject { put("name", n); put("url", str("url")); put("type", "TvSeries"); year?.let { put("year", it) }
                        putJsonArray("episodes") { for (i in 1..upTo) addJsonObject { put("name", "Part $i"); put("season", 1); put("episode", i); put("data", "$who-$i") } } }) }
                else -> ok(JsonObject(emptyMap()))
            }
        }
    }
    private fun fake() = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
    private suspend fun store(f: Fake, vararg sources: String): Store {
        val s = Store(f, scope); s.start().join()
        for (n in sources) s.toggleInstall(PluginInfo(n, n, n, tvTypes = listOf("TvSeries")), Repo("r", "R")).join()
        withTimeout(10_000) { while (s.sources.count { it.plugin != TMDB } < sources.size) delay(20) }
        return s
    }
    private fun of(s: Store, n: String) = s.sources.first { it.name == n }

    @Test fun halves() {
        assertEquals("44.5", halfNumber("Vol.6 Ch.44.5")); assertEquals("44.5", halfNumber("Chapter 044.50 - The gate")); assertEquals("12.5", halfNumber("第12.5話"))
        assertNull(halfNumber("Chapter 44")); assertNull(halfNumber("Extra")); assertNull(halfNumber(null))
    }

    /** By number, never by place in the list: volumes counted on one side only don't matter, and 44.5 is found by its name. */
    @Test fun matched() {
        val to = page(new, listOf(ep(148), ep(147), ep(null, "Ch.44.5"), ep(44), ep(1), ep(null, "Side story")))
        val m = SameEpisodes(to, true, listOf("3:44", "4:45"))
        assertTrue(m.flat); assertEquals(44, m.of(3, 44, "Vol.3 Ch.44")!!.number); assertEquals("Ch.44.5", m.of(3, null, "Vol.3 Chapter 44.5")!!.name)
        assertEquals("Side story", m.of(null, null, "side story ")!!.name); assertNull(m.of(1, 45, "Chapter 45")); assertEquals(44, m.before(1, 100)!!.number); assertEquals(148, m.last!!.number)
        // Counted anew in each volume, or each season of a show: both numbers count.
        val anew = SameEpisodes(page(new, listOf(ep(1, season = 1), ep(2, season = 1), ep(1, season = 2))), true, listOf("1:1"))
        assertFalse(anew.flat); assertEquals(2, anew.of(2, 1, null)!!.season); assertNull(anew.of(3, 1, null))
        val show = SameEpisodes(page(new.copy(type = "TvSeries"), listOf(ep(5, season = 1), ep(1, season = 2), ep(3, season = 0))), false, listOf("1:5"))
        assertFalse(show.flat); assertNull(show.of(2, 5, null)); assertEquals(5, show.before(2, 1)!!.number); assertEquals(2, show.last!!.season)
    }

    private suspend fun reading(): Store {
        val s = store(fake())
        val marks = (1..147).associate { "1:$it" to 1f } + mapOf("1:148" to .4f, "u-half" to 1f)
        val b = Bookmark(old, "old/0/20", "Chapter 20", null, 20, page = 6, note = "here", at = 5); val lost = b.copy(data = "old/0/x", name = "Omake", number = null)
        val pre = s.saved.profile + "|" + old.key; val other = Title("Other", "old/o", old.source, type = "Manga")
        s.changeForTests { x -> x.copy(library = listOf(other, old), collections = listOf(OwnList("c1", "Sea", listOf(other, old), order = listOf(md5(old.key), md5(other.key)))),
            history = listOf(Progress(other, "o", "Chapter 1", 1, 2, 9_000), Progress(old, "old/0/148", "Chapter 148", 40, 100, 8_000, number = 148, within = .5f)), marks = mapOf(old.key to marks),
            glossary = mapOf("$pre|" + termPlace("Wen") to Term("Wen", said = "Wen Li"), "$pre|$SWAPS" to Term("", swap = true)), taste = mapOf(pre to Taste(old, 3, true)), bookmarks = listOf(b, lost).associateBy { pre + "|" + bookmarkPlace(it) }) }
        return s
    }
    private val oldPage get() = page(old, (1..148).map { ep(it, at = "old") } + Episode("Chapter 44.5", null, null, "old/half", null, null, null))

    @Test fun allGoesAlongAndBack() = runBlocking<Unit> {
        val s = reading(); val was = s.saved
        // The half chapter's mark is under its address: known only from the old page.
        val half = oldPage.episodes.last().id; s.changeForTests { x -> x.copy(marks = x.marks.mapValues { (_, m) -> m - "u-half" + (half to 1f) }) }
        val before = s.saved; val to = page(new, (1..152).filter { it != 90 }.map { ep(it) } + ep(null, "Ch.44.5"))
        val p = s.planMove(old, new, to, oldPage)
        assertEquals(147, p.done); assertEquals(listOf("90"), p.lost); assertEquals(148, p.there!!.number); assertTrue(p.inside && p.reaches); assertEquals(1, p.bookmarks.size); assertEquals(1, p.left)
        val m = s.move(listOf(p))!!; val now = s.saved
        assertEquals(listOf("old/o", "new/blue"), now.library.map { it.url }); assertEquals(listOf("old/o", "new/blue"), now.collections[0].items.map { it.url }); assertEquals(md5(new.key), now.collections[0].order[0])
        val q = s.progress(new)!!; assertEquals("new/0/148", q.data); assertEquals(8_000, q.at); assertEquals(40, q.positionMs); assertEquals(.5f, q.within); assertEquals(1, now.history.indexOf(q)); assertNull(s.progress(old))
        assertEquals(1f, s.marks(new)["1:90"], "read already, should it come"); assertEquals(1f, s.marks(new)[to.episodes.last().id]); assertEquals(.4f, s.marks(new)["1:148"]); assertTrue(s.marks(old).isEmpty())
        assertTrue(s.taste(new)!!.like); assertNull(s.taste(old)); assertEquals(new.key, s.taste(new)!!.title.key)
        assertEquals(listOf(20), s.bookmarks(new).map { it.second.number }); assertEquals("new/0/20", s.bookmarks(new)[0].second.data); assertEquals("here", s.bookmarks(new)[0].second.note)
        assertEquals(listOf("Omake"), s.bookmarks(old).map { it.second.name })
        assertEquals("Wen Li", s.terms(new).single().second.said); assertTrue(s.swapsTerms(new)); assertTrue(s.terms(old).isEmpty())
        assertSame(m, s.moved); assertNotNull(s.shelved(new)); assertEquals(was.library.size, now.library.size)
        s.undoMove(m); assertEquals(before, s.saved); assertNull(s.moved); assertNull(s.shelved(new))
    }

    /** Kept there too, both have it, beside each other; what the new one had already isn't lost to the older. */
    @Test fun keptTooAndMerged() = runBlocking<Unit> {
        val s = reading(); val to = page(new, (1..150).map { ep(it) })
        s.changeForTests { x -> x.copy(library = listOf(new) + x.library, marks = x.marks + (new.key to mapOf("1:150" to 1f, "1:148" to .9f))) }
        val before = s.saved
        val m = s.move(listOf(s.planMove(old, new, to, null)), keep = true)!!
        assertEquals(3, s.saved.library.size); assertNotNull(s.progress(old)); assertNotNull(s.progress(new)); assertEquals(1f, s.marks(new)["1:150"]); assertEquals(.9f, s.marks(new)["1:148"]); assertEquals(148, s.marks(old).size - 0 - 1)
        assertEquals(1, s.saved.library.count { it.key == new.key })
        s.undoMove(m); assertEquals(before, s.saved)
    }

    /** It stops before where one is: the last it has, finished; those after it are marked already for when they come. */
    @Test fun stopsBefore() = runBlocking<Unit> {
        val s = reading(); val p = s.planMove(old, new, page(new, (1..120).map { ep(it) }), null)
        assertFalse(p.reaches); assertEquals(120, p.last!!.number); assertEquals(27, p.lost.size); assertEquals(1, p.unknown)
        s.move(listOf(p)); assertEquals(1f, s.marks(new)["1:147"]); assertEquals(120, s.progress(new)!!.number); assertTrue(s.progress(new)!!.caughtUp)
        // Read on since it was worked out: it goes with what is so now.
        val t = reading(); val q = t.planMove(old, new, page(new, (1..152).map { ep(it) }), null)
        t.changeForTests { x -> x.copy(history = x.history.map { if (it.title.key == old.key) it.copy(number = 149) else it }) }
        assertNull(t.move(listOf(q)), "moved with a place that is no longer so, though its page can't be read again"); assertNotNull(t.progress(old))
    }

    @Test fun films() = runBlocking<Unit> {
        val s = store(fake()); val a = Title("Moon", "a/m", "A/A", type = "Movie", year = 2009); val b = a.copy(url = "b/m", source = "B/B")
        val e = Episode(a.name, null, null, "a-film", null, null, null)
        s.changeForTests { it.copy(history = listOf(Progress(a, "a-film", a.name, 600_000, 6_000_000, 7)), marks = mapOf(a.key to mapOf(e.id to .1f)), done = mapOf(it.profile + "|" + a.key to Done(a, 4))) }
        val p = s.planMove(a, b, page(b, emptyList(), "b-film"), null); assertTrue(p.film && p.reaches && p.inside)
        s.move(listOf(p)); assertEquals("b-film", s.progress(b)!!.data); assertEquals(600_000, s.progress(b)!!.positionMs); assertEquals(b.key, s.done(b)!!.title.key); assertNull(s.done(a))
        assertEquals(setOf(Episode(a.name, null, null, "b-film", null, null, null).id), s.marks(b).keys)
    }

    /** One title: the sources asked, one silent, one with another of the name, those with one's place first. */
    @Test fun found() = runBlocking<Unit> {
        val f = fake().apply { has["Far"] = listOf(Triple("Harbour Lights", 2020, 12)); has["Near"] = listOf(Triple("Harbour Lights", 2020, 3)); has["Else"] = listOf(Triple("Harbour Lights", 1984, 40)); has["None"] = listOf(Triple("Gravel", 2020, 9)); has["Old"] = listOf(Triple("Harbour Lights", 2020, 8)); has["Dead"] = emptyList() }
        val s = store(f, "Old", "Dead", "None", "Else", "Near", "Far"); f.dead += "Dead"
        val t = Title("Harbour Lights", "Old/0", of(s, "Old").id, type = "TvSeries", year = 2020)
        s.changeForTests { it.copy(library = listOf(t), history = listOf(Progress(t, "Old-6", "Part 6", 40_000, 100_000, 7, season = 1, number = 6)), marks = mapOf(t.key to (1..5).associate { n -> "1:$n" to 1f })) }
        assertTrue(s.canMove(t)); assertEquals(5, s.movesTo(t).size)
        val m = MoveFinder(s, t); m.look(); withTimeout(20_000) { while (m.busy) delay(20) }
        assertEquals(5, m.asked); assertEquals(listOf("Far" to MoveFit.Has, "Near" to MoveFit.Short, "Else" to MoveFit.Other), m.ranked.map { it.source.name to it.fit })
        assertTrue(m.ranked[0].sure); assertEquals(1, s.saved.history.size, "looking opened something")
        s.move(listOf(m.ranked[0].plan)); assertEquals("Far-6", s.saved.history.single().data); assertEquals(listOf(of(s, "Far").id), s.saved.library.map { it.source })
    }

    /** All of a source's: the first in the person's order that has it, or the one that goes furthest; those ticked go, and all come back. */
    @Test fun many() = runBlocking<Unit> {
        val names = List(5) { "Harbour $it" }
        val f = fake().apply { has["Old"] = names.map { Triple(it, 2020, 8) }; has["First"] = names.take(3).mapIndexed { i, n -> Triple(n, 2020, if (i == 2) 2 else 9) }; has["Second"] = names.take(4).map { Triple(it, 2020, 12) } }
        val s = store(f, "Old", "First", "Second"); val all = names.mapIndexed { i, n -> Title(n, "Old/$i", of(s, "Old").id, type = "TvSeries", year = 2020) }
        s.changeForTests { it.copy(library = all, history = all.mapIndexed { i, t -> Progress(t, "Old-4", "Part 4", 40_000, 100_000, 100L - i, season = 1, number = 4) }) }
        val before = s.saved; assertEquals(5, s.titlesFrom(setOf(of(s, "Old").id)).size)
        val m = MoveMany(s, "Old", all); m.order.clear(); m.order += listOf(of(s, "First").id, of(s, "Second").id)
        suspend fun find() { m.find {}; withTimeout(30_000) { while (m.stage != MoveMany.Stage.Over) delay(20) } }
        fun at() = m.lines.map { it.to?.source?.name }
        find(); assertEquals(listOf("First", "First", "Second", "Second", null), at()); assertEquals(4, m.chosen.size); assertEquals(1, m.missing.size)
        m.most = true; find(); assertEquals(listOf("Second", "Second", "Second", "Second", null), at())
        m.lines[1].on = false; m.go(); withTimeout(10_000) { while (m.busy) delay(20) }
        assertEquals(MoveMany.Stage.Done, m.stage); assertEquals(3, m.moved!!.size); assertEquals(listOf(names[1], names[4]), m.lines.map { it.title.name })
        assertEquals(names, s.saved.library.map { it.name }, "the Library's order changed"); assertEquals(names, s.saved.history.map { it.title.name }); assertEquals(3, s.saved.library.count { it.source == of(s, "Second").id })
        m.undo(); assertEquals(before, s.saved)
    }

    /** Not offered for what no other source can have. */
    @Test fun whatStays() = runBlocking<Unit> {
        val s = store(fake(), "Old")
        for (t in listOf(Title("a", "u", LIVE, type = "Live"), Title("a", "u", DIRECT), Title("a", "movie/1", TMDB, type = "Movie"))) assertFalse(s.canMove(t), t.source)
        assertTrue(s.canMove(Title("a", "u", "gone/gone", type = "TvSeries")), "its source taken away already")
    }
}
