package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.*

class SubtitleTimingTest {
    @Test fun readsLines() {
        val srt = "1\r\n00:00:23,000 --> 00:00:24,500\r\nYou're a jerk, Thom.\r\n\r\n2\r\n00:00:25,000 --> 00:00:27,000\r\n<i></i>\r\n\r\n3\r\n01:00:27,000 --> 01:00:30,500\r\nA\r\nB\r\n"
        assertEquals(listOf(Said(23_000, 24_500), Said(3_627_000, 3_630_500)), saidIn(srt))
        val vtt = "WEBVTT\n\n00:11.011 --> 00:13.263 align:start\nHi\n\nnote\n00:01:14.000 --> 00:01:15.000\n- Yes\n"
        assertEquals(listOf(Said(11_011, 13_263), Said(74_000, 75_000)), saidIn(vtt))
        val ass = "[Script Info]\nTitle: x\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n" +
            "Dialogue: 0,0:00:01.50,0:00:02.00,Default,,0,0,0,,Hi, there\nDialogue: 0,0:00:03.00,0:00:04.00,Sign,,0,0,0,,{\\p1}m 0 0 l 10 0{\\p0}\nDialogue: 0,0:01:00.00,0:01:01.25,Default,,0,0,0,,{\\i1}Bye"
        assertEquals(listOf(Said(1_500, 2_000), Said(60_000, 61_250)), saidIn(ass))
        assertEquals(listOf(Said(1_000, 2_500)), saidIn("<?xml version='1.0'?><tt xmlns='x'><body><p begin=\"00:00:01.000\" end=\"00:00:02.500\">Hi</p></body></tt>"))
        assertEquals(emptyList(), saidIn("<html>404</html>"))
    }

    /** Lines spoken as bursts of syllables over music that comes and goes; a [late] subtitle is found to need [late] taken off. */
    @Test fun findsTheShift() {
        val r = Random(7)
        val lines = ArrayList<Said>(); var t = 20_000L
        while (t < 600_000) { val len = 800L + r.nextLong(3500); lines += Said(t, t + len); t += len + 200 + r.nextLong(if (r.nextInt(5) == 0) 15_000 else 2500) }
        val heard = sound(lines, r)
        for (late in listOf(0L, 2_300L, -4_700L, 31_000L, -55_000L)) {
            val shifted = lines.map { Said(it.fromMs + late, it.toMs + late) }
            val found = Timer.time(heard, shifted, 60_000, 420_000)
            assertNotNull(found, "late $late")
            assertTrue(abs(found.delayMs + late) <= 60, "late $late: ${found.delayMs}")
            assertEquals(1.0, found.speed, "late $late")
        }
        // Another video's subtitle (its own lines, nothing like these): nothing is taken.
        val r2 = Random(99)
        val other = ArrayList<Said>(); t = 5_000
        while (t < 600_000) { val len = 800L + r2.nextLong(3500); other += Said(t, t + len); t += len + 200 + r2.nextLong(4000) }
        assertNull(Timer.time(heard, other, 60_000, 420_000))
        // Too little heard.
        assertNull(Timer.time(heard, lines, 60_000, 100_000))
    }

    /**
     * A dub at 25 frames a second with lines timed for 23.976 (and the other way): no one delay does, the lines drifting 2.5 s a
     * minute. It is found at the speed it is, the lines falling where they are spoken at each moment.
     */
    @Test fun findsTheSpeed() {
        val r = Random(7)
        val lines = ArrayList<Said>(); var t = 20_000L
        while (t < 600_000) { val len = 800L + r.nextLong(3500); lines += Said(t, t + len); t += len + 200 + r.nextLong(if (r.nextInt(5) == 0) 15_000 else 2500) }
        val heard = sound(lines, r)
        for (k in listOf(25 / 23.976, 23.976 / 25, 25 / 24.0)) for (late in listOf(0L, 3_000L)) {
            val timed = lines.map { Said((it.fromMs * k).toLong() + late, (it.toMs * k).toLong() + late) }
            // A single shift doesn't do: no speed, nothing found, or wrong but where it was looked for.
            val found = Timer.time(heard, timed, 120_000, 480_000)
            assertNotNull(found, "k $k late $late")
            assertEquals(1 / k, found.speed, 1e-9, "k $k late $late")
            // Where each line is spoken, it is shown: a delay of where it is less where it was timed for.
            for (at in listOf(130_000L, 300_000L, 470_000L)) {
                val want = at - ((at * k).toLong() + late)
                assertTrue(abs(found.at(at) - want) <= 120, "k $k late $late at $at: ${found.at(at)} for $want")
            }
        }
    }

    /** What a speed is said as (how much faster the lines go), and how far on a line is shown as it plays. */
    @Test fun saysTheSpeed() {
        assertEquals("+4.3%", paceLabel(23.976 / 25)); assertEquals("−4.1%", paceLabel(25 / 23.976)); assertEquals("+0.0%", paceLabel(1.0))
        assertEquals(0, drift(1.0, 3_600_000)); assertEquals(147_456, drift(25 / 23.976, 3_600_000))
        assertEquals(2_000 + 147_456, Timing(2_000, 9.0, 25 / 23.976).at(3_600_000))
    }

    private fun talk(seed: Int): ArrayList<Said> {
        val r = Random(seed); val lines = ArrayList<Said>(); var t = 5_000L
        while (t < 600_000) { val len = 800L + r.nextLong(3500); lines += Said(t, t + len); t += len + 200 + r.nextLong(if (r.nextInt(5) == 0) 15_000 else 2500) }
        return lines
    }
    /** Other videos' lines are never taken, however many are tried (Mr. Human, Discord: moved by 44 seconds). */
    @Test fun neverAnothers() {
        val heard = sound(talk(7), Random(7))
        for (seed in 100 until 140) for ((a, b) in listOf(0L to 120_000L, 60_000L to 300_000L, 60_000L to 540_000L))
            assertNull(Timer.time(heard, talk(seed), a, b), "seed $seed, $a to $b")
    }
    /** After an advert or a cut the lines are timed by what is heard now, not by the minutes before it. */
    @Test fun byWhatIsNear() {
        val lines = talk(7); val heard = sound(lines, Random(7))
        val cut = lines.map { val d = if (it.fromMs < 300_000) 9_000L else 2_000L; Said(it.fromMs + d, it.toMs + d) }
        for ((near, want) in listOf(540_000L to -2_000L, 60_000L to -9_000L)) {
            val found = assertNotNull(Timer.time(heard, cut, 60_000, 540_000, nearMs = near), "near $near")
            assertTrue(abs(found.delayMs - want) <= 100, "near $near: ${found.delayMs}")
        }
    }

    private fun sound(lines: List<Said>, r: Random): Heard {
        val heard = Heard(); val ear = Ear(heard)
        val rate = 16000; val total = 600 * rate
        val pcm = FloatArray(rate)
        var music = 0.0
        for (sec in 0 until total / rate) {
            for (i in 0 until rate) {
                val ms = sec * 1000L + i * 1000L / rate
                if (i % 800 == 0) music = if ((sec / 20) % 2 == 0) .05 + r.nextDouble() * .05 else .005
                var v = music * kotlin.math.sin(2 * Math.PI * 440 * i / rate) + music * (r.nextDouble() - .5)
                val speaking = lines.any { ms in it.fromMs until it.toMs }
                // Syllables: four or five a second, with short gaps.
                if (speaking && (ms / 110) % 2 == 0L) v += .2 * kotlin.math.sin(2 * Math.PI * 600 * i / rate) * (r.nextDouble() + .5)
                pcm[i] = v.toFloat()
            }
            ear.hear(pcm, rate, rate, sec * 1_000_000L)
        }
        return heard
    }

    /** Tears of Steel's sound (16 kHz, mono, 16-bit, from tools: `SPEECH=…/tos.pcm SPEECH_SRT=…/TOS-en.srt`), where it is at hand. */
    @Test fun aRealFilm() {
        val pcm = System.getenv("SPEECH")?.let(::File)?.takeIf { it.exists() } ?: return
        val lines = saidIn(File(System.getenv("SPEECH_SRT")).readText())
        val heard = Heard(); val ear = Ear(heard)
        val bytes = pcm.readBytes(); val shorts = ShortArray(bytes.size / 2) { ((bytes[2 * it + 1].toInt() shl 8) or (bytes[2 * it].toInt() and 0xff)).toShort() }
        var at = 0
        while (at < shorts.size) { val n = minOf(4096, shorts.size - at); ear.hear16(shorts.copyOfRange(at, at + n), n, 1, 16000, at * 1_000_000L / 16000); at += n }
        val windows = listOf(0L to 240_000L, 120_000L to 420_000L, 0L to 734_000L, 300_000L to 600_000L)
        for ((a, b) in windows) for (late in listOf(0L, 1_500L, -3_200L, 12_000L, -40_000L)) {
            val shifted = lines.map { Said(it.fromMs + late, it.toMs + late) }
            val t0 = System.nanoTime()
            val found = Timer.time(heard, shifted, a, b)
            println("window ${a / 1000}-${b / 1000}s late $late: ${found?.delayMs} sure ${found?.sure?.let { "%.1f".format(it) }} (${(System.nanoTime() - t0) / 1_000_000} ms)")
        }
        // Timed for another speed (a dub at 25 frames a second): found at it, each line where it is spoken.
        for (k in listOf(25 / 23.976, 23.976 / 25)) for ((a, b) in listOf(0L to 300_000L, 200_000L to 600_000L, 0L to 734_000L)) {
            val found = Timer.time(heard, lines.map { Said((it.fromMs * k).toLong(), (it.toMs * k).toLong()) }, a, b)
            println("speed ${"%.4f".format(1 / k)} window ${a / 1000}-${b / 1000}s: ${found?.speed?.let { "%.4f".format(it) }} at end ${found?.at(b)} for ${b - (b * k).toLong()} sure ${found?.sure?.let { "%.1f".format(it) }}")
            // 25 against 24 or 23.976 differ by a thousandth: a few minutes may not tell them apart, only be right where they were heard.
            assertNotNull(found); assertEquals(1 / k, found.speed, .0015); assertTrue(abs(found.at(b) - (b - (b * k).toLong())) <= 400)
        }
        val wrong = lines.map { Said(734_000 - it.toMs, 734_000 - it.fromMs) }.sortedBy { it.fromMs }
        println("reversed lines: ${Timer.time(heard, wrong, 0, 734_000)}")
    }
}

class SubtitleTimingNoise {
    @Test fun wrongOnes() {
        val pcm = System.getenv("SPEECH")?.let(::File)?.takeIf { it.exists() } ?: return
        val lines = saidIn(File(System.getenv("SPEECH_SRT")).readText())
        val heard = Heard(); val ear = Ear(heard)
        val bytes = pcm.readBytes(); val shorts = ShortArray(bytes.size / 2) { ((bytes[2 * it + 1].toInt() shl 8) or (bytes[2 * it].toInt() and 0xff)).toShort() }
        var at = 0
        while (at < shorts.size) { val n = minOf(4096, shorts.size - at); ear.hear16(shorts.copyOfRange(at, at + n), n, 1, 16000, at * 1_000_000L / 16000); at += n }
        val r = Random(1)
        var taken = 0
        repeat(200) {
            // The same lines' lengths and gaps, in another order: as a subtitle of something else would be.
            val lens = lines.map { it.toMs - it.fromMs }.shuffled(r); val gaps = lines.zipWithNext { a, b -> b.fromMs - a.toMs }.shuffled(r)
            var t = lines.first().fromMs; val fake = ArrayList<Said>()
            for (i in lens.indices) { fake += Said(t, t + lens[i]); t += lens[i] + (gaps.getOrNull(i) ?: 1000) }
            val (a, b) = listOf(0L to 240_000L, 120_000L to 420_000L, 300_000L to 600_000L, 0L to 734_000L)[it % 4]
            if (Timer.time(heard, fake, a, b) != null) taken++
        }
        println("wrong: $taken of 200 taken")
        assertTrue(taken <= 5, "another video's subtitle taken $taken times of 200")
        for ((a, b) in listOf(0L to 240_000L, 120_000L to 420_000L, 300_000L to 600_000L, 0L to 734_000L, 400_000L to 734_000L, 0L to 120_000L)) println("right ${a/1000}-${b/1000}: ${Timer.time(heard, lines, a, b, least = 0.0)}")
    }
}

class SubtitleTimingMpv {
    /** SPEECH_VIDEO=<a film> with SPEECH (its sound, decoded whole) and SPEECH_SRT: what a quiet mpv reads ahead is at the same moments, and times the lines. */
    @Test fun readsAhead() {
        val video = System.getenv("SPEECH_VIDEO") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val whole = Heard().also { h -> val e = Ear(h); val b = File(System.getenv("SPEECH")).readBytes(); val s = ShortArray(b.size / 2) { ((b[2 * it + 1].toInt() shl 8) or (b[2 * it].toInt() and 0xff)).toShort() }
            var at = 0; while (at < s.size) { val n = minOf(4096, s.size - at); e.hear16(s.copyOfRange(at, at + n), n, 1, 16000, at * 1_000_000L / 16000); at += n } }
        val p = mpvVideo(okhttp3.OkHttpClient(), File("/tmp/looks/subs"), 0, false)
        val heard = Heard()
        runBlocking(Dispatchers.Main) {
            p.size(640, 360); p.look(Prefs(volume = 0))
            p.open(Stream("a", File(video).toURI().toString(), 0, "", emptyMap(), false), emptyList(), 0, false, 0)
            val t0 = System.currentTimeMillis()
            while (!p.showing && System.currentTimeMillis() - t0 < 15_000) delay(50)
            val t1 = System.currentTimeMillis()
            val ok = p.hearAhead(300_000, 420_000, Ear(heard))
            println("read ahead: $ok in ${System.currentTimeMillis() - t1} ms, heard ${heard.heardIn(300_000, 420_000) / 100} s")
            p.release(); delay(1000)
        }
        // The same moments: the levels agree best with no shift.
        fun agree(lag: Int): Double { var s = 0.0; var n = 0; for (b in 30_100 until 41_900) { val x = heard.level(b); val y = whole.level(b + lag); if (!x.isNaN() && !y.isNaN()) { s -= abs(x - y); n++ } }; return s / n }
        val best = (-50..50).maxBy { agree(it) }
        println("best lag $best (${agree(best)} vs ${agree(0)} at 0)")
        assertTrue(abs(best) <= 2, "lag $best")
        val lines = saidIn(File(System.getenv("SPEECH_SRT")).readText()).map { Said(it.fromMs + 2_500, it.toMs + 2_500) }
        println("timed: ${Timer.time(heard, lines, 300_000, 420_000)}")
    }
}

class SubtitleTimingPlayer {
    /** SPEECH_VIDEO and SPEECH_SRT: the film with its subtitle three seconds late, Time by speech pressed a minute in: the delay set takes them off. */
    @Test fun timesInThePlayer() {
        val video = System.getenv("SPEECH_VIDEO") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val late = File("/tmp/looks/late.srt").apply { parentFile.mkdirs(); writeText(File(System.getenv("SPEECH_SRT")).readText().replace(Regex("(\\d\\d):(\\d\\d):(\\d\\d),(\\d{3})")) { m ->
            val (h, mi, s, ms) = m.destructured; val t = ((h.toLong() * 60 + mi.toLong()) * 60 + s.toLong()) * 1000 + ms.toLong() + 3_000
            "%02d:%02d:%02d,%03d".format(t / 3_600_000, t / 60_000 % 60, t / 1000 % 60, t % 1000) }) }
        val p = mpvVideo(okhttp3.OkHttpClient(), File("/tmp/looks/subs"), 0, false)
        runBlocking(Dispatchers.Main) {
            var delay = 0L
            val timing = SpeechTiming(p, this, { delay }) { delay = it; p.delaySubtitles(it) }
            p.size(640, 360); p.look(Prefs(volume = 0))
            timing.opened()
            p.open(Stream("a", File(video).toURI().toString(), 0, "", emptyMap(), false), listOf(Subtitle("English", late.toURI().toString())), 60_000, false, 0)
            val t0 = System.currentTimeMillis()
            while (p.subtitleTracks.isEmpty() && System.currentTimeMillis() - t0 < 15_000) delay(50)
            p.selectSubtitle("s0")
            while (p.subtitleTracks.none { it.on } && System.currentTimeMillis() - t0 < 15_000) delay(50)
            timing.shown(p.subtitleTracks.first { it.on }.id, "English", "e1")
            val t1 = System.currentTimeMillis()
            timing.now()
            while (timing.state == TimingState.Idle || timing.state == TimingState.Working) delay(50)
            println("state ${timing.state} in ${System.currentTimeMillis() - t1} ms; delay $delay")
            p.release(); delay(1000)
            assertTrue(abs(delay + 3_000) <= 200, "delay $delay")
        }
    }
}

class SubtitleTimingStalls {
    /** A stream whose sound never comes (it stalls): read ahead for its subtitle as it plays, every 2 s a line. */
    private class Stalls : Player {
        override var positionMs = 60_000L; override val durationMs = 3_600_000L; override val bufferedMs = 0L
        override val playing = true; override val buffering = false; override val ended = false; override val failure: Failure? = null; override val height = 1080; override val showing = true
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {}
        override fun toggle() {}; override fun pause() {}; override fun seekTo(ms: Long) { positionMs = ms }; override fun release() {}
        override val deadSubtitles = emptySet<String>(); override val subtitleTracks = listOf(Track("s0", "English", "en", true)); override val audioTracks = emptyList<Track>()
        override val heights = emptyList<Int>(); override val chosenHeight = 0; override val speed = 1f
        override fun selectSubtitle(id: String?) {}; override fun selectAudio(id: String) {}; override fun selectHeight(height: Int) {}; override fun changeSpeed(to: Float) {}; override fun delaySubtitles(ms: Long) {}; override fun look(prefs: Prefs) {}
        var reading = 0
        override suspend fun subtitleFile() = (0 until 600).joinToString("") { i -> "${i + 1}\n00:%02d:%02d,000 --> 00:%02d:%02d,500\nLine\n\n".format(i * 2 / 60, i * 2 % 60, i * 2 / 60, i * 2 % 60) }
        override suspend fun hearAhead(fromMs: Long, toMs: Long, ear: Ear): Boolean { reading++; awaitCancellation() }
    }

    /** Time by speech pressed where the sound read ahead stalls: it gives up and says why, rather than Listening for ever. */
    @Test fun givesUpOnAStall() = runBlocking {
        val p = Stalls()
        val timing = SpeechTiming(p, this, { 0L }) {}
        timing.pieceMs = 300; timing.aheadMs = 1_000
        timing.shown("s0", "English", "e1")
        assertTrue(timing.canTime)
        timing.now(); yield()
        assertEquals(TimingState.Working, timing.state)
        withTimeout(5_000) { while (timing.state == TimingState.Working) delay(20) }
        assertEquals(TimingState.Failed(tr("Couldn't read this stream's sound")), timing.state)
        assertEquals(1, p.reading)
    }
}

/** Each subtitle's timing is its own, starts anew with each episode, and one set by hand stays (Neko Daioh, Discord). */
class SubtitleTimingKept {
    /** Speaks where its subtitle's lines are, [late] ms later and at [pace]. */
    private class Speaks(var late: Long = 0, var pace: Double = 1.0, val taps: Boolean = false) : Player {
        /** What it plays is heard, where it [taps] (Android). */
        var ear: Ear? = null; var read = 0L
        override fun listen(ear: Ear?): Boolean { this.ear = ear; return taps }
        suspend fun plays(toMs: Long) { say(positionMs, toMs, ear!!); positionMs = toMs }
        override var positionMs = 0L; override val durationMs = 3_600_000L; override val bufferedMs = 0L
        override val playing = true; override val buffering = false; override val ended = false; override val failure: Failure? = null; override val height = 1080; override val showing = true
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {}
        override fun toggle() {}; override fun pause() {}; override fun seekTo(ms: Long) { positionMs = ms }; override fun release() {}
        override val deadSubtitles = emptySet<String>(); override val subtitleTracks = listOf(Track("s0", "English", "en", true)); override val audioTracks = emptyList<Track>()
        override val heights = emptyList<Int>(); override val chosenHeight = 0; override val speed = 1f
        var given = 0L
        override fun selectSubtitle(id: String?) {}; override fun selectAudio(id: String) {}; override fun selectHeight(height: Int) {}; override fun changeSpeed(to: Float) {}; override fun delaySubtitles(ms: Long) { given = ms }; override fun look(prefs: Prefs) {}
        val lines = java.util.Random(7).let { r -> var t = 1_000L; List(400) { val a = t; val b = a + 700 + r.nextInt(2_500); t = b + 300 + r.nextInt(4_000); Said(a, b) } }
        private fun clock(ms: Long) = "%02d:%02d:%02d,%03d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
        override suspend fun subtitleFile() = lines.withIndex().joinToString("") { (i, l) -> "${i + 1}\n${clock(l.fromMs)} --> ${clock(l.toMs)}\nLine\n\n" }
        override suspend fun hearAhead(fromMs: Long, toMs: Long, ear: Ear): Boolean { read += toMs - fromMs; return say(fromMs, toMs, ear) }
        private fun say(fromMs: Long, toMs: Long, ear: Ear): Boolean {
            val rate = 8_000; val said = lines.map { (it.fromMs * pace + late).toLong()..(it.toMs * pace + late).toLong() }
            for (sec in fromMs / 1000 until toMs / 1000) {
                val near = said.filter { it.last >= sec * 1000 && it.first <= sec * 1000 + 1000 }
                ear.hear(FloatArray(rate) { i -> val ms = sec * 1000 + i * 1000L / rate; (if (near.any { ms in it }) .3 * kotlin.math.sin(2 * Math.PI * 600 * i / rate) else .001 * kotlin.math.sin(2 * Math.PI * 500 * i / rate)).toFloat() }, rate, rate, sec * 1_000_000L)
            }
            return true
        }
    }
    private class Case(scope: CoroutineScope, val p: Speaks) {
        var delay = 0L
        val t = SpeechTiming(p, scope, { delay }) { delay = it.coerceIn(-60_000, 60_000); p.delaySubtitles(delay) }
        suspend fun press() { t.now(); yield(); withTimeout(30_000) { while (t.state == TimingState.Idle || t.state == TimingState.Working) delay(20) } }
    }

    @Test fun anotherEpisodeStartsAnew() = runBlocking {
        val c = Case(this, Speaks())
        c.t.shown("s0", "English", "e1"); c.t.byHand(-3_000); assertEquals(-3_000L, c.p.given)
        c.t.opened(); c.t.shown("s0", "English", "e2")
        assertEquals(0L, c.delay); assertEquals(0L, c.p.given)
        // The next one taken over from a player that waited: nothing opened, the same track's name.
        c.t.byHand(500); c.t.shown("s0", "English", "e3"); assertEquals(0L, c.delay); assertEquals(0L, c.p.given)
    }

    @Test fun byHandStays() = runBlocking {
        val c = Case(this, Speaks())
        c.t.shown("s0", "English", "e1"); c.t.byHand(-3_000)
        // Off and on again; another subtitle has its own.
        c.t.shown(null, null, "e1"); c.t.shown("s0", "English", "e1"); assertEquals(-3_000L, c.delay)
        c.t.shown("s1", "Malay", "e1"); assertEquals(0L, c.delay)
        c.t.shown("s0", "English", "e1"); assertEquals(-3_000L, c.p.given)
        // Another stream of the same episode, where it is another track.
        c.t.opened(); c.t.shown(null, null, "e1"); c.t.shown("s2", "English", "e1"); assertEquals(-3_000L, c.delay)
    }

    @Test fun resetTakesTheSpeedToo() = runBlocking {
        val c = Case(this, Speaks(pace = 25 / 23.976))
        c.t.shown("s0", "English", "e1"); assertNull(c.t.reset)
        c.press(); assertTrue(c.t.state is TimingState.Moved, "${c.t.state}"); assertTrue(c.t.speed != 1.0)
        c.p.positionMs = 1_800_000
        // Moved a little by hand, its speed stays; reset, or 0 typed, it is as made.
        c.t.byHand(200); assertTrue(c.t.speed != 1.0); assertTrue(abs(c.p.given) > 10_000)
        assertNotNull(c.t.reset).invoke(); assertEquals(0L, c.delay); assertEquals(0L, c.p.given); assertEquals(1.0, c.t.speed); assertNull(c.t.reset)
    }

    @Test fun undoGoesToTheFirst() = runBlocking {
        val c = Case(this, Speaks(late = 3_000))
        c.t.shown("s0", "English", "e1"); c.t.byHand(400)
        c.press(); assertTrue(abs(c.delay - 3_000) <= 200, "${c.delay}")
        // The sound is elsewhere now (a cut): timed again, Undo still goes to where the person had it.
        c.p.late = 8_000; c.p.positionMs = 1_200_000
        c.press(); assertTrue(abs(c.delay - 8_000) <= 200, "${c.delay}")
        assertEquals(400L, (c.t.state as TimingState.Moved).beforeMs)
        c.t.undo(); assertEquals(400L, c.delay); assertEquals(400L, c.p.given)
    }

    /** Pressed where they look wrong though what is past matches: what comes next is heard before they are said to be right. */
    @Test fun rightOnlyByWhatIsNext() = runBlocking {
        val c = Case(this, Speaks())
        c.t.shown("s0", "English", "e1"); c.press(); assertEquals(TimingState.Right, c.t.state)
        val read = c.p.read
        // An advert since: the sound ahead is 8 s on.
        c.p.positionMs = read; c.p.late = 8_000
        c.press(); assertTrue(c.p.read > read, "nothing more was heard")
        assertTrue(abs(c.delay - 8_000) <= 200, "${c.delay} ${c.t.state}")
    }

    /** Once pressed, kept in time as it plays past an advert, where the sound is heard (Android); not once moved by hand. */
    @Test fun keptInTime() = runBlocking {
        val c = Case(this, Speaks(late = 3_000, taps = true)); c.t.everyMs = 50
        val following = launch { c.t.follow { false } }; yield()
        c.t.shown("s0", "English", "e1")
        c.p.plays(300_000); delay(1_000); assertEquals(0L, c.delay)
        c.press(); assertTrue(abs(c.delay - 3_000) <= 200, "${c.delay}")
        c.p.late = 9_000
        for (at in 330_000L..780_000L step 30_000) { c.p.plays(at); delay(300) }
        assertTrue(abs(c.delay - 9_000) <= 200, "${c.delay}"); assertTrue((c.t.state as TimingState.Moved).byItself)
        c.t.byHand(500); c.p.plays(1_000_000); delay(1_000); assertEquals(500L, c.delay)
        following.cancel()
    }
}
