package com.streamlah

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.*

/** Sources added from more than one list, how old each copy is, and which can go ([SameSourcesScreen]). */
class SameSourcesTest {
    private val B = "https://raw.githubusercontent.com"
    private fun ext(list: String, name: String, vararg sources: String, vega: Boolean = false) = Installed(PluginInfo(name, name, if (vega) "$B/$list/r/main/dist/$name" else "$B/$list/r/builds/$name.cs3"), "/x/$list-$name",
        sources.map { Source(it, "$list/$name", vega = vega) }, "$B/$list/r/builds/repo.json", "$list/$name")
    private fun same(vararg i: Installed) = sameSources(i.flatMap { e -> e.sources.map { it.name to e } })
    private val day = 86_400_000L

    @Test fun grouped() {
        val a = ext("a", "MoviesDrive", "MoviesDrive"); val b = ext("b", "MoviesDriveProvider", "Movies Drive"); val c = ext("c", "Other", "Other")
        val twice = same(a, b, c); assertEquals(1, twice.size); assertEquals(listOf("a/MoviesDrive", "b/MoviesDriveProvider"), twice[0].copies.map { it.key })
        // Two that share several sources are compared once; one extension with two sources alike isn't twice.
        assertEquals(listOf("X", "Y"), same(ext("a", "M", "X", "Y"), ext("b", "M", "X", "Y")).single().names)
        assertTrue(same(ext("a", "M", "X", "x!")).isEmpty())
    }
    @Test fun older() {
        val a = ext("a", "M", "X"); val b = ext("b", "M", "X"); val s = same(a, b); val none = { _: Installed -> false }
        fun w(vararg p: Pair<Installed, LastWorked>) = p.associate { it.first.key to it.second }
        assertEquals(setOf(a.key), olderOnes(s, w(a to LastWorked(10 * day, 90 * day), b to LastWorked(50 * day, 90 * day)), none))
        // Its own date hidden: a list last published before the other changed is surely older; one published since may not be.
        assertEquals(setOf(a.key), olderOnes(s, w(a to LastWorked(0, 10 * day), b to LastWorked(50 * day, 90 * day)), none))
        assertTrue(olderOnes(s, w(a to LastWorked(0, 90 * day), b to LastWorked(50 * day, 90 * day)), none).isEmpty())
        assertNull(newestOf(listOf(a, b), w(a to LastWorked(0, 90 * day), b to LastWorked(0, 50 * day))))
        // Changed after its list was last published: the copy here hasn't that change.
        assertEquals(setOf(a.key), olderOnes(s, w(a to LastWorked(95 * day, 20 * day), b to LastWorked(50 * day, 90 * day)), none))
        // Nothing known, or used here: it stays.
        assertTrue(olderOnes(s, emptyMap(), none).isEmpty())
        assertTrue(olderOnes(s, w(a to LastWorked(10 * day, 0), b to LastWorked(50 * day, 0))) { it.key == a.key }.isEmpty())
        // A third of unknown age stays, and doesn't keep the older one from being told; which is newest of all isn't said.
        val c = ext("c", "M", "X"); val w3 = w(a to LastWorked(10 * day, 0), b to LastWorked(50 * day, 0))
        assertEquals(setOf(a.key), olderOnes(same(a, b, c), w3, none)); assertNull(newestOf(listOf(a, b, c), w3)); assertEquals(b, newestOf(listOf(a, b), w3))
        // One with a source found nowhere else stays.
        val more = ext("a", "M", "X", "Only here"); assertTrue(olderOnes(same(more, b), w(more to LastWorked(10 * day, 0), b to LastWorked(50 * day, 0)), none).isEmpty())
    }
    @Test fun asked() {
        assertEquals("https://github.com/a/r/commits/HEAD/CNC%20Verse.atom" to "https://github.com/a/r/commits/builds.atom", datesOf(ext("a", "CNC Verse", "X")))
        assertEquals("https://github.com/a/r/commits/main/dist/vega.atom" to "https://github.com/a/r/commits/main.atom", datesOf(ext("a", "vega", "X", vega = true)))
        assertEquals("https://github.com/a/r/commits/HEAD/M.atom" to "https://github.com/a/r/commits/builds.atom", datesOf(ext("a", "M", "X").let { it.copy(info = it.info.copy(url = "$B/a/r/refs/heads/builds/M.cs3")) }))
        assertNull(datesOf(ext("a", "M", "X").let { it.copy(info = it.info.copy(url = "https://x.y/M.cs3")) }))
        assertEquals(isoMs("2026-07-02T05:58:24Z"), lastChange("<feed><updated>2026-12-25T00:00:00Z</updated><entry><id>1</id><updated>2026-07-02T05:58:24Z</updated></entry></feed>"))
        assertEquals(0, lastChange("<feed><updated>2026-12-25T00:00:00Z</updated></feed>"))
    }
    /** Asked once and kept for a day; a maker's hidden code leaves the list's date; one that couldn't be asked is asked again. */
    @Test fun kept() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("same").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val asked = java.util.Collections.synchronizedList(ArrayList<String>()); var down = false
        fun feed(at: String) = "<feed><entry><updated>$at</updated></entry></feed>"
        val p = object : Platform by DesktopPlatform(dir, dir, scope) { override suspend fun fetch(url: String): String { asked += url
            if (down && "/c/" in url) throw Exception("HTTP 429")
            return if (url.endsWith("builds.atom")) feed("2026-12-20T00:00:00Z") else if ("/a/" in url) feed("2026-07-02T00:00:00Z") else throw Exception("HTTP 404") } }
        val a = ext("a", "M", "X"); val b = ext("b", "M", "X"); val c = ext("c", "M", "X")
        java.io.File(dir, "saved.json").writeText(kotlinx.serialization.json.Json.encodeToString(Saved.serializer(), Saved(installed = listOf(a, b, c))))
        val s = Store(p, scope); s.start().join(); assertEquals(3, s.saved.installed.size); down = true
        s.dates.ask(listOf(a, b, c))
        assertEquals(isoMs("2026-07-02T00:00:00Z"), s.dates.known[a.key]!!.sure); assertNull(s.dates.known[b.key]!!.sure); assertEquals(isoMs("2026-12-20T00:00:00Z"), s.dates.known[b.key]!!.latest); assertNull(s.dates.known[c.key])
        asked.clear(); down = false; s.dates.ask(listOf(a, b, c)); assertTrue(asked.isNotEmpty() && asked.all { "/c/" in it }, "$asked")
        // Another start of the app: read back, not asked.
        asked.clear(); val again = Store(p, scope); again.start().join(); again.dates.ask(listOf(a, b, c)); assertTrue(asked.none { "/commits/" in it }, "$asked"); assertEquals(3, again.dates.known.size)
    }
    /** Off at first; the person's, so it syncs with the other settings. */
    @Test fun switchSyncs() { assertFalse(Prefs().app.twins); assertTrue(withPersonal(Prefs(), personal(Prefs(app = AppLook(twins = true)))).app.twins) }
}
