package com.streamlah

import org.jetbrains.skia.*
import kotlin.test.*

/** The player's video effects: every look is a shader Skia takes, and each does to a picture what it says. */
class VideoEffectsTest {
    /** A picture with a bit of everything: a sky, a sun, a dark hill with an edge. */
    private fun scene(): Image = Surface.makeRasterN32Premul(160, 90).run {
        canvas.clear(0xFF6EA8D8.toInt())
        canvas.drawCircle(110f, 30f, 16f, Paint().apply { color = 0xFFFFC94A.toInt() })
        canvas.drawRect(Rect.makeXYWH(0f, 55f, 160f, 35f), Paint().apply { color = 0xFF203828.toInt() })
        makeImageSnapshot()
    }

    /** [e] over [from] as the computer's player draws it ([MpvPicture]), and the average colour of what came out. */
    private fun through(from: Image, e: VideoEffects, t: Float = 0f): Triple<Float, Float, Float> {
        val effect = RuntimeEffect.makeForShader(EffectShader.skia(e.look))
        val (bri, con, sat, gam) = e.dials.toList()
        val build = RuntimeShaderBuilder(effect)
        build.child("image", from.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, null))
        build.uniform("px", 1f / from.width, 1f / from.height); build.uniform("t", t); build.uniform("bri", bri); build.uniform("con", con); build.uniform("sat", sat); build.uniform("gam", gam)
        val out = Surface.makeRasterN32Premul(from.width, from.height)
        out.canvas.drawRect(Rect.makeWH(from.width.toFloat(), from.height.toFloat()), Paint().apply { shader = build.makeShader(null) })
        return mean(out.makeImageSnapshot())
    }
    private fun mean(i: Image): Triple<Float, Float, Float> {
        val b = Bitmap.makeFromImage(i)
        var r = 0f; var g = 0f; var bl = 0f; val n = i.width * i.height
        for (y in 0 until i.height) for (x in 0 until i.width) { val c = b.getColor(x, y); r += (c shr 16 and 255) / 255f; g += (c shr 8 and 255) / 255f; bl += (c and 255) / 255f }
        return Triple(r / n, g / n, bl / n)
    }

    @Test fun everyLookIsAShader() {
        for (l in VideoLook.entries) assertNotNull(runCatching { RuntimeEffect.makeForShader(EffectShader.skia(l)) }.getOrElse { fail("$l: ${it.message}") })
    }

    @Test fun eachDoesWhatItSays() {
        val s = scene(); val plain = mean(s)
        fun near(a: Triple<Float, Float, Float>, b: Triple<Float, Float, Float>) = listOf(a.first - b.first, a.second - b.second, a.third - b.third).all { kotlin.math.abs(it) < .02f }
        assertTrue(near(plain, through(s, VideoEffects())), "None leaves the picture as it is")
        fun light(c: Triple<Float, Float, Float>) = .2126f * c.first + .7152f * c.second + .0722f * c.third
        assertTrue(light(through(s, VideoEffects(brightness = 40))) > light(plain) + .1f)
        assertTrue(light(through(s, VideoEffects(gamma = 40))) > light(plain) + .05f, "gamma brings up the dark")
        assertTrue(light(through(s, VideoEffects(VideoLook.Brighter))) > light(plain) + .05f)
        val grey = through(s, VideoEffects(VideoLook.Mono)); assertTrue(kotlin.math.abs(grey.first - grey.third) < .01f, "black and white has no colour")
        val warm = through(s, VideoEffects(VideoLook.Warm)); assertTrue(warm.first - warm.third > plain.first - plain.third)
        val night = through(s, VideoEffects(VideoLook.NightVision)); assertTrue(night.second > night.first * 3 && night.second > night.third * 3, "night vision is green")
        val sketch = through(s, VideoEffects(VideoLook.Sketch)); assertTrue(light(sketch) > .6f, "a sketch is pencil on white paper")
        // A tape's grain moves: two moments differ.
        assertFalse(through(s, VideoEffects(VideoLook.Vhs), 0f) == through(s, VideoEffects(VideoLook.Vhs), 1.37f))
        for (l in listOf(VideoLook.Enhance, VideoLook.Vivid, VideoLook.Cool, VideoLook.Sepia, VideoLook.Thermal, VideoLook.Comic)) assertFalse(near(plain, through(s, VideoEffects(l))), "$l changes the picture")
    }

    /** iPhone's and Android's are the same looks, said for their own drawing. */
    @Test fun otherPlayersShaders() {
        val mpv = EffectShader.mpv(VideoEffects(VideoLook.Comic, brightness = 10))
        assertTrue(mpv.startsWith("//!HOOK OUTPUT")); assertTrue("vec4 hook()" in mpv); assertTrue("const float bri = 0.05;" in mpv)
        for (l in VideoLook.entries) assertTrue("gl_FragColor" in EffectShader.gles(l) && "vec3 look(vec2 uv)" in EffectShader.gles(l))
    }
}
