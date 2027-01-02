package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import java.io.File
import kotlin.time.Duration.Companion.minutes
import kotlin.test.*

/** For the walks through every page: a computer busy with other builds needs more than the minute a test has by itself. */
private val LONG = 8.minutes

/**
 * Settings with a remote and a keyboard alone: down the list at the side, into each page (right), down every line of it to its
 * end, and back (Back) to the list on the same line; the focus never lost, never stuck, never somewhere else. Pictures: LOOKS=<folder>.
 */
@OptIn(ExperimentalTestApi::class)
class SettingsKeysTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    /** A television, a computer's window or a phone, as Settings sees it. */
    private class P(val real: DesktopPlatform, override val isTv: Boolean, override val hasWindow: Boolean, override val hasTouch: Boolean) : Platform by real {
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        // A television's remote, as on one: the focus always shows.
        override val keyed get() = isTv
        // Nothing goes out: the Network page asks the resolvers how fast they are.
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = Answer(503, ByteArray(0))
        override suspend fun sendBytes(url: String, headers: Map<String, String>, body: ByteArray) = Answer(503, ByteArray(0))
        // Reads a manga's words, as a phone and a Mac do: its translation is in Manga reader.
        override val readsPictures get() = true
        // An Android TV's own home screen takes rows from apps (TvRows.kt).
        override val hasHomeRows get() = isTv
        @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) = real.BackHandler(enabled, onBack)
        /** This device's date, where not the real one ("2026-12-20"). */
        var day: String? = null
        override fun today() = day ?: real.today()
        /** A second built-in player, as Android has (mpv): not downloaded. */
        var second: SecondPlayer? = null
        override val secondPlayer get() = second
        /** An engine that runs a model here, and this much memory: Translate on this device is offered. */
        var engine: DeviceAi? = null
        override val deviceAi get() = engine
        var memory = 0L
        override val memoryBytes get() = memory
        override fun freeBytes(path: String) = 50_000_000_000L
        /** Running uncompiled, as a TV whose app was installed by hand; how many times it was installed again to be compiled. */
        var slow = false; var compiled = 0
        override suspend fun uncompiled() = slow
        override fun compileHere() { compiled++ }
        /** What the Logs page has to show, where not the real log. */
        var logged: List<String>? = null
        override suspend fun logs() = logged ?: real.logs()
        /** Android's own question before an update, as on a TV; how many were begun (none comes down here). */
        var asks = false; var updates = 0
        override val updateAsks get() = asks
        override suspend fun update(r: Release, told: (Long, Long) -> Unit, ready: () -> Unit): String? { updates++; kotlinx.coroutines.awaitCancellation() }
    }
    private object Engine : DeviceAi { override suspend fun chat(path: String, ask: String) = error("not asked") }
    private object Mpv : SecondPlayer {
        override val firstName = "ExoPlayer"; override val name = "mpv"; override val here = false; override val downloading: Float? = null; override val megabytes = 12
        override fun download(done: (String?) -> Unit) {}; override fun remove() {}; override fun plays(p: Player) = false; override fun swap(p: Player) = false
    }

    /** mpv downloaded: removed by Remove mpv. */
    private class Downloaded : SecondPlayer {
        override val firstName = "ExoPlayer"; override val name = "mpv"; override var here by mutableStateOf(true); override val downloading: Float? = null; override val megabytes = 12
        override fun download(done: (String?) -> Unit) { here = true; done(null) }; override fun remove() { here = false }; override fun plays(p: Player) = false; override fun swap(p: Player) = false
    }

    private class Setup(val store: Store, val nav: Nav, val real: DesktopPlatform)

    /** [full]: a TV with Graphics at Full, the list and its page side by side; at what suits it (Calm), one page at a time. */
    private fun ComposeUiTest.open(tv: Boolean, window: Boolean, w: Dp, h: Dp, lang: String = "en", full: Boolean = true, /** A TV that hasn't been asked which look it is to have (LookChoice.kt). */ unasked: Boolean = false, /** Nor its languages (LanguageChoice.kt). */ unspoken: Boolean = false, /** With a second built-in player (Android's mpv). */ two: Boolean = false, /** That second player, where it isn't [Mpv]. */ second: SecondPlayer? = null, /** A model can run here (Translate on this device), with this much memory. */ models: Long = 0L, content: @Composable (Nav) -> Unit): Setup {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val store = Store(P(real, tv, window, !tv && !window).also { if (two) it.second = second ?: Mpv; if (models > 0) { it.engine = Engine; it.memory = models } }, scope); val nav = Nav()
        runBlocking { store.start().join(); Lang.use(lang) }
        if (full) store.setPrefs { it.copy(graphics = Graphics.Full) }
        if (!unasked) store.setPrefs { it.copy(lookAsked = true) }
        if (!unspoken) store.languagesChosen()
        setContent { CompositionLocalProvider(LocalStore provides store, LocalNav provides nav, LocalType provides rememberType(window), LocalWide provides (tv || w >= 720.dp), androidx.compose.ui.platform.LocalLayoutDirection provides if (Lang.rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) {
            // As the window does (Main.kt): an arrow nothing took moves the focus; Escape is Back.
            val moves = androidx.compose.ui.platform.LocalFocusManager.current
            Box(Modifier.size(w, h).background(Ink.base).onKeyEvent { e ->
                if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) false
                else if (e.key == Key.Escape) { real.back(); true }
                else when (e.key) { Key.DirectionUp -> androidx.compose.ui.focus.FocusDirection.Up; Key.DirectionDown -> androidx.compose.ui.focus.FocusDirection.Down; Key.DirectionLeft -> androidx.compose.ui.focus.FocusDirection.Left; Key.DirectionRight -> androidx.compose.ui.focus.FocusDirection.Right; else -> null }
                    ?.let { moves.moveFocus(it); true } ?: false
            }) { content(nav) }
        } }
        repeat(6) { Thread.sleep(60); waitForIdle() }
        return Setup(store, nav, real)
    }

    private fun ComposeUiTest.shot(name: String) {
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
    }

    private fun ComposeUiTest.focused() = onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()
    private fun ComposeUiTest.press(k: Key) { onNode(isFocused()).performKeyInput { pressKey(k) }; repeat(3) { mainClock.advanceTimeBy(120); waitForIdle() } }
    private fun ComposeUiTest.settle() = repeat(8) { Thread.sleep(40); mainClock.advanceTimeBy(100); waitForIdle() }

    /** The pages the list at the side shows beside it. */
    private val pages = setOf(Part.Sync, Part.Servers, Part.Player, Part.Manga, Part.Novels, Part.Live, Part.Downloads, Part.Services, Part.Trackers, Part.Watching, Part.Appearance, Part.Network, Part.Backup, Part.Advanced, Part.Licences, Part.Share)

    @Test fun televisionWalksEverything() = runComposeUiTest(testTimeout = LONG) { walk(tv = true) }
    @Test fun keyboardWalksEverything() = runComposeUiTest(testTimeout = LONG) { walk(tv = false) }

    private fun ComposeUiTest.walk(tv: Boolean) {
        val s = if (tv) open(tv = true, window = false, 960.dp, 540.dp) { SettingsScreen(it) } else open(tv = false, window = true, 1280.dp, 800.dp) { SettingsScreen(it) }
        val edge = with(density) { (330.dp).toPx() }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        val walked = LinkedHashSet<Part>()
        var steps = 0
        while (steps++ < 80) {
            val at = focused() ?: fail("The focus was lost in the list")
            assertTrue(at.boundsInRoot.left < edge, "The focus left the list")
            val part = s.nav.pane
            if (System.getenv("KEYS_SAY") != null) println("KEYS list at=" + at.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString() + " pane=$part setting=${s.nav.setting}")
            if (part != null && part !in walked && part in pages && s.nav.setting == part.label) {
                walked += part
                // In: right, the page's first line.
                press(Key.DirectionRight); settle()
                val first = focused() ?: fail("Nothing took the focus in ${part.word}")
                assertTrue(first.boundsInRoot.left >= edge, "Right didn't go into ${part.word}")
                // Down to its end: always somewhere in the page, until it moves no more.
                var was = first.id; var lines = 1
                repeat(120) {
                    press(Key.DirectionDown)
                    val now = focused() ?: fail("The focus was lost in ${part.word}, after $lines lines")
                    assertTrue(now.boundsInRoot.left >= edge, "Down left ${part.word} for the list")
                    if (now.id == was) return@repeat
                    was = now.id; lines++
                }
                // Back: to the list, on its line, the page still beside it.
                s.real.back(); settle()
                val back = focused() ?: fail("Back from ${part.word} lost the focus")
                assertTrue(back.boundsInRoot.left < edge, "Back from ${part.word} didn't come to the list")
                assertEquals(part, s.nav.pane, "Back from ${part.word} showed another page")
                onNode(isFocused()).assert(hasText(part.label, substring = true))
            }
            val before = at.id
            press(Key.DirectionDown)
            if (focused()?.id == before) break
        }
        assertEquals(pages - Part.Space, walked.toSet(), "Pages the list didn't come to with the keys")
    }

    /**
     * A TV asked once which look it is to have, before anything else (LookChoice.kt), with a remote: the focus on Smooth, Right to
     * Full look, OK chooses it and Home comes; Back on Smooth keeps what suits a TV (light). Never asked again, nor where one was chosen.
     */
    @Test fun lookChoiceWithARemote() = runComposeUiTest {
        val s = open(tv = true, window = false, 960.dp, 540.dp, full = false, unasked = true) { App(LocalStore.current) }
        waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("How should Streamlah look on this TV?")).fetchSemanticsNodes().isNotEmpty() }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        onNode(isFocused()).assert(hasText(tr("Smooth"), substring = true))
        shot("look-choice-keys")
        press(Key.DirectionRight); settle()
        onNode(isFocused()).assert(hasText(tr("Full look"), substring = true))
        press(Key.DirectionLeft); settle()
        onNode(isFocused()).assert(hasText(tr("Smooth"), substring = true))
        press(Key.DirectionRight); settle()
        press(Key.Enter); settle()
        assertEquals(Graphics.Full, s.store.prefs.graphics); assertTrue(s.store.prefs.lookAsked)
        assertFalse(s.store.light, "Full look chosen, still light")
        waitUntil(timeoutMillis = 5000) { s.store.entered }
        assertTrue(onAllNodesWithText(tr("How should Streamlah look on this TV?")).fetchSemanticsNodes().isEmpty(), "Asked again")
    }
    /**
     * A TV just installed: its languages first, OK on what is filled in; a language chosen from its list is seen at once, subtitles going
     * with it, and the line has the focus back; then, by another press, the look; then Home. Neither is asked again.
     */
    @Test fun languagesWithARemote() = runComposeUiTest {
        try {
            val s = open(tv = true, window = false, 960.dp, 540.dp, full = false, unasked = true, unspoken = true) { App(LocalStore.current) }
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("Choose your language")).fetchSemanticsNodes().isNotEmpty() }
            waitUntil(timeoutMillis = 5000) { focused() != null }
            onNode(isFocused()).assert(hasText("Continue to the app", substring = true)); assertFalse(s.store.entered)
            shot("languages-keys")
            press(Key.DirectionUp); settle(); onNode(isFocused()).assert(hasText("Subtitles", substring = true))
            press(Key.DirectionUp); settle(); onNode(isFocused()).assert(hasText("App language", substring = true))
            press(Key.Enter); settle(); assertNotNull(s.nav.sheet ?: shownNav?.sheet)
            shot("languages-keys-list")
            press(Key.DirectionDown); settle(); press(Key.Enter)
            waitUntil(timeoutMillis = 5000) { Lang.code == "zh" }; settle(); settle()
            assertEquals(Languages("zh", "Chinese"), s.store.prefs.languages)
            waitUntil(timeoutMillis = 5000) { focused() != null }
            onNode(isFocused()).assert(hasText(tr("App language"), substring = true))
            shot("languages-keys-zh")
            press(Key.DirectionDown); settle(); press(Key.DirectionDown); settle(); onNode(isFocused()).assert(hasText(tr("Continue to the app"), substring = true))
            press(Key.Enter); settle()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText(tr("How should Streamlah look on this TV?")).fetchSemanticsNodes().isNotEmpty() }
            assertFalse(s.store.prefs.lookAsked, "One OK answered both"); assertFalse(s.store.asksLanguages)
            waitUntil(timeoutMillis = 5000) { focused() != null }; press(Key.Enter); settle()
            waitUntil(timeoutMillis = 5000) { s.store.entered && !s.store.asksLook }
        } finally { runBlocking { Lang.use("en") } }
    }
    /** Back goes on with what is filled in; a phone and a computer have no look to choose after it. Nor is a locked profile's language page seen before its PIN. */
    @Test fun languagesBack() { for (tv in listOf(true, false)) runComposeUiTest {
        val s = open(tv = tv, window = !tv, 960.dp, 540.dp, full = false, unspoken = true) { App(LocalStore.current) }
        waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("Choose your language")).fetchSemanticsNodes().isNotEmpty() }
        val was = s.store.prefs.languages
        s.real.back(); settle()
        assertEquals(was, s.store.prefs.languages); assertFalse(s.store.asksLanguages)
        waitUntil(timeoutMillis = 5000) { s.store.entered }
        s.store.saveProfile(s.store.profile, "Me", 5, Room.Ink, Accent.Lime, "1234", true); s.store.setPrefs { it.copy(turning = Turning()) }; assertTrue(s.store.asksLanguages)
        s.store.askAgain(); assertFalse(s.store.asksLanguages); assertFalse(s.store.entered)
    } }
    /** The profile page with a remote: its name first, each line reached by Down, a panel opened by OK with the focus in it, given back as it closes. */
    @Test fun profileWithARemote() = runComposeUiTest {
        val s = open(tv = true, window = false, 960.dp, 540.dp) { EditProfile(null, it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        press(Key.DirectionRight); settle()
        val seen = LinkedHashSet<String>()
        fun said() = onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.config?.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
        repeat(6) { press(Key.DirectionUp); settle() }
        repeat(8) { seen += said(); press(Key.DirectionDown); settle() }
        for (w in listOf("Save", "App language", "Subtitles", "Background", "Lock", "Extensions")) assertTrue(seen.any { w in it }, "$w not reached: $seen")
        for ((line, inside) in listOf("Extensions" to "Shared", "Lock" to "Set a PIN", "Background" to null)) {
            repeat(9) { if (line !in said()) { press(Key.DirectionUp); settle() } }; repeat(9) { if (line !in said()) { press(Key.DirectionDown); settle() } }
            assertTrue(line in said(), "$line: ${said()}")
            press(Key.Enter); settle(); settle(); shot("profile-keys-$line")
            if (inside != null) assertTrue(inside in said(), "$line opened: ${said()}")
            s.real.back(); settle(); settle()
            assertTrue(line in said(), "Back from $line: ${said()}")
        }
    }
    /** One's own photo among the pictures, on a TV: first there, Up from it the cross that takes it away, and the focus stays among the pictures. */
    @Test fun ownPhotoWithARemote() = runComposeUiTest {
        var id by mutableStateOf<String?>(null)
        val s = open(tv = true, window = false, 960.dp, 540.dp) { nav -> id?.let { EditProfile(it, nav) } }
        s.store.saveProfile(null, "Felicia", 30, Room.Pink, Accent.Pink, null, false, false, null, "aphoto")
        assertTrue(s.store.profiles.last().photo != null); id = s.store.profiles.last().id
        waitUntil(timeoutMillis = 5000) { focused() != null }
        fun said() = onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.config?.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
        fun crosses() = onAllNodes(hasContentDescription(tr("Remove photo"))).fetchSemanticsNodes().size
        onAllNodes(hasContentDescription(tr("Profile picture")))[0].performClick(); settle(); settle()
        assertEquals(tr("Profile picture"), said()); assertEquals(1, crosses()); assertEquals(0, onAllNodes(hasContentDescription(tr("Choose a photo"))).fetchSemanticsNodes().size, "A TV has no photo to choose")
        press(Key.DirectionUp); settle(); shot("own-photo-keys"); assertEquals(tr("Remove photo"), said())
        press(Key.DirectionDown); settle(); assertEquals(tr("Profile picture"), said())
        press(Key.DirectionUp); settle(); press(Key.Enter); settle(); settle()
        assertEquals(0, crosses()); assertTrue(focused() != null, "The focus was lost with the photo")
        s.real.back(); settle(); settle(); onNodeWithText(tr("Save")).performClick(); settle()
        assertEquals(null, s.store.profiles.last().photo)
    }
    @Test fun lookChoiceBackKeepsSmooth() = runComposeUiTest {
        val s = open(tv = true, window = false, 960.dp, 540.dp, full = false, unasked = true) { App(LocalStore.current) }
        waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("How should Streamlah look on this TV?")).fetchSemanticsNodes().isNotEmpty() }
        s.real.back(); settle()
        assertEquals(Graphics.Auto, s.store.prefs.graphics); assertTrue(s.store.prefs.lookAsked); assertTrue(s.store.light, "Back didn't keep the light look")
        waitUntil(timeoutMillis = 5000) { s.store.entered }
        assertTrue(onAllNodesWithText(tr("How should Streamlah look on this TV?")).fetchSemanticsNodes().isEmpty(), "Still asking after Back")
    }
    /**
     * A TV's update (a Telegram report, 1.4.1 coming down over Home's top that a remote couldn't reach): a bar of its own above the
     * page, the page beneath it. The remote leaves it Down into the page and comes back to it Up, offered and while it comes down.
     */
    @Test fun updateBarWithARemote() = runComposeUiTest {
        val s = open(tv = true, window = false, 960.dp, 540.dp, full = false) { App(LocalStore.current) }
        waitUntil(timeoutMillis = 8000) { NavHolder.nav != null && s.store.entered }
        val r = Release("9.9.0", "", "https://x", "https://x/a.apk", 65_000_000)
        val name = tr("Streamlah {1}", r.version)
        fun onBar() = focused()?.let { f -> onAllNodes(hasText(name)).fetchSemanticsNodes().any { f.boundsInRoot.top <= it.boundsInRoot.center.y && f.boundsInRoot.bottom >= it.boundsInRoot.center.y } } == true
        fun upToIt(what: String) {
            repeat(4) { press(Key.DirectionDown) }
            assertFalse(onBar(), "Down didn't leave the bar ($what)")
            repeat(12) { if (!onBar()) press(Key.DirectionUp) }
            assertTrue(onBar(), "Up never came to the bar ($what)")
        }
        runOnIdle { s.store.selfUpdate.offered = r }; settle()
        waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused() and hasText(tr("Update"))).fetchSemanticsNodes().isNotEmpty() }
        // Not over the page: what lies at the top of the page starts under the bar.
        val bar = onAllNodes(hasText(name)).fetchSemanticsNodes().first().boundsInRoot
        shot("update-bar-tv")
        upToIt("offered")
        runOnIdle { s.store.selfUpdate.apply { offered = null; coming = r; step = UpdateStep.Down; got = 30_000_000; whole = 65_000_000 } }; settle()
        upToIt("coming down")
        press(Key.Enter); settle()
        assertTrue(s.store.selfUpdate.open, "OK on the bar didn't open the panel")
        assertTrue(bar.bottom > 0f)
    }
    /**
     * A page opened over one of its own kind, as the add box's See all does over Installed: both are drawn while one fades into the
     * other, and what each keeps went by one name ("Key extensions was used multiple times", a Xiaomi's log, 1.5.0: the app closed).
     */
    @Test fun aPageOverItsOwnKind() = runComposeUiTest {
        val s = open(tv = false, window = false, 400.dp, 860.dp) { App(LocalStore.current) }
        waitUntil(timeoutMillis = 8000) { NavHolder.nav != null && s.store.entered }
        assertTrue(s.store.motion == Motion.Full, "Pages don't fade here, so this tries nothing")
        val nav = NavHolder.nav!!
        for (page in listOf<() -> Screen>({ Screen.Extensions(Kind.CloudStream) }, { Screen.Setting(Part.Player) })) {
            runOnIdle { nav.push(page()) }; settle()
            runOnIdle { nav.push(page()) }; settle()
            assertTrue(nav.stack.size == 2, "Not both open: ${nav.stack.size}")
            runOnIdle { nav.pop() }; settle()
            runOnIdle { nav.pop() }; settle()
        }
    }
    /** A TV running uncompiled: Make Streamlah faster in the bar above the page, the remote on it; OK installs it again to be compiled, ✕ puts it off. */
    @Test fun fasterBarWithARemote() = runComposeUiTest {
        val s = open(tv = true, window = false, 960.dp, 540.dp, full = false) { App(LocalStore.current) }
        waitUntil(timeoutMillis = 8000) { NavHolder.nav != null && s.store.entered }
        val p = s.store.platform as P
        kotlinx.coroutines.runBlocking { s.store.lookIfSlow() }; settle()
        assertTrue(onAllNodesWithText(tr("Make Streamlah faster on this TV")).fetchSemanticsNodes().isEmpty(), "Offered where the app is compiled")
        p.slow = true; kotlinx.coroutines.runBlocking { s.store.lookIfSlow() }; settle()
        waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused() and hasText(tr("Make it faster"))).fetchSemanticsNodes().isNotEmpty() }
        shot("faster-bar-tv")
        // Not while an update is offered: that brings its profile.
        runOnIdle { s.store.selfUpdate.offered = Release("9.9.0", "", "https://x", "https://x/a.apk", 65_000_000) }; settle()
        assertTrue(onAllNodesWithText(tr("Make it faster")).fetchSemanticsNodes().isEmpty(), "Offered beside an update")
        runOnIdle { s.store.selfUpdate.offered = null }; settle()
        waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused() and hasText(tr("Make it faster"))).fetchSemanticsNodes().isNotEmpty() }
        // OK says first that it won't open for a while; Not now leaves the bar, the remote back on it.
        press(Key.Enter); settle()
        waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused() and hasText(tr("Start"))).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, p.compiled, "Installed again before it was said what comes")
        shot("faster-ask-tv")
        press(Key.DirectionDown); settle()
        assertTrue(onAllNodes(isFocused() and hasText(tr("Not now"))).fetchSemanticsNodes().isNotEmpty(), "Down didn't go to Not now")
        press(Key.Enter); settle()
        waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused() and hasText(tr("Make it faster"))).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, p.compiled, "Not now installed it again")
        press(Key.Enter); settle()
        waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused() and hasText(tr("Start"))).fetchSemanticsNodes().isNotEmpty() }
        press(Key.Enter); settle()
        assertEquals(1, p.compiled, "Start didn't install it again")
        assertTrue(onAllNodesWithText(tr("Make it faster")).fetchSemanticsNodes().isEmpty(), "Still there once taken")
    }
    /** An update on a TV says first that it won't open for a while: Not now leaves it offered, the remote back on Update; said once a version. */
    @Test fun updateAskWithARemote() = runComposeUiTest {
        val s = open(tv = true, window = false, 960.dp, 540.dp, full = false) { App(LocalStore.current) }
        waitUntil(timeoutMillis = 8000) { NavHolder.nav != null && s.store.entered }
        val p = s.store.platform as P; p.asks = true; val u = s.store.selfUpdate
        fun on(what: String) = waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused() and hasText(tr(what))).fetchSemanticsNodes().isNotEmpty() }
        val r = Release("9.9.0", "", "https://x", "https://x/a.apk", 65_000_000)
        runOnIdle { u.offered = r }; settle(); on("Update")
        press(Key.Enter); settle()
        onNodeWithText("5 minutes", substring = true).assertExists(); on("Update"); shot("update-ask-tv")
        assertEquals(0, p.updates, "Begun before it was said what comes")
        press(Key.DirectionDown); settle(); on("Not now"); press(Key.Enter); settle()
        on("Update"); assertEquals(r, u.offered, "Not now took the offer away"); assertEquals(0, p.updates)
        press(Key.Enter); settle(); on("Update"); press(Key.Enter); settle()
        waitUntil(timeoutMillis = 5000) { p.updates == 1 }
        assertEquals(UpdateStep.Down, u.step); assertNotNull(focused(), "The remote is nowhere once it goes")
        // Failed, Try again goes straight on.
        runOnIdle { u.cancel(); u.install(r, show = false) }; settle()
        waitUntil(timeoutMillis = 5000) { p.updates == 2 }
        for (lang in listOf("ta", "zh", "my")) { runBlocking { Lang.use(lang) }; runOnIdle { s.nav.sheet = null }; settle(); runOnIdle { NavHolder.nav!!.sheet = updateAsk(r) {} }; settle(); shot("update-ask-tv-$lang") }
        runOnIdle { u.cancel() }; runBlocking { Lang.use("en") }
    }
    /** A computer, a phone: an update goes at once. */
    @Test fun updateAskOnlyOnATv() = runComposeUiTest {
        val s = open(tv = false, window = false, 390.dp, 800.dp, full = false) { App(LocalStore.current) }
        waitUntil(timeoutMillis = 8000) { NavHolder.nav != null && s.store.entered }
        val p = s.store.platform as P; p.asks = true
        runOnIdle { s.store.selfUpdate.install(Release("9.9.0", "", "https://x", "https://x/a.apk", 65_000_000), show = false) }; settle()
        waitUntil(timeoutMillis = 5000) { p.updates == 1 }
        runOnIdle { s.store.selfUpdate.cancel() }
    }
    /** What is said before it, whole on a TV in a long language and in Chinese. */
    @Test fun fasterAskLanguages() {
        try { for (lang in listOf("ta", "zh", "my")) runComposeUiTest {
            val s = open(tv = true, window = false, 960.dp, 540.dp, full = false) { App(LocalStore.current) }
            waitUntil(timeoutMillis = 8000) { NavHolder.nav != null && s.store.entered }
            // After the app has taken its own language, English here.
            runBlocking { Lang.use(lang) }; settle()
            (s.store.platform as P).slow = true; kotlinx.coroutines.runBlocking { s.store.lookIfSlow() }; settle()
            waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused() and hasText(tr("Make it faster"))).fetchSemanticsNodes().isNotEmpty() }
            press(Key.Enter); settle()
            waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused() and hasText(tr("Start"))).fetchSemanticsNodes().isNotEmpty() }
            assertTrue(onAllNodesWithText("Start").fetchSemanticsNodes().isEmpty(), "Still in English: $lang")
            shot("faster-ask-tv-$lang")
        } } finally { runBlocking { Lang.use("en") } }
    }
    /** Not asked: a TV whose Graphics was chosen in Settings, a phone, a computer. */
    @Test fun lookChoiceOnlyOnAnUnchosenTv() {
        for ((tv, window, chosen) in listOf(Triple(true, false, true), Triple(false, false, false), Triple(false, true, false))) runComposeUiTest {
            val s = open(tv = tv, window = window, 960.dp, 540.dp, full = chosen, unasked = true) { App(LocalStore.current) }
            waitUntil(timeoutMillis = 8000) { s.store.entered }
            assertFalse(s.store.asksLook)
            assertTrue(onAllNodesWithText(tr("How should Streamlah look on this TV?")).fetchSemanticsNodes().isEmpty(), "Asked: tv=$tv window=$window chosen=$chosen")
        }
    }

    /**
     * A TV at what suits it (Calm): Settings one page at a time. Each page from its line: OK opens it full size, its first line
     * takes the focus, Down goes to its end never losing it, and Back comes to the list on that line.
     */
    @Test fun calmTelevisionOnePageAtATime() = runComposeUiTest(testTimeout = LONG) {
        val s = open(tv = true, window = false, 960.dp, 540.dp, full = false) { App(LocalStore.current) }
        waitUntil(timeoutMillis = 8000) { NavHolder.nav != null && s.store.entered }
        val nav = NavHolder.nav!!
        assertTrue(s.store.light, "A TV isn't light at what suits it")
        runOnIdle { nav.tab = Tab.Settings }; settle()
        assertFalse(nav.paned, "Two panes on a calm TV")
        for (part in listOf(Part.Sync, Part.Player, Part.Appearance, Part.Network, Part.Advanced)) {
            onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText(part.label)); settle()
            onAllNodes(hasText(part.label) and hasClickAction())[0].requestFocus(); settle()
            press(Key.Enter); settle()
            assertEquals(part, (nav.stack.lastOrNull() as? Screen.Setting)?.page, "OK on ${part.word} didn't open it")
            waitUntil(timeoutMillis = 5000) { focused() != null }
            var was = focused()!!.id; var lines = 1
            repeat(120) {
                press(Key.DirectionDown)
                val now = focused() ?: fail("The focus was lost in ${part.word}, after $lines lines")
                if (now.id == was) return@repeat
                was = now.id; lines++
            }
            assertTrue(lines >= 2, "Only $lines lines in ${part.word}")
            shot("settings-calm-tv-${part.word}")
            s.real.back(); settle()
            assertTrue(nav.stack.isEmpty(), "Back from ${part.word} didn't come to the list")
            onNode(isFocused()).assert(hasText(part.label, substring = true))
        }
        // Found by search: its page opens at it, the focus on it, though the page was left at its end above (High contrast is above).
        val name = tr("High contrast")
        runOnIdle { nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
        onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
        waitUntil(timeoutMillis = 5000) { nav.lit == name }; settle()
        assertEquals(Part.Appearance, (nav.stack.lastOrNull() as? Screen.Setting)?.page, "$name didn't open Appearance")
        val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
        assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { 540.dp.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
        assertTrue(focused()?.let { f -> f.boundsInRoot.contains(line.boundsInRoot.center) } == true, "$name hasn't the focus")
        shot("settings-calm-tv-found")
    }

    /**
     * A page opened from a page (Appearance's Navigation bar and Home rows, as a tester found on a TV): Back comes to the line that
     * opened it, in the middle of the page, not to its first line at the top. Calm (one page at a time) and Full (two panes).
     */
    @Test fun backToTheLineThatOpenedCalm() = runComposeUiTest { backToTheLine(full = false) }
    @Test fun backToTheLineThatOpenedFull() = runComposeUiTest { backToTheLine(full = true) }

    private fun ComposeUiTest.backToTheLine(full: Boolean) {
        val s = open(tv = true, window = false, 960.dp, 540.dp, full = full) { App(LocalStore.current) }
        waitUntil(timeoutMillis = 8000) { NavHolder.nav != null && s.store.entered }
        val nav = NavHolder.nav!!
        runOnIdle { nav.tab = Tab.Settings }; settle()
        assertEquals(full, nav.paned, "Two panes or one")
        onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText(Part.Appearance.label)); settle()
        onAllNodes(hasText(Part.Appearance.label) and hasClickAction())[0].requestFocus(); settle()
        press(if (full) Key.DirectionRight else Key.Enter); settle()
        waitUntil(timeoutMillis = 5000) { focused() != null }
        fun shown() = if (full) nav.inner.lastOrNull() ?: nav.pane else (nav.stack.lastOrNull() as? Screen.Setting)?.page
        // Appearance's tabs come first: Right to Home, and OK shows it.
        onNode(isFocused()).assert(hasText(tr("Theme")))
        press(Key.DirectionRight); onNode(isFocused()).assert(hasText(tr("Home"))); press(Key.Enter); settle()
        for (line in listOf(Part.Tabs, Part.HomeRows)) {
            // Down from where it is to its line, with the remote.
            repeat(60) { if (onAllNodes(isFocused() and hasText(line.label, substring = true)).fetchSemanticsNodes().isEmpty()) press(Key.DirectionDown) }
            onNode(isFocused()).assert(hasText(line.label, substring = true))
            press(Key.Enter); settle()
            assertEquals(line, shown(), "${line.word} didn't open")
            s.real.back(); settle()
            waitUntil(timeoutMillis = 5000) { focused() != null }
            assertEquals(Part.Appearance, shown(), "Back from ${line.word} didn't come to Appearance")
            onNode(isFocused()).assert(hasText(line.label, substring = true))
            shot("settings-back-to-${line.word}-" + (if (full) "full" else "calm"))
        }
    }

    /** Opened over a page (one column, with the way back): down every line of it, the focus never lost. */
    @Test fun oneColumnDown() = runComposeUiTest {
        val s = open(tv = true, window = false, 960.dp, 540.dp) { SettingsScreen(it, back = true) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        var was = focused()!!.id; var lines = 1
        repeat(80) {
            press(Key.DirectionDown)
            val now = focused() ?: fail("The focus was lost in Settings, after $lines lines")
            if (now.id == was) return@repeat
            was = now.id; lines++
        }
        assertTrue(lines >= 18, "Only $lines lines in Settings")
        assertFalse(s.nav.paned, "Two panes over a page")
    }

    /** Each page on a TV, alone: its first line takes the focus, and down goes through every line of it to its end. */
    @Test fun televisionPages() = runComposeUiTest(testTimeout = LONG) {
        val shown = mutableStateOf(Part.Sync)
        open(tv = true, window = false, 960.dp, 540.dp) { nav -> key(shown.value) { SettingPage(shown.value, nav) } }
        for (part in pages) {
            runOnIdle { shown.value = part }; settle()
            var was = (focused() ?: fail("Nothing took the focus in ${part.word}")).id; var lines = 1
            repeat(120) {
                press(Key.DirectionDown)
                val now = focused() ?: fail("The focus was lost in ${part.word}, after $lines lines")
                if (now.id == was) return@repeat
                was = now.id; lines++
            }
            if (part == Part.Downloads || part == Part.Player) shot("settings-keys-tv-${part.word}")
        }
    }

    @Test fun innerPageAndBack() = runComposeUiTest {
        val s = open(tv = false, window = true, 1280.dp, 800.dp) { SettingsScreen(it) }
        val edge = with(density) { (330.dp).toPx() }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        runOnIdle { s.nav.pane = Part.Appearance; s.nav.setting = Part.Appearance.label }
        settle()
        press(Key.DirectionRight); settle()
        // Appearance's tabs first: Right to Home, and in to it.
        onNode(isFocused()).assert(hasText(tr("Theme")))
        press(Key.DirectionRight); press(Key.Enter); settle()
        // Down to Navigation bar, and in.
        repeat(30) { if (onAllNodes(isFocused() and hasText(tr("Navigation bar"), substring = true)).fetchSemanticsNodes().isEmpty()) press(Key.DirectionDown) }
        onNode(isFocused()).assert(hasText(tr("Navigation bar"), substring = true))
        press(Key.DirectionCenter); settle()
        assertEquals(listOf(Part.Tabs), s.nav.inner.toList())
        assertTrue((focused() ?: fail("Nothing in focus on Navigation bar")).boundsInRoot.left >= edge)
        shot("settings-keys-inner")
        // Back: to Appearance, still in the page; again: to the list.
        s.real.back(); settle()
        assertTrue(s.nav.inner.isEmpty())
        assertTrue((focused() ?: fail("Back from Navigation bar lost the focus")).boundsInRoot.left >= edge)
        s.real.back(); settle()
        assertTrue((focused() ?: fail("Back from Appearance lost the focus")).boundsInRoot.left < edge)
    }

    /** Installed (the extensions) beside the list as Settings' own pages are: shown as its line is come to, gone into with right, Back to its line. */
    @Test fun extensionsBeside() = runComposeUiTest {
        val s = open(tv = false, window = true, 1280.dp, 800.dp) { SettingsScreen(it) }
        val edge = with(density) { (330.dp).toPx() }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        repeat(30) { if (onAllNodes(isFocused() and hasText(tr("Installed"), substring = true)).fetchSemanticsNodes().isEmpty()) press(Key.DirectionDown) }
        onNode(isFocused()).assert(hasText(tr("Installed"), substring = true))
        settle()
        assertEquals(tr("Installed"), s.nav.paneScreen?.first, "Installed isn't beside the list")
        assertTrue(s.nav.stack.isEmpty(), "Installed opened over Settings")
        assertTrue((focused() ?: fail("lost")).boundsInRoot.left < edge, "Showing Installed took the focus from the list")
        press(Key.DirectionRight); settle()
        assertTrue((focused() ?: fail("Nothing took the focus in Installed")).boundsInRoot.left >= edge, "Right didn't go into Installed")
        shot("settings-keys-installed")
        s.real.back(); settle()
        onNode(isFocused()).assert(hasText(tr("Installed"), substring = true))
    }

    /** The Player's tabs beside the list: left goes back along them; only from the first, to the list. On a TV and on a computer. */
    @Test fun playerTabsLeft() { for (tv in listOf(true, false)) runComposeUiTest {
        val s = if (tv) open(tv = true, window = false, 960.dp, 540.dp) { SettingsScreen(it) } else open(tv = false, window = true, 1280.dp, 800.dp) { SettingsScreen(it) }
        val edge = with(density) { (330.dp).toPx() }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        repeat(30) { if (onAllNodes(isFocused() and hasText(Part.Player.label)).fetchSemanticsNodes().isEmpty()) press(Key.DirectionDown) }
        settle(); press(Key.DirectionRight); settle()
        onNode(isFocused()).assert(hasText(tr("Playing")))
        press(Key.DirectionRight); onNode(isFocused()).assert(hasText(tr("Controls")))
        press(Key.DirectionRight); onNode(isFocused()).assert(hasText(tr("Streams")))
        press(Key.DirectionLeft); onNode(isFocused()).assert(hasText(tr("Controls")))
        press(Key.DirectionLeft); onNode(isFocused()).assert(hasText(tr("Playing")))
        assertTrue((focused() ?: fail("lost")).boundsInRoot.left >= edge, "Left along the tabs went to the list")
        press(Key.DirectionLeft); settle()
        assertTrue((focused() ?: fail("lost")).boundsInRoot.left < edge, "Left from the first tab didn't go to the list")
        onNode(isFocused()).assert(hasText(Part.Player.label, substring = true))
        assertEquals(Part.Player, s.nav.pane)
    } }

    /** A computer's mouse: pointing at a line of the list changes nothing; a click shows its page beside it. */
    @Test fun clickNotHover() = runComposeUiTest {
        val s = open(tv = false, window = true, 1280.dp, 800.dp) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        val was = s.nav.pane
        onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText(Part.Network.label)); settle()
        val line = onAllNodesWithText(Part.Network.label)[0]
        line.performMouseInput { moveTo(center) }; settle()
        assertEquals(was, s.nav.pane, "Pointing at Network showed it")
        line.performMouseInput { moveTo(center); click(center) }; settle()
        assertEquals(Part.Network, s.nav.pane, "A click on Network didn't show it")
    }

    /**
     * A setting found by Settings' search opens its page at it, as a user asked (Poster size opened Appearance at its top): its line
     * brought into sight and lit, and on a remote or keyboard the focus on it, not on the page's first line.
     */
    @Test fun foundSettingOpensAtIt() { for (tv in listOf(true, false)) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        for (name in listOf(tr("Poster size"), tr("Search on Home"), tr("Search results"), tr("Font"), tr("High contrast"), tr("Keep playing similar songs"), tr("Order of music sources"))) {
            runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
            onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
            waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
            (if (name == tr("Order of music sources") || name == tr("Keep playing similar songs")) Part.Music else Part.Appearance).let { assertEquals(it, s.nav.pane, "$name didn't open $it") }
            val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
            val bottom = with(density) { h.toPx() }
            assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= bottom, "$name isn't in sight: ${line.boundsInRoot}")
            // A heading (Font) can't take the focus; a line can.
            if (tv && name != tr("Font")) assertTrue(focused()?.let { f -> f.boundsInRoot.contains(line.boundsInRoot.center) } == true, "$name hasn't the focus")
            shot("settings-found-${if (tv) "tv" else "window"}-$name")
        }
    } }

    /** Lines search missed (a user: "glass" found nothing, with Glass effect on the page): each is found and opens its page at it.
     *  A few at a time, so none comes near a test's minute. That none is missing from the list is SettingsFoundTest's. */
    private fun opensAt(part: Part, vararg words: String, only: Boolean? = null, set: ((Prefs) -> Prefs)? = null) { for (tv in listOf(true, false)) if (only == null || only == tv) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        if (set != null) { runOnIdle { s.store.setPrefs(set) }; settle() }
        for (name in words.map { tr(it) }) {
            runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
            // The result of this page: another page may have a line of the same name.
            val hit = onAllNodes(hasText(name) and hasText(part.label) and hasClickAction() and !hasSetTextAction())
            assertTrue(hit.fetchSemanticsNodes().isNotEmpty(), "$name not found")
            // Clear of the screen's edge first: a row there moves up as it takes the focus, out from under the click.
            hit[0].performScrollTo(); runOnIdle { s.nav.settings.dispatchRawDelta(200f) }; settle()
            // With the focus already, where it takes it: it doesn't go anywhere as it is pressed.
            if (tv) { hit[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); settle() }
            // Its light is on for 2.5 s: watched for frame by frame, as a page that fades in at first (Ambient light) takes longer to come to rest.
            val here = hit.fetchSemanticsNodes().size; mainClock.autoAdvance = false; hit[0].performClick(); var n = 0
            waitUntil("$name wasn't reached", timeoutMillis = 15000) { mainClock.advanceTimeBy(48); s.nav.lit == name || ++n > 80 && s.nav.found == null }; val lit = s.nav.lit; mainClock.autoAdvance = true; settle(); if (lit == null) shot("settings-lost-$tv-$name")
            assertEquals(name, lit, "$name isn't on ${part.word} (${s.nav.pane}, $here found)"); assertEquals(part, s.nav.pane, "$name opened another page")
            val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
            assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
            runOnIdle { s.nav.lit = null }
        }
    } }
    @Test fun missedLook() = opensAt(Part.Appearance, "Your themes", "Ambient light", "Liquid glass", "Sharper posters")
    /** Ambient light's and Liquid glass's own pages (Discord, KnightX): each line found, on the page's second tab too; what isn't there with the glass off isn't offered. */
    @Test fun lightFound() = opensAt(Part.Ambient, "Look", "How far down", "Colour of the light", "Light in the black bars")
    @Test fun followFound() = opensAt(Part.Ambient, "Fade at the edges", "How closely it follows the video", only = false) { it.withLights { l -> l.copy(bars = BarLight(on = true)) } }
    @Test fun glassFound() = opensAt(Part.Glass, "Glass in the video player", "Light on the edge", "Colour in the glass") { it.copy(glassy = true) }
    /** Music's own page: its player's look, and its sound on the second tab; and the line for it in Appearance. */
    @Test fun musicFound() = opensAt(Part.Music, "Player's look", "Change how music sounds", "Equaliser and effects")
    @Test fun musicLookFound() = opensAt(Part.Appearance, "Music player's look")
    @Test fun missedStreams() = opensAt(Part.Player, "Languages", "Like my sound language", "Choose the stream myself", "Play first: streams that say", "Play last: streams that say")
    @Test fun missedSound() = opensAt(Part.Player, "Volume", "Use forced subtitles", "Hide sound descriptions (SDH)", "Timing", "Time them by speech", "Intro and openings", "Credits and endings")
    @Test fun openingFound() = opensAt(Part.Player, "While a video opens", "Start videos paused", "Streams while it opens")
    /** While a video opens: found, a remote is in its switch and turns it to Player, whose streams line then goes; a mouse presses its picture. */
    @Test fun openingChosen() { for (tv in listOf(true, false)) runComposeUiTest {
        val s = open(tv = tv, window = !tv, if (tv) 960.dp else 1280.dp, if (tv) 540.dp else 800.dp) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }; val name = tr("While a video opens")
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
        onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
        waitUntil(timeoutMillis = 15000) { s.nav.lit == name }; settle(); onAllNodes(hasText(name)).onLast().assertIsDisplayed(); shot("settings-opening-${if (tv) "tv" else "window"}")
        assertTrue(s.store.prefs.orders.openingArt)
        if (tv) {
            fun on(x: String) = focused()?.let { f -> f.boundsInRoot.contains(onAllNodes(hasText(tr(x))).fetchSemanticsNodes().last().boundsInRoot.center) } == true
            assertTrue(on("Title's picture") || on("Player"), "The remote isn't on the switch: ${focused()?.boundsInRoot}")
            fun key(k: Key) { onAllNodes(isRoot())[0].performKeyInput { pressKey(k) }; settle() }
            if (!on("Player")) key(Key.DirectionRight); assertTrue(on("Player")); key(Key.DirectionCenter)
        } else onAllNodes(hasText(tr("Player")) and hasClickAction()).onLast().performClick()
        settle(); assertFalse(s.store.prefs.orders.openingArt); assertTrue(onAllNodes(hasText(tr("Streams while it opens"))).fetchSemanticsNodes().isEmpty())
        shot("settings-opening-${if (tv) "tv" else "window"}-player")
    } }
    @Test fun missedSubtitles() = opensAt(Part.Player, "How they look", "Height", "Opacity", "Edge", "Font file")
    @Test fun missedNovels() = opensAt(Part.Novels, "Text", "Paragraph spacing", "Speed of scrolling by itself")
    @Test fun novelFontFound() = opensAt(Part.Novels, "Letters", "Font file")
    @Test fun atmosphereFound() = opensAt(Part.Novels, "Atmosphere", "Sounds behind the book", "Scenes", "Sounds", "Moving background")
    @Test fun missedManga() = opensAt(Part.Manga, "Pages", "Look", "Brightness")
    @Test fun missedPages() { opensAt(Part.Backup, "Back up", "Restore"); opensAt(Part.Services, "Find online", "Google Translate"); opensAt(Part.Browser, "Navigation bar") }
    @Test fun missedTabs() = opensAt(Part.Tabs, "A Home for each kind", "One Home for everything", "Explore")
    /** The Library's own switch is a TV's and a computer's; each part of the app's is on Features (Settings › Features). */
    @Test fun libraryTabFound() = opensAt(Part.Tabs, "Library")
    @Test fun featuresFound() = try { opensAt(Part.Features, "Just streaming", "Audiobooks", "Novels") } finally { Features.take(emptySet()) }
    /** With a remote, the whole page: Just streaming turns the rest off, a line turns one on again; what is off is found by Settings' search no more. */
    @Test fun featuresByRemote() = try { runComposeUiTest {
        val s = open(tv = true, window = false, 960.dp, 540.dp) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd("Just streaming") }; settle()
        val hit = onAllNodes(hasText("Just streaming") and hasText(Part.Features.label) and hasClickAction() and !hasSetTextAction())
        hit[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); settle(); hit[0].performClick(); settle()
        waitUntil(timeoutMillis = 15000) { s.nav.pane == Part.Features && onAllNodes(isFocused() and hasText("Just streaming")).fetchSemanticsNodes().isNotEmpty() }
        press(Key.Enter); settle(); assertEquals(Features.beside(), Features.off)
        shot("features-tv-streaming")
        fun down(to: String) { repeat(12) { if (onAllNodes(isFocused() and hasText(to)).fetchSemanticsNodes().isEmpty()) { press(Key.DirectionDown); settle() } }; onNode(isFocused()).assert(hasText(to)) }
        down("Music"); press(Key.Enter); settle(); assertTrue(Feature.Music.on); assertFalse(Feature.Manga.on)
        down("Browser"); shot("features-tv-browser")
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd("Manga") }; settle()
        assertTrue(onAllNodes(hasText(Part.Manga.label) and hasText(Part.Manga.about.orEmpty()) and hasClickAction()).fetchSemanticsNodes().isEmpty(), "Manga's page is still found")
    } } finally { Features.take(emptySet()) }
    @Test fun remoteFound() = opensAt(Part.Remote, "Allow phones to control this screen", "Ask before a phone replaces what is playing", "Add the extension a title needs", "Add a phone")
    @Test fun missedOnTv() = opensAt(Part.Appearance, "Names of round buttons", "Keep watching size", "Search and Library size", only = true)
    /** What the TV's own home screen shows of Streamlah: only where it takes rows. */
    @Test fun tvHomeFound() = opensAt(Part.Appearance, "The TV's home screen", "New episodes", "For you", only = true)
    /** Its switches on a TV, each turned with the remote's OK; a computer hasn't them. */
    @Test fun tvHomeSwitches() { try { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        val s = open(tv = true, window = false, 960.dp, 540.dp, lang) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        for (word in listOf("New episodes", "For you")) {
            runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(tr(word)) }; settle()
            onAllNodes(hasText(tr(word)) and hasText(Part.Appearance.label) and hasClickAction() and !hasSetTextAction())[0].performClick()
            waitUntil("$word wasn't reached", timeoutMillis = 15000) { s.nav.lit == tr(word) }; settle()
            shot("tv-home-$word-$lang"); press(Key.Enter); settle()
        }
        assertEquals(setOf(TvRow.Watching, TvRow.New, TvRow.ForYou), s.store.prefs.turning.tvRows)
        press(Key.DirectionDown); shot("tv-home-foot-$lang")
    } } finally { runBlocking { Lang.use("en") } }
    }
    @Test fun channelsLikeATvFound() = opensAt(Part.Live, "Change channels like a TV")

    /** Lines of Settings' own list are found and are the lines themselves; what isn't there now isn't offered. */
    @Test fun ownListFound() { for (tv in listOf(true, false)) runComposeUiTest {
        val s = open(tv = tv, window = !tv, if (tv) 960.dp else 1280.dp, if (tv) 540.dp else 800.dp) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        fun ask(name: String) { runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle() }
        fun there(name: String) = onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()
        for (name in frontSettings.keys - "Ask who's watching at the start" - "Update extensions by themselves" - "Find sources added twice") { ask(tr(name)); assertTrue(there(tr(name)), "$name not found") }
        // One profile, no lists: their lines aren't in Settings.
        for (name in listOf("Ask who's watching at the start", "Update extensions by themselves", "Find sources added twice", if (tv) "Darkness" else "Names of round buttons")) { ask(tr(name)); assertFalse(there(tr(name)), "$name is offered") }
        runOnIdle { s.store.setPrefs { it.copy(room = Room.Glass) } }; ask(tr("Light on the edge")); assertTrue(there(tr("Light on the edge")), "Glass's dials with the Glass theme")
        runOnIdle { s.store.setPrefs { it.copy(room = Room.Ink, glassy = false) } }; settle(); assertFalse(there(tr("Light on the edge")), "Glass's dials without glass")
        ask(tr("Watch party")); onAllNodes(hasText(tr("Watch party")) and hasClickAction() and !hasSetTextAction())[0].performClick(); settle()
        assertEquals(PartyView.Room, s.nav.party)
    } }

    /**
     * A setting on Appearance's last tab found again, after its page was left on that tab: it opens at it again, not at Theme's top
     * (a phone: Hide the status bar, found twice). The line drawn on the tab kept from before was taken as reached, and gone at once.
     */
    @Test fun foundAgainOnLastTab() { for (full in listOf(true, false)) runComposeUiTest {
        val s = open(tv = false, window = false, 400.dp, 860.dp, full = full) { App(LocalStore.current) }
        waitUntil(timeoutMillis = 8000) { NavHolder.nav != null && s.store.entered }
        val nav = NavHolder.nav!!
        runOnIdle { nav.tab = Tab.Settings }; settle()
        val name = tr("Hide the status bar")
        for (time in 1..2) {
            runOnIdle { nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
            onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
            waitUntil(timeoutMillis = 5000) { nav.lit == name || nav.found == null }; settle()
            assertEquals(Part.Appearance, (nav.stack.lastOrNull() as? Screen.Setting)?.page, "$name didn't open Appearance ($time)")
            val line = onAllNodes(hasText(name)).fetchSemanticsNodes().lastOrNull() ?: fail("$name isn't drawn ($time)")
            assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { 860.dp.toPx() }, "$name isn't in sight ($time): ${line.boundsInRoot}")
            // This device's tab shown: its other line is drawn (the Settings list under it has only the one found).
            assertTrue(onAllNodes(hasText(tr("Graphics"))).fetchSemanticsNodes().isNotEmpty(), "Appearance isn't on This device ($full, $time)")
            shot("settings-found-again-$full-$time")
            s.real.back(); settle()
        }
    } }

    /** Snow at Christmas and Christmas touches are found, and open Appearance at them, only from 1 to 25 December: from the 26th their lines aren't there.
     *  A TV has the touches (its films and days), never the snow. */
    @Test fun snowFoundOnlyAtChristmas() { for ((name, tvToo) in listOf(tr("Snow at Christmas") to false, tr("Christmas touches") to true)) for ((tv, day) in listOf(false to "2026-12-20", false to "2026-12-26", true to "2026-12-20")) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { SettingsScreen(it) }
        (s.store.platform as P).day = day
        waitUntil(timeoutMillis = 5000) { focused() != null }
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
        val found = onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction()).fetchSemanticsNodes()
        if ((tv && !tvToo) || day != "2026-12-20") { assertTrue(found.isEmpty(), "$name found on ${if (tv) "a TV" else day}"); return@runComposeUiTest }
        assertTrue(found.isNotEmpty(), "$name not found on ${if (tv) "a TV" else day}")
        onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
        waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
        assertEquals(Part.Appearance, s.nav.pane)
        val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
        assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name not in sight: ${line.boundsInRoot}")
        shot("settings-found-${if (tv) "tv" else "window"}-$name")
    } }

    /** A subtitle colour (hues, then the chosen one's shades) found by search opens the Player page at it, in sight; on a TV its hues take the focus,
     *  Right is the next hue, Down goes to its shades and Left is a darker one. */
    @Test fun subtitleColoursFound() { for (tv in listOf(true, false)) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        val name = tr("Edge colour")
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
        onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
        waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
        assertEquals(Part.Player, s.nav.pane)
        val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
        assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
        if (tv) {
            assertEquals(-1, s.store.prefs.edgeRgb)
            press(Key.DirectionRight); assertEquals(SubHue.Red to 1, SubHue.of(s.store.prefs.edgeColour))
            press(Key.DirectionDown); press(Key.DirectionRight); assertEquals(SubHue.Red to 2, SubHue.of(s.store.prefs.edgeColour))
            press(Key.DirectionLeft); press(Key.DirectionLeft); assertEquals(0, s.store.prefs.edgeColour)
            // Black is every hue's: the shades stay red's, to go back along.
            press(Key.DirectionRight); assertEquals(SubHue.Red to 1, SubHue.of(s.store.prefs.edgeColour)); press(Key.DirectionLeft)
            // Down again leaves the line for the next.
            press(Key.DirectionDown); assertTrue((focused()?.config?.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }?.joinToString().orEmpty().contains(tr("Edge opacity"))), "Down didn't go on to Edge opacity")
        }
        shot("subtitle-colours-found-${if (tv) "tv" else "window"}")
    } }

    /**
     * Share extensions with lists to share, and a shared set opened: on a TV the first line takes the focus, and Down goes through
     * the page to its end, never losing it. A kind's tile opens its panel with OK, the focus in it and kept there; Back closes it,
     * the focus back on the tile.
     */
    @Test fun sharedSetsWalked() { for (page in listOf("share", "take")) runComposeUiTest {
        val take = Screen.TakePack("Q6QDH4").also { it.pack = Pack("Family", lists = listOf(PackItem("r", "R", "CloudStream", listOf(PackName("P", "P"))), PackItem("https://x.example/repo.json", "Asian", "CloudStream", listOf(PackName("Kisskh", "Kisskh"), PackName("Dramacool", "Dramacool")))),
            addons = listOf(PackItem("https://v3-cinemeta.strem.io/manifest.json", "Cinemeta"))) }
        // What is here comes before the page, as in the app.
        val ready = mutableStateOf(false)
        val s = open(tv = true, window = false, 960.dp, 540.dp) { nav ->
            val store = LocalStore.current
            if (!ready.value) LaunchedEffect(Unit) {
                store.changeForTests { it.copy(repos = listOf(Repo("r", "R", plugins = listOf(PluginInfo("P", "P", "u"), PluginInfo("Q", "Q", "u")))), installed = listOf(Installed(PluginInfo("P", "P", "u"), "/p", repo = "r"), Installed(PluginInfo("Q", "Q", "u"), "/q", repo = "r")),
                    playlists = listOf(Playlist("https://iptv-org.github.io/iptv/index.m3u", "iptv-org"))) }
                ready.value = true
            } else if (page == "share") SharePackPage(nav) else TakePackPage(take, nav)
        }
        settle()
        waitUntil(timeoutMillis = 5000) { focused() != null }
        fun said() = focused()?.config?.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }?.joinToString().orEmpty()
        var was = focused()!!.id; var lines = 1
        repeat(20) {
            press(Key.DirectionDown)
            val now = focused() ?: fail("The focus was lost on $page, after $lines lines")
            if (now.id != was) { was = now.id; lines++ }
        }
        // Share: the tabs, the set's name, Make a link, the tiles (on one line); a set: Install and its tiles.
        assertTrue(lines >= (if (page == "share") 4 else 2), "Only $lines lines on $page")
        repeat(20) { press(Key.DirectionUp); focused() ?: fail("The focus was lost going up on $page") }
        // To the tile of lists, and into its panel.
        // The tiles are along a line: down to it, then left to the first.
        repeat(12) { if (!said().contains(tr("Lists and extensions"))) press(Key.DirectionDown) }
        repeat(3) { if (!said().contains(tr("Lists and extensions"))) press(Key.DirectionLeft) }
        assertTrue(said().contains(tr("Lists and extensions")), "Down never came to the tile of lists on $page: ${said()}")
        press(Key.Enter); settle()
        assertTrue(said().contains(tr("Choose all")), "The panel didn't take the focus on $page: ${said()}")
        shot("pack-panel-$page")
        repeat(14) { press(Key.DirectionDown); focused() ?: fail("The focus was lost in the panel on $page"); onNodeWithText(tr("Choose none")).assertExists() }
        press(Key.Escape); settle()
        assertTrue(onAllNodesWithText(tr("Choose none")).fetchSemanticsNodes().isEmpty(), "Back didn't close the panel on $page")
        assertTrue(said().contains(tr("Lists and extensions")), "The focus didn't come back to the tile on $page: ${said()}")
        shot("pack-keys-$page")
    } }

    /** Share extensions is found by its own lines' names, and opens at them, in sight: on a TV and with a mouse. */
    @Test fun shareFound() { for (tv in listOf(true, false)) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        for (name in listOf(tr("Share extensions"), tr("Home and tabs"), tr("App language"), tr("Open a shared set"))) {
            runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
            onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
            settle(); if (name != tr("Share extensions")) waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
            assertEquals(Part.Share, s.nav.pane, "$name didn't open Share setup")
            val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
            assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
            shot("settings-found-${if (tv) "tv" else "window"}-$name")
        }
    } }

    /** Lines of Player's tabs are found by the words a person types, and open Player on their tab, at them, in sight: a computer's Mouse and keys
     *  ("hover", "click", "mouse", "keyboard", "shortcut", a key's job) and Streams'. A television isn't offered a computer's lines, nor a computer a touch screen's. */
    @Test fun playerTabsFound() {
        val asked = listOf("hover" to "Hover or click for the controls", "click" to "Hover or click for the controls", "mouse" to "Mouse", "keyboard" to "Keyboard shortcuts", "shortcut" to "Keyboard shortcuts",
            "Lock" to "Lock or unlock", "quieter" to "Louder or quieter", "skip times" to "Send skip times")
        for ((typed, line) in asked) runComposeUiTest {
            val h = 800.dp; val name = tr(line)
            val s = open(tv = false, window = true, 1280.dp, h) { SettingsScreen(it) }
            waitUntil(timeoutMillis = 5000) { focused() != null }
            runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(typed) }; settle()
            assertTrue(onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction()).fetchSemanticsNodes().isNotEmpty(), "\"$typed\" doesn't find $line")
            onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
            runCatching { waitUntil(timeoutMillis = 15000) { s.nav.lit == name } }.onFailure { fail("$name not lit: pane ${s.nav.pane}, found ${s.nav.found}") }; settle()
            assertEquals(Part.Player, s.nav.pane, "$name didn't open Player")
            val shown = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
            assertTrue(shown.boundsInRoot.top >= 0f && shown.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${shown.boundsInRoot}")
            shot("settings-found-window-$typed")
        }
        for ((typed, line, tv) in listOf(Triple("keyboard", "Keyboard shortcuts", true), Triple("Swipe", "Swipe on the left", false))) runComposeUiTest {
            val s = open(tv = tv, window = !tv, 1280.dp, 800.dp) { SettingsScreen(it) }
            waitUntil(timeoutMillis = 5000) { focused() != null }
            runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(typed) }; settle()
            assertTrue(onAllNodes(hasText(tr(line)) and hasClickAction() and !hasSetTextAction()).fetchSemanticsNodes().isEmpty(), "$line offered where it isn't")
        }
    }

    /** Player's Controls tab (PlayerLook.kt): its lines are found and open it at them, in sight, the focus on a line with a remote; a remote goes down through
     *  every bar's buttons without losing the focus, and OK on one asks which bar it goes on. */
    @Test fun controlsTabFound() { for (tv in listOf(true, false)) for (name in listOf(tr("Shading behind the controls"), tr("Button background"), tr("Where the buttons go"))) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { n -> Box(Modifier.fillMaxSize()) { SettingsScreen(n); n.sheet?.let { SheetPanel(it, n, Modifier) } } }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        run {
            runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
            onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
            runCatching { waitUntil(timeoutMillis = 15000) { s.nav.lit == name } }.onFailure { fail("$name not lit: pane ${s.nav.pane}, found ${s.nav.found}") }; settle()
            assertEquals(Part.Player, s.nav.pane, "$name didn't open Player")
            val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
            assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
            shot("settings-found-${if (tv) "tv" else "window"}-controls-${name.take(12)}")
            if (tv && name != tr("Where the buttons go")) assertTrue(focused()?.let { f -> f.boundsInRoot.contains(line.boundsInRoot.center) } == true, "$name hasn't the focus: ${focused()?.let { it.boundsInRoot.toString() + it.config }} line ${line.boundsInRoot}")
        }
        if (tv && name == tr("Shading behind the controls")) {
            // From the shading's line down to the bar: one of its buttons is come to, the focus never lost; Left goes along it to Play.
            val onBar = listOf(Ctl.Play, Ctl.Previous, Ctl.Next, Ctl.Time, Ctl.Bookmark, Ctl.Party, Ctl.Episodes, Ctl.Subtitles).map { it.label(10) }
            fun atBar() = onBar.any { l -> onAllNodes(isFocused() and hasText(l)).fetchSemanticsNodes().isNotEmpty() }
            var reached = false
            repeat(12) { if (!reached) { press(Key.DirectionDown); focused() ?: fail("The focus was lost going down Controls"); reached = atBar() } }
            shot("settings-controls-tv-walked")
            assertTrue(reached, "A remote didn't come to the bar's buttons: ${focused()?.config}")
            fun onPlay() = onAllNodes(isFocused() and hasText(tr("Play"))).fetchSemanticsNodes().isNotEmpty()
            repeat(8) { if (!onPlay()) press(Key.DirectionLeft) }
            assertTrue(onAllNodes(isFocused() and hasText(tr("Play"))).fetchSemanticsNodes().isNotEmpty(), "Left didn't go along the bar to Play")
            press(Key.DirectionCenter); settle()
            assertEquals(tr("Play"), s.nav.sheet?.title, "OK on Play didn't ask which bar")
            assertTrue(s.nav.sheet!!.actions.none { it.first == tr("Not shown") }, "Play can be hidden")
            shot("settings-controls-tv-which-bar")
        }
    } }

    /** For you's switch is found by its name and by "For you", and opens Home rows at it, in sight (with a remote, with the focus). */
    @Test fun chapterFilesFound() = opensAt(Part.Downloads, "Save manga as", "Save novels as")
    @Test fun mangaTrackFound() = opensAt(Part.Trackers, "Add saved manga to AniList")
    @Test fun forYouFound() { for (tv in listOf(true, false)) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(tr("For you")) }; settle()
        assertTrue(onAllNodes(hasText(tr("For you")) and hasClickAction() and !hasSetTextAction()).fetchSemanticsNodes().isNotEmpty(), "For you isn't found")
        val name = tr("Suggest titles for me")
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
        onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
        waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
        assertEquals(Part.HomeRows, s.nav.pane, "$name didn't open Home rows")
        val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
        assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
        if (tv) assertTrue(focused()?.let { f -> f.boundsInRoot.contains(line.boundsInRoot.center) } == true, "$name hasn't the focus")
        shot("settings-found-${if (tv) "tv" else "window"}-for-you")
    } }

    /** My list (Home rows' line for Home's row of what is saved): found by its name, opened at it; hidden and shown there, and moved. */
    /** Reports of wrong films, found by Settings' search on Player's page of streams, and turned there by OK. */
    @Test fun wrongFilmReportsFound() { for (tv in listOf(true, false)) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }; val name = tr("Send my wrong film reports")
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
        onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
        waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle(); assertEquals(Part.Player, s.nav.pane)
        shot("settings-found-${if (tv) "tv" else "window"}-wrong-film")
        if (tv) { assertFalse(s.store.prefs.orders.reports.send); press(Key.Enter); settle(); assertTrue(s.store.prefs.orders.reports.send && s.store.prefs.orders.reports.asked) }
    } }

    @Test fun myListRowFound() { for (tv in listOf(true, false)) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }; val name = tr("My list")
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
        onAllNodes(hasText(name) and hasText(tr("Home rows"), substring = true) and hasClickAction() and !hasSetTextAction())[0].performClick()
        waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
        assertEquals(Part.HomeRows, s.nav.pane, "$name didn't open Home rows")
        val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
        assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
        shot("settings-found-${if (tv) "tv" else "window"}-my-list")
        if (tv) { assertTrue(focused()?.let { f -> f.boundsInRoot.contains(line.boundsInRoot.center) } == true, "$name hasn't the focus")
            press(Key.DirectionRight); settle(); press(Key.Enter); settle(); assertFalse(s.store.prefs.orders.homeMine, "OK on Shown didn't hide it"); press(Key.Enter); settle(); assertTrue(s.store.prefs.orders.homeMine) }
    } }

    /** Sources to play first (Player, Streams): a card with lines of its own, found and opened at, the focus in it with a remote. */
    @Test fun sourcesFirstFound() { for (tv in listOf(true, false)) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(tr("Sources to play first")) }; settle()
        assertTrue(onAllNodes(hasText(tr("Sources to play first")) and hasClickAction() and !hasSetTextAction()).fetchSemanticsNodes().isNotEmpty(), "Sources to play first isn't found")
        val name = tr("Sources to play first")
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
        onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
        waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
        assertEquals(Part.Player, s.nav.pane, "$name didn't open Player")
        val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
        assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
        // On a line in the card: its name isn't one.
        if (tv) assertTrue(focused()?.let { f -> f.boundsInRoot.top >= line.boundsInRoot.top && f.boundsInRoot.top - line.boundsInRoot.bottom < with(density) { 160.dp.toPx() } } == true, "$name hasn't the focus: ${focused()?.boundsInRoot}")
        shot("settings-found-${if (tv) "tv" else "window"}-sources-first")
    } }

    /** Under a phone's bar styles: where its glass is turned on, until it is on; not where nothing is blurred. */
    @Test fun barSaysGlass() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        val s = open(tv = false, window = false, 390.dp, 844.dp, lang) { nav -> SettingPage(Part.Tabs, nav) }; settle()
        val note = tr("For glass with the page blurred beneath it, turn on Liquid glass in Appearance, Theme.")
        fun said(on: Boolean, why: String) {
            settle(); onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText(tr("Hide while scrolling"))); settle()
            assertEquals(if (on) 1 else 0, onAllNodesWithText(note).fetchSemanticsNodes().size, "$lang, $why")
        }
        said(true, "Classic"); shot("bar-says-glass-$lang")
        s.store.setPrefs { it.copy(dock = Dock.Expanded) }; said(true, "Always expanded, no glass")
        s.store.setPrefs { it.copy(glassy = true) }; said(false, "Liquid glass")
        s.store.setPrefs { it.copy(glassy = false, room = Room.Glass) }; said(false, "the Glass theme")
        s.store.setPrefs { it.copy(dock = Dock.Classic) }; said(false, "Classic on Glass")
        s.store.setPrefs { it.copy(room = Room.Ink) }; said(true, "Classic, no glass")
        s.store.setPrefs { it.copy(graphics = Graphics.Light) }; said(false, "light graphics")
    } }

    /** Explore's catalogs, on Tabs: found by their heading, a catalog and the person's own lists in them, each opened at. */
    @Test fun speedsFound() { for (tv in listOf(true, false)) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        kotlinx.coroutines.runBlocking { assertTrue(s.store.openSpace("hunter22", again = true)) }; settle()
        for ((part, name) in listOf(Part.Player to tr("Speed videos start at"), Part.Space to tr("Only in this space"), Part.Space to tr("Secure DNS"))) {
            runOnIdle { s.nav.pane = part; s.nav.found = name }
            waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
            val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
            assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
            shot("settings-found-${if (tv) "tv" else "window"}-${part.name}-$name")
        }
        assertTrue(settingThere(Part.Space, "Secure DNS", s.store, !tv)); kotlinx.coroutines.runBlocking { s.store.lockSpace() }
        for (n in listOf("Only in this space", "Speed videos start at", "Secure DNS")) assertFalse(settingThere(Part.Space, n, s.store, !tv), "$n is offered with no space open")
    } }
    @Test fun catalogsFound() { for (tv in listOf(true, false)) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        for (name in listOf(tr("Catalogs in Explore"), tr("Nuvio collection"), tr("My lists in Explore"))) {
            runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
            onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
            waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
            assertEquals(Part.Tabs, s.nav.pane, "$name didn't open Tabs")
            val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
            assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
            if (tv && name != tr("Catalogs in Explore")) assertTrue(focused()?.let { f -> f.boundsInRoot.contains(line.boundsInRoot.center) } == true, "$name hasn't the focus")
            shot("settings-found-${if (tv) "tv" else "window"}-$name")
        }
    } }

    /**
     * Translate on this device, a page of its own: found by its heading (Models) and by Qwen, it opens at it, in sight, a remote's
     * focus on its first model's button; where no model can run here (no engine), search offers neither.
     */
    @Test fun modelsFound() { for (tv in listOf(true, false)) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h, models = 8_000_000_000L) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd("Qwen") }; settle()
        assertTrue(onAllNodes(hasText(tr("Models")) and hasClickAction() and !hasSetTextAction()).fetchSemanticsNodes().isNotEmpty(), "Models isn't found by Qwen")
        val name = tr("Models")
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
        onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
        waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
        assertEquals(Part.Models, s.nav.pane, "$name didn't open its page")
        val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
        assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
        for (m in DeviceModel.entries) assertTrue(onAllNodes(hasText(m.label)).fetchSemanticsNodes().isNotEmpty(), "${m.label} isn't shown")
        // 8 GB, a computer: 4B is the best, 8B too big.
        assertTrue(onAllNodes(hasText(tr("Best for this device"))).fetchSemanticsNodes().size == 1)
        assertTrue(onAllNodes(hasText(tr("Too big here"))).fetchSemanticsNodes().size == 1)
        shot("settings-found-${if (tv) "tv" else "window"}-models")
    } }

    @Test fun modelsNotFoundWithoutEngine() = runComposeUiTest {
        val s = open(tv = false, window = true, 1280.dp, 800.dp) { SettingsScreen(it) }
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd("Qwen") }; settle()
        assertTrue(onAllNodes(hasText(tr("Models")) and hasClickAction() and !hasSetTextAction()).fetchSemanticsNodes().isEmpty())
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(tr("Translate on this device")) }; settle()
        assertTrue(onAllNodes(hasText(tr("Translate on this device")) and hasClickAction() and !hasSetTextAction()).fetchSemanticsNodes().isEmpty())
    }

    /** Issue 37: the trailer's language and its clips are found, and open Title page at them: a remote's focus on the line, a mouse's page in sight. */
    @Test fun trailerLanguageFound() { for (tv in listOf(true, false)) for (name in listOf(tr("Trailer's language"), tr("A dubbed clip where there's no trailer"))) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
        onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
        waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
        assertEquals(Part.TitlePage, s.nav.pane, "$name didn't open Title page")
        val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
        assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
        if (tv) assertTrue(focused()?.let { f -> f.boundsInRoot.contains(line.boundsInRoot.center) } == true, "$name hasn't the focus")
    } }

    /** The Browser's page is found by its lines (its engine, its suggestions) and opens at them: a remote's focus on the line, a mouse's page in sight. */
    @Test fun browserFound() { for (tv in listOf(true, false)) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        for (name in listOf(tr("Search with"), tr("Suggestions while typing"))) {
            runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
            onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
            waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
            assertEquals(Part.Browser, s.nav.pane, "$name didn't open the Browser's page")
            val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
            assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
            if (tv) assertTrue(focused()?.let { f -> f.boundsInRoot.contains(line.boundsInRoot.center) } == true, "$name hasn't the focus")
            shot("settings-found-${if (tv) "tv" else "window"}-browser")
        }
    } }

    /** Add extensions is found by its name and by "repo", in any language, and opens the Add box: OK on a remote, a click with a mouse. */
    @Test fun addExtensionsFound() { for (tv in listOf(true, false)) for (q in listOf(tr("Add extensions"), "repo")) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h, lang = if (tv) "ta" else "en") { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        val name = tr("Add extensions")
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(if (q == "repo") q else name) }; settle()
        val found = onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())
        assertTrue(found.fetchSemanticsNodes().isNotEmpty(), "Add extensions isn't found by $q")
        if (tv) { found[0].requestFocus(); settle(); press(Key.Enter) } else found[0].performClick()
        settle()
        assertTrue(s.nav.adding != null, "Add extensions didn't open the Add box")
        shot("settings-found-${if (tv) "tv" else "window"}-add-extensions")
    } }

    /** Built-in player is found by the players' names, in any language, and opens Player at it, in sight, the focus on it with a remote; not where there is no second player. */
    @Test fun secondPlayerFound() { for (tv in listOf(true, false)) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h, lang = "ta", two = true) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        val name = tr("Built-in player")
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd("mpv") }; settle()
        onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
        waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
        assertEquals(Part.Player, s.nav.pane, "$name didn't open Player")
        val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
        assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
        if (tv) assertTrue(focused()?.let { f -> f.boundsInRoot.contains(line.boundsInRoot.center) } == true, "$name hasn't the focus")
        assertTrue(onAllNodes(hasText("ExoPlayer")).fetchSemanticsNodes().isNotEmpty() && onAllNodes(hasText("mpv")).fetchSemanticsNodes().isNotEmpty(), "the two players aren't offered")
        shot("settings-found-${if (tv) "tv" else "window"}-built-in-player")
    } }
    /** A downloaded mpv can be removed (a user asked): Remove mpv is found by search, opens Player at it, and once pressed ExoPlayer plays and the line goes; never offered before mpv is downloaded. */
    @Test fun removeMpvFound() { for (tv in listOf(true, false)) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val mpv = Downloaded()
        val s = open(tv = tv, window = !tv, w, h, lang = "ta", two = true, second = mpv) { SettingsScreen(it) }
        s.store.setPrefs { it.copy(secondPlayer = true) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        val name = tr("Remove mpv")
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd("mpv") }; settle()
        onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
        waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
        assertEquals(Part.Player, s.nav.pane, "$name didn't open Player")
        val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
        assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
        if (tv) assertTrue(focused()?.let { f -> f.boundsInRoot.contains(line.boundsInRoot.center) } == true, "$name hasn't the focus")
        shot("settings-found-${if (tv) "tv" else "window"}-remove-mpv")
        onAllNodes(hasText(name) and hasClickAction()).onLast().performClick(); settle()
        assertTrue(!mpv.here, "mpv wasn't removed"); assertTrue(!s.store.prefs.secondPlayer, "videos still go to mpv")
        assertEquals(tr("mpv removed"), s.store.notice)
        assertTrue(onAllNodes(hasText(name)).fetchSemanticsNodes().isEmpty(), "$name is still offered once mpv is gone")
    } }
    /** Your mpv files is found by what goes in it ("lua"), and its switch by its name: each opened at, in sight, the focus on it with a remote. */
    @Test fun mpvFilesFound() { for (tv in listOf(true, false)) for ((typed, name, page) in listOf(Triple("lua", "Your mpv files", Part.Player), Triple(null, "Use them on this device", Part.MpvFiles))) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h, lang = "ta", two = true) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        val said = tr(name)
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(typed ?: said) }; settle()
        val found = onAllNodes(hasText(said) and hasClickAction() and !hasSetTextAction()); assertTrue(found.fetchSemanticsNodes().isNotEmpty(), "$name isn't found by ${typed ?: said}")
        found[if (typed == null) 0 else found.fetchSemanticsNodes().lastIndex].performClick()
        if (typed == null) waitUntil(timeoutMillis = 5000) { s.nav.lit == said }; settle()
        if (typed == null) assertEquals(page, s.nav.pane)
        val line = onAllNodes(hasText(said)).fetchSemanticsNodes().last()
        assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
        if (tv && typed == null) assertTrue(focused()?.let { f -> f.boundsInRoot.contains(line.boundsInRoot.center) } == true, "$name hasn't the focus")
        shot("settings-found-${if (tv) "tv" else "window"}-mpv-files-${if (typed == null) "switch" else "line"}")
    } }
    @Test fun noSecondPlayerNotFound() = runComposeUiTest {
        val s = open(tv = false, window = true, 1280.dp, 800.dp) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd("mpv") }; settle()
        assertTrue(onAllNodes(hasText(tr("Built-in player"))).fetchSemanticsNodes().isEmpty(), "Built-in player is offered where there is none")
        assertTrue(onAllNodes(hasText(tr("Remove mpv"))).fetchSemanticsNodes().isEmpty(), "Remove mpv is offered where there is none")
    }

    /** Read the pages (on this device, or online by Google Lens) is found, and opens Manga reader at it, in sight, the focus on it with a remote. */
    @Test fun readPagesFound() { for (tv in listOf(true, false)) runComposeUiTest {
        val (w, h) = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
        val s = open(tv = tv, window = !tv, w, h) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        val name = tr("Read the pages")
        runOnIdle { s.nav.settingsFind.setTextAndPlaceCursorAtEnd(name) }; settle()
        onAllNodes(hasText(name) and hasClickAction() and !hasSetTextAction())[0].performClick()
        waitUntil(timeoutMillis = 5000) { s.nav.lit == name }; settle()
        assertEquals(Part.Manga, s.nav.pane, "$name didn't open Manga reader")
        val line = onAllNodes(hasText(name)).fetchSemanticsNodes().last()
        assertTrue(line.boundsInRoot.top >= 0f && line.boundsInRoot.bottom <= with(density) { h.toPx() }, "$name isn't in sight: ${line.boundsInRoot}")
        if (tv) assertTrue(focused()?.let { f -> f.boundsInRoot.contains(line.boundsInRoot.center) } == true, "$name hasn't the focus")
        assertTrue(onAllNodes(hasText(tr("On this device"))).fetchSemanticsNodes().isNotEmpty())
        shot("settings-found-${if (tv) "tv" else "window"}-read-pages")
    } }

    /** Android's harmless lines (Rebecca's) aren't faults; real ones are, and a crash is, though such a line is among its last ones. */
    @Test fun harmlessLinesAreNoFaults() = runComposeUiTest {
        val harmless = listOf(
            "01-01 12:00:58.849 W/m.streamlah.app(17916): Method void androidx.compose.runtime.snapshots.SnapshotStateListKt.clearImpl(androidx.compose.runtime.snapshots.SnapshotStateList) failed lock verification and will run slower.",
            "01-01 12:00:58.938 E/chromium(17916): [0101/120058.936535:ERROR:android_webview/browser/variations/variations_seed_loader.cc:36] Seed missing signature.")
        val real = listOf("01-01 12:00:59.000 E/AndroidRuntime(17916): java.lang.OutOfMemoryError: Failed to allocate", "01-01 12:00:59.100 E/chromium(17916): [ERROR:gpu_process_host.cc:1] GPU process crash")
        harmless.forEach { assertFalse(logFault(it), it) }
        real.forEach { assertTrue(logFault(it), it) }
        assertTrue(logFault((harmless + real).joinToString("\n")), "A crash with a harmless line in it")
        val s = open(tv = false, window = false, 420.dp, 900.dp) { SettingPage(Part.Logs, it) }
        (s.store.platform as P).logged = harmless
        onNodeWithText(tr("Look again")).performClick()
        waitUntil(timeoutMillis = 5000) { onAllNodesWithText(tr("Nothing went wrong lately")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, onAllNodesWithText("failed lock verification", substring = true).fetchSemanticsNodes().size, "The line is still there to read")
        val words = onNodeWithText(tr("Nothing went wrong lately")).fetchSemanticsNode().boundsInRoot
        assertTrue(onNodeWithText(tr("Look again")).fetchSemanticsNode().boundsInRoot.top >= words.bottom, "The buttons are over the words")
        shot("settings-logs-harmless")
        (s.store.platform as P).logged = harmless + real
        onNodeWithText(tr("Look again")).performClick()
        waitUntil(timeoutMillis = 5000) { onAllNodesWithText(tr("{1} of them say something went wrong", 2)).fetchSemanticsNodes().isNotEmpty() }
        shot("settings-logs-faults")
    }

    /** With a mouse: each page opened from a page beside the list (Navigation bar, Title page, Logs) opens there, with a way back to that page. */
    @Test fun innerPagesByMouse() = runComposeUiTest {
        val s = open(tv = false, window = true, 1280.dp, 800.dp) { SettingsScreen(it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        for ((page, line, inner) in listOf(Triple(Part.Appearance, tr("Navigation bar"), Part.Tabs), Triple(Part.Appearance, tr("Title page"), Part.TitlePage), Triple(Part.Advanced, tr("Logs"), Part.Logs))) {
            onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText(page.label)); settle()
            onAllNodesWithText(page.label)[0].performClick(); settle()
            assertEquals(page, s.nav.pane, "A click on ${page.word} didn't show it")
            // Appearance's lines that open a page are in its Home tab.
            if (page == Part.Appearance) { onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(tr("Home")) and hasClickAction()); settle(); onAllNodes(hasText(tr("Home")) and hasClickAction()).onLast().performMouseInput { moveTo(center); click(center) }; settle() }
            onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(line, substring = true)); settle()
            // Off the very edge, top or bottom, where a press slips off the line brought in.
            val high = onAllNodes(hasText(line, substring = true) and hasClickAction()).onLast().fetchSemanticsNode().boundsInRoot.top < 150f
            onAllNodes(hasScrollToNodeAction()).onLast().performMouseInput { moveTo(center); scroll(if (high) -15f else 3f) }; settle()
            onAllNodes(hasText(line, substring = true) and hasClickAction()).onLast().performClick(); settle()
            assertEquals(listOf(inner), s.nav.inner.toList(), "$line didn't open beside the list")
            assertTrue(s.nav.stack.isEmpty(), "$line opened over Settings")
            shot("settings-mouse-${inner.word}")
            onNodeWithContentDescription(tr("Back")).performClick(); settle()
            assertTrue(s.nav.inner.isEmpty(), "Back on $line didn't go back")
            assertEquals(page, s.nav.pane)
            onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(line, substring = true)); settle()
            onAllNodes(hasText(line, substring = true) and hasClickAction()).onLast().assertExists()
        }
    }

    /**
     * The whole app, as a computer's window: each page opened from a page of Settings (Navigation bar, Title page, Logs, IntroDB's key)
     * opens beside the list with a click, and with Enter, and its way back goes back to that page. It once closed as it opened: the
     * focus, back on the list's line, showed that line's page again.
     */
    @Test fun innerPagesInTheApp() = runComposeUiTest(testTimeout = LONG) {
        val s = open(tv = false, window = true, 1280.dp, 800.dp) { App(LocalStore.current) }
        waitUntil(timeoutMillis = 8000) { NavHolder.nav != null && s.store.entered }
        val nav = NavHolder.nav!!
        runOnIdle { nav.tab = Tab.Settings }; settle()
        data class Case(val page: Part, val line: String, val inner: Part, val tab: String? = null)
        for (c in listOf(Case(Part.Appearance, tr("Navigation bar"), Part.Tabs, tr("Home")), Case(Part.Appearance, tr("Title page"), Part.TitlePage, tr("Home")), Case(Part.Advanced, tr("Logs"), Part.Logs), Case(Part.Player, tr("IntroDB key"), Part.Services, tr("Skipping")))) {
            fun line() = onAllNodes(hasText(c.line, substring = true) and hasClickAction()).onLast()
            fun showPage() {
                onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText(c.page.label)); settle()
                onAllNodesWithText(c.page.label)[0].performMouseInput { moveTo(center); click(center) }; settle()
                assertEquals(c.page, nav.pane, "A click on ${c.page.word} didn't show it")
                c.tab?.let { t -> if (c.page == Part.Appearance) { onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(t) and hasClickAction()); settle() }; onAllNodes(hasText(t) and hasClickAction()).onLast().performMouseInput { moveTo(center); click(center) }; settle() }
                onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(c.line, substring = true)); settle()
            }
            // The mouse, on the line inside the page's margins (one at the very edge is brought in as it is pressed, and the press slips off it).
            showPage()
            // The wheel, a notch at a time, until the line is well inside the page: brought in, it may sit at its very top, under the page's own heading
            // and tabs, or at its bottom edge, however long the page is around it.
            val tall = onAllNodes(hasScrollToNodeAction()).onLast().fetchSemanticsNode().boundsInRoot
            repeat(12) { val y = line().fetchSemanticsNode().boundsInRoot.center.y
                val by = when { y < tall.top + tall.height * .3f -> -1f; y > tall.top + tall.height * .7f -> 1f; else -> return@repeat }
                onAllNodes(hasScrollToNodeAction()).onLast().performMouseInput { moveTo(center); scroll(by) }; settle() }
            line().performMouseInput { moveTo(center); click(center) }; settle()
            assertEquals(listOf(c.inner), nav.inner.toList(), "A click on ${c.line} didn't open it")
            assertTrue(nav.stack.isEmpty(), "${c.line} opened over Settings")
            onAllNodesWithContentDescription(tr("Back")).onLast().performMouseInput { moveTo(center); click(center) }; settle()
            assertTrue(nav.inner.isEmpty(), "Back from ${c.line} didn't go back"); assertEquals(c.page, nav.pane)
            // The keys: Enter on it, the focus into it; Escape, back.
            showPage()
            line().requestFocus(); settle()
            press(Key.Enter); settle()
            assertEquals(listOf(c.inner), nav.inner.toList(), "Enter on ${c.line} didn't open it")
            s.real.back(); settle()
            assertTrue(nav.inner.isEmpty(), "Escape from ${c.line} didn't go back"); assertEquals(c.page, nav.pane)
        }
    }

    @Test fun choiceKeepsLeftAndRight() = runComposeUiTest {
        val s = open(tv = false, window = true, 1280.dp, 800.dp) { SettingsScreen(it) }
        val edge = with(density) { (330.dp).toPx() }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        runOnIdle { s.nav.pane = Part.Downloads; s.nav.setting = Part.Downloads.label }
        settle(); press(Key.DirectionRight); settle()
        repeat(10) { if (onAllNodes(isFocused() and hasText(tr("At once"), substring = true)).fetchSemanticsNodes().isEmpty()) press(Key.DirectionDown) }
        onNode(isFocused()).assert(hasText(tr("At once"), substring = true))
        val was = s.store.prefs.downloadsAtOnce
        press(Key.DirectionRight); assertEquals(was + 1, s.store.prefs.downloadsAtOnce)
        press(Key.DirectionLeft); press(Key.DirectionLeft); assertEquals(was - 1, s.store.prefs.downloadsAtOnce)
        // Left on a choice changes it, never leaves the page; at its end, it stays there.
        repeat(4) { press(Key.DirectionLeft) }
        assertEquals(1, s.store.prefs.downloadsAtOnce)
        assertTrue((focused() ?: fail("lost")).boundsInRoot.left >= edge, "Left on a choice went to the list")
        // On an ordinary line, left goes to the list.
        press(Key.DirectionUp); press(Key.DirectionLeft)
        assertTrue((focused() ?: fail("lost")).boundsInRoot.left < edge, "Left on a line didn't go to the list")
    }

    /** Every page beside the list, whole, and the Player's tabs: pictures to look the whole of Settings over by (ALLPAGES=<folder>). */
    @Test fun allPagesPictures() {
        val dir = System.getenv("ALLPAGES") ?: return
        fun ComposeUiTest.save(name: String) { File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        runDesktopComposeUiTest(1280, 2600) {
            val s = open(tv = false, window = true, 1280.dp, 2600.dp) { n -> Box(Modifier.fillMaxSize()) { SettingsScreen(n); n.sheet?.let { SheetPanel(it, n, Modifier) } } }
            for (part in Part.entries) {
                runOnIdle { s.nav.inner.clear(); s.nav.paneScreen = null; s.nav.pane = part }; settle(); settle()
                save(part.name)
            }
            runOnIdle { s.nav.pane = Part.Player }; settle()
            for (tab in listOf("Streams", "Sound", "Subtitles", "Skipping")) {
                onAllNodesWithText(tr(tab)).fetchSemanticsNodes().let { if (it.isNotEmpty()) onAllNodesWithText(tr(tab))[0].performClick() }
                settle(); settle(); save("Player-$tab")
            }
            for (k in listOf(Kind.CloudStream to "Installed")) { runOnIdle { s.nav.paneScreen = k.second to Screen.Extensions(k.first) }; settle(); settle(); save(k.second) }
            // A service's key, as it opens from its card.
            runOnIdle { s.nav.paneScreen = null; s.nav.pane = Part.Services }; settle(); settle()
            onAllNodesWithText("TMDB")[0].performClick(); settle(); settle(); save("key-TMDB")
            onAllNodesWithText(tr("Close"))[0].performClick(); settle()
            // A choice of one, in its sheet.
            runOnIdle { s.nav.pane = Part.Appearance }; settle(); settle()
            onAllNodesWithText(tr("Theme"))[0].performClick(); settle(); settle(); save("sheet-Theme")
        }
        runDesktopComposeUiTest(390, 2400) {
            var page by mutableStateOf<Part?>(null)
            open(tv = false, window = false, 390.dp, 2400.dp) { n -> Box(Modifier.fillMaxSize()) { val p = page; if (p == null) SettingsScreen(n) else SettingPage(p, n); n.sheet?.let { SheetPanel(it, n, Modifier) } } }
            save("phone-list")
            for (part in listOf(Part.Trackers, Part.Backup, Part.Network, Part.Sync, Part.Downloads, Part.Appearance, Part.Services)) { runOnIdle { page = part }; settle(); settle(); save("phone-${part.name}") }
            onAllNodesWithText("TMDB")[0].performClick(); settle(); settle(); save("phone-key-TMDB")
            onAllNodesWithText(tr("Close"))[0].performClick(); settle()
            // A question, in its sheet.
            onAllNodesWithText(tr("Find online"))[0].performClick(); settle(); settle(); save("phone-sheet-online")
        }
    }

    /** Network's resolvers are tiles: in, the one in use has the focus; arrows go between them as they lie, OK chooses, Left from the first of a row goes to the list. */
    @Test fun networkTiles() = listOf(true, false).forEach { tv -> runComposeUiTest {
        val s = open(tv = tv, window = !tv, 1280.dp, 800.dp) { SettingsScreen(it) }
        val edge = with(density) { (330.dp).toPx() }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        runOnIdle { s.store.setPrefs { it.copy(dns = Resolver.Off) }; s.nav.pane = Part.Network; s.nav.setting = Part.Network.label }
        settle(); press(Key.DirectionRight); settle()
        fun on(text: String) = onNode(isFocused()).assert(hasText(text, substring = true))
        on(tr("The system's"))
        press(Key.DirectionRight); on("Cloudflare")
        press(Key.Enter); assertEquals(Resolver.Cloudflare, s.store.prefs.dns, "OK on a tile didn't choose it ($tv)")
        press(Key.DirectionDown); on("Quad9")
        press(Key.DirectionRight); on("OpenDNS")
        press(Key.Enter); assertEquals(Resolver.OpenDNS, s.store.prefs.dns, "OK on OpenDNS didn't choose it ($tv)")
        press(Key.DirectionDown); on(tr("Another address"))
        press(Key.Enter); settle(); assertEquals(Resolver.Custom, s.store.prefs.dns)
        // Its address under the tiles, and Up from the tiles to the test.
        onNodeWithText("https://…/dns-query").assertExists()
        press(Key.DirectionUp); press(Key.DirectionUp); press(Key.DirectionUp); on(tr("Test connection"))
        press(Key.DirectionDown); press(Key.DirectionLeft)
        assertTrue((focused() ?: fail("lost")).boundsInRoot.left >= edge, "Left between tiles went to the list ($tv)")
        repeat(2) { if (onAllNodes(isFocused() and hasText(tr("The system's"), substring = true)).fetchSemanticsNodes().isEmpty()) press(Key.DirectionLeft) }
        on(tr("The system's"))
        press(Key.DirectionLeft)
        assertTrue((focused() ?: fail("lost")).boundsInRoot.left < edge, "Left from a row's first tile didn't go to the list ($tv)")
        shot("network-${if (tv) "tv" else "computer"}")
    } }

    /** Home rows on a TV: OK picks a row up, Down carries it, OK puts it down; Up and Down are the page's own again after. */
    @Test fun homeRowsRemote() = runComposeUiTest {
        val s = open(tv = true, window = false, 1280.dp, 800.dp) { SettingPage(Part.HomeRows, it) }
        waitUntil(timeoutMillis = 5000) { focused() != null }
        settle()
        onNode(isFocused()).assert(hasText(tr("Friends here now"), substring = true))
        press(Key.Enter); settle()
        onNodeWithText(tr("Up and down to move it, OK to put it down")).assertExists()
        press(Key.DirectionDown); settle(); press(Key.Enter); settle()
        assertEquals(listOf(HomePart.Live, HomePart.Friends), s.store.prefs.homeOrder().take(2), "OK, Down, OK didn't move the first row down")
        onNode(isFocused()).assert(hasText(tr("Friends here now"), substring = true))
        press(Key.DirectionDown); settle()
        onNode(isFocused()).assert(hasText(tr("Keep watching"), substring = true))
        assertEquals(HomePart.Friends, s.store.prefs.homeOrder()[1], "Down moved a row after it was put down")
    }

}
