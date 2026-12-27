package com.streamlah

import kotlin.test.*

/** Issue 36: a Mute button for the bars, on none until put there, and the player's controls drawn bigger where chosen. */
class ControlsMuteTest {
    private class Quiet : Player {
        var muted: Boolean? = null; var on = false
        override val positionMs = 0L; override val durationMs = 90_000L; override val bufferedMs = 0L; override val playing get() = on
        override val buffering = false; override val ended = false; override val failure: Failure? = null; override val height = 720; override val showing = true
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {}
        override fun mute(on: Boolean) { muted = on }
        override fun toggle() { on = !on }; override fun pause() { on = false }; override fun seekTo(ms: Long) {}; override fun release() {}
        override val deadSubtitles = emptySet<String>(); override val subtitleTracks = emptyList<Track>(); override val audioTracks = emptyList<Track>()
        override val heights = emptyList<Int>(); override val chosenHeight = 0; override val speed = 1f
        override fun selectSubtitle(id: String?) {}; override fun selectAudio(id: String) {}; override fun selectHeight(height: Int) {}; override fun changeSpeed(to: Float) {}; override fun delaySubtitles(ms: Long) {}; override fun look(prefs: Prefs) {}
    }

    /** Muted by the person, the next episode readied quietly by another player stays muted when it takes over; not muted, it is heard. */
    @Test fun muteKeptThroughTakeOver() {
        val first = Quiet(); val p = CastAware(first)
        p.silence(true)
        assertEquals(true, first.muted)
        val next = Quiet().also { it.mute(true) }
        p.takeOver(next, Stream("2", "https://a/2.m3u8", 720, "hls", emptyMap(), false), emptyList(), false, 0, emptyList())
        assertEquals(true, next.muted, "the next episode is still muted")
        p.silence(false)
        assertEquals(false, next.muted)
        val third = Quiet().also { it.mute(true) }
        p.takeOver(third, Stream("3", "https://a/3.m3u8", 720, "hls", emptyMap(), false), emptyList(), false, 0, emptyList())
        assertEquals(false, third.muted, "heard again")
    }

    /** On no bar and not in More until put on one, on every kind of device; the button says Mute, then Unmute in the accent. */
    @Test fun muteOnlyWherePut() {
        for (k in BarsKind.entries) {
            assertFalse(Ctl.Mute in barsOf(Prefs(), k, true).all, "$k")
            assertFalse(Ctl.Mute in barsOf(Prefs(minimal = true), k, true).all, "$k")
            assertTrue(Ctl.Mute.on(k, true), "$k can have it")
            val own = Prefs().withBars(barsOf(Prefs(), k, true).moved(Ctl.Mute, ControlBar.Bottom), k)
            assertTrue(Ctl.Mute in barsOf(own, k, true).bottom, "$k put on a bar")
        }
        var muted = false
        fun acts() = BarActs(10, true, {}, {}, {}, false, false, {}, false, mute = { muted = !muted }, muted = muted)
        assertEquals(tr("Mute"), keysOf(Ctl.Mute, acts()).single().label)
        keysOf(Ctl.Mute, acts()).single().go()
        assertEquals(tr("Unmute"), keysOf(Ctl.Mute, acts()).single().label)
        assertTrue(keysOf(Ctl.Mute, BarActs(10, true, {}, {}, {}, false, false, {}, false)).isEmpty(), "none where it can't be")
    }

    /** The time left, and where it is, always make the length; a video whose length isn't known yet has none left to say. */
    @Test fun timeLeft() {
        assertEquals("0:11  /  2:00:58", playTime(11_000, 7_258_000, false))
        assertEquals("0:11  /  −2:00:47", playTime(11_000, 7_258_000, true))
        assertEquals("0:11  /  −2:00:47", playTime(11_900, 7_258_100, true))
        assertEquals("0:00  /  0:00", playTime(0, 0, true))
        assertEquals("1:01  /  −0:00", playTime(61_000, 60_000, true))
        val p = Prefs().copy(turning = Turning(timeLeft = true))
        assertEquals(false, withPersonal(Prefs(), personal(p)).turning.timeLeft, "not sent to the person's other devices")
    }

    /** The size is this device's (a tablet's not a phone's): kept in its settings and backups, not sent with the person's. */
    @Test fun sizeIsTheDevices() {
        val p = Prefs().copy(turning = Turning(controlSize = 130))
        assertEquals(100, withPersonal(Prefs(), personal(p)).turning.controlSize, "not sent to the person's other devices")
        val back = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(PrefsSerializer, kotlinx.serialization.json.Json.encodeToString(PrefsSerializer, p))
        assertEquals(130, back.turning.controlSize)
        assertEquals(listOf(100, 115, 130), CONTROL_SIZES)
    }
}
