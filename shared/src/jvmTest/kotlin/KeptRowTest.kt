package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.math.abs
import kotlin.test.*

/** Home's rows on a television, each kept as a picture of its own ([kept]): the ring around View more is whole. Pictures: LOOKS=<folder>. */
@OptIn(ExperimentalTestApi::class)
class KeptRowTest {
    @Test fun viewMoreRingWhole() { for (lang in listOf("en", "ta", "my")) for (thick in listOf(false, true)) for (scale in listOf(1f, 2f)) runComposeUiTest {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
            val s = Store(object : Platform by real {
                override val isTv = true; override val hasTouch = false; override val hasWindow = false; override val keyed get() = true
                override suspend fun read(name: String): String? = null
                override suspend fun write(name: String, text: String) {}
                override suspend fun fetch(url: String): String = throw Exception("HTTP 404")
            }, scope).also { runBlocking { it.start().join() } }
            runBlocking { Lang.use(lang) }
            val titles = List(8) { Title("Film $it", "/$it", "x/S", type = "Movie") }
            setContent { CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides Density(scale), LocalStore provides s, LocalType provides rememberType(), LocalWide provides true) { CompositionLocalProvider(LocalCardLook provides cardLook.copy(thickRing = thick)) {
                LazyColumn(Modifier.size(700.dp, 500.dp).background(Ink.base)) {
                    item { Spacer(Modifier.height(20.dp)) }
                    items(2) { n -> Box(Modifier.testTag("row$n").kept()) { TitleRow("Row $n", titles, 90.dp, 24.dp, {}, onAll = {}) {} } }
                    item { Box(Modifier.testTag("plain")) { TitleRow("Plain", titles, 90.dp, 24.dp, {}, onAll = {}) {} } }
                }
            } } }
            waitForIdle()
            fun at(tag: String): Rect = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            fun tall(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().size.height
            if (scale == 1f) assertEquals(tall("plain"), tall("row0"), "a kept row takes the room it did"); assertEquals(at("row0").bottom, at("row1").top)
            val more = onAllNodes(hasText(tr("View more")) and hasClickAction())[1]
            more.requestFocus(); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
            val b = more.fetchSemanticsNode().boundsInRoot
            val shot = onRoot().captureToImage(); val px = shot.toPixelMap()
            System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "view-more-$lang-$thick-$scale.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(shot.asSkiaBitmap()).encodeToData()!!.bytes) }
            // How much of the ring is there above the button and below it, straight up and down from its middle.
            val reach = (10 * scale).toInt(); val x = b.center.x.toInt()
            fun ring(from: Int) = (from until from + reach).sumOf { y -> val c = px[x, y]; (abs(c.red - Ink.base.red) + abs(c.green - Ink.base.green) + abs(c.blue - Ink.base.blue)).toDouble() }
            val above = ring(b.top.toInt() - reach); val below = ring(b.bottom.toInt() + 1)
            val full = (abs(Ink.pandan.red - Ink.base.red) + abs(Ink.pandan.green - Ink.base.green) + abs(Ink.pandan.blue - Ink.base.blue)) * 3.0 * scale * (if (thick) 2 else 1)
            assertTrue(above > full * .85, "$lang thick=$thick x$scale: the ring's top is cut, $above of $full (below $below)")
            assertTrue(below > full * .85, "$lang thick=$thick x$scale: the ring's foot is cut, $below of $full")
        } finally { runBlocking { Lang.use("en") }; scope.cancel() }
    } }
}
