package com.streamlah

import kotlin.test.*

/** The sound moved against the picture (Neko Daioh, Discord: "sometimes sources audio timing moves slightly"). */
class SoundTimingTest {
    private class Fake : Player {
        override val positionMs = 0L; override val durationMs = 0L; override val bufferedMs = 0L; override val playing = true; override val buffering = false; override val ended = false
        override val failure: Failure? = null; override val height = 0; override val showing = true; override val subtitleTracks = emptyList<Track>(); override val deadSubtitles = emptySet<String>()
        override val audioTracks = emptyList<Track>(); override val heights = emptyList<Int>(); override val chosenHeight = 0; override val speed = 1f
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {}
        override fun selectSubtitle(id: String?) {}; override fun selectAudio(id: String) {}; override fun selectHeight(height: Int) {}; override fun changeSpeed(to: Float) {}
        override fun delaySubtitles(ms: Long) {}; override fun look(prefs: Prefs) {}; override fun toggle() {}; override fun pause() {}; override fun seekTo(ms: Long) {}; override fun release() {}
        override var soundDelayMs = 0L
        override fun delaySound(ms: Long) { soundDelayMs = ms }
        override val delaysSound = true
    }

    /** Each stream has its own, there again when it plays again, and no other takes it over. */
    @Test fun eachStreamsOwn() {
        val p = Fake(); val t = SoundTiming()
        t.plays(p, "a"); t.move(p, 150); assertEquals(150, p.soundDelayMs)
        t.plays(p, "b"); assertEquals(0, t.ms); assertEquals(0, p.soundDelayMs)
        t.plays(p, "a"); assertEquals(150, t.ms); assertEquals(150, p.soundDelayMs)
        t.move(p, -60_000); assertEquals(-5_000, p.soundDelayMs)
        // Another player (the next episode's, readied) is told too.
        val next = Fake(); t.plays(next, "a"); assertEquals(-5_000, next.soundDelayMs)
    }
    @Test fun saidAndTyped() {
        assertEquals(listOf("+150 ms", "−50 ms"), listOf(150L, -50L).map(::soundDelayLabel))
        assertEquals(listOf(150L, -80L, 20L, null, null), listOf("150", "−80", "+20 ms", "", "x").map(::soundDelayTyped))
    }
    /** ExoPlayer's picture follows this clock: ahead of what is heard by a later sound, behind it by an earlier one, never back before the start. */
    @Test fun clock() {
        var d = 0L; val c = SoundClock { d }
        c.begins(10_000_000); assertEquals(10_500_000, c.told(10_500_000))
        d = 200_000; assertEquals(10_700_000, c.told(10_500_000))
        d = -200_000; assertEquals(10_000_000, c.told(10_100_000)); assertEquals(10_300_000, c.told(10_500_000))
        c.anew(); c.begins(2_000_000); assertEquals(2_000_000, c.told(2_000_000)); assertEquals(2_800_000, c.told(3_000_000))
    }
}
