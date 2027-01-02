package com.streamlah

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.border
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

/** Where a line of settings lies among those beside it: a group is one card, round at its ends, a thin line between its lines. */
internal enum class End { Only, First, Middle, Last;
    val shape get() = when (this) { Only -> RoundedCornerShape(18.dp); First -> RoundedCornerShape(18.dp, 18.dp, 0.dp, 0.dp); Middle -> RoundedCornerShape(0.dp); Last -> RoundedCornerShape(0.dp, 0.dp, 18.dp, 18.dp) }
    /** The ring round it in focus or under the mouse: the card's own corners at its ends, softly round between them, where its own are square. */
    val ring get() = when (this) { Only -> RoundedCornerShape(18.dp); First -> RoundedCornerShape(18.dp, 18.dp, 10.dp, 10.dp); Middle -> RoundedCornerShape(10.dp); Last -> RoundedCornerShape(10.dp, 10.dp, 18.dp, 18.dp) }
    /** A line above it, where it follows another line of its group. */
    val after get() = this == Middle || this == Last }

/** The thin line between two lines of a group, drawn over the top of the lower one, from where its words begin. */
fun Modifier.parted(on: Boolean, start: Dp = 16.dp): Modifier = if (!on) this else drawWithContent {
    drawContent()
    val inset = start.toPx(); val w = size.width
    val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
    drawLine(Ink.line, androidx.compose.ui.geometry.Offset(if (rtl) 0f else inset, 0f), androidx.compose.ui.geometry.Offset(if (rtl) w - inset else w, 0f), 1.dp.toPx())
}

/** Where the [Pick] or [Dial] being drawn lies in its group; none outside a [grouped] list. */
internal val LocalEnd = staticCompositionLocalOf<End?> { null }

/** The kind of an item that is a line of settings: lines one after another make a group. */
object SettingRow

/** A heading over a group: small, quiet, as on the first page of Settings. */
fun LazyListScope.heading(name: String) = item { GroupName(name, Modifier.padding(top = 16.dp).foundHere(name, RoundedCornerShape(8.dp))) }

/** A group's name: small and quiet, in its own words (not in capitals, which some languages lack and which change what is said). */
@Composable
fun GroupName(name: String, modifier: Modifier = Modifier) =
    Txt(name, LocalType.current.small.copy(fontSize = 12.5.sp, letterSpacing = .4.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), modifier.padding(start = 16.dp, end = 16.dp, bottom = 2.dp), 2)

/** A word about the lines above it: grey, under the card, lined up with the words in its lines. */
fun LazyListScope.aside(text: String, top: Dp = 2.dp, bottom: Dp = 2.dp) = item {
    Txt(text, LocalType.current.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal, lineHeight = 17.sp), Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = top, bottom = bottom), 6)
}

/**
 * A list of settings whose items of the kind [SettingRow], one after another, are drawn as one group.
 * Its items are known before any is drawn, so each line knows its neighbours from the start. The list's own spacing should be none.
 */
fun LazyListScope.grouped(gap: Dp = 8.dp, build: LazyListScope.() -> Unit) {
    val all = Recorder().apply(build).all
    for ((i, e) in all.withIndex()) {
        val line = e.type == SettingRow
        val up = line && all.getOrNull(i - 1)?.type == SettingRow; val down = line && all.getOrNull(i + 1)?.type == SettingRow
        val end = if (!line) null else when { up && down -> End.Middle; up -> End.Last; down -> End.First; else -> End.Only }
        // The list isn't told the kind: it is for the groups alone.
        item(e.key) {
            Box(Modifier.padding(top = if (i == 0) 0.dp else if (up) 0.dp else gap).overNeighboursWhenLit().parted(up)) {
                CompositionLocalProvider(LocalEnd provides end) { e.content(this@item) }
            }
        }
    }
}

/** Over its neighbours while in focus or under the mouse, so the ring around it shows whole: put on what the list itself places (an item's outermost box). */
@Composable
fun Modifier.overNeighboursWhenLit(): Modifier {
    var focused by remember { mutableStateOf(false) }; var hovered by remember { mutableStateOf(false) }
    return zIndex(if (focused || hovered) 1f else 0f).onFocusChanged { focused = it.hasFocus }
        .pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Enter) hovered = true else if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Exit) hovered = false } } }
}

private class Entry(val key: Any?, val type: Any?, val content: @Composable LazyItemScope.() -> Unit)

private class Recorder : LazyListScope {
    val all = mutableListOf<Entry>()
    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) { all += Entry(key, contentType, content) }
    override fun items(count: Int, key: ((index: Int) -> Any)?, contentType: (index: Int) -> Any?, itemContent: @Composable LazyItemScope.(index: Int) -> Unit) {
        for (j in 0 until count) all += Entry(key?.invoke(j), contentType(j)) { itemContent(j) }
    }
}

/**
 * A choice of a setting: a few short ones picked where they are ([Segments]), more of them, or long ones, in a sheet ([sheet]).
 * What the sheet would say of them ([about]) goes under its name when they are picked in place.
 */
@Composable
fun <T> ChoiceLine(name: String, all: List<T>, now: T, label: (T) -> String, note: String? = null, about: String? = null, modifier: Modifier = Modifier, sheet: () -> Unit, set: (T) -> Unit, /** A picture before its name ([HueTile]). */ lead: (@Composable () -> Unit)? = null) {
    val labels = all.map(label)
    if (all.size in 2..4 && labels.all { it.length <= 16 }) Segments(name, note ?: about, all, now, labels, modifier, set, lead)
    else androidx.compose.runtime.key(name) { Pick(name, false, value = label(now), note = note, modifier = modifier, lead = lead, turns = false, onClick = sheet) }
}

/**
 * A line with a few choices side by side, the one set lit. A touch picks one; a remote's or keyboard's left and right go to the one
 * beside it (never out of the line), OK to the next. Beside its name where they fit, under it where they don't (a long language).
 */
@Composable
fun <T> Segments(name: String, note: String?, all: List<T>, now: T, labels: List<String>, modifier: Modifier = Modifier, set: (T) -> Unit, lead: (@Composable () -> Unit)? = null) {
    val type = LocalType.current
    val end = LocalEnd.current; val shape = end?.shape ?: RoundedCornerShape(14.dp)
    val at = all.indexOf(now).coerceAtLeast(0)
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val pick by rememberUpdatedState(set); val here by rememberUpdatedState(at)
    val gap = 14.dp; val measurer = androidx.compose.ui.text.rememberTextMeasurer(); val called = settingName(type)
    androidx.compose.ui.layout.Layout(
        content = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                lead?.invoke()
                androidx.compose.foundation.layout.Column { Txt(name, settingName(type), maxLines = 2); if (note != null) Txt(note, settingNote(type), Modifier.padding(top = 3.dp), 3) }
            }
            // One lit pill behind them, sliding to the one chosen (at once with light graphics).
            val still = LocalStore.current.light
            val slid by androidx.compose.animation.core.animateFloatAsState(at.toFloat(), if (still) androidx.compose.animation.core.snap() else spring(dampingRatio = .78f, stiffness = 520f))
            val pill = Ink.ivory.copy(alpha = if (Ink.light) .1f else .14f)
            Row(Modifier.background(Ink.well, RoundedCornerShape(10.dp)).border(1.dp, Ink.line, RoundedCornerShape(10.dp)).padding(3.dp).drawBehind {
                val step = 2.dp.toPx(); val w = (size.width - step * (labels.size - 1)) / labels.size
                val x = slid * (w + step); val left = if (rtl) size.width - x - w else x
                drawRoundRect(pill, androidx.compose.ui.geometry.Offset(left, 0f), androidx.compose.ui.geometry.Size(w, size.height), androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()))
            }, Arrangement.spacedBy(2.dp)) {
                labels.forEachIndexed { i, l ->
                    val lit = i == at
                    val ink by animateColorAsState(if (lit) Ink.ivory else Ink.mute)
                    Box(Modifier.weight(1f).pointerInput(i) { detectTapGestures { pick(all[i]) } }.padding(horizontal = 10.dp, vertical = 6.dp), Alignment.Center) {
                        // Two lines where a phone's width is shared by four ("Hides, then back"), not cut.
                        Txt(l, type.small.copy(fontSize = 12.5.sp, color = ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontWeight = if (lit) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Medium), maxLines = 2)
                    }
                }
            }
        },
        modifier = (if (end != null) modifier.foundHere(name, shape) else modifier).fillMaxWidth().onPreviewKeyEvent { e ->
            val left = e.key == Key.DirectionLeft; val right = e.key == Key.DirectionRight
            if (!left && !right) false
            else { if (e.type == KeyEventType.KeyDown) { val by = if (left != rtl) -1 else 1; val to = (here + by).coerceIn(0, all.lastIndex); if (to != here) pick(all[to]) }; true }
        }.pressable(14.dp, inside = end?.ring ?: shape) { pick(all[(here + 1) % all.size]) }.background(Ink.raised, shape).padding(start = 16.dp, end = 12.dp, top = 11.dp, bottom = 11.dp),
    ) { m, c ->
        val g = gap.roundToPx(); val least = 120.dp.roundToPx()
        val want = m[1].maxIntrinsicWidth(c.maxHeight.takeIf { it != androidx.compose.ui.unit.Constraints.Infinity } ?: 200)
        // Beside its name only where the name is whole there, in two lines at most.
        val room = c.maxWidth - want - g
        if (room >= least && measurer.measure(name, called, constraints = androidx.compose.ui.unit.Constraints(maxWidth = (room - if (lead != null) 46.dp.roundToPx() else 0).coerceAtLeast(1)), density = this, layoutDirection = layoutDirection).lineCount <= 2) {
            val seg = m[1].measure(androidx.compose.ui.unit.Constraints(maxWidth = want))
            val text = m[0].measure(androidx.compose.ui.unit.Constraints(maxWidth = c.maxWidth - want - g))
            val h = maxOf(text.height, seg.height)
            layout(c.maxWidth, h) { text.placeRelative(0, (h - text.height) / 2); seg.placeRelative(c.maxWidth - seg.width, (h - seg.height) / 2) }
        } else {
            val text = m[0].measure(androidx.compose.ui.unit.Constraints(maxWidth = c.maxWidth))
            val seg = m[1].measure(androidx.compose.ui.unit.Constraints.fixedWidth(c.maxWidth))
            val between = 10.dp.roundToPx()
            layout(c.maxWidth, text.height + between + seg.height) { text.placeRelative(0, 0); seg.placeRelative(0, text.height + between) }
        }
    }
}

/** On or off, as a switch: the knob slides to the side that is on. */
@Composable
fun Toggle(on: Boolean, modifier: Modifier = Modifier) {
    val still = LocalStore.current.light
    val x by animateDpAsState(if (on) 18.dp else 0.dp, if (still) spring(stiffness = Spring.StiffnessHigh) else spring(dampingRatio = .7f, stiffness = 600f))
    val track by animateColorAsState(if (on) Ink.pandan else Ink.mute.copy(alpha = .35f))
    Box(modifier.size(44.dp, 26.dp).background(track, CircleShape).padding(3.dp)) {
        Box(Modifier.offset(x = x).size(20.dp).background(Color.White, CircleShape), Alignment.Center) {}
    }
}

private typealias Spring = androidx.compose.animation.core.Spring

/** The colours of the settings' pictures: the same in every room, as an app's icons are. */
internal object Hue {
    val blue = Color(0xFF4C8DFF); val violet = Color(0xFF8E6CFF); val pink = Color(0xFFFF5C93); val red = Color(0xFFFF5A4F)
    val orange = Color(0xFFFF8A3D); val amber = Color(0xFFE9A93A); val green = Color(0xFF2FBF71); val teal = Color(0xFF1DB3AC)
    val slate = Color(0xFF8A94A6); val telegram = Color(0xFF2AABEE); val discord = Color(0xFF5865F2)
}

/** A page's picture and its colour, as its line on the first page of Settings has them. */
internal val Part.icon get() = when (this) {
    Part.Player -> Icons.play; Part.Sync -> Icons.cloud; Part.Remote -> Icons.phone; Part.Trackers -> Icons.pulse; Part.Watching -> Icons.clock; Part.Music -> MusicIcons.note; Part.Downloads -> Icons.download
    Part.Services -> Icons.key; Part.Appearance -> Icons.palette; Part.Network -> Icons.globe; Part.Advanced -> Icons.options; Part.Logs, Part.Licences -> Icons.paper
    Part.Servers -> Icons.server; Part.Share -> Icons.link; Part.Backup -> Icons.box; Part.Live -> Icons.tv; Part.Novels -> Icons.book; Part.Manga -> Icons.picture; Part.Tabs, Part.HomeRows -> Icons.home; Part.TitlePage -> Icons.film; Part.Space -> Icons.lock; Part.Browser -> Icons.globe; Part.Models -> Icons.sparkle; Part.Ambient -> Icons.rainbow; Part.Glass -> Icons.sparkle; Part.MpvFiles -> Icons.paper; Part.Features -> Icons.grid
}
internal val Part.hue get() = when (this) {
    Part.Player, Part.Live -> Hue.red; Part.Sync, Part.Watching, Part.Network -> Hue.blue; Part.Trackers, Part.Music -> Hue.pink; Part.Downloads, Part.Backup, Part.Features -> Hue.green
    Part.Services, Part.Novels -> Hue.amber; Part.Share, Part.Remote -> Hue.teal; Part.Appearance, Part.Tabs, Part.TitlePage, Part.HomeRows, Part.Space, Part.Ambient -> Hue.violet; Part.Glass -> Hue.blue; Part.Manga, Part.Browser, Part.Models -> Hue.teal
    Part.Advanced, Part.Logs, Part.Licences, Part.Servers, Part.MpvFiles -> Hue.slate
}
/** What a page is for: the words under its line on the first page. */
internal val Part.about: String? get() = when (this) {
    Part.Player -> tr("Playing, streams, sound, subtitles and skipping"); Part.Remote -> tr("Your phone controls Streamlah on a TV or computer, at home or away"); Part.Sync -> tr("Keep watching, lists, profiles and extensions on all your devices")
    Part.Trackers -> tr("Trakt, Simkl, AniList and MyAnimeList"); Part.Watching -> tr("What is kept, and the look for new episodes"); Part.Music -> tr("Its player's look, its sound and how songs play")
    Part.Downloads -> tr("Where they are kept, how large, and over what"); Part.Services -> tr("Subtitles, TMDB for Explore, and torrents")
    Part.Appearance -> tr("Colours, the home screen, and how much moves"); Part.Network -> tr("Secure DNS, a proxy and the GitHub mirror"); Part.Advanced -> tr("Logs, kept pictures and reset")
    Part.Logs -> tr("What the app has said lately, for finding faults"); Part.Licences -> tr("Free software under the GPL-3.0. It comes without any sources of its own")
    Part.Servers -> tr("Your own collection: Jellyfin, Emby, Plex, or folders on your NAS"); Part.Backup -> tr("Your lists, profiles and settings in a file, for another device or after installing again")
    Part.Live -> tr("Playlists (.m3u), the live channels of add-ons, and the row on Home"); Part.Novels -> tr("Text, paper, and the voice that reads aloud")
    Part.Manga -> tr("How pages fit and look, and how they turn"); Part.Share -> tr("One link with your extensions and settings, for a friend or another device"); Part.Space -> tr("A hidden place for NSFW, with a password"); Part.Browser -> tr("Its search engine, suggestions and tab"); Part.Models -> tr("A model translates here without a connection. Bigger ones translate better and slower"); Part.MpvFiles -> tr("Your own mpv.conf, input.conf, Lua scripts and shaders"); Part.Features -> tr("Turn off the parts you don't use"); Part.Ambient, Part.Glass, Part.Tabs, Part.TitlePage, Part.HomeRows -> null
}

/** A picture in its colour on a tile of it, as on the first page of Settings. */
@Composable
internal fun HueTile(icon: androidx.compose.ui.graphics.vector.ImageVector, hue: Color, size: Dp = 38.dp) =
    Box(Modifier.size(size).background(hue.copy(alpha = if (Ink.light) .14f else .2f), RoundedCornerShape(size * .32f)), Alignment.Center) { Icon(icon, size * .53f, hue) }

/** The top of a page of Settings: the way back, its name, and what it is for under it. Beside the list of pages ([LocalPaned]), no way back, the list being there; but for a page opened from a page there, whose way back is to that page. */
@Composable
fun SettingHead(part: Part, nav: Nav, about: String? = part.about, modifier: Modifier = Modifier) = PageHead(part.label, nav, about, modifier)

@Composable
fun PageHead(name: String, nav: Nav, about: String? = null, modifier: Modifier = Modifier, /** A way back; not for a tab's own page (Settings' list). */ back: Boolean = true) {
    val type = LocalType.current; val paned = LocalPaned.current
    val big = type.hero.copy(fontSize = (type.hero.fontSize.value * .8f).sp, lineHeight = (type.hero.lineHeight.value * .82f).sp)
    val line = with(androidx.compose.ui.platform.LocalDensity.current) { big.lineHeight.toDp() }.coerceAtLeast(44.dp)
    Row(modifier.padding(start = 4.dp, bottom = 18.dp), Arrangement.spacedBy(12.dp), Alignment.Top) {
        val inner = paned && nav.inner.isNotEmpty()
        if (!paned && back || inner) Box(Modifier.height(line), contentAlignment = Alignment.Center) { BackKey(nav, onBack = if (inner) ({ nav.inner.removeAt(nav.inner.lastIndex) }) else null) }
        androidx.compose.foundation.layout.Column(Modifier.weight(1f, fill = false)) {
            Box(Modifier.heightIn(min = line), contentAlignment = Alignment.CenterStart) { Txt(name, big, maxLines = 2) }
            if (about != null) Txt(about, type.body, Modifier.padding(top = 2.dp), 3)
        }
    }
}

/** Drawn beside the list of Settings' pages, on a wide screen: Back goes to the list, not out. */
val LocalPaned = staticCompositionLocalOf { false }
/** Beside the list: how many times the page was gone into ([Nav.paneGo]). */
val LocalPaneGo = staticCompositionLocalOf<State<Int>?> { null }

/**
 * A page's first line takes a remote's or keyboard's focus as the page opens; beside the list of pages, only once it is gone
 * into (right or OK), so moving down the list shows each page without leaving the list.
 */
@Composable
fun FirstFocus(first: FocusRequester, vararg keys: Any?, /** Somewhere else to take it, coming back to the page (the line that opened a page over it); false where it isn't. */ instead: (suspend () -> Boolean)? = null) {
    val store = LocalStore.current
    if (!store.platform.keys) return
    val go = LocalPaneGo.current
    if (go == null) LaunchedEffect(*keys) { if (instead?.invoke() != true) first.take() }
    else { val n = go.value; LaunchedEffect(n, *keys) { if (n > 0 && instead?.invoke() != true) first.take() } }
}

/** What a line is set to, in a pill; one that is on (signed in, a key of its own) in the accent, with a dot. */
@Composable
fun ValuePill(value: String, on: Boolean, modifier: Modifier = Modifier) {
    val type = LocalType.current
    Row(modifier.widthIn(max = 190.dp).background(if (on) Ink.pandan.copy(alpha = if (Ink.light) .16f else .14f) else Ink.line, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        if (on) Box(Modifier.size(6.dp).background(Ink.pandan, CircleShape))
        Txt(value, type.small.copy(color = if (on) Ink.pandan else Ink.ivory, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), Modifier.weight(1f, fill = false))
    }
}

/** How a page's state stands, for [StatusCard]'s dot: on and well, waiting, wrong, or off. */
internal enum class Health { Good, Waiting, Wrong, Off;
    val color get() = when (this) { Good -> Ink.good; Waiting -> Ink.warn; Wrong -> Ink.chili; Off -> Ink.mute } }

/** The top of a page that has a state (Network, Trackers, Services): a dot in its colour, what it is, a word on it, and maybe a button. */
@Composable
internal fun StatusCard(title: String, about: String, health: Health, modifier: Modifier = Modifier, aboutLines: Int = 3, titleLines: Int = 2, action: (@Composable () -> Unit)? = null) {
    val type = LocalType.current
    val dot = health.color
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier.fillMaxWidth().background(Ink.raised, shape).background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(dot.copy(alpha = .10f), Color.Transparent)), shape)
            .border(1.dp, Ink.line, shape).padding(start = 18.dp, end = 14.dp, top = 14.dp, bottom = 14.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).background(dot, CircleShape))
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Txt(title, type.label.copy(fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), maxLines = titleLines)
            Txt(about, settingNote(type), Modifier.padding(top = 3.dp), aboutLines)
        }
        action?.invoke()
    }
}

/** A field and its button as a line of a group: on the line's ground, with its corners for its place there. */
@Composable
fun FieldLine(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(20.dp)).padding(10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically, content = content)

/** The app's places, for what is drawn deep in a page: a setting found by Settings' search ([foundHere]). */
val LocalNav = staticCompositionLocalOf<Nav?> { null }

/** Where lines are drawn that Settings' search could find; not in Settings' own list, whose search results have the same names as the lines they open. */
val LocalFindsHere = staticCompositionLocalOf { true }

/** A line of a page of Settings that Settings' search found: how to bring it into sight and give it the focus, and its size. */
class FoundLine(val name: String, val sight: androidx.compose.foundation.relocation.BringIntoViewRequester, val focus: androidx.compose.ui.focus.FocusRequester) { var size = androidx.compose.ui.unit.IntSize.Zero }

/**
 * A setting's line or heading, by its name as shown: where it is the one Settings' search found ([Nav.found]), it tells its page it is drawn
 * ([Nav.reached]), for the page to bring it into sight; then it is lit a moment ([Nav.lit]) in the accent.
 */
@Composable
fun Modifier.foundHere(name: String, shape: androidx.compose.ui.graphics.Shape = LocalEnd.current?.shape ?: RoundedCornerShape(14.dp)): Modifier {
    val nav = LocalNav.current ?: return this
    if (!LocalFindsHere.current) return this
    val sight = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }; val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val line = remember(name) { FoundLine(name, sight, focus) }
    if (nav.found == name) androidx.compose.runtime.SideEffect { if (nav.reached?.name != name) nav.reached = line }
    // Gone (its tab changed, its page closed) before its page came to it: not there to be brought into sight, so not reached.
    androidx.compose.runtime.DisposableEffect(line) { onDispose { if (nav.reached === line) nav.reached = null } }
    val lit = nav.lit == name
    val glow by androidx.compose.animation.core.animateFloatAsState(if (lit) 1f else 0f, androidx.compose.animation.core.tween(if (lit) 250 else 900))
    val ink = Ink.pandan
    return this.onSizeChanged { line.size = it }.bringIntoViewRequester(sight).focusRequester(focus).drawWithContent {
        drawContent()
        if (glow > 0f) {
            val o = shape.createOutline(size, layoutDirection, this)
            drawOutline(o, ink.copy(alpha = .16f * glow))
            drawOutline(o, ink.copy(alpha = glow), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
        }
    }
}

/**
 * A setting found by Settings' search ([Nav.found], its name as shown): its page brought to its line, which takes the focus on a remote
 * or keyboard and is lit a moment. Only lines drawn are known, so the page goes down a screen at a time until the line says it is drawn;
 * none found, back to the top, or on to the page's next tab where it has tabs ([next] true: it turned to it, where this is looked for again).
 */
@Composable
fun SeeksFound(nav: Nav, list: androidx.compose.foundation.lazy.LazyListState, next: (() -> Boolean)? = null) {
    val keys = LocalStore.current.platform.keys
    LaunchedEffect(nav.found) {
        val name = nav.found ?: return@LaunchedEffect
        kotlinx.coroutines.delay(120)
        // A page kept where it was left (gone down before) is looked through from its top too, once its end is reached.
        var fromTop = !list.canScrollBackward
        repeat(80) {
            val line = nav.reached?.takeIf { it.name == name }
            if (line != null) {
                val pad = list.layoutInfo.viewportSize.height / 4f
                runCatching { line.sight.bringIntoView(androidx.compose.ui.geometry.Rect(0f, -pad, line.size.width.toFloat(), line.size.height + pad)) }
                if (keys) runCatching { line.focus.requestFocus() }
                nav.lit = name; nav.reached = null; nav.found = null; return@LaunchedEffect
            }
            if (!list.canScrollForward) {
                if (!fromTop) { fromTop = true; list.scrollToItem(0); kotlinx.coroutines.delay(16); return@repeat }
                // The next tab from its top: left as far down as this one was, a line near its top took the focus out of sight.
                list.scrollToItem(0); if (next?.invoke() == true) return@LaunchedEffect; nav.found = null; return@LaunchedEffect
            }
            list.scrollBy(list.layoutInfo.viewportSize.height * .8f)
            kotlinx.coroutines.delay(16)
        }
        nav.found = null
    }
    LaunchedEffect(nav.lit) { if (nav.lit != null) { kotlinx.coroutines.delay(2500); nav.lit = null } }
}

/**
 * A page of Settings in tabs (Player, Appearance): the sliding pill ([SlidingChoice]), each tab as wide as its words, along where
 * they don't fit (a mouse drags it). The focus comes into it on the tab shown; with a remote or keys, the tab the focus comes to is
 * shown. Every page of Settings with tabs has these, never a tab bar of its own (CLAUDE.md).
 */
@Composable
fun SettingTabs(names: List<String>, chosen: Int, modifier: Modifier = Modifier, focus: androidx.compose.ui.focus.FocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }, pick: (Int) -> Unit) {
    val keys = LocalStore.current.platform.keys
    val along = androidx.compose.foundation.rememberScrollState()
    Box(modifier.fillMaxWidth().mouseDrags(along).horizontalScroll(along).focusProperties { onEnter = { runCatching { focus.requestFocus() } } }.focusGroup()) {
        SlidingChoice(names, chosen, focus = focus, onFocus = if (keys) ({ i -> if (i != chosen) pick(i) }) else null, pick = pick)
    }
}
