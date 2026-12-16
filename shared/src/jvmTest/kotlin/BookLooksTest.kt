package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** An audiobook's player as a phone, a window and a TV show it; in English, Tamil, Chinese and Arabic. Pictures: LOOKS=<folder>. */
@OptIn(ExperimentalTestApi::class)
class BookLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private object Out : AudioOut {
        override var events: AudioEvents? = null
        override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) {}
        override fun follow(s: MusicStream?, about: NowPlaying?) {}
        @Volatile var sought = -1L
        override fun play() {}; override fun pause() {}; override fun seek(ms: Long) { sought = ms }; override fun stop() {}
        override val positionMs = 1_263_000L; override val durationMs = 3_541_000L; override val playing = true; override val buffering = false
        override fun show(n: NowPlaying?) {}
    }
    private class P(real: Platform, val tv: Boolean) : Platform by real {
        override fun audio(): AudioOut = Out
        override val isTv get() = tv
        override val keys get() = tv
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
    }
    private val book = Title("Anthony Horowitz – Becoming Sherlock – The Red Circle Audiobook", "/b", "GoldenAudiobooks/GoldenAudiobooks", null)
    private val parts = (1..19).map { Episode("Part $it", 1, it, "https://ipaudio.club/$it.mp3", null, null, null) }

    private fun shot(name: String, lang: String, wide: Boolean, tv: Boolean = false, more: ComposeUiTest.(Store) -> Unit = {}) = runComposeUiTest {
        val store = Store(P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), tv), scope)
        runBlocking { store.start().join(); Lang.use(lang) }
        runOnIdle {
            store.books.linksOf = { _, d -> listOf(Stream("Golden", d, 0, "VIDEO", emptyMap(), false)) }
            store.setPrefs { it.copy(listenSpeed = 1.25f) }
            store.books.play(book, parts, 2, 0, null, partial = false)
        }
        val (w, h) = if (tv) 960.dp to 540.dp else if (wide) 1280.dp to 800.dp else 390.dp to 844.dp
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide, androidx.compose.ui.platform.LocalLayoutDirection provides if (Lang.rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) {
            // As the window does (Main.kt): an arrow nothing took moves the focus.
            val moves = androidx.compose.ui.platform.LocalFocusManager.current
            Box(Modifier.size(w, h).background(Ink.base).onKeyEvent { e ->
                if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) false
                else when (e.key) { Key.DirectionUp -> androidx.compose.ui.focus.FocusDirection.Up; Key.DirectionDown -> androidx.compose.ui.focus.FocusDirection.Down; Key.DirectionLeft -> androidx.compose.ui.focus.FocusDirection.Left; Key.DirectionRight -> androidx.compose.ui.focus.FocusDirection.Right; else -> null }
                    ?.let { moves.moveFocus(it); true } ?: false
            }) { if (store.music.player.open) NowPlayingScreen() else MiniPlayer(Modifier.align(Alignment.BottomCenter).padding(10.dp)) }
        } }
        repeat(15) { Thread.sleep(100); waitForIdle() }
        more(store)
        repeat(8) { Thread.sleep(100); waitForIdle() }
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        runBlocking { Lang.use("en") }
    }

    @Test fun phone() = shot("book-phone", "en", false) { s ->
        onNodeWithText("Listening to").assertExists(); onNodeWithText("Part 3").assertExists(); onNodeWithText("1.25x").assertExists(); onNodeWithText("Sleep").assertExists()
        assertTrue(onAllNodesWithText("Anthony Horowitz – Becoming Sherlock – The Red Circle").fetchSemanticsNodes().isNotEmpty())
    }
    @Test fun phoneTamil() = shot("book-phone-ta", "ta", false)
    @Test fun phoneChinese() = shot("book-phone-zh", "zh", false)
    @Test fun phoneArabic() = shot("book-phone-ar", "ar", false)
    /** Its chapters in place of the cover, the one playing lit. */
    @Test fun chapters() = shot("book-chapters", "en", false) { onNodeWithContentDescription("Chapters").performClick(); repeat(5) { Thread.sleep(100); waitForIdle() }; onNodeWithText("Part 2").assertExists(); onNodeWithText("Part 9").assertExists() }
    @Test fun chaptersTamil() = shot("book-chapters-ta", "ta", false) { onNodeWithContentDescription(tr("Chapters")).performClick() }
    @Test fun window() = shot("book-window", "en", true) { onNodeWithText("Part 2").assertExists() }
    /** The sleep timer set at the end of the part: its button says so, in the accent. */
    @Test fun sleeping() = shot("book-sleep", "en", false) { s -> runOnIdle { s.books.sleep(0) }; repeat(3) { Thread.sleep(100); waitForIdle() }; onNodeWithText("End of the chapter").assertExists() }
    /** On a TV: Play has the focus as it opens, and a remote's Left and Right go along the buttons. */
    @Test fun tv() = shot("book-tv", "en", true, tv = true) { s ->
        waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused(), true).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(200); waitForIdle()
        onNode(isFocused()).performKeyInput { pressKey(Key.DirectionLeft) }; repeat(3) { Thread.sleep(80); waitForIdle() }
        onNode(isFocused()).performKeyInput { pressKey(Key.Enter) }; repeat(3) { Thread.sleep(80); waitForIdle() }
        // Back half a minute, by OK on the button left of Play.
        assertEquals(1_233_000L, Out.sought)
    }
    /** The small player while it plays elsewhere: the book, no heart. */
    @Test fun mini() = shot("book-mini", "en", false) { s -> runOnIdle { s.music.player.open = false }; repeat(4) { Thread.sleep(100); waitForIdle() }; onNodeWithText("Part 3").assertExists() }

    /** Every word on it is in the languages. */
    @Test fun unsaid() {
        Lang.words = spoken.associateWith { "«$it»" }
        try {
            val all = java.util.TreeSet<String>()
            for (step in 0..2) shot("book-unsaid", "en", step == 1) {
                if (step == 2) onNodeWithContentDescription("«Chapters»").performClick()
                repeat(4) { Thread.sleep(100); waitForIdle() }
                onAllNodes(hasText("", substring = true), true).fetchSemanticsNodes().forEach { n -> for (x in n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty()) if (!x.text.contains("«") && x.text.any { c -> c.isLetter() }) all.add(x.text) }
            }
            // The book's name, as its source wrote it, and its parts'.
            assertEquals(emptySet(), all - setOf("Anthony Horowitz – Becoming Sherlock – The Red Circle") - parts.map { it.name!! }.toSet() - setOf("1.25x"), "Not in the languages: put these in tr()")
        } finally { Lang.words = emptyMap() }
    }
}
