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
 * The Browser's tabs drawn: a computer's strip of tabs above its bar and the bookmarks bar under it, its keys (a new tab, closing one,
 * bringing it back, a bookmark); a phone's number of tabs in its dock and the switcher it opens; All bookmarks. In English, Tamil (long)
 * and Chinese. Pictures: LOOKS=<folder> ./gradlew :shared:jvmTest --tests '*BrowserTabsLooksTest*'
 */
@OptIn(ExperimentalTestApi::class)
class BrowserTabsLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val never = CompletableDeferred<String>()

    private class Fake(start: String) : SiteView(start, false) {
        init { named(when { "news" in start -> "The Daily News: today's headlines"; "video" in start -> "Lofi radio, beats to relax to"; else -> "A page" }); loaded(true) }
        var shut = 0
        val told = java.util.Collections.synchronizedList(mutableListOf<String>())
        @Composable override fun Page(modifier: Modifier, toBar: () -> Unit) { Box(modifier.background(Color(0xFFF4F1EA))) }
        override fun focusPage() {}
        override fun back() = false
        override fun reload() {}
        override fun go(url: String) { went(url) }
        override fun pause() {}
        override fun resume() {}
        override fun close() { shut++ }
        override suspend fun eval(script: String): String? { if (script == MUTE || script == UNMUTE) told += script; return null }
        override suspend fun cookies(url: String) = emptyMap<String, String>()
        override suspend fun agent() = "test"
        // A computer's page is drawn by the platform above the app: beneath the bar, never under it.
        override val above get() = true
    }

    private fun store(where: String): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val touch = where == "phone"
        val p = object : Platform by real {
            override val isTv = false; override val hasTouch = touch; override val hasWindow = !touch
            override val keyed get() = false
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            // The ad blockers' lists never come (as SiteBrowserLooksTest's): their first open's card stays until passed.
            override suspend fun fetch(url: String): String = if ("easylist" in url) never.await() else "[]"
            override suspend fun siteView(url: String, popups: Boolean): SiteView = Fake(url)
        }
        return Store(p, scope).also { runBlocking { it.start().join() } }
    }
    /** Past the ad blockers' first open's card, shown by each page opened while their lists don't come. */
    private fun ComposeUiTest.past() {
        for (k in listOf(tr("Open the site now"), tr("Open the site"))) if (onAllNodesWithText(k).fetchSemanticsNodes().isNotEmpty()) { onNodeWithText(k).performClick(); waitForIdle(); mainClock.advanceTimeBy(1500); waitForIdle() }
    }
    /** A tab opened, with the name its page told when it was last seen. */
    private fun named(s: Store, url: String) { val id = s.openTab(url); s.tabWent(id, url, when { "news" in url -> "The Daily News: today's headlines"; "video" in url -> "Lofi radio, beats to relax to"; else -> "A page" }, emptyList()) }
    private fun areaOf(where: String): Pair<Dp, Dp> = if (where == "phone") 390.dp to 844.dp else 1280.dp to 800.dp

    private fun shot(name: String, where: String, lang: String, setUp: (Store) -> Unit, checks: ComposeUiTest.(Store, Nav) -> Unit) = runComposeUiTest {
        try {
            val s = store(where)
            runBlocking { Lang.use(lang) }
            BrowserSession.privately()
            setUp(s)
            val nav = Nav(); nav.tab = Tab.Browser; nav.push(Screen.Browse)
            val (w, h) = areaOf(where)
            setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides (where != "phone")) {
                Box(Modifier.size(w, h).background(Ink.base)) { if (Screen.Browse in nav.stack) BrowserWindow(nav) }
            } }
            waitForIdle(); mainClock.advanceTimeBy(1500); waitForIdle()
            // The ad blockers' lists don't come here: past the first open's card, as a person goes.
            past()
            checks(s, nav)
            System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "tabs-$name-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        } finally { runBlocking { Lang.use("en") } }
    }

    /** ⌘L in a private space locks it, from the Browser's window or its page, before the address takes it; F6 is the address then. */
    @Test fun spaceLockedByCommandL() {
        val said = mutableListOf<String>(); var open = true
        val tabs = BrowserKeys.tabs; val page = BrowserKeys.page; val space = BrowserKeys.space
        try {
            BrowserKeys.tabs = { false }; BrowserKeys.page = { said += it.k; true }
            BrowserKeys.space = { open && run { open = false; true } }
            assertTrue(BrowserKeys.press(KeyPress("l"))); assertFalse(open); assertEquals(emptyList(), said)
            assertTrue(BrowserKeys.press(KeyPress("l"))); assertEquals(listOf("l"), said)
            open = true; assertTrue(BrowserKeys.press(KeyPress("f6"))); assertTrue(open); assertEquals(listOf("l", "f6"), said)
        } finally { BrowserKeys.tabs = tabs; BrowserKeys.page = page; BrowserKeys.space = space }
    }

    /** A computer's: the tabs along the top, the one in front's page; ⌘T a new tab (its start), ⌘W closes it, ⌘⇧T brings back one closed; the star bookmarks the page, shown in the bar under it. */
    @Test fun computerTabs() {
        for (lang in listOf("en", "ta", "zh")) shot("strip", "computer", lang, { s ->
            named(s, "https://www.dailynews.example/home"); named(s, "https://video.example/watch")
            s.mark("https://news.example/kept", "Kept for later", null, true)
        }) { s, _ ->
            onAllNodesWithText("Lofi radio, beats to relax to").onFirst().assertExists()
            onNodeWithText("The Daily News: today's headlines").assertExists()
            onNodeWithContentDescription(tr("Close the Browser")).assertExists()
            onNodeWithText("Kept for later").assertExists()
            onNodeWithText(tr("All bookmarks")).assertExists()
            BrowserKeys.press(KeyPress("t")); waitForIdle()
            assertEquals(3, s.openTabs.tabs.size); assertTrue(s.openTabs.front!!.fresh)
            onNodeWithText(tr("Your websites")).assertExists()
            BrowserKeys.press(KeyPress("w")); waitForIdle()
            assertEquals(2, s.openTabs.tabs.size)
            BrowserKeys.press(KeyPress("1")); waitForIdle()
            assertEquals("https://www.dailynews.example/home", s.openTabs.front!!.url)
            BrowserKeys.press(KeyPress("w")); waitForIdle()
            BrowserKeys.press(KeyPress("t", true)); waitForIdle(); mainClock.advanceTimeBy(1500); past()
            assertEquals(listOf("https://www.dailynews.example/home", "https://video.example/watch").toSet(), s.openTabs.tabs.map { it.url }.toSet())
            onNodeWithContentDescription(tr("Bookmark this page")).performClick(); waitForIdle()
            assertTrue(s.marked(s.openTabs.front!!.url))
            // The star says it itself, filled: the address stays, no notice over it.
            assertNull(s.notice)
            onNodeWithContentDescription(tr("Remove the bookmark")).assertExists()
            onNodeWithContentDescription(tr("Remove the bookmark")).performClick(); waitForIdle()
            assertFalse(s.marked(s.openTabs.front!!.url)); assertNull(s.notice)
            onNodeWithContentDescription(tr("Bookmark this page")).assertExists()
            // ⋮'s Bookmarks › opens under the mouse, as Chrome's (no click); another line under it closes it.
            onAllNodesWithContentDescription(tr("More")).onFirst().performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
            // Bookmarks › opens under the mouse, as Chrome's (no click); another line under it closes it.
            onNodeWithText(tr("Show the bookmarks bar")).assertDoesNotExist()
            onNodeWithText(tr("Bookmarks")).performMouseInput { enter(center) }; mainClock.advanceTimeBy(300); waitForIdle()
            onNodeWithText(tr("Show the bookmarks bar")).assertExists()
            onNodeWithText(tr("Bookmarks")).performMouseInput { exit() }
            onNodeWithText(tr("Downloads")).performMouseInput { enter(center) }; mainClock.advanceTimeBy(500); waitForIdle()
            onNodeWithText(tr("Show the bookmarks bar")).assertDoesNotExist()
            onNodeWithText(tr("Downloads")).performMouseInput { exit() }
        }
    }

    /** A phone's: the number of tabs in its dock opens the switcher, a card for each; Tabs | Bookmarks; New tab. */
    @Test fun phoneSwitcher() {
        for (lang in listOf("en", "ta")) shot("switcher", "phone", lang, { s ->
            named(s, "https://www.dailynews.example/home"); named(s, "https://video.example/watch"); named(s, "https://shop.example/")
        }) { s, _ ->
            onNodeWithContentDescription(tr("Your tabs")).performClick(); waitForIdle()
            onNodeWithText(counted(3, "tab")).assertExists()
            onNodeWithText(tr("Close all")).assertExists()
            onAllNodesWithText("Lofi radio, beats to relax to").onFirst().assertExists()
            onNodeWithText(tr("New tab")).performClick(); waitForIdle()
            assertEquals(4, s.openTabs.tabs.size)
            assertEquals(0, BrowserSession.over)
        }
    }

    /** All bookmarks, from the bar's end: found by what is typed. */
    @Test fun allBookmarks() {
        shot("marks", "computer", "en", { s ->
            s.openTab("https://www.dailynews.example/home")
            for (i in 1..12) s.mark("https://news.example/$i", "Story $i", null, true)
        }) { _, _ ->
            onNodeWithText(tr("All bookmarks")).performClick(); waitForIdle()
            onNodeWithText(tr("Find in {1}", counted(12, "bookmark"))).assertExists()
            onAllNodesWithText("Story 12").onFirst().assertExists()
        }
    }

    /** Tabs are kept as they change, and come back: the one in front, the pages before each; one closed can be brought back. */
    @Test fun tabsKept() {
        val s = store("computer")
        BrowserSession.privately()
        val a = s.openTab("https://one.example/")
        s.tabWent(a, "https://one.example/b", "B", listOf("https://one.example/"))
        val b = s.openTab("https://two.example/")
        assertEquals(b, s.openTabs.at)
        assertEquals(listOf("https://one.example/"), s.saved.tabs[s.saved.profile]!!.tabs.first().back)
        s.closeTab(b); assertEquals(a, s.openTabs.at)
        assertTrue(s.reopenTab()); assertEquals("https://two.example/", s.openTabs.front!!.url)
        assertEquals("", tabsEntry("Mac", OpenTabs(listOf(OpenTab(1)))))
        val e = tabsEntry("Mac", s.openTabs)
        assertEquals(listOf("Mac" to listOf("https://one.example/b", "https://two.example/")), tabsThere(mapOf(tabsKey(s.saved.profile, "other") to e), s.saved.profile, "me").map { it.first to it.second.map { p -> p.url } })
    }

    /** Pinned tabs, as Chrome's: first, before the others, whatever is opened or arranged; never closed by Close other tabs; kept. */
    @Test fun pinnedFirst() {
        val s = store("computer")
        BrowserSession.privately()
        val a = s.openTab("https://one.example/"); val b = s.openTab("https://two.example/"); val c = s.openTab("https://three.example/")
        s.pinTab(c, true)
        assertEquals(listOf(c, a, b), s.openTabs.tabs.map { it.id }); assertTrue(s.openTabs.tabs.first().pinned)
        // A new tab from a pinned one goes after the pinned, not among them.
        s.chooseTab(c); val d = s.openTab("https://four.example/")
        assertEquals(listOf(c, d, a, b), s.openTabs.tabs.map { it.id })
        // The others arranged: the pinned stay first.
        s.arrangeTabs(listOf(b, a, d).map { it.toString() })
        assertEquals(listOf(c, b, a, d), s.openTabs.tabs.map { it.id })
        s.closeTabs { _, x -> x.id != a && !x.pinned }
        assertEquals(listOf(c, a), s.openTabs.tabs.map { it.id })
        assertTrue(s.saved.tabs[s.saved.profile]!!.tabs.first().pinned)
        s.pinTab(c, false); assertEquals(listOf(c, a), s.openTabs.tabs.map { it.id }); assertFalse(s.openTabs.tabs.first().pinned)
        // Mute site: every page of the site, while the app runs.
        muteSite("https://www.youtube.com/watch?v=1", true)
        assertTrue(siteMuted("https://m.youtube.com/")); assertFalse(siteMuted("https://two.example/"))
        muteSite("https://youtube.com/", false); assertFalse(siteMuted("https://www.youtube.com/watch?v=1"))
    }

    /** A computer's tab right-clicked: its menu hangs from it; Pin tab makes it small and first (its picture alone, no cross); Mute site silences its site's pages. */
    @Test fun pinAndMuteOnComputer() {
        for (lang in listOf("en", "ta")) shot("pinned", "computer", lang, { s ->
            named(s, "https://www.dailynews.example/home"); named(s, "https://video.example/watch")
        }) { s, _ ->
            onAllNodesWithText("The Daily News: today's headlines").onFirst().performMouseInput { rightClick() }; waitForIdle()
            assertNotNull(BrowserSession.tabMenu, "menu asked")
            onNodeWithText(tr("New tab to the right")).assertExists()
            onNodeWithText(tr("Pin tab")).performClick(); waitForIdle()
            val news = s.openTabs.tabs.first()
            assertTrue(news.pinned); assertEquals("https://www.dailynews.example/home", news.url)
            assertNull(BrowserSession.tabMenu)
            // Small: its name not along the strip any more, said only.
            onAllNodesWithContentDescription("The Daily News: today's headlines").onFirst().assertExists()
            onAllNodesWithContentDescription("The Daily News: today's headlines").onFirst().performMouseInput { rightClick() }; waitForIdle()
            onNodeWithText(tr("Unpin tab")).assertExists()
            onNodeWithText(tr("Mute site")).performClick(); waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle()
            assertTrue(siteMuted("https://www.dailynews.example/"))
            muteSite("https://www.dailynews.example/", false)
        }
    }

    /** A phone's switcher: the pinned in a row above the cards; a card held gives its menu, Pin tab first. */
    @Test fun pinnedOnPhone() {
        for (lang in listOf("en", "ta")) shot("pinned", "phone", lang, { s ->
            named(s, "https://www.dailynews.example/home"); named(s, "https://video.example/watch"); named(s, "https://shop.example/")
            s.pinTab(s.openTabs.tabs.first().id, true)
        }) { s, _ ->
            onNodeWithContentDescription(tr("Your tabs")).performClick(); waitForIdle()
            onNodeWithText(tr("Pinned")).assertExists()
            onAllNodesWithText("Lofi radio, beats to relax to").onFirst().performTouchInput { longClick() }; waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
            onNodeWithText(tr("Pin tab")).performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
            assertEquals(listOf(true, true, false), s.openTabs.tabs.map { it.pinned })
        }
    }
}
