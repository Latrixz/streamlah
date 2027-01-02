package com.streamlah

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.*
import kotlin.test.*

/** Music's equaliser and effects ([SongSound]): Android's own engine and what mpv is told. */
class MusicSoundTest {
    private val rate = 48_000
    /** Tones an octave apart, from the left more than the right, and a soft noise over them. */
    private fun song(seconds: Double = 3.0): FloatArray {
        val n = (rate * seconds).toInt(); val r = java.util.Random(7); val x = FloatArray(n * 2)
        for (i in 0 until n) { val t = i.toDouble() / rate; var l = 0.0; var q = 0.0
            SongSound.HZ.forEachIndexed { j, hz -> val v = .035 * sin(2 * PI * hz * t + j); l += v; q += if (j % 2 == 0) v else v * .3 }
            val z = r.nextGaussian() * .01; x[i * 2] = (l + z).toFloat(); x[i * 2 + 1] = (q - z).toFloat() }
        return x
    }
    private fun engine(s: SongSound?, x: FloatArray, piece: Int = 1024): FloatArray { val e = SoundEngine(rate, 2); e.set(s); val out = x.copyOf(); val b = FloatArray(piece * 2); var i = 0
        while (i < out.size) { val n = min(b.size, out.size - i); out.copyInto(b, 0, i, i + n); e.run(b, n / 2); b.copyInto(out, i, 0, n); i += n }; return out }
    /** How loud [hz] is in the left side, from the second half of [x], in dB. */
    private fun tone(x: FloatArray, hz: Int, side: Int = 0): Double { var a = 0.0; var b = 0.0; val n = x.size / 2; val from = n / 2
        for (i in from until n) { val w = 2 * PI * hz * i / rate; val win = .5 - .5 * cos(2 * PI * (i - from) / (n - from)); a += x[i * 2 + side] * cos(w) * win; b += x[i * 2 + side] * sin(w) * win }
        return 20 * log10(4 * hypot(a, b) / (n - from) + 1e-9) }
    private fun peak(x: FloatArray) = x.maxOf { abs(it) }
    private fun rms(x: FloatArray) = 20 * log10(sqrt(x.drop(x.size / 3).sumOf { it.toDouble() * it } / (x.size * 2 / 3)) + 1e-9)

    @Test fun offIsTheSongItself() {
        val x = song(.5)
        for (s in listOf(null, SongSound(), SongSound(effect = "Slowed"), SongSound(effect = "FromANewerVersion"))) assertContentEquals(x, engine(s, x), "$s")
        assertEquals("", SongSound().mpvFilters()); assertEquals("", SongSound(effect = "SpedUp").mpvFilters())
        assertNull(SoundNow(false, SongSound(effect = "Wide")).plays); assertNull(SoundNow(true, SongSound()).plays); assertNotNull(SoundNow(true, SongSound(effect = "Wide")).plays)
    }

    /** A band moved is moved by that much against the others, and nothing goes over. */
    @Test fun bandsMove() {
        val x = song()
        for ((i, db) in listOf(1 to 9, 5 to -8, 8 to 6)) { val s = SongSound(bands = List(10) { if (it == i) db else 0 }); val y = engine(s, x)
            val by = SongSound.HZ.map { tone(y, it) - tone(x, it) - s.room() }
            assertTrue(abs(by[i] - db) < .7, "${SongSound.HZ[i]} Hz by ${by[i]}"); assertTrue(by.filterIndexed { j, _ -> abs(j - i) > 2 }.all { abs(it) < .8 }, "$by") }
        val loud = FloatArray(rate * 2) { (.95 * sin(2 * PI * 62 * (it / 2) / rate)).toFloat() }
        for (p in SoundPreset.entries) { assertEquals(10, p.bands.size); assertTrue(peak(engine(SongSound(bands = p.bands.toList()), loud)) <= .9701f, p.name) }
        for (e in SoundEffect.entries) for (k in listOf(0, 60, 100)) { val y = engine(SongSound(bands = SoundPreset.DeepBass.bands.toList(), effect = e.name, strong = k), loud); assertTrue(y.all { it.isFinite() } && peak(y) <= .9701f, "$e $k ${peak(y)}") }
    }

    /** The sound comes in pieces of any size: the same comes out; and a slider moved doesn't click. */
    @Test fun piecesAndSliders() {
        val x = song(1.0)
        for (e in SoundEffect.entries) { val s = SongSound(bands = SoundPreset.Pop.bands.toList(), effect = e.name); val a = engine(s, x, 1024); val b = engine(s, x, 333); assertTrue(a.indices.all { abs(a[it] - b[it]) < 1e-4f }, e.name) }
        val low = FloatArray(rate) { (.3 * sin(2 * PI * 100 * (it / 2) / rate)).toFloat() }; val e = SoundEngine(rate, 2); val out = FloatArray(low.size); var i = 0; var step = 0
        while (i < low.size) { e.set(SongSound(bands = List(10) { b -> if (b == 2) (step / 4) % 6 else 0 }, effect = "Wide")); val b = low.copyOfRange(i, min(i + 960, low.size)); e.run(b, b.size / 2); b.copyInto(out, i); i += 960; step++ }
        assertTrue((2 until out.size step 2).all { abs(out[it] - out[it - 2]) < .06f }, "a click of ${(2 until out.size step 2).maxOf { abs(out[it] - out[it - 2]) }}")
    }

    @Test fun effectsDoWhatTheySay() {
        val x = song()
        val ears = engine(SongSound(effect = "BothEars"), x); assertTrue((0 until ears.size / 2).all { ears[it * 2] == ears[it * 2 + 1] })
        val sung = FloatArray(rate * 4) { (.2 * sin(2 * PI * 1000 * (it / 2) / rate)).toFloat() }
        assertTrue(tone(engine(SongSound(effect = "SingIt", strong = 100), sung), 1000) < tone(sung, 1000) - 24)
        assertTrue(tone(engine(SongSound(effect = "Underwater", strong = 60), x), 8000) < tone(x, 8000) - 30)
        assertTrue(tone(engine(SongSound(effect = "OldRadio", strong = 60), x), 62) < tone(x, 62) - 25)
        assertTrue(rms(engine(SongSound(effect = "BigHall", strong = 100), x)) > rms(x) - 1)
    }

    @Test fun tapeAndTidy() {
        assertEquals(1f, SongSound(effect = "Wide").tape); assertTrue(SongSound(effect = "Slowed", strong = 100).tape in 0.69f..0.71f); assertTrue(SongSound(effect = "SpedUp", strong = 0).tape == 1f)
        val t = SongSound("a", "  My\nsound " + "x".repeat(80), listOf(99, -99), "Gone", 400).tidy()
        assertEquals(listOf(12, -12) + List(8) { 0 }, t.bands); assertEquals(100, t.strong); assertTrue(t.name.length <= 40 && '\n' !in t.name); assertNull(t.kind); assertEquals("Gone", t.effect)
        assertEquals("Warmer, Slowed", SongSound(bands = SoundPreset.Warm.bands.toList(), effect = "Slowed").said)
    }

    /** The pitch and the speed by themselves, through mpv: a note an octave up or a fifth down, as long as it was; with a slowed tape both, and as a tape alone. MPV_SOUND as below. */
    @Test fun pitchThroughMpv() {
        System.setProperty("streamlah.native", System.getenv("MPV_SOUND") ?: return)
        val dir = File("/tmp/sl-sound").apply { mkdirs() }; val wav = File(dir, "note.wav"); val x = FloatArray(rate * 2 * 4) { i -> (.4 * sin(2 * PI * 440 * (i / 2) / rate)).toFloat() }
        val pcm = ByteBuffer.allocate(x.size * 4).order(ByteOrder.LITTLE_ENDIAN); x.forEach { pcm.putFloat(it) }; val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + pcm.capacity()).put("WAVEfmt ".toByteArray()).putInt(16).putShort(3).putShort(2).putInt(rate).putInt(rate * 8).putShort(8).putShort(32).put("data".toByteArray()).putInt(pcm.capacity()); wav.writeBytes(h.array() + pcm.array())
        for (s in listOf(SongSound(pitch = 12), SongSound(pitch = -7), SongSound(effect = "Slowed", strong = 60), SongSound(effect = "Slowed", strong = 60, pitch = 5), SongSound(speed = 150), SongSound(speed = 75, pitch = 3), SongSound(effect = "Slowed", strong = 60, speed = 125), SongSound())) {
            val out = File(dir, "note.pcm").apply { delete() }; val m = JvmMpv.make()!!
            listOf("vid" to "no", "vo" to "null", "terminal" to "no", "idle" to "yes", "ao" to "pcm", "ao-pcm-file" to out.path, "ao-pcm-waveheader" to "no", "audio-format" to "float", "ytdl" to "no", "volume" to "100").forEach { (k, v) -> m.option(k, v) }
            m.startSound(); s.mpvPace().forEach { (k, v) -> m.set(k, v) }; m.command("loadfile", wav.path)
            val until = System.currentTimeMillis() + 20_000; var ended = -1; while (ended < 0 && System.currentTimeMillis() < until) { val e = m.wait(1.0); if (e.id == 7) ended = e.reason }
            m.end(); assertEquals(0, ended); val b = ByteBuffer.wrap(out.readBytes()).order(ByteOrder.LITTLE_ENDIAN); val y = FloatArray(b.capacity() / 8) { b.getFloat(it * 8) }
            var ups = 0; for (i in rate / 2 until rate * 2) if (y[i - 1] < 0 && y[i] >= 0) ups++
            val hz = ups / 1.5; val long = y.size.toDouble() / rate; println("$s: $hz Hz, $long s")
            assertEquals(440.0 * s.higher, hz, 8.0, "$s"); assertEquals(4 / (s.tape * s.quick).toDouble(), long, .15, "$s")
        }
    }
    /** Every effect and a pitch chosen while the song plays, and the song moved in: it goes on from where it was, and never stops. MPV_SOUND as below. */
    @Test fun changedWhilePlaying() {
        System.setProperty("streamlah.native", System.getenv("MPV_SOUND") ?: return)
        val dir = File("/tmp/sl-sound").apply { mkdirs() }; val wav = File(dir, "long.wav"); val x = FloatArray(rate * 2 * 60) { i -> (.4 * sin(2 * PI * 440 * (i / 2) / rate)).toFloat() }
        val pcm = ByteBuffer.allocate(x.size * 4).order(ByteOrder.LITTLE_ENDIAN); x.forEach { pcm.putFloat(it) }; val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + pcm.capacity()).put("WAVEfmt ".toByteArray()).putInt(16).putShort(3).putShort(2).putInt(rate).putInt(rate * 8).putShort(8).putShort(32).put("data".toByteArray()).putInt(pcm.capacity()); wav.writeBytes(h.array() + pcm.array())
        val m = JvmMpv.make()!!; listOf("vid" to "no", "vo" to "null", "terminal" to "no", "idle" to "yes", "ao" to "null", "ytdl" to "no").forEach { (k, v) -> m.option(k, v) }
        m.startSound(); m.command("loadfile", wav.path); fun at() = m.get("time-pos")?.toDoubleOrNull() ?: -1.0
        val until = System.currentTimeMillis() + 10_000; while (at() < .2 && System.currentTimeMillis() < until) Thread.sleep(50); assertTrue(at() >= .2, "it plays")
        try { for ((i, s) in (SoundEffect.entries.map { SongSound(effect = it.name) } + SongSound(pitch = 5) + SongSound(speed = 130) + SongSound(bands = SoundPreset.Bass.bands.toList(), pitch = -12) + SongSound()).withIndex()) {
            val was = at()
            s.mpvPace().forEach { (k, v) -> m.set(k, v) }; m.set("af", s.mpvFilters())
            Thread.sleep(500); val now = at(); assertTrue(now - was in .15..1.6, "$s: from $was to $now")
            if (i % 3 == 0) { m.command("seek", "20", "absolute"); Thread.sleep(500); assertTrue(at() in 20.0..21.6, "$s moved to 20 s: ${at()}"); m.command("seek", "2", "absolute"); Thread.sleep(300); assertTrue(at() in 1.9..3.5, "$s moved back: ${at()}") }
            assertEquals("no", m.get("idle-active"), "$s")
        } } finally { m.end() }
    }

    /**
     * Every preset and effect through mpv itself, silently, against Android's engine:
     * MPV_SOUND=<folder with libmpv.dylib> ./gradlew :shared:jvmTest --tests '*MusicSoundTest.throughMpv'
     */
    @Test fun togetherAndFree() {
        val x = FloatArray(rate * 2) { i -> val t = (i / 2).toDouble() / rate; (.05 * SongSound.HZ.sumOf { sin(2 * PI * it * t) } / 3).toFloat() }
        val s = SongSound(free = true, points = listOf(SoundPoint(125, 8, 10), SoundPoint(4000, -9, 15))); val y = engine(s, x)
        for ((hz, db) in listOf(125 to 8, 4000 to -9, 500 to 0)) { val by = tone(y, hz) - tone(x, hz) - s.room(); assertTrue(abs(by - db) < 1.2, "$hz Hz by $by") }
        val left = engine(SongSound(side = -60), x); assertEquals(-20 * log10(.4), tone(left, 1000, 0) - tone(left, 1000, 1), .3)
        // Many at once: whole numbers, within its limit, alike in any piece.
        val all = SongSound(effect = "SingIt", strong = 60, also = listOf("OldTape", "Underwater", "Wide", "BigHall", "LateNight", "RoundHead").map { SoundPart(it, 50) }, bands = SoundPreset.DeepBass.bands.toList(), side = 20)
        val a = engine(all, x); val b = engine(all, x, 333); assertTrue(a.all { it.isFinite() && abs(it) <= .9701f }); assertTrue(a.indices.all { abs(a[it] - b[it]) < 1e-4 })
        // A point drawn along while it sounds doesn't click.
        val e = SoundEngine(rate, 2); val low = FloatArray(rate * 2) { (.3 * sin(2 * PI * 200 * (it / 2) / rate)).toFloat() }; var i = 0; var n = 0; var last = 0f; var jump = 0f
        while (i < low.size) { e.set(SongSound(free = true, points = listOf(SoundPoint(100 + 40 * (n++ % 20), 9, 8)))); val c = low.copyOfRange(i, min(i + 960, low.size)); e.run(c, c.size / 2); var j = 0; while (j < c.size) { if (i + j > 0) jump = max(jump, abs(c[j] - last)); last = c[j]; j += 2 }; i += 960 }
        assertTrue(jump < .05f, "$jump")
    }
    @Test fun throughMpv() {
        System.setProperty("streamlah.native", System.getenv("MPV_SOUND") ?: return)
        val dir = File("/tmp/sl-sound").apply { mkdirs() }; val x = song()
        val wav = File(dir, "song.wav").apply { val pcm = ByteBuffer.allocate(x.size * 4).order(ByteOrder.LITTLE_ENDIAN); x.forEach { pcm.putFloat(it) }
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN); h.put("RIFF".toByteArray()).putInt(36 + pcm.capacity()).put("WAVEfmt ".toByteArray()).putInt(16).putShort(3).putShort(2).putInt(rate).putInt(rate * 8).putShort(8).putShort(32).put("data".toByteArray()).putInt(pcm.capacity()); writeBytes(h.array() + pcm.array()) }
        fun mpv(s: SongSound, i: Int): FloatArray { val out = File(dir, "$i.pcm").apply { delete() }; val m = JvmMpv.make()!!
            listOf("vid" to "no", "vo" to "null", "terminal" to "no", "idle" to "yes", "ao" to "pcm", "ao-pcm-file" to out.path, "ao-pcm-waveheader" to "no", "audio-format" to "float", "ytdl" to "no", "volume" to "100").forEach { (k, v) -> m.option(k, v) }
            m.startSound(); m.set("af", s.mpvFilters()); assertEquals(s.mpvFilters().isEmpty(), m.get("af").isNullOrEmpty(), "refused: ${s.mpvFilters()}"); m.command("loadfile", wav.path)
            val until = System.currentTimeMillis() + 20_000; var ended = -1; while (ended < 0 && System.currentTimeMillis() < until) { val e = m.wait(1.0); if (e.id == 7) ended = e.reason }
            m.end(); assertEquals(0, ended, "$s")
            val b = ByteBuffer.wrap(out.readBytes()).order(ByteOrder.LITTLE_ENDIAN); out.delete(); return FloatArray(b.capacity() / 4) { b.getFloat() } }
        val all = SoundPreset.entries.map { SongSound(bands = it.bands.toList()) } + SoundEffect.entries.flatMap { e -> listOf(0, 60, 100).map { SongSound(effect = e.name, strong = it) } } + SongSound(free = true, points = listOf(SoundPoint(90, 7, 6), SoundPoint(900, -8, 20), SoundPoint(9000, 6, 12))) + SongSound(side = -50) + SongSound(effect = "SingIt", also = listOf(SoundPart("Wide", 40), SoundPart("OldRadio", 30)), bands = SoundPreset.Pop.bands.toList()) + SoundEffect.entries.map { SongSound(bands = SoundPreset.Bass.bands.toList(), effect = it.name) }
        val pool = Executors.newFixedThreadPool(4); val bad = java.util.Collections.synchronizedList(ArrayList<String>())
        val said = all.mapIndexed { i, s -> pool.submit<String> { runCatching {
            val a = mpv(s, i); val b = engine(s, x); val moving = s.kind in setOf(SoundEffect.RoundHead, SoundEffect.OldTape, SoundEffect.Underwater, SoundEffect.BigHall, SoundEffect.Dreamy)
            val d = SongSound.HZ.flatMap { hz -> listOf(0, 1).map { c -> if (tone(b, hz, c) < -60) 0.0 else tone(a, hz, c) - tone(b, hz, c) } }; val worst = d.maxOf { abs(it) }; val loud = rms(a) - rms(b); val long = a.size.toDouble() / x.size
            val ok = (moving || worst < 1.5) && abs(loud) < 1.5 && peak(a) <= .99f && long in .98..1.35
            "${if (ok) "ok " else "BAD"} ${s.said} ${s.strong}: tones within ${"%.1f".format(worst)}, loudness ${"%.1f".format(loud)}, peak ${"%.2f".format(peak(a))}, long ${"%.2f".format(long)}".also { if (!ok) bad += it }
        }.getOrElse { "BAD ${s.said} ${s.strong}: $it".also(bad::add) } } }.map { it.get() }
        pool.shutdown(); said.forEach(::println); assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }
    /** A drum twice a second under a steady tune is heard as it strikes, by where it is in the song, and not between; silence has no beat, nor what hasn't come yet. */
    @Test fun beatHeard() { val b = SongBeat(rate, 2); val n = rate * 8; val told = 3_000_000L
        fun at(f: Int): Short { val t = f / rate.toDouble(); val since = t % .5; return ((.5 * exp(-since * 18) * sin(2 * PI * 60 * since) + .15 * sin(2 * PI * 880 * t)) * 32767).toInt().toShort() }
        for (from in 0 until n step 1000) b.hear(minOf(1000, n - from), told + from * 1_000_000L / rate) { at(from + it / 2) }
        for (k in 6..14) { val us = told + k * 500_000L; val on = b.at(us + 60_000)!!; val off = b.at(us + 440_000)!!; assertTrue(on > .55f, "$k: $on"); assertTrue(off < .25f, "$k: $off") }
        assertNull(b.at(0)); assertNull(b.at(told + 9_000_000)); b.clear(); assertNull(b.at(told + 4_000_000))
        val quiet = SongBeat(rate, 2); quiet.hear(rate, 0) { 0 }; assertEquals(0f, quiet.at(900_000)) }
    /** Left and right, and low and high notes, each as loud as they are: a low note at the left alone, then a high one at the right. */
    @Test fun loudHeard() { val b = SongBeat(rate, 2); val n = rate * 4; val got = FloatArray(SongBeat.ALL)
        b.hear(n, 0) { i -> val t = (i / 2) / rate.toDouble(); val left = i % 2 == 0; val first = t < 2; if (left == first) (.5 * sin(2 * PI * (if (first) 70 else 6000) * t) * 32767).toInt().toShort() else 0 }
        assertTrue(b.at(1_500_000, got)); assertTrue(got[1] > .9f && got[2] < .1f && got[3] > .9f && got[5] < .4f, got.toList().toString())
        assertTrue(b.at(3_500_000, got)); assertTrue(got[1] < .1f && got[2] > .9f && got[3] < .1f && got[5] > .9f, got.toList().toString()); assertFalse(b.at(9_000_000, got)) }
    /** A postcard's words are written by letters, or by whole words where letters join. */
    @Test fun wordsPenned() { assertEquals(5, penned("After the rain", .4f)); assertEquals(14, penned("After the rain", 1f)); assertEquals(0, penned("بعد المطر يجري", .1f)); assertEquals("بعد", "بعد المطر يجري".take(penned("بعد المطر يجري", .5f))); assertTrue(breaks("雨后的路") && breaks("หลังฝน") && !breaks("மழை") && !breaks("Rain")) }
}
