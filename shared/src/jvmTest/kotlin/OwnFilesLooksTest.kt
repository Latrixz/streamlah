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
import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import kotlin.test.*

/** The pages of the person's own books and music, on a phone, a television and a computer; in English, Tamil and Chinese. Pictures: LOOKS=<folder>. */
@OptIn(ExperimentalTestApi::class)
class OwnFilesLooksTest {
    private class P(val real: Platform, override val isTv: Boolean, val phone: Boolean, val dir: File) : Platform by real {
        val files = HashMap<String, String>(); var picked = 0; var given: List<PickedFile> = emptyList()
        override val hasWindow get() = !phone && !isTv
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer = throw java.io.IOException("offline")
        override suspend fun fetch(url: String): String = throw java.io.IOException("offline")
        override suspend fun engine(request: String) = """{"id":1,"result":{}}"""
        override fun pickFiles(ends: Set<String>, onPicked: (List<PickedFile>) -> Unit): Boolean { picked++; onPicked(given); return true }
        var says: Voice? = null; val heard = java.util.Collections.synchronizedList(ArrayList<Pair<String?, String?>>()); override val voice get() = says
        var asks = false; var there = SongsThere(emptyList(), emptyList())
        override val songFiles: SongFiles? = object : SongFiles {
            override val all get() = false; override val adds get() = true; override val asks get() = this@P.asks
            override suspend fun list() = there
        }
    }
    private fun found(n: Int) = SongFound("/m/$n.mp3", "/m/$n.mp3", if (n % 2 == 0) "/Music" else "/Download", 4_000_000L + n, 1, AudioTags(listOf("Midnight Harbour Lights", "Rain on Tin Roofs", "Kopi at Dawn", "Paper Lanterns")[n % 4] + if (n > 3) " $n" else "", listOf("Nadia Rahman", "Wei Lun")[n % 2], "Harbour Songs", if (n == 7) 9_000 else 180_000L + n))
    private fun show(name: String, lang: String = "en", where: String = "phone", asks: Boolean = false, before: suspend (Store, P) -> Unit = { _, _ -> }, page: @Composable (Store, Nav) -> Unit, more: ComposeUiTest.(Store, Nav, P) -> Unit = { _, _, _ -> }) {
        val main = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined); val dir = Files.createTempDirectory("sl-looks").toFile()
        try { runComposeUiTest {
            val (w, h) = when (where) { "phone" -> 390.dp to 844.dp; "tv" -> 960.dp to 540.dp; else -> 1280.dp to 800.dp }
            val p = P(DesktopPlatform(dir, File("/tmp/none"), main), where == "tv", where == "phone", dir); p.asks = asks
            val store = Store(p, main); val nav = Nav()
            runBlocking { store.start().join(); Lang.use(lang); store.ownBooks.ready(); store.ownSongs.ready(); before(store, p) }
            setContent { CompositionLocalProvider(LocalStore provides store, LocalNav provides nav, LocalType provides rememberType(), LocalWide provides (where != "phone"), LocalLifter provides nav.lifter) {
                Box(Modifier.size(w, h).background(Ink.base)) { page(store, nav); nav.sheet?.let { SheetPanel(it, nav, Modifier) } }
            } }
            fun settle(n: Int = 8) = repeat(n) { Thread.sleep(50); waitForIdle() }
            settle(); more(store, nav, p); settle()
            System.getenv("LOOKS")?.let { d -> File(d).mkdirs(); File(d, "$name-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        } } finally { runBlocking { Lang.use("en") }; main.cancel(); dir.deleteRecursively() }
    }
    private suspend fun books(s: Store, p: P) {
        for ((i, n) in listOf("The Kopitiam and the Sea", "A Long Way Down the River", "Salt").withIndex()) { val f = File(p.dir, "b$i.epub").apply { writeBytes(smallBook(n)) }; s.ownBooks.add(listOf(PickedFile(f.name, f.path, false))) }
        s.ownBooks.dropFile(s.ownBooks.books[0].id); s.notice = null
    }
    private suspend fun songs(s: Store, p: P, n: Int = 12) { p.there = SongsThere(listOf(VideoFolder("/Music", "Music"), VideoFolder("/Download", "Download", own = true)), (0 until n).map(::found)); s.ownSongs.look(); withTimeout(10_000) { while (s.ownSongs.looking != null || !s.ownSongs.kept.used) delay(10) } }

    @Test fun shelf() { for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "tv" to "en", "wide" to "en")) show("own-books", lang, where, before = ::books, page = { _, n -> LibraryScreen(n) }) { s, nav, _ ->
        // One Home for everything: the shelf is among the Library's.
        runOnIdle { nav.shelf = BOOKS_SHELF }; repeat(4) { Thread.sleep(50); waitForIdle() }
        onAllNodesWithText("Salt").onFirst().assertExists(); onNode(hasContentDescription(tr("On another device"))).assertExists()
        if (where == "tv") { runOnIdle { nav.entry.requestFocus() }; waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() } }
    } }
    @Test fun noBooks() = show("own-books-none", page = { _, n -> Column(Modifier.fillMaxSize()) { BooksShelf(n, 20.dp) } }) { s, _, p ->
        val f = File(p.dir, "x.epub").apply { writeBytes(smallBook("Imported")) }; p.given = listOf(PickedFile("x.epub", f.path, false))
        onNodeWithText("Import EPUB books").performClick(); waitUntil(timeoutMillis = 5000) { s.ownBooks.toOpen != null }
        assertEquals("Imported", s.ownBooks.toOpen!!.title)
    }
    /** The menu of a book: its page first, deleting last and asked, the first answer keeping it. */
    @Test fun bookHeld() { for (lang in listOf("en", "ta")) show("own-book-menu", lang, before = ::books, page = { _, n -> LibraryScreen(n) }) { s, nav, _ ->
        runOnIdle { nav.sheet = bookMenu(s, nav, s.ownBooks.books.last()) }; waitForIdle()
        assertEquals(tr("Delete the book"), nav.sheet!!.actions.last().first)
        val ask = nav.sheet; runOnIdle { nav.sheet!!.actions.last().second() }; assertNotSame(ask, nav.sheet); assertEquals(tr("Keep it"), nav.sheet!!.actions[0].first)
        runOnIdle { nav.sheet!!.actions[1].second() }; waitUntil(timeoutMillis = 5000) { s.ownBooks.books.size == 2 }
        runOnIdle { nav.sheet = bookMenu(s, nav, s.ownBooks.books.last()) }
    } }
    /** Read aloud in an own book, which has no source to say its language: who reads is chosen on the bar and in the settings, whether the book says its language or not. */
    @Test fun bookVoice() { for ((where, says) in listOf("phone" to "en-GB", "phone" to "und", "phone" to null, "tv" to null)) show("own-book-voice-$says", "en", where, before = { s, p ->
        p.says = object : Voice {
            override suspend fun say(text: String, language: String?, rate: Float, voice: String?, onWord: (Int, Int) -> Unit) { p.heard += language to voice; delay(60_000) }
            override fun stop() {}
            override suspend fun voices() = listOf(VoiceChoice("ava", "Ava", "en-US", true, 2), VoiceChoice("evan", "Evan", "en-US", false, 1), VoiceChoice("mei", "Mei", "zh-CN", true, 2))
        }
        val f = File(p.dir, "v.epub").apply { writeBytes(smallBook("Salt", says)) }; s.ownBooks.add(listOf(PickedFile(f.name, f.path, false))); s.notice = null
        assertEquals(says, s.ownBooks.books.single().lang)
    }, page = { s, n -> val b = s.ownBooks.books.single(); NovelReaderScreen(remember { Screen.Novel(s.ownBooks.title(b), b.chapters.mapIndexed { i, c -> Episode(c.name, null, i + 1, c.data, null, null, null) }, 0) }, n) }) { s, nav, p ->
        fun rest() = repeat(8) { Thread.sleep(50); waitForIdle() }
        waitUntil(timeoutMillis = 5000) { onAllNodesWithText("For my mother.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithContentDescription("Read aloud").onFirst().performClick(); waitUntil(timeoutMillis = 5000) { p.heard.isNotEmpty() }; rest()
        assertEquals("en", p.heard.last().first); onNodeWithText("Ava").performClick(); rest()
        onNodeWithText("Mei", substring = true).assertDoesNotExist(); onNodeWithText("Evan", substring = true).performClick(); runOnIdle { nav.sheet = null }; rest()
        assertEquals("evan", s.prefs.bookVoices["en"]); assertEquals("en" to "evan", p.heard.last()); onNodeWithText("Evan").assertExists()
        onNodeWithContentDescription("Reader settings").performClick(); rest(); onAllNodesWithText("Read aloud").onFirst().performClick(); rest()
        onNodeWithText("Voice  ·  ", substring = true).assertExists(); onAllNodesWithText("Evan", substring = true).assertCountEquals(2)
    } }
    /** A book whose file isn't here: said on its page, with choosing it; no Download. */
    @Test fun fileElsewhere() = show("own-book-away", before = ::books, page = { s, n -> val sc = remember { Screen.DetailsOf(s.ownBooks.title(s.ownBooks.books[0])) }; DetailsScreen(sc, n) }) { _, _, p ->
        waitUntil(timeoutMillis = 5000) { onAllNodesWithText("Choose its file").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Try again").assertExists(); onAllNodesWithText("Download").assertCountEquals(0)
        onNodeWithText("Choose its file").performClick(); assertEquals(1, p.picked)
    }
    @Test fun bookPage() = show("own-book-page", before = ::books, page = { s, n -> val sc = remember { Screen.DetailsOf(s.ownBooks.title(s.ownBooks.books[2])) }; DetailsScreen(sc, n) }) { _, _, _ -> onNodeWithText("Read").assertExists(); onAllNodesWithText("Download").assertCountEquals(0) }

    @Test fun offered() { for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "wide" to "en")) show("own-music-offer", lang, where, page = { s, n -> s.music.shown = MusicStore.LIBRARY; MusicScreen(n) }) { _, nav, _ ->
        onNodeWithText(tr("Find my music")).performClick(); assertTrue(nav.stack.last() is Screen.FoundMusic) } }
    @Test fun found() { for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "tv" to "en", "wide" to "en")) show("own-music-found", lang, where, before = ::songs2, page = { _, n -> FoundMusicScreen(remember { Screen.FoundMusic() }, n) }) { s, nav, _ ->
        assertEquals(11, s.ownSongs.songs.size)
        onNodeWithText(tr("Not music")).performClick(); assertEquals(SongSkip.NotMusic.name, (nav.stack.last() as Screen.FoundMusic).show)
        onNodeWithText("Music").performClick(); waitUntil(timeoutMillis = 3000) { "/Music" in s.ownSongs.kept.out }; onNodeWithText("Music").performClick(); waitUntil(timeoutMillis = 3000) { s.ownSongs.songs.size == 11 } } }
    private suspend fun songs2(s: Store, p: P) = songs(s, p)
    private suspend fun deep(s: Store, p: P) { val at = "/storage/emulated/0"; val dirs = listOf("Music/Jay Chou/Fantasy", "Music/Jay Chou/Live", "Music/Nadia Rahman", "BCR/2026-12-30", "BCR/2026-12-31", "Download", "")
        p.there = SongsThere(dirs.map { d -> "$at/$d".trimEnd('/').let { VideoFolder(it, it.substringAfterLast('/')) } }, (0 until 28).map { n -> found(n).let { f -> val d = "$at/${dirs[n % 7]}".trimEnd('/'); SongFound("$d/$n.mp3", "$d/$n.mp3", d, f.size, f.at, AudioTags("Song $n", "Artist", "Album", 200_000)) } })
        s.ownSongs.look(); withTimeout(10_000) { while (s.ownSongs.looking != null || !s.ownSongs.kept.used) delay(10) } }
    /** The folders as they lie in each other: opened, turned off with all in them, looked for by name; a recorder's calls off at first. By a remote: OK is the switch, Right and Left open and close. */
    @Test fun folders() { for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "phone" to "ar", "tv" to "en", "wide" to "en")) show("own-music-folders", lang, where, before = ::deep, page = { _, n -> CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides if (lang == "ar") androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) { FoundMusicScreen(remember { Screen.FoundMusic() }, n) } }) { s, _, _ ->
        fun rest() = repeat(6) { Thread.sleep(50); waitForIdle() }
        fun to(name: String) { onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(name)); rest() }
        assertEquals(20, s.ownSongs.songs.size); to("Music"); val at = "/storage/emulated/0"
        if (where == "tv") {
            fun key(k: androidx.compose.ui.input.key.Key) { onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(k) }; rest() }
            // The page's own button has the focus first.
            waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; rest(); to("Music"); onNodeWithText("Music").requestFocus(); rest(); onNodeWithText("Music").assertIsFocused()
            key(androidx.compose.ui.input.key.Key.DirectionRight); to("Jay Chou"); key(androidx.compose.ui.input.key.Key.DirectionLeft); onNodeWithText("Jay Chou").assertDoesNotExist()
            key(androidx.compose.ui.input.key.Key.DirectionCenter); assertEquals(setOf("$at/Music"), s.ownSongs.kept.out); key(androidx.compose.ui.input.key.Key.DirectionCenter); assertEquals(emptySet(), s.ownSongs.kept.out)
            key(androidx.compose.ui.input.key.Key.DirectionRight)
        } else {
            onNodeWithText("Music").performClick(); rest(); to("Jay Chou"); onNodeWithText("Jay Chou").performClick(); rest()
            runOnIdle { s.ownSongs.lookIn("$at/Music/Jay Chou", false) }; waitUntil(timeoutMillis = 3000) { s.ownSongs.songs.size == 12 }
            // Past it, for the line to be clear of the buttons along the foot.
            to(tr("From now on")); onNodeWithText("Live").performClick(); waitUntil(timeoutMillis = 3000) { s.ownSongs.songs.size == 16 }
            // The switch of a folder with others in it is a press of its own: it stays open.
            to("Download"); val row = onNodeWithText("BCR"); row.performTouchInput { click(if (lang == "ar") centerLeft + androidx.compose.ui.geometry.Offset(38.dp.toPx(), 0f) else centerRight - androidx.compose.ui.geometry.Offset(38.dp.toPx(), 0f)) }
            waitUntil(timeoutMillis = 3000) { s.ownSongs.songs.size == 24 }; onNodeWithText("2026-12-30").assertDoesNotExist(); assertEquals(setOf("$at/Music/Jay Chou/Live", "$at/BCR"), s.ownSongs.kept.on)
        }
    } }
    @Test fun folderSought() = show("own-music-sought", before = ::deep, page = { _, n -> FoundMusicScreen(remember { Screen.FoundMusic() }, n) }) { s, _, _ ->
        onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasSetTextAction()); onNode(hasSetTextAction()).performTextInput("jay"); repeat(6) { Thread.sleep(50); waitForIdle() }
        onNodeWithText("Jay Chou").assertExists(); onNodeWithText("Nadia Rahman").assertDoesNotExist(); onNodeWithText("Jay Chou").performClick(); waitUntil(timeoutMillis = 3000) { s.ownSongs.songs.size == 12 }
    }
    @Test fun notAllowed() = show("own-music-ask", asks = true, page = { _, n -> FoundMusicScreen(remember { Screen.FoundMusic() }, n) }) { _, _, _ -> onNodeWithText("Allow").assertExists() }
    @Test fun reasons() = show("own-music-why", before = ::songs2, page = { _, n -> FoundMusicScreen(remember { Screen.FoundMusic(SongSkip.NotMusic.name) }, n) }) { s, _, _ ->
        onNodeWithText("Add anyway").performClick(); waitUntil(timeoutMillis = 3000) { s.ownSongs.songs.size == 12 }; onNodeWithText("Nothing is left here").assertExists() }
    /** On device, a page of its own and beside the side bar; a song removed, asked first, and put back. */
    @Test fun onDevice() { for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "tv" to "en", "wide" to "en")) show("own-music", lang, where, before = ::songs2, page = { s, n -> if (where == "wide") { remember { s.music.shown = MusicStore.LIBRARY; s.music.pane = ON_DEVICE }; MusicScreen(n) } else OwnMusicScreen(remember { Screen.OwnMusic(ON_DEVICE) }, n) }) { s, nav, _ ->
        onAllNodesWithText("Kopi at Dawn").onFirst().assertExists()
        val song = s.ownSongs.songs[0]; runOnIdle { songSheet(s, nav, song) }; assertEquals(tr("Remove from Streamlah"), nav.sheet!!.actions.last().first)
        runOnIdle { nav.sheet!!.actions.last().second() }; assertEquals(tr("Keep it"), nav.sheet!!.actions[0].first); runOnIdle { nav.sheet!!.actions[1].second() }; waitUntil(timeoutMillis = 3000) { s.ownSongs.songs.size == 10 }
        runOnIdle { nav.sheet = null; s.ownSongs.putBack(song.id) }; waitUntil(timeoutMillis = 3000) { s.ownSongs.songs.size == 11 }
    } }
    @Test fun removed() = show("own-music-removed", before = { s, p -> songs(s, p); s.ownSongs.remove(listOf(s.ownSongs.songs[0].id)); delay(100) }, page = { _, n -> FoundMusicScreen(remember { Screen.FoundMusic(REMOVED_SONGS) }, n) }) { s, _, _ -> onNodeWithText("Put back").performClick(); waitUntil(timeoutMillis = 3000) { s.ownSongs.kept.removed.isEmpty() } }
    @Test fun addBox() { for (lang in listOf("en", "ta")) show("own-add-box", lang, page = { _, n -> Box(Modifier.fillMaxSize()) { AddPanel(remember { Adding() }, n, Modifier) } }) { _, _, _ -> onNodeWithText(tr("Import EPUB books")).assertExists(); onNodeWithText(tr("Find my music")).assertExists() } }
    /** Ten thousand songs: the page comes up and moves without waiting on them. */
    @Test fun manySongs() = show("own-music-many", before = { s, p -> songs(s, p, 10_000) }, page = { s, n -> YourMusicScreen(remember { Screen.YourMusic(YoursTab.Songs) }, n) }) { s, _, _ ->
        waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("Shuffle all")).fetchSemanticsNodes().isNotEmpty() }
        val at = System.nanoTime(); onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToIndex(5000); waitForIdle(); val ms = (System.nanoTime() - at) / 1_000_000
        println("Half way down ${s.ownSongs.songs.size} songs in $ms ms"); assertTrue(ms < 3000)
        val t = System.nanoTime(); runOnIdle { s.music.player.play(s.ownSongs.songs, 5000) }; waitForIdle(); println("Played in ${(System.nanoTime() - t) / 1_000_000} ms")
    }
}
