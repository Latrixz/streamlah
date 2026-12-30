package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * How the app looks with what is set, small: a banner, a row of cards and a tab bar, in the theme and colour chosen, the
 * cards as their size, titles and tags say. Changes as each is chosen.
 */
@Composable
fun LookPreview(p: Prefs, modifier: Modifier = Modifier) {
    val type = LocalType.current
    val shape = RoundedCornerShape(22.dp)
    val low = p.bannerSize == BannerSize.Low
    Column(modifier.fillMaxWidth().clip(shape).ground().border(1.dp, Ink.line, shape)) {
        if (p.banner) Box(Modifier.fillMaxWidth().height(if (low) 70.dp else 112.dp).background(Brush.linearGradient(listOf(Ink.pandan.copy(alpha = .55f), Ink.pandan.copy(alpha = .12f), Ink.raised)))) {
            Column(Modifier.align(Alignment.BottomStart).padding(14.dp), Arrangement.spacedBy(6.dp)) {
                Box(Modifier.width(120.dp).height(12.dp).background(Ink.ivory.copy(alpha = .9f), RoundedCornerShape(4.dp)))
                Box(Modifier.width(64.dp).height(20.dp).background(Ink.pandan, RoundedCornerShape(10.dp)), Alignment.Center) { Txt(tr("Watch"), type.small.copy(color = Ink.on, fontSize = 9.sp, fontWeight = FontWeight.Bold)) }
            }
        }
        Column(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(if (p.compact) 6.dp else 9.dp)) {
            Txt(tr("Keep watching"), type.label.copy(fontSize = 12.sp))
            val w = 46.dp * (p.posterSizeOn(LocalStore.current.platform) / 100f) * (if (p.compact) .9f else 1f)
            Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true), Arrangement.spacedBy(if (p.compact) 6.dp else 9.dp)) {
                val hues = listOf(0xFF7A5CFF, 0xFF2FA3B5, 0xFFE0754A, 0xFF4E9A5A, 0xFFB94A7A, 0xFF4A6FD1, 0xFFC9A23A)
                for ((i, h) in hues.withIndex()) Column(Modifier.width(w), Arrangement.spacedBy(3.dp)) {
                    Box(Modifier.size(w, w * 1.5f).clip(RoundedCornerShape(7.dp)).background(Brush.verticalGradient(listOf(Color(h), Color(h).copy(alpha = .55f))))) {
                        if (p.tags && i % 3 == 0) Txt("4K", type.small.copy(fontSize = 7.sp, color = Color.White, fontWeight = FontWeight.Bold), Modifier.padding(3.dp).background(Color(0x99000000), RoundedCornerShape(3.dp)).padding(horizontal = 3.dp))
                        if (p.names == Names.On) Box(Modifier.align(Alignment.BottomStart).padding(4.dp).width(w * .6f).height(4.dp).background(Color.White.copy(alpha = .85f), RoundedCornerShape(2.dp)))
                    }
                    if (p.names == Names.Below) Box(Modifier.width(w * .75f).height(4.dp).background(Ink.mute.copy(alpha = .6f), RoundedCornerShape(2.dp)))
                }
            }
        }
    }
}

/** The themes as tiles, each in its own colours with a card and the colour chosen on it; the one set ringed. */
@Composable
fun ThemeTiles(now: Room, accent: Accent, /** [Prefs.glassy]: each theme shown as glass. */ glassy: Boolean, first: Modifier, pick: (Room) -> Unit) {
    val store = LocalStore.current
    // Christmas's own tiles come with the season and go on the 26th, unless one is still worn.
    val rooms = readyRooms.filter { !it.seasonal || it == now || snowSeason(store.platform.today()) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = when { maxWidth < 380.dp -> 3; maxWidth < 560.dp -> 4; else -> 5 }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((r, row) in rooms.chunked(cols).withIndex()) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                for ((i, room) in row.withIndex()) ThemeTile(room, accent, room == now, glassy, Modifier.weight(1f).then(if (r == 0 && i == 0) first else Modifier)) { pick(room) }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ThemeTile(room: Room, accent: Accent, on: Boolean, glassy: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    val shape = RoundedCornerShape(16.dp)
    // As this device: half light, half dark.
    val shown = if (room == Room.System) Room.Light else room
    fun tone(r: Room) = Color(if (r.light) accent.deep else accent.argb)
    // The ring round the picture alone; its name, tapped, chooses it too.
    Column(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.25f).pressable(16.dp, inside = shape, onClick = onClick).clip(shape).background(Color(shown.base)).border(if (on) 2.5.dp else 1.dp, if (on) Ink.pandan else Ink.line, shape)) {
            if (room == Room.System) Box(Modifier.fillMaxSize().background(Brush.linearGradient(0f to Color.Transparent, .5f to Color.Transparent, .5001f to Color(Room.Ink.base), 1f to Color(Room.Ink.base))))
            if (room.glass || glassy && room != Room.System) Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(tone(shown).copy(alpha = .35f), Color.Transparent))))
            Column(Modifier.align(Alignment.BottomStart).padding(8.dp), Arrangement.spacedBy(4.dp)) {
                Box(Modifier.width(30.dp).height(6.dp).background(Color(shown.text).copy(alpha = .85f), RoundedCornerShape(3.dp)))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(16.dp, 10.dp).background(Color(shown.raised), RoundedCornerShape(3.dp)).border(1.dp, Color(shown.line), RoundedCornerShape(3.dp)))
                    Box(Modifier.size(10.dp).background(tone(shown), CircleShape))
                }
            }
            if (on) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp).background(Ink.pandan, CircleShape), Alignment.Center) { Icon(Icons.check, 11.dp, Ink.on) }
        }
        Txt(room.label, type.small.copy(color = if (on) Ink.ivory else Ink.mute, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold), Modifier.pointerInput(onClick) { detectTapGestures { onClick() } }, maxLines = 1)
    }
}

/** The colours as dots, the one set ringed with a tick in it. */
@Composable
fun ColourDots(now: Accent, pick: (Accent) -> Unit) {
    val type = LocalType.current
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Arrangement.spacedBy(12.dp)) {
        for (a in Accent.entries) {
            val on = a == now; val c = Color(if (Ink.light) a.deep else a.argb)
            Column(Modifier.width(64.dp).padding(vertical = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                Box(Modifier.size(42.dp).pressable(21.dp) { pick(a) }.border(2.5.dp, if (on) c else Color.Transparent, CircleShape).padding(5.dp).background(c, CircleShape), Alignment.Center) {
                    if (on) Icon(Icons.check, 16.dp, if (Ink.light) Color.White else Color(0xFF0B0C0F))
                }
                Txt(a.label, type.small.copy(color = if (on) Ink.ivory else Ink.mute, fontSize = 11.sp), Modifier.pointerInput(a) { detectTapGestures { pick(a) } }, maxLines = 2)
            }
        }
    }
}

/**
 * The categories as tiles, each in its colour, and under them one palette for the tile chosen ([Prefs.mediaTints]), its colour ringed with a tick.
 * A phone has 4 tiles to a line and the colours in two; a wider screen all on one line each. A remote goes down from the tiles to the colours.
 * (Each category with a dozen dots of its own was a wall of them, two lines each.)
 */
@Composable
fun MediaColours(p: Prefs, pick: (Media, Long) -> Unit) {
    val shown = p.mediaShown()
    var chosen by remember { mutableStateOf(shown.firstOrNull()) }
    val m = chosen?.takeIf { it in shown } ?: shown.firstOrNull() ?: return
    fun shade(h: Long) = Color(h).let { if (Ink.light) deeper(it) else it }
    val mine = p.mediaTints[m.name] ?: m.tint
    // A colour chosen before the palette was trimmed stays, shown last, until another is chosen.
    val hues = if (mine in mediaHues) mediaHues else mediaHues + mine
    BoxWithConstraints(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(top = 6.dp)) {
        val wide = maxWidth >= 560.dp
        val cols = if (wide) shown.size else 4
        val per = if (wide) hues.size else (hues.size + 1) / 2
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in shown.chunked(cols)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    for (c in row) MediaTile(c, shade(p.mediaTints[c.name] ?: c.tint), c == m, Modifier.weight(1f)) { chosen = c }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (row in hues.chunked(per)) Row(Modifier.fillMaxWidth()) {
                    for (h in row) Box(Modifier.weight(1f), Alignment.Center) {
                        val on = h == mine; val c = shade(h)
                        Box(Modifier.size(if (wide) 46.dp else 42.dp).testTag("hue ${h.toString(16)}").pressable(23.dp) { pick(m, h) }.border(2.5.dp, if (on) c else Color.Transparent, CircleShape).padding(5.dp).background(c, CircleShape), Alignment.Center) {
                            if (on) Icon(Icons.check, 15.dp, if (luma(c) > .3f) Color(0xFF0B0C0F) else Color.White)
                        }
                    }
                    repeat(per - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** A category in [MediaColours]: its icon on its colour, its short name under it; the one chosen ringed and lit in its colour. */
@Composable
private fun MediaTile(m: Media, c: Color, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.pressable(14.dp, inside = shape, onClick = onClick).clip(shape).background(if (on) c.copy(alpha = .18f) else Ink.raised, shape)
        .border(1.5.dp, if (on) c else Ink.line, shape).padding(horizontal = 4.dp, vertical = 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Box(Modifier.size(32.dp).background(c, CircleShape), Alignment.Center) { Icon(m.icon, 17.dp, if (luma(c) > .3f) Color(0xFF0B0C0F) else Color.White) }
        Txt(m.shortLabel, type.small.copy(color = if (on) Ink.ivory else Ink.mute, fontSize = 11.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center), maxLines = 2)
    }
}

/**
 * Your look as a code, to copy and give a friend; and a friend's code, typed in, said in words before it is used.
 * [use]: the look to use, after the person has seen what it is.
 */
@Composable
fun ShareLookCard(p: Prefs, /** To a friend in a chat, where there are friends. */ send: (() -> Unit)? = null, use: (Prefs) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val shape = RoundedCornerShape(20.dp)
    val mine = remember(p) { LookCode.write(p.copy(posterSize = p.posterSizeOn(store.platform))) }
    val typed = remember { TextFieldState() }
    val text = typed.text.toString()
    val got = remember(text) { LookCode.read(text) }
    // A short code is 8 letters; a longer one (a theme of their own) is said wrong only once it is longer than any.
    val n = text.count { it.isLetterOrDigit() }
    val wrong = got == null && (n >= 8 && text.firstOrNull { it.isLetterOrDigit() } != '2' || n > 48)
    Column(Modifier.fillMaxWidth().background(Ink.raised, shape).border(1.dp, Ink.line, shape).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        // Copy and Send as round icons beside the code, on a phone too: as words under it they looked heavier than the code.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(42.dp).background(Ink.pandan.copy(alpha = .16f), RoundedCornerShape(12.dp)), Alignment.Center) { Icon(Icons.palette, 20.dp, Ink.pandan) }
            Column(Modifier.weight(1f)) {
                Txt(tr("Your look's code"), settingNote(type))
                Txt(mine, type.title.copy(fontSize = 24.sp, letterSpacing = 2.sp), maxLines = 2)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RoundIcon(Icons.copy, tr("Copy"), send == null) { store.notice = if (store.platform.copy(mine)) tr("Copied") else mine }
                if (send != null) RoundIcon(Icons.chat, tr("Send"), true) { send() }
            }
        }
        Txt(tr("A friend types it in here, in Appearance, and gets your theme, colour, cards and banner. Nothing is sent anywhere: it is all in the code."), settingNote(type), maxLines = 4)
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.line))
        FieldLine {
            Field(typed, tr("A friend's code"), Modifier.weight(1f), ImeAction.Done, ground = Ink.base) { got?.let { use(it); typed.setTextAndPlaceCursorAtEnd("") } }
            Button(tr("Use it"), null, if (got != null) Look.Primary else Look.Plain) { got?.let { use(it); typed.setTextAndPlaceCursorAtEnd("") } }
        }
        if (got != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            got.theme?.let { ThemeSwatch(it, got.glassy, 22.dp) } ?: Box(Modifier.size(14.dp).background(Color(if (got.room.light) got.accent.deep else got.accent.argb), CircleShape))
            Txt(LookCode.said(got), type.small.copy(color = Ink.ivory), Modifier.weight(1f), 2)
        }
        else if (wrong) Txt(tr("That isn't a look's code. Check each letter"), type.small.copy(color = Ink.chili), maxLines = 2)
    }
}

/** A button that is an icon alone, round; [label] is what a screen reader says, and what holding it shows. */
@Composable
private fun RoundIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, primary: Boolean, onClick: () -> Unit) {
    val store = LocalStore.current
    Box(Modifier.size(46.dp).semantics { contentDescription = label }
        .pressable(23.dp, if (primary) Ink.ivory else Ink.pandan, onLong = { store.notice = label }, onClick = onClick)
        .background(if (primary) Ink.pandan else Ink.base, CircleShape), Alignment.Center) { Icon(icon, 20.dp, if (primary) Ink.on else Ink.ivory) }
}

/** A short line of what a choice of [n] minutes is. */
fun minutesWord(n: Int) = if (n == 0) tr("Never") else if (n == 1) tr("1 minute") else tr("{1} minutes", n)

/** Hundredths in from each edge: none, or as much. */
fun edgesWord(n: Int) = if (n == 0) tr("None") else tr("{1}%", n)


/** The kinds as chips in their own colours, those on Home's button filled; pressed, one goes on or off. */
@Composable
fun KindChips(on: Collection<Media>, flip: (Media) -> Unit) {
    val type = LocalType.current
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(10.dp)) {
        for (m in mediaChoices()) {
            val shown = m in on; val hue = Color(m.tint)
            val shape = RoundedCornerShape(50)
            Row(Modifier.pressable(22.dp) { flip(m) }.background(if (shown) hue.copy(alpha = .16f) else Ink.raised, shape).border(1.5.dp, if (shown) hue.copy(alpha = .7f) else Ink.line, shape).padding(start = 10.dp, end = 16.dp, top = 9.dp, bottom = 9.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Box(Modifier.size(20.dp).background(if (shown) hue else Color.Transparent, CircleShape).border(1.5.dp, if (shown) hue else Ink.mute, CircleShape), Alignment.Center) {
                    if (shown) Icon(Icons.check, 12.dp, Color(0xFF0B0C0F))
                }
                Txt(m.label, type.label.copy(color = if (shown) Ink.ivory else Ink.mute), maxLines = 1)
            }
        }
    }
}

/** A novel's page as it will be read: its paper and ink, its letters, their size, the room between lines and between paragraphs, and the tint over it. */
@Composable
fun PaperPreview(p: Prefs, modifier: Modifier = Modifier) {
    val type = LocalType.current
    val shape = RoundedCornerShape(20.dp)
    val ink = Color(p.paper.ink)
    Box(modifier.fillMaxWidth().clip(shape).background(Color(p.paper.ground)).border(1.dp, Ink.line, shape)) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 18.dp), Arrangement.spacedBy(8.dp)) {
            Txt(tr("Chapter 1"), type.label.copy(color = ink.copy(alpha = .6f), fontSize = 12.sp))
            val words = type.body.copy(color = ink, fontSize = p.bookSize.sp, lineHeight = (p.bookSize * p.bookLines).sp, fontFamily = bookFamily(p.bookLetters))
            Column(verticalArrangement = Arrangement.spacedBy(p.bookGapDp.dp)) {
                Txt(tr("This is how your novels will look. The letters, their size, the room between lines and the paper are as you choose them below."), words, maxLines = 6)
                Txt(tr("So is the room between paragraphs."), words, maxLines = 2)
            }
        }
        if (p.bookTint != PageTint.None) Box(Modifier.matchParentSize().background(Color(p.bookTint.colour).copy(alpha = p.bookTintStrength / 100f * .5f)))
    }
}

/**
 * Home below the banner, line by line: its parts (friends here now, Live TV, Keep watching, categories) and the source's own
 * rows, in one list. Dragged by the handle, or held and dragged, to a new place; the pill shows or hides each. A remote's OK
 * on one asks: up, down, hide or show.
 */
@Composable
fun HomeRowsList(nav: Nav, lines: List<HomeLine>, hidden: (HomeLine) -> Boolean, first: Modifier, off: (HomeLine) -> Boolean = { false }, save: (List<HomeLine>) -> Unit, flip: (HomeLine) -> Unit) {
    val type = LocalType.current; val store = LocalStore.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current // A row picked up felt, held or by its handle, as a held poster is.
    var order by remember(lines) { mutableStateOf(lines) }
    var dragging by remember { mutableStateOf<HomeLine?>(null) }
    var dy by remember { mutableFloatStateOf(0f) }
    var step by remember { mutableFloatStateOf(0f) }
    // A remote: OK picks one up, up and down carry it, OK or Back puts it down.
    var carrying by remember { mutableStateOf<HomeLine?>(null) }
    // A remote reaches a row's Shown or Hidden with Right, and comes back with Left: inside the row, the arrows' own search never finds it.
    var onPill by remember { mutableStateOf<HomeLine?>(null) }
    val gap = 8.dp
    fun move(x: HomeLine, by: Int): Boolean { val i = order.indexOf(x); val j = i + by; if (j !in order.indices) return false; order = order.toMutableList().also { it[i] = it[j]; it[j] = x }; return true }
    // Past half of the next one, it takes that one's place, and the finger's distance is counted from there.
    // Each place passed is felt, a light tick, as an iPhone's lists do.
    fun drag(x: HomeLine, by: Float) { dy += by; if (step > 0f) { if (dy > step / 2 && move(x, 1)) { dy -= step; haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick) } else if (dy < -step / 2 && move(x, -1)) { dy += step; haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick) } } }
    fun done() { if (dragging != null) { dragging = null; dy = 0f; save(order) } }
    @Composable fun label(l: HomeLine) = when (l) { is HomeLine.Part -> l.part.label; is HomeLine.Friend -> l.row.label; is HomeLine.Mine -> tr("My list"); is HomeLine.Of -> said(l.name) }
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        for ((i, x) in order.withIndex()) key(x.key) {
            // Off with what it belongs to (For you): greyed, saying so; its own Shown or Hidden kept for when that is on again.
            val gone = off(x); val shown = !hidden(x) && !gone; val carried = carrying == x; val held = dragging == x || carried; val name = label(x)
            val shape = RoundedCornerShape(18.dp)
            val density = androidx.compose.ui.platform.LocalDensity.current
            val rowFocus = remember { androidx.compose.ui.focus.FocusRequester() }; val pillFocus = remember { androidx.compose.ui.focus.FocusRequester() }
            Row(Modifier.fillMaxWidth().zIndex(if (held) 1f else 0f).onSizeChanged { step = it.height + with(density) { gap.toPx() } }
                .graphicsLayer { translationY = if (held) dy else 0f; val k = if (held) 1.02f else 1f; scaleX = k; scaleY = k; shadowElevation = if (held) 18f else 0f; this.shape = shape; clip = false }
                .then(if (i == 0) first else Modifier).then(if (x is HomeLine.Mine) Modifier.foundHere(name, shape) else Modifier).focusRequester(rowFocus)
                .pointerInput(x) { detectDragGesturesAfterLongPress({ haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); dragging = x; dy = 0f }, { done() }, { done() }) { c, o -> c.consume(); drag(x, o.y) } }
                .onPreviewKeyEvent { k ->
                    if (k.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) false
                    else if (!carried) when (k.key) {
                        androidx.compose.ui.input.key.Key.DirectionRight -> if (onPill != x) { pillFocus.requestFocus(); true } else false
                        androidx.compose.ui.input.key.Key.DirectionLeft -> if (onPill == x) { rowFocus.requestFocus(); true } else false
                        else -> false
                    }
                    else when (k.key) {
                        androidx.compose.ui.input.key.Key.DirectionUp -> { move(x, -1); true }
                        androidx.compose.ui.input.key.Key.DirectionDown -> { move(x, 1); true }
                        androidx.compose.ui.input.key.Key.DirectionLeft, androidx.compose.ui.input.key.Key.DirectionRight -> true
                        androidx.compose.ui.input.key.Key.Back, androidx.compose.ui.input.key.Key.Escape -> { carrying = null; save(order); true }
                        else -> false
                    }
                }
                .pressable(18.dp, inside = shape) {
                    if (store.platform.keyed) { if (carried) { carrying = null; save(order) } else carrying = x; return@pressable }
                    nav.sheet = menuOf(name, null, listOf(if (i > 0) Doing(tr("Move up"), Icons.up) { if (move(x, -1)) save(order) } else null, if (i < order.lastIndex) Doing(tr("Move down"), Icons.down) { if (move(x, 1)) save(order) } else null,
                        if (shown) Doing(tr("Hide it"), Icons.viewOff, 2) { flip(x) } else Doing(tr("Show it"), Icons.view, 2) { flip(x) }), art = null)
                }.background(if (held) Ink.panel else Ink.raised, shape).border(1.dp, if (held) Ink.pandan else if (shown) Ink.line else Color.Transparent, shape).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                // Home's own parts with their picture; the source's rows plain.
                val icon = if (x is HomeLine.Friend) Icons.heart else if (x is HomeLine.Mine) Icons.bookmark else when ((x as? HomeLine.Part)?.part) { HomePart.Friends -> Icons.people; HomePart.Live -> Icons.tv; HomePart.Watching -> Icons.clock; HomePart.Categories -> Icons.compass; HomePart.JustOut -> Icons.play; HomePart.Coming -> Icons.clock; else -> null }
                Box(Modifier.size(30.dp).background(if (icon != null) Ink.pandan.copy(alpha = if (shown) .16f else .06f) else Ink.lineAt(.5f), RoundedCornerShape(9.dp)), Alignment.Center) {
                    if (icon != null) Icon(icon, 16.dp, if (shown) Ink.pandan else Ink.mute) else Txt("${i + 1}", type.small.copy(color = if (shown) Ink.ivory else Ink.mute))
                }
                Column(Modifier.weight(1f)) {
                    Txt(name, type.label.copy(color = if (shown) Ink.ivory else Ink.mute), maxLines = 2)
                    if (carried) Txt(tr("Up and down to move it, OK to put it down"), type.small.copy(color = Ink.pandan), maxLines = 2)
                    else if (gone) Txt(tr("For you is off"), type.small.copy(color = Ink.mute), maxLines = 2)
                }
                ValuePill(if (gone) tr("Off") else if (shown) tr("Shown") else tr("Hidden"), shown, Modifier.focusRequester(pillFocus).onFocusChanged { if (it.isFocused) onPill = x else if (onPill == x) onPill = null }.pressable(14.dp) { if (!gone) flip(x) })
                // Pointers and fingers drag by the handle at once; a remote moves them with OK.
                if (!store.platform.keyed) Box(Modifier.size(44.dp).pointerInput(x) { detectDragGestures({ haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); dragging = x; dy = 0f }, { done() }, { done() }) { c, o -> c.consume(); drag(x, o.y) } }, Alignment.Center) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { repeat(3) { Box(Modifier.size(16.dp, 2.dp).background(Ink.mute, RoundedCornerShape(1.dp))) } }
                }
            }
        }
    }
}
