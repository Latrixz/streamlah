package com.streamlah

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * The window made again while the app was put away (Android, a phone's screen locked a few seconds: Discord) comes back where
 * the person was, not at Home: its Nav is the store's, not the window's. Another profile still starts afresh.
 */
@OptIn(ExperimentalTestApi::class)
class WindowAgainTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    @Test fun windowMadeAgainKeepsThePage() = runComposeUiTest {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
        }
        val s = Store(p, scope)
        runBlocking { s.start().join() }
        s.enter(s.profile.id); s.languagesChosen()
        var shown by mutableStateOf(true)
        setContent { if (shown) App(s) }
        waitForIdle()
        val nav = shownNav!!
        nav.tab = Tab.Library; nav.push(Screen.Me)
        waitForIdle()
        // Gone with the window, then a new one.
        shown = false; waitForIdle(); shown = true; waitForIdle()
        assertSame(nav, shownNav)
        assertEquals(Tab.Library, nav.tab, "the tab it was on, not the start")
        assertSame(Screen.Me, nav.stack.lastOrNull(), "the page it was on, not Home")
    }
}
