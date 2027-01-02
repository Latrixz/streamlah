package com.streamlah

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** What other apps open with Streamlah once it is the phone's music app or browser (jeckson, 2027-01-01). */
@OptIn(ExperimentalTestApi::class)
class OpenedHereTest {
    private fun store(tele: Boolean = false, entered: Boolean = true): Store {
        val scope = CoroutineScope(Dispatchers.Unconfined); val dir = File.createTempFile("opened", "").apply { delete(); mkdirs() }
        val store = Store(DesktopPlatform(dir, File("/tmp/none"), scope).let { d -> object : Platform by d { override val isTv = tele; override fun audio(): AudioOut? = null } }, scope)
        runBlocking { store.start().join() }; store.enter(store.saved.profile); if (entered) store.languagesChosen(); assertEquals(entered, store.entered)
        return store
    }
    private fun song(name: String, title: String? = null, place: String? = null, art: ByteArray? = null) = HandedSong("content://files/$name", place, name, 5_000_000, AudioTags(title, if (title != null) "Someone" else null, null, 200_000), art)

    /** A link is what it brings, a video, or else a page. */
    @Test fun links() {
        val s = store()
        s.visit("https://example.com/watch?v=1"); assertEquals("https://example.com/watch?v=1", s.openingPage); assertNull(s.opening); assertNull(s.offered); s.openingPage = null
        s.visit("https://github.com/a/b/blob/main/index.ts"); assertNotNull(s.openingPage); assertNull(s.opening); s.openingPage = null
        s.visit("https://example.com/a/film.mp4?x=1"); assertTrue(s.opening is Screen.Play); assertNull(s.openingPage); s.opening = null
        s.visit("https://cs.repo/abc"); assertEquals(Gives.List, s.offered?.gives); assertNull(s.openingPage)
    }
    /** A song is played as the device's own by its file, in no list and not among those heard lately. */
    @Test fun songs() = runBlocking<Unit> {
        val s = store(); val art = byteArrayOf(1, 2, 3)
        val a = s.ownSongs.open(song("x.mp3", "Yellow", art = art))
        assertEquals(listOf("Yellow", "Someone", OWN_SONGS), listOf(a.title, a.artist, a.source)); assertEquals("content://files/x.mp3", s.ownSongs.fileFor(a)); assertEquals("content://files/x.mp3", s.ownSongs.file(a))
        assertContentEquals(art, s.ownSongs.artHere(a.id)); assertTrue(s.ownSongs.isHere(a)); assertTrue(s.ownSongs.passing(a)); assertTrue(s.ownSongs.songs.isEmpty())
        val b = s.ownSongs.open(song("03 - Coldplay - Clocks.mp3")); assertEquals("Clocks" to "Coldplay", b.title to b.artist); assertNull(b.art)
        // Another source's song of the same id isn't it.
        assertNull(s.ownSongs.fileFor(a.copy(source = "audius")))
    }
    private fun shown(tele: Boolean, entered: Boolean = true, go: ComposeUiTest.(Store, Nav) -> Unit) = runComposeUiTest {
        val s = store(tele, entered); val nav = Nav()
        setContent { CompositionLocalProvider(LocalStore provides s) { OpenedHere(s, nav) } }
        go(s, nav)
    }
    @Test fun pageOverAVideo() = shown(false) { s, nav ->
        nav.stack.add(playDirect(s, "https://example.com/a.mp4", null)); s.openingPage = "https://example.com/one"; waitUntil { s.openingPage == null }
        assertEquals(listOf<Screen>(Screen.Browse), nav.stack.toList()); assertEquals("https://example.com/one", s.openTabs.front?.url)
        s.openingPage = "https://example.com/two"; waitUntil { s.openingPage == null }
        assertEquals(1, nav.stack.count { it == Screen.Browse }); assertEquals(2, s.openTabs.tabs.size); assertEquals("https://example.com/two", s.openTabs.front?.url)
    }
    @Test fun pageOnATelevision() = shown(true) { s, nav -> s.openingPage = "https://example.com/one"; waitUntil { s.openingPage == null }; assertEquals("https://example.com/one", (nav.stack.single() as Screen.Site).url) }
    @Test fun songOverAVideo() = shown(false) { s, nav ->
        nav.stack.add(playDirect(s, "https://example.com/a.mp4", null)); val a = runBlocking { s.ownSongs.open(song("x.mp3", "Yellow")) }
        s.openingSong = a; waitUntil { s.openingSong == null }
        assertTrue(nav.stack.isEmpty()); assertEquals(a, s.music.player.now); assertTrue(s.music.player.open); assertTrue(s.music.saved.recent.isEmpty())
    }
    /** Nothing before a profile is in use. */
    @Test fun waitsForTheProfile() = shown(false, entered = false) { s, nav -> s.openingPage = "https://example.com"; waitForIdle(); assertTrue(nav.stack.isEmpty()); s.languagesChosen(); waitUntil { s.openingPage == null }; assertEquals(1, nav.stack.size) }
}
