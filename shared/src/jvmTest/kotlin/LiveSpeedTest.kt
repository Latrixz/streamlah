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
        override val positionMs = 0L; override val durationMs = 0L; override val bufferedMs = 0L; override val playing = true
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
        p.live = true; waitForIdle()
        assertEquals(1f, p.speed, "live: 1x")
        p.changeSpeed(1.5f); waitForIdle()
        assertEquals(1.5f, p.speed, "made faster by hand, it stays")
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
