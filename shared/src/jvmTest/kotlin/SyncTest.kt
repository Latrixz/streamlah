package com.streamlah

import androidx.compose.runtime.Composable
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

class SyncTest {
    /** As sync-worker/worker.js does it. */
    private class Server {
        class E(val kind: String, val key: String, val at: Long, val deleted: Boolean, val data: JsonElement?, val seq: Long)
        val spaces = HashMap<String, LinkedHashMap<String, E>>(); val seqs = HashMap<String, Long>(); val pins = HashMap<String, String?>(); var down = false; var asked = 0
        fun answer(url: String, h: Map<String, String>, body: String?): Answer {
            asked++; if (down) throw java.io.IOException("down")
            val code = h["authorization"]?.removePrefix("Bearer "); val path = url.substringAfter("workers.dev")
            fun a(s: String, c: Int = 200) = Answer(c, s.encodeToByteArray())
            if (path == "/v1/spaces") { spaces.getOrPut(code!!) { LinkedHashMap() }; seqs.putIfAbsent(code, 0); return a("{}") }
            if (path == "/v1/pair") { pins["123456"] = null; return a("""{"pin":"123456"}""") }
            if (path.startsWith("/v1/pair/")) { val p = path.substringAfterLast('/'); if (p !in pins) return a("{}", 404); if (body != null) { pins[p] = code; return a("{}") }; return a(pins[p]?.let { """{"code":"$it"}""" } ?: """{"waiting":true}""") }
            val space = spaces[code] ?: return a("{}", 404)
            if (path.startsWith("/v1/changes")) { val since = path.substringAfter("since=").toLong(); return a(buildJsonObject { put("seq", seqs[code]!!); put("entries", buildJsonArray { for (e in space.values.filter { it.seq > since }.sortedBy { it.seq }) add(buildJsonObject { put("kind", e.kind); put("key", e.key); put("updatedAt", e.at); put("deleted", e.deleted); put("data", e.data ?: JsonNull) }) }) }.toString()) }
            if (path == "/v1/push") { val seq = seqs[code]!! + 1; seqs[code!!] = seq; for (x in Json.parseToJsonElement(body!!).jsonObject["entries"]!!.jsonArray.map { it.jsonObject }) put(code, x["kind"]!!.jsonPrimitive.content, x["key"]!!.jsonPrimitive.content, x["updatedAt"]!!.jsonPrimitive.long, x["data"].takeIf { x["deleted"]!!.jsonPrimitive.boolean.not() }, seq); return a("{}") }
            return a("{}", 404)
        }
        fun put(code: String, kind: String, key: String, at: Long, data: JsonElement?, seq: Long = (seqs[code]!! + 1).also { seqs[code] = it }) { val s = spaces[code]!!; if ((s["$kind|$key"]?.at ?: 0) < at) s["$kind|$key"] = E(kind, key, at, data == null, data, seq) }
        fun get(code: String, id: String) = spaces[code]!![id]
    }
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Device(real: Platform, val server: Server, val files: HashMap<String, String> = HashMap()) : Platform by real {
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = server.answer(url, headers, body)
        override suspend fun fetch(url: String) = "{}"
        override suspend fun engine(request: String) = """{"id":1,"result":{"providers":[{"name":"Kisskh Asia","hasMainPage":true,"sections":[]}]}}"""
        override suspend fun download(url: String, name: String) = "p"
        override suspend fun delete(path: String) {}
        override suspend fun tip(path: String) = ""
        // A manga extension with one source.
        override val reads = true
        override suspend fun manga(request: String) = """{"result":{"name":"Asura","sources":[{"id":"9","name":"Asura Scans","lang":"en","latest":true}]}}"""
        var clock = 1_000_000L
        override fun now() = clock
    }
    private val list = Repo("https://l/repo.json", "L")
    private suspend fun device(server: Server, files: HashMap<String, String> = HashMap(), install: Boolean = true): Pair<Store, Device> {
        val d = Device(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), server, files); val s = Store(d, scope); s.start().join()
        if (install) s.toggleInstall(PluginInfo("Kisskh", "Kisskh", "u"), list).join()
        return s to d
    }
    private val t = Title("A drama", "https://k/1", "Kisskh/Kisskh Asia", poster = "p.jpg", type = "AsianDrama")
    private fun ep(n: Int) = Episode("Ep $n", 1, n, """{"id":$n}""", null, null, null)
    private val provider = "cs3:" + sha1("https://l/repo.json").take(10) + "/Kisskh/Kisskh Asia"

    @Test fun twoDevices() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        a.watched(t, ep(3), 300_000, 1_000_000); a.toggleSaved(t); a.saveProfile(null, "Ann", 5, Room.Pink, Accent.Pink, "1234", true); a.setKeys { it.copy(subdl = "secret-key") }
        assertNull(a.sync.create()); val code = a.sync.state.code!!; assertEquals(20, code.length)
        // Nothing readable of a key is on the server, nor the code.
        assertFalse(server.get(code, "k|player_subdl_key")!!.data.toString().contains("secret"))
        assertEquals("That code wasn't found. Check it and try again", b.sync.join("AAAA-AAAA-AAAA-AAAA-AAAA")); assertFalse(b.sync.on)
        assertNull(b.sync.join(prettyCode(code).lowercase()))
        assertEquals(listOf(300_000L), b.saved.history.map { it.positionMs }); assertEquals(3, b.saved.history[0].number); assertEquals("""{"id":3}""", b.saved.history[0].data); assertTrue(b.isSaved(t)); assertEquals(.3f, b.marks(t)["1:3"]!!, .02f)
        assertEquals("secret-key", b.saved.keys.subdl); val ann = b.profiles[1]; assertEquals("Ann", ann.name); assertTrue(ann.opens("1234")); assertEquals(Room.Pink, ann.room)
        // On from there, and back.
        db.clock += 5000; b.watched(t, ep(4), 100_000, 1_000_000); b.sync.run(); da.clock += 6000; a.sync.run()
        assertEquals(4, a.saved.history.single().number); assertEquals(setOf("1:3", "1:4"), a.marks(t).keys)
        // The older of two changes gives way.
        server.down = true; db.clock += 1000; b.watched(t, ep(5), 10_000, 1_000_000); b.sync.run(); assertNotNull(b.sync.error); server.down = false
        da.clock = db.clock + 1000; a.watched(t, ep(6), 20_000, 1_000_000); a.sync.run(); b.sync.run(); a.sync.run(); assertNull(b.sync.error)
        assertEquals(6, a.saved.history.single().number); assertEquals(6, b.saved.history.single().number)
        // Removed on one, gone on both; nothing sent for nothing.
        db.clock = da.clock + 1000; b.forget(t); b.toggleSaved(t); b.sync.run(); a.sync.run(); assertTrue(a.saved.history.isEmpty()); assertFalse(a.isSaved(t))
        val asked = server.asked; a.sync.run(); assertEquals(asked + 1, server.asked)
        // Another profile's things go to that profile.
        db.clock += 1000; b.enter(ann.id); withTimeout(3000) { while (b.profile.id != ann.id) delay(5) }
        b.watched(t, ep(1), 50_000, 1_000_000); b.sync.run(); a.sync.run(); assertTrue(a.saved.history.isEmpty()); assertEquals(1, a.shelfOf(ann.id).history.single().number)
        db.clock += 1000; b.setPrefs { it.copy(room = Room.Forest) }; b.sync.run(); a.sync.run(); assertEquals(Room.Forest, a.profiles[1].room)
        db.clock += 1000; b.removeProfile(ann.id); withTimeout(3000) { while (b.profiles.size > 1) delay(5) }; b.sync.run(); a.sync.run(); assertEquals(1, a.profiles.size)
        // Started again it goes on where it was.
        delay(100); val (c, _) = device(server, db.files, install = false); assertTrue(c.sync.on); assertEquals(b.sync.state.cursor, c.sync.state.cursor)
        // Stopped, it keeps what it has.
        a.watched(t, ep(2), 10_000, 1_000_000); a.sync.stop(); assertEquals(1, a.saved.history.size); a.forget(t); b.sync.run()
    }
    /** Manga goes between StreamLah devices in entries of their own, sealed, whole: SkyStream Dev never sees it. */
    @Test fun manga() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val books = Repo("https://k/index.pb", "K", manga = true); val ext = PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), jar = "a.jar")
        a.toggleInstall(ext, books).join(); b.toggleInstall(ext, books).join()
        val m = Title("Overgeared", "/series/overgeared", "asura/Asura Scans", "c.jpg", type = "Manga")
        val ch = Episode("Chapter 3", null, 3, """{"url":"/c/3"}""", null, null, null)
        a.watched(m, ch, 5, 13); a.toggleSaved(m)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        // Nothing of it in SkyStream Dev's entries, nor readable anywhere.
        assertFalse(server.spaces[code]!!.values.any { "overgeared" in it.data.toString().lowercase() })
        assertNull(b.sync.join(code))
        val p = b.saved.history.single(); assertEquals("Manga", p.title.type); assertEquals(5L to 13L, p.positionMs to p.durationMs); assertEquals(ch.data, p.data)
        assertTrue(b.isSaved(m)); assertEquals(5 / 13f, b.marks(m)["1:3"]!!, .02f)
        // Read on, and back; removed on one, gone on both.
        db.clock += 5000; b.watched(m, ch, 9, 13); b.sync.run(); da.clock += 6000; a.sync.run(); assertEquals(9L, a.saved.history.single().positionMs)
        db.clock = da.clock + 1000; b.forget(m); b.toggleSaved(m); b.sync.run(); a.sync.run(); assertTrue(a.saved.history.isEmpty()); assertFalse(a.isSaved(m))
    }
    /** Collections of one's own go between StreamLah devices, sealed: names, titles in and out, renamed, deleted. */
    @Test fun collections() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val t2 = t.copy(name = "A film", url = "https://k/2", type = "Movie")
        val id = a.newCollection("Weekend", t); a.toggleIn(id, t2)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "Weekend" in it.data.toString() })
        assertNull(b.sync.join(code))
        assertEquals(listOf("Weekend"), b.saved.collections.map { it.name }); assertEquals(setOf(t.key, t2.key), b.saved.collections[0].items.map { it.key }.toSet())
        // Out, renamed, a new one, on the other.
        db.clock += 1000; b.toggleIn(id, t); b.renameCollection(id, "Films"); val id2 = b.newCollection("Later", t2); b.sync.run(); a.sync.run()
        assertEquals(listOf("Films" to listOf(t2.key), "Later" to listOf(t2.key)), a.saved.collections.map { it.name to it.items.map { x -> x.key } })
        // Deleted on one, gone on both.
        da.clock = db.clock + 1000; a.deleteCollection(id); a.sync.run(); b.sync.run()
        assertEquals(listOf(id2), b.saved.collections.map { it.id })
        // What was only in it stays saved, on both.
        db.clock += 1000; val id3 = b.newCollection("Only", t); if (b.isSaved(t)) b.toggleSaved(t); assertFalse(b.isSaved(t)); b.deleteCollection(id3); assertTrue(b.isSaved(t)); b.sync.run(); a.sync.run(); assertTrue(a.isSaved(t))
    }
    /** Entries as SkyStream Dev writes them. */
    @Test fun skystream() = runBlocking<Unit> {
        val server = Server(); val code = newCode(); server.answer("https://workers.dev/v1/spaces", mapOf("authorization" to "Bearer $code"), "{}")
        fun main(ep: Int, at: Long, vararg more: Pair<String, JsonElement>) = JsonObject(mapOf("title" to JsonPrimitive("A drama"), "url" to JsonPrimitive("https://k/1"), "posterUrl" to JsonPrimitive("p.jpg"), "bannerUrl" to JsonPrimitive("b.jpg"), "description" to JsonPrimitive("Story"), "contentType" to JsonPrimitive("series"), "provider" to JsonPrimitive("cs3:0123456789/Kisskh/Kisskh Asia"), "tmdbId" to JsonPrimitive(77), "imdbId" to JsonNull, "source" to JsonNull, "position" to JsonPrimitive(200_000), "duration" to JsonPrimitive(1_000_000),
            "lastStreamUrl" to JsonPrimitive("https://old"), "lastEpisodeUrl" to JsonPrimitive(token("""{"id":$ep}""")), "season" to JsonPrimitive(1), "episode" to JsonPrimitive(ep), "episodeTitle" to JsonPrimitive("Ep $ep"), "timestamp" to JsonPrimitive(at), "status" to JsonPrimitive("ongoing"), "caughtUp" to JsonPrimitive(false)) + more)
        server.put(code, "h", "https://k/1", 500, main(7, 500)); server.put(code, "h", "EP_" + token("""{"id":6}"""), 400, main(6, 400, "position" to JsonPrimitive(990_000)))
        server.put(code, "h", "https://other/9", 450, main(1, 450, "provider" to JsonPrimitive("cs3:0123456789/Other/Other"), "url" to JsonPrimitive("https://other/9"))); server.put(code, "h", "nuvio:1", 460, main(1, 460, "provider" to JsonPrimitive("nuvio")))
        server.put(code, "b", "https://k/2", 300, buildJsonObject { put("title", "Liked"); put("url", "https://k/2"); put("posterUrl", ""); put("type", "movie"); put("provider", "cs3:0123456789/Kisskh/Kisskh Asia") })
        server.put(code, "p", "main", 600, buildJsonObject { put("id", "main"); put("name", "Sam"); put("avatar", 33); put("createdAt", 0); put("updatedAt", 600) })
        server.put(code, "p", "abc", 610, buildJsonObject { put("id", "abc"); put("name", "Kid"); put("avatar", 40); put("pin", pinHash("abc", "0000")); put("createdAt", 5); put("updatedAt", 610) })
        val (s, d) = device(server); s.setPrefs { it.copy(room = Room.Plum) }; d.clock = 700_000
        s.watched(Title("Mine", "https://k/3", "Kisskh/Kisskh Asia", type = "Movie"), Episode(null, null, null, "m3", null, null, null), 1000, 5000)
        assertNull(s.sync.join(code))
        val p = s.saved.history.first { it.title.url == "https://k/1" }
        assertEquals(listOf<Any?>(7, 1, 200_000L, "Ep 7", "Kisskh/Kisskh Asia", "b.jpg"), listOf(p.number, p.season, p.positionMs, p.episode, p.title.source, p.art)); assertEquals(1f, s.marks(p.title)["1:6"])
        assertEquals(setOf("https://k/1", "https://k/3"), s.saved.history.map { it.title.url }.toSet()); assertEquals(listOf("Liked"), s.saved.library.map { it.name })
        // Its profile's name and picture, with the colours chosen here.
        assertEquals("Sam", s.profile.name); assertEquals(33, s.profile.avatar); assertEquals(Room.Plum, s.prefs.room); assertTrue(s.profiles[1].opens("0000"))
        // What goes back is what SkyStream Dev reads, with what is only its own left as it was, under its own name for the source.
        d.clock = 800_000; s.watched(p.title, ep(8), 111_000, 1_000_000); s.sync.run()
        val o = server.get(code, "h|https://k/1")!!.data!!.jsonObject
        assertEquals("cs3:0123456789/Kisskh/Kisskh Asia", o.text("provider")); assertEquals(77, o["tmdbId"]!!.jsonPrimitive.int); assertEquals("Story", o.text("description")); assertEquals("ongoing", o.text("status")); assertEquals("series", o.text("contentType"))
        assertEquals(token("""{"id":8}"""), o.text("lastEpisodeUrl")); assertEquals(JsonNull, o["lastStreamUrl"]); assertEquals(8, o["episode"]!!.jsonPrimitive.int); assertEquals(800_000L, o["timestamp"]!!.jsonPrimitive.long)
        for (k in listOf("position", "duration", "season", "episode", "timestamp")) assertTrue(Regex("\\d+").matches(o[k].toString()), k)
        assertEquals(111_000, server.get(code, "h|EP_" + token("""{"id":8}"""))!!.data!!.jsonObject["position"]!!.jsonPrimitive.int)
        // Every entry of the main list has the time SkyStream Dev sorts by.
        for (e in server.spaces[code]!!.values.filter { it.kind == "h" && !it.deleted && !it.key.startsWith("EP_") }) assertNotNull(e.data!!.jsonObject["timestamp"])
        // What is another app's alone is left alone.
        assertEquals(460, server.get(code, "h|nuvio:1")!!.at); assertEquals(450, server.get(code, "h|https://other/9")!!.at)
        // A source that comes later brings its titles.
        assertTrue(s.saved.history.none { it.title.url == "https://other/9" })
        // A film seen to the end doesn't come back.
        server.put(code, "h", "https://k/4", 900_000, main(1, 900_000, "url" to JsonPrimitive("https://k/4"), "contentType" to JsonPrimitive("movie"), "position" to JsonPrimitive(990_000))); s.sync.run(); assertTrue(s.saved.history.none { it.title.url == "https://k/4" })
    }
    /** LIVE_SYNC=new starts one on the real server, LIVE_SYNC=<code> joins it. */
    @Test fun real() = runBlocking<Unit> {
        val code = System.getenv("LIVE_SYNC") ?: return@runBlocking
        val desktop = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        class Real(val d: Device) : Platform by d { override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = desktop.send(url, headers, body, method); override val deviceName get() = "Test"; override fun now() = System.currentTimeMillis() }
        suspend fun one(): Store { val s = Store(Real(Device(desktop, Server())), scope); s.start().join(); s.toggleInstall(PluginInfo("Kisskh", "Kisskh", "u"), list).join(); return s }
        val a = one()
        if (code == "new") { a.watched(t, ep(3), 300_000, 1_000_000); assertNull(a.sync.create()) } else assertNull(a.sync.join(code))
        println("LIVE code ${prettyCode(a.sync.state.code!!)} devices ${a.sync.devices().map { it.name }} history ${a.saved.history.map { it.title.name + " " + it.number }} list ${a.saved.library.map { it.name }} profiles ${a.profiles.map { it.label + " " + it.room }}")
        val b = one(); val pin = b.sync.pin()!!; assertEquals(false, b.sync.checkPin(pin)); assertTrue(a.sync.approve(pin)); assertEquals(true, b.sync.checkPin(pin))
        println("LIVE second history ${b.saved.history.map { it.title.name + " " + it.number }} devices ${b.sync.devices().size}"); b.watched(t, ep(4), 100_000, 1_000_000); b.sync.run(); assertNull(b.sync.error); a.sync.run(); println("LIVE first now ${a.saved.history.map { it.title.name + " " + it.number }}"); assertEquals(4, a.saved.history.first { it.title.url == t.url }.number)
    }
    @Test fun pins() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (tv, _) = device(server); a.sync.create()
        val pin = tv.sync.pin()!!; assertEquals(false, tv.sync.checkPin(pin)); assertTrue(a.sync.approve("123 456")); assertEquals(true, tv.sync.checkPin(pin)); assertEquals(a.sync.state.code, tv.sync.state.code); assertNull(tv.sync.checkPin("999999"))
    }
    @Test fun sealing() {
        val c = newCode(); assertEquals("héllo", unseal(c, seal(c, "héllo"))); assertNull(unseal(newCode(), seal(c, "x")))
        assertEquals("h", syncKey("h")); assertEquals(32, syncKey("x".repeat(251)).length); assertEquals("""{"a":"中"}""", untoken(token("""{"a":"中"}"""))); assertNull(untoken("https://x")); assertEquals("a" to "https://x/y", split("@a/https://x/y")); assertEquals(MAIN to "https://x", split("https://x"))
        assertEquals("ABCD2345", plainCode("https://skystream-sync.airroom.workers.dev/join#abcd-2345")); assertEquals("a9993e3647", sha1("abc").take(10))
    }
}
