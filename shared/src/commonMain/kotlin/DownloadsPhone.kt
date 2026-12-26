package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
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
 * Downloads on a phone (design board library-downloads): a page of its own from the Library's icon. The room it takes as one thin line,
 * what is coming in one card where the ring is both how far it is and its button, then what is here as posters. A wide screen's is DownloadsScreen.kt's.
 */

private val EDGE = 20.dp
/** How many of those coming show before "+N more". */
private const val COMING_MOST = 3

@Composable
internal fun DownloadsPhone(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val all = store.downloads
    val list = all.all
    val coming = remember(list) { list.filter { it.state != Saved2.Done }.sortedBy { it.at } }
    val kept = remember(list) { list.filter { it.state == Saved2.Done }.groupBy { it.title.key }.values.sortedByDescending { g -> g.maxOf { it.at } }.map { g -> g.sortedWith(compareBy({ it.season ?: 1 }, { it.number ?: 0 })) } }
    val sorts = remember(kept) { downloadKinds.filter { (_, types) -> kept.any { it[0].title.type in types } } }
    var kind by rememberSaveable { mutableStateOf<String?>(null) }; var more by rememberSaveable { mutableStateOf(false) }
    val shown = kind?.let { k -> sorts.firstOrNull { it.first == k }?.second }?.let { types -> kept.filter { it[0].title.type in types } } ?: kept
    var free by remember { mutableLongStateOf(-1L) }
    LaunchedEffect(list.count { it.state == Saved2.Done }) { free = withContext(Dispatchers.Default) { store.platform.places().firstOrNull { it.path == store.prefs.downloadPlace }.let { it ?: store.platform.homePlace() }?.let { store.platform.freeBytes(it.path) } ?: -1 } }
    val going = list.any { it.state == Saved2.Running || it.state == Saved2.Waiting }
    // Under the Wheel: Pause all, or Go on with all, beside the tabs.
    val here = store.deviceOpen; LaunchedEffect(Unit) { store.deviceVideos.ready() }
    WheelSides(nav, Tab.Library, if (here) Side(Icons.search, tr("Search")) { nav.push(Screen.DeviceFind) } else if (going) Side(Icons.pause, tr("Pause all")) { all.pauseAll() } else if (coming.isNotEmpty()) Side(Icons.play, tr("Go on with all")) { all.resumeAll() } else null, null, on = nav.downloadsPart)
    // A sheet of one closed: a remote back on it.
    val back = remember { FocusRequester() }; var opened by remember { mutableStateOf<String?>(null) }
    if (store.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; delay(60); if (!back.take()) nav.entry.take() } } }
    fun Modifier.mark(key: String) = if (opened == key) focusRequester(back) else this
    Column(Modifier.fillMaxSize().clearOfTop().padding(top = 18.dp)) {
        Row(Modifier.padding(start = EDGE - 10.dp, end = 10.dp, bottom = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Box(Modifier.pressable(22.dp) { if (nav.downloadsPart) nav.downloadsPart = false else nav.pop() }.focusRequester(nav.entry).semantics { contentDescription = tr("Back") }.size(44.dp), Alignment.Center) { Icon(Icons.back, 21.dp) }
            Txt(tr("Downloads"), type.title.copy(fontSize = 28.sp, lineHeight = 32.sp), Modifier.weight(1f))
            if (here) PlayerKey(Icons.search, tr("Search"), 44, Ink.ivory) { nav.push(Screen.DeviceFind) }
            PlayerKey(Icons.dots, tr("More options"), 44, Ink.ivory) { if (here) deviceMenu(store, nav) else downloadsMenu(store, nav, coming) }
        }
        if (store.hasDeviceVideos) DeviceSwitch(Modifier.padding(start = EDGE, end = EDGE, bottom = 12.dp).fillMaxWidth(), fill = true)
        if (here) return@Column DevicePart(nav, EDGE, Modifier)
        if (list.isEmpty()) return@Column DownloadsNothing(nav, free)
        BoxWithConstraints(Modifier.fillMaxSize()) { val (cols, _) = filling(maxWidth - EDGE * 2, 104.dp, 12.dp, 3)
        Margins(60.dp, 110.dp) { val barred = rememberLazyGridState(); LazyVerticalGrid(GridCells.Fixed(cols), Modifier.fillMaxSize().focusGroup().scrollBar(barred), barred,
            contentPadding = PaddingValues(EDGE, 4.dp, EDGE, 120.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            fun whole(key: String, f: @Composable () -> Unit) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { f() }
            whole(" room") { RoomLine(store, nav, list, free) }
            if (coming.isNotEmpty()) whole(" coming") {
                Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Txt(tr("Downloading"), type.row, Modifier.weight(1f))
                        Txt(if (going) tr("Pause all") else tr("Go on with all"), type.small.copy(fontSize = 13.sp), Modifier.pressable(12.dp) { if (going) all.pauseAll() else all.resumeAll() }.padding(horizontal = 8.dp, vertical = 6.dp))
                    }
                    // Held for Wi-Fi: said, and let go over mobile data for now.
                    val held = list.count { it.state == Saved2.Waiting && it.why == tr("Waiting for Wi-Fi") }
                    if (held > 0 && !all.overMobile) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Txt(listOfNotNull(tr("Waiting for Wi-Fi"), if (held > 1) tr("{1} downloads", held) else null).joinToString("  ·  "), type.small, Modifier.weight(1f), 2)
                        Chip(tr("Use mobile data"), false) { all.useMobile() }
                    }
                    Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(24.dp)).padding(vertical = 6.dp)) {
                        // A whole season queued would push everything else far down: the first few, and the rest when asked for.
                        for (d in if (more || coming.size <= COMING_MOST + 1) coming else coming.take(COMING_MOST)) key(d.id) { ComingRow(d, nav, Modifier.mark(d.id)) { opened = d.id } }
                        if (coming.size > COMING_MOST + 1) Txt(if (more) tr("Show fewer") else tr("{1} more", coming.size - COMING_MOST), type.small.copy(fontSize = 13.sp), Modifier.padding(horizontal = 6.dp).pressable(12.dp) { more = !more }.padding(horizontal = 8.dp, vertical = 10.dp))
                    }
                }
            }
            if (kept.isNotEmpty()) {
                if (coming.isNotEmpty() || sorts.size > 1) whole(" kept") {
                    Column {
                        if (coming.isNotEmpty()) Txt(tr("Downloaded"), type.row, Modifier.padding(top = 6.dp))
                        if (sorts.size > 1) Margins(EDGE, EDGE) { val drag = rememberLazyListState(); LazyRow(Modifier.mouseDrags(drag).focusGroup(), drag, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            item { ShelfWord(tr("All"), kind == null) { kind = null } }
                            items(sorts, key = { it.first }) { (k, _) -> ShelfWord(tr(k), kind == k) { kind = k } }
                        } }
                    }
                }
                items(shown, key = { it[0].title.key }) { g ->
                    val t = g[0].title; val film = g[0].film && g.size == 1
                    ReadyTile(g, film, Modifier.mark(t.key), below = true, onLong = { opened = t.key; titleSheet(store, nav, t, g.map { it.id }) }) {
                        opened = t.key; if (film) all.play(g[0])?.let { nav.push(it) } else nav.push(Screen.Downloaded(t))
                    }
                }
            }
        } } }
    }
}

/** Downloads' ···: what plays without a source, what is in the folder already, what comes by itself; last, those still coming all taken out. */
private fun downloadsMenu(store: Store, nav: Nav, coming: List<Download>) {
    val ids = coming.map { it.id }
    val signs = listOf(Icons.folder, Icons.link, Icons.box, Icons.search)
    nav.sheet = menuOf(tr("Downloads"), store.downloads.all.sumOf { it.bytes }.takeIf { it > 0 }?.let { tr("{1} used", sizeText(it)) }, directActions(store, nav).mapIndexed { i, (name, go) -> Doing(name, signs[i], run = go) } + listOf(
        Doing(tr("Automatic downloads"), Icons.sparkle, 2) { nav.autoDownloads = Unit },
        // Asked first: what came of them so far goes too; what is downloaded stays.
        if (ids.isEmpty()) null else Doing(tr("Remove all still downloading ({1})", ids.size), Icons.bin, danger = true) {
            nav.sheet = Sheet(tr("Remove all {1}", ids.size), null, listOf(tr("Keep them") to {}, tr("Remove them") to { store.downloads.remove(ids) }))
        }), art = signArt(Icons.download))
}

/** What downloads take and what room is left, over one thin line, each kind in its colour; what was watched taken away with one press (asked first). */
@Composable
private fun RoomLine(store: Store, nav: Nav, list: List<Download>, free: Long) {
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
    fun sheet() { onPress(); downloadSheet(store, nav, d) }
    Row(modifier.fillMaxWidth().pressable(18.dp, onLong = ::sheet) { sheet() }.padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(13.dp), Alignment.CenterVertically) {
        val song = d.song?.let { it.art ?: d.art }
        if (d.song != null) Poster(d.title, 44.dp, 44.dp, url = song ?: d.title.poster, radius = 8.dp) else Poster(d.title, 44.dp, 66.dp, radius = 8.dp)
        Column(Modifier.weight(1f)) {
            Txt(d.song?.title ?: d.title.name, type.label, maxLines = 1)
            // Which: a season's episode by its number, else as it is named.
            val which = d.song?.artist ?: if (d.film) null else place(d.season?.takeIf { it > 1 }, d.number)?.takeIf { !d.reading } ?: d.label
            Txt(listOfNotNull(which, said(d)).joinToString("  ·  "), type.small.copy(color = if (failed) Ink.chili else Ink.mute), Modifier.padding(top = 2.dp), 2)
            paceText(all, d)?.let { Txt(it, type.small, Modifier.padding(top = 1.dp), 1) }
        }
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
    val next = remember(store.saved.history) { store.saved.history.filter { p -> !p.caughtUp && !p.title.explored && p.title.source != DIRECT && p.title.source != LIVE && p.title.type != "Live" && p.title.type != MUSIC && store.opensHere(p.title) && (p.media == null || !store.prefs.categories || Media.of(p.media) == store.prefs.mediaNow) }.take(4) }
    Column(Modifier.fillMaxSize().scrollsDown().padding(bottom = 120.dp)) {
        if (free >= 0) Txt(tr("{1} free", sizeText(free)), type.small.copy(fontSize = 13.sp), Modifier.padding(horizontal = EDGE))
        EmptyPage(Icons.download, tr("Nothing downloaded yet"), tr("Keep episodes, films and chapters here for when there is no connection."), (next.map { it.title } + saved).distinctBy { it.key }) {
            if (saved.isEmpty()) Ivory(tr("Find something"), Icons.search) { findSomething(nav) }
            else Ivory(tr("Choose from my list"), Icons.library) { if (nav.downloadsPart) nav.downloadsPart = false else nav.pop() }
            Button(if (store.downloads.finding) tr("Looking for them…") else tr("Find my downloads")) { store.downloads.findMine() }
        }
        if (next.isNotEmpty()) {
            Txt(tr("Next in your list"), type.row, Modifier.padding(start = EDGE, end = EDGE, top = 30.dp, bottom = 10.dp))
            Column(Modifier.padding(horizontal = EDGE - 4.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(24.dp)).padding(vertical = 6.dp)) {
                for (p in next) key(p.title.key) { val t = p.title
                    val which = if (t.read) p.number?.let { tr("Chapter {1}", it) } ?: p.episode else place(p.season?.takeIf { it > 1 }, p.number) ?: p.episode?.takeIf { it != t.name }
                    Row(Modifier.fillMaxWidth().pressable(18.dp) { nav.push(Screen.DetailsOf(t)) }.padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(13.dp), Alignment.CenterVertically) {
                        Poster(t, 44.dp, 66.dp, radius = 8.dp)
                        Column(Modifier.weight(1f)) { Txt(t.name, type.label, maxLines = 2); Txt(which ?: tr("Film"), type.small, Modifier.padding(top = 2.dp), 1) }
                        RoundKey(Icons.download, tr("Download")) {
                            askDownload(store, nav, t, listOf((which ?: t.name) to listOf(Episode(p.episode, p.season, p.number, p.data, null, null, null))), which == null, p.art ?: t.poster, t.read)
                        }
                    }
                }
            }
        }
    }
}

/** A phone's Automatic downloads, up from the bottom. */
@Composable
internal fun BoxScope.AutoPanel(nav: Nav, slide: Modifier) {
    fun close() { if (nav.autoDownloads != null) { nav.autoDownloads = null; nav.closedSheet++ } }
    Panel(::close, slide, nav.autoDownloads != null) {
        MenuHead(null, tr("Automatic downloads"), null, Modifier.padding(horizontal = 24.dp), art = signArt(Icons.sparkle))
        AutoCard(Modifier.padding(horizontal = 24.dp), bare = true)
        Button(tr("Done"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { close() }
    }
}
