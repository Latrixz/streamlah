package com.streamlah

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Home's My list row (Akshay Sungat, Telegram 3273 to 3296: good titles saved and forgotten): what is saved and not watched yet, one row
 * however many collections there are, their names over it to choose one. Shown, hidden and moved in Settings › Appearance › Home rows.
 */

/** How many titles the row has; the rest are in Library (View more). */
const val SHELF_ROW = 20

/** Home's My list row: the [collections] with something in them for it, the one [chosen] (null: All) and its [titles]. */
@Immutable class HomeShelf(val collections: List<OwnList>, val chosen: OwnList?, val titles: List<Title>) {
    /** Which it shows, as kept in [Orders.homeShelf]. */
    val id get() = chosen?.id.orEmpty()
}

/**
 * What of category [media] is saved and still waits: not begun ([watching]: what Home's Keep watching has, a tracker's too), nor watched.
 * All is as the Library's: My list and the collections, but those hidden from All, which aren't offered here either. [want]: the
 * collection chosen; All where it is gone or has nothing that waits. Null where nothing does.
 */
fun Store.homeShelf(media: Media, want: String, watching: Set<String>): HomeShelf? {
    val known = HashMap<String, Boolean>()
    // The cheap questions first; asked of a title once, though it is in several collections.
    fun waits(t: Title) = known.getOrPut(t.key) { t.key !in watching && opensHere(t) && progress(t) == null && marks(t).values.none { it >= 1f } && mediaOf(t) == media && !watchedMarks.has(t) }
    fun List<Title>.row() = asSequence().filter(::waits).take(SHELF_ROW).toList()
    val all = outOfHidden(libraryAll(this), saved.collections).row()
    if (all.isEmpty()) return null
    val some = saved.collections.filter { c -> !c.hidden && !c.away && c.items.any(::waits) }
    val chosen = some.firstOrNull { it.id == want }
    return HomeShelf(some, chosen, chosen?.items?.row() ?: all)
}

/** [homeShelf] for Home, again as what it is made of changes; null where the row is hidden or has nothing. */
@Composable
fun rememberHomeShelf(nav: Nav, media: Media, watching: List<Pair<Progress, *>>): HomeShelf? {
    val store = LocalStore.current; val p = store.prefs; val s = store.saved
    if (!p.orders.homeMine) return null
    // A private space's choice stays in it: its collections' ids aren't the profile's.
    val want = if (store.space != null) nav.spaceShelf else p.orders.homeShelf
    return remember(s.library, s.collections, s.history, s.marks, store.watchedMarks, media, p.placed, p.categories, want, watching) { store.homeShelf(media, want, watching.mapTo(HashSet()) { it.first.title.key }) }
}

/** A collection chosen for the row ("": All): kept for the next time. */
fun Nav.chooseShelf(store: Store, id: String) {
    if (store.space != null) spaceShelf = id else if (store.prefs.orders.homeShelf != id) store.setPrefs { it.copy(orders = it.orders.copy(homeShelf = id)) }
}

/** View more: the Library on what the row shows, all of it: the collection chosen, else its category's. */
fun Nav.openShelf(store: Store, media: Media, row: HomeShelf) {
    // The Library opens on the category's own when that changed since: not over what is asked for here.
    libraryFor = media
    shelf = row.chosen?.id ?: if (store.prefs.categories) "media:" + media.name else null
    downloadsPart = false; stack.clear(); tab = Tab.Library
}

/**
 * The collections' names over the row, All first, sliding along where they don't fit. With a remote, Down from what is above goes
 * past them to the [cards]; Up from the cards comes to the one chosen, and Left and Right show each. Nothing without collections.
 */
@Composable
fun ShelfChips(row: HomeShelf, edge: Dp, cards: FocusRequester, /** Along at once: Streamlah TV's. */ snapped: Boolean = false, pick: (String) -> Unit) {
    if (row.collections.isEmpty()) return
    val store = LocalStore.current; val type = LocalType.current
    val names = listOf("" to tr("All")) + row.collections.map { it.id to it.label }
    val at = names.indexOfFirst { it.first == row.id }.coerceAtLeast(0)
    val along = rememberLazyListState(at); val lit = remember { FocusRequester() }
    Margins(edge, edge, snapped) {
        LazyRow(Modifier.fillMaxWidth().padding(bottom = 10.dp).mouseDrags(along).focusProperties { onEnter = { if (requestedFocusDirection == FocusDirection.Down) cards.requestFocus() else lit.requestFocus() } }.focusGroup().testTag("shelfChips"),
            along, contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(names.size, key = { names[it].first }, contentType = { 0 }) { i ->
                val (id, name) = names[i]; val on = i == at; val shape = RoundedCornerShape(17.dp)
                val turn = if (store.light) snap<Color>() else tween(220)
                val ground by animateColorAsState(if (on) Ink.pandan else Ink.raised, turn); val word by animateColorAsState(if (on) Ink.on else Ink.mute, turn)
                Box((if (on) Modifier.focusRequester(lit) else Modifier).semantics { selected = on }.pressable(17.dp, onFocus = { if (store.platform.keyed) pick(id) }) { pick(id) }.height(34.dp)
                    .background(ground, shape).border(1.dp, if (on) Color.Transparent else Ink.line, shape).padding(horizontal = 14.dp), Alignment.Center) {
                    Txt(name, type.small.copy(color = word, fontWeight = FontWeight.SemiBold), Modifier.widthIn(max = 220.dp), maxLines = 1)
                }
            }
        }
    }
}
