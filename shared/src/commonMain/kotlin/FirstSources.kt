package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable

/*
 * The sources whose streams play first, in the person's order, and which file goes first (Sandeep on Discord: the largest files at
 * the top, the sources chosen before the others, and remembered). Settings, Player, Streams; what plays goes by it ([Wanted],
 * [ranked]), as does the order Which stream? opens in ([StreamOrder.Mine]). Nothing chosen: as it was.
 */

/** A source put first: [id] tells it from another of the same name; [name] as it is shown, also where it isn't installed. */
@Serializable @Immutable data class FirstSource(val id: String, val name: String)

/** Which file goes first, of those within the quality set. */
enum class FileSize { Auto, Largest, Smallest;
    val label get() = when (this) { Auto -> tr("Automatic"); Largest -> tr("Largest"); Smallest -> tr("Smallest") } }

/** What a source put first is. */
enum class FirstKind { Extension, Addon, Scraper, Server;
    val label get() = when (this) { Extension -> tr("Extensions"); Addon -> "Stremio"; Scraper -> "Nuvio"; Server -> tr("Servers") }
    val one get() = when (this) { Extension -> tr("Extension"); Addon -> tr("Stremio add-on"); Scraper -> tr("Nuvio scraper"); Server -> tr("Server") } }

/** One that can be put first: [plays], how often it has played here. */
@Immutable class FirstOffer(val source: FirstSource, val kind: FirstKind, val lang: String?, val logo: String?, val plays: Int)

/** Before the ids of add-ons and servers; a scraper's begins "N:" ([Store.scraperKey]), an extension's source is by its own ([Source.id]). */
const val ADDON_KEY = "A:"
const val SERVER_KEY = "from:"
/** An add-on by its manifest's id and name, never by its address: that may have a debrid service's key in it, and changes when it is set up again. */
fun addonKey(a: Addon) = ADDON_KEY + a.id.ifEmpty { a.name } + "|" + a.name
/** What an extension says its stream comes from (Vidcloud): known by its name alone. */
fun streamServerKey(from: String) = SERVER_KEY + from.trim()
fun firstKind(id: String) = when { id.startsWith("N:") -> FirstKind.Scraper; id.startsWith(ADDON_KEY) -> FirstKind.Addon; id.startsWith(SERVER_KEY) -> FirstKind.Server; else -> FirstKind.Extension }

/** These streams as [id]'s. */
internal fun AddonStreams.by(id: String) = AddonStreams(links.map { it.copy(by = id) }, torrents.map { it.copy(by = id) }, subtitles, errors, tubes)

/** What the person set of what plays first; null where they set nothing. The file's size isn't gone by on mobile data: a film of 40 GB would begin by itself. */
fun wantedOf(p: Prefs, platform: Platform): Wanted? =
    Wanted(p.playFirst, p.playLast, p.orders.first, if (p.orders.fileSize != FileSize.Auto && platform.metered) FileSize.Auto else p.orders.fileSize).takeIf { !it.none }

/** How many of the sources put first the page of Settings shows; the rest are on a page of their own. */
const val FIRST_SHOWN = 5
private val ROW = 54.dp; private val GAP = 6.dp

private fun Store.arrangeFirst(order: List<String>) = setPrefs { p ->
    val by = p.orders.first.associateBy { it.id }
    // Those not in [order] (past the first few) keep their places after it.
    p.copy(orders = p.orders.copy(first = order.mapNotNull { by[it] } + p.orders.first.filter { it.id !in order }))
}
private fun Store.dropFirst(id: String) = setPrefs { p -> p.copy(orders = p.orders.copy(first = p.orders.first.filter { it.id != id })) }

/** Settings' card: the first of them, to arrange and take out, the way to the rest, and to add one. [name] is what Settings' search finds. */
fun LazyListScope.firstSources(name: String, nav: Nav) = item(name, SettingRow) {
    val store = LocalStore.current; val type = LocalType.current; val all = store.prefs.orders.first
    val shape = LocalEnd.current?.shape ?: RoundedCornerShape(18.dp)
    Column(Modifier.foundHere(name, shape).fillMaxWidth().background(Ink.raised, shape).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 10.dp).focusGroup()) {
        Column(Modifier.padding(horizontal = 4.dp)) {
            Txt(name, settingName(type), maxLines = 2)
            Txt(tr("The first that has the title plays. The rest are still used after them"), settingNote(type), Modifier.padding(top = 3.dp), 4)
        }
        val shown = all.take(FIRST_SHOWN); var done by remember { mutableStateOf<(() -> Unit)?>(null) }
        if (shown.isNotEmpty()) FirstList(shown, rememberLazyGridState(), Modifier.height(ROW * shown.size + GAP * (shown.size - 1) + 24.dp), scrolls = false) { done = it }
        else Spacer(Modifier.height(10.dp))
        if (all.size > shown.size) Row(Modifier.fillMaxWidth().pressable(12.dp) { nav.push(Screen.FirstSources) }.heightIn(min = 48.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Txt(tr("+{1} more", all.size - shown.size), type.label, Modifier.weight(1f)); Icon(Icons.forward, 16.dp, Ink.mute)
        }
        // While one is held, the way to put it down is where adding one was.
        Row(Modifier.fillMaxWidth().pressable(12.dp) { done?.invoke() ?: nav.push(Screen.AddSources()) }.heightIn(min = 48.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon(if (done != null) Icons.check else Icons.plus, 18.dp, Ink.pandan); Txt(if (done != null) tr("Done") else tr("Add a source"), type.label.copy(color = Ink.pandan), Modifier.weight(1f), 2)
        }
    }
}

/** The sources put first, one under another: held (or pressed) one lifts and is put where it goes, as Next to watch is; the cross takes it out. */
@Composable
private fun FirstList(sources: List<FirstSource>, grid: LazyGridState, modifier: Modifier, scrolls: Boolean, edge: Dp = 0.dp, first: FocusRequester? = null, /** How to be done arranging, while one is held: the page's Done. */ held: (done: (() -> Unit)?) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val w = maxWidth - edge * 2
        val arr = rememberGridArranging(grid, 1, w, 0.dp, GAP, { sources.map { it.id } }) { store.arrangeFirst(it) }
        val shown = arr.shown(sources) { it.id }
        LaunchedEffect(arr.moving != null) { held(if (arr.moving != null) arr::done else null) }
        LazyVerticalGrid(GridCells.Fixed(1), Modifier.fillMaxSize().then(if (scrolls) Modifier.scrollBar(grid) else Modifier).focusGroup(), grid, userScrollEnabled = scrolls,
            contentPadding = PaddingValues(edge, 12.dp, edge, if (scrolls) 100.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(GAP)) {
            gridItemsIndexed(shown, key = { _, x -> x.id }) { i, x ->
                val me = x.id == arr.moving
                Box(arranged(arr, x.id, Unit).width(w)) {
                    Row(Modifier.fillMaxWidth().background(if (scrolls) Ink.raised else Ink.base, RoundedCornerShape(12.dp)).then(if (me) Modifier.border(2.dp, Ink.pandan, RoundedCornerShape(12.dp)) else Modifier).height(ROW), verticalAlignment = Alignment.CenterVertically) {
                        Row((if (i == 0 && first != null) Modifier.focusRequester(first) else Modifier).weight(1f).fillMaxHeight().pressable(12.dp, onLong = { arr.hold(x.id) }) { if (me) arr.done() else if (arr.moving != null) arr.moving = x.id else arr.hold(x.id) }
                            .padding(start = 12.dp, end = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Place(i + 1)
                            Column(Modifier.weight(1f)) { Txt(x.name, type.label); if (scrolls) Txt(firstKind(x.id).one, type.small, Modifier.padding(top = 1.dp)) }
                            if (!me) Grip()
                        }
                        if (arr.moving == null) Box(Modifier.semantics { contentDescription = tr("Remove {1}", x.name) }.pressable(20.dp) { store.dropFirst(x.id) }.size(44.dp), Alignment.Center) { Icon(Icons.close, 14.dp, Ink.mute) }
                    }
                    ArrangeArrows(arr, x.id)
                }
            }
        }
    }
}

/** Two short lines: it can be taken and moved. */
@Composable
private fun Grip() = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { repeat(2) { Box(Modifier.size(16.dp, 2.dp).background(Ink.mute, CircleShape)) } }

/** Its place in the order, in the accent. */
@Composable
private fun Place(n: Int) = Box(Modifier.heightIn(min = 26.dp).widthIn(min = 26.dp).background(Ink.pandan, CircleShape).padding(horizontal = 6.dp), Alignment.Center) {
    Txt(n.toString(), LocalType.current.small.copy(color = Ink.on, fontWeight = FontWeight.Black))
}

/** All the sources put first, where they are more than Settings' card shows. */
@Composable
fun FirstSourcesScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val edge = if (wide) 56.dp else 20.dp
    val all = store.prefs.orders.first; val first = remember { FocusRequester() }; var done by remember { mutableStateOf<(() -> Unit)?>(null) }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            BackKey(nav)
            Column(Modifier.weight(1f)) { Txt(tr("Sources to play first"), type.title, maxLines = 2); Txt(tr("Drag it into place, or use the arrows"), type.small, Modifier.padding(top = 3.dp), 2) }
            done?.let { Button(tr("Done"), Icons.check, Look.Primary) { it() } } ?: Button(if (wide) tr("Add a source") else tr("Add"), Icons.plus) { nav.push(Screen.AddSources()) }
        }
        FirstList(all, rememberLazyGridState(), Modifier.weight(1f).widthIn(max = 780.dp + edge * 2), scrolls = true, edge = edge, first = first) { done = it }
    }
}

/** Every source there is, those that play here most first, to tick the ones that play first: hundreds, so searched and by kind. */
@Composable
fun AddSourcesScreen(s: Screen.AddSources, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val edge = if (wide) 56.dp else 20.dp
    val first = remember { FocusRequester() }
    val offers by produceState<List<FirstOffer>?>(null, store.sources.size, store.saved.nuvio, store.saved.addons) { value = store.firstOffers() }
    val chosen = store.prefs.orders.first; val place = remember(chosen) { chosen.withIndex().associate { it.value.id to it.index + 1 } }
    fun turn(x: FirstOffer) { if (x.source.id in place) store.dropFirst(x.source.id) else store.setPrefs { p -> p.copy(orders = p.orders.copy(first = p.orders.first + x.source)) } }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val typed = s.typed.text.toString().trim()
    val all = offers.orEmpty()
    val kinds = remember(all) { FirstKind.entries.filter { k -> all.any { it.kind == k } } }
    val here = remember(all, s.kind, typed) { all.filter { (s.kind == null || it.kind == s.kind) && (typed.isEmpty() || it.source.name.contains(typed, true)) } }
    val most = remember(here, typed) { if (typed.isNotEmpty() || here.size <= 8) emptyList() else here.filter { it.plays > 0 }.sortedByDescending { it.plays }.take(6) }
    val rest = remember(here, most) { here - most.toSet() }
    val grid = rememberLazyGridState()
    LaunchedEffect(s.kind, typed) { grid.scrollToItem(0) }
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            BackKey(nav); Txt(tr("Add a source"), type.title, Modifier.weight(1f), 2)
            Txt(tr("{1} chosen", chosen.size), type.small)
        }
        val field = @Composable { m: Modifier -> Field(s.typed, tr("Find a source"), m.focusRequester(first), icon = Icons.search, onClear = { s.typed.clearText() }) {} }
        val pill = @Composable { m: Modifier -> if (kinds.size > 1) SwitchLine(listOf(tr("All")) + kinds.map { it.label }, kinds.indexOf(s.kind) + 1, m) { s.kind = kinds.getOrNull(it - 1) } }
        if (wide) Row(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { field(Modifier.width(280.dp)); pill(Modifier.weight(1f)) }
        else Column(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.spacedBy(10.dp)) { field(Modifier.fillMaxWidth()); pill(Modifier.fillMaxWidth()) }
        if (offers == null) { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Busy() }; return@Column }
        if (here.isEmpty()) { Txt(tr("Nothing found"), type.body, Modifier.padding(horizontal = edge, vertical = 24.dp)); return@Column }
        Margins(70.dp, 90.dp) { LazyVerticalGrid(GridCells.Fixed(if (wide) 2 else 1), Modifier.weight(1f).fillMaxWidth().scrollBar(grid).focusGroup(), grid, contentPadding = PaddingValues(edge, 8.dp, edge, 40.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            fun over(text: String) = item(text, { GridItemSpan(maxLineSpan) }, "over") { Txt(text, type.small.copy(fontWeight = FontWeight.Bold), Modifier.padding(start = 4.dp, top = 12.dp), 2) }
            if (most.isNotEmpty()) { over(tr("You play from these most")); gridItems(most, { it.source.id }, contentType = { "row" }) { OfferRow(it, place[it.source.id]) { turn(it) } }; over(tr("A to Z")) }
            gridItems(rest, { it.source.id }, contentType = { "row" }) { OfferRow(it, place[it.source.id]) { turn(it) } }
        } }
        if (!wide) Box(Modifier.fillMaxWidth().background(Ink.base).padding(start = edge, end = edge, top = 10.dp, bottom = 20.dp)) { Button(tr("Done"), Icons.check, Look.Primary, Modifier.fillMaxWidth()) { nav.pop() } }
    }
}

/** One to tick; [place], where it is in the order, once it is. */
@Composable
private fun OfferRow(x: FirstOffer, place: Int?, onClick: () -> Unit) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).background(Ink.raised, RoundedCornerShape(14.dp)).heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Logo(x.logo, x.source.name, 34.dp)
        Column(Modifier.weight(1f)) {
            Txt(x.source.name, type.label)
            Txt(listOfNotNull(x.kind.one, x.lang?.substringBefore('-')?.lowercase()?.takeIf { it.isNotEmpty() && it != "all" }?.let(::languageName)).joinToString("  ·  "), type.small, Modifier.padding(top = 1.dp))
        }
        if (place != null) Place(place) else Box(Modifier.size(24.dp).border(2.dp, Ink.mute, CircleShape))
    }
}
