package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.foundation.background
import java.io.File
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class BannerTest {
    private fun turns(wide: Boolean) = runComposeUiTest {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val store = Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope); val nav = Nav()
        val titles = (1..5).map { Title("T$it", "https://x/$it", "s/p", type = "Movie") }
        var opened = 0
        mainClock.autoAdvance = false
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide) { Box(Modifier.size(if (wide) 1000.dp else 400.dp, 800.dp)) { LazyColumn { item { Banner(titles, nav, 20.dp) { opened++ } }; item { Spacer(Modifier.height(1500.dp)) } } } } }
        fun rest() { repeat(50) { mainClock.advanceTimeByFrame() } }
        val y = 150f
        fun swipe(by: Float) { onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .5f, y)); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(by / 10, 1f)) }; up() }; rest() }
        fun push(by: Float) { onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width * .5f, y)); repeat(8) { scroll(by, ScrollWheel.Horizontal) } }; repeat(20) { mainClock.advanceTimeByFrame() }; rest() }
        rest(); assertEquals(0, nav.banner)
        // On and on, one at a time, and back; from the first to the last.
        for (n in 1..4) { swipe(-260f); assertEquals(n, nav.banner) }
        swipe(-260f); assertEquals(0, nav.banner); swipe(260f); assertEquals(4, nav.banner); swipe(260f); assertEquals(3, nav.banner)
        // Too little: as it was.
        swipe(-30f); assertEquals(3, nav.banner)
        // A trackpad: a push is one page, however long it rolls.
        push(1f); assertEquals(4, nav.banner); push(1f); assertEquals(0, nav.banner); push(-1f); assertEquals(4, nav.banner)
        // Down, and not quite straight: no page.
        onRoot().performMouseInput { repeat(6) { scroll(1f); scroll(.3f, ScrollWheel.Horizontal) }; repeat(8) { scroll(-1f) } }; rest(); assertEquals(4, nav.banner)
        // Its dots.
        for (n in listOf(1, 3, 0)) { onNodeWithContentDescription("${n + 1} / 5", useUnmergedTree = true).performClick(); rest(); assertEquals(n, nav.banner) }
        assertEquals(0, opened)
        onRoot().performMouseInput { click(androidx.compose.ui.geometry.Offset(width * .8f, y)) }; rest()
        if (!wide) assertEquals(1, opened) else {
            // With a mouse, the picture opens nothing: its button does.
            assertEquals(0, opened)
            onNodeWithText(tr("Details")).performClick(); rest(); assertEquals(1, opened)
        }
    }
    @Test fun phone() = turns(false)
    @Test fun wide() = turns(true)

    /** Scrolled more than half away it waits, its words gone; back, it turns again. LOOKS=<folder> draws it in English, Tamil and Chinese. */
    private fun away(wide: Boolean) { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val store = Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope); val nav = Nav()
        runBlocking { Lang.use(lang) }
        val titles = listOf(Title("Moonlit Kingdom of the Last Physician Who Could Not Sleep", "https://x/1", "s/p", type = "AsianDrama", year = 2026)) + (2..5).map { Title("T$it", "https://x/$it", "s/p", type = "Movie") }
        val list = androidx.compose.foundation.lazy.LazyListState()
        mainClock.autoAdvance = false
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide) { Box(Modifier.size(if (wide) 1000.dp else 390.dp, 800.dp).background(Ink.base)) { LazyColumn(state = list) { item { Banner(titles, nav, 20.dp, list = list) { } }; item { Spacer(Modifier.height(1500.dp)) } } } } }
        repeat(60) { mainClock.advanceTimeByFrame() }
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "banner-${if (wide) "wide" else "phone"}-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        nav.stage = true; waitForIdle()
        runBlocking { list.scrollToItem(0, 300) }; waitForIdle()
        mainClock.advanceTimeBy(20_000); waitForIdle()
        assertEquals(0, nav.banner, "turned while scrolled away")
        runBlocking { list.scrollToItem(0, 0) }; waitForIdle()
        mainClock.advanceTimeBy(9_000); repeat(60) { mainClock.advanceTimeByFrame() }
        assertEquals(1, nav.banner, "didn't turn once back")
        runBlocking { Lang.use("en") }
    } }
    @Test fun phoneAway() = away(false)
    @Test fun wideAway() = away(true)
}
