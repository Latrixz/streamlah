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
import java.awt.Color as Awt
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.*

/** An album's, artist's and playlist's page on a phone, a computer and a television; arranging; the panel to add to a playlist; pages kept for the next time. Pictures: LOOKS=<folder>. */
@OptIn(ExperimentalTestApi::class)
class MusicHeadTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val covers = File(System.getProperty("java.io.tmpdir"), "sl-covers-${ProcessHandle.current().pid()}").apply { mkdirs(); deleteOnExit() }
    /** A cover of [px]: two colours and a circle. */
    private fun cover(n: Int, px: Int = 600): String = File(covers, "c$n-$px.png").also { f -> if (!f.exists()) {
        val b = BufferedImage(px, px, BufferedImage.TYPE_INT_RGB); val g = b.createGraphics()
        val c = listOf(Awt(0xE0, 0x6C, 0x3B), Awt(0x2E, 0x7D, 0x9A), Awt(0x7A, 0x4F, 0xB0), Awt(0xC8, 0xA0, 0x3C), Awt(0x3A, 0x8F, 0x5C))[n % 5]
        g.paint = GradientPaint(0f, 0f, c.brighter(), px.toFloat(), px.toFloat(), c.darker().darker()); g.fillRect(0, 0, px, px); g.color = Awt(255, 240, 210); g.fillOval(px / 4, px / 4, px / 3, px / 3); g.dispose()
        javax.imageio.ImageIO.write(b, "png", f); f.deleteOnExit() } }.toURI().toString()
    private fun song(n: Int) = Song("s$n", listOf("Midnight Harbour Lights", "Rain on Tin Roofs", "Kopi at Dawn", "The Long Road Home (Extended Mix)", "Paper Lanterns")[n % 5], "fake", listOf("Nadia Rahman", "The Lantern Collective", "Wei Lun")[n % 3], "a${n % 3}", listOf("Harbour Songs", "Tide Tables")[n % 2], "al1", cover(n), (150 + n * 17) * 1000L, keepable = true)
    private object Out : AudioOut {
        override var events: AudioEvents? = null
        override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) {}
        override fun follow(s: MusicStream?, about: NowPlaying?) {}
        override fun play() {}; override fun pause() {}; override fun seek(ms: Long) {}; override fun stop() {}
        override val positionMs = 0L; override val durationMs = 1L; override val playing = false; override val buffering = false
        override fun show(n: NowPlaying?) {}
    }
    private inner class Fake(val px: Int = 600) : MusicSource {
        var down = false; var asked = 0
        override val id = "fake"; override val name = "Stand-in"
        override suspend fun home(): List<MusicShelf> { asked++; if (down) error("no way there"); return listOf(MusicShelf("Trending this week", (0..8).map(::song))) }
        override suspend fun search(query: String) = MusicFound()
        override suspend fun page(item: MusicItem): MusicPage { asked++; if (down) error("no way there")
            return if (item.kind == MusicKind.Artist) MusicPage(item.copy(art = cover(2, px)), (0..9).map(::song), "Singer and songwriter from the harbour town.", null, listOf(MusicItem(MusicKind.Album, "al1", "Harbour Songs", id, "2024", cover(1))))
            else MusicPage(item.copy(sub = "Nadia Rahman", art = cover(0, px)), (0..11).map(::song), null, 2024) }
        override suspend fun stream(t: Song) = MusicStream("about:blank")
    }
    private inner class P(val tv: Boolean, val files: ConcurrentHashMap<String, String> = ConcurrentHashMap()) : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) {
        override fun audio(): AudioOut = Out
        override suspend fun read(name: String): String? = files[name]
        override suspend fun write(name: String, text: String) { if (name.startsWith(CACHE)) files[name] = text }
        override val isTv = tv; override val hasTouch = !tv; override val hasWindow = !tv; override val keyed = tv
        override fun places() = emptyList<KeepPlace>()
        override fun homePlace(): KeepPlace? = null
    }
    private val album = MusicItem(MusicKind.Album, "al1", "Harbour Songs", "fake")
    private enum class On { Phone, Computer, Tv }
    private fun ComposeUiTest.settle(n: Int = 8) = repeat(n) { Thread.sleep(80); mainClock.advanceTimeBy(120); waitForIdle() }
    private fun ComposeUiTest.save(name: String) { System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) } }
    private fun page(name: String, on: On, lang: String = "en", source: Fake = Fake(), p: P = P(on == On.Tv), before: (Store) -> Unit = {}, page: @Composable (Nav) -> Unit, more: ComposeUiTest.(Store, Nav) -> Unit = { _, _ -> }) = runComposeUiTest {
        val store = Store(p, scope); val nav = Nav()
        runBlocking { store.start().join(); Lang.use(lang); store.music.sources.adding(source); store.music.shown = "fake" }; before(store)
        try {
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides (on != On.Phone), androidx.compose.ui.platform.LocalLayoutDirection provides if (Lang.rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) {
                Box(when (on) { On.Phone -> Modifier.size(390.dp, 844.dp); On.Computer -> Modifier.size(1280.dp, 800.dp); On.Tv -> Modifier.size(960.dp, 540.dp) }.background(Ink.base)) { page(nav); nav.sheet?.let { SheetPanel(it, nav, Modifier) } }
            } }
            settle(15); more(store, nav); settle(3); save(name)
        } finally { runBlocking { Lang.use("en") } }
    }
    private fun done(s: Store, n: IntRange) = s.downloads.seed(n.map { song(it) }.map { x -> Download("d" + x.id, musicFolder(x), x.title, null, null, x.key, state = Saved2.Done, song = x) })

    @Test fun albums() {
        for ((lang, on) in listOf("en" to On.Phone, "ta" to On.Phone, "zh" to On.Phone, "ar" to On.Phone, "en" to On.Computer, "ta" to On.Computer, "en" to On.Tv, "ta" to On.Tv)) page("head-album-$lang-$on", on, lang, before = { done(it, 0..3) }, page = { n -> MusicPageScreen(remember { Screen.MusicOf(album) }, n) }) { s, _ ->
            onNodeWithText(tr("{1} play offline", 4)).assertExists(); onNodeWithText(tr("Download {1} more", 8)).assertExists()
            if (on == On.Tv) onNode(hasText(tr("Play")) and hasClickAction()).assertIsFocused()
            if (lang == "en") { onNodeWithText("Save").performClick(); settle(3); assertTrue(s.music.saved.follows(album)); onNodeWithText("Saved").assertExists() }
        }
        page("head-album-hover", On.Computer, page = { n -> OwnMusicScreen(remember { Screen.OwnMusic(LIKED) }, n) }, before = { s -> repeat(4) { s.music.like(song(it)) } }) { _, _ ->
            onNodeWithText(song(1).title).performMouseInput { moveTo(center) }; settle(3); onNodeWithContentDescription("Remove from Liked songs").assertExists(); onNodeWithContentDescription("Add to a playlist").assertExists() }
        page("head-album-small", On.Phone, source = Fake(px = 160), page = { n -> MusicPageScreen(remember { Screen.MusicOf(album) }, n) })
        page("head-album-scrolled", On.Phone, page = { n -> MusicPageScreen(remember { Screen.MusicOf(album) }, n) }) { _, _ -> onRoot().performTouchInput { swipeUp() }; settle() }
    }
    @Test fun artists() { for (on in On.entries) page("head-artist-$on", on, page = { n -> MusicPageScreen(remember { Screen.MusicOf(MusicItem(MusicKind.Artist, "a0", "Nadia Rahman", "fake")) }, n) }) { _, _ -> onNodeWithText("Follow").assertExists() } }

    @Test fun playlists() { for ((lang, on) in listOf("en" to On.Phone, "ta" to On.Phone, "en" to On.Computer, "zh" to On.Computer, "en" to On.Tv)) {
        var id = ""
        page("head-playlist-$lang-$on", on, lang, before = { s -> done(s, 0..1); id = s.music.newList("Late night drive", (0..7).map(::song)) }, page = { n -> OwnMusicScreen(remember { Screen.OwnMusic(id) }, n) }) { s, nav ->
            onNodeWithText(tr("{1} play offline", 2)).assertExists()
            onNodeWithText(tr("More")).performClick(); settle(3)
            assertNotNull(nav.sheet); save("head-playlist-more-$lang-$on"); runOnIdle { nav.sheet = null }; settle(3)
        }
    }; page("head-liked", On.Phone, before = { s -> repeat(4) { s.music.like(song(it)) } }, page = { n -> OwnMusicScreen(remember { Screen.OwnMusic(LIKED) }, n) }) }

    /** A playlist of many covers: a wall of them over its top, small Shuffle and a pin that puts it first; graphics light, one cover. */
    @Test fun wall() { for ((lang, on) in listOf("en" to On.Phone, "ta" to On.Phone, "zh" to On.Phone, "ar" to On.Phone, "en" to On.Computer, "ta" to On.Computer, "ar" to On.Computer, "en" to On.Tv, "ta" to On.Tv)) {
        var id = ""; val many = (0..13).map { i -> song(i).copy(id = "w$i", art = cover(i, 300 + i)) }; assertEquals(14, wallOf(many).size); assertTrue(wallOf(many.take(5)).isEmpty())
        page("head-wall-$lang-$on", on, lang, before = { s -> if (on == On.Tv && lang == "en") s.setPrefs { it.copy(graphics = Graphics.Full) }; done(s, 0..1); s.music.newList("Gym", listOf(song(1))); id = s.music.newList("Evening drive", many); s.music.newList("Last", listOf(song(2))) }, page = { n -> OwnMusicScreen(remember { Screen.OwnMusic(id) }, n) }) { s, _ ->
            onNodeWithText(tr("Shuffle")).assertDoesNotExist(); onNodeWithContentDescription(tr("Shuffle")).assertExists()
            val play = onNodeWithText(tr("Play")).getBoundsInRoot(); assertTrue(play.top < 480.dp, "Play is at $play")
            if (on == On.Tv) onNodeWithText(tr("Play")).assert(isFocused())
            onNodeWithContentDescription(tr("Pin playlist")).performClick(); settle(3); assertEquals(listOf(id), s.music.saved.pinned); assertEquals(id, s.music.saved.listsShown.first().id)
            if (lang == "en" && on == On.Phone) { save("head-wall-pinned"); runOnIdle { s.music.deleteList(id) }; assertTrue(s.music.saved.pinned.isEmpty()) } else onNodeWithContentDescription(tr("Unpin playlist")).assertExists()
        }
    } }

    /** Arranged: a song dragged by its handle, one moved by keys; what came in meanwhile stays; the playlist keeps the order. */
    @Test fun arranging() {
        for ((lang, on) in listOf("en" to On.Phone, "ta" to On.Phone, "en" to On.Tv)) {
            var id = ""
            page("head-arrange-$lang-$on", on, lang, before = { s -> id = s.music.newList("Late night drive", (0..4).map(::song)) }, page = { n -> OwnMusicScreen(remember { Screen.OwnMusic(id) }, n) }) { s, _ ->
                fun order() = s.music.saved.lists.single { it.id == id }.songs.map { it.id }
                onNodeWithText(tr("Arrange")).performClick(); settle(5)
                if (on == On.Phone) {
                    val from = onNodeWithText(song(0).title).getBoundsInRoot(); val to = onNodeWithText(song(2).title).getBoundsInRoot(); val end = if (Lang.rtl) 40.dp else 348.dp
                    onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(end.toPx(), (from.top + 12.dp).toPx())) }
                    repeat(12) { i -> onRoot().performTouchInput { moveTo(androidx.compose.ui.geometry.Offset(end.toPx(), (from.top + 12.dp + (to.top - from.top + 14.dp) * ((i + 1) / 12f)).toPx())) }; waitForIdle() }
                    save("head-arrange-held-$lang"); onRoot().performTouchInput { up() }
                } else {
                    onNode(hasText(song(0).title) and hasClickAction()).requestFocus(); waitForIdle(); onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionCenter) }; settle(3)
                    repeat(2) { onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; settle(3) }
                    save("head-arrange-held-tv"); onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionCenter) }
                }
                settle(5); assertEquals(listOf("s1", "s2", "s0", "s3", "s4"), order())
                // A song added on another device while this is open stays.
                runOnIdle { val was = s.music.saved.lists.single { it.id == id }.songs; s.music.addTo(id, listOf(song(7))); s.music.arrange(id, was.reversed()) }
                assertEquals(listOf("s4", "s3", "s0", "s2", "s1", "s7"), order())
                onNodeWithText(tr("Done")).performClick(); settle(4); onNodeWithContentDescription(tr("Shuffle")).assertExists()
            }
        }
    }
    @Test fun addPanel() { for (lang in listOf("en", "ta")) page("head-add-$lang", On.Phone, lang, before = { s -> s.music.newList("Late night drive", (0..7).map(::song)); s.music.newList("Road trip", listOf(song(1))) }, page = { n -> MusicPageScreen(remember { Screen.MusicOf(album) }, n) }) { s, nav ->
        onNodeWithText(tr("Add to a playlist")).performClick(); settle(4)
        runOnIdle { nav.sheet!!.actions.single { it.first == "Road trip" }.second() }
        // The one already there isn't in it twice.
        assertEquals(12, s.music.saved.lists.single { it.name == "Road trip" }.songs.size)
        runOnIdle { nav.sheet!!.actions.first().second() }; assertTrue(s.music.saved.lists.any { it.name == "Harbour Songs" && it.songs.size == 12 })
    } }

    /** The next start shows the front page and an album at once as they were, says so while the source can't be reached; nothing is kept in a private space. */
    @Test fun lastTime() {
        val p = P(false)
        page("head-kept-first", On.Phone, p = p, page = { MusicScreen(it) }) { _, _ -> onNodeWithText("Trending this week").assertExists() }
        page("head-kept-album", On.Phone, p = p, page = { n -> MusicPageScreen(remember { Screen.MusicOf(album) }, n) })
        assertTrue(p.files.keys.count { it.startsWith("$CACHE/music-") && it.endsWith(".json") } == 2, "${p.files.keys}")
        for (lang in listOf("en")) {
            page("head-old-home", On.Phone, lang, Fake().apply { down = true }, p, page = { MusicScreen(it) }) { _, _ -> onNodeWithText("Trending this week").assertExists(); onNodeWithText(tr("This is how it was last time"), substring = true).assertExists() }
            page("head-old-album", On.Phone, lang, Fake().apply { down = true }, p, page = { n -> MusicPageScreen(remember { Screen.MusicOf(album) }, n) }) { _, _ -> onNodeWithText(tr("This is how it was last time"), substring = true).assertExists(); onAllNodesWithText(song(0).title).onFirst().assertExists() }
        }
    }
    /** YouTube Music's page on the 31st of December: two rows of one name, and a card twice in one. It closed the app (fak0785, Discord). */
    @Test fun rowsOfOneName() {
        val card = MusicItem(MusicKind.Playlist, "p1", "Countdown", "fake")
        val source = object : MusicSource by Fake() { override suspend fun home() = listOf(MusicShelf("New Year's Eve", (0..3).map(::song)), MusicShelf("New Year's Eve", items = listOf(card, card))) }
        for (on in On.entries) page("head-one-name-$on", on, before = { s -> s.music.sources.adding(source) }, page = { MusicScreen(it) }) { _, _ ->
            onAllNodesWithText("New Year's Eve").assertCountEquals(2); onAllNodesWithText("Countdown").assertCountEquals(2) }
    }

    /** A source's home with two rows of one name, and someone twice in a cast. */
    @Test fun homeRowsAndCastApart() {
        fun row(n: String) = Row(n, emptyList())
        assertEquals(listOf("Movies", "Movies (3)", "Shows", "Movies (2)", "Movies (4)"), listOf("Movies", "Movies", "Shows", "Movies (2)", "Movies").map(::row).apart().map { it.name })
        val fine = listOf(row("Movies"), row("Shows")); assertSame(fine, fine.apart())
        val who = Person("Nadia Rahman", null, "Mei")
        page("cast-twice", On.Phone, page = { CastRow(listOf(who, who.copy(role = "Director")), Title("Harbour", "h", "fake"), 20.dp) }) { _, _ -> onAllNodesWithText("Nadia Rahman").assertCountEquals(2) }
    }

    @Test fun keptPagesAreFew() = runBlocking {
        val gone = mutableListOf<String>(); val p = P(false); var hidden = false
        val pages = MusicPages(object : Platform by p { override fun dataPath(name: String) = name; override fun fileThere(path: String) = true; override suspend fun delete(path: String) { gone += path; p.files.remove(path) } }, { !hidden }, most = 3)
        fun item(n: Int) = MusicItem(MusicKind.Album, "x$n", "Album $n", "fake")
        for (n in 0..2) pages.keep(item(n), MusicPage(item(n), listOf(song(n))))
        assertEquals("s0", pages.page(item(0))!!.tracks.single().id)
        pages.keep(item(3), MusicPage(item(3), listOf(song(3))))
        // The one looked at longest ago goes: not the first, seen since.
        assertNull(pages.page(item(1))); assertNotNull(pages.page(item(0))); assertEquals(1, gone.size)
        hidden = true; assertNull(pages.page(item(0))); pages.keep(item(9), MusicPage(item(9), listOf(song(9)))); hidden = false; assertNull(pages.page(item(9)))
        pages.clear(); assertNull(pages.page(item(0)))
    }
    /** Thousands of songs in a list and downloaded: the page asks nothing of each at every frame. */
    @Test fun manySongs() { val many = (0 until 6000).map { song(it % 5).copy(id = "m$it", title = "Song $it") }; var id = ""
        page("head-many", On.Computer, before = { s -> s.downloads.seed(many.take(3000).map { x -> Download("d" + x.id, musicFolder(x), x.title, null, null, x.key, state = Saved2.Done, song = x) }); id = s.music.newList("All of it", many) }, page = { n -> OwnMusicScreen(remember { Screen.OwnMusic(id) }, n) }) { s, _ ->
            onNodeWithText("3,000", substring = true).let { runCatching { it.assertExists() } }
            val t = System.nanoTime(); repeat(100) { for (x in many) s.playsOffline(x) }; val ms = (System.nanoTime() - t) / 1_000_000
            assertTrue(ms < 3000, "600,000 songs looked up in $ms ms")
        } }
}
