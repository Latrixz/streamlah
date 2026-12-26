package com.streamlah

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Anime4K's shaders read as mpv reads them, and laid out as Android's player draws them ([MpvHooks]). */
class Anime4KTest {
    private val fast = Upscaling(Upscale.A); private val quality = Upscaling(Upscale.A, best = true)
    private val all = Upscale.entries.flatMap { listOf(Upscaling(it), Upscaling(it, best = true)) }
    private fun shaders(u: Upscaling) = u.files.map { File("src/commonMain/composeResources/files/anime4k/Anime4K_$it.glsl").readText() }
    private fun passes(u: Upscaling) = shaders(u).flatMap { MpvHooks.parse(it) }

    @Test fun everyFileIsThere() {
        for (u in all) for (s in shaders(u)) assertTrue("vec4 hook()" in s)
    }

    @Test fun readsPasses() {
        val clamp = MpvHooks.parse(shaders(fast)[0])
        assertEquals(listOf("MAIN", "MAIN", "PREKERNEL"), clamp.map { it.hook })
        assertEquals("STATSMAX", clamp[1].save); assertEquals(listOf("HOOKED", "STATSMAX"), clamp[1].binds)
        // Restore S: 4 passes, Upscale S: 5, each with its own body.
        assertEquals(3 + 4 + 5, passes(fast).size)
        assertTrue(passes(fast).all { "vec4 hook()" in it.body })
    }

    @Test fun sums() {
        val size = { n: String, c: Char -> when (n) { "OUTPUT" -> if (c == 'w') 1920f else 1080f; else -> if (c == 'w') 960f else 540f } }
        assertEquals(1f, MpvHooks.sum("OUTPUT.w MAIN.w / 1.200 > OUTPUT.h MAIN.h / 1.200 > *", size))
        assertEquals(1920f, MpvHooks.sum("conv2d_last_tf.w 2 *", size))
        assertEquals(0f, MpvHooks.sum("OUTPUT.w NATIVE.w / 2.0 < OUTPUT.h NATIVE.h / 2.0 < * OUTPUT.w NATIVE.w / 1.2 > OUTPUT.h NATIVE.h / 1.2 > * *", size))
    }

    @Test fun smallVideoDrawnTwiceAsLarge() {
        val p = MpvHooks.plan(passes(fast), 960, 540, 1920, 1080)
        assertEquals(1920 to 1080, p.w to p.h)
        // Every pass: clamp's two, restore's four, upscale's five, clamp's last.
        assertEquals(12, p.steps.size)
        // No pass draws into what it reads.
        for (s in p.steps) assertTrue(s.reads.none { it.second == s.out }, "pass ${s.pass}")
        // The clamp, last, reads the statistics made from the video before it was drawn larger.
        val last = p.steps.last(); assertEquals("PREKERNEL", passes(fast)[last.pass].hook)
        assertTrue(p.slots.size < 12, "slots ${p.slots.size}")
    }

    @Test fun videoAsLargeAsTheScreenOnlyMadeCleaner() {
        val p = MpvHooks.plan(passes(fast), 1920, 1080, 1920, 1080)
        assertEquals(1920 to 1080, p.w to p.h)
        assertEquals(3 + 4, p.steps.size)
    }

    @Test fun qualityDrawsDownToTheScreen() {
        // 1.5 times: drawn twice as large, then down to the screen before the last (small) network, which then has nothing to do.
        val p = MpvHooks.plan(passes(quality), 1280, 720, 1920, 1080)
        assertEquals(1920 to 1080, p.w to p.h)
        // 480p on a 4K screen: twice and twice again.
        val big = MpvHooks.plan(passes(quality), 854, 480, 3416, 1920)
        assertTrue(big.w >= 3416 / 2 && big.w <= 3416, "${big.w}")
    }

    @Test fun glesShaderHasEverythingItReads() {
        for (pass in passes(quality)) {
            val g = MpvHooks.gles(pass)
            assertTrue(g.startsWith("#version 300 es"))
            for (n in pass.binds) assertTrue("uniform sampler2D ${n}_raw;" in g)
            assertTrue("#define HOOKED_tex(pos)" in g)
            // What it hooks is there by its own name too: Clamp_Highlights reads MAIN_texOff having bound only HOOKED.
            assertTrue("#define ${pass.hook}_texOff(off)" in g)
        }
    }

    @Test fun animeOnly() {
        assertTrue(Anime4K.drawnOver("Anime")); assertTrue(Anime4K.drawnOver("Cartoon")); assertTrue(!Anime4K.drawnOver("Movie")); assertTrue(!Anime4K.drawnOver(null))
    }
    /** Its mode and the rest are one word, and what was kept before there were modes still says the same. */
    @Test fun keptAsAWord() {
        for (u in all + Upscaling(Upscale.C, true, 85, false)) assertEquals(u, Upscaling.of(u.word()))
        assertEquals(fast, Upscaling.of("Fast")); assertEquals(quality, Upscaling.of("Quality")); assertEquals(Upscaling(), Upscaling.of("Off")); assertEquals(Upscaling(), Upscaling.of("Later"))
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        assertEquals(quality, json.decodeFromString<Prefs>("""{"upscale":"Quality"}""").upscale)
    }
    /** Mixed with the video as it is only where it must be; a number is one a shader reads. */
    @Test fun mixed() {
        val s = listOf("a", "b")
        assertEquals(s, Anime4K.mixed(s, 1f, -1f)); assertEquals(emptyList(), Anime4K.mixed(emptyList(), .5f, .5f))
        val m = Anime4K.mixed(s, .85f, .25f); assertEquals(4, m.size); assertTrue("SAVE SLPLAIN" in m[0] && "0.2500 ? 0.0 : 0.8500" in m[3])
        assertEquals("-1.0000", EffectShader.said(-1f)); assertEquals("0.0001", EffectShader.said(.0001f))
    }
    /** The line over a video that fits, fills, is stretched and is made larger. */
    @Test fun compared() {
        fun near(a: Float, b: Float) = assertEquals(b, a, .002f)
        // 16:9 whole on a wider phone: black beside it.
        compareAt(.5f, 2000f, 900f, 16f / 9, Fit.Fit, Zoom()).let { near(it.video, .5f); near(it.from, .1f); near(it.to, .9f) }
        compareAt(.3f, 2000f, 900f, 16f / 9, Fit.Fit, Zoom()).let { near(it.video, .25f); near(it.shown, .25f); near(it.box, .3f) }
        near(compareAt(0f, 2000f, 900f, 16f / 9, Fit.Fit, Zoom()).video, 0f)
        near(compareAt(.3f, 2000f, 900f, 16f / 9, Fit.Stretch, Zoom()).video, .3f)
        // Filling: a wide film's sides are off a 4:3 screen.
        compareAt(0f, 800f, 600f, 2f, Fit.Zoom, Zoom()).let { near(it.video, 1f / 6); near(it.shown, 0f) }
        // Twice as large about the middle: its quarter is the screen's left edge.
        near(compareAt(0f, 1600f, 900f, 16f / 9, Fit.Fit, Zoom(2f)).video, .25f)
        // 4:3 chosen: a box in the middle.
        compareAt(.5f, 1600f, 900f, 16f / 9, Fit.Classic, Zoom()).let { near(it.from, .125f); near(it.box, .5f) }
    }
}
