package com.streamlah

import kotlinx.coroutines.*
import kotlin.math.*
import kotlin.test.*

/** How songs follow each other: one blended into the next by two players as one ([BlendedOut]), the silence at an end passed over, all about as loud. */
class MusicFlowTest {
    /** A player whose place goes on only as it is told. */
    private class Out(val name: String, val log: MutableList<String>) : AudioOut {
        override var events: AudioEvents? = null
        var pos = 0L; var long = 200_000L; var going = false; var loud = 1f; var now: String? = null; var after: String? = null; var leads = true; var fails = false; var flow = MusicFlow(); var shaped: SongSound? = null
        override var quiet = false
        override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) { now = s.url; pos = startMs; going = true; after = null; log += "$name opens ${s.url}" }
        override fun ready(s: MusicStream, about: NowPlaying?) { now = s.url; pos = 0; going = false; log += "$name readies ${s.url}"; if (fails) events?.failed(null) }
        override fun follow(s: MusicStream?, about: NowPlaying?) { after = s?.url }
        override fun hop() { log += "$name hops"; now = after; after = null; pos = 0; events?.followed() }
        override fun rest() { going = false; log += "$name rests" }
        override fun lead(on: Boolean) { leads = on }
        override fun play() { going = true }; override fun pause() { going = false }; override fun seek(ms: Long) { pos = ms }; override fun stop() { going = false; now = null }
        override val positionMs get() = pos; override val durationMs get() = long; override val playing get() = going; override val buffering = false
        override fun show(n: NowPlaying?) {}; override fun volume(v: Float) { loud = v }; override fun flow(f: MusicFlow) { flow = f }; override fun shape(s: SongSound?) { shaped = s }
    }
    private class Ready : MusicSource {
        override val id = "s"; override val name = "S"
        override suspend fun home() = emptyList<MusicShelf>(); override suspend fun search(query: String) = MusicFound()
        override suspend fun page(item: MusicItem) = throw MusicError(""); override suspend fun stream(t: Song) = MusicStream("u" + t.id)
    }
    private fun run(flow: MusicFlow, songs: List<Song> = (0..3).map { Song("$it", "Song $it", "s", ms = 200_000) }, f: suspend CoroutineScope.(MusicPlayer, Out, () -> Out?, MutableList<String>) -> Unit) = runBlocking {
        val log = mutableListOf<String>(); val a = Out("A", log); var b: Out? = null; val inside = CoroutineScope(coroutineContext + Job()); val from = Ready()
        val p = MusicPlayer(inside, { a }, { from }, { null }, {}, {}, beside = { Out("B", log).also { b = it } }); p.flowOf = { flow }
        p.play(songs); delay(250); assertEquals("u0", a.now)
        try { f(p, a, { b }, log) } finally { inside.cancel() }
    }

    /** As it always was: the next waits in the one player, and the other is never made. */
    @Test fun withoutIt() = run(MusicFlow()) { p, a, b, _ -> assertEquals("u1", a.after); a.pos = 199_900; delay(250); assertNull(b()); a.now = "u1"; a.events!!.followed(); delay(150); assertEquals("1", p.now?.id); assertEquals("u2", a.after) }

    /** Readied a while before, then the two cross: the new one leads, comes up as the old goes down, and the old one is put by. */
    @Test fun blends() = run(MusicFlow(blend = 2)) { p, a, b, log ->
        assertNull(a.after); p.volume(.8f); a.pos = 150_000; delay(250); assertTrue(log.none { it.startsWith("B") })
        a.pos = 190_000; delay(250); val o = b()!!; assertEquals("u1", o.now); assertFalse(o.going); assertEquals(0f, o.loud); assertEquals("0", p.now?.id); assertFalse(o.leads)
        a.pos = 198_200; delay(700); assertTrue(o.going); assertTrue(a.going, "Both are heard"); assertTrue(o.leads); assertFalse(a.leads); assertEquals("1", p.now?.id)
        assertTrue(o.loud in .05f..0.79f && a.loud in .05f.. .79f, "${o.loud} and ${a.loud}")
        delay(2_300); assertFalse(a.going); assertEquals(.8f, o.loud); assertTrue(o.going); assertEquals(.8f, a.loud)
        // And back to the first for the one after.
        o.pos = 190_000; delay(250); assertEquals("u2", a.now); o.pos = 199_000; delay(300); assertEquals("2", p.now?.id); assertTrue(a.going && a.leads)
    }
    /** Paused or moved in the middle of it: only the new one is there. */
    @Test fun pausedMeanwhile() = run(MusicFlow(blend = 4)) { p, a, b, _ -> a.pos = 190_000; delay(250); a.pos = 196_500; delay(400); assertEquals("1", p.now?.id); p.pause(); assertFalse(a.going); assertFalse(b()!!.going); assertEquals(1f, b()!!.loud); p.resume(); assertTrue(b()!!.going); assertFalse(a.going) }
    /** Another song chosen: what was readied is put by, and never heard. */
    @Test fun another() = run(MusicFlow(blend = 4)) { p, a, b, log -> a.pos = 190_000; delay(250); assertEquals("u1", b()!!.now); p.playAt(3); delay(250); assertEquals("u3", a.now); assertTrue("B rests" in log); assertFalse(b()!!.going); assertEquals("3", p.now?.id) }
    /** The next can't be readied beside: it follows as ever. */
    @Test fun spareFails() = run(MusicFlow(blend = 2)) { _, a, b, _ -> a.pos = 150_000; delay(150); b(); a.pos = 184_000; val made = b(); made?.fails = true; delay(250); if (made == null) { b()!!.events!!.failed(null); delay(150) }; assertEquals("u1", a.after); assertTrue(a.going) }
    /** It ends before its time was known rightly: the next is there at once. */
    @Test fun endsEarly() = run(MusicFlow(blend = 2)) { p, a, b, _ -> a.pos = 190_000; delay(250); a.going = false; a.events!!.ended(); delay(150); assertEquals("1", p.now?.id); assertTrue(b()!!.going); assertEquals(1f, b()!!.loud) }
    /** An album's songs run on without one; so too a station or a book's parts ([MusicTones.flowFor]). */
    @Test fun albums() = run(MusicFlow(blend = 5), (0..2).map { Song("$it", "Song $it", "s", album = if (it < 2) "One" else "Two", ms = 200_000) }) { _, a, b, _ -> assertEquals("u1", a.after); a.pos = 199_000; delay(250); assertNull(b()); a.now = "u1"; a.pos = 0; a.events!!.followed(); delay(200); assertNull(a.after) }
    /** Gone quiet near its end, it goes on; quiet in its middle, it doesn't. */
    @Test fun quietEnd() = run(MusicFlow(trim = true)) { p, a, _, log -> assertTrue(a.flow.trim); a.quiet = true; a.pos = 100_000; delay(250); assertTrue(log.none { "hops" in it }); a.pos = 190_000; delay(250); assertEquals(1, log.count { "hops" in it }); assertEquals("1", p.now?.id); delay(300); assertEquals("1", p.now?.id) }
    /** The sound and how loud it is reach the one coming too. */
    @Test fun sounds() = run(MusicFlow(blend = 2, even = true)) { p, a, b, _ -> val s = SongSound(pitch = 3); p.soundOf = { s }; p.reshape(); a.pos = 190_000; delay(250); assertEquals(s, b()!!.shaped); assertTrue(b()!!.flow.even) }

    /** A quiet song and a loud one come out about alike; what is soft within one stays softer; near silence is left. */
    @Test fun level() {
        val rate = 48_000; fun tone(db: Double, secs: Int) = FloatArray(rate * secs * 2) { (10.0.pow(db / 20) * sqrt(2.0) * sin(2 * PI * 440 * (it / 2) / rate)).toFloat() }
        fun rms(x: FloatArray, from: Int, to: Int) = 20 * log10(sqrt((from * 2 until to * 2).sumOf { (x[it] * x[it]).toDouble() } / (to - from) / 2))
        fun through(x: FloatArray) = x.copyOf().also { y -> val l = SongLevel(rate, 2); var i = 0; while (i < y.size) { val b = y.copyOfRange(i, min(i + 1920, y.size)); l.run(b, b.size / 2); b.copyInto(y, i); i += b.size } }
        val quiet = through(tone(-30.0, 8)); val loud = through(tone(-9.0, 8)); val a = rms(quiet, rate * 5, rate * 8); val b = rms(loud, rate * 5, rate * 8)
        assertTrue(abs(a - b) < 2, "$a and $b"); assertTrue(loud.all { abs(it) <= .98f })
        val both = through(tone(-14.0, 6) + tone(-26.0, 1)); val fell = rms(both, rate * 5, rate * 6) - rms(both, rate * 6, rate * 7); assertTrue(fell > 7, "Only $fell softer")
        assertTrue(rms(through(tone(-80.0, 3)), rate, rate * 3) < -75)
    }
    @Test fun path() { assertEquals("", mpvPath(MusicFlow(), SongSound())); assertEquals("", mpvPath(MusicFlow(blend = 5), null)); val all = mpvPath(MusicFlow(even = true, trim = true), SongSound(side = 50)); assertTrue(all.startsWith("@quiet:lavfi=[silencedetect") && ",@even:lavfi=[dynaudnorm" in all && ",lavfi=graph=%" in all, all) }
    @Test fun quality() { val l = listOf(320, 192, 128, 96); assertEquals(listOf(320, 128, 96), SoundQuality.entries.map { it.of(l) }); assertEquals(listOf(1, 1, 1), SoundQuality.entries.map { it.of(listOf(1)) }); assertNull(SoundQuality.Saver.of(emptyList<Int>())) }

    /** A song of silence and notes: each part its seconds and its loudness in dB, null for none. */
    private fun song(name: String, vararg parts: Pair<Double, Double?>): MusicStream {
        val rate = 48_000; val x = parts.flatMap { (s, db) -> List((s * rate).toInt()) { if (db == null) 0f else (10.0.pow(db / 20) * sin(2 * PI * 440 * it / rate)).toFloat() } }
        val b = java.nio.ByteBuffer.allocate(44 + x.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + x.size * 4).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(x.size * 4)
        x.forEach { v -> repeat(2) { b.putShort((v * 32000).toInt().toShort()) } }
        return MusicStream(java.io.File("/tmp/sl-sound").apply { mkdirs() }.resolve("$name.wav").apply { writeBytes(b.array()) }.path)
    }
    private val about = NowPlaying("", null, null, null, 0, 0, false, false, false, false)
    private fun mpv() = MpvAudio({ JvmMpv.make()!!.also { it.option("ao", "null") } }, "test", null)
    private suspend fun until(ms: Long, what: String, ok: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!ok()) { assertTrue(System.currentTimeMillis() < end, what); delay(20) } }

    /** Silence, as mpv itself hears it: at an end, not between notes that go on, nor in the song that follows one that ended in it. MPV_SOUND as [MusicSoundTest]'s. */
    @Test fun quietThroughMpv() { System.setProperty("streamlah.native", System.getenv("MPV_SOUND") ?: return); runBlocking {
        for (kind in listOf(null, SongSound(effect = "Slowed"), SongSound(bands = SoundPreset.Bass.bands.toList()))) {
            val m = mpv(); m.flow(MusicFlow(trim = true, even = kind == null)); m.shape(kind); m.open(song("ends", 1.5 to -20.0, 1.5 to null, 1.5 to -20.0, 6.0 to null), 0, false, about); m.follow(song("after", 5.0 to -20.0), about)
            until(6_000, "Begins") { m.positionMs > 300 }; assertFalse(m.quiet); if (kind != null) { until(6_000, "The silence in its middle") { m.quiet }; assertTrue(m.positionMs in 1_700..3_200, "${m.positionMs}") }; until(6_000, "Notes again") { m.positionMs > 3_600 }; assertFalse(m.quiet, "$kind")
            if (kind == null) { val was = m.positionMs; m.shape(SongSound(pitch = 2)); val at = System.currentTimeMillis(); until(4_000, "Changed while it is evened out: it stays at $was") { m.positionMs - was > 300 }; println("Goes on ${System.currentTimeMillis() - at} ms after a change"); assertTrue(m.positionMs - was < 2_000) }
            until(7_000, "Its end") { m.quiet }; assertTrue(m.positionMs in 4_750..6_700, "$kind: ${m.positionMs}")
            var on = false; m.events = object : AudioEvents { override fun followed() { on = true }; override fun ended() {}; override fun failed(why: String?) {}; override fun remote(r: Remote) {} }
            m.hop(); until(4_000, "On to the next") { on && m.positionMs in 400..4_000 }; repeat(8) { assertFalse(m.quiet, "In the next, at ${m.positionMs}"); delay(200) }; m.stop()
        }
    } }
    /** Two real players as one: a song's end goes into the next one's beginning. */
    @Test fun blendsThroughMpv() { System.setProperty("streamlah.native", System.getenv("MPV_SOUND") ?: return); val at = List(3) { song("blend$it", 12.0 to -30.0) }; val first = mpv()
        val from = object : MusicSource { override val id = "s"; override val name = "S"; override suspend fun home() = emptyList<MusicShelf>(); override suspend fun search(query: String) = MusicFound(); override suspend fun page(item: MusicItem) = throw MusicError(""); override suspend fun stream(t: Song) = at[t.id.toInt()] }
        runBlocking { var second: MpvAudio? = null; val inside = CoroutineScope(coroutineContext + Job()); val p = MusicPlayer(inside, { first }, { from }, { null }, {}, {}, beside = { first.beside().also { second = it } }); p.flowOf = { MusicFlow(blend = 2) }
            try { p.play(List(3) { Song("$it", "Song $it", "s", ms = 12_000) }); until(8_000, "Begins") { first.positionMs > 500 }; until(12_000, "The next is ready") { second != null && second!!.durationMs > 0 }; assertFalse(second!!.playing)
                until(14_000, "The next") { p.now?.id == "1" }; until(1_500, "Both") { first.playing && second!!.playing && second!!.positionMs > 200 }; until(4_000, "The first put by") { !first.playing }; assertTrue(second!!.positionMs in 1_200..3_500, "${second!!.positionMs}")
                until(16_000, "And back") { p.now?.id == "2" && first.playing }
            } finally { inside.cancel(); first.stop(); second?.stop() } }
    }
}
