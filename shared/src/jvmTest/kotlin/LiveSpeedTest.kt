package com.streamlah

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** Discord, "Make Live TV/sources play automatically at 1x": faster, a live stream ran into its edge and waited there, over and over. */
@OptIn(ExperimentalTestApi::class)
class LiveSpeedTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    internal class Paced : Player {
        override var live by mutableStateOf(false)
        override var speed by mutableFloatStateOf(1f)
        override var positionMs by mutableLongStateOf(0L); override var durationMs by mutableLongStateOf(0L); override var bufferedMs by mutableLongStateOf(0L); override val playing = true
        override val buffering = false; override val ended = false; override val failure: Failure? = null; override val height = 720; override val showing = true
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {}
        override fun toggle() {}; override fun pause() {}; override fun seekTo(ms: Long) {}; override fun release() {}
        override val deadSubtitles = emptySet<String>(); override val subtitleTracks = emptyList<Track>(); override val audioTracks = emptyList<Track>()
        override val heights = emptyList<Int>(); override val chosenHeight = 0
        override fun selectSubtitle(id: String?) {}; override fun selectAudio(id: String) {}; override fun selectHeight(height: Int) {}; override fun changeSpeed(to: Float) { speed = to }; override fun delaySubtitles(ms: Long) {}; override fun look(prefs: Prefs) {}
    }

    private fun ComposeUiTest.opened(title: Title): Paced {
        val s = Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope)
        s.setPrefs { it.copy(speeds = Speeds(films = 1.75f)) }
        val p = Paced()
        setContent { StartSpeed(s, p, title) }
        waitForIdle()
        return p
    }

    /** A source's match starts at the person's speed, as anything does until it says it is live; then it plays at 1x. */
    @Test fun liveStreamAtNormal() = runComposeUiTest {
        val p = opened(Title("India vs Sri Lanka", "https://a/match", "CNCVerse", type = "Movie"))
        assertEquals(1.75f, p.speed)
        p.durationMs = 60_000; p.live = true; waitForIdle()
        assertEquals(1f, p.speed, "live: 1x")
        p.changeSpeed(1.5f); waitForIdle()
        assertEquals(1.5f, p.speed, "made faster by hand, it stays")
    }

    /** Discord, Neko: made faster by hand, it caught up and stalled every few seconds. Caught up, it goes on at 1x; behind again, it may be faster. */
    @Test fun caughtUpAtNormal() = runComposeUiTest {
        val p = opened(Title("Sony Yay", "https://a/yay", "Some source", type = "Live"))
        p.durationMs = 40_000; p.positionMs = 20_000; p.live = true; waitForIdle(); p.changeSpeed(1.5f); waitForIdle()
        assertEquals(1.5f, p.speed, "still behind")
        p.positionMs = 37_500; waitForIdle(); assertEquals(1f, p.speed, "caught up")
        p.changeSpeed(2f); waitForIdle(); assertEquals(1f, p.speed, "nothing to be faster for")
        p.changeSpeed(.5f); waitForIdle(); assertEquals(.5f, p.speed, "slower is fine")
        p.positionMs = 10_000; p.changeSpeed(2f); waitForIdle(); assertEquals(2f, p.speed, "gone back")
    }

    /** With no window told (mpv, a channel sent as one long file), by what is loaded; a film near its end, or short of loaded video, keeps its speed. */
    @Test fun caughtUpByWhatIsLoaded() = runComposeUiTest {
        val p = opened(Title("Channel 8", "https://a/ch8", LIVE))
        p.positionMs = 10_000; p.bufferedMs = 25_000; p.changeSpeed(1.5f); waitForIdle(); assertEquals(1.5f, p.speed)
        p.positionMs = 23_000; waitForIdle(); assertEquals(1f, p.speed)
    }
    @Test fun filmNearItsEnd() = runComposeUiTest {
        val p = opened(Title("Home Alone", "https://a/ha", "Some source", type = "Movie"))
        p.durationMs = 60_000; p.positionMs = 59_000; p.bufferedMs = 60_000; waitForIdle(); assertEquals(1.75f, p.speed)
    }

    /** A match that turned out to be live, from a source that calls it a film: a speed chosen in it isn't the films'. */
    @Test fun liveMatchNotKept() = runComposeUiTest {
        val s = Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope); val p = Paced().apply { live = true }
        val t = Title("India vs Sri Lanka", "https://a/match", "CNCVerse", type = "Movie")
        s.chooseSpeed(p, t, 1.5f); assertEquals(1.5f, p.speed); assertEquals(Speeds(), s.prefs.speeds); assertNull(s.speedKeptFor(p, t))
    }

    /** What a live stream lets one do, by how much of it is kept; a film from a playlist is no live stream. */
    @Test fun kinds() {
        val p = Paced(); val match = Title("India vs Sri Lanka", "https://a/match", "CNCVerse", type = "Movie"); val ch = Title("Channel 8", "https://a/ch8", LIVE)
        assertEquals(LiveKind.None, p.liveKind(match)); assertEquals(LiveKind.Edge, p.liveKind(ch))
        p.durationMs = 44_000; assertEquals(LiveKind.Edge, p.liveKind(ch), "not known as live yet"); assertEquals(LiveKind.None, p.liveKind(match))
        p.durationMs = 5_400_000; assertEquals(LiveKind.None, p.liveKind(ch)); assertTrue(p.seeks && p.paces(ch))
        p.live = true; assertEquals(LiveKind.Rewinds, p.liveKind(match)); assertTrue(p.seeks && p.paces(match))
        p.durationMs = 39_000; assertEquals(LiveKind.Edge, p.liveKind(match)); assertFalse(p.seeks || p.paces(match))
        p.durationMs = 3_600_000; assertNull(p.behind(3_590_000)); assertEquals("−10:00", p.behind(3_000_000))
        val all = Bars(listOf(Ctl.Mute, Ctl.Skip), listOf(Ctl.Rewind, Ctl.Play, Ctl.Ahead), listOf(Ctl.Time, Ctl.Speech, Ctl.Speed, Ctl.More))
        assertEquals(all, all.forLive(LiveKind.None))
        assertEquals(Bars(listOf(Ctl.Mute), listOf(Ctl.Play), listOf(Ctl.Time, Ctl.More)), all.forLive(LiveKind.Edge))
        assertEquals(Bars(listOf(Ctl.Mute), listOf(Ctl.Rewind, Ctl.Play, Ctl.Ahead), listOf(Ctl.Time, Ctl.Speed, Ctl.More)), all.forLive(LiveKind.Rewinds))
    }

    /** A Live TV channel never starts faster; a film stays at the person's speed. */
    @Test fun channelNeverFaster() = runComposeUiTest {
        assertEquals(1f, opened(Title("Channel 8", "https://a/ch8", LIVE)).speed)
        assertEquals(1f, opened(Title("Sports", "https://a/s", "Some source", type = "Live")).speed)
    }

    @Test fun filmKeepsSpeed() = runComposeUiTest {
        assertEquals(1.75f, opened(Title("Home Alone", "https://a/ha", "Some source", type = "Movie")).speed)
    }

    /** Another type isn't made faster by the films' speed. */
    @Test fun animeAtItsOwn() = runComposeUiTest { assertEquals(1f, opened(Title("Frieren", "https://a/f", "Some source", type = "Anime")).speed) }

    /** A speed chosen in the player is kept for the type that plays; Live TV's isn't kept. */
    @Test fun chosenKeptForItsType() = runComposeUiTest {
        val s = Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope); val p = Paced()
        s.chooseSpeed(p, Title("Frieren", "https://a/f", "Some source", type = "Anime"), 1.25f)
        assertEquals(1.25f, p.speed); assertEquals(Speeds(anime = 1.25f), s.prefs.speeds)
        s.chooseSpeed(p, Title("Home Alone", "https://a/ha", "Some source", type = "Movie"), 2f); assertEquals(Speeds(films = 2f, anime = 1.25f), s.prefs.speeds)
        s.chooseSpeed(p, Title("Channel 8", "https://a/ch8", LIVE), 3f); assertEquals(3f, p.speed); assertEquals(Speeds(films = 2f, anime = 1.25f), s.prefs.speeds)
    }
}
