package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.test.*

/** Listening together (Together.kt): what is pressed goes to the room, and what the room says is what plays. */
class TogetherTest {
    private class Out : AudioOut {
        override var events: AudioEvents? = null
        val opened = mutableListOf<Pair<String, Long>>(); var readied: String? = null; private var from = 0L; private var since = 0L; private var going = false; val sought = mutableListOf<Long>()
        private fun now() = System.currentTimeMillis()
        override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) { opened += s.url to startMs; from = startMs; since = now(); going = true }
        override fun follow(s: MusicStream?, about: NowPlaying?) { readied = s?.url }
        override fun play() { if (!going) { going = true; since = now() } }
        override fun pause() { if (going) { from += now() - since; going = false } }
        override fun seek(ms: Long) { sought += ms; from = ms; since = now() }; override fun stop() { going = false }
        override val positionMs get() = if (going) from + now() - since else from
        override val durationMs get() = 200_000L; override val playing get() = going; override val buffering = false
        override fun show(n: NowPlaying?) {}
    }
    /** A source of everyone's that has every song but those called "No …". */
    private object Here : MusicSource {
        override val id = "plugin:here"; override val name = "Here"
        override suspend fun home() = emptyList<MusicShelf>(); override suspend fun search(query: String) = MusicFound()
        override suspend fun page(item: MusicItem) = throw MusicError("")
        override suspend fun stream(t: Song) = if (t.title.startsWith("No ")) throw SongNotFound("none") else MusicStream("u" + t.id)
    }
    private fun song(n: String, title: String = "Song $n") = Song(n, title, Here.id, "Artist", ms = 200_000)
    private val one = Executors.newSingleThreadExecutor { r -> Thread(r).also { it.isDaemon = true } }.asCoroutineDispatcher()
    private val scope = CoroutineScope(one + SupervisorJob())
    private suspend fun <T> on(f: suspend () -> T): T = withContext(one) { f() }
    private suspend fun until(what: String, ms: Long = 8_000, f: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!on { f() }) { if (System.currentTimeMillis() > end) fail("not: $what"); delay(30) } }

    /** A device whose line to the room is the test's. */
    private inner class Device(real: Platform, val rooms: Boolean) : Platform by real {
        val files = java.util.concurrent.ConcurrentHashMap<String, String>(); val out = Out(); val sent = java.util.concurrent.CopyOnWriteArrayList<JsonObject>(); var say: (String) -> Unit = {}
        override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text }
        override fun audio(): AudioOut = out
        private val wires: Platform = real
        override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit): Socket = if (rooms) wires.socket(url, onText, onEnd) else { say = onText
            object : Socket { override fun send(text: String) { if (text.startsWith("{")) sent += Json.parseToJsonElement(text).jsonObject }; override fun close() {} } }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer = when {
            rooms && "/v1/rooms" in url -> wires.send(url, headers, body, method)
            url.endsWith("/v1/rooms") -> { assertTrue("music" in body.orEmpty()); Answer(200, """{"code":"K7M2QX","hostKey":"key"}""".toByteArray()) }
            "/v1/rooms/K7M2QX" in url -> Answer(200, """{"ok":true,"kind":"music"}""".toByteArray())
            else -> throw java.io.IOException("offline")
        }
        fun said(t: String) = sent.filter { it["t"]!!.jsonPrimitive.content == t }
    }
    private suspend fun person(server: String = PARTY_SERVER, rooms: Boolean = false): Triple<Store, Device, Together> {
        val d = Device(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), rooms); val s = Store(d, scope); s.start().join()
        on { s.music.sources.unlisted(Here) }
        val t = if (server == PARTY_SERVER) s.music.together else Together(s, { s.music.player }, server)
        return Triple(s, d, t)
    }
    /** What the room tells: [songs] by who added each, "now" the one at [at] since [ago] ms. */
    private fun room(you: String, host: String, songs: List<Pair<Song, String>>, at: Int?, ago: Long = 10_000, playing: Boolean = true, everyone: Boolean = false, queue: Boolean = true) = buildJsonObject {
        put("t", "room"); put("kind", "music"); put("you", you); put("host", host); put("everyone", everyone); put("now", at?.let { "${it + 1}" }); put("playing", playing); put("pos", 0.0); put("at", System.currentTimeMillis() - ago)
        put("members", buildJsonArray { for (m in listOf("ann", "ben")) add(buildJsonObject { put("id", m); put("name", m); put("avatar", 1); put("sounds", true); put("lacks", false) }) })
        if (queue) put("queue", buildJsonArray { songs.forEachIndexed { i, (s, by) -> add(buildJsonObject { put("id", "${i + 1}"); put("by", by); put("name", by); put("song", songSaid(s, null)) }) } })
    }.toString()

    @Test fun hostGoesOn() = runBlocking<Unit> {
        val (s, d, t) = person(); val p = s.music.player
        on { p.play(listOf(song("a"), song("b"), song("c")), 1) }; until("it plays") { d.out.opened.size == 1 }; on { d.out.seek(42_000) }; delay(600)
        assertNull(on { t.start() })
        assertEquals("true", d.said("hello").single()["music"]!!.jsonPrimitive.content); assertEquals("key", d.said("hello").single()["hostKey"]!!.jsonPrimitive.content)
        // In the room, its queue is what played here and what was to follow.
        on { d.say(room("ann", "ann", emptyList(), null, playing = false)) }; until("sent") { d.said("add").isNotEmpty() }
        assertEquals(listOf("Song b", "Song c"), d.said("add").single()["songs"]!!.jsonArray.map { it.jsonObject["s"]!!.jsonObject["title"]!!.jsonPrimitive.content })
        on { d.say(room("ann", "ann", listOf(song("b") to "ann", song("c") to "ann"), 0, ago = -1500)) }
        until("the room is told where it is") { d.said("state").isNotEmpty() }
        assertTrue(d.said("state").single()["pos"]!!.jsonPrimitive.double in 41.0..46.0); assertEquals(1, d.out.opened.size, "not begun again"); assertTrue(d.out.playing)
        assertNull(d.out.readied, "what follows is the room's to say")
    }

    @Test fun guestFollows() = runBlocking<Unit> {
        val (s, d, t) = person(); val p = s.music.player
        on { p.play(listOf(song("mine"), song("mine2"))) }; until("plays") { d.out.opened.size == 1 }; on { d.out.seek(9_000) }; delay(600)
        assertNull(on { t.join("k7m 2qx") }); val q = listOf(song("a") to "ann", song("b") to "ben", song("c") to "ann")
        on { d.say(room("ben", "ann", q, 0, ago = 30_000)) }; until("where the others are") { d.out.opened.size == 2 }
        d.out.opened.last().let { (u, at) -> assertEquals("ua", u); assertTrue(abs(at - 30_000) < 2_500, "$at") }
        assertEquals(listOf("a", "b", "c"), p.queue.songs.map { it.id })
        // Neither skips, nor seeks, nor pauses for the rest; adds, and takes out their own.
        on { p.next(); p.seek(5); p.playAt(2); p.remove(2); p.shuffle(); p.repeat() }
        assertTrue(d.said("go").isEmpty() && d.said("state").isEmpty() && d.said("remove").isEmpty()); assertEquals(3, p.queue.songs.size)
        on { p.add(listOf(song("e"))); p.remove(1) }; assertEquals(1, d.said("add").size); assertEquals("2", d.said("remove").single()["id"]!!.jsonPrimitive.content)
        on { p.toggle() }; assertTrue(on { t.held }); assertFalse(d.out.playing); assertTrue(d.said("state").isEmpty())
        on { p.toggle() }; until("back where they are") { d.out.playing }; assertFalse(on { t.held })
        // It ended here: said, and the next comes when the room says.
        on { d.out.events!!.ended() }; until("said") { d.said("ended").isNotEmpty() }; delay(700); assertFalse(on { t.held })
        on { d.say(room("ben", "ann", q, 1, ago = -300, queue = false)) }; until("the next") { d.out.opened.last().first == "ub" }; assertEquals(1, p.queue.at); assertEquals(0, d.out.opened.last().second)
        // Out of it, their own queue is back, paused where it was.
        on { t.leave() }; assertEquals(listOf("mine", "mine2"), p.queue.songs.map { it.id }); assertFalse(p.playing); assertTrue(p.positionMs in 9_000..12_500, "${p.positionMs}"); assertNull(p.together)
        on { p.toggle() }; until("played on") { d.out.opened.last().first == "umine" }; assertTrue(d.out.opened.last().second in 9_000..12_500)
    }

    @Test fun lackingAndSteps() = runBlocking<Unit> {
        val (s, d, t) = person(); val p = s.music.player; on { t.join("K7M2QX") }
        val q = listOf(song("n", "No one has it") to "ann", song("b") to "ben")
        on { d.say(room("ben", "ann", q, 0)) }; until("said that it lacks") { d.said("lacks").isNotEmpty() }; delay(900)
        assertFalse(on { t.held }); assertEquals(0, p.queue.at, "stays with the others"); assertTrue(d.out.opened.isEmpty())
        on { d.say(room("ben", "ann", q, 1, ago = 20_000)) }; until("the next plays") { d.out.opened.singleOrNull()?.first == "ub" }
        // Far off, it goes back to where the others are.
        on { d.out.seek(60_000) }; d.out.sought.clear(); until("in step again", 12_000) { d.out.sought.isNotEmpty() && abs(d.out.positionMs - t.place()) < 900 }
        // The host paused it, and played it on.
        on { d.say(room("ben", "ann", q, 1, playing = false)) }; until("paused with them") { !d.out.playing }; delay(1_800); assertFalse(on { t.held })
        on { d.say(room("ben", "ann", q, 1, ago = 21_000)) }; until("played on with them") { d.out.playing }
        // A call: paused here alone, until they play it.
        on { d.out.pause() }; until("held") { t.held }
    }

    @Test fun onlyAdding() = runBlocking<Unit> {
        val (s, d, t) = person(); val p = s.music.player; on { t.join("K7M2QX", sounds = false) }
        assertEquals("false", d.said("hello").single()["sounds"]!!.jsonPrimitive.content)
        on { d.say(room("ben", "ann", listOf(song("a") to "ann", song("b") to "ann"), 0, ago = 50_000)) }; delay(700)
        assertEquals("a", p.now?.id); assertTrue(p.playing); assertTrue(p.positionMs in 49_000..54_000, "${p.positionMs}"); assertTrue(d.out.opened.isEmpty(), "silent")
        on { t.soundHere(true) }; until("heard here now") { d.out.playing && d.out.opened.single().first == "ua" }
        on { t.soundHere(false) }; assertFalse(d.out.playing)
    }

    @Test fun arranged() = runBlocking<Unit> {
        val (s, d, t) = person(); val p = s.music.player; on { t.join("K7M2QX") }
        on { d.say(room("ann", "ann", "abcde".map { song("$it") to "ann" }, 0)) }; until("its queue") { p.queue.songs.size == 5 }
        suspend fun put(order: String): Pair<String, String> { d.sent.clear(); on { p.arrangeAfter(order.map { song("$it") }) }; return d.said("move").single().let { it["id"]!!.jsonPrimitive.content to it["after"]!!.jsonPrimitive.content } }
        assertEquals("5" to "1", put("ebcd")); assertEquals("2" to "5", put("cdeb")); assertEquals("3" to "1", put("cbde").let { if (it.first == "2") "3" to "1" else it })
        // A file of one's own goes by its name, and plays here from where it is.
        val mine = Song("/music/x.mp3", "Home", OWN_SONGS, "Me", ms = 1000); d.sent.clear(); on { p.add(listOf(mine)) }
        val told = d.said("add").single()["songs"]!!.jsonArray.single(); assertFalse("x.mp3" in told.toString()); val heard = songHeard(told)!!.first
        on { d.say(room("ann", "ann", listOf(heard to "ann"), 0, playing = false)) }; until("the room's queue") { p.queue.songs.singleOrNull()?.key == mine.key }
    }

    /** PARTY_E2E=http://127.0.0.1:8799 with the room service running there: two devices, one queue. */
    @Test fun rooms() = runBlocking<Unit> {
        val server = System.getenv("PARTY_E2E") ?: return@runBlocking
        val (a, da, ta) = person(server, true); val (b, db, tb) = person(server, true); val pa = a.music.player; val pb = b.music.player
        assertNull(on { ta.start() }); until("in") { ta.room?.isHost == true }
        // Not for an app that knows no music, nor for a watch party.
        assertEquals("music", on { PartyClient.kind(da, ta.code!!, server) }); assertEquals(404, on { da.send("$server/v1/rooms/${ta.code}", emptyMap(), null, null) }.code)
        on { pa.add(listOf(song("a"), song("b"))) }; until("the first begins") { da.out.opened.size == 1 }
        assertNull(on { tb.join(ta.code!!) }); until("Ben hears it") { db.out.playing && db.out.opened.size == 1 }
        delay(2_500); assertTrue(abs(da.out.positionMs - db.out.positionMs) < 700, "${da.out.positionMs} ${db.out.positionMs}")
        on { pb.add(listOf(song("c"))) }; until("both have it") { pa.queue.songs.size == 3 && pb.queue.songs.size == 3 }; assertEquals(ta.room!!.members.first { it.id != ta.room!!.you }.id, ta.room!!.queue[2].by)
        on { pa.next() }; until("both on") { da.out.opened.last().first == "ub" && db.out.opened.last().first == "ub" }
        on { da.out.events!!.ended(); db.out.events!!.ended() }; until("the last") { da.out.opened.last().first == "uc" && db.out.opened.last().first == "uc" }
        on { pa.toggle() }; until("both paused") { !da.out.playing && !db.out.playing }
        on { ta.kick(ta.room!!.members.first { it.id != ta.room!!.you }.id) }; until("out") { !tb.active }; assertNotNull(tb.problem)
        on { ta.leave() }
    }
}
