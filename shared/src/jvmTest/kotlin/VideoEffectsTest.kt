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
    private fun through(from: Image, e: VideoEffects, t: Float = 0f, cut: Float = -1f) = mean(drawn(from, e, t, cut))
    private fun drawn(from: Image, e: VideoEffects, t: Float = 0f, cut: Float = -1f): Image {
        val effect = RuntimeEffect.makeForShader(EffectShader.skia(e.look))
        val (bri, con, sat, gam, dep) = e.dials.toList()
        val build = RuntimeShaderBuilder(effect)
        build.child("image", from.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, null))
        build.uniform("px", 1f / from.width, 1f / from.height); build.uniform("t", t); build.uniform("bri", bri); build.uniform("con", con); build.uniform("sat", sat); build.uniform("gam", gam); build.uniform("dep", dep); build.uniform("str", e.strength / 100f); build.uniform("cut", cut)
        val out = Surface.makeRasterN32Premul(from.width, from.height)
        out.canvas.drawRect(Rect.makeWH(from.width.toFloat(), from.height.toFloat()), Paint().apply { shader = build.makeShader(null) })
        return out.makeImageSnapshot()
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
        for (l in listOf(VideoLook.Anime, VideoLook.DeepBlack, VideoLook.Enhance, VideoLook.Vivid, VideoLook.Cool, VideoLook.Sepia, VideoLook.Thermal, VideoLook.Comic, VideoLook.Painted)) assertFalse(near(plain, through(s, VideoEffects(l))), "$l changes the picture")
    }

    /** Anime colours: a faded drawing's flat colours come out full (as measured), whites stay white, the dark keeps its steps, and a strong colour isn't cut off. */
    @Test fun animeColours() {
        fun of(r: Int, g: Int, b: Int) = through(Surface.makeRasterN32Premul(16, 16).run { canvas.clear(Color.makeRGB(r, g, b)); makeImageSnapshot() }, VideoEffects(VideoLook.Anime)).let { listOf(it.first * 255, it.second * 255, it.third * 255) }
        for ((from, to) in listOf(listOf(212, 106, 120) to listOf(233, 80, 100), listOf(208, 171, 127) to listOf(219, 166, 100), listOf(223, 123, 126) to listOf(245, 102, 106), listOf(243, 243, 243) to listOf(251, 251, 251)))
            of(from[0], from[1], from[2]).forEachIndexed { i, v -> assertEquals(to[i].toFloat(), v, 5f, "$from") }
        val greys = (0..255 step 5).map { of(it, it, it)[0] }
        assertTrue(greys.zipWithNext().all { (a, b) -> b >= a }, "never darker for being lighter: $greys")
        for (v in 10..50 step 10) assertTrue(of(v, v, v)[0] > v * .66f, "the dark at $v is kept")
        val (r, g, b) = of(200, 40, 60); assertTrue(r < 250 && g > 5 && b > g, "a strong red keeps its shades: $r $g $b")
        // Contrast: a dark line on a face goes much deeper than a dark place of the same colour.
        val lined = Surface.makeRasterN32Premul(17, 17).run { canvas.clear(Color.makeRGB(208, 171, 127)); canvas.drawRect(Rect.makeXYWH(8f, 0f, 1f, 17f), Paint().apply { color = Color.makeRGB(60, 50, 45) }); makeImageSnapshot() }
        val ink = Color.getG(Bitmap.makeFromImage(drawn(lined, VideoEffects(VideoLook.Anime))).getColor(8, 8)); assertTrue(ink < 15 && of(60, 50, 45)[1] > 30, "ink is black: $ink")
    }

    /** Deep black: what is nearly black is, more contrast than Anime colours above it, never darker for being lighter, and a deep blue is no black. */
    @Test fun deepBlack() {
        fun of(r: Int, g: Int, b: Int, l: VideoLook = VideoLook.DeepBlack) = through(Surface.makeRasterN32Premul(16, 16).run { canvas.clear(Color.makeRGB(r, g, b)); makeImageSnapshot() }, VideoEffects(l)).let { listOf(it.first * 255, it.second * 255, it.third * 255) }
        val greys = (0..255 step 5).map { of(it, it, it)[0] }
        assertTrue(greys.zipWithNext().all { (a, b) -> b >= a }, "never darker for being lighter: $greys")
        assertTrue(of(16, 16, 16)[0] < 4, "black: ${of(16, 16, 16)}"); assertTrue(of(40, 40, 40)[0] in 15f..32f, "a dark room is still seen: ${of(40, 40, 40)}"); assertTrue(of(245, 245, 245)[0] > 240)
        fun apart(l: VideoLook) = of(200, 200, 200, l)[0] - of(90, 90, 90, l)[0]
        assertTrue(apart(VideoLook.DeepBlack) > apart(VideoLook.Anime), "more contrast: ${apart(VideoLook.DeepBlack)}, ${apart(VideoLook.Anime)}")
        assertTrue(of(0, 0, 255)[2] > 200, "blue: ${of(0, 0, 255)}")
    }

    /** Depth: beside an edge the dark is darker and the light lighter, a faint edge stands out, and flat places far from it hardly change. */
    @Test fun depth() {
        val faint = Surface.makeRasterN32Premul(64, 32).run { canvas.clear(Color.makeRGB(140, 140, 140)); canvas.drawRect(Rect.makeXYWH(0f, 0f, 32f, 32f), Paint().apply { color = Color.makeRGB(115, 115, 115) }); makeImageSnapshot() }
        fun at(depth: Int): (Int) -> Int { val b = Bitmap.makeFromImage(drawn(faint, VideoEffects(depth = depth))); return { x -> Color.getG(b.getColor(x, 16)) } }
        val none = at(0); val half = at(50); val all = at(100)
        assertEquals(listOf(115, 140), listOf(none(31), none(32)))
        assertTrue(half(31) < 112 && half(32) > 141 && all(31) < half(31) && all(32) > half(32), "${half(31)} ${half(32)}, ${all(31)} ${all(32)}")
        for (x in listOf(8, 56)) assertEquals(none(x).toFloat(), all(x).toFloat(), 5f, "flat at $x")
        assertFalse(VideoEffects(depth = 5).none)
    }

    /** Written so that a version without Deep black reads it (it threw away every setting otherwise); read here as it is, the saved ones too, and a look not known yet as what it is said as. */
    @Test fun writtenForOlder() {
        val json = kotlinx.serialization.json.Json { encodeDefaults = true; ignoreUnknownKeys = true }
        val e = VideoEffects(VideoLook.DeepBlack, depth = 40, saved = listOf(VideoPreset("Night", VideoLook.DeepBlack, depth = 10), VideoPreset("Old", VideoLook.Vivid)))
        val said = json.encodeToString(EffectsWritten, e)
        assertFalse("\"look\":\"DeepBlack\"" in said, said)
        assertEquals(listOf(VideoLook.Enhance, VideoLook.Enhance, VideoLook.Vivid), json.decodeFromString(VideoEffects.serializer(), said).let { o -> listOf(o.look) + o.saved.map { it.look } }, "as an older version reads it")
        assertEquals(e, json.decodeFromString(EffectsWritten, said)); assertEquals(VideoLook.Vivid, json.decodeFromString(EffectsWritten, """{"look":"Vivid","newer":"Hologram"}""").look)
        assertTrue("\"newer\":\"DeepBlack\"" in json.encodeToString(Prefs.serializer(), Prefs(effects = e)), "the settings write it so")
    }

    /** iPhone's and Android's are the same looks, said for their own drawing. */
    @Test fun otherPlayersShaders() {
        val mpv = EffectShader.mpv(VideoEffects(VideoLook.Comic, brightness = 10))
        assertTrue(mpv.startsWith("//!HOOK OUTPUT")); assertTrue("vec4 hook()" in mpv); assertTrue("const float bri = 0.05;" in mpv)
        // Given as it draws, the words are the same whatever the dials are: no new shader for a dial moved.
        assertEquals(EffectShader.mpv(VideoEffects(VideoLook.Comic, brightness = 10), live = true), EffectShader.mpv(VideoEffects(VideoLook.Comic, contrast = -20, depth = 30, strength = 40), .3f, live = true))
        assertEquals(Anime4K.mixed(listOf("a"), .4f, .2f, true), Anime4K.mixed(listOf("a"), .7f, -1f, true)); assertNotEquals(Anime4K.mixed(listOf("a"), .4f, .2f), Anime4K.mixed(listOf("a"), .7f, .2f))
        assertEquals(listOf(.05f, 1f, 1f, 1f, .4f, .3f, .7f, .2f, .6f), LiveDials.of(VideoEffects(brightness = 10, depth = 60, strength = 40), .3f, .7f, .2f).toList())
        for (l in VideoLook.entries) assertTrue("gl_FragColor" in EffectShader.gles(l) && "vec3 look(vec2 uv)" in EffectShader.gles(l))
    }
    /** Half of a look is between the picture and all of it; left of the line there is none, nor of the dials. */
    @Test fun someOfItAndCompared() {
        val s = scene(); val plain = mean(s); val all = through(s, VideoEffects(VideoLook.Sepia)); val half = through(s, VideoEffects(VideoLook.Sepia, strength = 50))
        assertEquals((plain.third + all.third) / 2, half.third, .02f)
        val e = VideoEffects(VideoLook.Mono, brightness = 40)
        assertEquals(plain.third, through(s, e, cut = 1.1f).third, .01f, "all of it before")
        val cut = through(s, e, cut = .5f).first; val whole = through(s, e).first
        assertTrue(cut in minOf(plain.first, whole)..maxOf(plain.first, whole) && kotlin.math.abs(cut - whole) > .02f)
        assertTrue(VideoEffects(VideoLook.Mono, on = false).none); assertEquals(VideoEffects(), VideoEffects(VideoLook.Mono, on = false).drawn)
    }
    @Test fun presets() {
        val e = VideoEffects(VideoLook.Vivid, contrast = 10, depth = 35, strength = 70); val up = Upscaling(Upscale.B, best = true); val p = VideoPreset.of("One", e, up)
        assertTrue(p.isOn(e, up)); assertTrue(p.isOn(e, null), "no upscaling here: its part isn't asked for"); assertFalse(p.isOn(e, Upscaling())); assertFalse(p.isOn(e.copy(gamma = 5), up)); assertFalse(p.isOn(e.copy(depth = 0), up))
        assertEquals(e.copy(saved = listOf(p)), p.over(VideoEffects(saved = listOf(p)))); assertEquals(VideoEffects(saved = listOf(p)), e.copy(saved = listOf(p)).reset())
    }
}
