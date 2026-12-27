package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * The website browser drawn: a phone's glass dock at the bottom (the cross first among its keys), a computer's and a television's
 * glass bar along the top (the cross first, set apart), the shield's panel, a video found, and the first open's card while the
 * ad blockers' lists come. Pictures: LOOKS=<folder> ./gradlew :shared:jvmTest --tests '*SiteBrowserLooksTest*'
 */
@OptIn(ExperimentalTestApi::class)
class SiteBrowserLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val never = CompletableDeferred<String>()

    /** A page that is only drawn: what a platform's page would tell, told by the test. */
    private class Fake(start: String, private val lies: Boolean) : SiteView(start, false) {
        var backs = 0; var forwards = 0
        /** How many pages back it has; null: always one more. */
        var history: Int? = null
        /** What its site left; the agent it was told to ask as ([useAgent]), and the pages it went to. */
        var jar = emptyMap<String, String>(); var told: String? = null; val wentTo = mutableListOf<String>(); var reloads = 0; var closed = false
        override fun useAgent(agent: String) { told = agent }
        init { named("The Daily News: today's headlines"); loaded(true) }
        fun tell(u: String, by: String? = null) = asked(u, by)
        fun goTo(u: String) = went(u)
        fun press() = pressedPage()
        fun stop(k: BlockKind, h: String) = stopped(k, h)
        @Composable override fun Page(modifier: Modifier, toBar: () -> Unit) { Box(modifier.background(Color(0xFFF4F1EA))) }
        override fun focusPage() {}
        override fun back(): Boolean { val h = history; if (h != null && h <= 0) return false; if (h != null) history = h - 1; backs++; return true }
        override fun forward(): Boolean { forwards++; return true }
        override fun reload() { reloads++ }
        override fun go(url: String) { wentTo += url }
        override fun pause() {}
        override fun resume() {}
        override fun close() { closed = true }
        /** Its page plays a video ([PLAYING]); floated by [PIP], its inspector opened. */
        var plays = false; var pipped = 0; var inspected = 0
        /** The scripts run in it, in order. */
        val ran = java.util.Collections.synchronizedList(mutableListOf<String>())
        override suspend fun eval(script: String): String? = also { ran += script }.let { _ -> evalOf(script) }
        /** What its page says of its language ([PAGE_LANGUAGE]): its label and its words. */
        var language: Pair<String, String>? = null
        /** The page's own title as it is now, where the window was told another as it loaded (an iPhone's). */
        var pageTitle: String? = null
        private fun evalOf(script: String): String? = if (script == "document.title" && pageTitle != null) "\"$pageTitle\"" else if (script == PAGE_LANGUAGE) language?.let { (l, t) ->
            kotlinx.serialization.json.JsonPrimitive(kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive(l), kotlinx.serialization.json.JsonPrimitive(t))).toString()).toString() } else when (script) { PLAYING -> if (plays) "\"p\"" else "\"n\""; PIP -> { pipped++; "\"in\"" }; else -> null }
        override suspend fun cookies(url: String) = jar
        override suspend fun agent() = "test"
        override val above get() = lies
        override val inspects get() = true
        override fun inspect() { inspected++ }
    }

    /** The page a source's site is opened in ([Store.visitPage]), made by [siteView]; and what the platform was told it left. */
    private var made: Fake? = null
    private val passes = mutableListOf<Pair<String, Map<String, String>>>()
    private val forgotten = mutableListOf<String>()

    private fun store(where: String): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val tv = where == "tv"; val touch = where == "phone"
        val p = object : Platform by real {
            override val isTv = tv; override val hasTouch = touch; override val hasWindow = !tv && !touch
            override val keyed get() = tv
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            // The lists never come: the first open's card stays.
            override suspend fun fetch(url: String): String = never.await()
            override suspend fun siteView(url: String, popups: Boolean): SiteView = Fake(url, false).also { made = it }
            override fun passed(url: String, cookies: Map<String, String>, agent: String?) { passes += url to cookies }
            override suspend fun forgetSite(url: String) { forgotten += url }
        }
        return Store(p, scope).also { runBlocking { it.start().join() } }
    }
    private fun areaOf(where: String): Pair<Dp, Dp> = when (where) { "phone" -> 390.dp to 844.dp; "tv" -> 960.dp to 540.dp; else -> 1280.dp to 800.dp }

    private fun shot(name: String, where: String, lang: String, view: Fake?, checks: ComposeUiTest.(Store, Nav) -> Unit) = runComposeUiTest {
        try {
            val s = store(where)
            runBlocking { Lang.use(lang) }
            val nav = Nav()
            val site = Screen.Site("https://www.dailynews.example/home/index.html").also { it.view = view }
            nav.push(site)
            val (w, h) = areaOf(where)
            setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides (where != "phone")) {
                Box(Modifier.size(w, h).background(Ink.base)) { SiteBrowser(site, nav) }
            } }
            waitForIdle()
            mainClock.advanceTimeBy(800); waitForIdle()
            checks(s, nav)
            System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "browser-$name-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        } finally { runBlocking { Lang.use("en") } }
    }

    private fun ComposeUiTest.snap(name: String) = System.getenv("LOOKS")?.let { dir -> File(dir, "browser-$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
    private fun ComposeUiTest.bottomOf(said: String) = onNodeWithContentDescription(said).fetchSemanticsNode().boundsInRoot.bottom
    private fun ComposeUiTest.leftOf(said: String) = onNodeWithContentDescription(said).fetchSemanticsNode().boundsInRoot.left

    /**
     * A source's site in the Browser's own page (Lims, Discord): asked for as its extension asks, Back going back through its pages
     * before it closes, ⋮'s Clear cookies asked first, then said and the page loaded again; closed, its cookies go to the source.
     */
    @Test fun sourceVisit() {
        for (where in listOf("computer", "phone", "tv")) runComposeUiTest {
            made = null; passes.clear(); forgotten.clear()
            val s = store(where)
            val nav = Nav()
            val visit = SiteVisit("SourceAgent/1")
            val site = Screen.Site("https://reelfren.example/", visit = visit)
            nav.push(Screen.Me); nav.visiting = site
            val (w, h) = areaOf(where)
            setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides (where != "phone")) {
                Box(Modifier.size(w, h).background(Ink.base)) { if (nav.visiting === site) SiteBrowser(site, nav) }
            } }
            waitForIdle(); mainClock.advanceTimeBy(800); waitForIdle()
            val v = made ?: fail("no page made")
            assertEquals("SourceAgent/1", v.told, where); assertEquals(listOf("https://reelfren.example/"), v.wentTo, "loaded again as the source asks")
            // Back: a page back while it has one; at its first, out, its cookies to the source.
            v.history = 1
            onAllNodesWithContentDescription(tr("Back")).onFirst().performClick(); waitForIdle()
            assertEquals(1, v.backs); assertTrue(nav.visiting === site, "$where: still open after going back a page")
            onAllNodesWithContentDescription(tr("More")).onFirst().performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
            onNodeWithText(tr("Clear cookies")).performClick(); waitForIdle()
            val sheet = nav.sheet ?: fail("$where: not asked first")
            assertEquals(tr("Clear {1}'s cookies?", "reelfren.example"), sheet.title)
            sheet.actions.first { it.first == tr("Clear cookies") }.second(); nav.sheet = null; waitForIdle()
            assertEquals(listOf("https://reelfren.example/"), forgotten); assertEquals(listOf("https://reelfren.example/" to emptyMap<String, String>()), passes)
            assertEquals(tr("{1}'s cookies cleared", "reelfren.example"), s.notice); assertEquals(1, v.reloads)
            v.jar = mapOf("cf_clearance" to "ok")
            onAllNodesWithContentDescription(tr("Back")).onFirst().performClick(); waitForIdle(); mainClock.advanceTimeBy(300); waitForIdle()
            assertNull(nav.visiting, "$where: Back at its first page closes it"); assertEquals(listOf<Screen>(Screen.Me), nav.stack.toList(), "what it lay over stays")
            assertEquals(mapOf("cf_clearance" to "ok"), runBlocking { withTimeout(3000) { visit.done.await() } })
            assertEquals("https://reelfren.example/" to mapOf("cf_clearance" to "ok"), passes.last()); assertTrue(v.closed)
        }
    }

    /**
     * The ⋮ menu as each device has it: a computer's dropdown (Zoom's + leaves it open), a phone's sheet (its tiles; Bookmark keeps
     * it open), a television's panel (no Find, Copy or another browser). Picture in picture only while a video plays, floating the
     * page's own; Browser settings opens Settings › Browser, and Back comes back to the page.
     */
    @Test fun moreMenu() {
        for (where in listOf("computer", "phone", "tv")) for (lang in listOf("en", "ta")) {
            val v = Fake("https://www.dailynews.example/home/index.html", false)
            shot("more", where, lang, v) { s, nav ->
                fun open() { onAllNodesWithContentDescription(tr("More")).onFirst().performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle() }
                open()
                onNodeWithText(tr("Translate this page")).assertExists()
                onNodeWithText(tr("Browser settings")).assertExists()
                // No video plays: no Picture in picture.
                onNodeWithText(tr("Picture in picture")).assertDoesNotExist()
                when (where) {
                    "computer" -> {
                        onNodeWithText(keysOf(true, "F")).assertExists()
                        onNodeWithContentDescription(tr("Larger")).performClick(); waitForIdle()
                        onNodeWithText("110%").assertExists()
                        // Into the device's language at first (not subtitles' and books'), and another chosen from the line's own chip.
                        s.setPrefs { it.copy(translateTo = "th") }; waitForIdle()
                        assertEquals(deviceTranslateCode(s.platform.language) ?: Lang.code, browserTarget(s)); onNodeWithText(languageOfTranslation(s)).assertExists()
                        // The language's chip opens the languages beside the menu, the device's first; one pressed is the one.
                        onNodeWithContentDescription(tr("Translate pages into")).performClick(); waitForIdle(); mainClock.advanceTimeBy(300); waitForIdle()
                        onNodeWithText(tr("Your device's language")).assertExists()
                        onNodeWithText("日本語").performScrollTo().performClick(); waitForIdle()
                        assertEquals("ja", s.prefs.browser.translateTo); assertEquals("ja", browserTarget(s))
                        // Chosen, the page is translated into it at once (its words read), as Chrome's.
                        mainClock.advanceTimeBy(500); waitForIdle()
                        assertTrue(v.ran.any { "createTreeWalker" in it }, "a language chosen translates the page")
                        open(); onNodeWithText("日本語").assertExists()
                    }
                    "phone" -> {
                        onNodeWithText(tr("Share…")).assertExists()
                        onNodeWithContentDescription(tr("Bookmark")).performClick(); waitForIdle()
                        assertTrue(s.marked("https://www.dailynews.example/home/index.html"))
                        onNodeWithContentDescription(tr("Bookmarked")).assertExists()
                    }
                    else -> {
                        onNodeWithText(tr("Zoom")).assertExists()
                        onNodeWithText(tr("Find on the page")).assertDoesNotExist(); onNodeWithText(tr("Copy the address")).assertDoesNotExist()
                    }
                }
                snap("menu-$where-$lang")
                // A television's panel is longer than its screen (a remote's focus brings its lines into sight).
                onNodeWithText(tr("Browser settings")).also { if (where == "tv") it.performScrollTo() }.performClick(); waitForIdle()
                assertEquals(Part.Browser, (nav.stack.last() as Screen.Setting).page)
                nav.pop(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                assertTrue(nav.stack.last() is Screen.Site)
                // A video plays: Picture in picture floats it.
                v.plays = true; mainClock.advanceTimeBy(1600); waitForIdle()
                open()
                onNodeWithText(tr("Picture in picture")).performClick(); waitForIdle(); mainClock.advanceTimeBy(300); waitForIdle()
                assertEquals(1, v.pipped)
            }
        }
    }

    /** Add as a source goes by the page shown, not the one the tab opened on: a tab opened on a website that is a source, gone on to another site, offers that one; one turned off is offered again (a Discord user's YouTube). */
    @Test fun addSourceForThePageShown() {
        val v = Fake("https://www.dailynews.example/home/index.html", false)
        shot("add-source", "phone", "en", v) { s, nav ->
            runBlocking { s.keepServer(MediaServer("dn", ServerKind.Website, "Daily News", "https://www.dailynews.example/", site = SiteMap(works = true)), null) }; waitForIdle()
            fun open() { onAllNodesWithContentDescription(tr("More")).onLast().performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle() }
            open(); onNodeWithText(tr("Add as a source")).assertDoesNotExist()
            onNodeWithText(tr("Browser settings")).performClick(); waitForIdle(); nav.pop(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
            v.goTo("https://m.youtube.com/"); waitForIdle()
            open(); onNodeWithText(tr("Add as a source")).assertExists()
            // A website that is a source but turned off: offered again.
            onNodeWithText(tr("Browser settings")).performClick(); waitForIdle(); nav.pop(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
            runBlocking { s.keepServer(MediaServer("dn", ServerKind.Website, "Daily News", "https://www.dailynews.example/", site = SiteMap(works = true), off = true), null) }
            v.goTo("https://www.dailynews.example/home/index.html"); waitForIdle()
            open(); onNodeWithText(tr("Add as a source")).assertExists()
        }
    }

    /** Inspect: only where the person lets pages be inspected; ⋮ › Inspect and ⌘⌥I open its inspector, ⌘⌥P floats the video playing. */
    @Test fun inspectAndPip() {
        val v = Fake("https://www.dailynews.example/home/index.html", false)
        shot("inspect", "computer", "en", v) { s, _ ->
            onAllNodesWithContentDescription(tr("More")).onFirst().performClick(); waitForIdle()
            onNodeWithText(tr("Inspect")).assertDoesNotExist()
            BrowserKeys.press(KeyPress("inspect")); waitForIdle(); assertEquals(0, v.inspected)
            BrowserKeys.press(KeyPress("pip")); waitForIdle(); assertEquals(0, v.pipped)
            s.setPrefs { it.copy(browser = it.browser.copy(inspect = true)) }; waitForIdle()
            onNodeWithText(tr("Inspect")).performClick(); waitForIdle()
            assertEquals(1, v.inspected)
            BrowserKeys.press(KeyPress("inspect")); waitForIdle(); assertEquals(2, v.inspected)
            v.plays = true; mainClock.advanceTimeBy(1600); waitForIdle()
            BrowserKeys.press(KeyPress("pip")); waitForIdle(); mainClock.advanceTimeBy(300); waitForIdle()
            assertEquals(1, v.pipped)
        }
    }

    /** A phone's dock: at the bottom, the address above its keys, the cross the first of them; Forward goes forward. */
    @Test fun phoneDock() {
        for (lang in listOf("en", "ta", "zh")) {
            val v = Fake("https://www.dailynews.example/home/index.html", false)
            repeat(41) { v.stop(BlockKind.Request, "ads.example") }
            shot("dock", "phone", lang, v) { _, _ ->
                val close = bottomOf(tr("Close"))
                assertTrue(close > 700f, "the dock is at the bottom: $close")
                assertTrue(leftOf(tr("Close")) < leftOf(tr("Back")), "the cross comes first")
                assertTrue(onNodeWithContentDescription(tr("{1} ads blocked", 41)).fetchSemanticsNode().boundsInRoot.bottom < close)
                onNodeWithText("dailynews.example").assertExists()
                onNodeWithContentDescription(tr("Go forward")).performClick(); waitForIdle()
                assertEquals(1, v.forwards)
            }
        }
    }

    /** A computer's and a television's bar: along the top, the cross first and the address in the middle. */
    @Test fun topBar() {
        for (where in listOf("computer", "tv")) {
            val v = Fake("https://www.dailynews.example/home/index.html", where == "computer")
            repeat(7) { v.stop(BlockKind.Request, "ads.example") }
            shot("bar", where, "en", v) { _, _ ->
                assertTrue(bottomOf(tr("Close")) < 100f)
                assertTrue(leftOf(tr("Close")) < leftOf(tr("Back")) && leftOf(tr("Back")) < leftOf(tr("Go forward")))
                onNodeWithText(tr("{1} ads blocked", 7)).assertExists()
            }
        }
    }

    /** The shield's panel: what was stopped by kind, the lists, pop-ups let through; Back (here Close) puts it away. */
    @Test fun shieldPanel() {
        for ((where, lang) in listOf("phone" to "en", "computer" to "en", "phone" to "ta")) {
            val v = Fake("https://www.dailynews.example/home/index.html", where == "computer")
            repeat(12) { v.stop(BlockKind.Request, "ads.example") }; v.stop(BlockKind.Popup, "pop.example")
            shot("shield", where, lang, v) { _, _ ->
                onNodeWithContentDescription(tr("{1} ads blocked", 13)).performClick(); waitForIdle()
                onNodeWithText(tr("{1} ad requests", 12)).assertExists()
                onNodeWithText(tr("{1} pop-up", 1)).assertExists()
                onNodeWithText(tr("Allow this site's pop-ups")).assertExists()
            }
        }
    }

    /** Only a website added as a source keeps its pages from sending themselves elsewhere, from the moment it is added; any other site's don't. */
    @Test fun strictOnlyForSources() {
        StrictSites.now = emptySet()
        try {
            shot("strict", "phone", "en", Fake("https://www.dailynews.example/", false)) { s, _ ->
                assertFalse(StrictSites.on("https://www.dailynews.example/")); assertFalse(StrictSites.on(null))
                runBlocking { s.keepServer(MediaServer("w1", ServerKind.Website, "Films", "https://www.films.example/", site = SiteMap()), "") }
                waitForIdle()
                assertTrue(StrictSites.on("https://films.example/watch/1")); assertFalse(StrictSites.on("https://www.dailynews.example/"))
            }
            assertTrue("['films.example']" in AdShield.script("", false)); assertFalse("var strict" in AdShield.script("", true))
            System.getenv("SCRIPT")?.let { File(it).writeText(AdShield.script(DesktopSiteView.TELL, false, setOf("localhost"))) }
        } finally { StrictSites.now = emptySet() }
    }

    /** A source's site throws ads at each press: its windows are only said, an ordinary site's can be opened. */
    @Test fun popupOnASource() {
        val v = Fake("https://films.example/watch/1", false); val b = Blocked(BlockKind.Popup, "pop.example", "https://pop.example/")
        try {
            StrictSites.now = setOf("films.example"); assertFalse(v.offersAnyway(b)); assertTrue(v.offersAnyway(b.copy(kind = BlockKind.Jump)))
            StrictSites.now = emptySet(); assertTrue(v.offersAnyway(b)); assertFalse(v.offersAnyway(b.copy(url = null)))
        } finally { StrictSites.now = emptySet() }
    }

    /** A page's jump stopped: said with Open anyway, which goes to all of its address, a server on the ad lists' too; put away by itself,
     *  and an ad request stopped meanwhile or later neither keeps it nor brings it back. So is a window an ordinary site opens, but an ad's; a source's has no such key (popupOnASource). */
    @Test fun jumpOpenedAnyway() {
        val to = "https://shop.example/a?b=c"
        for ((where, lang) in listOf("phone" to "en", "computer" to "en", "tv" to "en", "phone" to "ta", "computer" to "ta", "phone" to "zh")) {
            val v = Fake("https://www.dailynews.example/home/index.html", where == "computer")
            shot("jump", where, lang, v) { _, _ ->
                fun settle(ms: Long = 600) { waitForIdle(); mainClock.advanceTimeBy(ms); waitForIdle() }
                val open = tr("Open anyway")
                v.stoppedAt(BlockKind.Popup, "https://click.doubleclick.net/x"); settle(); onNodeWithText(open).assertDoesNotExist()
                v.stoppedAt(BlockKind.Popup, "https://pop.example/"); settle(); onNodeWithText(tr("Blocked a pop-up to {1}", "pop.example")).assertIsDisplayed(); onNodeWithText(open).assertIsDisplayed()
                snap("popup-shown-$where-$lang")
                v.stoppedAt(BlockKind.Jump, to); settle()
                onNodeWithText(tr("Stopped a jump to {1}", "shop.example")).assertIsDisplayed()
                snap("jump-shown-$where-$lang")
                v.stop(BlockKind.Request, "ads.example"); settle(16_000); onNodeWithText(open).assertDoesNotExist()
                v.stop(BlockKind.Request, "ads.example"); settle(); onNodeWithText(open).assertDoesNotExist()
                v.stoppedAt(BlockKind.Jump, to); settle()
                if (where == "tv") {
                    // From the bar's Downloads key, beneath which it hangs.
                    onNodeWithContentDescription(tr("Downloads")).requestFocus(); settle(50)
                    onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; settle(300)
                    onNodeWithText(open).assertIsFocused()
                    onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionCenter) }
                } else onNodeWithText(open).performClick()
                settle()
                assertEquals(listOf(to), v.wentTo.toList()); onNodeWithText(open).assertDoesNotExist()
                assertFalse(FilterLists.offOn(to))
            }
        }
        val ad = "https://click.doubleclick.net/x"
        assertTrue(AdShield.blocks("click.doubleclick.net"))
        try { Fake("https://news.example/", false).let { it.openAnyway(ad); assertEquals(listOf(ad), it.wentTo.toList()) }; assertTrue(FilterLists.offOn(ad)); assertFalse(FilterLists.offOn("https://news.example/")) }
        finally { FilterLists.passed = emptySet() }
    }

    /**
     * A video the page played: offered over the page, above the dock on a phone, beneath the bar's Downloads key on a computer (the
     * bar one row, the page its whole size); the key there before anything downloads, and while it does it says how many; offered
     * again with Downloaded before said; the key's drawer says when nothing is downloading.
     */
    @Test fun videoFound() {
        for (where in listOf("phone", "computer")) {
            val v = Fake("https://www.dailynews.example/home/index.html", false)
            val video = "https://cdn.example/v/1080/master.m3u8"
            v.tell(video)
            shot("video", where, "en", v) { s, _ ->
                onNodeWithText(tr("Video found")).assertExists()
                onNodeWithContentDescription(tr("Download")).assertExists()
                val play = onNodeWithText(tr("Play in Streamlah")).fetchSemanticsNode().boundsInRoot
                if (where == "phone") assertTrue(play.bottom < bottomOf(tr("Close")), "above the dock")
                else {
                    val key = onNodeWithContentDescription(tr("This page has a video to download")).fetchSemanticsNode().boundsInRoot
                    val card = onNodeWithText(tr("Video found")).fetchSemanticsNode().boundsInRoot
                    assertTrue(card.top > key.bottom && card.top < key.bottom + 120f && play.right <= key.right && play.left > key.right - 340f, "beneath the key: $card, $play, the key $key")
                    assertEquals(bottomOf(tr("Close")), bottomOf(tr("Reload")), "one bar")
                    onNodeWithContentDescription(tr("This page has a video to download")).performClick(); waitForIdle()
                    onNodeWithText(tr("Nothing is downloading")).assertExists()
                    // A click on the page, outside it: the drawer closes.
                    v.press(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                    onNodeWithText(tr("Nothing is downloading")).assertDoesNotExist()
                    onNodeWithContentDescription(tr("This page has a video to download")).performClick(); waitForIdle()
                    onNodeWithContentDescription(tr("This page has a video to download")).performClick(); waitForIdle()
                }
                if (where == "phone") onNodeWithContentDescription(tr("This page has a video to download")).assertExists()
                // Put away, it comes back from the Downloads key (marked while the page has it), as long as the page has it.
                onAllNodesWithContentDescription(tr("Stay here")).onFirst().performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                onNodeWithText(tr("Video found")).assertDoesNotExist()
                onNodeWithContentDescription(tr("This page has a video to download")).performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                onNodeWithText(tr("Video found")).assertExists()
                s.downloads.add(directTitle(video, "News"), listOf(Episode("News", null, null, video, null, null, null)), true, null, 0)
                waitForIdle()
                onNodeWithContentDescription(tr("Downloading {1}", "News")).assertExists()
                onNodeWithText(tr("Downloaded before as a video")).assertExists()
            }
        }
    }

    /** A player's three lists, asked of a real server that lets in only the player's own site: the master is what plays, asked for as the page did (MR. HUMAN: "it keeps loading"). */
    @Test fun wholeVideoPlays() = kotlinx.coroutines.runBlocking<Unit> {
        val refused = java.util.Collections.synchronizedList(mutableListOf<String>())
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            val by = x.requestHeaders.getFirst("Referer"); val body = when (x.requestURI.path) {
                "/s/master.m3u8" -> "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",URI=\"a.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=9,AUDIO=\"a\"\nv.m3u8\n"
                else -> "#EXTM3U\n#EXTINF:4,\n1.ts\n"
            }.encodeToByteArray()
            if (by != "https://player.example/abc123") { refused += x.requestURI.path; x.sendResponseHeaders(403, -1) } else { x.sendResponseHeaders(200, body.size.toLong()); x.responseBody.write(body) }
            x.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}/s/"
            val v = Fake("https://films.example/film/1", false)
            for (f in listOf("master", "v", "a")) v.tell("$base$f.m3u8", "https://player.example/abc123")
            v.readLists(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
            assertEquals(emptyList(), refused.toList()); assertEquals(emptyList(), v.whole.unread(v.videos))
            assertEquals("${base}master.m3u8", v.whole.newest(v.videos)); assertEquals(1, v.whole.all(v.videos).size)
            val c = v.caught(v.wholeOf("${base}a.m3u8"))
            assertEquals("${base}master.m3u8" to "https://player.example/abc123", c.url to c.headers["Referer"])
        } finally { server.stop(0) }
    }

    /** A site's own Download pressed: its file's card comes though videos found aren't offered by themselves, and again after it was put away; a ZIP isn't offered; a stopped pop-up to a video is. */
    @Test fun fileLinkOffered() {
        val v = Fake("https://www.dailynews.example/home/index.html", false)
        fun ComposeUiTest.settle() { waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle() }
        shot("file-link", "phone", "en", v) { s, _ ->
            s.setPrefs { it.copy(browser = it.browser.copy(offerVideos = false)) }; settle()
            assertFalse(v.fileAt("https://files.example/get?id=9", "application/zip", "a.zip")); settle()
            onNodeWithText(tr("Video found")).assertDoesNotExist()
            repeat(2) {
                assertTrue(v.fileAt("https://files.example/get?id=1", "application/octet-stream", "Film.mkv")); settle()
                onNodeWithText(tr("Video found")).assertExists()
                onNodeWithContentDescription(tr("Stay here")).performClick(); settle()
                onNodeWithText(tr("Video found")).assertDoesNotExist()
            }
            v.fileAt("https://files.example/get?id=2", "audio/mpeg", null); settle()
            onNodeWithText(tr("Song found")).assertExists()
            v.stoppedAt(BlockKind.Popup, "https://cdn.example/f/film.mp4"); settle()
            onNodeWithText(tr("Video found")).assertExists(); assertEquals(0, v.blocked.size)
            // Another page: no longer offered there.
            v.goTo("https://www.dailynews.example/other"); settle(); onNodeWithText(tr("Video found")).assertDoesNotExist()
            v.stoppedAt(BlockKind.Popup, "https://ads.example/win"); assertEquals("ads.example", v.blocked.single().host)
        }
        assertEquals(listOf(null, "MKV", "MP4", "HLS", null), listOf("https://files.example/get?id=1.5", "https://f.example/a/film.mkv?x=1", "https://t.example/x.mp4/?v=1", "https://c.example/m.m3u8", "https://files.example").map(::fileTag))
        assertEquals(null, songFile("https://doubleclick.net/a.mp4", "video/mp4", "a.mp4"))
        assertEquals(false, songFile("https://files.example/x", "application/vnd.apple.mpegurl", null))
    }

    /** YouTube goes from video to video without loading a page, so an iPhone's window still says the title it loaded with: the video is called as its page says it now, not "YouTube". */
    @Test fun youTubeNamedByItsPage() = shot("youtube-name", "phone", "en", Fake("https://m.youtube.com/watch?v=kJQP7kiw5Fk", false).also { it.named("YouTube"); it.pageTitle = "Despacito - YouTube" }) { _, _ ->
        mainClock.advanceTimeBy(4000); waitForIdle()
        onAllNodesWithText("Despacito", substring = true).onFirst().assertExists()
    }

    /** The card pressed with the Downloads key's drawer open, as a finger does (down, a while, up): the press is the card's, not one outside the drawer that takes both away before it lifts. */
    @Test fun cardPressedBesideTheDrawer() {
        for (where in listOf("phone", "computer")) for (offers in listOf(false, true)) {
            fun ComposeUiTest.settle() { waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle() }
            fun ComposeUiTest.finger(said: String) {
                val n = onNodeWithContentDescription(said); n.performTouchInput { down(center) }; waitForIdle(); mainClock.advanceTimeBy(90); waitForIdle()
                onRoot().performTouchInput { up() }; settle()
            }
            // YouTube's: Download goes to its list.
            shot("card-drawer", where, "en", Fake("https://www.youtube.com/watch?v=kJQP7kiw5Fk", false)) { s, _ ->
                s.setPrefs { it.copy(browser = it.browser.copy(offerVideos = offers)) }; mainClock.advanceTimeBy(2000); settle()
                onNodeWithContentDescription(tr("This page has a video to download")).performClick(); settle()
                finger(tr("Download"))
                onNodeWithText(tr("Audio only")).assertExists("$where, offers $offers")
                // On a phone the drawer steps aside for the list (they didn't fit, its Download squashed), and is back with what was begun.
                if (where == "phone") {
                    onNodeWithText(tr("See what is downloaded")).assertDoesNotExist()
                    onNodeWithText(tr("Audio only")).performClick(); settle(); onNode(downloadButton).performClick(); settle()
                    onNodeWithText(tr("See what is downloaded")).assertExists()
                    assertEquals(1, s.downloads.all.size)
                }
            }
            // Any other's: begun at once, the drawer there to show it.
            val video = "https://cdn.example/v/1080/master.m3u8"
            shot("card-drawer", where, "en", Fake("https://www.dailynews.example/home/index.html", false).also { it.tell(video) }) { s, _ ->
                s.setPrefs { it.copy(browser = it.browser.copy(offerVideos = offers)) }; settle()
                onNodeWithContentDescription(tr("This page has a video to download")).performClick(); settle()
                finger(tr("Download"))
                assertEquals(1, s.downloads.all.size, "$where, offers $offers")
                onNodeWithText(tr("See what is downloaded")).assertExists()
            }
        }
    }

    /** Offer videos found off (Settings › Browser): no card as it is found, the Downloads key marked; pressed, the card with its drawer; closed, both go. */
    @Test fun videoOfferedOnlyFromTheKey() {
        for (where in listOf("phone", "computer")) {
            val v = Fake("https://www.dailynews.example/home/index.html", false)
            v.tell("https://cdn.example/v/1080/master.m3u8")
            shot("video-key", where, "en", v) { s, _ ->
                s.setPrefs { it.copy(browser = it.browser.copy(offerVideos = false)) }; waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                onNodeWithText(tr("Video found")).assertDoesNotExist()
                onNodeWithContentDescription(tr("This page has a video to download")).performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                onNodeWithText(tr("Video found")).assertExists()
                onNodeWithText(tr("Nothing is downloading")).assertExists()
                onNodeWithContentDescription(tr("This page has a video to download")).performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                onNodeWithText(tr("Video found")).assertDoesNotExist()
                // Turned on again: offered as before.
                s.setPrefs { it.copy(browser = it.browser.copy(offerVideos = true)) }; waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                onNodeWithText(tr("Video found")).assertExists()
            }
        }
    }

    /** A video under DRM (VdoCipher's, a course site's): said protected, with neither Play nor Download, only Stay here. */
    @Test fun lockedVideo() {
        assertTrue(lockedVideo("https://cdn03.vdocipher.com/media/EGWd0sKSTVSIA/06b9414a/track.mp4"))
        assertFalse(lockedVideo("https://notvdocipher.com/a.mp4"))
        assertTrue(lockedVideo("https://fetch8.flixcloud.cc/_v8/qNpdsTDD76K9kXI6cLyExK8yyx5wXyiuzikTKEHH1mwzOivhh8yFNOgT/master.m3u8"))
        assertFalse(lockedVideo("https://cdn.example/v/1080/master.m3u8"))
        for (where in listOf("phone", "computer")) for (lang in listOf("en", "ta")) {
            val v = Fake("https://content.course.example/lesson/1", false)
            v.tell("https://cdn03.vdocipher.com/media/EGWd0sKSTVSIA/06b9414a/track.mp4")
            shot("locked", where, lang, v) { _, _ ->
                onNodeWithText(tr("This video is protected and can't be downloaded")).assertExists()
                onNodeWithText(tr("Play in Streamlah")).assertDoesNotExist()
                onNodeWithContentDescription(tr("Download")).assertDoesNotExist()
                onNodeWithContentDescription(tr("This page has a video to download")).assertDoesNotExist()
                if (lang == "en") {
                    onAllNodesWithContentDescription(tr("Stay here")).onFirst().performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                    onNodeWithText(tr("This video is protected and can't be downloaded")).assertDoesNotExist()
                }
            }
        }
    }

    /**
     * A YouTube video's own page: offered (YouTube plays no address to catch); Download lists Audio only, then its sizes, in the card, Back to it;
     * offered again when the page is come back to, what was kept of it said; a sound kept goes in Music's YouTube playlist.
     */
    @Test fun youTubeDownload() {
        val u = "https://www.youtube.com/watch?v=kJQP7kiw5Fk"
        val v = Fake(u, false)
        shot("youtube", "computer", "en", v) { s, _ ->
            mainClock.advanceTimeBy(2000); waitForIdle()
            onNodeWithText(tr("Play in Streamlah")).assertExists()
            onNodeWithContentDescription(tr("Download")).performClick(); waitForIdle()
            // One list: Audio only (into Music) first, staying there as the sizes come in under it; one Download.
            onNodeWithText(tr("Audio only")).assertExists(); onNodeWithText(tr("Into Music")).assertExists()
            val audio = onNodeWithText(tr("Audio only")).fetchSemanticsNode().boundsInRoot
            onAllNodesWithText(tr("Asking for its streams")).fetchSemanticsNodes().firstOrNull()?.let { assertTrue(it.boundsInRoot.top > audio.top) }
            onNodeWithText(tr("Picture and sound")).assertDoesNotExist()
            snap("youtube-list")
            onNodeWithText(tr("Audio only")).performClick(); waitForIdle()
            onNode(downloadButton).assertExists()
            onAllNodesWithContentDescription(tr("Back")).onLast().performClick(); waitForIdle()
            onNodeWithText(tr("Play in Streamlah")).assertExists()
            s.downloads.addSongs(listOf(Song("kJQP7kiw5Fk", "Despacito", YouTubeSound.SOURCE, keepable = true))); waitForIdle()
            onNodeWithText(tr("Downloaded before as music")).assertExists()
            // Another video, then back to this one: offered again, what was kept of it said.
            v.went("https://www.youtube.com/watch?v=dQw4w9WgXcQ"); mainClock.advanceTimeBy(2000); waitForIdle()
            onNodeWithText(tr("Downloaded before as music")).assertDoesNotExist()
            // (The card waits for the video's name and picture: YouTube's page gives its name a moment later.)
            v.went(u); mainClock.advanceTimeBy(3500); waitForIdle()
            onNodeWithText(tr("Downloaded before as music")).assertExists()
            s.music.keptFromYouTube(Song("kJQP7kiw5Fk", "Despacito", YouTubeSound.SOURCE, keepable = true)); s.music.keptFromYouTube(Song("dQw4w9WgXcQ", "Never", YouTubeSound.SOURCE, keepable = true))
            assertEquals(listOf("kJQP7kiw5Fk", "dQw4w9WgXcQ"), s.music.saved.lists.single { it.id == YOUTUBE_LIST }.songs.map { it.id })
        }
    }

    /** A phone's ⋮ drawer: above the dock (the address in sight), pulled up to the screen's height, a short pull down springing back, a long one closing it. */
    @Test fun phoneDrawer() {
        val v = Fake("https://www.dailynews.example/home/index.html", false)
        shot("drawer", "phone", "en", v) { _, _ ->
            onAllNodesWithContentDescription(tr("More")).onLast().performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
            val dockTop = onAllNodesWithContentDescription(tr("More")).onLast().fetchSemanticsNode().boundsInRoot.top
            val sheet = onNodeWithText(tr("Share…")).fetchSemanticsNode().boundsInRoot
            assertTrue(sheet.bottom < dockTop, "the drawer is above the dock")
            val lowWas = onNodeWithText(tr("Downloads")).fetchSemanticsNode().boundsInRoot.top
            val restTop = onNodeWithText(tr("Share…")).fetchSemanticsNode().boundsInRoot.top
            // Up, the finger held: it follows the finger, a little at a time, not at once.
            onNodeWithText(tr("Share…")).performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, -60f)); moveBy(androidx.compose.ui.geometry.Offset(0f, -60f)) }; waitForIdle()
            val held = onNodeWithText(tr("Share…")).fetchSemanticsNode().boundsInRoot.top
            assertTrue(held < restTop - 60f && held > restTop - 200f, "held, it follows the finger ($held from $restTop)")
            // Let go high: the screen's height.
            onNodeWithText(tr("Share…")).performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(0f, -300f)); up() }; waitForIdle(); mainClock.advanceTimeBy(1000); waitForIdle()
            val highest = onNodeWithText(tr("Downloads")).fetchSemanticsNode().boundsInRoot.top
            assertTrue(highest < lowWas, "pulled up, it rises")
            snap("drawer-tall")
            // A little way down: back where it was.
            onNodeWithText(tr("Share…")).performTouchInput { swipeDown(centerY, centerY + 60f, 300) }; waitForIdle(); mainClock.advanceTimeBy(1000); waitForIdle()
            assertEquals(highest, onNodeWithText(tr("Downloads")).fetchSemanticsNode().boundsInRoot.top, 2f, "a short pull: the screen's height still")
            // Far down in one go: closed, going on down from where it was let go (never up again first), behind the dock.
            onNodeWithText(tr("Share…")).performTouchInput { swipeDown(centerY, centerY + 1500f, 400) }; waitForIdle()
            var lowest = Float.MIN_VALUE
            for (i in 0 until 12) { mainClock.advanceTimeBy(40); waitForIdle(); onAllNodesWithText(tr("Share…")).fetchSemanticsNodes().firstOrNull()?.let { n -> val y = n.boundsInRoot.top; assertTrue(y >= lowest - 1f, "it goes on down, not up again ($y after $lowest)"); lowest = y } }
            mainClock.advanceTimeBy(1000); waitForIdle()
            onNodeWithText(tr("Share…")).assertDoesNotExist()
            // Opened again: where it rests.
            onAllNodesWithContentDescription(tr("More")).onLast().performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
            assertTrue(onNodeWithText(tr("Share…")).fetchSemanticsNode().boundsInRoot.bottom < dockTop)
            assertEquals(restTop, onNodeWithText(tr("Share…")).fetchSemanticsNode().boundsInRoot.top, 2f, "opened again: where it rests")
        }
    }

    /** A page in another language: what it is in, told by its label or its letters. */
    @Test fun pageLanguages() {
        assertEquals("ja", pageLanguage("ja", "年末の帰省ラッシュ ピーク迎える 新幹線の駅や空港は大きな荷物を持った家族連れなどで混雑しています"))
        assertEquals("ar", pageLanguage("en", "أحدث الأفلام والمسلسلات المضافة حديثًا ماي سيد مسلسلات مترجمة"))
        assertEquals("zh-Hant", pageLanguage("zh-TW", "年末返鄉人潮今天達到高峰，車站和機場擠滿了帶著大件行李的家庭"))
        assertEquals("ko", pageLanguage("", "연말 귀성 행렬이 절정에 이르렀습니다 기차역과 공항은 붐비고 있습니다"))
        assertEquals("fr", pageLanguage("fr-FR", "Les départs en vacances atteignent leur pic ce week-end"))
        assertNull(pageLanguage("", "Holiday travel peaks this weekend as stations fill up"))
        assertTrue(otherLanguage("ja", "en")); assertFalse(otherLanguage("en", "en")); assertFalse(otherLanguage("pt", "pt")); assertTrue(otherLanguage("zh", "zh-Hant"))
    }

    /**
     * Every page in another language offers itself, in the card with the download offer: Not now puts it away, the address's sign
     * brings it back; Always translate Japanese translates it and every Japanese page after; Never on this site is kept.
     */
    @Test fun translateOffer() {
        for (where in listOf("computer", "phone")) {
            val v = Fake("https://www3.nhk.or.jp/news/", false)
            v.language = "ja" to "年末の帰省ラッシュ ピーク迎える 新幹線の駅や空港は大きな荷物を持った家族連れなどで混雑しています"
            shot("translate-$where", where, "en", v) { s, _ ->
                mainClock.advanceTimeBy(1500); waitForIdle()
                onNodeWithText(tr("Translate this page?")).assertExists()
                onNodeWithText(languageSaid("ja")).assertExists()
                snap("translate-offer-$where")
                onAllNodesWithText(tr("Not now")).onFirst().performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                onNodeWithText(tr("Translate this page?")).assertDoesNotExist()
                // The sign in the address: the offer again.
                onAllNodesWithContentDescription(tr("Translate this page")).onFirst().performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                onNodeWithText(tr("Translate this page?")).assertExists()
                onAllNodesWithContentDescription(tr("More")).filterToOne(hasAnySibling(hasText(tr("Translate this page?")))).performClick(); waitForIdle()
                snap("translate-more-$where")
                onNodeWithText(tr("Always translate {1}", languageSaid("ja"))).performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                assertEquals(listOf("ja"), s.prefs.browser.alwaysTranslate); assertEquals(AutoTranslate.Chosen, s.prefs.browser.autoTranslate)
                assertTrue(v.ran.any { "createTreeWalker" in it }, "translated")
            }
        }
        // Never offered on its site: no card.
        val v = Fake("https://nhk.or.jp/news/", false)
        v.language = "ja" to "年末の帰省ラッシュ ピーク迎える 新幹線の駅や空港は大きな荷物を持った家族連れなどで混雑しています"
        shot("translate-never", "computer", "en", v) { s, _ ->
            s.setPrefs { it.copy(browser = it.browser.copy(neverOfferSites = listOf("nhk.or.jp"))) }
            v.went("https://nhk.or.jp/news/2"); mainClock.advanceTimeBy(1500); waitForIdle()
            onNodeWithText(tr("Translate this page?")).assertDoesNotExist()
            // Every page, without asking: translated as it opens.
            v.ran.clear(); s.setPrefs { it.copy(browser = it.browser.copy(autoTranslate = AutoTranslate.Every)) }
            v.went("https://nhk.or.jp/news/3"); mainClock.advanceTimeBy(1500); waitForIdle()
            assertTrue(v.ran.any { "createTreeWalker" in it }, "every page translated as it opens")
        }
    }

    /** The list's own Download (its size after it): not the Downloads key, the list's head or a line said Downloaded. */
    private val downloadButton = hasText(tr("Download"), substring = true) and hasClickAction() and !hasContentDescription(tr("Download")) and !hasContentDescription(tr("Back")) and
        !hasText(tr("Audio only"), substring = true) and !hasText("p", substring = true).and(hasText(tr("Downloaded"), substring = true))

    /** YouTube Music's: Download lists Audio only first, chosen, and its Download at once; Downloaded said on it once kept. */
    @Test fun musicSiteDownload() {
        val u = "https://music.youtube.com/watch?v=kJQP7kiw5Fk"
        val v = Fake(u, false)
        shot("youtube-music", "phone", "en", v) { s, _ ->
            mainClock.advanceTimeBy(2000); waitForIdle()
            s.downloads.addSongs(listOf(Song("kJQP7kiw5Fk", "Despacito", YouTubeSound.SOURCE, keepable = true))); waitForIdle()
            onNodeWithContentDescription(tr("Download")).performClick(); waitForIdle()
            val audio = onNodeWithText(tr("Audio only")).fetchSemanticsNode().boundsInRoot
            onAllNodesWithText(tr("Asking for its streams")).fetchSemanticsNodes().firstOrNull()?.let { assertTrue(it.boundsInRoot.top > audio.top) }
            onAllNodesWithText(tr("Downloaded")).onFirst().assertExists()
            onNode(downloadButton).assertExists()
            snap("youtube-music-list")
        }
    }

    /** The Browser's tab: its box, the sites pinned and the Add tile, the pages opened lately; typed words offer the engine and a search of the sources. */
    @Test fun startPage() {
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "tv" to "en")) runComposeUiTest {
            try {
                val s = store(where); runBlocking { Lang.use(lang) }
                s.setPrefs { it.copy(browser = it.browser.copy(pins = listOf(SitePin("https://news.example/", "News"), SitePin("https://shop.example/", "Shop")), recent = listOf(SitePin("https://news.example/today", "Today's headlines")))) }
                val nav = Nav().also { it.tab = Tab.Browser }
                val (w, h) = areaOf(where)
                setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides (where != "phone")) { Box(Modifier.size(w, h).background(Ink.base)) { BrowserScreen(nav) } } }
                waitForIdle()
                onNodeWithText(tr("Your websites")).assertExists(); onNodeWithText("News").assertExists(); onNodeWithText(tr("Opened lately")).assertExists()
                onNodeWithText(tr("Today's headlines").let { "Today's headlines" }).performClick(); waitForIdle()
                // A phone's opens it in a tab of the Browser's; a television's, the one page it has.
                assertEquals("https://news.example/today", if (where == "tv") (nav.stack.last() as Screen.Site).url else s.openTabs.front!!.url.also { assertEquals(Screen.Browse, nav.stack.last()) })
                System.getenv("LOOKS")?.let { dir -> File(dir, "browser-start-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                onNode(hasSetTextAction()).performTextInput("queen of tears"); mainClock.advanceTimeBy(400); waitForIdle()
                onNodeWithText(tr("Find {1} in your sources", "queen of tears")).assertExists()
                System.getenv("LOOKS")?.let { dir -> File(dir, "browser-typed-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                assertEquals("https://www.google.com/search?q=queen+of+tears", browserGoes("queen of tears", s.prefs))
                assertEquals("https://news.example/", browserGoes("news.example", s.prefs))
            } finally { runBlocking { Lang.use("en") } }
        }
    }

    /** Edit on the start: a pin pressed leaves it, a page opened lately leaves its list, Done ends it; a held tile offers to remove it too. */
    @Test fun startPageEdit() {
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "tv" to "en")) runComposeUiTest {
            try {
                val s = store(where); runBlocking { Lang.use(lang) }
                s.setPrefs { it.copy(browser = it.browser.copy(pins = listOf(SitePin("https://news.example/", "News"), SitePin("https://shop.example/", "Shop")), recent = listOf(SitePin("https://news.example/today", "Today's headlines"), SitePin("https://shop.example/sale", "Sale")))) }
                val nav = Nav().also { it.tab = Tab.Browser }
                val (w, h) = areaOf(where)
                setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides (where != "phone")) { Box(Modifier.size(w, h).background(Ink.base)) { BrowserScreen(nav) } } }
                waitForIdle()
                onNodeWithText(tr("Edit")).performClick(); waitForIdle()
                onNodeWithText(tr("Add")).assertDoesNotExist()
                System.getenv("LOOKS")?.let { dir -> File(dir, "browser-edit-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                onNodeWithText("Shop").performClick(); waitForIdle()
                assertEquals(listOf("https://news.example/"), s.prefs.browser.pins.map { it.url })
                onNodeWithText("Sale").performClick(); waitForIdle()
                assertEquals(listOf("https://news.example/today"), s.prefs.browser.recent.map { it.url })
                assertTrue(s.openTabs.tabs.isEmpty())
                onNodeWithText(tr("Done")).performClick(); waitForIdle()
                onNodeWithText(tr("Add")).assertExists()
                onNodeWithText("News").performTouchInput { longClick() }; waitForIdle()
                assertEquals(tr("Remove from the start page"), nav.sheet!!.actions[1].first)
            } finally { runBlocking { Lang.use("en") } }
        }
    }

    /** A website held: Open first, Turn off saying what it does, Remove last and in red; removed at once with a way back, or asked first where one is signed in; while editing, no Open. */
    @Test fun heldWebsite() {
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "tv" to "en")) runComposeUiTest {
            try {
                val s = store(where); runBlocking { Lang.use(lang) }
                val m = MediaServer("site-h", ServerKind.Website, "Harbour", "https://harbour.example/", site = SiteMap(works = true))
                s.enter(s.profile.id); s.languagesChosen(); runBlocking { s.keepServer(m, null) }
                val nav = Nav().also { it.tab = Tab.Browser }; val (w, h) = areaOf(where)
                setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides (where != "phone")) { Box(Modifier.size(w, h).background(Ink.base)) { BrowserScreen(nav); nav.sheet?.let { SheetPanel(it, nav, Modifier) } } } }
                waitForIdle(); onNodeWithText("Harbour").performTouchInput { longClick() }; waitForIdle()
                assertEquals(listOf(tr("Open the site"), tr("Turn off"), tr("Remove it")), nav.sheet!!.actions.map { it.first })
                onNodeWithText(tr("Kept, but not used until you turn it on")).assertExists()
                System.getenv("LOOKS")?.let { dir -> File(dir, "website-held-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                // Signed in: asked first, and kept when that is the answer.
                runOnIdle { s.websites.signedIn[m.id] = true }; onNodeWithText(tr("Remove it")).performClick(); waitForIdle()
                assertEquals(tr("Remove {1}?", "Harbour"), nav.sheet?.title); assertTrue(s.saved.servers.any { it.id == m.id })
                onNodeWithText(tr("Keep it")).performClick(); waitForIdle()
                // Not signed in, and from Edit: gone at once, the notice putting it back.
                runOnIdle { s.websites.signedIn.remove(m.id) }; onNodeWithText(tr("Edit")).performClick(); waitForIdle(); onNodeWithText("Harbour").performClick(); waitForIdle()
                assertEquals(listOf(tr("Turn off"), tr("Remove it")), nav.sheet!!.actions.map { it.first })
                onNodeWithText(tr("Remove it")).performClick(); waitForIdle(); waitUntil(timeoutMillis = 5000) { s.saved.servers.none { it.id == m.id } }
                val (said, back) = s.noticeTap!!; assertEquals(tr("{1} removed. Tap to put it back", "Harbour"), said)
                runOnIdle { back() }; waitUntil(timeoutMillis = 5000) { s.saved.servers.any { it.id == m.id } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }

    /** A website pressed in Settings: its menu in groups, turned on again where it is off, and taken away with a way back. */
    @Test fun websiteInSettings() {
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "tv" to "en")) runComposeUiTest {
            try {
                val s = store(where); runBlocking { Lang.use(lang) }
                val m = MediaServer("site-h", ServerKind.Website, "Harbour", "https://harbour.example/", site = SiteMap(works = true))
                s.enter(s.profile.id); s.languagesChosen(); runBlocking { s.keepServer(m, null) }
                val nav = Nav(); val (w, h) = areaOf(where); val ext = Screen.Extensions(Kind.Websites)
                setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides (where != "phone")) { Box(Modifier.size(w, h).background(Ink.base)) { ExtensionsScreen(ext, nav); nav.sheet?.let { SheetPanel(it, nav, Modifier) } } } }
                fun kept() = s.saved.servers.first { it.id == m.id }
                fun said() = nav.sheet!!.actions.map { it.first }
                waitForIdle(); onNodeWithText("Harbour").performClick(); waitForIdle()
                val sign = if (s.platform.visits) listOf(tr("Sign in")) else emptyList()
                assertEquals(listOf(tr("Open the site"), tr("Rename")) + sign + listOf(tr("Look at it again"), tr("Send report"), tr("Save diagnostic report"), tr("Turn off"), tr("Remove it")), said())
                System.getenv("LOOKS")?.let { dir -> File(dir, "website-settings-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                // Each line does its own: turned off and on, and opened.
                onNodeWithText(tr("Turn off")).performScrollTo().performClick(); waitForIdle(); waitUntil(timeoutMillis = 5000) { kept().off }
                runOnIdle { nav.sheet = websiteSheet(kept(), s, nav) }; waitForIdle()
                onNodeWithText(tr("Kept, but not used until you turn it on")).assertDoesNotExist()
                onNodeWithText(tr("Turn on")).performScrollTo().performClick(); waitForIdle(); waitUntil(timeoutMillis = 5000) { !kept().off }
                runOnIdle { nav.sheet = websiteSheet(kept(), s, nav) }; waitForIdle(); onNodeWithText(tr("Open the site")).performClick(); waitForIdle()
                assertEquals("https://harbour.example/", (nav.stack.last() as Screen.Site).url)
                // Signed in: signed out of here, and asked about before it goes.
                runOnIdle { s.websites.signedIn[m.id] = true; nav.sheet = websiteSheet(kept(), s, nav) }; waitForIdle()
                assertTrue(tr("Sign out") in said()); onNodeWithText(tr("Remove it")).performScrollTo().performClick(); waitForIdle()
                assertEquals(tr("Remove {1}?", "Harbour"), nav.sheet?.title); onNodeWithText(tr("Keep it")).performClick(); waitForIdle()
                // Not signed in: gone at once, the notice putting it back.
                runOnIdle { s.websites.signedIn.remove(m.id); nav.sheet = websiteSheet(kept(), s, nav) }; waitForIdle()
                onNodeWithText(tr("Remove it")).performScrollTo().performClick(); waitForIdle(); waitUntil(timeoutMillis = 5000) { s.saved.servers.none { it.id == m.id } }
                runOnIdle { s.noticeTap!!.second() }; waitUntil(timeoutMillis = 5000) { s.saved.servers.any { it.id == m.id } }
                // A TVBox link has no site to open: its first line is Rename.
                runOnIdle { nav.sheet = websiteSheet(m.copy(site = SiteMap(works = true, api = TvBox.API)), s, nav) }; waitForIdle(); assertEquals(tr("Rename"), said().first())
            } finally { runBlocking { Lang.use("en") } }
        }
    }

    /** The first open: the card while the lists come, Open the site now skipping it. */
    @Test fun firstOpen() {
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "tv" to "en")) shot("first", where, lang, null) { _, _ ->
            onNodeWithText(tr("Getting ad blocking ready")).assertExists()
            onNodeWithText(tr("Only this once: the lists Chrome's ad blockers use")).assertExists()
            onNodeWithText(tr("Open the site now")).assertExists()
        }
    }

    /** The same page opened again is once among those opened lately, however its address came (the owner's YouTube video, eight times over). */
    @Test fun openedOnce() {
        assertEquals(pageOf("https://www.youtube.com/watch?v=kJQP7kiw5Fk&list=RD1&index=3&pp=abc"), pageOf("https://www.youtube.com/watch?v=kJQP7kiw5Fk"))
        assertEquals("https://news.example/today?id=4", pageOf("https://news.example/today?utm_source=x&id=4&fbclid=y#top"))
        assertNotEquals(pageOf("https://news.example/today?id=4"), pageOf("https://news.example/today?id=5"))
        runComposeUiTest {
            val s = store("computer")
            s.setPrefs { it.copy(history = true) }
            for (i in 1..8) s.openedPage("https://www.youtube.com/watch?v=kJQP7kiw5Fk&list=RD1&index=$i", "Despacito - YouTube")
            s.openedPage("https://news.example/", "News")
            assertEquals(2, s.prefs.browser.recent.size)
            assertEquals("https://news.example/", s.prefs.browser.recent[0].url)
        }
    }

    /** The device's language as the translator's codes have it, first among those offered; the Browser's own, apart from books' and subtitles'. */
    @Test fun deviceLanguageFirst() {
        assertEquals("en", deviceTranslateCode("en-SG")); assertEquals("zh", deviceTranslateCode("zh-Hans-SG")); assertEquals("zh-Hant", deviceTranslateCode("zh-Hant-TW"))
        assertEquals("zh-Hant", deviceTranslateCode("zh-HK")); assertEquals("pt", deviceTranslateCode("pt-BR")); assertEquals("fil", deviceTranslateCode("tl-PH")); assertNull(deviceTranslateCode("xx-YY"))
        assertEquals("ms", browserLanguages("ms").first().first)
        val p = Prefs(translateTo = "th")
        assertEquals("ms", browserTarget(p, "ms")); assertEquals("ja", browserTarget(p.copy(browser = p.browser.copy(translateTo = "ja")), "ms"))
        assertEquals("th", translateTarget(p.copy(browser = p.browser.copy(translateTo = "ja"))))
    }
}
