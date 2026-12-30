package com.streamlah

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

/*
 * What is seen of [TitlePlaces] (boards right-film-phone, right-film-wide, right-film-sharing): the line on a title's page, the list of
 * its sources with what tells each from another of its name, and Next source over the video.
 */

/** The list of [places]: opened from the title's page ([screen]) or over the video ([play]). */
@Immutable class PlacesView(val places: TitlePlaces, val screen: Screen.DetailsOf?, val play: Screen.Play?)

/** What a fit is called: of a film, or of a show. */
fun Alike.said(film: Boolean): String = when (this) {
    Alike.Same -> if (film) tr("Same film") else tr("Same show")
    Alike.Unsure -> tr("Not sure")
    Alike.Other -> if (film) tr("Looks like another film") else tr("Looks like another show")
}
private val Alike.hue: Color @Composable get() = when (this) { Alike.Same -> Ink.pandan; Alike.Unsure -> Ink.mute; Alike.Other -> Ink.chili }

/** "2025  ·  Malaysia  ·  2 h 8 min": what a source says of its title. */
internal fun factsSaid(f: TitleFacts): String = listOfNotNull(f.year?.toString(), f.countries.take(2).mapNotNull { countryName(it, Lang.code) }.joinToString(", ").ifEmpty { null },
    f.minutes?.let { if (it >= 60) tr("{1} h {2} min", it / 60, it % 60) else tr("{1} min", it) }).joinToString("  ·  ").ifEmpty { tr("Tells no year or length") }

/** Why a source's title is where it is in the list, where its facts don't say. */
private fun whySaid(s: PlaceStanding, film: Boolean): String? = when {
    s.why == Why.You -> if (s.fit == Alike.Other) tr("You marked it as wrong") else if (film) tr("You said it's the right film") else tr("You said it's the right show")
    s.why == Why.Others -> if (film) tr("Others say it's the wrong film") else tr("Others say it's the wrong show")
    else -> null
}

/** On the title's page: which source it is from, whether that is the very film, and that others are still looked for. Pressed, the list. */
@Composable
fun PlaceLine(screen: Screen.DetailsOf, nav: Nav, modifier: Modifier) {
    val p = screen.places ?: return; if (p.title.read) return
    val store = LocalStore.current; val type = LocalType.current; val shape = RoundedCornerShape(14.dp)
    val s = p.standing(screen.title); val from = store.source(screen.title.source) ?: p.all.firstOrNull { it.title.key == screen.title.key }?.source ?: return
    val better = if (s.fit == Alike.Other) p.ranked.firstOrNull { p.standing(it.title).fit == Alike.Same } else null
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.pressable(14.dp) { choosePlace(screen, p, store, nav) }.testTag("placeLine").background(Ink.raised, shape).border(1.dp, Ink.line, shape).padding(horizontal = 12.dp, vertical = 7.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Txt(from.name, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold), Modifier.weight(1f, fill = false), 1)
            if (s.why != Why.NotYet) {
                if (s.fit == Alike.Same) Icon(Icons.check, 13.dp, Ink.pandan)
                Txt(whySaid(s, p.film) ?: s.fit.said(p.film), type.small.copy(color = s.fit.hue), maxLines = 1)
            }
        }
        if (better != null) Row(Modifier.pressable(14.dp) { nav.openPlace(store, p, better, screen) }.testTag("placeSwitch").background(Ink.pandan, shape).padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            Txt(tr("Switch to {1}", better.source?.name ?: ""), type.small.copy(color = Ink.on, fontWeight = FontWeight.Bold), maxLines = 1)
        }
        if (p.busy) Row(Modifier.padding(horizontal = 4.dp, vertical = 7.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Txt(tr("Still looking…"), type.small, maxLines = 1) }
    }
}

/** The page of [a] in the place of [screen]'s. */
fun Nav.openPlace(store: Store, p: TitlePlaces, a: TitleAt, screen: Screen, details: Details? = null): Screen.DetailsOf {
    if (a.season == null) store.tellFound(a.title, p.title)
    val to = Screen.DetailsOf(a.title).also { it.places = p; it.details = details; p.holder = it }
    replace(screen, to); return to
}

/** [a] is played: from the title's page, whose place its own page takes, or in the place of the video that plays. What isn't one film opens its page. */
private fun playPlace(store: Store, nav: Nav, v: PlacesView, a: TitleAt) {
    val p = v.places; val now = v.play
    if (now != null && now.title.key == a.title.key) return
    if (now == null && !p.film) { v.screen?.let { if (a.title.key != it.title.key) nav.openPlace(store, p, a, it) }; return }
    if (p.turning) return
    p.turning = true; store.notice = tr("Trying {1}…", a.source?.name ?: "")
    store.scope.launch {
        try {
            val d = try { withTimeout(20_000) { store.details(a.title) } } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            val on = now ?: v.screen ?: return@launch
            if (!nav.shows(on)) return@launch
            if (d == null) { store.notice = tr("{1} didn't answer. Try again in a moment.", a.source?.name ?: ""); return@launch }
            p.tell(a.title, d)
            val play = placePlay(store, p, a, d, now?.episodes?.getOrNull(now.index), 0)
            if (now != null) {
                if (play == null) { store.notice = tr("{1} doesn't have this episode", a.source?.name ?: ""); return@launch }
                p.stop()
                play.fresh = store.progress(play.title) == null; play.turnedTo = true
                val i = p.trail.indexOfFirst { it.title.key == a.title.key }
                if (i >= 0) p.turned = i else { p.trail += a; p.turned = p.trail.lastIndex }
                nav.turnTo(now, play, p, a, d)
            } else {
                val page = if (a.title.key == on.let { (it as Screen.DetailsOf).title.key }) on else nav.openPlace(store, p, a, on, d)
                if (play == null || !nav.shows(page)) return@launch
                play.fresh = store.progress(play.title) == null; p.begin(a.title); nav.push(play)
            }
        } finally { p.turning = false }
    }
}

/** What can be done with a source's title, held in the list. */
internal fun placeMenu(store: Store, nav: Nav, v: PlacesView, a: TitleAt, act: () -> Unit): Sheet {
    val p = v.places; val s = p.standing(a.title); val film = p.film
    val plays = film || v.play != null
    return menuOf(a.source?.name ?: "", a.title.name, listOf(
        if (plays) Doing(tr("Play from here"), Icons.play) { act(); playPlace(store, nav, v, a) } else null,
        if (v.screen != null) Doing(tr("Open its page"), Icons.info, note = tr("Its own story and details")) { act(); if (a.title.key != v.screen.title.key) nav.openPlace(store, p, a, v.screen) } else null,
        if (s.fit != Alike.Same) Doing(if (film) tr("It's the right film") else tr("It's the right show"), Icons.check, note = if (s.why == Why.You) tr("Use it for {1} again", p.title.name) else null) { markPlace(store, nav, p, a.title, PlaceMark.RIGHT) } else null,
        if (s.why != Why.You || s.fit != Alike.Other) Doing(if (film) tr("Wrong film") else tr("Wrong show"), Icons.close, note = tr("Don't use it for {1}", p.title.name), danger = true) { markPlace(store, nav, p, a.title, PlaceMark.WRONG) } else null,
    ), main = true, over = whySaid(s, film) ?: if (s.why == Why.NotYet) null else s.fit.said(film), art = posterArt(p.facts[a.title.key]?.poster?.let { a.title.copy(poster = it) } ?: a.title))
}

/** The sources a title is at, the very film first: each with its poster, year, country and length. Pressed, a film plays from there; held, what else. */
@Composable
fun BoxScope.PlacesPanel(v: PlacesView, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val p = v.places
    fun close() { if (nav.placesFor === v) { nav.placesFor = null; nav.closedSheet++; if (v.play != null) p.stop() } }
    LaunchedEffect(p) { store.reports.look(p.title) }
    LaunchedEffect(p) { p.look(); p.check() }
    val back = remember { FocusRequester() }; val list = rememberLazyListState()
    val now = v.play?.title?.key ?: v.screen?.title?.key
    val ranked = p.ranked
    // Where the focus is: it stays on its source as others come above it, and is come back to after a menu.
    var at by remember { mutableStateOf<String?>(null) }
    val focus = at?.takeIf { k -> ranked.any { it.title.key == k } } ?: ranked.firstOrNull()?.title?.key
    LaunchedEffect(nav.sheet == null, ranked.isEmpty()) { if (nav.sheet == null && ranked.isNotEmpty()) back.take() }
    Panel(::close, slide, nav.placesFor === v && nav.sheet == null) {
        val read = ranked.count { it.title.key in p.facts }
        MenuHead(tr("Sources"), p.title.name, listOfNotNull(p.title.year?.toString(), if (p.busy || read < ranked.size) tr("Checked {1} of {2}", read, ranked.size) else counted(ranked.size, "source")).joinToString("  ·  "), Modifier.padding(horizontal = 24.dp), posterArt(p.title))
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(list).testTag("places"), list, PaddingValues(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (fit in Alike.entries) {
                val of = ranked.filter { p.standing(it.title).fit == fit }; if (of.isEmpty()) continue
                item(key = " $fit", contentType = 0) { Txt(fit.said(p.film), type.small.copy(color = fit.hue, fontWeight = FontWeight.Bold), Modifier.padding(start = 8.dp, top = 8.dp, bottom = 2.dp), 1) }
                items(of.size, key = { of[it].title.key }, contentType = { 1 }) { i ->
                    val a = of[i]; val key = a.title.key; val f = p.facts[key]; val s = p.standing(a.title)
                    PlaceRow(a, f, whySaid(s, p.film), key == now, v.play != null, (if (key == focus) Modifier.focusRequester(back) else Modifier).testTag("place"), { at = key },
                        { at = key; nav.sheet = placeMenu(store, nav, v, a, ::close) }) { close(); playPlace(store, nav, v, a) }
                }
            }
            if (p.busy) item(key = " busy", contentType = 2) { Row(Modifier.padding(8.dp, 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Busy(Modifier.width(30.dp)); Txt(tr("Still looking…"), type.small) } }
        }
    }
}

@Composable
private fun PlaceRow(a: TitleAt, f: PlaceFacts?, why: String?, now: Boolean, plays: Boolean, modifier: Modifier, onFocus: () -> Unit, onLong: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(14.dp)
    Row(modifier.fillMaxWidth().pressable(14.dp, onFocus = onFocus, onLong = onLong, onClick = onClick).background(Ink.lineAt(if (now) .8f else .45f), shape).padding(8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        CompositionLocalProvider(LocalOnPanel provides true) { Poster(f?.poster?.let { a.title.copy(poster = it) } ?: a.title, 44.dp, 66.dp, radius = 6.dp) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Txt(a.source?.name ?: "", type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
            Txt(if (f == null) tr("Still checking…") else factsSaid(f.got), type.small, maxLines = 2)
            listOfNotNull(why, a.season?.let { tr("Season {1}", it) }, a.title.dub?.joinToString(" · ") { tr(it) } ?: a.title.quality).joinToString("  ·  ").ifEmpty { null }?.let { Txt(it, type.small.copy(color = if (why != null) Ink.ivory else Ink.mute), maxLines = 2) }
        }
        if (now) Txt(if (plays) tr("Playing now") else tr("In use"), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

/** It shows by itself for so much of a video's start; from then on with the controls, until [SURE_AFTER_MS]. */
private const val ASKED_MS = 15_000L

/**
 * "Wrong film? · Next source" at the video's corner, where the app isn't sure a source has the right one; after going on, the way back too.
 * Swiped away (Back on a remote that is on it) or watched on, it doesn't come again for this title from this source. A remote's Up comes to
 * it; it never takes the focus by itself, so OK still pauses.
 */
@Composable
fun NextSourcePill(s: Screen.Play, nav: Nav, player: CastAware, controls: Boolean, modifier: Modifier, root: FocusRequester) {
    val p = s.places ?: return; val store = LocalStore.current; val type = LocalType.current; val key = s.title.key
    var watched by remember(s) { mutableLongStateOf(p.watched[key] ?: 0L) }
    // Counted afresh after going to it: what is said of it is to be seen.
    val began = remember(s) { if (s.turnedTo) watched else 0L }
    LaunchedEffect(s, player) { while (true) { delay(500); if (player.showing && player.going && !player.buffering) { watched += 500; p.watched[key] = watched } } }
    val how = p.standing(s.title); val said = store.placeMark(p.title, s.title)
    val known = !s.fresh && !s.turnedTo && s.startMs >= SURE_AFTER_MS
    val asks = said == null && how.fit != Alike.Same && how.why != Why.NotYet && !known
    fun settle() = store.setPlaceMark(p.title, s.title, PlaceMark.SETTLED)
    val sure = watched - began >= SURE_AFTER_MS
    LaunchedEffect(asks && sure) { if (asks && sure) settle() }
    var away by remember(s) { mutableStateOf(false) }
    var on by remember(s) { mutableStateOf(false) }
    val lately = watched - began < ASKED_MS
    val up = !away && !store.party.active && !player.casting && !p.turning && (on || if (asks) !sure && (lately || controls) else s.turnedTo && lately)
    DisposableEffect(s, up) {
        s.pillUp = up
        // Gone with the focus on it: the video has the remote again.
        onDispose { s.pillUp = false; if (s.pillOn) { s.pillOn = false; runCatching { root.requestFocus() } } }
    }
    if (!up) return
    fun leave() { on = false; s.pillOn = false; runCatching { root.requestFocus() } }
    fun gone() { leave(); away = true; if (asks) settle() }
    store.platform.BackHandler(on) { gone() }
    val before = remember { FocusRequester() }; val hasBefore = p.turned > 0; val shape = RoundedCornerShape(23.dp)
    Row(modifier.swipeAway(s) { gone() }.onFocusChanged { on = it.hasFocus; s.pillOn = it.hasFocus }.onPreviewKeyEvent { e ->
        val far = e.key == Key.DirectionDown || e.key == Key.DirectionUp; val side = e.key == Key.DirectionLeft || e.key == Key.DirectionRight
        if (e.type != KeyEventType.KeyDown) far || side
        else if (far) { leave(); true }
        else if (side) { if (hasBefore) runCatching { (if (e.key == Key.DirectionLeft) before else s.pill).requestFocus() }; true }
        else false
    }.background(Color(0xE6181A20), shape).border(1.dp, Color(0x33FFFFFF), shape).padding(4.dp).testTag("nextSource"), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        val words = type.label.copy(color = Color.White)
        if (asks) Txt(if (p.film) tr("Wrong film?") else tr("Wrong show?"), type.small.copy(color = Color(0xCCFFFFFF)), Modifier.padding(start = 12.dp, end = 4.dp), 1)
        if (hasBefore) Box(Modifier.focusRequester(before).pressable(19.dp) { nextSource(store, nav, s, player.positionMs, back = true) }.testTag("previousSource").heightIn(min = 38.dp).padding(horizontal = 14.dp), Alignment.Center) { Txt(tr("Previous"), words, maxLines = 1) }
        Row(Modifier.focusRequester(s.pill).pressable(19.dp) { nextSource(store, nav, s, player.positionMs) }.background(Ink.ivory, RoundedCornerShape(19.dp)).heightIn(min = 38.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            Txt(tr("Next source"), type.label.copy(color = Ink.base), maxLines = 1); Icon(Icons.next, 16.dp, Ink.base)
        }
    }
}

/** In the player's list of streams: the next source that has the title, all of them, and saying that this one has another film. */
@Composable
fun NextSourceLines(s: Screen.Play, nav: Nav, player: Player) {
    val p = s.places ?: return; val store = LocalStore.current; val from = store.source(s.title.source)?.name ?: ""
    // Their place in the party is everyone's: only alone.
    if (store.party.active) return
    val n = p.ranked.indexOfFirst { it.title.key == s.title.key } + 1
    // The list or a question closed: a remote is back on the line it came from.
    val lines = remember { List(2) { FocusRequester() } }; var opened by remember { mutableIntStateOf(-1) }
    if (store.platform.keys) LaunchedEffect(nav.closedSheet) { if (opened >= 0 && nav.sheet == null && nav.placesFor == null) { if (!lines[opened].take()) lines[0].take(); opened = -1 } }
    MenuCard(listOfNotNull(
        MenuRow(tr("Next source"), Icons.next, note = if (n > 0) tr("Source {1} of {2}", n, p.ranked.size) + "  ·  " + from else from) { nextSource(store, nav, s, player.positionMs) },
        MenuRow(tr("See the sources"), Icons.sources, opens = true, focus = lines[0]) { opened = 0; nav.placesFor = PlacesView(p, null, s) },
        if (store.placeMark(p.title, s.title)?.say == PlaceMark.WRONG) null else MenuRow(if (p.film) tr("Wrong film") else tr("Wrong show"), Icons.close, note = tr("Don't use it for {1}", p.title.name), danger = true, focus = lines[1]) { opened = 1; markPlace(store, nav, p, s.title, PlaceMark.WRONG); if (nav.sheet == null) nav.closedSheet++ }), Modifier.padding(vertical = 4.dp))
}
