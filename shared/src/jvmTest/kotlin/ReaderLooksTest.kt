package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The reader as a computer's window shows it, with pages read before (MANGA_PAGES=<folder> with w/ a webtoon's and
 * m/ a book's, as 0.img, 1.img…). Pictures: LOOKS=<folder>.
 */
@OptIn(ExperimentalTestApi::class)
class ReaderLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Fake(real: Platform) : Platform by real {
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun download(url: String, name: String) = "p"
        override val reads = true
        override val readsJars = false
        override suspend fun manga(request: String): String {
            val o = Json.parseToJsonElement(request).jsonObject
            val p = o["params"]!!.jsonObject
            val result: JsonElement = when (o["method"]!!.jsonPrimitive.content) {
                "load" -> buildJsonObject { putJsonArray("sources") { addJsonObject { put("id", "9"); put("name", "Asura Scans"); put("lang", "en"); put("latest", true) } } }
                "pages" -> {
                    val dir = File(System.getenv("MANGA_PAGES"), Json.parseToJsonElement(p["chapter"]!!.jsonObject["url"]!!.jsonPrimitive.content).jsonPrimitive.content)
                    buildJsonArray { dir.listFiles()!!.sortedBy { it.name }.forEachIndexed { i, f -> addJsonObject { put("index", i); put("url", f.path) } } }
                }
                "image" -> JsonPrimitive(p["url"]!!.jsonPrimitive.content)
                else -> JsonObject(emptyMap())
            }
            return buildJsonObject { put("result", result) }.toString()
        }
    }

    private fun shot(name: String, kind: String, reading: Reading, chapters: Int = 1, more: ComposeUiTest.(Nav) -> Unit = {}) = runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope); val nav = Nav()
        runBlocking {
            store.start().join()
            store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        }
        val t = Title("Damn Reincarnation", "/s", "asura/Asura Scans", type = "Manga")
        store.setPrefs { it.copy(readingOf = mapOf(t.key to reading)) }
        val chapters = (1..chapters).map { n -> Episode("Chapter $n", null, n, JsonPrimitive(kind).toString().let { if (n == 1) """{"url":$it}""" else """{"url":$it,"n":$n}""" }, null, null, null) }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(1440.dp, 900.dp).background(Ink.base)) { ReaderScreen(remember { Screen.Read(t, chapters, 0, 0) }, nav) } } }
        repeat(30) { Thread.sleep(100); waitForIdle() }
        more(nav)
        repeat(10) { Thread.sleep(100); waitForIdle() }
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
    }

    /** A trackpad's scroll down a tall page wobbles sideways at its end: no page turns. A clear swipe turns one, each way. */
    @Test fun swipes() { if (System.getenv("MANGA_PAGES") != null) shot("reader-swipes", "w", Reading.Pages) {
        fun at(n: Int) = onNodeWithText("Page $n of 4").assertExists()
        at(1)
        repeat(12) { k -> onRoot().performMouseInput { scroll(2f, ScrollWheel.Vertical); scroll(if (k % 2 == 0) .4f else -.4f, ScrollWheel.Horizontal) }; mainClock.advanceTimeBy(30) }
        repeat(3) { Thread.sleep(100); waitForIdle() }; at(1)
        onRoot().performMouseInput { advanceEventTime(500); repeat(6) { scroll(1.5f, ScrollWheel.Horizontal); advanceEventTime(20) } }
        repeat(10) { Thread.sleep(100); waitForIdle() }; at(2)
        onRoot().performMouseInput { advanceEventTime(500); repeat(6) { scroll(-1.5f, ScrollWheel.Horizontal); advanceEventTime(20) } }
        repeat(10) { Thread.sleep(100); waitForIdle() }; at(1)
    } }
    /** A wheel on a page shown whole turns it, one a notch. */
    @Test fun wheel() { if (System.getenv("MANGA_PAGES") != null) shot("reader-wheel", "m", Reading.Pages) {
        onNodeWithText("Page 1 of 4").assertExists()
        onRoot().performMouseInput { scroll(1f, ScrollWheel.Vertical) }
        repeat(10) { Thread.sleep(100); waitForIdle() }
        onNodeWithText("Page 2 of 4").assertExists()
    } }
    /** The arrow keys: left and right turn, down scrolls a tall page and then turns, up comes back. */
    @Test fun keys() { if (System.getenv("MANGA_PAGES") != null) shot("reader-keys", "m", Reading.Pages) {
        fun at(n: Int) = onNodeWithText("Page $n of 4").assertExists()
        fun press(k: androidx.compose.ui.input.key.Key) { onRoot().performKeyInput { pressKey(k) }; repeat(8) { Thread.sleep(100); waitForIdle() } }
        at(1); press(androidx.compose.ui.input.key.Key.DirectionRight); at(2)
        press(androidx.compose.ui.input.key.Key.DirectionLeft); at(1)
        press(androidx.compose.ui.input.key.Key.DirectionDown); at(2)
        press(androidx.compose.ui.input.key.Key.DirectionUp); at(1)
        // After a menu is opened and closed, the keys still reach the reader.
        onNodeWithText("Page by page").performClick(); repeat(5) { Thread.sleep(100); waitForIdle() }
        onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Escape) }; repeat(5) { Thread.sleep(100); waitForIdle() }
        press(androidx.compose.ui.input.key.Key.DirectionRight); at(2)
    } }
    /** In the long strip, down and up move it. */
    @Test fun stripKeys() { if (System.getenv("MANGA_PAGES") != null) shot("reader-strip-keys", "w", Reading.Strip) {
        repeat(12) { onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; repeat(4) { Thread.sleep(100); waitForIdle() } }
        onNodeWithText("Page 1 of 4").assertDoesNotExist()
        repeat(20) { onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionUp) }; repeat(4) { Thread.sleep(100); waitForIdle() } }
        onNodeWithText("Page 1 of 4").assertExists()
    } }
    /** A page chosen from the list, or along the bar, is gone to; Back to returns to where it was read. */
    private fun ComposeUiTest.jumps(nav: Nav) {
        fun at(n: Int) = onNodeWithText("Page $n of 4").assertExists()
        fun idle() = repeat(8) { Thread.sleep(100); waitForIdle() }
        at(1)
        onNodeWithText("Page 1 of 4").performClick(); idle()
        assertEquals(4, nav.sheet!!.actions.size)
        runOnIdle { nav.sheet!!.actions[2].second(); nav.sheet = null }; idle()
        at(3); onNodeWithText("Back to page 1").assertExists()
        onNodeWithText("Back to page 1").performClick(); idle()
        at(1); onNodeWithText("Back to page 1").assertDoesNotExist()
        // Along the bar: its far end is the last page.
        onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(right - 30.dp.toPx(), bottom - 68.dp.toPx())) }; idle()
        at(4); onNodeWithText("Back to page 1").assertExists()
        // Another chapter from the list, and back to the page left in the first.
        onNodeWithText("Chapter 1").performClick(); idle()
        runOnIdle { nav.sheet!!.actions[1].second(); nav.sheet = null }; idle()
        onNodeWithText("Chapter 2").assertExists(); at(1)
        onNodeWithText("Back to Chapter 1, page 1").performClick(); idle()
        // Its bars go, as when a chapter is turned to: a tap brings them back.
        onRoot().performTouchInput { click(center) }; mainClock.advanceTimeBy(400); idle()
        onNodeWithText("Chapter 1").assertExists(); at(1)
    }
    @Test fun jumpPages() { if (System.getenv("MANGA_PAGES") != null) shot("reader-jump-pages", "m", Reading.Pages, 2) { jumps(it) } }
    @Test fun jumpStrip() { if (System.getenv("MANGA_PAGES") != null) shot("reader-jump-strip", "w", Reading.Strip, 2) { jumps(it) } }
    @Test fun webtoonStrip() { if (System.getenv("MANGA_PAGES") != null) shot("reader-webtoon-strip", "w", Reading.Strip) }
    @Test fun webtoonPages() { if (System.getenv("MANGA_PAGES") != null) shot("reader-webtoon-pages", "w", Reading.Pages) }
    @Test fun mangaStrip() { if (System.getenv("MANGA_PAGES") != null) shot("reader-manga-strip", "m", Reading.Strip) }
    @Test fun mangaPages() { if (System.getenv("MANGA_PAGES") != null) shot("reader-manga-pages", "m", Reading.Pages) }
}
