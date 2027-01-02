package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** How playlists friends fill together and listening together look, on a phone, a computer and a TV. LOOKS=<folder> keeps the pictures. */
@OptIn(ExperimentalTestApi::class)
class TogetherLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class P(real: Platform, private val tv: Boolean, private val touch: Boolean) : Platform by real {
        override val isTv get() = tv; override val keys get() = tv; override val hasTouch get() = touch; override val hasWindow get() = !tv && !touch
        override fun audio(): AudioOut? = null
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer = throw java.io.IOException("offline")
    }
    private fun song(n: Int) = Song("s$n", listOf("Midnight Harbour Lights", "Rain on Tin Roofs", "Kopi at Dawn", "The Long Road Home (Extended Mix)", "Paper Lanterns")[n % 5], Audius.ID, listOf("Nadia Rahman", "The Void Decks")[n % 2], ms = 200_000L + n * 1000)
    private val ids = listOf("me", "mina", "theo")
    private val people = listOf(SharedPerson("me", name = "Sam", avatar = 3), SharedPerson("mina", name = "Mina", avatar = 7), SharedPerson("theo", name = "Theo", avatar = 11), SharedPerson("ravi", asked = true, name = "Ravi", avatar = 15))
    private fun friends(s: Store) = s.friends.change { it.copy(contacts = listOf(Contact("mina", Bond.Friend, "mina", "Mina", 7), Contact("theo", Bond.Friend, "theo.k", "Theo", 11), Contact("xi", Bond.Friend, "xi", "Xi", 5))) }
    private fun shared(s: Store, owner: String = "me", arrange: Boolean = true): String {
        friends(s); val id = s.music.newList("Road trip", (0..8).map(::song))
        s.music.shared.show(SharedList(id, "k", owner, arrange, 9, people, (0..8).map { i -> SharedSong(songId("k", song(i).key), song(i), ids[i % 3], 100L + i, i + 1.0) }, name = "Road trip"), "me", listOf(SharedAsk("other", "k", "theo", "Dinner at ours", 27, 2)))
        s.changeMusic { m -> m.copy(sharedSeen = mapOf(id to 105L), lists = m.lists.map { it.copy(shared = it.id == id) }) }
        return id
    }
    private fun room(host: Boolean, lacks: Boolean = false) = MusicRoom(if (host) "a" else "b", "a", false, "2", true, 84.0, 0, listOf(RoomMember("a", "Sam", 3), RoomMember("b", "Mina", 7, lacks = lacks), RoomMember("c", "Theo", 11, sounds = false)),
        (0..6).map { i -> RoomSong("${i + 1}", listOf("a", "b", "c")[i % 3], "x", song(i), SongFrom("Tunes", "https://tunes.example/list.json", "tunes")) })
    private enum class At(val w: Int, val h: Int) { Phone(390, 844), Wide(1280, 800), Tv(960, 540) }
    private fun shot(name: String, lang: String, at: At, page: @Composable BoxScope.(Nav) -> Unit, before: (Store, Nav) -> Unit = { _, _ -> }, more: ComposeUiTest.(Store, Nav) -> Unit = { _, _ -> }) = runComposeUiTest {
        val store = Store(P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), at == At.Tv, at == At.Phone), scope); val nav = Nav()
        runBlocking { store.start().join(); Lang.use(lang) }; store.music.shown = MusicStore.LIBRARY; NavHolder.nav = nav; before(store, nav)
        try {
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalNav provides nav, LocalWide provides (at != At.Phone), androidx.compose.ui.platform.LocalLayoutDirection provides if (Lang.rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) {
                Box(Modifier.size(at.w.dp, at.h.dp).background(Ink.base)) { page(nav); Slides(nav.peopleOf) { id, slide -> PeoplePanel(id, nav, slide) }; Slides(nav.together.takeIf { it }) { _, slide -> TogetherPanel(nav, slide) }; Slides(nav.sheet) { sh, slide -> SheetPanel(sh, nav, slide) } }
            } }
            repeat(8) { Thread.sleep(50); mainClock.advanceTimeBy(200); waitForIdle() }
            System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name-$lang-${at.name.lowercase()}.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            more(store, nav); repeat(2) { Thread.sleep(50); mainClock.advanceTimeBy(200); waitForIdle() }
        } finally { runBlocking { Lang.use("en") } }
    }
    private val everywhere = listOf("en" to At.Phone, "ta" to At.Phone, "ar" to At.Phone, "en" to At.Wide, "ta" to At.Tv)

    /** A shared playlist's page: its people, who put each song in, and what is new. */
    @Test fun playlist() { for ((lang, at) in everywhere) { var id = ""
        shot("shared-page", lang, at, { n -> OwnMusicScreen(remember { Screen.OwnMusic(id) }, n) }, { s, _ -> id = shared(s) }) { s, _ ->
            assertEquals(3, s.music.shared.fresh(id).size + 1, "two of the last three are others'"); onAllNodesWithText(tr("People")).onFirst().assertExists()
            if (at != At.Tv) onAllNodes(hasContentDescription(tr("Added by {1}", tr("You")))).onFirst().assertExists()
        } } }
    /** Its people; a friend pressed is asked, and taking one out is asked first. */
    @Test fun people() { for ((lang, at) in everywhere) { var id = ""
        shot("shared-people", lang, at, {}, { s, n -> id = shared(s); n.peopleOf = id }) { _, n ->
            onNodeWithText("Ravi").assertExists(); onNodeWithText(tr("Not in it yet")).assertExists(); onNodeWithText("Mina").performClick(); waitForIdle()
            assertEquals(tr("Keep them in it"), n.sheet!!.actions.first().first); runOnIdle { n.sheet = null }; waitForIdle()
            if (at == At.Tv) assertTrue(onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty(), "a remote has somewhere to be")
        }
        // Its invite link, on: sent, and turned off; whoever is taken out can't come back by it.
        shot("shared-link", lang, at, {}, { s, n -> id = shared(s); s.music.shared.of(id)!!.let { s.music.shared.show(it.copy(door = "d"), "me") }; n.peopleOf = id }) { _, n ->
            onNodeWithText(tr("Send an invite link")).assertExists(); onNodeWithText(tr("Turn the link off")).assertExists(); onNodeWithText("Mina").performClick(); waitForIdle()
            assertEquals(tr("They keep a copy. The songs they added stay. The invite link is turned off, so they can't come back by it"), n.sheet!!.note); runOnIdle { n.sheet = null }; waitForIdle() }
        shot("shared-none", lang, at, {}, { s, n -> friends(s); n.peopleOf = s.music.newList("Running", listOf(song(1))) }) { _, _ -> onNodeWithText("Xi").assertExists(); onNodeWithText(tr("Stop sharing")).assertDoesNotExist() } } }
    /** What a link brings, before it is taken: a copy, with a source to add, and a playlist to fill. */
    @Test fun links() { for ((lang, at) in everywhere) {
        shot("link-copy", lang, at, {}, { s, n -> showCopy(s, n, PlaylistCopy("Road trip", listOf(song(0) to null, song(1).copy(source = "plugin:tunes") to SongFrom("Tunes", "https://tunes.example/list.json", "tunes", 1)))) }) { s, n ->
            onNodeWithText(tr("Install {1}", "Tunes")).assertExists(); onNodeWithText(tr("Add to your playlists")).performClick(); waitForIdle()
            assertEquals("Road trip", s.music.saved.lists.first().name); assertEquals(2, s.music.saved.lists.first().songs.size); assertTrue(n.stack.last() is Screen.OwnMusic) }
        shot("link-fill", lang, at, {}, { s, n -> showFill(s, n, SharedAsk("plabc12345", "k", "", "Road trip", 27, 3), "d") }) { _, _ -> onNodeWithText(tr("Join")).assertExists(); onNodeWithText(tr("Not now")).assertExists() } } }
    /** A room announced on Discord: only its host's to do, and asked first. */
    @Test fun announced() {
        shot("together-announce", "en", At.Phone, {}, { s, n -> s.music.together.pretend(room(true)); n.together = true }) { _, n -> onNodeWithText(tr("Announce on Discord")).performClick(); waitForIdle(); assertEquals(tr("Cancel"), n.sheet!!.actions.first().first); runOnIdle { n.sheet = null } }
        shot("together-guest-all", "en", At.Phone, {}, { s, n -> s.music.together.pretend(room(false)); n.together = true }) { _, _ -> onNodeWithText(tr("Announce on Discord")).assertDoesNotExist() } }
    /** A guest in a list only its maker arranges: no Arrange or Rename, Remove only on their own. */
    @Test fun guest() { var id = ""
        shot("shared-guest", "en", At.Phone, { n -> OwnMusicScreen(remember { Screen.OwnMusic(id) }, n) }, { s, _ -> id = shared(s, "theo", arrange = false) }) { s, n ->
            onNodeWithText(tr("More")).performClick(); waitForIdle(); val all = n.sheet!!.actions.map { it.first }
            assertFalse(tr("Arrange") in all || tr("Rename") in all || tr("Delete") in all, "$all"); assertTrue(tr("Leave the playlist") in all)
            runOnIdle { songSheet(s, n, song(1), id to 1) }; assertFalse(tr("Remove from this playlist") in n.sheet!!.actions.map { it.first })
            runOnIdle { songSheet(s, n, song(0), id to 0) }; assertTrue(tr("Remove from this playlist") in n.sheet!!.actions.map { it.first }); runOnIdle { n.sheet = null }
        } }
    /** Being asked waits on Music's front and with the playlists; beside them, the faces and how many are new. */
    @Test fun asked() { for ((lang, at) in everywhere) {
        shot("shared-front", lang, at, { MusicScreen(it) }, { s, _ -> shared(s) }) { _, _ -> onNodeWithText("Dinner at ours").assertExists(); onNodeWithText(tr("No thanks")).assertExists() }
        if (at == At.Phone) shot("shared-lists", lang, at, { n -> YourMusicScreen(remember { Screen.YourMusic(YoursTab.Playlists) }, n) }, { s, _ -> shared(s) }) { _, _ -> onNodeWithText(tr("{1} new", 2), substring = true).assertExists() } } }

    /** Before a room, and in one: as its host, and as a guest who hasn't the song. */
    @Test fun panel() { for ((lang, at) in everywhere) {
        shot("together-start", lang, at, {}, { s, n -> friends(s); n.together = true }) { _, _ -> onNodeWithText(tr("Start listening together")).assertExists(); if (at == At.Tv) assertTrue(onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty()) }
        shot("together-host", lang, at, {}, { s, n -> friends(s); s.music.together.pretend(room(true)); n.together = true }) { _, _ -> onNodeWithText("K7M 2QX").assertExists() }
        shot("together-guest", lang, at, {}, { s, n -> friends(s); s.music.together.pretend(room(false, lacks = true)); n.together = true }) { _, _ -> onNodeWithText(tr("Install {1}", "Tunes")).assertExists(); onNodeWithText(tr("Everyone can skip and arrange")).assertDoesNotExist() } } }
    /** The player in a room: who listens over it, no shuffle nor repeat, and who added each song of the queue. */
    @Test fun player() { for ((lang, at) in everywhere) {
        shot("together-now", lang, at, { NowPlayingScreen() }, { s, _ -> s.music.tones.toldOf(); s.music.together.pretend(room(true)); s.music.player.open = true }) { _, n ->
            onNodeWithText(tr("{1} listening", 3)).assertExists(); onNodeWithContentDescription(tr("Shuffle")).assertDoesNotExist(); if (at == At.Tv) onNodeWithText(tr("Code {1}", "K7M 2QX")).assertExists(); onNodeWithText(tr("{1} listening", 3)).performClick(); waitForIdle(); assertTrue(n.together); runOnIdle { n.together = false } }
        shot("together-queue", lang, at, { NowPlayingScreen() }, { s, _ -> s.music.tones.toldOf(); s.music.together.pretend(room(false)); s.music.openNow(NowPart.Queue) }) { _, _ ->
            onAllNodes(hasContentDescription(tr("Added by {1}", "Theo"))).onFirst().assertExists(); onNodeWithText(tr("Clear queue")).assertDoesNotExist() } } }
    /** A song pressed in a room: asked what it is to do; a guest isn't offered to play it for everyone. */
    @Test fun pressed() { for (host in listOf(true, false)) shot("together-pressed-$host", "en", At.Phone, {}, { s, _ -> s.music.together.pretend(room(host)) }) { s, n ->
        runOnIdle { s.music.player.play((0..4).map(::song), 2) }; val all = n.sheet!!.actions.map { it.first }; assertEquals(host, tr("Play it now for everyone") in all); assertEquals(tr("Add to queue"), all.first()) } }
}
