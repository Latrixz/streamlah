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

    /** What is drawn at the end is one pass, straight into what is shown: at twice the size that is most of the work of a weak chip. */
    @Test fun lastPassesAsOne() {
        for (u in all.filter { it.mode != Upscale.Off }) for ((w, h) in listOf(640 to 360, 1280 to 720, 1920 to 1080)) for ((ow, oh) in listOf(1280 to 720, 1920 to 1080, 3840 to 2160)) {
            val ps = passes(u); val p = MpvHooks.plan(ps, w, h, ow, oh)
            // The clamp reads what came before only at its own pixel, so it goes with it, unless that was a change of size.
            val prev = p.steps[p.steps.size - 2]; val same = prev.w == p.w && prev.h == p.h
            assertEquals(if (same) 2 else 1, p.last, "${u.word()} $w to $ow"); assertEquals(p.steps.size, p.before.size + p.last)
            // Nothing the last ones read is left undrawn.
            val drawn = p.before.map { it.out }.toSet() + 0
            p.steps.takeLast(p.last).forEachIndexed { i, s -> for ((n, slot) in s.reads) assertTrue(slot in drawn || i == 1 && slot == prev.out, "$n of ${u.word()}") }
            val g = MpvHooks.glesLast(ps, p)
            assertEquals(p.last, Regex("made = s\\d_hook\\(\\);").findAll(g).count())
        }
        // One that looks around itself isn't.
        val around = MpvHooks.parse("//!HOOK MAIN\n//!BIND HOOKED\nvec4 hook() { return HOOKED_tex(HOOKED_pos); }\n//!HOOK MAIN\n//!BIND HOOKED\nvec4 hook() { return HOOKED_texOff(vec2(1.0, 0.0)); }\n")
        assertEquals(1, MpvHooks.plan(around, 640, 360, 640, 360).last)
    }

    /** A network's pass reads each neighbour once. */
    @Test fun readsOnce() {
        val conv = passes(fast)[4]; assertEquals(18, Regex("go_\\d\\(-?\\d").findAll(conv.body).count())
        val g = MpvHooks.gles(conv)
        assertEquals(9, Regex("= conv2d_tf_near\\(").findAll(g).count()); assertTrue(!Regex("go_\\d\\(-?\\d").containsMatchIn(g))
        assertTrue("precision mediump float;" in g && "uniform highp vec2 conv2d_tf_size;" in g && "in highp vec2 at;" in g)
    }

    /** 1080p on a phone of 720p: every pass draws the pixels there are to see, no more; a video that fits is left alone. */
    @Test fun noLargerThanItIsShown() {
        val ps = MpvHooks.parse(MpvHooks.SHOWN_FIRST) + passes(fast)
        val p = MpvHooks.plan(ps, 1920, 1080, 1280, 720)
        assertEquals(1280 to 720, p.w to p.h); assertTrue(p.steps.all { it.w == 1280 && it.h == 720 }); assertEquals(1 + 3 + 4, p.steps.size)
        assertEquals(12, MpvHooks.plan(ps, 960, 540, 1920, 1080).steps.size); assertEquals(7, MpvHooks.plan(ps, 1920, 1080, 1920, 1080).steps.size)
    }

    /** Lightest: one small network over no more than 540 lines, and the whole video kept under what it adds. */
    @Test fun least() {
        for (m in Upscale.entries.filter { it != Upscale.Off }) {
            val u = Upscaling(m, least = true); val ps = MpvHooks.parse(MpvHooks.LEAST_FIRST) + passes(u) + MpvHooks.parse(MpvHooks.LEAST_LAST)
            fun plan(w: Int, h: Int, ow: Int, oh: Int) = MpvHooks.plan(ps, w, h, ow, oh)
            fun work(p: MpvHooks.Plan) = p.before.sumOf { it.w * it.h } + p.w * p.h
            for ((w, h) in listOf(1280 to 720, 1920 to 1080)) for ((ow, oh) in listOf(1280 to 720, 1920 to 1080, 2560 to 1440)) {
                val p = plan(w, h, ow, oh); val small = if (oh == 720) 640 to 360 else 960 to 540
                assertEquals(small.first * 2 to small.second * 2, p.w to p.h, "$w on $ow"); assertTrue(p.before.all { it.w to it.h == small }); assertEquals(5, p.before.size); assertEquals(2, p.last)
                // The whole video, not the small one, is what is added to.
                assertEquals(0, p.steps.last().reads.first { it.first == "SLWHOLE" }.second)
            }
            // Small already: seen as it is, what is added to it the same as without.
            assertEquals(1280 to 720, plan(640, 360, 1920, 1080).let { it.w to it.h }); assertEquals(4, plan(640, 360, 1920, 1080).before.size)
            // 1080p on a 1080p screen, which was the most work: a third or less of Fast's.
            if (m != Upscale.C) { val f = MpvHooks.plan(passes(Upscaling(m)), 1920, 1080, 1920, 1080); assertTrue(work(plan(1920, 1080, 1920, 1080)) * 5 < work(f) * 2, "${work(f)}") }
        }
    }

    /** Without a network: one pass, straight into what is shown, no larger than the screen nor than twice the video, and nothing kept between. */
    @Test fun simple() {
        for (m in Upscale.entries.filter { it != Upscale.Off }) {
            val s = listOf(MpvHooks.simple(m)); val ps = s.flatMap { MpvHooks.parse(it) }; assertTrue(MpvHooks.sized(s)); assertEquals(2, ps.size)
            for ((of, to) in listOf((640 to 360) to (1280 to 720), (1280 to 720) to (1920 to 1080), (1920 to 1080) to (1920 to 1080), (1920 to 1080) to (1280 to 720), (960 to 540) to (1920 to 1080))) {
                val p = MpvHooks.plan(ps, of.first, of.second, if (of.first == 640) 1920 else to.first, if (of.first == 640) 1080 else to.second)
                assertEquals(to, p.w to p.h, "$of"); assertEquals(1, p.steps.size); assertEquals(0, p.before.size); assertEquals(1, p.last); assertEquals(0, p.steps[0].reads.first { it.first == "HOOKED" }.second)
                assertEquals(1, Regex("made = s\\d_hook\\(\\);").findAll(MpvHooks.glesLast(ps, p)).count())
            }
        }
        assertTrue(!MpvHooks.sized(shaders(fast))); assertTrue(MpvHooks.sized(listOf(MpvHooks.LEAST_FIRST)))
        assertEquals(4, Upscale.entries.filter { it != Upscale.Off }.map { MpvHooks.simple(it) }.distinct().size)
    }

    @Test fun animeOnly() {
        assertTrue(Anime4K.drawnOver("Anime")); assertTrue(Anime4K.drawnOver("Cartoon")); assertTrue(!Anime4K.drawnOver("Movie")); assertTrue(!Anime4K.drawnOver(null))
    }
    /** Its mode and the rest are one word, and what was kept before there were modes still says the same. */
    @Test fun keptAsAWord() {
        for (u in all + Upscaling(Upscale.C, true, 85, false) + Upscaling(Upscale.B, strength = 85, least = true) + Upscaling(Upscale.B, strength = 85, least = true, simple = true)) assertEquals(u, Upscaling.of(u.word()))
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
