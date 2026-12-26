package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** Glass laid over a page (LiquidGlass.kt): the page beneath it blurred, following it as it moves; without one, the tint it was. */
@OptIn(ExperimentalTestApi::class)
class LiquidGlassTest {
    private val list = LazyListState()
    private var sunk by mutableStateOf(0f)

    private fun ComposeUiTest.page(light: Boolean = false, kept: Boolean = true) {
        Ink.use(Prefs(room = if (light) Room.Light else Room.Glass, glassy = light))
        setContent {
            val layer = rememberGraphicsLayer(); val behind = remember { if (kept) Behind(layer) else null }
            Box(Modifier.size(390.dp, 400.dp).ground()) {
                LazyColumn(Modifier.fillMaxSize().keptBehind(behind), list) {
                    // Thin stripes, then red, then blue.
                    item { Box(Modifier.fillMaxWidth().height(400.dp).drawBehind { val s = 4.dp.toPx(); var x = 0f; while (x < size.width) { drawRect(Color.White, Offset(x, 0f), Size(s, size.height)); drawRect(Color.Black, Offset(x + s, 0f), Size(s, size.height)); x += s * 2 } }) }
                    item { Row(Modifier.fillMaxWidth().height(400.dp)) { for (c in listOf(Color.Red, Color(0xFFFFC24A), Color(0xFF2F9E62), Color.Red)) Box(Modifier.weight(1f).fillMaxHeight().background(c)) } }
                    item { Box(Modifier.fillMaxWidth().height(400.dp).background(Color.Blue)) }
                }
                CompositionLocalProvider(LocalBehind provides behind) {
                    Box(Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = sunk }.padding(bottom = 40.dp).size(300.dp, 60.dp).glassy(RoundedCornerShape(30.dp)))
                }
            }
        }
        waitForIdle()
    }
    private fun ComposeUiTest.pixels(name: String): org.jetbrains.skia.Bitmap {
        waitForIdle(); val b = onRoot().captureToImage().asSkiaBitmap()
        System.getenv("LOOKS")?.let { File(it).mkdirs(); File(it, "liquid-$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(b).encodeToData()!!.bytes) }
        return b
    }
    private fun ComposeUiTest.at(b: org.jetbrains.skia.Bitmap, x: Int, y: Int): Color = Color(b.getColor((x * density.density).toInt(), (y * density.density).toInt()))
    /** The bar's middle line is 70dp up from the foot of the 400dp page. */
    private val bar = 330

    @Test fun blursWhatIsBeneath() = runComposeUiTest {
        page(); val b = pixels("stripes")
        fun spread(y: Int) = (150..200).map { at(b, it, y).green }.let { it.max() - it.min() }
        assertTrue(spread(150) > .9f, "The page itself lost its stripes: ${spread(150)}")
        assertTrue(spread(bar) < .1f, "Stripes still show through the glass: ${spread(bar)}")
        // Grey of the stripes comes through: it isn't only the tint.
        assertTrue(at(b, 195, bar).green > .2f, "Nothing comes through: ${at(b, 195, bar)}")
    }

    @Test fun followsThePage() = runComposeUiTest {
        page()
        runBlocking { list.scrollToItem(1) }; val red = at(pixels("colours"), 60, bar)
        assertTrue(red.red > red.blue + .2f, "Not the red beneath it: $red")
        runBlocking { list.scrollToItem(2) }; val blue = at(pixels("blue"), 60, bar)
        assertTrue(blue.blue > blue.red + .2f, "Still what was beneath before the page moved: $blue")
    }

    @Test fun followsAsItSinks() = runComposeUiTest {
        page()
        // The seam of red and blue: blue under the bar's place, red 200dp above it.
        runBlocking { list.scrollToItem(1, (200 * density.density).toInt()) }; val low = at(pixels("low"), 60, bar)
        sunk = -200 * density.density; val high = at(pixels("high"), 60, bar - 200)
        assertTrue(low.blue > low.red + .2f && high.red > high.blue + .2f, "Glass that moved shows its old place: $low, $high")
    }

    /** Near its edge the glass shows what is further in: a seam lying just inside the bar's top edge isn't there where it would be, unbent. */
    @Test fun bendsAtItsEdges() = runComposeUiTest {
        page()
        // The seam 3dp under the bar's top (300): red above it, blue below.
        runBlocking { list.scrollToItem(1, (97 * density.density).toInt()) }; val b = pixels("bent")
        val edge = at(b, 90, 302); val under = at(b, 90, bar)
        assertTrue(edge.blue > edge.red, "Unbent, the edge is as red as what lies there: $edge"); assertTrue(under.blue > under.red + .2f, "$under")
    }

    @Test fun lightThemeStaysReadable() = runComposeUiTest {
        page(light = true); runBlocking { list.scrollToItem(2) }; val b = pixels("light"); val c = at(b, 195, bar)
        assertTrue(c.red > .6f && c.green > .6f, "Too dark for a light theme's icons: $c")
        assertTrue(abs(c.blue - c.red) > .05f, "Nothing comes through: $c")
    }

    @Test fun onlyATintWithNothingKept() = runComposeUiTest {
        page(kept = false); val b = pixels("tint")
        assertTrue((150..200).map { at(b, it, bar).green }.let { it.max() - it.min() } > .1f)
    }

    /** A drawer over a page kept for it is frosted, takes the page's colour, and once gone nothing is kept any more; over none, it is solid. */
    @Test fun drawersAreFrosted() = runComposeUiTest {
        Ink.use(Prefs(room = Room.Glass)); var open by mutableStateOf<String?>(null); var over by mutableStateOf(true); var behind: Behind? = null
        setContent {
            val layer = rememberGraphicsLayer(); val b = remember { Behind(layer) }; behind = b
            CompositionLocalProvider(LocalWide provides false) { Box(Modifier.size(390.dp, 400.dp)) {
                Box(Modifier.fillMaxSize().keptBehind(b).drawBehind { drawRect(Color.Red) })
                CompositionLocalProvider(LocalBehind provides if (over) b else null) { Slides(open) { _, slide -> Drawer({}, slide, 340.dp) { Box(Modifier.height(200.dp).fillMaxWidth()) } } }
            } }
        }
        waitForIdle(); assertTrue(behind!!.seen == 0, "Kept with nothing over it")
        open = "x"; waitForIdle(); val frosted = at(pixels("drawer"), 195, 330)
        assertTrue(behind!!.seen == 1 && frosted.red > Ink.panel.red + .08f, "Not the page through it: $frosted")
        over = false; waitForIdle(); val solid = at(pixels("drawer-solid"), 195, 330)
        assertTrue(abs(solid.red - Ink.panel.red) < .02f && abs(solid.blue - Ink.panel.blue) < .02f, "See-through with nothing kept: $solid")
        over = true; waitForIdle(); open = null; waitForIdle(); assertTrue(behind!!.seen == 0, "Still kept, its drawer gone")
    }

    /** Buttons at a page's top are glass over that page: it goes by beneath them. */
    @Test fun headButtonsShowThePage() = runComposeUiTest {
        Ink.use(Prefs(room = Room.Glass))
        setContent {
            val layer = rememberGraphicsLayer(); val b = remember { Behind(layer) }
            CompositionLocalProvider(LocalStore provides remember { Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope) }) { Box(Modifier.size(390.dp, 400.dp).ground()) {
                LazyColumn(Modifier.fillMaxSize().keptBehind(b), list) { for (c in listOf(Color.Red, Color.Blue)) item { Box(Modifier.fillMaxWidth().height(500.dp).background(c)) } }
                HeadBar(list, 20.dp, b) { Box(Modifier.size(200.dp, 44.dp).glassy(RoundedCornerShape(22.dp))) }
            } }
        }
        val red = at(pixels("head"), 120, 32); runBlocking { list.scrollToItem(1) }; val blue = at(pixels("head-on"), 120, 32)
        assertTrue(red.red > red.blue + .2f && blue.blue > blue.red + .2f, "Not what is beneath: $red, $blue")
    }
    /** Where the page lies on a light of its own (Home's, Explore's), so does the glass over it; another tab's, and it goes along. */
    @Test fun liesOnThePagesOwnGround() = runComposeUiTest {
        Ink.use(Prefs(room = Room.Glass)); var c by mutableStateOf(Color.Red)
        setContent { val ground = remember(c) { val own = c; val d: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = { drawRect(own) }; d }
            CompositionLocalProvider(LocalStore provides remember { Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope) }, LocalPageGround provides ground) {
                val b = rememberBehind()!!
                Box(Modifier.size(390.dp, 400.dp).drawBehind(ground)) { Box(Modifier.fillMaxSize().keptBehind(b)); CompositionLocalProvider(LocalBehind provides b) { Box(Modifier.align(Alignment.Center).size(200.dp, 60.dp).glassy(RoundedCornerShape(30.dp))) } }
            } }
        val red = at(pixels("ground"), 195, 200); c = Color.Blue; val blue = at(pixels("ground-next"), 195, 200)
        assertTrue(red.red > red.blue + .2f && blue.blue > blue.red + .2f, "Not the page's own ground: $red, $blue")
    }
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
}
