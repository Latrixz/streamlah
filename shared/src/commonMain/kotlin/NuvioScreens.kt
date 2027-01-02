package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp

/** A Nuvio collection's folder: with one search, its titles as a page of them; with more, a row of each. */
fun Nav.openFolder(store: Store, f: NuvioFolder) {
    val asks = f.asks.filter(store::canAsk)
    if (asks.isEmpty()) return
    if (asks.size == 1) { val a = asks[0]; push(Screen.Listing(f.name, a.from(store.saved.addons), Pager(store.scope, null) { n -> store.nuvioPage(a, n) })); return }
    push(Screen.Folder(f, asks.map { a -> FolderRow(a.name.ifEmpty { f.name }, a.from(store.saved.addons), Pager(store.scope, null) { n -> store.nuvioPage(a, n) }) }))
}
@Immutable class FolderRow(val name: String, val from: String, val pager: Pager)

/** The collection's rows in Explore: a card for each folder, as wide or tall as its cover is; one opens its folder. [afterFirst]: what comes between its first row and the next. */
fun androidx.compose.foundation.lazy.LazyListScope.nuvioRows(rows: List<NuvioRow>, nav: Nav, store: Store, cardW: androidx.compose.ui.unit.Dp, edge: androidx.compose.ui.unit.Dp, start: FocusRequester, back: FocusRequester, afterFirst: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {}) {
    for (i in rows.indices) {
        item(key = "nuvio:$i:" + rows[i].id, contentType = 0) {
            // As wide or tall as the file says its covers are: laid out so from the first frame, before a picture has come.
            val r = rows[i]; val cards = remember(r) { r.folders.map { f -> f.cover?.let { Shapes.wide[it] = f.wide }; f.card() } }
            // Held, a folder has nothing to keep: it isn't a title.
            TitleRow(r.name, cards, cardW, edge, {}, if (i == 0) start else null, null, nav.opened to back, onLong = {}) { t ->
                nav.opened = r.name + t.key; r.folders.firstOrNull { it.id == t.url }?.let { nav.openFolder(store, it) }
            }
        }
        if (i == 0) afterFirst()
    }
}

@Composable
fun NuvioFolderScreen(s: Screen.Folder, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 56.dp else 20.dp; val cardW = cardWidth(true)
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    val list = rememberAheadState()
    // A row that brought nothing goes, once it has said so; one that failed says why.
    val shown = s.rows.withIndex().filter { (_, r) -> r.pager.items.isNotEmpty() || r.pager.more && r.pager.failed == null }
    val lead = shown.indexOfFirst { it.value.pager.items.isNotEmpty() }
    if (store.platform.keys) LaunchedEffect(lead >= 0) { if (lead >= 0 && (s.opened == null || !back.take())) first.take() }
    Column(Modifier.fillMaxSize().ground().clearOfTop().padding(top = 28.dp)) {
        PageName(said(s.folder.name), nav, Modifier.padding(horizontal = edge))
        Txt(s.rows.map { it.from }.distinct().joinToString(" · "), type.small, Modifier.padding(start = edge, top = 4.dp, bottom = 8.dp))
        LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(list), list, contentPadding = PaddingValues(top = 14.dp, bottom = 80.dp)) {
            items(shown.size, key = { shown[it].index }, contentType = { 0 }) { i ->
                val r = shown[i].value
                TitleRow(r.name, r.pager.items, cardW, edge, {}, if (i == lead) first else null, null, s.opened to back, r.pager, onAll = { nav.push(Screen.Listing(r.name, s.folder.name, r.pager)) }) { t -> s.opened = r.name + t.key; nav.push(Screen.DetailsOf(t)) }
            }
            if (shown.isEmpty()) item(key = "none") {
                val bad = s.rows.firstOrNull { it.pager.failed != null }?.pager; val why = bad?.failed; val at = Modifier.padding(horizontal = edge, vertical = 20.dp)
                if (why != null) NotReached(why, bad.blocked, nav, at) { s.rows.forEach { if (it.pager.failed != null) it.pager.next() } } else Txt(tr("Nothing found"), type.small, at, maxLines = 4)
            }
        }
    }
}

/** What an imported collection brought, said once it is in. */
fun nuvioSaid(store: Store, rows: List<NuvioRow>): String {
    val shown = store.nuvioShown(rows)
    val said = mutableListOf(tr("{1} rows and {2} folders are in Explore now, among films and shows.", shown.size, shown.folders()))
    if (!store.explore.hasKey) said += tr("Films and shows need a TMDB key: add one in Settings, under Services and keys")
    val wanting = store.nuvioWanting(rows)
    if (wanting > 0) said += tr("{1} folders need a Stremio add-on that isn't installed here, such as AIOMetadata: they show once it is.", wanting)
    return said.joinToString("\n\n")
}
