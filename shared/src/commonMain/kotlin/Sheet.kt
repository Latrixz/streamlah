package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp

/** A remote can't wander out of it; Back closes it. */
fun Modifier.keepsFocus() = focusProperties { onExit = { cancelFocusChange() } }.focusGroup()

val KeyEvent.isOk get() = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter

@Composable
fun BoxScope.SheetPanel(sheet: Sheet, nav: Nav, modifier: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val first = remember { FocusRequester() }
    // Opened by holding OK: letting go of it, and its repeats, choose nothing.
    val held = remember { booleanArrayOf(nav.okAt != null) }
    val last = remember { arrayOf(nav.okAt) }
    fun close() { nav.sheet = null; nav.closedSheet++ }
    store.platform.BackHandler(true) { close() }
    LaunchedEffect(sheet) { first.take() }
    // A page that finishes loading beneath it takes the focus for itself: it comes back here.
    var has by remember { mutableStateOf(false) }
    if (store.platform.keys) LaunchedEffect(sheet, has) { while (!has) { kotlinx.coroutines.delay(120); runCatching { first.requestFocus() } } }
    Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable(null, null) { close() }.focusProperties { canFocus = false })
    val line = @Composable { i: Int ->
        val (label, run) = sheet.actions[i]
        Row(
            Modifier.fillMaxWidth().then(if (i == sheet.chosen.coerceAtLeast(0)) Modifier.focusRequester(first) else Modifier).pressable(14.dp) { close(); run() }
                .background(Ink.line, RoundedCornerShape(14.dp)).padding(16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) { Txt(label, type.label, Modifier.weight(1f), 2); if (i == sheet.chosen) Icon(Icons.check, 16.dp, Ink.pandan) }
    }
    val wide = LocalWide.current
    Column(modifier.then(if (wide) Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(340.dp).background(Ink.raised).clearOfTop() else Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.8f).wrapContentHeight(Alignment.Bottom).background(Ink.raised, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).navigationBarsPadding()).padding(vertical = 24.dp).onPreviewKeyEvent { k ->
        if (!held[0] || !k.isOk) false
        // Repeats come many times a second: after a gap it is a press of its own.
        else if (k.type == KeyEventType.KeyDown && last[0]?.let { it.elapsedNow().inWholeMilliseconds > 900 } == true) { held[0] = false; false }
        else { last[0] = kotlin.time.TimeSource.Monotonic.markNow(); if (k.type == KeyEventType.KeyUp) held[0] = false; true }
    }.onFocusChanged { has = it.hasFocus }.keepsFocus(), Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        Txt(sheet.title, type.title, Modifier.padding(horizontal = 24.dp), maxLines = 3)
        sheet.note?.let { Txt(it, type.small, Modifier.padding(horizontal = 24.dp), 4) }
        Margins(60.dp, 60.dp) { LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), rememberLazyListState((sheet.chosen - 2).coerceAtLeast(0)), PaddingValues(24.dp, 10.dp, 24.dp, 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(sheet.actions.size) { line(it) }
        } }
    }
}

@Composable
fun ListingScreen(s: Screen.Listing, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 56.dp else 20.dp
    val cardW = cardWidth(); val grid = rememberAheadGrid()
    val across = Shapes.of(s.pager.items.firstOrNull()); val w = if (across) wideCard(cardW) else cardW; val tall = if (across) .5625f else 1.5f
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    LaunchedEffect(grid, s.pager) {
        snapshotFlow { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) to s.pager.items.size }.collect { (last, size) -> if (s.pager.failed == null && last >= size - 18) s.pager.next() }
    }
    if (store.platform.keys) LaunchedEffect(Unit) { if (s.opened == null || !back.take()) first.take() }
    Column(Modifier.fillMaxSize().background(Ink.base).clearOfTop().padding(top = 28.dp)) {
        PageName(said(s.name), nav, Modifier.padding(horizontal = edge)); Txt(s.from, type.small, Modifier.padding(start = edge, top = 4.dp, bottom = 8.dp))
        Margins(14.dp, 70.dp) { LazyVerticalGrid(
            GridCells.Adaptive(w), Modifier.weight(1f).fillMaxWidth(), grid, PaddingValues(edge, 10.dp, edge, 60.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            val items = s.pager.items
            items(items.size, key = { items[it].url }, contentType = { 0 }) { i ->
                val t = items[i]
                PosterCard(t, w, if (s.opened == t.key) Modifier.focusRequester(back) else if (i == 0) Modifier.focusRequester(first) else Modifier, tall = tall) { s.opened = t.key; nav.push(Screen.DetailsOf(t)) }
            }
            if (s.pager.more) items(7, contentType = { 1 }) { Bone(Modifier.size(w, w * tall), 10.dp) }
        } }
    }
}
