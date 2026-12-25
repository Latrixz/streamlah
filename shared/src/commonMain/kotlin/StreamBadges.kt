package com.streamlah

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * What a stream is, as its name says it, in small badges: its quality in its colour, the languages with their flags, sound in
 * several languages or dubbed, its codec, its sound, its light range, what it was made from and its seeders. The codes are the
 * release names' own (AVC, AAC, WEB-DL: not translated); a language's name and the words under a quality are.
 */

/** The kinds of badge, each its own colour and picture. */
enum class BadgeKind { Quality, Language, Multi, Dub, Codec, Sound, Light, Release, Cam, Seeds, Plain }

/** One badge: its kind, what it says large, what small beneath ([sub]), and for a language, which ([languagesOf]'s name). */
@Immutable data class Badge(val kind: BadgeKind, val main: String, val sub: String? = null, val lang: String? = null)

private fun word(r: String) = Regex("""(?<![a-z0-9])($r)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val dualWord = word("dual(?:[ .-]?audio)?")
private val multiWord = word("multi(?:[ .-]?audio)?")
private val dubWord = word("dub|dubbed|dublado|doblado|doblaje")
private val releaseTag = Regex("""(?i)blu-?ray|bd-?rip|br-?rip|remux|web-?dl|web-?rip|web|hdtv|hdrip|dvdrip|multi|dual audio""")
private val soundTag = Regex("""(?i)(atmos|truehd|dts(-?hd)?( ?ma)?|dts-?x|ddp?\+? ?\d\.\d|dd\+|eac3|ac3|aac( ?\d\.\d)?|opus|flac)""")
private val soundIn = Regex("""(?i)(?<![a-z0-9])(atmos|truehd|dts(?:-?hd)?(?: ?ma)?|dts-?x|ddp?\+? ?\d\.\d|dd\+|eac3|ac3|aac(?: ?\d\.\d)?|opus|flac)(?![a-z0-9])""")
private val channels = Regex("""(\d\.\d)""")

/** A sound tag as it is shown: Dolby Digital Plus as DD+, its channels beneath. */
fun soundBadge(tag: String): Badge {
    val t = tag.lowercase().replace(" ", ""); val ch = channels.find(tag)?.value
    val main = when {
        t.startsWith("atmos") -> "ATMOS"; t.startsWith("truehd") -> "TRUEHD"
        t.startsWith("dts") -> when { "x" in t.drop(3) -> "DTS:X"; "hd" in t -> "DTS-HD"; else -> "DTS" }
        t.startsWith("ddp") || t.startsWith("dd+") || t == "eac3" -> "DD+"
        t.startsWith("dd") || t == "ac3" -> "DD"
        t.startsWith("aac") -> "AAC"; t == "opus" -> "OPUS"; t == "flac" -> "FLAC"
        else -> tag.uppercase()
    }
    return Badge(BadgeKind.Sound, main, ch ?: if (main == "DTS-HD" && "ma" in t) "MA" else null)
}

/** What a height is called beneath it: UHD, FHD, HD, SD. */
fun qualityWord(h: Int) = when { h >= 4320 -> "UHD"; h >= 2160 -> "UHD"; h >= 1440 -> "QHD"; h >= 1080 -> "FHD"; h >= 720 -> "HD"; else -> "SD" }

/** A language's code as release names write it: ENG, CHI, MAY. */
fun releaseCode(l: String): String = when (l) {
    "Chinese" -> "CHI"; "Malay" -> "MAY"; "Filipino" -> "FIL"; "Portuguese" -> "POR"; "Spanish" -> "SPA"; "French" -> "FRE"; "German" -> "GER"
    else -> languagesOf[l]?.firstOrNull { it.length == 3 && it.all { c -> c in 'a'..'z' } }?.uppercase() ?: l.take(3).uppercase()
}

/** Seeders as they fit: 412, 1.2k. */
private fun seedsText(n: Int) = if (n < 1000) "$n" else "${n / 1000}${if (n < 10000 && n % 1000 >= 100) ".${n % 1000 / 100}" else ""}k"

/** A stream's badges, in the order they are shown: what the picture is, what is heard, then what it was made from. At most [most] languages. */
fun badgesOf(f: StreamFace, most: Int = 4): List<Badge> {
    val name = plainLetters(f.given.ifEmpty { f.head + " " + f.rest.joinToString(" ") + " " + f.tags.joinToString(" ") })
    val out = ArrayList<Badge>()
    if (f.height > 0) out += Badge(BadgeKind.Quality, heightName(f.height)!!, qualityWord(f.height))
    for (t in f.tags) if (t == "DV" || t.startsWith("HDR")) out += Badge(BadgeKind.Light, t)
    val langs = (languagesIn(name) - MULTI).toList()
    langs.take(most).forEach { out += Badge(BadgeKind.Language, releaseCode(it), lang = it) }
    if (langs.size > most) out += Badge(BadgeKind.Plain, "+${langs.size - most}")
    when { dualWord.containsMatchIn(name) -> out += Badge(BadgeKind.Multi, "DUAL", "audio"); multiWord.containsMatchIn(name) -> out += Badge(BadgeKind.Multi, "MULTI", "audio") }
    if (dubWord.containsMatchIn(name)) out += Badge(BadgeKind.Dub, "DUBBED")
    when { "AV1" in f.tags -> Badge(BadgeKind.Codec, "AV1"); "HEVC" in f.tags -> Badge(BadgeKind.Codec, "HEVC", "H.265"); "H.264" in f.tags -> Badge(BadgeKind.Codec, "AVC", "H.264"); else -> null }?.let { out += it }
    soundIn.findAll(name).map { soundBadge(it.value) }.distinctBy { it.main }.forEach { out += it }
    releaseOf(name)?.let { out += Badge(if (it == "CAM") BadgeKind.Cam else BadgeKind.Release, it) }
    seedsIn(f.given).takeIf { it > 0 }?.let { out += Badge(BadgeKind.Seeds, seedsText(it)) }
    // What is left of its tags: the file (MKV), its depth (10bit), IMAX.
    val known = setOf("DV", "HDR", "HDR10+", "AV1", "HEVC", "H.264") + listOfNotNull(f.quality)
    for (t in f.tags) if (t !in known && !soundTag.matches(t) && !releaseTag.matches(t)) out += Badge(BadgeKind.Plain, t)
    return out
}

/** Of a stream's other words, those its badges don't already say: its languages, sound in several, its seeders. */
fun factsOf(f: StreamFace): List<String> = f.rest.filter { part ->
    if (seedsIn(part) > 0 && part.trim().let { p -> p.dropWhile { !it.isDigit() }.all { it.isDigit() } }) return@filter false
    val words = part.split(Regex("""[\s,/+&|]+""")).filter { it.isNotEmpty() }
    words.isEmpty() || !words.all { w -> languagesIn(w).isNotEmpty() || w.lowercase() in setOf("audio", "dub", "dubbed", "and") }
}

/** The colour of a badge's kind; darker on a light page, where the bright ones would fade. */
@Composable
fun badgeHue(b: Badge): Color {
    val c = when (b.kind) {
        BadgeKind.Quality -> qualityHue(heightOf(b.main))
        BadgeKind.Multi -> Color(0xFF5BC8F5); BadgeKind.Dub -> Color(0xFFFFB14A); BadgeKind.Codec -> Color(0xFFA98BFF)
        BadgeKind.Sound -> Color(0xFF7FB2FF); BadgeKind.Seeds -> Color(0xFF5FE3B5); BadgeKind.Cam -> Color(0xFFFF6A4D)
        else -> Ink.ivory
    }
    return if (Ink.light && b.kind != BadgeKind.Language && b.kind != BadgeKind.Plain && b.kind != BadgeKind.Light && b.kind != BadgeKind.Release) lerp(c, Color.Black, .38f) else c
}

private fun heightOf(q: String) = when (q) { "8K" -> 4320; "4K" -> 2160; else -> q.removeSuffix("p").toIntOrNull() ?: 0 }

/** A quality's colour: 4K gold, 1440p blue, 1080p teal, 720p violet, lower grey. */
fun qualityHue(h: Int) = when { h >= 2160 -> Color(0xFFF5C451); h >= 1440 -> Color(0xFF6FB6FF); h >= 1080 -> Color(0xFF4FD1C5); h >= 720 -> Color(0xFFB79CFF); else -> Color(0xFF8A8B90) }

internal object BadgeIcons {
    val screen = Icons.huge("M3 7.5C3 5.6 4.6 4 6.5 4H17.5C19.4 4 21 5.6 21 7.5V13.5C21 15.4 19.4 17 17.5 17H6.5C4.6 17 3 15.4 3 13.5V7.5Z", "M8 21H16", "M12 17V21")
    val waves = Icons.huge("M3 10V14", "M7 7V17", "M11 4V20", "M15 8V16", "M19 11V13")
    val mic = Icons.huge("M9 6C9 4.3 10.3 3 12 3C13.7 3 15 4.3 15 6V11C15 12.7 13.7 14 12 14C10.3 14 9 12.7 9 11V6Z", "M5.5 11C5.5 14.6 8.4 17.5 12 17.5C15.6 17.5 18.5 14.6 18.5 11", "M12 17.5V21")
    val chip = Icons.huge("M6 8.5C6 7.1 7.1 6 8.5 6H15.5C16.9 6 18 7.1 18 8.5V15.5C18 16.9 16.9 18 15.5 18H8.5C7.1 18 6 16.9 6 15.5V8.5Z", "M10 10H14V14H10Z", "M9 2.5V6M15 2.5V6M9 18V21.5M15 18V21.5M2.5 9H6M2.5 15H6M18 9H21.5M18 15H21.5")
    val note = Icons.huge("M9 18V5L20 3V16", "M9 18C9 19.4 7.9 20.5 6.5 20.5C5.1 20.5 4 19.4 4 18C4 16.6 5.1 15.5 6.5 15.5C7.9 15.5 9 16.6 9 18Z", "M20 16C20 17.4 18.9 18.5 17.5 18.5C16.1 18.5 15 17.4 15 16C15 14.6 16.1 13.5 17.5 13.5C18.9 13.5 20 14.6 20 16Z")
    val seed = Icons.huge("M12 20V5", "M6 11L12 5L18 11")
}

/** A stream's badges, wrapping as they need. [named]: a language's name beside its code, where there is room. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StreamBadges(badges: List<Badge>, modifier: Modifier = Modifier, named: Boolean = LocalWide.current) {
    if (badges.isEmpty()) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        for (b in badges) BadgeView(b, named)
    }
}

@Composable
private fun BadgeView(b: Badge, named: Boolean) {
    val type = LocalType.current; val hue = badgeHue(b)
    val main = type.small.copy(fontSize = 12.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = .2.sp, color = hue)
    val small = type.small.copy(fontSize = 7.5.sp, lineHeight = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = .5.sp, color = hue.copy(alpha = .8f))
    val tag = type.small.copy(fontSize = 10.5.sp, lineHeight = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = .3.sp)
    val shape = RoundedCornerShape(5.dp)
    when (b.kind) {
        BadgeKind.Light -> if (b.main == "DV") Txt(b.main, tag.copy(color = Ink.base), Modifier.background(Ink.ivory, shape).padding(horizontal = 6.dp, vertical = 2.dp))
            else Txt(b.main, tag.copy(color = Color(0xFF3A1D00)), Modifier.background(Brush.horizontalGradient(listOf(Color(0xFFF6D365), Color(0xFFFDA085))), shape).padding(horizontal = 6.dp, vertical = 2.dp))
        BadgeKind.Release, BadgeKind.Cam, BadgeKind.Plain -> {
            val ink = if (b.kind == BadgeKind.Cam) hue else Ink.mute
            Txt(b.main, tag.copy(color = ink), Modifier.border(1.dp, ink.copy(alpha = .5f), shape).padding(horizontal = 6.dp, vertical = 1.5.dp))
        }
        BadgeKind.Language -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Flag(b.lang!!, 15.dp)
            Txt(b.main, main.copy(color = Ink.ivory))
            if (named) Txt(languageWord(b.lang), type.small.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), Modifier.drawLeftRule().padding(start = 5.dp))
        }
        else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val icon = when (b.kind) { BadgeKind.Quality -> BadgeIcons.screen; BadgeKind.Multi -> BadgeIcons.waves; BadgeKind.Dub -> BadgeIcons.mic; BadgeKind.Codec -> BadgeIcons.chip; BadgeKind.Sound -> BadgeIcons.note; else -> BadgeIcons.seed }
            Icon(icon, 15.dp, hue)
            val sub = b.sub?.let { if (it == "audio") tr("audio") else it }
            if (sub == null) Txt(b.main, main)
            else Column { Txt(b.main, main); Txt(sub.uppercase(), small) }
        }
    }
}

private fun Modifier.drawLeftRule() = this.drawBehind {
    val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width else 0f
    drawLine(Color.White.copy(alpha = .2f), Offset(x, size.height * .15f), Offset(x, size.height * .85f), 1.dp.toPx())
}

/* Flags: a language by a country where it is spoken, drawn small and round; one with no flag here, its code on a disc. */

private val flagOf = mapOf(
    "English" to "GB", "Chinese" to "CN", "Malay" to "MY", "Tamil" to "IN", "Indonesian" to "ID", "Japanese" to "JP", "Korean" to "KR", "Thai" to "TH",
    "Vietnamese" to "VN", "Hindi" to "IN", "Telugu" to "IN", "Malayalam" to "IN", "Kannada" to "IN", "Bengali" to "IN", "Bhojpuri" to "IN", "Spanish" to "ES", "French" to "FR",
    "Arabic" to "SA", "Filipino" to "PH", "Portuguese" to "BR", "German" to "DE", "Italian" to "IT", "Dutch" to "NL", "Russian" to "RU", "Ukrainian" to "UA",
    "Polish" to "PL", "Turkish" to "TR", "Swedish" to "SE", "Greek" to "GR", "Czech" to "CZ", "Romanian" to "RO", "Hungarian" to "HU", "Hebrew" to "IL", "Persian" to "IR",
)

/** A language's flag, round, [size] across; [MULTI] is sound waves. */
@Composable
fun Flag(lang: String, size: Dp, modifier: Modifier = Modifier) {
    val country = flagOf[lang]
    if (lang == MULTI) Box(modifier.size(size).background(Color(0xFF1E3A4A), CircleShape), Alignment.Center) { Icon(BadgeIcons.waves, size * .7f, Color(0xFF5BC8F5)) }
    else if (country == null) Box(modifier.size(size).background(Ink.ivory.copy(alpha = .14f), CircleShape), Alignment.Center) {
        Txt(releaseCode(lang).take(2), LocalType.current.small.copy(fontSize = (size.value * .38f).sp, lineHeight = (size.value * .4f).sp, fontWeight = FontWeight.ExtraBold, color = Ink.ivory))
    }
    else Canvas(modifier.size(size).clip(CircleShape)) { drawFlag(country) }
}

private fun DrawScope.bandsH(vararg c: Long) = bandsH(c.map { Color(it) })
private fun DrawScope.bandsH(c: List<Color>) { val h = size.height / c.size; c.forEachIndexed { i, x -> drawRect(x, Offset(0f, i * h), Size(size.width, h + 1)) } }
private fun DrawScope.bandsV(vararg c: Long) = bandsV(c.map { Color(it) })
private fun DrawScope.bandsV(c: List<Color>) { val w = size.width / c.size; c.forEachIndexed { i, x -> drawRect(x, Offset(i * w, 0f), Size(w + 1, size.height)) } }
private fun DrawScope.star(cx: Float, cy: Float, r: Float, c: Color) {
    val p = Path()
    for (i in 0 until 10) {
        val a = -kotlin.math.PI / 2 + i * kotlin.math.PI / 5; val rr = if (i % 2 == 0) r else r * .42f
        val x = cx + (rr * kotlin.math.cos(a)).toFloat(); val y = cy + (rr * kotlin.math.sin(a)).toFloat()
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close(); drawPath(p, c)
}

private fun DrawScope.drawFlag(c: String) {
    val w = size.width; val h = size.height
    val white = Color.White; val red = Color(0xFFD52B1E)
    when (c) {
        "GB" -> {
            drawRect(Color(0xFF1F3F9A))
            drawLine(white, Offset(0f, 0f), Offset(w, h), w * .2f); drawLine(white, Offset(w, 0f), Offset(0f, h), w * .2f)
            drawLine(Color(0xFFD0213A), Offset(0f, 0f), Offset(w, h), w * .07f); drawLine(Color(0xFFD0213A), Offset(w, 0f), Offset(0f, h), w * .07f)
            drawRect(white, Offset(w * .35f, 0f), Size(w * .3f, h)); drawRect(white, Offset(0f, h * .35f), Size(w, h * .3f))
            drawRect(Color(0xFFD0213A), Offset(w * .41f, 0f), Size(w * .18f, h)); drawRect(Color(0xFFD0213A), Offset(0f, h * .41f), Size(w, h * .18f))
        }
        "CN" -> { drawRect(Color(0xFFDE2910)); star(w * .32f, h * .35f, w * .2f, Color(0xFFFFDE00)) }
        "VN" -> { drawRect(Color(0xFFDA251D)); star(w * .5f, h * .52f, w * .3f, Color(0xFFFFFF00)) }
        "MY" -> {
            val s = h / 8
            for (i in 0 until 8) drawRect(if (i % 2 == 0) Color(0xFFCC0001) else white, Offset(0f, i * s), Size(w, s + 1))
            drawRect(Color(0xFF010066), size = Size(w * .55f, h * .55f))
            drawCircle(Color(0xFFFFCC00), w * .17f, Offset(w * .22f, h * .27f)); drawCircle(Color(0xFF010066), w * .14f, Offset(w * .27f, h * .27f))
            star(w * .42f, h * .27f, w * .08f, Color(0xFFFFCC00))
        }
        "JP" -> { drawRect(white); drawCircle(Color(0xFFBC002D), w * .26f) }
        "KR" -> {
            drawRect(white)
            drawArc(Color(0xFFCD2E3A), 180f, 180f, true, Offset(w * .25f, h * .25f), Size(w * .5f, h * .5f))
            drawArc(Color(0xFF0047A0), 0f, 180f, true, Offset(w * .25f, h * .25f), Size(w * .5f, h * .5f))
        }
        "TH" -> { bandsH(0xFFA51931, 0xFFFFFFFF, 0xFF2D2A4A, 0xFF2D2A4A, 0xFFFFFFFF, 0xFFA51931) }
        "IN" -> { bandsH(0xFFFF9933, 0xFFFFFFFF, 0xFF138808); drawCircle(Color(0xFF000080), w * .11f, style = Stroke(w * .05f)) }
        "ID" -> bandsH(0xFFCE1126, 0xFFFFFFFF)
        "ES" -> { bandsH(0xFFAA151B, 0xFFF1BF00, 0xFFF1BF00, 0xFFAA151B) }
        "FR" -> bandsV(0xFF0055A4, 0xFFFFFFFF, 0xFFEF4135)
        "IT" -> bandsV(0xFF009246, 0xFFFFFFFF, 0xFFCE2B37)
        "DE" -> bandsH(0xFF000000, 0xFFDD0000, 0xFFFFCE00)
        "NL" -> bandsH(0xFFAE1C28, 0xFFFFFFFF, 0xFF21468B)
        "RU" -> bandsH(0xFFFFFFFF, 0xFF0039A6, 0xFFD52B1E)
        "UA" -> bandsH(0xFF0057B7, 0xFFFFD700)
        "PL" -> bandsH(0xFFFFFFFF, 0xFFDC143C)
        "RO" -> bandsV(0xFF002B7F, 0xFFFCD116, 0xFFCE1126)
        "HU" -> bandsH(0xFFCE2939, 0xFFFFFFFF, 0xFF477050)
        "CZ" -> { bandsH(0xFFFFFFFF, 0xFFD7141A); val p = Path().apply { moveTo(0f, 0f); lineTo(w * .5f, h * .5f); lineTo(0f, h); close() }; drawPath(p, Color(0xFF11457E)) }
        "PH" -> { bandsH(0xFF0038A8, 0xFFCE1126); val p = Path().apply { moveTo(0f, 0f); lineTo(w * .55f, h * .5f); lineTo(0f, h); close() }; drawPath(p, white); drawCircle(Color(0xFFFCD116), w * .08f, Offset(w * .18f, h * .5f)) }
        "BR" -> {
            drawRect(Color(0xFF009C3B))
            val p = Path().apply { moveTo(w * .5f, h * .12f); lineTo(w * .92f, h * .5f); lineTo(w * .5f, h * .88f); lineTo(w * .08f, h * .5f); close() }; drawPath(p, Color(0xFFFFDF00))
            drawCircle(Color(0xFF002776), w * .2f)
        }
        "SA" -> { drawRect(Color(0xFF006C35)); drawRect(white, Offset(w * .22f, h * .58f), Size(w * .56f, h * .06f)) }
        "TR" -> { drawRect(Color(0xFFE30A17)); drawCircle(white, w * .24f, Offset(w * .42f, h * .5f)); drawCircle(Color(0xFFE30A17), w * .19f, Offset(w * .48f, h * .5f)); star(w * .7f, h * .5f, w * .1f, white) }
        "SE" -> { drawRect(Color(0xFF006AA7)); drawRect(Color(0xFFFECC00), Offset(w * .3f, 0f), Size(w * .16f, h)); drawRect(Color(0xFFFECC00), Offset(0f, h * .42f), Size(w, h * .16f)) }
        "GR" -> { val s = h / 9; for (i in 0 until 9) drawRect(if (i % 2 == 0) Color(0xFF0D5EAF) else white, Offset(0f, i * s), Size(w, s + 1)); drawRect(Color(0xFF0D5EAF), size = Size(w * .45f, h * .56f)); drawRect(white, Offset(w * .18f, 0f), Size(w * .09f, h * .56f)); drawRect(white, Offset(0f, h * .23f), Size(w * .45f, h * .1f)) }
        "IL" -> { drawRect(white); drawRect(Color(0xFF0038B8), Offset(0f, h * .15f), Size(w, h * .12f)); drawRect(Color(0xFF0038B8), Offset(0f, h * .73f), Size(w, h * .12f)); drawCircle(Color(0xFF0038B8), w * .15f, style = Stroke(w * .05f)) }
        "IR" -> bandsH(0xFF239F40, 0xFFFFFFFF, 0xFFDA0000)
        else -> drawRect(red)
    }
}

/* The language cards: a language with its flag and its code, chosen with a tick (several), a dot (one) or 1st and 2nd. */

/** How the cards choose: [Many], any number; [One], a single; [Two], a first and a second. */
enum class CardPick { Many, One, Two }

/** The languages offered first in the cards; the rest are behind More languages. */
val commonLanguages = listOf("English", "Chinese", "Malay", "Indonesian", "Tamil", "Hindi", "Korean", "Japanese", "Thai", "Vietnamese", "Filipino", "Spanish", "Portuguese", "French", "German", "Arabic", "Russian")

/**
 * The languages as cards, as many in a row as fit: [chosen] lit, with a tick ([CardPick.Many]), a dot ([CardPick.One]) or 1st/2nd ([CardPick.Two], [chosen]'s order).
 * [none] (a card of its own, first) is "no language": As the video has it. Each card is a key of its own for a remote.
 */
@Composable
fun LanguageCards(all: List<String>, chosen: List<String>, pick: CardPick, modifier: Modifier = Modifier, none: String? = null, onNone: () -> Unit = {}, onPick: (String) -> Unit) {
    val type = LocalType.current
    val cells: List<String?> = (if (none != null) listOf(null) else emptyList<String?>()) + all
    // As many across as fit at about 170dp each: two on a phone, three or four wider.
    BoxWithConstraints(modifier) { val across = (maxWidth / 170.dp).toInt().coerceIn(2, 4)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        for (row in cells.chunked(across)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (l in row) {
                val at = if (l == null) -1 else chosen.indexOf(l)
                val on = if (l == null) chosen.isEmpty() else at >= 0
                val shape = RoundedCornerShape(12.dp)
                Row(
                    Modifier.weight(1f).pressable(12.dp) { if (l == null) onNone() else onPick(l) }
                        .background(if (on) Ink.pandan.copy(alpha = if (Ink.light) .12f else .09f) else Ink.raised, shape)
                        .border(1.dp, if (on) Ink.pandan.copy(alpha = .55f) else Ink.line, shape).padding(horizontal = 10.dp, vertical = 10.dp),
                    Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
                ) {
                    if (l == null) Box(Modifier.size(22.dp).background(Ink.ivory.copy(alpha = .1f), CircleShape), Alignment.Center) { Icon(BadgeIcons.waves, 14.dp, Ink.mute) }
                    else Flag(l, 22.dp)
                    Column(Modifier.weight(1f)) {
                        Txt(if (l == null) none!! else languageWord(l), type.label.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold), maxLines = 2)
                        if (l != null && l != MULTI) Txt(releaseCode(l), type.small.copy(fontSize = 11.sp))
                    }
                    when {
                        pick == CardPick.Two && l != null -> if (on) Txt(if (at == 0) tr("1st") else tr("2nd"), type.small.copy(fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold, color = Ink.on), Modifier.background(Ink.pandan, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                            else Box(Modifier.size(20.dp).border(1.5.dp, Ink.mute.copy(alpha = .5f), RoundedCornerShape(6.dp)))
                        pick == CardPick.Many -> Box(Modifier.size(20.dp).then(if (on) Modifier.background(Ink.pandan, RoundedCornerShape(6.dp)) else Modifier.border(1.5.dp, Ink.mute.copy(alpha = .5f), RoundedCornerShape(6.dp))), Alignment.Center) { if (on) Icon(Icons.check, 13.dp, Ink.on) }
                        else -> Box(Modifier.size(20.dp).border(1.5.dp, if (on) Ink.pandan else Ink.mute.copy(alpha = .5f), CircleShape), Alignment.Center) { if (on) Box(Modifier.size(10.dp).background(Ink.pandan, CircleShape)) }
                    }
                }
            }
            repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
        }
    } }
}

/** The qualities as cards in a row, each in its colour, those [chosen] lit with a tick. */
@Composable
fun QualityCards(chosen: Set<Int>, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        for (q in QUALITY_STEPS) {
            val on = q in chosen; val hue = qualityHue(q).let { if (Ink.light) lerp(it, Color.Black, .38f) else it }
            val shape = RoundedCornerShape(12.dp)
            Column(
                Modifier.weight(1f).pressable(12.dp) { onPick(q) }.background(if (on) hue.copy(alpha = .1f) else Ink.raised, shape)
                    .border(1.5.dp, if (on) hue.copy(alpha = .8f) else Ink.line, shape).padding(vertical = 10.dp),
                Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally,
            ) {
                Icon(BadgeIcons.screen, 18.dp, if (on) hue else Ink.mute)
                Txt(heightName(q)!!, type.label.copy(fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = if (on) hue else Ink.mute))
                Txt(qualityWord(q), type.small.copy(fontSize = 8.5.sp, fontWeight = FontWeight.Bold, letterSpacing = .6.sp, color = if (on) hue.copy(alpha = .8f) else Ink.mute))
            }
        }
    }
}
