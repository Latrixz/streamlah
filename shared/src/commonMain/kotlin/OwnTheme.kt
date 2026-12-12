package com.streamlah

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * A theme of the person's own: a background and an accent, the rest worked out so its words can always be read ([palette]);
 * or, in Advanced, any of the rest set as it is. Colours as 0xRRGGBB (no alpha).
 */
@Immutable
@Serializable
data class OwnTheme(
    val id: String, val name: String = "", val base: Long, val accent: Long,
    val raised: Long? = null, val line: Long? = null, val text: Long? = null, val mute: Long? = null,
    /** The two soft lights glass is over. */
    val glowA: Long? = null, val glowB: Long? = null,
) {
    /** Only a background and an accent: nothing set by hand. */
    val simple get() = raised == null && line == null && text == null && mute == null && glowA == null && glowB == null
    fun worked() = copy(raised = null, line = null, text = null, mute = null, glowA = null, glowB = null)
    /** The same colours (not its name or id). */
    fun sameAs(o: OwnTheme) = copy(id = "", name = "") == o.copy(id = "", name = "")
    val label get() = name.trim().ifEmpty { tr("My theme") }
}

/** What a theme is drawn with: each colour opaque but the lights. */
@Immutable
class Palette(val base: Color, val raised: Color, val line: Color, val text: Color, val mute: Color, val accent: Color, val light: Boolean, val glowA: Color, val glowB: Color)

fun opaque(rgb: Long) = Color(0xFF000000 or (rgb and 0xFFFFFF))
fun Color.rgb(): Long = ((red * 255 + .5f).toLong() shl 16) or ((green * 255 + .5f).toLong() shl 8) or (blue * 255 + .5f).toLong()
fun hexOf(rgb: Long) = "#" + (rgb and 0xFFFFFF).toString(16).uppercase().padStart(6, '0')
/** "#1B2A4A", "1b2a4a" or "#abc", as typed. */
fun hexRead(s: String): Long? {
    val h = s.trim().removePrefix("#").let { if (it.length == 3) it.map { c -> "$c$c" }.joinToString("") else it }
    return if (h.length == 6 && h.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) h.toLong(16) else null
}

private fun lin(c: Float) = if (c <= .03928f) c / 12.92f else ((c + .055f) / 1.055f).pow(2.4f)
fun luma(c: Color) = .2126f * lin(c.red) + .7152f * lin(c.green) + .0722f * lin(c.blue)
/** WCAG's contrast of two colours, 1 to 21. */
fun contrast(a: Color, b: Color): Float { val x = luma(a); val y = luma(b); return (max(x, y) + .05f) / (min(x, y) + .05f) }
fun mixed(a: Color, b: Color, k: Float) = Color(a.red + (b.red - a.red) * k, a.green + (b.green - a.green) * k, a.blue + (b.blue - a.blue) * k)

/** Hue (0..360), saturation and value (0..1). */
fun hsvOf(c: Color): Triple<Float, Float, Float> {
    val mx = max(c.red, max(c.green, c.blue)); val mn = min(c.red, min(c.green, c.blue)); val d = mx - mn
    val h = when {
        d == 0f -> 0f
        mx == c.red -> 60f * (((c.green - c.blue) / d).mod(6f))
        mx == c.green -> 60f * ((c.blue - c.red) / d + 2f)
        else -> 60f * ((c.red - c.green) / d + 4f)
    }
    return Triple(h, if (mx == 0f) 0f else d / mx, mx)
}
fun hsv(h: Float, s: Float, v: Float): Color = Color.hsv(h.mod(360f), s.coerceIn(0f, 1f), v.coerceIn(0f, 1f))

/** [c] made darker (on a light background) or lighter (on a dark one) until it stands out from [on] by [enough]. */
fun standingOut(c: Color, on: Color, enough: Float = 3f): Color {
    if (contrast(c, on) >= enough) return c
    // The way that gets there soonest: a middling background can be stood out from either way.
    val ways = listOf(Color.Black, Color.White).sortedByDescending { contrast(it, on) }
    var k = 0f
    while (k < 1f) { k += .05f; for (to in ways) { val m = mixed(c, to, k); if (contrast(m, on) >= enough) return m } }
    return ways.first()
}

/** How the theme is drawn: what is set by hand as it is, the rest worked out from the background and the accent. */
fun OwnTheme.palette(): Palette {
    val b = opaque(base)
    // Light where dark words read better on it than light ones.
    val dark = Color(0xFF17181C); val ivory = Color(0xFFF5F1E8)
    val light = contrast(dark, b) >= contrast(ivory, b)
    val text = text?.let(::opaque) ?: (if (light) dark else ivory).let { if (contrast(it, b) < 4.6f) (if (light) Color.Black else Color.White) else it }
    // Cards a little apart from the page: lighter, or darker where lighter would take from the words.
    val raised = raised?.let(::opaque) ?: (if (light) mixed(b, Color.White, .65f).let { if (contrast(it, b) < 1.04f) mixed(b, Color.Black, .04f) else it } else mixed(b, Color.White, .07f))
        .let { if (contrast(text, it) < 4.5f) mixed(b, if (light) Color.White else Color.Black, .08f) else it }
    val line = line?.let(::opaque) ?: mixed(b, text, if (light) .14f else .13f)
    val mute = mute?.let(::opaque) ?: standingOut(mixed(text, b, .4f), raised, 4.5f)
    val a = opaque(accent).let { if (simple) standingOut(it, b) else it }
    // The lights: the background's own hue where it has one, else the accent's.
    val (bh, bs, _) = hsvOf(b); val (ah, _, _) = hsvOf(a)
    val hue = if (bs > .12f) bh else ah
    val glowA = glowA?.let { opaque(it).copy(alpha = if (light) .32f else .36f) } ?: hsv(hue, .62f, if (light) .95f else .85f).copy(alpha = if (light) .3f else .36f)
    val glowB = glowB?.let { opaque(it).copy(alpha = if (light) .24f else .26f) } ?: hsv(hue + 38f, .58f, if (light) .9f else .78f).copy(alpha = if (light) .22f else .26f)
    return Palette(b, raised, line, text, mute, a, light, glowA, glowB)
}

/** What the theme has that is hard to read: words on its cards, or the accent on its background. Null where all is well. */
fun Palette.hardToRead(): String? = when {
    contrast(text, raised) < 4.5f || contrast(text, base) < 4.5f -> tr("Text is hard to read on this background")
    contrast(mute, raised) < 3f -> tr("Quiet text is hard to read on the cards")
    contrast(accent, base) < 2f -> tr("The accent hardly stands out from the background")
    else -> null
}

/** A theme to start from: the one in use, or a dark blue. */
fun startingTheme(p: Prefs, id: String): OwnTheme = p.theme?.takeIf { p.room == Room.Custom }?.copy(id = id, name = "")
    ?: OwnTheme(id, "", if (p.room != Room.System && p.room != Room.Glass) p.room.base and 0xFFFFFF else 0x1B2A4A, (if (p.room.light) p.accent.deep else p.accent.argb) and 0xFFFFFF)

/** Its colours apart from its name, in a few words of the theme's: "#1B2A4A · #FF7EB6". */
fun OwnTheme.said() = hexOf(base) + " · " + hexOf(accent)

/** Two themes alike enough to be the same, for keeping one sent again. */
fun List<OwnTheme>.holds(t: OwnTheme) = any { it.sameAs(t) }

/** [x] chosen as the colour: with a theme of the person's own in use, its accent too (and so among Your themes). */
fun Prefs.withAccent(x: Accent): Prefs {
    val own = theme?.takeIf { room == Room.Custom } ?: return copy(accent = x)
    val now = own.copy(accent = x.argb and 0xFFFFFF)
    return copy(accent = x, theme = now, themes = themes.map { if (it.id == own.id) now else it })
}
