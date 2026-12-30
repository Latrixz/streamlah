package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** MangaBaka, for what is read, against answers as its own (api.mangabaka.org) are shaped. */
class MangaBakaTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Net(real: Platform) : Platform by real {
        val files = HashMap<String, String>(); val secrets = HashMap<String, String>(); val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        /** The person's library there: a series' state and chapter. */
        val library = LinkedHashMap<Int, Pair<String, Int>>(); var known = "mb-good"; var refuse = 0; var down = false; var perPage = 100
        override fun now() = 1_800_000_000_000L
        override val version = "1"
        override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun fetch(url: String): String = error("offline")
        override suspend fun secret(name: String) = secrets[name]; override suspend fun keepSecret(name: String, text: String?) { if (text == null) secrets.remove(name) else secrets[name] = text }
        fun series(id: Int, type: String, status: String, total: String, vararg names: String) = """{"id":$id,"state":"active","canonical_url":"https://mangabaka.org/$type/$id","type":"$type","status":"$status","total_chapters":$total,"published":{"start_date":"2018-01-01"},
            "titles":[${names.withIndex().joinToString(",") { (i, n) -> """{"language":"en","title":"$n","is_primary":${i == 0}}""" }}],"cover":{"x350":"https://cdn/$id"}}"""
        val all = mapOf(1238 to series(1238, "oel", "hiatus", "269", "The Beginning After the End", "TBATE"), 186987 to series(186987, "novel", "releasing", "null", "The Beginning After the End"),
            3397 to series(3397, "manhwa", "completed", "201", "Solo Leveling", "Na Honjaman Level Up"), 1 to series(1, "manga", "completed", "162", "MONSTER"), 2 to series(2, "manhwa", "completed", "73", "MONSTER"))
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            asked += (method ?: if (body != null) "POST" else "GET") + " " + url.removePrefix("https://api.mangabaka.org") + " " + body.orEmpty()
            fun say(code: Int, text: String) = Answer(code, text.encodeToByteArray())
            if (down) return say(503, "")
            if ("/series/search" in url) { val novel = "type=novel" in url; return say(200, """{"data":[${all.values.filter { ("\"type\":\"novel\"" in it) == novel }.joinToString(",")}]}""") }
            Regex("/v2/series/(\\d+)").find(url)?.let { return say(200, """{"data":${all[it.groupValues[1].toInt()]}}""") }
            assertNull(headers["Authorization"])
            if (headers["x-api-key"] != known) return say(401, """{"status":401}""")
            if (url.endsWith("/v1/my/profile")) return say(200, """{"data":{"id":"u"}}""")
            if (refuse > 0) { refuse--; return say(429, "") }
            if ("/v2/my/library" in url) {
                val page = url.substringAfter("&page=").toInt(); val l = library.entries.chunked(perPage)
                return say(200, """{"pagination":{"next":${if (page < l.size) "\"more\"" else "null"}},"data":[${l.getOrNull(page - 1).orEmpty().joinToString(",") { (id, e) -> """{"entry":{"series_id":$id,"state":"${e.first}","progress_chapter":${e.second},"rating":85,"updated_at":"2026-12-30T11:47:57.887Z"},"lists":[],"series":${all[id]}}""" }}]}""")
            }
            val id = url.substringAfterLast('/').toInt(); val had = library[id]
            if (body == null && method == null) return if (had == null) say(404, "{}") else say(200, """{"data":{"series_id":$id,"state":"${had.first}","progress_chapter":${had.second}}}""")
            if (method == "DELETE") return if (library.remove(id) == null) say(404, "{}") else say(200, "{}")
            if ((method == "PATCH") == (had == null)) return say(if (had == null) 404 else 400, "{}")
            val o = Json.parseToJsonElement(body!!).jsonObject
            library[id] = o.getValue("state").jsonPrimitive.content to (o["progress_chapter"]?.jsonPrimitive?.int ?: had?.second ?: 0)
            return say(if (had == null) 201 else 200, """{"data":true}""")
        }
    }
    private fun net(login: Boolean = true) = Net(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)).also { if (login) it.secrets["trackers-more-$MAIN"] = """{"MangaBaka":{"token":"mb-good"}}""" }
    private suspend fun trackers(n: Net) = Trackers(n, scope) { MAIN }.also { it.start() }
    private val comic = Title("The Beginning After the End", "/c", "P/S", type = MangaParts.KIND); private val novel = comic.copy(url = "/n", type = NovelParts.KIND)
    private suspend fun Trackers.read(t: Title, n: Int) { owe("m|${t.key}|$n", readAs(t, n), true, 1f); send() }

    /** Kept only once it answers to the token, and apart from the others', which an older version reads as a whole. */
    @Test fun token() = runBlocking<Unit> {
        val n = net(false); n.secrets["trackers-$MAIN"] = """{"Trakt":{"token":"T"},"Tomorrow's":{"token":"x"}}"""; val t = trackers(n)
        assertEquals(setOf(Tracker.Trakt), t.logins.keys)
        assertNotNull(t.byToken(Tracker.MangaBaka, "mb-bad")); assertFalse(Tracker.MangaBaka in t.logins)
        val told = ArrayList<String>(); t.onSecret = { told += it }
        assertNull(t.byToken(Tracker.MangaBaka, "mb-good")); assertEquals(listOf("trackers-more-$MAIN"), told)
        assertFalse("MangaBaka" in n.secrets.getValue("trackers-$MAIN"))
        assertTrue(secretNames(listOf(Profile(MAIN, "Me")), emptyList()).containsAll(trackerSecrets(MAIN)))
        assertEquals(setOf(Tracker.Trakt, Tracker.MangaBaka), trackers(n).logins.keys)
        t.signOut(Tracker.MangaBaka).join(); assertNull(n.secrets["trackers-more-$MAIN"]); assertEquals(setOf(Tracker.Trakt), t.logins.keys)
    }
    /** The comic and the novel of one name each go to their own; what is further along there stays; the last chapter completes only what is finished. */
    @Test fun chapters() = runBlocking<Unit> {
        val n = net(); val t = trackers(n)
        t.read(comic, 40); assertEquals(mapOf(1238 to ("reading" to 40)), n.library.toMap())
        t.read(novel, 7); assertEquals("reading" to 7, n.library[186987]); assertEquals("reading" to 40, n.library[1238])
        t.read(comic, 12); assertEquals("reading" to 40, n.library[1238])
        t.read(comic, 269); assertEquals("reading" to 269, n.library[1238])
        val solo = comic.copy(name = "Solo Leveling", url = "/s"); n.library[3397] = "considering" to 0
        t.read(solo, 3); assertEquals("reading" to 3, n.library[3397]); n.library[3397] = "rereading" to 3
        t.read(solo, 4); assertEquals("rereading" to 4, n.library[3397]); t.read(solo, 201); assertEquals("completed" to 201, n.library[3397])
        assertEquals(0, t.waiting)
        // Two of that name: neither is guessed at, nor what isn't there.
        val before = n.library.toMap(); t.read(comic.copy(name = "Monster", url = "/m"), 5); t.read(comic.copy(name = "Nothing", url = "/x"), 5); assertEquals(before, n.library.toMap()); assertEquals(0, t.waiting)
    }
    /** Not answering loses nothing; a token taken back there signs out. */
    @Test fun downAndTakenBack() = runBlocking<Unit> {
        val n = net(); val t = trackers(n); n.down = true
        t.read(comic, 5); assertEquals(1, t.waiting); assertTrue(Tracker.MangaBaka in t.logins)
        n.down = false; n.known = "mb-other"; t.read(novel, 5); assertFalse(Tracker.MangaBaka in t.logins)
    }
    /** AniList isn't told of novels, nor MangaBaka of what is watched. */
    @Test fun onlyItsOwn() = runBlocking<Unit> {
        val n = net(); n.secrets["trackers-$MAIN"] = """{"AniList":{"token":"T"}}"""; val t = trackers(n)
        t.read(novel, 7); assertTrue(n.asked.none { "anilist" in it }, n.asked.toString()); assertEquals("reading" to 7, n.library[186987])
        n.asked.clear(); t.owe("a", Watch("Solo Leveling", false, true, null, 1, 1, mapOf("anilist" to "1")), true, 1f); t.send(); assertTrue(n.asked.none { it.contains(" /v") }, n.asked.toString())
        assertEquals(TrackerTakes.Sure, takes(Tracker.MangaBaka, novel)); assertEquals(TrackerTakes.Sure, takes(Tracker.MangaBaka, comic)); assertEquals(TrackerTakes.No, takes(Tracker.MangaBaka, comic.copy(type = "Anime"))); assertEquals(TrackerTakes.No, takes(Tracker.AniList, novel))
    }
    /** Its library read back, every page, waiting where it says so; moved, taken off, and put on from Save to. */
    @Test fun lists() = runBlocking<Unit> {
        val n = net(); n.library[1238] = "reading" to 40; n.library[186987] = "plan_to_read" to 0; n.library[3397] = "completed" to 201; n.perPage = 2; n.refuse = 1
        val t = trackers(n); t.lists.pull(true).join()
        val l = t.lists.all.getValue(Tracker.MangaBaka); assertEquals(3, l.size)
        val c = l.first { it.ref == "1238" }; assertEquals(OnList.Watching, c.shelf); assertEquals(41, c.number); assertNull(c.total); assertEquals(9, c.rating); assertFalse(c.novel); assertEquals("https://cdn/1238", c.title.poster); assertTrue(c.at > 0)
        val b = l.first { it.ref == "186987" }; assertTrue(b.novel); assertEquals(NovelParts.KIND, b.title.type); assertEquals(OnList.Planning, b.shelf)
        // The novel's mark isn't the comic's.
        assertEquals("r", SavedMarks.kind(c)); assertEquals("n", SavedMarks.kind(b))
        val s = l.first { it.ref == "3397" }; assertEquals(201, s.total); assertNull(s.number)
        var ok: Boolean? = null
        t.lists.change(Tracker.MangaBaka, b, OnList.Paused) { ok = it }.join(); assertEquals(true, ok); assertEquals("paused" to 0, n.library[186987])
        t.lists.change(Tracker.MangaBaka, c, null) { ok = it }.join(); assertEquals(true, ok); assertFalse(1238 in n.library)
        var found: OnTracker? = null; t.find(comic, readAs(comic), listOf(Tracker.MangaBaka), false) { found = it }
        assertFalse(found!!.on); assertEquals("1238", found!!.x?.ref)
        t.lists.add(Tracker.MangaBaka, found!!.x!!, OnList.Planning) { ok = it }.join(); assertEquals(true, ok); assertEquals("plan_to_read" to 0, n.library[1238])
        t.find(novel, readAs(novel), listOf(Tracker.MangaBaka), false) { found = it }; assertTrue(found!!.on); assertEquals("186987", found!!.x?.ref); assertEquals(OnList.Paused, found!!.x?.shelf)
        // Where it stands, as a title's page shows it.
        n.library[1238] = "reading" to 12; val st = t.standing(readAs(comic)).single(); assertEquals(12, st.at); assertEquals("https://mangabaka.org/oel/1238", st.page)
    }
    /** A source that counts further than MangaBaka: up to its last, never past it, nor called finished. */
    @Test fun countedFurther() = runBlocking<Unit> {
        val n = net(); val t = trackers(n); val solo = comic.copy(name = "Solo Leveling", url = "/s")
        t.read(solo, 150); t.read(solo, 205); assertEquals("reading" to 201, n.library[3397])
        n.library[3397] = "completed" to 201; t.read(solo, 206); assertEquals("completed" to 201, n.library[3397])
    }
    /** Marked by hand, alone or up to here: the last chapter is told, to MangaBaka alone; unmarked, or marked as a tracker had it, nothing is. */
    @Test fun markedByHand() = runBlocking<Unit> {
        val n = net(); n.secrets["trackers-$MAIN"] = """{"AniList":{"token":"T"}}"""; val s = Store(n, scope); s.trackers.start()
        fun ch(i: Int, name: String = "Chapter $i", number: Int? = i) = Episode(name, null, number, "c$i$name", null, null, null)
        suspend fun settled() { repeat(100) { if (s.trackers.waiting > 0) { s.trackers.send(); delay(20) } }; assertEquals(0, s.trackers.waiting) }
        s.setWatched(comic, (1..30).map { ch(it) }, true); settled(); assertEquals("reading" to 30, n.library[1238])
        s.setWatched(novel, listOf(ch(4, "Chapter 4", null), ch(4, "Chapter 4.5", null)), true); settled(); assertEquals("reading" to 4, n.library[186987])
        assertTrue(n.asked.none { "SaveMediaListEntry" in it })
        n.asked.clear(); s.setWatched(comic, listOf(ch(30)), false); s.setWatched(comic, listOf(ch(31)), true, tell = false); settled(); assertEquals("reading" to 30, n.library[1238]); assertTrue(n.asked.isEmpty(), n.asked.toString())
    }
    /** The person's own books: nothing of them is asked or told, whatever is done with them. */
    @Test fun ownBooksStay() = runBlocking<Unit> {
        val n = net(); val s = Store(n, scope); s.trackers.start(); val own = novel.copy(source = OWN_BOOKS); n.asked.clear()
        val e = Episode("Chapter 3", null, 3, "3", null, null, null)
        s.setWatched(own, listOf(e), true); assertEquals(0, s.trackers.waiting); assertEquals(TrackerTakes.No, takes(Tracker.MangaBaka, own))
        assertNull(standingOf(s, own, Details(own, null, null, emptyList(), null, null, listOf(e), emptyList()))); assertTrue(n.asked.isEmpty(), n.asked.toString())
    }
    /** BAKA_TOKEN=<file with a token>: a real account, with a series that isn't in its library: added, read on, moved, read back, and taken off again. */
    @Test fun account() = runBlocking<Unit> {
        val key = System.getenv("BAKA_TOKEN")?.let { File(it).readText().trim() } ?: return@runBlocking
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope); val held = net(false)
        val p = object : Platform by held { override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = real.send(url, headers, body, method); override fun now() = System.currentTimeMillis() }
        val t = Trackers(p, scope) { MAIN }.also { it.start() }; assertNull(t.byToken(Tracker.MangaBaka, key))
        val id = "186987"; assertNull(t.bakaEntry(id)!!.state, "The Beginning After the End (novel) is in this library already: left alone")
        try {
            t.read(novel, 3); assertEquals("reading" to 3, t.bakaEntry(id)!!.let { it.state to it.chapter }); t.read(novel, 5); t.read(novel, 2); assertEquals(5, t.bakaEntry(id)!!.chapter)
            t.lists.pull(true).join(); val x = t.lists.all.getValue(Tracker.MangaBaka).first { it.ref == id }; assertTrue(x.novel); assertEquals(5, x.seen)
            var ok: Boolean? = null; t.lists.change(Tracker.MangaBaka, x, OnList.Paused) { ok = it }.join(); assertEquals(true, ok); assertEquals("paused" to 5, t.bakaEntry(id)!!.let { it.state to it.chapter })
        } finally { t.bakaMove(id, null, Listed(novel, OnList.Watching, true)) }
        assertNull(t.bakaEntry(id)!!.state)
    }
    /** LIVE=1: its open search as it answers today. */
    @Test fun live() = runBlocking<Unit> {
        if (System.getenv("LIVE") == null) return@runBlocking
        val p = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        for ((t, kind, id) in listOf(Triple("The Beginning After the End", false, 1238), Triple("The Beginning After the End", true, 186987), Triple("Omniscient Reader's Viewpoint", false, 2060), Triple("Omniscient Reader's Viewpoint", true, 84728))) {
            val f = findBaka(p, t, kind); assertFalse(f.failed); assertEquals(id, f.series?.id); assertNotNull(f.series?.cover)
        }
        assertEquals(201, bakaSeries(p, "3397")?.total)
    }
}
