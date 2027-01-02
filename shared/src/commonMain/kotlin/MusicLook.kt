package com.streamlah

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import kotlinx.serialization.Serializable
import kotlin.math.*

/*
 * How music's player looks: one of these, or the person's own made from one of them. A look is only choices, never code, so one
 * sent by link can do no harm. The choice and the looks made are the profile's, synced and backed up with its music. The buttons are in
 * the same place in each. How they are drawn: MusicLooks.kt; chosen and made in: LookPanel.kt.
 */

/** Kept by its name: one a device doesn't know is shown as Melt. A link has its place in this list ([ToneCode]): a new one goes last, and none is moved or taken away. */
enum class PlayerLook(val word: String, val about: String) {
    Melt("Melt", "The cover runs into its own colour"), Record("Record", "The cover turns on a record"), Print("Print", "A photo on paper"), BigWords("Big words", "The line sung fills the page"),
    Cassette("Cassette", "The tape winds as the song goes on"), Ticket("Ticket", "A concert ticket, torn at each song"), Poster("Poster", "A gig poster in the cover's colours"), NightSky("Night sky", "The cover is the moon"),
    Quiet("Quiet", "Black, with the words alone"), Rainy("Rainy window", "The cover behind wet glass"), Pixels("Pixels", "Squares that sharpen as the song goes on"),
    Ring("Ring", "The song goes round its cover"), FrontPage("Front page", "The line sung is the headline"), Comic("Comic", "The words are said in a balloon"), KitchenRadio("Kitchen radio", "The needle runs along with the song"),
    Postcard("Postcard", "The words are written as they are sung"), Orbit("Orbit", "The next songs go round the cover"), LateDesk("Late desk", "Studying by a wet window"), MangaPage("Manga page", "Black ink, and the words in a balloon"),
    Petals("Petals", "The cover is the moon behind a cherry branch"), Glass("Glass", "A sheet of glass over the cover's own light"), Disc("Disc", "A shining disc, half out of its case"), Hifi("Hi-fi", "The needles go with how loud it is"),
    CafeBoard("Café board", "What comes next, chalked up as a menu"), PaperLayers("Paper layers", "Sheets of cut paper over the cover"), Neon("Neon", "The song's name as a lit sign"), CityLights("City lights", "The houses rise and fall with the music"), Headphones("Headphones", "Someone listening along with you");
    val label get() = tr(word); val note get() = tr(about)
}
/** How the looks are shown to choose from: each in one of these, in this order. */
enum class LookKind(val word: String, val looks: List<PlayerLook>) {
    Simple("Simple", listOf(PlayerLook.Melt, PlayerLook.Print, PlayerLook.BigWords, PlayerLook.Quiet, PlayerLook.Ring, PlayerLook.Glass, PlayerLook.Poster)),
    Objects("Objects", listOf(PlayerLook.Record, PlayerLook.Cassette, PlayerLook.Ticket, PlayerLook.Disc, PlayerLook.Hifi, PlayerLook.FrontPage, PlayerLook.Comic, PlayerLook.KitchenRadio, PlayerLook.Postcard, PlayerLook.CafeBoard, PlayerLook.PaperLayers, PlayerLook.Neon, PlayerLook.Pixels)),
    Places("Places", listOf(PlayerLook.NightSky, PlayerLook.Rainy, PlayerLook.CityLights, PlayerLook.Orbit)),
    Anime("Anime", listOf(PlayerLook.Headphones, PlayerLook.LateDesk, PlayerLook.Petals, PlayerLook.MangaPage));
    val label get() = tr(word)
}
/** The cover in a look of one's own. */
enum class LookCover(val word: String) { Full("Edge to edge"), Square("A square"), Round("A circle"), Record("A record"); val label get() = tr(word) }
enum class LookLetters(val word: String) { Plain("Plain"), Book("Book letters"), Typed("Typed"); val label get() = tr(word) }
/** The song's words on the cover's page: the line sung, a few round it, or as large as they fit. */
enum class LookWords(val word: String) { One("One line"), Few("A few lines"), Big("Big"); val label get() = tr(word) }

/** A look the person made: [base] with what they changed; null where it is as [base] has it. [colour]: its ground, as 0xRRGGBB; null from the cover. */
@Serializable @Immutable
data class OwnLook(val id: String = "", val name: String = "", val base: String = PlayerLook.Melt.name, val cover: String? = null, val colour: Int? = null, val letters: String? = null, val words: String? = null) {
    fun tidy() = copy(name = name.filter { it >= ' ' }.trim().take(SongSound.NAME), colour = colour?.and(0xFFFFFF))
    val style get() = LookStyle(PlayerLook.entries.firstOrNull { it.name == base } ?: PlayerLook.Melt, LookCover.entries.firstOrNull { it.name == cover }, colour, LookLetters.entries.firstOrNull { it.name == letters }, LookWords.entries.firstOrNull { it.name == words })
    fun sameAs(o: OwnLook) = copy(id = "", name = "") == o.copy(id = "", name = "")
}

/** What is drawn: a look, and what of it is the person's own (null: the look's). */
@Immutable data class LookStyle(val scene: PlayerLook = PlayerLook.Melt, val cover: LookCover? = null, val colour: Int? = null, val letters: LookLetters? = null, val words: LookWords? = null) {
    val face get() = letters ?: when (scene) { PlayerLook.Print, PlayerLook.FrontPage -> LookLetters.Book; PlayerLook.Ticket, PlayerLook.Pixels -> LookLetters.Typed; else -> LookLetters.Plain }
    val sung get() = words ?: if (scene == PlayerLook.BigWords || scene == PlayerLook.Quiet) LookWords.Big else LookWords.One
    /** Today's, with nothing of one's own: drawn as it always was. */
    val asEver get() = this == LookStyle()
    companion object {
        /** The grounds to choose from, beside the cover's own colour. */
        val COLOURS = listOf(0x12312F, 0x2E2357, 0x5A1F2B, 0x1B3A5C, 0xF3E9DA, 0x000000)
    }
}

/** A look's colours: the ground from [top] to [low], what is written on it, what is drawn beside ([second]), and what is lit. */
@Immutable data class LookPaint(val top: Color, val low: Color, val ink: Color, val second: Color, val third: Color, val lit: Color) {
    val light get() = top.luminance() > .4f
    /** On a button in [ink]. */
    val on get() = if (ink.luminance() > .4f) Color(0xFF14131A) else top
}

private val Cream = Color(0xFFF6F1E7); private val Coal = Color(0xFF241C18)

/** Two colours of a cover: what it leans to, and another far from that; made up where it has but one, or none. */
@Immutable data class CoverHues(val first: Color, val second: Color)
internal val PlainHues = CoverHues(Color.hsl(255f, .32f, .5f), Color.hsl(28f, .6f, .5f))

internal class Hsl(val h: Float, val s: Float, val l: Float)
internal fun Color.hsl(): Hsl {
    val max = maxOf(red, green, blue); val min = minOf(red, green, blue); val d = max - min; val l = (max + min) / 2
    val h = if (d == 0f) 0f else when (max) { red -> ((green - blue) / d).mod(6f); green -> (blue - red) / d + 2; else -> (red - green) / d + 4 } * 60
    return Hsl(h.mod(360f), if (d == 0f) 0f else (d / (1 - abs(max + min - 1)).coerceAtLeast(.01f)).coerceIn(0f, 1f), l)
}
/** [this] hue as rich and as light as said; a grey stays one. */
internal fun Color.toned(rich: Float, light: Float) = hsl().let { Color.hsl(it.h, minOf(rich, it.s * 1.3f), light) }
/** [c] made lighter (or darker, under light words) until [ink] is read on it. */
internal fun readUnder(c: Color, ink: Color, least: Float = 5f): Color {
    val h = c.hsl(); var l = h.l; val by = if (ink.luminance() < .4f) .02f else -.02f; var now = c
    while (contrast(now, ink) < least && l in .02f.. .98f) { l += by; now = Color.hsl(h.h, h.s, l.coerceIn(0f, 1f)) }
    return now
}

/** The hue a cover leans to ([coverColour]), and the one that stands out most against it. */
internal fun coverHues(b: ImageBitmap): CoverHues? {
    val first = coverColour(b) ?: return null; val h1 = first.hsl().h; val px = IntArray(b.width * b.height); b.readPixels(px)
    val weight = FloatArray(12); val sat = FloatArray(12); var all = 0f
    for (p in px) { val c = Color(p); val h = c.hsl(); if (h.s < .15f || h.l < .12f || h.l > .92f) continue; val w = h.s * (1 - abs(h.l - .5f)); all += w; val i = (h.h / 30).toInt().coerceIn(0, 11); weight[i] += w; sat[i] += h.s * w }
    val far = (0..11).filter { val d = abs(it * 30 + 15 - h1); minOf(d, 360 - d) >= 40 }.maxByOrNull { weight[it] }
    val second = if (far != null && weight[far] > all * .06f) Color.hsl(far * 30f + 15f, (sat[far] / weight[far]).coerceIn(.3f, 1f), .5f) else Color.hsl((h1 + 38f).mod(360f), first.hsl().s, .5f)
    return CoverHues(first, second)
}

/** The colours [this] look is painted in over a cover of [hues]; null for Melt as it always was (the theme's own). */
fun LookStyle.paint(hues: CoverHues, accent: Color): LookPaint? {
    val a = hues.first; val b = hues.second
    fun of(top: Color, low: Color, ink: Color = Cream, second: Color = b, third: Color = a, lit: Color? = null): LookPaint {
        val t = readUnder(top, ink); val w = readUnder(low, ink)
        return LookPaint(t, w, ink, second, third, lit ?: if (contrast(accent, t) >= 3f && contrast(accent, w) >= 3f) accent else ink)
    }
    // A ground of the person's own: the ink that reads on it, whatever the look.
    if (colour != null) Color(0xFF000000 or colour.toLong()).let { c -> val ink = if (c.luminance() > .3f) Coal else Cream; val low = if (c.luminance() > .3f) c else Color(c.red * .55f, c.green * .55f, c.blue * .55f)
        return of(c, low, ink, if (ink == Coal) b.toned(.6f, .45f) else b.toned(.5f, .4f), if (ink == Coal) a.toned(.6f, .35f) else a.toned(.5f, .32f)) }
    return when (scene) {
        PlayerLook.Melt -> if (asEver) null else of(a.toned(.5f, .27f), Color(0xFF0E0D12))
        PlayerLook.Record -> of(a.toned(.42f, .28f), a.toned(.4f, .1f))
        PlayerLook.Print -> Color.hsl(a.hsl().h, minOf(.45f, a.hsl().s), .91f).let { of(it, it, Coal) }
        PlayerLook.BigWords -> of(a.toned(.5f, .25f), b.toned(.42f, .33f))
        PlayerLook.Cassette -> of(b.toned(.55f, .4f), b.toned(.5f, .24f))
        PlayerLook.Ticket -> a.toned(.5f, .2f).let { of(it, it) }
        PlayerLook.Poster -> { val ink = a.toned(.6f, .15f); val paper = readUnder(b.toned(.85f, .64f), ink, 6f); LookPaint(paper, paper, ink, readUnder(a.toned(.6f, .42f), ink, 2.2f), a, ink) }
        PlayerLook.NightSky -> of(Color(0xFF0D1033), b.toned(.3f, .3f).let { c -> Color((c.red + .17f) / 2, (c.green + .15f) / 2, (c.blue + .4f) / 2) })
        PlayerLook.Quiet -> LookPaint(Color.Black, Color.Black, Cream, Cream, Cream, if (contrast(accent, Color.Black) >= 3f) accent else Cream)
        PlayerLook.Rainy -> of(a.toned(.35f, .2f), Color(0xFF15161C))
        PlayerLook.Pixels -> Color(0xFF9FF2C9).let { mint -> LookPaint(Color(0xFF14122A), Color(0xFF14122A), mint, b.toned(.6f, .5f), a.toned(.5f, .4f), mint) }
        PlayerLook.Ring -> of(a.toned(.4f, .25f), a.toned(.35f, .1f), second = b.toned(.85f, .68f))
        PlayerLook.FrontPage -> Color(0xFFECE5D5).let { of(it, it, Color(0xFF1C1A18)) }
        PlayerLook.Comic -> Color(0xFFFFD23F).let { of(it, it, Color(0xFF17141C)) }
        PlayerLook.KitchenRadio -> of(Color(0xFFA9D3C4), Color(0xFF7FB3A2), Color(0xFF1F3A34))
        PlayerLook.Postcard -> Color(0xFF7FA7B8).let { of(it, it, Color(0xFF14272F)) }
        PlayerLook.Orbit -> of(a.toned(.4f, .2f), Color(0xFF0D0A1A), second = b.toned(.8f, .65f))
        PlayerLook.LateDesk -> Color(0xFF241B3A).let { of(it, it) }
        PlayerLook.MangaPage -> Color(0xFFF7F6F2).let { of(it, it, Color(0xFF141217)) }
        PlayerLook.Petals -> of(Color(0xFFFFE6EA), Color(0xFFF7B9C9), Color(0xFF5A1F3C))
        PlayerLook.Glass -> of(a.toned(.45f, .22f), a.toned(.4f, .12f))
        PlayerLook.Disc -> of(Color(0xFFE6E9EF), Color(0xFFCDD3DE), Color(0xFF1E2230))
        PlayerLook.Hifi -> Color(0xFF50301F).let { of(it, Color(0xFF45281A)) }
        PlayerLook.CafeBoard -> Color(0xFF23302B).let { of(it, it) }
        PlayerLook.PaperLayers -> a.toned(.42f, .27f).let { of(it, it, second = b.toned(.85f, .64f), third = a.toned(.5f, .46f)) }
        PlayerLook.Neon -> of(Color(0xFF1F1626), Color(0xFF140D19))
        PlayerLook.CityLights -> of(Color(0xFF1A1636), Color(0xFF17122A))
        PlayerLook.Headphones -> Color(0xFF2A1740).let { of(it, it) }
    }
}
