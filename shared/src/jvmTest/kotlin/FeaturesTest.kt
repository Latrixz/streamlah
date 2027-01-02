package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** The parts of the app that can be off ([Feature]), on one device; and the Library without a tab of its own. */
class FeaturesTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private class P(val real: Platform, override val isTv: Boolean) : Platform by real {
        val files = HashMap<String, String>()
        override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = Answer(503, ByteArray(0))
    }
    private fun store(tv: Boolean = true) = Store(P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), tv), scope).also { runBlocking { it.start().join() } }
    @AfterTest fun off() { Lite.on = false; Features.take(emptySet()); scope.cancel() }

    /** Just streaming: what is for watching stays, the rest leaves the categories and the navigation bar, and is there again after. */
    @Test fun justStreaming() {
        val s = store(); assertTrue(Features.off.isEmpty())
        val before = s.prefs; val shown = s.prefs.mediaShown()
        s.setFeatures(Features.beside())
        assertEquals(setOf(Feature.Live), Feature.entries.filter { it.on }.toSet())
        assertEquals(setOf(Media.Films, Media.Anime, Media.Shorts), s.prefs.mediaShown().toSet())
        assertTrue(mediaChoices().none { it == Media.Music || it == Media.Manga || it == Media.Novels || it == Media.Audiobooks })
        for (p in listOf(s.prefs, s.prefs.copy(categories = false))) assertTrue(p.tabs(false).none { it == Tab.Music || it == Tab.Browser })
        assertFalse(Part.Manga.on); assertFalse(Part.Browser.on); assertTrue(Part.Live.on); assertTrue(Part.Appearance.on)
        // Only what is shown: no choice of the person's is changed, so nothing of it is synced to another device.
        assertEquals(before, s.prefs)
        s.setFeatures(emptySet()); assertEquals(shown, s.prefs.mediaShown()); assertTrue(s.saved.featuresOff.isEmpty())
    }
    /** In a category whose part is turned off: on to one that is there. */
    @Test fun neverInOneThatIsOff() {
        val s = store(); s.setPrefs { it.copy(categories = true) }; s.useMedia(Media.Manga); assertEquals(Media.Manga, s.prefs.mediaNow)
        s.setFeatures(setOf(Feature.Manga)); assertNotEquals(Media.Manga, s.prefs.mediaNow); assertTrue(s.prefs.mediaNow.on)
        // With one Home, Explore isn't left on it either.
        s.setPrefs { it.copy(categories = false).exploring(Exploring.Manga) }; assertEquals(Exploring.Films, s.prefs.exploringNow)
        s.setFeatures(emptySet()); assertEquals(Exploring.Manga, s.prefs.exploringNow)
    }
    /** What was saved of a part that is off is kept, and not shown. */
    @Test fun titlesAreKept() {
        val s = store(tv = false); val comic = Title("Comic", "c", "X/Y", type = MangaParts.KIND); val film = Title("Film", "f", "X/Z", type = "Movie"); val channel = Title("News", "n", LIVE, type = "Live")
        val opened = s.opensHere(comic)
        s.setFeatures(setOf(Feature.Manga, Feature.Live))
        assertFalse(s.opensHere(comic)); assertFalse(s.opensHere(channel)); assertTrue(s.opensHere(film))
        s.setFeatures(emptySet()); assertEquals(opened, s.opensHere(comic)); assertTrue(s.opensHere(channel))
    }
    /** One a later Streamlah has: kept as it is, by this one's switches too. */
    @Test fun oneNotKnownStays() {
        assertEquals(setOf(Feature.Music), Features.of(setOf("Music", "Podcasts")))
        val s = Saved(featuresOff = setOf("Podcasts")); Features.take(s.featuresOff); assertTrue(Features.off.isEmpty())
    }
    /** Streamlah TV has only Live TV and Music to turn off. */
    @Test fun liteHasItsOwn() { Lite.on = true; assertEquals(listOf(Feature.Live, Feature.Music), Features.here()); assertEquals(setOf(Feature.Music), Features.beside()) }
    /** In a backup, and back on a device of the same kind; a TV's choice isn't put on a phone, nor a phone's on a TV. */
    @Test fun inItsBackup() = runBlocking<Unit> {
        val a = store(); a.setFeatures(setOf(Feature.Manga, Feature.Browser)); val kept = a.backup()
        val tv = store(); assertTrue(Features.off.isEmpty()); tv.restore(tv.planRestore(kept)!!, false)
        assertEquals(setOf("Manga", "Browser"), tv.saved.featuresOff); assertEquals(setOf(Feature.Manga, Feature.Browser), Features.off)
        val phone = store(tv = false); phone.setFeatures(setOf(Feature.Music)); phone.restore(phone.planRestore(kept)!!, false)
        assertEquals(setOf("Music"), phone.saved.featuresOff)
    }

    /** The Library can be put away on a TV and a computer, never on a phone; Home and Settings nowhere. */
    @Test fun libraryTab() {
        val p = Prefs(hiddenTabs = Tab.entries.toSet())
        assertEquals(listOf(Tab.Home, Tab.Settings), p.tabs(false).filter { it != Tab.Browser })
        assertTrue(Tab.Library in p.tabs(true)); assertTrue(Tab.Library in Prefs().tabs(false))
    }
    /** Without a tab it is come to from a page: Back goes there again, as it was, once, and never into a video. */
    @Test fun libraryAndBack() {
        val nav = Nav(); val page = Screen.InList("https://example.com/repo.json"); nav.tab = Tab.Search; nav.push(page)
        nav.toLibrary(); assertEquals(Tab.Library, nav.tab); assertTrue(nav.stack.isEmpty())
        nav.toLibrary()
        assertTrue(nav.leaveLibrary()); assertEquals(Tab.Search, nav.tab); assertSame(page, nav.stack.single())
        assertFalse(nav.leaveLibrary())
        nav.toDownloads(); assertEquals(Tab.Library, nav.tab); assertTrue(nav.downloadsPart)
    }
}
