package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** The phone remote drawn (RemoteUi.kt): Play on and its questions, what plays there, the ring, and its Settings. Pictures: LOOKS=<folder>. */
@OptIn(ExperimentalTestApi::class)
class RemoteLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Said { val out = ArrayList<String>() }
    private val room = "ab".repeat(16); private val key = "$room/tv01"
    private fun store(where: String): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope); val tv = where == "tv"
        val p = object : Platform by real {
            override val isTv = tv; override val hasTouch = where == "phone"; override val hasWindow = where == "wide"; override val keyed get() = tv
            // An iPhone's notch: a page begins under it.
            override val topBar = if (where == "phone") 59.dp else 0.dp
            override val volumeKeys get() = where == "phone"
            override val deviceName = if (tv) "Android TV · Bravia" else "Pixel 9"
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit) = object : Socket { override fun send(text: String) {}; override fun close() {} }
        }
        return Store(p, scope).also { s -> runBlocking { s.start().join() }; s.setPrefs { it.copy(lookAsked = true) }; s.languagesChosen() }
    }
    private fun live(more: JsonObjectBuilder.() -> Unit = {}) = RemoteLive(key, true, buildJsonObject { put("t", "state"); put("s", "x"); put("name", "Living room TV"); put("tv", true); put("volume", .4); more() }, System.currentTimeMillis())
    private fun JsonObjectBuilder.plays(hush: Boolean = false) = put("play", buildJsonObject {
        put("dur", 1_430_000); put("going", true); put("wait", false); if (hush) put("hush", true) else { put("title", "Frieren: Beyond Journey's End"); put("line", "S1 E8  ·  Frieren the Slayer"); put("from", 0); put("i", 7); put("of", 28); putJsonArray("eps") { for (i in 1..28) add("Episode $i") } }
        putJsonArray("subs") { add(buildJsonObject { put("id", "1"); put("name", "English"); put("on", true) }) }; putJsonArray("audio") { for (x in listOf("Japanese", "English")) add(buildJsonObject { put("id", x); put("name", x) }) }
        putJsonArray("streams") { add("Server 1  ·  1080p"); add("Server 2  ·  720p") }; put("stream", 0) })
    private fun ask(hushed: Boolean = false) = Title("Reply 1988", "https://k/r", "src", null, null, "TvSeries", 2015).let { t -> RemoteAsk(Screen.Play(t, listOf(Episode("Pilot", 1, 1, "d", null, null, null)), 0, 0), PartyMedia(t.name, "Kisskh", t.url, token("d"), 2015, season = 1, episode = 1), hushed) }

    private fun shot(name: String, where: String = "phone", lang: String = "en", state: RemoteLive? = live(), more: ComposeUiTest.(Store, Nav) -> Unit = { _, _ -> }, content: @Composable (Store, Nav) -> Unit) = runComposeUiTest {
        try {
            val s = store(where); runBlocking { Lang.use(lang) }; val nav = Nav()
            if (where == "phone") { s.keepRemote(RemoteScreen(room, "me", newRemoteKey(), "Living room TV", true, 1)); s.keepRemote(RemoteScreen("cd".repeat(16), "me", newRemoteKey(), "MacBook", false, 2)); s.remote.take(key); if (state != null) s.remote.live[key] = state }
            val (w, h) = when (where) { "phone" -> 390.dp to 844.dp; "tv" -> 960.dp to 540.dp; else -> 1280.dp to 800.dp }
            setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides (where != "phone")) { Box(Modifier.size(w, h).background(Ink.base)) { content(s, nav) } } }
            waitForIdle(); more(s, nav); waitForIdle()
            System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "remote-$name-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        } finally { runBlocking { Lang.use("en") } }
    }
    private val langs = listOf("en", "ta", "zh")
    private fun told(numbered: Boolean = true) = remotePagesOf(buildJsonObject { put("title", "Frieren: Beyond Journey's End"); put("p", 0); put("several", true)
        putJsonArray("pages") { add(buildJsonObject { put("s", 1); put("r", "1–28") }); add(buildJsonObject { put("s", 2); put("r", "1–10") }) }
        putJsonArray("list") { for (i in 0..27) add(buildJsonObject { put("i", i); if (numbered) put("n", "${i + 1}"); put("s", 1); put("name", "The Hero's Party $i"); put("plot", "Frieren and the others come to a village where someone waits for them, and stay longer than they meant to."); put("score", 8.7); put("by", "Imdb"); if (i < 7) put("seen", 1) }) } })

    @Test fun playOn() { for (l in langs) {
        shot("pick", lang = l, more = { _, nav -> onNodeWithText("Living room TV").assertExists(); onNodeWithText("MacBook").assertExists(); onNodeWithText(tr("Open Streamlah on it first")).assertExists()
            onNodeWithText(tr("This phone")).performClick(); waitForIdle(); assertTrue(nav.stack.lastOrNull() is Screen.Play); assertNull(nav.remote) }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, remember { RemoteView.Pick(ask()) }, Modifier) } }
        shot("busy", lang = l, state = live { plays() }, more = { s, nav -> onNodeWithText("Living room TV").performClick(); waitForIdle(); onNodeWithText(tr("{1} is playing", "Living room TV")).assertExists(); onNodeWithText(tr("Replace it now")).assertExists(); onNodeWithText(tr("Play next, when it ends")).assertExists() }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, remember { RemoteView.Pick(ask()) }, Modifier) } }
        // One added with a code never plays what is private.
        shot("theirs", lang = l, more = { _, _ -> onNodeWithText("Living room TV").performClick(); waitForIdle(); onNodeWithText(tr("Not on this screen")).assertExists() }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, remember { RemoteView.Pick(ask(true)) }, Modifier) } }
    } }
    /** No TV or computer yet: this phone, and one line to add one, which goes to its Settings. */
    @Test fun playOnNone() { for (l in langs + "ar") shot("none", "wide", l, more = { _, nav ->
        onNodeWithText(tr("This phone")).assertExists(); onNodeWithText("Reply 1988").assertExists(); onNodeWithText(tr("With the code on its screen")).assertExists()
        onNodeWithText(tr("Add a TV or computer")).performClick(); waitForIdle(); assertNull(nav.remote) }) { _, nav -> Box(Modifier.size(390.dp, 700.dp)) { CompositionLocalProvider(LocalWide provides false) { RemoteDrawer(nav, remember { RemoteView.Pick(ask()) }, Modifier) } } } }
    @Test fun playingThere() { for (l in langs) {
        shot("playing", lang = l, state = live { plays(); put("next", "Reply 1988  ·  E1") }, more = { _, nav -> onNodeWithText(tr("Subtitles")).assertExists(); onNodeWithText(tr("Audio")).performClick(); waitForIdle(); assertEquals(listOf("Japanese", "English"), nav.sheet!!.actions.map { it.first }); nav.sheet = null }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
        shot("hush", lang = l, state = live { plays(true) }, more = { _, _ -> onNodeWithText(tr("Private title")).assertExists(); onNodeWithText(tr("Stop it there")).assertExists() }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
        shot("ring", lang = l, state = live { plays(); put("typing", "frie") }, more = { _, _ -> onNodeWithText(tr("Remote")).performClick(); waitForIdle(); mainClock.advanceTimeBy(600); onNodeWithContentDescription(tr("Up")).assertExists(); onNodeWithText(tr("OK")).assertExists(); onNodeWithText("frie").assertExists() }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
        shot("steps", lang = l, state = live { put("step", "Finding"); put("about", "Reply 1988  ·  E1") }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
        shot("missing", lang = l, state = live { put("step", "Missing"); put("about", "Reply 1988  ·  E1") }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
        shot("bar", lang = l, state = live { plays(); put("next", "Reply 1988  ·  E1") }, more = { _, _ -> onNodeWithTag("remote-bar").assertExists() }) { s, _ -> Box(Modifier.fillMaxSize().padding(top = 600.dp)) { RemoteBar(s.remote.now, Modifier) {} } }
    }
        shot("gone", state = null) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
    }
    /** The touchpad: a flick is one step, a longer swipe more, a tap OK, held Menu; it opens again with it. A screen of 1.5.1 has no Menu key. */
    @Test fun touchpad() {
        for (l in langs) shot("pad", lang = l, state = live { plays(); put("menu", true); put("typing", "frie") }, more = { s, _ ->
            onNodeWithText(tr("Touchpad")).performClick(); waitForIdle(); mainClock.advanceTimeBy(600); assertTrue(s.prefs.orders.remote.pad)
            onNodeWithText(tr("Swipe to move, tap for OK")).assertIsDisplayed(); onNodeWithContentDescription(tr("Menu")).assertIsDisplayed()
            val pad = onNodeWithTag("remote-pad"); val said = ArrayList<RemoteKey>(); s.remote.onPress = { said += it }
            fun did(vararg k: RemoteKey) { waitForIdle(); assertEquals(k.toList(), said.toList(), l); said.clear() }
            pad.performTouchInput { swipe(center, center + Offset(30.dp.toPx(), 0f), 80) }; did(RemoteKey.Right)
            pad.performTouchInput { swipe(center, center - Offset(0f, 30.dp.toPx()), 80) }; did(RemoteKey.Up)
            pad.performTouchInput { swipe(center, center - Offset(130.dp.toPx(), 0f), 200) }; did(RemoteKey.Left, RemoteKey.Left, RemoteKey.Left)
            pad.performTouchInput { swipe(center, center + Offset(4f, 80.dp.toPx()), 200) }; did(RemoteKey.Down, RemoteKey.Down)
            pad.performTouchInput { click() }; did(RemoteKey.Ok)
            pad.performTouchInput { longClick() }; did(RemoteKey.Menu)
        }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
        shot("pad-old", state = live(), more = { s, _ -> onNodeWithTag("remote-pad").assertDoesNotExist(); onNodeWithContentDescription("Menu").assertDoesNotExist()
            onNodeWithText("Touchpad").performClick(); waitForIdle(); val said = ArrayList<RemoteKey>(); s.remote.onPress = { said += it }
            onNodeWithTag("remote-pad").performTouchInput { longClick() }; waitForIdle(); assertTrue(said.isEmpty()) }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
        shot("pad-kept", state = live(), more = { _, _ -> onNodeWithTag("remote-pad").assertIsDisplayed() }) { s, nav -> remember { s.setPrefs { it.copy(orders = it.orders.copy(remote = RemoteFeel(pad = true))) } }; Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
    }
    /** The phone's volume keys are the screen's while its remote is open: not where turned off, nor for a screen whose volume can't be set. */
    @Test fun volumeKeys() {
        fun ComposeUiTest.press(k: Key) { onNodeWithTag("remote-page").performKeyInput { pressKey(k) }; waitForIdle() }
        fun page(name: String, state: RemoteLive?, feel: RemoteFeel = RemoteFeel(), more: ComposeUiTest.(Store) -> Unit) = shot(name, state = state, more = { s, _ -> mainClock.advanceTimeBy(1500); waitForIdle(); more(s) }) { s, nav ->
            remember { s.setPrefs { it.copy(orders = it.orders.copy(remote = feel)) } }; Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
        page("volume", live { plays() }) { s -> waitUntil(timeoutMillis = 5000) { press(Key.VolumeUp); s.remote.loud != null }; val v = s.remote.loud!!; assertTrue(v > .4f); press(Key.VolumeDown); assertEquals(v - .05f, s.remote.loud!!, .001f)
            onNodeWithContentDescription("Mute").performClick(); waitForIdle(); assertEquals(0f, s.remote.loud); onNodeWithContentDescription("Unmute").performClick(); waitForIdle(); assertEquals(v - .05f, s.remote.loud!!, .001f) }
        page("volume-off", live { plays() }, RemoteFeel(volumeKeys = false)) { s -> press(Key.VolumeUp); assertNull(s.remote.loud) }
        page("volume-fixed", RemoteLive(key, true, buildJsonObject { put("t", "state"); put("s", "x"); put("name", "Box"); put("tv", true) }, System.currentTimeMillis())) { s -> press(Key.VolumeUp); assertNull(s.remote.loud) }
    }
    /** What a phone's keys are sent as on a computer are the keys the app asks for, by Compose's own reading of the window's events. */
    @Test fun keysOfComputers() {
        val read = Class.forName("androidx.compose.ui.input.key.KeyEvent_desktopKt").getMethod("toComposeEvent", java.awt.event.KeyEvent::class.java); val d = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        for ((k, want) in listOf(RemoteKey.Up to Key.DirectionUp, RemoteKey.Down to Key.DirectionDown, RemoteKey.Left to Key.DirectionLeft, RemoteKey.Right to Key.DirectionRight, RemoteKey.Ok to Key.Enter, RemoteKey.Menu to Key.Menu)) {
            val e = java.awt.event.KeyEvent(java.awt.Label(), java.awt.event.KeyEvent.KEY_PRESSED, 1, 0, d.keyCodeOf(k)!!, java.awt.event.KeyEvent.CHAR_UNDEFINED)
            assertEquals(want, KeyEvent(read.invoke(null, e)).key, "$k")
        }
    }
    /** How the remote's keys feel, chosen on the phone; not on a TV or computer. */
    @Test fun feel() { for (l in langs) shot("feel", lang = l, more = { s, nav ->
        val list = onNode(hasScrollToNodeAction()); list.performScrollToNode(hasText(tr("Click as a key is pressed"))); onNodeWithText(tr("Click as a key is pressed")).performClick(); waitForIdle(); assertTrue(s.prefs.orders.remote.click)
        onNodeWithText(tr("Buzz as a key is pressed")).performClick(); waitForIdle(); nav.sheet!!.actions.first { it.first == tr("Firm") }.second(); nav.sheet = null; waitForIdle(); assertEquals(Buzz.Firm, s.prefs.orders.remote.buzz); onNodeWithText(tr("Firm")).assertExists()
        onNodeWithText(tr("Volume keys set the screen's volume")).performClick(); waitForIdle(); assertFalse(s.prefs.orders.remote.volumeKeys) }) { _, nav -> RemoteSettings(nav) } }
    /** The player's button: which device what plays goes to. On a phone its screens and casting; on a TV the phones, a remote's focus on the first that is open. */
    @Test fun moveOn() { for (l in langs) {
        var cast = 0
        shot("move", lang = l, more = { _, nav -> onNodeWithText("Living room TV").assertExists(); onNodeWithText(tr("This phone")).assertDoesNotExist(); onNodeWithText(tr("Cast or AirPlay")).performClick(); waitForIdle(); assertEquals(1, cast); assertNull(nav.remote) }) { _, nav -> if (nav.remote == null && cast == 0) nav.remote = RemoteView.Pick(ask(), true) { cast++ }; Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, remember { RemoteView.Pick(ask(), true) { cast++ } }, Modifier) } }
        cast = 0
        for (where in listOf("tv", "wide")) shot("move", where, l, more = { s, _ -> runOnIdle { s.remoteHost.allow(true) }; waitForIdle(); onNodeWithText(tr("Play on")).assertExists(); if (where == "tv") waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() } }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, remember { RemoteView.Pick(ask(), true, if (where == "tv") null else ({})) }, Modifier) } }
    } }
    /** "Carry on here?" on the phone, then how it goes, and no source for it. */
    @Test fun carryOn() { for (l in langs) {
        fun give(s: Store, hush: Boolean = false) = s.remote.give(RemoteTaking(key, "x", "Living room TV", if (hush) null else PartyMedia("Reply 1988", "Kisskh", "https://k/r", token("d"), 2015, season = 1, episode = 1), null, 1_102_000, 3_060_000, true, hush, 0))
        shot("take", lang = l, more = { _, _ -> onNodeWithText(tr("Carry on here?")).assertExists(); onNodeWithText(tr("Watch here")).assertExists(); onNodeWithText(tr("Not now")).assertExists() }) { s, nav -> remember { give(s) }; Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Take, Modifier) } }
        for (x in listOf(RemoteStep.Adding, RemoteStep.Missing)) shot("take-$x", lang = l, more = { s, _ -> runOnIdle { s.remote.taking!!.step = x }; waitForIdle(); onNodeWithText(if (x == RemoteStep.Adding) tr("Adding its extension here") else tr("No source here has it. It plays on there")).assertExists() }) { s, nav -> remember { give(s) }; Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Take, Modifier) } }
        shot("take-refused", lang = l, more = { s, nav -> onNodeWithText(tr("Not now")).performClick(); waitForIdle(); assertNull(s.remote.taking); assertNull(nav.remote) }) { s, nav -> remember { give(s, true); nav.remote = RemoteView.Take }; Box(Modifier.fillMaxSize()) { nav.remote?.let { RemoteDrawer(nav, it, Modifier) } } }
    } }
    /** The TV sign beside Play on a phone's title page, and not on a computer's. */
    @Test fun besidePlay() { for ((where, l) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "wide" to "en")) {
        val t = Title("Reply 1988", "https://k/r", "src", null, null, "TvSeries", 2015)
        shot("title", where, l, more = { _, nav -> val sign = onAllNodesWithContentDescription(tr("Play on a TV or computer")); sign.assertCountEquals(if (where == "phone") 1 else 0)
            if (where == "phone") sign[0].assertIsDisplayed() }) { _, nav -> val sc = remember { Screen.DetailsOf(t).also { it.details = Details(t, "A plot.", null, emptyList(), null, null, (1..5).map { n -> Episode("Part $n", 1, n, "d$n", null, null, null) }, emptyList()) } }; DetailsScreen(sc, nav) }
    } }
    /** A phone in a locked profile: its PIN on the TV, under the remote's focus; on the phone, that it is waited for. */
    @Test fun itsPin() { for (l in langs) {
        val p = Profile("markmark12", "Mark", pin = pinHash("markmark12", "1234"))
        val said = ArrayList<Boolean>()
        shot("pin", "tv", l, more = { s, _ -> runOnIdle { s.remoteHost.lock = RemoteLock(p) { said += it } }
            waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; onNodeWithText(tr("Enter the PIN for {1}", "Mark")).assertIsDisplayed() }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteLayer(nav, true) } }
        shot("pin-typed", "tv", l, more = { s, _ -> runOnIdle { s.remoteHost.lock = RemoteLock(p) { said += it; s.remoteHost.lock = null } }; waitForIdle()
            for (c in "1234") { onNodeWithText("$c").performClick(); waitForIdle() }; assertEquals(listOf(true), said) }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteLayer(nav, true) } }
        shot("locked", lang = l, state = live { put("step", "Locked"); put("about", "Reply 1988 S1 E1") }, more = { s, _ -> onNodeWithText(tr("Waiting for {1} to be unlocked there", s.profile.label)).assertIsDisplayed() }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
    } }
    /** On the TV: what a phone started, and what it chose next, its Play now under the remote's focus. */
    @Test fun onTheScreen() { for (l in langs) {
        val m = PartyMedia("Reply 1988", "Kisskh", "https://k/r", token("d"), 2015, season = 1, episode = 1); var moves: androidx.compose.ui.focus.FocusManager? = null
        shot("next", "tv", l, more = { s, _ -> s.remoteHost.next = RemoteWish(m, 0, false); waitForIdle(); onNodeWithText(tr("Play now")).assertExists(); waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused() and hasText(tr("Play now"))).fetchSemanticsNodes().isNotEmpty() }
            runOnIdle { moves!!.moveFocus(androidx.compose.ui.focus.FocusDirection.Right) }; waitForIdle(); onNodeWithText(tr("Not now")).assertIsFocused()
            onNodeWithText(tr("Not now")).performClick(); waitForIdle(); assertNull(s.remoteHost.next); s.remoteHost.next = RemoteWish(m, 0, false); waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() } }) { _, nav -> moves = androidx.compose.ui.platform.LocalFocusManager.current; Box(Modifier.fillMaxSize()) { RemoteLayer(nav, true) } }
        shot("nothing", "tv", l, more = { _, _ -> onNodeWithText(tr("Play now")).assertDoesNotExist() }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteLayer(nav, true) } }
    } }
    /** The episodes there: a list, cards or numbers, the choice kept for every show; one touched is played there. */
    @Test fun episodesThere() { for (l in langs) for (look in listOf(EpisodeLayout.List, EpisodeLayout.Cards, EpisodeLayout.Numbers)) {
        shot("episodes-${look.name}", lang = l, state = live { plays() }, more = { s, nav ->
            onNodeWithText(tr("Episodes")).performClick(); waitForIdle(); mainClock.advanceTimeBy(600)
            // Before it answers: the names it told of already.
            onNodeWithText("Episode 8").assertExists()
            runOnIdle { s.remote.heardEpisodes(told()) }; waitForIdle()
            onNodeWithText(look.label).performClick(); waitForIdle(); mainClock.advanceTimeBy(600)
            // Automatic shows as the list already.
            if (look != EpisodeLayout.List) assertEquals(look, s.prefs.posters.episodes)
            onNodeWithText(tr("Season {1}", 2)).assertExists()
            if (look == EpisodeLayout.Numbers) onNodeWithContentDescription(tr("Episode {1}", 8)).assertIsSelected() else onNodeWithText("The Hero's Party 7").assertIsDisplayed()
        }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
    }
        shot("episodes-pick", state = live { plays() }, more = { s, _ -> onNodeWithText("Episodes").performClick(); waitForIdle(); runOnIdle { s.remote.heardEpisodes(told()) }; waitForIdle(); mainClock.advanceTimeBy(600)
            onNodeWithText("The Hero's Party 8").performClick(); mainClock.advanceTimeBy(600); waitForIdle(); onNodeWithTag("remote-episodes").assertDoesNotExist() }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
    }
    /** Subtitle 1 and Subtitle 2, each with its own page, and Subtitle 1 translated for 2. */
    @Test fun subtitlesThere() { for (l in langs) {
        val state = live { plays() }.let { x -> RemoteLive(x.key, true, JsonObject(x.state + ("play" to JsonObject(x.play!! + buildJsonObject { put("by", "Google Translate"); putJsonArray("subs2") { for (n in listOf("English", "Korean", "Malay")) add(buildJsonObject { put("id", n); put("name", n) }) } }))), x.at) }
        fun ComposeUiTest.opened() { onNodeWithText(tr("Subtitles")).performClick(); waitForIdle(); mainClock.advanceTimeBy(600); onNodeWithText(tr("Subtitle 1")).assertIsDisplayed(); onNodeWithText(tr("Subtitle 2")).assertIsDisplayed() }
        shot("subtitles", lang = l, state = state, more = { _, _ -> opened(); onNodeWithText("English").assertExists() }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
        shot("subtitle-one", lang = l, state = state, more = { _, _ -> opened(); onNodeWithText(tr("Subtitle 1")).performClick(); waitForIdle(); onNodeWithText(tr("Off")).assertExists(); onNodeWithText("English").performClick(); waitForIdle(); onNodeWithText(tr("Subtitle 2")).assertIsDisplayed(); onNodeWithText(tr("Subtitle 1")).performClick() }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
        shot("subtitle-two", lang = l, state = state, more = { _, _ -> opened(); onNodeWithText(tr("Subtitle 2")).performClick(); waitForIdle(); onNodeWithText("Korean").assertDoesNotExist(); onNodeWithText(tr("Other languages")).performClick(); waitForIdle(); onNodeWithText("Korean").assertIsDisplayed(); onNodeWithText(tr("Already Subtitle 1")).assertExists(); onNodeWithText(tr("From {1} (Subtitle 1)", "English")).assertExists() }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteDrawer(nav, RemoteView.Page, Modifier) } }
    } }
    @Test fun settings() {
        // By hand, on a phone: under the notch, words in the empty box (not what looks like a code typed), and all six digits go in.
        shot("typed", more = { _, _ -> assertTrue(onNodeWithText("Phone remote").getUnclippedBoundsInRoot().top >= 59.dp)
            onNodeWithText("Type a code").assertExists(); val box = onNode(hasSetTextAction()); box.performScrollTo(); box.performTextInput("123456"); waitForIdle(); box.assertTextContains("123456") }) { _, nav -> RemoteSettings(nav) }
        // A screen that is open: pressed, its remote at once, no question between. The key at its end: called otherwise, or removed, asked about first.
        shot("pressed", more = { s, nav -> onNodeWithText("No screen is open now").assertDoesNotExist(); onNodeWithText("Living room TV").performClick(); waitForIdle(); assertNull(nav.sheet); assertEquals(RemoteView.Page, nav.remote); assertEquals(key, s.remote.on)
            nav.remote = null; onNodeWithContentDescription("More for Living room TV").performClick(); waitForIdle(); assertEquals("Living room TV", nav.sheet?.title); assertNull(nav.remote)
            nav.sheet!!.actions.first { it.first == "Rename" }.second(); assertEquals(room, nav.naming?.screen); nav.sheet!!.actions.first { it.first == "Remove" }.second(); assertEquals("Remove Living room TV?", nav.sheet?.title) }) { _, nav -> RemoteSettings(nav) }
        // Its menu, the question, and a new name for it.
        for (l in langs) { shot("menu", lang = l, more = { _, nav -> onNodeWithContentDescription(tr("More for {1}", "Living room TV")).performClick(); waitForIdle(); mainClock.advanceTimeBy(600); onNodeWithText(tr("Rename")).assertIsDisplayed() }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteSettings(nav); nav.sheet?.let { SheetPanel(it, nav, Modifier) } } }
            shot("remove", lang = l, more = { s, nav -> onNodeWithContentDescription(tr("More for {1}", "Living room TV")).performClick(); waitForIdle(); nav.sheet!!.actions.last().second(); waitForIdle(); mainClock.advanceTimeBy(600); onNodeWithText(tr("Keep it")).assertIsDisplayed() }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteSettings(nav); nav.sheet?.let { SheetPanel(it, nav, Modifier) } } }
            shot("rename", lang = l, more = { s, nav -> nav.naming = Naming(screen = room); waitForIdle(); mainClock.advanceTimeBy(600); onNode(hasSetTextAction() and hasText("Living room TV")).performTextReplacement("Den"); onNodeWithText(tr("Save")).performClick(); waitForIdle(); assertEquals("Den", s.saved.remotes[room]?.called) }) { _, nav -> Box(Modifier.fillMaxSize()) { RemoteSettings(nav); nav.naming?.let { NamePanel(it, nav, Modifier) } } } }
        for (l in langs) for (where in listOf("phone", "tv", "wide")) shot("settings", where, l, more = { s, _ -> if (where != "phone") { s.remoteHost.pair(); waitForIdle(); onNodeWithText(tr("Allow phones to control this screen")).assertExists() } else onNodeWithText("MacBook").assertExists() }) { _, nav -> RemoteSettings(nav) }
    }
}
