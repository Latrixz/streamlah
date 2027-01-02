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
    private var time = 0L; private val heard = mutableListOf<Long>()
    private fun run(f: suspend CoroutineScope.(MusicPlayer, Out, Slow) -> Unit) = runBlocking {
        val out = Out(); val slow = Slow(); val inside = CoroutineScope(coroutineContext + Job())
        val p = MusicPlayer(inside, { out }, { slow }, { null }, {}, {}, clock = { time }, heard = { heard += it })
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
    /** Time heard goes by the clock while sound plays: not while the next is looked for, paused, nor by a seek; told of with 0 as it rests. */
    @Test fun timeHeard() = run { p, _, slow ->
        heard.clear(); time += 2_000; delay(400); assertEquals(2_000, heard.sum())
        p.seek(150_000); delay(300); assertEquals(2_000, heard.sum())
        p.pause(); delay(300); assertEquals(0L, heard.last()); time += 4_000; delay(300); assertEquals(2_000, heard.sum())
        p.resume(); delay(300); time += 1_000; delay(300); assertEquals(3_000, heard.sum())
        p.next(); delay(300); time += 4_000; delay(300); assertEquals(3_000, heard.sum())
        slow.found.getValue("1").complete(true); delay(600); time += 1_500; delay(300); assertEquals(4_500, heard.sum())
        p.stop(); assertEquals(0L, heard.last())
    }
    /** Its address breaks in the middle: asked for again and on from there, once; broken again at once it goes on to the next. Heard on for a while, it may be asked for again. */
    @Test fun brokenMidway() = run { p, out, slow ->
        out.pos = 0; out.events!!.failed(null); delay(300)
        assertEquals(listOf("u0" to 0L, "u0" to 50_000L), out.opened.toList()); assertNull(p.failed); assertEquals("0", p.now?.id); assertTrue(p.playing)
        out.pos = 70_000; delay(400); out.events!!.failed(null); delay(300); assertEquals("u0" to 70_000L, out.opened.last()); assertEquals(3, out.opened.size)
        slow.found.getValue("1").complete(true); out.events!!.failed(null); delay(400); assertEquals("u1" to 0L, out.opened.last()); assertEquals("1", p.now?.id)
    }
    /** Broken while paused: a new address, and still paused. */
    @Test fun brokenPaused() = run { p, out, _ ->
        p.pause(); delay(300); out.events!!.failed(null); delay(300)
        assertEquals("u0" to 50_000L, out.opened.last()); assertFalse(out.going); assertFalse(p.playing); assertNull(p.failed)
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

    /** A radio: the song goes on, others follow; one that no source has is passed over unsaid, before its turn and in it; more are asked for as it runs low. Something else played ends it. */
    @Test fun radio() = runBlocking {
        val out = Out(); val said = mutableListOf<String>(); var low = 0; val inside = CoroutineScope(coroutineContext + Job())
        val has = object : MusicSource { override val id = "any"; override val name = "Any"; override suspend fun home() = emptyList<MusicShelf>(); override suspend fun search(query: String) = MusicFound(); override suspend fun page(item: MusicItem) = throw MusicError("")
            override suspend fun stream(t: Song) = if ("no" in t.id) throw SongNotFound("none") else MusicStream("u" + t.id) }
        val p = MusicPlayer(inside, { out }, { has }, { null }, {}, { said += it }); p.onLow = { low++ }
        fun s(id: String) = Song(id, id, DeezerSongs.ID, "A")
        val first = Song("0", "Zero", "slow")
        p.play(listOf(first, s("x"), s("y"))); delay(200); p.radio(first, listOf("no1", "no2", "1", "2", "no3", "3", "4", "5", "6", "7").map(::s)); delay(300)
        assertEquals("0", p.now?.id); assertEquals(listOf("u0"), out.opened.map { it.first }); assertEquals("u1", out.readied); assertEquals(listOf("0", "1", "2"), p.queue.songs.take(3).map { it.id }); assertEquals(first, p.queue.radio); assertEquals(0, low)
        // Pressed on before its turn was looked at.
        p.next(); p.next(); p.next(); delay(400); assertEquals("3", p.now?.id); assertTrue(said.isEmpty()); assertTrue(low > 0)
        p.play(listOf(first)); assertNull(p.queue.radio); inside.cancel()
    }

    private fun like(id: String) = Song(id, id, DeezerSongs.ID, "A")
    /** A player whose [found] are like any last song, told when the test says so. */
    private fun goingOn(found: List<Song>, f: suspend CoroutineScope.(MusicPlayer, Out, CompletableDeferred<Unit>, () -> Int, List<String>) -> Unit) = runBlocking {
        val out = Out(); val said = mutableListOf<String>(); val inside = CoroutineScope(coroutineContext + Job()); val answer = CompletableDeferred<Unit>(); var asked = 0; var look: Job? = null
        val has = object : MusicSource { override val id = "any"; override val name = "Any"; override suspend fun home() = emptyList<MusicShelf>(); override suspend fun search(query: String) = MusicFound(); override suspend fun page(item: MusicItem) = throw MusicError("")
            override suspend fun stream(t: Song) = if ("no" in t.id) throw SongNotFound("none") else MusicStream("u" + t.id) }
        val p = MusicPlayer(inside, { out }, { has }, { null }, {}, { said += it })
        p.onLast = { if (look?.isActive != true) { asked++; val s = p.now!!; look = inside.launch { answer.await(); p.goesOn(s, found) } } }; p.looking = { look?.isActive == true }
        try { f(p, out, answer, { asked }, said) } finally { inside.cancel() }
    }
    private val album = listOf(Song("a", "a", "any"), Song("b", "b", "any"))
    private val MusicPlayer.ids get() = queue.songs.map { it.id }

    /** At an album's last song, not before, songs like it are asked for, and readied to follow without a gap; what the person adds comes before them. */
    @Test fun goesOnAfterLast() = goingOn(listOf(like("1"), like("2"))) { p, out, answer, asked, said ->
        val from = MusicItem(MusicKind.Album, "al", "Album", "any"); answer.complete(Unit)
        p.play(album, from = from); delay(200); assertEquals(0, asked()); assertEquals(listOf("a", "b"), p.ids)
        p.next(); delay(200); assertEquals(listOf("a", "b", "1", "2"), p.ids); assertEquals("u1", out.readied); assertEquals(from, p.queue.from); assertEquals("b", p.queue.radio?.id)
        p.add(listOf(Song("mine", "mine", "any"))); assertEquals(listOf("a", "b", "mine", "1", "2"), p.ids)
        p.next(); p.next(); delay(200); assertEquals("1", p.now?.id); assertNull(p.queue.from); assertEquals(1, asked()); assertTrue(said.isEmpty())
    }
    /** Next pressed, or the song over, before they are found: waited for, and on to the first; paused meanwhile, it stays paused. */
    @Test fun waitedFor() {
        goingOn(listOf(like("1"))) { p, out, answer, _, _ -> p.play(album.take(1)); delay(150); p.next(); delay(100); assertEquals("a", p.now?.id); assertFalse(out.going); assertTrue(p.buffering); answer.complete(Unit); delay(150); assertEquals("1", p.now?.id); assertTrue(out.going) }
        goingOn(listOf(like("1"))) { p, out, answer, _, _ -> p.play(album.take(1)); delay(150); out.going = false; out.events!!.ended(); delay(100); p.pause(); answer.complete(Unit); delay(150); assertEquals("1", p.now?.id); assertFalse(p.playing); assertFalse(out.going) }
        goingOn(emptyList()) { p, out, answer, _, _ -> p.play(album.take(1)); delay(150); out.going = false; out.events!!.ended(); delay(100); answer.complete(Unit); delay(150); assertEquals("a", p.now?.id); assertFalse(p.playing); assertFalse(p.buffering) }
        goingOn(emptyList()) { p, _, answer, _, _ -> p.play(album.take(1)); delay(150); p.next(); answer.complete(Unit); delay(150); assertNull(p.now) }
    }
    /** Not while it repeats, is to pause after this one, or its queue was cleared; Repeat all pressed at an album's end is the album alone. */
    @Test fun endsWhereAsked() = goingOn(listOf(like("1"), like("2"))) { p, _, answer, asked, _ ->
        answer.complete(Unit); p.repeat(Repeat.All); p.play(album, 1); delay(150); assertEquals(0, asked())
        p.holdAfter = true; p.repeat(Repeat.Off); delay(100); assertEquals(0, asked())
        p.hold(false); delay(100); assertEquals(listOf("a", "b", "1", "2"), p.ids)
        p.repeat(Repeat.All); delay(50); assertEquals(listOf("a", "b"), p.ids); p.repeat(Repeat.Off); delay(100); assertEquals(4, p.ids.size)
        val n = asked(); p.clearAfter(); delay(100); assertEquals(listOf("a", "b"), p.ids); assertEquals(n, asked())
        p.play(listOf(Song("r", "r", "any", live = true))); delay(100); assertEquals(n, asked())
    }
    /** Nothing like it, or nothing like it that plays here: the search's other results follow, unsaid; without any it ends. */
    @Test fun otherwise() {
        goingOn(emptyList()) { p, out, answer, _, _ -> answer.complete(Unit); p.play(album.take(1), orElse = listOf(Song("x", "x", "any"))); delay(200); assertEquals(listOf("a", "x"), p.ids); assertEquals("ux", out.readied) }
        goingOn((1..14).map { like("no$it") }) { p, out, answer, _, said -> answer.complete(Unit); p.play(album.take(1), orElse = listOf(Song("x", "x", "any"))); delay(300); assertEquals(listOf("a", "x"), p.ids); assertEquals("ux", out.readied); assertTrue(said.isEmpty()) }
        goingOn((1..14).map { like("no$it") }) { p, out, answer, asked, said -> answer.complete(Unit); p.play(album.take(1)); delay(300); assertEquals(listOf("a"), p.ids); assertNull(out.readied); assertEquals(1, asked()); assertTrue(said.isEmpty()) }
    }
}
