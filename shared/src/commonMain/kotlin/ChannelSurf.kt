package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*

/*
 * Live TV's channels changed as a television's are (asked for as TiviMate does it): with a remote, Up and Down go to the next channel and the
 * one before, a number typed goes to that channel, Left opens the list over the picture, OK the controls; held on a channel of the list, it puts it in Favourites. On a computer by its keyboard, and
 * the list by the mouse too; Enter and the space bar play and pause there as ever, and the sound's arrows are Shift's. A choice of a TV's and
 * a computer's (Settings, Live TV; [Orders.surf], [Orders.surfDesk]): on at first on a TV (the owner, 31 December 2026), off on a computer. Without it the player's keys are as they always were.
 */

/** The number the channels no one numbered begin at: Favourites are below it, so one more of them moves no other's number. */
internal const val REST_FROM = 1001
/** How long after the last press the channel come to opens: gone past ten of them, one stream is asked for, not ten. */
internal const val CHANNEL_SETTLE_MS = 400L
/** How long a number being typed waits for another digit. */
internal const val TYPED_MS = 1_500L
/** How long OK is held for the number keys to come up, for a remote without any. */
private const val HELD_MS = 550L
/** [keys] with [k]: after those it came after in [before], where it was there; else at the end. */
internal fun backIn(keys: List<String>, k: String, before: List<String>): List<String> {
    val at = before.indexOf(k); if (at < 0) return keys + k
    val ahead = before.take(at).toSet(); val i = keys.indexOfLast { it in ahead } + 1
    return keys.take(i) + k + keys.drop(i)
}
private const val BANNER_MS = 4_000L
/** The longest number there is room for: a list of 30,000 channels goes to 31,000. */
private const val DIGITS = 5

/** Each channel's number and the channel of each number. Made once, away from the screen's thread: a list can have 30,000. */
internal class ChannelNumbers(val of: Map<String, Int>, val at: Map<Int, Channel>)

/**
 * [all] numbered. By Favourites ([favourites], their keys in order): they are 1, 2, 3…, the rest from [REST_FROM] in the order of their
 * lists, each keeping its place there whether a favourite or not. [listed]: by the number its list or server gives; one
 * without, or whose number another has already, from [REST_FROM].
 */
internal fun numbered(all: List<Channel>, favourites: List<String>, listed: Boolean): ChannelNumbers {
    val each = all.distinctBy { it.title.key }
    val of = HashMap<String, Int>(each.size * 2); val at = HashMap<Int, Channel>(each.size * 2)
    fun give(c: Channel, n: Int) { of[c.title.key] = n; at[n] = c }
    if (listed) {
        for (c in each) c.number?.trim()?.toIntOrNull()?.takeIf { it in 1..99_999 && it !in at }?.let { give(c, it) }
        var next = REST_FROM
        for (c in each) if (c.title.key !in of) { while (next in at) next++; give(c, next) }
    } else {
        val by = each.associateBy { it.title.key }
        favourites.mapNotNull { by[it] }.take(REST_FROM - 1).forEachIndexed { i, c -> give(c, i + 1) }
        each.forEachIndexed { i, c -> if (c.title.key !in of) give(c, REST_FROM + i) }
    }
    return ChannelNumbers(of, at)
}

/** The channel [by] places on from [key] in [among], round from the last to the first; the first where [key] isn't there. */
internal fun beside(among: List<Channel>, key: String?, by: Int): Channel? {
    if (among.isEmpty()) return null
    val i = among.indexOfFirst { it.title.key == key }
    return if (i < 0) among.first() else among[(i + by).mod(among.size)]
}

/** What the player on top lets a remote's keys do, for [Surf] to know whether they are its. */
internal interface SurfGate {
    /** A panel, or the bar's buttons, have the keys. */ val busy: Boolean
    /** It says why nothing plays, with buttons of its own. */ val failed: Boolean
    val showing: Boolean
    /** The controls, with the remote in them. */ fun toBar()
    /** The controls are over the picture, and are put away. */ val shown: Boolean
    fun clear()
}

/** The group the channels are gone through in: one of the person's own ([own]), a playlist's or source's by name, or all of them. */
private data class SurfGroup(val name: String, val own: LiveGroup? = null, val all: Boolean = false)

/** Going through the channels, over the player. It outlives each channel's own player, which is another as the channel changes. */
@Stable
internal class Surf(private val store: Store, private val nav: Nav, private val scope: CoroutineScope) {
    private val live = store.live
    private val desk = store.platform.hasWindow
    var numbers by mutableStateOf<ChannelNumbers?>(null)
    /** The channels Up and Down go through. */
    var among by mutableStateOf<List<Channel>>(emptyList())
    /** What plays, and the channel it is; the channel before it. */
    private var tuned by mutableStateOf<Pair<Screen.Play, Channel>?>(null)
    private var last: Channel? = null
    /** Come to, not playing yet. */
    var dial by mutableStateOf<Channel?>(null); private set
    var typed by mutableStateOf(""); private set
    /** A number typed that no channel has. */
    var none by mutableStateOf<String?>(null); private set
    var banner by mutableStateOf(false)
    var list by mutableStateOf(false)
    var pad by mutableStateOf(false)
    /** Something of its own is over the picture: the player's controls are not, too. */
    val over get() = banner || list || pad || typed.isNotEmpty() || none != null
    var padAt by mutableIntStateOf(4); private set
    /** The list's cursor: in its groups or its channels, and where in each. */
    var inGroups by mutableStateOf(false)
    var groupAt by mutableIntStateOf(0)
    var rowAt by mutableIntStateOf(0)
    var groupCount = 0
    var rows: List<Channel> = emptyList()
    private var going: Job? = null; private var typing: Job? = null; private var hiding: Job? = null; private var holding: Job? = null
    /** OK is down, and what it does is still to come (or done, by being held). */
    private var ok = false; private var heldDone = false
    /** What OK let go does, where it was pressed on a channel of the list: played. */
    private var pressed: (() -> Unit)? = null

    fun numberOf(c: Channel?) = c?.let { numbers?.of?.get(it.title.key) }
    /** The channel [s] plays. */
    fun channelOf(s: Screen.Play): Channel? = tuned?.takeIf { it.first === s }?.second ?: s.title.key.let { k -> among.firstOrNull { it.title.key == k } }
    fun shown(s: Screen.Play): Channel? = dial ?: channelOf(s)

    fun onto(s: Screen.Play, by: Int) {
        val c = beside(among, (dial ?: channelOf(s))?.title?.key ?: s.title.key, by) ?: return
        close(); come(s, c, CHANNEL_SETTLE_MS)
    }
    fun come(s: Screen.Play, c: Channel, after: Long = 0) {
        going?.cancel(); dial = c; show(null)
        if (c.title.key == s.title.key) { going = scope.launch { delay(after); dial = null; show() }; return }
        going = scope.launch {
            delay(after)
            val to = try { withTimeout(OPEN_MS) { opened(c) } } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            if (nav.stack.lastOrNull() !== s) { dial = null; banner = false; return@launch }
            if (to == null) { dial = null; store.notice = tr("Could not load {1}", c.title.name); show(); return@launch }
            channelOf(s)?.let { last = it }
            nav.replace(s, to); tuned = to to c; dial = null; show()
        }
    }
    /** What [c] plays: a playlist's at once, a source's from its page there, as Live TV opens it. Null where it has no one thing to play. */
    private suspend fun opened(c: Channel): Screen.Play? {
        val f = live.fresh(c)
        return if (f.plays) live.plain(f) else channelPlay(f.title, store.known(f.title) ?: store.details(f.title))
    }
    /** The banner, for [ms]; null: until told again. */
    fun show(ms: Long? = BANNER_MS) { hiding?.cancel(); banner = true; if (ms != null) hiding = scope.launch { delay(ms); banner = false } }
    fun close() { list = false; pad = false; typing?.cancel(); typed = ""; none = null }
    fun stop() { close(); going?.cancel(); hiding?.cancel(); holding?.cancel(); dial = null; banner = false; ok = false; heldDone = false; pressed = null }

    fun digit(s: Screen.Play, d: Int) {
        if (typed.length >= DIGITS) return
        list = false; none = null; typed += d; typing?.cancel()
        // All the channels, where only Home's row is here: a number may be any of theirs.
        live.start()
        // The pad's waits longer: the remote has to walk to the next digit.
        typing = scope.launch { delay(if (pad) TYPED_MS * 3 else TYPED_MS); enter(s) }
    }
    fun rub() { typing?.cancel(); typed = typed.dropLast(1); none = null }
    fun enter(s: Screen.Play) {
        typing?.cancel(); val t = typed; if (t.isEmpty()) return
        val back = t.all { it == '0' }
        typing = scope.launch {
            fun found() = if (back) last else numbers?.at?.get(t.toInt())
            // The lists still coming (only Home's row was here): its number stays there until they have.
            var waited = 0L
            while (!back && found() == null && (live.loading || numbers == null) && waited < LISTS_MS) { delay(200); waited += 200 }
            val c = found(); typed = ""
            if (c != null) { pad = false; come(s, c) } else if (!back) { none = t; delay(TYPED_MS); none = null }
        }
    }
    private fun press(s: Screen.Play) { when (padAt) { 9 -> rub(); 10 -> digit(s, 0); 11 -> if (typed.isEmpty()) pad = false else enter(s); else -> digit(s, padAt + 1) } }
    fun openList() { live.start(); before = live.favourites().keys; close(); banner = false; inGroups = false; rows = emptyList(); list = true }

    /** The [i]th channel of the list chosen: by OK, or the mouse. */
    fun pick(s: Screen.Play, i: Int) { rows.getOrNull(i)?.let { pick(s, it, rows) } }
    private fun pick(s: Screen.Play, c: Channel, of: List<Channel>) { among = of; list = false; come(s, c) }
    /** [c] of the list put in Favourites, or taken out: by OK held, or the mouse. The list stays, on it. */
    fun favour(c: Channel) { val k = c.title.key; live.setGroup(FAVOURITES, c) { g -> g.copy(keys = if (k in g.keys) g.keys - k else backIn(g.keys, k, before)) } }
    /** Favourites as they were when the list opened: one taken out by a slip goes back to its place, and its number. */
    private var before = emptyList<String>()

    /** A remote's key, before the player has it: true where it is taken. */
    fun key(e: KeyEvent, s: Screen.Play, gate: SurfGate): Boolean {
        val down = e.type == KeyEventType.KeyDown
        val center = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
        val over = list || pad || typed.isNotEmpty()
        // OK that was pressed here is let go here, whatever came up meanwhile.
        if (center && ok) {
            if (!down) { ok = false; holding?.cancel(); val does = pressed; pressed = null; if (does != null) { if (!heldDone && list) does() } else if (!heldDone) { if (gate.showing) { banner = false; hiding?.cancel(); gate.toBar() } else show() }; heldDone = false }
            return true
        }
        if (over && (e.key == Key.Back || e.key == Key.Escape)) { if (!down) close(); return true }
        if (!over && (gate.busy || nav.sheet != null || nav.beside != null)) return false
        val n = e.key.digit
        // A keyboard's shortcuts, the sound with Shift among them, are the player's and the window's (some keyboards have their digits with Shift).
        if (desk && (e.isMetaPressed || e.isCtrlPressed || e.isAltPressed || e.isShiftPressed && n == null)) return false
        if (n != null) { if (down) digit(s, n); return true }
        val by = when (e.key) { Key.ChannelUp, Key.PageUp -> 1; Key.ChannelDown, Key.PageDown -> -1; else -> 0 }
        if (by != 0) { if (down) onto(s, by); return true }
        if (pad) {
            if (down) when {
                e.key == Key.DirectionUp -> if (padAt >= 3) padAt -= 3
                e.key == Key.DirectionDown -> if (padAt < 9) padAt += 3
                e.key == Key.DirectionLeft -> if (padAt % 3 > 0) padAt--
                e.key == Key.DirectionRight -> if (padAt % 3 < 2) padAt++
                center -> { ok = true; heldDone = true; press(s) }
                else -> return false
            }
            return center || e.key.arrow
        }
        if (typed.isNotEmpty() && center) { if (down) { ok = true; heldDone = true; enter(s) }; return true }
        if (list) {
            if (down) when {
                e.key == Key.DirectionUp -> if (inGroups) { if (groupAt > 0) groupAt-- } else if (rowAt > 0) rowAt--
                e.key == Key.DirectionDown -> if (inGroups) { if (groupAt < groupCount - 1) groupAt++ } else if (rowAt < rows.lastIndex) rowAt++
                e.key == Key.DirectionLeft -> inGroups = true
                e.key == Key.DirectionRight -> if (inGroups) { if (rows.isNotEmpty()) inGroups = false } else list = false
                center && inGroups -> { ok = true; heldDone = true; if (rows.isNotEmpty()) inGroups = false }
                // Let go, it plays; held, it is a favourite, or no longer. The one it was pressed on, whatever the list does meanwhile.
                center -> { ok = true; heldDone = true; val of = rows
                    of.getOrNull(rowAt)?.let { c -> heldDone = false; pressed = { pick(s, c, of) }; holding = scope.launch { delay(HELD_MS); heldDone = true; if (list) favour(c) } } }
                else -> return false
            }
            return center || e.key.arrow
        }
        return when {
            e.key == Key.DirectionUp || e.key == Key.DirectionDown -> { if (down) onto(s, if (e.key == Key.DirectionUp) 1 else -1); true }
            // Its own buttons (Try again) have these.
            gate.failed -> false
            e.key == Key.DirectionLeft -> { if (down) openList(); true }
            // A computer's plays and pauses, and its mouse brings the controls.
            center && desk -> false
            center -> { if (down) { ok = true; heldDone = false; holding = scope.launch { delay(HELD_MS); heldDone = true; padAt = 4; banner = false; pad = true } }; true }
            else -> false
        }
    }
    private companion object { const val OPEN_MS = 25_000L; const val LISTS_MS = 20_000L }
}

private val Key.arrow get() = this == Key.DirectionUp || this == Key.DirectionDown || this == Key.DirectionLeft || this == Key.DirectionRight
private val digitKeys = listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine).withIndex().associate { it.value to it.index } +
    listOf(Key.NumPad0, Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4, Key.NumPad5, Key.NumPad6, Key.NumPad7, Key.NumPad8, Key.NumPad9).withIndex().associate { it.value to it.index }
private val Key.digit get() = digitKeys[this]

/** Whether it is on for this kind of device: a TV or a computer. */
internal val Store.surfs get() = if (platform.isTv) prefs.orders.surf else platform.hasWindow && prefs.orders.surfDesk

/** Whether [s] is a channel a remote goes on from: where the person chose it, in this app's own player and not a watch party's. */
internal fun surfs(store: Store, s: Screen.Play): Boolean = store.surfs && s.feed == null &&
    (s.title.source == LIVE || s.title.type == "Live") && store.prefs.playerFor(true) == null && !store.party.active

/** The player [content] of [s], with a television's way through the channels over it where it is one's ([surfs]); else [content] alone. */
@Composable
internal fun Surfing(s: Screen.Play, nav: Nav, whole: Boolean, content: @Composable () -> Unit) {
    val store = LocalStore.current; val scope = rememberCoroutineScope()
    val surf = remember(nav) { Surf(store, nav, scope) }
    val on = whole && surfs(store, s)
    if (on) SurfData(surf, s)
    // Opened from a page: what it is, as when come to from another.
    LaunchedEffect(on) { if (on) surf.show() }
    val keys by rememberUpdatedState<(KeyEvent) -> Boolean> { e -> on && nav.gate?.let { surf.key(e, s, it) } == true }
    DisposableEffect(on) { val mine: (KeyEvent) -> Boolean = { keys(it) }; val over = { surf.over }; if (on) { nav.surfKeys = mine; nav.surfOver = over }; onDispose { surf.stop(); if (nav.surfKeys === mine) nav.surfKeys = null; if (nav.surfOver === over) nav.surfOver = { false } } }
    // The same place whether on or not: turned on or off, or made small, the player goes on.
    // As wide as a computer's window is.
    var wide by remember { mutableStateOf(960.dp) }; val density = LocalDensity.current
    Box(Modifier.fillMaxSize().onSizeChanged { wide = with(density) { it.width.toDp() } }.onPreviewKeyEvent { keys(it) }.then(if (on && store.platform.hasWindow) Modifier.pointerInput(Unit) {
        // A computer's mouse moved brings the controls: the banner makes room for them. The window sends moves of a still mouse too.
        var was: Offset? = null
        awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); val at = e.changes.firstOrNull()?.position; if (e.type == PointerEventType.Move) { if (was != null && at != was) surf.banner = false; was = at } } }
    } else Modifier)) {
        content()
        if (on) {
            LaunchedEffect(s, surf.over) { val g = nav.gate; if (surf.over && g != null) snapshotFlow { g.shown && !g.busy }.collect { if (it) g.clear() } }
            SurfLayer(surf, s, wide)
        }
    }
}

/** The numbers, and the channels gone through: those it was opened among, else the first of Favourites, its own group and all of them that has it. */
@Composable
private fun SurfData(surf: Surf, s: Screen.Play) {
    val store = LocalStore.current; val live = store.live; val p = store.prefs
    LaunchedEffect(live.channels, live.loading, p.livePinned, p.liveOff, p.orders.listNumbers, store.saved.liveKept, store.saved.playlists) {
        // Not while the lists come: the numbers would change with each.
        if (live.loading && surf.numbers != null) return@LaunchedEffect
        surf.numbers = withContext(Dispatchers.Default) { numbered(live.guided(), p.livePinned, p.orders.listNumbers) }
    }
    LaunchedEffect(s, live.channels) {
        val k = s.title.key
        if (surf.channelOf(s) != null && surf.among.size > 1) return@LaunchedEffect
        val from = live.openedAmong
        surf.among = withContext(Dispatchers.Default) {
            if (from.size > 1 && from.any { it.title.key == k }) return@withContext from
            val all = live.guided(); val c = all.firstOrNull { it.title.key == k }
            val fav = p.livePinned.toHashSet()
            (if (k in fav) live.page(null, null, "", live.allGroups().first { it.id == FAVOURITES }).shown else emptyList()).takeIf { it.size > 1 }
                ?: c?.let { x -> all.filter { it.feed == x.feed && it.group == x.group } }?.takeIf { it.size > 1 } ?: all
        }
    }
}

private val panel = Color(0xF20E0F13)
private val soft = Color.White.copy(alpha = .72f)

@Composable
private fun BoxScope.SurfLayer(surf: Surf, s: Screen.Play, wide: Dp) {
    val store = LocalStore.current; val type = LocalType.current; val live = store.live
    if (surf.list || surf.pad || surf.typed.isNotEmpty()) key(surf.list, surf.pad) { store.platform.BackHandler(true) { surf.close() } }
    val minute = rememberMinute()
    @Composable fun Programme(c: Channel, orElse: String? = null) = (if (live.guide.any) live.guide.now(c.title.key, minute)?.let { it.name } else null).let { it ?: orElse }
        ?.let { Txt(it, type.small.copy(color = soft, fontWeight = FontWeight.Normal), maxLines = 1) }

    if (surf.banner && !surf.list && !surf.pad && surf.typed.isEmpty() && surf.none == null) {
        val c = surf.shown(s); val t = c?.title ?: s.title
        val now = if (live.guide.any) live.guide.now(t.key, minute) else null; val next = if (live.guide.any) live.guide.next(t.key, minute) else null
        // A computer's window may be narrow.
        val small = wide < 700.dp; val side = if (small) 20.dp else 48.dp
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xF2050608)), endY = 260f))
            .padding(start = side, end = side, top = 70.dp, bottom = 34.dp).testTag("channel banner"), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            surf.numberOf(c)?.let { Txt(it.toString(), type.title.copy(color = Color.White, fontSize = if (small) 34.sp else 54.sp, lineHeight = if (small) 38.sp else 58.sp, fontWeight = FontWeight.Bold)) }
            if (c != null) ChannelLogo(c, 60.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Txt(t.name, type.row.copy(color = Color.White), maxLines = 1)
                (now?.let { it.name + "  ·  " + programmeTimes(it) } ?: c?.let { live.nameOf(it.feed, it.from) }?.takeIf { it.isNotBlank() })?.let { Txt(it, type.body.copy(color = soft), maxLines = 1) }
                if (now != null && now.end > now.start) Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = .25f), RoundedCornerShape(2.dp))) {
                    Box(Modifier.fillMaxWidth(((minute - now.start).toFloat() / (now.end - now.start)).coerceIn(0f, 1f)).fillMaxHeight().background(Ink.pandan, RoundedCornerShape(2.dp)))
                }
            }
            if (next != null && !small) Txt(tr("Coming next: {1}", clockText(next.start) + "  " + next.name), type.small.copy(color = soft, fontWeight = FontWeight.Normal), Modifier.width(220.dp), 2)
        }
    }

    // The number as it is typed, and whose it is.
    val typed = surf.typed.ifEmpty { surf.none }
    if (typed != null && (surf.typed.isNotEmpty() || surf.none != null)) Column(Modifier.align(Alignment.TopEnd).padding(34.dp).width(280.dp).background(panel, RoundedCornerShape(20.dp)).padding(20.dp).testTag("channel typed"), Arrangement.spacedBy(12.dp)) {
        Txt(typed, type.title.copy(color = Color.White, fontSize = 64.sp, lineHeight = 68.sp, fontWeight = FontWeight.Bold))
        val c = typed.toIntOrNull()?.let { surf.numbers?.at?.get(it) }
        if (surf.none != null) Txt(tr("No channel {1}", typed), type.body.copy(color = soft), maxLines = 2)
        else if (c != null) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ChannelLogo(c, 40.dp); Column(Modifier.weight(1f)) { Txt(c.title.name, type.body.copy(color = Color.White, fontWeight = FontWeight.SemiBold), maxLines = 1); Programme(c) }
        }
    }

    if (surf.pad) Column(Modifier.align(Alignment.CenterStart).padding(start = 48.dp).background(panel, RoundedCornerShape(20.dp)).padding(16.dp).testTag("channel pad"), Arrangement.spacedBy(8.dp)) {
        val words = (1..9).map { it.toString() } + listOf(tr("Delete"), "0", tr("Go"))
        for (r in 0..3) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (i in r * 3 until r * 3 + 3) {
            val lit = i == surf.padAt
            Box(Modifier.size(78.dp, 56.dp).background(if (lit) Color.White else Color.White.copy(alpha = .1f), RoundedCornerShape(14.dp)).padding(horizontal = 4.dp), Alignment.Center) {
                Txt(words[i], (if (i == 9 || i == 11) type.small else type.row).copy(color = if (lit) Color.Black else Color.White, textAlign = TextAlign.Center), maxLines = 1)
            }
        } }
    }

    if (surf.list) {
        // The mouse beside the list closes it, and is not the player's meanwhile.
        Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { surf.close() } })
        SurfList(surf, s, minute, wide)
    }
}

/** Pressed with a computer's mouse, the focus staying with the player, whose keys go on. */
@Composable
private fun Modifier.clicked(mouse: Boolean, held: (() -> Unit)? = null, does: () -> Unit): Modifier {
    if (!mouse) return this
    val now by rememberUpdatedState(does); val long by rememberUpdatedState(held)
    return pointerHoverIcon(PointerIcon.Hand).pointerInput(held != null) { detectTapGestures(onLongPress = if (held == null) null else { _ -> long?.invoke() }) { now() } }
        // Its other button does at once what holding does.
        .then(if (held == null) Modifier else Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) { e.changes.forEach { it.consume() }; long?.invoke() } } } })
}

/** To [at], with those before it in sight; with a [mouse], what is in sight stays where it is, under it. */
private fun LazyListState.onto(at: Int, mouse: Boolean) {
    if (mouse && layoutInfo.visibleItemsInfo.any { it.index == at && it.offset >= 0 && it.offset + it.size <= layoutInfo.viewportEndOffset }) return
    requestScrollToItem((at - 3).coerceAtLeast(0))
}

/** The groups and their channels, over the picture, which plays on. Only the lines in sight are drawn, however many there are. */
@Composable
private fun BoxScope.SurfList(surf: Surf, s: Screen.Play, minute: Long, wide: Dp) {
    val mouse = LocalStore.current.platform.hasWindow
    val store = LocalStore.current; val type = LocalType.current; val live = store.live; val p = store.prefs
    val here = surf.channelOf(s)?.title?.key ?: s.title.key
    // First what is gone through now, as it was opened; then the person's groups, all of them, and the lists' own.
    val hearts = remember(p.livePinned) { p.livePinned.toHashSet() }
    // Favourites is there once it has had one, till the list is closed. Its channels are read as it is come to: one taken out there stays in sight, to be put back.
    val had = remember { mutableStateOf(false) }; if (hearts.isNotEmpty() && !had.value) had.value = true
    val groups by produceState<List<SurfGroup>?>(null, live.channels, had.value, p.liveGroups, p.liveOff, Lang.code) {
        val favourites = had.value
        value = withContext(Dispatchers.Default) {
            live.allGroups().filter { it.keys.isNotEmpty() || favourites && it.id == FAVOURITES }.map { SurfGroup(it.name, it) } + SurfGroup(tr("All channels"), all = true) + live.page(null, null, "").groups.map { SurfGroup(it) }
        }
    }
    val first = remember { surf.among }
    // Nothing until a group is moved to: what is gone through is what shows.
    var moved by remember { mutableStateOf(false) }
    val rows by produceState(first, groups, surf.groupAt, moved) {
        val g = groups?.getOrNull(surf.groupAt)
        if (!moved || g == null) return@produceState
        delay(150)
        value = withContext(Dispatchers.Default) { if (g.own != null) live.page(null, null, "", if (g.own.id == FAVOURITES) live.favourites() else g.own).shown else if (g.all) live.shown().distinctBy { it.title.key } else live.page(null, g.name, "").shown }
    }
    val places = rememberLazyListState(); val lines = rememberLazyListState()
    // On the group that is gone through: the one of the same channels, else the channel's own.
    val name = remember { arrayOfNulls<SurfGroup>(1) }
    LaunchedEffect(groups) {
        val all = groups ?: return@LaunchedEffect
        // Moved along the groups already: on the same one still, where another came before it (Favourites, with its first).
        if (moved) { name[0]?.let { was -> all.indexOfFirst { it.name == was.name && it.own?.id == was.own?.id && it.all == was.all }.takeIf { it >= 0 }?.let { surf.groupAt = it } }; return@LaunchedEffect }
        val keys = first.map { it.title.key }; val c = first.firstOrNull { it.title.key == here }
        surf.groupAt = withContext(Dispatchers.Default) { all.indexOfFirst { g -> g.own != null && here in g.own.keys && g.own.keys.containsAll(keys) }.takeIf { it >= 0 }
            ?: all.indexOfFirst { it.own == null && !it.all && it.name == c?.group && first.all { x -> x.group == c.group } }.takeIf { it >= 0 } ?: all.indexOfFirst { it.all }.coerceAtLeast(0) }
    }
    LaunchedEffect(surf.inGroups) { if (surf.inGroups) moved = true }
    SideEffect { surf.rows = rows; surf.groupCount = groups?.size ?: 0 }
    LaunchedEffect(surf.groupAt) { name[0] = groups?.getOrNull(surf.groupAt) }
    LaunchedEffect(rows) { surf.rowAt = rows.indexOfFirst { it.title.key == here }.coerceAtLeast(0) }
    // The one lit about the middle, with those before it in sight.
    LaunchedEffect(surf.rowAt, rows) { if (rows.isNotEmpty()) lines.onto(surf.rowAt, mouse) }
    LaunchedEffect(surf.groupAt, groups) { if (!groups.isNullOrEmpty()) places.onto(surf.groupAt, mouse) }
    // Not before its groups are known (a moment): laid out empty and filled at once, it could stay as it was first drawn until closed, one time in five on a busy device.
    if (groups == null) return
    val round = RoundedCornerShape(14.dp)
    Row(Modifier.align(Alignment.CenterStart).width(minOf(wide, 591.dp)).fillMaxHeight().background(panel).pointerInput(Unit) { detectTapGestures { } }.testTag("channel list")) {
        LazyColumn(Modifier.width(if (wide < 560.dp) 130.dp else 190.dp).fillMaxHeight(), places, PaddingValues(12.dp, 24.dp), userScrollEnabled = mouse, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val all = groups.orEmpty()
            items(all.size) { i -> val lit = i == surf.groupAt
                Box(Modifier.fillMaxWidth().clicked(mouse) { surf.groupAt = i; surf.inGroups = true }.then(if (lit && surf.inGroups) Modifier.border(3.dp, Color.White, round) else Modifier).background(if (lit) Color.White.copy(alpha = .14f) else Color.Transparent, round).padding(12.dp, 10.dp)) {
                    Txt(all[i].name, type.small.copy(color = if (lit) Color.White else soft, fontWeight = if (lit) FontWeight.Bold else FontWeight.Normal), maxLines = 2)
                }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(Color.White.copy(alpha = .1f)))
        Column(Modifier.weight(1f).fillMaxHeight()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), lines, PaddingValues(12.dp, 24.dp), userScrollEnabled = mouse, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(rows.size) { i ->
                val c = rows[i]; val lit = i == surf.rowAt && !surf.inGroups
                Row(Modifier.fillMaxWidth().height(60.dp).clicked(mouse, { surf.inGroups = false; surf.rowAt = i; surf.favour(c) }) { surf.pick(s, i) }.then(if (lit) Modifier.border(3.dp, Color.White, round) else Modifier).background(if (lit) Color.White.copy(alpha = .14f) else Color.Transparent, round).padding(horizontal = 10.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Txt(surf.numberOf(c)?.toString().orEmpty(), type.body.copy(color = if (lit) Color.White else soft, fontWeight = FontWeight.Bold, textAlign = TextAlign.End), Modifier.width(52.dp))
                    ChannelLogo(c, 40.dp)
                    Column(Modifier.weight(1f)) {
                        Txt(c.title.name, type.body.copy(color = Color.White, fontWeight = FontWeight.SemiBold), maxLines = 1)
                        val now = if (live.guide.any) live.guide.now(c.title.key, minute)?.name else null
                        if (now != null) Txt(now, type.small.copy(color = soft, fontWeight = FontWeight.Normal), maxLines = 1)
                    }
                    if (c.title.key in hearts) Icon(Icons.heart, if (lit) 20.dp else 16.dp, Ink.chili, Modifier.testTag("channel heart"))
                    if (c.title.key == here) Icon(Icons.play, 16.dp, Ink.pandan)
                }
            }
        }
        // What OK held does with the channel lit.
        val lit = if (surf.inGroups) null else rows.getOrNull(surf.rowAt)
        if (lit != null) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = .1f)))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).testTag("channel hint"), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Box(Modifier.border(1.5.dp, Color.White.copy(alpha = .6f), RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 4.dp)) { Txt(if (mouse) tr("Right-click") else tr("Hold OK"), type.small.copy(color = Color.White, fontWeight = FontWeight.Bold), maxLines = 1) }
                Txt(if (lit.title.key in hearts) tr("Remove from Favourites") else tr("Add to Favourites"), type.small.copy(color = soft, fontWeight = FontWeight.Normal), Modifier.weight(1f), maxLines = 2)
            }
        }
        }
    }
}
