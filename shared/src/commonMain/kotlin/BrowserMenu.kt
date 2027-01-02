package com.streamlah

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What the Browser's ⋮ menu offers for the page in front, the same on every device; each shows what works there (null: not here).
 * A computer's is a dropdown under ⋮ with Chrome's keys, a phone's a sheet from the bottom with four quick tiles, a television's a
 * panel from the right for the remote.
 */
internal class MoreWhat(
    val host: String, val title: String, val icon: String?,
    val newTab: (() -> Unit)?,
    val marked: Boolean, val mark: () -> Unit,
    /** The bookmarks' page; a computer's [marks] (its first few) and its bar's switch beside it. */
    val showMarks: (() -> Unit)?, val marks: List<SitePin>, val openMark: (SitePin) -> Unit, val barShown: Boolean?, val toggleBar: () -> Unit,
    val downloads: () -> Unit,
    /** Only while a video plays on the page. */
    val pip: (() -> Unit)?,
    /** How large it is drawn (a computer's and a television's); null where fingers do it. */
    val zoom: Float?, val zoomTo: (Float) -> Unit,
    val find: (() -> Unit)?,
    /** The language it is translated into; [translated]: it is, and the line shows it as it was. */
    val translateTo: String, val translated: Boolean, val translate: () -> Unit,
    /** The languages it can be translated into, the device's first ([browserLanguages]), and which is chosen; [setLanguage] another. */
    val languages: List<Pair<String, String>>, val language: String, val deviceLanguage: String?, val setLanguage: (String) -> Unit,
    val home: (() -> Unit)?,
    val addSource: (() -> Unit)?,
    /** On the Browser's start page (its tiles); null inside a private space. */
    val pinned: Boolean?, val pin: () -> Unit,
    /** Its tab pinned (small and first, as Chrome's); null where there are no tabs (a television's). */
    val tabPinned: Boolean?, val pinTab: () -> Unit,
    /** Its site silent (Mute site); null while nothing plays on it and it isn't. */
    val muted: Boolean?, val mute: () -> Unit,
    val copy: (() -> Unit)?, val openElsewhere: (() -> Unit)?, val share: (() -> Unit)?,
    /** Where pages may be looked inside and this device opens its inspector itself. */
    val inspect: (() -> Unit)?,
    /** Its site's cookies gone (asked first); null inside a private space. */
    val clearCookies: (() -> Unit)? = null,
    val settings: () -> Unit,
)

/** A key as this computer says it: ⌘⇧B on a Mac, Ctrl+Shift+B elsewhere. */
internal fun keysOf(mac: Boolean, k: String, shift: Boolean = false, alt: Boolean = false) =
    if (mac) "${if (alt) "⌥" else ""}${if (shift) "⇧" else ""}⌘$k" else listOfNotNull("Ctrl", if (alt) "Alt" else null, if (shift) "Shift" else null, k).joinToString("+")

private class MoreItem(val icon: ImageVector, val label: String, val keys: String? = null, val lit: Boolean = false, val value: String? = null, val opens: Boolean = false, val does: () -> Unit)

/** A computer's and a television's lines, in their groups. */
private fun linesOf(w: MoreWhat, mac: Boolean, tv: Boolean): List<List<MoreItem>> = listOf(
    listOfNotNull(w.newTab?.let { MoreItem(Icons.newTab, tr("New tab"), keysOf(mac, "T"), does = it) }),
    listOfNotNull(
        MoreItem(if (w.marked) Icons.starOn else Icons.star, if (w.marked) tr("Remove the bookmark") else tr("Bookmark this page"), if (tv) null else keysOf(mac, "D"), lit = w.marked, does = w.mark),
        w.showMarks?.let { MoreItem(Icons.bookmark, tr("Bookmarks"), opens = !tv && w.barShown != null, does = it) },
        if (tv) null else MoreItem(Icons.download, tr("Downloads"), does = w.downloads),
    ),
    listOfNotNull(
        w.pip?.let { MoreItem(Icons.float, tr("Picture in picture"), if (tv) null else keysOf(mac, "P", alt = true), lit = true, does = it) },
        w.muted?.let { m -> MoreItem(if (m) Icons.sound else Icons.mute, if (m) tr("Unmute site") else tr("Mute site"), does = w.mute) },
        w.find?.let { MoreItem(Icons.search, tr("Find on the page"), keysOf(mac, "F"), does = it) },
        MoreItem(Icons.translate, if (w.translated) tr("Show the original") else tr("Translate this page"), value = if (w.translated) null else w.translateTo, does = w.translate),
        if (tv) MoreItem(Icons.globe, tr("Translate pages into"), value = w.translateTo, opens = true, does = {}) else null,
    ),
    listOfNotNull(
        w.home?.let { MoreItem(Icons.home, tr("The site's home"), does = it) },
        w.addSource?.let { MoreItem(Icons.sources, tr("Add as a source"), does = it) },
        w.tabPinned?.let { p -> MoreItem(Icons.pin, if (p) tr("Unpin tab") else tr("Pin tab"), lit = p, does = w.pinTab) },
        w.pinned?.let { p -> MoreItem(Icons.plus, if (p) tr("Remove from the start page") else tr("Add to start page"), does = w.pin) },
    ),
    listOfNotNull(
        w.copy?.let { MoreItem(Icons.copy, tr("Copy the address"), does = it) },
        w.openElsewhere?.let { MoreItem(Icons.globe, tr("Open in your browser"), does = it) },
        w.clearCookies?.let { MoreItem(Icons.bin, tr("Clear cookies"), does = it) },
    ),
    listOfNotNull(
        w.inspect?.let { MoreItem(Icons.inspect, tr("Inspect"), if (mac) keysOf(true, "I", alt = true) else "F12", does = it) },
        MoreItem(Icons.settings, tr("Browser settings"), opens = true, does = w.settings),
    ),
).filter { it.isNotEmpty() }

/**
 * A computer's: a small glass menu hanging from ⋮, as Chrome's. Its lines lit under the mouse or the arrows; Bookmarks opens its own
 * beside it (the bar shown or not, all of them, the first few); Zoom's − and + leave it open. A click outside or Escape closes it.
 */
@Composable
internal fun MoreDrop(w: MoreWhat, mac: Boolean, close: () -> Unit, modifier: Modifier = Modifier) {
    val type = LocalType.current
    var marksOpen by remember { mutableStateOf(false) }
    // The languages it can be translated into, beside it as Bookmarks' are (from the language on Translate this page).
    var langsOpen by remember { mutableStateOf(false) }
    // Where Translate this page's line is, and how tall the menu is (its pixels): the languages beside the line, never past the menu's foot.
    var lineY by remember { mutableStateOf(0f) }; var boxY by remember { mutableStateOf(0f) }; var menuTall by remember { mutableStateOf(0) }
    val langAt = (lineY - boxY).coerceAtLeast(0f)
    val density = androidx.compose.ui.platform.LocalDensity.current
    // Under the mouse, as Chrome's: resting on Bookmarks (or Translate this page's whole line) opens its menu, on another line closes it, a moment after.
    var pointed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pointed) {
        when (pointed) {
            "marks" -> { delay(120); marksOpen = true; langsOpen = false }
            "langs" -> { delay(120); langsOpen = true; marksOpen = false }
            "other" -> { delay(300); marksOpen = false; langsOpen = false }
            // Off both (the mouse gone from the menus): it stays as it is.
            else -> {}
        }
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    val shape = RoundedCornerShape(14.dp)
    // Room kept for Bookmarks' own menu beside it, open or not: a Mac's window of the menu holds its size (grown under the mouse, the
    // mouse no longer reached the menu's lines). Pressed there, where nothing is, it closes, as a press outside it does.
    val room = true
    Box(modifier.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { if (marksOpen || langsOpen) { marksOpen = false; langsOpen = false } else close(); true } else false }.onGloballyPositioned { boxY = it.positionInRoot().y }) {
        if (room) Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { close() } })
        if (langsOpen) Column(Modifier.padding(top = with(density) { langAt.toDp() }).width(280.dp).heightIn(max = with(density) { (menuTall - langAt).toDp() }.coerceAtLeast(160.dp)).overPage(shape).pointerInput(Unit) { detectTapGestures { } }.mouseOver { pointed = if (it) "sub" else null }
            .padding(6.dp).focusGroup()) {
            val q = remember { androidx.compose.foundation.text.input.TextFieldState() }
            LanguageFind(q, Modifier.padding(bottom = 6.dp))
            Column(Modifier.verticalScroll(rememberScrollState())) { LanguageLines(w, LanguageLook.Computer, q = q.text.toString()) { close() } }
        }
        if (marksOpen) Column(Modifier.padding(top = 46.dp).width(280.dp).overPage(shape).pointerInput(Unit) { detectTapGestures { } }.mouseOver { pointed = if (it) "sub" else null }.padding(6.dp).focusGroup()) {
            w.barShown?.let { on -> DropLine(MoreItem(if (on) Icons.check else Icons.bookmark, tr("Show the bookmarks bar"), keysOf(mac, "B", shift = true), lit = on) { w.toggleBar(); close() }) }
            w.showMarks?.let { DropLine(MoreItem(Icons.bookmark, tr("All bookmarks")) { it(); close() }) }
            if (w.marks.isNotEmpty()) DropGap()
            for (m in w.marks.take(8)) Row(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(8.dp)).pressable(8.dp) { w.openMark(m); close() }.underMouse(Color.Transparent, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Logo("https://${hostIn(m.url) ?: ""}/favicon.ico", m.name.ifBlank { hostIn(m.url).orEmpty() }, 18.dp)
                Txt(m.name.ifBlank { m.url }, type.small.copy(color = Ink.ivory), maxLines = 1)
            }
        }
        Column(Modifier.padding(start = if (room) 288.dp else 0.dp).width(310.dp).onSizeChanged { menuTall = it.height }.overPage(shape).pointerInput(Unit) { detectTapGestures { } }.padding(6.dp).focusGroup()) {
            linesOf(w, mac, false).forEachIndexed { i, group ->
                if (i > 0) DropGap()
                // Zoom with Find and Translate: after Picture in picture where it is, else first; − and + leave the menu open.
                val zoomHere = w.zoom != null && group.any { it.icon == Icons.translate }
                if (zoomHere && w.pip == null) ZoomLine(w.zoom!!, w.zoomTo, false)
                for ((j, l) in group.withIndex()) {
                    val m = if (i == 0 && j == 0) Modifier.focusRequester(first) else Modifier
                    if (l.icon == Icons.bookmark && l.opens) DropLine(MoreItem(l.icon, l.label, opens = true) { marksOpen = true }, m.mouseOver { pointed = if (it) "marks" else null }
                        .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && (e.key == Key.DirectionLeft || e.key == Key.DirectionRight)) { marksOpen = true; true } else false })
                    else if (l.icon == Icons.translate && l.value != null) DropLine(MoreItem(l.icon, l.label, l.keys, l.lit, l.value, l.opens) { l.does(); close() }, m.mouseOver { pointed = if (it) "langs" else null }.onGloballyPositioned { lineY = it.positionInRoot().y }
                        .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && (e.key == Key.DirectionLeft || e.key == Key.DirectionRight)) { langsOpen = true; marksOpen = false; true } else false },
                        { langsOpen = !langsOpen; marksOpen = false })
                    else DropLine(MoreItem(l.icon, l.label, l.keys, l.lit, l.value, l.opens) { l.does(); close() }, m.mouseOver { if (it) pointed = "other" })
                    if (zoomHere && l.icon == Icons.float) ZoomLine(w.zoom!!, w.zoomTo, false)
                }
            }
        }
    }
}

/**
 * A phone's sheet over the page: solid. The page beneath is the phone's own view, which glass can't blur: Frost's ground (white,
 * barely there) let the page show through its lines (the owner's iPhone, 2026-12-21).
 */
private fun Modifier.sheetGround(shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)): Modifier {
    return background(Ink.base, shape).background(Ink.raised, shape)
}

/** Told when the mouse comes onto it ([on] true) and leaves it. */
private fun Modifier.mouseOver(on: (Boolean) -> Unit) = pointerInput(Unit) {
    awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); when (e.type) {
        androidx.compose.ui.input.pointer.PointerEventType.Enter -> on(true)
        androidx.compose.ui.input.pointer.PointerEventType.Exit -> on(false)
    } } }
}

@Composable
private fun DropGap() = Box(Modifier.padding(horizontal = 6.dp, vertical = 5.dp).fillMaxWidth().height(1.dp).background(Ink.line))

@Composable
private fun DropLine(l: MoreItem, modifier: Modifier = Modifier, valueDoes: (() -> Unit)? = null, valueMod: Modifier = Modifier) {
    val type = LocalType.current
    val shape = RoundedCornerShape(8.dp)
    Row(modifier.fillMaxWidth().height(36.dp).clip(shape).pressable(8.dp, onClick = l.does).underMouse(Color.Transparent, shape).padding(horizontal = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(l.icon, 17.dp, if (l.lit) Ink.pandan else Ink.ivory)
        Txt(l.label, type.small.copy(color = if (l.lit) Ink.pandan else Ink.ivory, fontWeight = FontWeight.Medium), Modifier.weight(1f), 1)
        l.value?.let { ValueChip(it, valueDoes, valueMod) }
        l.keys?.let { Txt(it, type.small, maxLines = 1) }
        if (l.opens) Txt("›", type.small, maxLines = 1)
    }
}

/** A line's value (the language it translates into): where it can be changed, a chip that opens the choice, with ▾. */
@Composable
private fun ValueChip(text: String, does: (() -> Unit)?, modifier: Modifier = Modifier) {
    val type = LocalType.current
    if (does == null) { Txt(text, type.small, maxLines = 1); return }
    Row(modifier.clip(RoundedCornerShape(8.dp)).pressable(8.dp, onClick = does).background(Ink.pandan.copy(alpha = .14f), RoundedCornerShape(8.dp))
        .semantics { contentDescription = tr("Translate pages into") }.padding(horizontal = 8.dp, vertical = 3.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Txt(text, type.small.copy(color = Ink.pandan, fontWeight = FontWeight.SemiBold), maxLines = 1)
        Txt("▾", type.small.copy(color = Ink.pandan), maxLines = 1)
    }
}

/** Zoom: − its size + ; on a remote, Left and Right on it. Pressed, it stays open. */
@Composable
private fun ZoomLine(z: Float, to: (Float) -> Unit, big: Boolean) {
    val type = LocalType.current
    val pct = "${(z * 100 + .5f).toInt()}%"
    val less = { to(((z * 10 + .5f).toInt() - 1).coerceAtLeast(3) / 10f) }
    val more = { to(((z * 10 + .5f).toInt() + 1).coerceAtMost(30) / 10f) }
    if (big) {
        Row(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(14.dp)).pressable(14.dp) { to(1f) }.onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) false else when (e.key) { Key.DirectionLeft -> { less(); true }; Key.DirectionRight -> { more(); true }; else -> false }
        }.padding(horizontal = 18.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Icon(Icons.zoom, 22.dp)
            Txt(tr("Zoom"), type.row, Modifier.weight(1f), 1)
            Txt("‹  $pct  ›", type.body, maxLines = 1)
        }
        return
    }
    Row(Modifier.fillMaxWidth().height(38.dp).padding(start = 10.dp, end = 2.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(Icons.zoom, 17.dp)
        Txt(tr("Zoom"), type.small.copy(color = Ink.ivory, fontWeight = FontWeight.Medium), Modifier.weight(1f), 1)
        Row(Modifier.background(Ink.ivory.copy(alpha = .06f), RoundedCornerShape(9.dp)).padding(2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(30.dp, 28.dp).clip(RoundedCornerShape(7.dp)).pressable(7.dp, onClick = less).semantics { contentDescription = tr("Smaller") }, Alignment.Center) { Txt("−", type.label, maxLines = 1) }
            Box(Modifier.width(52.dp).clip(RoundedCornerShape(7.dp)).pressable(7.dp) { to(1f) }, Alignment.Center) { Txt(pct, type.small.copy(color = Ink.ivory), maxLines = 1) }
            Box(Modifier.size(30.dp, 28.dp).clip(RoundedCornerShape(7.dp)).pressable(7.dp, onClick = more).semantics { contentDescription = tr("Larger") }, Alignment.Center) { Txt("+", type.label, maxLines = 1) }
        }
    }
}

/**
 * A phone's: a drawer rising from just above the address (which stays in sight), in reach of the thumb: the site at its top, four
 * tiles (a new tab, its bookmark, a find, sending it on), then the rest as lines. As a phone's own drawers: it follows the finger
 * down and closes past a little way (or flung), back where it was otherwise; pulled up, it opens to the screen's height, its lines
 * all in sight. A tap outside it or Back closes it.
 */
@Composable
internal fun MoreSheet(w: MoreWhat, shown: Boolean, above: androidx.compose.ui.unit.Dp = 0.dp, close: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    // The languages, in the sheet's place (from the language on Translate this page); ‹ back to the rest.
    var langs by remember(shown) { mutableStateOf(false) }
    store.platform.BackHandler(shown && langs) { langs = false }
    // Pulled up to the screen's height; how far the finger has it down (pixels), springing back where it is let go short.
    // Kept as they are while it goes (it leaves from where the finger let it go, not from where it rests), set afresh as it comes.
    // lift: how much taller than where it rests (pixels), following the finger up to the screen's height (top) and down again;
    // down: how far below where it rests. Let go, each settles where it is nearer (a fling carries it on).
    var lift by remember { mutableStateOf(0f) }
    var down by remember { mutableStateOf(0f) }
    var rest by remember { mutableStateOf(0) }
    var room by remember { mutableStateOf(0) }
    var springing by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val scope = rememberCoroutineScope()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val shut = with(density) { 110.dp.toPx() }
    val topInset = androidx.compose.foundation.layout.WindowInsets.statusBars.getTop(density) + with(density) { (8.dp + if (above > 0.dp) 2.dp else 0.dp).toPx() }
    val topPx = if (rest > 0) (room - topInset - rest).coerceAtLeast(0f) else 0f
    val topNow = androidx.compose.runtime.rememberUpdatedState(topPx)
    val lifted = lift.coerceAtMost(topPx)
    LaunchedEffect(shown) { if (shown) { springing?.cancel(); down = 0f; lift = 0f } }
    fun moved(d: Float): Float {
        springing?.cancel(); val top = topNow.value
        var left = d; val l = lift.coerceAtMost(top)
        if (left < 0) {
            // Up: first back to where it rests, then taller with the finger.
            if (down > 0f) { val was = down; down = (was + left).coerceAtLeast(0f); left -= down - was }
            if (left < 0 && l < top) { val now = (l - left).coerceAtMost(top); left += now - l; lift = now }
        } else if (left > 0) {
            // Down: first back to its own height, then down with the finger.
            if (l > 0f) { val now = (l - left).coerceAtLeast(0f); left -= l - now; lift = now }
            if (left > 0) { down += left; left = 0f }
        }
        return d - left
    }
    val settle = androidx.compose.animation.core.spring<Float>(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)
    fun let(fling: Float) {
        springing?.cancel(); val top = topNow.value
        if (down > 0f) {
            if (down > shut || fling > 2200f) close()
            else springing = scope.launch { androidx.compose.animation.core.animate(down, 0f, animationSpec = settle) { v, _ -> down = v } }
        } else if (lift > 0f) {
            val l = lift.coerceAtMost(top)
            val to = if (l - fling * .15f > top / 2) top else 0f
            springing = scope.launch { androidx.compose.animation.core.animate(l, to, fling.let { -it }, settle) { v, _ -> lift = v.coerceIn(0f, top) } }
        }
    }
    // The lines' own scroll first: at their top, a pull down moves the drawer; up, it rises.
    val nested = remember(shown) { object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
        override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource) =
            if (available.y < 0 && (down > 0f || lift < topNow.value)) androidx.compose.ui.geometry.Offset(0f, moved(available.y)) else androidx.compose.ui.geometry.Offset.Zero
        override fun onPostScroll(consumed: androidx.compose.ui.geometry.Offset, available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource) =
            if (available.y > 0 && source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) androidx.compose.ui.geometry.Offset(0f, moved(available.y)) else androidx.compose.ui.geometry.Offset.Zero
        override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
            val top = topNow.value; val l = lift.coerceAtMost(top)
            if (down > 0f || l > 0f && l < top - 1f) { let(available.y); return available }
            return androidx.compose.ui.unit.Velocity.Zero
        }
    } }
    // Cut off at the dock's top: going, it goes down behind the address, not over it.
    Box(Modifier.fillMaxSize().padding(bottom = above).clipToBounds().onSizeChanged { room = it.height }) {
        AnimatedVisibility(shown, enter = if (store.light) EnterTransition.None else fadeIn(), exit = if (store.light) ExitTransition.None else fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f)).pointerInput(Unit) { detectTapGestures { close() } })
        }
        AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), enter = if (store.light) EnterTransition.None else slideInVertically { it }, exit = if (store.light) ExitTransition.None else slideOutVertically { it }) {
            val floats = above > 0.dp
            val shape = if (floats) RoundedCornerShape(26.dp) else RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
            Column(Modifier.offset { androidx.compose.ui.unit.IntOffset(0, down.toInt()) }.then(if (floats) Modifier.padding(horizontal = 8.dp).padding(bottom = 2.dp) else Modifier)
                .widthIn(max = 520.dp).fillMaxWidth()
                .then(if (lifted > 0f) Modifier.height(with(density) { (rest + lifted).toDp() }) else Modifier.animateContentSize().onSizeChanged { rest = it.height })
                .sheetGround(shape).border(1.dp, Ink.ivory.copy(alpha = .14f), shape).nestedScroll(nested)
                .pointerInput(Unit) {
                    val speed = androidx.compose.ui.input.pointer.util.VelocityTracker()
                    detectVerticalDragGestures(onDragStart = { speed.resetTracking() }, onDragEnd = { let(speed.calculateVelocity().y) }, onDragCancel = { let(0f) }) { c, d ->
                        speed.addPosition(c.uptimeMillis, c.position); c.consume(); moved(d)
                    }
                }
                .then(if (floats) Modifier else Modifier.navigationBarsPadding()).padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp).focusGroup(), Arrangement.spacedBy(12.dp)) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(40.dp, 5.dp).background(Ink.ivory.copy(alpha = .25f), RoundedCornerShape(3.dp)))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Logo(w.icon ?: "https://${w.host}/favicon.ico", w.host, 32.dp)
                    Column(Modifier.weight(1f)) {
                        Txt(w.title.ifBlank { w.host }, type.label, maxLines = 1)
                        Txt(w.host, type.small, maxLines = 1)
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.line))
                if (langs) {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).pressable(12.dp) { langs = false }.padding(vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Icon(Icons.back, 20.dp); Txt(tr("Translate pages into"), type.label, Modifier.weight(1f), 1)
                    }
                    val q = remember { androidx.compose.foundation.text.input.TextFieldState() }
                    LanguageFind(q)
                    Column(Modifier.fillMaxWidth().then(if (lifted > 0f) Modifier.weight(1f) else Modifier.heightIn(max = 400.dp)).clip(RoundedCornerShape(16.dp)).background(Ink.ivory.copy(alpha = .05f)).verticalScroll(rememberScrollState())) {
                        LanguageLines(w, LanguageLook.Phone, q = q.text.toString()) { close() }
                    }
                    return@Column
                }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    w.newTab?.let { Tile(Icons.newTab, tr("New tab"), false) { it(); close() } }
                    Tile(if (w.marked) Icons.starOn else Icons.star, if (w.marked) tr("Bookmarked") else tr("Bookmark"), w.marked) { w.mark() }
                    w.find?.let { Tile(Icons.search, tr("Find"), false) { it(); close() } }
                    w.share?.let { Tile(Icons.share, tr("Share…"), false) { it(); close() } } ?: w.copy?.let { Tile(Icons.copy, tr("Copy"), false) { it(); close() } }
                }
                Column(Modifier.fillMaxWidth().then(if (lifted > 0f) Modifier.weight(1f, fill = false) else Modifier.heightIn(max = 380.dp)).clip(RoundedCornerShape(16.dp)).background(Ink.ivory.copy(alpha = .05f)).verticalScroll(rememberScrollState())) {
                    val lines = listOfNotNull(
                        w.showMarks?.let { MoreItem(Icons.bookmark, tr("Bookmarks"), opens = true, does = it) },
                        MoreItem(Icons.translate, if (w.translated) tr("Show the original") else tr("Translate this page"), value = if (w.translated) null else w.translateTo, does = w.translate),
                        w.pip?.let { MoreItem(Icons.float, tr("Picture in picture"), lit = true, does = it) },
                        w.muted?.let { m -> MoreItem(if (m) Icons.sound else Icons.mute, if (m) tr("Unmute site") else tr("Mute site"), does = w.mute) },
                        MoreItem(Icons.download, tr("Downloads"), opens = true, does = w.downloads),
                        w.home?.let { MoreItem(Icons.home, tr("The site's home"), does = it) },
                        w.addSource?.let { MoreItem(Icons.sources, tr("Add as a source"), does = it) },
                        w.tabPinned?.let { p -> MoreItem(Icons.pin, if (p) tr("Unpin tab") else tr("Pin tab"), lit = p, does = w.pinTab) },
        w.pinned?.let { p -> MoreItem(Icons.plus, if (p) tr("Remove from the start page") else tr("Add to start page"), does = w.pin) },
                        if (w.share != null) w.copy?.let { MoreItem(Icons.copy, tr("Copy the address"), does = it) } else null,
                        w.openElsewhere?.let { MoreItem(Icons.globe, tr("Open in your browser"), does = it) },
                        w.clearCookies?.let { MoreItem(Icons.bin, tr("Clear cookies"), does = it) },
                        MoreItem(Icons.settings, tr("Browser settings"), opens = true, does = w.settings),
                    )
                    lines.forEachIndexed { i, l ->
                        if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.ivory.copy(alpha = .06f)))
                        Row(Modifier.fillMaxWidth().height(50.dp).pressable(0.dp) { l.does(); close() }.padding(horizontal = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                            Icon(l.icon, 19.dp, if (l.lit) Ink.pandan else Ink.ivory)
                            Txt(l.label, type.body.copy(color = if (l.lit) Ink.pandan else Ink.ivory), Modifier.weight(1f), 1)
                            if (l.icon == Icons.translate && l.value != null) ValueChip(l.value, { langs = true })
                            else { l.value?.let { Txt(it, type.small, maxLines = 1) }; if (l.opens || l.value != null) Txt("›", type.small, maxLines = 1) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.Tile(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val type = LocalType.current
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.weight(1f).heightIn(min = 72.dp).clip(shape).pressable(16.dp, onClick = onClick)
        .background(if (on) Ink.pandan.copy(alpha = .14f) else Ink.ivory.copy(alpha = .08f), shape)
        .border(1.dp, if (on) Ink.pandan.copy(alpha = .35f) else Ink.ivory.copy(alpha = .08f), shape).semantics { contentDescription = label },
        Arrangement.Center, Alignment.CenterHorizontally) {
        Spacer(Modifier.height(8.dp))
        Icon(icon, 22.dp, if (on) Ink.pandan else Ink.ivory)
        Spacer(Modifier.height(6.dp))
        Txt(label, type.small.copy(color = Ink.ivory, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp), 2)
    }
}

/**
 * A television's: a panel from the right, the page still seen beside it; big lines for the remote, the one in focus white and a
 * little larger. Zoom changes with Left and Right where it is; Back closes it.
 */
@Composable
internal fun MorePanel(w: MoreWhat, shown: Boolean, close: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val first = remember { FocusRequester() }
    var langs by remember(shown) { mutableStateOf(false) }
    LaunchedEffect(shown, langs) { if (shown) { delay(50); first.take() } }
    Box(Modifier.fillMaxSize()) {
        if (shown) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .35f)).pointerInput(Unit) { detectTapGestures { close() } })
        AnimatedVisibility(shown, Modifier.align(Alignment.CenterEnd), enter = if (store.light) EnterTransition.None else slideInHorizontally { it }, exit = if (store.light) ExitTransition.None else slideOutHorizontally { it }) {
            Column(Modifier.fillMaxHeight().width(420.dp).then(if (Ink.glass) Modifier.panelled(androidx.compose.ui.graphics.RectangleShape) else Modifier.background(Ink.panel.copy(alpha = .97f)).border(1.dp, Ink.ivory.copy(alpha = .14f)))
                .padding(horizontal = 24.dp, vertical = 32.dp).verticalScroll(rememberScrollState()).focusGroup(), Arrangement.spacedBy(6.dp)) {
                Txt(w.title.ifBlank { w.host }, type.title, maxLines = 1)
                Txt(w.host, type.body, Modifier.padding(bottom = 18.dp), 1)
                if (langs) { LanguageLines(w, LanguageLook.Tv, first) { close() }; return@Column }
                val lines = linesOf(w, false, true).flatten()
                lines.forEachIndexed { i, l ->
                    PanelLine(l, if (i == 0) Modifier.focusRequester(first) else Modifier) { if (l.icon == Icons.globe && l.opens) langs = true else { l.does(); close() } }
                    if (l.icon == Icons.translate && w.zoom != null) ZoomLine(w.zoom, w.zoomTo, true)
                }
            }
        }
    }
}

internal enum class LanguageLook { Computer, Phone, Tv }

/** The languages a page can be translated into, the device's first (said so), the one chosen ticked: pressed, it is the one, and the menu closes. */
@Composable
private fun LanguageFind(q: androidx.compose.foundation.text.input.TextFieldState, modifier: Modifier = Modifier) =
    Field(q, tr("Search languages"), modifier.fillMaxWidth(), icon = Icons.search, onClear = { q.edit { replace(0, length, "") } }) {}

/** The languages offered ([MoreWhat.languages]), those whose name (its own, in the app's language or English) or code begins or holds [q]. */
@Composable
private fun LanguageLines(w: MoreWhat, look: LanguageLook, first: FocusRequester? = null, q: String = "", close: () -> Unit) {
    val type = LocalType.current
    val s = q.trim().lowercase()
    val shown = if (s.isEmpty()) w.languages else w.languages.filter { (code, name) ->
        code.lowercase() == s || listOfNotNull(name, tongueOf(code)?.label, tongueOf(code)?.english).any { s in it.lowercase() }
    }
    if (shown.isEmpty()) Txt(tr("No language is called that."), type.small, Modifier.padding(12.dp))
    shown.forEachIndexed { i, (code, name) ->
        val on = code == w.language
        // The device's said so; the rest by their name in the app's language too, where it isn't the same ("日本語", Japanese).
        val note = if (code == w.deviceLanguage) tr("Your device's language") else tongueOf(code)?.label?.takeIf { it != name }
        val pick = { w.setLanguage(code); close() }
        val m = if (i == 0 && first != null) Modifier.focusRequester(first) else Modifier
        when (look) {
            LanguageLook.Computer -> DropLine(MoreItem(if (on) Icons.check else Icons.globe, name, note, lit = on, does = pick), m)
            LanguageLook.Tv -> PanelLine(MoreItem(if (on) Icons.check else Icons.globe, name, lit = on, value = note) {}, m, pick)
            LanguageLook.Phone -> {
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.ivory.copy(alpha = .06f)))
                Row(Modifier.fillMaxWidth().height(50.dp).pressable(0.dp, onClick = pick).padding(horizontal = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Txt(name, type.body.copy(color = if (on) Ink.pandan else Ink.ivory), Modifier.weight(1f), 1)
                    note?.let { Txt(it, type.small, maxLines = 1) }
                    if (on) Icon(Icons.check, 18.dp, Ink.pandan)
                }
            }
        }
    }
}

@Composable
private fun PanelLine(l: MoreItem, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    var lit by remember { mutableStateOf(false) }
    Row(modifier.onFocusChanged { lit = it.hasFocus }.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(14.dp)).pressable(14.dp, onClick = onClick)
        .background(if (lit) Ink.ivory else Color.Transparent, RoundedCornerShape(14.dp)).padding(horizontal = 18.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        val ink = if (lit) Ink.base else if (l.lit) Ink.pandan else Ink.ivory
        Icon(l.icon, 22.dp, ink)
        Txt(l.label, type.row.copy(color = ink), Modifier.weight(1f), 1)
        l.value?.let { Txt(it, type.body.copy(color = if (lit) Ink.base.copy(alpha = .7f) else Ink.mute), maxLines = 1) }
    }
}

/** Whether the page plays a video: "p" one plays, "s" it has one stopped, "n" it has none of its own (a frame's may play). */
internal const val PLAYING = """(function(){var v=document.querySelectorAll('video');if(!v.length)return 'n';for(var i=0;i<v.length;i++){if(!v[i].paused&&!v[i].ended&&v[i].readyState>2)return 'p'}return 's'})()"""

/**
 * The page's words, as the person reads them (not its code, styles or fields, nor what isn't shown: a YouTube page holds thousands in its
 * hidden menus): those on the screen first, then those just below it, then the rest; kept to be put back, at most 1500 of them.
 */
private const val WORDS = """(function(){var a=[];var w=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT,{acceptNode:function(n){var p=n.parentElement;if(!p)return 2;if(/^(SCRIPT|STYLE|NOSCRIPT|TEXTAREA|CODE|PRE|INPUT|SELECT|OPTION|TEMPLATE)$/.test(p.tagName)||p.isContentEditable)return 2;var t=n.nodeValue.trim();if(t.length<2||!/[A-Za-z\u00C0-\uFFFF]/.test(t))return 2;if(n.__slo!==undefined&&n.nodeValue===n.__slt)return 2;return 1}});var n,h=innerHeight;while((n=w.nextNode())&&a.length<6000){var r=n.parentElement.getClientRects();if(!r.length)continue;var b=n.parentElement.getBoundingClientRect();if(b.width<1||b.height<1)continue;a.push([n,b.bottom<0||b.top>h?(b.top>h&&b.top<3*h?1:2):0])}a.sort(function(x,y){return x[1]-y[1]});var nodes=[],out=[];for(var i=0;i<a.length&&nodes.length<1500;i++){nodes.push(a[i][0]);out.push(a[i][0].nodeValue.trim())}window.__slN=nodes;return JSON.stringify(out)})()"""

/** The words of [WORDS] at [at] (their places there) put back translated, each keeping the spaces round it, the original kept on it. */
private fun putWords(texts: List<String>, at: List<Int>) = """(function(t,ix){var ns=window.__slN||[];for(var k=0;k<t.length;k++){var n=ns[ix[k]];if(!n)continue;var v=n.nodeValue;if(n.__slo===undefined||v!==n.__slt)n.__slo=v;var l=v.match(/^\s*/)[0],r=v.match(/\s*$/)[0];n.nodeValue=l+t[k]+r;n.__slt=n.nodeValue}})(""" +
    kotlinx.serialization.json.JsonArray(texts.map { kotlinx.serialization.json.JsonPrimitive(it) }).toString() + "," + at.joinToString(",", "[", "]") + ")"

/**
 * What pages' words were translated into, while the app runs: the page shown as it was and translated again (or another page of the
 * same site, its menus and footer) is put back at once, only what is new asked. A model on a phone takes minutes for a page.
 */
internal object SiteWordsKept {
    // Asked and answered on the page's own (main) thread. Begun again past 20,000.
    private val kept = HashMap<String, String>()
    private fun key(to: String, text: String) = "$to\u0000$text"
    fun get(to: String, text: String): String? = kept[key(to, text)]
    fun put(to: String, text: String, said: String) { if (kept.size >= 20_000) kept.clear(); kept[key(to, text)] = said }
}

/** The page as it was before it was translated. */
internal const val UNTRANSLATE = """(function(){var w=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT);var n;while(n=w.nextNode()){if(n.__slo!==undefined){if(n.nodeValue===n.__slt)n.nodeValue=n.__slo;delete n.__slo;delete n.__slt}}})()"""

/** The language the Browser translates pages into: the person's choice for translations (Settings), else the app's. */
internal fun languageOfTranslation(store: Store) = tongueName(browserTarget(store))

/** Whether the Browser's pages can be translated into [code]: every language Google Translate has ([googleLanguages]). */
internal fun browserTongue(code: String) = tongueOf(code) != null || code in translateLanguages

/** The language the Browser's pages are translated into: the one chosen for it, else the device's (its system's, where the translator has it), else the app's. */
internal fun browserTarget(p: Prefs, device: String? = null) = p.browser.translateTo.takeIf(::browserTongue) ?: device ?: Lang.code.takeIf(::browserTongue) ?: "en"
internal fun browserTarget(store: Store) = browserTarget(store.prefs, deviceTranslateCode(store.platform.language))

/** The device's language ([Platform.language], "en-SG", "zh-Hans-SG") as the translator's codes have it; null where it has none. */
internal fun deviceTranslateCode(tag: String): String? {
    val t = tag.replace('_', '-'); val main = t.substringBefore('-').lowercase()
    val code = when {
        main == "zh" -> if (Regex("(?i)-(hant|tw|hk|mo)(-|$)").containsMatchIn(t)) "zh-Hant" else "zh"
        main == "tl" -> "fil"; main == "in" -> "id"; main == "nb" || main == "nn" -> "no"
        else -> main
    }
    return code.takeIf(::browserTongue)
}

/** The languages offered, each by its own name: the device's first, then the app's, then every other the translator has, by their names in the app's language. */
internal fun browserLanguages(device: String?): List<Pair<String, String>> {
    val order = listOfNotNull(device, Lang.code) + googleLanguages.sortedBy { it.label.lowercase() }.map { it.code }
    return order.distinct().filter(::browserTongue).map { it to tongueName(it) }
}

/** Which language the Browser's pages are translated into: as the app, or one of the translator's. */
internal fun chooseBrowserTarget(store: Store, nav: Nav, then: () -> Unit = {}) {
    val device = deviceTranslateCode(store.platform.language)
    val all = browserLanguages(device)
    fun set(code: String) { store.setPrefs { it.copy(browser = it.browser.copy(translateTo = code)) }; then() }
    nav.sheet = Sheet(tr("Translate pages into"), null, all.map { (code, name) -> (if (code == device) tr("{1} (your device's language)", name) else name) to { set(code) } },
        all.indexOfFirst { it.first == browserTarget(store) })
}

/**
 * The page in front translated by the app's translator (Google Translate, the person's own AI, or a model on this device), what is
 * on the screen first, in pieces, each put in as it comes (the first small, so that the page changes at once), told how far it is
 * ([progress]); false where nothing could be.
 */
internal suspend fun translateSite(store: Store, view: SiteView, still: () -> Boolean = { true }, progress: (Float) -> Unit = {}): Boolean {
    val said = runCatching { view.eval(WORDS) }.getOrNull() ?: return false.also { store.platform.note("browser: no words read from ${hostIn(view.at)}") }
    val texts = runCatching { (kotlinx.serialization.json.Json.parseToJsonElement(unquote(said)) as kotlinx.serialization.json.JsonArray).map { (it as kotlinx.serialization.json.JsonPrimitive).content } }.getOrNull() ?: return false
    if (texts.isEmpty()) return true
    store.platform.note("browser: translating ${texts.size} pieces of ${hostIn(view.at)} into ${browserTarget(store)}")
    val to = browserTarget(store)
    // What was translated before (Show the original, then Translate again) put back at once; only the rest asked.
    val known = texts.indices.mapNotNull { i -> SiteWordsKept.get(to, texts[i])?.let { i to it } }
    if (known.isNotEmpty()) runCatching { view.eval(putWords(known.map { it.second }, known.map { it.first })) }
    val had = known.mapTo(HashSet()) { it.first }
    val left = texts.indices.filter { it !in had }
    var at = 0; var any = known.isNotEmpty()
    progress(known.size.toFloat() / texts.size)
    // The model on this device answers a few dozen at a time, slowly on a phone: each of those put in as it comes, what is on
    // the screen first (WORDS has it first), so the page changes while the rest is asked.
    val here = ownAi()?.onDevice == true
    while (at < left.size) {
        val n = if (here) (if (at == 0) 8 else 16) else if (at == 0) 40 else 160
        val places = left.subList(at, minOf(left.size, at + n))
        val piece = places.map { texts[it] }
        val done = runCatching { translateAll(store.platform, piece, to) }.getOrNull()
        if (done != null && done.size == piece.size) {
            any = true
            piece.indices.forEach { if (done[it] != piece[it]) SiteWordsKept.put(to, piece[it], done[it]) }
            // Shown as it was meanwhile (Show the original): left so.
            if (!still()) return true
            runCatching { view.eval(putWords(done, places)) }
        } else if (!any) { store.platform.note("browser: the translator gave nothing back for ${hostIn(view.at)}"); return false }
        at += piece.size
        progress((known.size + at).toFloat() / texts.size)
    }
    return true
}

/** Pages may be looked inside on this device (Settings › Browser › Let pages be inspected), read by a page as it opens (an iPhone's). */
object PagesInspected { @kotlin.concurrent.Volatile var on = false }

/** The video playing on the page floated in the system's picture in picture (the largest, where more than one plays), or back from it. */
internal const val PIP = """(function(){try{if(document.pictureInPictureElement){document.exitPictureInPicture();return 'out'}var vs=document.querySelectorAll('video'),i;for(i=0;i<vs.length;i++){if(vs[i].webkitPresentationMode==='picture-in-picture'){vs[i].webkitSetPresentationMode('inline');return 'out'}}var best=null,area=0;for(i=0;i<vs.length;i++){var v=vs[i];if(v.paused||v.ended||v.readyState<3)continue;var r=v.getBoundingClientRect(),a=r.width*r.height;if(a>area){area=a;best=v}}if(!best)return 'none';best.disablePictureInPicture=false;if(best.requestPictureInPicture&&document.pictureInPictureEnabled){best.requestPictureInPicture().catch(function(){if(best.webkitSetPresentationMode)best.webkitSetPresentationMode('picture-in-picture')});return 'in'}if(best.webkitSupportsPresentationMode&&best.webkitSupportsPresentationMode('picture-in-picture')){best.webkitSetPresentationMode('picture-in-picture');return 'in'}return 'none'}catch(e){return 'none'}})()"""

/**
 * What can be done with a tab, as Chrome's menu of it: a new one beside it, its page again, a copy of it, pinned (small and first) or
 * not, its site silent or heard, its bookmark, closed (the others or those after it too: never the pinned), the closed one brought back.
 * [arrange]: a phone's Move (its place in the switcher's grid). Groups as a computer's dropdown shows them.
 */
private fun tabLines(store: Store, t: OpenTab, mac: Boolean, keys: Boolean, arrange: (() -> Unit)?): List<List<MoreItem>> {
    val tabs = store.openTabs.tabs; val i = tabs.indexOfFirst { it.id == t.id }
    fun k(x: String, shift: Boolean = false) = if (keys) keysOf(mac, x, shift) else null
    val muted = siteMuted(t.url)
    return listOf(
        listOf(MoreItem(Icons.newTab, tr("New tab to the right")) { store.chooseTab(t.id); store.openTab(); BrowserSession.over = 0 }),
        listOfNotNull(
            MoreItem(Icons.pin, if (t.pinned) tr("Unpin tab") else tr("Pin tab"), lit = t.pinned) { store.pinTab(t.id, !t.pinned) },
            if (t.fresh) null else MoreItem(if (muted) Icons.sound else Icons.mute, if (muted) tr("Unmute site") else tr("Mute site")) { muteSite(t.url, !muted) },
            if (t.fresh) null else MoreItem(Icons.refresh, tr("Reload"), k("R")) { BrowserSession.sleep(t.id); store.chooseTab(t.id) },
            if (t.fresh) null else MoreItem(Icons.copy, tr("Duplicate")) { store.duplicateTab(t.id) },
            if (t.fresh) null else store.marked(t.url).let { on -> MoreItem(if (on) Icons.starOn else Icons.star, if (on) tr("Remove the bookmark") else tr("Bookmark this page"), k("D"), lit = on) { store.mark(t.url, t.name, t.pic, !on) } },
            if (arrange != null && !t.pinned && tabs.count { !it.pinned } > 1) MoreItem(Icons.grid, tr("Move"), does = arrange) else null,
        ),
        listOfNotNull(
            MoreItem(Icons.close, tr("Close"), k("W")) { store.closeTab(t.id) },
            if (tabs.any { it.id != t.id && !it.pinned }) MoreItem(Icons.close, tr("Close other tabs")) { store.closeTabs { _, x -> x.id != t.id && !x.pinned } } else null,
            if (tabs.drop(i + 1).any { !it.pinned }) MoreItem(Icons.close, tr("Close tabs to the right")) { store.closeTabs { j, x -> j > i && !x.pinned } } else null,
        ),
        listOfNotNull(if (store.openTabs.closed.isNotEmpty()) MoreItem(Icons.refresh, tr("Bring back the closed tab"), k("T", true)) { store.reopenTab() } else null),
    ).filter { it.isNotEmpty() }
}

/** A computer's menu of a tab: a glass dropdown hanging from it, as ⋮'s does. Escape or a click outside closes it. */
@Composable
internal fun TabDrop(store: Store, t: OpenTab, mac: Boolean, close: () -> Unit, modifier: Modifier = Modifier) {
    val first = remember { FocusRequester() }
    LaunchedEffect(t.id) { first.take() }
    Column(modifier.width(TAB_MENU_WIDTH).overPage(RoundedCornerShape(14.dp)).padding(6.dp).focusGroup()
        .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { close(); true } else false }) {
        tabLines(store, t, mac, true, null).forEachIndexed { i, group ->
            if (i > 0) DropGap()
            for ((j, l) in group.withIndex()) DropLine(MoreItem(l.icon, l.label, l.keys, l.lit) { l.does(); close() }, if (i == 0 && j == 0) Modifier.focusRequester(first) else Modifier)
        }
    }
}
internal val TAB_MENU_WIDTH = 280.dp

/** A phone's menu of a tab (held in the switcher): a sheet from the bottom in the ⋮ sheet's look, the tab at its top. */
@Composable
internal fun TabSheet(store: Store, t: OpenTab?, arrange: (OpenTab) -> Unit, close: () -> Unit) {
    val type = LocalType.current
    // The last one shown, drawn while it slides away.
    var was by remember { mutableStateOf(t) }
    if (t != null) was = t
    val shown = t != null
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(shown, enter = if (store.light) EnterTransition.None else fadeIn(), exit = if (store.light) ExitTransition.None else fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f)).pointerInput(Unit) { detectTapGestures { close() } })
        }
        AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), enter = if (store.light) EnterTransition.None else slideInVertically { it }, exit = if (store.light) ExitTransition.None else slideOutVertically { it }) {
            val x = was ?: return@AnimatedVisibility
            // Drawn down by its top, it follows the finger and slides shut or springs back, as the shared Drawer does.
            val drop = remember { Animatable(0f) }; val scope = rememberCoroutineScope(); var tall by remember { mutableFloatStateOf(1f) }
            val host = hostIn(x.url)?.removePrefix("www.").orEmpty()
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth()
                .onSizeChanged { tall = it.height.toFloat().coerceAtLeast(1f) }.graphicsLayer { translationY = drop.value }.sheetGround()
                .border(1.dp, Ink.ivory.copy(alpha = .14f), RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                .navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp).focusGroup(), Arrangement.spacedBy(12.dp)) {
                // The handle and the head are the grab: a vertical drag there pulls the sheet down, not the list below.
                Column(Modifier.fillMaxWidth().pullsDown(drop, scope, { tall }, close), Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.align(Alignment.CenterHorizontally).size(40.dp, 5.dp).background(Ink.ivory.copy(alpha = .25f), RoundedCornerShape(3.dp)))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (x.fresh) Icon(Icons.search, 28.dp, Ink.pandan) else Logo("https://$host/favicon.ico", host, 32.dp)
                        Column(Modifier.weight(1f)) {
                            Txt(if (x.fresh) tr("New tab") else x.name.ifBlank { host }, type.label, maxLines = 1)
                            if (host.isNotEmpty()) Txt(host, type.small, maxLines = 1)
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(16.dp)).background(Ink.ivory.copy(alpha = .05f)).verticalScroll(rememberScrollState())) {
                    val lines = tabLines(store, x, false, false) { arrange(x) }.let { g -> g.getOrNull(1).orEmpty() + g.drop(2).flatten() }
                    lines.forEachIndexed { i, l ->
                        if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.ivory.copy(alpha = .06f)))
                        Row(Modifier.fillMaxWidth().height(50.dp).pressable(0.dp) { l.does(); close() }.padding(horizontal = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                            Icon(l.icon, 19.dp, if (l.lit) Ink.pandan else Ink.ivory)
                            Txt(l.label, type.body.copy(color = if (l.lit) Ink.pandan else Ink.ivory), Modifier.weight(1f), 1)
                        }
                    }
                }
            }
        }
    }
}
