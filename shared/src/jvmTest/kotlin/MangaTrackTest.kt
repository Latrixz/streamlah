package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.Executors
import kotlin.test.*

/** Saved manga put on AniList by themselves: only where it is sure, never over what is there, and never what is private. */
class MangaTrackTest {
    private class Net(real: Platform) : Platform by real {
        val files = java.util.concurrent.ConcurrentHashMap<String, String>(); val sent = java.util.concurrent.CopyOnWriteArrayList<JsonObject>()
        /** AniList's: a name to what it finds. */
        val finds = HashMap<String, String>(); @Volatile var down = false; @Volatile var busy = 0; var me = 7; var clock = 10_000_000L
        override fun now() = clock
        override val version = "1"
        override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text }
        private val secrets = java.util.concurrent.ConcurrentHashMap(mapOf("trackers-$MAIN" to """{"AniList":{"token":"T"}}"""))
        override suspend fun secret(name: String) = secrets[name]
        override suspend fun keepSecret(name: String, text: String?) { if (text == null) secrets.remove(name) else secrets[name] = text }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            fun ok(s: String) = Answer(200, s.encodeToByteArray())
            if ("graphql.anilist.co" !in url || body == null) return ok("{}")
            if (down) throw java.io.IOException("down")
            if (busy > 0) { busy--; return Answer(429, ByteArray(0), wait = "1") }
            val o = Json.parseToJsonElement(body).jsonObject; sent += o
            val q = o["query"]!!.jsonPrimitive.content; val v = o["variables"]?.jsonObject
            return ok(when {
                "Viewer" in q -> """{"data":{"Viewer":{"id":$me}}}"""
                "MediaListCollection" in q -> """{"data":{}}"""
                "SaveMediaListEntry" in q -> """{"data":{"SaveMediaListEntry":{"id":1}}}"""
                else -> """{"data":{"Page":{"media":[${v?.get("search")?.jsonPrimitive?.content?.let { finds[it] }.orEmpty()}]}}}"""
            })
        }
        /** What was put there: number, list, chapter. */
        val puts get() = sent.filter { "SaveMediaListEntry" in it["query"]!!.jsonPrimitive.content }.map { it["variables"]!!.jsonObject.let { v -> listOf(v["mediaId"], v["status"], v["progress"]).joinToString(" ") { x -> x!!.jsonPrimitive.content } } }
        fun has(name: String, id: Int, more: String = "", chapters: Int? = null, called: String = name) { finds[name] = (finds[name]?.plus(",") ?: "") + """{"id":$id,"idMal":${id + 100},"format":"MANGA","isAdult":false,"chapters":$chapters,"title":{"romaji":"$called"},"mediaListEntry":null$more}""" }
    }
    private fun one(block: suspend CoroutineScope.(CoroutineScope, Net) -> Unit) {
        val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher(); val scope = CoroutineScope(thread + SupervisorJob())
        try { runBlocking(thread) { block(scope, Net(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))) } } finally { scope.cancel(); thread.close() }
    }
    private suspend fun until(what: () -> Boolean) = withTimeout(20_000) { while (!what()) delay(20) }
    private fun manga(name: String, source: String = "m/a") = Title(name, "/$name", source, type = MangaParts.KIND)

    @Test fun places() {
        assertEquals("PLANNING" to 0, mangaPlace(0, 50)); assertEquals("CURRENT" to 12, mangaPlace(12, null)); assertEquals("CURRENT" to 12, mangaPlace(12, 50))
        assertEquals("COMPLETED" to 50, mangaPlace(50, 50)); assertEquals("CURRENT" to 50, mangaPlace(61, 50))
        // The furthest read to its end; not one left partway, nor one known by its address.
        assertEquals(44, lastRead(mapOf("1:3" to 1f, "1:44" to 1f, "1:45" to .5f, "u99" to 1f, "d1000" to 1f))); assertEquals(0, lastRead(emptyMap()))
    }

    @Test fun addsWhatIsOnNone() = one { scope, n ->
        n.has("Read a bit", 1); n.has("Not begun", 2); n.has("There already", 3, ""","mediaListEntry":{"id":9}"""); n.has("Grown", 4, ""","isAdult":true""")
        n.has("Close", 5, called = "Close Enough"); n.has("Novel", 6, ""","format":"NOVEL"""")
        val t = Trackers(n, scope) { MAIN }; t.start()
        val x = MangaTrack(t, n, scope, { MAIN }, 0); val all = listOf("Read a bit", "Not begun", "There already", "Grown", "Close", "Novel", "Unsaved").map { manga(it) } + manga("Read a bit", "m/b")
        val read = { m: Title -> when { m.name == "Unsaved" -> null; m.source == "m/b" -> 8; m.name == "Read a bit" -> 5; else -> 0 } }
        x.turn(false, listOf(all), { all }, read); delay(100); assertTrue(n.sent.isEmpty())
        x.turn(true, listOf(all), { all }, read); until { x.kept.missing.size == 2 && x.left == 0 }
        // The same manga from two sources is one, as far as it was read in either.
        assertEquals(listOf("1 CURRENT 8", "2 PLANNING 0"), n.puts)
        assertEquals(setOf("read a bit", "not begun"), x.kept.added); assertEquals(setOf("there already"), x.kept.there); assertEquals(setOf("grown"), x.kept.adult); assertEquals(setOf("close", "novel"), x.kept.missing.keys)
        // Nothing changed: not asked again. Nor after a start, though what is saved did: what was taken off there stays off.
        delay(100); val asked = n.sent.size; x.turn(true, listOf(all), { all }, read); delay(100); assertEquals(asked, n.sent.size)
        val again = MangaTrack(t, n, scope, { MAIN }, 0); val saved = all.filter { it.name != "Unsaved" }; again.turn(true, listOf(saved), { saved }, read); delay(200); assertEquals(asked, n.sent.size); assertEquals(2, again.kept.added.size)
        // One saved since goes too; what wasn't found is looked for again a month later.
        n.has("New", 8); val more = all + manga("New"); again.turn(true, listOf(more), { more }, read); until { "new" in again.kept.added }
        n.has("Close", 5); n.clock += 31 * 86_400_000L; val later = MangaTrack(t, n, scope, { MAIN }, 0); later.turn(true, listOf(more), { more }, read)
        until { "close" in later.kept.added }; assertEquals(listOf("1 CURRENT 8", "2 PLANNING 0", "8 PLANNING 0", "5 PLANNING 0"), n.puts)
    }

    @Test fun waitsAndStops() = one { scope, n ->
        n.has("A", 1); n.has("B", 2)
        val t = Trackers(n, scope) { MAIN }; t.start(); val all = listOf(manga("A"), manga("B"))
        val x = MangaTrack(t, n, scope, { MAIN }, 0)
        // Nobody answers: left for later, nothing written off.
        n.down = true; x.turn(true, listOf(all), { all }) { 0 }; delay(200); assertTrue(x.kept.missing.isEmpty()); n.down = false
        x.turn(true, listOf(all), { all }) { 0 }; delay(100); assertTrue(n.sent.isEmpty())
        // Asked too much: waited for, not taken for not found.
        n.clock += 130_000; n.busy = 1; x.turn(true, listOf(all), { all }) { 0 }; until { x.kept.added.size == 2 }
        // Another account: what the last one had says nothing of it.
        n.me = 8; val y = MangaTrack(t, n, scope, { MAIN }, 0); val more = all + manga("C"); n.has("C", 3); y.turn(true, listOf(more), { more }) { 0 }
        until { y.kept.added.size == 3 }; assertEquals(5, n.puts.size)
        // A private space opened: it stops.
        var hidden = false; t.hushed = { hidden }; val before = n.sent.size; hidden = true
        y.turn(true, listOf(all.toList()), { all + manga("D") }) { 0 }; delay(100); assertEquals(before, n.sent.size)
    }

    /** From the library itself: off until turned on, and none that are NSFW. */
    @Test fun fromTheLibrary() = one { scope, n ->
        n.has("For all", 1); n.has("By source", 2); n.has("A film", 3); n.has("A novel", 4)
        n.files[SAVED] = Json.encodeToString(Saved(installed = listOf(Installed(PluginInfo("x", "X", "x.apk", tvTypes = listOf("Manga"), nsfw = true), "p", listOf(Source("X", "m", key = "m/adult"))))))
        val store = Store(n, scope); store.start().join(); store.mangaTrack.pause = 0
        store.toggleSaved(manga("By source", "m/adult")); store.toggleSaved(Title("A film", "/f", "s", type = "Movie")); store.toggleSaved(Title("A novel", "/n", "s", type = NovelParts.KIND))
        val t = manga("For all"); store.toggleSaved(t); store.setWatched(t, listOf(Episode(null, null, 3, "d", null, null, null)), true)
        store.trackManga(); delay(200); assertTrue(n.puts.isEmpty())
        store.setPrefs { it.copy(orders = it.orders.copy(trackManga = true)) }; store.trackManga(); until { n.puts.isNotEmpty() }; delay(200)
        assertEquals(listOf("1 CURRENT 3"), n.puts); assertEquals(setOf("for all"), store.mangaTrack.kept.added); assertTrue(store.mangaTrack.kept.missing.isEmpty())
    }
}
