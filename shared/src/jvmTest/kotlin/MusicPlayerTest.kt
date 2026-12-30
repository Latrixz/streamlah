package com.streamlah

import kotlinx.coroutines.*
import kotlin.test.*

/** The player while a song is still being looked for: what is shown is what is heard. */
class MusicPlayerTest {
    private class Out : AudioOut {
        override var events: AudioEvents? = null
        val opened = mutableListOf<Pair<String, Long>>(); var pos = 0L; var going = false; var readied: String? = null
        override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) { opened += s.url to startMs; pos = startMs; going = true }
        override fun follow(s: MusicStream?, about: NowPlaying?) { readied = s?.url }
        override fun play() { going = true }; override fun pause() { going = false }; override fun seek(ms: Long) { pos = ms }; override fun stop() { going = false }
        override val positionMs get() = pos; override val durationMs get() = 200_000L; override val playing get() = going; override val buffering = false
        override fun show(n: NowPlaying?) {}
        var kind: SoundIs? = null; override val sound get() = kind; var loud = 1f; override fun volume(v: Float) { loud = v }
    }
    /** Answers at once for the first song; for the others when [found] says, or not at all. */
    private class Slow : MusicSource {
        override val id = "slow"; override val name = "Slow"; val found = (0..3).associate { "$it" to CompletableDeferred<Boolean>() }
        override suspend fun home() = emptyList<MusicShelf>(); override suspend fun search(query: String) = MusicFound()
        override suspend fun page(item: MusicItem) = throw MusicError("")
        override suspend fun stream(t: Song) = if (t.id == "0" || found.getValue(t.id).await()) MusicStream("u" + t.id) else throw MusicError("None has it")
    }
    private var time = 0L
    private fun run(f: suspend CoroutineScope.(MusicPlayer, Out, Slow) -> Unit) = runBlocking {
        val out = Out(); val slow = Slow(); val inside = CoroutineScope(coroutineContext + Job())
        val p = MusicPlayer(inside, { out }, { slow }, { null }, {}, {}, clock = { time })
        p.play((0..3).map { Song("$it", "Song $it", "slow", ms = 200_000) }); delay(300)
        assertEquals(listOf("u0" to 0L), out.opened.toList()); assertTrue(out.going); out.pos = 50_000; delay(300); assertEquals(50_000, p.positionMs)
        try { f(p, out, slow) } finally { inside.cancel() }
    }

    /** Next: the old song is silent at once, its place and its end say nothing of the new one, which plays when it is found. */
    @Test fun oldOneSilentAtOnce() = run { p, out, slow ->
        p.next(); assertFalse(out.going); assertNull(out.readied)
        delay(600); assertEquals("1", p.now?.id); assertTrue(p.playing); assertTrue(p.buffering); assertEquals(0, p.positionMs)
        out.events!!.ended(); out.events!!.followed(); out.events!!.failed(null); delay(100); assertEquals("1", p.now?.id); assertNull(p.failed)
        slow.found.getValue("1").complete(true); delay(400); assertEquals("u1" to 0L, out.opened.last()); assertTrue(out.going); assertFalse(p.buffering)
    }
    /** Paused, played and sought while it is looked for: the old one stays silent, the new one comes so. */
    @Test fun pressedMeanwhile() = run { p, out, slow ->
        p.next(); p.pause(); p.resume(); assertFalse(out.going); p.seek(30_000); p.pause(); delay(300); assertFalse(p.playing)
        slow.found.getValue("1").complete(true); delay(300); assertEquals("u1" to 30_000L, out.opened.last()); assertFalse(out.going); assertFalse(p.playing)
        p.resume(); assertTrue(out.going)
    }
    /** Pressed on past it: only the last one chosen plays. */
    @Test fun lastOnePlays() = run { p, out, slow ->
        p.next(); p.next(); p.next(); slow.found.values.forEach { it.complete(true) }; delay(300)
        assertEquals(listOf("u0", "u3"), out.opened.map { it.first }); assertEquals("3", p.now?.id)
    }
    /** None has it, nor those after it: nothing sounds, the old one neither; Play looks again. */
    @Test fun notFound() = run { p, out, slow ->
        slow.found.values.forEach { it.complete(false) }; p.next(); delay(600)
        assertFalse(out.going); assertFalse(p.playing); assertFalse(p.buffering); assertEquals("None has it", p.failed)
        p.resume(); assertFalse(out.going); delay(200); assertEquals(1, out.opened.size)
    }
    /** The sleep timer pauses at its time; turned off it doesn't; at the end of the song nothing follows. */
    @Test fun sleeps() = run { p, out, _ ->
        p.sleep(15); time = 14 * 60_000L; delay(400); assertTrue(p.playing); assertNotNull(p.sleepAt)
        time = 15 * 60_000L; delay(400); assertFalse(p.playing); assertFalse(out.going); assertNull(p.sleepAt)
        p.resume(); p.sleep(15); p.sleep(null); time = 60 * 60_000L; delay(400); assertTrue(p.playing)
        p.sleep(0); assertTrue(p.holdAfter); assertNull(p.sleepAt); p.sleep(30); assertFalse(p.holdAfter); assertNotNull(p.sleepAt)
        p.stop(); assertNull(p.sleepAt)
    }
    /** What the sound is: said once for a song, not changed at each moment's bits; gone with the song. How loud goes to the player. */
    @Test fun soundSaid() = run { p, out, slow ->
        out.kind = SoundIs("mp3", 320_000, 44_100); delay(400); assertEquals("MP3 · 320 kbps", p.sound?.said()); assertEquals("MP3 · 320 kbps · 44.1 kHz", p.sound?.said(true))
        out.kind = SoundIs("mp3", 127_000, 44_100); delay(400); assertEquals(320_000, p.sound?.bits)
        p.next(); assertNull(p.sound); slow.found.getValue("1").complete(true); delay(300)
        assertEquals("FLAC · 96 kHz", SoundIs("flac", 2_100_000, 96_000).said()); assertEquals("AAC · 256 kbps", SoundIs("audio/mp4a-latm", 256_000).said()); assertEquals("Opus · 48 kHz", SoundIs("opus", 0, 48_000).said())
        p.volume(.4f); assertEquals(.4f, out.loud); p.volume(3f); assertEquals(1f, p.volume)
    }
    /** The songs still to come in another order: the one playing stays, what was added meanwhile stays at the end, what went isn't back. */
    @Test fun arranged() = run { p, _, _ ->
        fun ids() = p.queue.songs.map { it.id }
        val was = p.queue.songs.drop(1); p.arrangeAfter(was.reversed()); assertEquals(listOf("0", "3", "2", "1"), ids()); assertEquals("0", p.now?.id)
        val order = p.queue.songs.drop(1).reversed(); p.add(listOf(Song("0", "Song 0", "slow"))); p.remove(1); p.arrangeAfter(order)
        assertEquals(listOf("0", "1", "2", "0"), ids())
        // Cleared: shuffling on and off doesn't bring them back.
        p.shuffle(); p.clearAfter(); assertEquals(listOf("0"), ids()); p.shuffle(); assertEquals(listOf("0"), ids()); assertTrue(p.playing)
    }
}
