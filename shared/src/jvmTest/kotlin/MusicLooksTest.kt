package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Music's pages as a window or phone shows them, with a source of stand-ins; in English, Tamil, Chinese and Arabic. Pictures: LOOKS=<folder>. */
@OptIn(ExperimentalTestApi::class)
class MusicLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun song(n: Int) = Song("s$n", listOf("Midnight Harbour Lights", "Rain on Tin Roofs", "Kopi at Dawn", "The Long Road Home (Extended Mix)", "Paper Lanterns")[n % 5], "fake", listOf("Nadia Rahman", "The Lantern Collective", "Wei Lun")[n % 3], "a${n % 3}", "Harbour Songs", "al1", null, (150 + n * 17) * 1000L)
    private object Out : AudioOut {
        override var events: AudioEvents? = null
        override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) {}
        override fun follow(s: MusicStream?, about: NowPlaying?) {}
        override fun play() {}; override fun pause() {}; override fun seek(ms: Long) {}; override fun stop() {}
        override val positionMs = 63_000L; override val durationMs = 201_000L; override val playing = true; override val buffering = false
        override fun show(n: NowPlaying?) {}
        override val sound = SoundIs("mp3", 320_000, 44_100)
    }
    private inner class Fake(private val bare: Boolean = false) : MusicSource {
        override val id = "fake"; override val name = "Stand-in"
        override suspend fun home() = if (bare) emptyList() else listOf(
            MusicShelf("Trending this week", (0..8).map(::song)),
            MusicShelf("Top albums", items = (0..6).map { MusicItem(MusicKind.Album, "al$it", "Harbour Songs Vol. ${it + 1}", id, "Nadia Rahman") }),
            MusicShelf("Genres", items = audiusGenres.take(6).map { MusicItem(MusicKind.Genre, it, tr(it), id) }),
        )
        override suspend fun search(query: String) = MusicFound((0..6).map(::song), listOf(MusicItem(MusicKind.Album, "al1", "Harbour Songs", id, "Nadia Rahman")), listOf(MusicItem(MusicKind.Artist, "a0", "Nadia Rahman", id, "12,000 followers")), stations = listOf(Song("r1", "Radio Lantern 98.7", id, "🇸🇬 Singapore · AAC 64 kbps", live = true)))
        override suspend fun page(item: MusicItem) = if (item.kind == MusicKind.Artist) MusicPage(item, (0..9).map(::song), "Singer and songwriter from the harbour town, writing about the sea and the people who wait by it.", null, listOf(MusicItem(MusicKind.Album, "al1", "Harbour Songs", id, "2024")))
            else MusicPage(item.copy(sub = "Nadia Rahman"), (0..11).map(::song), null, 2024)
        override suspend fun stream(t: Song) = MusicStream("about:blank")
        override suspend fun lyrics(t: Song) = (0..30).joinToString("\n") { n -> lrcStamp(n * 4000L) + listOf("Lanterns on the water", "the harbour holds its breath", "and I am walking home again", "past the boats that sleep")[n % 4] }
    }
    private class P(private val real: Platform, tv: Boolean = false, touch: Boolean = false) : Platform by real {
        override val isTv = tv; override val hasWindow = !tv; override val keyed = tv; override val hasTouch = touch || !tv && real.hasTouch
        override fun audio(): AudioOut = Out
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer = if ("itunes.apple.com" in url) Answer(200, FOUND_APPLE.toByteArray()) else if ("api.deezer.com/search" in url) Answer(200, FOUND_DEEZER.toByteArray())
            else if ("lrclib.net/api/search" !in url) real.send(url, headers, body, method)
            else Answer(200, """[{"trackName":"Rain on Tin Roofs","artistName":"The Lantern Collective","albumName":"Harbour Songs","duration":201,"syncedLyrics":"[00:01.00]Rain"},{"trackName":"Rain on Tin Roofs (Live)","artistName":"The Lantern Collective","albumName":"Live at the Pier","duration":288,"syncedLyrics":"[00:02.00]Rain"},{"trackName":"Rain on Tin Roofs","artistName":"The Lantern Collective","duration":201,"plainLyrics":"Rain"}]""".encodeToByteArray())
        override fun pickFiles(ends: Set<String>, onPicked: (List<PickedFile>) -> Unit): Boolean { val f = File.createTempFile("words", ".lrc"); f.writeText("[00:12.00]The streetlights hum a tune we knew\n[00:17.00]and every window keeps the blue\n[00:23.00]After the rain, the road runs gold"); onPicked(listOf(PickedFile("After the Rain.lrc", f.path, true))); return true }
        // Nowhere to keep songs: Download pressed here asks, and downloads nothing.
        override fun places() = emptyList<KeepPlace>()
        override fun homePlace(): KeepPlace? = null
    }

    private fun shot(name: String, lang: String, wide: Boolean, page: @Composable BoxScope.(Nav) -> Unit, mini: Boolean = true, bare: Boolean = false, tv: Boolean = false, touch: Boolean = false, more: ComposeUiTest.(Store) -> Unit = {}) = runComposeUiTest {
        val store = Store(P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), tv, touch), scope); val nav = Nav()
        runBlocking { store.start().join(); Lang.use(lang); store.music.sources.adding(Fake(bare)); store.music.shown = "fake" }; NavHolder.nav = nav
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide, androidx.compose.ui.platform.LocalLayoutDirection provides if (Lang.rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) {
            Box(Modifier.size(if (tv) 960.dp else if (wide) 1280.dp else 390.dp, if (tv) 540.dp else if (wide) 800.dp else 844.dp).background(Ink.base)) { page(nav); if (mini && !store.music.player.open) MiniPlayer(Modifier.align(Alignment.BottomCenter).padding(10.dp)) }
        } }
        repeat(15) { Thread.sleep(100); waitForIdle() }
        more(store)
        repeat(10) { Thread.sleep(100); waitForIdle() }
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        runBlocking { Lang.use("en") }
    }
    private fun ComposeUiTest.playing(store: Store, open: Boolean = false) { runOnIdle { store.music.player.open = open; store.music.player.play((0..5).map(::song), 1, from = MusicItem(MusicKind.Album, "al1", "Harbour Songs", "fake")) } }

    @Test fun home() = shot("music-home", "en", true, { MusicScreen(it) }) { s -> playing(s); onNodeWithText("Trending this week").assertExists() }
    /** The small player as glass in the cover's colour, over Music's page (LiquidGlass.kt). */
    @Test fun miniGlass() = shot("music-mini-glass", "en", false, { nav -> LaunchedEffect(Unit) { Ink.use(Prefs(room = Room.Glass)) }
        val behind = rememberBehind(); Box(Modifier.ground().keptBehind(behind)) { MusicScreen(nav) }
        CompositionLocalProvider(LocalBehind provides behind) { MiniPlayer(Modifier.align(Alignment.BottomCenter).padding(bottom = 90.dp)) } }, mini = false) { s -> playing(s); repeat(5) { Thread.sleep(100); waitForIdle() } }.also { Ink.use(Prefs()) }
    /** A source with no front page (SoundCloud's of Mornye) says what to do instead; one with a page doesn't. */
    @Test fun noFrontPage() { for ((lang, wide) in listOf("en" to true, "ta" to false, "zh" to false, "ar" to false)) shot("music-bare-$lang", lang, wide, { MusicScreen(it) }, bare = true) { onNodeWithText(tr("This source has no front page. Search for its songs instead.")).assertIsDisplayed() }
        shot("music-not-bare", "en", false, { MusicScreen(it) }) { onNodeWithText(tr("This source has no front page. Search for its songs instead.")).assertDoesNotExist() } }
    /** Mornye's list: a catalogue says its songs play from the other sources, one that plays says what it is. */
    @Test fun catalogues() { for (lang in listOf("en", "ta", "zh")) shot("music-catalogues-$lang", lang, false, { nav -> val store = LocalStore.current
        remember { store.changeMusicSources(quiet = true) { s -> s.copy(musicLists = listOf(MusicList("https://m/registry.json", "Mornye", listOf(MusicSourceInfo("spotify-web", "Spotify Web", "https://m/s.sflx", about = "Lossless", catalogue = true), MusicSourceInfo("soundcloud", "SoundCloud", "https://m/c.sflx", about = "Tracks"))))) } }
        ExtensionsScreen(remember { Screen.Extensions(Kind.Music) }, nav) }, mini = false) {
        onNodeWithText(tr("Its songs play from your other sources"), substring = true).assertIsDisplayed(); onNodeWithText("Tracks", substring = true).assertExists(); onNodeWithText("Lossless", substring = true).assertDoesNotExist() } }
    @Test fun homeTamil() = shot("music-home-ta", "ta", false, { MusicScreen(it) }) { s -> playing(s) }
    @Test fun homeChinese() = shot("music-home-zh", "zh", false, { MusicScreen(it) }) { s -> playing(s) }
    @Test fun homeArabic() = shot("music-home-ar", "ar", false, { MusicScreen(it) }) { s -> playing(s) }
    @Test fun search() = shot("music-search", "en", false, { MusicScreen(it) }) { s ->
        runOnIdle { s.music.query.edit { replace(0, length, "harbour") } }; runBlocking { s.music.search() }
        repeat(5) { Thread.sleep(100); waitForIdle() }
        onAllNodesWithText("Stand-in").onFirst().assertExists(); onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Harbour Songs")); onNodeWithText("Harbour Songs").assertExists()
    }
    @Test fun album() = shot("music-album", "en", false, { remember { Screen.MusicOf(MusicItem(MusicKind.Album, "al1", "Harbour Songs", "fake")) }.let { sc -> MusicPageScreen(sc, it) } })
    /** With a computer's keys: Down from the way back goes into the album. */
    @Test fun downFromBack() { var moves: androidx.compose.ui.focus.FocusManager? = null
        shot("music-album-down", "en", true, { moves = androidx.compose.ui.platform.LocalFocusManager.current; remember { Screen.MusicOf(MusicItem(MusicKind.Album, "al1", "Harbour Songs", "fake")) }.let { sc -> MusicPageScreen(sc, it) } }, mini = false) {
            val back = onNode(hasContentDescription(tr("Back")) and hasClickAction()); back.requestFocus(); waitForIdle()
            runOnIdle { moves!!.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) }; waitForIdle(); back.assertIsNotFocused(); assertTrue(onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty())
        } }
    @Test fun artistTamil() = shot("music-artist-ta", "ta", false, { remember { Screen.MusicOf(MusicItem(MusicKind.Artist, "a0", "Nadia Rahman", "fake")) }.let { sc -> MusicPageScreen(sc, it) } }) { s -> playing(s) }
    @Test fun library() = shot("music-library", "en", false, { MusicScreen(it) }) { s ->
        runOnIdle { s.music.like(song(1)); s.music.like(song(2)); s.music.newList("Road trip", listOf(song(3))); s.music.follow(MusicItem(MusicKind.Artist, "a0", "Nadia Rahman", "fake")); s.music.shown = MusicStore.LIBRARY }
        repeat(5) { Thread.sleep(100); waitForIdle() }
        // Playlists are behind their button; what is liked and who is followed are on the front.
        onNodeWithText(tr("Playlists")).assertExists(); onNodeWithText("Road trip").assertDoesNotExist(); onAllNodesWithText(tr("Liked songs")).onFirst().assertExists()
    }
    /** A playlist with songs kept from the Browser: two here, a website's coming here, one whose link gave nothing, the rest not yet; [going] whether one is coming. */
    private fun ComposeUiTest.kept(s: Store, going: Boolean): String {
        val web = WebSound.songOf("https://cdn.site.com/Lofi%20Kaki%20-%20Night%20Market.mp3", "https://site.com/p/9", null, null)
        val gone = WebSound.songOf("https://cdn.site.com/Lofi%20Kaki%20-%20Rooftop%20Pasar.mp3", "https://site.com/p/10", null, null)
        val songs = listOf(web, gone) + (0..4).map { song(it).copy(keepable = true) }
        var id = ""
        runOnIdle {
            id = s.music.newList("Late night drive", songs)
            fun d(x: Song, st: Saved2, why: String? = null) = Download("d" + x.id.hashCode(), musicFolder(x), x.title, null, null, x.key, state = st, why = why, song = x, part = .4f)
            s.downloads.seed(listOfNotNull(d(songs[2], Saved2.Done), d(songs[3], Saved2.Done), if (going) d(web, Saved2.Running) else null, d(gone, Saved2.Failed, tr("Its link has expired. Open its page to download it again"))))
        }
        return id
    }
    /** Download on a playlist's page: counted while songs come (a website's coming here, one whose link gave nothing), then asked once to keep it downloaded; Downloaded's Get the rest. In English, Tamil and Chinese. */
    @Test fun downloadAll() = runComposeUiTest {
        val store = Store(P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope); val nav = Nav()
        runBlocking { store.start().join(); store.music.sources.adding(Fake()) }
        var shown by mutableStateOf<String?>(null)
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides false) {
            Box(Modifier.size(390.dp, 844.dp).background(Ink.base)) { shown?.let { id -> key(id) { OwnMusicScreen(remember { Screen.OwnMusic(id) }, nav) } } }
        } }
        for (lang in listOf("en", "ta", "zh")) for (going in listOf(true, false)) {
            runBlocking { Lang.use(lang) }
            val id = kept(store, going); runOnIdle { shown = id }
            repeat(8) { Thread.sleep(100); waitForIdle() }
            if (going) { onNodeWithText(tr("{1} of {2} · Stop", 2, 7)).assertExists(); onNodeWithText(tr("Downloading here")).assertExists() }
            else onNodeWithText(tr("Download {1} more", 5)).assertExists()
            onNodeWithText(tr("Its link has expired. Open its page to download it again")).assertExists()
            System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "music-download-all-$lang${if (going) "-going" else ""}.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            if (!going && lang == "en") {
                // Pressed: asked once whether what is put in it later downloads too.
                onNodeWithText(tr("Download {1} more", 5)).performClick(); waitForIdle()
                assertEquals(tr("Keep it downloaded?"), nav.sheet?.title)
                runOnIdle { nav.sheet!!.actions.single { it.first == tr("Keep it downloaded") }.second() }
                assertTrue(store.music.keptDownloaded(id)); nav.sheet = null
            }
            runOnIdle { shown = null; store.music.deleteList(id) }
        }
        // Downloaded: the songs from other devices that aren't here, to get.
        runBlocking { Lang.use("en") }
        runOnIdle { store.downloads.seed(emptyList()); store.music.keptFromBrowser(WebSound.songOf("https://cdn.site.com/A%20-%20One.mp3", "https://site.com/1", null, null)); shown = DOWNLOADED }
        repeat(8) { Thread.sleep(100); waitForIdle() }
        onNodeWithText(tr("Get the rest ({1})", 1)).assertExists()
    }
    /** Songs fetched from the other devices: the card that says so, then its ring; the bar of the person's own as solid. In English, Tamil and Chinese. */
    @Test fun fetchedCard() = runComposeUiTest {
        val store = Store(P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope)
        runBlocking { store.start().join() }
        val songs = (1..4).map { Song("v$it", "Song $it", YouTubeSound.SOURCE, artist = "Artist", keepable = true) }
        val fetched = songs.mapIndexed { i, s -> Download("d$i", musicFolder(s), s.title, null, null, s.key, song = s, state = if (i == 0) Saved2.Running else Saved2.Waiting, part = if (i == 0) .4f else 0f, quiet = true) }
        val mine = Download("m", Title("Final Interview", "f", "P/S"), null, null, null, "x", film = true, state = Saved2.Running, part = .38f, bytes = 38, total = 100)
        var opened = 0; var said by mutableStateOf("")
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides false) {
            key(said) { Column(Modifier.size(390.dp, 400.dp).background(Ink.base).padding(10.dp), Arrangement.spacedBy(16.dp)) {
                DownloadsBar(listOf(mine), 2_100_000, Modifier, {}, {})
                FetchedCard(fetched, .1f, Modifier) { opened++ }
                Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) { FetchedRing(fetched, .1f) { opened++ } }
            } }
        } }
        for (lang in listOf("en", "ta", "zh")) {
            runBlocking { Lang.use(lang) }; runOnIdle { said = lang }; repeat(4) { Thread.sleep(100); waitForIdle() }
            onNodeWithText(tr("Getting songs from your other devices")).assertExists()
            onNodeWithContentDescription(tr("Getting songs from your other devices")).assertExists()
            onNodeWithText(counted(4, "song") + "  ·  10%").assertExists()
            System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "music-fetched-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        }
        onNodeWithText(tr("Getting songs from your other devices")).performClick(); waitForIdle(); assertEquals(1, opened)
    }
    private fun ComposeUiTest.mine(s: Store) {
        runOnIdle {
            s.music.like(song(1)); s.music.newList("Road trip", listOf(song(3), song(4))); s.music.newList("Late night", listOf(song(2)))
            s.music.follow(MusicItem(MusicKind.Artist, "a0", "Nadia Rahman", "fake")); s.music.follow(MusicItem(MusicKind.Album, "al9", "Tide Tables", "fake", "Nadia Rahman")); s.changeMusic { it.copy(recent = (0..6).map(::song)) }; s.music.shown = MusicStore.LIBRARY
        }
        repeat(5) { Thread.sleep(100); waitForIdle() }
    }
    /** A phone: the last song to pick up, Played lately's covers, the shelves in a pill; Tamil, the longest words. */
    @Test fun libraryTamil() = shot("music-library-ta", "ta", false, { MusicScreen(it) }) { s ->
        mine(s); onNodeWithText(tr("Pick up where you left off")).assertExists()
        // All there is by kind; the playlists a line of covers, an album saved among them.
        fun to(words: String) { onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(words)); waitForIdle() }
        for (t in YoursTab.entries) onAllNodesWithText(t.label).onFirst().assertExists()
        to(tr("Playlists")); to(tr("Artists you follow")); assertTrue(s.saved.music.lists.any { it.name == "Road trip" })
    }
    /** A wide screen: the side bar, and a playlist opened beside it as a table; Played lately's song taken out from its menu. */
    @Test fun libraryWide() = shot("music-library-wide", "zh", true, { MusicScreen(it) }) { s ->
        mine(s); onNodeWithText(tr("Pick up where you left off")).assertExists(); onAllNodesWithText("Tide Tables").onFirst().assertExists()
        System.getenv("LOOKS")?.let { dir -> File(dir, "music-library-wide-home.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        onAllNodesWithText("Road trip").onFirst().performClick(); repeat(5) { Thread.sleep(100); waitForIdle() }
        assertEquals(s.saved.music.lists.first { it.name == "Road trip" }.id, s.music.pane)
        onAllNodesWithText(tr("Played lately")).onFirst().performClick(); repeat(5) { Thread.sleep(100); waitForIdle() }; assertEquals(MUSIC_RECENT, s.music.pane)
    }
    @Test fun recentRemove() = shot("music-recent", "en", false, { n -> remember { Screen.OwnMusic(MUSIC_RECENT) }.let { sc -> OwnMusicScreen(sc, n); n.sheet?.let { sh -> Txt(sh.actions.joinToString { it.first }, LocalType.current.small) } } }) { s ->
        mine(s); onAllNodesWithText(tr("Clear history")).onFirst().assertExists()
    }
    @Test fun nowPlaying() = shot("music-now", "en", false, { NowPlayingScreen() }) { s -> playing(s, true) }
    @Test fun nowPlayingWide() = shot("music-now-wide", "en", true, { NowPlayingScreen() }) { s -> playing(s, true) }
    @Test fun nowPlayingTamil() = shot("music-now-ta", "ta", false, { NowPlayingScreen() }) { s -> playing(s, true) }
    @Test fun nowPlayingArabic() = shot("music-now-ar", "ar", false, { NowPlayingScreen() }) { s -> playing(s, true) }
    private fun ComposeUiTest.wait(n: Int = 6) { repeat(n) { Thread.sleep(100); mainClock.advanceTimeBy(100); waitForIdle() } }
    private fun picture(t: ComposeUiTest, name: String) { System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(t.onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) } }
    /** Those in sight: a page turned away from may still be there beside it. */
    private fun ComposeUiTest.inSight(m: SemanticsMatcher) = onRoot().fetchSemanticsNode().size.width.let { w -> onAllNodes(m).fetchSemanticsNodes().count { it.boundsInRoot.let { b -> b.right > 1 && b.left < w - 1 && b.width > 0 } } }
    /** Lyrics at a phone's foot pressed: its words. */
    private fun ComposeUiTest.toWords() { onNodeWithText(tr("Lyrics")).performClick(); wait(8) }
    /** Find lyrics, in the song's ⋮. */
    private fun ComposeUiTest.find() { onAllNodesWithContentDescription(tr("More")).onFirst().performClick(); waitForIdle(); runOnIdle { NavHolder.nav!!.let { n -> val sh = n.sheet!!; n.sheet = null; sh.actions.single { it.first == tr("Find lyrics") }.second() } }; wait() }
    /** A phone opens on the cover, the line sung small over the name; Lyrics and Queue turn to those, pressed again or the small cover back; what is at the foot stays where it is. A line pressed is played from. In the longest words, Chinese and Arabic too. */
    @Test fun words() { for (lang in listOf("en", "ta", "zh", "ar")) shot("music-words-$lang", lang, false, { NowPlayingScreen() }) { s ->
        playing(s, true); wait(10); picture(this, "music-cover-$lang")
        assertEquals(1, inSight(hasText("past the boats that sleep"))); onNodeWithText(tr("Find lyrics")).assertDoesNotExist(); onNodeWithContentDescription(tr("Shuffle")).assertDoesNotExist()
        fun foot() = listOf(onNodeWithContentDescription(tr("Pause")), onNodeWithText(tr("Lyrics")), onNodeWithText(tr("Queue")), onNodeWithContentDescription("Where the song is".let(::tr))).map { it.fetchSemanticsNode().positionInRoot }
        val at = foot(); toWords(); assertTrue(inSight(hasText("past the boats that sleep")) > 1); assertEquals(at, foot())
        onNodeWithContentDescription(tr("Cover")).performClick(); wait(8); assertEquals(1, inSight(hasText("past the boats that sleep")))
        onNodeWithText(tr("Queue")).performClick(); wait(8); assertEquals(at, foot()); onNodeWithText(tr("Next from {1}", "Harbour Songs")).assertIsDisplayed(); onNodeWithText(tr("Shuffle")).performClick(); onNodeWithText(tr("Repeat")).performClick(); waitForIdle(); assertTrue(s.music.player.queue.shuffled); assertEquals(Repeat.All, s.music.player.queue.repeat); picture(this, "music-queue-on-$lang")
        onNodeWithText(tr("Queue")).performClick(); wait(8); assertEquals(1, inSight(hasText("past the boats that sleep")))
        // The heart is on every page of it; the sleep timer's time stands between the two while it runs.
        onNodeWithContentDescription(tr("Add to Liked songs")).performClick(); waitForIdle(); assertTrue(s.saved.music.likes(song(1))); runOnIdle { s.music.player.sleep(15) }; wait(); onNodeWithText(tr("{1} min", 15)).assertIsDisplayed()
        toWords(); onNodeWithContentDescription(tr("Remove from Liked songs")).assertIsDisplayed()
    } }
    /** A phone's drawn down closes onto the page beneath; not far enough, it stays. On the words, from its top, as they go up and down themselves. */
    @Test fun drawnDown() = shot("music-drawn", "en", false, { nav -> MusicScreen(nav); if (LocalStore.current.music.player.open) NowPlayingScreen() }, touch = true) { s ->
        fun draw(y: Float, by: Float, up: Boolean = true) { onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(150.dp.toPx(), y.dp.toPx())); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(0f, by.dp.toPx() / 10), 30) }; if (up) { advanceEventTime(200); up() } } }
        playing(s, true); wait(10); draw(300f, 90f); wait(8); assertTrue(s.music.player.open)
        draw(300f, 330f, up = false); wait(2); picture(this, "music-drawn-half"); onRoot().performTouchInput { advanceEventTime(200); up() }; wait(8); assertTrue(!s.music.player.open); assertTrue(s.music.player.now != null)
        runOnIdle { s.music.player.open = true }; wait(8); toWords(); draw(400f, 300f); wait(8); assertTrue(s.music.player.open, "The words were drawn, not the player"); draw(40f, 330f); wait(8); assertTrue(!s.music.player.open)
    }
    /** A real picture as the cover: from edge to edge where it is large enough, in a frame where it isn't; a long name; dark, light and with light graphics. */
    @Test fun coverFills() { fun picture(px: Int) = File.createTempFile("cover$px", ".png").also { f -> val i = java.awt.image.BufferedImage(px, px, 1); val g = i.createGraphics(); g.paint = java.awt.GradientPaint(0f, 0f, java.awt.Color(0x33, 0x26, 0x5e), px * .4f, px.toFloat(), java.awt.Color(0xf0, 0xa2, 0x5a)); g.fillRect(0, 0, px, px); g.color = java.awt.Color(0xf3, 0xc3, 0x7a); g.fillOval(px * 6 / 10, px * 2 / 10, px * 3 / 10, px * 3 / 10); javax.imageio.ImageIO.write(i, "png", f); f.deleteOnExit() }.path
        for ((name, px, room) in listOf(Triple("fills", 900, Room.Ink), Triple("framed", 120, Room.Ink), Triple("fills-light", 900, Room.Light))) { Ink.use(Prefs(room = room)); try { shot("music-cover-$name", "en", false, { NowPlayingScreen() }) { s ->
            runOnIdle { s.music.player.open = true; s.music.player.play(listOf(song(3).copy(art = "file://" + picture(px)), song(1)), 0, from = MusicItem(MusicKind.Playlist, "x", "Evening drive", "fake")) }; wait(15); picture(this, "music-cover-$name-first"); toWords() } } finally { Ink.use(Prefs()) } } }
    /** By whom pressed: their page, by the song's own id, else by their name at its source, else the person's own songs by them, else a search. */
    @Test fun artistPressed() { val nav = arrayOfNulls<Nav>(1)
        fun press(x: Song, then: ComposeUiTest.(Store) -> Unit) = shot("music-artist-pressed", "en", false, { n -> nav[0] = n; if (LocalStore.current.music.player.open) NowPlayingScreen() }) { s ->
            runOnIdle { s.changeMusic { it.copy(lists = listOf(OwnPlaylist("p", "Mine", listOf(Song("m1", "One", "gone", "Ayu Lestari"), Song("m2", "Two", "gone", "Ayu Lestari"))))) }; s.music.player.open = true; s.music.player.play(listOf(x)) }; wait(); onNodeWithText(x.artist!!).performClick(); wait(10); assertTrue(!s.music.player.open); then(s) }
        press(song(0)) { assertEquals("a0", (nav[0]!!.stack.last() as Screen.MusicOf).item.id) }
        press(song(0).copy(artistId = null, artist = "nadia rahman feat. Wei Lun")) { assertEquals("a0", (nav[0]!!.stack.last() as Screen.MusicOf).item.id) }
        press(song(0).copy(artistId = null, artist = "Ayu Lestari")) { assertEquals(OF_ARTIST + "ayulestari", (nav[0]!!.stack.last() as Screen.OwnMusic).id) }
        press(song(0).copy(artistId = null, artist = "Nobody Here")) { s -> assertTrue(nav[0]!!.stack.isEmpty()); assertTrue(s.openMusic); assertEquals("Nobody Here", s.music.query.text.toString()); assertTrue(s.music.search.answers != null) }
    }
    @Test fun wordsWide() { for (lang in listOf("en", "ta")) shot("music-words-wide-$lang", lang, true, { NowPlayingScreen() }) { s -> playing(s, true); wait(10); onNodeWithText(tr("Lyrics")).assertIsDisplayed(); onAllNodesWithText("past the boats that sleep").onFirst().assertExists() } }
    /** Dragged along by hand they stay, and Now singing goes back to the line sung. */
    @Test fun wordsByHand() = shot("music-words-hand", "en", false, { NowPlayingScreen() }) { s ->
        playing(s, true); wait(10); toWords(); onNodeWithText("Now singing").assertDoesNotExist()
        onAllNodesWithText("the harbour holds its breath").onFirst().performTouchInput { swipeUp(startY = 0f, endY = -300f) }; wait()
        onNodeWithText("Now singing").performClick(); wait(); onNodeWithText("Now singing").assertDoesNotExist()
    }
    /** Moved in time: half a second at a press, kept with the song; Done puts the bar away. */
    @Test fun wordsMoved() = shot("music-words-moved", "en", false, { NowPlayingScreen() }) { s ->
        playing(s, true); wait(10); find(); picture(this, "music-find-en")
        onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText("Earlier or later")); onNodeWithText("Earlier or later").performClick(); wait()
        onNodeWithText("On time").assertIsDisplayed(); onNodeWithText("Later").performClick(); waitForIdle(); onNodeWithText("Later").performClick(); waitForIdle(); onNodeWithText("Earlier").performClick(); wait()
        onNodeWithText("0.5 s later").assertIsDisplayed(); assertEquals(500, s.saved.music.wordsFor(song(1))?.shift); picture(this, "music-words-moving")
        onNodeWithText("Done").performClick(); wait(); onNodeWithText("0.5 s later").assertDoesNotExist()
    }
    /** Pasted: shown at once, before those found; back to those. */
    @Test fun wordsPasted() { for (lang in listOf("en", "ta")) shot("music-words-pasted-$lang", lang, false, { NowPlayingScreen() }) { s ->
        playing(s, true); wait(10); find()
        onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(tr("Write or paste your own"))); onNodeWithText(tr("Write or paste your own")).performClick(); wait(); picture(this, "music-paste-$lang")
        onAllNodes(hasSetTextAction()).onLast().performTextInput("Only mine"); wait(2); onNodeWithText(tr("Save")).performClick(); wait()
        onNodeWithText("Only mine").assertIsDisplayed(); assertEquals("Only mine", s.saved.music.wordsFor(song(1))?.text)
        runOnIdle { s.music.setWords(song(1), null, null) }; wait(); onAllNodesWithText("past the boats that sleep").onFirst().assertExists()
    } }
    /** A computer's bar along the foot of Music, in the longest words and a narrow window's room. */
    @Test fun bar() { for (lang in listOf("en", "ta", "ar")) shot("music-bar-$lang", lang, true, { nav -> MusicScreen(nav); if (!LocalStore.current.music.player.open) MusicBar(Modifier.align(Alignment.BottomCenter).padding(12.dp)) else NowPlayingScreen() }, mini = false) { s ->
        playing(s); wait(); assertEquals(1f, s.music.player.volume); onNodeWithContentDescription(tr("Mute")).performClick(); waitForIdle(); assertEquals(0f, s.music.player.volume)
        onNodeWithContentDescription(tr("Unmute")).performClick(); waitForIdle(); assertEquals(1f, s.music.player.volume); picture(this, "music-bar-music-$lang")
        // Its line: the mouse on it says the time there, a click goes there. Its menu has the sleep timer.
        val edge = onNode(SemanticsMatcher("where it is") { androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo in it.config && it.boundsInRoot.width > 400 }); edge.performMouseInput { moveTo(center) }; wait(3); picture(this, "music-bar-over-$lang")
        edge.performMouseInput { click(center) }; waitForIdle(); assertTrue(s.music.player.positionMs > 0 || s.music.player.durationMs <= 0, "it didn't go there")
        onAllNodesWithContentDescription(tr("More")).onLast().performClick(); waitForIdle(); assertTrue(NavHolder.nav!!.sheet != null); runOnIdle { NavHolder.nav!!.sheet = null }
        onNodeWithContentDescription(tr("Queue")).performClick(); wait(); assertTrue(s.music.player.open); onNodeWithText(tr("Clear queue")).assertIsDisplayed()
    } }
    /** The bar's cross stops the music and puts it away; the last song is said on the page again. */
    @Test fun barCloses() = shot("music-bar-closed", "en", true, { nav -> MusicScreen(nav); if (LocalStore.current.music.player.now != null) MusicBar(Modifier.align(Alignment.BottomCenter).padding(start = MUSIC_SIDE + 12.dp, end = 12.dp, bottom = 12.dp)) }, mini = false) { s ->
        runOnIdle { s.music.shown = MusicStore.LIBRARY }; playing(s); wait(); onNodeWithText(tr("Pick up where you left off")).assertDoesNotExist(); picture(this, "music-bar-library")
        onNodeWithContentDescription(tr("Stop")).performClick(); wait(); assertNull(s.music.player.now); onNodeWithContentDescription(tr("Stop")).assertDoesNotExist(); onNodeWithText(tr("Pick up where you left off")).assertExists()
    }
    /** A station: its round cover, Live, no bar nor words; its queue a button. */
    @Test fun station() { for (wide in listOf(false, true)) shot("music-live-$wide", "en", wide, { NowPlayingScreen() }) { s ->
        runOnIdle { s.music.player.open = true; s.music.player.play(listOf(Song("r1", "Radio Lantern 98.7", "fake", "Singapore · AAC 64 kbps", live = true)), 0) }; wait()
        onNodeWithText("Live").assertIsDisplayed(); onNodeWithText("Find lyrics").assertDoesNotExist(); if (wide) onNodeWithText("Sleep timer").assertIsDisplayed() else onNodeWithText("Lyrics").assertDoesNotExist()
        if (!wide) { onNodeWithText("Queue").performClick(); wait(); onNodeWithText("Nothing else in the queue").assertIsDisplayed(); onNodeWithText("Queue").performClick(); wait() }
    } }
    /** A touch on the small player opens Now playing. */
    @Test fun miniOpens() = shot("music-mini", "en", true, { MusicScreen(it) }) { s ->
        // Its line being sung there, with the song and by whom over it.
        playing(s); wait(20); onNodeWithText("past the boats that sleep").assertIsDisplayed()
        onNodeWithText("Rain on Tin Roofs · The Lantern Collective").performClick(); waitForIdle()
        assertTrue(s.music.player.open, "Now playing didn't open")
    }
    /** Audius's real answers for a search, as a window shows them: MUSIC=1 LOOKS=<folder>. */
    @Test fun realSearch() { if (System.getenv("MUSIC") != null) shot("music-search-real", "en", true, { MusicScreen(it) }) { s ->
        runOnIdle { s.music.sources.removing("fake"); s.music.query.edit { replace(0, length, "jason mraz") } }; runBlocking { s.music.search() }
        repeat(30) { Thread.sleep(100); waitForIdle() }
        println("ARTISTS " + s.music.found?.artists?.map { it.name + " (" + it.sub + ")" })
        onRoot().performTouchInput { swipeUp(startY = bottom * .8f, endY = bottom * .2f) }
        repeat(20) { Thread.sleep(100); waitForIdle() }
    } }
    /** Real songs and covers from Audius: Music's home, an album, and Now playing. MUSIC=1 LOOKS=<folder>. */
    private fun real(name: String, wide: Boolean, page: @Composable BoxScope.(Nav) -> Unit, open: Boolean, album: Boolean = false) { if (System.getenv("MUSIC") != null) shot(name, "en", wide, page) { s ->
        val rows = runBlocking { s.music.sources.audius.home() }
        runOnIdle { s.music.sources.removing("fake"); s.music.shown = Audius.ID; s.music.player.open = open; s.music.player.play(rows.first().tracks.drop(1), 0, from = rows.first { it.items.isNotEmpty() }.items.first()) }
        repeat(60) { Thread.sleep(100); waitForIdle() }
    } }
    @Test fun realHome() = real("music-real-home", true, { MusicScreen(it) }, false)
    @Test fun realNow() = real("music-real-now", false, { NowPlayingScreen() }, true)
    @Test fun realNowWide() = real("music-real-now-wide", true, { NowPlayingScreen() }, true)
    @Test fun realAlbum() { if (System.getenv("MUSIC") != null) { val a = runBlocking { Audius(P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))).home().first { it.items.any { i -> i.kind == MusicKind.Album } }.items.first() }
        real("music-real-album", false, { remember { Screen.MusicOf(a) }.let { sc -> MusicPageScreen(sc, it) } }, false) } }
    @Test fun navigationBar() = shot("settings-tabs", "en", true, { SettingPage(Part.Tabs, it) }) { onNodeWithText("Music").assertExists(); onNodeWithText("Music").performMouseInput { moveTo(center) } }
    @Test fun settingsHover() = shot("settings-hover", "en", true, { SettingsScreen(it) }) { onAllNodesWithText("Sync")[0].performMouseInput { moveTo(center) } }
    /** On every page of Settings, a line in the middle of a group under the mouse: its ring lies inside it, whole, with the next line close beneath. */
    @Test fun hoverEveryPage() { for (part in Part.entries) shot("hover-${part.name}", "en", true, { SettingPage(part, it) }) {
        onAllNodes(hasClickAction()).fetchSemanticsNodes().size.takeIf { it > 3 }?.let { onAllNodes(hasClickAction())[3].performMouseInput { moveTo(center) } }
    } }
    @Test fun appearance() = shot("settings-appearance", "en", true, { SettingPage(Part.Appearance, it) }) { onAllNodesWithText("Dark")[0].performMouseInput { moveTo(center) } }
    /** Appearance's tabs on a phone, in the longest words (Tamil) and in Chinese: each tab shows its own lines, with a tap. */
    @Test fun appearanceTabs() { for (lang in listOf("en", "ta", "zh")) shot("settings-appearance-tabs-$lang", lang, false, { SettingPage(Part.Appearance, it) }) {
        onAllNodesWithText(tr("High contrast")).assertCountEquals(0)
        onNodeWithText(tr("Text")).performMouseInput { moveTo(center); click(center) }; repeat(5) { Thread.sleep(100); waitForIdle() }
        onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(tr("High contrast"))); waitForIdle()
        onNodeWithText(tr("High contrast")).assertExists()
        onAllNodes(hasScrollToNodeAction()).onLast().performScrollToIndex(0); waitForIdle()
        onAllNodesWithText(tr("Colour")).assertCountEquals(0)
    } }
    /** What comes next: taken away from its menu, dragged by its handle, saved as a playlist, cleared once asked. */
    @Test fun queue() { for (lang in listOf("en", "ta", "zh", "ar")) { var nav: Nav? = null
        shot("music-queue-$lang", lang, false, { n -> nav = n; NavHolder.nav = n; NowPlayingScreen() }) { s ->
        playing(s, true); wait(); onNodeWithText(tr("Queue")).performClick(); wait()
        assertEquals(listOf("s1", "s2", "s3", "s4", "s5"), s.music.player.queue.songs.drop(1).map { it.id }); picture(this, "music-queue-$lang-first")
        onAllNodesWithContentDescription(tr("Arrange"), useUnmergedTree = true).onFirst().performClick(); waitForIdle()
        runOnIdle { nav!!.sheet!!.actions.single { it.first == tr("Take out of the queue") }.second(); nav!!.sheet = null }; wait()
        assertEquals(listOf("s3", "s4", "s5"), s.music.player.queue.songs.drop(2).map { it.id })
        onAllNodesWithContentDescription(tr("Arrange"), useUnmergedTree = true).onFirst().performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, 20f)); repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(0f, 10f)) }; up() }; wait()
        s.music.player.queue.songs.drop(2).map { it.id }.let { assertEquals("s4", it.first()); assertEquals(setOf("s3", "s4", "s5"), it.toSet()) }; assertEquals("s1", s.music.player.now?.id)
        onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(tr("Save as playlist"))); onNodeWithText(tr("Save as playlist")).performClick(); waitForIdle(); assertEquals("Harbour Songs" to 5, s.saved.music.lists.first().let { it.name to it.songs.size })
        onNodeWithText(tr("Clear queue")).performScrollTo().performClick(); waitForIdle(); assertEquals(tr("Keep it"), nav!!.sheet!!.actions.first().first)
        runOnIdle { nav!!.sheet!!.actions.last().second(); nav!!.sheet = null }; wait(); assertEquals("s1", s.music.player.queue.songs.last().id); onNodeWithText(tr("Nothing else in the queue")).assertIsDisplayed()
    } } }
    /** A television: the focus on Play as it opens; the queue's song held opens its menu, Arrange lifts it, Down takes it on and OK puts it down. */
    @Test fun television() { var nav: Nav? = null; for (lang in listOf("en", "ta")) shot("music-tv-queue-$lang", lang, true, { n -> nav = n; NavHolder.nav = n; NowPlayingScreen() }, tv = true) { s ->
        playing(s, true); wait(10); picture(this, "music-tv-words-$lang"); onNodeWithContentDescription(tr("Pause")).assertIsFocused()
        onNodeWithText(tr("Queue")).performClick(); wait()
        val row = onNode(hasClickAction() and hasAnyDescendant(hasText("Kopi at Dawn")), useUnmergedTree = true); row.requestFocus(); waitForIdle()
        onAllNodes(isFocused()).onFirst().performKeyInput { keyDown(androidx.compose.ui.input.key.Key.DirectionCenter); advanceEventTime(900); keyUp(androidx.compose.ui.input.key.Key.DirectionCenter) }; wait(2)
        val sheet = nav!!.sheet; assertEquals("Kopi at Dawn", sheet?.head?.title ?: sheet?.title)
        runOnIdle { sheet!!.actions.single { it.first == tr("Arrange") }.second(); nav!!.sheet = null }; wait()
        onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; wait(3); picture(this, "music-tv-arrange-$lang")
        onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }; wait(3)
        assertEquals(listOf("s3", "s2", "s4", "s5"), s.music.player.queue.songs.drop(s.music.player.queue.at + 1).map { it.id })
    } }
    /** With a remote: the focus begins on Play; Left and Right on the bar go ten seconds. */
    @Test fun byRemote() = shot("music-now-remote", "en", true, { NowPlayingScreen() }) { s ->
        playing(s, true); wait(10)
        val bar = onNodeWithContentDescription("Where the song is"); bar.requestFocus(); waitForIdle(); bar.assertIsFocused()
        bar.performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }; waitForIdle(); bar.assertIsFocused()
    }

    /** A phone's three, turned by a finger anywhere on them: the words, the cover it opens on, the queue; in Arabic the other way. In the queue a song swiped is taken out, and the rest of it turns. */
    @Test fun turned() { for (lang in listOf("en", "ar")) shot("music-turned-$lang", lang, false, { NowPlayingScreen() }, touch = true) { s ->
        playing(s, true); wait(10); val on = if (lang == "ar") -1f else 1f
        fun draw(y: Float, by: Float, up: Boolean = true) { onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(if (by < 0) 330f.dp.toPx() else 60.dp.toPx(), y.dp.toPx())); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(by.dp.toPx() / 10, 0f)) }; if (up) up() } }
        var step = 0
        fun shown(part: NowPart) { wait(8); step++; assertEquals(part == NowPart.Queue, inSight(hasText(tr("Shuffle"))) > 0, "queue, step $step, $lang"); assertEquals(part == NowPart.Cover, inSight(hasContentDescription(tr("Close"))) > 0, "cover, step $step, $lang") }
        shown(NowPart.Cover); draw(300f, 150f * on, up = false); wait(2); picture(this, "music-turning-$lang"); onRoot().performTouchInput { up() }; shown(NowPart.Lyrics); assertTrue(onAllNodesWithText(tr("Now singing")).fetchSemanticsNodes().isEmpty(), "Turned, the words still follow the song")
        draw(400f, 200f * on); shown(NowPart.Lyrics); draw(400f, -200f * on); shown(NowPart.Cover); draw(400f, -200f * on); shown(NowPart.Queue)
        // On a song of the queue: it is taken out, and the queue stays.
        val n = s.music.player.queue.songs.size; onNodeWithText("Kopi at Dawn").performTouchInput { swipe(center, center.copy(x = center.x - 900f), 200) }; wait(8)
        assertEquals(n - 1, s.music.player.queue.songs.size); shown(NowPart.Queue)
        // At its top it turns back; not far enough, it stays.
        draw(30f, 40f * on); shown(NowPart.Queue); draw(30f, 200f * on); shown(NowPart.Cover)
    } }
    /** The line under the cover fills the phone with the words; a touch brings what is around them, for four seconds; a line pressed then is played from. */
    @Test fun wordsWhole() { for (lang in listOf("en", "ta")) shot("music-whole-$lang", lang, false, { NowPlayingScreen() }) { s ->
        playing(s, true); wait(10); onAllNodes(hasContentDescription(tr("Lyrics")) and hasAnyDescendant(hasText("past the boats that sleep")), useUnmergedTree = true).onFirst().performClick(); wait(12); picture(this, "music-whole-bare-$lang")
        onNodeWithText(tr("Queue")).assertDoesNotExist(); onNodeWithContentDescription(tr("Pause")).assertDoesNotExist()
        onAllNodesWithText("past the boats that sleep").onFirst().performClick(); wait(8); picture(this, "music-whole-touched-$lang")
        onNodeWithContentDescription(tr("Pause")).assertIsDisplayed(); onNodeWithText(tr("Queue")).assertIsDisplayed()
        mainClock.advanceTimeBy(5_000); wait(8); onNodeWithContentDescription(tr("Pause")).assertDoesNotExist()
        onAllNodesWithText("past the boats that sleep").onFirst().performClick(); wait(8); onNodeWithContentDescription(tr("Cover")).performClick(); wait(8); onNodeWithContentDescription(tr("Close")).assertIsDisplayed()
    } }
    /** Words that follow the song, or the words alone; a file looked at before it is used. */
    @Test fun wordsFromAFile() { for (lang in listOf("en", "ta", "zh", "ar")) shot("music-words-file-$lang", lang, false, { NowPlayingScreen() }) { s ->
        playing(s, true); wait(10); find(); picture(this, "music-find-$lang")
        onNodeWithText("Rain on Tin Roofs (Live)").assertExists(); onNodeWithText(tr("Words only")).performClick(); wait(); onNodeWithText("Rain on Tin Roofs (Live)").assertDoesNotExist(); onNodeWithText(tr("Follow the song")).performClick(); wait(); onNodeWithText("Rain on Tin Roofs (Live)").assertExists()
        onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(tr("Open a file"))); onNodeWithText(tr("Open a file")).performClick(); wait(10); picture(this, "music-file-$lang")
        onNodeWithText("After the Rain.lrc").assertIsDisplayed(); onNodeWithText(tr("{1} lines", 3) + " · " + tr("follows the song")).assertIsDisplayed()
        onNodeWithText(tr("Use these")).performClick(); wait(); assertTrue("every window" in s.saved.music.wordsFor(song(1))!!.text!!)
    } }
    /** All of an artist's popular songs put in a playlist, those there already said; every button's words whole in long languages. */
    @Test fun artistAll() { for ((lang, wide) in listOf("en" to false, "ta" to false, "de" to false, "en" to true)) { var nav: Nav? = null
        shot("music-artist-$lang-$wide", lang, wide, { n -> nav = n; remember { Screen.MusicOf(MusicItem(MusicKind.Artist, "a0", "Nadia Rahman", "fake")) }.let { sc -> MusicPageScreen(sc, n) } }, mini = false) { s ->
        runOnIdle { s.music.newList("Drive home", listOf(song(0), song(1), song(44))) }; onNodeWithText(tr("Add to queue")).performClick(); waitForIdle(); assertEquals(10, s.music.player.queue.songs.size); runOnIdle { s.music.player.stop() }
        onNodeWithText(tr("Add all to a playlist")).performClick(); waitForIdle()
        val h = nav!!.sheet!!.head!!; assertEquals("Nadia Rahman" to tr("{1} popular songs", 10), h.title to h.under); assertEquals(tr("Named {1}", "Nadia Rahman"), h.notes[0]); assertEquals(counted(3, "song") + " · " + tr("{1} of these in it already", 2), h.notes[1])
        runOnIdle { nav!!.sheet!!.actions[1].second(); nav!!.sheet = null }; waitForIdle(); assertEquals(11, s.saved.music.lists.single().songs.size)
    } } }

    private val mine = Song("0123456789abcdef0123", "after_the_rain_FINAL", OWN_SONGS, ms = 245_000)
    /** What a song is, found and typed: a phone. Nothing is saved until Save; what is new is outlined; Undo all goes back. */
    @Test fun editDetails() { for (lang in listOf("en", "ta", "zh", "ar")) shot("music-edit-$lang", lang, false, { n -> remember { Screen.EditSong(mine) }.let { EditSongScreen(it, n) } }, mini = false) { s ->
        runOnIdle { s.music.like(mine) }; wait(); picture(this, "music-edit-first-$lang"); onNodeWithText(tr("Save")).assertIsNotEnabledLook(s)
        onNodeWithText(tr("Find details")).performClick(); wait(8); picture(this, "music-edit-found-$lang")
        onNodeWithText("after the rain").assertExists(); onNodeWithText(tr("Same length as yours")).assertIsDisplayed(); onAllNodesWithText("After the Rain").onFirst().performClick(); wait(8)
        onNodeWithText(tr("Undo all")).assertIsDisplayed(); onNodeWithText("Night Weather").assertExists(); assertTrue(s.saved.music.details.isEmpty())
        onNodeWithText(tr("Save")).performClick(); wait(3)
        val d = s.saved.music.details.single(); assertEquals(listOf<Any?>("After the Rain", "Tom Arden", "Night Weather", 2021, 1, mine), listOf(d.title, d.artist, d.album, d.year, d.track, d.was)); assertEquals("Tom Arden", s.saved.music.liked.single().artist)
        onNodeWithText(tr("Undo all")).performClick(); wait(3); onNodeWithText(tr("Save")).performClick(); wait(3); assertTrue(s.saved.music.details.isEmpty()); assertEquals(mine, s.saved.music.liked.single())
        onNodeWithText(tr("Find another")).assertDoesNotExist(); onNodeWithText(tr("Find details")).performClick(); wait(8); onAllNodesWithText("After the Rain").onFirst().performClick(); wait(6)
    } }
    /** Nothing changed, nothing is saved. */
    private fun SemanticsNodeInteraction.assertIsNotEnabledLook(s: Store) { performClick(); assertTrue(s.saved.music.details.isEmpty()) }
    @Test fun editDetailsWide() { for (lang in listOf("en", "ta", "ar")) shot("music-edit-wide-$lang", lang, true, { n -> remember { Screen.EditSong(mine) }.let { EditSongScreen(it, n) } }, mini = false) { s ->
        wait(8); onNodeWithText(tr("Same length as yours")).assertIsDisplayed(); onAllNodesWithText("After the Rain").onFirst().performClick(); wait(6)
        onNodeWithText("2021").assertIsDisplayed(); onNodeWithText(tr("Save")).performClick(); wait(3); assertEquals("Night Weather", s.saved.music.details.single().album)
    } }
    /** A television looks by itself and begins on the likeliest: OK fills it in, and OK again saves it. */
    @Test fun editDetailsTv() { for (lang in listOf("en", "ta")) shot("music-edit-tv-$lang", lang, true, { n -> remember { Screen.EditSong(mine) }.let { EditSongScreen(it, n) } }, mini = false, tv = true) { s ->
        wait(10); picture(this, "music-edit-tv-found-$lang"); onAllNodes(isFocused()).onFirst().assert(hasAnyDescendant(hasText("Tom Arden", substring = true)) or hasText("Tom Arden", substring = true)).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }; wait(8)
        onNodeWithText(tr("Undo all")).assertExists(); assertTrue(s.saved.music.details.isEmpty()); picture(this, "music-edit-tv-filled-$lang")
        onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }; wait(3); assertEquals("After the Rain", s.saved.music.details.single().title)
    } }
    private companion object {
        const val FOUND_APPLE = """{"results":[{"trackId":1,"trackName":"After the Rain (Live)","artistName":"Tom Arden","collectionName":"Live at Dusk","releaseDate":"2023-01-01T00:00:00Z","trackNumber":4,"trackTimeMillis":281000},{"trackId":2,"trackName":"After the Rain","artistName":"Tom Arden","collectionName":"Night Weather","releaseDate":"2021-05-01T00:00:00Z","trackNumber":1,"trackTimeMillis":245400}]}"""
        const val FOUND_DEEZER = """{"data":[{"id":7,"title":"After the Rain","duration":192,"artist":{"name":"Piano Rooms"},"album":{"title":"Quiet Keys"}},{"id":8,"title":"After the Rain","duration":245,"artist":{"name":"Tom Arden"},"album":{"title":"Night Weather"}}]}"""
    }
}
