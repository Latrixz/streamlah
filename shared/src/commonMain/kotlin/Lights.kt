package com.streamlah

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable
import kotlin.math.pow

/*
 * Ambient light and liquid glass as the person has them (Discord, KnightX; boards ambient-pages, ambient-settings and glass-settings): what
 * the pages are lit with, what lies in a video's black bars, and what glass is made of. Kept in [PosterLook], as [Prefs] has no room.
 */

/** @property pages Home's, Explore's and a title's page's light; @property bars the player's; @property glass what [Ink.glass] is made of. */
@Serializable @Immutable data class Lights(val pages: PageLight = PageLight(), val bars: BarLight = BarLight(), val glass: GlassStyle = GlassStyle())

/** No colour of one's own: the picture's, or none in the glass. */
const val NO_TINT = -1
/** The app's accent, whichever it is. */
const val ACCENT_TINT = -2

/** The light of a page: a look to start from, or dials of one's own. [Soft] is what every page had before there was a choice. */
enum class LightLook(val word: String) { Off("Off"), Soft("Soft"), Bright("Bright"), Vivid("Vivid"), Dreamy("Dreamy"), Own("My own"); val label get() = tr(word) }

/** How a page is lit: [bright] and [rich] in hundredths of [LightLook.Soft]'s, [reach] how far down (100: the whole page), [soft] how blurred, [move] how it drifts (0: still). */
@Serializable @Immutable data class LightDials(val bright: Int = 100, val reach: Int = 50, val soft: Int = 100, val move: Int = 0, val rich: Int = 100, /** Its own colour, else [NO_TINT]. */ val tint: Int = NO_TINT) {
    fun kept() = LightDials(bright.coerceIn(20, 200), reach.coerceIn(10, 100), soft.coerceIn(0, 100), move.coerceIn(0, 100), rich.coerceIn(0, 200), tint)
}

@Serializable @Immutable data class PageLight(val look: LightLook = LightLook.Soft, /** Those of [LightLook.Own]; kept while another look is on. */ val own: LightDials? = null) {
    val dials: LightDials get() = when (look) {
        LightLook.Off, LightLook.Soft -> LightDials()
        LightLook.Bright -> LightDials(160, 100, 80, 0, 110)
        LightLook.Vivid -> LightDials(150, 75, 60, 0, 170)
        LightLook.Dreamy -> LightDials(130, 100, 100, 50, 120)
        LightLook.Own -> (own ?: LightDials()).kept()
    }
    /** A dial turned: whatever look it was becomes one's own, from where it was. */
    fun turned(f: (LightDials) -> LightDials) = PageLight(LightLook.Own, f(dials).kept())
}

/** The light in a video's black bars: off until chosen. [fade]: how much darker towards the screen's edges. */
@Serializable @Immutable data class BarLight(val on: Boolean = false, val bright: Int = 70, val soft: Int = 60, val fade: Int = 0, val rich: Int = 120, val tint: Int = NO_TINT, val follow: Follows = Follows.Smoothly) {
    fun kept() = copy(bright = bright.coerceIn(10, 100), soft = soft.coerceIn(0, 100), fade = fade.coerceIn(0, 100), rich = rich.coerceIn(0, 200))
}

/**
 * How closely the glow follows the video (Discord, KnightX: "some people like non delayed version too"): the picture is read every [every] ms, and the glow goes [step]
 * of the way to each look, no colour by more than [most] at once; [eases], it sets off and settles gently, and takes about two seconds over a cut.
 */
enum class Follows(val word: String, val every: Long, val step: Float, val most: Float, val eases: Boolean) {
    Smoothly("Smoothly", 500, .6f, .2f, true), Closely("Closely", 200, .75f, .6f, false), NoDelay("No delay", 80, 1f, 1f, false)
    ; val label get() = tr(word)
    val about get() = when (this) {
        Smoothly -> tr("It comes over gently, about two seconds after the picture changes")
        Closely -> tr("It is there within half a second")
        NoDelay -> tr("It changes as the picture does, so it flashes where the video flashes")
    }
}

/** What the glass is: [Frosted] is what it was before there was a choice. */
enum class GlassLook(val word: String) { Clear("Clear glass"), Frosted("Frosted"), Tinted("Tinted"), Own("My own"); val label get() = tr(word) }

/** [blur], [bend] (at its edges), [rim] (the light on them) and [clear] (how see-through), each 50 as [GlassLook.Frosted] has it; [rich] the colours behind it, in hundredths. */
@Serializable @Immutable data class GlassDials(val blur: Int = 50, val bend: Int = 50, val rim: Int = 50, val clear: Int = 50, val rich: Int = 100, val tint: Int = NO_TINT) {
    fun kept() = GlassDials(blur.coerceIn(0, 100), bend.coerceIn(0, 100), rim.coerceIn(0, 100), clear.coerceIn(0, 100), rich.coerceIn(0, 200), tint)
}

@Serializable @Immutable data class GlassStyle(val look: GlassLook = GlassLook.Frosted, val own: GlassDials? = null, /** Liquid movement: the open tab under the finger, menus out of their button. */ val moves: Boolean = true,
    /** The video player too; off: its panes plain and dark while the rest is glass ([Ink.use]). */ val player: Boolean = true) {
    val dials: GlassDials get() = when (look) {
        GlassLook.Clear -> GlassDials(15, 70, 70, 85, 110)
        GlassLook.Frosted -> GlassDials()
        GlassLook.Tinted -> GlassDials(tint = ACCENT_TINT)
        GlassLook.Own -> (own ?: GlassDials()).kept()
    }
    fun turned(f: (GlassDials) -> GlassDials) = copy(look = GlassLook.Own, own = f(dials).kept())
}

val Prefs.lights get() = posters.lights
fun Prefs.withLights(f: (Lights) -> Lights) = copy(posters = posters.copy(lights = f(posters.lights)))

/** The glass's own colour, or null for none. */
fun GlassDials.colour(accent: Color): Color? = when { tint == ACCENT_TINT -> accent; tint >= 0 -> Color(0xFF000000 or tint.toLong()); else -> null }

/** How much of the tint lies over the page beneath: [half] at 50, nearly all of it at 0, hardly any at 100. */
fun GlassDials.veil(half: Float): Float = if (clear <= 50) half + (.96f - half) * (50 - clear) / 50f else half * (1f - .78f * (clear - 50) / 50f)

/** A page's light as numbers a picture is painted with. */
internal class LightMade(dials: LightDials) {
    /** How much of the picture's colours is laid over the ground: Soft's half, at most nearly all. */
    val amount = (.5f * dials.bright / 100f).coerceAtMost(.95f)
    /** Past what laying more of it can do, its colours are lit too. */
    val lift = 1f + (dials.bright - 100).coerceAtLeast(0) / 100f * .5f
    val rich = dials.rich / 100f
    val tint = dials.tint
    /** The grid the picture is shrunk to: five by four as softest, finer as less soft. */
    val across = 5 + (100 - dials.soft) * 9 / 100; val down = 4 + (100 - dials.soft) * 6 / 100
    /** Where the shade below it is half there and whole, of the height; and how dark it is at the foot. */
    private val far = ((dials.reach - 50) / 50f).coerceIn(0f, 1f)
    val half = (.5f * dials.reach / 50f).coerceIn(.08f, .7f)
    val whole = (.82f * dials.reach / 50f).coerceIn(.16f, 1f)
    val foot = 1f - .7f * far
    val middle = .5f - .38f * far
    /** The shade behind the words at the start: less of it the brighter, as [readable] holds the light dark enough by itself. */
    val aside = (1.6f - dials.bright / 125f).coerceIn(.15f, 1f)
}

/** How bright a page's light may be under its words: at most this on a dark theme, at least that on a light one (relative luminance). */
internal const val DARK_LIGHT = .1f
internal const val LIGHT_LIGHT = .55f

private fun linear(v: Float) = if (v <= .04045f) v / 12.92f else ((v + .055f) / 1.055f).pow(2.4f)
/** Relative luminance, as contrast is measured with. */
internal fun brightness(c: Color) = .2126f * linear(c.red) + .7152f * linear(c.green) + .0722f * linear(c.blue)

/** [c] of the picture as it lights a page of [base]: richer, tinted, laid over the ground, and never so bright (or, on a light theme, so dark) that the words on it are lost. */
internal fun lit(c: Color, base: Color, light: Boolean, made: LightMade): Color {
    var rgb = richer(c, made.rich)
    if (made.tint >= 0) rgb = tinted(rgb, Color(0xFF000000 or made.tint.toLong()))
    fun over(v: Float, b: Float) = ((v * made.lift).coerceAtMost(1f) * made.amount + b * (1f - made.amount)).coerceIn(0f, 1f)
    return readable(Color(over(rgb.red, base.red), over(rgb.green, base.green), over(rgb.blue, base.blue)), light)
}

/** Its colours stronger ([by] over 1) or fainter, as bright as it was. */
internal fun richer(c: Color, by: Float): Color {
    if (by == 1f) return c
    val grey = .2126f * c.red + .7152f * c.green + .0722f * c.blue
    fun f(v: Float) = (grey + (v - grey) * by).coerceIn(0f, 1f)
    return Color(f(c.red), f(c.green), f(c.blue))
}
/** In the colour of [tint], as light and dark as [c]; a little of its own left. */
internal fun tinted(c: Color, tint: Color): Color {
    val k = maxOf(c.red, c.green, c.blue)
    fun f(t: Float, v: Float) = (t * (.25f + .75f * k)) * .85f + v * .15f
    return Color(f(tint.red, c.red), f(tint.green, c.green), f(tint.blue, c.blue))
}
/** Dark enough for light words, or light enough for dark ones. */
internal fun readable(c: Color, light: Boolean): Color {
    if (light) { var k = 0f; var out = c; while (brightness(out) < LIGHT_LIGHT && k < 1f) { k += .04f; out = Color(c.red + (1f - c.red) * k, c.green + (1f - c.green) * k, c.blue + (1f - c.blue) * k) }; return out }
    var out = c; while (brightness(out) > DARK_LIGHT) out = Color(out.red * .95f, out.green * .95f, out.blue * .95f)
    return out
}

/** How much brighter the quiet words are for a page lit more than Soft is (0 to .5). */
internal fun PageLight.wordsLift(): Float = if (look == LightLook.Off || look == LightLook.Soft) 0f else dials.let { ((it.bright - 90) / 100f).coerceIn(0f, .5f) }
