package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable

/** A list of the person's own, besides My list. */
@Serializable @Immutable data class OwnList(val id: String, val name: String, val items: List<Title> = emptyList()) { val label get() = name.ifBlank { tr("New collection") } }

/** A collection to name: a new one (holding [title] if there is one), or [id] renamed. */
@Immutable data class Naming(val id: String? = null, val title: Title? = null)

/** Beside the page, or up from the bottom of a phone; Back closes it. */
@Composable
private fun BoxScope.Panel(close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val store = LocalStore.current; val wide = LocalWide.current
    store.platform.BackHandler(true, close)
    Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable(null, null) { close() }.focusProperties { canFocus = false })
    Column(
        (if (wide) Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(360.dp).background(Ink.raised).clearOfTop()
        else Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.85f).wrapContentHeight(Alignment.Bottom).background(Ink.raised, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).navigationBarsPadding().imePadding())
            .clickable(null, null) {}.focusProperties { canFocus = false }.padding(vertical = 24.dp).keepsFocus(),
        Arrangement.spacedBy(10.dp, Alignment.CenterVertically), content = content,
    )
}

/** Where a title goes: My list, the person's own collections, or a new one. Each line is in or out at once. */
@Composable
fun BoxScope.SaveToPanel(t: Title, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    fun close() { nav.saveTo = null; nav.closedSheet++ }
    val first = remember { FocusRequester() }
    // One press saves, as My list always did: where it goes by itself is ticked, and can be unticked for a collection alone.
    LaunchedEffect(Unit) { if (!store.kept(t)) store.toggleSaved(t); first.take() }
    val name = remember { TextFieldState() }
    fun create() { val n = name.text.toString().trim(); if (n.isNotEmpty()) { store.newCollection(n, t); name.clearText() } }
    Panel(::close) {
        Txt(tr("Save to"), type.title, Modifier.padding(horizontal = 24.dp))
        Margins(60.dp, 60.dp) { LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), contentPadding = PaddingValues(24.dp, 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // My list goes by what a title is: under Movies, Series, Anime or Live by itself.
            val kind = kinds.firstOrNull { t.type in it.second }
            item(key = " mine") { Choice(kind?.let { tr(it.first) } ?: tr("My list"), kind?.let { k -> store.saved.library.count { it.type in k.second } } ?: store.saved.library.size, store.isSaved(t), Modifier.focusRequester(first), if (kind != null) tr("Automatic") else null) { store.toggleSaved(t) } }
            items(store.saved.collections, key = { it.id }) { c -> Choice(c.label, c.items.size, c.items.any { it.key == t.key }) { store.toggleIn(c.id, t) } }
        } }
        Row(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Field(name, tr("New collection"), Modifier.weight(1f), ImeAction.Done, ground = Ink.line) { create() }
            Button("", Icons.plus, Look.Primary) { create() }
        }
        Button(tr("Done"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { close() }
    }
}

@Composable
private fun Choice(name: String, count: Int, on: Boolean, modifier: Modifier = Modifier, note: String? = null, onClick: () -> Unit) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).background(Ink.line, RoundedCornerShape(14.dp)).padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Txt(name, type.label, maxLines = 2); Txt(listOfNotNull(note, counted(count, "title")).joinToString("  ·  "), type.small, Modifier.padding(top = 2.dp)) }
        Box(Modifier.size(24.dp).then(if (on) Modifier.background(Ink.pandan, RoundedCornerShape(7.dp)) else Modifier.border(2.dp, Ink.mute, RoundedCornerShape(7.dp))), Alignment.Center) { if (on) Icon(Icons.check, 15.dp, Ink.on) }
    }
}

/** A name for a new collection, or a new name for one. */
@Composable
fun BoxScope.NamePanel(n: Naming, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    val old = n.id?.let { id -> store.saved.collections.firstOrNull { it.id == id } }
    fun close() { nav.naming = null; nav.closedSheet++ }
    val name = remember { TextFieldState().apply { old?.let { setTextAndPlaceCursorAtEnd(it.name) } } }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.take() }
    fun done() {
        val s = name.text.toString().trim(); if (s.isEmpty()) return
        if (old != null) store.renameCollection(old.id, s) else nav.shelf = store.newCollection(s, n.title)
        close()
    }
    Panel(::close) {
        Txt(if (old != null) tr("Rename") else tr("New collection"), type.title, Modifier.padding(horizontal = 24.dp))
        Field(name, tr("Collection name"), Modifier.padding(horizontal = 24.dp).fillMaxWidth().focusRequester(field), ImeAction.Done, ground = Ink.line) { done() }
        Button(tr("Save"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { done() }
    }
}
