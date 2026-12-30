package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * What the menus of a held episode, poster or website and the download panel are drawn with (boards download-panel, download-subtitles-tidy,
 * episode-menu, poster-held and website-held): a picture with its name, one big button, and lines with a sign each, a few to a card.
 * Any other menu of what can be done with something (a download, a collection, a song, a channel, an extension) is made with [menuOf].
 */

/** A line of a [MenuCard]: its sign, its words, and at its end what is set, a switch, a tick or an arrow. */
class MenuRow(
    val text: String, val icon: ImageVector? = null, /** Said small under its words. */ val note: String? = null, /** What is set, at its end. */ val value: String? = null, val valueHue: Color? = null,
    /** On already (in My list): in the accent, with a tick. */ val lit: Boolean = false, /** It takes something away: in red. */ val danger: Boolean = false,
    /** A switch at its end. */ val toggle: Boolean? = null, /** One of several to tick: a box before its words. */ val tick: Boolean? = null, /** One of several of which one is set: a ring before its words, filled where it is that one. */ val one: Boolean? = null,
    /** It opens something: an arrow at its end. */ val opens: Boolean = false, /** What is set isn't known yet: a grey bar where it will be. */ val waiting: Boolean = false,
    /** For the focus to come to it. */ val focus: FocusRequester? = null, /** Its picture, larger than a sign, in its place. */ val art: (@Composable () -> Unit)? = null, val run: () -> Unit)

/** Lines that belong together, on one card, a thin line between them. */
@Composable
fun MenuCard(rows: List<MenuRow>, modifier: Modifier = Modifier, ground: Color = Ink.lineAt(.45f)) {
    val type = LocalType.current
    Column(modifier.fillMaxWidth()) {
        rows.forEachIndexed { i, r ->
            val end = if (rows.size == 1) End.Only else when (i) { 0 -> End.First; rows.lastIndex -> End.Last; else -> End.Middle }
            val ink = if (r.danger) Ink.chili else if (r.lit) Ink.pandan else Ink.ivory
            Row(
                (r.focus?.let { Modifier.focusRequester(it) } ?: Modifier).fillMaxWidth().overNeighboursWhenLit().parted(i > 0, 49.dp).pressable(18.dp, inside = end.ring, onClick = r.run)
                    .background(ground, end.shape).then(if (r.tick == true || r.one == true) Modifier.background(Ink.pandan.copy(alpha = if (Ink.light) .12f else .1f), end.shape) else Modifier)
                    .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 9.dp),
                Arrangement.spacedBy(13.dp), Alignment.CenterVertically,
            ) {
                r.tick?.let { on -> TickBox(on) }; r.one?.let { on -> OneRing(on) }
                if (r.art != null) Box(Modifier.size(42.dp), Alignment.Center) { r.art() }
                else if (r.icon != null) Box(Modifier.size(22.dp), Alignment.Center) { Icon(r.icon, 20.dp, if (r.danger || r.lit) ink else Ink.mute) }
                else if (r.tick == null && r.one == null) Spacer(Modifier.width(22.dp))
                Column(Modifier.weight(1f)) {
                    Txt(r.text, type.label.copy(color = ink, fontWeight = FontWeight.SemiBold), maxLines = 2)
                    r.note?.let { Txt(it, type.small, Modifier.padding(top = 1.dp), 3) }
                }
                // Never more than its share of the line, so the words before it are read.
                val share = Modifier.layout { m, c -> val p = m.measure(c.copy(minWidth = 0, maxWidth = (c.maxWidth * .6f).toInt())); layout(p.width, p.height) { p.place(0, 0) } }
                if (r.waiting) Ghost(Modifier.size(54.dp, 10.dp), on = Ink.mute.copy(alpha = .4f))
                else r.value?.let { Txt(it, type.small.copy(color = r.valueHue ?: Ink.mute, textAlign = TextAlign.End), share, 2) }
                r.toggle?.let { Toggle(it) }
                if (r.lit) Icon(Icons.check, 16.dp, Ink.pandan)
                if (r.opens) Icon(Icons.forward, 16.dp, Ink.mute)
            }
        }
    }
}

/** Ticked or not, one of several. */
@Composable
internal fun TickBox(on: Boolean) {
    val shape = RoundedCornerShape(7.dp)
    Box(Modifier.size(22.dp).then(if (on) Modifier.background(Ink.pandan, shape) else Modifier.border(2.dp, Ink.mute.copy(alpha = .7f), shape)), Alignment.Center) { if (on) Icon(Icons.check, 14.dp, Ink.on) }
}

/** The one that is set of several, filled with its tick; else an empty ring. */
@Composable
fun OneRing(on: Boolean) = Box(Modifier.size(20.dp).then(if (on) Modifier.background(Ink.pandan, CircleShape) else Modifier.border(2.dp, Ink.mute.copy(alpha = .6f), CircleShape)), Alignment.Center) { if (on) Icon(Icons.check, 12.dp, Ink.on) }

/** Drawn on a panel, whose own colour [Ink.raised] nearly is: what stands for a missing picture (a cover, a logo) is on a lighter ground there. */
val LocalOnPanel = staticCompositionLocalOf { false }
/** The ground of what stands for a missing picture. */
val blankGround: Color @Composable get() = if (Ink.light || LocalOnPanel.current) Ink.line else Ink.raised

/** What a menu is of: its picture, and beside it its name, with what it is over it and more under it. */
@Composable
fun MenuHead(over: String?, title: String, under: String?, modifier: Modifier = Modifier, art: (@Composable () -> Unit)?) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        art?.let { CompositionLocalProvider(LocalOnPanel provides true, content = it) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            over?.let { Txt(it, type.small, maxLines = 2) }
            // Without a picture beside it, as large as any panel's name.
            Txt(title, if (art == null) type.title else type.title.copy(fontSize = 19.sp, lineHeight = 24.sp), maxLines = 3)
            under?.let { Txt(it, type.small, maxLines = 2) }
        }
    }
}

/** How wide and tall the picture on top of a menu is; upright for what is read. */
val MENU_WIDE = 112.dp to 64.dp
val MENU_TALL = 46.dp to 68.dp

/** How far one is in it, along the foot of its picture. */
fun Modifier.farLine(part: Float) = drawBehind {
    val r = CornerRadius(size.height / 2)
    drawRoundRect(Color(0xB3000000), cornerRadius = r); drawRoundRect(Ink.pandan, size = Size(size.width * part.coerceIn(0f, 1f), size.height), cornerRadius = r)
}

/**
 * A [Sheet] drawn as such a menu: its picture and name on top, its first action the big button where [main] gives it a sign, and
 * the rest lines in cards, as its marks group them.
 */
@Immutable class SheetHead(val over: String?, val title: String, val under: String? = null, val main: ImageVector? = null, /** What an action does, said small under it, by its place. */ val notes: Map<Int, String> = emptyMap(),
    /** What is set, at an action's end, by its place. */ val values: Map<Int, String> = emptyMap(), /** The first so many actions are a word or an emoji each, round and side by side (reactions). */ val across: Int = 0, /** Of those, the one that is on. */ val on: Int = -1,
    /** Null: its name alone. */ val art: (@Composable () -> Unit)?)

/** One thing that can be done, for [menuOf]: its words and sign, the card it is on ([group]; what takes something away is by itself, last, in red). */
class Doing(val text: String, val icon: ImageVector, val group: Int = 1, val note: String? = null, val value: String? = null, val danger: Boolean = false, val run: () -> Unit)

/** The menu of something: its picture ([art]) and [title], [under] it what it is, then [all] that can be done with it, the first the big button where [main]. */
fun menuOf(title: String, under: String?, all: List<Doing?>, main: Boolean = false, over: String? = null, note: String? = null, art: (@Composable () -> Unit)?): Sheet {
    // Each card's lines together, the first group first and what takes away last, however they were given; the big button stays the first.
    val given = all.filterNotNull(); val big = if (main) given.take(1) else emptyList()
    val rows = big + given.drop(big.size).sortedBy { if (it.danger) 99 else it.group }
    return Sheet(title, note, rows.map { it.text to it.run }, marks = { i -> rows.getOrNull(i)?.let { SheetMark(it.icon, Hue.slate, if (it.danger) 99 else it.group, it.danger) } },
        head = SheetHead(over, title, under, if (main) rows.firstOrNull()?.icon else null, rows.withIndex().mapNotNull { (i, r) -> r.note?.let { i to it } }.toMap(), rows.withIndex().mapNotNull { (i, r) -> r.value?.let { i to it } }.toMap(), art = art))
}

/** The sign of what has no picture of its own, as large as a picture on top of a menu. */
fun signArt(icon: ImageVector, hue: Color? = null): @Composable () -> Unit = { HueTile(icon, hue ?: Ink.pandan, 56.dp) }

/** A title's upright poster on top of its menu. */
fun posterArt(t: Title): @Composable () -> Unit = { Poster(t, MENU_TALL.first, MENU_TALL.second, radius = 8.dp) }

/** What holds titles (a collection, My list): the posters of its first three, one behind another; [or] its sign while it is empty. */
fun titlesArt(titles: List<Title>, or: ImageVector = Icons.library): @Composable () -> Unit {
    val few = titles.sortedBy { it.poster == null }.take(3)
    return if (few.isEmpty()) signArt(or) else ({
        val (w, h) = MENU_TALL; val step = 13.dp
        Box(Modifier.size(w + step * (few.size - 1), h)) {
            for (i in few.indices.reversed()) {
                val k = 1f - .12f * i; val pw = w * k; val ph = h * k
                Box(Modifier.align(Alignment.CenterStart).offset(x = step * i + (w - pw)).background(Ink.panel, RoundedCornerShape(9.dp)).padding(end = if (i > 0) 0.dp else 2.dp)) {
                    Poster(few[i], pw, ph, radius = 8.dp)
                    if (i > 0) Box(Modifier.size(pw, ph).background(Ink.panel.copy(alpha = .22f * i), RoundedCornerShape(8.dp)))
                }
            }
        }
    })
}
