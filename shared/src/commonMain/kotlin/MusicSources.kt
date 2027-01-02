package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/*
 * Where Music plays from: a button at the top that says it (a computer's and a tablet's side bar lists them instead), its panel with the
 * person's own music and every source, and the sources put in order or hidden, on each of their devices.
 */

/** What Music shows now, and the way to its other places: lit while it is a source, so it is known at a glance that it isn't the person's own. */
@Composable
internal fun SourceButton(sources: List<MusicSource>, nav: Nav, modifier: Modifier = Modifier) {
    val m = LocalStore.current.music; val type = LocalType.current; val shape = RoundedCornerShape(21.dp)
    if (m.search.answers != null) return SearchWhere(nav, modifier)
    val own = m.shown == MusicStore.LIBRARY; val ink = if (own) Ink.ivory else Ink.pandan
    Row(modifier.pressable(21.dp) { openSources(nav) }.background(Ink.raised, shape).border(1.dp, if (own) Ink.ivory.copy(alpha = .16f) else Ink.pandan.copy(alpha = .55f), shape).heightIn(min = 42.dp).padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(if (own) MusicIcons.home else signOf(m.shown), 17.dp, ink)
        Txt(if (own) tr("Your music") else sources.firstOrNull { it.id == m.shown }?.name ?: m.names[m.shown] ?: tr("Music"), type.label.copy(fontSize = 14.sp, color = ink, fontWeight = FontWeight.Bold), Modifier.weight(1f, fill = false), maxLines = 1)
        Icon(Icons.down, 13.dp, Ink.mute)
    }
}
internal fun signOf(source: String) = if (source == RadioBrowser.ID) MusicIcons.radio else MusicIcons.note

/** The panel of them; [edit]: at once at putting them in order. */
internal fun openSources(nav: Nav, edit: Boolean = false) { nav.filters = FilterPanel({ emptyList() }, { slide, close -> SourcesPanel(nav, edit, slide, close) }) {} }

@Composable
private fun BoxScope.SourcesPanel(nav: Nav, edit: Boolean, slide: Modifier, close: () -> Unit) {
    val store = LocalStore.current; val m = store.music; val wide = LocalWide.current
    var editing by remember { mutableStateOf(edit) }
    store.platform.BackHandler(true) { if (editing && !edit) editing = false else close() }
    var all by remember { mutableStateOf<List<MusicSource>?>(null) }
    LaunchedEffect(m.saved.sources, store.servers) { all = m.every() }
    val first = remember { FocusRequester() }
    LaunchedEffect(editing, all != null) { if (all != null) first.take() }
    Drawer(close, slide, 420.dp, tall = .88f, fit = !wide) {
        val type = LocalType.current; val sources = all ?: emptyList()
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 14.dp, top = if (wide) 18.dp else 2.dp, bottom = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Txt(if (editing) tr("Your sources") else tr("Play from"), type.title, Modifier.weight(1f), 2)
            if (editing || sources.size > 1) Box(Modifier.pressable(14.dp) { if (editing && edit) close() else editing = !editing }.padding(horizontal = 10.dp, vertical = 8.dp)) { Txt(if (editing) tr("Done") else tr("Edit"), type.label.copy(color = Ink.pandan, fontWeight = FontWeight.Bold)) }
        }
        if (editing) EditSources(sources, first) else PlayFrom(sources, nav, first, close)
    }
}

/** The person's own music, on this device and others, and each source that isn't hidden. */
@Composable
private fun ColumnScope.PlayFrom(all: List<MusicSource>, nav: Nav, first: FocusRequester, close: () -> Unit) {
    val store = LocalStore.current; val m = store.music; val type = LocalType.current
    fun show(id: String) { if (m.search.answers != null) { m.query.edit { replace(0, length, "") }; m.clearSearch() }; m.shown = id; close() }
    fun list(id: String) { close(); nav.push(Screen.OwnMusic(id)) }
    val here = store.ownSongs.songs.size; val down = downloadedSongs(store).size; val sources = all.filter { it.id !in m.saved.sources.hidden }
    val chosen = m.shown.takeIf { s -> s == MusicStore.LIBRARY || sources.any { it.id == s } } ?: MusicStore.LIBRARY
    @Composable fun Said(text: String) = Txt(text, type.small.copy(color = Ink.mute, fontWeight = FontWeight.Bold), Modifier.padding(start = 10.dp, top = 14.dp, bottom = 7.dp))
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 18.dp)) {
        Said(tr("Yours"))
        MenuCard(listOfNotNull(
            MenuRow(tr("Your music"), MusicIcons.home, lit = chosen == MusicStore.LIBRARY, focus = first.takeIf { chosen == MusicStore.LIBRARY }) { show(MusicStore.LIBRARY) },
            if (here > 0) MenuRow(tr("On device"), Icons.folder, value = grouped(here)) { list(ON_DEVICE) } else null,
            if (down > 0) MenuRow(tr("Downloaded"), Icons.download, value = grouped(down)) { list(DOWNLOADED) } else null,
        ) + store.ownSongs.elsewhere.map { x -> MenuRow(tr("On {1}", store.nearby.nameOf(x.device)), Icons.phone, value = grouped(x.songs.size)) { list(OF_DEVICE + x.device) } })
        if (sources.isNotEmpty()) {
            Said(tr("From the internet"))
            MenuCard(sources.map { s -> MenuRow(s.name, signOf(s.id), lit = chosen == s.id, focus = first.takeIf { chosen == s.id }) { show(s.id) } })
        }
        Spacer(Modifier.height(12.dp))
        MenuCard(listOf(MenuRow(tr("Add a source"), Icons.plus) { close(); nav.push(Screen.Extensions(Kind.Music)) }))
    }
}

/** Every source in the person's order: moved by its handle (or held), shown or hidden by its switch. */
@Composable
private fun ColumnScope.EditSources(all: List<MusicSource>, first: FocusRequester) {
    val store = LocalStore.current; val m = store.music; val type = LocalType.current; val hidden = m.saved.sources.hidden
    val by = remember(all) { all.associateBy { it.id } }; val order = all.map { it.id }
    Txt(tr("The first ones come first in search, and songs play from them where they can. Drag to put them in order; a hidden source isn't searched."), type.body.copy(color = Ink.mute), Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp), 6)
    if (store.platform.isTv) Txt(tr("Press OK on a handle, move it with Up and Down, and press OK again"), type.small.copy(color = Ink.mute), Modifier.padding(start = 24.dp, end = 24.dp, bottom = 10.dp), 3)
    val grid = rememberLazyGridState()
    BoxWithConstraints(Modifier.weight(1f, fill = false).padding(horizontal = 16.dp)) {
        val a = rememberGridArranging(grid, 1, maxWidth, 0.dp, 0.dp, { order }) { got -> if (got != order) m.arrangeSources(order = got) }
        // Let go, it is kept.
        LaunchedEffect(a.order, a.dragging) { if (a.moving != null && !a.dragging) { delay(400); if (a.order != order) m.arrangeSources(order = a.order.toList()) } }
        LazyVerticalGrid(GridCells.Fixed(1), Modifier.fillMaxWidth(), grid, contentPadding = PaddingValues(top = 6.dp, bottom = 22.dp)) {
            itemsIndexed(a.shown(order) { it }, key = { _, k -> k }) { i, k ->
                val s = by[k] ?: return@itemsIndexed; val on = k !in hidden; val me = a.moving == k; val shape = RoundedCornerShape(16.dp)
                Box(arranged(a, k, order)) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).background(if (me) Ink.raised else Ink.lineAt(.45f), shape).then(if (me) Modifier.border(1.5.dp, Ink.pandan, shape) else Modifier).padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.then(if (i == 0) Modifier.focusRequester(first) else Modifier).pressable(14.dp) { if (me) a.done() else { a.done(); a.hold(k) } }.semantics { contentDescription = tr("Move {1}", s.name) }.pointerInput(k) {
                            detectDragGestures({ a.hold(k); a.dragStart(k) }, { a.dragEnd() }, { a.dragEnd() }) { ch, d -> ch.consume(); a.dragAt += d; a.follow(); if (!a.pushing && a.edge() != 0f) a.pushing = true }
                        }.size(46.dp), Alignment.Center) { Icon(MusicIcons.grip, 19.dp, if (me) Ink.pandan else Ink.mute) }
                        // Its place among those shown.
                        val place = a.shown(order) { it }.filter { it !in hidden }.indexOf(k) + 1
                        Txt(if (on) "$place" else "", type.label.copy(color = Ink.pandan, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.width(24.dp), 1)
                        Row(Modifier.weight(1f).pressable(14.dp) { m.arrangeSources(hidden = if (on) hidden + k else hidden - k) }.semantics { stateDescription = if (on) tr("On") else tr("Off") }.heightIn(min = 50.dp).padding(horizontal = 8.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Txt(s.name, type.label.copy(color = if (on) Ink.ivory else Ink.mute, fontWeight = FontWeight.SemiBold), maxLines = 2)
                                if (s.catalogue) Txt(tr("Its songs play from your other sources"), type.small.copy(color = Ink.mute), maxLines = 2)
                            }
                            Toggle(on)
                        }
                    }
                    ArrangeArrows(a, k)
                }
            }
        }
    }
}
