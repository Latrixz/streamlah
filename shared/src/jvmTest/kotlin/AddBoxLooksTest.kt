package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * The one Add box drawn: empty, a list's card with its extensions to pick, an add-on's, a website's, and where installed ones show;
 * on a phone (in Tamil, long, and Chinese), a computer and a television. Pictures: LOOKS=<folder> ./gradlew :shared:jvmTest --tests '*AddBoxLooksTest*'
 */
@OptIn(ExperimentalTestApi::class)
class AddBoxLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val pages = mapOf(
        "https://cs.example/repo.json" to """{"name":"CS Example","pluginLists":["https://cs.example/plugins.json"]}""",
        "https://cs.example/plugins.json" to """[{"internalName":"Kisskh","name":"Kisskh","url":"https://cs.example/k.cs3","version":3,"status":1,"language":"en","tvTypes":["AsianDrama","Movie"]},
            {"internalName":"AnimeKai","name":"AnimeKai","url":"https://cs.example/a.cs3","version":1,"status":1,"language":"en","tvTypes":["Anime"]},
            {"internalName":"Dramacool","name":"Dramacool","url":"https://cs.example/d.cs3","version":1,"status":1,"language":"en","tvTypes":["AsianDrama"]},
            {"internalName":"Idlix","name":"Idlix","url":"https://cs.example/i.cs3","version":1,"status":1,"language":"id","tvTypes":["Movie","TvSeries"]}]""",
        "https://tor.example/manifest.json" to """{"id":"tor","name":"Torrentio","version":"0.0.15","description":"Streams from torrents","resources":["stream"],"types":["movie"],"catalogs":[]}""",
        "https://dir.example/lists.json" to """{"lists":[{"kind":"cloudstream","url":"https://cs.example/repo.json"},{"kind":"stremio","url":"https://tor.example/manifest.json"}]}""",
        "https://site.example" to "<!doctype html><html><head><title>Site</title></head><body><a href='/film/1'>A film</a></body></html>",
    )
    private fun store(tv: Boolean, touch: Boolean, manga: Boolean = false): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override val isTv = tv; override val hasTouch = touch; override val hasWindow = !tv && !touch
            override val keyed get() = tv
            override val reads get() = manga
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = pages[url] ?: throw Exception("HTTP 404")
            override suspend fun follow(url: String): Pair<String, String> = url to (pages[url] ?: throw Exception("HTTP 404"))
        }
        return Store(p, scope).also { runBlocking { it.start().join() } }
    }
    private fun areaOf(where: String): Pair<Dp, Dp> = when (where) { "phone" -> 390.dp to 844.dp; "tv" -> 960.dp to 540.dp; else -> 1280.dp to 800.dp }

    private fun shot(name: String, where: String, lang: String, adding: (Store) -> Adding, checks: ComposeUiTest.(Store, Nav) -> Unit) = runComposeUiTest {
        try {
            val s = store(tv = where == "tv", touch = where == "phone", manga = name == "unopened")
            // Once the store has started, which says the language it has kept.
            runBlocking { Lang.use(lang) }
            val nav = Nav()
            nav.adding = adding(s)
            val (w, h) = areaOf(where)
            setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides (where != "phone")) {
                Box(Modifier.size(w, h).background(Ink.base)) { nav.adding?.let { a -> key(a) { AddPanel(a, nav, Modifier) } } }
            } }
            waitForIdle()
            checks(s, nav)
            mainClock.advanceTimeBy(600); waitForIdle()
            System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "addbox-$name-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        } finally { runBlocking { Lang.use("en") } }
    }
    private fun ComposeUiTest.waitFor(text: String) = waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun empty() {
        for ((where, lang) in listOf("phone" to "en", "tv" to "en", "phone" to "ta")) shot("empty", where, lang, { Adding() }) { _, _ ->
            onNodeWithText(tr("Paste a link, or search")).assertExists()
            // A television has no clipboard to paste from.
            assertEquals(where == "phone", onAllNodesWithText(tr("Paste")).fetchSemanticsNodes().isNotEmpty())
            onNodeWithText(tr("Popular in Discover")).assertExists()
            onNodeWithText(tr("Add anything")).assertExists(); onNodeWithText(tr("Works with")).assertExists()
            // Nothing lit while nothing is typed; the round Add says what it is.
            assertTrue(onAllNodes(hasStateDescription("guessed") or hasStateDescription("found")).fetchSemanticsNodes().isEmpty())
            onNodeWithContentDescription(tr("Add")).assertExists()
        }
    }

    /** A link typed lights what it seems to be (CloudStream's list by its address), the rest dimmed; words light nothing. */
    @Test fun lightsAsTyped() {
        for ((where, lang) in listOf("phone" to "en", "tv" to "ta")) shot("typed", where, lang, { Adding() }) { _, _ ->
            onNode(hasSetTextAction()).performTextInput("https://example.org/cloudstream/repo.json"); waitForIdle()
            onNode(hasStateDescription("guessed") and hasAnyDescendant(hasText("CloudStream")), useUnmergedTree = true).assertExists()
            assertEquals(1, onAllNodes(hasStateDescription("guessed"), useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }

    /** On a phone a touch outside the field, or a scroll, puts the keyboard away: it hid what was found. The field, its buttons and one that writes in it leave it. */
    @Test fun keyboardGoesAway() = runComposeUiTest {
        val s = store(tv = false, touch = true); val nav = Nav(); nav.adding = Adding()
        var hidden = 0
        val keys = object : androidx.compose.ui.platform.SoftwareKeyboardController { override fun show() {}; override fun hide() { hidden++ } }
        val one = androidx.compose.foundation.text.input.TextFieldState(); val other = androidx.compose.foundation.text.input.TextFieldState(); var done = 0
        // As on a touchscreen, where a button pressed takes no focus (this test's window counts as a keyboard's, where it would).
        @Composable fun touched(name: String, does: () -> Unit) = Txt(name, LocalType.current.label, Modifier.pointerInput(Unit) { detectTapGestures { does() } }.padding(12.dp))
        setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides false, androidx.compose.ui.platform.LocalSoftwareKeyboardController provides keys) {
            Box(Modifier.size(390.dp, 844.dp).keyboardAway()) {
                nav.adding?.let { a -> key(a) { AddPanel(a, nav, Modifier) } }
                if (nav.adding == null) Column {
                    Field(one, "One", Modifier.testTag("one")) {}; Row(Modifier.besideTyping()) { Field(other, "Two", Modifier.weight(1f).testTag("two")) {}; touched("Beside") {} }
                    touched("Writes") { other.edit { append("x") } }; touched("Does") { done++ }
                }
            }
        } }
        waitForIdle()
        fun settle() { mainClock.advanceTimeBy(300); waitForIdle() }
        val box = onNode(hasSetTextAction())
        box.performTouchInput { click() }; settle(); box.assertIsFocused()
        // Touched again: still typed in.
        box.performTextInput("anime"); settle()
        box.performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .3f, height / 2f)) }; settle(); box.assertIsFocused(); assertEquals(0, hidden)
        // The drawer's own ground, which keeps the focus in it.
        onNodeWithText(tr("Add anything")).performTouchInput { click() }; settle()
        box.assertIsNotFocused(); assertEquals(1, hidden); assertNotNull(nav.adding)
        // Scrolled: the keyboard goes, the field keeps the focus.
        box.performTouchInput { click() }; settle(); box.assertIsFocused()
        onNodeWithText(tr("Add anything")).performTouchInput { swipeUp(centerY, centerY - 200f, 200) }; settle()
        assertEquals(2, hidden); box.assertIsFocused()
        // To another field: that one has it. A button that writes in it, or is beside it (a chat's Send), leaves it there.
        runOnIdle { nav.adding = null }; settle()
        onNodeWithTag("one").performTouchInput { click() }; settle(); onNodeWithTag("one").assertIsFocused()
        val before = hidden
        onNodeWithTag("two").performTouchInput { click() }; settle(); onNodeWithTag("two").assertIsFocused()
        onNodeWithText("Writes").performTouchInput { click() }; settle()
        assertEquals("x", other.text.toString()); onNodeWithTag("two").assertIsFocused()
        onNodeWithText("Beside").performTouchInput { click() }; settle(); onNodeWithTag("two").assertIsFocused()
        assertEquals(before, hidden)
        onNodeWithText("Does").performTouchInput { click() }; settle(); onNodeWithTag("two").assertIsNotFocused()
        assertEquals(before + 1, hidden); assertEquals(1, done)
    }

    @Test fun listCardPicks() {
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "wide" to "zh", "tv" to "en")) shot("list", where, lang, { Adding(link = "https://cs.example/repo.json") }) { s, _ ->
            waitFor(tr("Add the list"))
            onNodeWithText("CS Example").assertExists()
            onNodeWithText(tr("List for {1}", "CloudStream")).assertExists()
            onNodeWithText("✓ " + tr("Works on this device")).assertExists()
            // English first (the app's language), Indonesian a chip away.
            onNodeWithText("Kisskh").performClick(); waitForIdle()
            onNodeWithText("AnimeKai").performClick(); waitForIdle()
            onNodeWithText(tr("Add list and install {1}", 2)).assertExists()
            onNodeWithText(tr("Only add the list")).assertExists()
            // Picking keeps nothing.
            assertTrue(s.saved.repos.isEmpty())
        }
    }

    @Test fun otherCards() {
        shot("addon", "phone", "en", { Adding(link = "https://tor.example/manifest.json") }) { _, _ ->
            waitFor(tr("Install add-on")); onNodeWithText(tr("Stremio add-on")).assertExists(); onNodeWithText("Torrentio").assertExists()
        }
        shot("site", "phone", "ta", { Adding(link = "site.example") }) { _, _ ->
            waitFor(tr("Look at this site")); onNodeWithText(tr("Website")).assertExists()
        }
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "tv" to "zh", "wide" to "en")) shot("unopened", where, lang, { Adding(link = "https://kotatsu-83g.pages.dev/kotatsu/kaisoku-parsers.json") }) { _, nav ->
            waitFor(tr("Not supported yet"))
            if (where == "wide") { onNodeWithText(tr("Show Gekkoushi")).performClick(); waitForIdle(); assertEquals(KotatsuParts.GEKKOUSHI, nav.adding?.link) }
        }
        // A device that can't run manga's extensions isn't offered the other.
        shot("unopenedlite", "tv", "en", { Adding(link = "https://kotatsu-83g.pages.dev/kotatsu/kaisoku-parsers.json") }) { _, _ -> waitFor(tr("Not supported yet")); onNodeWithText(tr("Show Gekkoushi")).assertDoesNotExist(); waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText(tr("Try another link")) and isFocused()).fetchSemanticsNodes().isNotEmpty() } }
        shot("nothing", "wide", "en", { Adding(link = "https://gone.example/x") }) { _, _ -> waitFor(tr("Nothing to add")) }
    }

    /** A directory pasted: said to be one for Discover, used for it when pressed (Discover opened), nothing installed. */
    @Test fun aDirectoryCard() {
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "tv" to "zh")) shot("directory", where, lang, { Adding(link = "https://dir.example/lists.json") }) { s, nav ->
            waitFor(tr("Use for Discover"))
            onNodeWithText(tr("Directory")).assertExists()
            onNodeWithText(counted(2, "list")).assertExists()
            onNodeWithText(tr("Use for Discover")).performClick(); waitForIdle()
            assertEquals("https://dir.example/lists.json", s.prefs.directory)
            assertTrue(s.saved.repos.isEmpty())
            assertNull(nav.adding)
        }
    }

    /** Words are searched a moment after the typing stops, not at every letter (scoring Discover at each one made the field lag). */
    @Test fun searchWaitsForTyping() {
        shot("words", "phone", "en", { s ->
            val k = PluginInfo("Kisskh", "Kisskh", "u", tvTypes = listOf("AsianDrama"))
            runBlocking { s.changeForTests { it.copy(repos = listOf(Repo("r", "CS Example", plugins = listOf(k))), installed = listOf(Installed(k, "/k", listOf(Source("Kisskh", "Kisskh", hasMainPage = true, types = listOf("AsianDrama"))), "r"))) } }
            Adding()
        }) { _, _ ->
            onNode(hasSetTextAction()).performTextInput("Kiss"); waitForIdle()
            fun shown() = onAllNodesWithText("Kisskh").fetchSemanticsNodes().isNotEmpty()
            assertTrue(shown())
            mainClock.autoAdvance = false
            onNode(hasSetTextAction()).performTextInput("zz"); mainClock.advanceTimeByFrame()
            // Still the last search's while typing goes on.
            assertTrue(shown())
            mainClock.advanceTimeBy(400)
            assertTrue(!shown())
            mainClock.autoAdvance = true
        }
    }

    @Test fun whereItShows() {
        for ((where, lang) in listOf("phone" to "en", "tv" to "ta")) shot("where", where, lang, { s ->
            val k = PluginInfo("Kisskh", "Kisskh", "u", tvTypes = listOf("AsianDrama", "Movie", "Anime"))
            runBlocking { s.changeForTests { it.copy(repos = listOf(Repo("r", "CS Example", plugins = listOf(k))), installed = listOf(Installed(k, "/k", listOf(Source("Kisskh", "Kisskh", hasMainPage = true, types = listOf("AsianDrama", "Movie", "Anime"))), "r"))) } }
            Adding(placing = listOf("Kisskh"))
        }) { s, _ ->
            onNodeWithText(tr("Here's where they show. Touch one to change it.")).assertExists()
            val src = s.homeSources.single { it.name == "Kisskh" }
            assertEquals(setOf(Media.Films, Media.Anime), s.prefs.mediaOf(src))
            // Taken out of Anime, and put in Shorts.
            onNodeWithText(Media.Anime.label).performClick(); waitForIdle()
            assertEquals(setOf(Media.Films), s.prefs.mediaOf(s.homeSources.single { it.name == "Kisskh" }))
            onNodeWithText(Media.Shorts.label).performClick(); waitForIdle()
            assertEquals(setOf(Media.Films, Media.Shorts), s.prefs.mediaOf(s.homeSources.single { it.name == "Kisskh" }))
        }
    }

    /** Go to a category opens it with what was just installed, not the source that was open there before. */
    @Test fun goToOpensTheNewOne() {
        shot("where-go", "phone", "en", { s ->
            val k = PluginInfo("Kisskh", "Kisskh", "u", tvTypes = listOf("AsianDrama"))
            val o = PluginInfo("Older", "Older", "o", tvTypes = listOf("Movie"))
            runBlocking { s.changeForTests { it.copy(repos = listOf(Repo("r", "CS Example", plugins = listOf(k, o))), installed = listOf(
                Installed(o, "/o", listOf(Source("Older", "Older", hasMainPage = true, types = listOf("Movie"))), "r"),
                Installed(k, "/k", listOf(Source("Kisskh", "Kisskh", hasMainPage = true, types = listOf("AsianDrama"))), "r"))) } }
            s.choose(s.homeSources.single { it.name == "Older" })
            Adding(placing = listOf("Kisskh"))
        }) { s, _ ->
            assertEquals("Older", s.current?.name)
            onNodeWithText(tr("Go to {1}", Media.Films.label)).performClick(); waitForIdle()
            assertEquals(Media.Films, s.prefs.mediaNow)
            assertEquals("Kisskh", s.current?.name)
        }
    }
}
