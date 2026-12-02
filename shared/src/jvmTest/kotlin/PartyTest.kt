package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.math.abs
import kotlin.test.*

class PartyTest {
    @Test fun codes() {
        assertEquals("ABC234", partyCode(" abc-234 ")); assertEquals("ABC234", partyCode(partyLink("ABC234"))); assertNull(partyCode("ABC123O")); assertNull(partyCode("ABCO23")); assertEquals("ABC 234", prettyParty("ABC234"))
        val m = PartyMedia("The Show (2024)", "Kisskh Asia", "https://k/1", "cs3data:x", 2024, season = null, episode = 3)
        assertEquals("theshow|1x3", m.key); assertEquals(m, PartyMedia.of(m.json())); assertEquals("theshow|movie", m.copy(movie = true).key)
        for (bad in listOf("file:///sdcard/a", "/etc/x", "magnet:?x", "content://x", "C:\\a")) { assertNull(PartyMedia.of(m.copy(itemUrl = bad).json())); assertNull(PartyMedia.of(m.copy(videoUrl = bad).json())) }
    }
    @Test fun follows() {
        val f = PartyFollow(); fun s(at: Double, target: Double, running: Boolean = true, playing: Boolean = true, speed: Float = 1f, now: Long, loading: Boolean = false) = f.step(PartyLocal(at, playing, loading, speed = speed), target, running, now)
        assertEquals(PartyStep.none, s(10.0, 10.1, now = 0)); assertEquals(PartyStep.none, s(10.0, 10.0, loading = true, now = 1))
        // A little behind for a while: a touch faster, then even again.
        repeat(2) { assertEquals(PartyStep.none, s(10.0, 11.0, now = 10)) }; assertEquals(PartyFollow.FASTER, s(10.0, 11.0, now = 20).speed); assertEquals(PartyStep.none, s(10.5, 11.0, speed = 1.0800000429f, now = 30)); assertEquals(1f, s(10.9, 11.0, speed = 1.08f, now = 40).speed)
        // Far behind it jumps, a little further than it must, and then rests; ahead it waits.
        val j = s(10.0, 60.0, now = 100); assertTrue(j.seekTo!! > 60); assertNull(s(11.0, 60.0, now = 2000).seekTo); assertNotNull(s(11.0, 60.0, now = 8000).seekTo)
        assertEquals(false, s(65.0, 60.0, now = 20_000).play); assertNull(s(62.0, 61.0, playing = false, now = 21_000).play); assertEquals(true, s(62.0, 62.0, playing = false, now = 22_000).play)
        // Held: on the same picture.
        assertEquals(false, s(62.0, 62.0, running = false, now = 23_000).play); assertEquals(70.0, s(62.0, 70.0, running = false, playing = false, now = 40_000).seekTo)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    /** A player with a clock of its own. */
    private class Sim(var m: PartyMedia?, var length: Double = 1400.0, val now: () -> Long) : PartyPlayer {
        var at = 0.0; var on = true; var since = now(); var rate = 1f; var loadingUntil = 0L; var opened = ArrayList<PartyMedia>(); var tries = 0; var others = ArrayList<Double>(); var fg = true; lateinit var party: Party; var jumps = 0
        fun pos(): Double { val t = now(); if (on && t > loadingUntil) at += (t - maxOf(since, loadingUntil)) / 1000.0 * rate; since = t; return at }
        override val media get() = m
        override val local: PartyLocal get() { val p = pos(); return PartyLocal(p, on, now() < loadingUntil, speed = rate) }
        override val foreground get() = fg
        override val cut get() = PartyCut("s", length)
        override fun attempt(wanted: PartyCut): Boolean { tries++; if (others.isEmpty()) return false; length = others.removeAt(0); loadingUntil = now() + 300; return true }
        override fun play(on: Boolean) { pos(); this.on = on; party.playingChanged(on) }
        override fun seek(seconds: Double) { pos(); at = seconds; jumps++; loadingUntil = now() + 200; party.seekBegan(seconds) }
        override fun speed(to: Float) { pos(); rate = to }
        override fun open(m: PartyMedia): Boolean { if (normalTitle(m.title) != normalTitle(this.m!!.title)) return false; opened += m; this.m = m; pos(); at = 0.0; loadingUntil = now() + 300; party.mediaChanged(); return true }
        fun viewer(f: () -> Unit) = f()
    }
    /** PARTY_E2E=http://127.0.0.1:8799 with the room service running there (wrangler dev of party-worker). */
    @Test fun room() = runBlocking<Unit> {
        val server = System.getenv("PARTY_E2E") ?: return@runBlocking
        val files = HashMap<String, String>()
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope); val p = object : Platform by real { override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text } }
        suspend fun <T> on(f: suspend () -> T) = withContext(scope.coroutineContext) { f() }
        suspend fun until(what: String, ms: Long = 8000, f: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!on { f() }) { if (System.currentTimeMillis() > end) fail("not: $what"); delay(50) } }
        val m1 = PartyMedia("Show", "Kisskh Asia", "https://k/1", token("1"), episode = 1); val m2 = m1.copy(videoUrl = token("2"), episode = 2)
        val a = Party(p, scope, server); val b = Party(p, scope, server); val c = Party(p, scope, server)
        val pa = Sim(m1, now = p::now); val pb = Sim(m1.copy(source = "Other", videoUrl = token("o1")), 1401.0, now = p::now); pa.party = a; pb.party = b
        assertEquals(PartyProblem.Unknown.words, on { b.join("ZZZZZZ", "Bo", 2) })
        assertNull(on { a.start("Ann", 20) }); on { pa.at = 100.0; a.attach(pa); a.playingChanged(true) }
        until("the room has it") { a.room?.media?.key == m1.key && a.room?.isHost == true }
        // Joins from another source, catches up, and isn't waited for.
        var asked: PartyMedia? = null; on { b.opener = { asked = it; b.attach(pb); b.playingChanged(true) } }
        assertNull(on { b.join(prettyParty(a.code!!), "Bo", 33) }); until("asked to open") { asked?.key == m1.key }
        until("in step") { abs(pa.local.position - pb.local.position) < .6 && pb.on && b.room?.me?.ready == true }
        assertTrue(on { b.followsOnly }); assertEquals(setOf("Ann", "Bo"), on { a.room!!.members.map { it.name }.toSet() }); assertEquals(33, on { a.room!!.members.first { it.name == "Bo" }.avatar })
        // The host pauses, jumps and plays; a guest's own pause is undone.
        on { pa.play(false) }; until("paused") { !pb.on }; on { pa.seek(500.0) }; until("jumped") { abs(pb.local.position - 500) < 1 }; on { pa.play(true) }; until("plays") { pb.on && abs(pa.local.position - pb.local.position) < .7 }
        on { pb.play(false) }; until("undone") { pb.on }; on { assertTrue(pa.on) }
        // Given the controls, a guest has them.
        on { a.everyone(true) }; until("given") { !b.followsOnly }; delay(2500); on { pb.play(false) }; until("theirs") { !pa.on }; on { pb.play(true) }; until("plays again") { pa.on && pb.on }; on { a.everyone(false) }; until("taken") { b.followsOnly }
        // One stalls: the other waits, and both go on together.
        delay(1500); on { pb.loadingUntil = p.now() + 7000 }; until("waits", 7000) { a.room!!.waiting.isNotEmpty() && !pa.on }; until("goes on", 9000) { pa.on && pb.on && a.room!!.waiting.isEmpty() }; until("together") { abs(pa.local.position - pb.local.position) < .8 }
        // The next episode, for all.
        on { pa.m = m2; pa.at = 0.0; pa.loadingUntil = p.now() + 300; a.mediaChanged() }; until("followed") { pb.opened.any { it.key == m2.key } }; until("both on it") { abs(pa.local.position - pb.local.position) < .8 && b.room?.me?.ready == true }
        // Words and faces.
        val got = ArrayList<String>(); val faces = ArrayList<String>(); val j1 = scope.launch { b.chats.collect { got += it.text } }; val j2 = scope.launch { b.reacted.collect { faces += it.second } }
        on { a.say("  好看 so good  "); a.react("🔥"); a.react("🍕") }; until("heard") { "好看 so good" in got && "🔥" in faces }; assertEquals(listOf("🔥"), faces.toList())
        on { b.mute(b.room!!.host!!, true) }; assertTrue(on { b.log.isEmpty() }); on { b.mute(b.room!!.host!!, false) }; assertEquals(1, on { b.log.size })
        // Late, and to someone else's hands when the host goes.
        on { c.opener = {} }; assertNull(on { c.join(a.code!!, "", 0) }); until("late chat") { c.log.size == 1 }; until("named") { c.room?.members?.any { it.name.startsWith("Guest") } == true }
        // A different version: other links are tried, then told.
        on { pa.length = 1500.0 }; on { pb.others = arrayListOf(1300.0, 1500.5) }; until("found the same", 15_000) { pb.length == 1500.5 }; until("settled") { !b.matching && b.otherCut == null }
        on { pa.length = 1700.0 }; until("another version", 12_000) { b.otherCut != null }
        // Away from the player nobody waits, and the rest have the controls.
        on { a.detach(pa) }; until("idle") { b.room!!.hostIdle && !b.followsOnly }; on { a.attach(pa) }; until("back") { !b.room!!.hostIdle }
        assertNotNull(on { a.recall() })
        on { a.leave() }; until("another host", 70_000) { b.room?.isHost == true || c.room?.isHost == true }
        on { b.leave(); c.leave() }; delay(300); assertNull(on { b.recall() }); j1.cancel(); j2.cancel()
        println("PARTY ok, jumps a=${pa.jumps} b=${pb.jumps}")
    }
}
