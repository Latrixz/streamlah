package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** A box that is ticked or not: what a line of a shared set says of itself. */
@Composable
private fun PackTick(on: Boolean) {
    val shape = RoundedCornerShape(7.dp)
    Box(Modifier.size(22.dp).then(if (on) Modifier.background(Ink.pandan, shape) else Modifier.border(1.5.dp, Ink.mute, shape)), Alignment.Center) {
        if (on) Icon(Icons.check, 14.dp, Ink.on)
    }
}

/** The end of a line of a shared set: its tick; or that it is here already, or that this device can't run it. */
@Composable
private fun PackEnd(on: Boolean, here: Boolean, runs: Boolean = true) = if (!runs) ValuePill(tr("Not on this device"), false) else if (here) ValuePill(tr("Added"), true) else PackTick(on)

/**
 * One kind of what a set has (lists of extensions, add-ons, Nuvio lists, music sources, playlists, websites): a tile of Share
 * extensions and of a set opened, and the panel it opens. Its [name] is what Settings' search finds it by ([settingsIndex]).
 */
private class PackGroup(
    val name: String, val icon: ImageVector, val tint: Color, val items: List<PackItem>, val key: (String) -> String,
    val child: ((String, String) -> String)?, val kindOf: (PackItem) -> Kind? = { null }, val here: Boolean = true,
) {
    fun runs(l: PackItem, opens: (Kind) -> Boolean) = here && (kindOf(l)?.let(opens) ?: true)
    /** Every key of it this device can take: each item's and its extensions'. */
    fun keys(opens: (Kind) -> Boolean) = items.filter { runs(it, opens) }.flatMap { l -> listOf(key(l.url)) + (child?.let { c -> l.plugins.map { c(l.url, it.id) } } ?: emptyList()) }
    /** Whether a list's extensions are counted, rather than the lists themselves. */
    val byExtensions get() = child != null && items.any { it.plugins.isNotEmpty() }
}

private fun packGroups(p: Pack, sites: Boolean) = listOf(
    PackGroup(tr("Lists and extensions"), Icons.puzzle, Color(0xFFC7F24A), p.lists, ::packListKey, ::packExtensionKey, { l -> Kind.entries.firstOrNull { it.name == l.kind } ?: Kind.CloudStream }),
    PackGroup(tr("Stremio add-ons"), Icons.plus, Color(0xFF7AA8FF), p.addons, ::packAddonKey, null),
    PackGroup(tr("Websites"), Icons.globe, Color(0xFF5FE3B5), p.websites, ::packSiteKey, null, here = sites),
    PackGroup(tr("Live TV playlists"), Icons.tv, Color(0xFFFF6A4D), p.live, ::packLiveKey, null),
    PackGroup(tr("Music sources"), Icons.musicNote, Color(0xFFB48CFF), p.music, ::packMusicKey, ::packMusicSourceKey),
    PackGroup(tr("Nuvio lists"), Icons.grid, Color(0xFFFFD66A), p.nuvio, ::packNuvioKey, null),
).filter { it.items.isNotEmpty() }

/** How much of a kind is chosen: all of what can be, some, or none. */
private enum class Chosen { All, Some, None }

private fun chosenOf(keys: List<String>, chosen: Set<String>, has: Set<String>): Chosen {
    val open = keys.filter { it !in has }
    val n = open.count { it in chosen }
    return if (open.isEmpty() || n == 0) Chosen.None else if (n == open.size) Chosen.All else Chosen.Some
}

/** A list (or one of its extensions) pressed: a list takes its extensions with it, and goes with them; an extension takes its list. */
private fun toggled(now: Set<String>, k: String, children: List<String>, has: Set<String>): Set<String> =
    if (k in now && k !in has) now - k - children.toSet() else now + k + children.filter { it !in has }

/** The tick of a tile: filled for all, a ring with a dash for some, an empty ring for none. */
@Composable
private fun GroupTick(c: Chosen) = Box(
    Modifier.size(24.dp).then(when (c) { Chosen.All -> Modifier.background(Ink.pandan, CircleShape); Chosen.Some -> Modifier.border(2.dp, Ink.pandan, CircleShape); Chosen.None -> Modifier.border(2.dp, Ink.line, CircleShape) }),
    Alignment.Center,
) { when (c) { Chosen.All -> Icon(Icons.check, 14.dp, Ink.on); Chosen.Some -> Icon(Icons.less, 13.dp, Ink.pandan); Chosen.None -> {} } }

/** What a tile says of its kind: on Share, how much of it goes; on a set opened, how much of it is new and chosen, and how much is here. */
private fun groupNote(g: PackGroup, chosen: Set<String>, has: Set<String>, opens: (Kind) -> Boolean, taking: Boolean): String {
    val runs = g.items.filter { g.runs(it, opens) }
    if (runs.isEmpty()) return tr("Not on this device")
    val keys = if (g.byExtensions) runs.flatMap { l -> l.plugins.map { g.child!!(l.url, it.id) } } else runs.map { g.key(it.url) }
    val here = keys.count { it in has }
    val open = keys.size - here
    if (taking && open == 0) return tr("Added")
    val n = keys.count { it in chosen && it !in has }
    return listOfNotNull(if (g.byExtensions) counted(g.items.size, "list") else null, tr("{1} of {2}", n, if (taking) open else keys.size),
        if (taking && here > 0) tr("{1} here already", here) else null).joinToString("  ·  ")
}

/** One kind of a set, as a tile: its mark, its name, how much of it is chosen. Pressed, its panel opens; held, all or none of it is chosen. */
@Composable
private fun GroupTile(g: PackGroup, tick: Chosen, note: String, modifier: Modifier, focus: FocusRequester, dim: Boolean, onLong: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.focusRequester(focus).foundHere(g.name, shape).pressable(20.dp, onLong = onLong, onClick = onClick).background(Ink.raised, shape).padding(14.dp).heightIn(min = 92.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(36.dp).background(g.tint.copy(alpha = if (dim) .08f else .16f), RoundedCornerShape(11.dp)), Alignment.Center) { Icon(g.icon, 19.dp, g.tint.copy(alpha = if (dim) .5f else 1f)) }
            Spacer(Modifier.weight(1f))
            GroupTick(tick)
        }
        Txt(g.name, type.label.copy(fontSize = 15.sp, color = if (dim) Ink.mute else Ink.ivory), Modifier.padding(top = 12.dp), 2)
        Txt(note, type.small, Modifier.padding(top = 3.dp), 2)
    }
}

/** The kinds of a set as tiles, two or three to a line as there is room; [focus] is each tile's, to come back to from its panel. */
private fun LazyListScope.groupTiles(groups: List<PackGroup>, chosen: () -> Set<String>, has: Set<String>, opens: (Kind) -> Boolean, taking: Boolean, focus: (String) -> FocusRequester, set: (Set<String>) -> Unit, open: (String) -> Unit) {
    item(key = "tiles") {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val across = if (maxWidth >= 620.dp) 3 else 2
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (line in groups.chunked(across)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(10.dp)) {
                    for (g in line) {
                        val keys = g.keys(opens)
                        val now = chosen()
                        val tick = chosenOf(keys, now, has)
                        GroupTile(g, tick, groupNote(g, now, has, opens, taking), Modifier.weight(1f).fillMaxHeight(), focus(g.name), dim = tick == Chosen.None, onLong = {
                            val open = keys.filter { it !in has }
                            set(if (tick == Chosen.All) chosen() - open.toSet() else chosen() + open)
                        }) { open(g.name) }
                    }
                    repeat(across - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** An extension of a list, as a chip: ticked, not, or here already. */
@Composable
private fun PackChip(name: String, on: Boolean, here: Boolean, onClick: () -> Unit) {
    val type = LocalType.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.pressable(16.dp) { if (!here) onClick() }.then(when { here -> Modifier.background(Ink.line, shape); on -> Modifier.background(Ink.pandan.copy(alpha = .14f), shape).border(1.dp, Ink.pandan.copy(alpha = .4f), shape); else -> Modifier.border(1.dp, Ink.line, shape) })
            .padding(horizontal = 11.dp, vertical = 7.dp),
        Arrangement.spacedBy(5.dp), Alignment.CenterVertically,
    ) {
        if (on || here) Icon(Icons.check, 13.dp, if (here) Ink.mute else Ink.pandan)
        Txt(name, type.small.copy(color = if (on && !here) Ink.pandan else if (here) Ink.mute else Ink.ivory, fontWeight = FontWeight.SemiBold))
    }
}

/**
 * The panel of one kind of a set, over the page (from below on a phone, at the side where there is room): its lists folded, each
 * opening to its extensions as chips; Choose all, Choose none, Done. A remote stays in it; Back or Done closes it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoxScope.GroupPanel(g: PackGroup, chosen: () -> Set<String>, has: Set<String>, opens: (Kind) -> Boolean, taking: Boolean, set: (Set<String>) -> Unit, close: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val first = remember { FocusRequester() }
    var unfolded by rememberSaveable(g.name) { mutableStateOf(if (g.items.size == 1) setOf(g.items[0].url) else emptySet()) }
    LaunchedEffect(Unit) { if (store.platform.keys) runCatching { first.requestFocus() } }
    store.platform.BackHandler(true) { close() }
    val keys = g.keys(opens)
    val now = chosen()
    val shape = if (wide) RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    // Pressing beside it closes it, and nothing beneath it is pressed.
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .55f)).pointerInput(Unit) { detectTapGesturesQuietly { close() } })
    Column(
        Modifier.align(if (wide) Alignment.CenterEnd else Alignment.BottomCenter).then(if (wide) Modifier.fillMaxHeight().widthIn(max = 480.dp).fillMaxWidth(.6f) else Modifier.fillMaxWidth().fillMaxHeight(.84f))
            .background(Ink.panel, shape).border(1.dp, Ink.line, shape).pointerInput(Unit) { detectTapGesturesQuietly {} }.keepsFocus()
            .padding(start = 18.dp, end = 18.dp, top = if (wide) 28.dp + barHeight() else 12.dp, bottom = 18.dp),
    ) {
        if (!wide) Box(Modifier.padding(bottom = 12.dp).size(40.dp, 5.dp).background(Ink.line, RoundedCornerShape(3.dp)).align(Alignment.CenterHorizontally))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(38.dp).background(g.tint.copy(alpha = .16f), RoundedCornerShape(12.dp)), Alignment.Center) { Icon(g.icon, 20.dp, g.tint) }
            Column(Modifier.weight(1f)) {
                Txt(g.name, type.row, maxLines = 2)
                Txt(groupNote(g, now, has, opens, taking), type.small, Modifier.padding(top = 2.dp), 2)
            }
        }
        val open = keys.filter { it !in has }
        if (open.isNotEmpty()) FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(tr("Choose all"), modifier = Modifier.focusRequester(first)) { set(chosen() + open) }
            Button(tr("Choose none")) { set(chosen() - open.toSet()) }
        }
        val list = rememberLazyListState()
        LazyColumn(Modifier.weight(1f).padding(top = 12.dp).fillMaxWidth().scrollBar(list), list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((i, l) in g.items.withIndex()) item(key = l.url) {
                val runs = g.runs(l, opens)
                val k = g.key(l.url); val here = k in has
                val children = g.child?.let { c -> l.plugins.map { c(l.url, it.id) } }.orEmpty()
                val folds = runs && children.isNotEmpty()
                val unfoldedHere = l.url in unfolded
                val kind = g.kindOf(l)
                val warn = mayHoldKeys(l.url)
                val note = listOfNotNull(kind?.label, if (children.isNotEmpty()) tr("{1} of {2}", children.count { it in now || it in has }, children.size) else null,
                    if (warn) tr("Its address may hold your own settings or keys") else host(l.url)).joinToString("  ·  ")
                val cardShape = RoundedCornerShape(16.dp)
                Column(Modifier.fillMaxWidth().background(Ink.raised, cardShape)) {
                    Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        // Pressed, a list opens to its extensions; anything else is chosen or not.
                        Row(Modifier.weight(1f).then(if (open.isEmpty() && i == 0) Modifier.focusRequester(first) else Modifier).pressable(16.dp) {
                            if (folds) unfolded = if (unfoldedHere) unfolded - l.url else unfolded + l.url
                            else if (runs && !here) set(toggled(chosen(), k, children, has))
                        }.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Txt(l.name.ifBlank { host(l.url) }, type.label.copy(fontSize = 15.sp, color = if (runs) Ink.ivory else Ink.mute), maxLines = 2)
                                Txt(note, type.small.copy(color = if (warn) Color(0xFFFFB14A) else Ink.mute), Modifier.padding(top = 2.dp), 2)
                            }
                            if (folds) Icon(Icons.down, 16.dp, Ink.mute, Modifier.rotate(if (unfoldedHere) 180f else 0f))
                        }
                        if (folds && !(here && children.all { it in has })) Box(Modifier.pressable(8.dp) { set(toggled(chosen(), k, children, has)) }.padding(6.dp)) { PackTick(k in now) }
                        else Box(Modifier.padding(6.dp)) { PackEnd(k in now, here, runs) }
                    }
                    if (folds && unfoldedHere) FlowRow(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (x in l.plugins) {
                            val c = g.child!!(l.url, x.id); val got = c in has
                            PackChip(x.name.ifBlank { x.id }, c in now, got) { val was = chosen(); set(if (c in was) was - c else was + c + k) }
                        }
                    }
                }
            }
        }
        Button(tr("Done"), null, Look.Primary, Modifier.padding(top = 12.dp).fillMaxWidth()) { close() }
    }
}

/** Taps taken and nothing more: a press beside the panel closes it, one on it goes no further. */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectTapGesturesQuietly(onTap: () -> Unit) =
    detectTapGestures(onTap = { onTap() })

/** The card at the top of a set: a word above, what it has in big letters, and its button; on Share, the set's name too. */
@Composable
private fun KitCard(kicker: String?, says: String, modifier: Modifier = Modifier, top: @Composable ColumnScope.() -> Unit = {}, bottom: @Composable ColumnScope.() -> Unit) {
    val type = LocalType.current
    val shape = RoundedCornerShape(28.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(Ink.raised, shape).drawBehind {
            drawRect(Brush.radialGradient(listOf(Ink.pandan.copy(alpha = .20f), Color.Transparent), Offset(size.width, 0f), size.width * .75f))
            drawRect(Brush.radialGradient(listOf(Color(0xFF5FE3B5).copy(alpha = .08f), Color.Transparent), Offset(0f, size.height), size.width * .6f))
        }.border(1.dp, Ink.line, shape).padding(18.dp),
    ) {
        kicker?.let { Txt(it, type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold, letterSpacing = .6.sp), maxLines = 2) }
        top()
        Txt(says, type.title, Modifier.padding(top = if (kicker == null) 14.dp else 10.dp, bottom = 16.dp), 3)
        bottom()
    }
}

/** The six letters of a code, each in its box, as they are typed or found in a link pasted. */
@Composable
private fun CodeCells(text: String, modifier: Modifier = Modifier) {
    val type = LocalType.current
    val letters = (packCode(text) ?: text.uppercase().filter { it.isLetterOrDigit() }.take(6))
    // As wide as there is room for, up to a size; a gap between the two halves, as the code is written.
    Row(modifier.widthIn(max = 340.dp).fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        for (i in 0 until 6) {
            if (i == 3) Spacer(Modifier.width(6.dp))
            val next = i == letters.length
            Box(Modifier.weight(1f).height(56.dp).background(Ink.base.copy(alpha = .5f), RoundedCornerShape(12.dp)).border(if (next) 2.dp else 1.dp, if (next) Ink.pandan else Ink.line, RoundedCornerShape(12.dp)), Alignment.Center) {
                letters.getOrNull(i)?.let { Txt(it.toString(), type.title.copy(fontFamily = FontFamily.Monospace)) }
            }
        }
    }
}

/** A link made: a ticket, what it has on top and, past a perforation, its picture and code; then Copy link and Share. */
@Composable
private fun PackTicket(code: String, p: Pack, first: FocusRequester, said: Outcome?, tell: (Outcome?) -> Unit, change: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val shape = RoundedCornerShape(28.dp)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.fillMaxWidth().clip(shape).background(Ink.raised, shape).border(1.dp, Ink.line, shape)) {
            Column(Modifier.fillMaxWidth().drawBehind { drawRect(Brush.radialGradient(listOf(Ink.pandan.copy(alpha = .22f), Color.Transparent), Offset(size.width, 0f), size.width * .8f)) }.padding(20.dp)) {
                Txt(tr("Ready to share"), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold, letterSpacing = .6.sp))
                Txt(p.name.ifBlank { tr("Shared extensions") }, type.title, Modifier.padding(top = 6.dp), 2)
                Txt(p.says, type.label.copy(color = Ink.mute), Modifier.padding(top = 6.dp), 3)
            }
            // The perforation, its two notches the page's own ground.
            Box(Modifier.fillMaxWidth().height(24.dp).drawBehind {
                val y = size.height / 2
                drawLine(Ink.line, Offset(16.dp.toPx(), y), Offset(size.width - 16.dp.toPx(), y), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())))
                drawCircle(Ink.base, 12.dp.toPx(), Offset(0f, y)); drawCircle(Ink.base, 12.dp.toPx(), Offset(size.width, y))
            })
            Row(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp, top = 4.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Box(Modifier.background(Color(0xFFF5F1E8), RoundedCornerShape(14.dp)).padding(8.dp)) { QrPicture(Packs.link(code), 108.dp) }
                Column(Modifier.weight(1f)) {
                    Txt(prettyParty(code), type.title.copy(fontFamily = FontFamily.Monospace, letterSpacing = 3.sp, fontSize = 30.sp, lineHeight = 34.sp))
                    Txt(tr("Others open the link, or enter this code in Streamlah under Settings, Share extensions."), type.small, Modifier.padding(top = 6.dp), 5)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(tr("Copy link"), Icons.copy, Look.Primary, Modifier.weight(1f).focusRequester(first)) { tell(if (store.platform.copy(Packs.message(p, code))) good(tr("Link copied. Send it to a friend: it opens Streamlah on this set")) else bad(tr("This device can't copy. Show the picture or the code instead"))) }
            if (store.platform.sharesText) Button(tr("Share"), Icons.link, Look.Plain, Modifier.weight(1f)) { if (!store.platform.shareText(Packs.message(p, code))) tell(bad(tr("This device can't copy. Show the picture or the code instead"))) }
        }
        said?.let { Said(it) }
        Button(tr("Change what is shared"), null, Look.Plain, Modifier.fillMaxWidth()) { change() }
    }
}

private fun host(u: String) = u.substringAfter("://").substringBefore('/').removePrefix("www.")

/** The page's two tabs: what of the person's own to share, and a set of someone else's to open. */
private const val SHARE_TABS = 2

/**
 * Settings, Share extensions, in two tabs ([SettingTabs]). Share mine: a card with the set's name, what it has and Make a link,
 * then a tile for each kind (all ticked but addresses that may hold keys), each opening its panel; a link made shows as a
 * ticket. Open a set: a shared set's code or link, to open ([TakePackPage]).
 */
@Composable
fun SharePackPage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    val all = remember(store.saved.repos, store.saved.installed, store.saved.addons, store.saved.nuvio, store.saved.musicLists, store.saved.musicPlugins, store.saved.playlists, store.saved.servers) { store.saved.pack(store::installedOf) }
    var chosen by remember(all) { mutableStateOf(all.shareFirst()) }
    val name = remember { TextFieldState() }; val code = remember { TextFieldState() }
    var made by remember { mutableStateOf<Pair<String, Pack>?>(null) }
    var working by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<Outcome?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val tiles = remember { HashMap<String, FocusRequester>() }
    fun tileFocus(n: String) = tiles.getOrPut(n) { FocusRequester() }
    // The tile whose panel was closed takes the focus back, once the panel (which keeps it) is gone.
    var back by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(back) { val b = back ?: return@LaunchedEffect; if (store.platform.keys) { kotlinx.coroutines.delay(16); runCatching { tileFocus(b).requestFocus() } }; back = null }
    val first = remember { FocusRequester() }
    val list = rememberLazyListState()
    // A search comes to the first tab, and goes on to the next.
    LaunchedEffect(nav.found) { if (nav.found != null && opened == null) tab = 0 }
    fun toTab(i: Int) { tab = i; said = null; scope.launch { list.scrollToItem(0) } }
    key(tab) { SeeksFound(nav, list) { if (tab < SHARE_TABS - 1) { toTab(tab + 1); true } else false } }
    FirstFocus(first)
    fun open() { val c = packCode(code.text.toString()); if (c == null) said = bad(tr("That isn't the code of a shared set")) else { said = null; nav.push(Screen.TakePack(c)) } }
    val shared = all.chosen(chosen).copy(name = name.text.toString().trim())
    val groups = packGroups(all, true)
    // Left out at first as their addresses may hold keys, and still left out: said once, under the tiles.
    val keyed = remember(all, chosen) { (all.lists + all.addons + all.nuvio + all.music + all.live + all.websites).filter { mayHoldKeys(it.url) && groups.any { g -> g.items.contains(it) && g.key(it.url) !in chosen } }.map { it.name.ifBlank { host(it.url) } } }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) {
        Margins(150.dp, 110.dp) { val middle = centred(820.dp, edge); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped(10.dp) {
            item { SettingHead(Part.Share, nav, tr("Choose what to share. One link installs it on another device, or for a friend: your lists of every kind, the extensions from them, add-ons, playlists and websites.")) }
            item(key = "tabs") { SettingTabs(listOf(tr("Share mine"), tr("Open a set")), tab, Modifier.padding(bottom = 6.dp), first) { toTab(it) } }
            if (tab == 0) {
                val m = made
                if (m != null) item(key = "made") { PackTicket(m.first, m.second, first, said, { said = it }) { made = null; said = null } }
                else if (all.empty) item { StatusCard(tr("Nothing to share yet"), tr("Add lists of extensions under Installed first"), Health.Off, Modifier.padding(top = 4.dp)) }
                else {
                    item(key = "kit") {
                        KitCard(null, shared.says.ifBlank { tr("Choose something to share first") }, top = {
                            Field(name, tr("Name of the set (optional)"), Modifier.fillMaxWidth(), ImeAction.Done) {}
                        }) {
                            Button(if (working) tr("One moment") else tr("Make a link"), Icons.link, Look.Primary, Modifier.fillMaxWidth(), enabled = !shared.empty) {
                                if (working) return@Button
                                scope.launch { working = true; said = null; try { val (c, why) = Packs.make(store.platform, shared); if (c != null) made = c to shared else said = bad(why ?: tr("The link couldn't be made. Try again")) } finally { working = false } }
                            }
                            said?.let { s -> Said(s, Modifier.padding(top = 10.dp)) }
                        }
                    }
                    groupTiles(groups, { chosen }, emptySet(), { true }, false, ::tileFocus, { chosen = it }) { opened = it }
                    if (keyed.isNotEmpty()) item(key = "keyed") {
                        Row(Modifier.fillMaxWidth().background(Color(0xFFFFB14A).copy(alpha = .10f), RoundedCornerShape(14.dp)).border(1.dp, Color(0xFFFFB14A).copy(alpha = .28f), RoundedCornerShape(14.dp)).padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            Icon(Icons.key, 18.dp, Color(0xFFFFB14A))
                            Txt(tr("Left out, as their addresses may hold your own settings or keys: {1}", keyed.joinToString(listComma())), type.small.copy(color = Ink.ivory), Modifier.weight(1f), 4)
                        }
                    }
                    aside(tr("The link holds only the addresses and names chosen here, kept on Streamlah's server for anyone with the code: never sign-ins, keys or an extension's settings. Addresses that may hold your own keys are left out unless you choose them."), top = 10.dp)
                }
            } else {
                item(key = "open") {
                    KitCard(tr("Open a shared set"), tr("Enter its code"), Modifier.foundHere(tr("Open a shared set"), RoundedCornerShape(28.dp))) {
                        CodeCells(code.text.toString(), Modifier.padding(bottom = 14.dp))
                        Field(code, tr("Code or link"), Modifier.fillMaxWidth(), ImeAction.Go) { open() }
                        Button(tr("Open"), null, Look.Primary, Modifier.fillMaxWidth().padding(top = 12.dp)) { open() }
                        said?.let { s -> Said(s, Modifier.padding(top = 10.dp)) }
                    }
                }
                aside(tr("Got a link? Open it, or paste it here. On a phone, its picture opens it too, through the camera."), top = 10.dp)
            }
        } } }
        groups.firstOrNull { it.name == opened }?.let { g ->
            GroupPanel(g, { chosen }, emptySet(), { true }, false, { chosen = it }) {
                opened = null; back = g.name
            }
        }
    }
}

/** A shared set opened by its link or code: a card with what it has and Install, then a tile for each kind, everything new ticked; each kind's panel to choose in. */
@Composable
fun TakePackPage(s: Screen.TakePack, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val first = remember { FocusRequester() }
    val list = rememberLazyListState()
    var tries by remember { mutableIntStateOf(0) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val tiles = remember { HashMap<String, FocusRequester>() }
    fun tileFocus(n: String) = tiles.getOrPut(n) { FocusRequester() }
    // The tile whose panel was closed takes the focus back, once the panel (which keeps it) is gone.
    var back by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(back) { val b = back ?: return@LaunchedEffect; if (store.platform.keys) { kotlinx.coroutines.delay(16); runCatching { tileFocus(b).requestFocus() } }; back = null }
    LaunchedEffect(s.code, tries) {
        if (s.pack != null) return@LaunchedEffect
        s.failed = null
        val (p, why) = Packs.read(store.platform, s.code)
        if (p == null) s.failed = why else s.pack = p
    }
    val p = s.pack
    val has = remember(p, store.saved.repos, store.saved.installed, store.saved.addons, store.saved.nuvio, store.saved.musicLists, store.saved.musicPlugins, store.saved.playlists, store.saved.servers) { p?.let { store.packHas(it) }.orEmpty() }
    fun opens(l: PackItem) = store.opensHere(Kind.entries.firstOrNull { it.name == l.kind } ?: Kind.CloudStream)
    // Everything at first, but what is here and what this device can't run.
    if (p != null && s.chosen == null) s.chosen = p.keys - has - p.lists.filter { !opens(it) }.flatMap { l -> listOf(packListKey(l.url)) + l.plugins.map { packExtensionKey(l.url, it.id) } }.toSet() -
        (if (store.websites.can) emptySet() else p.websites.map { packSiteKey(it.url) }.toSet())
    val chosen = s.chosen.orEmpty()
    val working = store.busy["pack"] == true
    val todo = p?.chosen(chosen - has)
    val groups = p?.let { packGroups(it, store.websites.can) }.orEmpty()
    FirstFocus(first, p != null, s.failed)
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) {
        Margins(150.dp, 110.dp) { val middle = centred(820.dp, edge); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped(10.dp) {
            item { PageHead(p?.name?.ifBlank { null } ?: tr("Shared extensions"), nav, if (p == null) tr("Code of the set: {1}", prettyParty(s.code)) else null) }
            val why = s.failed
            if (p == null) {
                if (why == null) item { Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Busy(); Txt(tr("One moment"), type.small) } }
                else {
                    item { Said(why, false, Modifier.padding(top = 6.dp)) }
                    item { Row(Modifier.padding(top = 10.dp)) { Button(tr("Try again"), null, Look.Primary, Modifier.focusRequester(first)) { tries++ } } }
                }
                return@grouped
            }
            item(key = "go") {
                KitCard(tr("Shared with you"), p.says) {
                    val n = todo?.let { it.listCount + it.extensionCount + it.websites.size } ?: 0
                    Button(if (working) store.doing ?: tr("One moment") else if (n == 0 && s.done != null) tr("Done") else tr("Install {1}", todo?.says.orEmpty()).trim(), if (working) null else Icons.download, Look.Primary, Modifier.fillMaxWidth().focusRequester(first), enabled = working || n > 0 || s.done != null) {
                        if (working) return@Button
                        if (n == 0) { nav.pop(); return@Button }
                        val t = todo ?: return@Button
                        store.scope.launch { store.busy["pack"] = true; try { s.done = store.takePack(t) } finally { store.busy.remove("pack") } }
                    }
                    s.done?.let { d -> Said(d, true, Modifier.padding(top = 10.dp)) }
                }
            }
            groupTiles(groups, { s.chosen.orEmpty() }, has, store::opensHere, true, ::tileFocus, { s.chosen = it }) { opened = it }
            aside(tr("Extensions are code made by others, and what they show is theirs. Install only what you trust."), top = 10.dp)
        } } }
        groups.firstOrNull { it.name == opened }?.let { g ->
            GroupPanel(g, { s.chosen.orEmpty() }, has, store::opensHere, true, { s.chosen = it }) {
                opened = null; back = g.name
            }
        }
    }
}
