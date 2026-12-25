package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** A website looked at as it is added, found to be one of comics: Manga among its kinds, chosen, and said to open in the reader; on a phone in Tamil (long) and Chinese, and on a television. */
@OptIn(ExperimentalTestApi::class)
class WebsiteComicsLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @Test fun comicsKind() {
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "tv" to "en")) runComposeUiTest {
            try {
                val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
                val tv = where == "tv"
                val p = object : Platform by real {
                    override val isTv = tv; override val hasTouch = !tv; override val hasWindow = false
                    override val keyed get() = tv
                    override suspend fun read(name: String): String? = null
                    override suspend fun write(name: String, text: String) {}
                }
                val s = Store(p, scope).also { runBlocking { it.start().join() } }
                runBlocking { Lang.use(lang) }
                val l = WebsiteKeeper.Looking("https://www.webtoons.com/en/", "site-w").apply {
                    SiteStep.entries.forEach { steps[it] = StepSaid(StepState.Done) }
                    steps[SiteStep.Video] = StepSaid(StepState.Done, tr("Comics: {1} pages in a chapter", 123))
                    map = SiteMap(works = true, rows = listOf(SiteRow("Daily", "https://www.webtoons.com/en/#1")), kind = MangaParts.KIND)
                }
                val (w, h) = if (tv) 960.dp to 540.dp else 390.dp to 844.dp
                setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides tv) {
                    Box(Modifier.size(w, h).background(Ink.base).padding(12.dp)) { Looking(l, Nav()) }
                } }
                waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                onNodeWithText(tr("Its titles show on Home and in Search, and open in Streamlah's reader.")).assertExists()
                onNodeWithText(tr("Comics: {1} pages in a chapter", 123)).assertExists()
                onNodeWithText(tr("Chapters")).assertExists(); onNodeWithText(tr("Pages")).assertExists(); onNodeWithText(tr("Video")).assertDoesNotExist()
                // Manga among the kinds, chosen; another chosen, it is that kind's.
                onNodeWithText(Media.Manga.label).assertExists()
                onNodeWithText(tr("Films")).performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                assertEquals("Movie", l.map?.kind)
                onNodeWithText(tr("Its titles show on Home and in Search, and play in Streamlah's player.")).assertExists()
                onNodeWithText(Media.Manga.label).performScrollTo().performClick(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                assertEquals(MangaParts.KIND, l.map?.kind)
                System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "website-comics-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
}
