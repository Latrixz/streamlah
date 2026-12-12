package com.streamlah

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
                     height: Dp = 52.dp, /** For the chosen tile: where a remote's focus goes first. */ focus: Modifier = Modifier, picture: @Composable BoxScope.(T, Boolean) -> Unit, set: (T) -> Unit) {
    val type = LocalType.current
    Column(modifier.then(focus).choosing(all, now, set).padding(12.dp)) {
        if (name != null) ChoiceHead(name, note, null, lead)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(8.dp)) {
            for (x in all) {
                val on = x == now; val shape = RoundedCornerShape(14.dp)
                Column(Modifier.weight(1f).fillMaxHeight().pointerInput(x) { detectTapGestures { set(x) } }.background(Ink.base, shape).border(1.5.dp, if (on) Ink.pandan else Ink.line, shape).padding(6.dp),
                    Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(10.dp)), Alignment.Center) { picture(x, on) }
                    Txt(label(x), type.small.copy(fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) Ink.ivory else Ink.mute, textAlign = TextAlign.Center), Modifier.fillMaxWidth(), 2)
                }
            }
        }
    }
}

/** Colours to choose from, as round swatches; a choice without one ([colour] null) is an empty ring. */
@Composable
fun <T> Swatches(name: String, all: List<T>, now: T, label: (T) -> String, colour: (T) -> Color?, modifier: Modifier = Modifier, note: String? = null, lead: (@Composable () -> Unit)? = null, focus: Modifier = Modifier, set: (T) -> Unit) {
    Column(modifier.then(focus).choosing(all, now, set).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 14.dp)) {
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
    Row(modifier.fillMaxWidth().pressable(14.dp, inside = end?.ring, onClick = onClick).background(Ink.raised, end?.shape ?: RoundedCornerShape(14.dp))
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
fun LettersPicture(ground: Color, ink: Color, serif: Boolean) {
    val type = LocalType.current
    Box(Modifier.fillMaxSize().background(ground), Alignment.Center) {
        Txt("Aa", type.label.copy(color = ink, fontSize = 22.sp, fontWeight = FontWeight.Medium, fontFamily = if (serif) FontFamily.Serif else type.label.fontFamily), maxLines = 1)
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
