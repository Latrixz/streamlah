package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.Executors
import kotlin.test.*

/** What the system's media controls are told of a video, and what their buttons (earbuds', Android's card) do (SystemControls.kt). */
class SystemControlsTest {
    private val scope = CoroutineScope(SupervisorJob() + Executors.newSingleThreadExecutor { r -> Thread(r).apply { isDaemon = true } }.asCoroutineDispatcher())
    @AfterTest fun over() { scope.cancel() }
    /** Tests never take this computer's play and skip keys from the app playing beside them. */
    @Test fun testsLeaveTheKeys() = assertNull(desktopControls())
    private class Video : Player {
        override var positionMs = 0L; override var durationMs by mutableStateOf(1_400_000L); override val bufferedMs = 0L; override var playing by mutableStateOf(true); override val buffering = false
        override var ended by mutableStateOf(false); override var live by mutableStateOf(false); override val failure: Failure? = null; override val height = 1080; override var showing by mutableStateOf(false)
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {}
        override fun toggle() { playing = !playing }; override fun pause() { playing = false }; override fun seekTo(ms: Long) { positionMs = ms }; override fun release() {}
        override val deadSubtitles = emptySet<String>(); override val subtitleTracks = emptyList<Track>(); override val audioTracks = emptyList<Track>()
        override val heights = emptyList<Int>(); override val chosenHeight = 0; override val speed = 1f
        override suspend fun subtitleFile(): String? = null
        override fun selectSubtitle(id: String?) {}; override fun selectAudio(id: String) {}; override fun selectHeight(height: Int) {}; override fun changeSpeed(to: Float) {}; override fun delaySubtitles(ms: Long) {}; override fun look(prefs: Prefs) {}
    }
    private class Page(override val shown: Screen.Play) : RemotePlayer {
        override val its = Video(); override val offered: Streams? = null; override val chosen = 0; override var failed by mutableStateOf<String?>(null); override val loading get() = !its.showing
        override fun turn() = its.toggle(); override fun moveTo(ms: Long) = its.seekTo(ms); override fun episode(i: Int) { shown.index = i }
        override fun chooseStream(i: Int) {}; override fun subtitle(id: String?) {}; override fun audio(id: String) {}
    }
    private fun store() = Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope)
    private fun play(n: Int = 3, at: Int = 0, type: String = "TvSeries") = Screen.Play(Title("Lost", "https://k/l", "src", "https://k/p.jpg", null, type, 2004),
        (1..n).map { Episode("Part $it", 1, if (n == 1) null else it, "l-$it", null, null, null) }, at, 0)
    private suspend fun <T> on(f: suspend () -> T): T = withContext(scope.coroutineContext.minusKey(Job)) { f().also { Snapshot.sendApplyNotifications() } }
    private suspend fun until(what: String, ms: Long = 8000, f: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!on { f() }) { if (System.currentTimeMillis() > end) fail("not: $what"); delay(20) } }

    @Test fun toldAndPressed() = runBlocking {
        val s = store(); val keys = WatchingKeys(s); val told = ArrayList<Pair<Watching?, Long>>(); val page = Page(play())
        scope.launch { tellWatching(s) { w, at -> told += w to at } }
        on { s.remoteHost.attach(page) }; delay(100)
        // Not before it shows here: played in another app, that one has the earbuds.
        assertTrue(on { told.all { it.first == null } })
        on { page.its.showing = true }; until("told") { told.last().first?.going == true }
        on { told.last().first!! }.let { assertEquals("Lost", it.title); assertTrue("Part 1" in it.line!!); assertTrue(it.hasNext); assertFalse(it.hasPrevious); assertTrue(it.seeks && it.mine); assertEquals("https://k/p.jpg", it.art) }
        // Earbuds that say Play as it plays, or Pause as it is paused, change nothing.
        on { keys.play() }; assertTrue(page.its.playing)
        on { keys.pause() }; assertFalse(page.its.playing); on { keys.pause() }; assertFalse(page.its.playing); until("paused") { told.last().first?.going == false }
        on { keys.toggle() }; assertTrue(page.its.playing)
        on { keys.previous() }; assertEquals(0, page.shown.index)
        on { keys.next() }; until("the next") { told.last().first?.let { "Part 2" in it.line!! && it.hasPrevious } == true }
        // Loading: still there, waiting.
        on { page.its.showing = false }; until("waits") { told.last().first?.waiting == true }
        on { page.its.showing = true; keys.next(); keys.next() }; assertEquals(2, page.shown.index); until("the last") { told.last().first?.hasNext == false }
        // Where it is, told again as it jumps.
        on { keys.seek(600_000) }; until("the seek") { told.last().second == 600_000L }
        on { page.failed = "No stream plays" }; until("failed") { told.last().first == null }
        on { page.failed = null; s.remoteHost.detach(page) }; delay(100); assertNull(on { told.last().first })
    }
    @Test fun filmLiveAndPrivate() = runBlocking {
        val s = store()
        fun now(p: Screen.Play, f: Page.() -> Unit = {}) = Page(p).run { its.showing = true; f(); s.remoteHost.attach(this); s.watchingNow(null).also { s.remoteHost.detach(this) }!! }
        on { now(play(1)) }.let { assertNull(it.line); assertFalse(it.hasNext || it.hasPrevious) }
        on { now(play(1, type = "Live")) { its.live = true } }.let { assertFalse(it.seeks); assertEquals(0, it.durationMs) }
        // A phone's private title on this screen: neither its name nor its picture.
        on { now(play().also { it.whose = Whose(s.saved.profile, REMOTE_SPACE) }) }.let { assertEquals("Streamlah", it.title); assertNull(it.line); assertNull(it.art); assertNull(it.picture); assertTrue(it.hasNext) }
    }
    /** Show videos in media controls, off: nothing of what plays is said (a scrobbler took films for songs), and the earbuds' buttons go on. */
    @Test fun notShown() = runBlocking {
        val s = store(); val keys = WatchingKeys(s); val told = ArrayList<Watching?>(); val page = Page(play())
        scope.launch { tellWatching(s) { w, _ -> told += w } }
        on { page.its.showing = true; s.remoteHost.attach(page) }; until("told") { told.lastOrNull()?.title == "Lost" }
        assertTrue(on { told.last()!!.shown })
        // Turned off as it plays.
        on { s.setPrefs { it.copy(orders = it.orders.copy(videoCard = false)) } }; until("hushed") { told.last()?.shown == false }
        on { told.last()!! }.let { assertEquals("", it.title); assertNull(it.line); assertNull(it.art); assertNull(it.picture); assertEquals(0, it.durationMs); assertTrue(it.mine && it.going && it.hasNext && it.seeks) }
        on { keys.toggle() }; until("paused") { told.last()?.going == false }
        on { keys.next() }; assertEquals(1, page.shown.index)
        on { s.setPrefs { it.copy(orders = it.orders.copy(videoCard = true)) } }; until("back") { told.last()?.title == "Lost" }
    }
}
