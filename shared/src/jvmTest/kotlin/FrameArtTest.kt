package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.test.*

/** Every frame and moving picture drawn still, moving (a moment in), and small, into /tmp/frames-art/all.png to be looked at. */
@OptIn(ExperimentalTestApi::class)
class FrameArtTest {
    @Test fun all() = runDesktopComposeUiTest(1560, 1720) {
        val frames = frameArtIds
        val pictures = pictureArtIds
        assertEquals(setOf("bronze", "silver", "gold", "platinum", "diamond", "mythic", "legend", "lunar", "raya", "songkran", "sakura", "moon",
            "deepavali", "abyss", "christmas", "frostbound", "host", "stargazer", "binger", "phoenix", "overclock", "friendly", "nightowl", "dayone",
            "supporter", "seraph", "founder", "moderator", "vinyl", "headphones", "equaliser", "goldrecord"), frames.toSet())
        assertEquals(listOf("robot", "cat", "ghost", "slime"), pictures)
        assertEquals(0f, frameReach(null)); assertEquals(0f, frameReach("nothing"))
        val team = setOf("founder", "moderator")
        frames.forEach { assertTrue(frameReach(it) in (if (it in team) 1.2f..1.4f else 0.05f..0.65f), it) }
        // Small, every frame stays within 0.65 (the team's draw their compact form); big, as without a size.
        frames.forEach { f ->
            assertTrue(frameReach(f, 30.dp) in 0.05f..0.65f, f); assertTrue(frameReach(f, 71.dp) in 0.05f..0.65f, f)
            assertEquals(frameReach(f), frameReach(f, 72.dp), f); assertEquals(frameReach(f), frameReach(f, 150.dp), f)
        }
        assertEquals(0f, frameReach(null, 30.dp)); assertEquals(0f, frameReach("nothing", 30.dp))

        mainClock.autoAdvance = false
        val cell = 170.dp; val face = 76.dp
        val withPictures = listOf("silver" to "robot", "gold" to "cat", "abyss" to "ghost", "host" to "slime", null to "robot", "nothing" to "cat")
        setContent {
            Column(Modifier.background(Color(0xFF0B0C0F)).padding(8.dp)) {
                for (moving in listOf(false, true)) {
                    for (row in frames.chunked(9)) Row { for (f in row) Box(Modifier.size(cell), Alignment.Center) { FramedFace(f, null, face, moving) { Face(f) } } }
                    Row { for ((f, p) in withPictures) Box(Modifier.size(cell), Alignment.Center) { FramedFace(f, p, face, moving) { Face(f) } } }
                    Spacer(Modifier.height(12.dp))
                }
                // Small, still, as in lists and chat.
                for (small in listOf(48.dp, 28.dp)) for (row in frames.chunked(if (small > 40.dp) 16 else 26)) Row {
                    for (f in row) Box(Modifier.size(small * 2), Alignment.Center) { FramedFace(f, null, small, false) { Face(f) } }
                }
            }
        }
        mainClock.advanceTimeBy(1_300)
        val png = org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes
        File("/tmp/frames-art").mkdirs(); File("/tmp/frames-art/all.png").writeBytes(png)
    }

    /** Big, as on a profile page, to look at the detail: /tmp/frames-art/big.png. */
    @Test fun big() = runDesktopComposeUiTest(1600, 1950) {
        mainClock.autoAdvance = false
        val items = frameArtIds.map { it to null } + pictureArtIds.map { null to it }
        setContent {
            Column(Modifier.background(Color(0xFF17191E))) {
                for (row in items.chunked(6)) Row { for ((f, p) in row) Box(Modifier.size(265.dp, 320.dp), Alignment.Center) { FramedFace(f, p, 150.dp, true) { Face(f) } } }
            }
        }
        mainClock.advanceTimeBy(700)
        val png = org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes
        File("/tmp/frames-art").mkdirs(); File("/tmp/frames-art/big.png").writeBytes(png)
    }

    /** The team's frames big (as on a profile page) moving at a few moments and still, then small: /tmp/frames-art-team/team-<ms>.png. */
    @Test fun team() = runDesktopComposeUiTest(2200, 3000) {
        mainClock.autoAdvance = false
        val team = listOf("founder", "moderator")
        assertTrue(team.all { it in frameArtIds })
        setContent {
            // Twice as sharp, to see the detail.
            CompositionLocalProvider(LocalDensity provides Density(2f)) { Column(Modifier.background(Color(0xFF17191E))) {
                for (moving in listOf(true, false)) Row { for (f in team) Box(Modifier.size(500.dp, 460.dp), Alignment.Center) { FramedFace(f, null, 120.dp, moving) { Face(f) } } }
                // Small (compact), as in a party's chat and lists (still) and on Home (moving), each in a box of its reach
                // (outlined) beside a name, to see that nothing spreads over it; then just big enough for the full form.
                for (moving in listOf(false, true)) Row(verticalAlignment = Alignment.CenterVertically) {
                    for (f in team) for (small in listOf(30.dp, 50.dp, 72.dp)) {
                        val room = small * (1 + 2 * frameReach(f, small))
                        Box(Modifier.padding(6.dp).size(room).border(1.dp, Color(0x33FFFFFF)), Alignment.Center) { FramedFace(f, null, small, moving) { Face(f) } }
                    }
                }
            } }
        }
        File("/tmp/frames-art-team").mkdirs()
        var at = 0L
        for (ms in listOf(0L, 450L, 1100L, 1800L, 2600L)) {
            mainClock.advanceTimeBy(ms - at); at = ms
            val png = org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes
            File("/tmp/frames-art-team/team-$ms.png").writeBytes(png)
        }
    }
}

/** A stand-in for a person's picture: the mockups' face. */
@Composable
private fun Face(seed: String?) {
    val hue = ((seed?.hashCode() ?: 0) and 0xFFFF) % 360
    Box(Modifier.fillMaxSize().drawBehind {
        drawRect(Brush.linearGradient(listOf(Color.hsv(hue.toFloat(), .25f, 1f), Color.hsv(((hue + 25) % 360).toFloat(), .55f, .98f)), Offset.Zero, Offset(size.width, size.height)))
        val u = size.width / 100f
        drawRoundRect(Color(0xFF0B0C0F), Offset(32 * u, 40 * u), Size(10 * u, 14 * u), CornerRadius(6 * u))
        drawRoundRect(Color(0xFF0B0C0F), Offset(58 * u, 40 * u), Size(10 * u, 14 * u), CornerRadius(6 * u))
        drawArc(Color(0xFF0B0C0F), 20f, 140f, false, Offset(40 * u, 52 * u), Size(20 * u, 16 * u), style = Stroke(3 * u))
    })
}
