package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.*

/** Your music: all of it in one, its Songs, Albums, Artists and Playlists, its front, a search source by source, and songs put in a playlist. Pictures: LOOKS=<folder>. */
@OptIn(ExperimentalTestApi::class)
class MusicYoursTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val names = listOf("Glasshouse", "After the Rain", "Blue Kitchen", "The Last Bus", "Paper Moonlight", "Northbound", "Quiet Machine", "Half Past You", "Leave a Light", "Slow Signal", "Window Seat", "Copper Line")
    private val by = listOf("Mira Vale", "Tom Arden", "June Okada", "Ines Park")
    private fun song(n: Int, source: String = "fake") = Song("s$n", names[n % names.size] + if (n >= names.size) " ${n / names.size}" else "", source, by[n % 4], "a${n % 4}", listOf("First Rooms", "Night Weather", "Small Rooms")[n % 3], "al${n % 3}", null, (150 + n * 7) * 1000L, keepable = true)
    private object Out : AudioOut {
        override var events: AudioEvents? = null
        override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) {}
        override fun follow(s: MusicStream?, about: NowPlaying?) {}
        override fun play() {}; override fun pause() {}; override fun seek(ms: Long) {}; override fun stop() {}
        override val positionMs = 0L; override val durationMs = 1L; override val playing = false; override val buffering = false
        override fun show(n: NowPlaying?) {}
    }
    /** Answers when [go] is let go. */
    private inner class Src(override val id: String, override val name: String, val go: CompletableDeferred<Unit> = CompletableDeferred(Unit), val fails: Boolean = false, override val catalogue: Boolean = false) : MusicSource {
        override suspend fun home() = emptyList<MusicShelf>()
        override suspend fun search(query: String): MusicFound { go.await(); if (fails) error("down"); return MusicFound((0..7).map { song(it, id) }, listOf(MusicItem(MusicKind.Album, "x", "Broken Glass", id, "Dane Cole")), listOf(MusicItem(MusicKind.Artist, "y", "Glass Avenue", id))) }
        override suspend fun page(item: MusicItem) = MusicPage(item, (0..3).map(::song))
        override suspend fun stream(t: Song) = MusicStream("about:blank")
    }
    private inner class P(val on: On, val files: ConcurrentHashMap<String, String> = ConcurrentHashMap()) : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) {
        override fun audio(): AudioOut = Out
        override suspend fun read(name: String): String? = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        // No network: the built-in sources answer nothing at once.
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer = error("off")
        override val isTv = on == On.Tv; override val hasTouch = on == On.Phone; override val hasWindow = on == On.Computer; override val keyed = on == On.Tv
        override fun places() = emptyList<KeepPlace>()
        override fun homePlace(): KeepPlace? = null
    }
    private enum class On { Phone, Computer, Tv }
    private fun ComposeUiTest.settle(n: Int = 6) = repeat(n) { Thread.sleep(80); mainClock.advanceTimeBy(120); waitForIdle() }
    private fun ComposeUiTest.save(name: String) { System.getenv("LOOKS")?.let { d -> File(d).mkdirs(); File(d, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) } }
    private fun page(name: String, on: On, lang: String = "en", sources: List<MusicSource> = listOf(Src("fake", "Stand-in")), before: (Store) -> Unit = ::mine, page: @Composable (Store, Nav) -> Unit, more: ComposeUiTest.(Store, Nav) -> Unit = { _, _ -> }) = runComposeUiTest {
        val store = Store(P(on), scope); val nav = Nav()
        runBlocking { store.start().join(); Lang.use(lang); sources.forEach(store.music.sources::adding); store.music.shown = MusicStore.LIBRARY }; before(store)
        try {
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides (on != On.Phone), androidx.compose.ui.platform.LocalLayoutDirection provides if (Lang.rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) {
                Box(when (on) { On.Phone -> Modifier.size(390.dp, 844.dp); On.Computer -> Modifier.size(1280.dp, 800.dp); On.Tv -> Modifier.size(960.dp, 540.dp) }.background(Ink.base)) { page(store, nav); nav.sheet?.let { SheetPanel(it, nav, Modifier) }; nav.filters?.let { FiltersPanel(it, nav, Modifier) } }
            } }
            settle(12); more(store, nav); settle(3); save("$name-$lang-$on")
        } finally { runBlocking { Lang.use("en") } }
    }
    private fun mine(s: Store) {
        val m = s.music
        for (i in listOf(3, 7, 9)) m.like(song(i)); m.newList("Evening drive", (0..11).map(::song)); m.newList("Gym", (12..45).map(::song))
        m.follow(MusicItem(MusicKind.Artist, "a0", "Mira Vale", "fake")); m.follow(MusicItem(MusicKind.Album, "al77", "Tide Tables", "fake", "Dane Cole"))
        s.changeMusic { it.copy(recent = (0..8).map(::song)) }
        s.downloads.seed((0..5).map { song(it) }.map { x -> Download("d" + x.id, musicFolder(x), x.title, null, null, x.key, state = Saved2.Done, song = x, at = 1000L + x.ms) })
    }

    @Test fun gathered() {
        val a = song(0); val b = song(1).copy(title = "The Anchor", artist = "Mira Vale feat. Tom Arden"); val own = Song("o", "zebra", OWN_SONGS, artist = "mira vale", album = "First rooms")
        val g = YourSongs.of(listOf(a, b, own, a, Song("r", "FM", "radio", live = true)), listOf(MusicItem(MusicKind.Artist, "f", "MIRA VALE", "x"), MusicItem(MusicKind.Artist, "g", "Nobody", "x")), listOf(MusicItem(MusicKind.Album, "k", "First Rooms", "x", "Mira Vale"), MusicItem(MusicKind.Album, "l", "Far", "x", "Else")), mapOf(own.key to 5L))
        assertEquals(listOf(a, b, own), g.songs); assertEquals(own, g.newest.first())
        // One artist and one album, however they are written; the one followed or saved is that same one.
        assertEquals(listOf("Mira Vale", "Nobody"), g.artists.map { it.name }); assertEquals(3, g.artists[0].songs.size); assertEquals("f", g.artists[0].item?.id)
        assertEquals(listOf("Far", "First Rooms", "Night Weather"), g.albums.map { it.name }); assertEquals("k", g.albums[1].item?.id); assertEquals(2, g.albumsBy(g.artists[0]).size)
        fun shown(v: YoursView, find: String = "") = YoursShown.of(g, YoursTab.Songs, v, find, { it == a }, { it == b })
        assertEquals(listOf("The Anchor", "Glasshouse", "zebra"), shown(YoursView()).songs.map { it.title }); assertEquals(listOf("A" to 0, "G" to 1, "Z" to 2), shown(YoursView()).letters)
        assertEquals(listOf(a), shown(YoursView(only = YoursOnly.Offline)).songs); assertEquals(listOf(b), shown(YoursView(only = YoursOnly.Liked)).songs); assertEquals(listOf(own), shown(YoursView(only = YoursOnly.Device)).songs)
        assertEquals(listOf(own), shown(YoursView(), "zeb mira").songs)
        // A collection of many artists is one album.
        val mix = (0..7).map { Song("m$it", "S$it", "x", artist = "Artist $it", album = "Hits") }; assertEquals(listOf("Hits"), YourSongs.of(mix, emptyList(), emptyList(), emptyMap()).albums.map { it.name })
        for (v in listOf(YoursView(), YoursView(YoursSort.Newest, true, YoursOnly.Liked))) assertEquals(v, YoursView.of(v.kept, YoursTab.Songs))
        assertEquals(YoursView(), YoursView.of("New|x|y", YoursTab.Songs))
    }
    /** Thirty thousand songs, gathered and put in order. */
    @Test fun many() { val all = (0 until 30_000).map { Song("m$it", "Song ${it * 7919 % 30_000}", "x", artist = "Artist ${it % 900}", album = "Album ${it % 2500}") }
        val t = System.nanoTime(); val g = YourSongs.of(all, emptyList(), emptyList(), emptyMap()); val s = YoursShown.of(g, YoursTab.Songs, YoursView(), "", { false }, { false }); val ms = (System.nanoTime() - t) / 1_000_000
        println("30,000 songs gathered in $ms ms"); assertEquals(30_000, s.songs.size); assertTrue(ms < 6000) }
    /** What was there before isn't new; what is put in a list after is. */
    @Test fun lately() = runBlocking {
        val p = P(On.Phone); var store = Store(p, scope); store.start().join()
        store.music.newList("A", listOf(song(0), song(1))); assertEquals(0L, store.music.yours.ready().addedAt(song(0)))
        store.music.like(song(5)); val g = store.music.yours.ready(); assertTrue(g.addedAt(song(5)) > 0); assertEquals(song(5), g.newest.first())
        val again = MusicYours(store).ready(); assertEquals(g.addedAt(song(5)), again.addedAt(song(5)))
    }
    @Test fun front() {
        for ((lang, on) in listOf("en" to On.Phone, "ta" to On.Phone, "zh" to On.Phone, "ar" to On.Phone, "en" to On.Computer, "ta" to On.Computer, "en" to On.Tv, "ta" to On.Tv)) page("yours-front", on, lang, page = { _, n -> MusicScreen(n) }) { s, nav ->
            onAllNodesWithText("46").onFirst().assertExists(); save("yours-front-$lang-$on")
            onAllNodesWithText(tr("Albums")).onFirst().performClick(); settle(3)
            if (on == On.Computer) assertEquals("tab:Albums", s.music.pane) else assertEquals(YoursTab.Albums, (nav.stack.last() as Screen.YourMusic).tab)
        }
    }
    /** Where it plays from: the button at the top says it, its panel has the person's own and every source; a source shown is there again when Music opens next. */
    @Test fun sources() { for ((lang, on) in listOf("en" to On.Phone, "ta" to On.Phone, "zh" to On.Phone, "ar" to On.Phone, "en" to On.Tv, "ta" to On.Tv)) page("yours-sources", on, lang, sources = listOf(Src("fake", "Stand-in"), Src("two", "Second Hand Songs")), page = { _, n -> MusicScreen(n) }) { s, nav ->
        onNode(hasText(tr("Your music")) and hasClickAction()).performClick(); settle(4); save("yours-sources-open-$lang-$on")
        // The person's added first, then Audius and radio.
        fun top(t: String) = onAllNodes(hasText(t) and hasClickAction()).onLast().getBoundsInRoot().top
        assertTrue(top("Stand-in") < top("Audius") && top("Audius") < top("Radio Browser")); onNodeWithText(tr("From the internet")).assertExists()
        if (on == On.Tv) assertTrue(onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty(), "nothing has the focus")
        onNode(hasText("Second Hand Songs") and hasClickAction()).performClick(); settle(4)
        assertNull(nav.filters); assertEquals("two", s.music.shown); assertEquals("two", s.saved.music.shown); onNode(hasText("Second Hand Songs") and hasClickAction()).assertExists(); save("yours-sources-on-$lang-$on")
        onNode(hasText("Second Hand Songs") and hasClickAction()).performClick(); settle(3); onNodeWithText(tr("Downloaded")).performClick(); settle(3); assertEquals(DOWNLOADED, (nav.stack.last() as Screen.OwnMusic).id)
    } }
    /** The sources in the person's order, by dragging and by a remote, and one hidden: left out of the list and of the search, and Music leaves it. */
    @Test fun editSources() { for ((lang, on) in listOf("en" to On.Phone, "ta" to On.Phone, "ar" to On.Phone, "en" to On.Computer, "ta" to On.Tv)) page("yours-edit", on, lang, sources = listOf(Src("fake", "Stand-in"), Src("two", "Second Hand Songs")), page = { _, n -> MusicScreen(n) }) { s, nav ->
        fun ids(all: Boolean = true) = runBlocking { (if (all) s.music.every() else s.music.listed()).map { it.id } }
        assertEquals(listOf("fake", "two", Audius.ID, RadioBrowser.ID), ids())
        runOnIdle { s.music.shown = "fake" }; settle(3)
        if (on == On.Computer) onNodeWithContentDescription(tr("Your sources")).performClick() else { onNode(hasText("Stand-in") and hasClickAction()).performClick(); settle(3); onNodeWithText(tr("Edit")).performClick() }
        settle(4); save("yours-edit-open-$lang-$on")
        val grip = onNodeWithContentDescription(tr("Move {1}", "Stand-in"))
        if (on == On.Tv) {
            grip.requestFocus(); onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionCenter) }; settle(3)
            onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; settle(3); save("yours-edit-held-tv")
            onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionCenter) }
        } else {
            val from = grip.getBoundsInRoot(); val to = onNodeWithContentDescription(tr("Move {1}", "Second Hand Songs")).getBoundsInRoot(); val x = (from.left + from.right) / 2; val y = (from.top + from.bottom) / 2; val far = to.top - from.top + 6.dp
            onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(x.toPx(), y.toPx())) }
            repeat(12) { i -> onRoot().performTouchInput { moveTo(androidx.compose.ui.geometry.Offset(x.toPx(), (y + far * ((i + 1) / 12f)).toPx())) }; waitForIdle() }
            save("yours-edit-held-$lang-$on"); onRoot().performTouchInput { up() }
        }
        settle(8); assertEquals(listOf("two", "fake", Audius.ID, RadioBrowser.ID), ids())
        onNode(hasText("Stand-in") and hasStateDescription(tr("On"))).performClick(); settle(3); save("yours-edit-hidden-$lang-$on")
        assertEquals(listOf("two", Audius.ID, RadioBrowser.ID), ids(false)); assertEquals(MusicStore.LIBRARY, s.music.shown)
        onNodeWithText(tr("Done")).performClick(); settle(3)
        if (on == On.Computer) assertNull(nav.filters) else onAllNodesWithText("Stand-in").assertCountEquals(0)
        val find = MusicSearch(s); runBlocking { find.query.edit { replace(0, length, "rain") }; find.run() }; assertTrue(find.answers!!.none { it.id == "fake" } && find.answers!!.any { it.id == "two" })
        // Shown again, where it was put.
        runOnIdle { s.music.arrangeSources(hidden = emptyList()) }; assertEquals(listOf("two", "fake"), ids(false).take(2))
    } }
    /** What Music opens on: what was shown last, each profile's own; the first time the person's music if there is any, else Audius, and it doesn't change under them as the first song is liked. */
    @Test fun opensOn() = runBlocking {
        val p = P(On.Phone); val store = Store(p, scope); store.start().join(); store.music.sources.adding(Src("fake", "Stand-in"))
        assertEquals(Audius.ID, store.music.shown); store.music.settle(); store.music.like(song(0)); assertEquals(Audius.ID, store.music.shown)
        assertEquals(MusicStore.LIBRARY, MusicStore(store).shown)
        store.music.shown = "fake"; assertEquals("fake", MusicStore(store).shown); assertEquals(Audius.ID, store.music.source("gone").id); assertEquals("fake", store.music.shown)
    }
    /** Artists played lately: each once, the last first, on their row and on a page of their own; pressed, one opens. Pinned playlists come first. */
    @Test fun artistsPlayed() {
        val some = listOf(song(1), song(0), Song("r", "FM", "radio", live = true), song(1).copy(id = "x", artist = "Mira Vale feat. Somebody"), Song("n", "No name", "fake"))
        assertEquals(some.filter { !it.live && it.artist != null }.map { YourSongs.lead(it.artist!!) }.distinct(), artistsLately(some).map { it.first })
        for ((lang, on) in listOf("en" to On.Phone, "ta" to On.Phone, "ar" to On.Phone, "en" to On.Computer, "en" to On.Tv)) page("yours-artists-lately", on, lang, page = { _, n -> if (n.stack.lastOrNull() is Screen.OwnMusic) OwnMusicScreen(n.stack.last() as Screen.OwnMusic, n) else MusicScreen(n) }) { s, nav ->
            fun to(key: String) { val rows = onAllNodes(hasScrollToKeyAction()); assertTrue((0 until rows.fetchSemanticsNodes().size).any { i -> runCatching { rows[i].performScrollToKey(key) }.isSuccess }, "no $key"); settle(3) }
            to("liked"); save("yours-lower-$lang-$on"); to("sung h"); save("yours-sung-$lang-$on")
            onNodeWithText(tr("Artists played lately")).assertExists(); onAllNodesWithText(tr("Playlists")).fetchSemanticsNodes().let { if (on != On.Computer) assertTrue(it.size <= 1) }
            runOnIdle { nav.push(Screen.OwnMusic(ARTISTS_LATELY)) }; settle(4)
            if (on == On.Tv) assertTrue(onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty())
            // A press opens one: theirs at the source, else what the person has of theirs.
            val before = nav.stack.size; val name = artistsLately(s.music.saved.recent).first().first
            onAllNodes(hasClickAction() and !hasContentDescription(tr("Back"))).let { all -> all[if (on == On.Tv) 0 else 0].performClick() }; repeat(10) { if (nav.stack.size == before) settle(2) }; assertTrue(nav.stack.size > before, "$name didn't open")
        }
        page("yours-pins", On.Phone, before = { s -> mine(s); s.music.pin(s.music.saved.lists.last().id) }, page = { _, n -> YourMusicScreen(remember { Screen.YourMusic(YoursTab.Playlists) }, n) }) { s, _ ->
            onNodeWithContentDescription("Pinned playlist").assertExists(); assertEquals(s.music.saved.lists.last().id, s.music.saved.listsShown.first().id)
        }
    }
    @Test fun firstTime() { for ((lang, on) in listOf("en" to On.Phone, "ta" to On.Phone, "en" to On.Computer, "en" to On.Tv)) page("yours-first", on, lang, before = {}, page = { _, n -> MusicScreen(n) }) { _, nav ->
        onAllNodes(hasText(tr("Add a source")) and hasClickAction()).onFirst().performClick(); assertTrue(nav.stack.last() is Screen.Extensions) } }
    @Test fun tabs() {
        for ((lang, on) in listOf("en" to On.Phone, "ta" to On.Phone, "zh" to On.Phone, "ar" to On.Phone, "en" to On.Tv)) for (t in YoursTab.entries) page("yours-$t", on, lang, page = { _, n -> YourMusicScreen(remember { Screen.YourMusic(t) }, n) }) { s, nav ->
            if (lang == "en" && on == On.Phone && t == YoursTab.Songs) {
                onNodeWithText("Plays offline").performClick(); settle(); onNodeWithText("6 songs").assertExists(); assertEquals(YoursOnly.Offline, s.music.viewOf(t).only); save("yours-offline")
                onNodeWithText("Plays offline").performClick(); settle()
                onNodeWithText("A to Z").performClick(); settle(2); save("yours-sort"); runOnIdle { nav.sheet!!.actions.single { it.first == "Artist" }.second(); nav.sheet = null }; settle(); assertEquals(YoursSort.Artist, s.music.viewOf(t).sort)
            }
            if (t == YoursTab.Artists && lang == "en") { onAllNodesWithText("Mira Vale").onFirst().performClick(); assertTrue(nav.stack.last() is Screen.OwnMusic) }
        }
        for (t in YoursTab.entries) page("yours-pane-$t", On.Computer, page = { s, n -> remember { s.music.pane = "tab:$t" }; MusicScreen(n) }) { _, _ -> if (t == YoursTab.Songs) onNodeWithText("46 songs", substring = true).assertExists() }
    }
    @Test fun artist() { for (on in On.entries) page("yours-artist", on, page = { _, n -> OwnMusicScreen(remember { Screen.OwnMusic("ar:miravale") }, n) }) { _, _ -> onNodeWithText("Go to the artist").assertExists(); assertEquals(1, onAllNodes(hasText("First Rooms") and hasText("1", substring = true).not()).fetchSemanticsNodes().size) } }

    /** The person's own at once, each source in its place as it answers; one kind; one source whole; one that doesn't answer said. */
    @Test fun search() { for ((lang, on) in listOf("en" to On.Phone, "ta" to On.Phone, "en" to On.Computer, "en" to On.Tv)) {
        val slow = CompletableDeferred<Unit>()
        page("yours-search", on, lang, listOf(Src("one", "First Source"), Src("two", "Slow Source", slow), Src("three", "Gone Source", fails = true)), before = { mine(it); it.setPrefs { p -> p.copy(orders = p.orders.copy(rowsSearch = true)) } }, page = { _, n -> MusicScreen(n) }) { s, _ ->
            runOnIdle { s.music.query.edit { replace(0, length, "glass") }; scope.launch { s.music.search() } }; settle()
            fun answer(id: String) = s.music.search.answers!!.single { it.id == id }
            assertEquals("yours", s.music.search.answers!![0].id); assertNotNull(answer("one").found); assertNull(answer("two").found); assertTrue(answer("three").failed); assertTrue(s.music.search.searching)
            save("yours-search-half-$lang-$on"); slow.complete(Unit); settle(); assertFalse(s.music.search.searching); assertEquals(8, answer("two").found!!.tracks.size)
            assertEquals(listOf("yours", "one", "two", "three"), s.music.search.answers!!.map { it.id }.filter { it in setOf("yours", "one", "two", "three") })
            if (lang == "en") { onAllNodesWithText("More").onFirst().performClick(); settle(3); assertEquals("one", s.music.search.whole); onNodeWithText("Show less").performClick(); settle(3); assertNull(s.music.search.whole) }
            runOnIdle { s.music.search.kind = 2 }; settle(3); onAllNodesWithText("Broken Glass").onFirst().assertExists(); runOnIdle { s.music.search.kind = 0 }
        }
    } }
    /** Each song once: the best of them on top, where it is said and chosen, a slow source's joining the lines there, and one source alone. */
    @Test fun searchOnce() { for ((lang, on) in listOf("en" to On.Phone, "ta" to On.Phone, "zh" to On.Phone, "ar" to On.Phone, "en" to On.Computer, "ta" to On.Computer, "en" to On.Tv, "ta" to On.Tv)) {
        val slow = CompletableDeferred<Unit>()
        page("once", on, lang, listOf(Src("lists", "Tidal", catalogue = true), Src("one", "First Source"), Src("two", "Slow Source", slow), Src("three", "Gone Source", fails = true)), before = { it.music.like(song(3)); it.music.arrangeSources(listOf("lists", "two", "one", "three")) }, page = { _, n -> MusicScreen(n) }) { s, nav ->
            val find = s.music.search; runOnIdle { s.music.query.edit { replace(0, length, "paper moonlight") }; scope.launch { s.music.search() } }
            settle(3); onNodeWithText(tr("Best match")).assertDoesNotExist(); onNodeWithText(tr("Still looking…")).assertExists()
            Thread.sleep(1500); settle(4); save("once-half-$lang-$on")
            val best = find.once!!.best!!; assertEquals("Paper Moonlight", best.face.title); assertEquals(listOf("one", "lists"), best.at.map { it.song.source }); val were = find.once!!.songs.map { it.key }
            onNodeWithText(tr("Best match")).assertExists()
            slow.complete(Unit); settle(5); assertFalse(find.searching); assertEquals(were, find.once!!.songs.map { it.key }); assertEquals(listOf("two", "one", "lists"), find.once!!.best!!.at.map { it.song.source })
            save("once-all-$lang-$on")
            if (on == On.Tv) { onNodeWithText("Paper Moonlight").performTouchInput { longClick() } } else onAllNodesWithText(tr("{1} sources", 3)).onFirst().performClick()
            settle(4); save("once-places-$lang-$on"); onNodeWithText(tr("Play from")).assertExists()
            if (on != On.Phone) assertTrue(onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty(), "nothing has the focus")
            onAllNodes(hasText("First Source") and hasClickAction()).onLast().performClick(); settle(3); assertNull(nav.filters); assertEquals("one", s.music.player.now?.source); assertEquals("Paper Moonlight", s.music.player.now?.title)
            runOnIdle { s.music.player.open = false }; settle(2)
            // Pressed, a line plays from the first of them that has it.
            onAllNodesWithText("Glasshouse").onFirst().performClick(); settle(3); assertEquals("two", s.music.player.now?.source)
            onNodeWithText(tr("All sources")).performClick(); settle(3); save("once-where-$lang-$on"); onAllNodes(hasText("First Source") and hasClickAction()).onLast().performClick(); settle(3)
            assertEquals("one", find.only); onNodeWithText(tr("All sources")).assertDoesNotExist(); if (on != On.Computer) onNodeWithText("Slow Source").assertDoesNotExist(); save("once-only-$lang-$on")
            runOnIdle { find.only = null; find.kind = 3 }; settle(3); onAllNodesWithText("Glass Avenue").onFirst().assertExists(); save("once-artists-$lang-$on")
            runOnIdle { find.kind = 1 }; settle(3); save("once-songs-$lang-$on"); runOnIdle { s.music.clearSearch() }; settle(3); assertNull(find.once)
        }
    } }
    @Test fun addSongs() { for ((lang, on) in listOf("en" to On.Phone, "ta" to On.Phone, "en" to On.Computer, "en" to On.Tv)) {
        var id = ""
        page("yours-add", on, lang, before = { s -> mine(s); id = s.music.newList("New one", listOf(song(1))) }, page = { _, n -> AddSongsScreen(remember { Screen.AddSongs(id) }, n) }) { s, _ ->
            fun songs() = s.music.saved.lists.single { it.id == id }.songs.map { it.id }
            onAllNodesWithText("Glasshouse").onFirst().performClick(); settle(3); assertEquals(listOf("s1", "s0"), songs())
            onAllNodesWithText("Glasshouse").onFirst().performClick(); settle(3); assertEquals(listOf("s1"), songs()); save("yours-add-first-$lang-$on")
            onNode(hasSetTextAction()).performTextInput("glass"); settle(12); onNodeWithText("Stand-in").assertExists()
        }
    } }
}
