package com.streamlah

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Settings' choices drawn as what they choose: tiles with a picture each, colours as swatches, a page as it will look,
 * a line that takes something away (in red), and the lines that say how a thing works, each with its picture.
 * Every tile and swatch is a stop for a remote's or keyboard's focus (pressable): left and right go along them, OK picks.
 */

/** A group's card around what isn't a [Pick]: its corners as its place in the group gives them. */
@Composable
internal fun Modifier.settingCard(): Modifier = fillMaxWidth().background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(18.dp))

/**
 * A group's card holding a few choices, one stop for a remote's or keyboard's focus, as [Segments] is: left and right choose the
 * one beside (never out of the line), OK the next; a touch or click on one chooses it.
 */
@Composable
private fun <T> Modifier.choosing(all: List<T>, now: T, set: (T) -> Unit): Modifier {
    val end = LocalEnd.current; val shape = end?.shape ?: RoundedCornerShape(18.dp)
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val pick by rememberUpdatedState(set); val here by rememberUpdatedState(all.indexOf(now).coerceAtLeast(0))
    return fillMaxWidth().onPreviewKeyEvent { e ->
        val left = e.key == Key.DirectionLeft; val right = e.key == Key.DirectionRight
        if (!left && !right) false
        else { if (e.type == KeyEventType.KeyDown) { val to = (here + if (left != rtl) -1 else 1).coerceIn(0, all.lastIndex); if (to != here) pick(all[to]) }; true }
    }.pressable(18.dp, inside = end?.ring ?: shape) { pick(all[(here + 1) % all.size]) }.background(Ink.raised, shape)
}

/** A line's name, with its picture before it and what it is set to after it: over tiles or swatches. */
@Composable
private fun ChoiceHead(name: String, note: String?, value: String?, lead: (@Composable () -> Unit)?) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        lead?.invoke()
        Column(Modifier.weight(1f)) {
            Txt(name, settingName(type), maxLines = 2)
            if (note != null) Txt(note, settingNote(type), Modifier.padding(top = 3.dp), 3)
        }
        if (value != null) Txt(value, type.small.copy(fontSize = 13.sp, fontWeight = FontWeight.Normal), Modifier.widthIn(max = 160.dp), 1)
    }
}

/**
 * A few choices side by side, each a tile with its picture ([picture], given the choice and whether it is the one set) and
 * its name under it. In a long language the names take two lines.
 */
@Composable
fun <T> PictureTiles(name: String?, all: List<T>, now: T, label: (T) -> String, modifier: Modifier = Modifier, note: String? = null, lead: (@Composable () -> Unit)? = null,
                     height: Dp = 52.dp, /** How many beside each other; more go on lines under them. */ across: Int = all.size, /** For the chosen tile: where a remote's focus goes first. */ focus: Modifier = Modifier, picture: @Composable BoxScope.(T, Boolean) -> Unit, set: (T) -> Unit) {
    val type = LocalType.current
    Column((if (name != null && LocalEnd.current != null) modifier.foundHere(name) else modifier).then(focus).choosing(all, now, set).padding(12.dp)) {
        if (name != null) ChoiceHead(name, note, null, lead)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { for (line in all.chunked(across.coerceAtLeast(1))) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(8.dp)) {
            for (x in line) {
                val on = x == now; val shape = RoundedCornerShape(14.dp)
                Column(Modifier.weight(1f).fillMaxHeight().pointerInput(x) { detectTapGestures { set(x) } }.background(Ink.base, shape).border(1.5.dp, if (on) Ink.pandan else Ink.line, shape).padding(6.dp),
                    Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(10.dp)), Alignment.Center) { picture(x, on) }
                    Txt(label(x), type.small.copy(fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) Ink.ivory else Ink.mute, textAlign = TextAlign.Center), Modifier.fillMaxWidth(), 2)
                }
            }
            repeat(across - line.size) { Spacer(Modifier.weight(1f)) }
        } }
    }
}

/** Colours to choose from, as round swatches; a choice without one ([colour] null) is an empty ring. */
@Composable
fun <T> Swatches(name: String, all: List<T>, now: T, label: (T) -> String, colour: (T) -> Color?, modifier: Modifier = Modifier, note: String? = null, lead: (@Composable () -> Unit)? = null, focus: Modifier = Modifier, set: (T) -> Unit) {
    Column((if (LocalEnd.current != null) modifier.foundHere(name) else modifier).then(focus).choosing(all, now, set).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 14.dp)) {
        ChoiceHead(name, note, label(now), lead)
        Row(Modifier.padding(start = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            for (x in all) {
                val on = x == now; val c = colour(x)
                Box(Modifier.size(42.dp).pointerInput(x) { detectTapGestures { set(x) } }.border(2.dp, if (on) Ink.pandan else Color.Transparent, CircleShape).padding(5.dp), Alignment.Center) {
                    if (c != null) Box(Modifier.fillMaxSize().background(c, CircleShape).border(1.dp, Color.White.copy(alpha = .18f), CircleShape))
                    else Canvas(Modifier.fillMaxSize()) {
                        drawCircle(Ink.mute, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
                        drawLine(Ink.mute, Offset(size.width * .28f, size.height * .72f), Offset(size.width * .72f, size.height * .28f), 1.5.dp.toPx())
                    }
                }
            }
        }
    }
}

/** A line that takes something away for good: its picture and its name in red. */
@Composable
fun DangerLine(text: String, modifier: Modifier = Modifier, note: String? = null, icon: ImageVector = Icons.bin, onClick: () -> Unit) {
    val type = LocalType.current; val end = LocalEnd.current
    Row((if (end != null) modifier.foundHere(text) else modifier).fillMaxWidth().pressable(14.dp, inside = end?.ring, onClick = onClick).background(Ink.raised, end?.shape ?: RoundedCornerShape(14.dp))
        .padding(horizontal = 16.dp, vertical = if (note != null) 12.dp else 13.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        SettingIcon(icon, Hue.red)
        Column(Modifier.weight(1f)) {
            Txt(text, settingName(type).copy(color = Hue.red), maxLines = 2)
            if (note != null) Txt(note, settingNote(type), Modifier.padding(top = 3.dp), 3)
        }
    }
}

/** A word on how something works, with its picture before it: one of a few such under a page. */
fun androidx.compose.foundation.lazy.LazyListScope.told(icon: ImageVector, hue: Color, text: String) = item {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.Top) {
        SettingIcon(icon, hue, 30.dp)
        Txt(text, type.small.copy(fontWeight = FontWeight.Normal, lineHeight = 18.sp), Modifier.weight(1f).padding(top = 5.dp), 6)
    }
}

/** Numbers side by side, each large over what it counts: the top of a page with something to count. */
@Composable
fun Counts(all: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        for ((n, what) in all) Column(Modifier.weight(1f).background(Ink.raised, RoundedCornerShape(16.dp)).border(1.dp, Ink.line, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp)) {
            Txt(n, type.label.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold), maxLines = 1)
            Txt(what, settingNote(type), Modifier.padding(top = 2.dp), 2)
        }
    }
}

/** A page fit as a picture: the screen, and the page in it as that fit lays it. */
@Composable
fun FitPicture(fit: PageFit, on: Boolean) {
    val line = if (on) Ink.pandan else Ink.mute
    Canvas(Modifier.size(46.dp, 40.dp)) {
        val w = size.width; val h = size.height; val r = CornerRadius(4.dp.toPx())
        drawRoundRect(line, style = Stroke(1.5.dp.toPx()), cornerRadius = r)
        val page = Color.White.copy(alpha = if (on) .85f else .5f)
        val (pw, ph) = when (fit) {
            PageFit.Auto -> w * .5f to h * .76f
            PageFit.Whole -> w * .4f to h * .62f
            PageFit.Width -> w * .86f to h * 1.3f
            PageFit.Height -> w * .52f to h * .86f
        }
        clipRect(2f, 2f, w - 2f, h - 2f) { drawRoundRect(page, Offset((w - pw) / 2, if (fit == PageFit.Width) h * .1f else (h - ph) / 2), Size(pw, ph), CornerRadius(2.dp.toPx())) }
    }
}

/** "Aa" in a paper's colours and the letters chosen: a tile of Paper or Letters. */
@Composable
fun LettersPicture(ground: Color, ink: Color, letters: FontFamily?) {
    val type = LocalType.current
    Box(Modifier.fillMaxSize().background(ground), Alignment.Center) {
        Txt("Aa", type.label.copy(color = ink, fontSize = 22.sp, fontWeight = FontWeight.Medium, fontFamily = letters), maxLines = 1)
    }
}

/**
 * Manga pages as the reader will show them: one or two side by side ([two]), laid as the fit has them, on the ground chosen,
 * through the colour filter, the tint and the brightness.
 */
@Composable
fun MangaPreview(look: ReaderLook, two: Boolean, modifier: Modifier = Modifier) {
    val ground = groundOf(look.ground, Ink.base)
    val filter = filterOf(look.filter)
    val shape = RoundedCornerShape(20.dp)
    Box(modifier.fillMaxWidth().height(156.dp).clip(shape).background(ground).border(1.dp, Ink.line, shape)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height; val gap = 6.dp.toPx()
            val n = if (two) 2 else 1
            val (pw, ph) = when (look.fit) {
                PageFit.Auto, PageFit.Whole -> h * .8f * .68f to h * .8f
                PageFit.Height -> h * .94f * .68f to h * .94f
                PageFit.Width -> (w * .86f - gap * (n - 1)) / n to (w * .86f - gap * (n - 1)) / n / .68f
            }
            val total = pw * n + gap * (n - 1)
            val top = if (look.fit == PageFit.Width) h * .06f else (h - ph) / 2
            for (i in 0 until n) {
                val x = (w - total) / 2 + i * (pw + gap)
                val pad = pw * .08f
                drawRect(Color(0xFFF2F0EA), Offset(x, top), Size(pw, ph), colorFilter = filter)
                // Three panels: a sky, a dark one, a grey one.
                val inner = pw - pad * 2; val third = (ph - pad * 4) / 3
                drawRect(Color(0xFF6FA8DC), Offset(x + pad, top + pad), Size(inner, third), colorFilter = filter)
                drawRect(Color(0xFF2B2B2B), Offset(x + pad, top + pad * 2 + third), Size(inner * .55f, third), colorFilter = filter)
                drawRect(Color(0xFF8C8C8C), Offset(x + pad * 1.5f + inner * .55f, top + pad * 2 + third), Size(inner * .45f - pad * .5f, third), colorFilter = filter)
                drawRect(Color(0xFFD9774A), Offset(x + pad, top + pad * 3 + third * 2), Size(inner, third), colorFilter = filter)
            }
            if (look.tint != PageTint.None) drawRect(Color(look.tint.colour).copy(alpha = look.tintStrength / 100f * .5f))
            if (look.light in 0..99) drawRect(Color.Black.copy(alpha = (100 - look.light) / 100f * .8f))
        }
    }
}

/** Channels as they look on Home: square or round. */
@Composable
fun ChannelsPicture(round: Boolean) {
    Row(Modifier.fillMaxSize(), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        for (c in listOf(Hue.blue, Hue.red, Hue.amber)) Box(Modifier.size(22.dp).background(c, if (round) CircleShape else RoundedCornerShape(6.dp)))
    }
}

/** A start where there is nothing yet: a large picture, what it is, and what to do. */
@Composable
fun EmptyStart(icon: ImageVector, hue: Color, title: String, text: String, modifier: Modifier = Modifier) {
    val type = LocalType.current; val shape = RoundedCornerShape(22.dp)
    Column(modifier.fillMaxWidth().background(Ink.raised, shape).background(Brush.radialGradient(listOf(hue.copy(alpha = .22f), Color.Transparent), radius = 700f, center = Offset(900f, 0f)), shape)
        .border(1.dp, Ink.line, shape).padding(horizontal = 20.dp, vertical = 22.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        SettingIcon(icon, hue, 60.dp)
        Txt(title, type.label.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center), Modifier.padding(top = 8.dp), 2)
        Txt(text, settingNote(type).copy(textAlign = TextAlign.Center), maxLines = 4)
    }
}

/** A way to begin, as a tile: its picture, its name and a word on it. */
@Composable
fun StartTile(icon: ImageVector, hue: Color, title: String, text: String, modifier: Modifier = Modifier, main: Boolean = false, onClick: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(18.dp)
    Column(modifier.pressable(18.dp, onClick = onClick).background(Ink.raised, shape)
        .then(if (main) Modifier.background(Brush.linearGradient(listOf(Ink.pandan.copy(alpha = .16f), Color.Transparent)), shape).border(1.5.dp, Ink.pandan.copy(alpha = .5f), shape) else Modifier.border(1.dp, Ink.line, shape))
        .padding(14.dp), Arrangement.spacedBy(4.dp)) {
        SettingIcon(icon, hue, 32.dp)
        Txt(title, type.label.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold), Modifier.padding(top = 6.dp), 2)
        Txt(text, settingNote(type), maxLines = 3)
    }
}

/** How much this profile has watched, on all its devices: the hours large, then the days, what was finished and from how many sources. */
@Composable
internal fun WatchedCard(f: FrameFacts, on: Boolean, modifier: Modifier = Modifier) {
    val type = LocalType.current; val shape = RoundedCornerShape(22.dp)
    val hue = if (on) Hue.green else Ink.mute
    Column(modifier.fillMaxWidth().background(Ink.raised, shape).background(Brush.radialGradient(listOf(hue.copy(alpha = .22f), Color.Transparent), radius = 800f, center = Offset(1000f, 0f)), shape)
        .border(1.dp, Ink.line, shape).padding(18.dp), Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingIcon(Icons.clock, hue, 46.dp)
            Column(Modifier.weight(1f)) {
                Txt(if (f.hours == 0) tr("Under an hour watched") else tr("{1} hours watched", groupedNumber(f.hours)), type.label.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold), maxLines = 2)
                Txt(tr("Counted as you watch, on all your devices"), settingNote(type), Modifier.padding(top = 3.dp), 2)
            }
        }
        val parts = listOfNotNull(
            if (f.days > 0) tr("On {1} days", groupedNumber(f.days)) else null,
            if (f.finished > 0) tr("{1} finished", counted(f.finished, "title")) else null,
            if (f.sources > 0) counted(f.sources, "source") else null)
        if (parts.isNotEmpty()) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (x in parts) Box(Modifier.weight(1f).background(Ink.base.copy(alpha = .6f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 9.dp)) {
                Txt(x, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold), maxLines = 2)
            }
        }
    }
}

/** Chips in a group's card, as many to a line as fit: a remote goes along them as it reads. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChipCard(modifier: Modifier = Modifier, content: @Composable FlowRowScope.() -> Unit) =
    FlowRow(modifier.settingCard().padding(12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), content = content)

/** A private space while it is open: that only its owner sees it, when it locks, and the lock, at hand. */
@Composable
internal fun SpaceCard(locks: String, how: String, modifier: Modifier = Modifier, lock: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(22.dp); val hue = Hue.violet
    Column(Modifier.fillMaxWidth().background(Ink.raised, shape).background(Brush.radialGradient(listOf(hue.copy(alpha = .3f), Color.Transparent), radius = 800f, center = Offset(1000f, 0f)), shape)
        .border(1.dp, Ink.line, shape).padding(18.dp), Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingIcon(Icons.unlock, hue, 52.dp)
            Column(Modifier.weight(1f)) {
                Row(Modifier.background(Health.Good.color.copy(alpha = .14f), RoundedCornerShape(10.dp)).padding(horizontal = 9.dp, vertical = 3.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).background(Health.Good.color, CircleShape)); Txt(tr("Open now"), type.small.copy(color = Health.Good.color, fontWeight = FontWeight.Bold, fontSize = 11.5.sp))
                }
                Txt(tr("Only you can see it"), type.label.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold), Modifier.padding(top = 6.dp), 2)
                Txt(locks, settingNote(type), Modifier.padding(top = 2.dp), 3)
            }
        }
        Button(tr("Lock it now"), Icons.lock, Look.Primary, modifier.fillMaxWidth()) { lock() }
        Txt(how, settingNote(type).copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth(), 3)
    }
}

/** One step of a few, numbered, that does what it says when chosen; the first, lit, is where to begin. */
@Composable
fun StepLine(n: Int, text: String, icon: ImageVector, modifier: Modifier = Modifier, main: Boolean = false, onClick: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(16.dp)
    Row(modifier.fillMaxWidth().pressable(16.dp, onClick = onClick).background(if (main) Ink.pandan else Color.White.copy(alpha = .06f), shape).padding(horizontal = 14.dp, vertical = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        val ink = if (main) Ink.on else Ink.ivory
        Box(Modifier.size(28.dp).background(ink.copy(alpha = .12f), CircleShape), Alignment.Center) { Txt("$n", type.small.copy(color = ink, fontWeight = FontWeight.Bold)) }
        Txt(text, type.label.copy(color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold), Modifier.weight(1f), 2)
        Icon(icon, 18.dp, ink)
    }
}

/** A colour filter as a picture: a small page through it. */
@Composable
fun FilterPicture(f: PageFilter) {
    val filter = filterOf(f)
    Canvas(Modifier.size(34.dp, 44.dp)) {
        val w = size.width; val h = size.height; val pad = w * .1f
        drawRect(Color(0xFFF2F0EA), colorFilter = filter)
        val inner = w - pad * 2; val third = (h - pad * 4) / 3
        drawRect(Color(0xFF6FA8DC), Offset(pad, pad), Size(inner, third), colorFilter = filter)
        drawRect(Color(0xFF2B2B2B), Offset(pad, pad * 2 + third), Size(inner, third), colorFilter = filter)
        drawRect(Color(0xFFD9774A), Offset(pad, pad * 3 + third * 2), Size(inner, third), colorFilter = filter)
    }
}

/**
 * A video look as a picture: a small scene (sky, sun, hills) as that look shows it, the colours worked out as its shader
 * works them ([EffectShader]); the comic's ink, the sketch's pencil and the tape's lines drawn over.
 */
@Composable
fun LookPicture(look: VideoLook, modifier: Modifier = Modifier.size(40.dp, 30.dp).clip(RoundedCornerShape(8.dp))) {
    fun luma(c: Color) = .2126f * c.red + .7152f * c.green + .0722f * c.blue
    fun rgb(r: Float, g: Float, b: Float) = Color(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
    fun colourful(c: Color, s: Float): Color { val l = luma(c); return rgb(l + (c.red - l) * s, l + (c.green - l) * s, l + (c.blue - l) * s) }
    fun mix(a: Color, b: Color, k: Float) = rgb(a.red + (b.red - a.red) * k, a.green + (b.green - a.green) * k, a.blue + (b.blue - a.blue) * k)
    fun through(c: Color): Color = when (look) {
        VideoLook.None -> c
        VideoLook.Anime -> luma(c).let { l -> val deep = l * 1.2f - .158f; rgb(deep + (c.red - l) * 1.44f, deep + (c.green - l) * 1.44f, deep + (c.blue - l) * 1.44f) }
        VideoLook.DeepBlack -> luma(c).let { l -> val toe = (maxOf(l, c.red * .5f, c.green * .5f, c.blue * .5f) / .24f).coerceIn(0f, 1f); val lit = ((l - .2f) / .3f).coerceIn(0f, 1f)
            val deep = (l * .74f * (1 - lit) + (l * 1.29f - .215f) * lit) * toe * .8f; rgb(deep + (c.red - l) * 1.6f, deep + (c.green - l) * 1.6f, deep + (c.blue - l) * 1.6f) }
        VideoLook.Enhance -> colourful(c, 1.35f)
        VideoLook.Vivid -> colourful(c, 1.65f).let { rgb((it.red - .5f) * 1.1f + .5f, (it.green - .5f) * 1.1f + .5f, (it.blue - .5f) * 1.1f + .5f) }
        VideoLook.Brighter -> colourful(rgb(c.red.raised(.68f), c.green.raised(.68f), c.blue.raised(.68f)), 1.15f)
        VideoLook.Warm -> rgb(c.red * 1.08f + .02f, c.green + .01f, c.blue * .86f)
        VideoLook.Cool -> rgb(c.red * .88f, c.green * .99f, c.blue * 1.1f + .02f)
        VideoLook.Mono -> luma(c).let { rgb(it, it, it) }
        VideoLook.Sepia -> rgb(.393f * c.red + .769f * c.green + .189f * c.blue, .349f * c.red + .686f * c.green + .168f * c.blue, .272f * c.red + .534f * c.green + .131f * c.blue)
        VideoLook.NightVision -> (luma(c).raised(.6f) * 1.35f).let { rgb(.12f * it, it, .22f * it) }
        VideoLook.Thermal -> luma(c).let { l -> listOf(0f to Color(0xFF00001F), .22f to Color(0xFF261AD9), .42f to Color(0xFFB31ABF), .6f to Color(0xFFFF261A), .82f to Color(0xFFFFD90D), 1f to Color.White)
            .zipWithNext().firstOrNull { l <= it.second.first }?.let { (a, b) -> mix(a.second, b.second, ((l - a.first) / (b.first - a.first)).coerceIn(0f, 1f)) } ?: Color.White }
        VideoLook.Comic -> colourful(c, 1.4f).let { rgb(kotlin.math.round(it.red * 4) / 4, kotlin.math.round(it.green * 4) / 4, kotlin.math.round(it.blue * 4) / 4) }
        VideoLook.Sketch -> Color(0xFFFFFAED)
        VideoLook.Painted -> colourful(c, 1.2f).let { rgb(it.red * 1.04f + .04f, it.green * 1.02f + .03f, it.blue + .02f) }
        VideoLook.Vhs -> colourful(c, .8f).let { rgb(it.red * 1.03f + .02f, it.green + .02f, it.blue * .96f + .02f) }
    }
    val sky = through(Color(0xFF6EA8D8)); val sun = through(Color(0xFFFFC94A)); val far = through(Color(0xFF4E8A6A)); val near = through(Color(0xFF2F6B3A))
    Canvas(modifier) {
        val w = size.width; val h = size.height
        drawRect(Brush.verticalGradient(listOf(sky, mix(sky, sun, .35f))))
        val sunAt = Offset(w * .7f, h * .34f); val sunR = h * .17f
        drawCircle(sun, sunR, sunAt)
        val hill = androidx.compose.ui.graphics.Path().apply { moveTo(0f, h * .66f); quadraticTo(w * .3f, h * .38f, w * .62f, h * .7f); lineTo(w, h * .6f); lineTo(w, h); lineTo(0f, h); close() }
        val front = androidx.compose.ui.graphics.Path().apply { moveTo(0f, h * .86f); quadraticTo(w * .55f, h * .66f, w, h * .84f); lineTo(w, h); lineTo(0f, h); close() }
        drawPath(hill, far); drawPath(front, near)
        when (look) {
            VideoLook.Comic -> { val ink = Stroke(1.4.dp.toPx()); drawCircle(Color.Black, sunR, sunAt, style = ink); drawPath(hill, Color.Black, style = ink); drawPath(front, Color.Black, style = ink)
                for (x in 0..6) for (y in 0..1) drawCircle(Color.Black.copy(alpha = .35f), 1.dp.toPx(), Offset(w * (x + .5f) / 7, h * (.9f + y * .07f))) }
            VideoLook.Sketch -> { val pencil = Stroke(1.dp.toPx()); val grey = Color(0xFF55524C); drawCircle(grey, sunR, sunAt, style = pencil); drawPath(hill, grey, style = pencil); drawPath(front, grey, style = pencil)
                for (i in 0..7) { val x = w * i / 7; drawLine(grey.copy(alpha = .45f), Offset(x, h), Offset(x + h * .2f, h * .8f), .7.dp.toPx()) } }
            // The sun's glow, and strokes laid across the sky and the hills.
            VideoLook.Painted -> { for (k in 3 downTo 1) drawCircle(sun.copy(alpha = .16f), sunR * (1 + k * .45f), sunAt)
                for (i in 0..8) { val x = w * (i * .37f % 1f); val y = h * (.08f + i * .1f); drawLine((if (y < h * .5f) Color.White else sun).copy(alpha = .2f), Offset(x, y), Offset(x + w * .22f, y - h * .03f), h * .05f, androidx.compose.ui.graphics.StrokeCap.Round) } }
            VideoLook.NightVision -> for (y in 0 until 10) drawLine(Color.Black.copy(alpha = .22f), Offset(0f, h * y / 10), Offset(w, h * y / 10), .6.dp.toPx())
            VideoLook.Vhs -> { for (y in 0 until 10) drawLine(Color.Black.copy(alpha = .15f), Offset(0f, h * y / 10), Offset(w, h * y / 10), .6.dp.toPx())
                drawCircle(Color(0x66FF2020), sunR, sunAt + Offset(2.dp.toPx(), 0f)); drawCircle(Color(0x662040FF), sunR, sunAt - Offset(2.dp.toPx(), 0f))
                drawRect(Color.White.copy(alpha = .22f), Offset(0f, h * .52f), Size(w, h * .07f)) }
            else -> {}
        }
    }
}
private fun Float.raised(e: Float) = kotlin.math.exp(kotlin.math.ln(kotlin.math.max(this, 1e-6f)) * e)

/** How a page goes over to the next: curled over mid-turn, two side by side, or one alone; [on] for the one set. */
@Composable
internal fun PageTurnPicture(turn: PageTurn, on: Boolean) {
    val mark = if (on) Ink.pandan else Ink.mute
    Canvas(Modifier.size(62.dp, 44.dp)) {
        val h = size.height; val w = 30.dp.toPx(); val r = CornerRadius(3.dp.toPx()); val left = (size.width - w) / 2
        fun shape(vararg p: Pair<Float, Float>) = androidx.compose.ui.graphics.Path().apply { p.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(left + x * w, y * h) else lineTo(left + x * w, y * h) }; close() }
        when (turn) {
            // The page beneath, what is still to turn, and the back of what is folded over.
            PageTurn.Curl -> {
                drawRoundRect(mark.copy(alpha = .25f), Offset(left, 0f), Size(w, h), r)
                drawPath(shape(0f to 0f, .84f to 0f, .52f to 1f, 0f to 1f), mark.copy(alpha = .5f))
                drawPath(shape(.84f to 0f, .52f to 1f, .2f to .82f, .48f to .05f), mark)
            }
            PageTurn.Slide -> { drawRoundRect(mark.copy(alpha = .45f), Offset.Zero, Size(w, h), r); drawRoundRect(mark, Offset(size.width - w, 0f), Size(w, h), r) }
            PageTurn.None -> drawRoundRect(mark, Offset(left, 0f), Size(w, h), r)
        }
    }
}

/** How a page goes over to the next ([PageTurn]), as pictures: in both readers' settings. Where graphics are light nothing curls, so that isn't there, and what is done [instead] is lit. */
internal fun LazyListScope.pageTurn(store: Store, now: PageTurn, instead: PageTurn, set: (PageTurn) -> Unit) = item("page turn", SettingRow) {
    val here = now.here(store.light, instead)
    PictureTiles(tr("Page turn"), if (store.light) PageTurn.entries - PageTurn.Curl else PageTurn.entries, here, { it.label }, note = tr("How a page goes over to the next"),
        lead = { SettingIcon(Icons.paper, Hue.blue) }, height = 56.dp, picture = { x, on -> PageTurnPicture(x, on) }) { x -> if (x != here) set(x) }
}

/**
 * A page with its tap zones ([TapZones]): the third that goes back and the one that goes on shaded, each with its arrow,
 * the middle (the bars) plain; [on] for the one set.
 */
@Composable
internal fun TapZonesPicture(zones: TapZones, on: Boolean) {
    val edge = if (on) Ink.pandan else Ink.line; val lit = Ink.pandan.copy(alpha = if (on) .32f else .18f); val mark = if (on) Ink.pandan else Ink.mute
    Canvas(Modifier.size(34.dp, 50.dp)) {
        val w = size.width; val h = size.height; val r = CornerRadius(5.dp.toPx())
        drawRoundRect(Ink.raised, cornerRadius = r)
        fun arrow(c: Offset, dx: Float, dy: Float) {
            val s = 4.dp.toPx(); val p = androidx.compose.ui.graphics.Path()
            p.moveTo(c.x + dx * s, c.y + dy * s); p.lineTo(c.x - dx * s - dy * s, c.y - dy * s - dx * s); p.lineTo(c.x - dx * s + dy * s, c.y - dy * s + dx * s); p.close()
            drawPath(p, mark)
        }
        clipRect {
            when (zones) {
                TapZones.Sides -> {
                    drawRect(lit, Offset.Zero, Size(w / 3, h)); drawRect(lit, Offset(w * 2 / 3, 0f), Size(w / 3, h))
                    arrow(Offset(w / 6, h / 2), -1f, 0f); arrow(Offset(w * 5 / 6, h / 2), 1f, 0f)
                }
                TapZones.Ends -> {
                    drawRect(lit, Offset.Zero, Size(w, h / 3)); drawRect(lit, Offset(0f, h * 2 / 3), Size(w, h / 3))
                    arrow(Offset(w / 2, h / 6), 0f, -1f); arrow(Offset(w / 2, h * 5 / 6), 0f, 1f)
                }
                TapZones.Off -> Unit
            }
        }
        // The middle, where a tap shows the bars.
        drawCircle(mark.copy(alpha = .8f), 2.5.dp.toPx(), Offset(w / 2, h / 2))
        drawRoundRect(edge, cornerRadius = r, style = Stroke(1.dp.toPx()))
    }
}
