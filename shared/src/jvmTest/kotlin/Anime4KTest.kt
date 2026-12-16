package com.streamlah

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Anime4K's shaders read as mpv reads them, and laid out as Android's player draws them ([MpvHooks]). */
class Anime4KTest {
    private fun shaders(u: Upscale) = u.files.map { File("src/commonMain/composeResources/files/anime4k/Anime4K_$it.glsl").readText() }
    private fun passes(u: Upscale) = shaders(u).flatMap { MpvHooks.parse(it) }

    @Test fun everyFileIsThere() {
        for (u in Upscale.entries) for (s in shaders(u)) assertTrue("vec4 hook()" in s)
    }

    @Test fun readsPasses() {
        val clamp = MpvHooks.parse(shaders(Upscale.Fast)[0])
        assertEquals(listOf("MAIN", "MAIN", "PREKERNEL"), clamp.map { it.hook })
        assertEquals("STATSMAX", clamp[1].save); assertEquals(listOf("HOOKED", "STATSMAX"), clamp[1].binds)
        // Restore S: 4 passes, Upscale S: 5, each with its own body.
        assertEquals(3 + 4 + 5, passes(Upscale.Fast).size)
        assertTrue(passes(Upscale.Fast).all { "vec4 hook()" in it.body })
    }

    @Test fun sums() {
        val size = { n: String, c: Char -> when (n) { "OUTPUT" -> if (c == 'w') 1920f else 1080f; else -> if (c == 'w') 960f else 540f } }
        assertEquals(1f, MpvHooks.sum("OUTPUT.w MAIN.w / 1.200 > OUTPUT.h MAIN.h / 1.200 > *", size))
        assertEquals(1920f, MpvHooks.sum("conv2d_last_tf.w 2 *", size))
        assertEquals(0f, MpvHooks.sum("OUTPUT.w NATIVE.w / 2.0 < OUTPUT.h NATIVE.h / 2.0 < * OUTPUT.w NATIVE.w / 1.2 > OUTPUT.h NATIVE.h / 1.2 > * *", size))
    }

    @Test fun smallVideoDrawnTwiceAsLarge() {
        val p = MpvHooks.plan(passes(Upscale.Fast), 960, 540, 1920, 1080)
        assertEquals(1920 to 1080, p.w to p.h)
        // Every pass: clamp's two, restore's four, upscale's five, clamp's last.
        assertEquals(12, p.steps.size)
        // No pass draws into what it reads.
        for (s in p.steps) assertTrue(s.reads.none { it.second == s.out }, "pass ${s.pass}")
        // The clamp, last, reads the statistics made from the video before it was drawn larger.
        val last = p.steps.last(); assertEquals("PREKERNEL", passes(Upscale.Fast)[last.pass].hook)
        assertTrue(p.slots.size < 12, "slots ${p.slots.size}")
    }

    @Test fun videoAsLargeAsTheScreenOnlyMadeCleaner() {
        val p = MpvHooks.plan(passes(Upscale.Fast), 1920, 1080, 1920, 1080)
        assertEquals(1920 to 1080, p.w to p.h)
        assertEquals(3 + 4, p.steps.size)
    }

    @Test fun qualityDrawsDownToTheScreen() {
        // 1.5 times: drawn twice as large, then down to the screen before the last (small) network, which then has nothing to do.
        val p = MpvHooks.plan(passes(Upscale.Quality), 1280, 720, 1920, 1080)
        assertEquals(1920 to 1080, p.w to p.h)
        // 480p on a 4K screen: twice and twice again.
        val big = MpvHooks.plan(passes(Upscale.Quality), 854, 480, 3416, 1920)
        assertTrue(big.w >= 3416 / 2 && big.w <= 3416, "${big.w}")
    }

    @Test fun glesShaderHasEverythingItReads() {
        for (pass in passes(Upscale.Quality)) {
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
}
