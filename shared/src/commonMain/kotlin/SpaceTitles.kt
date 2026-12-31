package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** The profile's saved titles while its private space is open: all of them, and by kind and collection, for [BringInPanel]. */
internal class OutsideTitles(val titles: List<Title>, val groups: List<Pair<String, List<Title>>>)

/** What is saved outside the open space, the newest first; its kinds, then its collections. Null with no space open. */
internal fun outsideTitles(store: Store): OutsideTitles? {
    val sp = store.space ?: return null
    val all = (sp.outside.library + sp.outside.collections.flatMap { it.items }).distinctBy { it.key }
    // Their sources are the profile's, not the space's.
    val from = HashMap<String, Source>(); for (i in sp.outsideKit.installed) for (s in i.sources) from[s.id] = s
    val by = all.groupBy { store.prefs.mediaOfTitleAlways(it, from[it.source] ?: store.source(it.source)) }
    return OutsideTitles(all, Media.entries.mapNotNull { m -> by[m]?.let { m.label to it } } + sp.outside.collections.filter { it.items.isNotEmpty() }.map { it.label to it.items })
}

/**
 * Titles chosen from the library to go into the open private space (Discord, Silent Monarch: moved in by hand, or whole categories):
 * a kind or a collection ticked is all of its titles. Only from inside the space, so nothing outside tells there is one.
 */
@Composable
fun BoxScope.BringInPanel(nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    fun close() { if (nav.bringingIn != null) { nav.bringingIn = null; nav.closedSheet++ } }
    val open = store.space
    // Locked with it open: gone with the space.
    LaunchedEffect(open == null) { if (open == null) close() }
    val there = remember(open?.outside) { outsideTitles(store) } ?: return
    var picked by remember { mutableStateOf(emptySet<String>()) }
    val query = rememberTextFieldState(); val q = query.text.toString().trim()
    val shown = remember(q, there) { if (q.isEmpty()) there.titles else there.titles.filter { it.name.contains(q, ignoreCase = true) } }
    val chosen = remember(picked, there) { there.titles.filter { it.key in picked } }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    Panel(::close, slide, nav.bringingIn != null) {
        MenuHead(null, tr("Choose titles to move in"), null, Modifier.padding(horizontal = 24.dp), signArt(Icons.lock, Hue.violet))
        Txt(tr("From your library into this space: they're taken out of the library"), type.small, Modifier.padding(horizontal = 24.dp), 4)
        if (there.titles.isEmpty()) Txt(tr("Your library is empty"), type.body, Modifier.padding(horizontal = 24.dp), 3)
        else {
            Field(query, tr("Search your library"), Modifier.padding(horizontal = 24.dp).fillMaxWidth(), ImeAction.Search, ground = Ink.line, onClear = { query.clearText() }) { }
            val barred = rememberLazyListState()
            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(24.dp, 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (q.isEmpty()) item(key = " groups") { MenuCard(there.groups.mapIndexed { i, (name, some) ->
                    val whole = some.all { it.key in picked }
                    MenuRow(name, note = counted(some.size, "title"), tick = whole, focus = first.takeIf { i == 0 }) { val keys = some.mapTo(HashSet()) { it.key }; picked = if (whole) picked - keys else picked + keys }
                }, Modifier.padding(bottom = 6.dp)) }
                items(shown, key = { it.key }) { t -> PickRow(t, t.key in picked, if (q.isNotEmpty() && t === shown[0]) Modifier.focusRequester(first) else Modifier) { picked = if (t.key in picked) picked - t.key else picked + t.key } }
                if (shown.isEmpty()) item(key = " none") { Txt(tr("Nothing found"), type.body) }
            }
        }
        Button(if (chosen.isEmpty()) tr("Move in") else tr("Move {1} in", counted(chosen.size, "title")), Icons.lock, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth(), enabled = chosen.isNotEmpty()) {
            store.scope.launch { store.bringIn(chosen) }; close()
        }
    }
}
