package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* Music's search as a page: the person's own, the best match, then songs, artists and albums of every source together ([FoundOnce]). */

/** Where [o] plays from: a file that is here, else the source the person picked for it, else the first of theirs that has it. */
internal fun MusicStore.placeOf(o: OneSong, store: Store): Song = o.at.firstOrNull { store.ownSongs.holds(it.song) || store.downloads.songFile(it.song) != null }?.song
    ?: search.picked[o.key]?.let { id -> o.at.firstOrNull { it.song.source == id }?.song } ?: o.plays

/** The kinds there are, and on a wide screen with its side bar, where no button says it, which sources. */
internal fun LazyListScope.kinds(find: MusicSearch, edge: Dp, nav: Nav) = item(key = "kinds") {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = edge).padding(top = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        SlidingChoice(MusicSearch.KINDS.map { tr(it) }, find.kind) { find.kind = it; find.whole = null }
        if (hasRail()) SearchWhere(nav, named = true)
    }
}

/** What a search shows: all sources, or the one it was narrowed to. */
@Composable
internal fun SearchWhere(nav: Nav, modifier: Modifier = Modifier, /** In a row that scrolls along: as wide as its words, up to a measure. */ named: Boolean = false) {
    val m = LocalStore.current.music; val find = m.search; val only = find.only; val shape = RoundedCornerShape(21.dp); val ink = if (only == null) Ink.ivory else Ink.pandan
    Row(modifier.pressable(21.dp) { nav.filters = FilterPanel({ emptyList() }, { slide, close -> WherePanel(nav, slide, close) }) {} }.background(Ink.raised, shape).border(1.dp, if (only == null) Ink.ivory.copy(alpha = .16f) else Ink.pandan.copy(alpha = .55f), shape).heightIn(min = 42.dp).padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Txt(if (only == null) tr("All sources") else m.names[only] ?: only, LocalType.current.label.copy(fontSize = 14.sp, color = ink, fontWeight = FontWeight.Bold), if (named) Modifier.widthIn(max = 200.dp) else Modifier.weight(1f, fill = false), maxLines = 1)
        Icon(Icons.down, 13.dp, Ink.mute)
    }
}

@Composable
private fun BoxScope.WherePanel(nav: Nav, slide: Modifier, close: () -> Unit) {
    val store = LocalStore.current; val find = store.music.search; val wide = LocalWide.current; val first = remember { FocusRequester() }
    store.platform.BackHandler(true) { close() }
    LaunchedEffect(Unit) { first.take() }
    Drawer(close, slide, 420.dp, tall = .88f, fit = !wide) {
        Txt(tr("Search in"), LocalType.current.title, Modifier.padding(start = 24.dp, end = 24.dp, top = if (wide) 18.dp else 2.dp, bottom = 12.dp), 2)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 18.dp), Arrangement.spacedBy(12.dp)) {
            fun pick(id: String?) { find.only = id; find.whole = null; close() }
            MenuCard(listOf(MenuRow(tr("All sources"), Icons.search, lit = find.only == null, focus = first.takeIf { find.only == null }) { pick(null) }))
            MenuCard(find.answers.orEmpty().filter { it.id != MusicSearch.YOURS }.map { a ->
                MenuRow(a.name, signOf(a.id), note = if (a.found == null) tr("Looking") else if (a.failed) tr("It didn't answer") else if (a.found.empty) tr("Nothing found") else null, lit = find.only == a.id, focus = first.takeIf { find.only == a.id }) { pick(a.id) } })
            MenuCard(listOf(MenuRow(tr("Change the order of sources"), MusicIcons.sort, opens = true) { openSources(nav, edit = true) }))
        }
    }
}

/** Where a song found can play from, to have it play from another. */
internal fun openPlaces(nav: Nav, o: OneSong, all: List<Song>) { nav.filters = FilterPanel({ emptyList() }, { slide, close -> SongPlaces(nav, o, all, slide, close) }) {} }
/** Where an album or artist found is, to open it at another. */
private fun openPlaces(nav: Nav, o: OneThing) { nav.filters = FilterPanel({ emptyList() }, { slide, close -> PlacesPanel(nav, slide, close, null, o.face.name, o.face.kind.label, { Art(o.face.name, o.face.art, 56.dp, round = o.face.kind == MusicKind.Artist, radius = 10.dp) },
    o.at.mapIndexed { i, a -> MenuRow(a.name, signOf(a.item.source), note = a.item.sub, lit = i == 0) { close(); nav.push(Screen.MusicOf(a.item)) } }) }) {} }

@Composable
private fun BoxScope.SongPlaces(nav: Nav, o: OneSong, all: List<Song>, slide: Modifier, close: () -> Unit) {
    val store = LocalStore.current; val m = store.music; val now = m.player.now?.key
    val from = (o.at.firstOrNull { it.song.key == now }?.song ?: m.placeOf(o, store)).key
    PlacesPanel(nav, slide, close, tr("Play from"), o.face.title, o.face.artist, { Art(o.face.title, o.face.art, 56.dp, radius = 10.dp) }, o.at.map { a ->
        MenuRow(a.name, signOf(a.song.source), note = if (a.lists) tr("Its songs play from your other sources") else length(a.song.ms).takeIf { a.song.ms > 0 }, lit = a.song.key == from) { m.search.picked[o.key] = a.song.source; close(); m.playFound(a.song, listOf(a.song) + all.dropWhile { it.key != m.placeOf(o, store).key && it.key != from }.drop(1)) }
    })
}

@Composable
private fun BoxScope.PlacesPanel(nav: Nav, slide: Modifier, close: () -> Unit, over: String?, title: String, under: String?, art: @Composable () -> Unit, rows: List<MenuRow>) {
    val wide = LocalWide.current; val first = remember { FocusRequester() }
    LocalStore.current.platform.BackHandler(true) { close() }
    LaunchedEffect(Unit) { first.take() }
    Drawer(close, slide, 420.dp, tall = .88f, fit = !wide) {
        MenuHead(over, title, under, Modifier.padding(start = 24.dp, end = 24.dp, top = if (wide) 18.dp else 4.dp, bottom = 16.dp), art)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 18.dp), Arrangement.spacedBy(12.dp)) {
            MenuCard(rows.map { r -> MenuRow(r.text, r.icon, note = r.note, lit = r.lit, focus = first.takeIf { r === (rows.firstOrNull { it.lit } ?: rows.first()) }, run = r.run) })
            MenuCard(listOf(MenuRow(tr("Change the order of sources"), MusicIcons.sort, opens = true) { openSources(nav, edit = true) }))
        }
    }
}

/** How many sources have it, to press; the one's name where there is one. */
@Composable
private fun SourcesSaid(names: List<String>, under: Boolean = false, press: (() -> Unit)?) {
    val type = LocalType.current; val many = names.size > 1
    Txt(if (many) counted(names.size, "source") else names.first(), type.small.copy(color = if (many) Ink.pandan else Ink.mute, fontWeight = if (many) FontWeight.SemiBold else FontWeight.Normal),
        Modifier.widthIn(max = 104.dp).then(if (many && press != null) Modifier.offset(x = if (under) (-4).dp else 0.dp).pressable(10.dp, onClick = press).padding(horizontal = 4.dp, vertical = 6.dp) else Modifier), maxLines = 1)
}

@Composable
private fun FoundSong(o: OneSong, all: List<OneSong>, nav: Nav, modifier: Modifier = Modifier) {
    val store = LocalStore.current; val m = store.music; val from = m.placeOf(o, store); val now = m.player.now?.key; val tv = store.platform.isTv
    val queue = { all.map { m.placeOf(it, store) } }; val places = { openPlaces(nav, o, queue()) }; val many = o.at.size > 1
    val menu = { songSheet(store, nav, from, places = if (many) o.at.size to places else null) }
    // As it was first shown, whichever source it plays from; a remote has one stop a line, and held it says where from.
    SongLine(from.copy(title = o.face.title, artist = o.face.artist, art = o.face.art ?: from.art, ms = o.face.ms), null, modifier, menu, lit = o.at.any { it.song.key == now }, end = { SourcesSaid(o.at.map { it.name }, press = places.takeIf { !tv }) }, onHold = if (tv && many) places else menu) { m.playFound(from, queue()) }
}

/** What is most like what was typed: a song to play, or an artist to open. */
@Composable
private fun BestMatch(f: FoundOnce, nav: Nav, tall: Boolean, modifier: Modifier = Modifier) {
    val store = LocalStore.current; val m = store.music; val type = LocalType.current; val shape = RoundedCornerShape(20.dp); val o = f.best; val star = f.star?.face; val tv = store.platform.isTv
    val from = o?.let { m.placeOf(it, store) }; val playing = o != null && o.at.any { it.song.key == m.player.now?.key }
    val queue = { (listOfNotNull(o) + f.songs).map { m.placeOf(it, store) } }
    val places: (() -> Unit)? = if (o != null && o.at.size > 1) ({ openPlaces(nav, o, queue()) }) else if (f.star != null && f.star.at.size > 1) ({ openPlaces(nav, f.star) }) else null
    val press: () -> Unit = { if (from != null) { if (playing) m.player.open = true else m.playFound(from, queue()) } else f.star?.let { nav.push(Screen.MusicOf(it.at.first().item)) } }
    val menu: (() -> Unit)? = if (tv && places != null) places else if (from != null) ({ songSheet(store, nav, from, places = places?.let { o!!.at.size to it }) }) else places
    val names = o?.at?.map { it.name } ?: f.star?.at?.map { it.name } ?: return
    val name = o?.face?.title ?: star!!.name; val sub = if (o != null) listOfNotNull(o.face.artist, length(o.face.ms).takeIf { o.face.ms > 0 }).joinToString(" · ") else star!!.kind.label
    val ground = modifier.pressable(20.dp, onLong = menu, onClick = press).background(Ink.raised, shape).border(1.dp, Ink.ivory.copy(alpha = .1f), shape)
    val art: @Composable (Dp) -> Unit = { Art(name, o?.face?.art ?: star?.art, it, round = star != null, radius = 12.dp) }
    val disc: @Composable () -> Unit = { if (o != null) PlayDisc(48.dp, playing = playing && m.player.playing) { if (playing) m.player.toggle() else press() } else Icon(Icons.forward, 18.dp, Ink.mute) }
    if (tall) Column(ground.padding(20.dp), Arrangement.spacedBy(14.dp)) { art(120.dp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) { Txt(name, type.title.copy(fontSize = 21.sp, lineHeight = 26.sp), maxLines = 2); Txt(sub, type.small); SourcesSaid(names, under = true, press = places.takeIf { !tv }) }; disc() } }
    else Row(ground.padding(12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { art(76.dp)
        Column(Modifier.weight(1f)) { Txt(tr("Best match"), type.small); Txt(name, type.label.copy(fontSize = 17.sp), maxLines = 2); Txt(sub, type.small); SourcesSaid(names, under = true, press = places.takeIf { !tv }) }; disc() }
}

/** Artists and albums in a row: round and square, each with its source where there is only one of that name or several. */
@Composable
private fun ThingsRow(things: List<OneThing>, edge: Dp, nav: Nav) {
    val w = if (LocalWide.current) 136.dp else 112.dp
    LazyRow(contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(things, key = { i, t -> "$i" + t.key }) { _, t -> MusicCard(t.face.name, thingSaid(t), t.face.art, w, t.face.kind == MusicKind.Artist, if (t.at.size > 1) ({ openPlaces(nav, t) }) else null) { nav.push(Screen.MusicOf(t.at.first().item)) } }
    }
}
private fun thingSaid(t: OneThing) = t.face.kind.label + " · " + if (t.at.size > 1) counted(t.at.size, "source") else t.at.first().name

/** A search's page with each song once. [once] is null until the first answers are in. */
internal fun LazyListScope.foundOnce(find: MusicSearch, answers: List<SourceAnswer>, once: FoundOnce?, edge: Dp, nav: Nav, store: Store, two: Boolean) {
    val m = store.music; val kind = find.kind
    kinds(find, edge, nav)
    fun title(key: String, text: String, more: String? = null, press: () -> Unit = {}) = item(key = "t $key") { if (more != null) HeadingWith(text, edge, more, press) else Txt(text, LocalType.current.row.copy(fontSize = 19.sp), Modifier.padding(start = edge, end = edge, top = 24.dp, bottom = 8.dp)) }
    fun <T> lines(key: String, all: List<T>, line: @Composable (T) -> Unit) = itemsIndexed(all.chunked(if (two) 2 else 1), key = { i, _ -> "$key $i" }, contentType = { _, _ -> key }) { _, l ->
        Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(28.dp)) { for (x in l) Box(Modifier.weight(1f)) { line(x) }; if (two && l.size == 1) Spacer(Modifier.weight(1f)) } }
    // The person's own, at once.
    val all = find.whole == MusicSearch.YOURS
    answers.firstOrNull { it.id == MusicSearch.YOURS }?.let { a ->
        val (some, more) = hits(a, kind, all, if (two) 4 else 3); val tracks = a.found?.tracks.orEmpty()
        if (some.isNotEmpty()) {
            title("yours", tr("Your music"), if (all) tr("Show less") else if (more) tr("More") else null) { find.whole = if (all) null else MusicSearch.YOURS }
            lines("yours", some) { h ->
                h.song?.let { s -> SongLine(s, null, Modifier, { songSheet(store, nav, s) }, where = true) { m.playFound(s, tracks) } }
                h.group?.let { g -> GroupLine(g, nav, kind = true) }
            }
        }
    }
    if (all) return
    val f = once
    if (f != null) {
        val best = f.best != null || f.star != null; val head = listOfNotNull(f.best)
        if (kind == 0) {
            val some = f.songs.take(if (best && two) MusicSearch.SIGHT - 1 else MusicSearch.SIGHT); val more = tr("See all").takeIf { f.songs.size > some.size }
            if (best && two) item(key = "best") { Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(28.dp)) {
                Column(Modifier.width(300.dp)) { Txt(tr("Best match"), LocalType.current.row.copy(fontSize = 19.sp), Modifier.padding(top = 24.dp, bottom = 12.dp)); BestMatch(f, nav, tall = true, Modifier.fillMaxWidth()) }
                if (some.isNotEmpty()) Column(Modifier.weight(1f)) { if (more != null) HeadingWith(tr("Songs"), 0.dp, more) { find.kind = 1 } else Txt(tr("Songs"), LocalType.current.row.copy(fontSize = 19.sp), Modifier.padding(top = 24.dp, bottom = 8.dp))
                    for (o in some) FoundSong(o, head + f.songs, nav) }
            } }
            else {
                if (best) item(key = "best") { BestMatch(f, nav, tall = false, Modifier.padding(horizontal = edge).padding(top = 18.dp).fillMaxWidth()) }
                if (some.isNotEmpty()) { title("songs", tr("Songs"), more) { find.kind = 1 }; lines("song", some) { o -> FoundSong(o, head + f.songs, nav) } }
            }
            // The best few of each, those nearest what was typed first.
            val things = (f.artists.take(6) + f.albums.take(12)).let { l -> val typed = find.asked; l.sortedByDescending { SongMatch.fit(typed, it.face.name) } }
            if (things.isNotEmpty()) { title("things", tr("Artists and albums")); item(key = "things") { ThingsRow(things, edge, nav) } }
            if (f.playlists.isNotEmpty()) { title("lists", tr("Playlists"), tr("See all").takeIf { f.playlists.size > 12 }) { find.kind = 4 }; item(key = "lists") { ThingsRow(f.playlists.take(12), edge, nav) } }
            if (f.stations.isNotEmpty()) { title("radio", tr("Radio")); lines("radio", f.stations.take(if (two) 12 else 8)) { s -> SongLine(s, null, Modifier, { songSheet(store, nav, s) }) { m.playFound(s, listOf(s)) } } }
        } else if (kind == 1) { val songs = head + f.songs; if (songs.isNotEmpty()) title("songs", tr("Songs")); lines("song", songs) { o -> FoundSong(o, songs, nav) } }
        else {
            val (name, things) = when (kind) { 2 -> tr("Albums") to f.albums; 3 -> tr("Artists") to listOfNotNull(f.star) + f.artists; else -> tr("Playlists") to f.playlists }
            if (things.isNotEmpty()) title("things", name)
            lines("thing", things) { t -> Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { ThingLine(t.face.name, listOfNotNull(t.face.sub, t.at.first().name.takeIf { t.at.size == 1 }).joinToString(" · "), t.face.art, t.face.kind == MusicKind.Artist) { nav.push(Screen.MusicOf(t.at.first().item)) } }
                if (t.at.size > 1) SourcesSaid(t.at.map { it.name }) { openPlaces(nav, t) }
            } }
        }
    }
    val some = f != null && !f.empty; val own = answers.any { it.id == MusicSearch.YOURS }
    item(key = "foot") { val type = LocalType.current; val asked = answers.filter { it.id != MusicSearch.YOURS }; val gone = asked.count { it.failed }
        if (find.searching || f == null) Row(Modifier.fillMaxWidth().padding(horizontal = edge, vertical = 26.dp), Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { Busy(Modifier.width(40.dp)); Txt(tr("Still looking…"), type.small) }
        else Column(Modifier.fillMaxWidth().padding(horizontal = edge, vertical = 20.dp), Arrangement.spacedBy(6.dp)) {
            if (!some && !own) Txt(tr("Nothing found"), type.body)
            if (gone > 0) Txt(tr("Searched {1} sources, {2} didn't answer", asked.size, gone), type.small, maxLines = 2)
        } }
}
