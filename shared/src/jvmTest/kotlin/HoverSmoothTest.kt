package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** What a mouse passing over posters costs a computer, each frame drawn without a graphics chip: HOVER=1 prints it. */
@OptIn(ExperimentalTestApi::class)
class HoverSmoothTest {
    @Test fun passingOver() { if (System.getenv("HOVER") == null) return
        val pics = (0 until 12).map { n -> File("/tmp/hover-$n.png").also { f ->
            val b = java.awt.image.BufferedImage(500, 750, java.awt.image.BufferedImage.TYPE_INT_RGB); val r = java.util.Random(n.toLong())
            for (x in 0 until 500) for (y in 0 until 750) b.setRGB(x, y, java.awt.Color((x / 2 + r.nextInt(20)) % 256, (y / 3 + n * 17) % 256, (x + y) / 5 % 256).rgb); javax.imageio.ImageIO.write(b, "png", f) } }
        runSkikoComposeUiTest(androidx.compose.ui.geometry.Size(2200f, 1300f), Density(2f)) {
            val store = Store(DesktopPlatform(File("/tmp/none-hover"), File("/tmp/none-hover"), CoroutineScope(Dispatchers.Unconfined)), CoroutineScope(Dispatchers.Unconfined))
            runBlocking { store.start().join() }; Ink.use(Prefs())
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.fillMaxSize().background(Ink.base).padding(30.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(20.dp)) { for (y in 0..1) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { for (x in 0..5) { val n = y * 6 + x
                    PosterCard(Title("Title $n", "t$n", "s", pics[n].toURI().toString(), type = "Movie", year = 2000 + n), 150.dp) {} } } } } } }
            repeat(20) { Thread.sleep(60); waitForIdle() }
            if (System.getenv("LOOKS") != null) { onRoot().performMouseInput { moveTo(Offset(600f, 250f)); moveTo(Offset(604f, 252f)) }; waitForIdle()
                File(System.getenv("LOOKS")).mkdirs(); File(System.getenv("LOOKS"), "hover.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            mainClock.autoAdvance = false
            val cpu = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
            // The time of every thread's work, not the clock's: other programs don't count.
            fun spent() = cpu.getThreadCpuTime(cpu.allThreadIds).filter { it > 0 }.sum()
            fun idle(n: Int) = (1..n).map { val s = spent(); mainClock.advanceTimeByFrame(); spent() - s }
            fun sweep(): List<Long> { val all = mutableListOf<Long>()
                for (k in 0 until 6) { onRoot().performMouseInput { moveTo(Offset(200f + k * 332f, 250f)); moveTo(Offset(204f + k * 332f, 252f)) }; all += idle(8) }
                return all + idle(20) }
            repeat(2) { sweep() }; val rest = mutableListOf<Double>(); val over = mutableListOf<Double>()
            // In turn, so a busy moment falls on both alike.
            repeat(5) { rest += idle(20).average() / 1e6; over += sweep().average() / 1e6 }
            println("HOVER a frame at rest ${"%.2f".format(rest.sorted()[2])} ms, with the mouse passing over ${"%.2f".format(over.sorted()[2])} ms")
        }
    }
}
