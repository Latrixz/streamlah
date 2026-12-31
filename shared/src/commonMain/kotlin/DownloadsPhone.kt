package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/*
 * Downloads (design board library-downloads): a page of its own from the Library's icon. The room it takes as one thin line,
 * what is coming in one card where the ring is both how far it is and its button, then what is here as posters; on a wide screen the two side by side.
 */

private val EDGE = 20.dp
/** How many of those coming show before "+N more". */
private const val COMING_MOST = 3
/** And beside what is kept, where they have a column of their own. */
private const val WIDE_COMING = 12

/** What Downloads show, a phone's and a wide screen's: what is coming, what is kept by title, the kinds there are of those and the one chosen, the room left. */
private class Kept(val list: List<Download>, val coming: List<Download>, val kept: List<List<Download>>, val sorts: List<Pair<String, Set<String>>>, val free: Long) {
    val going get() = list.any { it.state == Saved2.Running || it.state == Saved2.Waiting }
    val stopped get() = list.any { it.state == Saved2.Paused || it.state == Saved2.Failed }
    fun shown(kind: String?) = kind?.let { k -> sorts.firstOrNull { it.first == k }?.second }?.let { types -> kept.filter { it[0].title.type in types } } ?: kept
}

@Composable
private fun rememberKept(): Kept {
    val store = LocalStore.current; val list = store.downloads.all
    val coming = remember(list) { list.filter { it.state != Saved2.Done }.sortedBy { it.at } }
    val kept = remember(list) { list.filter { it.state == Saved2.Done }.groupBy { it.title.key }.values.sortedByDescending { g -> g.maxOf { it.at } }.map { g -> g.sortedWith(compareBy({ it.season ?: 1 }, { it.number ?: 0 })) } }
    val sorts = remember(kept) { downloadKinds.filter { (_, types) -> kept.any { it[0].title.type in types } } }
    var free by remember { mutableLongStateOf(-1L) }
    LaunchedEffect(list.count { it.state == Saved2.Done }) { free = withContext(Dispatchers.Default) { store.platform.places().firstOrNull { it.path == store.prefs.downloadPlace }.let { it ?: store.platform.homePlace() }?.let { store.platform.freeBytes(it.path) } ?: -1 } }
    return Kept(list, coming, kept, sorts, free)
}

/** Which of them was opened last: a sheet of it closed, a remote is back on it. */
private class Opened { val back = FocusRequester(); var key by mutableStateOf<String?>(null); fun Modifier.mark(k: String) = if (key == k) focusRequester(back) else this }

@Composable
private fun rememberOpened(nav: Nav): Opened {
    val o = remember { Opened() }
    if (LocalStore.current.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; delay(60); if (!o.back.take()) nav.entry.take() } } }
    return o
}

@Composable
private fun AllWord(text: String, run: () -> Unit) = Txt(text, LocalType.current.small.copy(fontSize = 13.sp), Modifier.pressable(12.dp, onClick = run).padding(horizontal = 8.dp, vertical = 6.dp))

/** Downloading, with Pause all or Go on with all at its end; under it, where some are held for Wi-Fi, that, and letting them go over mobile data for now. */
@Composable
private fun ComingHead(k: Kept) {
    val type = LocalType.current; val all = LocalStore.current.downloads
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(tr("Downloading"), type.row, Modifier.weight(1f))
            if (!k.going || !k.stopped) AllWord(if (k.going) tr("Pause all") else tr("Go on with all")) { if (k.going) all.pauseAll() else all.resumeAll() }
        }
        // Some coming and some stopped: both, on a line of their own (Discord, Silent Monarch: go on with all was hidden while any came).
        if (k.going && k.stopped) Row(Modifier.fillMaxWidth().focusGroup(), Arrangement.spacedBy(8.dp)) {
            Chip(tr("Pause all"), false, icon = Icons.pause) { all.pauseAll() }
            Chip(tr("Go on with all"), false, icon = Icons.play) { all.resumeAll() }
        }
        val held = k.list.count { it.state == Saved2.Waiting && it.why == tr("Waiting for Wi-Fi") }
        if (held > 0 && !all.overMobile) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Txt(listOfNotNull(tr("Waiting for Wi-Fi"), if (held > 1) tr("{1} downloads", held) else null).joinToString("  ·  "), type.small, Modifier.weight(1f), 2)
            Chip(tr("Use mobile data"), false) { all.useMobile() }
        }
    }
}

/** What is coming: its heading, then all of it on one card; past [most] (a whole season queued would push everything else far down) the rest when asked for. [entry]: where a remote comes in, on the first. */
@Composable
private fun Coming(k: Kept, nav: Nav, opened: Opened, most: Int, entry: FocusRequester? = null) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
    var more by rememberSaveable { mutableStateOf(false) }; val coming = k.coming
    ComingHead(k)
    Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(24.dp)).padding(vertical = 6.dp)) {
        for ((i, d) in (if (more || coming.size <= most + 1) coming else coming.take(most)).withIndex()) key(d.id) { ComingRow(d, nav, with(opened) { (if (i == 0 && entry != null) Modifier.focusRequester(entry) else Modifier).mark(d.id) }) { opened.key = d.id } }
        if (coming.size > most + 1) Txt(if (more) tr("Show fewer") else tr("{1} more", coming.size - most), LocalType.current.small.copy(fontSize = 13.sp), Modifier.padding(horizontal = 6.dp).pressable(12.dp) { more = !more }.padding(horizontal = 8.dp, vertical = 10.dp))
    }
}

/** Over what is here: its name where something is coming too, and the kinds of it. */
@Composable
private fun KeptHead(k: Kept, kind: String?, edge: androidx.compose.ui.unit.Dp, pick: (String?) -> Unit) = Column {
    if (k.coming.isNotEmpty()) Txt(tr("Downloaded"), LocalType.current.row, Modifier.padding(top = 6.dp))
    if (k.sorts.size > 1) Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(Modifier.mouseDrags(drag).focusGroup(), drag, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        item { ShelfWord(tr("All"), kind == null) { pick(null) } }
        items(k.sorts, key = { it.first }) { (word, _) -> ShelfWord(tr(word), kind == word) { pick(word) } }
    } }
}

/** One title that is here: pressed, a film plays and a show opens its episodes; held, all that can be done with it. */
@Composable
private fun KeptTile(g: List<Download>, nav: Nav, opened: Opened, modifier: Modifier = Modifier) {
    val store = LocalStore.current; val t = g[0].title; val film = g[0].film && g.size == 1
    val ids = g.map { it.id }; val chosen = nav.downloadsPicked?.containsAll(ids)
    ReadyTile(g, film, at = with(opened) { modifier.leftFrom(nav, "tile " + t.key).mark(t.key) }, chosen = chosen, onLong = { opened.key = t.key; if (chosen != null) nav.pickDownloads(ids) else titleSheet(store, nav, t, ids, true) }) {
        if (chosen != null) { nav.pickDownloads(ids); return@ReadyTile }
        opened.key = t.key; nav.leftFrom = "tile " + t.key; if (film) store.downloads.play(g[0])?.let { nav.push(it) } else nav.push(Screen.Downloaded(t))
    }
}

@Composable
internal fun DownloadsPhone(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val all = store.downloads
    val k = rememberKept(); val opened = rememberOpened(nav)
    var kind by rememberSaveable { mutableStateOf<String?>(null) }
    // Under the Wheel: Pause all, or Go on with all, beside the tabs.
    val here = store.deviceOpen; LaunchedEffect(Unit) { store.deviceVideos.ready() }
    WheelSides(nav, Tab.Library, if (here) Side(Icons.search, tr("Search")) { nav.push(Screen.DeviceFind) } else if (k.going) Side(Icons.pause, tr("Pause all")) { all.pauseAll() } else if (k.coming.isNotEmpty()) Side(Icons.play, tr("Go on with all")) { all.resumeAll() } else null, null, on = nav.downloadsPart)
    Column(Modifier.fillMaxSize().clearOfTop().padding(top = 18.dp)) {
        Row(Modifier.padding(start = EDGE - 10.dp, end = 10.dp, bottom = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Box(Modifier.pressable(22.dp) { if (nav.downloadsPart) nav.downloadsPart = false else nav.pop() }.focusRequester(nav.entry).semantics { contentDescription = tr("Back") }.size(44.dp), Alignment.Center) { Icon(Icons.back, 21.dp) }
            Txt(tr("Downloads"), type.title.copy(fontSize = 28.sp, lineHeight = 32.sp), Modifier.weight(1f))
            if (here) PlayerKey(Icons.search, tr("Search"), 44, Ink.ivory) { nav.push(Screen.DeviceFind) }
            PlayerKey(Icons.dots, tr("More options"), 44, Ink.ivory) { if (here) deviceMenu(store, nav) else downloadsMenu(store, nav, k.coming) }
        }
        if (store.hasDeviceVideos) DeviceSwitch(Modifier.padding(start = EDGE, end = EDGE, bottom = 12.dp).fillMaxWidth(), fill = true)
        if (here) return@Column DevicePart(nav, EDGE, Modifier)
        if (k.list.isEmpty()) return@Column DownloadsNothing(nav, k.free)
        DownloadPickBar(nav, k.coming + k.shown(kind).flatten(), Modifier.padding(start = EDGE, end = EDGE, bottom = 8.dp))
        BoxWithConstraints(Modifier.fillMaxSize()) { val (cols, _) = filling(maxWidth - EDGE * 2, 104.dp, 12.dp, 3)
        Margins(60.dp, 110.dp) { val barred = rememberLazyGridState(); LazyVerticalGrid(GridCells.Fixed(cols), Modifier.fillMaxSize().focusGroup().scrollBar(barred), barred,
            contentPadding = PaddingValues(EDGE, 4.dp, EDGE, 120.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            fun whole(key: String, f: @Composable () -> Unit) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { f() }
            whole(" room") { RoomLine(store, nav, k.list, k.free) }
            val coming = k.coming
            if (coming.isNotEmpty()) whole(" coming") { Coming(k, nav, opened, COMING_MOST) }
            if (k.kept.isNotEmpty()) {
                if (coming.isNotEmpty() || k.sorts.size > 1) whole(" kept") { KeptHead(k, kind, EDGE) { kind = it } }
                items(k.shown(kind), key = { it[0].title.key }) { g -> KeptTile(g, nav, opened) }
            }
        } } }
    }
}

/**
 * Downloads on a TV, a computer and a tablet: what is coming on the left under the room it takes, what is here on the right, each scrolled on
 * its own; one column where there is only one of them or the window is narrow. A remote comes in on the first of them.
 */
@Composable
internal fun DownloadsWide(nav: Nav, /** The Library's own, gone back from to it. */ under: Boolean) {
    val store = LocalStore.current; val type = LocalType.current; val edge = WIDE_EDGE; val tv = store.platform.isTv
    val k = rememberKept(); val opened = rememberOpened(nav)
    var kind by rememberSaveable { mutableStateOf<String?>(null) }
    val here = store.deviceOpen; LaunchedEffect(Unit) { store.deviceVideos.ready() }
    Column(if (under) Modifier.fillMaxSize() else Modifier.fillMaxSize().clearOfTop().padding(top = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = if (under && !tv) edge - 8.dp else edge, end = edge - 10.dp, bottom = 10.dp).focusGroup(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (under) BackKey(nav) { nav.downloadsPart = false }
            Txt(tr("Downloads"), type.title.copy(fontSize = 26.sp, lineHeight = 30.sp), maxLines = 1)
            if (store.hasDeviceVideos) DeviceSwitch(Modifier.padding(start = 10.dp))
            Spacer(Modifier.weight(1f))
            if (here) PlayerKey(Icons.search, tr("Search"), 44, Ink.ivory) { nav.push(Screen.DeviceFind) }
            PlayerKey(Icons.dots, tr("More options"), 44, Ink.ivory) { if (here) deviceMenu(store, nav) else downloadsMenu(store, nav, k.coming) }
        }
        if (here) return@Column Box(Modifier.fillMaxSize().then(store.platform.takesFolders { store.deviceVideos.dropped(it) })) { DevicePart(nav, edge, Modifier.focusRequester(nav.entry)) }
        if (k.list.isEmpty()) return@Column DownloadsNothing(nav, k.free)
        val shown = k.shown(kind); val firstKey = if (k.coming.isEmpty()) shown.firstOrNull()?.get(0)?.title?.key else null
        fun Modifier.first(key: String) = if (key == firstKey) focusRequester(nav.entry) else this
        val cell = if (tv) 108.dp else 132.dp; val foot = if (tv) 24.dp else 110.dp
        fun androidx.compose.foundation.lazy.LazyListScope.left() {
            item(key = " room") { RoomLine(store, nav, k.list, k.free) }
            item(key = " coming") { Box(Modifier.padding(top = 16.dp)) { Coming(k, nav, opened, WIDE_COMING, nav.entry) } }
        }
        DownloadPickBar(nav, k.coming + shown.flatten(), Modifier.padding(start = edge, end = edge, bottom = 10.dp))
        BoxWithConstraints(Modifier.fillMaxSize()) {
            Margins(40.dp, foot, snapped = tv) {
                if (k.kept.isEmpty()) { val going = rememberLazyListState(); LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize().focusGroup().scrollBar(going), going, PaddingValues(edge, 4.dp, edge, foot)) { left() } }
                else if (k.coming.isNotEmpty() && maxWidth >= 720.dp) Row(Modifier.fillMaxSize()) {
                    val going = rememberLazyListState()
                    LazyColumn(Modifier.weight(.42f).fillMaxHeight().focusGroup().scrollBar(going), going, PaddingValues(edge, 4.dp, 14.dp, foot)) { left() }
                    val ready = rememberLazyGridState()
                    LazyVerticalGrid(GridCells.Adaptive(cell), Modifier.weight(.58f).fillMaxHeight().focusGroup().scrollBar(ready), ready, PaddingValues(14.dp, 0.dp, edge, foot), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        item(" kept", span = { GridItemSpan(maxLineSpan) }) { KeptHead(k, kind, 14.dp) { kind = it } }
                        items(shown, key = { it[0].title.key }) { g -> KeptTile(g, nav, opened, Modifier.first(g[0].title.key)) }
                    }
                } else { val barred = rememberLazyGridState(); LazyVerticalGrid(GridCells.Adaptive(cell), Modifier.fillMaxSize().focusGroup().scrollBar(barred), barred, PaddingValues(edge, 4.dp, edge, foot), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    fun whole(key: String, f: @Composable () -> Unit) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { f() }
                    whole(" room") { Box(Modifier.widthIn(max = 720.dp)) { RoomLine(store, nav, k.list, k.free) } }
                    if (k.coming.isNotEmpty()) whole(" coming") { Coming(k, nav, opened, COMING_MOST, nav.entry) }
                    if (k.coming.isNotEmpty() || k.sorts.size > 1) whole(" kept") { KeptHead(k, kind, edge) { kind = it } }
                    items(shown, key = { it[0].title.key }) { g -> KeptTile(g, nav, opened, Modifier.first(g[0].title.key)) }
                } }
            }
        }
    }
}

/** Downloads' ···: what plays without a source, what is in the folder already, what comes by itself; last, those still coming all taken out. */
private fun downloadsMenu(store: Store, nav: Nav, coming: List<Download>) {
    val ids = coming.map { it.id }
    val signs = listOf(Icons.folder, Icons.link, Icons.box, Icons.search)
    nav.sheet = menuOf(tr("Downloads"), store.downloads.all.sumOf { it.bytes }.takeIf { it > 0 }?.let { tr("{1} used", sizeText(it)) }, directActions(store, nav).mapIndexed { i, (name, go) -> Doing(name, signs[i], run = go) } + listOf(
        if (store.downloads.all.isEmpty()) null else Doing(tr("Select"), Icons.selectAll, 2) { nav.downloadsPicked = emptySet() },
        Doing(tr("Automatic downloads"), Icons.sparkle, 2) { nav.autoDownloads = Unit },
        // Asked first: what came of them so far goes too; what is downloaded stays.
        if (ids.isEmpty()) null else Doing(tr("Remove all still downloading ({1})", ids.size), Icons.bin, danger = true) {
            nav.sheet = Sheet(tr("Remove all {1}", ids.size), null, listOf(tr("Keep them") to {}, tr("Remove them") to { store.downloads.remove(ids) }))
        }), art = signArt(Icons.download))
}

/** [ids] chosen, or let go where all of them are. */
internal fun Nav.pickDownloads(ids: List<String>) { val p = downloadsPicked ?: return; downloadsPicked = if (p.containsAll(ids)) p - ids.toSet() else p + ids }

/**
 * Choosing downloads (Select; Discord, Silent Monarch): how many, all or none of [shown], and what is done with them at once: paused,
 * gone on with, or removed (asked first, saying what it frees). Back, or the page left, stops it. [entry]: where a remote is after.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun DownloadPickBar(nav: Nav, shown: List<Download>, modifier: Modifier, entry: FocusRequester = nav.entry) {
    val store = LocalStore.current; val type = LocalType.current; val all = store.downloads
    val picked = nav.downloadsPicked
    store.platform.BackHandler(picked != null) { nav.downloadsPicked = null }
    DisposableEffect(Unit) { onDispose { nav.downloadsPicked = null } }
    if (store.platform.keys) { var was by remember { mutableStateOf(false) }; LaunchedEffect(picked != null) { if (was && picked == null) { delay(80); entry.take() }; was = picked != null } }
    if (picked == null) return
    val chosen = shown.filter { it.id in picked }; val n = chosen.size; val every = n == shown.size && n > 0
    Column(modifier.widthIn(max = 900.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(start = 6.dp, end = 8.dp, top = 6.dp, bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            PlayerKey(Icons.close, tr("Cancel"), 40, Ink.ivory) { nav.downloadsPicked = null }
            Txt(if (n == 0) tr("Choose downloads") else tr("{1} selected", n) + "  ·  " + sizeText(chosen.sumOf { it.bytes }), type.label, Modifier.weight(1f), 3)
            Button(if (every) tr("Select none") else tr("Select all")) { nav.downloadsPicked = if (every) emptySet() else shown.mapTo(HashSet()) { it.id } }
        }
        FlowRow(Modifier.padding(start = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val going = chosen.filter { it.state == Saved2.Running || it.state == Saved2.Waiting }; val stopped = chosen.filter { it.state == Saved2.Paused || it.state == Saved2.Failed }
            if (shown.any { it.state != Saved2.Done }) {
                Button(tr("Pause"), Icons.pause, enabled = going.isNotEmpty()) { going.forEach { all.pause(it.id) }; nav.downloadsPicked = null }
                Button(tr("Go on"), Icons.play, enabled = stopped.isNotEmpty()) { stopped.forEach { all.resume(it.id) }; nav.downloadsPicked = null }
            }
            Button(tr("Remove"), Icons.bin, Look.Danger, enabled = n > 0) {
                nav.sheet = Sheet(tr("Remove {1}?", counted(n, "download")), chosen.sumOf { it.bytes }.takeIf { it > 0 }?.let { tr("Frees {1}", sizeText(it)) }, listOf(tr("Keep them") to {}, tr("Remove them") to { all.remove(chosen.map { it.id }); nav.downloadsPicked = null }))
            }
        }
    }
}

/** What downloads take and what room is left, over one thin line, each kind in its colour; what was watched taken away with one press (asked first). */
@Composable
internal fun RoomLine(store: Store, nav: Nav, list: List<Download>, free: Long) {
    val type = LocalType.current
    val seen = watchedDownloads(store, list); val parts = roomParts(store, list, seen)
    val used = list.sumOf { it.bytes }; val whole = (used + free.coerceAtLeast(0)).coerceAtLeast(1)
    val track = Ink.ivory.copy(alpha = .1f)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(tr("{1} used", sizeText(used)), type.small.copy(color = Ink.ivory, fontSize = 13.sp), Modifier.weight(1f))
            if (free >= 0) Txt(tr("{1} free", sizeText(free)), type.small.copy(fontSize = 13.sp))
        }
        Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).drawBehind {
            drawRect(track); var x = 0f; val gap = 1.5.dp.toPx()
            for ((_, c, b) in parts) { val w = size.width * b / whole; drawRect(c, Offset(x, 0f), Size((w - gap).coerceAtLeast(1f), size.height)); x += w }
        })
        if (seen.isNotEmpty()) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            val bytes = seen.sumOf { it.bytes }
            Txt(tr("Already watched") + "  " + sizeText(bytes), type.small, Modifier.weight(1f), 2)
            Txt(tr("Frees {1}", sizeText(bytes)), type.small.copy(color = Ink.pandan, fontSize = 13.sp), Modifier.pressable(12.dp) { removeWatched(store, nav, seen) }.padding(horizontal = 6.dp, vertical = 6.dp), 2)
        }
    }
}

/** One coming: its poster, which it is and how far, and a ring as far as it is with its button in it: pause, go on, or (it stopped) another stream. Pressed beside it, or held, all else there is. */
@Composable
private fun ComingRow(d: Download, nav: Nav, modifier: Modifier, onPress: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val all = store.downloads
    val failed = d.state == Saved2.Failed; val going = d.state == Saved2.Running || d.state == Saved2.Waiting
    val another = failed && d.from != null && !d.reading && d.song == null
    val chosen = nav.downloadsPicked?.contains(d.id)
    fun sheet() { onPress(); if (chosen != null) nav.pickDownloads(listOf(d.id)) else downloadSheet(store, nav, d, true) }
    Row(modifier.fillMaxWidth().pressable(18.dp, onLong = ::sheet) { sheet() }.padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(13.dp), Alignment.CenterVertically) {
        val song = d.song?.let { it.art ?: d.art }
        if (d.song != null) Poster(d.title, 44.dp, 44.dp, url = song ?: d.title.poster, radius = 8.dp) else Poster(d.title, 44.dp, 66.dp, radius = 8.dp)
        Column(Modifier.weight(1f)) {
            Txt(d.song?.title ?: d.title.name, type.label, maxLines = 1)
            // Which: a season's episode by its number, else as it is named.
            val which = d.song?.artist ?: if (d.film) null else place(d.season?.takeIf { it > 1 }, d.number)?.takeIf { !d.reading && d.spoken == null } ?: d.label
            Txt(listOfNotNull(which, said(d)).joinToString("  ·  "), type.small.copy(color = if (failed) Ink.chili else Ink.mute), Modifier.padding(top = 2.dp), 2)
            paceText(all, d)?.let { Txt(it, type.small, Modifier.padding(top = 1.dp), 1) }
        }
        if (chosen != null) { Box(Modifier.size(44.dp), Alignment.Center) { PickMark(chosen, 26.dp) }; return@Row }
        val (icon, tip) = when { going -> Icons.pause to tr("Pause"); another -> Icons.refresh to tr("Try another stream"); failed -> Icons.refresh to tr("Try again"); else -> Icons.play to tr("Go on") }
        val red = Ink.chili
        Box(Modifier.pressable(22.dp) { onPress(); if (going) all.pause(d.id) else if (another) all.another(d.id) else all.resume(d.id) }.semantics { contentDescription = tip }.size(44.dp).padding(2.dp)
            .then(if (failed) Modifier.drawBehind { val w = 3.dp.toPx(); drawCircle(red.copy(alpha = .6f), (size.minDimension - w) / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(w)) } else Modifier.downloadRing(d.state, d.part)), Alignment.Center) { Icon(icon, 15.dp, Ink.ivory) }
    }
}

/** Nothing downloaded: what Downloads are for, the way to begin, and the next episodes of what is being watched, ready to download. */
@Composable
private fun DownloadsNothing(nav: Nav, free: Long) {
    val store = LocalStore.current; val type = LocalType.current
    val saved = remember(store.saved.library, store.saved.collections) { libraryAll(store) }
    // Those whose next one is known (left partway, or its next up) and that come from a source: only these can be asked for from here.
    val next = remember(store.saved.history) { store.saved.history.filter { p -> !p.caughtUp && !p.unplaced && !p.title.explored && p.title.source != DIRECT && p.title.source != LIVE && p.title.type != "Live" && p.title.type != MUSIC && store.opensHere(p.title) && (p.media == null || !store.prefs.categories || Media.of(p.media) == store.prefs.mediaNow) }.take(4) }
    val wide = LocalWide.current; val edge = if (wide) WIDE_EDGE else EDGE
    val entry = if (wide) Modifier.focusRequester(nav.entry) else Modifier
    fun which(p: Progress) = if (p.title.read) p.number?.let { tr("Chapter {1}", it) } ?: p.episode else place(p.season?.takeIf { it > 1 }, p.number) ?: p.episode?.takeIf { it != p.title.name }
    @Composable fun Line(p: Progress, modifier: Modifier) { val t = p.title; val which = which(p)
        // With a remote the whole card downloads it, and holding opens its page.
        fun ask() = askDownload(store, nav, t, listOf((which ?: t.name) to listOf(Episode(p.episode, p.season, p.number, p.data, null, null, null))), which == null, p.art ?: t.poster, t.read)
        val tv = store.platform.isTv
        Row(modifier.pressable(18.dp, onLong = if (tv) ({ nav.push(Screen.DetailsOf(t)) }) else null) { if (tv) ask() else nav.push(Screen.DetailsOf(t)) }.then(if (wide) Modifier.background(Ink.raised, RoundedCornerShape(18.dp)) else Modifier).padding(horizontal = if (wide) 10.dp else 14.dp, vertical = if (wide) 10.dp else 8.dp), Arrangement.spacedBy(13.dp), Alignment.CenterVertically) {
            Poster(t, 44.dp, 66.dp, radius = 8.dp)
            Column(Modifier.weight(1f)) { Txt(t.name, type.label, maxLines = 2); Txt(which ?: tr("Film"), type.small, Modifier.padding(top = 2.dp), 1) }
            if (tv) Box(Modifier.size(40.dp), Alignment.Center) { Icon(Icons.download, 18.dp, Ink.ivory) } else RoundKey(Icons.download, tr("Download")) { ask() }
        }
    }
    Column(Modifier.fillMaxSize().scrollsDown().padding(bottom = if (store.platform.isTv) 24.dp else 120.dp)) {
        if (free >= 0) Txt(tr("{1} free", sizeText(free)), type.small.copy(fontSize = 13.sp), Modifier.padding(horizontal = edge))
        EmptyPage(Icons.download, tr("Nothing downloaded yet"), tr("Keep episodes, films and chapters here for when there is no connection."), (next.map { it.title } + saved).distinctBy { it.key }) {
            if (saved.isEmpty()) Ivory(tr("Find something"), Icons.search, entry) { findSomething(nav) }
            else Ivory(tr("Choose from my list"), Icons.library, entry) { if (nav.downloadsPart) nav.downloadsPart = false else if (nav.stack.isNotEmpty()) nav.pop() else nav.tab = Tab.Library }
            Button(if (store.downloads.finding) tr("Looking for them…") else tr("Find my downloads")) { store.downloads.findMine() }
        }
        if (next.isNotEmpty()) {
            Txt(tr("Next in your list"), type.row, Modifier.padding(start = edge, end = edge, top = if (wide) 18.dp else 30.dp, bottom = 10.dp))
            if (wide) BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = edge)) { val (cols, w) = filling(maxWidth, 230.dp, 14.dp)
                Row(Modifier.focusGroup(), Arrangement.spacedBy(14.dp)) { for (p in next.take(cols)) key(p.title.key) { Line(p, Modifier.width(minOf(w, 320.dp))) } } }
            else Column(Modifier.padding(horizontal = EDGE - 4.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(24.dp)).padding(vertical = 6.dp)) {
                for (p in next) key(p.title.key) { Line(p, Modifier.fillMaxWidth()) }
            }
        }
    }
}

/** Automatic downloads, up from the bottom. */
@Composable
internal fun BoxScope.AutoPanel(nav: Nav, slide: Modifier) {
    fun close() { if (nav.autoDownloads != null) { nav.autoDownloads = null; nav.closedSheet++ } }
    Panel(::close, slide, nav.autoDownloads != null) {
        MenuHead(null, tr("Automatic downloads"), null, Modifier.padding(horizontal = 24.dp), art = signArt(Icons.sparkle))
        AutoCard(Modifier.padding(horizontal = 24.dp))
        Button(tr("Done"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { close() }
    }
}
