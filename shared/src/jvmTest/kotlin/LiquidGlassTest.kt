package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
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

    /** A drawer over a page kept for it is frosted, takes the page's colour, and once gone nothing is kept any more; over none (a video) it is a thick pane, and without glass solid. */
    @Test fun drawersAreFrosted() = runComposeUiTest {
        Ink.springs = false; Ink.use(Prefs(room = Room.Glass)); var open by mutableStateOf<String?>(null); var over by mutableStateOf(true); var behind: Behind? = null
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
        assertTrue(solid.red > Ink.panel.red + .04f && solid.red - solid.green < .1f, "Not a thick pane with nothing kept: $solid")
        Ink.use(Prefs()); waitForIdle(); val plain = at(pixels("drawer-plain"), 195, 330); assertTrue(abs(plain.red - Ink.panel.red) < .02f && abs(plain.blue - Ink.panel.blue) < .02f, "See-through without glass: $plain"); Ink.use(Prefs(room = Room.Glass)); waitForIdle()
        over = true; waitForIdle(); open = null; waitForIdle(); assertTrue(behind!!.seen == 0, "Still kept, its drawer gone")
    }

    /** The Classic bar is glass too with glass on, any theme's: the page shows through it; without glass it is solid, as it was. */
    @Test fun classicBarIsGlass() = runComposeUiTest {
        Ink.springs = false; Ink.use(Prefs(glassy = true))
        setContent {
            val layer = rememberGraphicsLayer(); val b = remember { Behind(layer) }; val s = remember { Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope) }
            CompositionLocalProvider(LocalStore provides s) { Box(Modifier.size(390.dp, 400.dp)) {
                Box(Modifier.fillMaxSize().keptBehind(b).drawBehind { drawRect(Color.Red) })
                CompositionLocalProvider(LocalBehind provides b) { Box(Modifier.fillMaxWidth().align(androidx.compose.ui.Alignment.BottomCenter)) { TabsRow(Dock.Classic, false, listOf(Tab.Home, Tab.Search, Tab.Library), remember { Nav() }, Modifier.align(androidx.compose.ui.Alignment.BottomCenter)) {} } }
            } }
        }
        waitForIdle(); val bar = onNodeWithTag("tabs").getBoundsInRoot(); val x = ((bar.left + bar.right) / 2).value.toInt(); val y = bar.top.value.toInt() + 5
        val glass = at(pixels("classic-glass"), x, y); assertTrue(glass.red > Ink.panel.red + .15f && glass.red > glass.green + .1f, "Not the page through it: $glass")
        Ink.use(Prefs()); waitForIdle(); val plain = at(pixels("classic-solid"), x, y); assertTrue(abs(plain.red - Ink.panel.red) < .02f && abs(plain.blue - Ink.panel.blue) < .02f, "See-through without glass: $plain")
    }

    /** A computer's rail has the page beside it, not beneath: its glass shows the page going on, mirrored at its edge, blurred as Blur is set, and goes along with it; from the right in Arabic (the owner: no setting of the glass did anything to it). */
    @Test fun railIsGlassBesideThePage() { for (rtl in listOf(false, true)) runComposeUiTest {
        fun set(blur: Int) = Ink.use(Prefs(room = Room.Glass).withLights { it.copy(glass = it.glass.turned { d -> d.copy(blur = blur, clear = 100) }) })
        set(50); val s = LazyListState()
        setContent {
            val one = rememberGraphicsLayer(); val two = rememberGraphicsLayer(); val whole = remember { Behind(one) }; val beside = remember { Behind(two, whole) }
            CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides if (rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) {
                Row(Modifier.size(390.dp, 400.dp).ground().keptBehind(whole)) {
                    Box(Modifier.zIndex(1f).width(76.dp).fillMaxHeight(), Alignment.Center) { CompositionLocalProvider(LocalBehind provides beside) { Box(Modifier.size(60.dp, 300.dp).glassy(RoundedCornerShape(30.dp))) } }
                    LazyColumn(Modifier.weight(1f).fillMaxHeight().keptBehind(beside), s) {
                        item { Box(Modifier.fillMaxWidth().height(400.dp).background(Color.Red)) }
                        item { Box(Modifier.fillMaxWidth().height(400.dp).drawBehind { val h = 6.dp.toPx(); var y = 0f; while (y < size.height) { drawRect(if ((y / h).toInt() % 2 == 0) Color.White else Color.Black, Offset(0f, y), Size(size.width, h)); y += h } }) }
                        item { Box(Modifier.fillMaxWidth().height(400.dp).background(Color.Blue)) }
                    }
                }
            }
        }
        val x = if (rtl) 390 - 38 else 38; val side = if (rtl) "right" else "left"
        val red = at(pixels("rail-$side-red"), x, 200); assertTrue(red.red > red.blue + .2f, "The page isn't in the rail's glass: $red")
        runOnIdle { runBlocking { s.scrollToItem(1) } }
        fun spread(name: String): Float { val b = pixels(name); return (180..220).map { at(b, x, it).green }.let { it.max() - it.min() } }
        set(0); val sharp = spread("rail-$side-sharp"); set(100); val soft = spread("rail-$side-soft")
        assertTrue(sharp > soft + .1f, "Blur does nothing to it: $sharp, then $soft")
        runOnIdle { runBlocking { s.scrollToItem(2) } }
        val blue = at(pixels("rail-$side-blue"), x, 200); assertTrue(blue.blue > blue.red + .2f, "It stayed as the page went on: $blue")
    } }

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
    /** The switch under a page's top buttons (AniList | MyAnimeList) over a white cover: its pill is there and the choice not lit can be read; few choices, and more than fit. Kept behind or not. */
    @Test fun switchReadsOverWhiteArt() {
        for (kept in listOf(true, false)) for (names in listOf(listOf("AniList", "MyAnimeList"), List(8) { "MyAnimeList" })) runComposeUiTest {
            Ink.use(Prefs(room = Room.Glass))
            setContent {
                val layer = rememberGraphicsLayer(); val b = remember { if (kept) Behind(layer) else null }
                CompositionLocalProvider(LocalStore provides remember { Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope) }, LocalType provides rememberType()) { Box(Modifier.size(390.dp, 400.dp).ground()) {
                    LazyColumn(Modifier.fillMaxSize().keptBehind(b), rememberLazyListState()) { item { Box(Modifier.fillMaxWidth().height(900.dp).background(Color.White)) } }
                    HeadBar(rememberLazyListState(), 20.dp, b, { SwitchLine(names, 1, overArt = true) {} }) { Box(Modifier.size(200.dp, 44.dp).glassy(RoundedCornerShape(22.dp))) }
                } }
            }
            val shot = pixels("switch-${names.size}-$kept")
            // Between the pill's edge and the first word; the line is 64dp down, 44 high.
            val pill = at(shot, 32, 86); val light = pill.luminance()
            val contrast = (Ink.ivory.luminance() * .88f + light * .12f + .05f) / (light + .05f)
            assertTrue(contrast > 3.5f, "Words lost on it: $pill, $contrast (${names.size}, kept $kept)")
        }
    }
    /** A computer's and a television's row at the top of Explore (its category, the switch, Filters) over a bright picture (the owner's screenshot: AniList and MyAnimeList lost on a cover): with glass, without it, and on lighter graphics. */
    @Test fun wideRowReadsOverWhiteArt() { for (room in listOf(Room.Glass, Prefs().room)) for (lite in listOf(false, true)) runComposeUiTest {
        Ink.use(Prefs(room = room)); val was = Lite.on; Lite.on = lite
        try {
            setContent { CompositionLocalProvider(LocalStore provides remember { Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope) }, LocalType provides rememberType()) { androidx.compose.foundation.layout.Row(Modifier.size(700.dp, 60.dp).background(Color.White)) {
                Chip("Manga", false, overArt = true) {}; SlidingChoice(listOf("AniList", "MangaBaka"), 1, Modifier.overArt(RoundedCornerShape(18.dp)), 36.dp, Color.Transparent, bright = Ink.glass) {}
            } } }
            val shot = pixels("wide-row-$room-$lite")
            // Before the first word of each.
            val chip = at(shot, 9, 18); val x = (onNodeWithText("AniList").fetchSemanticsNode().boundsInRoot.left / density.density).toInt() - 5; val pill = at(shot, x, 18)
            val words = if (Ink.glass) Ink.ivory.copy(alpha = .88f).compositeOver(pill) else Ink.mute
            fun against(a: Color, b: Color) = (maxOf(a.luminance(), b.luminance()) + .05f) / (minOf(a.luminance(), b.luminance()) + .05f)
            assertTrue(against(Ink.ivory, chip) > 3.5f, "$room, lite $lite: the category lost on $chip"); assertTrue(against(words, pill) > 3.5f, "$room, lite $lite: the words lost on $pill, ${against(words, pill)}")
        } finally { Lite.on = was }
    } }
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
