package com.streamlah

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.*

/** Ambient light and what glass is made of (Discord, KnightX): nothing changes until it is chosen, words stay readable on any light, and a look's code carries both. */
class LightsTest {
    @AfterTest fun back() { Ink.use(Prefs()) }
    private fun flat(c: Color, w: Int = 40, h: Int = 60) = ImageBitmap(w, h).also { Canvas(it).drawRect(Rect(0f, 0f, w.toFloat(), h.toFloat()), Paint().apply { color = c }) }
    private fun ImageBitmap.at(x: Float, y: Float) = toPixelMap()[(x * (width - 1)).toInt(), (y * (height - 1)).toInt()]

    /** The app as it was: Soft, the glass Frosted, no glow in the bars; and the glass the very numbers it had. */
    @Test fun nothingChangesByItself() {
        val l = Prefs().lights
        assertEquals(LightLook.Soft, l.pages.look); assertEquals(GlassLook.Frosted, l.glass.look); assertFalse(l.bars.on)
        for ((room, half, rim) in listOf(Triple(Room.Glass, .42f, .5f), Triple(Room.Light, .72f, .95f))) {
            Ink.use(Prefs(room = room, glassy = true)); val k = barGlass()
            assertEquals(half, k.tint.alpha, .01f); assertEquals(rim, k.rim, .001f); assertEquals(11f, k.blur.value, .001f); assertEquals(1.6f, k.vivid, .001f); assertEquals(13f, k.bend.value, .001f); assertEquals(16f, k.by.value, .001f)
            assertEquals(if (Ink.light) Ink.panel else mixed(Ink.panel, Color.White, .1f), k.tint.copy(alpha = 1f))
            val s = sheetGlass(); assertEquals(if (Ink.light) .9f else .7f, s.tint.alpha, .01f); assertEquals(36f, s.blur.value, .001f)
        }
    }
    /** Each dial does what it says. */
    @Test fun glassDials() {
        Ink.use(Prefs(room = Room.Glass)); val f = barGlass()
        val clear = barGlass(d = GlassStyle(GlassLook.Clear).dials); assertTrue(clear.tint.alpha < f.tint.alpha && clear.blur < f.blur)
        assertNotEquals(f.tint.copy(alpha = 1f), barGlass(d = GlassStyle(GlassLook.Tinted).dials).tint.copy(alpha = 1f))
        var last = 2f; for (c in 0..100 step 10) { val a = GlassDials(clear = c).veil(.5f); assertTrue(a < last && a in .05f..1f, "$c: $a"); last = a }
        assertEquals(0f, barGlass(d = GlassDials(blur = 0, rim = 0)).blur.value); assertEquals(0f, barGlass(d = GlassDials(rim = 0)).rim)
        // A dial turned from a look starts from that look's numbers, and becomes one's own.
        val g = GlassStyle(GlassLook.Clear, moves = false).turned { it.copy(blur = 40) }
        assertEquals(GlassLook.Own, g.look); assertEquals(85, g.dials.clear); assertEquals(40, g.dials.blur); assertFalse(g.moves)
    }
    /** However bright the light and the picture, light words stay readable on a dark theme and dark ones on a light one; the quiet words too. */
    @Test fun wordsReadable() {
        fun contrast(a: Color, b: Color): Float { val x = brightness(a); val y = brightness(b); return (maxOf(x, y) + .05f) / (minOf(x, y) + .05f) }
        val pictures = listOf(Color.White, Color.Black, Color.Yellow, Color.Red, Color(0xFF5B8CFF), Color(0xFF7FFFD4))
        for (room in listOf(Room.Ink, Room.Black, Room.Navy, Room.Light, Room.Pink)) for (look in LightLook.entries + listOf(LightLook.Own)) for (pic in pictures) {
            val light = PageLight(look, LightDials(200, 100, 0, 0, 200)); Ink.use(Prefs(room = room).withLights { it.copy(pages = light) })
            if (look == LightLook.Soft || look == LightLook.Off) continue
            val b = bake(flat(pic), false, false, look = light)
            for (x in listOf(0f, .5f, 1f)) for (y in listOf(0f, .4f, 1f)) { val ground = b.at(x, y)
                assertTrue(contrast(Ink.ivory, ground) >= 4.5f, "$room $look $pic at $x,$y: ${contrast(Ink.ivory, ground)}")
                assertTrue(contrast(Ink.mute, ground) >= 2.6f, "quiet words, $room $look $pic at $x,$y: ${contrast(Ink.mute, ground)}")
            }
        }
    }
    /** Bright is brighter than Soft, and reaches where Soft has gone; Off gives none. */
    @Test fun looksDiffer() {
        Ink.use(Prefs()); val pic = flat(Color(0xFF3060C0))
        fun lum(l: LightLook, y: Float) = brightness(bake(pic, false, false, look = PageLight(l)).at(.9f, y)) - brightness(Ink.base)
        assertTrue(lum(LightLook.Bright, .1f) > lum(LightLook.Soft, .1f) * 1.3f); assertTrue(lum(LightLook.Soft, .95f) < .002f); assertTrue(lum(LightLook.Bright, .95f) > .003f)
        assertEquals(0f, lum(LightLook.Off, .1f), .001f)
        val tinted = bake(pic, false, false, look = PageLight(LightLook.Own, LightDials(150, tint = 0xFF3030))).at(.9f, .1f); assertTrue(tinted.red > tinted.blue)
        // A wide page's own picture still shows with the light off.
        val art = bake(flat(Color(0xFFC0C0C0), 160, 90), true, false, look = PageLight(LightLook.Off)); assertTrue(brightness(art.at(.9f, .1f)) > .1f)
    }
    /** A look's code carries the light and the glass, short as ever without them; what an app from before them reads stays the same. */
    @Test fun codeCarriesThem() {
        assertEquals(9, LookCode.write(Prefs()).length)
        for (pages in listOf(PageLight(), PageLight(LightLook.Vivid), PageLight(LightLook.Off), PageLight(LightLook.Own, LightDials(140, 85, 35, 60, 180, 0x35C4D7))))
            for (glass in listOf(GlassStyle(), GlassStyle(GlassLook.Clear), GlassStyle(moves = false), GlassStyle(GlassLook.Own, GlassDials(5, 95, 0, 100, 200, ACCENT_TINT), false)))
                for (own in listOf(null, OwnTheme("t1", "Sakura", 0x2A1030, 0xFF7EB6, mute = 0x7A5A74))) {
                    val p = Prefs(glassy = true, room = if (own != null) Room.Custom else Room.Navy, theme = own).withLights { Lights(pages, BarLight(on = true), glass) }
                    val got = assertNotNull(LookCode.read(LookCode.write(p).lowercase())); assertEquals(Lights(pages, glass = glass), got.lights); assertEquals(own?.base, got.theme?.base); assertEquals(LookCode.write(p), LookCode.write(got))
                    // Taken by someone else: their own player's light stays theirs.
                    assertEquals(BarLight(bright = 30), LookCode.apply(Prefs().withLights { it.copy(bars = BarLight(bright = 30)) }, got).lights.bars)
                }
        // My own's dials stay while another's look is worn.
        val mine = Prefs().withLights { Lights(PageLight(LightLook.Own, LightDials(140))) }
        assertEquals(LightDials(140), LookCode.apply(mine, LookCode.read(LookCode.write(Prefs()))!!).lights.pages.own)
        // Longer codes from before (their theme or letters, and nothing after).
        assertEquals(Lights(), LookCode.read(LookCode.write(Prefs(letters = AppLetters.Hand)))!!.lights)
    }
    /** Read from a file with numbers out of range, or one from before. */
    @Test fun oddFiles() {
        assertEquals(200, Json.decodeFromString<PageLight>("""{"look":"Own","own":{"bright":9000,"reach":-4}}""").dials.bright)
        assertEquals(Lights(), Json { ignoreUnknownKeys = true }.decodeFromString<PosterLook>("""{"tags":false}""").lights)
    }

    private fun halves(l: Int, r: Int) = IntArray(GLANCE_W * GLANCE_H) { if (it % GLANCE_W < GLANCE_W / 2) l else r }
    private fun FloatArray.at(x: Int, y: Int) = Color(this[(y * GLOW_W + x) * 3].coerceIn(0f, 1f), this[(y * GLOW_W + x) * 3 + 1].coerceIn(0f, 1f), this[(y * GLOW_W + x) * 3 + 2].coerceIn(0f, 1f))
    /** The bars take the colours beside them; brightness, fade and a colour of its own do what they say. */
    @Test fun barsGlow() {
        val at = fitted(2400f, 1080f, 16f / 9); assertTrue(barred(at)); assertEquals(0f, at.top); assertEquals(.1f, at.left, .001f)
        assertFalse(barred(fitted(1600f, 900f, 16f / 9))); assertEquals(.128f, fitted(1920f, 1080f, 2.39f).top, .005f)
        val g = barGlow(halves(0xC02020, 0x2020C0), at, BarLight(on = true, soft = 20))
        assertTrue(g.at(0, 10).let { it.red > it.blue * 2 }); assertTrue(g.at(GLOW_W - 1, 10).let { it.blue > it.red * 2 })
        val dim = barGlow(halves(0xC02020, 0x2020C0), at, BarLight(on = true, soft = 20, bright = 30)); assertTrue(dim.at(0, 10).red < g.at(0, 10).red * .6f)
        val faded = barGlow(halves(0xC02020, 0x2020C0), at, BarLight(on = true, soft = 20, fade = 100)); assertTrue(faded.at(0, 10).red < g.at(0, 10).red * .4f)
        assertTrue(barGlow(halves(0xC0C0C0, 0xC0C0C0), at, BarLight(on = true, tint = 0x20FF20)).at(0, 10).let { it.green > it.red * 1.5f })
        // Black gives no light.
        assertEquals(0f, barGlow(halves(0, 0), at, BarLight(on = true)).max())
    }
    /** A film's own black bars, in its file, take the colours of its picture. */
    @Test fun ownBarsTrimmed() {
        val px = IntArray(GLANCE_W * GLANCE_H) { i -> if (i / GLANCE_W in 2 until GLANCE_H - 2) 0x40A060 else 0x050505 }
        assertTrue(trimmed(px).all { it == 0x40A060 }); assertTrue(trimmed(IntArray(px.size)).all { it == 0 })
    }
    /** A flash of white for one look comes over as a small step; a cut to white sets off gently, is there in a few seconds and never goes back or past it. */
    @Test fun noFlashing() {
        val dark = FloatArray(3) { .05f }; val white = FloatArray(3) { .9f }; val k = GlowKeeper(); k.next(dark)
        val once = k.next(white)[0]; assertTrue(once - .05f <= Follows.Smoothly.most + .001f); k.next(dark); k.next(dark); assertTrue(k.next(dark)[0] < once)
        val c = GlowKeeper(); c.next(dark); val v = List(10) { c.next(white)[0] }; val by = v.zipWithNext { a, b -> b - a }
        assertTrue(v.last() in .8f..(.9f), "$v"); assertTrue(by.all { it >= 0f && it <= Follows.Smoothly.most + .001f }, "$by"); assertTrue(v[0] - .05f < by.max(), "$v")
    }
    /** How closely it follows the video (Discord, KnightX): with no delay each look as it is, a cut and all; closely it is there in half a second; smoothly as it is at first. */
    @Test fun followsAsAsked() {
        assertEquals(Follows.Smoothly, BarLight().follow)
        val dark = FloatArray(3) { .05f }; val white = FloatArray(3) { .9f }
        fun after(f: Follows, ms: Long): Float { val k = GlowKeeper(f); k.next(dark); var v = .05f; repeat((ms / f.every).toInt()) { v = k.next(white)[0] }; return v }
        assertEquals(.9f, after(Follows.NoDelay, Follows.NoDelay.every), .001f)
        assertTrue(after(Follows.Closely, 600) > .8f); assertTrue(after(Follows.Closely, 200) < .9f)
        assertTrue(after(Follows.Smoothly, 500) < after(Follows.Closely, 500)); assertTrue(after(Follows.Smoothly, 3000) > .8f)
    }
    /** What lies over a video with glass on is a light smoke, as the glass is set, words always readable on it; without glass it is the plain dark it was (Discord, KnightX). */
    @Test fun smokeOverVideo() {
        fun grey(c: Color, under: Float) = c.red * c.alpha + under * (1 - c.alpha)
        for (g in GlassLook.entries) for (veil in listOf(WORDS_VEIL, CARD_VEIL, PAGE_VEIL)) { Ink.use(Prefs(room = Room.Glass).withLights { it.copy(glass = GlassStyle(g)) }); assertTrue(smoke(Ink.glassAs.dials, veil).alpha >= veil * .8f, "$g $veil") }
        val d = GlassStyle().dials; assertTrue(grey(smoke(d, BUTTON_VEIL), 0f) > .06f); assertTrue(grey(smoke(d, WORDS_VEIL), 1f) < .55f)
        assertTrue(smoke(GlassStyle(GlassLook.Clear).dials, BUTTON_VEIL).alpha < smoke(d, BUTTON_VEIL).alpha)
    }
    /** Glass in the app and none in the video player, where it is chosen so: on any theme, and the pages as they were. A look's code leaves that choice as the person has it. */
    @Test fun playerWithoutGlass() {
        for (p in listOf(Prefs(glassy = true), Prefs(room = Room.Glass), Prefs(room = Room.Light, glassy = true))) {
            Ink.use(p, night = true); assertTrue(Ink.glass)
            val plain = p.withLights { it.copy(glass = it.glass.copy(player = false)) }
            Ink.use(plain); assertTrue(Ink.glass); val raised = Ink.raised
            Ink.use(plain, night = true); assertFalse(Ink.glass); assertFalse(Ink.light); assertEquals(1f, Ink.raised.alpha); assertEquals(Ink.base, Ink.well)
            Ink.use(plain); assertTrue(Ink.glass); assertEquals(raised, Ink.raised)
            assertEquals(LookCode.write(p), LookCode.write(plain)); assertFalse(LookCode.apply(plain, LookCode.read(LookCode.write(p))!!).lights.glass.player)
        }
    }
    /** What is set into a card is as dark as the page, and with glass on it is glass too; never on Streamlah TV, whose page is its plain colour. */
    @Test fun wellsAreGlass() {
        for (r in listOf(Room.Ink, Room.Light)) { Ink.use(Prefs(room = r)); assertEquals(Ink.base, Ink.well); Ink.use(Prefs(room = r, glassy = true)); assertTrue(Ink.well.alpha < .6f && Ink.card == Ink.raised, "$r") }
        Lite.on = true; try { assertEquals(Ink.base, Ink.well) } finally { Lite.on = false }
    }
    /** A computer's picture over a glow ([MpvPicture]): its black bars let it through, the subtitles written in them and the picture itself stay as they are. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun computersBars() = androidx.compose.ui.test.runComposeUiTest {
        val core = object : MpvCore { val said = java.util.concurrent.LinkedBlockingQueue<MpvCore.Heard>(); @Volatile var new = false; var tell: () -> Unit = {}
            override fun option(name: String, value: String) {}; override fun get(name: String): String? = null; override fun set(name: String, value: String) {}; override fun command(vararg a: String) = 0
            override fun start(onPicture: () -> Unit): Boolean { tell = onPicture; return true }
            override fun startSound() {}; override fun wait(seconds: Double) = said.poll((seconds * 1000).toLong(), java.util.concurrent.TimeUnit.MILLISECONDS) ?: MpvCore.Heard(0)
            override fun wakeup() {}; override fun goOn(hook: Long) {}; override fun fresh() = new.also { new = false }
            override fun stopPictures() {}; override fun end() {}
            override fun picture(w: Int, h: Int) = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h).run {
                fun of(c: Int) = org.jetbrains.skia.Paint().apply { color = c }
                canvas.clear(0xFF000000.toInt()); val at = fitted(w.toFloat(), h.toFloat(), 16f / 9)
                canvas.drawRect(org.jetbrains.skia.Rect.makeLTRB(at.left * w, 0f, at.right * w, h.toFloat()), of(0xFF802020.toInt())); canvas.drawRect(org.jetbrains.skia.Rect.makeXYWH(0f, h * .8f, w * .06f, h * .1f), of(0xFFFFFFFF.toInt())); makeImageSnapshot() } }
        val host = object : MpvHost { override val agent = "test"; override val drawn = true; override fun now() = System.currentTimeMillis(); override suspend fun load(url: String, headers: Map<String, String>, most: Int): Pair<String, ByteArray>? = null
            override fun resolve(base: String, url: String) = url
            override fun keep(name: String, text: String) = name
            override fun path(url: String) = url
            override fun local(url: String) = ByteArray(0)
            override fun text(bytes: ByteArray, encoding: String?) = ""
            override fun language(code: String) = code }
        val p = MpvVideo(host, core, 64, false); assertFalse(p.ownBars); var lit by androidx.compose.runtime.mutableStateOf(false)
        setContent { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.testTag("v").size(480.dp, 200.dp).background(Color(0f, .6f, 0f))) { androidx.compose.runtime.CompositionLocalProvider(LocalGlow provides lit) { MpvPicture(p, androidx.compose.ui.Modifier.fillMaxSize()) } } }
        p.open(Stream("a", "https://x.example/a.mp4", 0, "VIDEO", emptyMap(), false), emptyList(), 0, false, 0, emptyList()); core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21))
        waitUntil(timeoutMillis = 8000) { core.new = true; core.tell(); Thread.sleep(30); p.showing && p.frame != null }; waitForIdle()
        fun at(x: Int, y: Int) = onNodeWithTag("v").captureToImage().toPixelMap()[x, y]
        assertEquals(Color.Black, at(30, 40)); runOnIdle { lit = true }; waitForIdle()
        at(30, 40).let { assertTrue(it.green > .5f && it.red < .05f, "$it") }; at(12, 170).let { assertTrue(it.red > .95f && it.blue > .95f, "The words in the bar are gone: $it") }; at(240, 100).let { assertEquals(.5f, it.red, .02f); assertTrue(it.green < .16f, "$it") }
        assertEquals(0x802020, runBlocking { p.glance() }!![GLANCE_W * 7 + 12] and 0xFFFFFF); p.release()
    }
}
